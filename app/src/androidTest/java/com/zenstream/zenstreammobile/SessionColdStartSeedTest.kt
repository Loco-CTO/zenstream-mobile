package com.zenstream.zenstreammobile

import androidx.test.platform.app.InstrumentationRegistry
import com.zenstream.zenstreammobile.data.SessionStore
import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.offline.ConnectionMode
import com.zenstream.zenstreammobile.offline.OfflineAsset
import com.zenstream.zenstreammobile.offline.OfflineProfile
import com.zenstream.zenstreammobile.offline.OfflineRuntime
import com.zenstream.zenstreammobile.offline.OfflineSelection
import com.zenstream.zenstreammobile.offline.OfflineTransfer
import com.zenstream.zenstreammobile.offline.setModeAndAwait
import java.security.MessageDigest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Seed for the external cold-start controller; never writes over a configured session. */
class SessionColdStartSeedTest {
    @Test
    fun seed() = runBlocking {
        val serverArgument = InstrumentationRegistry.getArguments().getString("coldStartServer")
        assumeTrue(
            "This helper is run by the cold-start controller",
            !serverArgument.isNullOrBlank(),
        )
        val server = requireNotNull(serverArgument)
        val store = SessionStore(InstrumentationRegistry.getInstrumentation().targetContext)
        if (InstrumentationRegistry.getArguments().getString("coldStartCleanup") == "true") {
            check(store.serverUrl.first() == server)
            check(store.session.first()?.userId in listOf(null, "cold-account"))
            store.clearAll()
            store.saveCheckForUpdatesOnStartup(true)
            return@runBlocking
        }
        check(
            store.session.first() == null &&
                store.serverUrl.first() == null &&
                store.pendingServerUrl.first() == null
        )
        val mode = InstrumentationRegistry.getArguments().getString("coldStartMode") ?: "expired"
        val now = System.currentTimeMillis()
        store.saveServerConfig(server)
        store.saveCheckForUpdatesOnStartup(false)
        val session =
            when (mode) {
                "valid" ->
                    AuthSession(
                        serverUrl = server,
                        token = "cold-valid-access",
                        userId = "cold-account",
                        username = "Cold Account",
                        refreshToken = "cold-valid-refresh",
                        accessExpiresAtMillis = now + 3_600_000,
                        refreshExpiresAtMillis = now + 86_400_000,
                    )
                "revoked" ->
                    AuthSession(
                        serverUrl = server,
                        token = "cold-old-access",
                        userId = "cold-account",
                        username = "Cold Account",
                        refreshToken = "cold-revoked-refresh",
                        accessExpiresAtMillis = now - 60_000,
                        refreshExpiresAtMillis = now + 86_400_000,
                    )
                "expired" ->
                    AuthSession(
                        serverUrl = server,
                        token = "cold-old-access",
                        userId = "cold-account",
                        username = "Cold Account",
                        refreshToken = "cold-old-refresh",
                        accessExpiresAtMillis = now - 60_000,
                        refreshExpiresAtMillis = now + 86_400_000,
                    )
                else -> error("Unsupported cold-start session mode: $mode")
            }
        store.saveSession(session)
        // Only used by an opt-in external cold-start test on an empty emulator.
        if (InstrumentationRegistry.getArguments().getString("savedMovie") == "true") {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val runtime = OfflineRuntime.get(instrumentation.targetContext)
            runtime.connection.state.first { it.initialized }
            val dao = runtime.database.offline()
            check(dao.profiles().first().isEmpty())
            val profile =
                OfflineProfile(
                    OfflineProfile.identity("cold-server", session.userId),
                    "cold-server",
                    session.userId,
                    server,
                    "Cold Account",
                )
            dao.putProfile(profile)
            runtime.connection.selectProfile(profile.id)
            val bytes =
                instrumentation.context.assets.open("offline/video.mp4").use { it.readBytes() }
            val digest =
                MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
                    "%02x".format(it)
                }
            val length = bytes.size.toLong()
            val asset = "f".repeat(64)
            dao.putSelection(
                OfflineSelection(
                    profile.id,
                    "cold-selection",
                    "movie",
                    "catalog",
                    "Video",
                    "{}",
                    state = "queued",
                    itemCount = 1,
                )
            )
            runtime.catalog.ingestItems(
                profile.id,
                listOf(
                    JSONObject()
                        .put("id", "movie")
                        .put("libraryId", "films")
                        .put("type", "movie")
                        .put("metadata", JSONObject().put("title", "Cold launch movie"))
                ),
            )
            dao.putTransfer(
                OfflineTransfer(
                    profile.id,
                    "cold-transfer",
                    "cold-selection",
                    "movie",
                    "{}",
                    state = "publishing",
                    assetId = asset,
                    bytes = length,
                    total = length,
                )
            )
            runtime.storage.staging(profile.id, asset).apply {
                parentFile!!.mkdirs()
                writeBytes(bytes)
            }
            runtime.storage.publish(
                OfflineAsset(
                    profile.id,
                    asset,
                    "movie",
                    "original",
                    "source",
                    "revision",
                    length,
                    digest,
                    "video/mp4",
                    JSONObject().put("durationSeconds", 12).toString(),
                    "",
                ),
                "cold-transfer",
            )
            runtime.connection.setModeAndAwait(ConnectionMode.AUTOMATIC)
        }
    }
}
