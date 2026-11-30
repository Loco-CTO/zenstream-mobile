package com.zenstream.zenstreammobile.ui.components

import android.content.Context
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.zenstream.zenstreammobile.data.CatalogApi
import com.zenstream.zenstreammobile.model.AuthSession
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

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
        .apply {
            // Coil's default disk strategy does not honor the fallback's HTTP no-store.
            if (shouldBypassArtistArtworkDiskCache(requestUrl, session.serverUrl)) {
                diskCachePolicy(CachePolicy.DISABLED)
            }
        }
        .build()
}

internal fun resolveImageUrl(serverUrl: String, url: String): String =
    if (url.startsWith("/")) "${serverUrl.trimEnd('/')}$url" else url

internal fun authenticatedImageUrl(url: String, resourceTicket: String?): String =
    resourceTicket?.takeIf(String::isNotBlank)?.let { ticket ->
        url.toHttpUrl().newBuilder().addQueryParameter("access", ticket).build().toString()
    } ?: url

internal fun shouldBypassArtistArtworkDiskCache(url: String, serverUrl: String): Boolean {
    val request = url.toHttpUrlOrNull() ?: return false
    val source = request.queryParameterValues("source").lastOrNull()
    if (source != "deezer" && source != "utaitedb") return false
    val server = serverUrl.toHttpUrlOrNull() ?: return false
    if (
        request.scheme != server.scheme ||
            request.host != server.host ||
            request.port != server.port
    )
        return false

    val prefix = "${server.encodedPath.trimEnd('/')}/api/catalog/items/"
    val path = request.encodedPath
    if (!path.startsWith(prefix)) return false
    val segments = path.removePrefix(prefix).split('/')
    return segments.size == 3 &&
        segments[0].isNotEmpty() &&
        segments[1] == "images" &&
        segments[2] == "Primary"
}
