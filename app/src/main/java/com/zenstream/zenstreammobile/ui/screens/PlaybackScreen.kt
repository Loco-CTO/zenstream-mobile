package com.zenstream.zenstreammobile.ui.screens

import android.os.Build
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import com.composables.icons.lucide.R as LucideR
import com.zenstream.zenstreammobile.PlaybackPipAction
import com.zenstream.zenstreammobile.PlaybackPipActionBus
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.VideoPlaybackSession
import com.zenstream.zenstreammobile.VideoPlaybackSessions
import com.zenstream.zenstreammobile.data.CatalogApi
import com.zenstream.zenstreammobile.data.CatalogRepository
import com.zenstream.zenstreammobile.data.SyncplayManager
import com.zenstream.zenstreammobile.data.VIDEO_AUTO_480P
import com.zenstream.zenstreammobile.data.VIDEO_AUTO_720P
import com.zenstream.zenstreammobile.data.imageBlurHash
import com.zenstream.zenstreammobile.data.imageUrl
import com.zenstream.zenstreammobile.data.landscapeImageType
import com.zenstream.zenstreammobile.data.trickplayPreview
import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.model.MediaStream
import com.zenstream.zenstreammobile.model.PlaybackSegment
import com.zenstream.zenstreammobile.model.PlaybackSegmentType
import com.zenstream.zenstreammobile.model.PlaybackTimeDisplayMode
import com.zenstream.zenstreammobile.model.TrickplayPreview
import com.zenstream.zenstreammobile.model.mediaItemId
import com.zenstream.zenstreammobile.ui.DownloadSyncplayPrompt
import com.zenstream.zenstreammobile.ui.PlaybackUiError
import com.zenstream.zenstreammobile.ui.PlaybackUiState
import com.zenstream.zenstreammobile.ui.PlaybackViewModel
import com.zenstream.zenstreammobile.ui.SyncplayTimelineScheduler
import com.zenstream.zenstreammobile.ui.components.AppModalBottomSheet
import com.zenstream.zenstreammobile.ui.components.BlurHashAsyncImage
import com.zenstream.zenstreammobile.ui.components.IllustratedStatus
import com.zenstream.zenstreammobile.ui.components.SheetHeading
import com.zenstream.zenstreammobile.ui.components.SheetOption
import com.zenstream.zenstreammobile.ui.components.StatusArt
import com.zenstream.zenstreammobile.ui.components.SyncplayToastNotifications
import com.zenstream.zenstreammobile.ui.components.ToastHost
import com.zenstream.zenstreammobile.ui.components.rememberToastHostState
import com.zenstream.zenstreammobile.ui.player.SubtitleOverlay
import com.zenstream.zenstreammobile.ui.player.VideoDecoderPreference
import com.zenstream.zenstreammobile.ui.player.subtitleBottomPadding
import com.zenstream.zenstreammobile.ui.syncplayWaitingForMembers
import kotlin.math.ceil
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive

internal fun shouldShowPlayerLoading(
    error: PlaybackUiError?,
    loading: Boolean,
    engineReady: Boolean,
    engineBuffering: Boolean,
    hasPlayback: Boolean,
    waitingForSyncplayMembers: Boolean,
): Boolean =
    error == null &&
        (loading || engineBuffering || (hasPlayback && !engineReady) || waitingForSyncplayMembers)

internal fun syncplayPresenceLoading(state: PlaybackUiState): Boolean =
    state.error == null &&
        (state.loading || state.syncplaySettling || !state.engine.ready || state.engine.isBuffering)

private fun redactTrickplayError(value: String?): String =
    value.orEmpty().replace(Regex("(?i)([?&]access=)[^&\\s\\\"']+"), "$1<redacted>").take(240)

@Composable
fun PlaybackScreen(
    repository: CatalogRepository,
    session: AuthSession?,
    syncplay: SyncplayManager?,
    itemId: String,
    initialItemName: String = "",
    initialAudioStreamId: Int? = null,
    initialSubtitleStreamIndex: Int? = null,
    hasInitialSubtitleSelection: Boolean = false,
    enterPictureInPicture: () -> Boolean,
    shouldPauseForBackground: () -> Boolean,
    onBack: () -> Unit,
    pipInstanceId: String? = null,
    onPictureInPicturePlaybackChanged: (Boolean, Boolean) -> Unit = { _, _ -> },
    isInPictureInPictureMode: Boolean = false,
    miniPlayer: Boolean = false,
    onMinimize: (() -> Unit)? = null,
    onRestore: (() -> Unit)? = null,
    playbackOwner: ViewModelStoreOwner? = null,
    offlineProfileId: String? = null,
    offlineOnly: Boolean = false,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val owner = playbackOwner as? VideoPlaybackSession
    if (owner != null && owner !== VideoPlaybackSessions.active) return
    val vm: PlaybackViewModel =
        viewModel(
            viewModelStoreOwner = playbackOwner ?: checkNotNull(LocalViewModelStoreOwner.current),
            key =
                if (owner != null) "video-session"
                else
                    "playback-${offlineProfileId ?: session?.serverUrl}-${session?.userId}-$itemId",
            factory =
                PlaybackViewModel.Factory(
                    repository,
                    session,
                    itemId,
                    context,
                    initialAudioStreamId,
                    initialSubtitleStreamIndex,
                    hasInitialSubtitleSelection,
                    syncplay,
                    offlineProfileId,
                    offlineOnly,
                ),
        )
    DisposableEffect(vm, playbackOwner) {
        (playbackOwner as? VideoPlaybackSession)?.playbackModel = vm
        onDispose {}
    }
    val state by vm.uiState.collectAsStateWithLifecycle()
    val continueInMiniPlayer by
        repository.continueVideoInMiniPlayer.collectAsStateWithLifecycle(initialValue = true)
    val navigateBack = {
        if (continueInMiniPlayer && onMinimize != null) onMinimize() else vm.requestClose()
    }
    BackHandler(enabled = !miniPlayer) { navigateBack() }
    val automaticPictureInPicture by
        repository.automaticPictureInPicture.collectAsStateWithLifecycle(initialValue = false)
    val manager = syncplay
    val syncplayState by
        (manager?.state?.collectAsStateWithLifecycle()
            ?: remember { mutableStateOf(com.zenstream.zenstreammobile.model.SyncplayUiState()) })
    val latestState by rememberUpdatedState(state)
    val playbackScope = rememberCoroutineScope()
    val toast = rememberToastHostState()
    var controlsVisible by remember { mutableStateOf(false) }
    var controlsLocked by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<PlayerSheet?>(null) }
    var seekFeedback by remember { mutableStateOf<SeekFeedback?>(null) }
    var subtitlePositionSeconds by remember(vm) { mutableStateOf(0.0) }
    var timelineScrub by remember { mutableStateOf<TimelineScrub?>(null) }
    var previewUnavailable by remember { mutableStateOf(false) }
    var surfaceDragPosition by remember { mutableStateOf<Double?>(null) }
    var surfacePreviewUnavailable by remember { mutableStateOf(false) }
    var debugOpen by remember { mutableStateOf(false) }
    var playerVisible by remember { mutableStateOf(true) }
    val timelineScheduler =
        remember(vm, manager, playbackScope) {
            SyncplayTimelineScheduler(
                scope = playbackScope,
                serverNow = { manager?.serverNow() ?: 0.0 },
                currentRoom = { manager?.state?.value?.active },
                apply = { room, serverNow ->
                    if (manager?.state?.value?.currentMember()?.watchingTogether == true) {
                        vm.applySyncplayRoom(room, serverNow)
                    }
                },
            )
        }

    LaunchedEffect(state.showDebugIcon) {
        if (!state.showDebugIcon) debugOpen = false
    }
    LaunchedEffect(state.engine.isPlaying, automaticPictureInPicture) {
        onPictureInPicturePlaybackChanged(
            state.engine.isPlaying,
            automaticPictureInPicture,
        )
    }
    LaunchedEffect(isInPictureInPictureMode) {
        if (isInPictureInPictureMode) {
            controlsVisible = false
            controlsLocked = false
            sheet = null
            seekFeedback = null
            timelineScrub = null
            surfaceDragPosition = null
            debugOpen = false
        }
    }
    LaunchedEffect(vm, pipInstanceId) {
        val instanceId = pipInstanceId ?: return@LaunchedEffect
        PlaybackPipActionBus.actions.collect { event ->
            if (
                event.instanceId != instanceId ||
                    (owner != null && VideoPlaybackSessions.active !== owner)
            )
                return@collect
            when (event.action) {
                PlaybackPipAction.Toggle -> vm.syncplayToggle(manager)
                PlaybackPipAction.Previous -> vm.syncplayPrevious(manager)
                PlaybackPipAction.Next -> vm.syncplayNext(manager)
                PlaybackPipAction.Close -> vm.requestClose()
            }
        }
    }
    LaunchedEffect(
        syncplayState.active?.id,
        syncplayState.active?.itemId,
        syncplayState.active?.mediaGeneration,
        syncplayState.active?.timelineRevision,
        syncplayState.active?.playbackState,
        syncplayState.active?.playbackRate,
        syncplayState.currentMember()?.watchingTogether,
        syncplayState.connected,
        syncplayState.recoveryEpoch,
        state.downloadSyncplayPrompt,
        state.loading,
        state.itemId,
        state.engineInstance,
        playerVisible,
    ) {
        if (!playerVisible) {
            timelineScheduler.cancel()
            return@LaunchedEffect
        }
        val room =
            syncplayState.active
                ?: run {
                    timelineScheduler.cancel()
                    return@LaunchedEffect
                }
        val member = syncplayState.currentMember() ?: return@LaunchedEffect
        if (member.watchingTogether && room.mediaItemId() != null) {
            timelineScheduler.apply(room)
        } else {
            timelineScheduler.cancel()
        }
    }

    DisposableEffect(vm, lifecycleOwner, timelineScheduler) {
        var backgroundPresenceSent = false

        fun reportPresence(
            viewing: Boolean,
            immediate: Boolean = false,
            pauseRoom: Boolean = false,
            loadingOverride: Boolean? = null,
        ) {
            val room = manager?.state?.value?.active
            val member = manager?.state?.value?.currentMember()
            if (
                member?.watchingTogether == true &&
                    (pauseRoom || !viewing || room?.mediaItemId() == latestState.itemId)
            ) {
                val effectiveViewing =
                    viewing &&
                        latestState.error == null &&
                        latestState.downloadSyncplayPrompt !=
                            DownloadSyncplayPrompt.StreamConfirmation
                manager?.reportPresence(
                    viewing = effectiveViewing,
                    loading =
                        effectiveViewing &&
                            (loadingOverride ?: syncplayPresenceLoading(latestState)),
                    immediate = immediate,
                    pauseRoom = pauseRoom,
                )
            }
        }

        fun pauseForBackground() {
            if (backgroundPresenceSent) return
            backgroundPresenceSent = true
            playerVisible = false
            vm.pauseForBackground()
            reportPresence(viewing = false, immediate = true, pauseRoom = true)
        }

        val observer = LifecycleEventObserver { _, event ->
            if (owner != null && VideoPlaybackSessions.active !== owner)
                return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    backgroundPresenceSent = false
                    playerVisible = true
                    val recoveryLoading =
                        if (owner?.handingOff == true) false else vm.recoverFromBackground()
                    reportPresence(
                        viewing = true,
                        immediate = true,
                        loadingOverride = recoveryLoading,
                    )
                }
                Lifecycle.Event.ON_PAUSE -> {
                    // PiP activities are paused while remaining visible. Defer background
                    // pausing until ON_STOP so automatic PiP entry can keep video running.
                    vm.flushProgress()
                }
                Lifecycle.Event.ON_STOP -> {
                    // PiP remains active through ON_PAUSE, but ON_STOP means it is no longer
                    // visible (including when the system close button dismisses the PiP window).
                    if (owner?.handingOff != true && shouldPauseForBackground())
                        pauseForBackground()
                    vm.flushProgress()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            timelineScheduler.cancel()
            if (
                owner?.handingOff != true &&
                    (owner == null || VideoPlaybackSessions.active === owner)
            )
                reportPresence(viewing = false, immediate = true, pauseRoom = false)
            vm.flushProgress()
        }
    }

    LaunchedEffect(controlsVisible, controlsLocked, sheet, state.engine.isPlaying) {
        if (
            shouldAutoHidePlaybackControls(
                controlsVisible,
                controlsLocked,
                sheet != null,
                state.engine.isPlaying,
            )
        ) {
            delay(4_500)
            controlsVisible = false
        }
    }

    LaunchedEffect(seekFeedback) {
        if (seekFeedback != null) {
            delay(SEEK_FEEDBACK_VISIBLE_MILLIS)
            seekFeedback = null
        }
    }

    LaunchedEffect(vm) {
        while (isActive) {
            withFrameNanos {}
            subtitlePositionSeconds = vm.subtitlePositionSeconds()
        }
    }

    LaunchedEffect(state.closeRequested) {
        if (state.closeRequested) onBack()
    }
    LaunchedEffect(
        syncplayState.active?.id,
        syncplayState.active?.itemId,
        syncplayState.active?.mediaGeneration,
        syncplayState.active?.timelineRevision,
        syncplayState.recoveryEpoch,
        state.itemId,
        playerVisible,
        state.error,
        state.downloadSyncplayPrompt,
    ) {
        val room = syncplayState.active
        if (
            playerVisible &&
                room?.mediaItemId() == state.itemId &&
                syncplayState.currentMember()?.watchingTogether == true
        ) {
            manager?.reportPresence(
                viewing =
                    state.error == null &&
                        state.downloadSyncplayPrompt != DownloadSyncplayPrompt.StreamConfirmation,
                loading =
                    state.error == null &&
                        state.downloadSyncplayPrompt != DownloadSyncplayPrompt.StreamConfirmation &&
                        syncplayPresenceLoading(state),
                immediate = true,
            )
        }
    }
    LaunchedEffect(
        state.loading,
        state.error,
        state.syncplaySettling,
        state.engine.ready,
        state.engine.isBuffering,
        state.downloadSyncplayPrompt,
    ) {
        val room = syncplayState.active
        if (
            playerVisible &&
                room?.mediaItemId() == state.itemId &&
                syncplayState.currentMember()?.watchingTogether == true
        ) {
            manager?.reportPresence(
                viewing =
                    state.error == null &&
                        state.downloadSyncplayPrompt != DownloadSyncplayPrompt.StreamConfirmation,
                loading =
                    state.error == null &&
                        state.downloadSyncplayPrompt != DownloadSyncplayPrompt.StreamConfirmation &&
                        syncplayPresenceLoading(state),
            )
        }
    }

    val playerView = vm.createView(context.applicationContext, owner?.hostedInMain == true)
    val watchingTogether = syncplayState.currentMember()?.watchingTogether == true
    val canControlPlayback =
        !watchingTogether || syncplayState.canControl(session?.userId.orEmpty())
    val speedRoom =
        syncplayState.active?.takeIf { watchingTogether && it.mediaItemId() == state.itemId }
    val canChangeSpeed = speedRoom == null || (canControlPlayback && speedRoom.playbackRate != null)
    val waitingForSyncplayMembers =
        watchingTogether && syncplayWaitingForMembers(syncplayState.active, state.itemId)
    val showPlayerLoading =
        shouldShowPlayerLoading(
            error = state.error,
            loading = state.loading || state.syncplaySettling,
            engineReady = state.engine.ready,
            engineBuffering = state.engine.isBuffering,
            hasPlayback = state.playback != null,
            waitingForSyncplayMembers = waitingForSyncplayMembers,
        )

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        playerView?.let { view ->
            androidx.compose.runtime.key(vm, view) {
                val buffer = com.zenstream.zenstreammobile.ui.player.LocalVideoBufferSize.current
                AndroidView(
                    factory = {
                        android.util.Log.d(
                            "ZenStreamPlayback",
                            "present view=" + System.identityHashCode(view),
                        )
                        (view.parent as? android.view.ViewGroup)?.removeView(view)
                        view
                    },
                    update = { it.keepScreenOn = state.engine.isPlaying },
                    // Keep the texture's measured size unchanged even at rest in the mini-player.
                    modifier =
                        Modifier.fillMaxSize().layout { child, bounds ->
                            val w = bounds.maxWidth
                            val h = bounds.maxHeight
                            val surface =
                                child.measure(
                                    if (buffer.width > 0 && buffer.height > 0)
                                        androidx.compose.ui.unit.Constraints.fixed(
                                            buffer.width,
                                            buffer.height,
                                        )
                                    else bounds
                                )
                            val fit =
                                minOf(
                                    w.toFloat() / surface.width.coerceAtLeast(1),
                                    h.toFloat() / surface.height.coerceAtLeast(1),
                                )
                            layout(w, h) {
                                surface.placeWithLayer(
                                    (w - surface.width) / 2,
                                    (h - surface.height) / 2,
                                ) {
                                    scaleX = fit
                                    scaleY = fit
                                }
                            }
                        },
                )
            }
        }

        if (miniPlayer) {
            com.zenstream.zenstreammobile.ui.player.MiniVideoControls(
                playing = state.engine.isPlaying,
                canControl = canControlPlayback,
                positionSeconds = state.engine.positionSeconds,
                durationSeconds = state.engine.durationSeconds,
                onToggle = { vm.syncplayToggle(manager) },
                onClose = vm::requestClose,
                onExpand = { onRestore?.invoke() },
            )
        }

        if (!isInPictureInPictureMode && !miniPlayer) {
            PlaybackGestureLayer(
                modifier = Modifier.fillMaxSize(),
                controlsLocked = controlsLocked,
                positionSeconds = state.engine.positionSeconds,
                durationSeconds = state.engine.durationSeconds,
                onToggleControls = { controlsVisible = !controlsVisible },
                onSeekBy = { delta -> vm.syncplaySeekBy(manager, delta) },
                onSeekFeedback = { seekFeedback = it },
                onSurfaceDragStart = {
                    seekFeedback = null
                    surfacePreviewUnavailable = false
                    surfaceDragPosition = it
                },
                onSurfaceDragChanged = {
                    seekFeedback = null
                    surfaceDragPosition = it
                },
                onSurfaceDragEnd = {
                    vm.syncplaySeekTo(manager, it)
                    surfaceDragPosition = null
                },
                onSurfaceDragCancel = { surfaceDragPosition = null },
            )
        }

        if (!isInPictureInPictureMode && !miniPlayer)
            seekFeedback?.let { feedback ->
                SeekFeedbackOverlay(
                    feedback = feedback,
                    modifier =
                        Modifier.align(Alignment.Center).offset(y = SEEK_FEEDBACK_VERTICAL_OFFSET),
                )
            }

        SubtitleOverlay(
            cues = state.activeCuesAt(subtitlePositionSeconds),
            style =
                if (miniPlayer)
                    state.subtitleStyle.copy(textScale = (state.subtitleStyle.textScale * .65f))
                else state.subtitleStyle,
            bottomPadding = if (miniPlayer) 8.dp else subtitleBottomPadding(state.subtitleStyle),
            modifier = Modifier.align(Alignment.BottomCenter),
        )

        if (!isInPictureInPictureMode && !miniPlayer && debugOpen) {
            PlaybackDiagnosticsPanel(
                state = state,
                modifier =
                    Modifier.align(Alignment.TopStart)
                        .padding(top = 88.dp, start = 16.dp, end = 16.dp)
                        .zIndex(30f),
            )
        }

        val nextEpisode = state.nextEpisode
        val nextUpVisible =
            shouldShowNextUp(
                isEpisode = state.playback?.item?.type == "Episode",
                neighborsLoaded = state.episodeNeighborsLoaded,
                hasNextEpisode = nextEpisode != null,
                positionSeconds = state.engine.positionSeconds,
                durationSeconds = state.engine.durationSeconds,
            )
        if (
            !isInPictureInPictureMode &&
                !miniPlayer &&
                !state.nextUpDismissed &&
                nextUpVisible &&
                nextEpisode != null
        ) {
            val room = syncplayState.active
            val canPlayNext = room == null || syncplayState.canControl(session?.userId.orEmpty())
            val willAutoplay =
                state.autoplayNextEpisode &&
                    canPlayNext &&
                    (room == null || room.hostUserId == session?.userId)
            BackHandler(onBack = vm::dismissNextUp)
            NextUpOverlay(
                episode = nextEpisode,
                session = session.takeUnless { state.local },
                remainingSeconds =
                    (state.engine.durationSeconds - state.engine.positionSeconds).takeIf {
                        willAutoplay
                    },
                durationSeconds = state.engine.durationSeconds,
                isPlaying = state.engine.isPlaying && !state.engine.isBuffering,
                currentPositionSeconds = vm::currentPlayerPositionSeconds,
                canPlayNext = canPlayNext,
                onDismiss = vm::dismissNextUp,
                onPlayNext = { vm.syncplayNext(manager) },
                modifier =
                    Modifier.align(Alignment.BottomEnd)
                        .padding(horizontal = 12.dp)
                        .padding(bottom = if (controlsVisible) 112.dp else 28.dp)
                        .zIndex(15f),
            )
        }

        if (!isInPictureInPictureMode && !miniPlayer && state.downloadSyncplayPrompt == null) {
            SyncplayStatusBanner(
                room =
                    syncplayState.active?.takeIf {
                        it.itemId == state.itemId &&
                            syncplayState.currentMember()?.watchingTogether != false
                    },
                interrupted = syncplayState.connectionInterrupted,
                canControl = syncplayState.canControl(session?.userId.orEmpty()),
                waitingForMembers = waitingForSyncplayMembers,
                ended =
                    syncplayState.active == null && syncplayState.endedPlaybackItem == state.itemId,
                onContinueSolo = {
                    manager?.dismissEndedPlayback()
                    if (!state.engine.isPlaying) vm.togglePlay()
                },
                modifier =
                    Modifier.align(Alignment.TopCenter)
                        .padding(start = 12.dp, end = 12.dp, top = 66.dp)
                        .zIndex(20f),
            )
        }

        if (!isInPictureInPictureMode && !miniPlayer) {
            state.downloadSyncplayPrompt?.let { prompt ->
                DownloadSyncplayDialog(
                    prompt = prompt,
                    onStream = vm::confirmSyncplayStreaming,
                    onContinueSolo = vm::continueDownloadedSolo,
                    onClosePlayer = onBack,
                )
            }
        }
        if (
            !isInPictureInPictureMode &&
                !miniPlayer &&
                showPlayerLoading &&
                state.downloadSyncplayPrompt == null
        ) {
            CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.align(Alignment.Center).testTag("player-loading"),
            )
        }
        val playbackError = state.error
        if (!isInPictureInPictureMode && !miniPlayer && playbackError != null && !state.loading) {
            IllustratedStatus(
                title = stringResourceCompat(R.string.status_video_playback_failed),
                detail = playbackError.displayText(),
                modifier =
                    Modifier.fillMaxSize()
                        .padding(top = 60.dp, bottom = 44.dp)
                        .zIndex(16f)
                        .background(Color.Black.copy(alpha = .86f)),
                art = StatusArt.PlaybackFailed,
                player = true,
                actions = {
                    if (state.local) {
                        Button(onClick = vm::tryOtherLocalEngine) {
                            Text(stringResourceCompat(R.string.offline_video_other_engine))
                        }
                        Text(
                            stringResourceCompat(R.string.offline_video_compatible_help),
                            color = Color.White,
                        )
                    }
                    if (state.canStream && state.initialVideoProfileUnavailable) {
                        Button(onClick = vm::useStandardAutoOnce) {
                            Text(
                                stringResourceCompat(
                                    R.string.network_aware_video_start_standard_once
                                )
                            )
                        }
                    }
                    if (state.canStream)
                        Button(onClick = vm::streamInstead) {
                            Text(
                                stringResourceCompat(
                                    if (state.local) R.string.offline_video_stream
                                    else R.string.retry_streaming
                                )
                            )
                        }
                    TextButton(onClick = onBack) { Text(stringResourceCompat(R.string.back)) }
                },
            )
        }

        if (!isInPictureInPictureMode && !miniPlayer && (controlsVisible || controlsLocked)) {
            Box(
                modifier =
                    Modifier.fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Black.copy(alpha = .78f), Color.Black.copy(alpha = 0f))
                            )
                        )
                        .padding(top = 12.dp, start = 16.dp, end = 16.dp, bottom = 24.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    IconButton(onClick = navigateBack) {
                        Icon(
                            painterResource(LucideR.drawable.lucide_ic_arrow_left),
                            stringResourceCompat(R.string.back),
                            tint = Color.White,
                        )
                    }
                    Text(
                        playbackTitle(state, initialItemName),
                        color = Color.White,
                        maxLines = 1,
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f),
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = {
                                controlsLocked = !controlsLocked
                                sheet = null
                            }
                        ) {
                            Icon(
                                painter =
                                    painterResource(
                                        if (controlsLocked) LucideR.drawable.lucide_ic_lock
                                        else LucideR.drawable.lucide_ic_lock_open
                                    ),
                                stringResourceCompat(
                                    if (controlsLocked) R.string.player_unlock
                                    else R.string.player_lock
                                ),
                                tint = Color.White,
                            )
                        }
                        if (!controlsLocked) {
                            if (state.local && state.canStream) {
                                PlayerMenuButton(
                                    LucideR.drawable.lucide_ic_wifi,
                                    stringResourceCompat(R.string.offline_video_stream),
                                    onClick = vm::streamInstead,
                                )
                            }
                            if (manager != null && session != null)
                                SyncplayGroupMenu(
                                    manager = manager,
                                    session = session,
                                    onReturnToView = { group ->
                                        if (group.mediaItemId() != null) {
                                            vm.applySyncplayRoom(group, manager.serverNow())
                                        }
                                    },
                                    playerContext = true,
                                )
                            if (state.showDebugIcon) {
                                PlayerMenuButton(
                                    LucideR.drawable.lucide_ic_bug,
                                    stringResourceCompat(
                                        if (debugOpen) R.string.player_hide_debug
                                        else R.string.player_show_debug
                                    ),
                                ) {
                                    debugOpen = !debugOpen
                                }
                            }
                            PlayerMenuButton(
                                LucideR.drawable.lucide_ic_picture_in_picture,
                                stringResourceCompat(R.string.player_pip),
                                enabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O,
                            ) {
                                enterPictureInPicture()
                            }
                            PlayerMenuButton(
                                LucideR.drawable.lucide_ic_gauge,
                                stringResourceCompat(R.string.player_speed),
                                enabled = canChangeSpeed,
                            ) {
                                sheet = PlayerSheet.Speed
                            }
                            if (
                                shouldShowAudioSelector(state.playback?.audioTracks.orEmpty().size)
                            ) {
                                PlayerMenuButton(
                                    LucideR.drawable.lucide_ic_audio_lines,
                                    stringResourceCompat(R.string.audio_track),
                                ) {
                                    sheet = PlayerSheet.Audio
                                }
                            }
                            if (
                                shouldShowSubtitleSelector(state.playback?.subtitles.orEmpty().size)
                            ) {
                                PlayerMenuButton(
                                    LucideR.drawable.lucide_ic_captions,
                                    stringResourceCompat(R.string.subtitle_track),
                                ) {
                                    sheet = PlayerSheet.Subtitles
                                }
                            }
                            PlayerMenuButton(
                                LucideR.drawable.lucide_ic_settings,
                                stringResourceCompat(R.string.player_quality),
                            ) {
                                sheet = PlayerSheet.Quality
                            }
                        }
                    }
                }
            }
            if (controlsVisible && !controlsLocked) {
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(22.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PlayerMenuButton(
                        LucideR.drawable.lucide_ic_skip_back,
                        stringResourceCompat(R.string.player_previous),
                        enabled = state.previousEpisode != null && canControlPlayback,
                    ) {
                        vm.syncplayPrevious(manager)
                    }
                    PlayerMenuButton(
                        LucideR.drawable.lucide_ic_rewind,
                        stringResourceCompat(R.string.player_seek_back),
                        enabled = canControlPlayback,
                    ) {
                        vm.syncplaySeekBy(manager, -10.0)
                    }
                    Surface(
                        onClick = { vm.syncplayToggle(manager) },
                        modifier = Modifier.size(64.dp),
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = .58f),
                        contentColor = Color.White,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                painter =
                                    painterResource(
                                        if (state.engine.isPlaying) LucideR.drawable.lucide_ic_pause
                                        else LucideR.drawable.lucide_ic_play
                                    ),
                                stringResourceCompat(
                                    if (state.engine.isPlaying) R.string.pause else R.string.play
                                ),
                                modifier = Modifier.size(28.dp),
                                tint = Color.White,
                            )
                        }
                    }
                    PlayerMenuButton(
                        LucideR.drawable.lucide_ic_fast_forward,
                        stringResourceCompat(R.string.player_seek_forward),
                        enabled = canControlPlayback,
                    ) {
                        vm.syncplaySeekBy(manager, 10.0)
                    }
                    PlayerMenuButton(
                        LucideR.drawable.lucide_ic_skip_forward,
                        stringResourceCompat(R.string.player_next),
                        enabled = state.nextEpisode != null && canControlPlayback,
                    ) {
                        vm.syncplayNext(manager)
                    }
                }
                Column(
                    modifier =
                        Modifier.align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Transparent, Color.Black.copy(alpha = .8f))
                                )
                            )
                            .padding(horizontal = 20.dp, vertical = 14.dp)
                ) {
                    val displayedPosition =
                        timelineScrub?.positionSeconds ?: state.engine.positionSeconds
                    val preview = timelineScrub?.let { scrub ->
                        trickplayPreview(
                            source = state.playback?.source,
                            timeSeconds = state.mediaOriginSeconds + scrub.positionSeconds,
                        )
                    }
                    PlaybackTimeToggle(
                        positionSeconds = displayedPosition,
                        durationSeconds = state.engine.durationSeconds,
                        mode = state.timeDisplayMode,
                        onToggle = vm::toggleTimeDisplayMode,
                    )
                    PlaybackProgress(
                        session = session,
                        positionSeconds = displayedPosition,
                        durationSeconds = state.engine.durationSeconds,
                        bufferedSeconds = state.engine.bufferedSeconds,
                        segments = state.segments,
                        scrub = timelineScrub,
                        preview = preview.takeUnless { previewUnavailable },
                        onScrubStart = {
                            previewUnavailable = false
                            timelineScrub = it
                        },
                        onScrubChanged = { timelineScrub = it },
                        onScrubEnd = {
                            vm.syncplaySeekTo(manager, it.positionSeconds)
                            timelineScrub = null
                        },
                        onPreviewError = { previewUnavailable = true },
                    )
                }
            }
        }

        if (!isInPictureInPictureMode && !miniPlayer && !controlsLocked) {
            state.activeSegmentAt(state.engine.positionSeconds)?.let { segment ->
                Surface(
                    onClick = { vm.syncplaySeekTo(manager, segment.endSeconds) },
                    modifier =
                        Modifier.align(Alignment.BottomEnd)
                            .padding(end = 20.dp, bottom = if (controlsVisible) 86.dp else 24.dp),
                    shape = RoundedCornerShape(50),
                    color = Color.Black.copy(alpha = .58f),
                    contentColor = Color.White,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            painter = painterResource(LucideR.drawable.lucide_ic_fast_forward),
                            contentDescription =
                                stringResourceCompat(
                                    if (segment.type == PlaybackSegmentType.INTRO)
                                        R.string.skip_intro
                                    else R.string.skip_outro
                                ),
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            stringResourceCompat(
                                if (segment.type == PlaybackSegmentType.INTRO) R.string.skip_intro
                                else R.string.skip_outro
                            ),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }

        if (!isInPictureInPictureMode && !miniPlayer)
            surfaceDragPosition?.let { targetPosition ->
                val preview =
                    trickplayPreview(
                            source = state.playback?.source,
                            timeSeconds = state.mediaOriginSeconds + targetPosition,
                        )
                        .takeUnless { surfacePreviewUnavailable }
                SurfaceTrickplayOverlay(
                    session = session,
                    positionSeconds = targetPosition,
                    durationSeconds = state.engine.durationSeconds,
                    preview = preview,
                    onPreviewError = { surfacePreviewUnavailable = true },
                    modifier = Modifier.align(Alignment.Center).zIndex(20f),
                )
            }

        if (!isInPictureInPictureMode && !miniPlayer)
            PlayerBottomSheet(
                sheet = sheet.takeUnless { it == PlayerSheet.Speed && !canChangeSpeed },
                selectedSubtitle = state.selectedSubtitle,
                selectedAudio = state.selectedAudio,
                selectedQuality = state.selectedQuality,
                initialVideoProfile = state.playback?.videoStreamingProfile,
                audio = state.playback?.audioTracks.orEmpty(),
                subtitles = state.playback?.subtitles.orEmpty(),
                qualities = state.playback?.qualities.orEmpty(),
                speed = if (speedRoom == null) state.engine.speed else speedRoom.playbackRate ?: 1f,
                decoderPreference = state.engine.media3?.preference,
                onVideoDecoder = {
                    vm.chooseVideoDecoder(it)
                    sheet = null
                },
                onDismiss = { sheet = null },
                onSubtitle = {
                    vm.chooseSubtitle(it)
                    sheet = null
                },
                onAudio = {
                    vm.chooseAudio(it)
                    sheet = null
                },
                onQuality = {
                    vm.chooseQuality(it)
                    sheet = null
                },
                onSpeed = {
                    vm.setSpeed(it)
                    sheet = null
                },
            )
        if (!isInPictureInPictureMode && !miniPlayer) {
            if (manager != null && session != null)
                SyncplayToastNotifications(
                    manager = manager,
                    repository = repository,
                    session = session,
                    toast = toast,
                )
            ToastHost(
                state = toast,
                playerContext = true,
                modifier = Modifier.zIndex(50f),
            )
        }
    }
}

internal enum class SeekDirection {
    BACKWARD,
    FORWARD,
}

internal data class SeekFeedback(
    val direction: SeekDirection,
    val seconds: Int,
)

private const val NEXT_UP_WINDOW_SECONDS = 10.0

internal const val PLAYBACK_TIMELINE_CONTROLS_GAP_DP = 16
private const val QUICK_SEEK_SECONDS = 5.0
private const val DRAG_SEEK_SENSITIVITY = 0.25
private const val SEEK_FEEDBACK_VISIBLE_MILLIS = 800L
private val SEEK_FEEDBACK_VERTICAL_OFFSET = (-96).dp
private val SYSTEM_GESTURE_EDGE_GUARD = 32.dp
private const val HORIZONTAL_DRAG_DOMINANCE_RATIO = 1.5f

internal data class GestureStartExclusion(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun PlaybackGestureLayer(
    modifier: Modifier = Modifier,
    controlsLocked: Boolean,
    positionSeconds: Double,
    durationSeconds: Double,
    onToggleControls: () -> Unit,
    onSeekBy: (Double) -> Unit,
    onSeekFeedback: (SeekFeedback) -> Unit,
    onSurfaceDragStart: (Double) -> Unit = {},
    onSurfaceDragChanged: (Double) -> Unit = {},
    onSurfaceDragEnd: (Double) -> Unit = {},
    onSurfaceDragCancel: () -> Unit = {},
) {
    val quickControlsDescription = stringResourceCompat(R.string.player_quick_controls)
    val currentPosition = rememberUpdatedState(positionSeconds)
    val currentDuration = rememberUpdatedState(durationSeconds)
    val currentLocked = rememberUpdatedState(controlsLocked)
    val toggleControls = rememberUpdatedState(onToggleControls)
    val seekBy = rememberUpdatedState(onSeekBy)
    val showFeedback = rememberUpdatedState(onSeekFeedback)
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val protectedInsets =
        WindowInsets.systemGestures
            .union(WindowInsets.statusBarsIgnoringVisibility)
            .union(WindowInsets.navigationBarsIgnoringVisibility)
    val minimumEdgeGuard = with(density) { SYSTEM_GESTURE_EDGE_GUARD.toPx() }
    val gestureStartExclusion =
        GestureStartExclusion(
            left =
                maxOf(
                    minimumEdgeGuard,
                    protectedInsets.getLeft(density, layoutDirection).toFloat(),
                ),
            top = maxOf(minimumEdgeGuard, protectedInsets.getTop(density).toFloat()),
            right =
                maxOf(
                    minimumEdgeGuard,
                    protectedInsets.getRight(density, layoutDirection).toFloat(),
                ),
            bottom = maxOf(minimumEdgeGuard, protectedInsets.getBottom(density).toFloat()),
        )

    Box(
        modifier =
            modifier
                .pointerInput(gestureStartExclusion) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (isGestureStartProtected(down.position, size, gestureStartExclusion)) {
                            return@awaitEachGesture
                        }

                        var dragStartPosition = 0.0
                        var dragDistancePixels = 0f
                        var dragTargetPosition = 0.0
                        var dragActive = false
                        var dragAccepted = false
                        var dragRejected = false
                        var accumulatedMovement = Offset.Zero

                        while (!dragRejected) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.changedToUpIgnoreConsumed()) break
                            if (!dragAccepted && change.isConsumed) {
                                dragRejected = true
                                break
                            }

                            val movement = change.positionChangeIgnoreConsumed()
                            if (movement == Offset.Zero) continue
                            accumulatedMovement += movement
                            if (!dragAccepted) {
                                if (
                                    kotlin.math.hypot(
                                        accumulatedMovement.x.toDouble(),
                                        accumulatedMovement.y.toDouble(),
                                    ) < viewConfiguration.touchSlop
                                ) {
                                    continue
                                }
                                if (!isHorizontalSeekGesture(accumulatedMovement)) {
                                    dragRejected = true
                                    break
                                }
                                dragAccepted = true
                                dragStartPosition = currentPosition.value.coerceAtLeast(0.0)
                                dragTargetPosition = dragStartPosition
                                dragActive =
                                    currentDuration.value.isFinite() && currentDuration.value > 0.0
                                if (dragActive) onSurfaceDragStart(dragTargetPosition)
                            }

                            change.consume()
                            dragDistancePixels += movement.x
                            if (dragActive) {
                                updateSurfaceDragTarget(
                                        dragStartPosition = dragStartPosition,
                                        dragDistancePixels = dragDistancePixels,
                                        playerWidthPixels = size.width,
                                        durationSeconds = currentDuration.value,
                                    )
                                    ?.let {
                                        dragTargetPosition = it
                                        onSurfaceDragChanged(dragTargetPosition)
                                    }
                            }
                        }
                        if (dragActive && dragAccepted && !dragRejected) {
                            onSurfaceDragEnd(dragTargetPosition)
                        } else if (dragActive) {
                            onSurfaceDragCancel()
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = { offset ->
                            val delta = quickSeekDeltaForTap(offset.x, size.width)
                            seekBy.value(delta)
                            showFeedback.value(
                                SeekFeedback(
                                    direction =
                                        if (delta < 0.0) SeekDirection.BACKWARD
                                        else SeekDirection.FORWARD,
                                    seconds = feedbackSeconds(delta),
                                )
                            )
                        },
                        onTap = {
                            if (!currentLocked.value) toggleControls.value()
                        },
                    )
                }
                .semantics {
                    contentDescription = quickControlsDescription
                }
    )
}

@Composable
internal fun SeekFeedbackOverlay(
    feedback: SeekFeedback,
    modifier: Modifier = Modifier,
) {
    val isBackward = feedback.direction == SeekDirection.BACKWARD
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = Color.Black.copy(alpha = .72f),
        contentColor = Color.White,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter =
                    painterResource(
                        if (isBackward) LucideR.drawable.lucide_ic_rewind
                        else LucideR.drawable.lucide_ic_fast_forward
                    ),
                contentDescription = null,
                modifier = Modifier.size(28.dp),
            )
            Text(
                text =
                    stringResourceCompat(
                        if (isBackward) R.string.player_quick_seek_back
                        else R.string.player_quick_seek_forward,
                        feedback.seconds,
                    ),
                style = MaterialTheme.typography.titleMedium,
            )
        }
    }
}

internal fun dragSeekDeltaSeconds(
    dragDistancePixels: Float,
    playerWidthPixels: Int,
    durationSeconds: Double,
): Double {
    if (playerWidthPixels <= 0 || !durationSeconds.isFinite() || durationSeconds <= 0.0) return 0.0
    return dragDistancePixels.toDouble() / playerWidthPixels.toDouble() *
        durationSeconds *
        DRAG_SEEK_SENSITIVITY
}

internal fun isGestureStartProtected(
    start: Offset,
    playerSize: IntSize,
    exclusion: GestureStartExclusion,
): Boolean =
    start.x <= exclusion.left ||
        start.y <= exclusion.top ||
        start.x >= playerSize.width - exclusion.right ||
        start.y >= playerSize.height - exclusion.bottom

internal fun isHorizontalSeekGesture(movement: Offset): Boolean =
    kotlin.math.abs(movement.x) > kotlin.math.abs(movement.y) * HORIZONTAL_DRAG_DOMINANCE_RATIO

private fun updateSurfaceDragTarget(
    dragStartPosition: Double,
    dragDistancePixels: Float,
    playerWidthPixels: Int,
    durationSeconds: Double,
): Double? {
    if (!durationSeconds.isFinite() || durationSeconds <= 0.0) return null
    val delta =
        dragSeekDeltaSeconds(
            dragDistancePixels = dragDistancePixels,
            playerWidthPixels = playerWidthPixels,
            durationSeconds = durationSeconds,
        )
    return clampSeekTarget(dragStartPosition + delta, durationSeconds)
}

internal fun quickSeekDeltaForTap(tapX: Float, playerWidthPixels: Int): Double =
    if (tapX < playerWidthPixels / 2f) -QUICK_SEEK_SECONDS else QUICK_SEEK_SECONDS

internal fun clampSeekTarget(positionSeconds: Double, durationSeconds: Double): Double =
    positionSeconds.coerceIn(0.0, durationSeconds.coerceAtLeast(0.0))

internal fun feedbackSeconds(deltaSeconds: Double): Int =
    kotlin.math.abs(deltaSeconds).toInt().coerceAtLeast(1)

internal enum class PlayerSheet {
    Audio,
    Subtitles,
    Speed,
    Quality,
}

private data class TimelineScrub(
    val positionSeconds: Double,
    val fraction: Float,
)

internal fun trickplaySpriteSize(
    cellWidth: androidx.compose.ui.unit.Dp,
    cellHeight: androidx.compose.ui.unit.Dp,
    columns: Int,
    rows: Int,
): Pair<androidx.compose.ui.unit.Dp, androidx.compose.ui.unit.Dp> =
    cellWidth * columns to cellHeight * rows

internal fun timelinePositionAt(x: Float, width: Float, duration: Double): Double {
    val safeWidth = width.coerceAtLeast(1f)
    val safeDuration = duration.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    return (x / safeWidth).coerceIn(0f, 1f) * safeDuration
}

@Composable
private fun PlaybackProgress(
    session: AuthSession?,
    positionSeconds: Double,
    durationSeconds: Double,
    bufferedSeconds: Double,
    segments: List<PlaybackSegment>,
    scrub: TimelineScrub?,
    preview: TrickplayPreview?,
    onScrubStart: (TimelineScrub) -> Unit,
    onScrubChanged: (TimelineScrub) -> Unit,
    onScrubEnd: (TimelineScrub) -> Unit,
    onPreviewError: () -> Unit,
) {
    val duration = durationSeconds.takeIf { it.isFinite() && it > 0.0 } ?: 0.1
    BoxWithConstraints(
        modifier =
            Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 12.dp).pointerInput(
                duration
            ) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    fun scrubFrom(x: Float): TimelineScrub {
                        val fraction = (x / size.width.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
                        return TimelineScrub(
                            positionSeconds = timelinePositionAt(x, size.width.toFloat(), duration),
                            fraction = fraction,
                        )
                    }

                    var latest = scrubFrom(down.position.x)
                    onScrubStart(latest)
                    drag(down.id) { change ->
                        change.consume()
                        latest = scrubFrom(change.position.x)
                        onScrubChanged(latest)
                    }
                    onScrubEnd(latest)
                }
            }
    ) {
        val previewWidth = preview?.let {
            val scale = minOf(1f, 240f / it.width, 150f / it.height)
            (it.width * scale).dp
        }
        val previewHeight = preview?.let {
            val scale = minOf(1f, 240f / it.width, 150f / it.height)
            (it.height * scale).dp
        }
        if (preview != null && scrub != null && previewWidth != null && previewHeight != null) {
            TrickplayBubble(
                preview = preview,
                position = scrub,
                session = session,
                width = previewWidth,
                height = previewHeight,
                onError = onPreviewError,
                modifier =
                    Modifier.align(Alignment.TopStart)
                        .offset(
                            x =
                                (scrub.fraction * maxWidth.value - previewWidth.value / 2f)
                                    .coerceIn(0f, (maxWidth - previewWidth).value)
                                    .dp,
                            y = -(previewHeight + 8.dp),
                        ),
            )
        }
        Canvas(Modifier.fillMaxSize()) {
            val trackHeight = 3.dp.toPx()
            val trackTop = (size.height - trackHeight) / 2f
            val trackWidth = size.width
            fun xAt(seconds: Double): Float =
                (seconds.coerceIn(0.0, duration) / duration * trackWidth).toFloat()

            drawRoundRect(
                color = Color.White.copy(alpha = .25f),
                topLeft = androidx.compose.ui.geometry.Offset(0f, trackTop),
                size = androidx.compose.ui.geometry.Size(trackWidth, trackHeight),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(trackHeight / 2f),
            )
            val bufferedWidth = xAt(bufferedSeconds)
            if (bufferedWidth > 0f) {
                drawRoundRect(
                    color = Color.White.copy(alpha = .42f),
                    topLeft = androidx.compose.ui.geometry.Offset(0f, trackTop),
                    size = androidx.compose.ui.geometry.Size(bufferedWidth, trackHeight),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(trackHeight / 2f),
                )
            }
            segments.forEach { segment ->
                val left = xAt(segment.startSeconds)
                val right = xAt(segment.endSeconds)
                if (right > left) {
                    drawRoundRect(
                        color =
                            if (segment.type == PlaybackSegmentType.INTRO) {
                                Color(0xFF60A5FA)
                            } else {
                                Color(0xFFF59E0B)
                            },
                        topLeft = androidx.compose.ui.geometry.Offset(left, trackTop),
                        size = androidx.compose.ui.geometry.Size(right - left, trackHeight),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(trackHeight / 2f),
                    )
                }
            }
            val progressWidth = xAt(positionSeconds)
            if (progressWidth > 0f) {
                drawRoundRect(
                    color = Color(0xFFA78BFA),
                    topLeft = androidx.compose.ui.geometry.Offset(0f, trackTop),
                    size = androidx.compose.ui.geometry.Size(progressWidth, trackHeight),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(trackHeight / 2f),
                )
            }
            drawCircle(
                color = Color(0xFFA78BFA),
                radius = 4.dp.toPx(),
                center = androidx.compose.ui.geometry.Offset(progressWidth, size.height / 2f),
            )
        }
    }
}

@Composable
internal fun SurfaceTrickplayOverlay(
    session: AuthSession?,
    positionSeconds: Double,
    durationSeconds: Double,
    preview: TrickplayPreview?,
    onPreviewError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        val maxPreviewWidth = (maxWidth - 32.dp).coerceAtLeast(1.dp)
        val previewSize = preview?.let {
            val scale =
                minOf(
                    1f,
                    360f / it.width.coerceAtLeast(1),
                    203f / it.height.coerceAtLeast(1),
                    maxPreviewWidth.value / it.width.coerceAtLeast(1),
                )
            (it.width * scale).dp to (it.height * scale).dp
        }
        val accessibilityDescription =
            stringResourceCompat(
                R.string.player_drag_seek_preview,
                formatTime(positionSeconds),
                formatTime(durationSeconds),
            )
        Surface(
            modifier =
                Modifier.testTag("surface-trickplay-preview").semantics {
                    contentDescription = accessibilityDescription
                },
            shape = RoundedCornerShape(18.dp),
            color = Color.Black.copy(alpha = .78f),
            contentColor = Color.White,
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (preview != null && previewSize != null) {
                    TrickplaySpriteFrame(
                        preview = preview,
                        session = session,
                        width = previewSize.first,
                        height = previewSize.second,
                        contentDescription =
                            stringResourceCompat(
                                R.string.player_timeline_preview,
                                formatTime(positionSeconds),
                            ),
                        onError = onPreviewError,
                    )
                }
                Text(
                    "${formatTime(positionSeconds)} / ${formatTime(durationSeconds)}",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun TrickplayBubble(
    preview: TrickplayPreview,
    position: TimelineScrub,
    session: AuthSession?,
    width: androidx.compose.ui.unit.Dp,
    height: androidx.compose.ui.unit.Dp,
    onError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cellWidth = width
    val cellHeight = height
    Column(
        modifier =
            modifier
                // PlaybackProgress is only 48.dp tall. The web player renders this
                // bubble out of flow, so do not let that track constraint collapse
                // the preview viewport or its caption.
                .requiredWidth(cellWidth)
                .wrapContentHeight(unbounded = true)
                .clip(RoundedCornerShape(6.dp))
                .background(Color.Black.copy(alpha = .9f)),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        TrickplaySpriteFrame(
            preview = preview,
            session = session,
            width = cellWidth,
            height = cellHeight,
            contentDescription =
                stringResourceCompat(
                    R.string.player_timeline_preview,
                    formatTime(position.positionSeconds),
                ),
            onError = onError,
            modifier = Modifier.clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp)),
        )
        Text(
            formatTime(position.positionSeconds),
            color = Color.White.copy(alpha = .85f),
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
internal fun PlaybackTimeToggle(
    positionSeconds: Double,
    durationSeconds: Double,
    mode: PlaybackTimeDisplayMode,
    onToggle: () -> Unit,
) {
    val actionDescription =
        stringResourceCompat(
            if (mode == PlaybackTimeDisplayMode.Remaining) {
                R.string.player_show_elapsed_time
            } else {
                R.string.player_show_remaining_time
            }
        )
    Text(
        text = playbackTimeText(positionSeconds, durationSeconds, mode),
        color = Color.White,
        style = MaterialTheme.typography.bodyLarge,
        modifier =
            Modifier.testTag("player-time")
                .heightIn(min = 48.dp)
                .padding(horizontal = 12.dp)
                .toggleable(
                    value = mode == PlaybackTimeDisplayMode.Elapsed,
                    role = Role.Button,
                    onValueChange = { onToggle() },
                )
                .semantics { contentDescription = actionDescription },
    )
}

internal fun playbackTimeText(
    positionSeconds: Double,
    durationSeconds: Double,
    mode: PlaybackTimeDisplayMode,
): String {
    val position = positionSeconds.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
    val duration = durationSeconds.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    val boundedPosition = if (duration > 0.0) position.coerceAtMost(duration) else position
    val formattedDuration = formatTime(duration)
    return when (mode) {
        PlaybackTimeDisplayMode.Elapsed -> "${formatTime(boundedPosition)} / $formattedDuration"
        PlaybackTimeDisplayMode.Remaining ->
            "-${formatTime((duration - boundedPosition).coerceAtLeast(0.0))} / $formattedDuration"
    }
}

@Composable
private fun TrickplaySpriteFrame(
    preview: TrickplayPreview,
    session: AuthSession?,
    width: androidx.compose.ui.unit.Dp,
    height: androidx.compose.ui.unit.Dp,
    contentDescription: String,
    onError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val request =
        remember(preview.url, session?.token) {
            ImageRequest.Builder(context)
                .data(preview.url)
                .httpHeaders(
                    NetworkHeaders.Builder()
                        .set(
                            "Authorization",
                            CatalogApi.authorizationHeader(requireNotNull(session).token),
                        )
                        .build()
                )
                .build()
        }
    val spriteSize = trickplaySpriteSize(width, height, preview.columns, preview.rows)
    Layout(
        modifier = modifier.requiredSize(width, height).clip(RoundedCornerShape(6.dp)),
        content = {
            AsyncImage(
                model = request,
                contentDescription = contentDescription,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier,
                onError = { result ->
                    Log.w(
                        "ZenStreamPlayback",
                        "trickplay sheet load failed url=${preview.url.substringBefore('?')} error=${result.result.throwable::class.simpleName}:${redactTrickplayError(result.result.throwable.message)}",
                    )
                    onError()
                },
            )
        },
    ) { measurables, _ ->
        val frameWidth = width.roundToPx()
        val frameHeight = height.roundToPx()
        val sheetWidth = spriteSize.first.roundToPx()
        val sheetHeight = spriteSize.second.roundToPx()
        val image = measurables.single().measure(Constraints.fixed(sheetWidth, sheetHeight))
        layout(frameWidth, frameHeight) {
            image.place(
                -width.roundToPx() * preview.cellX,
                -height.roundToPx() * preview.cellY,
            )
        }
    }
}

@Composable
private fun NextUpOverlay(
    episode: com.zenstream.zenstreammobile.model.MediaItem,
    session: AuthSession?,
    remainingSeconds: Double?,
    durationSeconds: Double,
    isPlaying: Boolean,
    currentPositionSeconds: () -> Double,
    canPlayNext: Boolean,
    onDismiss: () -> Unit,
    onPlayNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val artworkUrl =
        landscapeImageType(episode)
            ?.takeIf { session != null }
            ?.let { type ->
                imageUrl(requireNotNull(session).serverUrl, episode, type, 360, 202)
            }
    Surface(
        modifier = modifier.widthIn(max = 352.dp).fillMaxWidth().testTag("next-up"),
        shape = RoundedCornerShape(16.dp),
        color = Color.Black.copy(alpha = .90f),
        contentColor = Color.White,
    ) {
        Column {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResourceCompat(R.string.next_up),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    if (remainingSeconds != null && remainingSeconds > 0.0) {
                        Text(
                            stringResourceCompat(
                                R.string.next_up_in,
                                ceil(remainingSeconds).toInt(),
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = .75f),
                        )
                    }
                }
                Row(
                    modifier = Modifier.padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (artworkUrl != null) {
                        val request =
                            remember(artworkUrl, session?.token) {
                                ImageRequest.Builder(context)
                                    .data(artworkUrl)
                                    .httpHeaders(
                                        NetworkHeaders.Builder()
                                            .set(
                                                "Authorization",
                                                CatalogApi.authorizationHeader(
                                                    requireNotNull(session).token
                                                ),
                                            )
                                            .build()
                                    )
                                    .build()
                            }
                        BlurHashAsyncImage(
                            model = request,
                            imageKey = artworkUrl,
                            blurHash =
                                landscapeImageType(episode)?.let { imageBlurHash(episode, it) },
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier =
                                Modifier.size(width = 96.dp, height = 54.dp)
                                    .clip(RoundedCornerShape(10.dp)),
                        )
                    }
                    Column(modifier = Modifier.weight(1f, fill = false)) {
                        Text(
                            "S${episode.parentIndexNumber ?: 0}:E${episode.indexNumber ?: 0}",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = .62f),
                        )
                        Text(
                            episode.name,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 2,
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp),
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor = Color.White.copy(alpha = .12f),
                                contentColor = Color.White,
                            ),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    ) {
                        Text(
                            stringResourceCompat(R.string.keep_watching),
                            textAlign = TextAlign.Center,
                        )
                    }
                    Button(
                        onClick = onPlayNext,
                        enabled = canPlayNext,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp),
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor = Color.White,
                                contentColor = Color.Black,
                            ),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    ) {
                        Icon(
                            painterResource(LucideR.drawable.lucide_ic_play),
                            contentDescription = null,
                            modifier = Modifier.padding(end = 4.dp).size(16.dp),
                        )
                        Text(stringResourceCompat(R.string.play_next), textAlign = TextAlign.Center)
                    }
                }
            }
            if (remainingSeconds != null) {
                NextUpProgress(
                    remainingSeconds = remainingSeconds,
                    durationSeconds = durationSeconds,
                    isPlaying = isPlaying,
                    currentPositionSeconds = currentPositionSeconds,
                )
            }
        }
    }
}

@Composable
private fun NextUpProgress(
    remainingSeconds: Double,
    durationSeconds: Double,
    isPlaying: Boolean,
    currentPositionSeconds: () -> Double,
) {
    val color = MaterialTheme.colorScheme.primary
    var liveRemaining by remember { mutableDoubleStateOf(remainingSeconds) }
    val pausedRemaining = remainingSeconds.takeUnless { isPlaying }

    LaunchedEffect(durationSeconds, pausedRemaining, currentPositionSeconds) {
        liveRemaining = durationSeconds - currentPositionSeconds()
        if (pausedRemaining == null) {
            while (isActive) {
                withFrameNanos { liveRemaining = durationSeconds - currentPositionSeconds() }
            }
        }
    }

    Canvas(Modifier.fillMaxWidth().height(2.dp).background(Color.White.copy(alpha = .12f))) {
        val fraction = (liveRemaining / NEXT_UP_WINDOW_SECONDS).coerceIn(0.0, 1.0)
        val width = size.width * fraction.toFloat()
        drawRect(
            color = color,
            topLeft =
                Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - width else 0f, 0f),
            size = Size(width, size.height),
        )
    }
}

@Composable
private fun PlayerMenuButton(
    @androidx.annotation.DrawableRes icon: Int,
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(
            painterResource(icon),
            label,
            tint = if (enabled) Color.White else Color.White.copy(alpha = .3f),
        )
    }
}

@Composable
private fun PlaybackDiagnosticsPanel(
    state: com.zenstream.zenstreammobile.ui.PlaybackUiState,
    modifier: Modifier = Modifier,
) {
    val source = state.playback?.source
    val video = source?.mediaStreams?.firstOrNull { it.type.equals("Video", ignoreCase = true) }
    val audio =
        source?.mediaStreams?.firstOrNull { it.index == state.selectedAudio }
            ?: source?.mediaStreams?.firstOrNull { it.type.equals("Audio", ignoreCase = true) }
    val session = state.playback?.sessionId ?: "direct/no session"
    val sourceDetails =
        listOfNotNull(
                source?.container,
                source?.bitrate?.let { "${it / 1_000} kbps" },
            )
            .joinToString(" / ")
            .ifBlank { "-" }
    val videoDetails =
        listOfNotNull(
                video?.codec,
                video?.width?.let { width -> "${width}x${video.height ?: "?"}" },
            )
            .joinToString(" ")
            .ifBlank { "-" }
    val audioDetails =
        listOfNotNull(
                audio?.codec,
                audio?.channels?.let { "${it}ch" },
            )
            .joinToString(" / ")
            .ifBlank { "-" }

    Surface(
        modifier = modifier.widthIn(max = 464.dp),
        shape = RoundedCornerShape(12.dp),
        color = Color(0xE610151B),
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                stringResourceCompat(R.string.player_debug),
                style = MaterialTheme.typography.labelLarge,
            )
            DebugRow(R.string.player_debug_mode, state.playback?.mode ?: "negotiating")
            DebugRow(R.string.player_debug_session, session)
            DebugRow(R.string.player_debug_state, state.playback?.sessionState ?: "ready")
            DebugRow(R.string.player_debug_engine, state.engineType.name)
            DebugRow(R.string.player_debug_source, sourceDetails)
            DebugRow(R.string.player_debug_video, videoDetails)
            DebugRow(R.string.player_debug_audio, audioDetails)
            DebugRow(
                R.string.player_debug_position,
                "${formatTime(state.engine.positionSeconds)} / ${formatTime(state.engine.durationSeconds)}",
            )
            DebugRow(
                R.string.player_debug_buffered,
                "${formatTime(state.engine.bufferedSeconds)} ahead",
            )
            DebugRow(
                R.string.player_debug_native,
                listOf(
                        if (state.engine.isPlaying) "playing" else "paused",
                        if (state.engine.ready) "ready" else "loading",
                        if (state.engine.isBuffering) "buffering" else "steady",
                    )
                    .joinToString(" / "),
            )
            state.engine.media3?.let { native ->
                DebugRow(R.string.player_debug_video_decoder, native.videoDecoder ?: "—")
                DebugRow(R.string.player_debug_audio_decoder, native.audioDecoder ?: "—")
                DebugRow(
                    R.string.player_debug_first_frame,
                    stringResourceCompat(
                        if (native.firstFrameRendered) R.string.player_frame_rendered
                        else R.string.player_frame_pending
                    ),
                )
                native.recoveryStage?.let { DebugRow(R.string.player_debug_recovery, it) }
                if (state.engine.error != null) {
                    native.failureKind?.let {
                        DebugRow(R.string.player_debug_failure_kind, it.name)
                    }
                    native.httpStatusCode?.let {
                        DebugRow(R.string.player_debug_http_status, it.toString())
                    }
                }
            }
            state.engine.error?.let { DebugRow(R.string.player_debug_error, it) }
        }
    }
}

@Composable
private fun DebugRow(@androidx.annotation.StringRes label: Int, value: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            stringResourceCompat(label),
            color = Color.White.copy(alpha = .58f),
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.requiredWidth(72.dp),
        )
        Text(
            value,
            color = Color.White.copy(alpha = .9f),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
    }
}

private val playbackSpeedOptions = listOf(.5f, .75f, 1f, 1.25f, 1.5f, 2f)

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun PlayerBottomSheet(
    sheet: PlayerSheet?,
    selectedSubtitle: Int?,
    selectedAudio: Int?,
    selectedQuality: Int,
    audio: List<MediaStream>,
    subtitles: List<MediaStream>,
    qualities: List<Int>,
    speed: Float,
    onDismiss: () -> Unit,
    onSubtitle: (Int?) -> Unit,
    onAudio: (MediaStream) -> Unit,
    onQuality: (Int) -> Unit,
    onSpeed: (Float) -> Unit,
    decoderPreference: VideoDecoderPreference? = null,
    onVideoDecoder: (VideoDecoderPreference) -> Unit = {},
    initialVideoProfile: String? = null,
) {
    if (sheet == null) return

    val title =
        when (sheet) {
            PlayerSheet.Audio -> stringResourceCompat(R.string.audio_track)
            PlayerSheet.Subtitles -> stringResourceCompat(R.string.subtitle_track)
            PlayerSheet.Speed -> stringResourceCompat(R.string.player_speed)
            PlayerSheet.Quality -> stringResourceCompat(R.string.player_quality)
        }
    val icon =
        when (sheet) {
            PlayerSheet.Audio -> LucideR.drawable.lucide_ic_audio_lines
            PlayerSheet.Subtitles -> LucideR.drawable.lucide_ic_captions
            PlayerSheet.Speed -> LucideR.drawable.lucide_ic_gauge
            PlayerSheet.Quality -> LucideR.drawable.lucide_ic_settings
        }

    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState =
            rememberModalBottomSheetState(skipPartiallyExpanded = sheet == PlayerSheet.Subtitles),
        sheetMaxWidth = 520.dp,
        scrimColor = Color.Black.copy(alpha = .72f),
    ) {
        Column(
            modifier =
                Modifier.fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SheetHeading(title, icon)
            when (sheet) {
                PlayerSheet.Audio ->
                    audio.forEach { stream ->
                        SheetOption(
                            label = streamTitle(stream, R.string.player_audio_track_format),
                            selected = selectedAudio == stream.index,
                            onClick = { onAudio(stream) },
                        )
                    }

                PlayerSheet.Subtitles -> {
                    SheetOption(
                        label = stringResourceCompat(R.string.subtitles_off),
                        selected = selectedSubtitle == null,
                        onClick = { onSubtitle(null) },
                    )
                    subtitles.forEach { stream ->
                        SheetOption(
                            label =
                                streamTitle(
                                    stream,
                                    R.string.player_subtitle_track_format,
                                ),
                            selected = selectedSubtitle == stream.index,
                            onClick = { onSubtitle(stream.index) },
                        )
                    }
                }

                PlayerSheet.Speed ->
                    playbackSpeedOptions.forEach { value ->
                        SheetOption(
                            label = playbackSpeedLabel(value),
                            selected = speed == value,
                            onClick = { onSpeed(value) },
                        )
                    }

                PlayerSheet.Quality -> {
                    qualities.forEach { value ->
                        SheetOption(
                            label =
                                when {
                                    value == 0 && initialVideoProfile == VIDEO_AUTO_480P ->
                                        stringResourceCompat(R.string.network_aware_video_auto_480p)
                                    value == 0 && initialVideoProfile == VIDEO_AUTO_720P ->
                                        stringResourceCompat(R.string.network_aware_video_auto_720p)
                                    else -> playbackQualityLabel(value)
                                },
                            selected = selectedQuality == value,
                            onClick = { onQuality(value) },
                        )
                    }
                    if (decoderPreference != null) {
                        Text(
                            stringResourceCompat(R.string.player_video_decoder),
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        VideoDecoderPreference.entries.forEach { preference ->
                            SheetOption(
                                label = videoDecoderLabel(preference),
                                selected = decoderPreference == preference,
                                onClick = { onVideoDecoder(preference) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun streamTitle(stream: MediaStream, fallback: Int): String =
    stream.displayTitle?.takeIf { it.isNotBlank() }
        ?: stream.language?.takeIf { it.isNotBlank() }
        ?: stringResourceCompat(fallback, stream.index)

@Composable
private fun playbackSpeedLabel(value: Float): String =
    stringResourceCompat(R.string.player_speed_value, formatPlaybackSpeedValue(value))

@Composable
private fun playbackQualityLabel(value: Int): String =
    if (value == 0) {
        stringResourceCompat(R.string.player_quality_auto)
    } else {
        stringResourceCompat(R.string.player_quality_bitrate, value / 1_000_000)
    }

internal fun formatPlaybackSpeedValue(value: Float): String =
    if (value % 1f == 0f) value.toInt().toString() else value.toString()

private fun playbackTitle(
    state: com.zenstream.zenstreammobile.ui.PlaybackUiState,
    initialItemName: String,
): String {
    val item = state.playback?.item ?: return state.itemName.ifBlank { initialItemName }
    return if (item.parentIndexNumber != null && item.indexNumber != null) {
        "S${item.parentIndexNumber}:E${item.indexNumber} - ${item.name}"
    } else {
        item.name
    }
}

private fun formatTime(seconds: Double): String {
    val total = seconds.toInt().coerceAtLeast(0)
    return "%d:%02d".format(total / 60, total % 60)
}

internal fun shouldAutoHidePlaybackControls(
    visible: Boolean,
    locked: Boolean,
    menuOpen: Boolean,
    isPlaying: Boolean,
): Boolean = visible && !locked && !menuOpen && isPlaying

internal fun shouldShowAudioSelector(trackCount: Int): Boolean = trackCount > 1

internal fun shouldShowSubtitleSelector(trackCount: Int): Boolean = trackCount > 0

internal fun shouldShowNextUp(
    isEpisode: Boolean,
    neighborsLoaded: Boolean,
    hasNextEpisode: Boolean,
    positionSeconds: Double,
    durationSeconds: Double,
): Boolean =
    isEpisode &&
        neighborsLoaded &&
        hasNextEpisode &&
        durationSeconds > 0.0 &&
        durationSeconds - positionSeconds in 0.0..NEXT_UP_WINDOW_SECONDS

@Composable
private fun stringResourceCompat(id: Int, vararg formatArgs: Any): String =
    androidx.compose.ui.res.stringResource(id, *formatArgs)

@Composable
private fun videoDecoderLabel(preference: VideoDecoderPreference): String =
    stringResourceCompat(
        when (preference) {
            VideoDecoderPreference.AUTO -> R.string.player_decoder_auto
            VideoDecoderPreference.HARDWARE -> R.string.player_decoder_hardware
            VideoDecoderPreference.ANDROID_SOFTWARE -> R.string.player_decoder_android_software
            VideoDecoderPreference.APP_SOFTWARE -> R.string.player_decoder_app_software
        }
    )
