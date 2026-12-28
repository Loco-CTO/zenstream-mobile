package com.zenstream.zenstreammobile.data

import com.zenstream.zenstreammobile.model.AuthSession
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProfileAvatarCacheTest {
    @get:Rule val temporary = TemporaryFolder()

    private val session =
        AuthSession("https://server.example", "token", "user", "User", avatarVersion = "v1")
    private val image = "RIFF1234WEBP".toByteArray()

    @Test
    fun storesOnlyTheCurrentAccountAndVersion() = runBlocking {
        val cache = ProfileAvatarCache(File(temporary.root, "avatars"))
        assertTrue(cache.saveIfCurrent(session, image) { session })
        assertArrayEquals(image, cache.fileFor(session)!!.readBytes())
        assertNull(cache.fileFor(session.copy(serverUrl = "https://other.example")))
        assertNull(cache.fileFor(session.copy(userId = "other")))
        assertNull(cache.fileFor(session.copy(avatarVersion = "v2")))
        assertNull(cache.fileFor(session.copy(avatarVersion = null)))
    }

    @Test
    fun rejectsResponsesAfterLogoutAccountChangeVersionChangeOrTokenRotation() = runBlocking {
        val cache = ProfileAvatarCache(File(temporary.root, "avatars"))
        val changed =
            listOf(
                null,
                session.copy(serverUrl = "https://other.example"),
                session.copy(userId = "other"),
                session.copy(avatarVersion = "v2"),
                session.copy(token = "rotated"),
            )
        for (current in changed) {
            assertFalse(cache.saveIfCurrent(session, image) { current })
        }
        assertNull(cache.fileFor(session))
    }

    @Test
    fun replacesOldVersionAndRemovesOnlyTheSelectedAccount() = runBlocking {
        val cache = ProfileAvatarCache(File(temporary.root, "avatars"))
        val updated = session.copy(avatarVersion = "v2")
        val other = session.copy(userId = "other")
        assertTrue(cache.saveIfCurrent(session, image) { session })
        assertTrue(cache.saveIfCurrent(updated, image) { updated })
        assertNull(cache.fileFor(session))
        assertTrue(cache.saveIfCurrent(other, image) { other })
        cache.removeAccount(session.serverUrl, session.userId)
        assertNull(cache.fileFor(updated))
        assertArrayEquals(image, cache.fileFor(other)!!.readBytes())
        cache.removeVersion(other.serverUrl, other.userId, other.avatarVersion)
        assertNull(cache.fileFor(other))
    }

    @Test
    fun unreadableImagesAreRetriedOnceUntilTheConnectionResets() = runBlocking {
        val cache = ProfileAvatarCache(File(temporary.root, "avatars"))
        assertTrue(cache.saveIfCurrent(session, image) { session })
        cache.rejectVersion(session)
        assertNull(cache.fileFor(session))
        assertTrue(cache.mayRetry(session))
        assertTrue(cache.saveIfCurrent(session, image) { session })
        cache.rejectVersion(session)
        assertFalse(cache.mayRetry(session))
        cache.resetRejections(session)
        assertTrue(cache.mayRetry(session))
    }

    @Test
    fun rejectsNonImagesAndMissingVersionsWithoutReplacingTheCachedFile() = runBlocking {
        val cache = ProfileAvatarCache(File(temporary.root, "avatars"))
        assertTrue(cache.saveIfCurrent(session, image) { session })
        assertFalse(cache.saveIfCurrent(session, "<html>error</html>".toByteArray()) { session })
        assertFalse(cache.saveIfCurrent(session.copy(avatarVersion = null), image) { session })
        assertArrayEquals(image, cache.fileFor(session)!!.readBytes())
    }
}
