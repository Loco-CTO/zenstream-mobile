package com.zenstream.zenstreammobile.offline

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import androidx.media3.common.C
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.zenstream.zenstreammobile.MainActivity
import com.zenstream.zenstreammobile.PlaybackActivity
import com.zenstream.zenstreammobile.PlaybackActivityContract
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.VideoPlaybackSessions
import com.zenstream.zenstreammobile.VideoPresentation
import com.zenstream.zenstreammobile.audio.AudioPlayerCoordinator
import com.zenstream.zenstreammobile.audio.AudioServiceBridge
import com.zenstream.zenstreammobile.data.CatalogApi
import com.zenstream.zenstreammobile.data.CatalogRepository
import com.zenstream.zenstreammobile.data.INSTRUMENTATION_SESSION_DATA_STORE_NAME
import com.zenstream.zenstreammobile.data.SessionStore
import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.model.PlayerEngine
import com.zenstream.zenstreammobile.playbackIntent
import com.zenstream.zenstreammobile.ui.player.createPlaybackEngine
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class OfflineVideoPlaybackTest {
    @Test
    fun media3RendersAndSeeksDownloadedVideoWithLocalSubtitles() = exercise(PlayerEngine.MEDIA3)

    @Test fun mpvRendersAndSeeksDownloadedVideoWithLocalSubtitles() = exercise(PlayerEngine.MPV)

    @Test fun replaceAttachedMpvBeforeNextFrame() = exercise(PlayerEngine.MPV, Scenario.IMMEDIATE)

    @Test fun downloadedVideoToMusicAndBack() = exercise(PlayerEngine.MEDIA3, Scenario.MUSIC)

    @Test fun mpvDownloadToMusicAndBack() = exercise(PlayerEngine.MPV, Scenario.MUSIC)

    @Test fun replaceMpvDownload() = exercise(PlayerEngine.MPV, Scenario.REPLACE)

    @Test fun replaceMedia3Download() = exercise(PlayerEngine.MEDIA3, Scenario.REPLACE)

    @Test fun mixedMedia3() = exercise(PlayerEngine.MEDIA3, Scenario.MIXED)

    @Test fun mixedMpv() = exercise(PlayerEngine.MPV, Scenario.MIXED)

    private enum class Scenario {
        MIXED,
        SEEK,
        REPLACE,
        IMMEDIATE,
        MUSIC,
    }

    private fun exercise(
        engine: PlayerEngine,
        scenario: Scenario = Scenario.SEEK,
    ): Unit = runBlocking {
        assumeTrue("Offline playback must remain enabled", OfflineRuntime.ENABLED)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val runtime = OfflineRuntime.get(context)
        assumeTrue(runtime.sessionStore.session.first() == null)
        val previous = runtime.connection.state.first { it.initialized }
        val preferences = CatalogRepository(CatalogApi(), runtime.sessionStore, offline = runtime)
        val previousEngine = preferences.playerEngine.first()
        val server = if (scenario == Scenario.MIXED) MockWebServer().apply { start() } else null
        val replace = scenario != Scenario.SEEK && server == null
        val music = scenario == Scenario.MUSIC
        val serverId = "video-service-test-" + java.util.UUID.randomUUID()
        val profile =
            OfflineProfile(
                OfflineProfile.identity(serverId, "user"),
                serverId,
                "user",
                server?.url("/")?.toString()?.trimEnd('/') ?: "https://example.invalid",
                "Offline video test",
            )
        val dao = runtime.database.offline()
        val asset = "d".repeat(64)
        var audio: AudioPlayerCoordinator? = null
        var host: ActivityScenario<MainActivity>? = null
        var activity: ActivityScenario<PlaybackActivity>? = null
        try {
            preferences.savePlayerEngine(engine)
            dao.putProfile(profile)
            suspend fun publish(id: String, asset: String) {
                val song = id == "song"
                val bytes =
                    instrumentation.context.assets
                        .open(if (song) "offline/multi.m4a" else "offline/video.mp4")
                        .use { it.readBytes() }
                dao.putSelection(
                    OfflineSelection(
                        profile.id,
                        "$id-selection",
                        id,
                        "catalog",
                        "Video",
                        "{}",
                        state = "queued",
                        itemCount = 1,
                    )
                )
                runtime.catalog.ingestItems(
                    profile.id,
                    listOf(
                        JSONObject()
                            .put("id", id)
                            .put("type", if (song) "track" else "movie")
                            .put("metadata", JSONObject().put("title", "Local $id fixture"))
                    ),
                )
                dao.putTransfer(
                    OfflineTransfer(
                        profile.id,
                        "$id-transfer",
                        "$id-selection",
                        id,
                        "{}",
                        state = "publishing",
                        assetId = asset,
                        bytes = bytes.size.toLong(),
                        total = bytes.size.toLong(),
                    )
                )
                runtime.storage.staging(profile.id, asset).apply {
                    parentFile!!.mkdirs()
                    writeBytes(bytes)
                }
                val manifest =
                    JSONArray()
                        .put(
                            JSONObject()
                                .put("index", 0)
                                .put("type", "video")
                                .put("codec", "h264")
                                .put("isHdr", false)
                        )
                        .put(
                            JSONObject()
                                .put("index", 1)
                                .put("type", "audio")
                                .put("codec", "aac")
                                .put("language", "eng")
                        )
                        .put(
                            JSONObject()
                                .put("index", 2)
                                .put("type", "audio")
                                .put("codec", "aac")
                                .put("language", "jpn")
                        )
                val descriptor =
                    JSONObject()
                        .put("durationSeconds", 12)
                        .put("trackManifest", manifest)
                        .put("downloadOptions", JSONObject().put("audioStreamId", 2))
                        .put(
                            "bundle",
                            JSONObject()
                                .put(
                                    "chapters",
                                    JSONArray()
                                        .put(
                                            JSONObject()
                                                .put("startSeconds", 0)
                                                .put("name", "Local chapter")
                                        ),
                                )
                                .put(
                                    "segments",
                                    JSONArray()
                                        .put(
                                            JSONObject()
                                                .put("type", "intro")
                                                .put("startSeconds", 0)
                                                .put("endSeconds", 1)
                                        ),
                                ),
                        )
                if (song) {
                    manifest.remove(0)
                    descriptor.put("downloadOptions", JSONObject().put("audioStreamId", 1))
                }
                runtime.storage.publish(
                    OfflineAsset(
                        profile.id,
                        asset,
                        id,
                        "original",
                        "source",
                        "revision",
                        bytes.size.toLong(),
                        digest(bytes),
                        if (song) "audio/mp4" else "video/mp4",
                        descriptor.toString(),
                        "",
                    ),
                    "$id-transfer",
                )
            }
            publish("video", asset)
            val subtitle =
                "WEBVTT\n\n00:00:00.000 --> 00:00:11.900\nSaved local subtitle\n".toByteArray()
            val relative = runtime.storage.paths.relative(profile.id, digest(subtitle), "vtt")
            runtime.storage.paths.resolve(relative).apply {
                parentFile!!.mkdirs()
                writeBytes(subtitle)
            }
            dao.putSupplements(
                listOf(
                    OfflineSupplement(
                        profile.id,
                        asset,
                        "subtitle:9",
                        relative,
                        digest(subtitle),
                        "{\"index\":9,\"language\":\"eng\",\"title\":\"Saved English\"}",
                    )
                )
            )
            runtime.connection.selectProfile(profile.id)
            if (server != null) {
                val store =
                    SessionStore(context, dataStoreName = INSTRUMENTATION_SESSION_DATA_STORE_NAME)
                val bytes =
                    instrumentation.context.assets.open("offline/video.mp4").use { it.readBytes() }
                server.dispatcher =
                    object : Dispatcher() {
                        override fun dispatch(request: RecordedRequest): MockResponse {
                            val path = request.requestUrl!!.encodedPath
                            if (path == "/stream.mp4") {
                                val offset =
                                    request
                                        .getHeader("Range")
                                        ?.substringAfter("bytes=")
                                        ?.substringBefore("-")
                                        ?.toIntOrNull() ?: 0
                                val response =
                                    MockResponse()
                                        .setHeader("Content-Type", "video/mp4")
                                        .setHeader("Accept-Ranges", "bytes")
                                        .setBody(Buffer().write(bytes, offset, bytes.size - offset))
                                if (offset > 0)
                                    response
                                        .setResponseCode(206)
                                        .setHeader(
                                            "Content-Range",
                                            "bytes $offset-${bytes.lastIndex}/${bytes.size}",
                                        )
                                return response
                            }
                            val body =
                                when {
                                    path.endsWith("/negotiate") ->
                                        """{"mode":"direct","sessionState":"ready","url":"/stream.mp4","durationSeconds":12,"source":{"id":"source","container":"mp4","streams":[{"index":0,"codec_type":"video","codec_name":"h264"},{"index":1,"codec_type":"audio","codec_name":"aac"}]}}"""
                                    path.startsWith("/api/catalog/items/") ->
                                        """{"id":"${path.substringAfterLast('/')}","type":"movie","libraryId":"qa","durationSeconds":12,"metadata":{"title":"Stream"}}"""
                                    path.startsWith("/api/auth/") ->
                                        """{"user":{"id":"user","username":"QA"}}"""
                                    path.endsWith("/watch-history") -> """{"enabled":false}"""
                                    else -> "{}"
                                }
                            return MockResponse()
                                .setHeader("Content-Type", "application/json")
                                .setBody(body)
                        }
                    }
                try {
                    store.clearAll()
                    store.saveServerConfig(profile.serverUrl)
                    store.saveSession(AuthSession(profile.serverUrl, "qa-token", "user", "QA"))
                    store.savePlayerEngine(engine)
                    store.saveAutomaticPictureInPicture(false)
                    runtime.connection.setModeAndAwait(ConnectionMode.AUTOMATIC)
                    for (id in listOf("stream-a", "stream-b", "video", "stream-c")) {
                        val local = id == "video"
                        val intent =
                            playbackIntent(
                                    context,
                                    id,
                                    id,
                                    offlineProfileId = if (local) profile.id else null,
                                )
                                .putExtra(
                                    PlaybackActivityContract.EXTRA_SESSION_DATA_STORE,
                                    INSTRUMENTATION_SESSION_DATA_STORE_NAME,
                                )
                        val outgoing = VideoPlaybackSessions.active
                        val screen = ActivityScenario.launch<PlaybackActivity>(intent)
                        activity = screen
                        val model =
                            withTimeout(20000) {
                                while (
                                    VideoPlaybackSessions.active
                                        ?.playbackModel
                                        ?.uiState
                                        ?.value
                                        ?.itemId != id
                                ) delay(50)
                                requireNotNull(VideoPlaybackSessions.active?.playbackModel)
                            }
                        instrumentation.runOnMainSync { VideoPlaybackSessions.close(outgoing) }
                        val state =
                            awaitState(id, model) {
                                it.local == local &&
                                    it.engine.ready &&
                                    it.engine.positionSeconds > .3
                            }
                        assertEquals(engine, state.engineType)
                        if (id == "stream-b") screen.recreate()
                        assertRendered(screen, engine, id)
                        if (!local) assertEquals(0, runtime.storage.leaseCount(profile.id, asset))
                        screen.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                        withTimeout(15000) {
                            while (
                                VideoPlaybackSessions.active?.presentation != VideoPresentation.MINI
                            ) delay(50)
                        }
                        screen.close()
                        activity = null
                    }
                } finally {
                    store.clearAll()
                }
                return@runBlocking
            }
            runtime.connection.setModeAndAwait(ConnectionMode.OFFLINE)
            if (replace) {
                publish("second", "e".repeat(64))
                host =
                    ActivityScenario.launch(
                        Intent(context, MainActivity::class.java).putExtra("open_downloads", true)
                    )
                val main = requireNotNull(host)
                suspend fun start(id: String) {
                    val playLabel =
                        context.getString(R.string.play_description, "Local $id fixture")
                    val notificationTitle =
                        context.getString(R.string.notification_permission_title)
                    val dismissLabel = context.getString(R.string.notification_permission_not_now)
                    val clicked =
                        withTimeoutOrNull<Unit>(20000) {
                            while (true) {
                                val root = instrumentation.uiAutomation.rootInActiveWindow
                                fun find(
                                    node: AccessibilityNodeInfo?,
                                    matches: (AccessibilityNodeInfo) -> Boolean,
                                ): AccessibilityNodeInfo? {
                                    if (node == null || !node.isVisibleToUser) return null
                                    if (matches(node)) return node
                                    return (0 until node.childCount).firstNotNullOfOrNull {
                                        find(node.getChild(it), matches)
                                    }
                                }
                                val notification =
                                    find(root) { it.text?.toString() == notificationTitle } != null
                                var control =
                                    if (notification)
                                        find(root) { it.text?.toString() == dismissLabel }
                                    else
                                        find(root) {
                                            it.contentDescription?.toString() == playLabel
                                        }
                                while (control != null && !control.isClickable) control =
                                    control.parent
                                if (
                                    control?.performAction(AccessibilityNodeInfo.ACTION_CLICK) ==
                                        true && !notification
                                )
                                    return@withTimeoutOrNull
                                delay(100)
                            }
                        }
                    assertTrue("Downloads did not expose its Play button for $id", clicked != null)
                    val opened =
                        withTimeoutOrNull(20000) {
                            var playback = VideoPlaybackSessions.active
                            while (playback?.playbackModel?.uiState?.value?.itemId != id) {
                                delay(50)
                                playback = VideoPlaybackSessions.active
                            }
                            playback
                        } ?: throw AssertionError("Downloads did not open playback for $id")
                    assertTrue(
                        "Downloads playback should stay in MainActivity",
                        opened.hostedInMain,
                    )
                    assertEquals(VideoPresentation.FULL, opened.presentation)
                    val state =
                        awaitState(id, requireNotNull(opened.playbackModel)) {
                            it.local && it.engine.ready && it.engine.positionSeconds > .5
                        }
                    assertEquals(engine, state.engineType)
                }
                start("video")
                val original = VideoPlaybackSessions.active
                main.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                withTimeout(15000) {
                    while (
                        VideoPlaybackSessions.active?.presentation != VideoPresentation.MINI
                    ) delay(50)
                }
                assertRendered(engine, "mini") {
                    main.onActivity { screen -> it(screen.window.decorView) }
                }
                // Android can briefly focus its immersive-mode introduction during this handoff.
                val focused =
                    withTimeoutOrNull<Unit>(5000) {
                        var hasFocus = false
                        while (!hasFocus) {
                            main.onActivity { hasFocus = it.hasWindowFocus() }
                            if (!hasFocus) delay(25)
                        }
                    }
                assertTrue("Downloads did not return focus to MainActivity", focused != null)
                assertSame(original, VideoPlaybackSessions.active)
                val screenshot = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
                File(context.cacheDir, "downloads-mini-$engine.png").outputStream().use {
                    screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                screenshot.recycle()
                if (scenario == Scenario.IMMEDIATE) {
                    // Keep the outgoing Compose view attached until after native initialization.
                    val next =
                        createPlaybackEngine(
                            engine,
                            context,
                        )
                    try {
                        instrumentation.runOnMainSync {
                            VideoPlaybackSessions.open(
                                requireNotNull(original).args.copy(itemId = "second"),
                                null,
                                profile,
                            )
                            next.createView(context)
                        }
                        instrumentation.waitForIdleSync()
                        instrumentation.runOnMainSync { next.currentPositionSeconds() }
                    } finally {
                        instrumentation.runOnMainSync { next.release() }
                    }
                    return@runBlocking
                }
                if (music) {
                    publish("song", "f".repeat(64))
                    val track = requireNotNull(runtime.catalog.item(profile.id, "song"))
                    withContext(Dispatchers.Main) {
                        audio =
                            AudioPlayerCoordinator(context, profile).also {
                                it.playTracks(listOf(track))
                            }
                    }
                    withTimeout(20000) {
                        AudioServiceBridge.state.first {
                            it.isPlaying && it.playbackMode == "local"
                        }
                    }
                    assertNull(VideoPlaybackSessions.active)
                }
                start("second")
                if (music) assertFalse(AudioServiceBridge.state.value.isPlaying)
                assertRendered(engine, "replacement") {
                    main.onActivity { screen -> it(screen.window.decorView) }
                }
                assertEquals(0, runtime.storage.leaseCount(profile.id, asset))
                return@runBlocking
            }
            activity =
                ActivityScenario.launch(
                    playbackIntent(
                        context,
                        "video",
                        "Local video fixture",
                        offlineProfileId = profile.id,
                    )
                )
            activity.onActivity {
                it.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            val model =
                withTimeout(15000) {
                    while (VideoPlaybackSessions.active?.playbackModel == null) delay(25)
                    requireNotNull(VideoPlaybackSessions.active?.playbackModel)
                }
            val ready =
                awaitState("initial playback", model) {
                    it.local && it.engine.ready && it.engine.positionSeconds > .5
                }
            assertNull(ready.error)
            assertEquals(engine, ready.engineType)
            assertEquals(2, ready.selectedAudio)
            if (engine == PlayerEngine.MEDIA3)
                assertTrue(ready.engine.media3?.firstFrameRendered == true)
            assertAudioSelection(requireNotNull(activity), engine, 1)
            assertNull(ready.playback?.sessionId)
            assertNull(ready.playback?.viewerSessionId)
            assertNull(ready.playback?.accessExpiresIn)
            assertEquals("Local chapter", ready.playback?.item?.chapters?.firstOrNull()?.name)
            instrumentation.runOnMainSync { model.chooseSubtitle(9) }
            withTimeout(5000) {
                model.uiState.first {
                    it.subtitleCues.any { cue -> cue.text == "Saved local subtitle" }
                }
            }
            assertRendered(requireNotNull(activity), engine, "start")
            instrumentation.runOnMainSync {
                model.seekTo(8.0)
                model.chooseAudio(requireNotNull(model.uiState.value.playback).audioTracks.first())
            }
            withTimeout(10000) {
                model.uiState.first { it.engine.positionSeconds >= 7.8 && it.engine.ready }
            }
            assertEquals(1, model.uiState.value.selectedAudio)
            assertAudioSelection(requireNotNull(activity), engine, 0)
            assertRendered(requireNotNull(activity), engine, "seek")
            instrumentation.runOnMainSync { model.tryOtherLocalEngine() }
            awaitState("other-engine handoff", model) {
                it.engineType != engine && it.engine.ready && it.engine.positionSeconds >= 7.8
            }
            assertRendered(requireNotNull(activity), engine, "other")
            assertAudioSelection(requireNotNull(activity), model.uiState.value.engineType, 0)
            dao.putProfile(profile.copy(locked = true))
            withTimeout(5000) { model.uiState.first { it.closeRequested } }
            instrumentation.runOnMainSync { VideoPlaybackSessions.close() }
            activity?.close()
            assertEquals(
                "Video playback session teardown retained its media lease.",
                0,
                runtime.storage.leaseCount(profile.id, asset),
            )
        } finally {
            instrumentation.runOnMainSync { VideoPlaybackSessions.close() }
            activity?.close()
            withContext(Dispatchers.Main) {
                audio?.stopAndClear()
                audio?.release()
            }
            host?.close()
            server?.shutdown()
            if (music) runtime.storage.removeSelection(profile.id, "song-selection")
            if (replace) runtime.storage.removeSelection(profile.id, "second-selection")
            runtime.storage.removeSelection(profile.id, "video-selection")
            for (table in
                listOf(
                    "offline_catalog",
                    "offline_states",
                    "offline_transfers",
                    "offline_selections",
                )) runtime.database.openHelper.writableDatabase.execSQL(
                "DELETE FROM $table WHERE profile=?",
                arrayOf(profile.id),
            )
            dao.deleteAllOperations(profile.id)
            dao.deleteProfileRecord(profile.id)
            preferences.savePlayerEngine(previousEngine)
            runtime.connection.selectProfile(previous.profile)
            runtime.connection.setModeAndAwait(previous.mode)
        }
    }

    private suspend fun awaitState(
        stage: String,
        model: com.zenstream.zenstreammobile.ui.PlaybackViewModel,
        predicate: (com.zenstream.zenstreammobile.ui.PlaybackUiState) -> Boolean,
    ): com.zenstream.zenstreammobile.ui.PlaybackUiState =
        withTimeoutOrNull(20000) { model.uiState.first(predicate) }
            ?: throw AssertionError("Timed out at $stage: ${model.uiState.value}")

    private suspend fun assertAudioSelection(
        activity: ActivityScenario<PlaybackActivity>,
        engine: PlayerEngine,
        expectedOrdinal: Int,
    ) {
        if (engine != PlayerEngine.MEDIA3) return
        var actualOrdinal = -1
        withTimeoutOrNull(5000) {
            while (actualOrdinal != expectedOrdinal) {
                activity.onActivity { screen ->
                    val tracks = playerView(screen.window.decorView)?.player?.currentTracks
                    actualOrdinal =
                        tracks
                            ?.groups
                            .orEmpty()
                            .filter { it.type == C.TRACK_TYPE_AUDIO }
                            .flatMap { group ->
                                (0 until group.length).map { group.isTrackSelected(it) }
                            }
                            .indexOfFirst { it }
                }
                if (actualOrdinal != expectedOrdinal) delay(25)
            }
        }
        assertEquals(
            "Media3 selected the wrong downloaded audio track",
            expectedOrdinal,
            actualOrdinal,
        )
    }

    private fun playerView(view: View): PlayerView? =
        if (view is PlayerView) view
        else
            (view as? ViewGroup)?.let { group ->
                (0 until group.childCount).firstNotNullOfOrNull { playerView(group.getChildAt(it)) }
            }

    private suspend fun assertRendered(
        activity: ActivityScenario<PlaybackActivity>,
        engine: PlayerEngine,
        stage: String,
    ) {
        assertRendered(engine, stage) { read -> activity.onActivity { read(it.window.decorView) } }
    }

    private suspend fun assertRendered(
        engine: PlayerEngine,
        stage: String,
        withRoot: ((View) -> Unit) -> Unit,
    ) {
        val rendered =
            withTimeoutOrNull<Unit>(20000) {
                while (true) {
                    val bitmap = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
                    val latch = CountDownLatch(1)
                    var result = -1
                    withRoot { root ->
                        when (val selected = videoView(root)) {
                            is TextureView -> {
                                if (selected.isAvailable) {
                                    selected.getBitmap(bitmap)
                                    result = PixelCopy.SUCCESS
                                }
                                latch.countDown()
                            }
                            is SurfaceView -> {
                                if (selected.holder.surface.isValid) {
                                    PixelCopy.request(
                                        selected,
                                        bitmap,
                                        {
                                            result = it
                                            latch.countDown()
                                        },
                                        Handler(Looper.getMainLooper()),
                                    )
                                } else {
                                    latch.countDown()
                                }
                            }
                            else -> latch.countDown()
                        }
                    }
                    latch.await(3, TimeUnit.SECONDS)
                    val pixels = IntArray(320 * 180)
                    bitmap.getPixels(pixels, 0, 320, 0, 0, 320, 180)
                    val colored = pixels.count {
                        maxOf(Color.red(it), Color.green(it), Color.blue(it)) -
                            minOf(Color.red(it), Color.green(it), Color.blue(it)) > 40
                    }
                    if (result == PixelCopy.SUCCESS && colored > 5000) {
                        val file =
                            File(
                                InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
                                "offline-video-${engine.name.lowercase()}-$stage.png",
                            )
                        file.outputStream().use {
                            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                        }
                        bitmap.recycle()
                        return@withTimeoutOrNull
                    }
                    bitmap.recycle()
                    delay(100)
                }
            }
        assertTrue("No video frame rendered at $stage using $engine", rendered != null)
    }

    private fun videoView(view: View): View? =
        if (view is TextureView || view is SurfaceView) view
        else
            (view as? ViewGroup)?.let { group ->
                (0 until group.childCount).firstNotNullOfOrNull { videoView(group.getChildAt(it)) }
            }

    private fun digest(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
