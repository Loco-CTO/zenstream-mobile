package com.zenstream.zenstreammobile.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.zenstream.zenstreammobile.model.AuthSession
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ServerValidationTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val storeName =
        "${INSTRUMENTATION_SESSION_DATA_STORE_NAME}_validation_${UUID.randomUUID()}"
    private val store = SessionStore(context, dataStoreName = storeName)
    private val client = OkHttpClient()
    private val repository = CatalogRepository(CatalogApi(client), store, OrchestratorApi(client))
    private val current = "https://existing.example"
    private val existingSession = AuthSession(current, "existing-access", "account", "Account")

    @Test
    fun successfulValidationPromotesThePendingAddress() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(validConfig())
            val address = server.url("/").toString().trimEnd('/')

            repository.configureOrchestrator(address)

            assertEquals("/api/config", server.takeRequest(5, TimeUnit.SECONDS)?.path)
            assertEquals(address, store.serverUrl.first())
            assertNull(store.pendingServerUrl.first())
        }
    }

    @Test
    fun unsuccessfulValidationKeepsTheExistingServerAndSession() = runBlocking {
        store.saveServerConfig(current)
        store.saveSession(existingSession)
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"catalog":false}"""))
            val address = server.url("/").toString().trimEnd('/')
            val failure =
                runCatching { repository.configureOrchestrator(address) }.exceptionOrNull()

            assertTrue(failure is UnsupportedServerCapabilitiesException)
            val reopened = SessionStore(context, dataStoreName = storeName)
            assertEquals(address, reopened.pendingServerUrl.first())
            assertEquals(current, reopened.serverUrl.first())
            assertEquals(existingSession, reopened.session.first())

            server.enqueue(validConfig())
            assertEquals(existingSession, repository.configureOrchestrator(address))
            assertEquals(address, reopened.serverUrl.first())
            assertNull(reopened.session.first())
            assertNull(reopened.pendingServerUrl.first())
        }
    }

    @Test
    fun delayedValidationKeepsInitialSetupPendingUntilResponse() = runBlocking {
        val releaseResponse = CountDownLatch(1)
        MockWebServer().use { server ->
            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse =
                        if (releaseResponse.await(5, TimeUnit.SECONDS)) validConfig()
                        else MockResponse().setResponseCode(503)
                }
            val address = server.url("/").toString().trimEnd('/')
            val validation = async { repository.configureOrchestrator(address) }
            try {
                awaitConfigRequest(server)
                assertEquals(address, store.pendingServerUrl.first())
                assertNull(store.serverUrl.first())
            } finally {
                releaseResponse.countDown()
            }

            validation.await()
            assertEquals(address, store.serverUrl.first())
        }
    }

    @Test
    fun interruptedValidationLeavesTheAddressAvailableForRetry() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val address = server.url("/").toString().trimEnd('/')
            val validation = async { repository.configureOrchestrator(address) }
            awaitConfigRequest(server)

            withTimeout(2_000) { validation.cancelAndJoin() }
            val reopened = SessionStore(context, dataStoreName = storeName)
            assertEquals(address, reopened.pendingServerUrl.first())
            assertNull(reopened.serverUrl.first())
        }
    }

    private suspend fun awaitConfigRequest(server: MockWebServer) =
        withContext(Dispatchers.IO) {
            assertEquals("/api/config", server.takeRequest(5, TimeUnit.SECONDS)?.path)
        }

    private fun validConfig() = MockResponse().setBody("""{"apiVersion":2,"catalog":true}""")
}
