package com.zenstream.zenstreammobile.offline

import com.zenstream.zenstreammobile.model.MediaStream
import com.zenstream.zenstreammobile.model.PlaybackData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun ResolvedPlaybackSource.Local.knownHdr(): Boolean =
    org.json.JSONObject(asset.descriptor).optJSONArray("trackManifest")?.objects().orEmpty().any {
        it.optBoolean("isHdr") ||
            it.optString("colorTransfer").lowercase() in
                setOf("smpte2084", "arib-std-b67", "pq", "hlg")
    }

/** Only subtitles whose saved files are available enter the local text selector. */
internal fun ResolvedPlaybackSource.Local.videoData(): PlaybackData {
    val subtitles =
        supplements
            .filter { it.key.startsWith("subtitle:") }
            .mapNotNull { asset ->
                val index = asset.key.substringAfter(':').toIntOrNull() ?: return@mapNotNull null
                fun text(key: String): String? =
                    if (asset.descriptor.isNull(key)) null
                    else asset.descriptor.optString(key).takeIf { it.isNotBlank() }
                val language = text("language")
                val title = text("title") ?: text("name")
                MediaStream(
                    index,
                    "Subtitle",
                    displayTitle = downloadedSubtitleTitle(title, language),
                    language = language,
                    codec = "webvtt",
                    isDefault = asset.descriptor.optBoolean("isDefault"),
                )
            }
            .distinctBy { it.index }
    return data.copy(subtitles = subtitles)
}

internal suspend fun ResolvedPlaybackSource.Local.subtitleText(index: Int): String? =
    withContext(Dispatchers.IO) {
        supplements
            .firstOrNull { it.key == "subtitle:$index" }
            ?.file
            ?.takeIf { it.length() <= 16777216 }
            ?.readText()
    }
