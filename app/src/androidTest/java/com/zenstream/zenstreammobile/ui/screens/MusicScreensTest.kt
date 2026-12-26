package com.zenstream.zenstreammobile.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.data.MusicDataSource
import com.zenstream.zenstreammobile.model.ArtistCredit
import com.zenstream.zenstreammobile.model.AudioLyrics
import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.model.MediaItem
import com.zenstream.zenstreammobile.model.MusicAlbumData
import com.zenstream.zenstreammobile.model.MusicArtistData
import com.zenstream.zenstreammobile.model.PlaylistData
import com.zenstream.zenstreammobile.model.PlaylistSummary
import com.zenstream.zenstreammobile.ui.components.AudioTrackRow
import com.zenstream.zenstreammobile.ui.theme.ZenStreamTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MusicScreensTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun longTrackArtistCreditsEllipsizeOnOneLine() {
        val track =
            MediaItem(
                id = "track",
                name = "How It's Done",
                type = "Audio",
                artistCredits =
                    listOf(
                        ArtistCredit(
                            name = "HUNTR/X (EJAE, AUDREY NUNA & REI AMI)",
                            joinPhrase = " & ",
                        ),
                        ArtistCredit(name = "KPop Demon Hunters Cast", joinPhrase = " & "),
                        ArtistCredit(name = "Another Contributing Artist"),
                    ),
            )
        val fullCredit =
            "HUNTR/X (EJAE, AUDREY NUNA & REI AMI) & KPop Demon Hunters Cast & Another Contributing Artist"

        composeRule.setContent {
            ZenStreamTheme {
                AudioTrackRow(
                    item = track,
                    onClick = {},
                    onFavorite = {},
                    modifier = Modifier.width(280.dp),
                )
            }
        }

        val results = mutableListOf<TextLayoutResult>()
        composeRule
            .onNodeWithText(fullCredit, useUnmergedTree = true)
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }

        val layout = results.single()
        assertEquals(1, layout.lineCount)
        assertTrue(layout.isLineEllipsized(0))
    }

    @Test
    fun narrowTrackCombinesFavoriteAndPlaylistWhileKeepingPlaybackAvailable() {
        val item = MediaItem("track", "Example Track", type = "Audio")
        val width = mutableStateOf(300.dp)
        var played = 0
        var favorites = 0
        var playlistRequests = 0
        composeRule.setContent {
            ZenStreamTheme {
                AudioTrackRow(
                    item = item,
                    onClick = { played++ },
                    onFavorite = { favorites++ },
                    onAddToPlaylist = { showTrigger, openRequest ->
                        SideEffect { playlistRequests = openRequest }
                        if (showTrigger) Text("Inline playlist control")
                    },
                    modifier = Modifier.requiredWidth(width.value),
                )
            }
        }

        val context = composeRule.activity
        val favorite = context.getString(R.string.add_favorite)
        val more =
            composeRule.onNodeWithContentDescription(
                context.getString(R.string.offline_actions_for, item.name)
            )
        composeRule.onNodeWithContentDescription(favorite).assertDoesNotExist()
        composeRule.onNodeWithText("Inline playlist control").assertDoesNotExist()
        composeRule.onNodeWithText(item.name).performClick()
        more.performClick()
        composeRule.onNodeWithText(favorite).performClick()
        more.performClick()
        composeRule.onNodeWithText(context.getString(R.string.add_to_playlist)).performClick()
        composeRule.runOnIdle {
            assertEquals(1, played)
            assertEquals(1, favorites)
            assertEquals(1, playlistRequests)
            width.value = 390.dp
        }

        more.assertDoesNotExist()
        composeRule.onNodeWithContentDescription(favorite).assertIsDisplayed()
        composeRule.onNodeWithText("Inline playlist control").assertIsDisplayed()
    }

    @Test
    fun narrowAlbumKeepsPlayAndPutsFavoriteAndShuffleInMore() {
        val album = MediaItem(id = "album", name = "Example Album", type = "MusicAlbum")
        val track = MediaItem(id = "track", name = "Example Track", type = "Audio")
        val repository =
            FakeMusicDataSource(album = MusicAlbumData(album = album, tracks = listOf(track)))
        val session = AuthSession("https://example.com", "token", "user", "name")
        val playbackModes = mutableListOf<Boolean>()
        composeRule.setContent {
            ZenStreamTheme {
                Box(Modifier.width(300.dp)) {
                    MusicAlbumScreen(
                        repository = repository,
                        session = session,
                        albumId = album.id,
                        onBack = {},
                        onOpenArtist = {},
                        onOpenAlbum = {},
                        onPlayTracks = { _, _, shuffle -> playbackModes += shuffle },
                        onAddToQueue = {},
                    )
                }
            }
        }

        val context = composeRule.activity
        val shuffle = context.getString(R.string.music_shuffle_album)
        val favorite = context.getString(R.string.add_favorite)
        val more = composeRule.onNodeWithContentDescription(context.getString(R.string.show_more))
        composeRule.onNodeWithContentDescription(shuffle).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(favorite).assertDoesNotExist()
        composeRule
            .onNodeWithContentDescription(context.getString(R.string.music_play_album))
            .assertIsDisplayed()
            .performClick()
        more.performClick()
        composeRule.onNodeWithText(favorite).performClick()
        more.performClick()
        composeRule.onNodeWithText(context.getString(R.string.remove_favorite)).assertIsDisplayed()
        composeRule.onNodeWithText(shuffle).performClick()
        composeRule.runOnIdle { assertEquals(listOf(false, true), playbackModes) }
    }

    @Test
    fun albumOverviewExpandsAndCollapses() {
        val album =
            MediaItem(
                id = "album",
                name = "Example Album",
                type = "MusicAlbum",
                overview = longOverview("Album"),
            )
        val session = AuthSession("https://example.com", "token", "user", "name")
        composeRule.setContent {
            ZenStreamTheme {
                MusicAlbumScreen(
                    repository = FakeMusicDataSource(album = MusicAlbumData(album = album)),
                    session = session,
                    albumId = album.id,
                    onBack = {},
                    onOpenArtist = {},
                    onOpenAlbum = {},
                    onPlayTracks = { _, _, _ -> },
                    onAddToQueue = {},
                )
            }
        }

        assertExpansionCycle()
    }

    @Test
    fun selectingTracksAcrossDiscsRevealsEachRowBelowAlbumBar() {
        val tracks = buildList {
            repeat(32) { index ->
                val number = index + 1
                add(
                    MediaItem(
                        id = "disc-1-track-$number",
                        name = "Disc 1 Track $number",
                        type = "Audio",
                        discNumber = 1,
                        trackNumber = number,
                    )
                )
            }
            repeat(32) { index ->
                val number = index + 1
                add(
                    MediaItem(
                        id = "disc-2-track-$number",
                        name = "Disc 2 Track $number",
                        type = "Audio",
                        discNumber = 2,
                        trackNumber = number,
                    )
                )
            }
        }
        val album = MediaItem(id = "album", name = "Example Album", type = "MusicAlbum")
        val repository = FakeMusicDataSource(album = MusicAlbumData(album = album, tracks = tracks))
        val session = AuthSession("https://example.com", "token", "user", "name")
        val selectedTrackId = mutableStateOf(tracks[19].id)
        val selections = listOf(tracks[19], tracks[44], tracks.first(), tracks[36], tracks.last())
        val albumBar = composeRule.onNodeWithTag("detail_overlay_top_bar")

        composeRule.setContent {
            ZenStreamTheme {
                MusicAlbumScreen(
                    repository = repository,
                    session = session,
                    albumId = album.id,
                    selectedTrackId = selectedTrackId.value,
                    onBack = {},
                    onOpenArtist = {},
                    onOpenAlbum = {},
                    onPlayTracks = { _, _, _ -> },
                    onAddToQueue = {},
                )
            }
        }

        selections.forEach { track ->
            composeRule.runOnIdle { selectedTrackId.value = track.id }
            composeRule.waitForIdle()
            val selectedRow =
                composeRule
                    .onNodeWithTag("album-search-track-${track.id}")
                    .assertIsDisplayed()
                    .fetchSemanticsNode()
                    .boundsInRoot
            val top = albumBar.fetchSemanticsNode().boundsInRoot.bottom
            val bottom = composeRule.onRoot().fetchSemanticsNode().boundsInRoot.bottom
            assertTrue("${track.name} must clear the album bar", selectedRow.top >= top - 1f)
            assertTrue(
                "${track.name} must fit above the viewport end",
                selectedRow.bottom <= bottom,
            )
        }
    }

    @Test
    fun albumSearchLocatorUsesExactTrackIdAndClearsOnActivationOrTimeout() {
        val tracks =
            List(120) { index ->
                MediaItem(
                    id = "track-$index",
                    name = if (index == 1 || index == 116) "Same title" else "Track $index",
                    type = "Audio",
                    discNumber = index / 40 + 1,
                    trackNumber = index % 40 + 1,
                )
            }
        val early = tracks[1]
        val late = tracks[116]
        val album = MediaItem(id = "album", name = "Example Album", type = "MusicAlbum")
        val repository = FakeMusicDataSource(album = MusicAlbumData(album = album, tracks = tracks))
        val session = AuthSession("https://example.com", "token", "user", "name")
        val selectedTrackId = mutableStateOf<String?>(late.id)
        val played = mutableListOf<String>()

        composeRule.setContent {
            ZenStreamTheme {
                MusicAlbumScreen(
                    repository = repository,
                    session = session,
                    albumId = album.id,
                    selectedTrackId = selectedTrackId.value,
                    currentTrackId = early.id,
                    onBack = {},
                    onOpenArtist = {},
                    onOpenAlbum = {},
                    onPlayTracks = { queue, index, _ -> played += queue[index].id },
                    onAddToQueue = {},
                )
            }
        }

        val lateLocator = composeRule.onNodeWithTag("album-search-track-${late.id}")
        val earlyLocator = composeRule.onNodeWithTag("album-search-track-${early.id}")
        lateLocator.assertIsDisplayed()
        earlyLocator.assertDoesNotExist()
        composeRule.runOnIdle { assertTrue(played.isEmpty()) }

        lateLocator.performClick()
        lateLocator.assertDoesNotExist()
        composeRule.runOnIdle {
            assertEquals(listOf(late.id), played)
            selectedTrackId.value = early.id
        }

        earlyLocator.assertIsDisplayed()
        lateLocator.assertDoesNotExist()
        composeRule.mainClock.advanceTimeBy(6_000)
        earlyLocator.assertDoesNotExist()
        composeRule.onNodeWithText(early.name).assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(listOf(late.id), played) }
    }

    @Test
    fun artistOverviewExpandsAndCollapses() {
        val artist =
            MediaItem(
                id = "artist",
                name = "Example Artist",
                type = "MusicArtist",
                overview = longOverview("Artist"),
            )
        val session = AuthSession("https://example.com", "token", "user", "name")
        composeRule.setContent {
            ZenStreamTheme {
                MusicArtistScreen(
                    repository = FakeMusicDataSource(artist = MusicArtistData(artist = artist)),
                    session = session,
                    artistId = artist.id,
                    onBack = {},
                    onOpenArtist = {},
                    onOpenAlbum = {},
                    onPlayTracks = { _, _, _ -> },
                    onAddToQueue = {},
                )
            }
        }

        assertExpansionCycle()
    }

    @Test
    fun creatingPlaylistFromAlbumPickerAddsTheSelectedAlbum() {
        val album = MediaItem(id = "album", name = "Example Album", type = "MusicAlbum")
        val track = MediaItem(id = "track", name = "Example Track", type = "Audio")
        val repository =
            FakeMusicDataSource(album = MusicAlbumData(album = album, tracks = listOf(track)))
        val session = AuthSession("https://example.com", "token", "user", "name")
        val context = composeRule.activity

        composeRule.setContent {
            ZenStreamTheme {
                MusicAlbumScreen(
                    repository = repository,
                    session = session,
                    albumId = album.id,
                    onBack = {},
                    onOpenArtist = {},
                    onOpenAlbum = {},
                    onPlayTracks = { _, _, _ -> },
                    onAddToQueue = {},
                )
            }
        }

        composeRule
            .onNodeWithContentDescription(context.getString(R.string.show_more))
            .performClick()
        composeRule.onNodeWithText(context.getString(R.string.add_to_playlist)).performClick()
        composeRule.onNodeWithText(context.getString(R.string.create_playlist)).performClick()
        composeRule.onAllNodes(hasSetTextAction())[0].performTextInput("Road Trip")
        composeRule.onNodeWithText(context.getString(R.string.save)).performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) { repository.createdEntityId == album.id }
        assert(repository.createdPlaylistName == "Road Trip")
    }

    private fun assertExpansionCycle() {
        val showMore = composeRule.activity.getString(R.string.show_more)
        val showLess = composeRule.activity.getString(R.string.show_less)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(showMore).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(showMore).performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithText(showLess).performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithText(showMore).performScrollTo().assertIsDisplayed()
    }

    private fun longOverview(label: String): String =
        List(8) { line ->
                "$label line ${line + 1} contains enough detail to require the expandable preview."
            }
            .joinToString(" ")
}

private class FakeMusicDataSource(
    private val album: MusicAlbumData? = null,
    private val artist: MusicArtistData? = null,
) : MusicDataSource {
    var createdEntityId: String? = null
    var createdPlaylistName: String? = null

    override suspend fun clearSession() = Unit

    override suspend fun musicAlbum(session: AuthSession, albumId: String): MusicAlbumData =
        requireNotNull(album)

    override suspend fun musicArtist(session: AuthSession, artistId: String): MusicArtistData =
        requireNotNull(artist)

    override suspend fun musicArtistTracks(
        session: AuthSession,
        artistId: String,
    ): List<MediaItem> = artist?.tracks.orEmpty()

    override suspend fun audioLyrics(session: AuthSession, itemId: String): AudioLyrics? = null

    override suspend fun recordAudioPlayStart(
        session: AuthSession,
        itemId: String,
        playbackInstanceId: String,
    ) = Unit

    override suspend fun setFavorite(session: AuthSession, itemId: String, favorite: Boolean) = Unit

    override suspend fun playlists(
        session: AuthSession,
        membershipSourceId: String?,
    ): List<PlaylistSummary> = emptyList()

    override suspend fun createPlaylist(
        session: AuthSession,
        name: String,
        description: String?,
        isPrivate: Boolean,
        entityId: String?,
    ): PlaylistData {
        createdEntityId = entityId
        createdPlaylistName = name
        return PlaylistData(PlaylistSummary(id = "playlist", name = name, isPrivate = isPrivate))
    }
}
