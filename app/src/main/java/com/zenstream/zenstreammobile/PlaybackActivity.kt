package com.zenstream.zenstreammobile

import android.app.Activity
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.composables.icons.lucide.R as LucideR
import com.zenstream.zenstreammobile.data.CatalogApi
import com.zenstream.zenstreammobile.data.CatalogRepository
import com.zenstream.zenstreammobile.data.DEFAULT_SESSION_DATA_STORE_NAME
import com.zenstream.zenstreammobile.data.INSTRUMENTATION_SESSION_DATA_STORE_NAME
import com.zenstream.zenstreammobile.data.SessionStore
import com.zenstream.zenstreammobile.model.PlaybackTrackSelection
import com.zenstream.zenstreammobile.offline.OfflineNetworkPolicy
import com.zenstream.zenstreammobile.offline.OfflineRuntime
import com.zenstream.zenstreammobile.ui.locale.ZenStreamLocale
import com.zenstream.zenstreammobile.ui.screens.PlaybackScreen
import com.zenstream.zenstreammobile.ui.theme.ZenStreamTheme
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

object PlaybackActivityContract {
    const val EXTRA_ITEM_ID = "com.zenstream.zenstreammobile.extra.PLAYBACK_ITEM_ID"
    const val EXTRA_ITEM_NAME = "com.zenstream.zenstreammobile.extra.PLAYBACK_ITEM_NAME"
    const val EXTRA_AUDIO_STREAM_ID = "com.zenstream.zenstreammobile.extra.AUDIO_STREAM_ID"
    const val EXTRA_SUBTITLE_STREAM_INDEX =
        "com.zenstream.zenstreammobile.extra.SUBTITLE_STREAM_INDEX"
    const val EXTRA_HAS_SUBTITLE_SELECTION =
        "com.zenstream.zenstreammobile.extra.HAS_SUBTITLE_SELECTION"
    const val EXTRA_OFFLINE_PROFILE = "com.zenstream.zenstreammobile.extra.OFFLINE_PROFILE"
    const val EXTRA_REOPEN_FROM_DOWNLOADS =
        "com.zenstream.zenstreammobile.extra.REOPEN_FROM_DOWNLOADS"
    internal const val EXTRA_SESSION_DATA_STORE =
        "com.zenstream.zenstreammobile.extra.SESSION_DATA_STORE"
}

data class PlaybackLaunchArgs(
    val itemId: String,
    val itemName: String,
    val audioStreamId: Int? = null,
    val subtitleStreamIndex: Int? = null,
    val hasSubtitleSelection: Boolean = false,
    val offlineProfileId: String? = null,
)

internal fun parsePlaybackLaunchArgs(
    itemId: String?,
    itemName: String?,
    audioStreamId: Int? = null,
    subtitleStreamIndex: Int? = null,
    hasSubtitleSelection: Boolean = false,
    offlineProfileId: String? = null,
): PlaybackLaunchArgs? =
    itemId
        ?.takeIf { it.isNotBlank() }
        ?.let {
            PlaybackLaunchArgs(
                it,
                itemName.orEmpty(),
                audioStreamId,
                subtitleStreamIndex,
                hasSubtitleSelection,
                offlineProfileId,
            )
        }

internal class PlaybackActivityLaunchGate {
    private enum class State {
        IDLE,
        LAUNCHING,
        ACTIVE,
    }

    private var state = State.IDLE

    @Synchronized
    fun beginLaunch(): Boolean =
        if (state == State.IDLE) {
            state = State.LAUNCHING
            true
        } else {
            false
        }

    @Synchronized
    fun claimActivity(): Boolean =
        when (state) {
            State.IDLE,
            State.LAUNCHING -> {
                state = State.ACTIVE
                true
            }

            State.ACTIVE -> false
        }

    @Synchronized
    fun cancelLaunch() {
        if (state == State.LAUNCHING) state = State.IDLE
    }

    @Synchronized
    fun releaseActivity() {
        if (state == State.ACTIVE) state = State.IDLE
    }
}

private val playbackActivityLaunchGate = PlaybackActivityLaunchGate()

internal fun shouldPausePlaybackForBackground(
    isChangingConfigurations: Boolean,
    isInPictureInPictureMode: Boolean,
    enteringPictureInPicture: Boolean,
): Boolean = !isChangingConfigurations && (isInPictureInPictureMode || !enteringPictureInPicture)

internal fun shouldFinishPlaybackAfterPictureInPictureDismissal(
    hasEnteredPictureInPicture: Boolean,
    activityStopped: Boolean,
    isInPictureInPictureMode: Boolean,
    isChangingConfigurations: Boolean,
): Boolean =
    hasEnteredPictureInPicture &&
        activityStopped &&
        !isInPictureInPictureMode &&
        !isChangingConfigurations

internal fun shouldAutomaticallyEnterPictureInPicture(
    enabled: Boolean,
    isPlaying: Boolean,
): Boolean = enabled && isPlaying

fun playbackIntent(
    context: Context,
    itemId: String,
    itemName: String,
    tracks: PlaybackTrackSelection? = null,
    offlineProfileId: String? = null,
    reopenFromDownloads: Boolean = false,
): Intent =
    Intent(context, PlaybackActivity::class.java).apply {
        putExtra(PlaybackActivityContract.EXTRA_ITEM_ID, itemId)
        putExtra(PlaybackActivityContract.EXTRA_ITEM_NAME, itemName)
        putExtra(PlaybackActivityContract.EXTRA_OFFLINE_PROFILE, offlineProfileId)
        putExtra(PlaybackActivityContract.EXTRA_REOPEN_FROM_DOWNLOADS, reopenFromDownloads)
        tracks?.let { selection ->
            selection.audioStreamId?.let {
                putExtra(PlaybackActivityContract.EXTRA_AUDIO_STREAM_ID, it)
            }
            selection.subtitleStreamIndex?.let {
                putExtra(PlaybackActivityContract.EXTRA_SUBTITLE_STREAM_INDEX, it)
            }
            putExtra(
                PlaybackActivityContract.EXTRA_HAS_SUBTITLE_SELECTION,
                selection.hasSubtitleSelection,
            )
        }
    }

fun launchPlayback(
    context: Context,
    itemId: String,
    itemName: String,
    tracks: PlaybackTrackSelection? = null,
    offlineProfileId: String? = null,
    reopenFromDownloads: Boolean = false,
): Boolean {
    if (!playbackActivityLaunchGate.beginLaunch()) return false
    val host = context.findActivity() as? MainActivity
    if (host != null) {
        val args =
            parsePlaybackLaunchArgs(
                itemId,
                itemName,
                tracks?.audioStreamId,
                tracks?.subtitleStreamIndex,
                tracks?.hasSubtitleSelection ?: false,
                offlineProfileId,
            )
        if (args == null) {
            playbackActivityLaunchGate.cancelLaunch()
            return false
        }
        host.openVideo(args, reopenFromDownloads) { playbackActivityLaunchGate.cancelLaunch() }
        return true
    }
    val intent =
        playbackIntent(
            context,
            itemId,
            itemName,
            tracks,
            offlineProfileId,
            reopenFromDownloads,
        )
    val activity = context.findActivity()
    try {
        if (activity != null) {
            activity.startActivity(intent)
        } else {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    } catch (error: RuntimeException) {
        playbackActivityLaunchGate.cancelLaunch()
        throw error
    }
    return true
}

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

class PlaybackActivity : ComponentActivity() {
    private var minimizing = false
    private var videoSession: VideoPlaybackSession? = null
    private var immersiveModeApplied = false
    private var enteringPictureInPicture = false
    private var hasEnteredPictureInPicture = false
    private var playbackActivityStopped = false
    private var ownsPlaybackLaunch = false
    private val pipInstanceId = UUID.randomUUID().toString()
    private var pipPlaybackIsPlaying = false
    private var automaticPictureInPictureEligible = false
    private var isInPictureInPicture by mutableStateOf(false)

    private val repository by lazy {
        val dataStoreName =
            if (
                BuildConfig.DEBUG &&
                    intent.getStringExtra(PlaybackActivityContract.EXTRA_SESSION_DATA_STORE) ==
                        INSTRUMENTATION_SESSION_DATA_STORE_NAME
            ) {
                INSTRUMENTATION_SESSION_DATA_STORE_NAME
            } else {
                DEFAULT_SESSION_DATA_STORE_NAME
            }
        CatalogRepository(
            CatalogApi(),
            SessionStore(applicationContext, dataStoreName = dataStoreName),
            offline = OfflineRuntime.get(applicationContext),
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!playbackActivityLaunchGate.claimActivity()) {
            finish()
            return
        }
        ownsPlaybackLaunch = true
        enableEdgeToEdge()
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        applyImmersiveMode()

        val args =
            parsePlaybackLaunchArgs(
                intent.getStringExtra(PlaybackActivityContract.EXTRA_ITEM_ID),
                intent.getStringExtra(PlaybackActivityContract.EXTRA_ITEM_NAME),
                intent
                    .takeIf { it.hasExtra(PlaybackActivityContract.EXTRA_AUDIO_STREAM_ID) }
                    ?.getIntExtra(PlaybackActivityContract.EXTRA_AUDIO_STREAM_ID, -1)
                    ?.takeIf { it >= 0 },
                intent
                    .takeIf { it.hasExtra(PlaybackActivityContract.EXTRA_SUBTITLE_STREAM_INDEX) }
                    ?.getIntExtra(PlaybackActivityContract.EXTRA_SUBTITLE_STREAM_INDEX, -1)
                    ?.takeIf { it >= 0 },
                intent.getBooleanExtra(
                    PlaybackActivityContract.EXTRA_HAS_SUBTITLE_SELECTION,
                    false,
                ),
                intent.getStringExtra(PlaybackActivityContract.EXTRA_OFFLINE_PROFILE),
            )
                ?: run {
                    finish()
                    return
                }

        lifecycleScope.launch {
            val session = repository.session.first()
            val runtime = repository.offline
            val connection = runtime?.connection?.state?.first { it.initialized }
            val profile =
                if (OfflineRuntime.ENABLED && runtime != null) {
                    (args.offlineProfileId ?: connection?.profile)
                        ?.let { runtime.database.offline().profile(it) }
                        ?.takeIf { !it.locked && it.id == connection?.profile }
                        ?.takeIf {
                            session == null ||
                                it.account == session.userId && it.serverUrl == session.serverUrl
                        }
                } else null
            if (
                (session == null && profile == null) ||
                    (args.offlineProfileId != null && profile == null) ||
                    isFinishing
            ) {
                finish()
                return@launch
            }
            val locale = repository.locale.first()
            if (isFinishing) return@launch
            videoSession =
                VideoPlaybackSessions.open(
                    args,
                    session,
                    profile,
                    reopenFromDownloads =
                        intent.getBooleanExtra(
                            PlaybackActivityContract.EXTRA_REOPEN_FROM_DOWNLOADS,
                            false,
                        ),
                )
            setContent {
                ZenStreamTheme {
                    ZenStreamLocale(locale) {
                        if (videoSession !== VideoPlaybackSessions.active) {
                            androidx.compose.runtime.LaunchedEffect(Unit) { finish() }
                            return@ZenStreamLocale
                        }
                        PlaybackScreen(
                            repository = repository,
                            session = session,
                            syncplay =
                                session
                                    ?.takeIf { OfflineNetworkPolicy.allowed }
                                    ?.let(repository::syncplayManager),
                            offlineProfileId = profile?.id,
                            offlineOnly = args.offlineProfileId != null,
                            itemId = args.itemId,
                            initialItemName = args.itemName,
                            initialAudioStreamId = args.audioStreamId,
                            initialSubtitleStreamIndex = args.subtitleStreamIndex,
                            hasInitialSubtitleSelection = args.hasSubtitleSelection,
                            enterPictureInPicture = ::enterPictureInPicture,
                            pipInstanceId = pipInstanceId,
                            onPictureInPicturePlaybackChanged = ::updatePictureInPictureState,
                            isInPictureInPictureMode = isInPictureInPicture,
                            shouldPauseForBackground = ::shouldPauseForBackground,
                            onMinimize = ::minimizePlayback,
                            playbackOwner = videoSession,
                            onBack = ::finish,
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        enteringPictureInPicture = false
        isInPictureInPicture = isInPictureInPictureMode
        hasEnteredPictureInPicture = isInPictureInPictureMode
        applyImmersiveMode()
    }

    override fun onStart() {
        playbackActivityStopped = false
        super.onStart()
    }

    override fun onStop() {
        playbackActivityStopped = true
        super.onStop()
        finishIfPictureInPictureWasDismissed()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (
            Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
                isInPictureInPictureMode ||
                !automaticPictureInPictureEligible
        ) {
            return
        }
        isInPictureInPicture = true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) enterPictureInPicture()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !isInPictureInPictureMode) applyImmersiveMode()
        else immersiveModeApplied = false
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: android.content.res.Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        enteringPictureInPicture = false
        this.isInPictureInPicture = isInPictureInPictureMode
        if (isInPictureInPictureMode) hasEnteredPictureInPicture = true
        immersiveModeApplied = false
        finishIfPictureInPictureWasDismissed()
        if (!isInPictureInPictureMode && hasWindowFocus()) applyImmersiveMode()
    }

    override fun onPause() {
        if (isFinishing) restoreSystemBars() else immersiveModeApplied = false
        super.onPause()
    }

    override fun onDestroy() {
        if (ownsPlaybackLaunch) playbackActivityLaunchGate.releaseActivity()
        super.onDestroy()
        val current = videoSession
        if (current != null && VideoPlaybackSessions.active === current) {
            if (minimizing) current.presentation = VideoPresentation.MINI
            else if (!isChangingConfigurations) VideoPlaybackSessions.close()
        }
    }

    private fun minimizePlayback() {
        minimizing = true
        videoSession?.presentation = VideoPresentation.TO_MINI
        restoreSystemBars()
        finish()
    }

    private fun enterPictureInPicture(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || isInPictureInPictureMode) return false
        enteringPictureInPicture = true
        isInPictureInPicture = true
        hasEnteredPictureInPicture = true
        return enterPictureInPictureMode(pictureInPictureParams().build()).also { entered ->
            if (!entered) {
                enteringPictureInPicture = false
                isInPictureInPicture = isInPictureInPictureMode
                hasEnteredPictureInPicture = isInPictureInPictureMode
            }
        }
    }

    private fun finishIfPictureInPictureWasDismissed() {
        if (
            shouldFinishPlaybackAfterPictureInPictureDismissal(
                hasEnteredPictureInPicture = hasEnteredPictureInPicture,
                activityStopped = playbackActivityStopped,
                isInPictureInPictureMode = isInPictureInPictureMode,
                isChangingConfigurations = isChangingConfigurations,
            ) && !isFinishing
        ) {
            finish()
        }
    }

    private fun updatePictureInPictureState(
        isPlaying: Boolean,
        automaticEntryEnabled: Boolean,
    ) {
        pipPlaybackIsPlaying = isPlaying
        automaticPictureInPictureEligible =
            shouldAutomaticallyEnterPictureInPicture(automaticEntryEnabled, isPlaying)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        setPictureInPictureParams(pictureInPictureParams().build())
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun pictureInPictureParams(): PictureInPictureParams.Builder {
        val builder = PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9))
        val sourceRect = Rect()
        if (window.decorView.getGlobalVisibleRect(sourceRect)) {
            builder.setSourceRectHint(sourceRect)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(automaticPictureInPictureEligible)
        }
        return builder.setActions(
            listOf(
                pipAction(
                    PlaybackPipActionReceiver.ACTION_PREVIOUS,
                    LucideR.drawable.lucide_ic_skip_back,
                    getString(R.string.player_previous),
                ),
                pipAction(
                    PlaybackPipActionReceiver.ACTION_TOGGLE,
                    if (pipPlaybackIsPlaying) LucideR.drawable.lucide_ic_pause
                    else LucideR.drawable.lucide_ic_play,
                    if (pipPlaybackIsPlaying) getString(R.string.pause)
                    else getString(R.string.play),
                ),
                pipAction(
                    PlaybackPipActionReceiver.ACTION_NEXT,
                    LucideR.drawable.lucide_ic_skip_forward,
                    getString(R.string.player_next),
                ),
                pipAction(
                    PlaybackPipActionReceiver.ACTION_CLOSE,
                    LucideR.drawable.lucide_ic_x,
                    getString(R.string.player_close),
                ),
            )
        )
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun pipAction(action: String, iconResource: Int, label: String): RemoteAction {
        val intent =
            Intent(this, PlaybackPipActionReceiver::class.java).apply {
                this.action = action
                putExtra(PlaybackPipActionReceiver.EXTRA_INSTANCE_ID, pipInstanceId)
            }
        val pendingIntent =
            android.app.PendingIntent.getBroadcast(
                this,
                action.hashCode(),
                intent,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                    android.app.PendingIntent.FLAG_IMMUTABLE,
            )
        return RemoteAction(
            Icon.createWithResource(this, iconResource),
            label,
            label,
            pendingIntent,
        )
    }

    private fun shouldPauseForBackground(): Boolean =
        shouldPausePlaybackForBackground(
            isChangingConfigurations = isChangingConfigurations,
            isInPictureInPictureMode = isInPictureInPictureMode,
            enteringPictureInPicture = enteringPictureInPicture,
        )

    private fun applyImmersiveMode() {
        if (isInPictureInPictureMode || immersiveModeApplied) return
        immersiveModeApplied = true
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun restoreSystemBars() {
        immersiveModeApplied = false
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
            show(WindowInsetsCompat.Type.systemBars())
        }
    }
}
