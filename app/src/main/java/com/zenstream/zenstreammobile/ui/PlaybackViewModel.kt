package com.zenstream.zenstreammobile.ui

import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.widget.Toast
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.data.CatalogException
import com.zenstream.zenstreammobile.data.CatalogRepository
import com.zenstream.zenstreammobile.data.HlsViewerControl
import com.zenstream.zenstreammobile.data.InitialVideoProfileUnavailable
import com.zenstream.zenstreammobile.data.MobileVideoQuality
import com.zenstream.zenstreammobile.data.PlaybackPreference
import com.zenstream.zenstreammobile.data.StreamingNetworkPolicy
import com.zenstream.zenstreammobile.data.StreamingTransport
import com.zenstream.zenstreammobile.data.SyncplayManager
import com.zenstream.zenstreammobile.data.VIDEO_ADAPTIVE_PROFILE
import com.zenstream.zenstreammobile.data.WifiStreamingRequired
import com.zenstream.zenstreammobile.data.activeSubtitleCues
import com.zenstream.zenstreammobile.data.catalogStatusCode
import com.zenstream.zenstreammobile.data.currentVideoNetworkHint
import com.zenstream.zenstreammobile.data.initialVideoProfile
import com.zenstream.zenstreammobile.data.isCurrentSubtitleRequest
import com.zenstream.zenstreammobile.data.isStablePlaybackLeaseRenewal
import com.zenstream.zenstreammobile.data.mobileVideoProfile
import com.zenstream.zenstreammobile.data.parseWebVttCues
import com.zenstream.zenstreammobile.data.playbackMimeType
import com.zenstream.zenstreammobile.data.playbackUrlWithAccess
import com.zenstream.zenstreammobile.data.runSyncplayAction
import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.model.MediaItem
import com.zenstream.zenstreammobile.model.MediaStream
import com.zenstream.zenstreammobile.model.MpvPlaybackSettings
import com.zenstream.zenstreammobile.model.PlaybackData
import com.zenstream.zenstreammobile.model.PlaybackOptions
import com.zenstream.zenstreammobile.model.PlaybackSegment
import com.zenstream.zenstreammobile.model.PlaybackTimeDisplayMode
import com.zenstream.zenstreammobile.model.PlayerEngine
import com.zenstream.zenstreammobile.model.SubtitleCue
import com.zenstream.zenstreammobile.model.SubtitleStyle
import com.zenstream.zenstreammobile.model.SyncplayGroup
import com.zenstream.zenstreammobile.model.SyncplayUiState
import com.zenstream.zenstreammobile.model.TrickplayManifest
import com.zenstream.zenstreammobile.model.ViewerCommand
import com.zenstream.zenstreammobile.model.ViewerCommandAck
import com.zenstream.zenstreammobile.offline.DownloadPlaybackSourceMatch
import com.zenstream.zenstreammobile.offline.LocalPlaybackFailure
import com.zenstream.zenstreammobile.offline.LocalPlaybackUnavailable
import com.zenstream.zenstreammobile.offline.OfflineNetworkPolicy
import com.zenstream.zenstreammobile.offline.PlaybackSourcePreference
import com.zenstream.zenstreammobile.offline.ResolvedPlaybackSource
import com.zenstream.zenstreammobile.offline.ServerReachability
import com.zenstream.zenstreammobile.offline.downloadedAudioOrdinal
import com.zenstream.zenstreammobile.offline.knownHdr
import com.zenstream.zenstreammobile.offline.offlinePlaybackCheckpointProfileId
import com.zenstream.zenstreammobile.offline.subtitleText
import com.zenstream.zenstreammobile.offline.videoData
import com.zenstream.zenstreammobile.ui.player.EngineState
import com.zenstream.zenstreammobile.ui.player.Media3DecoderControl
import com.zenstream.zenstreammobile.ui.player.Media3FailureKind
import com.zenstream.zenstreammobile.ui.player.Media3PlaybackDetails
import com.zenstream.zenstreammobile.ui.player.Media3ServerRecovery
import com.zenstream.zenstreammobile.ui.player.Media3SourceContext
import com.zenstream.zenstreammobile.ui.player.PlaybackEngine
import com.zenstream.zenstreammobile.ui.player.VideoDecoderPreference
import com.zenstream.zenstreammobile.ui.player.createPlaybackEngine
import com.zenstream.zenstreammobile.ui.player.playbackRecoveryMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class DownloadSyncplayPrompt {
    StreamConfirmation,
    Reconnecting,
    RoomEnded,
}

private fun SyncplayGroup.downloadSourceMatch() =
    DownloadPlaybackSourceMatch(mediaSourceId, mediaSourceRevision)

data class PlaybackUiState(
    val loading: Boolean = true,
    val local: Boolean = false,
    val canStream: Boolean = false,
    val engineInstance: Long = 0,
    val error: PlaybackUiError? = null,
    val itemName: String = "",
    val itemId: String = "",
    val playback: PlaybackData? = null,
    val engineType: PlayerEngine = PlayerEngine.MPV,
    val timeDisplayMode: PlaybackTimeDisplayMode = PlaybackTimeDisplayMode.Remaining,
    val showDebugIcon: Boolean = false,
    val autoplayNextEpisode: Boolean = true,
    val watchHistoryEnabled: Boolean = true,
    val engine: EngineState = EngineState(),
    val selectedAudio: Int? = null,
    val selectedSubtitle: Int? = null,
    val selectedQuality: Int = 0,
    val initialVideoProfileUnavailable: Boolean = false,
    val subtitleStyle: SubtitleStyle = SubtitleStyle(),
    val subtitleCues: List<SubtitleCue> = emptyList(),
    val subtitleOffset: Double = 0.0,
    val mediaOriginSeconds: Double = 0.0,
    val segments: List<PlaybackSegment> = emptyList(),
    val previousEpisode: MediaItem? = null,
    val nextEpisode: MediaItem? = null,
    val episodeNeighborsLoaded: Boolean = false,
    val nextEpisodeUnavailable: Boolean = false,
    val nextUpDismissed: Boolean = false,
    val closeRequested: Boolean = false,
    val syncplaySettling: Boolean = false,
    val downloadSyncplayPrompt: DownloadSyncplayPrompt? = null,
) {
    val activeCues: List<SubtitleCue>
        get() = activeCuesAt(engine.positionSeconds)

    fun activeCuesAt(positionSeconds: Double): List<SubtitleCue> =
        activeSubtitleCues(
            cues = subtitleCues,
            positionSeconds = positionSeconds,
            offsetSeconds = subtitleOffset,
            timelineOriginSeconds = mediaOriginSeconds,
        )

    fun activeSegmentAt(positionSeconds: Double): PlaybackSegment? = segments.firstOrNull {
        positionSeconds >= it.startSeconds && positionSeconds < it.endSeconds
    }
}

internal fun shouldClearPlayedOnPlaybackStart(
    isPlaying: Boolean,
    played: Boolean,
    resetAlreadyRequested: Boolean,
): Boolean = isPlaying && played && !resetAlreadyRequested

internal fun shouldRecoverPlaybackError(mode: String?, alreadyRecovered: Boolean): Boolean =
    !alreadyRecovered && mode in setOf(null, "direct", "remux")

internal fun playbackSourcePreference(
    streamRequestedForItemId: String?,
    currentItemId: String,
    offlineOnly: Boolean,
    hasSession: Boolean,
): PlaybackSourcePreference =
    when {
        streamRequestedForItemId == currentItemId -> PlaybackSourcePreference.STREAM
        offlineOnly || !hasSession -> PlaybackSourcePreference.DOWNLOAD_ONLY
        else -> PlaybackSourcePreference.PREFER_DOWNLOAD
    }

internal fun syncplayShouldAutoplay(
    room: SyncplayGroup?,
    participantId: String,
    itemId: String,
): Boolean {
    if (room?.itemId != itemId) return true
    val member = room.members.firstOrNull { it.participantId == participantId }
    return member?.watchingTogether != true
}

internal fun selectSubtitleTrack(
    currentTrack: Int?,
    selectionInitialized: Boolean,
    subtitles: List<MediaStream>,
    preferredLanguage: String? = null,
): Int? {
    if (selectionInitialized) {
        return currentTrack?.takeIf { selected -> subtitles.any { it.index == selected } }
    }
    return currentTrack ?: preferredSubtitleIndex(subtitles, preferredLanguage)
}

internal fun shouldHandlePlaybackCompletion(
    ended: Boolean,
    transitionInProgress: Boolean,
    handledCompletionGeneration: Long,
    playbackGeneration: Long,
): Boolean = ended && !transitionInProgress && handledCompletionGeneration != playbackGeneration

internal fun shouldPersistRemoteCompletion(
    isLocalPlayback: Boolean,
    watchHistoryEnabled: Boolean,
): Boolean = !isLocalPlayback && watchHistoryEnabled

internal enum class EpisodeCompletionAction {
    WAIT_FOR_NEIGHBORS,
    PLAY_NEXT,
    CLOSE,
}

internal fun episodeCompletionAction(
    episodeNeighborsLoaded: Boolean,
    nextEpisode: MediaItem?,
    autoplayNextEpisode: Boolean = true,
    nextUpDismissed: Boolean = false,
): EpisodeCompletionAction =
    when {
        !episodeNeighborsLoaded -> EpisodeCompletionAction.WAIT_FOR_NEIGHBORS
        nextEpisode == null -> EpisodeCompletionAction.CLOSE
        !autoplayNextEpisode || nextUpDismissed -> EpisodeCompletionAction.CLOSE
        else -> EpisodeCompletionAction.PLAY_NEXT
    }

internal fun isUsableTrickplayManifest(manifest: TrickplayManifest?): Boolean {
    if (manifest == null || !manifest.state.equals("ready", ignoreCase = true)) return false
    return manifest.frameWidth > 0 &&
        manifest.frameHeight > 0 &&
        manifest.intervalSeconds.isFinite() &&
        manifest.intervalSeconds > 0.0 &&
        manifest.columns > 0 &&
        manifest.rows > 0 &&
        manifest.frameCount > 0 &&
        manifest.sheets.isNotEmpty()
}

internal fun shouldLoadTrickplay(manifest: TrickplayManifest?): Boolean =
    !isUsableTrickplayManifest(manifest)

internal fun shouldApplyTrickplayManifest(
    loadGeneration: Long,
    playbackGeneration: Long,
    currentSourceId: String?,
    requestedSourceId: String?,
    manifest: TrickplayManifest?,
): Boolean {
    if (loadGeneration != playbackGeneration || !isUsableTrickplayManifest(manifest)) {
        return false
    }
    return (currentSourceId == null || manifest?.sourceId == currentSourceId) &&
        (requestedSourceId == null || manifest?.sourceId == requestedSourceId)
}

private data class PlaybackProgressSnapshot(
    val itemId: String,
    val positionSeconds: Double,
    val durationSeconds: Double,
    val paused: Boolean,
    val sessionId: String?,
    val playbackGeneration: Long,
)

private const val PLAYBACK_TAG = "ZenStreamPlayback"
private const val PLAYBACK_SOURCE_CHANGED = "Playback source changed"
private const val SYNCPLAY_MEDIA_ACTION = "media"
private const val TRICKPLAY_MANIFEST_ATTEMPTS = 12
private const val TRICKPLAY_MANIFEST_RETRY_MILLIS = 1_000L

private fun redactPlaybackUrl(value: String?): String =
    value.orEmpty().replace(Regex("(?i)([?&]access=)[^&\\s\\\"']+"), "$1<redacted>")

class PlaybackViewModel(
    private val repository: CatalogRepository,
    private val session: AuthSession?,
    initialItemId: String,
    private val appContext: Context,
    private val initialAudioStreamId: Int? = null,
    private val initialSubtitleStreamIndex: Int? = null,
    private val hasInitialSubtitleSelection: Boolean = false,
    private val syncplay: SyncplayManager? = null,
    private val offlineProfileId: String? = null,
    private val offlineOnly: Boolean = false,
) : ViewModel() {
    private val _uiState = MutableStateFlow(PlaybackUiState(itemId = initialItemId))
    val uiState: StateFlow<PlaybackUiState> = _uiState.asStateFlow()
    private var playbackEngine: PlaybackEngine? = null
    private var resolvedSource: ResolvedPlaybackSource? = null
    private var streamRequestedForItemId: String? = null
    private var policyStopped = false
    private val streamingNetworkPolicy = StreamingNetworkPolicy(appContext)
    private var preferredEngine = PlayerEngine.MPV
    private var remoteOnMobileData: Boolean? = null
    private var remoteMobileVideoQuality: MobileVideoQuality? = null
    private var interruptedStreamingPosition: Double? = null

    private fun canStream(): Boolean =
        session != null && OfflineNetworkPolicy.allowed && streamingNetworkPolicy.allowsStreaming()

    private val remoteSession: AuthSession
        get() = requireNotNull(session) { "Sign in to stream this item." }

    private var engineJob: Job? = null
    private var progressJob: Job? = null
    private var viewerHeartbeatJob: Job? = null
    private var hlsViewerControl: HlsViewerControl? = null
    private var playbackAccessJob: Job? = null
    private var progressFlushJob: Job? = null
    private val progressReportingScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val progressMutationMutex = Mutex()
    private var playbackLoadJob: Job? = null
    private var trickplayJob: Job? = null
    private var subtitleJob: Job? = null
    private var episodeNeighborsJob: Job? = null
    private var playbackGeneration = 0L
    private var subtitleGeneration = 0L
    private var mediaOriginSeconds = 0.0
    private val media3ServerRecovery = Media3ServerRecovery()
    private val playbackAccessRecovery = PlaybackAccessRecovery()
    private var recovered = false
    private var playedResetRequested = false
    private var subtitleSelectionInitialized = false
    private var currentItemId = initialItemId
    private var handledCompletionGeneration = -1L
    private var pendingCompletionGeneration: Long? = null
    private var transitionInProgress = false
    private var syncplayTimelineKey: String? = null
    private var syncplaySpeedRoomId: String? = null
    private var personalPlaybackSpeed = 1f
    private var downloadRoomId: String? = null
    private var disconnectedAtRecoveryEpoch: Long? = null
    private var playbackPreference: PlaybackPreference? = null
    private val handledViewerCommands = linkedMapOf<String, ViewerCommandAck>()
    private val viewerCommandAcks = mutableListOf<ViewerCommandAck>()
    private val closeCleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var closeCleanupJob: Job? = null
    private var backgrounded = false
    private var backgroundRecoveryJob: Job? = null
    private var backgroundRecoveryGeneration = 0L
    private var mpvPlaybackSettings = MpvPlaybackSettings()
    // Per player, not written to account settings. A manual cap carries through ordinary episodes.
    private var manualQualityBitrate: Int? = null
    private var failedVideoAutoOptions: PlaybackOptions? = null
    private var videoProfileCapabilities: Pair<Long, Set<String>>? = null

    init {
        subtitleSelectionInitialized = hasInitialSubtitleSelection
        syncplay?.let { manager ->
            viewModelScope.launch {
                manager.state.collect { state ->
                    if (
                        state.active?.id != syncplaySpeedRoomId ||
                            state.currentMember()?.watchingTogether != true
                    ) {
                        restorePersonalPlaybackSpeed()
                    }
                    updateDownloadSyncplayConnection(state)
                }
            }
        }
        viewModelScope.launch {
            val engineType = repository.playerEngine.first()
            preferredEngine = engineType
            streamingNetworkPolicy.settings = repository.mobileStreamingSettings.first()
            mpvPlaybackSettings =
                MpvPlaybackSettings(
                    videoOutput = repository.mpvVideoOutput.first(),
                    profile = repository.mpvVideoProfile.first(),
                    scaler = repository.mpvVideoScaler.first(),
                )
            val timeDisplayMode = repository.playbackTimeDisplayMode.first()
            val autoplayNextEpisode = repository.autoplayNextEpisode.first()
            val offlineRuntime = repository.offline
            val connectionState = offlineRuntime?.connection?.state?.first { it.initialized }
            val localProfileId = offlineProfileId ?: connectionState?.profile
            val localRequested =
                offlineOnly ||
                    session == null ||
                    !OfflineNetworkPolicy.allowed ||
                    offlineRuntime?.let { runtime ->
                        com.zenstream.zenstreammobile.offline.OfflineRuntime.ENABLED &&
                            localProfileId != null &&
                            runtime.database
                                .offline()
                                .playbackCandidates(localProfileId, currentItemId, 1)
                                .isNotEmpty()
                    } == true
            val subtitleStyle = repository.loadSubtitleStyle()
            val shouldRefreshPlaybackPreference =
                !localRequested ||
                    (!offlineOnly &&
                        session != null &&
                        OfflineNetworkPolicy.allowed &&
                        connectionState?.reachability == ServerReachability.REACHABLE)
            val (watchHistoryEnabled, startupPlaybackPreference) =
                loadVideoStartupPreferences(
                    loadWatchHistoryEnabled = {
                        runCatching {
                                if (localRequested) repository.watchHistoryEnabled.first()
                                else repository.loadWatchHistoryPreference()
                            }
                            .getOrElse { repository.watchHistoryEnabled.first() }
                    },
                    loadPlaybackPreference = {
                        val cached =
                            runCatching { repository.cachedPlaybackPreference(localProfileId) }
                                .getOrNull()
                        if (shouldRefreshPlaybackPreference) {
                            runCatching { repository.loadPlaybackPreference() }.getOrNull()
                                ?: cached
                        } else {
                            cached
                        }
                    },
                )
            ensureActive()
            playbackPreference = startupPlaybackPreference
            _uiState.value =
                _uiState.value.copy(
                    engineType = engineType,
                    timeDisplayMode = timeDisplayMode,
                    autoplayNextEpisode = autoplayNextEpisode,
                    watchHistoryEnabled = watchHistoryEnabled,
                    subtitleStyle = subtitleStyle,
                    selectedSubtitle = initialSubtitleStreamIndex,
                )
            createEngine(engineType)
            val preferredAudio =
                if (!localRequested && initialAudioStreamId == null) {
                    resolvePreferredVideoAudio(remoteSession, currentItemId)
                } else null
            ensureActive()
            loadPlayback(
                PlaybackOptions(
                    audioStreamId = initialAudioStreamId ?: preferredAudio?.second,
                    sourceId = preferredAudio?.first,
                ),
                allowInitialVideoAuto = true,
            )
        }
        viewModelScope.launch {
            repository.showDebugIcon.collectLatest { enabled ->
                _uiState.value = _uiState.value.copy(showDebugIcon = enabled)
            }
        }
        viewModelScope.launch {
            repository.autoplayNextEpisode.collectLatest { enabled ->
                _uiState.value = _uiState.value.copy(autoplayNextEpisode = enabled)
            }
        }
        viewModelScope.launch {
            repository.watchHistoryEnabled.collectLatest { enabled ->
                _uiState.value = _uiState.value.copy(watchHistoryEnabled = enabled)
            }
        }
        viewModelScope.launch {
            combine(repository.mobileStreamingSettings, streamingNetworkPolicy.transports) {
                    settings,
                    transport ->
                    streamingNetworkPolicy.settings = settings
                    transport
                }
                .collect(::applyStreamingNetwork)
        }
        repository.offline?.let { runtime ->
            viewModelScope.launch {
                combine(runtime.connection.state, runtime.catalogRevision) { policy, _ -> policy }
                    .collect { policy ->
                        val local = resolvedSource as? ResolvedPlaybackSource.Local
                        if (
                            local != null &&
                                (policy.profile != local.profile.id ||
                                    runtime.database.offline().profile(local.profile.id)?.locked !=
                                        false)
                        ) {
                            playbackEngine?.stop()
                            requestClose()
                        } else if (
                            resolvedSource is ResolvedPlaybackSource.Remote &&
                                policy.mode ==
                                    com.zenstream.zenstreammobile.offline.ConnectionMode.OFFLINE
                        ) {
                            policyStopped = true
                            invalidateActivePlaybackLoad()
                            playbackEngine?.stop()
                            _uiState.value =
                                _uiState.value.copy(
                                    loading = false,
                                    error = PlaybackUiError.OfflineModeStreamStopped,
                                    canStream = false,
                                )
                        } else {
                            if (!OfflineNetworkPolicy.allowed) {
                                downloadRoomId = null
                                disconnectedAtRecoveryEpoch = null
                                syncplayTimelineKey = null
                                restorePersonalPlaybackSpeed()
                            }
                            _uiState.value =
                                _uiState.value.copy(
                                    canStream = canStream(),
                                    downloadSyncplayPrompt =
                                        _uiState.value.downloadSyncplayPrompt.takeIf {
                                            OfflineNetworkPolicy.allowed
                                        },
                                )
                        }
                    }
            }
        }
    }

    private fun applyStreamingNetwork(transport: StreamingTransport) {
        val state = _uiState.value
        val canStream = canStream()
        _uiState.value = state.copy(canStream = canStream)
        if (resolvedSource !is ResolvedPlaybackSource.Remote) return
        if (!streamingNetworkPolicy.allowsStreaming()) {
            stopVideoForWifi()
            return
        }
        val media3Required =
            streamingNetworkPolicy.settings.wifiOnly && state.engineType != PlayerEngine.MEDIA3
        val changedMobileNetwork =
            transport != StreamingTransport.UNKNOWN &&
                remoteOnMobileData != null &&
                remoteOnMobileData != (transport == StreamingTransport.CELLULAR)
        val changedMobileQuality =
            transport == StreamingTransport.CELLULAR &&
                remoteMobileVideoQuality != null &&
                remoteMobileVideoQuality != streamingNetworkPolicy.settings.video &&
                manualQualityBitrate == null
        if (
            policyStopped ||
                state.loading ||
                (!media3Required && !changedMobileNetwork && !changedMobileQuality)
        )
            return
        val playback = state.playback ?: return
        val wasPlaying = !viewerPaused()
        interruptedStreamingPosition = currentPlayerPositionSeconds()
        playbackEngine?.stop()
        loadPlayback(
            PlaybackOptions(sourceId = playback.source.id, audioStreamId = state.selectedAudio),
            playWhenReadyOverride = wasPlaying,
            allowInitialVideoAuto = true,
        )
    }

    private fun stopVideoForWifi() {
        if (policyStopped) return
        interruptedStreamingPosition = currentPlayerPositionSeconds()
        policyStopped = true
        invalidateActivePlaybackLoad()
        playbackEngine?.stop()
        _uiState.value =
            _uiState.value.copy(
                loading = false,
                syncplaySettling = false,
                error = PlaybackUiError.WifiStreamingRequired,
                canStream = false,
                engine = _uiState.value.engine.copy(isPlaying = false, isBuffering = false),
            )
        transitionInProgress = false
    }

    private fun createEngine(type: PlayerEngine) {
        engineJob?.cancel()
        playbackEngine?.release()
        playbackEngine =
            createPlaybackEngine(
                type,
                appContext,
                mpvPlaybackSettings,
                streamingNetworkPolicy::requireStreamingAllowed,
            )
        engineJob = viewModelScope.launch {
            var lastMedia3Failure = 0L
            playbackEngine?.state?.collectLatest { state ->
                if (
                    resolvedSource is ResolvedPlaybackSource.Remote &&
                        !streamingNetworkPolicy.allowsStreaming()
                ) {
                    stopVideoForWifi()
                    return@collectLatest
                }
                publishEngineState(state)
                recoverLocalEngine(state)
                val media3 = state.media3
                val failureKind = media3?.failureKind
                if (
                    state.error != null &&
                        failureKind != null &&
                        media3.failureSequence > lastMedia3Failure &&
                        canRecoverRemoteEngine()
                ) {
                    lastMedia3Failure = media3.failureSequence
                    if (recoverRemoteMedia3(state, media3, failureKind)) {
                        return@collectLatest
                    }
                }
                recoverRemoteMpv(state)
                if (state.ended) onPlaybackEnded()
            }
        }
    }

    private fun publishEngineState(state: EngineState) {
        val wasPaused = viewerPaused()
        val current = _uiState.value
        _uiState.value =
            current.copy(
                engine = state,
                error =
                    when {
                        policyStopped || current.initialVideoProfileUnavailable -> current.error
                        current.loading -> null
                        else -> playbackEngineUiError(state.error, state.media3?.terminalReason)
                    },
            )
        observeEngineProgress(state, wasPaused)
        val manager = syncplay.takeIf {
            OfflineNetworkPolicy.allowed && _uiState.value.downloadSyncplayPrompt == null
        }
        val room = manager?.state?.value?.active
        settleSyncplayTimelineIfReady(room, state, manager?.serverNow() ?: 0.0)
        if (state.error != null) {
            val playback = _uiState.value.playback
            Log.w(
                PLAYBACK_TAG,
                "engine error item=$currentItemId mode=${playback?.mode.orEmpty()} sessionId=${playback?.sessionId.orEmpty()} error=${state.error} recovered=$recovered",
            )
        }
        clearPlayedOnPlaybackStart(state)
    }

    private fun observeEngineProgress(state: EngineState, wasPaused: Boolean) {
        val paused = viewerPaused()
        val loading = _uiState.value.loading
        if (hlsViewerControl != null && wasPaused != paused && !loading) {
            hlsViewerControl?.sendState()
            if (paused) flushProgress()
        }
        playbackAccessRecovery.observeProgress(
            playbackAccessIdentity(),
            state.positionSeconds,
            state.ready && state.isPlaying && !loading,
            pausedReady = state.ready && state.media3?.playWhenReady == false && !loading,
        )
    }

    private fun recoverLocalEngine(state: EngineState) {
        val current = _uiState.value
        if (
            state.error != null &&
                current.local &&
                playbackEngine?.recoverLocal(state.errorTrackType) == true
        ) {
            _uiState.value =
                _uiState.value.copy(
                    error = null,
                    engineInstance = _uiState.value.engineInstance + 1,
                )
        }
    }

    private fun canRecoverRemoteEngine(): Boolean {
        val current = _uiState.value
        return !current.local && !current.loading && !current.initialVideoProfileUnavailable
    }

    private fun recoverRemoteMedia3(
        state: EngineState,
        media3: Media3PlaybackDetails,
        failureKind: Media3FailureKind,
    ): Boolean {
        val current = _uiState.value
        val nextMode =
            media3ServerRecovery.nextMode(
                identity = "$currentItemId:${current.playback?.source?.id.orEmpty()}",
                currentMode = current.playback?.mode,
                audioFailure = state.errorTrackType == androidx.media3.common.C.TRACK_TYPE_AUDIO,
                kind = failureKind,
                hdr = media3.hdr,
            )
        if (recoverPlaybackAccess(media3.httpStatusCode, media3.playWhenReady)) return true
        if (nextMode != null && current.playback?.videoStreamingProfile == null) {
            Log.i(PLAYBACK_TAG, "Media3 server recovery mode=$nextMode")
            loadPlayback(
                PlaybackOptions(
                    requestedMode = nextMode,
                    maxStreamingBitrate = current.selectedQuality.takeIf { it > 0 },
                    sourceId = current.playback?.source?.id,
                    audioStreamId = current.selectedAudio,
                ),
                playWhenReadyOverride = media3.playWhenReady,
            )
        }
        return false
    }

    private fun recoverRemoteMpv(state: EngineState) {
        val current = _uiState.value
        val previousMode = current.playback?.mode
        if (
            current.engineType == PlayerEngine.MEDIA3 ||
                state.error == null ||
                !canRecoverRemoteEngine() ||
                current.playback?.videoStreamingProfile != null ||
                !shouldRecoverPlaybackError(previousMode, recovered)
        )
            return

        recovered = true
        val recoveryMode = playbackRecoveryMode(state.errorTrackType)
        Log.w(
            PLAYBACK_TAG,
            "performing single $recoveryMode recovery item=$currentItemId previousMode=${previousMode.orEmpty()}",
        )
        loadPlayback(
            PlaybackOptions(
                requestedMode = recoveryMode,
                sourceId = current.playback?.source?.id,
                audioStreamId = current.selectedAudio,
            )
        )
    }

    private fun configurePlaybackSource(
        data: PlaybackData,
        local: ResolvedPlaybackSource.Local?,
    ) {
        val videoStreams =
            data.source.mediaStreams.filter {
                it.type.equals("video", true) && !it.isAttachedPicture
            }
        val hdr =
            local?.knownHdr() == true ||
                videoStreams.any {
                    it.colorTransfer in setOf("smpte2084", "arib-std-b67") ||
                        it.codec in setOf("dvhe", "dvh1")
                }
        playbackEngine?.setKnownHdr(hdr)
        (playbackEngine as? Media3DecoderControl)?.configureSource(
            Media3SourceContext(
                identity =
                    if (local != null)
                        "${local.profile.id}:${local.asset.id}:${local.asset.sourceRevision}"
                    else "$currentItemId:${data.source.id.orEmpty()}",
                expectedVideo =
                    videoStreams.isNotEmpty() ||
                        data.item.type.orEmpty().lowercase() in setOf("movie", "episode"),
                hdr = hdr,
                mode = data.mode,
                audioStreamId = _uiState.value.selectedAudio,
            )
        )
    }

    private fun clearPlayedOnPlaybackStart(state: EngineState) {
        if (!_uiState.value.watchHistoryEnabled) return
        val playback = _uiState.value.playback ?: return
        if (
            !shouldClearPlayedOnPlaybackStart(
                state.isPlaying,
                playback.item.played,
                playedResetRequested,
            )
        )
            return

        // Set this before launching so the engine ticker cannot enqueue duplicate
        // DELETE requests while the first request is in flight.
        playedResetRequested = true
        if (_uiState.value.local) {
            val source = resolvedSource as? ResolvedPlaybackSource.Local ?: return
            viewModelScope.launch {
                runCatching {
                        repository.offline
                            ?.playbackState
                            ?.setPlayed(
                                source.profile.id,
                                playback.item.id,
                                false,
                            )
                    }
                    .onSuccess {
                        val current = _uiState.value.playback
                        if (current?.item?.id == playback.item.id) {
                            _uiState.value =
                                _uiState.value.copy(
                                    playback =
                                        current.copy(
                                            item =
                                                current.item.copy(
                                                    played = false,
                                                    playedPercentage = 0.0,
                                                    playbackPositionTicks = 0,
                                                )
                                        )
                                )
                        }
                    }
                    .onFailure { playedResetRequested = false }
            }
            return
        }
        viewModelScope.launch {
            runCatching { repository.setPlayed(remoteSession, playback.item.id, false) }
                .onSuccess {
                    val current = _uiState.value.playback
                    if (current?.item?.id == playback.item.id) {
                        _uiState.value =
                            _uiState.value.copy(
                                playback = current.copy(item = current.item.copy(played = false))
                            )
                    }
                }
                .onFailure {
                    // Match the web player: a failed reset may be retried on the
                    // next play-state update.
                    playedResetRequested = false
                }
        }
    }

    fun createView(context: Context, hosted: Boolean = false): View? {
        (playbackEngine as? com.zenstream.zenstreammobile.ui.player.Media3PlaybackEngine)?.hosted =
            hosted
        return runCatching { playbackEngine?.createView(context) }
            .getOrElse {
                fallbackToMedia3()
                (playbackEngine as? com.zenstream.zenstreammobile.ui.player.Media3PlaybackEngine)
                    ?.hosted = hosted
                playbackEngine?.createView(context)
            }
    }

    private fun fallbackToMedia3() {
        if (_uiState.value.engineType == PlayerEngine.MEDIA3) return
        val currentPosition = currentPlayerPositionSeconds()
        createEngine(PlayerEngine.MEDIA3)
        preferredEngine = PlayerEngine.MEDIA3
        _uiState.value = _uiState.value.copy(engineType = PlayerEngine.MEDIA3, error = null)
        if (!_uiState.value.local)
            viewModelScope.launch { repository.savePlayerEngine(PlayerEngine.MEDIA3) }
        val playback = _uiState.value.playback
        if (playback != null) {
            val source = requireNotNull(resolvedSource)
            configurePlaybackSource(playback, source as? ResolvedPlaybackSource.Local)
            playbackEngine?.prepare(
                source.uri,
                currentPosition,
                playbackMimeType(playback, source.uri),
                syncplayShouldAutoplayFor(currentItemId),
            )
        }
    }

    private fun syncplayShouldAutoplayFor(itemId: String): Boolean =
        !OfflineNetworkPolicy.allowed ||
            syncplayShouldAutoplay(
                syncplay?.state?.value?.active,
                syncplay?.state?.value?.participantId.orEmpty(),
                itemId,
            )

    private suspend fun resolvePreferredVideoAudio(
        account: AuthSession,
        itemId: String,
    ): Pair<String?, Int>? {
        val language = playbackPreference?.audioLanguage ?: return null
        val source =
            try {
                repository.playbackSource(account, itemId)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                return null
            }
        val stream =
            preferredTrackIndex(
                source.mediaStreams.filter { it.type.equals("audio", true) },
                language,
            ) ?: return null
        return source.id to stream
    }

    private suspend fun initialVideoOptions(
        account: AuthSession,
        itemId: String,
        options: PlaybackOptions,
        cellular: Boolean,
    ): PlaybackOptions {
        if (
            options.requestedMode != null ||
                options.maxStreamingBitrate != null ||
                options.directPlayOnly ||
                options.forceTranscoding
        )
            return options
        val profile =
            if (cellular) {
                mobileVideoProfile(
                    streamingNetworkPolicy.settings.video,
                    advertisedVideoProfiles(account),
                )
            } else {
                initialVideoProfile(
                        repository.networkAwareVideoStart.first(),
                        options.maxStreamingBitrate,
                        !syncplayShouldAutoplayFor(itemId),
                        currentVideoNetworkHint(appContext),
                    )
                    ?.takeIf { it in advertisedVideoProfiles(account) }
            } ?: return options
        val preferredAudio =
            if (options.audioStreamId == null && options.sourceId == null)
                resolvePreferredVideoAudio(account, itemId)
            else null
        if (!cellular && !syncplayShouldAutoplayFor(itemId)) return options
        return options.copy(
            engine = if (profile == VIDEO_ADAPTIVE_PROFILE) PlayerEngine.MEDIA3 else options.engine,
            sourceId = options.sourceId ?: preferredAudio?.first,
            audioStreamId = options.audioStreamId ?: preferredAudio?.second,
            videoStreamingProfile = profile,
        )
    }

    private suspend fun advertisedVideoProfiles(account: AuthSession): Set<String> {
        // This player is tied to a single AuthSession; never share through global/account state.
        val now = SystemClock.elapsedRealtime()
        videoProfileCapabilities?.let { (fetched, profiles) ->
            if (now - fetched < 60_000) return profiles
        }
        return try {
            repository.videoStreamingProfiles(account).also { videoProfileCapabilities = now to it }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            // Older/slow servers keep existing Auto; this setting is not a strict data cap.
            emptySet()
        }
    }

    private fun loadPlayback(
        options: PlaybackOptions = PlaybackOptions(),
        playWhenReadyOverride: Boolean? = null,
        allowInitialVideoAuto: Boolean = false,
        requireDownload: Boolean = false,
    ) {
        policyStopped = false
        val loadGeneration = ++playbackGeneration
        val requestItemId = currentItemId
        failedVideoAutoOptions = null
        progressFlushJob?.cancel()
        viewerHeartbeatJob?.cancel()
        playbackLoadJob?.cancel()
        playbackAccessJob?.cancel()
        trickplayJob?.cancel()
        _uiState.value =
            _uiState.value.copy(
                loading = true,
                error = null,
                initialVideoProfileUnavailable = false,
            )
        playbackLoadJob = viewModelScope.launch {
            _uiState.value.playback?.let { outgoing ->
                if (outgoing.viewerSessionId != null) cancelPlaybackSession(outgoing)
            }
            val hasCurrentPlayback = _uiState.value.playback?.item?.id == currentItemId
            val currentPosition = interruptedStreamingPosition ?: currentPlayerPositionSeconds()
            val requestedStartSeconds =
                if (hasCurrentPlayback) {
                        currentPosition
                    } else {
                        options.startPositionSeconds
                    }
                    .coerceAtLeast(0.0)
            val cap = options.maxStreamingBitrate ?: manualQualityBitrate
            val roomState = syncplay?.state?.value
            val room =
                roomState?.active?.takeIf {
                    OfflineNetworkPolicy.allowed &&
                        roomState.currentMember()?.watchingTogether == true &&
                        it.itemId == currentItemId
                }
            val requestOptions =
                options.copy(
                    sourceId = room?.mediaSourceId ?: options.sourceId,
                    engine = _uiState.value.engineType,
                    maxStreamingBitrate = cap,
                    videoStreamingProfile = options.videoStreamingProfile.takeIf { cap == null },
                    startPositionSeconds =
                        if (hasCurrentPlayback) requestedStartSeconds
                        else options.startPositionSeconds,
                )
            var attemptedOptions = requestOptions
            var attemptedOnMobileData = false
            suspend fun resolve(useAdaptiveProfile: Boolean): ResolvedPlaybackSource =
                repository.resolvePlayback(
                    session,
                    requestItemId,
                    requestOptions,
                    preference =
                        playbackSourcePreference(
                            streamRequestedForItemId = streamRequestedForItemId,
                            currentItemId = currentItemId,
                            offlineOnly = requireDownload || (offlineOnly && room == null),
                            hasSession = session != null,
                        ),
                    profileId = offlineProfileId,
                    prepareRemoteOptions = { account, options ->
                        streamingNetworkPolicy.settings = repository.mobileStreamingSettings.first()
                        streamingNetworkPolicy.requireStreamingAllowed()
                        attemptedOnMobileData =
                            streamingNetworkPolicy.current().transport ==
                                StreamingTransport.CELLULAR
                        val engine =
                            if (
                                streamingNetworkPolicy.settings.wifiOnly ||
                                    (useAdaptiveProfile &&
                                        options.videoStreamingProfile == VIDEO_ADAPTIVE_PROFILE)
                            )
                                PlayerEngine.MEDIA3
                            else preferredEngine
                        attemptedOptions =
                            options.copy(
                                engine = engine,
                                videoStreamingProfile =
                                    options.videoStreamingProfile.takeIf { useAdaptiveProfile },
                            )
                        if (allowInitialVideoAuto && useAdaptiveProfile) {
                            attemptedOptions =
                                initialVideoOptions(
                                    account,
                                    requestItemId,
                                    attemptedOptions,
                                    attemptedOnMobileData,
                                )
                        }
                        streamingNetworkPolicy.requireStreamingAllowed()
                        if (loadGeneration != playbackGeneration || !OfflineNetworkPolicy.allowed) {
                            throw CancellationException(PLAYBACK_SOURCE_CHANGED)
                        }
                        attemptedOptions
                    },
                    requiredDownloadSource = room?.downloadSourceMatch(),
                )
            val resolved =
                runCatching {
                        try {
                            resolve(useAdaptiveProfile = true)
                        } catch (error: InitialVideoProfileUnavailable) {
                            val unsupportedSource =
                                (error.cause as? CatalogException)?.serverCode ==
                                    "VIDEO_STREAMING_PROFILE_UNSUPPORTED_SOURCE"
                            if (
                                attemptedOptions.videoStreamingProfile != VIDEO_ADAPTIVE_PROFILE ||
                                    !unsupportedSource
                            ) {
                                throw error
                            }
                            resolve(useAdaptiveProfile = false)
                        }
                    }
                    .getOrElse {
                        if (it is CancellationException) throw it
                        if (
                            loadGeneration == playbackGeneration &&
                                it is LocalPlaybackUnavailable &&
                                it.reason == LocalPlaybackFailure.SYNCPLAY_SOURCE_MISMATCH
                        ) {
                            transitionInProgress = false
                            requireSyncplayStreamingConsent()
                            return@launch
                        }
                        Log.e(
                            PLAYBACK_TAG,
                            "playback negotiation failed item=$currentItemId error=${it.message}",
                        )
                        if (loadGeneration == playbackGeneration) {
                            val wifiBlocked = it is WifiStreamingRequired
                            val unavailable =
                                !wifiBlocked && attemptedOptions.videoStreamingProfile != null
                            if (unavailable) failedVideoAutoOptions = attemptedOptions
                            if (wifiBlocked) policyStopped = true
                            _uiState.value =
                                _uiState.value.copy(
                                    loading = false,
                                    syncplaySettling = false,
                                    canStream = canStream(),
                                    initialVideoProfileUnavailable = unavailable,
                                    error =
                                        when {
                                            wifiBlocked -> PlaybackUiError.WifiStreamingRequired
                                            it is InitialVideoProfileUnavailable ->
                                                PlaybackUiError.InitialVideoProfileUnavailable
                                            else ->
                                                PlaybackUiError.Literal(
                                                    it.message ?: "Playback failed"
                                                )
                                        },
                                )
                            transitionInProgress = false
                        }
                        return@launch
                    }
            if (loadGeneration != playbackGeneration) {
                resolved.close()
                return@launch
            }
            val local = resolved as? ResolvedPlaybackSource.Local
            if (local != null && room != null) {
                downloadRoomId = room.id
                updateDownloadSyncplayConnection(syncplay.state.value)
            } else {
                downloadRoomId = null
                disconnectedAtRecoveryEpoch = null
            }
            val data = local?.videoData() ?: resolved.data
            if (resolvedSource != null) releaseResolvedSource()
            resolvedSource = resolved
            if (local == null && !streamingNetworkPolicy.allowsStreaming()) {
                viewModelScope.launch { cancelPlaybackSession(data) }
                stopVideoForWifi()
                return@launch
            }
            val engine = if (local == null) attemptedOptions.engine else _uiState.value.engineType
            if (engine != _uiState.value.engineType) createEngine(engine)
            remoteOnMobileData = attemptedOnMobileData.takeIf { local == null }
            remoteMobileVideoQuality =
                streamingNetworkPolicy.settings.video.takeIf { remoteOnMobileData == true }
            interruptedStreamingPosition = null
            observeDownloadedSupplements(local)
            Log.i(
                PLAYBACK_TAG,
                "playback data item=$currentItemId mode=${data.mode} state=${data.sessionState} sessionId=${data.sessionId} url=${redactPlaybackUrl(data.url)}",
            )

            val selectedAudio =
                (if (local != null)
                    data.audioTracks
                        .getOrNull(
                            downloadedAudioOrdinal(
                                data,
                                org.json.JSONObject(local.asset.descriptor),
                            )
                        )
                        ?.index
                else data.negotiatedVideoAudioStreamId ?: attemptedOptions.audioStreamId)
                    ?: preferredTrackIndex(
                        data.audioTracks,
                        playbackPreference?.audioLanguage,
                    )
            val selectedSubtitle =
                selectSubtitleTrack(
                    currentTrack = _uiState.value.selectedSubtitle,
                    selectionInitialized = subtitleSelectionInitialized,
                    subtitles = data.subtitles,
                    preferredLanguage = playbackPreference?.subtitleLanguage,
                )
            val requestedOrResumeStartSeconds =
                if (hasCurrentPlayback || requestOptions.startPositionSeconds > 0) {
                    requestedStartSeconds
                } else {
                    data.startPositionSeconds
                }
            val sourceOriginSeconds = 0.0
            val localStartSeconds = requestedOrResumeStartSeconds
            val bitrate = requestOptions.maxStreamingBitrate ?: 0
            mediaOriginSeconds = sourceOriginSeconds
            val previousTrickplay = _uiState.value.playback?.source?.trickplay
            val source =
                if (local != null || data.source.trickplay != null || previousTrickplay == null) {
                    data.source
                } else {
                    data.source.copy(trickplay = previousTrickplay)
                }
            val playbackData = data.copy(source = source)
            val streamUrl = resolved.uri
            val subtitleLoadGeneration = ++subtitleGeneration
            subtitleJob?.cancel()
            _uiState.value =
                _uiState.value.copy(
                    loading = false,
                    local = local != null,
                    engineType = engine,
                    canStream = canStream(),
                    itemName = playbackData.item.name,
                    playback = playbackData,
                    selectedAudio = selectedAudio,
                    selectedSubtitle = selectedSubtitle,
                    selectedQuality = bitrate,
                    mediaOriginSeconds = sourceOriginSeconds,
                    subtitleCues = emptyList(),
                    segments =
                        data.segments.mapNotNull { segment ->
                            val start = segment.startSeconds - sourceOriginSeconds
                            val end = segment.endSeconds - sourceOriginSeconds
                            if (end <= 0.0) null
                            else
                                segment.copy(
                                    startSeconds = start.coerceAtLeast(0.0),
                                    endSeconds = end,
                                )
                        },
                    previousEpisode = null,
                    nextEpisode = null,
                    episodeNeighborsLoaded = false,
                    nextEpisodeUnavailable = false,
                    error = null,
                )
            configurePlaybackSource(playbackData, local)
            playbackEngine?.prepare(
                streamUrl,
                localStartSeconds,
                playbackMimeType(playbackData, streamUrl),
                _uiState.value.downloadSyncplayPrompt == null &&
                    (playWhenReadyOverride ?: syncplayShouldAutoplayFor(currentItemId)),
            )
            if (local != null)
                playbackEngine?.selectAudioTrack(
                    data.audioTracks.indexOfFirst { it.index == selectedAudio }.coerceAtLeast(0)
                )

            handledCompletionGeneration = -1L
            transitionInProgress = false
            loadSubtitle(loadGeneration, subtitleLoadGeneration)
            startProgressReporting()
            if (local == null) {
                startViewerHeartbeat()
                startPlaybackAccessRefresh(playbackData)
                loadTrickplay(
                    loadGeneration,
                    playbackData.source.id,
                    shouldLoadTrickplay(playbackData.source.trickplay),
                )
                loadEpisodeNeighbors(loadGeneration, playbackData.item)
                applyStreamingNetwork(streamingNetworkPolicy.current().transport)
            } else {
                if (room != null) {
                    loadEpisodeNeighbors(loadGeneration, playbackData.item)
                    return@launch
                }
                episodeNeighborsJob?.cancel()
                val navigation =
                    runCatching {
                            repository.offline
                                ?.catalog
                                ?.episodeNavigation(
                                    local.profile.id,
                                    playbackData.item.id,
                                    local.bundle,
                                )
                        }
                        .onFailure { error ->
                            Log.w(
                                PLAYBACK_TAG,
                                "offline episode neighbor lookup failed item=${playbackData.item.id} error=${error.message}",
                            )
                        }
                        .getOrNull()
                if (loadGeneration == playbackGeneration && currentItemId == playbackData.item.id) {
                    _uiState.value =
                        _uiState.value.copy(
                            previousEpisode = navigation?.previous,
                            nextEpisode = navigation?.next,
                            episodeNeighborsLoaded = true,
                            nextEpisodeUnavailable = navigation?.nextUnavailable == true,
                        )
                    if (pendingCompletionGeneration == loadGeneration) advanceAfterEpisodeEnd()
                }
            }
        }
    }

    private fun loadEpisodeNeighbors(loadGeneration: Long, item: MediaItem) {
        episodeNeighborsJob?.cancel()
        _uiState.value =
            _uiState.value.copy(
                previousEpisode = null,
                nextEpisode = null,
                episodeNeighborsLoaded = false,
                nextEpisodeUnavailable = false,
            )
        episodeNeighborsJob = viewModelScope.launch {
            val neighbors =
                runCatching { repository.episodeNeighbors(remoteSession, item) }
                    .onFailure { error ->
                        Log.w(
                            PLAYBACK_TAG,
                            "episode neighbor lookup failed item=${item.id} error=${error.message}",
                        )
                    }
                    .getOrNull()
            if (loadGeneration != playbackGeneration || currentItemId != item.id) return@launch
            Log.i(
                PLAYBACK_TAG,
                "episode neighbors item=${item.id} previous=${neighbors?.previous?.id ?: "none"} next=${neighbors?.next?.id ?: "none"}",
            )
            _uiState.value =
                _uiState.value.copy(
                    previousEpisode = neighbors?.previous,
                    nextEpisode = neighbors?.next,
                    episodeNeighborsLoaded = true,
                )
            if (pendingCompletionGeneration == loadGeneration) {
                advanceAfterEpisodeEnd()
            }
        }
    }

    private fun loadTrickplay(loadGeneration: Long, sourceId: String?, shouldLoad: Boolean) {
        if (!shouldLoad) return
        trickplayJob = viewModelScope.launch {
            repeat(TRICKPLAY_MANIFEST_ATTEMPTS) { attempt ->
                val result = runCatching {
                    repository.trickplay(remoteSession, currentItemId, sourceId)
                }
                result.exceptionOrNull()?.let { error ->
                    Log.w(
                        PLAYBACK_TAG,
                        "trickplay manifest request failed item=$currentItemId source=${sourceId ?: "auto"} attempt=${attempt + 1} error=${redactPlaybackUrl(error.message)}",
                    )
                }
                val manifest = result.getOrNull()
                if (loadGeneration != playbackGeneration) return@launch
                if (manifest != null && isUsableTrickplayManifest(manifest)) {
                    val current = _uiState.value.playback ?: return@launch
                    if (
                        shouldApplyTrickplayManifest(
                            loadGeneration = loadGeneration,
                            playbackGeneration = playbackGeneration,
                            currentSourceId = current.source.id,
                            requestedSourceId = sourceId,
                            manifest = manifest,
                        )
                    ) {
                        _uiState.value =
                            _uiState.value.copy(
                                playback =
                                    current.copy(source = current.source.copy(trickplay = manifest))
                            )
                        Log.i(
                            PLAYBACK_TAG,
                            "trickplay manifest accepted item=$currentItemId source=${manifest.sourceId} sheets=${manifest.sheets.size} firstSheet=${redactPlaybackUrl(manifest.sheets.firstOrNull()?.url)}",
                        )
                    } else {
                        Log.w(
                            PLAYBACK_TAG,
                            "trickplay manifest rejected item=$currentItemId source=${manifest.sourceId} expected=${current.source.id ?: sourceId ?: "auto"} generation=$loadGeneration/$playbackGeneration",
                        )
                    }
                    return@launch
                }
                if (manifest == null) {
                    Log.w(
                        PLAYBACK_TAG,
                        "trickplay manifest unavailable item=$currentItemId source=${sourceId ?: "auto"} attempt=${attempt + 1}",
                    )
                    return@launch
                }
                Log.i(
                    PLAYBACK_TAG,
                    "trickplay manifest pending or incomplete item=$currentItemId source=${manifest.sourceId} state=${manifest.state} sheets=${manifest.sheets.size} attempt=${attempt + 1}",
                )
                if (
                    manifest.state !in setOf("queued", "generating") ||
                        attempt == TRICKPLAY_MANIFEST_ATTEMPTS - 1
                )
                    return@launch
                delay(TRICKPLAY_MANIFEST_RETRY_MILLIS)
            }
        }
    }

    private fun Long?.orZero() = this ?: 0L

    private fun ticks(seconds: Double): Long = (seconds.coerceAtLeast(0.0) * 10_000_000.0).toLong()

    internal fun currentPlayerPositionSeconds(): Double =
        playbackEngine?.currentPositionSeconds()?.takeIf { it.isFinite() && it >= 0.0 }
            ?: _uiState.value.engine.positionSeconds.coerceAtLeast(0.0)

    private fun startProgressReporting() {
        if (progressJob != null) return
        progressJob = viewModelScope.launch {
            while (true) {
                delay(10_000)
                if (!viewerPaused()) hlsViewerControl?.sendState()
                reportProgress()
            }
        }
    }

    private fun playbackAccessIdentity(): String =
        "$currentItemId:${_uiState.value.playback?.source?.id.orEmpty()}"

    private fun recoverPlaybackAccess(httpStatus: Int?, playWhenReady: Boolean): Boolean {
        val current = _uiState.value
        val playback = current.playback ?: return false
        if (
            session == null ||
                backgrounded ||
                current.loading ||
                policyStopped ||
                !playbackAccessRecovery.tryRecover(
                    playbackAccessIdentity(),
                    httpStatus,
                    current.local || offlineOnly,
                    OfflineNetworkPolicy.allowed,
                    currentPlayerPositionSeconds(),
                )
        )
            return false
        Log.i(PLAYBACK_TAG, "renewing rejected remote playback access status=$httpStatus")
        streamRequestedForItemId = currentItemId
        loadPlayback(
            PlaybackOptions(
                requestedMode = playback.mode,
                videoStreamingProfile = playback.videoStreamingProfile,
                sourceId = playback.source.id,
                audioStreamId = current.selectedAudio,
                maxStreamingBitrate = current.selectedQuality.takeIf { it > 0 },
            ),
            playWhenReadyOverride = playWhenReady,
        )
        return true
    }

    private fun startPlaybackAccessRefresh(playback: PlaybackData, immediately: Boolean = false) {
        playbackAccessJob?.cancel()
        val sourceId = playback.source.id ?: return
        val expiresInSeconds = playback.accessExpiresIn ?: return
        val generation = playbackGeneration
        playbackAccessJob = viewModelScope.launch {
            refreshPlaybackAccessLoop(expiresInSeconds, immediately) {
                val current = _uiState.value.playback
                if (
                    current?.item?.id != currentItemId ||
                        current.source.id != sourceId ||
                        playbackGeneration != generation
                ) {
                    throw CancellationException(PLAYBACK_SOURCE_CHANGED)
                }
                val refreshed =
                    try {
                        repository.refreshPlaybackAccess(
                            remoteSession,
                            currentItemId,
                            sourceId,
                            current.sessionId,
                            current.playbackAccessMode,
                            current.playbackLeaseToken,
                        )
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Throwable) {
                        if (playbackGeneration != generation) {
                            throw CancellationException(PLAYBACK_SOURCE_CHANGED)
                        }
                        Log.w(
                            PLAYBACK_TAG,
                            "playback access refresh failed item=$currentItemId error=${error.message}",
                        )
                        recoverPlaybackAccess(
                            error.catalogStatusCode,
                            _uiState.value.engine.media3?.playWhenReady
                                ?: _uiState.value.engine.isPlaying,
                        )
                        return@refreshPlaybackAccessLoop null
                    }
                val latest = _uiState.value.playback
                if (
                    playbackGeneration != generation ||
                        latest?.item?.id != currentItemId ||
                        latest.source.id != sourceId
                ) {
                    throw CancellationException(PLAYBACK_SOURCE_CHANGED)
                }
                if (
                    isStablePlaybackLeaseRenewal(
                        latest.playbackAccessMode,
                        refreshed.playbackAccessMode,
                    )
                ) {
                    _uiState.value =
                        _uiState.value.copy(
                            playback = latest.copy(accessExpiresIn = refreshed.expiresInSeconds)
                        )
                    return@refreshPlaybackAccessLoop refreshed.expiresInSeconds
                }
                val refreshedTicket = refreshed.ticket
                if (refreshedTicket.isNullOrBlank()) {
                    Log.w(PLAYBACK_TAG, "legacy playback access refresh returned no ticket")
                    return@refreshPlaybackAccessLoop null
                }
                val position = currentPlayerPositionSeconds()
                val shouldPlay =
                    _uiState.value.engine.media3?.playWhenReady ?: _uiState.value.engine.isPlaying
                val nextUrl =
                    playbackUrlWithAccess(
                        remoteSession,
                        currentItemId,
                        latest.source,
                        refreshedTicket,
                    )
                val nextSource = latest.source.copy(url = nextUrl)
                val nextPlayback =
                    latest.copy(
                        source = nextSource,
                        url = nextUrl,
                        accessExpiresIn = refreshed.expiresInSeconds,
                    )
                _uiState.value = _uiState.value.copy(playback = nextPlayback)
                resolvedSource = ResolvedPlaybackSource.Remote(nextPlayback, nextUrl)
                playbackEngine?.prepare(
                    nextUrl,
                    position,
                    playbackMimeType(nextPlayback, nextUrl),
                    shouldPlay,
                )
                refreshed.expiresInSeconds
            }
        }
    }

    private fun startViewerHeartbeat() {
        viewerHeartbeatJob?.cancel()
        hlsViewerControl = null
        val playback = _uiState.value.playback ?: return
        val viewerSessionId = playback.viewerSessionId ?: return
        handledViewerCommands.clear()
        viewerCommandAcks.clear()
        val control =
            if (playback.viewerControl == "socket-v1" || playback.viewerTracking == "hls-v1")
                createViewerControl(viewerSessionId)
            else null
        hlsViewerControl = control
        viewerHeartbeatJob = viewModelScope.launch {
            val socketJob = control?.let { launch { it.run() } }
            try {
                if (control != null) delay(2_000)
                runViewerHeartbeat(viewerSessionId)
            } finally {
                socketJob?.cancel()
                if (hlsViewerControl === control) hlsViewerControl = null
            }
        }
    }

    private fun createViewerControl(viewerSessionId: String) =
        HlsViewerControl(
            session = remoteSession,
            viewerId = viewerSessionId,
            getTicket = { repository.playbackSocketTicket(remoteSession) },
            getState = {
                HlsViewerControl.State(
                    currentPlayerPositionSeconds(),
                    _uiState.value.engine.durationSeconds,
                    viewerPaused(),
                )
            },
            onCommands = { commands ->
                if (_uiState.value.playback?.viewerSessionId == viewerSessionId) {
                    acknowledgeViewerCommands(commands)
                }
            },
        )

    private fun acknowledgeViewerCommands(commands: List<ViewerCommand>) {
        for (command in commands) {
            val ack = handledViewerCommands.getOrPut(command.id) { applyViewerCommand(command) }
            if (handledViewerCommands.size > 64)
                handledViewerCommands.remove(handledViewerCommands.keys.first())
            if (hlsViewerControl?.sendState(ack) != true && ack !in viewerCommandAcks)
                viewerCommandAcks += ack
            if (command.action == "stop") break
        }
    }

    private suspend fun runViewerHeartbeat(viewerSessionId: String) {
        while (true) {
            val activePlayback = _uiState.value.playback
            if (activePlayback?.viewerSessionId != viewerSessionId) return
            val control = hlsViewerControl
            if (control?.isReady == true) {
                viewerCommandAcks.removeAll { control.sendState(it) }
            } else {
                val commandAcks = viewerCommandAcks.toList()
                viewerCommandAcks.clear()
                val result =
                    runCatching {
                            repository.heartbeatPlaybackViewer(
                                remoteSession,
                                viewerSessionId,
                                currentPlayerPositionSeconds(),
                                _uiState.value.engine.durationSeconds,
                                viewerPaused(),
                                activePlayback.sessionId,
                                commandAcks,
                            )
                        }
                        .getOrElse { error ->
                            if (error is CancellationException) throw error
                            if (_uiState.value.playback?.viewerSessionId != viewerSessionId) return
                            if (
                                error is CatalogException &&
                                    error.statusCode in setOf(401, 404, 410)
                            )
                                return
                            viewerCommandAcks.addAll(0, commandAcks)
                            null
                        }
                if (_uiState.value.playback?.viewerSessionId != viewerSessionId) return
                if (result != null) acknowledgeViewerCommands(result.commands)
            }
            delay(2_000)
        }
    }

    private fun viewerPaused(): Boolean {
        val state = _uiState.value.engine
        return !(state.media3?.playWhenReady ?: state.isPlaying)
    }

    private fun applyViewerCommand(command: ViewerCommand): ViewerCommandAck {
        val error =
            try {
                when (command.action.lowercase()) {
                    "pause" -> {
                        checkNotNull(playbackEngine).pause()
                        null
                    }
                    "resume" -> {
                        checkNotNull(playbackEngine).play()
                        null
                    }
                    "stop" -> {
                        requestClose()
                        null
                    }
                    else -> "Unsupported playback command."
                }
            } catch (caught: IllegalStateException) {
                caught.message ?: "Playback command failed."
            }
        return ViewerCommandAck(command.id, error == null, error)
    }

    private suspend fun reportProgress() {
        reportProgress(playbackProgressSnapshot())
    }

    private suspend fun reportProgress(
        snapshot: PlaybackProgressSnapshot?,
        requireCurrentGeneration: Boolean = true,
    ) = progressMutationMutex.withLock { persistProgress(snapshot, requireCurrentGeneration) }

    private suspend fun persistProgress(
        snapshot: PlaybackProgressSnapshot?,
        requireCurrentGeneration: Boolean,
    ) {
        if (snapshot == null) return
        if (requireCurrentGeneration && snapshot.playbackGeneration != playbackGeneration) return
        if (handledCompletionGeneration == snapshot.playbackGeneration) return
        val localSource = resolvedSource as? ResolvedPlaybackSource.Local
        if (_uiState.value.local) {
            val profileId =
                offlinePlaybackCheckpointProfileId(
                    isLocalPlayback = true,
                    localSourceProfileId = localSource?.profile?.id,
                    activeOfflineProfileId = offlineProfileId,
                ) ?: return
            runCatching {
                repository.offline
                    ?.playbackState
                    ?.checkpoint(
                        profileId,
                        snapshot.itemId,
                        snapshot.positionSeconds,
                        snapshot.durationSeconds,
                        _uiState.value.watchHistoryEnabled,
                    )
            }
            return
        }
        val profileId =
            offlinePlaybackCheckpointProfileId(
                isLocalPlayback = false,
                localSourceProfileId = localSource?.profile?.id,
                activeOfflineProfileId = offlineProfileId,
            )
        if (profileId != null) {
            runCatching {
                repository.offline
                    ?.playbackState
                    ?.checkpoint(
                        profileId,
                        snapshot.itemId,
                        snapshot.positionSeconds,
                        snapshot.durationSeconds,
                        _uiState.value.watchHistoryEnabled,
                    )
            }
        }
        if (!_uiState.value.watchHistoryEnabled) return
        runCatching {
            repository.reportPlayback(
                remoteSession,
                snapshot.itemId,
                snapshot.positionSeconds,
                snapshot.paused,
                snapshot.sessionId,
                snapshot.durationSeconds,
            )
        }
    }

    private fun playbackProgressSnapshot(): PlaybackProgressSnapshot? {
        // Closing invalidates the load generation while the old player can still report a
        // position. Lifecycle callbacks must not label that position as a new playback session.
        if (_uiState.value.closeRequested) return null
        val state = _uiState.value.engine
        val position = currentPlayerPositionSeconds()
        return position
            .takeIf { it > 0 }
            ?.let {
                PlaybackProgressSnapshot(
                    itemId = _uiState.value.playback?.item?.id ?: currentItemId,
                    positionSeconds = it,
                    durationSeconds = state.durationSeconds,
                    paused = !state.isPlaying,
                    sessionId = _uiState.value.playback?.sessionId,
                    playbackGeneration = playbackGeneration,
                )
            }
    }

    fun togglePlay() {
        if (policyStopped) {
            if (_uiState.value.canStream) streamInstead()
            return
        }
        if (_uiState.value.engine.isPlaying) playbackEngine?.pause() else playbackEngine?.play()
    }

    fun syncplayToggle(manager: SyncplayManager?) {
        if (_uiState.value.downloadSyncplayPrompt != null) return
        if (manager == null || !OfflineNetworkPolicy.allowed) {
            togglePlay()
            return
        }
        val room =
            manager.state.value.active.takeIf {
                manager.state.value.currentMember()?.watchingTogether == true
            }
        if (room != null) {
            if (!manager.state.value.canControl(session?.userId.orEmpty())) return
            viewModelScope.launch {
                runSyncplayAction {
                    manager.command(
                        action =
                            when {
                                room.itemId == null -> SYNCPLAY_MEDIA_ACTION
                                _uiState.value.engine.isPlaying -> "pause"
                                else -> "play"
                            },
                        position = currentPlayerPositionSeconds(),
                        playing = room.itemId == null || !_uiState.value.engine.isPlaying,
                        itemId = currentItemId,
                    )
                }
            }
        } else togglePlay()
    }

    fun syncplaySeekBy(manager: SyncplayManager?, deltaSeconds: Double) =
        syncplaySeekTo(manager, currentPlayerPositionSeconds() + deltaSeconds)

    fun syncplaySeekTo(manager: SyncplayManager?, positionSeconds: Double) {
        if (_uiState.value.downloadSyncplayPrompt != null) return
        if (manager == null || !OfflineNetworkPolicy.allowed) {
            seekTo(positionSeconds)
            return
        }
        val room =
            manager.state.value.active.takeIf {
                manager.state.value.currentMember()?.watchingTogether == true
            }
        val target = positionSeconds.coerceAtLeast(0.0)
        if (room != null) {
            if (!manager.state.value.canControl(session?.userId.orEmpty())) return
            viewModelScope.launch {
                val shouldResume = room.playbackState == "playing" || room.resumeWhenReady
                runSyncplayAction {
                    manager.command("seek", target, shouldResume, currentItemId)
                }
            }
        } else seekTo(target)
    }

    fun syncplayPrevious(manager: SyncplayManager?) =
        syncplayEpisode(manager, _uiState.value.previousEpisode)

    fun syncplayNext(manager: SyncplayManager?) =
        syncplayEpisode(manager, _uiState.value.nextEpisode)

    private fun syncplayEpisode(manager: SyncplayManager?, target: MediaItem?) {
        if (target == null) return
        if (_uiState.value.downloadSyncplayPrompt != null) return
        if (manager == null || !OfflineNetworkPolicy.allowed) {
            transitionTo(target)
            return
        }
        if (
            manager.state.value.active != null &&
                manager.state.value.currentMember()?.watchingTogether == true
        ) {
            if (!manager.state.value.canControl(session?.userId.orEmpty())) return
            viewModelScope.launch {
                runSyncplayAction { manager.command(SYNCPLAY_MEDIA_ACTION, 0.0, true, target.id) }
            }
        } else transitionTo(target)
    }

    private fun settleSyncplayTimelineIfReady(
        room: SyncplayGroup?,
        engine: EngineState,
        serverNow: Double,
    ) {
        val current = _uiState.value
        if (
            !shouldCompleteSyncplaySettling(
                current.syncplaySettling,
                room,
                current.itemId,
                engine,
                serverNow,
            )
        ) {
            return
        }
        _uiState.value = current.copy(syncplaySettling = false)
        syncplay?.reportPresence(viewing = true, loading = false)
    }

    fun applySyncplayRoom(room: SyncplayGroup, serverNow: Double) {
        if (!OfflineNetworkPolicy.allowed || policyStopped) return
        val itemId = room.itemId ?: return
        val prompt = _uiState.value.downloadSyncplayPrompt
        if (prompt != null) {
            if (prompt != DownloadSyncplayPrompt.StreamConfirmation || itemId == currentItemId)
                return
            _uiState.value = _uiState.value.copy(downloadSyncplayPrompt = null)
        }
        Log.d(
            PLAYBACK_TAG,
            "Syncplay apply id=${room.id} revision=${room.revision} timeline=${room.timelineRevision} state=${room.playbackState} item=$itemId",
        )
        if (itemId != currentItemId) {
            _uiState.value = _uiState.value.copy(syncplaySettling = true)
            transitionToSyncplay(itemId, room.anchorPosition)
            return
        }
        if (_uiState.value.loading || _uiState.value.playback?.item?.id != itemId) return
        if (!prepareSyncplayDownload(room)) return
        applySyncplayTimeline(room, serverNow)
    }

    private fun prepareSyncplayDownload(room: SyncplayGroup): Boolean {
        val local = resolvedSource as? ResolvedPlaybackSource.Local ?: return true
        if (!room.downloadSourceMatch().matches(local.asset)) {
            requireSyncplayStreamingConsent()
            return false
        }
        if (downloadRoomId != room.id) {
            downloadRoomId = room.id
            _uiState.value.playback?.item?.let { loadEpisodeNeighbors(playbackGeneration, it) }
        }
        val roomState = syncplay?.state?.value ?: return false
        updateDownloadSyncplayConnection(roomState)
        return _uiState.value.downloadSyncplayPrompt == null && disconnectedAtRecoveryEpoch == null
    }

    private fun applySyncplayTimeline(room: SyncplayGroup, serverNow: Double) {
        syncplaySpeedRoomId = room.id
        val rate = room.playbackRate ?: 1f
        playbackEngine?.let { if (it.state.value.speed != rate) it.setSpeed(rate) }
        val timeline = syncplayTimelineTarget(room, serverNow)
        val position = timeline.positionSeconds
        val current = currentPlayerPositionSeconds()
        val timelineKey = "${room.id}:${room.mediaGeneration}:${room.timelineRevision}"
        val newTimeline = syncplayTimelineKey != timelineKey
        if (newTimeline) {
            syncplayTimelineKey = timelineKey
            _uiState.value = _uiState.value.copy(syncplaySettling = true)
        }
        if (newTimeline || (timeline.shouldPlay && kotlin.math.abs(current - position) > 1.5))
            playbackEngine?.seekTo(position)
        if (timeline.shouldPlay) playbackEngine?.play() else playbackEngine?.pause()
        settleSyncplayTimelineIfReady(room, _uiState.value.engine, serverNow)
    }

    private fun updateDownloadSyncplayConnection(state: SyncplayUiState) {
        val watchedRoom = downloadRoomId ?: return
        if (!OfflineNetworkPolicy.allowed) return
        if (state.active?.id != watchedRoom) {
            downloadRoomId = null
            disconnectedAtRecoveryEpoch = null
            playbackEngine?.pause()
            _uiState.value =
                _uiState.value.copy(
                    downloadSyncplayPrompt = DownloadSyncplayPrompt.RoomEnded,
                    syncplaySettling = false,
                )
        } else if (!state.connected && disconnectedAtRecoveryEpoch == null) {
            disconnectedAtRecoveryEpoch = state.recoveryEpoch
            playbackEngine?.pause()
            if (_uiState.value.downloadSyncplayPrompt == null)
                _uiState.value =
                    _uiState.value.copy(
                        downloadSyncplayPrompt = DownloadSyncplayPrompt.Reconnecting
                    )
        } else if (
            state.connected && disconnectedAtRecoveryEpoch?.let { state.recoveryEpoch > it } == true
        ) {
            disconnectedAtRecoveryEpoch = null
            syncplayTimelineKey = null
            if (_uiState.value.downloadSyncplayPrompt == DownloadSyncplayPrompt.Reconnecting)
                _uiState.value = _uiState.value.copy(downloadSyncplayPrompt = null)
        }
    }

    private fun requireSyncplayStreamingConsent() {
        downloadRoomId = syncplay?.state?.value?.active?.id
        playbackEngine?.pause()
        _uiState.value =
            _uiState.value.copy(
                loading = false,
                error = null,
                syncplaySettling = false,
                downloadSyncplayPrompt = DownloadSyncplayPrompt.StreamConfirmation,
            )
        syncplay?.reportPresence(viewing = false, loading = false, immediate = true)
    }

    fun confirmSyncplayStreaming() {
        if (
            _uiState.value.downloadSyncplayPrompt != DownloadSyncplayPrompt.StreamConfirmation ||
                !OfflineNetworkPolicy.allowed
        )
            return
        _uiState.value = _uiState.value.copy(downloadSyncplayPrompt = null)
        syncplayTimelineKey = null
        streamRequestedForItemId = currentItemId
        val position =
            syncplay?.state?.value?.active?.anchorPosition ?: currentPlayerPositionSeconds()
        loadPlayback(
            PlaybackOptions(startPositionSeconds = position),
            playWhenReadyOverride = false,
        )
    }

    fun continueDownloadedSolo() {
        val prompt = _uiState.value.downloadSyncplayPrompt ?: return
        viewModelScope.launch {
            if (prompt == DownloadSyncplayPrompt.StreamConfirmation) {
                val manager = syncplay ?: return@launch
                if (runSyncplayAction { manager.setWatchingTogether(false) } == null) return@launch
            }
            downloadRoomId = null
            disconnectedAtRecoveryEpoch = null
            syncplayTimelineKey = null
            _uiState.value = _uiState.value.copy(downloadSyncplayPrompt = null)
            if (_uiState.value.playback?.item?.id == currentItemId) {
                playbackEngine?.play()
            } else {
                streamRequestedForItemId = null
                loadPlayback(requireDownload = true)
            }
        }
    }

    private fun transitionToSyncplay(itemId: String, position: Double) {
        if (transitionInProgress || itemId == currentItemId) return
        transitionInProgress = true
        playbackEngine?.pause()
        viewModelScope.launch {
            val outgoing = _uiState.value.playback
            invalidateActivePlaybackLoad()
            cancelPlaybackSession(outgoing)
            currentItemId = itemId
            streamRequestedForItemId = null
            _uiState.value =
                _uiState.value.copy(
                    loading = true,
                    itemId = itemId,
                    playback = null,
                    error = null,
                    syncplaySettling = true,
                    nextUpDismissed = false,
                )
            loadPlayback(PlaybackOptions(startPositionSeconds = position))
        }
    }

    fun pauseForBackground() {
        backgrounded = true
        backgroundRecoveryGeneration++
        backgroundRecoveryJob?.cancel()
        playbackGeneration++
        playbackLoadJob?.cancel()
        viewerHeartbeatJob?.cancel()
        playbackAccessJob?.cancel()
        syncplayTimelineKey = null
        playbackEngine?.pause()
        _uiState.value =
            _uiState.value.copy(
                engine = _uiState.value.engine.copy(isPlaying = false),
                syncplaySettling = false,
            )
    }

    fun recoverFromBackground(): Boolean? {
        if (!backgrounded) return null
        backgrounded = false
        backgroundRecoveryJob?.cancel()
        val recoveryGeneration = ++backgroundRecoveryGeneration
        syncplayTimelineKey = null
        val current = _uiState.value
        if (current.initialVideoProfileUnavailable) return false
        val needsPlaybackLoad =
            current.playback == null ||
                current.loading ||
                current.error != null ||
                !current.engine.ready ||
                current.engine.isBuffering
        if (needsPlaybackLoad) {
            if (!current.local && current.playback != null) streamRequestedForItemId = currentItemId
            loadPlayback(
                PlaybackOptions(
                    startPositionSeconds = currentPlayerPositionSeconds(),
                    sourceId = current.playback?.source?.id,
                    requestedMode = current.playback?.mode.takeUnless { current.local },
                    videoStreamingProfile =
                        current.playback?.videoStreamingProfile.takeUnless { current.local },
                    audioStreamId = current.selectedAudio,
                    maxStreamingBitrate = current.selectedQuality.takeIf { it > 0 },
                ),
                playWhenReadyOverride = false,
            )
        } else {
            startViewerHeartbeat()
            if (!current.local) startPlaybackAccessRefresh(current.playback, immediately = true)
        }
        backgroundRecoveryJob = viewModelScope.launch {
            delay(BACKGROUND_RECOVERY_TIMEOUT_MILLIS)
            if (recoveryGeneration != backgroundRecoveryGeneration) return@launch
            val latest = _uiState.value
            if (latest.error != null) {
                if (latest.syncplaySettling) {
                    _uiState.value = latest.copy(syncplaySettling = false)
                }
                return@launch
            }
            if (
                latest.playback == null ||
                    latest.loading ||
                    !latest.engine.ready ||
                    latest.syncplaySettling
            ) {
                _uiState.value =
                    latest.copy(
                        loading = false,
                        syncplaySettling = false,
                        error =
                            PlaybackUiError.Literal(
                                "Playback did not recover after returning to the app"
                            ),
                    )
                syncplay?.reportPresence(viewing = false, loading = false, immediate = true)
            }
        }
        return needsPlaybackLoad
    }

    fun seekBy(deltaSeconds: Double) {
        val state = _uiState.value.engine
        playbackEngine?.seekTo(
            (currentPlayerPositionSeconds() + deltaSeconds).coerceIn(
                0.0,
                state.durationSeconds.takeIf { it > 0 } ?: Double.MAX_VALUE,
            )
        )
    }

    fun seekTo(positionSeconds: Double) = playbackEngine?.seekTo(positionSeconds)

    fun skipSegment(segment: PlaybackSegment) = seekTo(segment.endSeconds)

    fun subtitlePositionSeconds(): Double =
        playbackEngine?.currentPositionSeconds() ?: _uiState.value.engine.positionSeconds

    fun setSpeed(value: Float) {
        if (_uiState.value.downloadSyncplayPrompt != null) return
        val manager = syncplay.takeIf { OfflineNetworkPolicy.allowed }
        val state = manager?.state?.value
        val room =
            state?.active?.takeIf {
                it.itemId == currentItemId && state.currentMember()?.watchingTogether == true
            }
        if (room == null) {
            personalPlaybackSpeed = value
            playbackEngine?.setSpeed(value)
            return
        }
        if (
            room.playbackRate == null ||
                room.playbackRate == value ||
                !state.canControl(session?.userId.orEmpty())
        )
            return
        viewModelScope.launch {
            runSyncplayAction {
                manager.command("speed", itemId = room.itemId, playbackRate = value)
            }
        }
    }

    private fun restorePersonalPlaybackSpeed() {
        if (syncplaySpeedRoomId == null) return
        syncplaySpeedRoomId = null
        playbackEngine?.setSpeed(personalPlaybackSpeed)
    }

    fun playPreviousEpisode() = transitionTo(_uiState.value.previousEpisode)

    fun playNextEpisode() = transitionTo(_uiState.value.nextEpisode)

    private fun onPlaybackEnded() {
        if (
            !shouldHandlePlaybackCompletion(
                ended = true,
                transitionInProgress = transitionInProgress,
                handledCompletionGeneration = handledCompletionGeneration,
                playbackGeneration = playbackGeneration,
            )
        )
            return
        handledCompletionGeneration = playbackGeneration
        val completedGeneration = playbackGeneration
        val completedItemId = currentItemId
        val completedState = _uiState.value
        val completedSource = resolvedSource as? ResolvedPlaybackSource.Local
        // Finish any in-flight checkpoint before persisting completion. Later checkpoints for
        // this generation are ignored, including the player's close/next-episode flush.
        // Engine state uses collectLatest; a later engine emission must not cancel an in-flight
        // save after this generation has already been marked as handled.
        viewModelScope.launch {
            progressMutationMutex.withLock {
                persistPlaybackCompletion(completedItemId, completedState, completedSource)
            }
            if (completedGeneration == playbackGeneration) advanceAfterEpisodeEnd()
        }
    }

    private suspend fun persistPlaybackCompletion(
        completedItemId: String,
        completedState: PlaybackUiState,
        source: ResolvedPlaybackSource.Local?,
    ) {
        if (completedState.local) {
            if (source != null) {
                runCatching {
                        repository.offline
                            ?.playbackState
                            ?.complete(
                                source.profile.id,
                                completedItemId,
                                completedState.engine.durationSeconds,
                                completedState.watchHistoryEnabled,
                            )
                    }
                    .onFailure { error ->
                        Log.w(
                            PLAYBACK_TAG,
                            "local playback completion could not be persisted",
                            error,
                        )
                    }
                val current = _uiState.value.playback
                if (current?.item?.id == completedItemId && completedState.watchHistoryEnabled) {
                    _uiState.value =
                        _uiState.value.copy(
                            playback =
                                current.copy(
                                    item =
                                        current.item.copy(
                                            played = true,
                                            playedPercentage = 0.0,
                                            playbackPositionTicks = 0,
                                        )
                                )
                        )
                }
            }
        } else if (
            shouldPersistRemoteCompletion(
                isLocalPlayback = completedState.local,
                watchHistoryEnabled = completedState.watchHistoryEnabled,
            )
        ) {
            try {
                repository.completePlayback(
                    remoteSession,
                    completedItemId,
                    completedState.engine.durationSeconds,
                )
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                Log.w(PLAYBACK_TAG, "remote playback completion could not be persisted", error)
            }
        }
    }

    fun dismissNextUp() {
        _uiState.value = _uiState.value.copy(nextUpDismissed = true)
    }

    private fun advanceAfterEpisodeEnd() {
        val state = _uiState.value
        val nextEpisode = state.nextEpisode
        when (
            episodeCompletionAction(
                episodeNeighborsLoaded = state.episodeNeighborsLoaded,
                nextEpisode = nextEpisode,
                autoplayNextEpisode = state.autoplayNextEpisode,
                nextUpDismissed = state.nextUpDismissed,
            )
        ) {
            EpisodeCompletionAction.WAIT_FOR_NEIGHBORS -> {
                pendingCompletionGeneration = playbackGeneration
                return
            }
            EpisodeCompletionAction.CLOSE -> {
                pendingCompletionGeneration = null
                if (_uiState.value.local && _uiState.value.nextEpisodeUnavailable) {
                    Toast.makeText(
                            appContext,
                            R.string.offline_next_episode_not_downloaded,
                            Toast.LENGTH_SHORT,
                        )
                        .show()
                }
                requestClose()
                return
            }
            EpisodeCompletionAction.PLAY_NEXT -> Unit
        }
        val target = nextEpisode ?: return
        pendingCompletionGeneration = null
        val manager = syncplay
        if (
            manager?.state?.value?.active != null &&
                manager.state.value.currentMember()?.watchingTogether == true &&
                OfflineNetworkPolicy.allowed
        ) {
            if (manager.state.value.active?.hostUserId != session?.userId.orEmpty()) return
            viewModelScope.launch {
                runSyncplayAction { manager.command(SYNCPLAY_MEDIA_ACTION, 0.0, true, target.id) }
            }
        } else {
            transitionTo(target)
        }
    }

    private fun transitionTo(target: MediaItem?) {
        if (target == null || transitionInProgress || target.id == currentItemId) return
        transitionInProgress = true
        pendingCompletionGeneration = null
        viewModelScope.launch {
            syncplay?.let { manager ->
                runSyncplayAction { manager.setWatchingTogether(false) }
            }
            val outgoing = _uiState.value.playback
            reportProgress(playbackProgressSnapshot())
            invalidateActivePlaybackLoad()
            cancelPlaybackSession(outgoing)
            currentItemId = target.id
            streamRequestedForItemId = null
            recovered = false
            playedResetRequested = false
            subtitleSelectionInitialized = false
            subtitleJob?.cancel()
            episodeNeighborsJob?.cancel()
            _uiState.value =
                _uiState.value.copy(
                    loading = true,
                    error = null,
                    itemId = target.id,
                    itemName = target.name,
                    playback = null,
                    selectedAudio = null,
                    selectedSubtitle = null,
                    selectedQuality = manualQualityBitrate ?: 0,
                    subtitleCues = emptyList(),
                    subtitleOffset = 0.0,
                    mediaOriginSeconds = 0.0,
                    segments = emptyList(),
                    previousEpisode = null,
                    nextEpisode = null,
                    episodeNeighborsLoaded = false,
                    nextEpisodeUnavailable = false,
                    nextUpDismissed = false,
                )
            loadPlayback(playWhenReadyOverride = true, allowInitialVideoAuto = true)
        }
    }

    fun requestClose() {
        if (transitionInProgress || _uiState.value.closeRequested) return
        transitionInProgress = true
        pendingCompletionGeneration = null
        val outgoing = _uiState.value.playback
        val progressSnapshot = playbackProgressSnapshot()
        invalidateActivePlaybackLoad()
        closeCleanupJob = closeCleanupScope.launch {
            reportProgress(progressSnapshot, requireCurrentGeneration = false)
            cancelPlaybackSession(outgoing)
        }
        _uiState.value = _uiState.value.copy(closeRequested = true)
    }

    internal fun releaseResolvedSource() {
        val outgoing = resolvedSource
        resolvedSource = null
        val engine = playbackEngine
        if (engine == null) outgoing?.close() else engine.stopAndThen { outgoing?.close() }
    }

    private fun invalidateActivePlaybackLoad() {
        playbackGeneration++
        pendingCompletionGeneration = null
        progressFlushJob?.cancel()
        viewerHeartbeatJob?.cancel()
        playbackAccessJob?.cancel()
        playbackLoadJob?.cancel()
        trickplayJob?.cancel()
        subtitleJob?.cancel()
        episodeNeighborsJob?.cancel()
    }

    private suspend fun cancelPlaybackSession(playback: PlaybackData?) {
        if (playback == null || playback.mode == "local") return
        var stopWorker = playback.mode != "direct"
        playback.viewerSessionId?.let { viewerId ->
            runCatching { repository.endPlaybackViewer(remoteSession, viewerId) }
                .onSuccess { result -> stopWorker = result.stopWorker }
                .onFailure { error ->
                    Log.w(
                        PLAYBACK_TAG,
                        "viewer session cancellation failed viewerSessionId=$viewerId error=${error.message}",
                    )
                }
        }
        val sessionId = playback.sessionId ?: return
        if (playback.mode == "direct" || !stopWorker) return
        runCatching { repository.cancelPlaybackSession(remoteSession, sessionId) }
            .onFailure { error ->
                Log.w(
                    PLAYBACK_TAG,
                    "playback session cancellation failed sessionId=$sessionId error=${error.message}",
                )
            }
    }

    fun chooseVideoDecoder(preference: VideoDecoderPreference) {
        (playbackEngine as? Media3DecoderControl)?.selectVideoDecoder(preference)
    }

    fun chooseQuality(value: Int) {
        if (_uiState.value.local) return
        manualQualityBitrate = value.takeIf { it > 0 }
        val failed = failedVideoAutoOptions
        loadPlayback(
            PlaybackOptions(
                maxStreamingBitrate = manualQualityBitrate,
                sourceId = _uiState.value.playback?.source?.id ?: failed?.sourceId,
                audioStreamId = _uiState.value.selectedAudio ?: failed?.audioStreamId,
                startPositionSeconds = failed?.startPositionSeconds ?: 0.0,
            ),
            allowInitialVideoAuto = value == 0,
        )
    }

    fun streamInstead() {
        if (!_uiState.value.canStream) return
        playbackAccessRecovery.reset()
        streamRequestedForItemId = currentItemId
        val failed = failedVideoAutoOptions
        val current = _uiState.value
        val capped =
            current.playback?.takeIf {
                !current.local &&
                    it.videoStreamingProfile != null &&
                    current.error != PlaybackUiError.WifiStreamingRequired
            }
        loadPlayback(
            failed
                ?: PlaybackOptions(
                    startPositionSeconds =
                        interruptedStreamingPosition ?: currentPlayerPositionSeconds(),
                    sourceId = capped?.source?.id,
                    audioStreamId = current.selectedAudio.takeIf { capped != null },
                    videoStreamingProfile = capped?.videoStreamingProfile,
                ),
            allowInitialVideoAuto = failed == null && capped == null,
        )
    }

    fun useStandardAutoOnce() {
        val failed = failedVideoAutoOptions ?: return
        if (!_uiState.value.canStream) return
        playbackAccessRecovery.reset()
        streamRequestedForItemId = currentItemId
        loadPlayback(failed.copy(videoStreamingProfile = null, requestedMode = null))
    }

    fun playDownloadedInstead() {
        streamRequestedForItemId = null
        loadPlayback(
            PlaybackOptions(
                startPositionSeconds =
                    interruptedStreamingPosition ?: currentPlayerPositionSeconds()
            )
        )
    }

    fun tryOtherLocalEngine() {
        val source = resolvedSource as? ResolvedPlaybackSource.Local ?: return
        val position = currentPlayerPositionSeconds()
        val type =
            if (_uiState.value.engineType == PlayerEngine.MEDIA3) PlayerEngine.MPV
            else PlayerEngine.MEDIA3
        createEngine(type)
        _uiState.value =
            _uiState.value.copy(
                engineType = type,
                error = null,
                engineInstance = _uiState.value.engineInstance + 1,
            )
        val data = _uiState.value.playback ?: return
        configurePlaybackSource(data, source)
        playbackEngine?.prepare(
            source.uri,
            position,
            source.data.mimeType,
            syncplayShouldAutoplayFor(currentItemId),
        )
        playbackEngine?.selectAudioTrack(
            data.audioTracks
                .indexOfFirst { it.index == _uiState.value.selectedAudio }
                .coerceAtLeast(0)
        )
    }

    fun chooseAudio(stream: MediaStream) {
        _uiState.value = _uiState.value.copy(selectedAudio = stream.index)
        if (_uiState.value.local) {
            val ordinal =
                _uiState.value.playback?.audioTracks?.indexOfFirst { it.index == stream.index }
                    ?: -1
            if (ordinal >= 0) playbackEngine?.selectAudioTrack(ordinal)
            return
        }
        loadPlayback(
            PlaybackOptions(
                sourceId = _uiState.value.playback?.source?.id,
                audioStreamId = stream.index,
                videoStreamingProfile = _uiState.value.playback?.videoStreamingProfile,
            )
        )
    }

    fun chooseSubtitle(streamIndex: Int?) {
        subtitleJob?.cancel()
        val requestGeneration = ++subtitleGeneration
        subtitleSelectionInitialized = true
        _uiState.value =
            _uiState.value.copy(selectedSubtitle = streamIndex, subtitleCues = emptyList())
        if (streamIndex != null) {
            loadSubtitle(playbackGeneration, requestGeneration)
        }
    }

    private var downloadedSupplementsJob: Job? = null

    private fun observeDownloadedSupplements(local: ResolvedPlaybackSource.Local?) {
        downloadedSupplementsJob?.cancel()
        val runtime = repository.offline ?: return
        if (local == null) return
        downloadedSupplementsJob = viewModelScope.launch {
            runtime.database
                .offline()
                .observeSupplements(local.profile.id, local.asset.id)
                .distinctUntilChanged()
                .collect {
                    if (resolvedSource !== local) return@collect
                    local.refreshSupplements(runtime.storage)
                    if (resolvedSource !== local) return@collect
                    val data = _uiState.value.playback ?: return@collect
                    _uiState.value =
                        _uiState.value.copy(
                            playback = data.copy(subtitles = local.videoData().subtitles)
                        )
                }
        }
    }

    private fun loadSubtitle(loadGeneration: Long, requestGeneration: Long) {
        val selected = _uiState.value.selectedSubtitle ?: return
        val playback = _uiState.value.playback ?: return
        val sourceId = playback.source.id
        val source = resolvedSource
        subtitleJob?.cancel()
        subtitleJob = viewModelScope.launch {
            val body =
                runCatching {
                        if (source is ResolvedPlaybackSource.Local) source.subtitleText(selected)
                        else
                            repository.subtitleWebVtt(
                                remoteSession,
                                currentItemId,
                                sourceId,
                                selected,
                            )
                    }
                    .getOrNull() ?: return@launch
            if (
                loadGeneration != playbackGeneration ||
                    !isCurrentSubtitleRequest(
                        requestGeneration = requestGeneration,
                        currentGeneration = subtitleGeneration,
                        requestedTrack = selected,
                        currentTrack = _uiState.value.selectedSubtitle,
                        requestedSourceId = sourceId,
                        currentSourceId = _uiState.value.playback?.source?.id,
                    )
            )
                return@launch
            val cues =
                runCatching { parseWebVttCues(body) }
                    .getOrElse { error ->
                        Log.w(
                            PLAYBACK_TAG,
                            "subtitle parsing failed item=$currentItemId sourceId=$sourceId track=$selected error=${error.message}",
                        )
                        emptyList()
                    }
            _uiState.value = _uiState.value.copy(subtitleCues = cues)
        }
    }

    fun setSubtitleOffset(value: Double) {
        _uiState.value = _uiState.value.copy(subtitleOffset = value)
    }

    fun updateSubtitleStyle(change: SubtitleStyle.() -> SubtitleStyle) {
        val previous = _uiState.value.subtitleStyle
        val next = change(previous)
        _uiState.value = _uiState.value.copy(subtitleStyle = next)
        viewModelScope.launch { repository.saveSubtitleStyle(next) }
    }

    fun toggleTimeDisplayMode() {
        val next = _uiState.value.timeDisplayMode.toggled()
        _uiState.value = _uiState.value.copy(timeDisplayMode = next)
        viewModelScope.launch { repository.savePlaybackTimeDisplayMode(next) }
    }

    fun flushProgress() {
        val now = SystemClock.elapsedRealtime()
        if (lastProgressFlushAt != 0L && now - lastProgressFlushAt < PROGRESS_FLUSH_DEBOUNCE_MILLIS)
            return
        lastProgressFlushAt = now
        val snapshot = playbackProgressSnapshot()
        progressFlushJob?.cancel()
        if (snapshot != null) {
            progressFlushJob = progressReportingScope.launch { reportProgress(snapshot) }
        }
    }

    fun onPause() = flushProgress()

    override fun onCleared() {
        downloadedSupplementsJob?.cancel()
        progressJob?.cancel()
        viewerHeartbeatJob?.cancel()
        playbackAccessJob?.cancel()
        progressFlushJob?.let { job ->
            job.invokeOnCompletion { progressReportingScope.cancel() }
        } ?: progressReportingScope.cancel()
        playbackLoadJob?.cancel()
        trickplayJob?.cancel()
        subtitleJob?.cancel()
        episodeNeighborsJob?.cancel()
        backgroundRecoveryJob?.cancel()
        engineJob?.cancel()
        releaseResolvedSource()
        runCatching { playbackEngine?.release() }
        playbackEngine = null
        closeCleanupJob?.let { job ->
            job.invokeOnCompletion { closeCleanupScope.cancel() }
        } ?: closeCleanupScope.cancel()
    }

    private var lastProgressFlushAt = 0L

    private companion object {
        const val PROGRESS_FLUSH_DEBOUNCE_MILLIS = 1_000L
        const val BACKGROUND_RECOVERY_TIMEOUT_MILLIS = 10_000L
    }

    class Factory(
        private val repository: CatalogRepository,
        private val session: AuthSession?,
        private val itemId: String,
        private val context: Context,
        private val initialAudioStreamId: Int? = null,
        private val initialSubtitleStreamIndex: Int? = null,
        private val hasInitialSubtitleSelection: Boolean = false,
        private val syncplay: SyncplayManager? = null,
        private val offlineProfileId: String? = null,
        private val offlineOnly: Boolean = false,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            PlaybackViewModel(
                repository,
                session,
                itemId,
                context.applicationContext,
                initialAudioStreamId,
                initialSubtitleStreamIndex,
                hasInitialSubtitleSelection,
                syncplay,
                offlineProfileId,
                offlineOnly,
            )
                as T
    }
}
