package com.zenstream.zenstreammobile.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.model.PlaybackOptions
import com.zenstream.zenstreammobile.model.PlayerEngine
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CatalogApiHttpTest {
    private lateinit var server: MockWebServer

    @Before
    fun startServer() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun stopServer() {
        server.shutdown()
    }

    @Test
    fun reportsProgressWithCatalogStatePatchAndAcceptsNoContent() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(204))
        val session =
            AuthSession(server.url("/").toString().trimEnd('/'), "test-token", "user-1", "Test")

        CatalogApi(deviceId = "device-id")
            .reportPlayback(
                session = session,
                itemId = "item-1",
                positionSeconds = 12.5,
                isPaused = true,
                playSessionId = "play-session-1",
                durationSeconds = 100.0,
            )

        val request = server.takeRequest()
        assertEquals("PATCH", request.method)
        assertEquals("/api/catalog/items/item-1/progress", request.path)
        assertEquals("Bearer test-token", request.getHeader("Authorization"))
        val payload = JSONObject(request.body.readUtf8())
        assertEquals(12.5, payload.getDouble("positionSeconds"), 0.001)
        assertEquals(100.0, payload.getDouble("durationSeconds"), 0.001)
        assertTrue(!payload.has("isPaused"))
        assertTrue(!payload.has("playSessionId"))
    }

    @Test
    fun searchAllowsOneCharacterQueriesAndSkipsBlankQueries() = runBlocking {
        server.enqueue(
            MockResponse()
                .setBody(
                    JSONObject()
                        .put(
                            "items",
                            JSONArray()
                                .put(
                                    JSONObject()
                                        .put("id", "movie-1")
                                        .put("type", "movie")
                                        .put(
                                            "metadata",
                                            JSONObject().put("title", "Dune"),
                                        )
                                ),
                        )
                        .put("total", 1)
                        .toString()
                )
        )
        val session =
            AuthSession(server.url("/").toString().trimEnd('/'), "test-token", "user-1", "Test")
        val api = CatalogApi(deviceId = "device-id")

        assertTrue(api.search(session, "   ", 1).items.isEmpty())
        val result = api.search(session, " d ", 1)
        assertEquals(listOf("movie-1"), result.items.map { it.id })
        assertEquals(1, result.totalRecordCount)

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/catalog/search?query=d&page=1&pageSize=20&view=card", request.path)
        assertEquals("Bearer test-token", request.getHeader("Authorization"))
        assertNull(server.takeRequest(250, TimeUnit.MILLISECONDS))
    }

    @Test
    fun loginParsesTheNullableAvatarVersion() = runBlocking {
        server.enqueue(
            MockResponse()
                .setBody(
                    JSONObject()
                        .put("token", "login-token")
                        .put(
                            "user",
                            JSONObject()
                                .put("id", "user-1")
                                .put("username", "Test")
                                .put("avatarVersion", "v-login"),
                        )
                        .toString()
                )
        )
        server.enqueue(
            MockResponse()
                .setBody(
                    JSONObject()
                        .put(
                            "user",
                            JSONObject()
                                .put("id", "user-1")
                                .put("username", "Test")
                                .put("avatarVersion", "v-login"),
                        )
                        .put("resourceTicket", "resource-ticket")
                        .put("artworkTicket", "artwork-ticket")
                        .toString()
                )
        )

        val session =
            CatalogApi(deviceId = "device-id")
                .authenticate(
                    serverUrl = server.url("/").toString(),
                    username = "Test",
                    password = "password",
                )

        assertEquals("v-login", session.avatarVersion)
        assertEquals("resource-ticket", session.resourceTicket)
        assertEquals("artwork-ticket", session.artworkTicket)
        val loginRequest = server.takeRequest()
        assertEquals("POST", loginRequest.method)
        assertEquals("/api/auth/login", loginRequest.path)
        val bootstrapRequest = server.takeRequest()
        assertEquals("GET", bootstrapRequest.method)
        assertEquals("/api/auth/bootstrap", bootstrapRequest.path)
    }

    @Test
    fun writesWatchedAndFavoriteStateWithCatalogStatePatches() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(MockResponse().setResponseCode(204))
        val session =
            AuthSession(server.url("/").toString().trimEnd('/'), "test-token", "user-1", "Test")
        val api = CatalogApi(deviceId = "device-id")

        api.setPlayed(session, "episode-1", true)
        api.setFavorite(session, "episode-1", true)

        val played = server.takeRequest()
        assertEquals("PATCH", played.method)
        assertEquals("/api/catalog/items/episode-1/state", played.path)
        assertEquals("Bearer test-token", played.getHeader("Authorization"))
        assertTrue(JSONObject(played.body.readUtf8()).getBoolean("played"))

        val favorite = server.takeRequest()
        assertEquals("PATCH", favorite.method)
        assertEquals("/api/catalog/items/episode-1/state", favorite.path)
        assertEquals("Bearer test-token", favorite.getHeader("Authorization"))
        assertTrue(JSONObject(favorite.body.readUtf8()).getBoolean("favorite"))
    }

    @Test
    fun cancelsPlaybackSessionsWithTheCanonicalDeleteEndpoint() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(204))
        val session =
            AuthSession(server.url("/").toString().trimEnd('/'), "test-token", "user-1", "Test")

        CatalogApi(deviceId = "device-id").cancelPlaybackSession(session, "session-1")

        val request = server.takeRequest()
        assertEquals("DELETE", request.method)
        assertEquals("/api/playback/sessions/session-1", request.path)
        assertEquals("Bearer test-token", request.getHeader("Authorization"))
    }

    @Test
    fun deletesNotificationWithTheAuthenticatedDeleteEndpoint() = runBlocking {
        server.enqueue(
            MockResponse()
                .setBody(JSONObject().put("id", "notification-1").put("removed", true).toString())
        )
        val session =
            AuthSession(server.url("/").toString().trimEnd('/'), "test-token", "user-1", "Test")

        CatalogApi(deviceId = "device-id").deleteNotification(session, "notification-1")

        val request = server.takeRequest()
        assertEquals("DELETE", request.method)
        assertEquals("/api/notifications/notification-1", request.path)
        assertEquals("Bearer test-token", request.getHeader("Authorization"))
    }

    @Test
    fun uploadsRawAvatarBytesWithPixelCropParameters() = runBlocking {
        server.enqueue(MockResponse().setBody(JSONObject().put("avatarVersion", "v-2").toString()))
        val session =
            AuthSession(server.url("/").toString().trimEnd('/'), "test-token", "user-1", "Test")
        val bytes = byteArrayOf(1, 2, 3, 4)

        val version =
            CatalogApi(deviceId = "device-id")
                .uploadAvatar(
                    session,
                    bytes.toRequestBody("image/png".toMediaType()),
                    "image/png",
                    AvatarCrop(cropX = 12, cropY = 18, cropSize = 240, rotation = 90),
                )

        val request = server.takeRequest()
        assertEquals("v-2", version)
        assertEquals(
            "/api/account/avatar?cropX=12&cropY=18&cropSize=240&rotation=90",
            request.path,
        )
        assertEquals("POST", request.method)
        assertEquals("Bearer test-token", request.getHeader("Authorization"))
        assertEquals("image/png", request.getHeader("Content-Type"))
        assertEquals(bytes.toList(), request.body.readByteArray().toList())
    }

    @Test
    fun refreshesTheCurrentAccountAvatarVersion() = runBlocking {
        server.enqueue(
            MockResponse()
                .setBody(
                    JSONObject()
                        .put(
                            "user",
                            JSONObject()
                                .put("id", "user-1")
                                .put("username", "Updated")
                                .put("avatarVersion", "v-3"),
                        )
                        .toString()
                )
        )
        val session =
            AuthSession(server.url("/").toString().trimEnd('/'), "test-token", "user-1", "Test")

        val refreshed = CatalogApi(deviceId = "device-id").refreshAccount(session)

        assertEquals("Updated", refreshed.username)
        assertEquals("v-3", refreshed.avatarVersion)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/auth/bootstrap", request.path)
        assertEquals("Bearer test-token", request.getHeader("Authorization"))
    }

    @Test
    fun removesTheCurrentAvatarWithTheAccountEndpoint() = runBlocking {
        server.enqueue(
            MockResponse().setBody(JSONObject().put("avatarVersion", JSONObject.NULL).toString())
        )
        val session =
            AuthSession(server.url("/").toString().trimEnd('/'), "test-token", "user-1", "Test")

        CatalogApi(deviceId = "device-id").deleteAvatar(session)

        val request = server.takeRequest()
        assertEquals("DELETE", request.method)
        assertEquals("/api/account/avatar", request.path)
        assertEquals("Bearer test-token", request.getHeader("Authorization"))
    }

    @Test
    fun changesPasswordWithAuthenticatedJsonAndAcceptsNoContent() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(204))
        val session =
            AuthSession(server.url("/").toString().trimEnd('/'), "test-token", "user-1", "Test")

        CatalogApi(deviceId = "device-id")
            .changePassword(
                session,
                "current-password",
                "new-password",
                "new-password",
            )

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/account/password", request.path)
        assertEquals("Bearer test-token", request.getHeader("Authorization"))
        val payload = JSONObject(request.body.readUtf8())
        assertEquals("current-password", payload.getString("currentPassword"))
        assertEquals("new-password", payload.getString("newPassword"))
        assertEquals("new-password", payload.getString("confirmNewPassword"))
    }

    @Test
    fun fetchesCalendarWithTheVisibleInstantRange() = runBlocking {
        server.enqueue(
            MockResponse()
                .setBody(
                    JSONObject()
                        .put("start", "2026-08-16T00:00:00Z")
                        .put("end", "2026-08-23T00:00:00Z")
                        .put("events", org.json.JSONArray())
                        .toString()
                )
        )
        val session =
            AuthSession(server.url("/").toString().trimEnd('/'), "test-token", "user-1", "Test")

        val response =
            CatalogApi(deviceId = "device-id")
                .calendar(
                    session,
                    Instant.parse("2026-08-16T00:00:00Z"),
                    Instant.parse("2026-08-23T00:00:00Z"),
                )

        val request = server.takeRequest()
        assertEquals(0, response.events.size)
        assertEquals("GET", request.method)
        assertEquals(
            "/api/calendar?start=2026-08-16T00%3A00%3A00Z&end=2026-08-23T00%3A00%3A00Z",
            request.path,
        )
        assertEquals("Bearer test-token", request.getHeader("Authorization"))
    }

    @Test
    fun updatesCalendarFollowingThroughTheCalendarEndpoint() = runBlocking {
        server.enqueue(MockResponse().setBody(JSONObject().put("following", true).toString()))
        val session =
            AuthSession(server.url("/").toString().trimEnd('/'), "test-token", "user-1", "Test")

        assertTrue(
            CatalogApi(deviceId = "device-id").setCalendarFollowing(session, "event-1", true)
        )

        val request = server.takeRequest()
        assertEquals("PATCH", request.method)
        assertEquals("/api/calendar/events/event-1/follow", request.path)
        assertEquals("Bearer test-token", request.getHeader("Authorization"))
        assertTrue(JSONObject(request.body.readUtf8()).getBoolean("following"))
    }

    @Test
    fun playbackDoesNotRequestTheRemovedMarkerEndpoint() = runBlocking {
        server.enqueue(
            MockResponse()
                .setBody(
                    JSONObject()
                        .put("id", "episode-1")
                        .put("type", "episode")
                        .put("metadata", JSONObject().put("title", "Episode"))
                        .toString()
                )
        )
        server.enqueue(
            MockResponse()
                .setBody(
                    JSONObject()
                        .put("mode", "direct")
                        .put("sessionState", "ready")
                        .put("url", "/api/playback/items/episode-1/stream?access=lease")
                        .put(
                            "source",
                            JSONObject()
                                .put("id", "source-1")
                                .put("container", "mp4")
                                .put("streams", org.json.JSONArray()),
                        )
                        .toString()
                )
        )
        server.enqueue(MockResponse().setResponseCode(404))
        val session =
            AuthSession(server.url("/").toString().trimEnd('/'), "test-token", "user-1", "Test")

        val playback = CatalogApi(deviceId = "device-id").playback(session, "episode-1")

        assertEquals("direct", playback.mode)
        assertNull(playback.playbackAccessMode)
        assertEquals("/api/catalog/items/episode-1", server.takeRequest().path)
        assertEquals("/api/playback/items/episode-1/negotiate", server.takeRequest().path)
        assertEquals(
            "/api/playback/items/episode-1/segments?sourceId=source-1",
            server.takeRequest().path,
        )
        assertNull(server.takeRequest(250, TimeUnit.MILLISECONDS))
    }

    @Test
    fun playbackNegotiationSendsTheSelectedEngineCapability() = runBlocking {
        server.enqueue(
            MockResponse()
                .setBody(
                    JSONObject()
                        .put("id", "episode-1")
                        .put("type", "episode")
                        .put("metadata", JSONObject().put("title", "Episode"))
                        .toString()
                )
        )
        server.enqueue(
            MockResponse()
                .setBody(
                    JSONObject()
                        .put("mode", "direct")
                        .put("sessionState", "ready")
                        .put("playbackAccessMode", "lease-v1")
                        .put("playbackLeaseToken", "pl1_opaque")
                        .put("mimeType", "video/mp4")
                        .put("url", "/api/playback/items/episode-1/stream?access=lease")
                        .put("source", JSONObject().put("streams", JSONArray()))
                        .toString()
                )
        )
        val session =
            AuthSession(server.url("/").toString().trimEnd('/'), "test-token", "user-1", "Test")

        val playback =
            CatalogApi(deviceId = "device-id")
                .playback(
                    session,
                    "episode-1",
                    PlaybackOptions(
                        engine = PlayerEngine.MEDIA3,
                        maxStreamingBitrate = 4_000_000,
                    ),
                )

        assertEquals("direct", playback.mode)
        assertEquals("video/mp4", playbackMimeType(playback, requireNotNull(playback.url)))
        assertEquals("lease-v1", playback.playbackAccessMode)
        assertEquals("pl1_opaque", playback.playbackLeaseToken)
        server.takeRequest()
        val negotiation = server.takeRequest()
        val payload = JSONObject(negotiation.body.readUtf8())
        assertEquals("media3", payload.getString("engine"))
        assertEquals(4_000_000, payload.getInt("maxStreamingBitrate"))
        assertEquals("lease-v1", payload.getString("playbackAccessMode"))
        assertNull(server.takeRequest(250, TimeUnit.MILLISECONDS))
    }

    @Test
    fun audioProfileDiscoveryReadsPublicConfigAndNegotiationSendsExplicitOptIn() = runBlocking {
        server.enqueue(
            MockResponse()
                .setBody("""{"catalog":true,"audioStreamingProfiles":["data-saver-v1"]}""")
        )
        val session =
            AuthSession(server.url("/").toString().trimEnd('/'), "test-token", "user-1", "Test")
        assertEquals(
            setOf(AUDIO_DATA_SAVER_PROFILE),
            OrchestratorApi().fetchAudioStreamingProfiles(session.serverUrl),
        )
        val config = server.takeRequest()
        assertEquals("/api/config", config.path)
        assertNull(config.getHeader("Authorization"))

        server.enqueue(
            MockResponse()
                .setBody("""{"id":"track-1","type":"track","metadata":{"title":"Track"}}""")
        )
        server.enqueue(
            MockResponse()
                .setBody(
                    """{"mode":"audio-transcode","transport":"hls","audioStreamingProfile":"data-saver-v1","audioTargetBitrate":128000,"sessionState":"ready","url":"/opaque-playlist","mimeType":"application/vnd.apple.mpegurl","source":{"streams":[]}}"""
                )
        )
        val data =
            CatalogApi(deviceId = "device-id")
                .playback(
                    session,
                    "track-1",
                    PlaybackOptions(
                        engine = PlayerEngine.MEDIA3,
                        audioStreamingProfile = AUDIO_DATA_SAVER_PROFILE,
                    ),
                )
        assertEquals("hls", data.transport)
        assertEquals(128000, data.audioTargetBitrate)
        assertEquals(AUDIO_DATA_SAVER_PROFILE, data.audioStreamingProfile)
        server.takeRequest()
        val request = server.takeRequest()
        assertEquals("/api/playback/items/track-1/negotiate", request.path)
        assertEquals("Bearer test-token", request.getHeader("Authorization"))
        assertEquals(
            AUDIO_DATA_SAVER_PROFILE,
            JSONObject(request.body.readUtf8()).getString("audioStreamingProfile"),
        )
    }

    @Test
    fun audioProfileRejectsLegacyResponseBeforePollingOrMediaFetch() = runBlocking {
        server.enqueue(
            MockResponse()
                .setBody("""{"id":"track-1","type":"track","metadata":{"title":"Track"}}""")
        )
        server.enqueue(
            MockResponse()
                .setBody(
                    """{"mode":"audio-transcode","sessionState":"starting","sessionId":"legacy","url":"/uncapped/master.m3u8","mimeType":"application/vnd.apple.mpegurl","source":{"streams":[]}}"""
                )
        )
        val session =
            AuthSession(server.url("/").toString().trimEnd('/'), "test-token", "user-1", "Test")
        val error =
            runCatching {
                    CatalogApi(deviceId = "device-id")
                        .playback(
                            session,
                            "track-1",
                            PlaybackOptions(
                                engine = PlayerEngine.MEDIA3,
                                audioStreamingProfile = AUDIO_DATA_SAVER_PROFILE,
                            ),
                        )
                }
                .exceptionOrNull()
        assertTrue(error is AudioDataSaverUnavailable)
        assertEquals("/api/catalog/items/track-1", server.takeRequest().path)
        assertEquals("/api/playback/items/track-1/negotiate", server.takeRequest().path)
        assertNull(server.takeRequest(250, TimeUnit.MILLISECONDS))
    }

    @Test
    fun videoProfileUsesPublicCapabilityAndPreservesNegotiatedSourceAndAudio() = runBlocking {
        server.enqueue(
            MockResponse()
                .setBody("""{"videoStreamingProfiles":["video-480p-v1","video-720p-v1"]}""")
        )
        val session =
            AuthSession(server.url("/").toString().trimEnd('/'), "test-token", "user-1", "Test")
        assertEquals(
            setOf(VIDEO_AUTO_480P, VIDEO_AUTO_720P),
            OrchestratorApi().fetchVideoStreamingProfiles(session.serverUrl),
        )
        val capability = server.takeRequest()
        assertEquals("/api/config", capability.path)
        assertNull(capability.getHeader("Authorization"))

        server.enqueue(
            MockResponse()
                .setBody("""{"id":"movie-1","type":"movie","metadata":{"title":"Film"}}""")
        )
        server.enqueue(
            MockResponse()
                .setBody(
                    """{"videoStreamingProfile":"video-720p-v1","transport":"hls","mode":"video-transcode","sessionState":"ready","url":"/stream","mimeType":"application/vnd.apple.mpegurl","sourceId":"source-2","audioStreamId":4,"source":{"id":"source-2","streams":[]}}"""
                )
        )
        server.enqueue(MockResponse().setBody("""{"segments":[]}"""))
        val data =
            CatalogApi(deviceId = "device-id")
                .playback(
                    session,
                    "movie-1",
                    PlaybackOptions(
                        engine = PlayerEngine.MEDIA3,
                        sourceId = "source-2",
                        audioStreamId = 4,
                        videoStreamingProfile = VIDEO_AUTO_720P,
                    ),
                )
        assertEquals("source-2", data.source.id)
        assertEquals(4, data.negotiatedVideoAudioStreamId)
        assertEquals(VIDEO_AUTO_720P, data.videoStreamingProfile)
        assertEquals("application/x-mpegURL", playbackMimeType(data, "/stream"))
        assertEquals("/api/catalog/items/movie-1", server.takeRequest().path)
        val negotiation = server.takeRequest()
        assertEquals("/api/playback/items/movie-1/negotiate", negotiation.path)
        assertEquals("Bearer test-token", negotiation.getHeader("Authorization"))
        val body = JSONObject(negotiation.body.readUtf8())
        assertEquals(VIDEO_AUTO_720P, body.getString("videoStreamingProfile"))
        assertEquals("source-2", body.getString("sourceId"))
        assertEquals(4, body.getInt("audioStreamId"))
        assertTrue(!body.has("maxStreamingBitrate"))
        assertTrue(!body.has("audioStreamingProfile"))
        assertTrue(server.takeRequest().path.orEmpty().contains("/segments"))
    }

    @Test
    fun videoProfileRejectsLegacyResponseWithoutPollingOrRetryingUncapped() = runBlocking {
        val session =
            AuthSession(server.url("/").toString().trimEnd('/'), "test-token", "user-1", "Test")
        for (response in
            listOf(
                MockResponse()
                    .setBody(
                        """{"mode":"video-transcode","sessionState":"starting","sessionId":"legacy","url":"/old/master.m3u8","mimeType":"application/vnd.apple.mpegurl","source":{"id":"source-2","streams":[]}}"""
                    ),
                MockResponse()
                    .setResponseCode(409)
                    .setBody("""{"detail":"Cannot honor profile"}"""),
            )) {
            server.enqueue(
                MockResponse()
                    .setBody("""{"id":"movie-1","type":"movie","metadata":{"title":"Film"}}""")
            )
            server.enqueue(response)
            val error =
                runCatching {
                        CatalogApi(deviceId = "device-id")
                            .playback(
                                session,
                                "movie-1",
                                PlaybackOptions(
                                    engine = PlayerEngine.MEDIA3,
                                    videoStreamingProfile = VIDEO_AUTO_480P,
                                ),
                            )
                    }
                    .exceptionOrNull()
            assertTrue(error is InitialVideoProfileUnavailable)
            assertEquals("/api/catalog/items/movie-1", server.takeRequest().path)
            assertEquals("/api/playback/items/movie-1/negotiate", server.takeRequest().path)
            assertNull(server.takeRequest(250, TimeUnit.MILLISECONDS))
        }
    }

    @Test
    fun playbackAccessRenewalSendsTheStableLeaseAndAcceptsExpiryOnlyResponse() = runBlocking {
        server.enqueue(
            MockResponse()
                .setBody(
                    JSONObject()
                        .put("playbackAccessMode", "lease-v1")
                        .put("expiresIn", 900)
                        .put("expiresAt", "2026-09-28T12:00:00+00:00")
                        .toString()
                )
        )
        val session =
            AuthSession(server.url("/").toString().trimEnd('/'), "test-token", "user-1", "Test")

        val access =
            CatalogApi(deviceId = "device-id")
                .refreshPlaybackAccess(
                    session = session,
                    itemId = "episode-1",
                    sourceId = "source-1",
                    playbackSessionId = "worker-1",
                    playbackAccessMode = "lease-v1",
                    playbackLeaseToken = "pl1_opaque",
                )

        val request = server.takeRequest()
        val payload = JSONObject(request.body.readUtf8())
        assertEquals("POST", request.method)
        assertEquals("/api/playback/items/episode-1/access", request.path)
        assertEquals("lease-v1", payload.getString("playbackAccessMode"))
        assertEquals("pl1_opaque", payload.getString("playbackLeaseToken"))
        assertEquals("worker-1", payload.getString("sessionId"))
        assertNull(access.ticket)
        assertEquals("lease-v1", access.playbackAccessMode)
        assertEquals(900L, access.expiresInSeconds)
    }

    @Test
    fun trickplayManifestNormalizesSourceMapAndFetchesTheAuthenticatedSheet() = runBlocking {
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBody(
                    JSONObject()
                        .put(
                            "sources",
                            JSONObject()
                                .put(
                                    "source-1",
                                    JSONObject()
                                        .put("state", "ready")
                                        .put("frameWidth", 320)
                                        .put("frameHeight", 180)
                                        .put("intervalSeconds", 5)
                                        .put("columns", 10)
                                        .put("rows", 10)
                                        .put("frameCount", 1)
                                        .put(
                                            "sheets",
                                            JSONArray()
                                                .put(
                                                    JSONObject()
                                                        .put("index", 0)
                                                        .put("frameCount", 1)
                                                        .put(
                                                            "url",
                                                            "/api/playback/items/item-1/trickplay/generation/0.webp?access=ticket",
                                                        )
                                                ),
                                        ),
                                ),
                        )
                        .toString()
                )
        )
        server.enqueue(MockResponse().setHeader("Content-Type", "image/webp").setBody("sheet"))
        val session =
            AuthSession(server.url("/").toString().trimEnd('/'), "test-token", "user-1", "Test")

        val manifest = CatalogApi(deviceId = "device-id").trickplay(session, "item-1", "source-1")

        assertEquals("source-1", manifest?.sourceId)
        assertEquals(1, manifest?.sheets?.single()?.frameCount)
        assertEquals(
            server.url("/").toString().trimEnd('/') +
                "/api/playback/items/item-1/trickplay/generation/0.webp?access=ticket",
            manifest?.sheets?.single()?.url,
        )

        val manifestRequest = server.takeRequest()
        assertEquals(
            "/api/playback/items/item-1/trickplay?sourceId=source-1",
            manifestRequest.path,
        )
        assertEquals("Bearer test-token", manifestRequest.getHeader("Authorization"))

        OkHttpClient()
            .newCall(
                Request.Builder()
                    .url(manifest!!.sheets.single().url)
                    .header("Authorization", "Bearer test-token")
                    .build()
            )
            .execute()
            .use { response -> assertTrue(response.isSuccessful) }

        val sheetRequest = server.takeRequest()
        assertEquals(
            "/api/playback/items/item-1/trickplay/generation/0.webp?access=ticket",
            sheetRequest.path,
        )
        assertEquals("Bearer test-token", sheetRequest.getHeader("Authorization"))
    }
}
