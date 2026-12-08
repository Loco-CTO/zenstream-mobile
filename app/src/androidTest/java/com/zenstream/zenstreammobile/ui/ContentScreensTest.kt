package com.zenstream.zenstreammobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.data.LibraryDataSource
import com.zenstream.zenstreammobile.data.SearchDataSource
import com.zenstream.zenstreammobile.data.parseHomeLibraryData
import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.model.CatalogFilterOptions
import com.zenstream.zenstreammobile.model.Library
import com.zenstream.zenstreammobile.model.LibraryFilters
import com.zenstream.zenstreammobile.model.LibrarySort
import com.zenstream.zenstreammobile.model.MediaItem
import com.zenstream.zenstreammobile.model.MediaRow
import com.zenstream.zenstreammobile.model.PagedLibrary
import com.zenstream.zenstreammobile.model.PagedSearch
import com.zenstream.zenstreammobile.model.RowTitle
import com.zenstream.zenstreammobile.model.SyncplayGroup
import com.zenstream.zenstreammobile.model.SyncplayMember
import com.zenstream.zenstreammobile.model.SyncplayUiState
import com.zenstream.zenstreammobile.offline.DownloadStatus
import com.zenstream.zenstreammobile.offline.LocalDownloadStatuses
import com.zenstream.zenstreammobile.ui.components.AudioCard
import com.zenstream.zenstreammobile.ui.components.MediaCard
import com.zenstream.zenstreammobile.ui.components.MediaRowView
import com.zenstream.zenstreammobile.ui.components.POSTER_CARD_MAX_WIDTH
import com.zenstream.zenstreammobile.ui.components.POSTER_CARD_MIN_WIDTH
import com.zenstream.zenstreammobile.ui.components.ToastHost
import com.zenstream.zenstreammobile.ui.components.rememberToastHostState
import com.zenstream.zenstreammobile.ui.navigation.SyncplayPlaybackFollower
import com.zenstream.zenstreammobile.ui.navigation.SyncplayPlaybackNavigationEffect
import com.zenstream.zenstreammobile.ui.screens.LibraryFilterSheet
import com.zenstream.zenstreammobile.ui.screens.LibraryOptionRows
import com.zenstream.zenstreammobile.ui.screens.LibraryScreen
import com.zenstream.zenstreammobile.ui.screens.SearchOverlayScreen
import com.zenstream.zenstreammobile.ui.theme.ZenStreamTheme
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ContentScreensTest {
    @get:Rule val composeRule = createComposeRule()

    private val moviesId = "movies"
    private val moviesLibrary = Library(moviesId, "Movies", moviesId)
    private val musicLabel = "Music"
    private val session = AuthSession("https://example.test", "token", "user", "Test")

    @Test
    fun searchShowsSearchFieldBeforeAQueryIsEntered() {
        composeRule.setContent {
            ZenStreamTheme {
                SearchOverlayScreen(
                    repository = EmptySearchSource(),
                    session = session,
                    currentRoute = "home",
                    onDestinationClick = {},
                    onDismiss = {},
                    onItemClick = {},
                )
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule
            .onNodeWithText(context.getString(R.string.search_placeholder))
            .assertIsDisplayed()
    }

    @Test
    fun searchableGenresWrapAndRemainSelectable() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val genres =
            listOf(
                "Action",
                "Adventure",
                "Animation",
                "Comedy",
                "Crime",
                "Drama",
                "Family",
                "Fantasy",
                "History",
                "Horror",
                musicLabel,
                "Mystery",
            )
        composeRule.setContent {
            ZenStreamTheme {
                LibraryFilterSheet(
                    state =
                        LibraryUiState(
                            loading = false,
                            selected = moviesLibrary,
                            filterOptions = CatalogFilterOptions(genres = genres),
                        ),
                    onDismiss = {},
                    onPreview = { 0 },
                    onApply = {},
                )
            }
        }

        composeRule.onNodeWithText(context.getString(R.string.filter_genre)).performClick()
        val action = composeRule.onNodeWithText("Action")
        val adventure = composeRule.onNodeWithText("Adventure")
        val actionBounds = action.getUnclippedBoundsInRoot()
        val adventureBounds = adventure.getUnclippedBoundsInRoot()
        val laterBounds = composeRule.onNodeWithText("Mystery").getUnclippedBoundsInRoot()

        assertEquals(actionBounds.top, adventureBounds.top)
        assertTrue(adventureBounds.left > actionBounds.right)
        assertTrue(laterBounds.top > actionBounds.bottom)
        action.performClick().assertIsSelected()
    }

    @Test
    fun wrappedDecadePresetsLeaveSpaceBetweenRows() {
        composeRule.setContent {
            ZenStreamTheme {
                Box(Modifier.requiredWidth(240.dp)) {
                    LibraryOptionRows {
                        listOf("All", "2020s", "2010s", "2000s").forEach { label ->
                            FilterChip(
                                selected = label == "All",
                                onClick = {},
                                label = { Text(label) },
                                modifier = Modifier.requiredWidth(104.dp),
                            )
                        }
                    }
                }
            }
        }

        val first = composeRule.onNodeWithText("All").getUnclippedBoundsInRoot()
        val next = composeRule.onNodeWithText("2020s").getUnclippedBoundsInRoot()
        val wrapped = composeRule.onNodeWithText("2000s").getUnclippedBoundsInRoot()

        assertEquals(first.top, next.top)
        assertTrue(wrapped.top > first.bottom)
    }

    @Test
    fun libraryShowsSupportedLibraryTabsAndSortControl() {
        val shows = Library("shows", "Shows", "tvshows")
        val movies = moviesLibrary
        composeRule.setContent {
            ZenStreamTheme {
                LibraryScreen(
                    LibraryScreenSource(listOf(shows, movies)),
                    session,
                    PaddingValues(),
                ) {}
            }
        }

        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText(moviesLibrary.name).fetchSemanticsNodes().isNotEmpty()
        }
        val showsMatches = composeRule.onAllNodesWithText("Shows")
        assertTrue(showsMatches.fetchSemanticsNodes().size >= 2)
        showsMatches[0].assertIsDisplayed()
        composeRule.onNodeWithText(moviesLibrary.name).assertIsDisplayed()
        composeRule
            .onNodeWithContentDescription(
                InstrumentationRegistry.getInstrumentation()
                    .targetContext
                    .getString(R.string.sort_by)
            )
            .assertIsDisplayed()
    }

    @Test
    fun librarySortMenuExposesTheSelectedSortOption() {
        val music = Library("music", musicLabel, "music")
        val source =
            LibraryScreenSource(listOf(music)) { _, _ ->
                listOf(MediaItem("album", "Fixture album"))
            }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.setContent {
            ZenStreamTheme { LibraryScreen(source, session, PaddingValues()) {} }
        }
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Fixture album").fetchSemanticsNodes().isNotEmpty()
        }

        val openSort = composeRule.onNodeWithContentDescription(context.getString(R.string.sort_by))
        val title = composeRule.onNodeWithText(context.getString(R.string.sort_title))
        val year = composeRule.onNodeWithText(context.getString(R.string.sort_year))

        openSort.performClick()
        title.assertIsSelected()
        year.assertIsNotSelected().performClick()

        openSort.performClick()
        title.assertIsNotSelected()
        year.assertIsSelected()
    }

    @Test
    fun libraryCanClearFavoritesOnlyWhenItMatchesNoTitles() {
        val movies = moviesLibrary
        val title = "Fixture movie"
        val source =
            LibraryScreenSource(listOf(movies)) { _, filters ->
                if (filters.favoritesOnly) emptyList() else listOf(MediaItem("movie", title))
            }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.setContent {
            ZenStreamTheme { LibraryScreen(source, session, PaddingValues()) {} }
        }
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule
            .onNodeWithContentDescription(context.getString(R.string.library_filters))
            .performClick()
        val onlyFavorites = context.getString(R.string.filter_favorites_only)
        composeRule.onNode(hasText(onlyFavorites) and hasClickAction()).performClick()
        composeRule.onNode(hasText(onlyFavorites) and hasClickAction()).performClick()
        val zero = context.resources.getQuantityString(R.plurals.filter_show_count, 0, 0)
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText(zero).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(zero).performClick()

        val noMatches = context.getString(R.string.filter_no_results)
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText(noMatches).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(noMatches).assertIsDisplayed()
        composeRule.onNodeWithText("1", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.empty_library)).assertDoesNotExist()
        composeRule.onNodeWithText(context.getString(R.string.clear_filters)).performClick()

        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(title).assertIsDisplayed()
        composeRule.onNodeWithText(noMatches).assertDoesNotExist()
        composeRule.onNodeWithText("1", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun libraryFilterDraftPreviewsCountsAndDismissesWithoutApplying() {
        val movies = moviesLibrary
        val dramaGenre = "Drama"
        val dramaItem = MediaItem("drama", "Drama fixture")
        val otherItem = MediaItem("other", "Other fixture")
        val source =
            LibraryScreenSource(
                listOf(movies),
                options =
                    CatalogFilterOptions(
                        genres = listOf(dramaGenre),
                        officialRatings = listOf("PG"),
                    ),
            ) { _, filters ->
                if (filters.genres == listOf(dramaGenre)) listOf(dramaItem)
                else listOf(dramaItem, otherItem)
            }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.setContent {
            ZenStreamTheme { LibraryScreen(source, session, PaddingValues()) {} }
        }
        fun buttonByText(text: String) = composeRule.onNode(hasText(text) and hasClickAction())
        val filterButton =
            composeRule.onNodeWithContentDescription(context.getString(R.string.library_filters))
        val filteredCount = context.resources.getQuantityString(R.plurals.filter_show_count, 1, 1)
        val genre = context.getString(R.string.filter_genre)
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText(otherItem.name).fetchSemanticsNodes().isNotEmpty()
        }

        val sortButton =
            composeRule.onNodeWithContentDescription(context.getString(R.string.sort_by))
        val filtersBounds = filterButton.getUnclippedBoundsInRoot()
        val sortBounds = sortButton.getUnclippedBoundsInRoot()
        assertEquals(sortBounds.top, filtersBounds.top)
        assertTrue("Filters should sit to the left of Sort", filtersBounds.right <= sortBounds.left)
        composeRule.onNodeWithText(context.getString(R.string.library_filters)).assertDoesNotExist()
        composeRule
            .onNodeWithText(context.getString(R.string.filter_clear_all))
            .assertDoesNotExist()

        filterButton.performClick()
        buttonByText(context.getString(R.string.filter_release_year)).assertIsDisplayed()
        buttonByText(genre).performClick()
        buttonByText(dramaGenre).performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText(filteredCount).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule
            .onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss) and hasClickAction())
            .performClick()
        composeRule.onNodeWithText(otherItem.name).assertIsDisplayed()
        composeRule
            .onNodeWithContentDescription(
                context.getString(R.string.filter_remove, genre, dramaGenre)
            )
            .assertDoesNotExist()

        filterButton.performClick()
        buttonByText(genre).performClick()
        buttonByText(dramaGenre).performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText(filteredCount).fetchSemanticsNodes().isNotEmpty()
        }
        buttonByText(filteredCount).performClick()
        composeRule.onNodeWithText(dramaItem.name).assertIsDisplayed()
        composeRule.onNodeWithText(otherItem.name).assertDoesNotExist()
        val dramaTag =
            composeRule.onNodeWithContentDescription(
                context.getString(R.string.filter_remove, genre, dramaGenre)
            )
        composeRule.onNodeWithText("1", useUnmergedTree = true).assertIsDisplayed()
        val tagBounds = dramaTag.getUnclippedBoundsInRoot()
        val clearBounds =
            composeRule
                .onNodeWithText(context.getString(R.string.filter_clear_all))
                .getUnclippedBoundsInRoot()
        assertTrue("Clear all should sit after the tags", tagBounds.right <= clearBounds.left)
        val tagTop = tagBounds.top
        val filtersBottom = filterButton.getUnclippedBoundsInRoot().bottom
        assertTrue("Applied tags should have space above them", tagTop - filtersBottom >= 7.dp)
        dramaTag.performClick()
        composeRule.onNodeWithText("1", useUnmergedTree = true).assertDoesNotExist()
        composeRule
            .onNodeWithText(context.getString(R.string.filter_clear_all))
            .assertDoesNotExist()
        composeRule.onNodeWithText(otherItem.name).assertIsDisplayed()
    }

    @Test
    fun libraryFilterSheetAppliesAllMusicFacetsAndYearRange() {
        val music = Library("music", musicLabel, "music")
        val trackArtist = "Track artist"
        val albumArtist = "Album ensemble"
        val albumType = "Studio album"
        val requested = mutableListOf<LibraryFilters>()
        val source =
            LibraryScreenSource(
                listOf(music),
                options =
                    CatalogFilterOptions(
                        artists = listOf(trackArtist),
                        albumArtists = listOf(albumArtist),
                        albumTypes = listOf(albumType),
                    ),
            ) { _, filters ->
                requested.add(filters)
                listOf(MediaItem("album", "Album fixture"))
            }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.setContent {
            ZenStreamTheme { LibraryScreen(source, session, PaddingValues()) {} }
        }
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Album fixture").fetchSemanticsNodes().isNotEmpty()
        }
        fun buttonByText(text: String) = composeRule.onNode(hasText(text) and hasClickAction())
        fun choose(label: Int, choice: String) {
            buttonByText(context.getString(label)).performClick()
            buttonByText(choice).performClick()
            composeRule
                .onNodeWithContentDescription(context.getString(R.string.back))
                .performClick()
        }
        composeRule
            .onNodeWithContentDescription(context.getString(R.string.library_filters))
            .performClick()
        buttonByText(context.getString(R.string.filter_watch_state)).assertDoesNotExist()
        buttonByText(context.getString(R.string.filter_official_rating)).assertDoesNotExist()
        choose(R.string.filter_artist, trackArtist)
        choose(R.string.filter_album_artist, albumArtist)
        choose(R.string.filter_album_type, albumType)
        choose(R.string.filter_release_year, context.getString(R.string.filter_decade, 2010))
        val count = context.resources.getQuantityString(R.plurals.filter_show_count, 1, 1)
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText(count).fetchSemanticsNodes().isNotEmpty()
        }
        buttonByText(count).performClick()
        composeRule.waitForIdle()
        assertEquals(
            LibraryFilters(
                artists = listOf(trackArtist),
                albumArtists = listOf(albumArtist),
                albumTypes = listOf(albumType),
                yearFrom = 2010,
                yearTo = 2019,
            ),
            requested.last(),
        )
        composeRule.onNodeWithText(context.getString(R.string.filter_clear_all)).performClick()
        composeRule.waitForIdle()
        assertEquals(LibraryFilters(), requested.last())
    }

    @Test
    fun syncplayMediaOpensOnceWhenHostStartsWhileGuestIsScrollingLibrary() {
        val source =
            LibraryScreenSource(listOf(moviesLibrary)) { _, _ ->
                (1..28).map { MediaItem("movie-$it", "Fixture movie $it", type = "Movie") }
            }
        val participantId = "guest-device"
        val room =
            SyncplayGroup(
                id = "room",
                name = "Watch together",
                hostUserId = "host-user",
                hostName = "Host",
                allowViewerControls = false,
                itemId = null,
                position = 0.0,
                playing = false,
                resumeWhenReady = false,
                revision = 1,
                timelineRevision = 1,
                mediaGeneration = 0,
                anchorPosition = 0.0,
                anchorServerTime = 100.0,
                effectiveAt = 100.0,
                playbackState = "paused",
                pauseReason = null,
                hostDisconnectedAt = null,
                updatedAt = 100.0,
                members =
                    listOf(
                        SyncplayMember(
                            session.userId,
                            participantId,
                            session.username,
                            true,
                            false,
                            false,
                            0,
                            "viewer",
                        )
                    ),
            )
        val state = mutableStateOf(SyncplayUiState(active = room, participantId = participantId))
        val finishHandoff = CompletableDeferred<Boolean>()
        val follower = SyncplayPlaybackFollower()
        val opened = mutableListOf<String>()
        var handoffs = 0
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val notice = context.getString(R.string.syncplay_now_playing, "Fixture movie 28")
        composeRule.setContent {
            ZenStreamTheme {
                LibraryScreen(source, session, PaddingValues()) {}
                val toast = rememberToastHostState(durationMillis = 60_000)
                // The room's Now Playing notice is delivered separately from navigation.
                LaunchedEffect(state.value.active?.itemId) {
                    if (state.value.active?.itemId != null) toast.success(notice)
                }
                ToastHost(state = toast)
                SyncplayPlaybackNavigationEffect(
                    follower = follower,
                    state = state.value,
                    currentState = { state.value },
                    pauseAudio = {
                        handoffs++
                        finishHandoff.await()
                    },
                    openPlayer = { opened.add(it) },
                    onHandoffFailed = { error("Audio handoff unexpectedly failed") },
                )
            }
        }
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Fixture movie 1").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule
            .onNode(
                hasScrollToIndexAction() and
                    SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
            )
            .performScrollToNode(hasText("Fixture movie 28"))
        composeRule.onNodeWithText("Fixture movie 28").assertIsDisplayed()
        val waiting =
            room.copy(
                itemId = "movie-28",
                mediaGeneration = 1,
                revision = 2,
                resumeWhenReady = true,
                pauseReason = "loading",
            )
        composeRule.runOnIdle {
            assertEquals(0, handoffs)
            state.value = state.value.copy(active = waiting)
        }
        composeRule.onNodeWithText(notice).assertIsDisplayed()
        composeRule.runOnIdle {
            assertEquals(1, handoffs)
            assertTrue(opened.isEmpty())
            state.value =
                state.value.copy(
                    active =
                        waiting.copy(
                            revision = 3,
                            timelineRevision = 3,
                            playing = true,
                            playbackState = "playing",
                            pauseReason = null,
                        )
                )
        }
        composeRule.runOnIdle {
            assertEquals(1, handoffs)
            finishHandoff.complete(true)
        }
        composeRule.runOnIdle {
            assertEquals(listOf("movie-28"), opened)
            state.value = state.value.copy(active = state.value.active?.copy(revision = 4))
        }
        composeRule.runOnIdle {
            assertEquals(listOf("movie-28"), opened)
            assertEquals(1, handoffs)
        }
    }

    @Test
    fun adaptivePosterGridFitsCardsToAvailableWidth() {
        val items = (1..5).map { MediaItem("item-$it", "Item $it") }
        val gridWidth = mutableStateOf(360)
        composeRule.setContent {
            ZenStreamTheme {
                Box(Modifier.requiredWidth(gridWidth.value.dp).requiredHeight(500.dp)) {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = POSTER_CARD_MIN_WIDTH),
                        contentPadding = PaddingValues(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        items(items) { item ->
                            Box(
                                Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.TopCenter,
                            ) {
                                MediaCard(
                                    item,
                                    session,
                                    wide = false,
                                    onClick = {},
                                    gridCard = true,
                                )
                            }
                        }
                    }
                }
            }
        }

        val narrowBounds = capturePosterGridBounds(items)
        composeRule.runOnIdle { gridWidth.value = 800 }
        val tabletBounds = capturePosterGridBounds(items)
        val narrowColumnCount = narrowBounds.map { it.left }.distinct().size
        val tabletColumnCount = tabletBounds.map { it.left }.distinct().size
        assertTrue(narrowColumnCount < tabletColumnCount)
        (narrowBounds + tabletBounds).forEach { bounds ->
            val width = bounds.right - bounds.left
            assertTrue(width >= POSTER_CARD_MIN_WIDTH)
            assertTrue(width <= POSTER_CARD_MAX_WIDTH)
        }
    }

    @Test
    fun videoAndMusicCardsReflectTheSameDownloadState() {
        val fixture = ContentScreensTestFixtures
        val statuses = mutableStateOf(emptyMap<String, DownloadStatus>())
        val movie =
            MediaItem(
                fixture.DOWNLOADED_MOVIE_ID,
                fixture.DOWNLOADED_MOVIE_TITLE,
                type = fixture.MOVIE_TYPE,
            )
        val album =
            MediaItem(
                fixture.DOWNLOADED_ALBUM_ID,
                fixture.DOWNLOADED_ALBUM_TITLE,
                type = fixture.ALBUM_TYPE,
            )
        composeRule.setContent {
            ZenStreamTheme {
                CompositionLocalProvider(LocalDownloadStatuses provides statuses.value) {
                    Row {
                        MediaCard(movie, session, wide = false, onClick = {})
                        AudioCard(album, session, onClick = {})
                    }
                }
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val downloaded = context.getString(R.string.offline_saved_badge)
        val containsDownloads = context.getString(R.string.offline_contains_downloads)
        composeRule.onNodeWithContentDescription(downloaded).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(containsDownloads).assertDoesNotExist()

        composeRule.runOnIdle {
            statuses.value =
                mapOf(
                    movie.id to DownloadStatus.Saved,
                    album.id to DownloadStatus.ContainsDownloads,
                )
        }
        composeRule.onNodeWithContentDescription(downloaded).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(containsDownloads).assertIsDisplayed()

        composeRule.runOnIdle { statuses.value = emptyMap() }
        composeRule.onNodeWithContentDescription(downloaded).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(containsDownloads).assertDoesNotExist()
    }

    @Test
    fun mediaCardsDoNotShowFollowAction() {
        composeRule.setContent {
            ZenStreamTheme {
                MediaCard(
                    item = MediaItem("movie", "Movie", type = "Movie", following = true),
                    session = session,
                    wide = false,
                    onClick = {},
                )
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule
            .onNodeWithContentDescription(context.getString(R.string.unfollow))
            .assertDoesNotExist()
    }

    @Test
    fun homeRowWithDuplicateMediaIdsDoesNotCrashLazyRowMeasurement() {
        composeRule.setContent {
            ZenStreamTheme {
                MediaRowView(
                    row =
                        MediaRow(
                            title = RowTitle.NewlyAdded,
                            items =
                                listOf(
                                    MediaItem("duplicate", "Duplicate"),
                                    MediaItem("duplicate", "Duplicate"),
                                ),
                        ),
                    session = session,
                    onItemClick = {},
                )
            }
        }

        composeRule.waitForIdle()
    }

    @Test
    fun newlyAddedHomeRowStacksEpisodesWithServerTimestamps() {
        val library = Library("shows", "Shows", "tvshows")
        val payload =
            JSONObject(
                """
                {"libraryRows":[{"titleKey":"newlyAddedOn","stackEpisodes":true,"items":[
                    {"id":"latest","type":"episode","seriesId":"series","seriesName":"Example Show",
                     "lastAddedAt":"2026-01-01T12:00:00.123456+00:00"},
                    {"id":"same-batch","type":"episode","seriesId":"series","seriesName":"Example Show",
                     "lastAddedAt":"2026-01-01T11:00:00.123456+00:00"},
                    {"id":"earlier","type":"episode","seriesId":"series","seriesName":"Example Show",
                     "lastAddedAt":"2026-01-01T09:59:59.123456+00:00"}
                ]}]}
                """
                    .trimIndent()
            )
        val row = parseHomeLibraryData(payload, library).rows.single()
        var selectedId: String? = null
        composeRule.setContent {
            ZenStreamTheme {
                MediaRowView(row, session, onItemClick = { selectedId = it.id })
            }
        }

        composeRule.onNodeWithText("2").assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertEquals("latest", selectedId) }
    }

    private fun capturePosterGridBounds(
        items: List<MediaItem>
    ): List<androidx.compose.ui.unit.DpRect> {
        composeRule.waitForIdle()
        return items.map { item ->
            composeRule
                .onNodeWithContentDescription("Play ${item.name}")
                .performScrollTo()
                .getUnclippedBoundsInRoot()
        }
    }
}

private class EmptySearchSource : SearchDataSource {
    override suspend fun clearSession() = Unit

    override suspend fun search(session: AuthSession, query: String, page: Int) =
        PagedSearch(emptyList(), 0)
}

private class LibraryScreenSource(
    private val available: List<Library>,
    private val options: CatalogFilterOptions? = null,
    private val itemsFor: (Library, LibraryFilters) -> List<MediaItem> = { library, _ ->
        listOf(MediaItem("item", library.name))
    },
) : LibraryDataSource {
    override suspend fun clearSession() = Unit

    override suspend fun libraries(session: AuthSession) = available

    override suspend fun libraryPage(
        session: AuthSession,
        library: Library,
        startIndex: Int,
        limit: Int,
        sort: LibrarySort,
        filters: LibraryFilters,
    ): PagedLibrary {
        val items = itemsFor(library, filters)
        return PagedLibrary(library, items, items.size, filterOptions = options)
    }

    override suspend fun cachedLibrarySort(userId: String, libraryId: String) = null

    override suspend fun saveLibrarySort(userId: String, libraryId: String, sort: LibrarySort) =
        Unit
}
