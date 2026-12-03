package com.zenstream.zenstreammobile.data

import org.json.JSONObject

internal const val AUDIO_DATA_SAVER_PROFILE = "data-saver-v1"
private const val DATA_SAVER_BITRATE = 128_000

internal class AudioDataSaverUnavailable(cause: Throwable? = null) :
    IllegalStateException("Audio Data Saver is unavailable", cause)

internal data class AudioStreamingAcknowledgment(
    val profile: String,
    val transport: String,
    val targetBitrate: Int?,
)

internal fun parseAudioStreamingProfiles(config: JSONObject): Set<String> {
    val profiles = config.optJSONArray("audioStreamingProfiles") ?: return emptySet()
    return (0 until profiles.length()).mapNotNull { profiles.opt(it) as? String }.toSet()
}

internal fun requireAudioStreamingAcknowledgment(
    json: JSONObject,
    requested: String,
): AudioStreamingAcknowledgment {
    val profile = json.opt("audioStreamingProfile") as? String
    val transport = json.opt("transport") as? String
    val mode = json.opt("mode") as? String
    val url = json.opt("url") as? String
    val mime = (json.opt("mimeType") as? String)?.substringBefore(';')?.trim()?.lowercase()
    val rawTarget = if (json.isNull("audioTargetBitrate")) null else json.opt("audioTargetBitrate")
    val target = rawTarget as? Int
    val path = url.orEmpty().substringBefore('?').substringBefore('#').lowercase()
    val safeTransport =
        when (transport) {
            "direct" ->
                mode == "direct" &&
                    !path.endsWith(".m3u8") &&
                    mime?.startsWith("audio/") == true &&
                    mime !in setOf("audio/mpegurl", "audio/x-mpegurl")
            "hls" ->
                mode == "audio-transcode" &&
                    mime in
                        setOf(
                            "application/vnd.apple.mpegurl",
                            "application/x-mpegurl",
                            "application/mpegurl",
                        )
            else -> false
        }
    if (
        profile != requested ||
            !safeTransport ||
            url.isNullOrBlank() ||
            (rawTarget != null && (target == null || target !in 1..DATA_SAVER_BITRATE))
    ) {
        throw AudioDataSaverUnavailable()
    }
    return AudioStreamingAcknowledgment(requested, requireNotNull(transport), target)
}
