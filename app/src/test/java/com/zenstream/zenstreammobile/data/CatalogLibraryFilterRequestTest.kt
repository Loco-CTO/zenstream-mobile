package com.zenstream.zenstreammobile.data

import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.model.Library
import com.zenstream.zenstreammobile.model.LibraryFilters
import com.zenstream.zenstreammobile.model.LibrarySort
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CatalogLibraryFilterRequestTest {
    @Test
    fun libraryPagesRequestFacetOptionsOnlyWhenNeeded() = runBlocking {
        val movies = Library("movie-library", "Movies", "movies")
        val music = Library("music-library", "Music", "music")
        val api = CatalogApi()
        val sort = LibrarySort()
        val optionsParameter = "includeFilterOptions"
        MockWebServer().use { server ->
            server.start()
            val session =
                AuthSession(server.url("/").toString().trimEnd('/'), "test-token", "user-1", "Test")
            server.enqueue(
                MockResponse()
                    .setBody("""{"total":12,"items":[],"filterOptions":{"genres":["Drama"]}}""")
            )
            val firstPage = api.fetchLibraryPage(session, movies, 0, 20, sort)
            val firstRequest = checkNotNull(server.takeRequest(3, TimeUnit.SECONDS)?.requestUrl)
            assertEquals("/api/catalog/items", firstRequest.encodedPath)
            assertEquals("true", firstRequest.queryParameter(optionsParameter))
            assertEquals(listOf("Drama"), firstPage.filterOptions?.genres)

            val countResponse = """{"total":8,"items":[]}"""
            server.enqueue(MockResponse().setBody(countResponse))
            val artist = "Track artist"
            val countPage =
                api.fetchLibraryPage(
                    session,
                    music,
                    0,
                    1,
                    sort,
                    LibraryFilters(artists = listOf(artist, artist)),
                    includeFilterOptions = false,
                )
            val countRequest = checkNotNull(server.takeRequest(3, TimeUnit.SECONDS)?.requestUrl)
            assertEquals("/api/catalog/music/albums", countRequest.encodedPath)
            assertEquals(listOf(artist), countRequest.queryParameterValues("artist"))
            assertEquals("1", countRequest.queryParameter("pageSize"))
            assertNull(countRequest.queryParameter(optionsParameter))
            assertEquals(8, countPage.totalRecordCount)
            assertNull(countPage.filterOptions)

            server.enqueue(MockResponse().setBody(countResponse))
            api.fetchLibraryPage(session, movies, 20, 20, sort)
            val nextRequest = checkNotNull(server.takeRequest(3, TimeUnit.SECONDS)?.requestUrl)
            assertEquals("2", nextRequest.queryParameter("page"))
            assertNull(nextRequest.queryParameter(optionsParameter))
        }
    }
}
