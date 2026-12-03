package com.zenstream.zenstreammobile.ui.screens

import androidx.compose.ui.unit.dp
import com.zenstream.zenstreammobile.ui.PlaybackUiError
import com.zenstream.zenstreammobile.ui.PlaybackUiState
import com.zenstream.zenstreammobile.ui.player.EngineState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackScreenTest {
    @Test
    fun timelineSitsAboveTransportControlsWithAVisibleGap() {
        assertEquals(16, PLAYBACK_TIMELINE_CONTROLS_GAP_DP)
    }

    @Test
    fun trickplaySpriteSizeCoversTheWholeSheetWithoutChangingTheFrameSize() {
        val (width, height) = trickplaySpriteSize(240.dp, 135.dp, columns = 10, rows = 10)

        assertEquals(2400.dp, width)
        assertEquals(1350.dp, height)
    }

    @Test
    fun nextUpIsShownOnlyForResolvedEpisodeNeighborsInTheFinalTenSeconds() {
        assertEquals(true, shouldShowNextUp(true, true, true, 90.0, 100.0))
        assertEquals(true, shouldShowNextUp(true, true, true, 99.0, 100.0))
        assertEquals(false, shouldShowNextUp(true, false, true, 99.0, 100.0))
        assertEquals(false, shouldShowNextUp(true, true, false, 99.0, 100.0))
        assertEquals(false, shouldShowNextUp(true, true, true, 89.9, 100.0))
        assertEquals(false, shouldShowNextUp(false, true, true, 99.0, 100.0))
    }

    @Test
    fun loadingIndicatorCoversNormalLoadingBufferingAndSyncplayReadiness() {
        assertEquals(true, shouldShowPlayerLoading(null, true, true, false, true, false))
        assertEquals(true, shouldShowPlayerLoading(null, false, false, false, true, false))
        assertEquals(true, shouldShowPlayerLoading(null, false, true, true, true, false))
        assertEquals(true, shouldShowPlayerLoading(null, false, true, false, true, true))
        assertEquals(false, shouldShowPlayerLoading(null, false, true, false, true, false))
        assertEquals(
            false,
            shouldShowPlayerLoading(
                PlaybackUiError.Literal("Playback failed"),
                true,
                false,
                true,
                true,
                true,
            ),
        )
    }

    @Test
    fun syncplayPresenceLoadingStopsForPlaybackErrors() {
        assertTrue(syncplayPresenceLoading(PlaybackUiState(loading = true)))
        assertTrue(
            syncplayPresenceLoading(
                PlaybackUiState(loading = false, engine = EngineState(ready = false))
            )
        )
        assertFalse(
            syncplayPresenceLoading(
                PlaybackUiState(loading = true, error = PlaybackUiError.Literal("Playback failed"))
            )
        )
    }

    @Test
    fun offlinePolicyErrorSuppressesLoadingAndSyncplayReadiness() {
        val error = PlaybackUiError.OfflineModeStreamStopped
        assertFalse(shouldShowPlayerLoading(error, true, false, true, true, true))
        assertFalse(syncplayPresenceLoading(PlaybackUiState(loading = true, error = error)))
    }
}
