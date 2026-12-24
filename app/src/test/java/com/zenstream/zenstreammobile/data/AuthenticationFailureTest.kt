package com.zenstream.zenstreammobile.data

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.net.UnknownServiceException
import javax.net.ssl.SSLHandshakeException
import kotlin.test.assertFailsWith
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class AuthenticationFailureTest {
    @Test
    fun distinguishesLoginRejectionFromProxyUnauthorizedResponse() = runBlocking {
        val rejection = loginFailure(response(401, """{"detail":"Invalid credentials."}"""))
        val proxyResponse = loginFailure(response(401, "<html>Authentication required</html>"))

        assertEquals(AuthenticationFailure.INVALID_CREDENTIALS, rejection.failure)
        assertEquals(AuthenticationStep.LOGIN, rejection.step)
        assertEquals(401, rejection.statusCode)
        assertEquals(AuthenticationFailure.UNEXPECTED_RESPONSE, proxyResponse.failure)
        assertEquals(401, proxyResponse.statusCode)
    }

    @Test
    fun mapsLoginHttpFailuresWithoutUsingServerMessages() = runBlocking {
        val statuses =
            mapOf(
                403 to AuthenticationFailure.ACCESS_RESTRICTED,
                404 to AuthenticationFailure.UNSUPPORTED_SERVER,
                405 to AuthenticationFailure.UNSUPPORTED_SERVER,
                408 to AuthenticationFailure.NETWORK_TIMEOUT,
                422 to AuthenticationFailure.UNEXPECTED_RESPONSE,
                429 to AuthenticationFailure.RATE_LIMITED,
                501 to AuthenticationFailure.UNSUPPORTED_SERVER,
                503 to AuthenticationFailure.SERVER_UNAVAILABLE,
            )
        for ((status, failure) in statuses) {
            val result =
                loginFailure(
                    response(status, """{"detail":"internal fixture detail"}""")
                        .addHeader("Retry-After", "1")
                )
            assertEquals(failure, result.failure)
            assertEquals(AuthenticationStep.LOGIN, result.step)
            assertEquals(status, result.statusCode)
            assertEquals(failure.name, result.message)
            assertNull(result.cause)
        }
    }

    @Test
    fun retainsTheHttpStatusWhenTheLoginBodyCannotBeReadOrParsed() = runBlocking {
        val responses =
            listOf(
                response(200),
                response(200, "<html>Welcome</html>"),
                successfulLogin().setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY),
            )
        for (response in responses) {
            val result = loginFailure(response)
            assertEquals(200, result.statusCode)
            assertEquals(AuthenticationStep.LOGIN, result.step)
            assertNull(result.cause)
        }
    }

    @Test
    fun rejectsMalformedSuccessfulLoginResponses() = runBlocking {
        val invalidPayloads =
            listOf(
                """{"user":{"id":"fixture-account"}}""",
                """{"token":"fixture-access-token","user":{"id":false}}""",
            )
        for (payload in invalidPayloads) {
            val result = loginFailure(response(200, payload))
            assertEquals(AuthenticationFailure.UNEXPECTED_RESPONSE, result.failure)
            assertEquals(AuthenticationStep.LOGIN, result.step)
        }
    }

    @Test
    fun preservesTheSessionInitializationPhaseForRejectedBootstrapAndResourceTickets() =
        runBlocking {
            val bootstrapFailure =
                loginFailure(
                    successfulLogin(),
                    response(401, """{"detail":"Invalid credentials."}"""),
                )
            val ticketFailure =
                loginFailure(
                    successfulLogin(),
                    response(404),
                    response(401, """{"detail":"Authentication required."}"""),
                )

            assertEquals(AuthenticationFailure.SESSION_INITIALIZATION, bootstrapFailure.failure)
            assertEquals(AuthenticationStep.BOOTSTRAP, bootstrapFailure.step)
            assertEquals(401, bootstrapFailure.statusCode)
            assertEquals(AuthenticationFailure.SESSION_INITIALIZATION, ticketFailure.failure)
            assertEquals(AuthenticationStep.RESOURCE_TICKET, ticketFailure.step)
            assertEquals(401, ticketFailure.statusCode)
        }

    @Test
    fun rejectsABootstrapUserFromADifferentAccount() = runBlocking {
        val result =
            loginFailure(
                successfulLogin(),
                response(200, """{"user":{"id":"other-account"},"resourceTicket":"ticket"}"""),
            )

        assertEquals(AuthenticationFailure.SESSION_INITIALIZATION, result.failure)
        assertEquals(AuthenticationStep.BOOTSTRAP, result.step)
    }

    @Test
    fun keepsTheLoginIdentityWhenBootstrapOmitsTheUser() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(successfulLogin())
            server.enqueue(response(200, """{"resourceTicket":"fixture-ticket"}"""))
            server.start()

            val session =
                CatalogApi(OkHttpClient())
                    .authenticate(server.url("/").toString(), "fixture-user", "fixture-password")

            assertEquals("fixture-account", session.userId)
            assertEquals("fixture-ticket", session.resourceTicket)
            assertEquals(2, server.requestCount)
        }
    }

    @Test
    fun distinguishesNetworkTimeoutTlsAndUnreachableServer() = runBlocking {
        val failures =
            mapOf(
                UnknownHostException("fixture host") to AuthenticationFailure.SERVER_UNREACHABLE,
                SocketTimeoutException("fixture timeout") to AuthenticationFailure.NETWORK_TIMEOUT,
                SSLHandshakeException("fixture certificate") to AuthenticationFailure.TLS_FAILURE,
            )
        for ((transportError, failure) in failures) {
            val api =
                CatalogApi(OkHttpClient.Builder().addInterceptor { throw transportError }.build())
            val result =
                assertFailsWith<AuthenticationException> {
                    api.authenticate("https://fixture.invalid", "fixture-user", "fixture-password")
                }
            assertEquals(failure, result.failure)
            assertEquals(AuthenticationStep.LOGIN, result.step)
            assertNull(result.statusCode)
            assertNull(result.cause)
        }
    }

    @Test
    fun distinguishesBlockedCleartextFromOtherConnectionErrors() = runBlocking {
        val api =
            CatalogApi(
                OkHttpClient.Builder().connectionSpecs(listOf(ConnectionSpec.MODERN_TLS)).build()
            )
        val result =
            assertFailsWith<AuthenticationException> {
                api.authenticate("http://127.0.0.1:1", "fixture-user", "fixture-password")
            }
        assertEquals(AuthenticationFailure.CLEARTEXT_BLOCKED, result.failure)
        assertEquals(AuthenticationStep.LOGIN, result.step)
        assertNull(result.cause)
        assertEquals(
            AuthenticationFailure.CLEARTEXT_BLOCKED,
            connectionFailure(
                UnknownServiceException(
                    "CLEARTEXT communication to fixture.invalid not permitted by network security policy"
                )
            ),
        )
        assertEquals(
            AuthenticationFailure.SERVER_UNREACHABLE,
            connectionFailure(UnknownServiceException("fixture service failure")),
        )
    }

    @Test
    fun connectionValidationDistinguishesNetworkTransportAndServerErrors() {
        assertEquals(
            AuthenticationFailure.UNSUPPORTED_SERVER,
            connectionFailure(UnsupportedServerCapabilitiesException()),
        )
        val validationFailures =
            mapOf(
                UnknownHostException() to AuthenticationFailure.SERVER_UNREACHABLE,
                SocketTimeoutException() to AuthenticationFailure.NETWORK_TIMEOUT,
                SSLHandshakeException("fixture") to AuthenticationFailure.TLS_FAILURE,
                JSONException("fixture") to AuthenticationFailure.UNEXPECTED_RESPONSE,
                OrchestratorException(401, "fixture") to AuthenticationFailure.UNEXPECTED_RESPONSE,
                OrchestratorException(403, "fixture") to AuthenticationFailure.ACCESS_RESTRICTED,
                OrchestratorException(404, "fixture") to AuthenticationFailure.UNSUPPORTED_SERVER,
                OrchestratorException(429, "fixture") to AuthenticationFailure.RATE_LIMITED,
                OrchestratorException(503, "fixture") to AuthenticationFailure.SERVER_UNAVAILABLE,
            )
        for ((error, failure) in validationFailures) {
            assertEquals(failure, connectionFailure(error))
        }
    }

    @Test
    fun localSessionStorageErrorsAreNotReportedAsNetworkFailures() {
        val result =
            assertFailsWith<AuthenticationException> {
                authenticationStep(AuthenticationStep.SESSION_STORAGE) {
                    throw IOException("fixture storage failure")
                }
            }
        assertEquals(AuthenticationFailure.SESSION_INITIALIZATION, result.failure)
        assertEquals(AuthenticationStep.SESSION_STORAGE, result.step)
    }

    @Test
    fun cancellationIsPropagated() {
        val cancellation = CancellationException("fixture cancellation")
        assertSame(
            cancellation,
            assertFailsWith<CancellationException> {
                authenticationStep(AuthenticationStep.BOOTSTRAP) { throw cancellation }
            },
        )
        assertSame(
            cancellation,
            assertFailsWith<CancellationException> { connectionFailure(cancellation) },
        )
    }

    private suspend fun loginFailure(vararg responses: MockResponse): AuthenticationException =
        MockWebServer().use { server ->
            responses.forEach(server::enqueue)
            server.start()
            val api = CatalogApi(OkHttpClient())
            val error =
                assertFailsWith<AuthenticationException> {
                    api.authenticate(server.url("/").toString(), "fixture-user", "fixture-password")
                }
            assertEquals(responses.size, server.requestCount)
            error
        }

    private fun successfulLogin() =
        response(200, """{"token":"fixture-access-token","user":{"id":"fixture-account"}}""")

    private fun response(status: Int, body: String = ""): MockResponse =
        MockResponse()
            .setResponseCode(status)
            .addHeader("Content-Type", "application/json")
            .setBody(body)
}
