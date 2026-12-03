package com.zenstream.zenstreammobile.data

import com.zenstream.zenstreammobile.model.MediaItem
import com.zenstream.zenstreammobile.model.MediaSource
import com.zenstream.zenstreammobile.model.PlaybackData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackTransportTest {
    private val playback =
        PlaybackData(
            item = MediaItem("media", "Media"),
            source = MediaSource("source", container = "mp4"),
            audioTracks = emptyList(),
            subtitles = emptyList(),
        )

    @Test
    fun explicitDirectMimeWinsForAnOpaqueResponse() {
        assertEquals(
            "video/mp4",
            playbackMimeType(
                playback.copy(mode = "direct", mimeType = "Video/MP4; test=1"),
                "/api/playback/items/media/stream?access=lease",
            ),
        )
    }

    @Test
    fun explicitHlsMimeWinsForAnOpaqueUri() {
        for (mime in listOf("application/vnd.apple.mpegurl", "application/x-mpegURL")) {
            assertEquals(
                "application/x-mpegURL",
                playbackMimeType(playback.copy(mimeType = mime), "/gateway/opaque?access=lease"),
            )
        }
    }

    @Test
    fun explicitProgressiveMimeWinsOverLegacyModeInference() {
        assertEquals(
            "video/mp4",
            playbackMimeType(
                playback.copy(mode = "video-transcode", mimeType = "video/mp4"),
                "/gateway/opaque",
            ),
        )
    }

    @Test
    fun legacyPlaylistUriWinsOverSourceInventory() {
        assertEquals(
            "application/x-mpegURL",
            playbackMimeType(
                playback.copy(mimeType = "application/octet-stream"),
                "/api/playback/sessions/session/master.M3U8?access=lease",
            ),
        )
    }

    @Test
    fun legacyHlsModesSupportOpaqueUrls() {
        for (mode in listOf("remux", "audio-transcode", "video-transcode")) {
            assertEquals(
                "application/x-mpegURL",
                playbackMimeType(playback.copy(mode = mode), "/gateway/opaque"),
            )
        }
    }

    @Test
    fun legacyProgressiveUrlOrInventoryCanSupplyMime() {
        val inventory = playback.copy(source = playback.source.copy(container = "matroska,webm"))
        assertEquals("video/mp4", playbackMimeType(inventory, "/video.mp4#position"))
        assertEquals("video/x-matroska", playbackMimeType(inventory, "/stream?file=movie.m3u8"))
        assertEquals("video/mp4", playbackMimeType(playback.copy(mode = "direct"), "/stream"))
    }

    @Test
    fun unsupportedLegacyMetadataDoesNotFabricateMime() {
        assertNull(
            playbackMimeType(
                playback.copy(source = playback.source.copy(container = null)),
                "/stream",
            )
        )
    }

    @Test
    fun localPlaybackKeepsTheVerifiedAssetMime() {
        assertEquals(
            "video/x-matroska",
            playbackMimeType(
                playback.copy(mode = "local", mimeType = "video/x-matroska"),
                "file:///download",
            ),
        )
    }
}
