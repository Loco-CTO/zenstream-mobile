package com.zenstream.zenstreammobile.offline

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerAvailabilityTest {
    @Test
    fun probesCheckIdentityAndKeepBackgroundRequestsAnonymous() = runBlocking {
        MockWebServer().use { server ->
            val url = server.url("/zen").toString()
            val profile = OfflineProfile("id", "server", "owner", url, "User")
            server.enqueue(MockResponse().setResponseCode(401))
            assertEquals(Availability.AVAILABLE, ServerAvailability.check(url))
            val request = server.takeRequest()
            assertNull(request.getHeader("Authorization"))
            assertEquals("/zen/api/auth/me", request.path)
            server.enqueue(MockResponse().setResponseCode(503))
            assertEquals(Availability.UNAVAILABLE, ServerAvailability.check(url))
            server.enqueue(MockResponse().setResponseCode(401))
            assertEquals(Availability.SIGN_IN, ServerAvailability.check(url, "test", profile))
            server.enqueue(MockResponse().setBody("""{"user":{"id":"different"}}"""))
            assertEquals(Availability.SIGN_IN, ServerAvailability.check(url, "test", profile))
            for (id in listOf("other", "server")) {
                server.enqueue(MockResponse().setBody("""{"user":{"id":"owner"}}"""))
                server.enqueue(
                    MockResponse().setBody("""{"enabled":true,"serverInstanceId":"$id"}""")
                )
                assertEquals(
                    if (id == "server") Availability.AVAILABLE else Availability.WRONG_SERVER,
                    ServerAvailability.check(url, "test", profile),
                )
            }
        }
    }
}
