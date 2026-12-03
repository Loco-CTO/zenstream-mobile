package com.zenstream.zenstreammobile.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.zenstream.zenstreammobile.model.AuthSession
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaybackReadinessHttpTest {
    @Test
    fun pollingAcceptsCompletedPublishedPlaylistWhenReadyWasMissed() = runBlocking {
        for (mode in listOf("video-transcode", "audio-transcode", "remux")) {
            MockWebServer().use { server ->
                server.start()
                server.enqueue(item())
                server.enqueue(negotiation(mode))
                server.enqueue(status("starting", published = false))
                server.enqueue(status("completed", published = false))
                server.enqueue(status("completed", published = true))
                server.enqueue(MockResponse().setBody("""{"segments":[]}"""))
                // Turn an unexpected extra request into an immediate, reproducible failure.
                server.enqueue(MockResponse().setResponseCode(418))
                val playback =
                    CatalogApi(deviceId = "device-id").playback(account(server), "item-1")
                assertEquals(mode, playback.mode)
                assertEquals("completed", playback.sessionState)
                assertEquals("/api/playback/sessions/short-hls/master.m3u8", playback.url)
                assertRequest(server, "GET", "/api/catalog/items/item-1")
                assertRequest(server, "POST", "/api/playback/items/item-1/negotiate")
                repeat(3) { assertRequest(server, "GET", "/api/playback/sessions/short-hls") }
                assertRequest(
                    server,
                    "GET",
                    "/api/playback/items/item-1/segments?sourceId=source-1",
                )
                assertNull(server.takeRequest(250, TimeUnit.MILLISECONDS))
            }
        }
    }

    @Test
    fun pollingStillRejectsFailedExpiredOrStoppingEvenWithPublishedFiles() = runBlocking {
        for (state in listOf("failed", "expired", "stopping")) {
            MockWebServer().use { server ->
                server.start()
                server.enqueue(item())
                server.enqueue(negotiation("video-transcode"))
                server.enqueue(status(state, published = true))
                server.enqueue(MockResponse().setResponseCode(418))
                val result = runCatching {
                    CatalogApi(deviceId = "device-id").playback(account(server), "item-1")
                }
                assertEquals("FIXTURE_TERMINAL", result.exceptionOrNull()?.message)
                assertRequest(server, "GET", "/api/catalog/items/item-1")
                assertRequest(server, "POST", "/api/playback/items/item-1/negotiate")
                assertRequest(server, "GET", "/api/playback/sessions/short-hls")
                assertNull(server.takeRequest(250, TimeUnit.MILLISECONDS))
            }
        }
    }

    private fun account(server: MockWebServer) =
        AuthSession(server.url("/").toString().trimEnd('/'), "test-token", "user-1", "Test")

    private fun item() =
        MockResponse()
            .setBody("""{"id":"item-1","type":"movie","metadata":{"title":"Short clip"}}""")

    private fun negotiation(mode: String) =
        MockResponse()
            .setBody(
                """{"mode":"$mode","sessionState":"starting","sessionId":"short-hls","url":"/api/playback/sessions/short-hls/master.m3u8","mimeType":"application/vnd.apple.mpegurl","source":{"id":"source-1","streams":[]}}"""
            )

    private fun status(state: String, published: Boolean) =
        MockResponse()
            .setBody(
                """{"sessionId":"short-hls","sessionState":"$state","playlistReady":$published,"segmentCount":${if (published) 1 else 0},"processAlive":${state == "starting"},"errorCode":${if (state in setOf("failed", "expired", "stopping")) "\"FIXTURE_TERMINAL\"" else "null"}}"""
            )

    private fun assertRequest(server: MockWebServer, method: String, path: String) {
        val request = requireNotNull(server.takeRequest(1, TimeUnit.SECONDS))
        assertEquals(method, request.method)
        assertEquals(path, request.path)
        assertEquals("Bearer test-token", request.getHeader("Authorization"))
    }
}
