package com.zenstream.zenstreammobile.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.ui.syncplayTimelineTarget
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SyncplayManagerClockTest {
    @Test
    fun reconnectAcceptsSlowerCurrentReplyWithoutMovingPausedRoom() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store =
            SessionStore(
                context,
                dataStoreName =
                    "${INSTRUMENTATION_SESSION_DATA_STORE_NAME}_clock_${UUID.randomUUID()}",
            )
        val wall = AtomicLong(1_790_000_000_000L)
        val elapsed = AtomicLong(1_000L)
        val probes = LinkedBlockingQueue<Probe>()
        val room =
            JSONObject()
                .put("id", "room-clock")
                .put("name", "Clock test")
                .put("hostUserId", "user")
                .put("itemId", "item")
                .put("playbackState", "paused")
                .put("position", 17)
                .put("anchorPosition", 17)
                .put("anchorServerTime", 1_790_000_000)
                .put("effectiveAt", 1_790_000_000)
                .put(
                    "members",
                    JSONArray()
                        .put(
                            JSONObject()
                                .put("userId", "user")
                                .put("participantId", store.syncplayParticipantId())
                                .put("watchingTogether", true)
                                .put("role", "host")
                        ),
                )
        val listener =
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val value = JSONObject(text)
                    if (value.optString("type") == "clock") {
                        probes.add(Probe(webSocket, value.getDouble("clientSentAt")))
                    }
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(code, reason)
                }
            }
        MockWebServer().use { server ->
            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse =
                        when {
                            request.path == "/api/auth/socket-ticket" ->
                                MockResponse().setBody("{\"ticket\":\"clock-ticket\"}")
                            request.path == "/api/syncplay/groups" ->
                                MockResponse()
                                    .setBody(
                                        JSONObject().put("groups", JSONArray().put(room)).toString()
                                    )
                            request.path?.startsWith("/api/ws/syncplay") == true ->
                                MockResponse().withWebSocketUpgrade(listener)
                            else -> MockResponse().setResponseCode(404)
                        }
                }
            server.start()
            val manager =
                SyncplayManager(
                    AuthSession(server.url("/").toString().trimEnd('/'), "token", "user", "Alex"),
                    store,
                    clock = SyncplayClock(wall::get, elapsed::get),
                )
            try {
                val initial = awaitProbe(probes)
                val firstServerEpoch = initial.echo + 20.0
                elapsed.addAndGet(2)
                initial.reply(firstServerEpoch)
                awaitClock(manager, firstServerEpoch + 0.001)

                // Simulate a change of wall time and 3 seconds for which the app
                // did not schedule work; only monotonic elapsed time advances.
                wall.addAndGet(3_600_000)
                elapsed.addAndGet(3_000)
                assertEquals(firstServerEpoch + 3.001, manager.serverNow(), EPSILON)
                assertPaused(manager)

                assertTrue(initial.socket.close(1000, "Replace transport"))
                val replacement = awaitProbe(probes)
                assertTrue(replacement.socket !== initial.socket)
                assertEquals(initial.echo + 3.002, replacement.echo, EPSILON)
                assertEquals(firstServerEpoch + 3.001, manager.serverNow(), EPSILON)

                elapsed.addAndGet(400)
                replacement.reply(firstServerEpoch + 600.0, initial.echo)
                val secondServerEpoch = firstServerEpoch + 60.0
                replacement.reply(secondServerEpoch)
                awaitClock(manager, secondServerEpoch + 0.200)
                assertPaused(manager)
            } finally {
                manager.stop()
                store.clearAll()
            }
        }
    }

    private suspend fun awaitProbe(probes: LinkedBlockingQueue<Probe>): Probe =
        checkNotNull(withContext(Dispatchers.IO) { probes.poll(15, TimeUnit.SECONDS) })

    private suspend fun awaitClock(manager: SyncplayManager, expected: Double) {
        withTimeout(3_000) {
            while (abs(manager.serverNow() - expected) > EPSILON) delay(10)
        }
    }

    private suspend fun assertPaused(manager: SyncplayManager) {
        val room =
            withTimeout(3_000) {
                while (manager.state.value.active == null) delay(10)
                checkNotNull(manager.state.value.active)
            }
        val target = syncplayTimelineTarget(room, manager.serverNow())
        assertFalse(target.shouldPlay)
        assertEquals(17.0, target.positionSeconds, EPSILON)
        assertEquals("paused", room.playbackState)
    }

    private data class Probe(val socket: WebSocket, val echo: Double) {
        fun reply(serverEpoch: Double, clientSentAt: Double = echo) {
            assertTrue(
                socket.send(
                    JSONObject()
                        .put("type", "clock")
                        .put("clientSentAt", clientSentAt)
                        .put("serverReceivedAt", serverEpoch)
                        .put("serverSentAt", serverEpoch)
                        .toString()
                )
            )
        }
    }

    private companion object {
        const val EPSILON = 0.000_01
    }
}
