package com.zenstream.zenstreammobile.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.zenstream.zenstreammobile.model.SyncplayUiState

@Composable
internal fun SyncplayPlaybackNavigationEffect(
    follower: SyncplayPlaybackFollower,
    state: SyncplayUiState,
    currentState: () -> SyncplayUiState,
    pauseAudio: suspend () -> Boolean,
    openPlayer: (String) -> Boolean,
    onHandoffFailed: suspend () -> Unit,
) {
    val request = state.playbackRequest()
    // Membership and timeline revisions can change while another participant gets ready.
    // They must not restart an in-flight handoff for the same media and participant.
    LaunchedEffect(follower, request) {
        follower.follow(
            request = request,
            currentRequest = { currentState().playbackRequest() },
            pauseAudio = pauseAudio,
            openPlayer = openPlayer,
            onHandoffFailed = onHandoffFailed,
        )
    }
}
