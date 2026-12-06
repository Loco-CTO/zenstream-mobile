package com.zenstream.zenstreammobile.audio

import com.zenstream.zenstreammobile.data.AUDIO_DATA_SAVER_PROFILE
import com.zenstream.zenstreammobile.data.AUDIO_LOW_BITRATE_PROFILE
import com.zenstream.zenstreammobile.data.MobileMusicQuality

internal enum class AudioNetworkMetering {
    UNMETERED,
    METERED,
    UNKNOWN,
}

internal enum class AudioStreamingPolicy(val profile: String?) {
    STANDARD(null),
    DATA_SAVER(AUDIO_DATA_SAVER_PROFILE),
    LOW_BITRATE(AUDIO_LOW_BITRATE_PROFILE),
}

internal fun mobileMusicSelection(
    quality: MobileMusicQuality,
    downstreamKbps: Int,
): AudioStreamingPolicy =
    when (quality) {
        MobileMusicQuality.AAC_96 -> AudioStreamingPolicy.LOW_BITRATE
        MobileMusicQuality.AAC_128 -> AudioStreamingPolicy.DATA_SAVER
        MobileMusicQuality.AUTO ->
            when {
                downstreamKbps in 1..999 -> AudioStreamingPolicy.LOW_BITRATE
                downstreamKbps in 1_000..2_999 || downstreamKbps <= 0 ->
                    AudioStreamingPolicy.DATA_SAVER
                else -> AudioStreamingPolicy.STANDARD
            }
    }

internal fun supportedMusicSelection(
    requested: AudioStreamingPolicy,
    profiles: Set<String>,
    automatic: Boolean,
): AudioStreamingPolicy =
    when {
        requested.profile == null || requested.profile in profiles -> requested
        automatic && AUDIO_DATA_SAVER_PROFILE in profiles -> AudioStreamingPolicy.DATA_SAVER
        automatic -> AudioStreamingPolicy.STANDARD
        else -> throw com.zenstream.zenstreammobile.data.AudioDataSaverUnavailable()
    }

/** Retry an already-attached track with its original policy; sample only a new selection. */
internal fun selectAudioStreamingPolicy(
    enabled: Boolean,
    network: AudioNetworkMetering,
    previousOrOverride: AudioStreamingPolicy? = null,
): AudioStreamingPolicy =
    previousOrOverride
        ?: if (enabled && network != AudioNetworkMetering.UNMETERED) {
            AudioStreamingPolicy.DATA_SAVER
        } else {
            AudioStreamingPolicy.STANDARD
        }
