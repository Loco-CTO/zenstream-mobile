package com.zenstream.zenstreammobile.ui

import com.zenstream.zenstreammobile.data.CatalogException
import com.zenstream.zenstreammobile.data.MusicDataSource
import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.model.MediaItem
import com.zenstream.zenstreammobile.model.MusicAlbumData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MusicAlbumErrorTest {
    private val dispatcher = StandardTestDispatcher()
    private val session = AuthSession("https://example.test", "token", "user", "Test")

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun unauthorizedResponseClearsTheRequestingSession() = runTest {
        val source = AlbumSource(CatalogException(401, "Session expired"))
        val model = MusicAlbumViewModel(source, session, "album")

        advanceUntilIdle()

        assertEquals(session, source.clearedSession)
        assertTrue(model.uiState.value.error)
        assertFalse(model.uiState.value.loading)
    }

    @Test
    fun unexpectedFailureKeepsTheSessionAndAllowsRetry() = runTest {
        val source = AlbumSource(IllegalStateException("Unexpected failure"))
        val model = MusicAlbumViewModel(source, session, "album")

        advanceUntilIdle()

        assertNull(source.clearedSession)
        assertTrue(model.uiState.value.error)

        model.load()
        advanceUntilIdle()

        assertNull(source.clearedSession)
        assertFalse(model.uiState.value.error)
        assertEquals("album", model.uiState.value.data?.album?.id)
    }

    private class AlbumSource(private val firstFailure: Throwable) : MusicDataSource {
        private var firstRequest = true
        var clearedSession: AuthSession? = null
            private set

        override suspend fun clearSession(): Nothing = error("Unexpected unconditional clear")

        override suspend fun clearSessionIfCurrent(session: AuthSession) {
            clearedSession = session
        }

        override suspend fun musicAlbum(session: AuthSession, albumId: String): MusicAlbumData {
            if (firstRequest) {
                firstRequest = false
                throw firstFailure
            }
            return MusicAlbumData(MediaItem(albumId, "Album"))
        }

        override suspend fun musicArtist(session: AuthSession, artistId: String): Nothing =
            error("Unexpected artist request")

        override suspend fun musicArtistTracks(session: AuthSession, artistId: String): Nothing =
            error("Unexpected artist tracks request")

        override suspend fun audioLyrics(session: AuthSession, itemId: String): Nothing =
            error("Unexpected lyrics request")

        override suspend fun recordAudioPlayStart(
            session: AuthSession,
            itemId: String,
            playbackInstanceId: String,
        ): Nothing = error("Unexpected play-start request")

        override suspend fun setFavorite(
            session: AuthSession,
            itemId: String,
            favorite: Boolean,
        ): Nothing = error("Unexpected favorite request")
    }
}
