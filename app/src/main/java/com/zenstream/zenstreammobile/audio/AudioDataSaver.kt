package com.zenstream.zenstreammobile.audio

internal enum class AudioNetworkMetering {
    UNMETERED,
    METERED,
    UNKNOWN,
}

internal enum class AudioStreamingPolicy {
    STANDARD,
    DATA_SAVER,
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
