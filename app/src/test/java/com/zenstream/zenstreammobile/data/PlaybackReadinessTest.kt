package com.zenstream.zenstreammobile.data

import com.zenstream.zenstreammobile.model.PlaybackSessionStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackReadinessTest {
    @Test
    fun completedWorkerWithPublishedPlaylistIsPlayableWithoutLiveProcess() {
        val status =
            PlaybackSessionStatus(
                sessionId = "short-stream",
                sessionState = "completed",
                playlistReady = true,
                processAlive = false,
            )
        assertTrue(status.hasPlayablePlaylist())
        assertFalse(status.copy(playlistReady = false).hasPlayablePlaylist())
    }

    @Test
    fun readyStillRequiresPublishedPlaylist() {
        val status = PlaybackSessionStatus(sessionId = "s", sessionState = "ready")
        assertFalse(status.hasPlayablePlaylist())
        assertTrue(status.copy(playlistReady = true).hasPlayablePlaylist())
    }

    @Test
    fun otherStatesCannotBecomePlayableEvenIfAPlaylistRemains() {
        for (state in listOf("starting", "failed", "stopping", "expired", "unknown")) {
            val status = PlaybackSessionStatus("s", state, playlistReady = true)
            assertFalse(
                "Unexpectedly accepted ${status.sessionState}",
                status.hasPlayablePlaylist(),
            )
        }
    }
}
