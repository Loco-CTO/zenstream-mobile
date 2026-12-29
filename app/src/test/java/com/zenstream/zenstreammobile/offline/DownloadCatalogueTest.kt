package com.zenstream.zenstreammobile.offline

import com.zenstream.zenstreammobile.model.Library
import com.zenstream.zenstreammobile.model.LibraryFilters
import com.zenstream.zenstreammobile.model.LibrarySort
import com.zenstream.zenstreammobile.model.MediaItem
import com.zenstream.zenstreammobile.model.SearchFilter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DownloadCatalogueTest {
    @Test
    fun featuredSkipsMusicAndMissingBackdropsAcrossPages() = runBlocking {
        val items =
            listOf(
                MediaItem("album", "Album", "MusicAlbum"),
                MediaItem("no-art", "No art", "Movie"),
                MediaItem("series", "Series", "Series"),
                MediaItem("series", "Duplicate", "Series"),
                MediaItem("movie", "Movie", "Movie"),
                MediaItem("episode", "Episode", "Episode"),
            )
        val pages = mutableListOf<Int>()
        val inspected = mutableListOf<String>()
        val featured =
            selectOfflineFeaturedItems(
                page = { offset ->
                    pages += offset
                    items.drop(offset).take(2)
                },
                hasBackdrop = { item ->
                    inspected += item.id
                    item.id in setOf("series", "movie", "episode")
                },
                limit = 2,
                pageSize = 2,
            )
        assertEquals(listOf(0, 2, 4), pages)
        assertEquals(listOf("no-art", "series", "movie"), inspected)
        assertEquals(listOf("series", "movie"), featured.map { it.id })
    }

    @Test
    fun featuredKeepsVideoTitlesWhenNoLocalBackdropExists() = runBlocking {
        val featured =
            selectOfflineFeaturedItems(
                page = { listOf(MediaItem("movie", "Movie", "Movie")) },
                hasBackdrop = { false },
                pageSize = 2,
            )
        assertEquals(listOf("movie"), featured.map { it.id })
    }

    @Test
    fun featuredFillsRemainingPlacesWithoutDuplicatingBackdrops() = runBlocking {
        val items =
            listOf(
                MediaItem("first", "First", "Movie"),
                MediaItem("second", "Second", "Series"),
                MediaItem("third", "Third", "Movie"),
            )
        val featured =
            selectOfflineFeaturedItems(
                page = { offset -> items.drop(offset).take(2) },
                hasBackdrop = { it.id == "third" },
                limit = 3,
                pageSize = 2,
            )
        assertEquals(listOf("third", "first", "second"), featured.map { it.id })
    }

    @Test
    fun featuredRejectsInvalidLimits() {
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { selectOfflineFeaturedItems({ emptyList() }, { true }, limit = 0) }
        }
    }

    @Test
    fun filtersBeforePagingWithoutInferringFavouriteMembership() {
        val rows =
            listOf(MediaItem("a", "同じ", "Movie"), MediaItem("b", "同じ", "Movie", favorite = true))
        val page =
            downloadedPage(
                Library("original", "Movies", "movies"),
                rows,
                0,
                1,
                LibrarySort(),
                LibraryFilters(favoritesOnly = true),
            )
        assertEquals("original", page.library.id)
        assertEquals("b", page.items.single().id)
        assertEquals(1, page.totalRecordCount)
    }

    @Test
    fun preservesSearchTypesAndIds() {
        val items = listOf(MediaItem("s", "作品", "Series"), MediaItem("t", "作品", "Audio"))
        val result = downloadedSearch(items, 1, SearchFilter.Track)
        assertEquals("t", result.items.single().id)
        assertEquals(1, result.facets.series)
        assertEquals(2, result.facets.all)
    }
}
