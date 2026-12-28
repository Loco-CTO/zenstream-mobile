package com.zenstream.zenstreammobile.ui

import com.zenstream.zenstreammobile.model.DetailData
import com.zenstream.zenstreammobile.model.MediaItem
import com.zenstream.zenstreammobile.model.MediaSource
import com.zenstream.zenstreammobile.model.MediaStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class DetailViewModelTest {
    @Test
    fun pendingTracksRecoverWhenTheStoredSourceBecomesAvailable() = runTest {
        val source = MediaSource("source", mediaStreams = listOf(MediaStream(7, "Subtitle")))
        val pending =
            DetailData(
                item = MediaItem("e", "Episode", type = "Episode"),
                playbackSourcePending = true,
            )
        var requests = 0
        val result = awaitStoredDetailSource {
            requests++
            if (requests == 2) pending.copy(playbackSource = source, playbackSourcePending = false)
            else pending
        }
        assertEquals(source, result)
        assertEquals(2, requests)
    }

    @Test
    fun pendingTrackPollingStopsAfterTheBoundedAttempts() = runTest {
        var requests = 0
        val pending =
            DetailData(item = MediaItem("m", "Movie", type = "Movie"), playbackSourcePending = true)
        val result = awaitStoredDetailSource {
            requests++
            pending
        }
        assertEquals(null, result)
        assertEquals(3, requests)
    }

    @Test
    fun firstDetailStateIncludesStoredTracksAndSelection() {
        val source =
            MediaSource(
                "source",
                mediaStreams = listOf(MediaStream(4, "Audio"), MediaStream(7, "Subtitle")),
            )
        val data =
            DetailData(item = MediaItem("e", "Episode", type = "Episode"), playbackSource = source)
        val state = loadedDetailState(data, null)
        val pending = data.copy(playbackSource = null, playbackSourcePending = true)
        assertEquals(false, loadedDetailState(pending, null).trackError)
        assertEquals(
            false,
            loadedDetailState(pending.copy(playbackSourcePending = false), null).trackError,
        )
        assertEquals(false, state.loading)
        assertEquals(source, state.trackSource)
        assertEquals(7, state.trackSelection?.subtitleStreamIndex)
        assertEquals(null, loadedDetailState(data.copy(playbackSource = null), null).trackSelection)
    }

    @Test
    fun refreshKeepsTheCurrentlySelectedSeason() {
        val refreshed =
            DetailData(
                item = MediaItem("series", "Example Series", type = "Series"),
                seasons =
                    listOf(
                        MediaItem("season-1", "Season 1", indexNumber = 1),
                        MediaItem("season-2", "Season 2", indexNumber = 2),
                    ),
                selectedSeasonId = "season-1",
            )

        assertEquals("season-2", keepSelectedSeason(refreshed, "season-2").selectedSeasonId)
    }

    @Test
    fun unavailableRequestedSeasonFallsBackToTheServerSelectionOrSeasonOne() {
        val refreshed =
            DetailData(
                item = MediaItem("series", "Example Series", type = "Series"),
                seasons =
                    listOf(
                        MediaItem("specials", "Specials", indexNumber = 0),
                        MediaItem("season-1", "Season 1", indexNumber = 1),
                    ),
                selectedSeasonId = "missing-season",
            )

        assertEquals("season-1", keepSelectedSeason(refreshed, "removed-season").selectedSeasonId)
    }
}
