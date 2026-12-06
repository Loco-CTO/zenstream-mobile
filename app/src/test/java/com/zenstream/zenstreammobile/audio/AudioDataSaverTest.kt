package com.zenstream.zenstreammobile.audio

import com.zenstream.zenstreammobile.data.AUDIO_DATA_SAVER_PROFILE
import com.zenstream.zenstreammobile.data.AUDIO_LOW_BITRATE_PROFILE
import com.zenstream.zenstreammobile.data.AudioDataSaverUnavailable
import com.zenstream.zenstreammobile.data.MobileMusicQuality
import com.zenstream.zenstreammobile.data.parseAudioStreamingProfiles
import com.zenstream.zenstreammobile.data.requireAudioStreamingAcknowledgment
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

private const val PROFILE_FIELD = "audioStreamingProfile"
private const val TRANSPORT_FIELD = "transport"
private const val MIME_TYPE_FIELD = "mimeType"
private const val TARGET_BITRATE_FIELD = "audioTargetBitrate"
private const val HLS_TRANSPORT = "hls"

class AudioDataSaverTest {
    @Test
    fun mobileAutoUsesConnectionSpeedAndExplicitQualityTakesPriority() {
        val auto = MobileMusicQuality.AUTO
        assertEquals(AudioStreamingPolicy.LOW_BITRATE, mobileMusicSelection(auto, 999))
        assertEquals(AudioStreamingPolicy.DATA_SAVER, mobileMusicSelection(auto, 1_000))
        assertEquals(AudioStreamingPolicy.DATA_SAVER, mobileMusicSelection(auto, 0))
        assertEquals(AudioStreamingPolicy.STANDARD, mobileMusicSelection(auto, 3_000))
        assertEquals(
            AudioStreamingPolicy.LOW_BITRATE,
            mobileMusicSelection(MobileMusicQuality.AAC_96, 10_000),
        )
        assertEquals(
            AudioStreamingPolicy.DATA_SAVER,
            mobileMusicSelection(MobileMusicQuality.AAC_128, 400),
        )
        assertEquals(
            AudioStreamingPolicy.DATA_SAVER,
            supportedMusicSelection(
                AudioStreamingPolicy.LOW_BITRATE,
                setOf(AUDIO_DATA_SAVER_PROFILE),
                true,
            ),
        )
        assertThrows(AudioDataSaverUnavailable::class.java) {
            supportedMusicSelection(
                AudioStreamingPolicy.LOW_BITRATE,
                setOf(AUDIO_DATA_SAVER_PROFILE),
                false,
            )
        }
    }

    @Test
    fun mobile96ProfileRequiresItsOwnAcknowledgmentAndBitrate() {
        val response =
            direct().apply {
                remove(PROFILE_FIELD)
                put("mobileStreamingProfile", AUDIO_LOW_BITRATE_PROFILE)
                put(TRANSPORT_FIELD, HLS_TRANSPORT)
                put("mode", "audio-transcode")
                put(MIME_TYPE_FIELD, "application/vnd.apple.mpegurl")
                put(TARGET_BITRATE_FIELD, 96_000)
            }
        assertEquals(
            96_000,
            requireAudioStreamingAcknowledgment(response, AUDIO_LOW_BITRATE_PROFILE).targetBitrate,
        )
        assertThrows(AudioDataSaverUnavailable::class.java) {
            requireAudioStreamingAcknowledgment(
                response.put(TARGET_BITRATE_FIELD, 128_000),
                AUDIO_LOW_BITRATE_PROFILE,
            )
        }
    }

    @Test
    fun onlyOptedInMeteredOrUnknownRemoteSelectionsRequireTheProfile() {
        for (network in AudioNetworkMetering.entries) {
            assertEquals(AudioStreamingPolicy.STANDARD, selectAudioStreamingPolicy(false, network))
        }
        assertEquals(
            AudioStreamingPolicy.STANDARD,
            selectAudioStreamingPolicy(true, AudioNetworkMetering.UNMETERED),
        )
        assertEquals(
            AudioStreamingPolicy.DATA_SAVER,
            selectAudioStreamingPolicy(true, AudioNetworkMetering.METERED),
        )
        assertEquals(
            AudioStreamingPolicy.DATA_SAVER,
            selectAudioStreamingPolicy(true, AudioNetworkMetering.UNKNOWN),
        )
    }

    @Test
    fun recoveryKeepsTheAttachedPolicyAndOneTrackOverrideIsExplicit() {
        assertEquals(
            AudioStreamingPolicy.DATA_SAVER,
            selectAudioStreamingPolicy(
                false,
                AudioNetworkMetering.UNMETERED,
                AudioStreamingPolicy.DATA_SAVER,
            ),
        )
        assertEquals(
            AudioStreamingPolicy.STANDARD,
            selectAudioStreamingPolicy(
                true,
                AudioNetworkMetering.METERED,
                AudioStreamingPolicy.STANDARD,
            ),
        )
        assertEquals(
            AudioStreamingPolicy.DATA_SAVER,
            selectAudioStreamingPolicy(true, AudioNetworkMetering.METERED),
        )
    }

    @Test
    fun missingEmptyMalformedAndUnrelatedConfigDoNotAdvertiseTheProfile() {
        for (body in
            listOf(
                "{}",
                """{"audioStreamingProfiles":[]}""",
                """{"audioStreamingProfiles":"data-saver-v1"}""",
            )) {
            assertEquals(emptySet<String>(), parseAudioStreamingProfiles(JSONObject(body)))
        }
        assertEquals(
            setOf("data-saver-v2", AUDIO_DATA_SAVER_PROFILE),
            parseAudioStreamingProfiles(
                JSONObject("""{"audioStreamingProfiles":[4,"data-saver-v2","data-saver-v1"]}""")
            ),
        )
    }

    @Test
    fun recognizesOpaqueDirectAudioAndHls() {
        val direct = requireAudioStreamingAcknowledgment(direct(), AUDIO_DATA_SAVER_PROFILE)
        assertEquals("direct", direct.transport)
        assertNull(direct.targetBitrate)
        val hls =
            requireAudioStreamingAcknowledgment(
                direct()
                    .put(TRANSPORT_FIELD, HLS_TRANSPORT)
                    .put("mode", "audio-transcode")
                    .put(MIME_TYPE_FIELD, "Application/Vnd.Apple.Mpegurl; charset=utf-8")
                    .put(TARGET_BITRATE_FIELD, 128_000),
                AUDIO_DATA_SAVER_PROFILE,
            )
        assertEquals(HLS_TRANSPORT, hls.transport)
        assertEquals(128_000, hls.targetBitrate)
    }

    @Test
    fun neverAcceptsAnUnacknowledgedOrContradictoryResponse() {
        for (response in
            listOf(
                direct().also { it.remove(PROFILE_FIELD) },
                direct().put(PROFILE_FIELD, "data-saver-v2"),
                direct().put(TRANSPORT_FIELD, "unknown"),
                direct().put(TRANSPORT_FIELD, HLS_TRANSPORT),
                direct().put("mode", "video-transcode"),
                direct().put("url", " "),
                direct().put("url", "/uncapped.m3u8?ticket=opaque"),
                direct().put(MIME_TYPE_FIELD, "audio/x-mpegurl"),
                direct().put(MIME_TYPE_FIELD, "video/mp4"),
                direct().put(TARGET_BITRATE_FIELD, 200_000),
                direct().put(TARGET_BITRATE_FIELD, "128000"),
            )) {
            assertThrows(AudioDataSaverUnavailable::class.java) {
                requireAudioStreamingAcknowledgment(response, AUDIO_DATA_SAVER_PROFILE)
            }
        }
    }

    private fun direct() =
        JSONObject()
            .put(PROFILE_FIELD, AUDIO_DATA_SAVER_PROFILE)
            .put(TRANSPORT_FIELD, "direct")
            .put("mode", "direct")
            .put("url", "/opaque-audio")
            .put(MIME_TYPE_FIELD, "audio/mpeg")
}
