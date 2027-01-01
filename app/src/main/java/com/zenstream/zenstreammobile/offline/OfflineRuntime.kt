@file:Suppress("UnsafeOptInUsageError")

package com.zenstream.zenstreammobile.offline

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.room.withTransaction
import com.zenstream.zenstreammobile.VideoPlaybackSessions
import com.zenstream.zenstreammobile.audio.AudioServiceBridge
import com.zenstream.zenstreammobile.data.CatalogApi
import com.zenstream.zenstreammobile.data.CatalogRepository
import com.zenstream.zenstreammobile.data.SessionStore
import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.model.PlaylistData
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val KIND_WATCHED = "watched"
private const val KIND_UNWATCHED = "unwatched"
private const val KIND_FAVORITE = "favorite"
private const val KIND_UNFAVORITE = "unfavorite"
private const val KIND_FOLLOW = "follow"
private const val KIND_UNFOLLOW = "unfollow"
private const val KIND_COMPLETE = "complete"

private val explicitAccountChangeKinds =
    setOf(KIND_WATCHED, KIND_UNWATCHED, KIND_FAVORITE, KIND_UNFAVORITE, KIND_FOLLOW, KIND_UNFOLLOW)

internal fun shouldSynchronizeAccountMutationImmediately(
    kind: String,
    online: Boolean,
    hasNewOperation: Boolean,
    requiresSignIn: Boolean,
): Boolean =
    online &&
        hasNewOperation &&
        !requiresSignIn &&
        (isExplicitAccountChange(kind) || kind == KIND_COMPLETE)

internal fun shouldFallbackToCatalogStateMutation(kind: String, syncOutcome: String?): Boolean =
    isExplicitAccountChange(kind) && syncOutcome == "rejected"

internal fun isExplicitAccountChange(kind: String): Boolean = kind in explicitAccountChangeKinds

internal fun confirmAccountMutation(
    kind: String,
    applied: Boolean,
    operationKind: String?,
    syncOutcome: String?,
): Boolean {
    if (shouldFallbackToCatalogStateMutation(kind, syncOutcome)) return false
    if (!isExplicitAccountChange(kind)) return true
    if (syncOutcome !in setOf("applied", "duplicate")) {
        throw IOException("The server could not confirm this title update.")
    }
    return applied || operationKind == kind
}

class OfflineRuntime private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val seasonDownloadMutex = Mutex()
    private val accountStagingMutex = Mutex()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val connection = ConnectionCoordinator(context)
    private val connectivity = appContext.getSystemService(ConnectivityManager::class.java)
    val database = OfflineDatabase.get(context)
    val sessionStore = SessionStore(context)
    val catalogRevision =
        database.invalidationTracker
            .createFlow(
                "offline_profiles",
                "offline_catalog",
                "offline_libraries",
                "offline_assets",
                "offline_states",
                "offline_playback_states",
                "offline_operations",
                "offline_playlists",
                "offline_selections",
                "offline_supplements",
                "offline_asset_maintenance",
            )
            .scan(0L) { revision, _ -> revision + 1 }
            .stateIn(scope, SharingStarted.Eagerly, 0L)
    val storage =
        OfflineStorage(
            database,
            java.io.File(context.filesDir, "offline"),
            scope,
            limitBytes = { connection.downloadLimitBytes.value },
        )
    private val network = CatalogRepository(CatalogApi(), sessionStore)
    private val accountStaging =
        OfflineAccountStaging(database, storage.paths) { session, path, method, body ->
            requireCurrentSession(session)
            OfflineNetworkPolicy.requireNetwork()
            network.offlineRequest(session, path, method, body)
        }
    val catalog =
        OfflineCatalogRepository(database) { session, path, method, body ->
            check(connection.state.value.mode != ConnectionMode.OFFLINE) {
                "Offline mode is enabled."
            }
            network.offlineRequest(session, path, method, body)
        }
    private val collectionRefresh =
        OfflineCollectionRefresh(
            catalog,
            request = { session, path, method, body ->
                requireCurrentSession(session)
                OfflineNetworkPolicy.requireNetwork()
                network.offlineRequest(session, path, method, body)
            },
        )
    val downloads =
        DownloadCoordinator(
            catalog,
            storage,
            request = { session, path, method, body ->
                network.offlineRequest(session, path, method, body)
            },
            binary = { session, path, headers, receive ->
                network.offlineBinaryRequest(session, path, headers, receive)
            },
            activeSession = { sessionStore.session.first() },
            sourceDetails = { session, item -> network.offlineSourceDetails(session, item) },
            automaticUpdatesAllowed = { connection.autoUpdateMedia.value },
            binaryAllowed = ::attachmentNetworkAllowed,
        )
    val mediaUpdates =
        OfflineMediaUpdates(catalog) { session, path, method, body ->
            requireCurrentSession(session)
            check(connection.state.value.mode != ConnectionMode.OFFLINE)
            network.offlineRequest(session, path, method, body)
        }

    val audio = OfflineAudioRepository(catalog, storage)
    val playbackState = OfflinePlaybackStateRepository(appContext, database)
    val playlists = OfflinePlaylistRepository(database, playbackState, catalog)
    val accountSync =
        OfflineAccountSyncCoordinator(
            appContext,
            database,
            request = { session, path, method, body ->
                check(connection.state.value.mode != ConnectionMode.OFFLINE) {
                    "Offline mode is enabled."
                }
                network.offlineRequest(session, path, method, body)
            },
            deviceId = { sessionStore.deviceId() },
        )
    val metadataRefresh =
        OfflineMetadataRefreshCoordinator(
            catalog,
            storage,
            request = { session, path, method, body ->
                check(connection.state.value.mode != ConnectionMode.OFFLINE) {
                    "Offline mode is enabled."
                }
                network.offlineRequest(session, path, method, body)
            },
            binary = { session, path, headers, receive ->
                check(connection.state.value.mode != ConnectionMode.OFFLINE) {
                    "Offline mode is enabled."
                }
                if (!attachmentNetworkAllowed()) throw AttachmentNetworkDeferred()
                requireCurrentSession(session)
                network.offlineBinaryRequest(session, path, headers, receive)
            },
            loadCursor = connection::maintenanceCursor,
            saveCursor = connection::saveMaintenanceCursor,
            supportsItemBundles = { session ->
                val features =
                    network
                        .offlineRequest(session, "/api/offline/capabilities", "GET", null)
                        .optJSONArray("features")
                features != null &&
                    (0 until features.length()).any {
                        features.optString(it) == "item-bundle-refresh"
                    }
            },
            canFetchSupplements = ::attachmentNetworkAllowed,
        )
    val playbackSources =
        PlaybackSourceResolver(
            catalog,
            storage,
            policy = { connection.state.first { it.initialized } },
            remote = { session, item, options -> network.playback(session, item, options) },
            onLocalResolved = { profile, item -> checkDownloadedItem(profile, item) },
        )

    init {
        scope.launch { sessionStore.serverUrl.collect { connection.serverUrl = it } }
        if (ENABLED)
            scope.launch {
                database
                    .offline()
                    .profiles()
                    .first()
                    .filter { it.deletePending }
                    .forEach { profile ->
                        runCatching { storage.removeProfile(profile.id) }
                    }
            }
        if (ENABLED) {
            runCatching {
                connectivity.registerDefaultNetworkCallback(
                    object : ConnectivityManager.NetworkCallback() {
                        override fun onAvailable(network: Network) {
                            scope.launch {
                                val policy = connection.state.first { it.initialized }
                                if (
                                    policy.mode == ConnectionMode.AUTOMATIC &&
                                        policy.profile != null
                                ) {
                                    database
                                        .offline()
                                        .retryDeferredMetadata(requireNotNull(policy.profile))
                                    DownloadExecution.scheduleReconciliationNow(appContext)
                                }
                            }
                        }
                    }
                )
            }
        }
        if (ENABLED)
            scope.launch {
                connection.state
                    .distinctUntilChangedBy { Triple(it.mode, it.profile, it.authentication) }
                    .collect { policy ->
                        if (!policy.initialized) return@collect
                        if (policy.mode == ConnectionMode.OFFLINE) {
                            DownloadExecution.stop(appContext)
                            DownloadExecution.cancelReconciliation(appContext)
                        } else if (
                            policy.profile != null &&
                                policy.authentication != OnlineAuthentication.NEEDS_SIGN_IN
                        ) {
                            DownloadExecution.scheduleReconciliation(appContext)
                            DownloadExecution.scheduleReconciliationNow(appContext)
                        }
                    }
            }
    }

    suspend fun sourceDetails(
        session: com.zenstream.zenstreammobile.model.AuthSession,
        item: String,
    ) = network.offlineSourceDetails(session, item)

    suspend fun enqueueDownload(
        context: Context,
        session: com.zenstream.zenstreammobile.model.AuthSession,
        spec: DownloadSpec,
        options: org.json.JSONObject,
    ): Boolean {
        OfflineNetworkPolicy.requireNetwork()
        val (profile, capabilities) = catalog.discover(session)
        try {
            val libraries = network.libraries(session)
            catalog.syncLibraryNames(session, profile.id, libraries)
            connection.retainLibraryOrder(profile.id, libraries.map { it.id })
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            // Library labels improve offline browsing but are not required to create a download.
        }
        require(options.optString("profile", "original") in downloadProfiles(spec, capabilities))
        require(spec.kind in setOf("catalog", "playlist"))
        val frozen = org.json.JSONObject(options.toString()).put("mediaType", spec.type)
        suspend fun createSelection() =
            catalog.createSelection(
                session,
                profile.id,
                spec.id,
                spec.title,
                spec.kind,
                frozen,
                frozen.optString("language", "en"),
            )

        if (spec.kind == "catalog" && spec.type.equals("Season", ignoreCase = true)) {
            seasonDownloadMutex.withLock {
                val states = database.offline().seasonDownloadStates(profile.id, spec.id).first()
                if (seasonDownloadActivity(states) != SeasonDownloadActivity.Idle) return true
                frozen.put("skipExisting", true).put("preserveSavedQuality", true)
                createSelection()
            }
        } else {
            createSelection()
        }
        connection.selectProfile(profile.id)
        return DownloadExecution.start(context, profile.id)
    }

    suspend fun enqueuePlaylistMetadata(
        context: Context,
        session: com.zenstream.zenstreammobile.model.AuthSession,
        spec: DownloadSpec,
    ): Boolean {
        OfflineNetworkPolicy.requireNetwork()
        val profile = catalog.discover(session).first
        database
            .offline()
            .putSelection(
                OfflineSelection(
                    profile.id,
                    java.util.UUID.randomUUID().toString(),
                    spec.id,
                    "playlist_metadata",
                    spec.title,
                    org.json
                        .JSONObject()
                        .put("language", sessionStore.metadataLanguage.first())
                        .toString(),
                    state = "metadata_only",
                )
            )
        connection.selectProfile(profile.id)
        return DownloadExecution.start(context, profile.id)
    }

    /**
     * Route supported Android account mutations through the same durable ordered outbox used
     * offline. Returns false when callers must use the compatible catalog REST path, including
     * container watch-state changes rejected by account sync.
     */
    suspend fun submitOnlineMutation(
        session: com.zenstream.zenstreammobile.model.AuthSession,
        target: String,
        kind: String,
        payload: org.json.JSONObject = org.json.JSONObject(),
    ): Boolean {
        if (!ENABLED) return false
        val prepared = mutationProfile(session) ?: return false
        val (profile, online) = prepared
        if (database.offline().accountStagesForProfile(profile.id).isNotEmpty()) {
            check(kind in setOf("checkpoint", KIND_COMPLETE, "music_play")) {
                "Finish the staged account transfer before editing account data."
            }
            // Do not fall through to an online mutation for background progress.
            return true
        }
        val before = database.offline().targetOperations(profile.id, target).lastOrNull()
        val applied =
            applyAccountMutation(profile.id, target, kind, payload, profile.historyEnabled)
                ?: return false
        val latest = database.offline().targetOperations(profile.id, target).lastOrNull()
        val newOperation = latest?.takeIf { it != before }
        val explicitChange = isExplicitAccountChange(kind)
        val requiresSignIn =
            connection.state.value.authentication == OnlineAuthentication.NEEDS_SIGN_IN
        // A cached no-op is not proof that the server has the requested state. Retry an existing
        // operation, or let the catalog PATCH confirm an already-acknowledged explicit change.
        if (!applied && latest == null) return !online || !explicitChange
        val operationToSync =
            newOperation ?: latest?.takeIf { explicitChange || kind == KIND_COMPLETE }
        if (online && explicitChange && requiresSignIn) {
            throw IOException("Sign in again to update this title.")
        }
        if (
            !confirmOnlineMutationIfNeeded(
                session,
                profile.id,
                kind,
                applied,
                operationToSync,
                online,
                requiresSignIn,
            )
        )
            return false
        if (online && operationToSync != null && !requiresSignIn) {
            DownloadExecution.scheduleAccountSync(appContext)
        }
        return true
    }

    private suspend fun confirmOnlineMutationIfNeeded(
        session: AuthSession,
        profileId: String,
        kind: String,
        applied: Boolean,
        operationToSync: OfflineOperation?,
        online: Boolean,
        requiresSignIn: Boolean,
    ): Boolean {
        val explicitChange = isExplicitAccountChange(kind)
        if (
            shouldSynchronizeAccountMutationImmediately(
                kind = kind,
                online = online,
                hasNewOperation = operationToSync != null,
                requiresSignIn = requiresSignIn,
            )
        ) {
            // Online detail screens reload canonical state after an explicit change.
            val syncPass =
                try {
                    accountSync.reconcile(profileId, session)
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    if (explicitChange) {
                        DownloadExecution.scheduleAccountSync(appContext)
                        throw IOException("Could not sync this title.", error)
                    }
                    // Keep uncertain playback operations durable for the background retry.
                    null
                }
            val syncOutcome = syncPass?.outcomes?.get(operationToSync?.id)
            // Rejected aggregate changes use the catalog PATCH, which also supports series and
            // seasons.
            if (!confirmAccountMutation(kind, applied, operationToSync?.kind, syncOutcome))
                return false
        }
        return true
    }

    private suspend fun applyAccountMutation(
        profileId: String,
        target: String,
        kind: String,
        payload: org.json.JSONObject,
        historyEnabled: Boolean,
    ): Boolean? =
        when (kind) {
            "checkpoint" -> {
                playbackState.checkpoint(
                    profileId,
                    target,
                    payload.optDouble("positionSeconds", 0.0),
                    payload.optDouble("durationSeconds", 0.0),
                    historyEnabled,
                )
                true
            }
            KIND_COMPLETE -> {
                playbackState.complete(
                    profileId,
                    target,
                    payload.optDouble("durationSeconds", 0.0),
                    historyEnabled,
                )
                true
            }
            KIND_WATCHED,
            KIND_UNWATCHED -> playbackState.setPlayed(profileId, target, kind == KIND_WATCHED)
            KIND_FAVORITE,
            KIND_UNFAVORITE ->
                playbackState.setAccountFlag(
                    profileId,
                    target,
                    KIND_FAVORITE,
                    kind == KIND_FAVORITE,
                )
            KIND_FOLLOW,
            KIND_UNFOLLOW ->
                playbackState.setAccountFlag(profileId, target, "following", kind == KIND_FOLLOW)
            "music_play" ->
                playbackState.musicPlay(
                    profileId,
                    target,
                    payload.getString("playbackInstanceId"),
                    historyEnabled,
                )
            else -> null
        }

    /** Queues edits only when a complete private playlist snapshot is cached locally. */
    suspend fun mutateCachedPlaylist(
        session: com.zenstream.zenstreammobile.model.AuthSession,
        playlistId: String,
        canApply: suspend (String) -> Boolean = { true },
        mutation: suspend (String) -> Boolean,
    ): OfflinePlaylistMutationResult? {
        if (!ENABLED) return null
        val prepared = mutationProfile(session) ?: return null
        val (profile, online) = prepared

        val dao = database.offline()
        check(dao.accountStagesForProfile(profile.id).isEmpty()) {
            "Finish the staged account transfer before editing playlists."
        }
        val row = dao.playlist(profile.id, playlistId)?.takeUnless { it.deleted } ?: return null
        val metadata = org.json.JSONObject(row.metadata)
        if (
            !row.complete ||
                row.expectedCount > 10_000 ||
                dao.playlistEntryCount(profile.id, playlistId) != row.expectedCount ||
                !metadata.optBoolean("isPrivate", true) ||
                !metadata.optBoolean("isOwner", true) ||
                !canApply(profile.id)
        )
            return null

        val firstSequence = requireNotNull(dao.profile(profile.id)).nextSequence
        val changed = mutation(profile.id)
        if (changed) {
            val hasNewOperations =
                dao.targetOperations(profile.id, playlistId).any { it.sequence >= firstSequence }
            if (
                online &&
                    hasNewOperations &&
                    connection.state.value.authentication != OnlineAuthentication.NEEDS_SIGN_IN
            )
                DownloadExecution.scheduleAccountSync(appContext)
        }
        return OfflinePlaylistMutationResult(playlists.snapshotData(profile.id, playlistId))
    }

    /** Private client-generated playlist IDs make a new online playlist immediately durable. */
    suspend fun createPrivatePlaylist(
        session: com.zenstream.zenstreammobile.model.AuthSession,
        name: String,
        description: String?,
    ): PlaylistData? {
        if (!ENABLED) return null
        val prepared = mutationProfile(session) ?: return null
        val (profile, online) = prepared
        check(database.offline().accountStagesForProfile(profile.id).isEmpty()) {
            "Finish the staged account transfer before creating playlists."
        }
        val playlistId = playlists.create(profile.id, name, description)
        val operation = database.offline().targetOperations(profile.id, playlistId).lastOrNull()
        if (
            operation != null &&
                online &&
                connection.state.value.authentication != OnlineAuthentication.NEEDS_SIGN_IN
        )
            DownloadExecution.scheduleAccountSync(appContext)
        return playlists.snapshotData(profile.id, playlistId)
    }

    private suspend fun mutationProfile(
        session: com.zenstream.zenstreammobile.model.AuthSession
    ): Pair<OfflineProfile, Boolean>? {
        val policy = connection.state.first { it.initialized }
        val dao = database.offline()
        if (policy.mode == ConnectionMode.OFFLINE) {
            val profile =
                (policy.profile?.let { dao.profile(it) }
                    ?: dao.profileForServerAccount(session.serverUrl, session.userId))
                    ?: return null
            if (
                profile.account != session.userId ||
                    profile.serverUrl.trimEnd('/') != session.serverUrl.trimEnd('/')
            )
                return null
            return profile to false
        }

        val known =
            dao.profileForServerAccount(session.serverUrl, session.userId)?.takeUnless { it.locked }
        val profile =
            known
                ?: try {
                    catalog.discover(session).first
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    return null
                }
        connection.selectProfile(profile.id)
        return profile to true
    }

    suspend fun resumeDownloads(profile: String) {
        catalog.requireProfile(profile)
        database.offline().resumeAllTransfers(profile)
        database.offline().resumeEnumeration(profile)
        database.offline().retryPlaylistMetadata(profile)
    }

    suspend fun prepareForLogout(
        session: com.zenstream.zenstreammobile.model.AuthSession,
        keepDownloadsLocked: Boolean,
    ) {
        stopPlaybackForIdentityChange()
        DownloadExecution.stop(appContext)
        DownloadExecution.cancelReconciliation(appContext)
        val dao = database.offline()
        val normalizedServer = session.serverUrl.trimEnd('/')
        val selected =
            connection.state.value.profile
                ?.let { dao.profile(it) }
                ?.takeIf {
                    it.account == session.userId && it.serverUrl.trimEnd('/') == normalizedServer
                }
        val profile =
            selected
                ?: dao.profiles().first().firstOrNull {
                    it.account == session.userId && it.serverUrl.trimEnd('/') == normalizedServer
                }
                ?: return
        if (keepDownloadsLocked) {
            database.withTransaction {
                val currentProfile = dao.profile(profile.id) ?: return@withTransaction
                check(!currentProfile.deletePending) {
                    "Offline profile removal has already started."
                }
                dao.pauseTransfersForIdentityChange(profile.id)
                dao.pauseSelectionsForIdentityChange(profile.id)
                dao.putProfile(currentProfile.copy(locked = true))
            }
            connection.selectProfile(profile.id)
        } else {
            storage.removeProfile(profile.id)
            if (connection.state.value.profile == profile.id) connection.selectProfile(null)
        }
    }

    suspend fun prepareForServerChange() {
        stopPlaybackForIdentityChange()
        val dao = database.offline()
        val selectedId = connection.state.value.profile
        val profiles = dao.profiles().first().filter { !it.locked }
        for (profile in profiles) lockProfileForIdentityChange(profile)
        if (selectedId != null) connection.selectProfile(selectedId)
    }

    /** Only the authenticated receipt coordinator may call this after the server commits. */
    internal suspend fun recoverAccountTransfer(
        session: AuthSession,
        plan: VerifiedOfflineAccountTransfer,
    ): Boolean {
        suspend fun requireDestination() {
            requireCurrentSession(session)
            check(session.userId == plan.destinationAccount)
            check(session.serverUrl.trimEnd('/') == plan.serverUrl.trimEnd('/'))
            check(sessionStore.deviceId() == plan.deviceId)
        }
        requireDestination()
        val capabilities = catalog.capabilities(session)
        check(capabilities.getString("serverInstanceId") == plan.serverInstance)
        val receipt = network.offlineAccountTransferReceipt(session, plan.operationId)
        check(
            receipt.getInt("version") == 1 &&
                receipt.getString("state") == "committed" &&
                receipt.getString("operationId") == plan.operationId &&
                receipt.getString("serverInstanceId") == plan.serverInstance &&
                receipt.getString("destinationAccountId") == plan.destinationAccount
        )
        return storage.recoverAccountTransfer(plan, ::requireDestination)
    }

    internal suspend fun recoverStagedDownloads(profileId: String): OfflineStageResult =
        accountStagingMutex.withLock {
            val session = requireNotNull(sessionStore.session.first())
            val profile = catalog.discover(session).first
            check(profile.id == profileId)
            stopPlaybackForIdentityChange()
            accountStaging.recover(
                session,
                profile,
                sessionStore.deviceId(),
                { requireCurrentSession(session) },
            ) { plan ->
                recoverAccountTransfer(session, plan)
            }
        }

    /**
     * Locks profiles for other accounts and unlocks only after capabilities authenticate this
     * identity.
     */
    suspend fun onAuthenticatedSession(session: com.zenstream.zenstreammobile.model.AuthSession) {
        val policy = connection.state.first { it.initialized }
        val dao = database.offline()
        val normalizedServer = session.serverUrl.trimEnd('/')
        dao.profiles()
            .first()
            .filter {
                it.account != session.userId || it.serverUrl.trimEnd('/') != normalizedServer
            }
            .filterNot { it.locked }
            .forEach { lockProfileForIdentityChange(it) }
        if (policy.mode == ConnectionMode.OFFLINE) return
        try {
            val profile = catalog.discover(session).first
            dao.profiles()
                .first()
                .filter { it.id != profile.id && !it.locked }
                .forEach { lockProfileForIdentityChange(it) }
            connection.selectProfile(profile.id)
            if (dao.accountStagesForProfile(profile.id).isNotEmpty()) {
                recoverStagedDownloads(profile.id)
                if (dao.accountStagesForProfile(profile.id).isNotEmpty()) return
            }
            dao.requestStaleMetadataCheck(profile.id, System.currentTimeMillis() - 15 * 60_000L)
            try {
                val libraries = network.libraries(session)
                catalog.syncLibraryNames(session, profile.id, libraries)
                connection.retainLibraryOrder(profile.id, libraries.map { it.id })
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                // Keep the downloaded catalog usable if refreshing library labels fails.
            }
            database.withTransaction {
                dao.resumeTransfersAfterIdentityChange(profile.id)
                dao.resumeSelectionsAfterIdentityChange(profile.id)
            }
            if (dao.pendingWorkCount(profile.id) > 0)
                DownloadExecution.start(appContext, profile.id)
            DownloadExecution.scheduleReconciliationNow(appContext)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            // Keep local data available only under the last retained identity when the server is
            // down.
        }
    }

    private suspend fun lockProfileForIdentityChange(profile: OfflineProfile) {
        stopPlaybackForIdentityChange()
        DownloadExecution.stop(appContext)
        DownloadExecution.cancelReconciliation(appContext)
        val dao = database.offline()
        database.withTransaction {
            dao.pauseTransfersForIdentityChange(profile.id)
            dao.pauseSelectionsForIdentityChange(profile.id)
            dao.profile(profile.id)?.let { dao.putProfile(it.copy(locked = true)) }
        }
        if (connection.state.value.profile == profile.id) connection.selectProfile(null)
    }

    private suspend fun stopPlaybackForIdentityChange() =
        kotlinx.coroutines.withContext(Dispatchers.Main.immediate) {
            if (AudioServiceBridge.state.value.queue.isNotEmpty())
                AudioServiceBridge.command(appContext, AudioServiceBridge.ACTION_CLEAR_QUEUE)
            VideoPlaybackSessions.close()
        }

    suspend fun matchesCurrentServerIdentity(
        profileId: String,
        session: com.zenstream.zenstreammobile.model.AuthSession,
    ): Boolean {
        val dao = database.offline()
        val profile = dao.profile(profileId)?.takeUnless { it.locked } ?: return false
        if (
            profile.account != session.userId ||
                profile.serverUrl.trimEnd('/') != session.serverUrl.trimEnd('/')
        ) {
            lockProfileForIdentityChange(profile)
            return false
        }
        val capabilities = catalog.capabilities(session)
        if (capabilities.getString("serverInstanceId") == profile.serverInstance) return true
        lockProfileForIdentityChange(profile)
        return false
    }

    suspend fun refreshMetadata(profileId: String): Boolean {
        val policy = connection.state.first { it.initialized }
        if (
            policy.mode == ConnectionMode.OFFLINE ||
                policy.authentication == OnlineAuthentication.NEEDS_SIGN_IN
        )
            return false
        val profile =
            database.offline().profile(profileId)?.takeUnless { it.locked } ?: return false
        val session = sessionStore.session.first() ?: return false
        if (profile.account != session.userId || profile.serverUrl != session.serverUrl)
            return false
        for (part in listOf("metadata-catalog", "metadata-assets", "metadata-playlists")) connection
            .saveMaintenanceCursor("${profile.id}:$part", 0)
        database.offline().requestMetadataCheck(profileId)
        DownloadExecution.scheduleReconciliationNow(appContext)
        return true
    }

    suspend fun reconcileBounded() {
        val policy = connection.state.first { it.initialized }
        if (policy.mode == ConnectionMode.OFFLINE) return
        if (policy.authentication == OnlineAuthentication.NEEDS_SIGN_IN) return
        val id = policy.profile ?: return
        val profile = database.offline().profile(id)?.takeUnless { it.locked } ?: return
        if (database.offline().accountStagesForProfile(id).isNotEmpty()) return
        val session = sessionStore.session.first() ?: return
        if (profile.account != session.userId || profile.serverUrl != session.serverUrl) return
        if (!matchesCurrentServerIdentity(id, session)) return
        val cursor = connection.maintenanceCursor(id)
        connection.saveMaintenanceCursor(id, storage.repairPage(id, cursor) ?: 0)
        val bucket = connection.maintenanceCursor("$id:orphan-bucket")
        repeat(8) { step ->
            val selected = (bucket + step) % 256
            val key = "$id:orphan-offset:$selected"
            val offset = connection.maintenanceCursor(key)
            connection.saveMaintenanceCursor(key, storage.sweepBucket(id, selected, offset) ?: 0)
        }
        connection.saveMaintenanceCursor("$id:orphan-bucket", (bucket + 8) % 256)
        accountSync.reconcile(profile.id, session)
        val moreCollections = collectionRefresh.refresh(profile.id, session)
        if (database.offline().backgroundTransferQueue(profile.id).count > 0)
            DownloadExecution.scheduleMediaUpdates(appContext, profile.id)
        val more =
            metadataRefresh.refresh(profile.id, session, sessionStore.metadataLanguage.first())
        if (moreCollections || more) DownloadExecution.scheduleMaintenanceContinuation(appContext)
        if (!more)
            database.offline().nextMetadataRetry(profile.id)?.let {
                DownloadExecution.scheduleMaintenanceRetry(appContext, profile.id, it)
            }
        if (connection.autoUpdateMedia.value) {
            for (asset in database.offline().outdatedAssets(profile.id, 16)) {
                try {
                    val preview = mediaUpdates.preview(session, profile.id, asset.id)
                    val source = preview.source
                    if (source == null || asset.quality !in preview.availableProfiles(source)) {
                        database.offline().maintenance(profile.id, asset.id)?.let {
                            database
                                .offline()
                                .putMaintenance(it.copy(error = "manual_update_required"))
                        }
                        continue
                    }
                    if (source.optString("revision") == asset.sourceRevision) {
                        database.offline().maintenance(profile.id, asset.id)?.let {
                            database
                                .offline()
                                .putMaintenance(it.copy(sourceStatus = "unchanged", error = null))
                        }
                        continue
                    }
                    mediaUpdates.enqueue(session, preview, source, asset.quality, true)
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    /* An unavailable representation must not block maintenance. */
                }
            }
            if (database.offline().outdatedAssets(profile.id, 1).isNotEmpty())
                DownloadExecution.scheduleMaintenanceContinuation(appContext)
        }
        if (database.offline().backgroundTransferQueue(profile.id).count > 0)
            DownloadExecution.scheduleMediaUpdates(appContext, profile.id)
    }

    internal fun attachmentNetworkAllowed(): Boolean =
        connection.state.value.mode != ConnectionMode.OFFLINE &&
            (connection.allowMetered.value || !connectivity.isActiveNetworkMetered)

    suspend fun setAutoUpdateMedia(enabled: Boolean) {
        connection.setAutoUpdateMedia(enabled)
        if (!enabled) {
            val id = connection.state.first { it.initialized }.profile ?: return
            database.withTransaction {
                for (transfer in database.offline().mediaUpdateTransfers(id)) {
                    if (
                        org.json.JSONObject(transfer.options).optBoolean("automaticUpdate") &&
                            transfer.state !in setOf("complete", "cancelled", "failed")
                    )
                        database
                            .offline()
                            .putTransfer(transfer.copy(state = "paused", reserved = 0))
                }
            }
        }
    }

    fun checkDownloadedLibrary(profile: String) {
        scope.launch {
            val policy = connection.state.first { it.initialized }
            if (
                policy.mode == ConnectionMode.OFFLINE ||
                    policy.authentication == OnlineAuthentication.NEEDS_SIGN_IN
            )
                return@launch
            database
                .offline()
                .requestStaleMetadataCheck(profile, System.currentTimeMillis() - 15 * 60_000L)
            DownloadExecution.scheduleReconciliationNow(appContext)
        }
    }

    private suspend fun requireCurrentSession(expected: AuthSession) {
        val actual = sessionStore.session.first()
        check(actual?.userId == expected.userId && actual.serverUrl == expected.serverUrl)
    }

    fun checkDownloadedItem(profileId: String, item: String) {
        scope.launch {
            val policy = connection.state.first { it.initialized }
            if (
                policy.mode == ConnectionMode.OFFLINE ||
                    policy.authentication == OnlineAuthentication.NEEDS_SIGN_IN
            )
                return@launch
            val session = sessionStore.session.first() ?: return@launch
            runCatching {
                if (!matchesCurrentServerIdentity(profileId, session)) return@runCatching
                metadataRefresh.refreshItem(
                    profileId,
                    session,
                    item,
                    sessionStore.metadataLanguage.first(),
                )
            }
        }
    }

    companion object {
        val ENABLED: Boolean
            get() = true

        @Volatile private var instance: OfflineRuntime? = null

        fun get(context: Context): OfflineRuntime =
            instance
                ?: synchronized(this) {
                    instance ?: OfflineRuntime(context.applicationContext).also { instance = it }
                }
    }
}

data class OfflinePlaylistMutationResult(val data: PlaylistData?)
