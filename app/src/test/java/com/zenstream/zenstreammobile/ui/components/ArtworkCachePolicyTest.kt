package com.zenstream.zenstreammobile.ui.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtworkCachePolicyTest {
    private val server = "https://server.example/zenstream/"
    private val artworkUrl = "${server}api/catalog/items/artist-id/images/Primary"

    @Test
    fun matchesBothProxiedPrimaryArtistRoutesWithATicketAndWidth() {
        for (source in listOf("deezer", "utaitedb")) {
            val request =
                authenticatedImageUrl(
                    "$artworkUrl?language=en&source=$source&w=320",
                    "fixture-ticket",
                )
            assertTrue(source, shouldBypassArtistArtworkDiskCache(request, server))
            assertTrue(
                shouldBypassArtistArtworkDiskCache(
                    "$artworkUrl?source=local&source=$source",
                    server,
                )
            )
        }
    }

    @Test
    fun leavesUnmarkedAndNonmatchingRequestsAlone() {
        for (url in
            listOf(
                "$artworkUrl?language=en",
                "$artworkUrl?source=musicbrainz",
                "$artworkUrl?source=utaitedb-preview",
                "$artworkUrl?note=source%3Ddeezer",
                "$artworkUrl?source=deezer&source=local",
                "${server}api/catalog/items/artist-id/images/Backdrop?source=deezer",
                "${server}api/users/fixture/avatar?source=utaitedb",
                "https://server.example/something/api/catalog/items/artist-id/images/Primary?source=deezer",
                "$artworkUrl?source=deezer".replace("server.example", "other.example"),
            )) {
            assertFalse(url, shouldBypassArtistArtworkDiskCache(url, server))
        }
    }
}
