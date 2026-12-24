package com.zenstream.zenstreammobile.ui.components

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.zenstream.zenstreammobile.data.CatalogApi
import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.model.MediaItem
import com.zenstream.zenstreammobile.offline.ConnectionMode
import com.zenstream.zenstreammobile.offline.LocalDownloadUi
import okhttp3.HttpUrl.Companion.toHttpUrl

/** Builds the same authenticated image request for artwork and person portraits. */
fun authenticatedImageRequest(
    context: Context,
    url: String,
    session: AuthSession,
): ImageRequest {
    val requestUrl =
        authenticatedImageUrl(
            resolveImageUrl(session.serverUrl, url),
            session.artworkTicket ?: session.resourceTicket,
        )
    return ImageRequest.Builder(context)
        .data(requestUrl)
        .httpHeaders(
            NetworkHeaders.Builder()
                .set("Authorization", CatalogApi.authorizationHeader(session.token))
                .build()
        )
        .crossfade(true)
        .build()
}

internal fun resolveImageUrl(serverUrl: String, url: String): String =
    if (url.startsWith("/")) "${serverUrl.trimEnd('/')}$url" else url

internal fun authenticatedImageUrl(url: String, resourceTicket: String?): String =
    resourceTicket?.takeIf(String::isNotBlank)?.let { ticket ->
        url.toHttpUrl().newBuilder().addQueryParameter("access", ticket).build().toString()
    } ?: url

@Composable
internal fun catalogueArtwork(
    item: MediaItem?,
    url: String?,
    session: AuthSession,
    kind: String = "Primary",
): Any? {
    val runtime = LocalDownloadUi.current?.runtime
    val state = runtime?.connection?.state?.collectAsStateWithLifecycle()?.value
    if (runtime == null || state?.mode != ConnectionMode.OFFLINE)
        return url?.let { authenticatedImageRequest(LocalContext.current, it, session) }
    val profileId = state.profile ?: return null
    if (item == null) return null
    val file by
        produceState<java.io.File?>(null, profileId, item, kind, session.userId) {
            value = null
            val profile = runtime.database.offline().profile(profileId) ?: return@produceState
            if (
                profile.locked ||
                    profile.account != session.userId ||
                    profile.serverUrl != session.serverUrl
            )
                return@produceState
            value =
                listOfNotNull(item.id, item.albumId, item.seriesId, item.parentId)
                    .distinct()
                    .firstNotNullOfOrNull {
                        com.zenstream.zenstreammobile.offline.offlineUiRead(null) {
                            runtime.audio.artwork(profileId, it, kind)
                        }
                    }
        }
    return file
}
