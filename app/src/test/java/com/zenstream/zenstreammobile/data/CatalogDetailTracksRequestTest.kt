package com.zenstream.zenstreammobile.data

import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.ui.awaitStoredDetailSource
import com.zenstream.zenstreammobile.ui.loadedDetailState
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class CatalogDetailTracksRequestTest {
    @Test
    fun watchedRefreshWaitsForStoredTracksUsingOnlyTheDetailHeader() = runTest {
        MockWebServer().use { server ->
            server.start()
            val session =
                AuthSession(server.url("/").toString().trimEnd('/'), "token", "user", "Test")
            val api = CatalogApi()
            val item = """{"id":"movie","name":"Film","type":"movie"}"""
            server.enqueue(MockResponse().setBody("{}"))
            server.enqueue(
                MockResponse().setBody("""{"item":$item,"playbackSourcePending":true}""")
            )
            server.enqueue(
                MockResponse()
                    .setBody(
                        """{"item":$item,"playbackSource":{"id":"source","streams":[{"index":4,"type":"subtitle"}]}}"""
                    )
            )

            api.setPlayed(session, "movie", true)
            val pending = api.detail(session, "movie")
            assertFalse(loadedDetailState(pending, null).trackError)
            val source = awaitStoredDetailSource { api.detail(session, "movie", headerOnly = true) }
            assertEquals("source", source?.id)
            assertEquals(4, source?.mediaStreams?.single()?.index)

            val mutation = checkNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            assertEquals("PATCH", mutation.method)
            assertEquals("/api/catalog/items/movie/state", mutation.path)
            assertEquals("""{"played":true}""", mutation.body.readUtf8())
            val initial = checkNotNull(server.takeRequest(3, TimeUnit.SECONDS)?.requestUrl)
            assertEquals("/api/catalog/items/movie/detail", initial.encodedPath)
            val retry = checkNotNull(server.takeRequest(3, TimeUnit.SECONDS)?.requestUrl)
            assertEquals("header", retry.queryParameter("section"))
        }
    }
}
