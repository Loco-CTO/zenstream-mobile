package com.zenstream.zenstreammobile.ui.components

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.disk.DiskCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.zenstream.zenstreammobile.data.imageUrl
import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.model.MediaItem
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import okio.Path.Companion.toPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AuthenticatedArtworkCacheTest {
    @Test
    fun deezerPortraitSkipsDiskReadsAndWritesButOrdinaryArtworkStillCaches() =
        assertPortraitCacheBehavior("deezer")

    @Test
    fun utaiteDbPortraitSkipsDiskReadsAndWritesButOrdinaryArtworkStillCaches() =
        assertPortraitCacheBehavior("utaitedb")

    private fun assertPortraitCacheBehavior(source: String) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.cacheDir, "artwork-cache-${UUID.randomUUID()}")
        val disk = DiskCache.Builder().directory(directory.absolutePath.toPath()).build()
        val loader =
            ImageLoader.Builder(context)
                .diskCache(disk)
                .components { add(OkHttpNetworkFetcherFactory(callFactory = { OkHttpClient() })) }
                .build()
        try {
            MockWebServer().use { server ->
                server.start()
                val session =
                    AuthSession(
                        server.url("/zenstream").toString(),
                        "fixture-token",
                        "fixture-user",
                        "Fixture",
                        resourceTicket = "fixture-resource",
                        artworkTicket = "fixture-artwork",
                    )
                fun artworkRequest(id: String, query: String): ImageRequest {
                    val item =
                        MediaItem(
                            id,
                            "Synthetic artist",
                            type = "MusicArtist",
                            imageTags =
                                mapOf("Primary" to "/api/catalog/items/$id/images/Primary?$query"),
                        )
                    val url = requireNotNull(imageUrl(session.serverUrl, item, "Primary", 320, 320))
                    return authenticatedImageRequest(context, url, session)
                        .newBuilder()
                        .memoryCachePolicy(CachePolicy.DISABLED)
                        .build()
                }

                val portrait = artworkRequest("$source-artist", "language=en&source=$source")
                val normal = artworkRequest("ordinary-artist", "language=en")
                val portraitKey = portrait.data.toString()
                val png = syntheticPng()

                server.enqueue(pngResponse(png, "private, no-store"))
                assertEquals(DataSource.NETWORK, loader.load(portrait))
                assertFalse(disk.hasEntry(portraitKey))
                val recorded = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
                assertEquals("Bearer fixture-token", recorded.getHeader("Authorization"))
                val url = checkNotNull(recorded.requestUrl)
                assertEquals(
                    "/zenstream/api/catalog/items/$source-artist/images/Primary",
                    url.encodedPath,
                )
                assertEquals("en", url.queryParameter("language"))
                assertEquals(source, url.queryParameter("source"))
                assertEquals("320", url.queryParameter("w"))
                assertEquals("fixture-artwork", url.queryParameter("access"))

                // Seed an entry at the same URL to simulate a pre-existing cached response.
                server.enqueue(pngResponse(png, "public, max-age=3600"))
                val seed = portrait.newBuilder().diskCachePolicy(CachePolicy.ENABLED).build()
                assertEquals(DataSource.NETWORK, loader.load(seed))
                assertTrue(disk.hasEntry(portraitKey))
                server.enqueue(pngResponse(png, "private, no-store"))
                assertEquals(DataSource.NETWORK, loader.load(portrait))
                assertEquals(3, server.requestCount)

                server.enqueue(pngResponse(png, "public, max-age=3600"))
                assertEquals(DataSource.NETWORK, loader.load(normal))
                assertTrue(disk.hasEntry(normal.data.toString()))
                // A queued response prevents a hung test if a regression makes another request.
                server.enqueue(pngResponse(png, "public, max-age=3600"))
                assertEquals(DataSource.DISK, loader.load(normal))
                assertEquals(4, server.requestCount)
            }
        } finally {
            loader.shutdown()
            disk.shutdown()
            directory.deleteRecursively()
        }
    }

    private suspend fun ImageLoader.load(request: ImageRequest): DataSource {
        val result = execute(request)
        if (result is ErrorResult)
            throw AssertionError("Could not load fixture artwork", result.throwable)
        return (result as SuccessResult).dataSource
    }

    private fun DiskCache.hasEntry(key: String): Boolean = openSnapshot(key)?.use { true } ?: false

    private fun syntheticPng(): ByteArray {
        val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        return try {
            ByteArrayOutputStream().use { bytes ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes))
                bytes.toByteArray()
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun pngResponse(png: ByteArray, cacheControl: String): MockResponse =
        MockResponse()
            .setHeader("Content-Type", "image/png")
            .setHeader("Cache-Control", cacheControl)
            .setBody(Buffer().write(png))
}
