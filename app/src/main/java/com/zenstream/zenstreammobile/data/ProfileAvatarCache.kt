package com.zenstream.zenstreammobile.data

import android.content.Context
import com.zenstream.zenstreammobile.model.AuthSession
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Stores only the signed-in account's avatar in app-private, non-backup storage. Versioned files
 * prevent a failed refresh from showing an older avatar after a change.
 */
internal class ProfileAvatarCache(private val root: File) {
    private val mutex = Mutex()
    private val rejected = ConcurrentHashMap<String, Int>()
    private val _changes = MutableStateFlow(0L)
    val changes = _changes.asStateFlow()

    private fun accountDirectory(server: String, userId: String): File =
        File(root, digest(server + "\u0000" + userId))

    private fun versionFile(server: String, userId: String, version: String): File =
        File(accountDirectory(server, userId), digest(version) + ".avatar")

    fun fileFor(session: AuthSession): File? {
        val version = session.avatarVersion?.takeIf(String::isNotBlank) ?: return null
        return versionFile(session.serverUrl, session.userId, version).takeIf {
            it.isFile && it.length() in 1..AVATAR_MAX_BYTES
        }
    }

    suspend fun saveIfCurrent(
        expected: AuthSession,
        bytes: ByteArray,
        currentSession: suspend () -> AuthSession?,
    ): Boolean =
        withContext(Dispatchers.IO) {
            val version =
                expected.avatarVersion?.takeIf(String::isNotBlank) ?: return@withContext false
            if (!isAvatarImage(bytes)) return@withContext false
            mutex.withLock {
                val current = currentSession()
                if (
                    current == null ||
                        current.serverUrl != expected.serverUrl ||
                        current.userId != expected.userId ||
                        current.token != expected.token ||
                        current.avatarVersion != version
                )
                    return@withLock false

                val target = versionFile(expected.serverUrl, expected.userId, version)
                val directory = target.parentFile ?: return@withLock false
                if (!directory.isDirectory && !directory.mkdirs()) return@withLock false
                val temporary = File.createTempFile("avatar-", ".tmp", directory)
                try {
                    temporary.writeBytes(bytes)
                    if (!temporary.renameTo(target)) throw IOException("Unable to save avatar")
                    directory.listFiles()?.filter { it != target }?.forEach { it.delete() }
                    _changes.value += 1
                    true
                } finally {
                    temporary.delete()
                }
            }
        }

    private fun rejectionKey(session: AuthSession): String? =
        session.avatarVersion?.takeIf(String::isNotBlank)?.let {
            versionFile(session.serverUrl, session.userId, it).absolutePath
        }

    fun mayRetry(session: AuthSession): Boolean =
        (rejectionKey(session)?.let { rejected[it] } ?: 0) < 2

    fun resetRejections(session: AuthSession) {
        rejectionKey(session)?.let(rejected::remove)
    }

    /** Retry an unreadable image once, then wait for a new connection or session. */
    suspend fun rejectVersion(session: AuthSession) =
        withContext(Dispatchers.IO) {
            val key = rejectionKey(session) ?: return@withContext
            mutex.withLock {
                if (File(key).delete()) {
                    rejected[key] = (rejected[key] ?: 0) + 1
                    _changes.value += 1
                }
            }
        }

    suspend fun removeAccount(server: String, userId: String) =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val directory = accountDirectory(server, userId)
                rejected.keys.removeAll { File(it).parentFile == directory }
                if (directory.deleteRecursively()) _changes.value += 1
            }
        }

    suspend fun removeVersion(server: String, userId: String, version: String?) =
        withContext(Dispatchers.IO) {
            val activeVersion = version?.takeIf(String::isNotBlank) ?: return@withContext
            mutex.withLock {
                if (versionFile(server, userId, activeVersion).delete()) _changes.value += 1
            }
        }

    companion object {
        private val instances = ConcurrentHashMap<String, ProfileAvatarCache>()

        fun forStore(context: Context, storeName: String): ProfileAvatarCache {
            val app = context.applicationContext ?: context
            val root = File(app.noBackupFilesDir, "profile-avatars/" + digest(storeName))
            return instances.computeIfAbsent(root.absolutePath) { ProfileAvatarCache(root) }
        }

        private fun digest(value: String): String =
            MessageDigest.getInstance("SHA-256")
                .digest(value.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }
}

internal fun isAvatarImage(bytes: ByteArray): Boolean {
    if (bytes.size.toLong() !in 12..AVATAR_MAX_BYTES) return false
    fun at(offset: Int, text: String): Boolean =
        offset + text.length <= bytes.size &&
            text.indices.all { bytes[offset + it].toInt() and 0xff == text[it].code }
    return (at(0, "RIFF") && at(8, "WEBP")) ||
        at(0, "GIF87a") ||
        at(0, "GIF89a") ||
        (bytes[0].toInt() and 0xff == 0xff && bytes[1].toInt() and 0xff == 0xd8) ||
        (bytes[0].toInt() and 0xff == 0x89 && at(1, "PNG\r\n\u001a\n"))
}
