package com.zenstream.zenstreammobile.ui.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtworkCachePolicyTest {
    private val server = "https://server.example/zenstream/"
    private val artworkUrl = "${server}api/catalog/items/artist-id/images/Primary"

    @Test
    fun matchesTheProxiedPrimaryArtistRouteWithATicketAndWidth() {
        val request =
            authenticatedImageUrl("$artworkUrl?language=en&source=deezer&w=320", "fixture-ticket")

        assertTrue(isDeezerArtistArtworkUrl(request, server))
        assertTrue(isDeezerArtistArtworkUrl("$artworkUrl?source=local&source=deezer", server))
    }

    @Test
    fun leavesUnmarkedAndNonmatchingRequestsAlone() {
        for (url in
            listOf(
                "$artworkUrl?language=en",
                "$artworkUrl?source=musicbrainz",
                "$artworkUrl?note=source%3Ddeezer",
                "$artworkUrl?source=deezer&source=local",
                "${server}api/catalog/items/artist-id/images/Backdrop?source=deezer",
                "${server}api/users/fixture/avatar?source=deezer",
                "https://server.example/something/api/catalog/items/artist-id/images/Primary?source=deezer",
                "$artworkUrl?source=deezer".replace("server.example", "other.example"),
            )) {
            assertFalse(url, isDeezerArtistArtworkUrl(url, server))
        }
    }
}
