package com.zenstream.zenstreammobile.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTopPositionInRootIsEqualTo
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.model.BazarrSearchResult
import com.zenstream.zenstreammobile.model.BazarrStatus
import com.zenstream.zenstreammobile.model.BazarrSubtitleMatch
import com.zenstream.zenstreammobile.model.DetailData
import com.zenstream.zenstreammobile.model.MediaItem
import com.zenstream.zenstreammobile.model.MediaSource
import com.zenstream.zenstreammobile.model.MediaStream
import com.zenstream.zenstreammobile.model.PlaybackTrackSelection
import com.zenstream.zenstreammobile.offline.ConnectionMode
import com.zenstream.zenstreammobile.offline.DownloadSpec
import com.zenstream.zenstreammobile.offline.DownloadStatus
import com.zenstream.zenstreammobile.offline.DownloadUiActions
import com.zenstream.zenstreammobile.offline.LocalDownloadStatuses
import com.zenstream.zenstreammobile.offline.LocalDownloadUi
import com.zenstream.zenstreammobile.offline.OfflineProfile
import com.zenstream.zenstreammobile.offline.OfflineRuntime
import com.zenstream.zenstreammobile.offline.OfflineSelection
import com.zenstream.zenstreammobile.offline.OfflineTransfer
import com.zenstream.zenstreammobile.offline.setModeAndAwait
import com.zenstream.zenstreammobile.ui.detailSharePath
import com.zenstream.zenstreammobile.ui.detailShareUrl
import com.zenstream.zenstreammobile.ui.musicAlbumSharePath
import com.zenstream.zenstreammobile.ui.musicArtistSharePath
import com.zenstream.zenstreammobile.ui.theme.ZenStreamTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DetailScreensTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun detailSharePathsMatchWebRoutesForEveryMediaType() {
        assertEquals("/show/movie", detailSharePath(MediaItem("movie", "Film", type = "Movie")))
        assertEquals(
            "/show/series",
            detailSharePath(MediaItem("series", "Series", type = "Series")),
        )
        assertEquals(
            "/show/series/episode/episode",
            detailSharePath(MediaItem("episode", "Pilot", type = "Episode", seriesId = "series")),
        )
        assertEquals(
            "/collection/collection",
            detailSharePath(MediaItem("collection", "Collection", type = "BoxSet")),
        )
        assertEquals(
            "/album/album?trackId=track",
            detailSharePath(MediaItem("track", "Track", type = "Audio", albumId = "album")),
        )
        assertEquals(
            "/album/album",
            detailSharePath(MediaItem("album", "Album", type = "MusicAlbum")),
        )
        assertEquals(
            "/artist/artist",
            detailSharePath(MediaItem("artist", "Artist", type = "MusicArtist")),
        )
        assertEquals("/album/album", musicAlbumSharePath("album"))
        assertEquals("/artist/artist", musicArtistSharePath("artist"))
        assertEquals(
            "/album/album?trackId=track",
            musicAlbumSharePath("album", "track"),
        )
    }

    @Test
    fun detailShareUrlRequiresConfiguredWebUrl() {
        assertEquals(
            "https://web.example.com/show/movie",
            detailShareUrl("https://web.example.com/", "/show/movie"),
        )
        assertEquals(null, detailShareUrl(" ", "/show/movie"))
    }

    @Test
    fun detailOverlayShowsCopyShareActionWhenLoaded() {
        var copied = false
        composeRule.setContent {
            ZenStreamTheme {
                DetailOverlayTopBar(
                    title = "Film",
                    onBack = {},
                    onCopyShareLink = { copied = true },
                )
            }
        }

        composeRule
            .onNodeWithContentDescription(
                InstrumentationRegistry.getInstrumentation()
                    .targetContext
                    .getString(R.string.copy_share_link)
            )
            .performClick()

        assertTrue(copied)
    }

    @Test
    fun seriesDetailShowsActionsEpisodesAndCast() {
        val series = MediaItem("series", "Example Series", type = "Series")
        val episode =
            MediaItem("episode", "Pilot", type = "Episode", indexNumber = 1, played = true)
        val data =
            DetailData(
                item = series,
                seasons =
                    listOf(
                        MediaItem("season", "Season", indexNumber = 1),
                        MediaItem("season-2", "The Return", indexNumber = 2),
                    ),
                episodes = listOf(episode),
                selectedSeasonId = "season",
                similar = emptyList(),
            )
        val session = AuthSession("https://example.com", "token", "user", "name")
        var selectedSeasonId: String? = null
        composeRule.setContent {
            ZenStreamTheme {
                DetailContent(
                    data = data,
                    session = session,
                    padding = PaddingValues(),
                    actionBusy = false,
                    actionError = false,
                    onPlay = {},
                    onOpenItem = {},
                    onSelectSeason = { selectedSeasonId = it },
                    onTogglePlayed = {},
                    onToggleFavorite = {},
                )
            }
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.onNodeWithText(context.getString(R.string.play)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.episodes_label)).assertIsDisplayed()
        composeRule
            .onNodeWithText(context.getString(R.string.season_number, 1))
            .assertIsDisplayed()
            .performClick()
        composeRule.onNodeWithText(context.getString(R.string.select_season)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.season_number, 2)).performClick()
        assertEquals("season-2", selectedSeasonId)
        composeRule
            .onNodeWithText(context.getString(R.string.episode_title, 1, "Pilot"))
            .assertIsDisplayed()
        composeRule
            .onNodeWithContentDescription(context.getString(R.string.watched_description))
            .assertIsDisplayed()
    }

    @Test
    fun collectionDetailShowsItemsWithoutPlaybackOrStateActions() {
        val collection = MediaItem("collection", "Code Geass Series", type = "BoxSet")
        val data =
            DetailData(
                item = collection,
                collectionItems =
                    listOf(
                        MediaItem("series-1", "Series One", type = "Series", productionYear = 2018),
                        MediaItem("movie-1", "Movie One", type = "Movie", productionYear = 2019),
                    ),
            )
        val session = AuthSession("https://example.com", "token", "user", "name")
        composeRule.setContent {
            ZenStreamTheme {
                DetailContent(
                    data = data,
                    session = session,
                    padding = PaddingValues(),
                    actionBusy = false,
                    actionError = false,
                    onPlay = {},
                    onOpenItem = {},
                    onSelectSeason = {},
                    onTogglePlayed = {},
                    onToggleFavorite = {},
                )
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule
            .onNodeWithText(context.getString(R.string.collection_item_count, 2))
            .assertIsDisplayed()
        composeRule.onNodeWithText("Series One").assertIsDisplayed()
        composeRule.onNodeWithText("Movie One").assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.play)).assertDoesNotExist()
        composeRule
            .onNodeWithContentDescription(context.getString(R.string.mark_watched))
            .assertDoesNotExist()
        composeRule
            .onNodeWithContentDescription(context.getString(R.string.mark_unwatched))
            .assertDoesNotExist()
        composeRule
            .onNodeWithContentDescription(context.getString(R.string.add_favorite))
            .assertDoesNotExist()
        composeRule
            .onNodeWithContentDescription(context.getString(R.string.remove_favorite))
            .assertDoesNotExist()
    }

    @Test
    fun seasonDrawerShowsWatchedAndFavoriteActions() {
        val series = MediaItem("series", "Example Series", type = "Series")
        val data =
            DetailData(
                item = series,
                seasons =
                    listOf(
                        MediaItem("season", "Season", indexNumber = 1),
                        MediaItem("season-2", "The Return", indexNumber = 2),
                    ),
                selectedSeasonId = "season",
            )
        val session = AuthSession("https://example.com", "token", "user", "name")
        val toggledPlayed = mutableListOf<String>()
        val toggledFavorite = mutableListOf<String>()
        composeRule.setContent {
            ZenStreamTheme {
                DetailContent(
                    data = data,
                    session = session,
                    padding = PaddingValues(),
                    actionBusy = false,
                    actionError = false,
                    onPlay = {},
                    onOpenItem = {},
                    onSelectSeason = {},
                    onTogglePlayed = {},
                    onToggleFavorite = {},
                    onToggleSeasonPlayed = toggledPlayed::add,
                    onToggleSeasonFavorite = toggledFavorite::add,
                )
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.onNodeWithText(context.getString(R.string.season_number, 1)).performClick()
        val selectedSeason = hasAnyAncestor(isSelected())
        composeRule
            .onNode(
                hasContentDescription(context.getString(R.string.mark_watched)) and selectedSeason
            )
            .performClick()
        composeRule
            .onNode(
                hasContentDescription(context.getString(R.string.add_favorite)) and selectedSeason
            )
            .performClick()

        assertEquals(listOf("season"), toggledPlayed)
        assertEquals(listOf("season"), toggledFavorite)
    }

    @Test
    fun selectedSeasonOffersDownloadsWithOneSeasonAndTracksItsOwnProgress() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val runtime = OfflineRuntime.get(context)
        val dao = runtime.database.offline()
        val previous = runBlocking { runtime.connection.state.first { it.initialized } }
        val series = MediaItem("series", "Example Series", type = "Series")
        val firstSeason = MediaItem("season-1", "Season 1", type = "Season", indexNumber = 1)
        val secondSeason = MediaItem("season-2", "Season 2", type = "Season", indexNumber = 2)
        val firstEpisodes = listOf(MediaItem("ep1", "First"), MediaItem("ep2", "Second"))
        val session = AuthSession("https://example.invalid", "token", "user", "name")
        val profile =
            OfflineProfile("season-action-test", "test", session.userId, session.serverUrl, "Test")
        val selection =
            OfflineSelection(
                profile.id,
                "selection",
                firstSeason.id,
                "catalog",
                firstSeason.name,
                "{}",
            )
        val seriesSelection =
            selection.copy(
                id = "series-selection",
                rootId = series.id,
                title = series.name,
                state = "complete",
            )
        val requested = mutableListOf<DownloadSpec>()
        var openedDownloads = 0
        val actions =
            DownloadUiActions(
                runtime,
                request = { requested += it },
                openDownloads = { openedDownloads++ },
                savePlaylistMetadata = {},
                downloadMissing = {},
                playSaved = { _, _ -> },
            )
        var data by
            mutableStateOf(
                DetailData(
                    series,
                    seasons = listOf(firstSeason),
                    episodes = firstEpisodes,
                    selectedSeasonId = firstSeason.id,
                )
            )
        var statuses by mutableStateOf(emptyMap<String, DownloadStatus>())
        fun reveal(label: Int) {
            composeRule
                .onNodeWithTag("detail_content_list")
                .performScrollToNode(hasText(context.getString(label)))
        }
        fun click(label: Int) = composeRule.onNodeWithText(context.getString(label)).performClick()
        fun waitForAction(description: String) {
            composeRule.waitUntil(5000) {
                composeRule
                    .onAllNodes(hasContentDescription(description))
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
        }
        fun clickAction(description: String) =
            composeRule.onNodeWithContentDescription(description).performClick()
        val downloadFirst = context.getString(R.string.offline_download_item, firstSeason.name)
        val deleteFirst = context.getString(R.string.offline_delete_item, firstSeason.name)

        try {
            runBlocking {
                dao.putProfile(profile)
                runtime.connection.selectProfile(profile.id)
                runtime.connection.setModeAndAwait(ConnectionMode.AUTOMATIC)
                runtime.connection.state.first { it.profile == profile.id }
            }
            composeRule.setContent {
                ZenStreamTheme {
                    CompositionLocalProvider(
                        LocalDownloadUi provides actions,
                        LocalDownloadStatuses provides statuses,
                    ) {
                        DetailContent(
                            data = data,
                            session = session,
                            padding = PaddingValues(),
                            actionBusy = false,
                            actionError = false,
                            onPlay = {},
                            onOpenItem = {},
                            onSelectSeason = {},
                            onTogglePlayed = {},
                            onToggleFavorite = {},
                        )
                    }
                }
            }
            reveal(R.string.episodes_label)
            waitForAction(downloadFirst)
            clickAction(downloadFirst)
            assertEquals(firstSeason.id, requested.single().id)

            composeRule.runOnIdle { statuses = mapOf("ep1" to DownloadStatus.Saved) }
            clickAction(downloadFirst)
            assertEquals(listOf(firstSeason.id, firstSeason.id), requested.map { it.id })

            runBlocking {
                dao.putSelection(selection.copy(state = "queued"))
                dao.putTransfer(
                    OfflineTransfer(
                        profile.id,
                        "transfer",
                        selection.id,
                        "ep2",
                        "{}",
                        state = "transferring",
                    )
                )
            }
            val manage = context.getString(R.string.offline_manage_downloads)
            waitForAction(manage)
            clickAction(manage)
            assertEquals(2, requested.size)
            assertEquals(1, openedDownloads)

            runBlocking {
                dao.putTransfer(
                    OfflineTransfer(
                        profile.id,
                        "transfer",
                        selection.id,
                        "ep2",
                        "{}",
                        state = "complete",
                    )
                )
            }
            composeRule.runOnIdle {
                statuses =
                    statuses +
                        mapOf(
                            "ep2" to DownloadStatus.Saved,
                            firstSeason.id to DownloadStatus.ContainsDownloads,
                        )
            }
            waitForAction(deleteFirst)
            clickAction(deleteFirst)
            composeRule.onNodeWithText(deleteFirst).assertIsDisplayed()
            click(R.string.cancel)

            composeRule.runOnIdle {
                data =
                    data.copy(
                        seasons = listOf(firstSeason, secondSeason),
                        selectedSeasonId = secondSeason.id,
                        episodes = listOf(MediaItem("ep3", "Third")),
                    )
            }
            reveal(R.string.episodes_label)
            composeRule.onNodeWithText(context.getString(R.string.season_number, 2)).performClick()
            composeRule.onNodeWithContentDescription(deleteFirst).performClick()
            composeRule.onNodeWithText(deleteFirst).assertIsDisplayed()
            click(R.string.cancel)
            composeRule.onNodeWithText(context.getString(R.string.season_number, 2)).performClick()
            val downloadSecond =
                context.getString(R.string.offline_download_item, secondSeason.name)
            composeRule
                .onNode(
                    hasContentDescription(downloadSecond) and
                        hasAnyAncestor(androidx.compose.ui.test.hasTestTag("season_drawer_list"))
                )
                .performClick()
            assertEquals(secondSeason.id, requested.last().id)

            runBlocking {
                dao.putSelection(seriesSelection)
                dao.putTransfer(
                    OfflineTransfer(
                        profile.id,
                        "series-transfer",
                        seriesSelection.id,
                        "ep3",
                        "{}",
                        state = "complete",
                    )
                )
            }
            composeRule.runOnIdle {
                statuses =
                    statuses +
                        mapOf(
                            series.id to DownloadStatus.ContainsDownloads,
                            secondSeason.id to DownloadStatus.ContainsDownloads,
                            "ep3" to DownloadStatus.Saved,
                        )
                data = data.copy(selectedSeasonId = firstSeason.id, episodes = firstEpisodes)
            }
            reveal(R.string.episodes_label)
            composeRule.onNodeWithText(context.getString(R.string.season_number, 1)).performClick()
            val deleteSecond = context.getString(R.string.offline_delete_item, secondSeason.name)
            waitForAction(deleteSecond)
            clickAction(deleteSecond)
            composeRule.onNodeWithText(deleteSecond).assertIsDisplayed()
            click(R.string.cancel)

            composeRule.runOnIdle {
                data =
                    data.copy(
                        seasons = emptyList(),
                        selectedSeasonId = null,
                        episodes = listOf(MediaItem("direct", "Direct", type = "Episode")),
                    )
            }
            reveal(R.string.episodes_label)
            val downloadSeries = context.getString(R.string.offline_download_item, series.name)
            waitForAction(downloadSeries)
            clickAction(downloadSeries)
            assertEquals(series.id, requested.last().id)
        } finally {
            runBlocking {
                runtime.connection.selectProfile(previous.profile)
                runtime.connection.setModeAndAwait(previous.mode)
                dao.deleteSelectionTransfers(profile.id, selection.id)
                dao.deleteSelection(profile.id, selection.id)
                dao.deleteSelectionTransfers(profile.id, seriesSelection.id)
                dao.deleteSelection(profile.id, seriesSelection.id)
                dao.deleteProfileRecord(profile.id)
            }
        }
    }

    @Test
    fun seasonDrawerScrollsToSeasonsBeyondViewport() {
        val series = MediaItem("series", "Example Series", type = "Series")
        val seasons =
            (1..30).map { number ->
                MediaItem("season-$number", "Season $number", indexNumber = number)
            }
        val session = AuthSession("https://example.com", "token", "user", "name")
        composeRule.setContent {
            ZenStreamTheme {
                DetailContent(
                    data =
                        DetailData(
                            item = series,
                            seasons = seasons,
                            selectedSeasonId = seasons.first().id,
                        ),
                    session = session,
                    padding = PaddingValues(),
                    actionBusy = false,
                    actionError = false,
                    onPlay = {},
                    onOpenItem = {},
                    onSelectSeason = {},
                    onTogglePlayed = {},
                    onToggleFavorite = {},
                )
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.onNodeWithText(context.getString(R.string.season_number, 1)).performClick()
        composeRule
            .onNodeWithText(context.getString(R.string.season_number, 30))
            .assertDoesNotExist()

        val drawer = composeRule.onNodeWithTag("season_drawer_list")
        repeat(6) { drawer.performTouchInput { swipeUp() } }

        composeRule
            .onNodeWithText(context.getString(R.string.season_number, 30))
            .assertIsDisplayed()
    }

    @Test
    fun episodeDetailShowsParentSeriesActionAndOverview() {
        val episode =
            MediaItem(
                "episode",
                "Pilot",
                type = "Episode",
                overview =
                    List(8) {
                            "A beginning. This is a deliberately long overview that should be collapsed initially so the detail screen remains compact and readable on a phone."
                        }
                        .joinToString(" "),
            )
        val series = MediaItem("series", "Example Series", type = "Series")
        val session = AuthSession("https://example.com", "token", "user", "name")
        composeRule.setContent {
            ZenStreamTheme {
                DetailContent(
                    data = DetailData(item = episode, parentSeries = series),
                    session = session,
                    padding = PaddingValues(),
                    actionBusy = false,
                    actionError = false,
                    onPlay = {},
                    onOpenItem = {},
                    onSelectSeason = {},
                    onTogglePlayed = {},
                    onToggleFavorite = {},
                )
            }
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val showMore = context.getString(R.string.show_more)
        val showLess = context.getString(R.string.show_less)
        composeRule.onNodeWithText(showMore).assertIsDisplayed().performClick()
        composeRule.onNodeWithText(showLess).performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithText(showMore).assertIsDisplayed()
    }

    @Test
    fun switchingEpisodeScrollsDetailBackToTop() {
        val series = MediaItem("series", "Example Series", type = "Series")
        val season = MediaItem("season", "Season 1", indexNumber = 1)
        val episodeOne =
            MediaItem(
                "episode-1",
                "Episode One",
                type = "Episode",
                seriesId = series.id,
                parentIndexNumber = 1,
                indexNumber = 1,
            )
        val episodeTwo =
            episodeOne.copy(
                id = "episode-2",
                name = "Episode Two",
                indexNumber = 2,
            )
        val episodes =
            (1..30).map { number ->
                MediaItem(
                    "list-episode-$number",
                    "List episode $number",
                    type = "Episode",
                    seriesId = series.id,
                    parentIndexNumber = 1,
                    indexNumber = number,
                )
            }
        val data =
            mutableStateOf(
                DetailData(
                    item = episodeOne,
                    parentSeries = series,
                    seasons = listOf(season),
                    episodes = episodes,
                    selectedSeasonId = season.id,
                )
            )
        val session = AuthSession("https://example.com", "token", "user", "name")
        composeRule.setContent {
            ZenStreamTheme {
                DetailContent(
                    data = data.value,
                    session = session,
                    padding = PaddingValues(),
                    actionBusy = false,
                    actionError = false,
                    onPlay = {},
                    onOpenItem = {},
                    onSelectSeason = {},
                    onTogglePlayed = {},
                    onToggleFavorite = {},
                )
            }
        }

        composeRule.onNodeWithTag("detail_content_list").performTouchInput { swipeUp() }
        composeRule.runOnIdle { data.value = data.value.copy(item = episodeTwo) }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Episode Two").assertIsDisplayed()
    }

    @Test
    fun seasonChangeShowsLoadingIndicator() {
        val series = MediaItem("series", "Example Series", type = "Series")
        val data =
            DetailData(
                item = series,
                seasons = listOf(MediaItem("season", "Season", indexNumber = 1)),
                episodes = listOf(MediaItem("episode", "Pilot", type = "Episode", indexNumber = 1)),
                selectedSeasonId = "season",
            )
        val session = AuthSession("https://example.com", "token", "user", "name")
        composeRule.setContent {
            ZenStreamTheme {
                DetailContent(
                    data = data,
                    session = session,
                    padding = PaddingValues(),
                    loading = true,
                    actionBusy = false,
                    actionError = false,
                    onPlay = {},
                    onOpenItem = {},
                    onSelectSeason = {},
                    onTogglePlayed = {},
                    onToggleFavorite = {},
                )
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule
            .onNodeWithContentDescription(context.getString(R.string.loading))
            .assertIsDisplayed()
    }

    @Test
    fun episodeOverlayUsesSeriesTitleAndOpensSeries() {
        val series = MediaItem("series", "Example Series", type = "Series")
        var opened: MediaItem? = null
        composeRule.setContent {
            ZenStreamTheme {
                DetailOverlayTopBar(
                    title = "Pilot",
                    parentSeries = series,
                    visible = true,
                    scrolled = false,
                    showTitleWithoutScroll = true,
                    onBack = {},
                    onOpenItem = { opened = it },
                )
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.onNodeWithTag("detail_overlay_top_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_overlay_back").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_overlay_title").assertIsDisplayed()
        composeRule
            .onNodeWithContentDescription(context.getString(R.string.back))
            .assertIsDisplayed()
        composeRule.onNodeWithText("Example Series").performClick()

        assertEquals(series, opened)
    }

    @Test
    fun catalogDetailOverlayKeepsBackVisibleAndRevealsTitleAfterScrolling() {
        var scrolledAtLeastOnce = false
        composeRule.setContent {
            ZenStreamTheme {
                val listState = rememberLazyListState()
                var scrolled by remember { mutableStateOf(false) }
                ObserveDetailScroll(listState) {
                    scrolled = it
                    if (it) scrolledAtLeastOnce = true
                }
                Box(Modifier.fillMaxSize()) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().testTag("overlay_scroll_content"),
                        state = listState,
                    ) {
                        repeat(40) {
                            item { Spacer(Modifier.height(80.dp)) }
                        }
                    }
                    DetailOverlayTopBar(
                        title = "Movie",
                        visible = true,
                        scrolled = scrolled,
                        onBack = {},
                    )
                }
            }
        }

        composeRule.onNodeWithTag("detail_overlay_top_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_overlay_back").assertIsDisplayed()
        composeRule.onAllNodesWithText("Movie").assertCountEquals(0)
        composeRule.onNodeWithTag("overlay_scroll_content").performTouchInput { swipeUp() }
        composeRule.waitForIdle()
        assertTrue(scrolledAtLeastOnce)
        composeRule.onNodeWithTag("detail_overlay_top_bar").assertIsDisplayed()
        composeRule.onNodeWithText("Movie").assertIsDisplayed()
    }

    @Test
    fun detailContentStartsAtRootWithoutTopBarGap() {
        val movie = MediaItem("movie", "Example Movie", type = "Movie")
        val session = AuthSession("https://example.com", "token", "user", "name")
        composeRule.setContent {
            ZenStreamTheme {
                DetailContent(
                    data = DetailData(item = movie),
                    session = session,
                    padding = PaddingValues(),
                    actionBusy = false,
                    actionError = false,
                    onPlay = {},
                    onOpenItem = {},
                    onSelectSeason = {},
                    onTogglePlayed = {},
                    onToggleFavorite = {},
                )
            }
        }

        composeRule.onNodeWithTag("detail_content_list").assertTopPositionInRootIsEqualTo(0.dp)
    }

    @Test
    fun movieDetailShowsTrackSelectorsAndCanTurnSubtitlesOff() {
        val movie = MediaItem("movie", "Example Movie", type = "Movie")
        val session = AuthSession("https://example.com", "token", "user", "name")
        var selectedSubtitle: Int? = 4
        composeRule.setContent {
            ZenStreamTheme {
                DetailContent(
                    data = DetailData(item = movie),
                    session = session,
                    padding = PaddingValues(),
                    actionBusy = false,
                    actionError = false,
                    onPlay = {},
                    onOpenItem = {},
                    onSelectSeason = {},
                    onTogglePlayed = {},
                    onToggleFavorite = {},
                    trackSource =
                        MediaSource(
                            id = "source-1",
                            mediaStreams =
                                listOf(
                                    MediaStream(1, "Audio", displayTitle = "English"),
                                    MediaStream(2, "Audio", displayTitle = "Japanese"),
                                    MediaStream(4, "Subtitle", displayTitle = "English"),
                                ),
                        ),
                    trackSelection =
                        PlaybackTrackSelection(
                            audioStreamId = 1,
                            subtitleStreamIndex = selectedSubtitle,
                            hasSubtitleSelection = true,
                        ),
                    onSelectSubtitleTrack = { selectedSubtitle = it },
                )
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.onNodeWithText(context.getString(R.string.audio_track)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.subtitle_track)).performClick()
        composeRule.onNodeWithText(context.getString(R.string.subtitles_off)).performClick()

        assertEquals(null, selectedSubtitle)
    }

    @Test
    fun matchedEpisodeWithoutSubtitleTracksShowsDownloaderOption() {
        val episode = MediaItem("episode", "Pilot", type = "Episode")
        val session = AuthSession("https://example.com", "token", "user", "name")
        composeRule.setContent {
            ZenStreamTheme {
                DetailContent(
                    data = DetailData(item = episode),
                    session = session,
                    padding = PaddingValues(),
                    actionBusy = false,
                    actionError = false,
                    onPlay = {},
                    onOpenItem = {},
                    onSelectSeason = {},
                    onTogglePlayed = {},
                    onToggleFavorite = {},
                    trackSource =
                        MediaSource("source-1", mediaStreams = listOf(MediaStream(1, "Audio"))),
                    trackSelection = PlaybackTrackSelection(),
                    bazarrStatus = BazarrStatus("matched"),
                )
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.onNodeWithText(context.getString(R.string.subtitle_track)).performClick()
        composeRule
            .onNodeWithText(context.getString(R.string.bazarr_find_subtitles))
            .assertIsDisplayed()
            .performClick()
        composeRule.onNodeWithText(context.getString(R.string.bazarr_subtitles)).assertIsDisplayed()
    }

    @Test
    fun matchedMovieWithoutSubtitleTracksShowsDownloaderOption() {
        val movie = MediaItem("movie", "Film", type = "Movie")
        val session = AuthSession("https://example.com", "token", "user", "name")
        composeRule.setContent {
            ZenStreamTheme {
                DetailContent(
                    data = DetailData(item = movie),
                    session = session,
                    padding = PaddingValues(),
                    actionBusy = false,
                    actionError = false,
                    onPlay = {},
                    onOpenItem = {},
                    onSelectSeason = {},
                    onTogglePlayed = {},
                    onToggleFavorite = {},
                    trackSource =
                        MediaSource("source-1", mediaStreams = listOf(MediaStream(1, "Audio"))),
                    trackSelection = PlaybackTrackSelection(),
                    bazarrStatus = BazarrStatus("matched"),
                )
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.onNodeWithText(context.getString(R.string.subtitle_track)).performClick()
        composeRule
            .onNodeWithText(context.getString(R.string.bazarr_find_subtitles))
            .assertIsDisplayed()
            .performClick()
        composeRule.onNodeWithText(context.getString(R.string.bazarr_subtitles)).assertIsDisplayed()
    }

    @Test
    fun matchedEpisodePlacesDownloaderAfterOffAndBeforeExistingSubtitleTracks() {
        val episode = MediaItem("episode", "Pilot", type = "Episode")
        val session = AuthSession("https://example.com", "token", "user", "name")
        composeRule.setContent {
            ZenStreamTheme {
                DetailContent(
                    data = DetailData(item = episode),
                    session = session,
                    padding = PaddingValues(),
                    actionBusy = false,
                    actionError = false,
                    onPlay = {},
                    onOpenItem = {},
                    onSelectSeason = {},
                    onTogglePlayed = {},
                    onToggleFavorite = {},
                    trackSource =
                        MediaSource(
                            "source-1",
                            mediaStreams =
                                listOf(
                                    MediaStream(1, "Audio"),
                                    MediaStream(2, "Subtitle", displayTitle = "English"),
                                ),
                        ),
                    trackSelection = PlaybackTrackSelection(),
                    bazarrStatus = BazarrStatus("matched"),
                )
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.onNodeWithText(context.getString(R.string.subtitle_track)).performClick()
        val subtitlesOffTop =
            composeRule
                .onAllNodesWithText(context.getString(R.string.subtitles_off))
                .fetchSemanticsNodes()
                .maxOf { it.boundsInRoot.top }
        val downloaderTop =
            composeRule
                .onNodeWithText(context.getString(R.string.bazarr_find_subtitles))
                .fetchSemanticsNode()
                .boundsInRoot
                .top
        val existingSubtitleTop =
            composeRule.onNodeWithText("English").fetchSemanticsNode().boundsInRoot.top

        assertTrue(subtitlesOffTop < downloaderTop)
        assertTrue(downloaderTop < existingSubtitleTop)
    }

    @Test
    fun downloaderSheetShowsMatchesAndInvokesDownloadCallback() {
        val episode = MediaItem("episode", "Pilot", type = "Episode")
        val session = AuthSession("https://example.com", "token", "user", "name")
        val searchResult =
            BazarrSearchResult(
                state = "matched",
                matches =
                    listOf(
                        BazarrSubtitleMatch(
                            matchId = "match-1",
                            name = "Japanese subtitle",
                            releaseName = "[SubsPlease] Show - 01 [1080p].srt",
                            provider = "opensubtitles",
                            language = "ja",
                            score = 86.0,
                            uploader = "excaliburrr",
                            format = "srt",
                        )
                    ),
            )
        val status = mutableStateOf(BazarrStatus("matched"))
        val search = mutableStateOf<BazarrSearchResult?>(null)
        var downloadedMatchId: String? = null
        composeRule.setContent {
            ZenStreamTheme {
                DetailContent(
                    data = DetailData(item = episode),
                    session = session,
                    padding = PaddingValues(),
                    actionBusy = false,
                    actionError = false,
                    onPlay = {},
                    onOpenItem = {},
                    onSelectSeason = {},
                    onTogglePlayed = {},
                    onToggleFavorite = {},
                    trackSource =
                        MediaSource("source-1", mediaStreams = listOf(MediaStream(1, "Audio"))),
                    trackSelection = PlaybackTrackSelection(),
                    bazarrStatus = status.value,
                    bazarrSearch = search.value,
                    onSearchBazarr = { search.value = searchResult },
                    onDownloadBazarr = {
                        downloadedMatchId = it
                        status.value = status.value.copy(state = "download_started")
                        search.value = null
                    },
                )
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.onNodeWithText(context.getString(R.string.subtitle_track)).performClick()
        composeRule.onNodeWithText(context.getString(R.string.bazarr_find_subtitles)).performClick()
        composeRule.onNodeWithText(context.getString(R.string.bazarr_find_subtitles)).performClick()
        composeRule.onNodeWithText("[SubsPlease] Show - 01 [1080p].srt").assertIsDisplayed()
        composeRule.onNodeWithText("86% · ja · opensubtitles · excaliburrr").assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.bazarr_download)).performClick()

        assertEquals("match-1", downloadedMatchId)
        composeRule
            .onNodeWithText(context.getString(R.string.bazarr_download_queued))
            .assertIsDisplayed()
    }

    @Test
    fun movieDownloaderSheetShowsMatchesAndInvokesDownloadCallback() {
        val movie = MediaItem("movie", "Film", type = "Movie")
        val session = AuthSession("https://example.com", "token", "user", "name")
        val searchResult =
            BazarrSearchResult(
                state = "matched",
                matches =
                    listOf(
                        BazarrSubtitleMatch(
                            matchId = "movie-match",
                            name = "English subtitle",
                            releaseName = null,
                            provider = "opensubtitles",
                            language = "en",
                            score = null,
                            uploader = null,
                            format = "srt",
                        )
                    ),
            )
        val status = mutableStateOf(BazarrStatus("matched"))
        val search = mutableStateOf<BazarrSearchResult?>(null)
        var downloadedMatchId: String? = null
        composeRule.setContent {
            ZenStreamTheme {
                DetailContent(
                    data = DetailData(item = movie),
                    session = session,
                    padding = PaddingValues(),
                    actionBusy = false,
                    actionError = false,
                    onPlay = {},
                    onOpenItem = {},
                    onSelectSeason = {},
                    onTogglePlayed = {},
                    onToggleFavorite = {},
                    trackSource =
                        MediaSource("source-1", mediaStreams = listOf(MediaStream(1, "Audio"))),
                    trackSelection = PlaybackTrackSelection(),
                    bazarrStatus = status.value,
                    bazarrSearch = search.value,
                    onSearchBazarr = { search.value = searchResult },
                    onDownloadBazarr = {
                        downloadedMatchId = it
                        status.value = status.value.copy(state = "download_started")
                        search.value = null
                    },
                )
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.onNodeWithText(context.getString(R.string.subtitle_track)).performClick()
        composeRule.onNodeWithText(context.getString(R.string.bazarr_find_subtitles)).performClick()
        composeRule.onNodeWithText(context.getString(R.string.bazarr_find_subtitles)).performClick()
        composeRule.onNodeWithText("— · en · opensubtitles · —").assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.bazarr_download)).performClick()

        assertEquals("movie-match", downloadedMatchId)
        composeRule
            .onNodeWithText(context.getString(R.string.bazarr_download_queued))
            .assertIsDisplayed()
    }

    @Test
    fun unmatchedEpisodeHidesDownloaderAndSelectorWhenNoSubtitleTracksExist() {
        val episode = MediaItem("episode", "Pilot", type = "Episode")
        val session = AuthSession("https://example.com", "token", "user", "name")
        composeRule.setContent {
            ZenStreamTheme {
                DetailContent(
                    data = DetailData(item = episode),
                    session = session,
                    padding = PaddingValues(),
                    actionBusy = false,
                    actionError = false,
                    onPlay = {},
                    onOpenItem = {},
                    onSelectSeason = {},
                    onTogglePlayed = {},
                    onToggleFavorite = {},
                    trackSource =
                        MediaSource("source-1", mediaStreams = listOf(MediaStream(1, "Audio"))),
                    trackSelection = PlaybackTrackSelection(),
                    bazarrStatus = BazarrStatus("unmatched"),
                )
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.onNodeWithText(context.getString(R.string.subtitle_track)).assertDoesNotExist()
    }

    @Test
    fun unmatchedEpisodeKeepsTracksWithoutDownloaderAction() {
        val episode = MediaItem("episode", "Pilot", type = "Episode")
        val session = AuthSession("https://example.com", "token", "user", "name")
        composeRule.setContent {
            ZenStreamTheme {
                DetailContent(
                    data = DetailData(item = episode),
                    session = session,
                    padding = PaddingValues(),
                    actionBusy = false,
                    actionError = false,
                    onPlay = {},
                    onOpenItem = {},
                    onSelectSeason = {},
                    onTogglePlayed = {},
                    onToggleFavorite = {},
                    trackSource =
                        MediaSource(
                            "source-1",
                            mediaStreams =
                                listOf(
                                    MediaStream(1, "Audio"),
                                    MediaStream(2, "Subtitle", displayTitle = "English"),
                                ),
                        ),
                    trackSelection = PlaybackTrackSelection(),
                    bazarrStatus = BazarrStatus("ambiguous"),
                )
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.onNodeWithText(context.getString(R.string.subtitle_track)).performClick()
        composeRule
            .onNodeWithText(context.getString(R.string.bazarr_find_subtitles))
            .assertDoesNotExist()
    }
}
