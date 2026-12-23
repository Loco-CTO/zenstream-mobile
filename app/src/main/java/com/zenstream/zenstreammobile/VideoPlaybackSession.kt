package com.zenstream.zenstreammobile

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.offline.OfflineProfile
import com.zenstream.zenstreammobile.ui.PlaybackViewModel

internal enum class VideoPresentation {
    FULL,
    TO_MINI,
    MINI,
    TO_FULL,
}

internal fun canReuseVideoPlaybackSession(
    existingArgs: PlaybackLaunchArgs,
    requestedArgs: PlaybackLaunchArgs,
    currentItemId: String,
    reopenFromDownloads: Boolean,
): Boolean =
    existingArgs == requestedArgs && (!reopenFromDownloads || currentItemId == requestedArgs.itemId)

internal class VideoPlaybackSession(
    val args: PlaybackLaunchArgs,
    val session: AuthSession?,
    val profile: OfflineProfile? = null,
) : ViewModelStoreOwner {
    val miniPipId = java.util.UUID.randomUUID().toString()
    override val viewModelStore = ViewModelStore()
    var playbackModel: PlaybackViewModel? = null
    var hostedInMain by mutableStateOf(false)
    var presentation by mutableStateOf(VideoPresentation.FULL)
    val handingOff: Boolean
        get() =
            presentation == VideoPresentation.TO_MINI || presentation == VideoPresentation.TO_FULL

    fun canReuse(args: PlaybackLaunchArgs, reopenFromDownloads: Boolean): Boolean =
        canReuseVideoPlaybackSession(
            existingArgs = this.args,
            requestedArgs = args,
            currentItemId = playbackModel?.uiState?.value?.itemId ?: this.args.itemId,
            reopenFromDownloads = reopenFromDownloads,
        )

    fun matches(session: AuthSession) =
        (profile?.serverUrl ?: this.session?.serverUrl) == session.serverUrl &&
            (profile?.account ?: this.session?.userId) == session.userId
}

internal object VideoPlaybackSessions {
    var active by mutableStateOf<VideoPlaybackSession?>(null)
        private set

    fun open(
        args: PlaybackLaunchArgs,
        session: AuthSession?,
        profile: OfflineProfile? = null,
        reopenFromDownloads: Boolean = false,
    ): VideoPlaybackSession {
        require(session != null || profile != null)
        val existing = active
        if (
            existing != null &&
                (session?.let(existing::matches) ?: (existing.profile?.id == profile?.id)) &&
                existing.canReuse(args, reopenFromDownloads)
        ) {
            if (reopenFromDownloads) existing.playbackModel?.playDownloadedInstead()
            existing.presentation = VideoPresentation.FULL
            return existing
        }
        close()
        return VideoPlaybackSession(args, session, profile).also { active = it }
    }

    fun close() = close(active)

    fun close(previous: VideoPlaybackSession?) {
        if (previous == null || previous !== active) return
        active = null
        previous.playbackModel?.requestClose()
        previous.viewModelStore.clear()
        previous.playbackModel = null
    }
}
