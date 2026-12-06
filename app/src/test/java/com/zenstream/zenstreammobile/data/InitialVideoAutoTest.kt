package com.zenstream.zenstreammobile.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class InitialVideoAutoTest {
    @Test
    fun mobileVideoAutoOptsInOnlyWhenTheServerAdvertisesAdaptiveHls() {
        val config =
            JSONObject("""{"mobileStreamingProfiles":["video-adaptive-v1","audio-96k-v1"]}""")
        val profiles = parseVideoStreamingProfiles(config)
        assertEquals(setOf(VIDEO_ADAPTIVE_PROFILE), profiles)
        assertEquals(VIDEO_ADAPTIVE_PROFILE, mobileVideoProfile(MobileVideoQuality.AUTO, profiles))
        assertNull(mobileVideoProfile(MobileVideoQuality.AUTO, emptySet()))
        assertEquals(VIDEO_AUTO_480P, mobileVideoProfile(MobileVideoQuality.P480, profiles))
        assertEquals(VIDEO_AUTO_720P, mobileVideoProfile(MobileVideoQuality.P720, profiles))

        val response =
            JSONObject(
                """{"mobileStreamingProfile":"video-adaptive-v1","mode":"video-transcode","transport":"hls","mimeType":"application/vnd.apple.mpegurl","url":"/adaptive.m3u8","sourceId":"video","source":{"id":"video"}}"""
            )
        assertEquals(
            VIDEO_ADAPTIVE_PROFILE,
            requireVideoStreamingAcknowledgment(response, VIDEO_ADAPTIVE_PROFILE, "video", null),
        )
        response.remove("mobileStreamingProfile")
        assertThrows(InitialVideoProfileUnavailable::class.java) {
            requireVideoStreamingAcknowledgment(response, VIDEO_ADAPTIVE_PROFILE, "video", null)
        }
    }

    @Test
    fun samplesOnlyOnEnabledAutoOutsideSyncPlay() {
        val metered = VideoNetworkHint(true, true, 2_500)
        assertNull(initialVideoProfile(false, null, false, metered))
        assertNull(initialVideoProfile(true, 4_000_000, false, metered))
        assertNull(initialVideoProfile(true, null, true, metered))
        assertEquals(VIDEO_AUTO_480P, initialVideoProfile(true, 0, false, metered))
    }

    @Test
    fun unknownOrUnvalidatedConnectionLeavesStandardAuto() {
        assertNull(initialVideoProfile(true, null, false, null))
        assertNull(initialVideoProfile(true, null, false, VideoNetworkHint(false, true, 2_500)))
        assertNull(initialVideoProfile(true, null, false, VideoNetworkHint(true, true, 0)))
    }

    @Test
    fun thresholdAndMeteredClassificationDoNotDependOnTransportNames() {
        fun profile(kbps: Int, metered: Boolean) =
            initialVideoProfile(true, null, false, VideoNetworkHint(true, metered, kbps))
        assertEquals(VIDEO_AUTO_480P, profile(3_999, false))
        assertEquals(VIDEO_AUTO_720P, profile(4_000, true))
        assertEquals(VIDEO_AUTO_720P, profile(7_999, false))
        assertNull(profile(8_000, false))
        assertEquals(VIDEO_AUTO_720P, profile(100_000, true))
    }

    @Test
    fun capsAreAdditiveAndLegacyOrMalformedConfigDoesNotAdvertise() {
        assertEquals(emptySet<String>(), parseVideoStreamingProfiles(JSONObject()))
        assertEquals(
            emptySet<String>(),
            parseVideoStreamingProfiles(
                JSONObject().put("videoStreamingProfiles", VIDEO_AUTO_480P)
            ),
        )
        val config =
            JSONObject("""{"videoStreamingProfiles":["video-480p-v1",7,"video-720p-v1"]}""")
        assertEquals(setOf(VIDEO_AUTO_480P, VIDEO_AUTO_720P), parseVideoStreamingProfiles(config))
    }

    @Test
    fun acknowledgmentRequiresExactProfileHlsSourceAndTrackBeforeAttachment() {
        fun response() =
            JSONObject(
                """{"videoStreamingProfile":"video-480p-v1","mode":"video-transcode","transport":"hls","mimeType":"application/vnd.apple.mpegurl","url":"/opaque","sourceId":"movie-source","audioStreamId":3,"source":{"id":"movie-source"}}"""
            )
        assertEquals(
            VIDEO_AUTO_480P,
            requireVideoStreamingAcknowledgment(response(), VIDEO_AUTO_480P, "movie-source", 3),
        )
        val validWithoutAudio = response().put("audioStreamId", JSONObject.NULL)
        assertEquals(
            VIDEO_AUTO_480P,
            requireVideoStreamingAcknowledgment(validWithoutAudio, VIDEO_AUTO_480P, null, null),
        )
        for ((key, value) in
            mapOf(
                "videoStreamingProfile" to VIDEO_AUTO_720P,
                "mode" to "direct",
                "transport" to "direct",
                "url" to " ",
                "mimeType" to "video/mp4",
                "sourceId" to "alternate-source",
                "audioStreamId" to 4,
            )) {
            assertThrows(InitialVideoProfileUnavailable::class.java) {
                requireVideoStreamingAcknowledgment(
                    response().put(key, value),
                    VIDEO_AUTO_480P,
                    "movie-source",
                    3,
                )
            }
        }
        assertThrows(InitialVideoProfileUnavailable::class.java) {
            val legacy = response().apply { remove("videoStreamingProfile") }
            requireVideoStreamingAcknowledgment(legacy, VIDEO_AUTO_480P, null, null)
        }
    }
}
