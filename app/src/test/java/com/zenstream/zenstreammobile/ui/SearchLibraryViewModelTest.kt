package com.zenstream.zenstreammobile.ui

import com.zenstream.zenstreammobile.data.LibraryDataSource
import com.zenstream.zenstreammobile.data.SearchDataSource
import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.model.Library
import com.zenstream.zenstreammobile.model.LibraryFilters
import com.zenstream.zenstreammobile.model.LibrarySort
import com.zenstream.zenstreammobile.model.LibrarySortBy
import com.zenstream.zenstreammobile.model.MediaItem
import com.zenstream.zenstreammobile.model.PagedLibrary
import com.zenstream.zenstreammobile.model.PagedSearch
import com.zenstream.zenstreammobile.model.SearchFacets
import com.zenstream.zenstreammobile.model.SearchFilter
import com.zenstream.zenstreammobile.model.SortOrder
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchLibraryViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val session = AuthSession("https://example.test", "token", "user", "Test")

    @Before
    fun setUp() {
        kotlinx.coroutines.Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        kotlinx.coroutines.Dispatchers.resetMain()
    }

    @Test
    fun searchPreservesServerRelevanceOrderForExactPrefixPartialAndWordPrefixMatches() = runTest {
        val items =
            listOf(
                MediaItem("exact", "Dune Story"),
                MediaItem("prefix", "Dune Storybook"),
                MediaItem("partial", "Undune Story"),
                MediaItem("word-prefix", "Dune in the Story"),
            )
        val source = FakeSearchDataSource { _, _ -> PagedSearch(items, items.size) }
        val viewModel = SearchViewModel(source, session)

        viewModel.updateQuery("dune story")
        advanceUntilIdle()

        assertEquals(items.map { it.id }, viewModel.uiState.value.results.map { it.id })
    }

    @Test
    fun searchStartsImmediatelyForEveryNonBlankQuery() = runTest {
        val source = FakeSearchDataSource { _, _ ->
            PagedSearch(listOf(MediaItem("dune", "Dune")), 1)
        }
        val viewModel = SearchViewModel(source, session)

        viewModel.updateQuery("d")
        runCurrent()
        assertEquals(listOf("d"), source.queries)

        viewModel.updateQuery("du")
        runCurrent()
        assertEquals(listOf("d", "du"), source.queries)

        assertEquals(listOf("dune"), viewModel.uiState.value.results.map { it.id })
        assertEquals("du", viewModel.uiState.value.resultQuery)
        assertFalse(viewModel.uiState.value.loading)
    }

    @Test
    fun searchRetainsCompletedResultsAndIgnoresOutOfOrderResponses() = runTest {
        val firstResponse = CompletableDeferred<PagedSearch>()
        val secondResponse = CompletableDeferred<PagedSearch>()
        var request = 0
        val source = FakeSearchDataSource { _, _ ->
            val response = if (request++ == 0) firstResponse else secondResponse
            withContext(NonCancellable) { response.await() }
        }
        val viewModel = SearchViewModel(source, session)

        viewModel.updateQuery("d")
        runCurrent()
        viewModel.updateQuery("du")
        runCurrent()

        assertEquals(listOf("d", "du"), source.queries)
        assertTrue(viewModel.uiState.value.loading)

        secondResponse.complete(PagedSearch(listOf(MediaItem("new", "New result")), 1))
        runCurrent()
        assertEquals("du", viewModel.uiState.value.resultQuery)
        assertEquals(listOf("new"), viewModel.uiState.value.results.map { it.id })
        assertFalse(viewModel.uiState.value.loading)

        firstResponse.complete(PagedSearch(listOf(MediaItem("old", "Old result")), 1))
        advanceUntilIdle()
        assertEquals("du", viewModel.uiState.value.resultQuery)
        assertEquals(listOf("new"), viewModel.uiState.value.results.map { it.id })
    }

    @Test
    fun blankQueryClearsResultsWithoutIssuingAnotherRequest() = runTest {
        val source = FakeSearchDataSource { _, _ ->
            PagedSearch(listOf(MediaItem("dune", "Dune")), 1)
        }
        val viewModel = SearchViewModel(source, session)

        viewModel.updateQuery("d")
        advanceUntilIdle()
        viewModel.updateQuery("   ")
        runCurrent()

        assertEquals(listOf("d"), source.queries)
        assertTrue(viewModel.uiState.value.results.isEmpty())
        assertEquals("", viewModel.uiState.value.resultQuery)
        assertFalse(viewModel.uiState.value.loading)
        assertFalse(viewModel.uiState.value.error)
    }

    @Test
    fun selectingFilterStartsFreshFilteredStreamAndRetainsFacetCounts() = runTest {
        val source = FakeSearchDataSource { _, _ ->
            PagedSearch(
                listOf(MediaItem("movie", "Dune", type = "Movie")),
                1,
                SearchFacets(all = 2, movie = 1, series = 1),
            )
        }
        val viewModel = SearchViewModel(source, session)

        viewModel.updateQuery("dune")
        advanceUntilIdle()
        viewModel.selectFilter(SearchFilter.Movie)
        advanceUntilIdle()

        assertEquals(listOf(SearchFilter.All, SearchFilter.Movie), source.filters)
        assertEquals(SearchFilter.Movie, viewModel.uiState.value.selectedFilter)
        assertEquals(1, viewModel.uiState.value.facets.movie)
        assertEquals(listOf("movie"), viewModel.uiState.value.results.map { it.id })
    }

    @Test
    fun failedQueryRetainsLastSuccessfulResultsAndSetsRetryState() = runTest {
        var request = 0
        val source = FakeSearchDataSource { _, _ ->
            if (request++ == 0) {
                PagedSearch(listOf(MediaItem("dune", "Dune")), 1)
            } else {
                error("search failed")
            }
        }
        val viewModel = SearchViewModel(source, session)

        viewModel.updateQuery("d")
        advanceUntilIdle()
        viewModel.updateQuery("du")
        advanceUntilIdle()

        assertEquals(listOf("d", "du"), source.queries)
        assertTrue(viewModel.uiState.value.error)
        assertEquals("d", viewModel.uiState.value.resultQuery)
        assertEquals(listOf("dune"), viewModel.uiState.value.results.map { it.id })
        assertFalse(viewModel.uiState.value.loading)
    }

    @Test
    fun searchLoadsNextPageInOrderAndRemovesDuplicateItems() = runTest {
        val source = FakeSearchDataSource { _, page ->
            when (page) {
                1 ->
                    PagedSearch(
                        listOf(
                            MediaItem("partial", "Undune Story"),
                            MediaItem("exact", "Dune Story"),
                        ),
                        4,
                    )
                2 ->
                    PagedSearch(
                        listOf(
                            MediaItem("prefix", "Dune Storybook"),
                            MediaItem("word-prefix", "Dune in the Story"),
                            MediaItem("exact", "Dune Story"),
                        ),
                        4,
                    )
                else -> error("unexpected page $page")
            }
        }
        val viewModel = SearchViewModel(source, session)

        viewModel.updateQuery("dune story")
        advanceUntilIdle()
        viewModel.loadMore()
        advanceUntilIdle()

        assertEquals(listOf(1, 2), source.pages)
        assertEquals(
            listOf("partial", "exact", "prefix", "word-prefix"),
            viewModel.uiState.value.results.map { it.id },
        )
        assertEquals(4, viewModel.uiState.value.totalRecordCount)
        assertFalse(viewModel.uiState.value.loadingMore)
    }

    @Test
    fun searchStopsRequestingWhenLoadedResultsReachServerTotal() = runTest {
        val source = FakeSearchDataSource { _, _ ->
            PagedSearch(
                listOf(MediaItem("one", "One"), MediaItem("two", "Two")),
                2,
            )
        }
        val viewModel = SearchViewModel(source, session)

        viewModel.updateQuery("item")
        advanceUntilIdle()
        viewModel.loadMore()
        advanceUntilIdle()

        assertEquals(listOf(1), source.pages)
    }

    @Test
    fun failedSearchPageRetainsResultsAndCanBeRetried() = runTest {
        var pageTwoAttempts = 0
        val source = FakeSearchDataSource { _, page ->
            when (page) {
                1 -> PagedSearch(listOf(MediaItem("one", "One")), 2)
                2 ->
                    if (pageTwoAttempts++ == 0) error("temporary failure")
                    else PagedSearch(listOf(MediaItem("two", "Two")), 2)
                else -> error("unexpected page $page")
            }
        }
        val viewModel = SearchViewModel(source, session)

        viewModel.updateQuery("item")
        advanceUntilIdle()
        viewModel.loadMore()
        advanceUntilIdle()

        assertEquals(listOf("one"), viewModel.uiState.value.results.map { it.id })
        assertTrue(viewModel.uiState.value.loadMoreError)

        viewModel.loadMore()
        advanceUntilIdle()

        assertEquals(listOf("one", "two"), viewModel.uiState.value.results.map { it.id })
        assertFalse(viewModel.uiState.value.loadMoreError)
        assertEquals(2, pageTwoAttempts)
    }

    @Test
    fun libraryLoadsNextPageAndRemovesDuplicateItems() = runTest {
        val shows = Library("shows", "Shows", "tvshows")
        val source =
            FakeLibraryDataSource(
                libraries = listOf(shows),
                pages =
                    mapOf(
                        0 to
                            PagedLibrary(
                                shows,
                                listOf(MediaItem("one", "One"), MediaItem("two", "Two")),
                                3,
                            ),
                        2 to
                            PagedLibrary(
                                shows,
                                listOf(MediaItem("two", "Two"), MediaItem("three", "Three")),
                                3,
                            ),
                    ),
            )
        val viewModel = LibraryViewModel(source, session)
        advanceUntilIdle()

        assertEquals(listOf("one", "two"), viewModel.uiState.value.items.map { it.id })
        viewModel.loadMore()
        advanceUntilIdle()

        assertEquals(listOf("one", "two", "three"), viewModel.uiState.value.items.map { it.id })
        assertFalse(viewModel.uiState.value.loadingMore)
        assertFalse(viewModel.uiState.value.loadMoreError)
    }

    @Test
    fun librarySwitchDoesNotKeepCanceledPaginationLoading() =
        checkLibraryPaginationAfterReplacement { viewModel, secondLibrary ->
            viewModel.select(secondLibrary)
        }

    @Test
    fun libraryRefreshDoesNotKeepCanceledPaginationLoading() =
        checkLibraryPaginationAfterReplacement { viewModel, _ ->
            viewModel.refresh()
        }

    @Test
    fun librarySortDoesNotKeepCanceledPaginationLoading() =
        checkLibraryPaginationAfterReplacement { viewModel, _ ->
            viewModel.setSort(LibrarySort(LibrarySortBy.Title, SortOrder.Descending))
        }

    private fun checkLibraryPaginationAfterReplacement(
        replace: (LibraryViewModel, Library) -> Unit
    ) = runTest {
        val first = Library("first", "First", "movies")
        val second = Library("second", "Second", "movies")
        val oldPage = CompletableDeferred<Unit>()
        var firstPageRequests = 0
        var nextPageRequests = 0
        var oldPageFinished = false
        val source =
            FakeLibraryDataSource(libraries = listOf(first, second), pages = emptyMap()) {
                library,
                startIndex ->
                when (startIndex) {
                    0 -> {
                        firstPageRequests++
                        PagedLibrary(
                            library,
                            listOf(
                                MediaItem("first-${library.id}-$firstPageRequests", "First page")
                            ),
                            2,
                        )
                    }
                    1 -> {
                        if (++nextPageRequests == 1) {
                            withContext(NonCancellable) {
                                oldPage.await()
                                oldPageFinished = true
                                PagedLibrary(library, listOf(MediaItem("stale", "Stale page")), 2)
                            }
                        } else {
                            PagedLibrary(
                                library,
                                listOf(MediaItem("next-${library.id}", "Next page")),
                                2,
                            )
                        }
                    }
                    else -> error("Unexpected page offset: $startIndex")
                }
            }
        val viewModel = LibraryViewModel(source, session)
        advanceUntilIdle()
        viewModel.loadMore()
        runCurrent()
        try {
            assertTrue(viewModel.uiState.value.loadingMore)
            assertEquals(1, nextPageRequests)

            replace(viewModel, second)
            runCurrent()
            assertEquals(2, firstPageRequests)
            assertFalse(viewModel.uiState.value.loading)
            val libraryId = requireNotNull(viewModel.uiState.value.selected).id
            val firstPageId = "first-$libraryId-2"
            assertEquals(listOf(firstPageId), viewModel.uiState.value.items.map { it.id })

            oldPage.complete(Unit)
            runCurrent()
            assertTrue(oldPageFinished)
            assertEquals(listOf(firstPageId), viewModel.uiState.value.items.map { it.id })
            assertFalse(viewModel.uiState.value.loadingMore)

            viewModel.loadMore()
            advanceUntilIdle()
            assertEquals(2, nextPageRequests)
            assertEquals(
                listOf(firstPageId, "next-$libraryId"),
                viewModel.uiState.value.items.map { it.id },
            )
        } finally {
            oldPage.complete(Unit)
            runCurrent()
        }
    }

    @Test
    fun libraryFilterPreviewFallsBackOnFailedRequestsAndPropagatesCancellation() = runTest {
        val library = Library("movies", "Movies", "movies")
        var previewError: Exception? = null
        val source =
            FakeLibraryDataSource(
                libraries = listOf(library),
                pages = emptyMap(),
                pageResponse = { selected, _ ->
                    previewError?.let { throw it }
                    PagedLibrary(selected, emptyList(), 8)
                },
            )
        val viewModel = LibraryViewModel(source, session)
        advanceUntilIdle()
        val draft = LibraryFilters(genres = listOf("Drama"))

        assertEquals(8, viewModel.previewFilterCount(draft))
        previewError = IOException("Unavailable")
        assertNull(viewModel.previewFilterCount(draft))

        val cancellation = CancellationException("Preview replaced")
        previewError = cancellation
        assertSame(
            cancellation,
            runCatching { viewModel.previewFilterCount(draft) }.exceptionOrNull(),
        )
        assertEquals(LibraryFilters(), viewModel.uiState.value.filters)
    }

    @Test
    fun libraryYearFiltersKeepAnUnsetBoundForMoviesAndMusic() = runTest {
        val scenarios =
            listOf(
                LibraryFilters(yearFrom = 2020) to LibraryFilters(yearFrom = 2020),
                LibraryFilters(yearTo = 2020) to LibraryFilters(yearTo = 2020),
                LibraryFilters(yearFrom = 2021, yearTo = 2019) to
                    LibraryFilters(yearFrom = 2019, yearTo = 2021),
                LibraryFilters() to LibraryFilters(),
            )

        for (collectionType in listOf("movies", "music")) {
            val library = Library(collectionType, collectionType, collectionType)
            val source = FakeLibraryDataSource(libraries = listOf(library), pages = emptyMap())
            val viewModel = LibraryViewModel(source, session)
            advanceUntilIdle()

            for ((input, expected) in scenarios) {
                val previousRequests = source.requestedFilters.size
                viewModel.setFilters(input)
                advanceUntilIdle()

                assertEquals(
                    "$collectionType: $input",
                    previousRequests + 1,
                    source.requestedFilters.size,
                )
                assertEquals("$collectionType: $input", expected, source.requestedFilters.last())
            }
        }
    }

    @Test
    fun libraryStaysLoadingUntilInitialPageCompletes() = runTest {
        val shows = Library("shows", "Shows", "tvshows")
        val pageGate = CompletableDeferred<Unit>()
        val source =
            FakeLibraryDataSource(
                libraries = listOf(shows),
                pages = mapOf(0 to PagedLibrary(shows, listOf(MediaItem("one", "One")), 1)),
                pageGate = pageGate,
            )
        val viewModel = LibraryViewModel(source, session)

        runCurrent()

        assertTrue(viewModel.uiState.value.loading)
        assertEquals(shows, viewModel.uiState.value.selected)
        assertTrue(viewModel.uiState.value.items.isEmpty())

        pageGate.complete(Unit)
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.loading)
        assertEquals(listOf("one"), viewModel.uiState.value.items.map { it.id })
    }

    @Test
    fun librarySortIsRestoredAndChangesReloadAndPersist() = runTest {
        val shows = Library("shows", "Shows", "tvshows")
        val restored = LibrarySort(LibrarySortBy.Title, SortOrder.Ascending)
        val source =
            FakeLibraryDataSource(
                libraries = listOf(shows),
                storedSorts = mapOf(shows.id to restored),
                pages = mapOf(0 to PagedLibrary(shows, listOf(MediaItem("one", "One")), 1)),
            )
        val viewModel = LibraryViewModel(source, session)
        advanceUntilIdle()
        assertEquals(restored, viewModel.uiState.value.sort)

        val nextSort = LibrarySort(LibrarySortBy.Release, SortOrder.Descending)
        viewModel.setSort(nextSort)
        advanceUntilIdle()

        assertEquals(nextSort, viewModel.uiState.value.sort)
        assertEquals(nextSort, source.savedSort)
        assertEquals(nextSort, source.requestedSorts.last())
    }

    @Test
    fun librarySortIsRestoredIndependentlyForEachLibrary() = runTest {
        val shows = Library("shows", "Shows", "tvshows")
        val movies = Library("movies", "Movies", "movies")
        val showsSort = LibrarySort(LibrarySortBy.Title, SortOrder.Ascending)
        val moviesSort = LibrarySort(LibrarySortBy.Runtime, SortOrder.Descending)
        val source =
            FakeLibraryDataSource(
                libraries = listOf(shows, movies),
                storedSorts = mapOf(shows.id to showsSort),
                pages = mapOf(0 to PagedLibrary(shows, listOf(MediaItem("show", "Show")), 1)),
            )
        val viewModel = LibraryViewModel(source, session)
        advanceUntilIdle()
        assertEquals(showsSort, viewModel.uiState.value.sort)

        viewModel.select(movies)
        advanceUntilIdle()
        assertEquals(
            LibrarySort(LibrarySortBy.Added, SortOrder.Descending),
            viewModel.uiState.value.sort,
        )
        viewModel.setSort(moviesSort)
        advanceUntilIdle()

        viewModel.select(shows)
        advanceUntilIdle()
        assertEquals(showsSort, viewModel.uiState.value.sort)
        assertEquals(moviesSort, source.savedSorts["movies"])
    }
}

private class FakeSearchDataSource(private val response: suspend (String, Int) -> PagedSearch) :
    SearchDataSource {
    val queries = mutableListOf<String>()
    val pages = mutableListOf<Int>()
    val filters = mutableListOf<SearchFilter>()

    override suspend fun clearSession() = Unit

    override suspend fun search(session: AuthSession, query: String, page: Int): PagedSearch {
        queries += query
        pages += page
        return response(query, page)
    }

    override suspend fun search(
        session: AuthSession,
        query: String,
        page: Int,
        filter: SearchFilter,
    ): PagedSearch {
        filters += filter
        return search(session, query, page)
    }
}

private class FakeLibraryDataSource(
    private val libraries: List<Library>,
    private val pages: Map<Int, PagedLibrary>,
    private val storedSorts: Map<String, LibrarySort> = emptyMap(),
    private val pageGate: CompletableDeferred<Unit>? = null,
    private val pageResponse: (suspend (Library, Int) -> PagedLibrary)? = null,
) : LibraryDataSource {
    var savedSort: LibrarySort? = null
    val savedSorts = mutableMapOf<String, LibrarySort>()
    val requestedSorts = mutableListOf<LibrarySort>()
    val requestedFilters = mutableListOf<LibraryFilters>()

    override suspend fun clearSession() = Unit

    override suspend fun libraries(session: AuthSession): List<Library> = libraries

    override suspend fun libraryPage(
        session: AuthSession,
        library: Library,
        startIndex: Int,
        limit: Int,
        sort: LibrarySort,
        filters: LibraryFilters,
    ): PagedLibrary {
        requestedSorts += sort
        requestedFilters += filters
        pageGate?.await()
        return pageResponse?.invoke(library, startIndex)
            ?: pages[startIndex]
            ?: PagedLibrary(library, emptyList(), 0)
    }

    override suspend fun cachedLibrarySort(userId: String, libraryId: String): LibrarySort? =
        storedSorts[libraryId]

    override suspend fun saveLibrarySort(userId: String, libraryId: String, sort: LibrarySort) {
        savedSort = sort
        savedSorts[libraryId] = sort
    }
}
