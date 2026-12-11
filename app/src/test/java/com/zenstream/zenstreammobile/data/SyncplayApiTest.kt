package com.zenstream.zenstreammobile.data

import com.zenstream.zenstreammobile.model.AuthSession
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncplayApiTest {
    @Test
    fun unauthorizedRequestsRetryWithTheRefreshedSession() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(
                MockResponse()
                    .setResponseCode(401)
                    .setBody("""{"detail":"Authentication required."}""")
            )
            server.enqueue(
                MockResponse()
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"groups":[]}""")
            )

            val session =
                AuthSession(
                    serverUrl = server.url("/").toString().removeSuffix("/"),
                    token = "expired",
                    userId = "user-1",
                    username = "Ada",
                )
            val refreshed = session.copy(token = "rotated")
            val api =
                SyncplayApi(
                    httpClient = OkHttpClient(),
                    requestAuthenticator =
                        SyncplayRequestAuthenticator { expected, request ->
                            try {
                                request(expected)
                            } catch (error: SyncplayException) {
                                if (error.statusCode != 401) throw error
                                request(refreshed)
                            }
                        },
                )

            assertTrue(api.groups(session, "participant-1").isEmpty())
            assertEquals(
                "Bearer expired",
                server.takeRequest(1, TimeUnit.SECONDS)?.getHeader("Authorization"),
            )
            assertEquals(
                "Bearer rotated",
                server.takeRequest(1, TimeUnit.SECONDS)?.getHeader("Authorization"),
            )
        }
    }

    @Test
    fun sendsSpeedCommandWithoutReplacingTheRoomPositionOrPlaybackIntent() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(
                MockResponse()
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"id":"room","revision":5,"playbackRate":1.5}""")
            )
            val session =
                AuthSession(
                    serverUrl = server.url("/").toString().removeSuffix("/"),
                    token = "token",
                    userId = "user",
                    username = "Ada",
                )
            val room = parseSyncplayGroup(JSONObject("""{"id":"room","revision":4}"""))

            assertNull(room.playbackRate)
            val updated =
                SyncplayApi(httpClient = OkHttpClient())
                    .command(
                        session,
                        "participant",
                        room,
                        "speed",
                        itemId = "movie",
                        playbackRate = 1.5f,
                    )
            val request = checkNotNull(server.takeRequest(1, TimeUnit.SECONDS))
            val body = JSONObject(request.body.readUtf8())
            assertEquals("/api/syncplay/groups/room/command", request.path)
            assertEquals("speed", body.getString("action"))
            assertEquals("movie", body.getString("itemId"))
            assertEquals(1.5, body.getDouble("playbackRate"), 0.0)
            assertEquals(4, body.getInt("expectedRevision"))
            assertFalse(body.has("position"))
            assertFalse(body.has("playing"))
            assertEquals(1.5f, updated.playbackRate)
        }
    }

    @Test
    fun failedUserActionsAreContainedAndCancellationStillPropagates() = runBlocking {
        assertNull(runSyncplayAction { throw SyncplayException(401, "Authentication required") })

        val cancellation = CancellationException("cancelled")
        try {
            runSyncplayAction<Unit> { throw cancellation }
        } catch (error: CancellationException) {
            assertTrue(error === cancellation)
            return@runBlocking
        }
        throw AssertionError("Cancellation must propagate")
    }

    @Test
    fun recoveryBackoffIsBoundedAndOnlyTransientHttpFailuresRetry() {
        assertEquals(
            listOf(500L, 1_000L, 2_000L, 4_000L, 8_000L, 10_000L, 10_000L),
            (0..6).map(::syncplayRecoveryRetryMillis),
        )
        listOf(429, 500, 503).forEach {
            assertTrue(syncplayFailureIsRetryable(SyncplayException(it, "failure")))
        }
        listOf(401, 403, 404, 409, 410).forEach {
            assertFalse(syncplayFailureIsRetryable(SyncplayException(it, "failure")))
        }
    }

    @Test
    fun oldSnapshotsCannotRemoveMembershipEstablishedDuringTheRequest() {
        val group = parseSyncplayGroup(JSONObject().put("id", "room").put("revision", 4))
        assertFalse(syncplaySnapshotCanRemove(null, group))
        assertFalse(syncplaySnapshotCanRemove(group, group.copy(revision = 5)))
        assertTrue(syncplaySnapshotCanRemove(group, group))
    }

    @Test
    fun parsesCanonicalGroupTimelineAndMembers() {
        val group =
            parseSyncplayGroup(
                JSONObject()
                    .put("id", "room-1")
                    .put("name", "Ada's group")
                    .put("hostUserId", "user-1")
                    .put("hostName", "Ada")
                    .put("allowViewerControls", true)
                    .put("itemId", "episode-7")
                    .put("position", 12.5)
                    .put("playing", true)
                    .put("revision", 8)
                    .put("timelineRevision", 6)
                    .put("mediaGeneration", 3)
                    .put("anchorPosition", 12.5)
                    .put("anchorServerTime", 100.0)
                    .put("effectiveAt", 101.0)
                    .put("playbackState", "playing")
                    .put(
                        "members",
                        JSONArray()
                            .put(
                                JSONObject()
                                    .put("userId", "user-1")
                                    .put("participantId", "device-1")
                                    .put("username", "Ada")
                                    .put("watchingTogether", true)
                                    .put("viewing", true)
                                    .put("loading", false)
                                    .put("readyGeneration", 3)
                                    .put("role", "host")
                            ),
                    )
            )

        assertEquals("room-1", group.id)
        assertEquals("episode-7", group.itemId)
        assertTrue(group.allowViewerControls)
        assertEquals(6, group.timelineRevision)
        assertEquals("device-1", group.members.single().participantId)
        assertFalse(group.members.single().loading)
    }

    @Test
    fun groupCollectionParsesEmptyAndPopulatedPayloads() {
        assertTrue((null as JSONArray?).toGroups().isEmpty())
        assertEquals(
            listOf("room-1"),
            JSONArray()
                .put(JSONObject().put("id", "room-1").put("members", JSONArray()))
                .toGroups()
                .map { it.id },
        )
    }

    @Test
    fun parsesJsonNullMediaIdAsNoMedia() {
        val nullGroup =
            parseSyncplayGroup(JSONObject().put("id", "room-1").put("itemId", JSONObject.NULL))
        val stringNullGroup =
            parseSyncplayGroup(JSONObject().put("id", "room-2").put("itemId", "null"))

        assertNull(nullGroup.itemId)
        assertNull(stringNullGroup.itemId)
    }

    @Test
    fun rejectsPresenceReportsFromSupersededSyncplayTimelines() {
        val current =
            parseSyncplayGroup(
                JSONObject()
                    .put("id", "room-1")
                    .put("itemId", "item-1")
                    .put("mediaGeneration", 3)
                    .put("timelineRevision", 7)
            )

        assertTrue(syncplayPresenceReportIsCurrent(current, current))
        assertFalse(syncplayPresenceReportIsCurrent(current.copy(timelineRevision = 6), current))
        assertFalse(syncplayPresenceReportIsCurrent(current.copy(mediaGeneration = 2), current))
        assertFalse(syncplayPresenceReportIsCurrent(current.copy(itemId = "item-2"), current))
    }

    @Test
    fun lifecyclePresenceMayUseTheCurrentTimelineAfterItBecomesStale() {
        val current =
            parseSyncplayGroup(
                JSONObject()
                    .put("id", "room-1")
                    .put("itemId", "item-1")
                    .put("mediaGeneration", 3)
                    .put("timelineRevision", 7)
            )

        assertTrue(
            syncplayPresenceReportCanSend(
                current.copy(timelineRevision = 6),
                current,
                lifecycle = true,
            )
        )
        assertFalse(
            syncplayPresenceReportCanSend(
                current.copy(timelineRevision = 6),
                current,
                lifecycle = false,
            )
        )
        assertFalse(
            syncplayPresenceReportCanSend(
                current.copy(id = "room-2"),
                current,
                lifecycle = true,
            )
        )
    }

    @Test
    fun immediateReadyPresenceIsNotTreatedAsLifecycleCritical() {
        assertFalse(syncplayPresenceReportIsCritical(viewing = true, pauseRoom = false))
        assertTrue(syncplayPresenceReportIsCritical(viewing = false, pauseRoom = false))
        assertTrue(syncplayPresenceReportIsCritical(viewing = true, pauseRoom = true))
    }

    @Test
    fun syncplaySocketDoesNotExpireDuringAnIdleRoom() {
        val client = syncplaySocketClient()

        assertEquals(0, client.readTimeoutMillis)
        assertEquals(25_000, client.pingIntervalMillis)
    }

    @Test
    fun keepsANewerLiveGroupWhenAnOlderSnapshotArrives() {
        val newer = parseSyncplayGroup(JSONObject().put("id", "room-1").put("revision", 8))
        val older = parseSyncplayGroup(JSONObject().put("id", "room-1").put("revision", 7))

        assertEquals(8, latestSyncplayGroup(newer, older)?.revision)
        assertEquals(8, latestSyncplayGroup(older, newer)?.revision)
        assertEquals(8, latestSyncplayGroup(newer, null)?.revision)
    }

    @Test
    fun doesNotReapplyAnEqualGroupRevision() {
        val known = parseSyncplayGroup(JSONObject().put("id", "room-1").put("revision", 8))
        val equal = parseSyncplayGroup(JSONObject().put("id", "room-1").put("revision", 8))
        val newer = parseSyncplayGroup(JSONObject().put("id", "room-1").put("revision", 9))

        assertEquals(known, latestSyncplayGroup(known, equal))
        assertFalse(shouldAdoptSyncplayGroup(known, known, equal))
        assertTrue(shouldAdoptSyncplayGroup(known, known, newer))
    }

    @Test
    fun deduplicatesOnlyTheSameStateNotificationKey() {
        val deduper = SyncplayNotificationDeduper(capacity = 2)

        assertTrue(deduper.shouldEmit("room-1:8:viewer-controls:true"))
        assertFalse(deduper.shouldEmit("room-1:8:viewer-controls:true"))
        assertTrue(deduper.shouldEmit("room-1:9:viewer-controls:false"))
        assertTrue(deduper.shouldEmit("room-1:10:viewer-controls:true"))
        assertTrue(deduper.shouldEmit("room-1:8:viewer-controls:true"))
    }
}
