package com.zenstream.zenstreammobile.data

import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.model.ViewerCommand
import com.zenstream.zenstreammobile.model.ViewerCommandAck
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val VIEWER_ID = "viewer-1"

class HlsViewerControlTest {
    private val session = AuthSession("http://localhost", "token", "user-1", "Ada")

    @Test
    fun pausedViewerCanReceiveResumeAndSendItsPlayheadWithoutMediaRequests() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"ticket":"socket-ticket"}"""))
            val resumeCommand = CompletableDeferred<ViewerCommand>()
            val pausedState = CompletableDeferred<JSONObject>()
            val pingState = CompletableDeferred<JSONObject>()
            val resumedState = CompletableDeferred<JSONObject>()
            server.enqueue(
                MockResponse()
                    .withWebSocketUpgrade(
                        object : WebSocketListener() {
                            override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
                                webSocket.send("invalid json")
                                webSocket.send("""{"type":"ready","keepaliveIntervalMs":15000}""")
                            }

                            override fun onMessage(webSocket: WebSocket, text: String) {
                                val state = JSONObject(text)
                                if (state.optBoolean("paused")) {
                                    if (pausedState.complete(state)) {
                                        webSocket.send("""{"type":"ping"}""")
                                    } else if (pingState.complete(state)) {
                                        webSocket.send(
                                            """{"type":"commands","commands":[{"id":"resume-1","action":"resume"}]}"""
                                        )
                                    }
                                } else {
                                    resumedState.complete(state)
                                    webSocket.close(1008, "Viewer ended")
                                }
                            }
                        }
                    )
            )
            val localSession = session.copy(serverUrl = server.url("/").toString().trimEnd('/'))
            var paused = true
            val control =
                HlsViewerControl(
                    session = localSession,
                    viewerId = VIEWER_ID,
                    getTicket = { CatalogApi().playbackSocketTicket(localSession) },
                    getState = { HlsViewerControl.State(51.25, 120.0, paused) },
                    onCommands = { commands -> resumeCommand.complete(commands.single()) },
                )
            val client = launch { control.run() }
            try {
                withTimeout(5_000) {
                    val first = pausedState.await()
                    val command = resumeCommand.await()
                    assertEquals(first.toString(), pingState.await().toString())
                    assertTrue(control.isReady)
                    assertEquals("resume", command.action)
                    paused = false
                    control.sendState(ViewerCommandAck(command.id, true))
                    val resumed = resumedState.await()
                    assertFalse(resumed.getBoolean("paused"))
                    assertEquals(51.25, first.getDouble("positionSeconds"), 0.0)
                    assertEquals(51.25, resumed.getDouble("positionSeconds"), 0.0)
                    val ack = resumed.getJSONArray("commandAcks").getJSONObject(0)
                    assertEquals("resume-1", ack.getString("id"))
                    assertTrue(ack.getBoolean("success"))
                    assertEquals("/api/auth/socket-ticket", server.takeRequest().path)
                    assertEquals(
                        "/api/ws/playback/viewers/$VIEWER_ID?ticket=socket-ticket",
                        server.takeRequest().path,
                    )
                    client.join()
                    assertFalse(control.isReady)
                    assertEquals(2, server.requestCount)
                }
            } finally {
                client.cancelAndJoin()
            }
        }
    }

    @Test
    fun retriesRejectedSocketUpgradeWithAFreshTicket() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(503))
            val localSession = session.copy(serverUrl = server.url("/").toString().trimEnd('/'))
            var attempts = 0
            val control =
                HlsViewerControl(
                    session = localSession,
                    viewerId = VIEWER_ID,
                    getTicket = {
                        attempts += 1
                        if (attempts == 1) "first-ticket"
                        else throw CatalogException(401, "authentication required")
                    },
                    getState = { error("The rejected socket must never report state") },
                    onCommands = { error("The rejected socket must never receive commands") },
                )

            withTimeout(5_000) { control.run() }
            assertEquals(2, attempts)
            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun retriesTemporaryTicketFailuresAndStopsOnUnauthorizedTicket() = runTest {
        var attempts = 0
        val control =
            HlsViewerControl(
                session = session,
                viewerId = VIEWER_ID,
                getTicket = {
                    attempts += 1
                    when (attempts) {
                        1 -> throw IOException("network unavailable")
                        2 -> throw JSONException("malformed response")
                        else -> throw CatalogException(401, "authentication required")
                    }
                },
                getState = { error("No connection should be established") },
                onCommands = { error("No commands should be delivered") },
            )

        withTimeout(5_000) { control.run() }
        assertEquals(3, attempts)
    }
}
