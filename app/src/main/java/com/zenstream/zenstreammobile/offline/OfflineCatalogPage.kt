package com.zenstream.zenstreammobile.offline

import com.zenstream.zenstreammobile.data.catalogMediaItem
import com.zenstream.zenstreammobile.model.MediaItem
import org.json.JSONObject

internal const val OFFLINE_CATALOG_PAGE_SIZE = 100

data class OfflinePageEpisodeSeries(
    val episodeId: String,
    val seriesId: String?,
    val seriesName: String?,
)

internal data class OfflineCatalogPage(
    val rows: List<OfflineCatalogItem>,
    val states: Map<String, OfflineUserState>,
    val episodeSeries: Map<String, OfflinePageEpisodeSeries>,
) {
    fun mediaItems(fallbackSeriesName: Boolean): List<MediaItem> = rows.map { row ->
        val series = episodeSeries[row.id]
        val parsed =
            resolveOfflineCatalogItem(row, states[row.id], series?.seriesId?.let(states::get))
        if (fallbackSeriesName && row.type == "episode" && parsed.seriesName.isNullOrBlank()) {
            parsed.copy(seriesName = series?.seriesName)
        } else parsed
    }
}

internal fun resolveOfflineCatalogItem(
    row: OfflineCatalogItem,
    state: OfflineUserState?,
    seriesState: OfflineUserState?,
): MediaItem {
    val payload = JSONObject(row.payload)
    val merged = JSONObject(state?.canonical ?: "{}")
    JSONObject(state?.overlay ?: "{}").let { overlay ->
        overlay.keys().forEach { merged.put(it, overlay.get(it)) }
    }
    state?.localOnlyResume?.let { local ->
        JSONObject(local).let { value ->
            value.keys().forEach { merged.put(it, value.get(it)) }
        }
    }
    if (seriesState != null) {
        val canonical = JSONObject(seriesState.canonical)
        val overlay = JSONObject(seriesState.overlay)
        if (canonical.has("following") || overlay.has("following"))
            merged.put(
                "following",
                overlay.optBoolean("following", canonical.optBoolean("following")),
            )
    }
    payload.put("userState", merged)
    return catalogMediaItem(payload)
}
