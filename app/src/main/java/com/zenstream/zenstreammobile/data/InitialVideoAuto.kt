package com.zenstream.zenstreammobile.data

import org.json.JSONObject

internal const val VIDEO_AUTO_480P = "video-480p-v1"
internal const val VIDEO_AUTO_720P = "video-720p-v1"
internal const val VIDEO_ADAPTIVE_PROFILE = "video-adaptive-v1"

internal fun mobileVideoProfile(quality: MobileVideoQuality, advertised: Set<String>): String? =
    when (quality) {
        MobileVideoQuality.P480 -> VIDEO_AUTO_480P
        MobileVideoQuality.P720 -> VIDEO_AUTO_720P
        MobileVideoQuality.AUTO -> VIDEO_ADAPTIVE_PROFILE.takeIf { it in advertised }
    }

internal data class VideoNetworkHint(
    val validated: Boolean,
    val metered: Boolean,
    val downstreamKbps: Int,
)

internal fun initialVideoProfile(
    enabled: Boolean,
    manualBitrate: Int?,
    syncplay: Boolean,
    network: VideoNetworkHint?,
): String? {
    if (
        !enabled ||
            (manualBitrate ?: 0) > 0 ||
            syncplay ||
            network == null ||
            !network.validated ||
            network.downstreamKbps <= 0
    )
        return null
    return when {
        network.downstreamKbps < 4_000 -> VIDEO_AUTO_480P
        network.metered || network.downstreamKbps < 8_000 -> VIDEO_AUTO_720P
        else -> null
    }
}

internal class InitialVideoProfileUnavailable(cause: Throwable? = null) :
    IllegalStateException("Network-aware video start is unavailable", cause)

internal fun parseVideoStreamingProfiles(config: JSONObject): Set<String> =
    streamingProfiles(config, "videoStreamingProfiles") +
        streamingProfiles(config, "mobileStreamingProfiles").filter { it == VIDEO_ADAPTIVE_PROFILE }

internal fun streamingProfiles(config: JSONObject, key: String): Set<String> {
    val profiles = config.optJSONArray(key) ?: return emptySet()
    return (0 until profiles.length()).mapNotNull { profiles.opt(it) as? String }.toSet()
}

internal fun requireVideoStreamingAcknowledgment(
    json: JSONObject,
    requested: String,
    sourceId: String?,
    audioStreamId: Int?,
): String {
    val mime = (json.opt("mimeType") as? String)?.substringBefore(';')?.trim()?.lowercase()
    val responseSource = json.opt("sourceId") as? String
    val payloadSource = (json.optJSONObject("source")?.opt("id") as? String)
    val responseAudio = json.opt("audioStreamId") as? Int
    val profileKey =
        if (requested == VIDEO_ADAPTIVE_PROFILE) "mobileStreamingProfile"
        else "videoStreamingProfile"
    if (
        json.opt(profileKey) != requested ||
            json.opt("transport") != "hls" ||
            json.opt("mode") != "video-transcode" ||
            (json.opt("url") as? String).isNullOrBlank() ||
            mime !in
                setOf(
                    "application/vnd.apple.mpegurl",
                    "application/x-mpegurl",
                    "application/mpegurl",
                ) ||
            responseSource.isNullOrBlank() ||
            responseSource != payloadSource ||
            (sourceId != null && responseSource != sourceId) ||
            (audioStreamId != null && responseAudio != audioStreamId)
    )
        throw InitialVideoProfileUnavailable()
    return requested
}
