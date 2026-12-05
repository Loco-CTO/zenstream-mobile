package com.zenstream.zenstreammobile.data

import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.model.ViewerCommandAck
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HlsViewerControlTest {
    @Test
    fun pausedViewerCanReceiveResumeAndSendItsPlayheadWithoutMediaRequests() = runBlocking {
        MockWebServer().use { server ->
            val pausedState = CompletableDeferred<JSONObject>()
            val resumedState = CompletableDeferred<JSONObject>()
            server.enqueue(
                MockResponse()
                    .withWebSocketUpgrade(
                        object : WebSocketListener() {
                            override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
                                webSocket.send("""{"type":"ready"}""")
                            }

                            override fun onMessage(webSocket: WebSocket, text: String) {
                                val state = JSONObject(text)
                                if (state.optBoolean("paused")) {
                                    pausedState.complete(state)
                                    webSocket.send(
                                        """{"type":"commands","commands":[{"id":"resume-1","action":"resume"}]}"""
                                    )
                                } else {
                                    resumedState.complete(state)
                                }
                            }
                        }
                    )
            )
            val session = AuthSession(server.url("/").toString(), "token", "user-1", "Ada")
            var paused = true
            lateinit var control: HlsViewerControl
            control =
                HlsViewerControl(
                    session = session,
                    viewerId = "viewer-1",
                    getTicket = { "socket-ticket" },
                    getState = { HlsViewerControl.State(51.25, 120.0, paused) },
                    onCommands = { commands ->
                        val command = commands.single()
                        assertEquals("resume", command.action)
                        paused = false
                        control.sendState(ViewerCommandAck(command.id, true))
                    },
                )
            val client = launch { control.run() }
            try {
                withTimeout(5_000) {
                    val first = pausedState.await()
                    val resumed = resumedState.await()
                    assertEquals(51.25, first.getDouble("positionSeconds"), 0.0)
                    assertEquals(51.25, resumed.getDouble("positionSeconds"), 0.0)
                    val ack = resumed.getJSONArray("commandAcks").getJSONObject(0)
                    assertEquals("resume-1", ack.getString("id"))
                    assertTrue(ack.getBoolean("success"))
                    assertEquals(
                        "/api/ws/playback/viewers/viewer-1?ticket=socket-ticket",
                        server.takeRequest().path,
                    )
                }
            } finally {
                client.cancelAndJoin()
            }
        }
    }
}
