package com.zenstream.zenstreammobile.ui.navigation

import com.zenstream.zenstreammobile.model.SyncplayUiState
import com.zenstream.zenstreammobile.model.mediaItemId
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class SyncplayPlaybackRequest(
    val groupId: String,
    val mediaGeneration: Int,
    val itemId: String,
    val participantId: String,
)

internal fun SyncplayUiState.playbackRequest(): SyncplayPlaybackRequest? {
    val group = active ?: return null
    val itemId = group.mediaItemId() ?: return null
    val member = currentMember() ?: return null
    // New media waits in a paused state until opted-in participants join the readiness barrier.
    if (!member.watchingTogether) return null
    return SyncplayPlaybackRequest(group.id, group.mediaGeneration, itemId, member.participantId)
}

internal class SyncplayPlaybackFollower {
    private var launchedRequest: SyncplayPlaybackRequest? = null

    fun markLaunched(request: SyncplayPlaybackRequest) {
        launchedRequest = request
    }

    suspend fun follow(
        request: SyncplayPlaybackRequest?,
        currentRequest: () -> SyncplayPlaybackRequest?,
        pauseAudio: suspend () -> Boolean,
        openPlayer: (String) -> Boolean,
        onHandoffFailed: suspend () -> Unit,
    ) {
        if (request == null) {
            launchedRequest = null
            return
        }
        if (request == launchedRequest) return
        val audioPaused = pauseAudio()
        currentCoroutineContext().ensureActive()
        // The room may change before the lifecycle-aware UI collector sees the update.
        if (request != currentRequest() || request == launchedRequest) return
        if (!audioPaused) {
            onHandoffFailed()
        } else if (openPlayer(request.itemId)) {
            markLaunched(request)
        }
    }
}
