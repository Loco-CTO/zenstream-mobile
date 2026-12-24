package com.zenstream.zenstreammobile.offline

import com.zenstream.zenstreammobile.model.Library
import com.zenstream.zenstreammobile.model.LibraryFilters
import com.zenstream.zenstreammobile.model.LibrarySort
import com.zenstream.zenstreammobile.model.MediaItem
import com.zenstream.zenstreammobile.model.SearchFilter
import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadCatalogueTest {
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
