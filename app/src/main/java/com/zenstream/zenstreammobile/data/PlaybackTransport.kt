package com.zenstream.zenstreammobile.data

import com.zenstream.zenstreammobile.model.PlaybackData

private const val HLS_MIME_TYPE = "application/x-mpegURL"

/** Resolve the prepared stream format, not the requested bitrate or the original file format. */
internal fun playbackMimeType(playback: PlaybackData, streamUrl: String): String? {
    if (playback.mode == "local") return playback.mimeType

    val declared = playback.mimeType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
    when {
        declared in
            setOf(
                "application/vnd.apple.mpegurl",
                "application/x-mpegurl",
                "application/mpegurl",
                "audio/mpegurl",
                "audio/x-mpegurl",
            ) -> return HLS_MIME_TYPE
        declared.startsWith("video/") || declared.startsWith("audio/") -> return declared
    }

    val extension =
        streamUrl
            .substringBefore('?')
            .substringBefore('#')
            .substringAfterLast('/')
            .substringAfterLast('.', "")
            .lowercase()
    if (extension == "m3u8") return HLS_MIME_TYPE
    // These legacy negotiation modes return session playlists, even with an opaque URL.
    if (playback.mode in setOf("remux", "audio-transcode", "video-transcode")) {
        return HLS_MIME_TYPE
    }
    return containerMimeType(extension)
        ?: containerMimeType(playback.source.container?.substringBefore(',')?.trim()?.lowercase())
}

private fun containerMimeType(container: String?): String? =
    when (container) {
        "mp4",
        "m4v",
        "mov" -> "video/mp4"
        "mkv",
        "matroska" -> "video/x-matroska"
        "webm" -> "video/webm"
        "ts",
        "m2ts" -> "video/mp2t"
        "avi" -> "video/avi"
        "mp3" -> "audio/mpeg"
        "aac" -> "audio/aac"
        else -> null
    }
