package com.zenstream.zenstreammobile.ui.screens

import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.model.SyncplayGroup
import com.zenstream.zenstreammobile.model.SyncplayMember
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SyncplayStatusBannerTest {
    private val viewer =
        SyncplayMember("sam", "sam-device", "Sam", true, true, false, 1, "viewer", false)
    private val room =
        SyncplayGroup(
            id = "room",
            name = "Room",
            hostUserId = "host",
            hostName = "Host",
            allowViewerControls = false,
            itemId = "movie",
            position = 10.0,
            playing = false,
            resumeWhenReady = false,
            revision = 1,
            timelineRevision = 1,
            mediaGeneration = 1,
            anchorPosition = 10.0,
            anchorServerTime = 0.0,
            effectiveAt = 0.0,
            playbackState = "paused",
            pauseReason = "command",
            hostDisconnectedAt = null,
            updatedAt = 0.0,
            members = listOf(viewer),
        )

    @Test
    fun showsRoomPauseUntilPlaybackResumes() {
        val paused = message(room)
        assertEquals(R.string.syncplay_status_paused, paused?.title)
        assertEquals(R.string.syncplay_status_host_resumes, paused?.detail)
        assertNull(
            message(room.copy(playing = true, playbackState = "playing", pauseReason = null))
        )
    }

    @Test
    fun showsPauseAfterASeekSettlesWithoutAutomaticResume() {
        assertEquals(
            R.string.syncplay_status_paused,
            message(room.copy(pauseReason = "seek"))?.title,
        )
    }

    @Test
    fun distinguishesDisconnectedViewerFromBackgroundPresence() {
        val away = viewer.copy(viewing = false, loading = true)
        val waiting = room.copy(pauseReason = "background", members = listOf(away))
        assertEquals(R.string.syncplay_status_viewer_away, message(waiting)?.title)
        val dropped = message(waiting.copy(members = listOf(away.copy(disconnected = true))))
        assertEquals(R.string.syncplay_status_viewer_disconnected, dropped?.title)
        assertEquals("Sam", dropped?.argument)
    }

    @Test
    fun reportsServerLossOverPlayingRoomAndClearsAfterRecovery() {
        val playing = room.copy(playing = true, playbackState = "playing", pauseReason = null)
        assertEquals(R.string.syncplay_status_reconnecting, message(playing, true)?.title)
        assertEquals(R.string.syncplay_status_unreachable, message(playing, true, true)?.title)
        assertNull(message(playing))
    }

    private fun message(
        group: SyncplayGroup,
        interrupted: Boolean = false,
        unreachable: Boolean = false,
    ) = syncplayBannerMessage(group, interrupted, unreachable, false, false, false)
}
