package com.zenstream.zenstreammobile.audio

import android.app.PendingIntent
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.zenstream.zenstreammobile.MainActivity
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.data.AudioDataSaverUnavailable
import com.zenstream.zenstreammobile.data.CatalogApi
import com.zenstream.zenstreammobile.data.CatalogException
import com.zenstream.zenstreammobile.data.CatalogRepository
import com.zenstream.zenstreammobile.data.MobileMusicQuality
import com.zenstream.zenstreammobile.data.SessionStore
import com.zenstream.zenstreammobile.data.StreamingNetworkPolicy
import com.zenstream.zenstreammobile.data.StreamingTransport
import com.zenstream.zenstreammobile.data.WifiStreamingRequired
import com.zenstream.zenstreammobile.data.audioQueueScope
import com.zenstream.zenstreammobile.data.audioQueueSnapshotFromJson
import com.zenstream.zenstreammobile.data.catalogStatusCode
import com.zenstream.zenstreammobile.data.isStablePlaybackLeaseRenewal
import com.zenstream.zenstreammobile.data.playbackUrlWithAccess
import com.zenstream.zenstreammobile.data.toJson
import com.zenstream.zenstreammobile.data.withPrimaryArtworkFallback
import com.zenstream.zenstreammobile.model.AudioPlayerState
import com.zenstream.zenstreammobile.model.AudioQueueEntry
import com.zenstream.zenstreammobile.model.AudioQueueSnapshot
import com.zenstream.zenstreammobile.model.AudioRepeatMode
import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.model.Library
import com.zenstream.zenstreammobile.model.LibrarySort
import com.zenstream.zenstreammobile.model.LibrarySortBy
import com.zenstream.zenstreammobile.model.MediaItem as CatalogMediaItem
import com.zenstream.zenstreammobile.model.PlaybackOptions
import com.zenstream.zenstreammobile.model.PlayerEngine
import com.zenstream.zenstreammobile.model.SortOrder
import com.zenstream.zenstreammobile.offline.AudioQueueIdentity
import com.zenstream.zenstreammobile.offline.ConnectionMode
import com.zenstream.zenstreammobile.offline.OfflineNetworkPolicy
import com.zenstream.zenstreammobile.offline.OfflineRuntime
import com.zenstream.zenstreammobile.offline.ResolvedPlaybackSource
import com.zenstream.zenstreammobile.offline.offlinePlaybackCheckpointProfileId
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject

internal fun streamEntryIdAfterRetry(
    currentStreamEntryId: String?,
    currentEntryId: String,
    stream: Boolean,
    playDownloaded: Boolean,
): String? =
    when {
        playDownloaded -> null
        stream -> currentEntryId
        else -> currentStreamEntryId
    }

/**
 * The one audio authority in the app. Video remains owned by PlaybackActivity; this service never
 * joins SyncPlay and never persists a negotiated URL.
 */
@UnstableApi
class AudioPlaybackService : MediaLibraryService() {
    private lateinit var player: ExoPlayer
    private lateinit var sessionPlayer: AudioSessionPlayer
    private lateinit var httpFactory: DefaultHttpDataSource.Factory
    private lateinit var dataSourceFactory: DataSource.Factory
    private lateinit var mediaSourceFactory: AudioMediaSourceFactory
    private var librarySession: MediaLibrarySession? = null
    private lateinit var repository: CatalogRepository
    private lateinit var sessionStore: SessionStore
    private val offline by lazy { OfflineRuntime.get(applicationContext) }
    private var resolvedAudioSource: ResolvedPlaybackSource? = null
    private var streamEntryId: String? = null
    private var localAudioOrdinal = 0
    private var localAudioSelectionGeneration: Long? = null
    private val localArtworkUris = linkedMapOf<String, Uri>()
    private val artworkControllers = mutableSetOf<String>()
    private val unavailableAutomaticEntries = mutableSetOf<String>()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val progressMutex = Mutex()
    private val queueCommandMutex = Mutex()
    private val persistenceMutex = Mutex()
    private val restoreMutex = Mutex()
    private val autoCatalogMutex = Mutex()
    private var progressJob: Job? = null
    private var positionJob: Job? = null
    private var persistJob: Job? = null
    private var audioAccessRefreshJob: Job? = null
    private var autoAdoptionJob: Job? = null
    private var currentState = AudioPlayerState()
    private var retryEntryId: String? = null
    private val transactionController = AudioPlaybackTransactionController()
    private var loadingCurrent = false
    private var lastAutoplay = false
    private var suppressEnded = false
    private var playerScope: String? = null
    private var activeAudioSource: NormalizedAudioSource? = null
    private var activeAudioStreamingPolicy: AudioStreamingPolicy? = null
    private val streamingNetworkPolicy by lazy { StreamingNetworkPolicy(applicationContext) }
    private var audioProfileCapabilities: Triple<String, Long, Set<String>>? = null
    private var activePlayerGeneration: Long? = null
    private var firstPlayingGeneration: Long? = null
    private var lastKnownPositionEntryId: String? = null
    private var lastKnownPositionMs = 0L
    private var persistenceEpoch = 0L
    private var restoreValidationJob: Job? = null
    private var sessionDetached = false
    private var mediaNotificationController: MediaSession.ControllerInfo? = null
    private var lastNotificationEntryId: String? = null
    private var lastNotificationFavorite: Boolean? = null
    private var lastNotificationPlaying: Boolean? = null
    private val audioDiagnostics = AudioPlaybackDiagnostics { activeAudioSource }

    private fun cancelRecovery() {
        transactionController.cancelRecovery()
    }

    /** Accepts a new source identity and cancels work that belongs to the previous queue state. */
    private fun acceptPlaybackSelection(
        commandSequence: Long,
        entryId: String,
        autoPlay: Boolean,
        positionMs: Long,
        automatic: Boolean = false,
        audioStreamingPolicy: AudioStreamingPolicy? = null,
    ): PlaybackRequest? {
        val request =
            transactionController
                .acceptSelection(
                    commandSequence = commandSequence,
                    entryId = entryId,
                    autoPlay = autoPlay,
                    positionMs = positionMs,
                )
                ?.copy(
                    automatic = automatic,
                    stream = streamEntryId == entryId,
                    audioStreamingPolicy = audioStreamingPolicy,
                )
        if (request != null) {
            if (streamEntryId != entryId) streamEntryId = null
            if (!automatic) {
                unavailableAutomaticEntries.clear()
                currentState = currentState.copy(notice = null, dataSaverUnavailable = false)
            }
            lastAutoplay = autoPlay
            audioAccessRefreshJob?.cancel()
            audioAccessRefreshJob = null
            if (sessionDetached) attachAudioSession()
            restoreValidationJob?.cancel()
            restoreValidationJob = null
            autoAdoptionJob?.cancel()
            autoAdoptionJob = null
        }
        return request
    }

    private fun rememberPosition(entryId: String?, positionMs: Long) {
        lastKnownPositionEntryId = entryId
        lastKnownPositionMs = positionMs.coerceAtLeast(0L)
    }

    private fun observedPlayerPositionMs(): Long {
        val entryId = currentState.currentEntry?.entryId
        if (!playerOwnsCurrentQueueEntry()) {
            return if (entryId == lastKnownPositionEntryId) lastKnownPositionMs else 0L
        }
        val playerPositionMs = player.currentPosition.coerceAtLeast(0L)
        if (entryId != lastKnownPositionEntryId) {
            rememberPosition(entryId, playerPositionMs)
        } else if (playerPositionMs > 0L) {
            // Do not replace a useful position with Media3's transient zero while an error,
            // stop(), or a new prepare() is tearing down the failed period.
            lastKnownPositionMs = playerPositionMs
        }
        val transientReset =
            playerPositionMs == 0L &&
                entryId != null &&
                entryId == lastKnownPositionEntryId &&
                (player.playerError != null ||
                    transactionController.activeRecoveryJob?.isActive == true ||
                    loadingCurrent)
        return if (transientReset) lastKnownPositionMs else playerPositionMs
    }

    private fun playerOwnsCurrentQueueEntry(): Boolean {
        val entryId = currentState.currentEntry?.entryId ?: return false
        return player.currentMediaItem?.mediaId == "zenstream:queue:$entryId"
    }

    private fun recoveryPositionMs(entryId: String): Long {
        val lastKnown = lastKnownPositionMs.takeIf { lastKnownPositionEntryId == entryId } ?: 0L
        return selectRecoveryPositionMs(
            playerPositionMs = player.currentPosition,
            lastKnownPositionMs = lastKnown,
            publishedPositionSeconds = currentState.positionSeconds,
        )
    }

    private val catalogLibraries = mutableListOf<Library>()
    private val catalogAlbums = mutableMapOf<String, List<CatalogMediaItem>>()
    private val catalogArtists = mutableMapOf<String, List<CatalogMediaItem>>()
    private val catalogTracks = mutableMapOf<String, List<CatalogMediaItem>>()
    private val catalogArtistAlbums = mutableMapOf<String, List<CatalogMediaItem>>()
    private val catalogArtistTracks = mutableMapOf<String, List<CatalogMediaItem>>()
    private var catalogScope: String? = null
    private var catalogSession: AuthSession? = null
    private var mediaArtworkSession: AuthSession? = null

    override fun onCreate() {
        super.onCreate()
        sessionStore = SessionStore(applicationContext)
        repository = CatalogRepository(CatalogApi(), sessionStore, offline = offline)
        httpFactory = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(false)
        val localAndRemote = DefaultDataSource.Factory(this, httpFactory)
        dataSourceFactory = DataSource.Factory {
            OfflineAudioDataSource(
                localAndRemote.createDataSource(),
                streamingNetworkPolicy::requireStreamingAllowed,
            )
        }
        mediaSourceFactory = AudioMediaSourceFactory(dataSourceFactory)
        setMediaNotificationProvider(AudioMediaNotificationProvider())
        player =
            ExoPlayer.Builder(this, preferredAudioRenderersFactory(this))
                .setMediaSourceFactory(mediaSourceFactory)
                .setAudioAttributes(
                    androidx.media3.common.AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(),
                    true,
                )
                .setHandleAudioBecomingNoisy(true)
                .build()
        player.addListener(playerListener)
        observeOfflineAudioPolicy()
        serviceScope.launch {
            combine(sessionStore.mobileStreamingSettings, streamingNetworkPolicy.transports) {
                    settings,
                    transport ->
                    streamingNetworkPolicy.settings = settings
                    streamingNetworkPolicy.allowsStreaming(transport)
                }
                .collect { allowed ->
                    if (!allowed) suspendRemoteMusicForWifi()
                }
        }
        player.addAnalyticsListener(audioDiagnostics)
        audioDiagnostics.rendererConfigurationCreated()
        sessionPlayer =
            AudioSessionPlayer(
                player = player,
                queueState = { currentState },
                loading = { loadingCurrent },
                desiredPlayWhenReady = { lastAutoplay },
                artworkUri = { track ->
                    authenticatedArtworkUri(track, mediaArtworkSession ?: catalogSession)
                },
                controller =
                    object : AudioSessionPlayerController {
                        override fun setPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> =
                            sessionCommand {
                                setSessionPlayback(playWhenReady)
                            }

                        override fun setMediaItems(
                            mediaItems: List<MediaItem>,
                            startIndex: Int,
                            startPositionMs: Long,
                        ): ListenableFuture<*> = sessionCommand {
                            replaceSessionQueue(mediaItems, startIndex, startPositionMs)
                        }

                        override fun seek(
                            mediaItemIndex: Int,
                            positionMs: Long,
                            seekCommand: Int,
                        ): ListenableFuture<*> = sessionCommand {
                            handleSessionSeek(mediaItemIndex, positionMs, seekCommand)
                        }

                        override fun setRepeatMode(repeatMode: Int): ListenableFuture<*> =
                            sessionCommand {
                                setSessionRepeatMode(repeatMode)
                            }

                        override fun setShuffleModeEnabled(
                            shuffleModeEnabled: Boolean
                        ): ListenableFuture<*> = sessionCommand { setShuffle(shuffleModeEnabled) }

                        override fun stop(): ListenableFuture<*> = sessionCommand {
                            clearQueue(commandSequence = 0L)
                        }
                    },
            )
        attachAudioSession()
        positionJob = serviceScope.launch {
            while (true) {
                delay(1_000)
                publishPlayerState()
            }
        }
        progressJob = serviceScope.launch {
            while (true) {
                delay(PROGRESS_INTERVAL_MILLIS)
                reportProgress()
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession =
        checkNotNull(librarySession)

    private fun sessionCommand(action: suspend () -> Unit): ListenableFuture<*> {
        val result = SettableFuture.create<Void>()
        serviceScope.launch {
            try {
                action()
                result.set(null)
            } catch (error: kotlinx.coroutines.CancellationException) {
                result.setException(error)
                throw error
            } catch (error: Throwable) {
                result.setException(error)
            }
        }
        return result
    }

    private suspend fun replaceSessionQueue(
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ) {
        if (mediaItems.isEmpty()) return
        require(mediaItems.size <= 500) { "The audio queue supports up to 500 entries." }
        ensureRestored(commandSequence = 0L)
        val account =
            currentQueueIdentity() ?: error("Sign in or select an unlocked downloaded profile")
        mediaArtworkSession = account.session
        loadAutoCatalog()
        val tracksById = catalogTracks.values.asSequence().flatten().associateBy { it.id }
        val requestedTracks = mediaItems.map { mediaItem ->
            val trackId =
                mediaItem.mediaId
                    .takeIf { it.startsWith("zenstream:track:") }
                    ?.removePrefix("zenstream:track:")
                    ?.takeIf(String::isNotBlank)
                    ?: error("Android Auto requested an unsupported media id")
            if (account.profile != null)
                offline.catalog.item(account.profile.id, trackId)
                    ?: error("Music track is no longer available")
            else tracksById[trackId] ?: error("Music track is no longer available")
        }
        val requestedIndex =
            if (startIndex == C.INDEX_UNSET) 0
            else startIndex.coerceIn(0, requestedTracks.lastIndex)
        val selectedTrack = requestedTracks[requestedIndex]
        val queueTracks =
            if (requestedTracks.size == 1) {
                selectedTrack.albumId
                    ?.let(catalogTracks::get)
                    .orEmpty()
                    .ifEmpty { listOf(selectedTrack) }
                    .distinctBy { it.id }
            } else {
                requestedTracks
            }
        val entries = queueTracks.map { AudioQueueEntry(UUID.randomUUID().toString(), it) }
        val selectedQueueIndex =
            entries.indexOfFirst { it.track.id == selectedTrack.id }.coerceAtLeast(0)
        val playbackOrder =
            queuePlaybackOrder(
                entries = entries,
                selectedIndex = selectedQueueIndex,
                shuffle = currentState.shuffle,
                preserveSelectedFirst = currentState.shuffle,
            )
        val snapshot =
            AudioQueueSnapshot(
                serverUrl = account.serverUrl,
                userId = account.userId,
                offlineOnly = account.profile != null,
                entries = playbackOrder.entries,
                currentIndex = playbackOrder.currentIndex,
                shuffle = currentState.shuffle,
                repeatMode = currentState.repeatMode,
            )
        val positionMs = startPositionMs.takeUnless { it == C.TIME_UNSET }?.coerceAtLeast(0L) ?: 0L
        replaceQueue(
            snapshot.toJson().toString(),
            commandSequence = 0L,
            startPositionMs = positionMs,
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        intent?.let { command -> serviceScope.launch { dispatchCommand(command) } }
        return START_NOT_STICKY
    }

    /** Dispatches commands without holding the state mutex across network or Media3 waits. */
    private suspend fun dispatchCommand(intent: Intent) {
        try {
            val commandSequence = intent.getLongExtra(AudioServiceBridge.EXTRA_COMMAND_SEQUENCE, 0L)
            when (intent.action) {
                AudioServiceBridge.ACTION_PLAY_QUEUE ->
                    intent.getStringExtra(AudioServiceBridge.EXTRA_SNAPSHOT)?.let {
                        replaceQueue(it, commandSequence)
                    }
                AudioServiceBridge.ACTION_PLAY_QUEUE_ENTRY ->
                    run {
                        intent.getStringExtra(AudioServiceBridge.EXTRA_SNAPSHOT)?.let {
                            seedQueueIfEmpty(it)
                        }
                        playQueueEntry(
                            intent.getStringExtra(AudioServiceBridge.EXTRA_ENTRY_ID),
                            commandSequence,
                        )
                    }
                AudioServiceBridge.ACTION_ADD_QUEUE ->
                    intent.getStringExtra(AudioServiceBridge.EXTRA_SNAPSHOT)?.let {
                        addQueue(it)
                    }
                AudioServiceBridge.ACTION_TOGGLE_PLAYBACK -> togglePlayback()
                AudioServiceBridge.ACTION_NEXT ->
                    advance(force = false, commandSequence = commandSequence)
                AudioServiceBridge.ACTION_PREVIOUS -> previous(commandSequence = commandSequence)
                AudioServiceBridge.ACTION_TOGGLE_SHUFFLE -> toggleShuffle()
                AudioServiceBridge.ACTION_TOGGLE_REPEAT -> toggleRepeat()
                AudioServiceBridge.ACTION_SET_VOLUME -> setVolume()
                AudioServiceBridge.ACTION_TOGGLE_MUTE -> toggleMute()
                AudioServiceBridge.ACTION_RETRY -> retryCurrent(commandSequence)
                AudioServiceBridge.ACTION_PLAY_WITHOUT_DATA_SAVER ->
                    retryCurrent(
                        commandSequence,
                        withoutDataSaverForEntry =
                            intent.getStringExtra(AudioServiceBridge.EXTRA_ENTRY_ID) ?: return,
                    )
                AudioServiceBridge.ACTION_STREAM_CURRENT ->
                    retryCurrent(commandSequence, stream = true)
                AudioServiceBridge.ACTION_PLAY_DOWNLOADED_CURRENT ->
                    retryCurrent(commandSequence, playDownloaded = true)
                AudioServiceBridge.ACTION_SEEK ->
                    seekToMillis(
                        if (intent.hasExtra(AudioServiceBridge.EXTRA_POSITION_MILLIS)) {
                            intent.getLongExtra(AudioServiceBridge.EXTRA_POSITION_MILLIS, 0L)
                        } else {
                            intent
                                .getLongExtra(AudioServiceBridge.EXTRA_POSITION, 0L)
                                .coerceIn(0L, Long.MAX_VALUE / 1_000L) * 1_000L
                        }
                    )
                AudioServiceBridge.ACTION_REMOVE_QUEUE ->
                    removeQueue(
                        intent.getStringExtra(AudioServiceBridge.EXTRA_ENTRY_ID),
                        commandSequence,
                    )
                AudioServiceBridge.ACTION_REORDER_QUEUE ->
                    reorderQueue(
                        intent.getIntExtra(AudioServiceBridge.EXTRA_FROM, -1),
                        intent.getIntExtra(AudioServiceBridge.EXTRA_TO, -1),
                    )
                AudioServiceBridge.ACTION_CLEAR_QUEUE -> clearQueue(commandSequence)
                AudioServiceBridge.ACTION_PAUSE_FOR_VIDEO ->
                    pauseForVideoAndDetach(
                        intent.getStringExtra(AudioServiceBridge.EXTRA_COMMAND_ID),
                        commandSequence,
                    )
                AudioServiceBridge.ACTION_UPDATE_FAVORITE ->
                    updateFavorite(
                        intent.getStringExtra(AudioServiceBridge.EXTRA_ITEM_ID),
                        intent.getBooleanExtra(AudioServiceBridge.EXTRA_FAVORITE, false),
                    )
                AudioServiceBridge.ACTION_RESTORE -> ensureRestored(commandSequence)
                null -> Unit
                else -> Unit
            }
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Throwable) {
            AudioServiceBridge.complete(
                intent.getStringExtra(AudioServiceBridge.EXTRA_COMMAND_ID),
                AudioCommandResult.Failed(error.message ?: "Audio command failed"),
            )
        }
    }

    private suspend fun suspendRemoteMusicForWifi() {
        queueCommandMutex.withLock {
            if (
                resolvedAudioSource !is ResolvedPlaybackSource.Remote ||
                    streamingNetworkPolicy.allowsStreaming()
            )
                return@withLock
            val entry = currentState.currentEntry ?: return@withLock
            val position = recoveryPositionMs(entry.entryId)
            transactionController.invalidate()
            audioAccessRefreshJob?.cancel()
            audioAccessRefreshJob = null
            activePlayerGeneration = null
            loadingCurrent = false
            suppressEnded = true
            lastAutoplay = false
            lastKnownPositionMs = position
            lastKnownPositionEntryId = entry.entryId
            player.stop()
            player.clearMediaItems()
            releaseResolvedSource()
            activeAudioSource = null
            currentState =
                currentState.copy(
                    isPlaying = false,
                    isLoading = false,
                    positionSeconds = position / 1_000L,
                    positionMillis = position,
                    error = getString(R.string.wifi_streaming_required),
                    dataSaverUnavailable = false,
                )
            publishAudioState()
        }
        persistSnapshot()
    }

    private fun observeOfflineAudioPolicy() {
        if (!OfflineRuntime.ENABLED) return
        serviceScope.launch {
            combine(
                    offline.connection.state,
                    sessionStore.session,
                    offline.database.offline().profiles(),
                ) { policy, _, _ ->
                    policy
                }
                .collect { policy ->
                    if (!policy.initialized || currentState.queue.isEmpty()) return@collect
                    val identity = currentQueueIdentity()
                    if (
                        identity?.profile != null &&
                            playerScope == audioQueueScope(identity.serverUrl, identity.userId)
                    ) {
                        playerScope = identity.scope
                        persistSnapshot()
                    }
                    val switched = identity?.scope != playerScope
                    val remoteBlocked =
                        policy.mode == ConnectionMode.OFFLINE &&
                            resolvedAudioSource is ResolvedPlaybackSource.Remote
                    if (!switched && !remoteBlocked) return@collect
                    queueCommandMutex.withLock {
                        transactionController.invalidate()
                        audioAccessRefreshJob?.cancel()
                        restoreValidationJob?.cancel()
                        loadingCurrent = false
                        suppressEnded = true
                        lastAutoplay = false
                        streamEntryId = null
                        player.stop()
                        player.clearMediaItems()
                        releaseResolvedSource()
                        activeAudioSource = null
                        currentState =
                            if (switched) AudioPlayerState()
                            else
                                currentState.copy(
                                    isPlaying = false,
                                    isLoading = false,
                                    error = getString(R.string.offline_stream_paused),
                                )
                        if (switched) playerScope = null
                        publishAudioState()
                    }
                }
        }
    }

    private suspend fun currentQueueIdentity(): AudioQueueIdentity? {
        val session = sessionStore.session.first()
        if (!OfflineRuntime.ENABLED) return session?.let(AudioQueueIdentity::online)
        val policy = offline.connection.state.first { it.initialized }
        val identity = offline.audio.identity(policy.profile, session)
        return identity?.takeIf { policy.mode != ConnectionMode.OFFLINE || it.profile != null }
    }

    private suspend fun loadQueueSnapshot(identity: AudioQueueIdentity): AudioQueueSnapshot? {
        if (identity.profile != null) {
            offline.audio.restore(identity)?.let {
                return it
            }
        }
        if (identity.session == null) return null
        val snapshot =
            sessionStore
                .loadAudioQueueSnapshot(identity.serverUrl, identity.userId)
                ?.takeIf(identity::owns)
        if (snapshot != null && identity.profile != null) offline.audio.save(identity, snapshot)
        return snapshot
    }

    private suspend fun saveQueueSnapshot(
        identity: AudioQueueIdentity,
        snapshot: AudioQueueSnapshot,
    ) {
        if (identity.profile != null) offline.audio.save(identity, snapshot)
        else sessionStore.saveAudioQueueSnapshot(snapshot)
    }

    private fun releaseResolvedSource() {
        activeAudioStreamingPolicy = null
        resolvedAudioSource?.close()
        resolvedAudioSource = null
        localAudioSelectionGeneration = null
        if (::player.isInitialized)
            player.trackSelectionParameters =
                player.trackSelectionParameters
                    .buildUpon()
                    .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                    .build()
    }

    private suspend fun ensureRestored(commandSequence: Long) = restoreMutex.withLock {
        restoreForCurrentAccount(commandSequence)
    }

    /**
     * Restores the local queue first. Catalog revalidation is deliberately detached from the
     * command path so a cold start cannot delay the first explicit album selection.
     */
    private suspend fun restoreForCurrentAccount(commandSequence: Long) {
        val account = currentQueueIdentity()
        mediaArtworkSession = account?.session
        val scope = account?.let(::accountScope)
        val snapshot = account?.let { loadQueueSnapshot(it) }

        var restoreGeneration: Long? = null
        val shouldReset = queueCommandMutex.withLock {
            if (!transactionController.acceptsCommand(commandSequence)) {
                false
            } else if (scope == playerScope && account != null && currentState.queue.isNotEmpty()) {
                false
            } else {
                persistenceEpoch += 1L
                persistJob?.cancel()
                restoreValidationJob?.cancel()
                autoAdoptionJob?.cancel()
                autoAdoptionJob = null
                transactionController.invalidate()
                restoreGeneration = transactionController.currentGeneration()
                suppressEnded = true
                loadingCurrent = false
                activeAudioSource = null
                player.stop()
                player.clearMediaItems()
                releaseResolvedSource()
                retryEntryId = null
                currentState = AudioPlayerState()
                rememberPosition(null, 0L)
                playerScope = scope
                publishAudioState()
                true
            }
        }
        if (!shouldReset || account == null) return

        var restoredGeneration: Long? = null
        if (snapshot != null && snapshot.entries.isNotEmpty()) {
            queueCommandMutex.withLock {
                if (
                    transactionController.currentGeneration() == restoreGeneration &&
                        currentState.queue.isEmpty() &&
                        playerScope == scope
                ) {
                    currentState = snapshot.toPlayerState()
                    rememberPosition(
                        currentState.currentEntry?.entryId,
                        currentState.positionMillis,
                    )
                    publishAudioState()
                    restoredGeneration = checkNotNull(restoreGeneration)
                }
            }
        }
        restoreAudioPreferences()
        val shouldRevalidate =
            if (snapshot != null && snapshot.entries.isNotEmpty() && restoredGeneration != null) {
                queueCommandMutex.withLock {
                    transactionController.currentGeneration() == restoredGeneration &&
                        currentState.queue.map { it.entryId } == snapshot.entries.map { it.entryId }
                }
            } else {
                false
            }
        if (shouldRevalidate && account.profile == null && account.session != null) {
            scheduleQueueRevalidation(
                account.session,
                checkNotNull(snapshot),
                checkNotNull(restoredGeneration),
            )
        }
    }

    private fun scheduleQueueRevalidation(
        account: AuthSession,
        snapshot: AudioQueueSnapshot,
        restoreGeneration: Long,
    ) {
        restoreValidationJob?.cancel()
        restoreValidationJob = serviceScope.launch {
            val validated = revalidateQueue(account, snapshot)
            if (validated == null || validated.entries.isEmpty()) {
                val shouldClear = queueCommandMutex.withLock {
                    transactionController.currentGeneration() == restoreGeneration &&
                        currentState.queue.map { it.entryId } == snapshot.entries.map { it.entryId }
                }
                if (shouldClear) clearPersistedSnapshot(account)
                return@launch
            }
            queueCommandMutex.withLock {
                if (
                    transactionController.currentGeneration() != restoreGeneration ||
                        currentState.queue.isEmpty() ||
                        currentState.queue.map { it.entryId } != snapshot.entries.map { it.entryId }
                ) {
                    return@withLock
                }
                currentState =
                    currentState.copy(
                        queue = validated.entries,
                        currentIndex = validated.currentIndex,
                        playedEntryIds = validated.playedEntryIds,
                    )
                publishAudioState()
                persistSnapshot()
            }
        }
    }

    private suspend fun restoreAudioPreferences() {
        // Android's media stream volume is the only volume authority. Ignore
        // legacy app-local gain/mute values so an old saved mute cannot silence
        // playback after the in-app volume control has been removed.
        queueCommandMutex.withLock {
            // Queue snapshots can lag a just-toggled setting. The dedicated device-local
            // preferences remain authoritative even when a queue is restored.
            val shuffle = sessionStore.audioShuffle.first()
            val repeatMode = sessionStore.audioRepeatMode.first()
            player.volume = 1f
            currentState =
                currentState.copy(
                    volume = 1f,
                    muted = false,
                    shuffle = shuffle,
                    repeatMode = repeatMode,
                )
            publishAudioState()
        }
    }

    private suspend fun revalidateQueue(
        account: AuthSession,
        snapshot: AudioQueueSnapshot,
    ): AudioQueueSnapshot? {
        val retained = mutableListOf<AudioQueueEntry>()
        for (entry in snapshot.entries) {
            val refreshed =
                try {
                    repository.catalogItem(account, entry.track.id)
                } catch (error: CatalogException) {
                    when {
                        error.statusCode == 404 -> null
                        error.statusCode == 401 -> {
                            repository.clearSessionIfCurrent(account)
                            entry.track
                        }
                        else -> entry.track
                    }
                } catch (error: kotlinx.coroutines.CancellationException) {
                    throw error
                } catch (_: Throwable) {
                    // A transient outage must not destroy a recoverable local queue.
                    entry.track
                }
            if (refreshed != null) retained += entry.copy(track = refreshed)
        }
        if (retained.isEmpty()) return null
        val currentEntryId = snapshot.entries.getOrNull(snapshot.currentIndex)?.entryId
        val currentIndex =
            retained
                .indexOfFirst { it.entryId == currentEntryId }
                .let { index ->
                    if (index >= 0) index else snapshot.currentIndex.coerceIn(0, retained.lastIndex)
                }
        val retainedIds = retained.mapTo(mutableSetOf()) { it.entryId }
        return snapshot.copy(
            entries = retained,
            currentIndex = currentIndex,
            playedEntryIds = snapshot.playedEntryIds.intersect(retainedIds),
        )
    }

    private suspend fun replaceQueue(
        encoded: String,
        commandSequence: Long,
        startPositionMs: Long = 0L,
    ) {
        val snapshot = parseSnapshot(encoded) ?: return
        // The first explicit play can arrive before the coordinator's startup restore finishes.
        // Load saved player modes before applying a newly-created queue snapshot with defaults.
        ensureRestored(commandSequence)
        val account = currentQueueIdentity() ?: return
        if (!snapshotBelongsTo(snapshot, account)) return
        mediaArtworkSession = account.session
        val entryId = snapshot.entries.getOrNull(snapshot.currentIndex)?.entryId ?: return
        val positionMs = startPositionMs.coerceAtLeast(0L)
        var request: PlaybackRequest? = null
        queueCommandMutex.withLock {
            val accepted =
                acceptPlaybackSelection(
                    commandSequence = commandSequence,
                    entryId = entryId,
                    autoPlay = true,
                    positionMs = positionMs,
                )
            if (accepted == null) return@withLock
            request = accepted
            sessionDetached = false
            playerScope = accountScope(account)
            loadingCurrent = true
            // A normal Play/track selection carries default values in its queue snapshot. Keep
            // the device-local modes already active in the service; an explicit Shuffle action
            // can turn shuffle on for the new queue.
            val shuffle = snapshot.shuffle || currentState.shuffle
            val repeatMode = currentState.repeatMode
            // An explicit queue selection starts at its requested position (normally zero); it
            // never inherits the previous track's position or a stale snapshot position.
            currentState =
                snapshot
                    .copy(shuffle = shuffle, repeatMode = repeatMode)
                    .toPlayerState()
                    .copy(
                        positionSeconds = positionMs / 1_000L,
                        positionMillis = positionMs,
                        positionUpdatedAtElapsedRealtime = SystemClock.elapsedRealtime(),
                        durationSeconds = 0L,
                        isPlaying = false,
                        isLoading = true,
                        error = null,
                    )
            rememberPosition(currentState.currentEntry?.entryId, positionMs)
            suppressEnded = true
            activeAudioSource = null
            player.stop()
            player.clearMediaItems()
            releaseResolvedSource()
            retryEntryId = null
            lastAutoplay = true
            Log.i(
                AUDIO_TAG,
                "audio selection accepted generation=${accepted.generation} sequence=$commandSequence entry=$entryId",
            )
            publishAudioState()
            sessionStore.saveAudioShuffle(shuffle)
            sessionStore.saveAudioRepeatMode(repeatMode)
        }
        val accepted = request ?: return
        persistSnapshot()
        launchLoad(accepted)
    }

    private suspend fun addQueue(encoded: String) {
        val snapshot = parseSnapshot(encoded) ?: return
        val additions = snapshot.entries
        if (additions.isEmpty()) return
        val account = currentQueueIdentity() ?: return
        if (!snapshotBelongsTo(snapshot, account)) return
        queueCommandMutex.withLock {
            val wasEmpty = currentState.queue.isEmpty()
            val merged = (currentState.queue + additions).distinctBy { it.entryId }
            currentState =
                currentState.copy(
                    queue = merged,
                    currentIndex =
                        if (wasEmpty) 0
                        else currentState.currentIndex.coerceIn(0, merged.lastIndex),
                    playedEntryIds =
                        currentState.playedEntryIds.intersect(merged.map { it.entryId }.toSet()),
                    error = null,
                )
            publishPlayerState()
        }
        persistSnapshot()
    }

    private suspend fun seedQueueIfEmpty(encoded: String) {
        val snapshot = parseSnapshot(encoded) ?: return
        val account = currentQueueIdentity() ?: return
        if (!snapshotBelongsTo(snapshot, account) || snapshot.entries.isEmpty()) return
        queueCommandMutex.withLock {
            if (currentState.queue.isNotEmpty()) return@withLock
            playerScope = accountScope(account)
            currentState = snapshot.toPlayerState()
            rememberPosition(
                currentState.currentEntry?.entryId,
                currentState.positionMillis,
            )
            publishAudioState()
        }
    }

    private suspend fun togglePlayback() {
        var progress: ProgressSample? = null
        var request: PlaybackRequest? = null
        var shouldPersist = false
        queueCommandMutex.withLock {
            if (currentState.queue.isEmpty() || loadingCurrent) return@withLock
            if (player.isPlaying) {
                lastAutoplay = false
                progress = captureProgressSample(paused = true)
                player.pause()
                publishPlayerState()
                shouldPersist = true
            } else {
                lastAutoplay = true
                val entry = currentState.currentEntry ?: return@withLock
                if (
                    player.currentMediaItem == null ||
                        player.playerError != null ||
                        player.playbackState == Player.STATE_ENDED
                ) {
                    val position =
                        if (player.playbackState == Player.STATE_ENDED) 0L
                        else recoveryPositionMs(entry.entryId)
                    request =
                        acceptPlaybackSelection(
                            commandSequence = 0L,
                            entryId = entry.entryId,
                            autoPlay = true,
                            positionMs = position,
                        )
                    if (request == null) return@withLock
                    loadingCurrent = true
                    activeAudioSource = null
                    suppressEnded = true
                    player.stop()
                    player.clearMediaItems()
                    releaseResolvedSource()
                    currentState =
                        currentState.copy(isLoading = true, error = null, isPlaying = false)
                    publishAudioState()
                } else {
                    playAudio()
                    publishPlayerState()
                }
            }
        }
        progress?.let(::enqueueProgress)
        if (shouldPersist) persistSnapshot()
        request?.let(::launchLoad)
    }

    private fun playAudio() {
        com.zenstream.zenstreammobile.VideoPlaybackSessions.close()
        player.play()
    }

    private suspend fun setSessionPlayback(playWhenReady: Boolean) {
        if (playWhenReady) {
            var shouldStart = false
            queueCommandMutex.withLock {
                if (currentState.queue.isEmpty()) return@withLock
                lastAutoplay = true
                if (loadingCurrent) {
                    publishAudioState()
                    return
                }
                if (player.isPlaying) publishPlayerState() else shouldStart = true
            }
            if (shouldStart) togglePlayback()
            return
        }

        var progress: ProgressSample? = null
        queueCommandMutex.withLock {
            if (currentState.queue.isEmpty()) return@withLock
            lastAutoplay = false
            progress = captureProgressSample(paused = true)
            player.pause()
            currentState = currentState.copy(isPlaying = false)
            publishPlayerState()
        }
        progress?.let(::enqueueProgress)
        persistSnapshot()
    }

    private suspend fun handleSessionSeek(
        mediaItemIndex: Int,
        positionMs: Long,
        seekCommand: Int,
    ) {
        when (seekCommand) {
            Player.COMMAND_SEEK_TO_NEXT,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> advance(force = false, commandSequence = 0L)
            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> previous(commandSequence = 0L)
            Player.COMMAND_SEEK_TO_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_DEFAULT_POSITION -> {
                val entryId = queueCommandMutex.withLock {
                    val index =
                        if (
                            seekCommand == Player.COMMAND_SEEK_TO_DEFAULT_POSITION &&
                                mediaItemIndex == C.INDEX_UNSET
                        ) {
                            currentState.currentIndex
                        } else {
                            mediaItemIndex
                        }
                    currentState.queue.getOrNull(index)?.entryId
                }
                if (entryId != null) {
                    playQueueEntry(
                        entryId,
                        commandSequence = 0L,
                        startPositionMs =
                            if (seekCommand == Player.COMMAND_SEEK_TO_DEFAULT_POSITION) 0L
                            else positionMs.takeUnless { it == C.TIME_UNSET }?.coerceAtLeast(0L),
                    )
                }
            }
            Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM -> seekToMilliseconds(positionMs)
            Player.COMMAND_SEEK_BACK -> player.seekBack()
            Player.COMMAND_SEEK_FORWARD -> player.seekForward()
        }
    }

    private suspend fun seekToMilliseconds(positionMs: Long) {
        val position = positionMs.coerceAtLeast(0L)
        queueCommandMutex.withLock {
            if (loadingCurrent || currentState.currentEntry == null) return@withLock
            player.seekTo(position)
            rememberPosition(currentState.currentEntry?.entryId, position)
            currentState =
                currentState.copy(
                    positionSeconds = position / 1_000L,
                    positionMillis = position,
                    positionUpdatedAtElapsedRealtime = SystemClock.elapsedRealtime(),
                )
            publishPlayerState()
        }
        persistSnapshot()
    }

    private suspend fun retryCurrent(
        commandSequence: Long,
        stream: Boolean = false,
        playDownloaded: Boolean = false,
        withoutDataSaverForEntry: String? = null,
    ) {
        var request: PlaybackRequest? = null
        queueCommandMutex.withLock {
            val entry = currentState.currentEntry ?: return@withLock
            if (
                withoutDataSaverForEntry != null &&
                    (withoutDataSaverForEntry != entry.entryId ||
                        !currentState.dataSaverUnavailable ||
                        currentState.error == null)
            )
                return@withLock
            val previousStreamEntryId = streamEntryId
            streamEntryId =
                streamEntryIdAfterRetry(
                    currentStreamEntryId = streamEntryId,
                    currentEntryId = entry.entryId,
                    stream = stream,
                    playDownloaded = playDownloaded,
                )
            val resumePositionMs = recoveryPositionMs(entry.entryId)
            request =
                acceptPlaybackSelection(
                    commandSequence = commandSequence,
                    entryId = entry.entryId,
                    autoPlay = true,
                    positionMs = resumePositionMs,
                    audioStreamingPolicy =
                        AudioStreamingPolicy.STANDARD.takeIf { withoutDataSaverForEntry != null },
                )
            if (request == null) {
                streamEntryId = previousStreamEntryId
                return@withLock
            }
            retryEntryId = null
            suppressEnded = true
            loadingCurrent = true
            activeAudioSource = null
            player.stop()
            player.clearMediaItems()
            releaseResolvedSource()
            currentState = currentState.copy(isLoading = true, error = null, isPlaying = false)
            publishAudioState()
        }
        request?.let(::launchLoad)
    }

    private fun launchLoad(request: PlaybackRequest) {
        val job =
            serviceScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                val runningJob = kotlinx.coroutines.currentCoroutineContext()[Job]
                try {
                    loadCurrent(request)
                } catch (error: kotlinx.coroutines.CancellationException) {
                    Log.i(
                        AUDIO_TAG,
                        "audio load cancelled generation=${request.generation} entry=${request.entryId}",
                    )
                    throw error
                } finally {
                    runningJob?.let(transactionController::clearLoad)
                }
            }
        transactionController.registerLoad(job)
        job.start()
    }

    private suspend fun loadCurrent(request: PlaybackRequest) {
        val entry =
            queueCommandMutex.withLock {
                currentState.currentEntry?.takeIf {
                    it.entryId == request.entryId &&
                        transactionController.isCurrent(request, it.entryId)
                }
            } ?: return
        val identity = currentQueueIdentity()
        if (identity == null) {
            queueCommandMutex.withLock {
                if (transactionController.isCurrent(request, currentState.currentEntry?.entryId)) {
                    loadingCurrent = false
                    currentState =
                        currentState.copy(
                            isLoading = false,
                            error = "Sign in to play music",
                        )
                    publishAudioState()
                }
            }
            return
        }
        val account = identity.session
        mediaArtworkSession = account
        queueCommandMutex.withLock {
            if (!transactionController.isCurrent(request, currentState.currentEntry?.entryId)) {
                return@withLock
            }
            loadingCurrent = true
            currentState =
                currentState.copy(
                    isLoading = true,
                    error = null,
                    positionUpdatedAtElapsedRealtime = 0L,
                )
            publishAudioState()
        }
        if (!transactionController.isCurrent(request, currentState.currentEntry?.entryId)) return

        var pendingSource: ResolvedPlaybackSource? = null
        var selectedStreamingPolicy: AudioStreamingPolicy? = null
        try {
            Log.i(
                AUDIO_TAG,
                "audio negotiation start generation=${request.generation} entry=${request.entryId}",
            )
            val requestedPositionMs = request.positionMs.coerceAtLeast(0L)
            val playbackOptions =
                PlaybackOptions(
                    engine = PlayerEngine.MEDIA3,
                    startPositionSeconds = requestedPositionMs / 1_000.0,
                )
            val source =
                repository.resolvePlayback(
                    account,
                    entry.track.id,
                    playbackOptions,
                    preference =
                        if (request.stream)
                            com.zenstream.zenstreammobile.offline.PlaybackSourcePreference.STREAM
                        else if (currentState.offlineOnly)
                            com.zenstream.zenstreammobile.offline.PlaybackSourcePreference
                                .DOWNLOAD_ONLY
                        else
                            com.zenstream.zenstreammobile.offline.PlaybackSourcePreference
                                .PREFER_DOWNLOAD,
                    profileId = identity.profile?.id,
                    prepareRemoteOptions = { remoteAccount, options ->
                        val settings = sessionStore.mobileStreamingSettings.first()
                        streamingNetworkPolicy.settings = settings
                        streamingNetworkPolicy.requireStreamingAllowed()
                        val network = streamingNetworkPolicy.current()
                        val cellular = network.transport == StreamingTransport.CELLULAR
                        val previous = request.audioStreamingPolicy
                        val policy =
                            previous
                                ?: if (cellular) {
                                    mobileMusicSelection(settings.music, network.downstreamKbps)
                                } else {
                                    val enabled = sessionStore.meteredAudioDataSaver.first()
                                    selectAudioStreamingPolicy(
                                        enabled,
                                        currentAudioNetworkMetering(),
                                    )
                                }
                        selectedStreamingPolicy = policy
                        if (policy.profile != null) {
                            val selected =
                                supportedMusicSelection(
                                    policy,
                                    advertisedAudioProfiles(remoteAccount),
                                    automatic =
                                        previous == null &&
                                            cellular &&
                                            settings.music == MobileMusicQuality.AUTO,
                                )
                            selectedStreamingPolicy = selected
                            val latest = sessionStore.session.first()
                            if (
                                latest?.serverUrl != remoteAccount.serverUrl ||
                                    latest.userId != remoteAccount.userId ||
                                    !transactionController.isCurrent(
                                        request,
                                        currentState.currentEntry?.entryId,
                                    )
                            )
                                throw kotlinx.coroutines.CancellationException(
                                    "Audio selection changed"
                                )
                            OfflineNetworkPolicy.requireNetwork()
                            streamingNetworkPolicy.requireStreamingAllowed()
                            options.copy(audioStreamingProfile = selected.profile)
                        } else options
                    },
                )
            pendingSource = source
            val data = source.data
            Log.i(
                AUDIO_TAG,
                "audio negotiation end generation=${request.generation} entry=${request.entryId}",
            )
            if (source is ResolvedPlaybackSource.Remote) {
                streamingNetworkPolicy.requireStreamingAllowed()
            }
            if (selectedStreamingPolicy?.profile != null) {
                val latest = sessionStore.session.first()
                if (latest?.serverUrl != account?.serverUrl || latest?.userId != account?.userId)
                    return
                OfflineNetworkPolicy.requireNetwork()
            }
            if (!transactionController.isCurrent(request, currentState.currentEntry?.entryId))
                return
            val url = source.uri
            httpFactory.setDefaultRequestProperties(
                if (source is ResolvedPlaybackSource.Remote && account != null)
                    mapOf("Authorization" to "Bearer ${account.token}")
                else emptyMap()
            )
            val localArtwork =
                if (source is ResolvedPlaybackSource.Local)
                    localArtworkUri(source.profile.id, entry.track)
                else null
            val durationSeconds =
                data.durationSeconds ?: data.source.durationSeconds ?: entry.track.durationSeconds
            val audioStream =
                if (source is ResolvedPlaybackSource.Local)
                    data.audioTracks.getOrNull(
                        com.zenstream.zenstreammobile.offline.downloadedAudioOrdinal(
                            data,
                            JSONObject(source.asset.descriptor),
                        )
                    )
                else
                    (data.audioTracks + data.source.mediaStreams).firstOrNull {
                        it.type.equals("audio", ignoreCase = true)
                    }
            val dataSaverTranscode = data.audioStreamingProfile != null && data.transport == "hls"
            val sourceFormat =
                if (dataSaverTranscode) "aac"
                else
                    (data.source.container ?: data.mimeType)
                        ?.substringBefore(',')
                        ?.substringBefore(';')
                        ?.trim()
                        ?.takeIf(String::isNotBlank)
            val normalizedSource =
                normalizeAudioSource(
                    url = url,
                    mimeType = data.mimeType,
                    mode = data.mode,
                    sessionId = data.sessionId,
                    durationSeconds = durationSeconds,
                    expiresAt = data.expiresAt,
                    transport = data.transport,
                )
            val mediaItem =
                MediaItem.Builder()
                    .setMediaId("zenstream:queue:${entry.entryId}")
                    .setUri(Uri.parse(url))
                    .apply { normalizedSource.mimeType?.let(::setMimeType) }
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(entry.track.name)
                            .setArtist(primaryArtist(entry.track))
                            .setAlbumTitle(entry.track.album)
                            .setDisplayTitle(entry.track.name)
                            .apply {
                                (localArtwork
                                        ?: if (source is ResolvedPlaybackSource.Remote)
                                            authenticatedArtworkUri(entry.track, account)
                                        else null)
                                    ?.let {
                                        setArtworkUri(it)
                                    }
                            }
                            .build()
                    )
                    .build()

            var mediaApplied = false
            var shouldPlay = false
            queueCommandMutex.withLock {
                if (!transactionController.isCurrent(request, currentState.currentEntry?.entryId)) {
                    return@withLock
                }
                activeAudioSource = normalizedSource
                releaseResolvedSource()
                resolvedAudioSource = source
                activeAudioStreamingPolicy = selectedStreamingPolicy
                localAudioOrdinal =
                    if (source is ResolvedPlaybackSource.Local)
                        com.zenstream.zenstreammobile.offline.downloadedAudioOrdinal(
                            data,
                            JSONObject(source.asset.descriptor),
                        )
                    else 0
                localAudioSelectionGeneration = null
                pendingSource = null
                activePlayerGeneration = request.generation
                audioDiagnostics.sourceSelected(normalizedSource)
                player.volume = 1f
                player.setMediaSource(mediaSourceFactory.createMediaSource(mediaItem))
                suppressEnded = false
                firstPlayingGeneration = null
                Log.i(
                    AUDIO_TAG,
                    "audio media prepare generation=${request.generation} entry=${request.entryId}",
                )
                // Explicitly apply the requested start for every prepare, including zero. This
                // prevents a reused ExoPlayer instance from retaining the previous period's
                // position.
                player.prepare()
                // Media3 can report a synchronous prepare error. That callback may invalidate
                // this generation before prepare() returns, so do not let the stale request
                // finish mutating state or starting playback.
                if (!transactionController.isCurrent(request, currentState.currentEntry?.entryId)) {
                    return@withLock
                }
                player.seekTo(requestedPositionMs)
                rememberPosition(entry.entryId, requestedPositionMs)
                loadingCurrent = player.playbackState != Player.STATE_READY
                currentState = markQueueEntryPlayed(currentState, entry.entryId) ?: currentState
                currentState =
                    currentState.copy(
                        positionSeconds = requestedPositionMs / 1_000L,
                        positionMillis = requestedPositionMs,
                        positionUpdatedAtElapsedRealtime = SystemClock.elapsedRealtime(),
                        // Readiness is authoritative. The listener clears this only at READY.
                        isLoading = loadingCurrent,
                        error = null,
                        durationSeconds = durationSeconds?.toLong()?.coerceAtLeast(0L) ?: 0L,
                        sourceFormat = sourceFormat,
                        sourceBitrate =
                            data.audioTargetBitrate ?: audioStream?.bitrate ?: data.source.bitrate,
                        sourceSampleRate =
                            audioStream?.sampleRate.takeUnless { dataSaverTranscode },
                        playbackMode = data.mode,
                    )
                shouldPlay = lastAutoplay
                if (shouldPlay) playAudio()
                if (!transactionController.isCurrent(request, currentState.currentEntry?.entryId)) {
                    return@withLock
                }
                mediaApplied = true
                Log.i(
                    AUDIO_TAG,
                    "audio player play generation=${request.generation} entry=${request.entryId} loading=$loadingCurrent",
                )
                publishAudioState()
            }
            if (
                !mediaApplied ||
                    !transactionController.isCurrent(request, currentState.currentEntry?.entryId)
            ) {
                return
            }
            persistSnapshot()
            if (source is ResolvedPlaybackSource.Remote && account != null) {
                // Telemetry cannot delay or fail playback.
                if (shouldPlay) launchPlayStart(account, entry, request.generation)
                startAudioAccessRefresh(account, entry, request, data)
            } else if (source is ResolvedPlaybackSource.Local && shouldPlay) {
                launchOfflinePlayStart(source.profile.id, entry, request.generation)
            }
        } catch (error: Throwable) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            if (!transactionController.isCurrent(request, currentState.currentEntry?.entryId))
                return
            if (
                request.automatic &&
                    error is com.zenstream.zenstreammobile.offline.LocalPlaybackUnavailable
            ) {
                unavailableAutomaticEntries.add(entry.entryId)
                if (unavailableAutomaticEntries.size < currentState.queue.size) {
                    currentState =
                        (markQueueEntryPlayed(currentState, entry.entryId) ?: currentState).copy(
                            notice = getString(R.string.offline_audio_skipped, entry.track.name)
                        )
                    publishAudioState()
                    serviceScope.launch {
                        advance(force = true, commandSequence = 0L, automatic = true)
                    }
                    return
                }
            }
            val status = error.catalogStatusCode
            val dataSaverUnavailable =
                error is AudioDataSaverUnavailable ||
                    selectedStreamingPolicy?.profile != null && status in setOf(400, 409, 429, 503)
            if (status == 401 && account != null) repository.clearSessionIfCurrent(account)
            audioAccessRefreshJob?.cancel()
            audioAccessRefreshJob = null
            queueCommandMutex.withLock {
                if (!transactionController.isCurrent(request, currentState.currentEntry?.entryId)) {
                    return@withLock
                }
                loadingCurrent = false
                activeAudioSource = null
                activePlayerGeneration = null
                currentState =
                    currentState.copy(
                        isLoading = false,
                        error =
                            when {
                                error is WifiStreamingRequired ->
                                    getString(R.string.wifi_streaming_required)
                                dataSaverUnavailable ->
                                    getString(R.string.audio_data_saver_unavailable)
                                else -> error.message ?: "Audio could not be played"
                            },
                        dataSaverUnavailable = dataSaverUnavailable,
                    )
                player.pause()
                player.clearMediaItems()
                releaseResolvedSource()
                publishAudioState()
            }
        } finally {
            pendingSource?.close()
        }
    }

    private fun currentAudioNetworkMetering(): AudioNetworkMetering {
        val connectivity =
            getSystemService(ConnectivityManager::class.java) ?: return AudioNetworkMetering.UNKNOWN
        val active = connectivity.activeNetwork ?: return AudioNetworkMetering.UNKNOWN
        val capabilities =
            connectivity.getNetworkCapabilities(active) ?: return AudioNetworkMetering.UNKNOWN
        return if (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) {
            AudioNetworkMetering.UNMETERED
        } else AudioNetworkMetering.METERED
    }

    private suspend fun advertisedAudioProfiles(account: AuthSession): Set<String> {
        val scope = accountScope(account)
        val now = SystemClock.elapsedRealtime()
        audioProfileCapabilities?.let { (cachedScope, expiresAt, profiles) ->
            if (cachedScope == scope && now < expiresAt) return profiles
        }
        val profiles =
            try {
                repository.audioStreamingProfiles(account)
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                throw AudioDataSaverUnavailable(error)
            }
        audioProfileCapabilities = Triple(scope, now + DATA_SAVER_CAPABILITY_TTL_MILLIS, profiles)
        return profiles
    }

    private fun startAudioAccessRefresh(
        account: AuthSession,
        entry: AudioQueueEntry,
        request: PlaybackRequest,
        data: com.zenstream.zenstreammobile.model.PlaybackData,
    ) {
        audioAccessRefreshJob?.cancel()
        val sourceId = data.source.id ?: return
        var expiresInSeconds = data.accessExpiresIn ?: return
        audioAccessRefreshJob = serviceScope.launch {
            while (true) {
                delay((expiresInSeconds * 1_000L - 60_000L).coerceAtLeast(30_000L))
                if (!transactionController.isCurrent(request, currentState.currentEntry?.entryId)) {
                    return@launch
                }
                val refreshed =
                    try {
                        repository.refreshPlaybackAccess(
                            account,
                            entry.track.id,
                            sourceId,
                            data.sessionId,
                            data.playbackAccessMode,
                            data.playbackLeaseToken,
                        )
                    } catch (error: kotlinx.coroutines.CancellationException) {
                        throw error
                    } catch (error: Throwable) {
                        Log.w(
                            AUDIO_TAG,
                            "audio access refresh failed entry=${entry.entryId} error=${error.message}",
                        )
                        delay(30_000L)
                        continue
                    }
                if (
                    isStablePlaybackLeaseRenewal(
                        data.playbackAccessMode,
                        refreshed.playbackAccessMode,
                    )
                ) {
                    expiresInSeconds = refreshed.expiresInSeconds
                    continue
                }
                val refreshedTicket = refreshed.ticket
                if (refreshedTicket.isNullOrBlank()) {
                    Log.w(AUDIO_TAG, "legacy audio access refresh returned no ticket")
                    delay(30_000L)
                    continue
                }
                val positionMs = observedPlayerPositionMs()
                val shouldPlay = player.isPlaying
                val nextUrl =
                    playbackUrlWithAccess(
                        account,
                        entry.track.id,
                        data.source,
                        refreshedTicket,
                    )
                val nextSource =
                    normalizeAudioSource(
                        url = nextUrl,
                        mimeType = data.mimeType,
                        mode = data.mode,
                        sessionId = data.sessionId,
                        durationSeconds = data.durationSeconds ?: data.source.durationSeconds,
                        expiresAt = data.expiresAt,
                        transport = data.transport,
                    )
                queueCommandMutex.withLock {
                    if (
                        !transactionController.isCurrent(
                            request,
                            currentState.currentEntry?.entryId,
                        )
                    ) {
                        return@withLock
                    }
                    activeAudioSource = nextSource
                    player.setMediaSource(
                        mediaSourceFactory.createMediaSource(
                            MediaItem.Builder()
                                .setMediaId("zenstream:queue:${entry.entryId}")
                                .setUri(Uri.parse(nextUrl))
                                .apply { nextSource.mimeType?.let(::setMimeType) }
                                .setMediaMetadata(
                                    player.currentMediaItem?.mediaMetadata ?: MediaMetadata.EMPTY
                                )
                                .build()
                        )
                    )
                    player.prepare()
                    player.seekTo(positionMs)
                    if (shouldPlay) playAudio() else player.pause()
                }
                expiresInSeconds = refreshed.expiresInSeconds
            }
        }
    }

    private fun launchPlayStart(
        account: AuthSession,
        entry: AudioQueueEntry,
        expectedGeneration: Long? = null,
    ) {
        serviceScope.launch {
            recordPlayStart(account, entry, expectedGeneration)
        }
    }

    private fun launchOfflinePlayStart(
        profileId: String,
        oldEntry: AudioQueueEntry,
        expectedGeneration: Long,
    ) {
        serviceScope.launch {
            var entry =
                queueCommandMutex.withLock {
                    currentState.currentEntry?.takeIf {
                        it.entryId == oldEntry.entryId &&
                            transactionController.currentGeneration() == expectedGeneration
                    }
                } ?: return@launch
            val instanceId = entry.playbackInstanceId ?: UUID.randomUUID().toString()
            if (entry.playbackInstanceId == null) {
                val assigned = queueCommandMutex.withLock {
                    if (
                        currentState.currentEntry?.entryId != entry.entryId ||
                            transactionController.currentGeneration() != expectedGeneration
                    ) {
                        false
                    } else {
                        currentState =
                            currentState.copy(
                                queue =
                                    currentState.queue.map { value ->
                                        if (value.entryId == entry.entryId)
                                            value.copy(playbackInstanceId = instanceId)
                                        else value
                                    }
                            )
                        entry = requireNotNull(currentState.currentEntry)
                        true
                    }
                }
                if (!assigned) return@launch
                persistSnapshot()
            }
            runCatching {
                    offline.playbackState.musicPlay(
                        profileId,
                        entry.track.id,
                        instanceId,
                        sessionStore.watchHistoryEnabled.first(),
                    )
                }
                .onFailure { error ->
                    if (error !is kotlinx.coroutines.CancellationException)
                        Log.w(AUDIO_TAG, "Offline audio play-start could not be queued", error)
                }
        }
    }

    private fun resetPlayStartId(entryId: String) {
        currentState =
            currentState.copy(
                queue =
                    currentState.queue.map { value ->
                        if (value.entryId == entryId) value.copy(playbackInstanceId = null)
                        else value
                    }
            )
    }

    private suspend fun recordPlayStart(
        account: AuthSession,
        oldEntry: AudioQueueEntry,
        expectedGeneration: Long? = null,
    ) {
        val entry =
            queueCommandMutex.withLock {
                currentState.currentEntry?.takeIf {
                    it.entryId == oldEntry.entryId &&
                        (expectedGeneration == null ||
                            transactionController.currentGeneration() == expectedGeneration)
                }
            } ?: return
        // Reuse a persisted idempotency key after a retry or process recreation.
        // The server treats repeated requests with that key as one play-start.
        val instanceId = entry.playbackInstanceId ?: UUID.randomUUID().toString()
        if (entry.playbackInstanceId == null) {
            var assigned = false
            queueCommandMutex.withLock {
                if (
                    currentState.currentEntry?.entryId != entry.entryId ||
                        (expectedGeneration != null &&
                            transactionController.currentGeneration() != expectedGeneration)
                ) {
                    return@withLock
                }
                currentState =
                    currentState.copy(
                        queue =
                            currentState.queue.map { value ->
                                if (value.entryId == entry.entryId)
                                    value.copy(playbackInstanceId = instanceId)
                                else value
                            }
                    )
                assigned = true
            }
            if (assigned) persistSnapshot()
        }
        repeat(PLAY_START_ATTEMPTS) { attempt ->
            try {
                repository.recordAudioPlayStart(account, entry.track.id, instanceId)
                return
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: CatalogException) {
                if (error.statusCode == 401) {
                    repository.clearSessionIfCurrent(account)
                    return
                }
                if (attempt == PLAY_START_ATTEMPTS - 1) {
                    Log.w(AUDIO_TAG, "Audio play-start telemetry failed", error)
                    return
                }
            } catch (error: Throwable) {
                if (attempt == PLAY_START_ATTEMPTS - 1) {
                    Log.w(AUDIO_TAG, "Audio play-start telemetry failed", error)
                    return
                }
            }
            delay(PLAY_START_RETRY_DELAY_MILLIS * (attempt + 1))
        }
    }

    private suspend fun playQueueEntry(
        entryId: String?,
        commandSequence: Long,
        startPositionMs: Long? = null,
    ) {
        if (entryId.isNullOrBlank()) return
        var request: PlaybackRequest? = null
        var progress: ProgressSample? = null
        var shouldPersist = false
        queueCommandMutex.withLock {
            val targetIndex = queueIndexForEntry(currentState.queue, entryId) ?: return@withLock
            val target = currentState.queue[targetIndex]
            if (target.entryId == currentState.currentEntry?.entryId) {
                if (loadingCurrent) return@withLock
                lastAutoplay = true
                if (
                    player.currentMediaItem == null ||
                        player.playerError != null ||
                        player.playbackState == Player.STATE_ENDED
                ) {
                    val position =
                        if (player.playbackState == Player.STATE_ENDED) 0L
                        else recoveryPositionMs(target.entryId)
                    request =
                        acceptPlaybackSelection(
                            commandSequence,
                            target.entryId,
                            autoPlay = true,
                            positionMs = startPositionMs ?: position,
                        )
                    if (request == null) return@withLock
                    resetPlayStartId(target.entryId)
                    loadingCurrent = true
                    activeAudioSource = null
                    suppressEnded = true
                    player.stop()
                    player.clearMediaItems()
                    releaseResolvedSource()
                    currentState =
                        currentState.copy(isLoading = true, isPlaying = false, error = null)
                    publishAudioState()
                } else {
                    startPositionMs?.let { position ->
                        player.seekTo(position)
                        rememberPosition(target.entryId, position)
                        if (position == 0L) resetPlayStartId(target.entryId)
                    }
                    playAudio()
                    publishPlayerState()
                }
                return@withLock
            }

            request =
                acceptPlaybackSelection(
                    commandSequence,
                    target.entryId,
                    autoPlay = true,
                    positionMs = startPositionMs ?: 0L,
                )
            if (request == null) return@withLock
            progress = captureProgressSample(paused = true)
            currentState =
                (selectQueueEntryForPlayback(currentState, target.entryId) ?: return@withLock).copy(
                    queue =
                        currentState.queue.map { value ->
                            if (value.entryId == target.entryId)
                                value.copy(playbackInstanceId = null)
                            else value
                        }
                )
            rememberPosition(target.entryId, startPositionMs ?: 0L)
            currentState =
                currentState.copy(
                    positionSeconds = (startPositionMs ?: 0L) / 1_000L,
                    positionMillis = startPositionMs ?: 0L,
                    positionUpdatedAtElapsedRealtime = SystemClock.elapsedRealtime(),
                    durationSeconds = 0L,
                    isPlaying = false,
                    isLoading = true,
                    error = null,
                    sourceFormat = null,
                    sourceBitrate = null,
                    sourceSampleRate = null,
                    playbackMode = null,
                )
            loadingCurrent = true
            activeAudioSource = null
            suppressEnded = true
            player.stop()
            player.clearMediaItems()
            releaseResolvedSource()
            retryEntryId = null
            lastAutoplay = true
            publishAudioState()
            shouldPersist = true
        }
        progress?.let(::enqueueProgress)
        if (shouldPersist) persistSnapshot()
        request?.let(::launchLoad)
    }

    private suspend fun advance(force: Boolean, commandSequence: Long, automatic: Boolean = false) {
        var request: PlaybackRequest? = null
        var progress: ProgressSample? = null
        var shouldPersist = false
        queueCommandMutex.withLock {
            if (currentState.queue.isEmpty()) return@withLock
            val selection = nextQueueSelection(currentState, force)
            if (selection == null) {
                if (!transactionController.invalidate(commandSequence)) return@withLock
                progress = captureProgressSample(paused = true)
                lastAutoplay = false
                loadingCurrent = false
                player.pause()
                player.seekTo(0L)
                rememberPosition(currentState.currentEntry?.entryId, 0L)
                currentState =
                    currentState.copy(isPlaying = false, isLoading = false, positionSeconds = 0L)
                publishPlayerState()
                shouldPersist = true
                return@withLock
            }
            val target = currentState.queue[selection.index]
            request =
                acceptPlaybackSelection(
                    commandSequence,
                    target.entryId,
                    autoPlay = true,
                    positionMs = 0L,
                    automatic = automatic,
                )
            if (request == null) return@withLock
            progress = captureProgressSample(paused = true)
            currentState =
                currentState.copy(
                    currentIndex = selection.index,
                    queue =
                        currentState.queue.map { value ->
                            if (value.entryId == target.entryId)
                                value.copy(playbackInstanceId = null)
                            else value
                        },
                    playedEntryIds = selection.playedEntryIds,
                    positionSeconds = 0L,
                    positionMillis = 0L,
                    positionUpdatedAtElapsedRealtime = SystemClock.elapsedRealtime(),
                    durationSeconds = 0L,
                    isPlaying = false,
                    isLoading = true,
                    error = null,
                    sourceFormat = null,
                    sourceBitrate = null,
                    sourceSampleRate = null,
                    playbackMode = null,
                )
            rememberPosition(target.entryId, 0L)
            loadingCurrent = true
            activeAudioSource = null
            suppressEnded = true
            player.stop()
            player.clearMediaItems()
            releaseResolvedSource()
            lastAutoplay = true
            retryEntryId = null
            publishAudioState()
            shouldPersist = true
        }
        progress?.let(::enqueueProgress)
        if (shouldPersist) persistSnapshot()
        request?.let(::launchLoad)
    }

    private suspend fun previous(commandSequence: Long) {
        var request: PlaybackRequest? = null
        var progress: ProgressSample? = null
        var shouldPersist = false
        queueCommandMutex.withLock {
            if (currentState.queue.isEmpty()) return@withLock
            if (player.currentPosition > 5_000L) {
                player.seekTo(0L)
                rememberPosition(currentState.currentEntry?.entryId, 0L)
                return@withLock
            }
            val previous = previousQueueIndex(currentState.queue.size, currentState.currentIndex)
            if (previous == null) {
                player.seekTo(0L)
                rememberPosition(currentState.currentEntry?.entryId, 0L)
                return@withLock
            }
            val target = currentState.queue[previous]
            request =
                acceptPlaybackSelection(
                    commandSequence,
                    target.entryId,
                    autoPlay = true,
                    positionMs = 0L,
                )
            if (request == null) return@withLock
            progress = captureProgressSample(paused = true)
            currentState =
                currentState.copy(
                    currentIndex = previous,
                    queue =
                        currentState.queue.map { value ->
                            if (value.entryId == target.entryId)
                                value.copy(playbackInstanceId = null)
                            else value
                        },
                    positionSeconds = 0L,
                    positionMillis = 0L,
                    positionUpdatedAtElapsedRealtime = SystemClock.elapsedRealtime(),
                    durationSeconds = 0L,
                    isPlaying = false,
                    isLoading = true,
                    error = null,
                    sourceFormat = null,
                    sourceBitrate = null,
                    sourceSampleRate = null,
                    playbackMode = null,
                )
            rememberPosition(target.entryId, 0L)
            loadingCurrent = true
            activeAudioSource = null
            suppressEnded = true
            player.stop()
            player.clearMediaItems()
            releaseResolvedSource()
            retryEntryId = null
            lastAutoplay = true
            publishAudioState()
            shouldPersist = true
        }
        progress?.let(::enqueueProgress)
        if (shouldPersist) persistSnapshot()
        request?.let(::launchLoad)
    }

    private suspend fun setShuffle(value: Boolean) {
        queueCommandMutex.withLock {
            if (currentState.shuffle == value) return@withLock
            currentState =
                if (value) shuffleQueueKeepingCurrent(currentState)
                else currentState.copy(shuffle = false)
            publishPlayerState()
            sessionStore.saveAudioShuffle(value)
        }
        persistSnapshot()
    }

    private suspend fun toggleShuffle() {
        val value = !queueCommandMutex.withLock { currentState.shuffle }
        setShuffle(value)
    }

    private suspend fun setSessionRepeatMode(playerRepeatMode: Int) {
        setRepeatMode(
            when (playerRepeatMode) {
                Player.REPEAT_MODE_ONE -> AudioRepeatMode.Track
                Player.REPEAT_MODE_ALL -> AudioRepeatMode.Queue
                else -> AudioRepeatMode.Off
            }
        )
    }

    private suspend fun setRepeatMode(value: AudioRepeatMode) {
        queueCommandMutex.withLock {
            if (currentState.repeatMode == value) return@withLock
            currentState = currentState.copy(repeatMode = value)
            publishPlayerState()
            sessionStore.saveAudioRepeatMode(value)
        }
        persistSnapshot()
    }

    private suspend fun toggleRepeat() {
        val value = queueCommandMutex.withLock { currentState.repeatMode.next() }
        setRepeatMode(value)
    }

    private suspend fun setVolume() {
        // Retain the bridge action for compatibility with older clients, but
        // never apply software gain. Volume belongs to Android's media stream.
        queueCommandMutex.withLock {
            player.volume = 1f
            currentState = currentState.copy(volume = 1f, muted = false)
            publishPlayerState()
        }
    }

    private suspend fun toggleMute() {
        // There is no app-level mute anymore; use the phone's volume controls.
        queueCommandMutex.withLock {
            player.volume = 1f
            currentState = currentState.copy(volume = 1f, muted = false)
            publishPlayerState()
        }
    }

    private suspend fun seekToMillis(positionMillis: Long) {
        val position = positionMillis.coerceAtLeast(0L)
        queueCommandMutex.withLock {
            if (loadingCurrent || currentState.currentEntry == null) return@withLock
            player.seekTo(position)
            rememberPosition(currentState.currentEntry?.entryId, position)
            currentState = currentState.copy(positionSeconds = position / 1_000L)
            publishPlayerState()
        }
        persistSnapshot()
    }

    private suspend fun removeQueue(entryId: String?, commandSequence: Long) {
        if (entryId.isNullOrBlank()) return
        var request: PlaybackRequest? = null
        var progress: ProgressSample? = null
        var shouldClear = false
        var shouldPersist = false
        queueCommandMutex.withLock {
            if (currentState.queue.none { it.entryId == entryId }) return@withLock
            val removal = removeQueueEntry(currentState, entryId) ?: return@withLock
            if (removal.entries.isEmpty()) {
                shouldClear = true
                return@withLock
            }
            val wasCurrent = removal.removedCurrent
            val wasPlaying = player.isPlaying || lastAutoplay
            if (wasCurrent) progress = captureProgressSample(paused = true)
            currentState =
                currentState.copy(
                    queue = removal.entries,
                    currentIndex = removal.currentIndex,
                    playedEntryIds =
                        currentState.playedEntryIds.intersect(
                            removal.entries.map { it.entryId }.toSet()
                        ),
                    positionSeconds = if (wasCurrent) 0L else currentState.positionSeconds,
                    durationSeconds = if (wasCurrent) 0L else currentState.durationSeconds,
                    sourceFormat = if (wasCurrent) null else currentState.sourceFormat,
                    sourceBitrate = if (wasCurrent) null else currentState.sourceBitrate,
                    sourceSampleRate = if (wasCurrent) null else currentState.sourceSampleRate,
                    playbackMode = if (wasCurrent) null else currentState.playbackMode,
                    isPlaying = if (wasCurrent) false else currentState.isPlaying,
                    isLoading = if (wasCurrent) true else currentState.isLoading,
                )
            if (wasCurrent) {
                val target = currentState.currentEntry ?: return@withLock
                request =
                    acceptPlaybackSelection(
                        commandSequence = 0L,
                        entryId = target.entryId,
                        autoPlay = wasPlaying,
                        positionMs = 0L,
                    )
                if (request == null) return@withLock
                loadingCurrent = true
                activeAudioSource = null
                rememberPosition(target.entryId, 0L)
                suppressEnded = true
                player.stop()
                player.clearMediaItems()
                releaseResolvedSource()
                retryEntryId = null
                lastAutoplay = wasPlaying
            }
            publishPlayerState()
            shouldPersist = true
        }
        if (shouldClear) {
            clearQueue(commandSequence)
            return
        }
        progress?.let(::enqueueProgress)
        if (shouldPersist) persistSnapshot()
        request?.let(::launchLoad)
    }

    private suspend fun reorderQueue(from: Int, to: Int) {
        queueCommandMutex.withLock {
            currentState = reorderQueue(currentState, from, to) ?: return@withLock
            publishPlayerState()
        }
        persistSnapshot()
    }

    private suspend fun clearQueue(commandSequence: Long) {
        Log.i(AUDIO_TAG, "audio stop requested sequence=$commandSequence")
        val account = currentQueueIdentity()
        var progress: ProgressSample? = null
        var applied = false
        var teardownGeneration = 0L
        queueCommandMutex.withLock {
            if (!transactionController.invalidate(commandSequence)) return@withLock
            applied = true
            teardownGeneration = transactionController.currentGeneration()
            persistenceEpoch += 1L
            persistJob?.cancel()
            restoreValidationJob?.cancel()
            audioAccessRefreshJob?.cancel()
            audioAccessRefreshJob = null
            progress = captureProgressSample(paused = true)
            suppressEnded = true
            loadingCurrent = false
            activeAudioSource = null
            lastAutoplay = false
            player.stop()
            player.clearMediaItems()
            releaseResolvedSource()
            retryEntryId = null
            rememberPosition(null, 0L)
            currentState = AudioPlayerState()
            publishAudioState()
        }
        if (!applied) return
        Log.i(AUDIO_TAG, "audio stop applied queue=empty")
        // This is local persistence only; it is not on the progress/network critical path.
        if (account != null) clearPersistedSnapshot(account)
        progress?.let(::enqueueProgress)
        autoAdoptionJob?.cancel()
        autoAdoptionJob = null
        if (!detachAudioSessionIfCurrent(commandSequence, teardownGeneration)) return
    }

    private suspend fun pauseForVideoAndDetach(commandId: String?, commandSequence: Long) {
        Log.i(AUDIO_TAG, "audio video handoff requested sequence=$commandSequence")
        val account = currentQueueIdentity()
        var progress: ProgressSample? = null
        var applied = false
        var teardownGeneration = 0L
        queueCommandMutex.withLock {
            if (!transactionController.invalidate(commandSequence)) return@withLock
            applied = true
            teardownGeneration = transactionController.currentGeneration()
            persistenceEpoch += 1L
            persistJob?.cancel()
            progress = captureProgressSample(paused = true)
            progress?.let { sample ->
                val positionMs = (sample.positionSeconds * 1_000.0).toLong().coerceAtLeast(0L)
                currentState =
                    currentState.copy(
                        positionSeconds = positionMs / 1_000L,
                        positionMillis = positionMs,
                        positionUpdatedAtElapsedRealtime = SystemClock.elapsedRealtime(),
                    )
            }
            suppressEnded = true
            loadingCurrent = false
            activeAudioSource = null
            lastAutoplay = false
            autoAdoptionJob?.cancel()
            autoAdoptionJob = null
            audioAccessRefreshJob?.cancel()
            audioAccessRefreshJob = null
            player.pause()
            player.stop()
            player.clearMediaItems()
            releaseResolvedSource()
            currentState = currentState.copy(isPlaying = false, isLoading = false)
            publishAudioState()
        }
        if (!applied) {
            AudioServiceBridge.complete(
                commandId,
                AudioCommandResult.Failed("A newer audio command is already active"),
            )
            return
        }
        if (account != null) persistSnapshotNow(account)
        progress?.let(::enqueueProgress)
        if (!detachAudioSessionIfCurrent(commandSequence, teardownGeneration)) {
            AudioServiceBridge.complete(
                commandId,
                AudioCommandResult.Failed("A newer audio command is already active"),
            )
            return
        }
        AudioServiceBridge.complete(commandId, AudioCommandResult.Applied)
        Log.i(AUDIO_TAG, "audio video handoff acknowledged")
    }

    private suspend fun detachAudioSessionIfCurrent(
        commandSequence: Long,
        teardownGeneration: Long,
    ): Boolean = queueCommandMutex.withLock {
        if (!transactionController.canFinalizeTeardown(commandSequence, teardownGeneration)) {
            Log.i(
                AUDIO_TAG,
                "audio session teardown skipped sequence=$commandSequence generation=$teardownGeneration",
            )
            return@withLock false
        }
        detachAudioSessionAndStopService()
        stopSelf()
        true
    }

    private fun detachAudioSessionAndStopService() {
        if (sessionDetached) return
        sessionDetached = true
        mediaNotificationController = null
        lastNotificationEntryId = null
        lastNotificationFavorite = null
        lastNotificationPlaying = null
        librarySession?.release()
        librarySession = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        Log.i(AUDIO_TAG, "audio session detached foreground removed")
    }

    private fun notificationButtonPreferences(
        showPauseButton: Boolean = player.isPlaying || (loadingCurrent && lastAutoplay)
    ): ImmutableList<CommandButton> {
        val heart = AudioNotificationControl.Heart
        val previous = AudioNotificationControl.Previous
        val playPause = AudioNotificationControl.PlayPause
        val next = AudioNotificationControl.Next
        val stop = AudioNotificationControl.Stop
        val favorite = currentState.currentEntry?.track?.favorite == true

        fun customCommand(action: String): SessionCommand = SessionCommand(action, Bundle.EMPTY)

        fun compactExtras(control: AudioNotificationControl): Bundle =
            Bundle().apply {
                AudioNotificationControls.compactIndexFor(control)?.let { index ->
                    putInt(DefaultMediaNotificationProvider.COMMAND_KEY_COMPACT_VIEW_INDEX, index)
                }
            }

        val buttons =
            mapOf(
                heart to
                    CommandButton.Builder(AudioNotificationControls.heartIcon(favorite))
                        .setSessionCommand(
                            customCommand(AudioNotificationControls.ACTION_TOGGLE_FAVORITE)
                        )
                        .setDisplayName(
                            getString(
                                if (favorite) R.string.remove_favorite else R.string.add_favorite
                            )
                        )
                        .setSlots(AudioNotificationControls.slotFor(heart))
                        .setExtras(compactExtras(heart))
                        .build(),
                previous to
                    CommandButton.Builder(CommandButton.ICON_PREVIOUS)
                        .setSessionCommand(customCommand(AudioNotificationControls.ACTION_PREVIOUS))
                        .setDisplayName(getString(R.string.audio_previous_track))
                        .setSlots(AudioNotificationControls.slotFor(previous))
                        .setExtras(compactExtras(previous))
                        .build(),
                playPause to
                    CommandButton.Builder(
                            if (showPauseButton) CommandButton.ICON_PAUSE
                            else CommandButton.ICON_PLAY
                        )
                        .setPlayerCommand(Player.COMMAND_PLAY_PAUSE)
                        .setDisplayName(
                            getString(if (showPauseButton) R.string.pause else R.string.play)
                        )
                        .setSlots(AudioNotificationControls.slotFor(playPause))
                        .setExtras(compactExtras(playPause))
                        .build(),
                next to
                    CommandButton.Builder(CommandButton.ICON_NEXT)
                        .setSessionCommand(customCommand(AudioNotificationControls.ACTION_NEXT))
                        .setDisplayName(getString(R.string.audio_next_track))
                        .setSlots(AudioNotificationControls.slotFor(next))
                        .setExtras(compactExtras(next))
                        .build(),
                stop to
                    CommandButton.Builder(CommandButton.ICON_STOP)
                        .setSessionCommand(customCommand(AudioNotificationControls.ACTION_STOP))
                        .setDisplayName(getString(R.string.stop_playing))
                        .setSlots(AudioNotificationControls.slotFor(stop))
                        .setExtras(compactExtras(stop))
                        .build(),
            )

        return ImmutableList.copyOf(
            AudioNotificationControls.expandedOrder.map { control ->
                checkNotNull(buttons[control])
            }
        )
    }

    private fun refreshNotificationControls(force: Boolean = false) {
        val session = librarySession ?: return
        val entryId = currentState.currentEntry?.entryId
        val favorite = currentState.currentEntry?.track?.favorite == true
        val isPlaying = player.isPlaying || (loadingCurrent && lastAutoplay)
        if (
            !force &&
                entryId == lastNotificationEntryId &&
                favorite == lastNotificationFavorite &&
                isPlaying == lastNotificationPlaying
        ) {
            return
        }
        lastNotificationEntryId = entryId
        lastNotificationFavorite = favorite
        lastNotificationPlaying = isPlaying
        mediaNotificationController?.let { controller ->
            session.setMediaButtonPreferences(controller, notificationButtonPreferences(isPlaying))
        }
    }

    private inner class AudioMediaNotificationProvider :
        DefaultMediaNotificationProvider(
            this@AudioPlaybackService,
            object : DefaultMediaNotificationProvider.NotificationIdProvider {
                override fun getNotificationId(mediaSession: MediaSession): Int =
                    AudioNotificationConfig.NOTIFICATION_ID
            },
            AudioNotificationConfig.CHANNEL_ID,
            R.string.app_name,
        ) {
        init {
            setSmallIcon(R.drawable.ic_launcher_foreground)
        }

        @Suppress("UNUSED_PARAMETER")
        override fun getMediaButtons(
            session: MediaSession,
            playerCommands: Player.Commands,
            mediaButtonPreferences: ImmutableList<CommandButton>,
            showPauseButton: Boolean,
        ): ImmutableList<CommandButton> = notificationButtonPreferences(showPauseButton)
    }

    private fun attachAudioSession() {
        if (librarySession != null && !sessionDetached) return
        val sessionActivity =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val session =
            MediaLibrarySession.Builder(this, sessionPlayer, LibraryCallback())
                .setSessionActivity(sessionActivity)
                .setMediaButtonPreferences(notificationButtonPreferences())
                .build()
        librarySession = session
        sessionDetached = false
        addSession(session)
        refreshNotificationControls(force = true)
    }

    private suspend fun updateFavorite(itemId: String?, favorite: Boolean) {
        if (itemId.isNullOrBlank()) return
        var changed = false
        queueCommandMutex.withLock {
            val updated =
                currentState.queue.map { entry ->
                    if (entry.track.id == itemId)
                        entry.copy(track = entry.track.copy(favorite = favorite))
                    else entry
                }
            if (updated == currentState.queue) return@withLock
            currentState = currentState.copy(queue = updated)
            publishPlayerState()
            changed = true
        }
        if (changed) persistSnapshot()
    }

    private suspend fun toggleFavoriteFromNotification(): Boolean {
        val account = sessionStore.session.first() ?: return false
        val entry = queueCommandMutex.withLock { currentState.currentEntry } ?: return false
        val favorite = !entry.track.favorite
        updateFavorite(entry.track.id, favorite)
        return try {
            repository.setFavorite(account, entry.track.id, favorite)
            true
        } catch (error: kotlinx.coroutines.CancellationException) {
            updateFavorite(entry.track.id, !favorite)
            throw error
        } catch (error: Throwable) {
            Log.w(AUDIO_TAG, "notification favorite update failed", error)
            updateFavorite(entry.track.id, !favorite)
            false
        }
    }

    private data class ProgressSample(
        val scope: String?,
        val itemId: String,
        val positionSeconds: Double,
        val durationSeconds: Double?,
        val paused: Boolean,
    )

    private val progressReportingScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun captureProgressSample(paused: Boolean = !player.isPlaying): ProgressSample? {
        val entry = currentState.currentEntry ?: return null
        return ProgressSample(
            scope = playerScope,
            itemId = entry.track.id,
            positionSeconds = observedPlayerPositionMs().coerceAtLeast(0L) / 1_000.0,
            durationSeconds = currentState.durationSeconds.toDouble().takeIf { it > 0 },
            paused = paused,
        )
    }

    private fun enqueueProgress(sample: ProgressSample) {
        progressReportingScope.launch {
            progressMutex.withLock { sendProgress(sample) }
        }
    }

    private suspend fun reportProgress() {
        captureProgressSample()?.let { sample ->
            progressMutex.withLock { sendProgress(sample) }
        }
    }

    private suspend fun sendProgress(sample: ProgressSample) {
        val localSource = resolvedAudioSource as? ResolvedPlaybackSource.Local
        val identity = currentQueueIdentity()
        if (sample.scope != identity?.scope) return
        val checkpointProfileId =
            offlinePlaybackCheckpointProfileId(
                isLocalPlayback = localSource != null,
                localSourceProfileId = localSource?.profile?.id,
                activeOfflineProfileId = identity?.profile?.id,
            )
        if (checkpointProfileId != null) {
            try {
                offline.playbackState.checkpoint(
                    checkpointProfileId,
                    sample.itemId,
                    sample.positionSeconds,
                    sample.durationSeconds ?: 0.0,
                    sessionStore.watchHistoryEnabled.first(),
                )
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Throwable) {
                Log.w(AUDIO_TAG, "Offline playback progress could not be persisted", error)
            }
        }
        if (localSource != null) {
            return
        }
        if (!com.zenstream.zenstreammobile.offline.OfflineNetworkPolicy.allowed) return
        val account = sessionStore.session.first() ?: return
        if (!sessionStore.watchHistoryEnabled.first()) return
        try {
            repository.reportPlayback(
                account,
                sample.itemId,
                sample.positionSeconds,
                sample.paused,
                null,
                sample.durationSeconds,
            )
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: CatalogException) {
            if (error.statusCode == 401) repository.clearSessionIfCurrent(account)
        } catch (error: Throwable) {
            Log.w(AUDIO_TAG, "Audio progress reporting failed", error)
        }
    }

    private fun persistSnapshot() {
        val epoch = ++persistenceEpoch
        persistJob?.cancel()
        persistJob = serviceScope.launch {
            delay(PERSIST_DEBOUNCE_MILLIS)
            if (epoch != persistenceEpoch) return@launch
            val account = currentQueueIdentity() ?: return@launch
            if (account.scope != playerScope) return@launch
            if (epoch != persistenceEpoch) return@launch
            val snapshot = queueCommandMutex.withLock {
                if (epoch != persistenceEpoch || currentState.queue.isEmpty()) null
                else currentState.toSnapshot(account)
            }
            if (snapshot == null) return@launch
            persistenceMutex.withLock {
                if (epoch == persistenceEpoch) saveQueueSnapshot(account, snapshot)
            }
        }
    }

    private suspend fun persistSnapshotNow(accountOverride: AudioQueueIdentity? = null) {
        val account = accountOverride ?: currentQueueIdentity() ?: return
        if (account.scope != playerScope) return
        val snapshot = queueCommandMutex.withLock {
            if (currentState.queue.isEmpty()) null else currentState.toSnapshot(account)
        }
        persistenceMutex.withLock {
            if (snapshot == null) {
                if (account.profile != null) offline.audio.clear(account)
                else sessionStore.clearAudioQueueSnapshot(account.serverUrl, account.userId)
            } else {
                saveQueueSnapshot(account, snapshot)
            }
        }
    }

    private suspend fun clearPersistedSnapshot(account: AuthSession) {
        persistenceMutex.withLock {
            sessionStore.clearAudioQueueSnapshot(account.serverUrl, account.userId)
        }
    }

    private suspend fun clearPersistedSnapshot(identity: AudioQueueIdentity) {
        persistenceMutex.withLock {
            if (identity.profile != null) offline.audio.clear(identity)
            else sessionStore.clearAudioQueueSnapshot(identity.serverUrl, identity.userId)
        }
    }

    private fun publishAudioState() {
        currentState =
            currentState.copy(
                offlineProfileId =
                    playerScope?.takeIf { it.startsWith("offline:") }?.removePrefix("offline:")
            )
        AudioServiceBridge.publish(currentState)
        if (::sessionPlayer.isInitialized) sessionPlayer.refreshQueueState()
        refreshNotificationControls()
    }

    private fun publishPlayerState() {
        val duration =
            player.duration
                .takeIf { playerOwnsCurrentQueueEntry() && it != C.TIME_UNSET && it > 0 }
                ?.div(1_000L) ?: currentState.durationSeconds
        val positionMillis = observedPlayerPositionMs()
        val position = positionMillis.div(1_000L)
        currentState =
            currentState.copy(
                positionSeconds = position,
                positionMillis = positionMillis,
                positionUpdatedAtElapsedRealtime = SystemClock.elapsedRealtime(),
                durationSeconds = duration,
                isPlaying = player.isPlaying,
                isLoading = loadingCurrent,
            )
        publishAudioState()
    }

    private val playerListener =
        object : Player.Listener {
            override fun onTracksChanged(tracks: Tracks) {
                val selectedAudio =
                    tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
                currentState =
                    currentState.copy(
                        sourceAudioLanguage = selectedAudio?.mediaTrackGroup?.getFormat(0)?.language
                    )
                if (resolvedAudioSource is ResolvedPlaybackSource.Local)
                    Log.i(
                        AUDIO_TAG,
                        "local audio selection ordinal=$localAudioOrdinal language=${currentState.sourceAudioLanguage}",
                    )
                publishAudioState()
                if (
                    resolvedAudioSource !is ResolvedPlaybackSource.Local ||
                        localAudioSelectionGeneration == activePlayerGeneration
                )
                    return
                val audio = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
                val selected = audio.getOrNull(localAudioOrdinal) ?: return
                localAudioSelectionGeneration = activePlayerGeneration
                player.trackSelectionParameters =
                    player.trackSelectionParameters
                        .buildUpon()
                        .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                        .addOverride(TrackSelectionOverride(selected.mediaTrackGroup, listOf(0)))
                        .build()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying && activePlayerGeneration != firstPlayingGeneration) {
                    firstPlayingGeneration = activePlayerGeneration
                    Log.i(
                        AUDIO_TAG,
                        "audio first isPlaying generation=${activePlayerGeneration} entry=${currentState.currentEntry?.entryId}",
                    )
                }
                publishPlayerState()
                if (!isPlaying)
                    serviceScope.launch {
                        reportProgress()
                        persistSnapshot()
                    }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (activePlayerGeneration == transactionController.currentGeneration()) {
                    when (playbackState) {
                        Player.STATE_READY -> {
                            loadingCurrent = false
                            Log.i(
                                AUDIO_TAG,
                                "audio media ready generation=$activePlayerGeneration entry=${currentState.currentEntry?.entryId}",
                            )
                        }
                        Player.STATE_ENDED -> loadingCurrent = false
                        Player.STATE_BUFFERING,
                        Player.STATE_IDLE ->
                            if (player.currentMediaItem != null) loadingCurrent = true
                    }
                }
                val shouldAdvanceNaturally =
                    playbackState == Player.STATE_ENDED &&
                        !loadingCurrent &&
                        !suppressEnded &&
                        currentState.queue.isNotEmpty()
                if (shouldAdvanceNaturally) {
                    // Keep the session in a buffering state while the service selects and
                    // negotiates the next queue entry. Publishing ExoPlayer's ended state here
                    // can make system controllers unregister the session before that transition.
                    loadingCurrent = true
                    currentState = currentState.copy(isPlaying = false, isLoading = true)
                    publishAudioState()
                    serviceScope.launch {
                        advance(force = true, commandSequence = 0L, automatic = true)
                    }
                } else {
                    publishPlayerState()
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                val entryId = currentState.currentEntry?.entryId
                if (newPosition.mediaItem?.mediaId != "zenstream:queue:$entryId") return
                val positionMs = newPosition.positionMs.coerceAtLeast(0L)
                rememberPosition(entryId, positionMs)
                publishPlayerState()
                serviceScope.launch { persistSnapshot() }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val mediaId = mediaItem?.mediaId.orEmpty()
                if (mediaId.startsWith("zenstream:track:")) {
                    autoAdoptionJob?.cancel()
                    val generation = transactionController.currentGeneration()
                    autoAdoptionJob = serviceScope.launch {
                        adoptAutoTrack(
                            mediaId.removePrefix("zenstream:track:"),
                            generation,
                        )
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                audioDiagnostics.playerError(error)
                if (activePlayerGeneration != transactionController.currentGeneration()) return
                if (
                    resolvedAudioSource is ResolvedPlaybackSource.Remote &&
                        !streamingNetworkPolicy.allowsStreaming()
                ) {
                    serviceScope.launch { suspendRemoteMusicForWifi() }
                    return
                }
                val entryId = currentState.currentEntry?.entryId
                if (transactionController.activeRecoveryJob?.isActive == true) return
                if (entryId != null && retryEntryId != entryId) {
                    val resumePositionMs = recoveryPositionMs(entryId)
                    retryEntryId = entryId
                    val autoplay = lastAutoplay
                    audioDiagnostics.recoveryScheduled(resumePositionMs)
                    val request =
                        acceptPlaybackSelection(
                            commandSequence = 0L,
                            entryId = entryId,
                            autoPlay = autoplay,
                            positionMs = resumePositionMs,
                            audioStreamingPolicy = activeAudioStreamingPolicy,
                        ) ?: return
                    val recovery = serviceScope.launch {
                        try {
                            queueCommandMutex.withLock {
                                if (
                                    !transactionController.isCurrent(
                                        request,
                                        currentState.currentEntry?.entryId,
                                    )
                                ) {
                                    return@withLock
                                }
                                loadingCurrent = true
                                activeAudioSource = null
                                suppressEnded = true
                                player.stop()
                                player.clearMediaItems()
                                releaseResolvedSource()
                                currentState =
                                    currentState.copy(
                                        isLoading = true,
                                        isPlaying = false,
                                        error = null,
                                    )
                                publishAudioState()
                            }
                            launchLoad(request)
                        } finally {
                            transactionController.clearRecovery(
                                kotlinx.coroutines.currentCoroutineContext()[Job]!!
                            )
                        }
                    }
                    transactionController.registerRecovery(recovery)
                } else {
                    loadingCurrent = false
                    activeAudioSource = null
                    activePlayerGeneration = null
                    currentState =
                        currentState.copy(
                            isLoading = false,
                            error = error.message ?: "Audio decoder error",
                        )
                    publishAudioState()
                }
            }
        }

    private suspend fun loadAutoCatalog() {
        autoCatalogMutex.withLock {
            if (OfflineRuntime.ENABLED)
                currentQueueIdentity()?.profile?.let { profile ->
                    if (catalogScope != "offline:" + profile.id) {
                        catalogLibraries.clear()
                        catalogAlbums.clear()
                        catalogArtists.clear()
                        catalogTracks.clear()
                        catalogArtistAlbums.clear()
                        catalogArtistTracks.clear()
                    }
                    catalogScope = "offline:" + profile.id
                    catalogSession = null
                    return@withLock
                }
            val account = authenticatedAccount()
            if (account == null) {
                catalogScope = null
                catalogSession = null
                catalogLibraries.clear()
                catalogAlbums.clear()
                catalogArtists.clear()
                catalogTracks.clear()
                catalogArtistAlbums.clear()
                catalogArtistTracks.clear()
                return
            }
            val scope = accountScope(account)
            if (scope == catalogScope) {
                // The account may have received a new bearer/resource ticket while its
                // catalog remains valid. Keep Auto artwork and playback authenticated.
                catalogSession = account
                return
            }
            try {
                catalogAlbums.clear()
                catalogArtists.clear()
                catalogTracks.clear()
                catalogArtistAlbums.clear()
                catalogArtistTracks.clear()
                val libraries =
                    repository.libraries(account).filter { it.collectionType == "music" }
                catalogLibraries.clear()
                catalogLibraries += libraries
                for (library in libraries) {
                    val albums = mutableListOf<CatalogMediaItem>()
                    var start = 0
                    while (albums.size < AUTO_MAX_ALBUMS) {
                        val page =
                            repository.libraryPage(
                                account,
                                library,
                                start,
                                AUTO_PAGE_SIZE,
                                LibrarySort(LibrarySortBy.Title, SortOrder.Ascending),
                            )
                        val pageItems = page.items.distinctBy { it.id }
                        if (pageItems.isEmpty()) break
                        albums += pageItems
                        val nextStart = start + page.items.size
                        if (page.items.size < AUTO_PAGE_SIZE || nextStart >= page.totalRecordCount)
                            break
                        start = nextStart
                    }
                    val uniqueAlbums = albums.distinctBy { it.id }.take(AUTO_MAX_ALBUMS)
                    catalogAlbums[library.id] = uniqueAlbums
                    catalogArtists[library.id] =
                        uniqueAlbums
                            .flatMap { album ->
                                val credited =
                                    album.artistCredits.mapNotNull { credit ->
                                        credit.id?.let { id ->
                                            CatalogMediaItem(
                                                id = id,
                                                name = credit.name,
                                                type = "MusicArtist",
                                            )
                                        }
                                    }
                                credited +
                                    listOfNotNull(
                                        album.artistId?.let { id ->
                                            CatalogMediaItem(
                                                id = id,
                                                name = album.albumArtist ?: "Artist",
                                                type = "MusicArtist",
                                            )
                                        }
                                    )
                            }
                            .distinctBy { it.id }
                    uniqueAlbums.forEach { album ->
                        val tracks =
                            repository.musicAlbum(account, album.id).tracks.distinctBy { it.id }
                        catalogTracks[album.id] = tracks
                    }
                }
                val allAlbums = catalogAlbums.values.flatten().distinctBy { it.id }
                val allTracks = catalogTracks.values.flatten().distinctBy { it.id }
                val artistIds =
                    (catalogArtists.values.flatten().map { it.id } +
                            allAlbums.flatMap { album ->
                                album.artistCredits.mapNotNull { it.id } +
                                    listOfNotNull(album.artistId)
                            })
                        .distinct()
                        .take(AUTO_ARTIST_LIMIT)
                artistIds.forEach { artistId ->
                    catalogArtistAlbums[artistId] = allAlbums.filter { album ->
                        album.artistId == artistId || album.artistCredits.any { it.id == artistId }
                    }
                    catalogArtistTracks[artistId] = allTracks.filter { track ->
                        track.artistId == artistId || track.artistCredits.any { it.id == artistId }
                    }
                }
                catalogSession = account
                catalogScope = scope
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Throwable) {
                // Android Auto can retry its browse request after a transient
                // catalog outage; keep the previous account-scoped cache
                // invalidated instead of caching a partial tree.
                catalogScope = null
                catalogSession = null
            }
        }
    }

    /** Rehydrates artwork for queue snapshots written before artwork metadata was persisted. */
    private suspend fun applyQueueArtworkFallbacks() {
        if (currentState.queue.isEmpty()) return
        val albumsById =
            catalogAlbums.values.asSequence().flatten().distinctBy { it.id }.associateBy { it.id }
        if (albumsById.isEmpty()) return
        val updated =
            currentState.queue.map { entry ->
                entry.copy(
                    track =
                        entry.track.withPrimaryArtworkFallback(
                            entry.track.albumId?.let(albumsById::get)
                        )
                )
            }
        if (updated == currentState.queue) return
        currentState = currentState.copy(queue = updated)
        publishPlayerState()
        persistSnapshot()
    }

    private fun parseSnapshot(encoded: String): AudioQueueSnapshot? =
        runCatching { audioQueueSnapshotFromJson(JSONObject(encoded)) }.getOrNull()

    private suspend fun adoptAutoTrack(trackId: String, expectedGeneration: Long) {
        val mediaId = "zenstream:track:$trackId"
        if (
            transactionController.currentGeneration() != expectedGeneration ||
                player.currentMediaItem?.mediaId != mediaId
        ) {
            return
        }
        val account = sessionStore.session.first() ?: return
        loadAutoCatalog()
        if (
            transactionController.currentGeneration() != expectedGeneration ||
                player.currentMediaItem?.mediaId != mediaId
        ) {
            return
        }
        val track =
            catalogTracks.values.asSequence().flatten().firstOrNull { it.id == trackId } ?: return
        val albumTracks =
            track.albumId
                ?.let { catalogTracks[it].orEmpty() }
                .orEmpty()
                .ifEmpty { listOf(track) }
                .distinctBy { it.id }
        val entries = albumTracks.map { AudioQueueEntry(UUID.randomUUID().toString(), it) }
        val currentIndex = entries.indexOfFirst { it.track.id == track.id }.coerceAtLeast(0)
        var telemetryEntry: AudioQueueEntry? = null
        queueCommandMutex.withLock {
            if (
                transactionController.currentGeneration() != expectedGeneration ||
                    player.currentMediaItem?.mediaId != mediaId
            ) {
                return@withLock
            }
            transactionController.invalidate()
            currentState =
                AudioPlayerState(
                    queue = entries,
                    currentIndex = currentIndex,
                    durationSeconds = track.durationSeconds?.toLong()?.coerceAtLeast(0L) ?: 0L,
                    isPlaying = player.isPlaying,
                    volume = currentState.volume,
                    muted = currentState.muted,
                    shuffle = currentState.shuffle,
                    repeatMode = currentState.repeatMode,
                )
            playerScope = accountScope(account)
            telemetryEntry = currentState.currentEntry
            currentState.currentEntry?.let {
                currentState = markQueueEntryPlayed(currentState, it.entryId) ?: currentState
            }
            publishPlayerState()
        }
        persistSnapshot()
        telemetryEntry?.let { launchPlayStart(account, it) }
    }

    private fun snapshotBelongsTo(snapshot: AudioQueueSnapshot, account: AuthSession): Boolean =
        audioQueueScope(snapshot.serverUrl, snapshot.userId) ==
            audioQueueScope(account.serverUrl, account.userId)

    private fun snapshotBelongsTo(
        snapshot: AudioQueueSnapshot,
        account: AudioQueueIdentity,
    ): Boolean = account.owns(snapshot)

    private fun accountScope(account: AudioQueueIdentity): String = account.scope

    private fun accountScope(account: AuthSession): String =
        audioQueueScope(account.serverUrl, account.userId)

    /**
     * MediaSession artwork is fetched outside the normal Coil request path, so it needs the
     * short-lived artwork capability from the latest authenticated account response. Existing
     * sessions created before that capability was added are refreshed once on demand; if the
     * refresh is unavailable, the bearer-authenticated request path still remains usable.
     */
    private suspend fun authenticatedAccount(): AuthSession? {
        val account = sessionStore.session.first() ?: return null
        if (!account.artworkTicket.isNullOrBlank()) return account
        return try {
            repository.refreshCurrentAccount()
            sessionStore.session.first() ?: account
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (_: Throwable) {
            account
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        serviceScope.launch {
            reportProgress()
            persistSnapshot()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        persistJob?.cancel()
        if (!sessionDetached) {
            runBlocking {
                withTimeoutOrNull(SHUTDOWN_FLUSH_TIMEOUT_MILLIS) {
                    reportProgress()
                    persistSnapshotNow()
                }
            }
        }
        positionJob?.cancel()
        progressJob?.cancel()
        audioAccessRefreshJob?.cancel()
        autoAdoptionJob?.cancel()
        cancelRecovery()
        restoreValidationJob?.cancel()
        transactionController.activeLoadJob?.cancel()
        if (!sessionDetached) librarySession?.release()
        player.removeListener(playerListener)
        player.removeAnalyticsListener(audioDiagnostics)
        player.clearMediaItems()
        releaseResolvedSource()
        player.release()
        serviceScope.coroutineContext.cancel()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private inner class LibraryCallback : MediaLibrarySession.Callback {
        override fun onConnectAsync(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.ConnectionResult> {
            val result = SettableFuture.create<MediaSession.ConnectionResult>()
            val accepted = MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
            if (session.isMediaNotificationController(controller)) {
                val availableSessionCommands =
                    (if (controller.isTrusted)
                            MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS
                        else
                            MediaSession.ConnectionResult
                                .DEFAULT_UNTRUSTED_SESSION_AND_LIBRARY_COMMANDS)
                        .buildUpon()
                        .add(
                            SessionCommand(
                                AudioNotificationControls.ACTION_TOGGLE_FAVORITE,
                                Bundle.EMPTY,
                            )
                        )
                        .add(
                            SessionCommand(
                                AudioNotificationControls.ACTION_PREVIOUS,
                                Bundle.EMPTY,
                            )
                        )
                        .add(
                            SessionCommand(
                                AudioNotificationControls.ACTION_NEXT,
                                Bundle.EMPTY,
                            )
                        )
                        .add(
                            SessionCommand(
                                AudioNotificationControls.ACTION_STOP,
                                Bundle.EMPTY,
                            )
                        )
                        .build()
                accepted
                    .setAvailableSessionCommands(availableSessionCommands)
                    .setMediaButtonPreferences(notificationButtonPreferences())
            }
            result.set(accepted.build())
            return result
        }

        override fun onPostConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ) {
            if (controller.isTrusted) {
                artworkControllers += controller.packageName
                localArtworkUris.values.forEach { grantLocalArtwork(controller.packageName, it) }
            }
            if (session.isMediaNotificationController(controller)) {
                mediaNotificationController = controller
                session.setMediaButtonPreferences(controller, notificationButtonPreferences())
                refreshNotificationControls(force = true)
            }
        }

        override fun onDisconnected(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ) {
            artworkControllers -= controller.packageName
            if (mediaNotificationController === controller) {
                mediaNotificationController = null
                lastNotificationEntryId = null
                lastNotificationFavorite = null
                lastNotificationPlaying = null
            }
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (AudioNotificationControls.controlForAction(customCommand.customAction) == null) {
                return super.onCustomCommand(session, controller, customCommand, args)
            }

            val result = SettableFuture.create<SessionResult>()
            serviceScope.launch {
                try {
                    val resultCode =
                        when (customCommand.customAction) {
                            AudioNotificationControls.ACTION_TOGGLE_FAVORITE ->
                                if (toggleFavoriteFromNotification()) SessionResult.RESULT_SUCCESS
                                else SessionResult.RESULT_ERROR_UNKNOWN
                            AudioNotificationControls.ACTION_PREVIOUS -> {
                                previous(commandSequence = 0L)
                                SessionResult.RESULT_SUCCESS
                            }
                            AudioNotificationControls.ACTION_NEXT -> {
                                advance(force = false, commandSequence = 0L)
                                SessionResult.RESULT_SUCCESS
                            }
                            AudioNotificationControls.ACTION_STOP -> {
                                clearQueue(commandSequence = 0L)
                                SessionResult.RESULT_SUCCESS
                            }
                            else -> SessionResult.RESULT_ERROR_NOT_SUPPORTED
                        }
                    result.set(SessionResult(resultCode))
                } catch (error: kotlinx.coroutines.CancellationException) {
                    result.setException(error)
                    throw error
                } catch (error: Throwable) {
                    Log.w(AUDIO_TAG, "notification command failed", error)
                    result.set(SessionResult(SessionError.ERROR_UNKNOWN))
                }
            }
            return result
        }

        override fun onAddMediaItems(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> {
            val result = SettableFuture.create<List<MediaItem>>()
            serviceScope.launch {
                try {
                    if (currentQueueIdentity() == null) {
                        result.setException(SecurityException("Sign in to play music"))
                    } else {
                        loadAutoCatalog()
                        result.set(
                            mediaItems.take(500).map {
                                offlineAutoItem(it.mediaId) ?: autoQueueItem(it)
                            }
                        )
                    }
                } catch (error: kotlinx.coroutines.CancellationException) {
                    result.setException(error)
                    throw error
                } catch (error: Throwable) {
                    result.setException(error)
                }
            }
            return result
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val result = SettableFuture.create<LibraryResult<MediaItem>>()
            serviceScope.launch {
                try {
                    if (currentQueueIdentity() == null) {
                        result.set(LibraryResult.ofError(SessionError.ERROR_PERMISSION_DENIED))
                    } else {
                        loadAutoCatalog()
                        result.set(
                            LibraryResult.ofItem(
                                autoItem("zenstream:root", "ZenStream Music", false, true),
                                params,
                            )
                        )
                    }
                } catch (error: Throwable) {
                    result.setException(error)
                }
            }
            return result
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val result = SettableFuture.create<LibraryResult<ImmutableList<MediaItem>>>()
            serviceScope.launch {
                try {
                    if (currentQueueIdentity() == null) {
                        result.set(LibraryResult.ofError(SessionError.ERROR_PERMISSION_DENIED))
                        return@launch
                    }
                    loadAutoCatalog()
                    val localChildren = offlineAutoChildren(parentId, page, pageSize)
                    if (localChildren != null) {
                        result.set(
                            LibraryResult.ofItemList(ImmutableList.copyOf(localChildren), params)
                        )
                        return@launch
                    }
                    val children = autoChildren(parentId)
                    val safePageSize = pageSize.coerceAtLeast(1)
                    val from = (page.coerceAtLeast(0) * safePageSize).coerceAtMost(children.size)
                    val to = (from + safePageSize).coerceAtMost(children.size)
                    result.set(
                        LibraryResult.ofItemList(
                            ImmutableList.copyOf(children.subList(from, to)),
                            params,
                        )
                    )
                } catch (error: Throwable) {
                    result.setException(error)
                }
            }
            return result
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val result = SettableFuture.create<LibraryResult<MediaItem>>()
            serviceScope.launch {
                try {
                    if (currentQueueIdentity() == null) {
                        result.set(LibraryResult.ofError(SessionError.ERROR_PERMISSION_DENIED))
                    } else {
                        loadAutoCatalog()
                        result.set(
                            (offlineAutoItem(mediaId) ?: autoItemForId(mediaId))?.let {
                                LibraryResult.ofItem(it, null)
                            } ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
                        )
                    }
                } catch (error: Throwable) {
                    result.setException(error)
                }
            }
            return result
        }
    }

    private suspend fun offlineAutoItem(id: String): MediaItem? {
        if (!OfflineRuntime.ENABLED) return null
        val profile = currentQueueIdentity()?.profile ?: return null
        if (id == "zenstream:root")
            return autoItem(id, getString(R.string.offline_music), false, true)
        val category =
            when (id) {
                "zenstream:offline:albums" -> R.string.offline_audio_albums
                "zenstream:offline:artists" -> R.string.offline_audio_artists
                "zenstream:offline:tracks" -> R.string.offline_audio_tracks
                else -> null
            }
        if (category != null) return autoItem(id, getString(category), false, true)
        val entity = id.substringAfterLast(':')
        val item = offline.catalog.item(profile.id, entity) ?: return null
        localArtworkUri(profile.id, item)
        return autoItem(id, item.name, item.type == "Audio", item.type != "Audio", item)
    }

    private suspend fun offlineAutoChildren(
        parent: String,
        page: Int,
        pageSize: Int,
    ): List<MediaItem>? {
        if (!OfflineRuntime.ENABLED) return null
        val profile = currentQueueIdentity()?.profile ?: return null
        val limit = pageSize.coerceIn(1, 100)
        val offset =
            (page.coerceAtLeast(0).toLong() * limit).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        if (parent == "zenstream:root")
            return listOf(
                autoItem(
                    "zenstream:offline:albums",
                    getString(R.string.offline_audio_albums),
                    false,
                    true,
                ),
                autoItem(
                    "zenstream:offline:artists",
                    getString(R.string.offline_audio_artists),
                    false,
                    true,
                ),
                autoItem(
                    "zenstream:offline:tracks",
                    getString(R.string.offline_audio_tracks),
                    false,
                    true,
                ),
            )
        val type =
            when (parent) {
                "zenstream:offline:albums" -> "release"
                "zenstream:offline:artists" -> "artist"
                "zenstream:offline:tracks" -> "track"
                else -> null
            }
        val rows =
            if (type != null)
                offline.database.offline().savedMusicType(profile.id, type, limit, offset)
            else
                offline.database
                    .offline()
                    .musicChildren(profile.id, parent.substringAfterLast(':'), limit, offset)
        return rows.mapNotNull { row ->
            val item = offline.catalog.item(profile.id, row.id) ?: return@mapNotNull null
            localArtworkUri(profile.id, item)
            autoItem(
                "zenstream:" +
                    when (item.type) {
                        "Audio" -> "track"
                        "MusicArtist" -> "artist"
                        else -> "album"
                    } +
                    ":" +
                    item.id,
                item.name,
                item.type == "Audio",
                item.type != "Audio",
                item,
            )
        }
    }

    private fun autoQueueItem(request: MediaItem): MediaItem {
        val trackId =
            request.mediaId
                .takeIf { it.startsWith("zenstream:track:") }
                ?.removePrefix("zenstream:track:")
                ?.takeIf(String::isNotBlank)
                ?: error("Android Auto requested an unsupported media id")
        val track =
            catalogTracks.values.asSequence().flatten().firstOrNull { it.id == trackId }
                ?: error("Music track is no longer available")
        return autoItem(
            request.mediaId,
            track.name,
            playable = true,
            browsable = false,
            catalogItem = track,
        )
    }

    private fun autoChildren(parentId: String): List<MediaItem> =
        when {
            parentId == "zenstream:root" ->
                catalogLibraries.map {
                    autoItem("zenstream:library:${it.id}", it.name, false, true)
                }
            parentId.startsWith("zenstream:library:") -> {
                val libraryId = parentId.removePrefix("zenstream:library:")
                listOf(
                    autoItem("zenstream:albums:$libraryId", "Albums", false, true),
                    autoItem("zenstream:artists:$libraryId", "Artists", false, true),
                )
            }
            parentId.startsWith("zenstream:albums:") ->
                catalogAlbums[parentId.removePrefix("zenstream:albums:")].orEmpty().map {
                    autoItem("zenstream:album:${it.id}", it.name, false, true, it)
                }
            parentId.startsWith("zenstream:artists:") ->
                catalogArtists[parentId.removePrefix("zenstream:artists:")].orEmpty().map {
                    autoItem("zenstream:artist:${it.id}", it.name, false, true, it)
                }
            parentId.startsWith("zenstream:album:") ->
                catalogTracks[parentId.removePrefix("zenstream:album:")].orEmpty().map {
                    autoItem("zenstream:track:${it.id}", it.name, true, false, it)
                }
            parentId.startsWith("zenstream:artist:") -> {
                val artistId = parentId.removePrefix("zenstream:artist:")
                val releases =
                    catalogArtistAlbums[artistId].orEmpty().map {
                        autoItem("zenstream:album:${it.id}", it.name, false, true, it)
                    }
                val tracks =
                    catalogArtistTracks[artistId].orEmpty().map {
                        autoItem("zenstream:track:${it.id}", it.name, true, false, it)
                    }
                (releases + tracks).distinctBy { it.mediaId }
            }
            else -> emptyList()
        }

    private fun autoItem(
        id: String,
        title: String,
        playable: Boolean,
        browsable: Boolean,
        catalogItem: CatalogMediaItem? = null,
    ): MediaItem =
        MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist(catalogItem?.albumArtist)
                    .setAlbumTitle(catalogItem?.album)
                    .setIsPlayable(playable)
                    .setIsBrowsable(browsable)
                    .apply {
                        authenticatedArtworkUri(catalogItem)?.let(::setArtworkUri)
                    }
                    .build()
            )
            .build()

    private fun grantLocalArtwork(packageName: String, uri: Uri) {
        runCatching { grantUriPermission(packageName, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    private suspend fun localArtworkUri(profile: String, item: CatalogMediaItem): Uri? {
        val key = "$profile:${item.id}"
        localArtworkUris[key]?.let {
            return it
        }
        val file =
            offline.audio.artwork(profile, item.id)
                ?: item.albumId?.let { offline.audio.artwork(profile, it) }
                ?: return null
        val uri =
            com.zenstream.zenstreammobile.offline.OfflineArtworkProvider.uri(
                this,
                profile,
                file.name.substringBefore('.'),
            )
        localArtworkUris[key] = uri
        while (localArtworkUris.size > 256) localArtworkUris.remove(localArtworkUris.keys.first())
        artworkControllers.forEach { grantLocalArtwork(it, uri) }
        return uri
    }

    private fun authenticatedArtworkUri(
        item: CatalogMediaItem?,
        account: AuthSession? = catalogSession,
    ): Uri? {
        if (OfflineRuntime.ENABLED) {
            localArtworkUris["${offline.connection.state.value.profile}:${item?.id}"]?.let {
                return it
            }
            if (offline.connection.state.value.mode == ConnectionMode.OFFLINE) return null
        }
        account ?: return null
        val ticket =
            (account.artworkTicket ?: account.resourceTicket)?.takeIf(String::isNotBlank)
                ?: return null
        val artworkItem =
            item?.withPrimaryArtworkFallback(
                item.albumId?.let { albumId ->
                    catalogAlbums.values.asSequence().flatten().firstOrNull { it.id == albumId }
                }
            )
        val path =
            artworkItem?.imageTags?.get("Primary")?.takeIf { it.startsWith("/api/") } ?: return null
        return runCatching {
                val absolute = resolveSameOriginUrl(account.serverUrl, path)
                Uri.parse(
                    absolute
                        .toHttpUrl()
                        .newBuilder()
                        .addQueryParameter("access", ticket)
                        .build()
                        .toString()
                )
            }
            .getOrNull()
    }

    private fun autoItemForId(mediaId: String): MediaItem? {
        return when {
            mediaId == "zenstream:root" -> autoItem(mediaId, "ZenStream Music", false, true)
            mediaId.startsWith("zenstream:library:") -> {
                val libraryId = mediaId.removePrefix("zenstream:library:")
                catalogLibraries
                    .firstOrNull { it.id == libraryId }
                    ?.let {
                        autoItem(mediaId, it.name, false, true)
                    }
            }
            mediaId.startsWith("zenstream:albums:") -> {
                val libraryId = mediaId.removePrefix("zenstream:albums:")
                catalogLibraries
                    .firstOrNull { it.id == libraryId }
                    ?.let {
                        autoItem(mediaId, "Albums", false, true)
                    }
            }
            mediaId.startsWith("zenstream:artists:") -> {
                val libraryId = mediaId.removePrefix("zenstream:artists:")
                catalogLibraries
                    .firstOrNull { it.id == libraryId }
                    ?.let {
                        autoItem(mediaId, "Artists", false, true)
                    }
            }
            mediaId.startsWith("zenstream:track:") -> {
                val id = mediaId.removePrefix("zenstream:track:")
                catalogTracks.values
                    .flatten()
                    .firstOrNull { it.id == id }
                    ?.let {
                        autoItem(mediaId, it.name, true, false, it)
                    }
            }
            mediaId.startsWith("zenstream:album:") -> {
                val id = mediaId.removePrefix("zenstream:album:")
                catalogAlbums.values
                    .flatten()
                    .firstOrNull { it.id == id }
                    ?.let {
                        autoItem(mediaId, it.name, false, true, it)
                    }
            }
            mediaId.startsWith("zenstream:artist:") -> {
                val id = mediaId.removePrefix("zenstream:artist:")
                (catalogArtists.values.flatten() + catalogMediaArtists())
                    .firstOrNull { it.id == id }
                    ?.let {
                        autoItem(mediaId, it.name, false, true, it)
                    }
            }
            else -> null
        }
    }

    private fun catalogMediaArtists(): List<CatalogMediaItem> =
        catalogArtistAlbums.keys.map { id ->
            catalogArtists.values.flatten().firstOrNull { it.id == id }
                ?: CatalogMediaItem(id = id, name = id, type = "MusicArtist")
        }

    private fun AudioQueueSnapshot.toPlayerState(): AudioPlayerState =
        AudioPlayerState(
            offlineOnly = offlineOnly,
            queue = entries,
            currentIndex =
                if (entries.isEmpty()) -1 else currentIndex.coerceIn(0, entries.lastIndex),
            positionSeconds = positionSeconds.toLong(),
            positionMillis = (positionSeconds * 1000).toLong(),
            durationSeconds =
                (durationSeconds
                        ?: entries
                            .getOrNull(currentIndex.coerceIn(0, entries.lastIndex.coerceAtLeast(0)))
                            ?.track
                            ?.durationSeconds)
                    ?.takeIf { it.isFinite() && it >= 0.0 }
                    ?.toLong() ?: 0L,
            shuffle = shuffle,
            repeatMode = repeatMode,
            sourceFormat =
                sourceFormat.takeIf { sourceEntryId == entries.getOrNull(currentIndex)?.entryId },
            sourceBitrate =
                sourceBitrate.takeIf { sourceEntryId == entries.getOrNull(currentIndex)?.entryId },
            sourceSampleRate =
                sourceSampleRate.takeIf {
                    sourceEntryId == entries.getOrNull(currentIndex)?.entryId
                },
            playbackMode =
                playbackMode.takeIf { sourceEntryId == entries.getOrNull(currentIndex)?.entryId },
            playedEntryIds = playedEntryIds,
        )

    private fun AudioPlayerState.toSnapshot(account: AudioQueueIdentity): AudioQueueSnapshot =
        AudioQueueSnapshot(
            offlineOnly = offlineOnly,
            serverUrl = account.serverUrl,
            userId = account.userId,
            entries = queue,
            currentIndex = currentIndex.coerceIn(0, queue.lastIndex.coerceAtLeast(0)),
            positionSeconds = observedPlayerPositionMs() / 1000.0,
            shuffle = shuffle,
            repeatMode = repeatMode,
            playedEntryIds = playedEntryIds,
            durationSeconds = durationSeconds.toDouble().takeIf { it > 0L },
            sourceEntryId = currentEntry?.entryId,
            sourceFormat = sourceFormat,
            sourceBitrate = sourceBitrate,
            sourceSampleRate = sourceSampleRate,
            playbackMode = playbackMode,
        )

    companion object {
        private const val AUDIO_TAG = "ZenStreamAudio"
        private const val PROGRESS_INTERVAL_MILLIS = 10_000L
        private const val PERSIST_DEBOUNCE_MILLIS = 250L
        private const val DATA_SAVER_CAPABILITY_TTL_MILLIS = 60_000L
        private const val SHUTDOWN_FLUSH_TIMEOUT_MILLIS = 2_000L
        private const val PLAY_START_ATTEMPTS = 3
        private const val PLAY_START_RETRY_DELAY_MILLIS = 250L
        private const val AUTO_PAGE_SIZE = 100
        private const val AUTO_MAX_ALBUMS = 1_000
        private const val AUTO_ARTIST_LIMIT = 100

        private fun primaryArtist(item: CatalogMediaItem): String =
            item.artistCredits.firstOrNull()?.name
                ?: item.albumArtist
                ?: item.artists.firstOrNull()
                ?: "Unknown artist"

        private fun resolveSameOriginUrl(server: String, candidate: String): String {
            val base = server.toHttpUrl()
            val value = base.resolve(candidate) ?: error("Invalid playback URL")
            require(
                value.scheme == base.scheme && value.host == base.host && value.port == base.port
            ) {
                "Rejected cross-origin playback URL"
            }
            return value.toString()
        }
    }
}
