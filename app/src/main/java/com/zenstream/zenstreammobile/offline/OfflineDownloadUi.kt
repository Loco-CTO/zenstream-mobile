package com.zenstream.zenstreammobile.offline

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.R as LucideR
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.audio.AudioCommandResult
import com.zenstream.zenstreammobile.audio.AudioServiceBridge
import com.zenstream.zenstreammobile.data.CatalogException
import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.model.MediaItem
import com.zenstream.zenstreammobile.ui.components.AppAlertDialog
import com.zenstream.zenstreammobile.ui.components.AppModalBottomSheet
import com.zenstream.zenstreammobile.ui.components.AppOverlayTheme
import com.zenstream.zenstreammobile.ui.components.CardBadgeSurface
import com.zenstream.zenstreammobile.ui.components.PrimaryDialogButton
import com.zenstream.zenstreammobile.ui.components.SecondaryDialogButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONObject

data class DownloadUiActions(
    val runtime: OfflineRuntime,
    val request: (DownloadSpec) -> Unit,
    val openDownloads: () -> Unit,
    val savePlaylistMetadata: (DownloadSpec) -> Unit,
    val downloadMissing: (OfflineSelection) -> Unit,
    val playSaved: (OfflineProfile, MediaItem) -> Unit,
    val playSavedQueue: ((OfflineProfile, MediaItem, List<MediaItem>) -> Unit)? = null,
    val canDownload: (OfflineProfile) -> Boolean = { false },
    val requireBatteryExemption: () -> Boolean = { true },
    val recoverNotifications: () -> Unit = {},
)

val LocalDownloadUi = staticCompositionLocalOf<DownloadUiActions?> { null }

internal enum class DownloadStatus(val label: Int) {
    Saved(R.string.offline_saved_badge),
    ContainsDownloads(R.string.offline_contains_downloads),
    Partial(R.string.offline_partial_collection),
}

internal val LocalDownloadStatuses = compositionLocalOf<Map<String, DownloadStatus>?> { null }

internal fun offlineCapabilityErrorMessage(failure: Exception): Int =
    when {
        failure is OfflineDownloadsUnsupportedException -> R.string.offline_not_supported
        (failure as? CatalogException)?.statusCode in setOf(404, 405, 501) ->
            R.string.offline_not_supported
        else -> R.string.offline_request_failed
    }

@Composable
fun DownloadButton(item: MediaItem?, modifier: Modifier = Modifier) {
    if (item == null) return
    DownloadButton(
        DownloadSpec(
            item.id,
            item.name,
            type = item.type,
            durationSeconds = item.durationSeconds ?: item.runtimeTicks?.div(10000000.0),
        ),
        modifier,
    )
}

@Composable
fun DownloadButton(spec: DownloadSpec, modifier: Modifier = Modifier) {
    val actions = LocalDownloadUi.current ?: return
    val connection by actions.runtime.connection.state.collectAsState()
    val statuses = LocalDownloadStatuses.current
    val status = statuses?.get(spec.id)
    val savedLabel = status?.let { stringResource(it.label) }
    val profile = connection.profile
    val savedCollection = status != null && followsCollection(spec.kind, spec.type)
    LaunchedEffect(spec.id, profile, savedCollection) {
        if (profile != null && savedCollection) actions.runtime.checkDownloadedLibrary(profile)
    }
    var confirm by remember(spec.id, connection.profile) { mutableStateOf(false) }
    IconButton(
        onClick = {
            if (status != null) confirm = true else actions.request(spec)
        },
        enabled = statuses != null,
        modifier = modifier.semantics { savedLabel?.let { stateDescription = it } },
    ) {
        val actionLabel =
            stringResource(
                if (status != null) R.string.offline_delete_item
                else R.string.offline_download_item,
                spec.title,
            )
        if (status != null) {
            DownloadStatusIcon(
                LucideR.drawable.lucide_ic_trash_2,
                actionLabel,
                size = 22.dp,
            )
        } else {
            Icon(painterResource(LucideR.drawable.lucide_ic_download), actionLabel)
        }
    }
    if (confirm) DownloadRemovalDialog(spec, onDismiss = { confirm = false })
}

@Composable
internal fun DownloadRemovalDialog(spec: DownloadSpec, onDismiss: () -> Unit) {
    val actions = LocalDownloadUi.current ?: return
    val connection by actions.runtime.connection.state.collectAsState()
    val scope = rememberCoroutineScope()
    var busy by remember(spec.id, connection.profile) { mutableStateOf(false) }
    var failed by remember(spec.id, connection.profile) { mutableStateOf(false) }
    if (!failed)
        AppAlertDialog(
            onDismissRequest = { if (!busy) onDismiss() },
            title = { Text(stringResource(R.string.offline_delete_item, spec.title)) },
            text = { Text(stringResource(R.string.offline_delete_item_help)) },
            confirmButton = {
                PrimaryDialogButton(
                    enabled = !busy,
                    onClick = {
                        val profile = connection.profile ?: return@PrimaryDialogButton
                        busy = true
                        scope.launch {
                            try {
                                actions.runtime.storage.removeDownloadedItem(profile, spec.id)
                                onDismiss()
                            } catch (error: Exception) {
                                if (error is CancellationException) throw error
                                failed = true
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) {
                    Text(stringResource(R.string.offline_delete_download))
                }
            },
            dismissButton = {
                SecondaryDialogButton(enabled = !busy, onClick = onDismiss) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    if (failed)
        AppAlertDialog(
            onDismissRequest = onDismiss,
            text = { Text(stringResource(R.string.offline_request_failed)) },
            confirmButton = {
                PrimaryDialogButton(onClick = onDismiss) {
                    Text(stringResource(R.string.close))
                }
            },
        )
}

@Composable
internal fun collectionDownloadStates(itemId: String): List<String>? {
    val actions = LocalDownloadUi.current ?: return null
    val connection by actions.runtime.connection.state.collectAsState()
    val profile = connection.profile ?: return emptyList()
    return key(actions.runtime, profile, itemId) {
        val states by
            remember {
                    actions.runtime.database.offline().seasonDownloadStates(profile, itemId)
                }
                .collectAsState(initial = null)
        states
    }
}

@Composable
internal fun SeasonDownloadButton(
    item: MediaItem,
    episodes: List<MediaItem>?,
    enabled: Boolean = true,
    parentActivity: SeasonDownloadActivity = SeasonDownloadActivity.Idle,
    parentSaved: Boolean = false,
    onBeforeAction: () -> Unit = {},
    onDelete: (DownloadSpec) -> Unit,
) {
    val actions = LocalDownloadUi.current ?: return
    val statuses = LocalDownloadStatuses.current ?: return
    val connection by actions.runtime.connection.state.collectAsState()
    val states = collectionDownloadStates(item.id) ?: return
    val ownActivity = seasonDownloadActivity(states)
    val activity = if (ownActivity == SeasonDownloadActivity.Idle) parentActivity else ownActivity
    val online = connection.mode != ConnectionMode.OFFLINE
    val status = statuses[item.id]
    val savedEpisodes = episodes?.count { statuses[it.id] == DownloadStatus.Saved } ?: 0
    val allEpisodesSaved =
        status != DownloadStatus.Partial &&
            (status == DownloadStatus.Saved ||
                (episodes != null && episodes.isNotEmpty() && savedEpisodes == episodes.size) ||
                (episodes == null &&
                    status == DownloadStatus.ContainsDownloads &&
                    ("complete" in states || parentSaved)))
    val hasSavedEpisodes = status != null || savedEpisodes > 0
    val manage =
        activity != SeasonDownloadActivity.Idle ||
            (!online && hasSavedEpisodes && !allEpisodesSaved)
    if (!manage && !allEpisodesSaved && (!online || episodes?.isEmpty() == true)) return
    val spec = DownloadSpec(item.id, item.name, type = item.type ?: "Season")
    val stateLabel =
        when {
            activity == SeasonDownloadActivity.Active -> R.string.offline_downloading
            activity == SeasonDownloadActivity.Paused -> R.string.offline_paused
            allEpisodesSaved -> R.string.offline_saved_badge
            else -> status?.label
        }
    val actionLabel =
        when {
            manage -> stringResource(R.string.offline_manage_downloads)
            allEpisodesSaved -> stringResource(R.string.offline_delete_item, item.name)
            else -> stringResource(R.string.offline_download_item, item.name)
        }
    val stateDescriptionText = stateLabel?.let { stringResource(it) }
    IconButton(
        onClick = {
            onBeforeAction()
            when {
                manage -> actions.openDownloads()
                allEpisodesSaved -> onDelete(spec)
                else -> actions.request(spec)
            }
        },
        enabled =
            enabled &&
                (manage ||
                    allEpisodesSaved ||
                    connection.authentication != OnlineAuthentication.NEEDS_SIGN_IN),
        modifier =
            Modifier.semantics {
                stateDescriptionText?.let { stateDescription = it }
            },
    ) {
        if (allEpisodesSaved && !manage)
            DownloadStatusIcon(LucideR.drawable.lucide_ic_trash_2, actionLabel, size = 22.dp)
        else Icon(painterResource(LucideR.drawable.lucide_ic_download), actionLabel)
    }
}

@Composable
internal fun DownloadedBadge(itemId: String, modifier: Modifier = Modifier) {
    val status = LocalDownloadStatuses.current?.get(itemId) ?: return
    CardBadgeSurface(modifier) {
        DownloadStatusIcon(
            if (status == DownloadStatus.Partial) LucideR.drawable.lucide_ic_circle_alert
            else LucideR.drawable.lucide_ic_download,
            stringResource(status.label),
            modifier = Modifier.padding(5.dp),
        )
    }
}

@Composable
private fun DownloadStatusIcon(
    icon: Int,
    description: String,
    modifier: Modifier = Modifier,
    size: Dp = 16.dp,
) {
    Icon(
        painterResource(icon),
        description,
        modifier = modifier.size(size),
        tint = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun downloadStatuses(
    runtime: OfflineRuntime,
    session: AuthSession?,
): Map<String, DownloadStatus>? {
    val connection by runtime.connection.state.collectAsState()
    if (!connection.initialized) return null
    val profile = connection.profile ?: return emptyMap()
    val serverUrl = session?.serverUrl?.trimEnd('/')
    val account = session?.userId
    return key(runtime, profile, account, serverUrl) {
        val statuses by
            produceState<Map<String, DownloadStatus>?>(null) {
                runtime.database
                    .offline()
                    .observeDownloadStatuses(profile, account, serverUrl)
                    .map { rows ->
                        rows.associate { row ->
                            row.id to
                                when {
                                    row.isPartial -> DownloadStatus.Partial
                                    row.isContainer -> DownloadStatus.ContainsDownloads
                                    else -> DownloadStatus.Saved
                                }
                        }
                    }
                    .catch { value = null }
                    .collect { rows -> value = rows }
            }
        statuses
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun OfflineDownloadHost(
    runtime: OfflineRuntime?,
    session: AuthSession?,
    openRequested: Boolean = false,
    onOpenConsumed: () -> Unit = {},
    onSavedItem: ((OfflineProfile, MediaItem) -> Unit)? = null,
    requestNotificationsOnStartup: Boolean = false,
    content: @Composable () -> Unit,
) {
    var selected by remember { mutableStateOf<DownloadSpec?>(null) }
    var open by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var localMusic by remember { mutableStateOf<Pair<OfflineProfile, MediaItem>?>(null) }
    var localQueue by remember { mutableStateOf<List<MediaItem>?>(null) }
    val context = LocalContext.current
    val playbackHost = androidx.activity.compose.LocalActivity.current ?: context
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val resources = LocalResources.current
    var pendingVideo by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val playSaved: (OfflineProfile, MediaItem) -> Unit =
        onSavedItem
            ?: { profile, item ->
                pendingVideo?.cancel()
                if (item.isOfflineMusic()) {
                    localQueue = null
                    localMusic = profile to item
                } else if (item.type in setOf("Movie", "Episode")) {
                    pendingVideo = scope.launch {
                        val result =
                            AudioServiceBridge.commandAndAwait(
                                context,
                                AudioServiceBridge.ACTION_PAUSE_FOR_VIDEO,
                            )
                        if (result != AudioCommandResult.Applied) {
                            snackbar.showSnackbar(
                                resources.getString(R.string.audio_video_handoff_failed)
                            )
                            return@launch
                        }
                        com.zenstream.zenstreammobile.launchPlayback(
                            playbackHost,
                            item.id,
                            item.name,
                            offlineProfileId = profile.id,
                            reopenFromDownloads = true,
                        )
                    }
                }
            }
    val recoverNotifications = rememberNotificationPermissionHandler(requestNotificationsOnStartup)
    val requireBatteryExemption = rememberDownloadBatteryGate()
    val actions =
        if (runtime != null && OfflineRuntime.ENABLED)
            DownloadUiActions(
                runtime,
                request = {
                    if (session == null || !OfflineNetworkPolicy.allowed) open = true
                    else if (requireBatteryExemption()) selected = it
                },
                openDownloads = { open = true },
                savePlaylistMetadata = { spec ->
                    if (session != null && requireBatteryExemption())
                        scope.launch {
                            try {
                                runtime.enqueuePlaylistMetadata(context, session, spec)
                                snackbar.showSnackbar(
                                    resources.getString(R.string.offline_metadata_queued)
                                )
                            } catch (error: Exception) {
                                if (error is CancellationException) throw error
                                snackbar.showSnackbar(
                                    resources.getString(R.string.offline_request_failed)
                                )
                            }
                        }
                },
                downloadMissing = { selection ->
                    if (session != null && requireBatteryExemption())
                        scope.launch {
                            try {
                                val options =
                                    JSONObject(selection.options).put("skipExisting", true)
                                runtime.enqueueDownload(
                                    context,
                                    session,
                                    DownloadSpec(
                                        selection.rootId,
                                        selection.title,
                                        selection.kind,
                                        options.optString("mediaType"),
                                    ),
                                    options,
                                )
                                recoverNotifications()
                                snackbar.showSnackbar(resources.getString(R.string.offline_added))
                            } catch (error: Exception) {
                                if (error is CancellationException) throw error
                                snackbar.showSnackbar(
                                    resources.getString(R.string.offline_request_failed)
                                )
                            }
                        }
                },
                playSaved = playSaved,
                requireBatteryExemption = requireBatteryExemption,
                recoverNotifications = recoverNotifications,
                canDownload = { profile ->
                    session != null &&
                        session.userId == profile.account &&
                        session.serverUrl == profile.serverUrl &&
                        OfflineNetworkPolicy.allowed &&
                        runtime.connection.state.value.authentication !=
                            OnlineAuthentication.NEEDS_SIGN_IN
                },
                playSavedQueue = { profile, item, queue ->
                    pendingVideo?.cancel()
                    if (onSavedItem != null) onSavedItem(profile, item)
                    else {
                        localQueue = queue
                        localMusic = profile to item
                    }
                },
            )
        else null
    LaunchedEffect(openRequested) {
        if (openRequested && actions != null) {
            open = true
            onOpenConsumed()
        }
    }
    LaunchedEffect(runtime, session?.serverUrl, session?.userId) {
        if (runtime != null && session != null && OfflineRuntime.ENABLED)
            runtime.onAuthenticatedSession(session)
    }
    val statuses = if (actions != null) downloadStatuses(actions.runtime, session) else null
    CompositionLocalProvider(
        LocalDownloadUi provides actions,
        LocalDownloadStatuses provides statuses,
    ) {
        Box(Modifier.fillMaxSize()) {
            content()
            if (open && runtime != null) {
                val dismissDownloads = {
                    pendingVideo?.cancel()
                    open = false
                }
                AppOverlayTheme {
                    BackHandler(onBack = dismissDownloads)
                    Surface(Modifier.fillMaxSize()) {
                        DownloadsScreen(
                            runtime,
                            owner = session,
                            onBack = dismissDownloads,
                            onOnline = dismissDownloads,
                            onItem = playSaved,
                        )
                    }
                }
            }
            localMusic?.let { (profile, item) ->
                if (runtime != null)
                    AppOverlayTheme {
                        BackHandler(onBack = { localMusic = null })
                        Surface(Modifier.fillMaxSize()) {
                            OfflineSavedMusicScreen(
                                runtime,
                                profile,
                                item,
                                onBack = { localMusic = null },
                                onGoOnline = {
                                    localMusic = null
                                    localQueue = null
                                    open = false
                                },
                                initialQueue = localQueue,
                                onItem = { next, queue ->
                                    localQueue = queue
                                    localMusic = profile to next
                                },
                            )
                        }
                    }
            }
            SnackbarHost(
                snackbar,
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp),
            )
        }
        selected?.let { spec ->
            if (runtime != null && session != null)
                DownloadSelectionSheet(
                    runtime,
                    session,
                    spec,
                    onDismiss = { selected = null },
                    onQueued = { started ->
                        selected = null
                        recoverNotifications()
                        scope.launch {
                            snackbar.showSnackbar(
                                resources.getString(
                                    if (started) R.string.offline_added
                                    else R.string.offline_resume_needed
                                )
                            )
                        }
                    },
                )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DownloadSelectionSheet(
    runtime: OfflineRuntime,
    session: AuthSession,
    spec: DownloadSpec,
    onDismiss: () -> Unit,
    onQueued: (Boolean) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var capabilities by remember(spec.id) { mutableStateOf<JSONObject?>(null) }
    var source by remember(spec.id) { mutableStateOf<JSONObject?>(null) }
    var quality by remember(spec.id) { mutableStateOf("original") }
    var loading by remember(spec.id) { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(spec.id) {
        try {
            capabilities = runtime.catalog.discover(session).second
            if (spec.type?.lowercase() in setOf("movie", "episode", "audio", "track"))
                source = runtime.sourceDetails(session, spec.id)
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            error = offlineCapabilityErrorMessage(failure)
        } finally {
            loading = false
        }
    }
    val streams = source?.optJSONArray("streams")?.objects().orEmpty()
    val hdr = streams.any { it.optString("color_transfer") in setOf("smpte2084", "arib-std-b67") }
    val hasBitmapSubtitles = streams.any {
        streamType(it) == "subtitle" && it.optString("codec_name") !in downloadableTextSubtitles
    }
    val profiles =
        capabilities
            ?.let { downloadProfiles(spec, it, hdr) }
            .orEmpty()
            .filter { it == "original" || !hasBitmapSubtitles }
    val estimated =
        estimateDownloadBytes(
            quality,
            source?.let {
                JSONObject(it.toString()).apply {
                    if (!has("durationSeconds")) put("durationSeconds", spec.durationSeconds)
                }
            },
        )
    AppModalBottomSheet(onDismissRequest = { if (!busy) onDismiss() }) {
        Column(
            Modifier.fillMaxWidth()
                .heightIn(max = 640.dp)
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(R.string.offline_download_item, spec.title),
                style = MaterialTheme.typography.titleLarge,
            )
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
            profiles.forEach { profile ->
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = !busy) { quality = profile },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = quality == profile, onClick = { quality = profile })
                    Text(qualityLabel(profile))
                }
            }
            Text(
                if (estimated != null)
                    stringResource(
                        R.string.offline_size_estimate,
                        Formatter.formatFileSize(context, estimated),
                    )
                else stringResource(R.string.offline_size_unknown),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                stringResource(
                    if (quality == "original") R.string.offline_original_tracks
                    else R.string.offline_portable_tracks
                ),
                style = MaterialTheme.typography.bodySmall,
            )
            if (hasBitmapSubtitles)
                Text(
                    stringResource(R.string.offline_bitmap_original),
                    color = MaterialTheme.colorScheme.error,
                )
            if (followsCollection(spec.kind, spec.type))
                Text(
                    stringResource(R.string.offline_collection_sync_help),
                    style = MaterialTheme.typography.bodySmall,
                )
            Button(
                enabled = !loading && !busy && profiles.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            val options =
                                JSONObject()
                                    .put("profile", quality)
                                    .put("priorityItem", spec.id)
                                    .put("language", runtime.sessionStore.metadataLanguage.first())
                                    .put("includeAllTracks", true)
                            source
                                ?.optString("id")
                                ?.takeIf { it.isNotBlank() }
                                ?.let { options.put("sourceId", it) }
                            onQueued(runtime.enqueueDownload(context, session, spec, options))
                        } catch (failure: Exception) {
                            if (failure is CancellationException) throw failure
                            error = R.string.offline_request_failed
                            busy = false
                        }
                    }
                },
            ) {
                Text(
                    stringResource(
                        if (busy) R.string.offline_preparing else R.string.offline_download
                    )
                )
            }
        }
    }
}

@Composable
internal fun qualityLabel(profile: String): String =
    stringResource(
        when (profile) {
            "video-720p" -> R.string.offline_quality_720
            "video-1080p" -> R.string.offline_quality_1080
            "audio-128k" -> R.string.offline_quality_128
            "audio-256k" -> R.string.offline_quality_256
            else -> R.string.offline_quality_original
        }
    )
