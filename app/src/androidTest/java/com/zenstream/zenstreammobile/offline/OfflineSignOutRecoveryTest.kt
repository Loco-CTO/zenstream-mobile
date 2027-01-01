package com.zenstream.zenstreammobile.offline

import androidx.test.platform.app.InstrumentationRegistry
import com.zenstream.zenstreammobile.data.OrchestratorApi
import com.zenstream.zenstreammobile.model.AuthSession
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Run only on a disposable, unconfigured debug installation. */
class OfflineSignOutRecoveryTest {
    @Test
    fun signingOutWhileOfflineAllowsServerValidationAgain() = runBlocking {
        val runtime = OfflineRuntime.get(InstrumentationRegistry.getInstrumentation().targetContext)
        assumeTrue(runtime.sessionStore.session.first() == null)
        assumeTrue(runtime.sessionStore.serverUrl.first() == null)
        val previous = runtime.connection.state.first { it.initialized }
        assumeTrue(previous.mode == ConnectionMode.AUTOMATIC && previous.profile == null)

        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"catalog":true,"apiVersion":2}"""))
            server.start()
            val address = server.url("/").toString().trimEnd('/')
            val session = AuthSession(address, "test-token", "test-user", "Test")
            try {
                runtime.sessionStore.saveSession(session)
                runtime.connection.setMode(ConnectionMode.OFFLINE)
                runtime.connection.state.first { it.mode == ConnectionMode.OFFLINE }
                assertFalse(OfflineNetworkPolicy.allowed)
                runtime.sessionStore.clearSession()
                withTimeout(10_000) {
                    runtime.connection.state.first { it.mode == ConnectionMode.AUTOMATIC }
                    while (!OfflineNetworkPolicy.allowed) delay(10)
                }
                OrchestratorApi().fetchConfig(address)
                assertEquals("/api/config", server.takeRequest().path)
            } finally {
                runtime.sessionStore.clearAll()
                runtime.connection.setMode(previous.mode)
            }
        }
    }
}
