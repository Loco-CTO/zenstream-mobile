package com.zenstream.zenstreammobile.data

import java.io.IOException
import java.io.InterruptedIOException
import java.net.ProtocolException
import java.net.UnknownServiceException
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import org.json.JSONException

enum class AuthenticationFailure {
    INVALID_CREDENTIALS,
    SERVER_UNREACHABLE,
    NETWORK_TIMEOUT,
    CLEARTEXT_BLOCKED,
    TLS_FAILURE,
    SERVER_UNAVAILABLE,
    UNSUPPORTED_SERVER,
    UNEXPECTED_RESPONSE,
    ACCESS_RESTRICTED,
    RATE_LIMITED,
    SESSION_INITIALIZATION,
}

internal enum class AuthenticationStep {
    LOGIN,
    BOOTSTRAP,
    RESOURCE_TICKET,
    SESSION_STORAGE,
}

internal const val INVALID_CREDENTIALS_CODE = "invalid_credentials"

internal class AuthenticationException(
    val failure: AuthenticationFailure,
    val step: AuthenticationStep,
    val statusCode: Int? = null,
) : Exception(failure.name)

internal inline fun <T> authenticationStep(step: AuthenticationStep, action: () -> T): T =
    try {
        action()
    } catch (error: CancellationException) {
        throw error
    } catch (error: AuthenticationException) {
        throw error
    } catch (error: Exception) {
        throw authenticationException(step, error)
    }

internal fun authenticationException(
    step: AuthenticationStep,
    error: Exception,
    receivedStatusCode: Int? = null,
): AuthenticationException {
    val status = (error as? CatalogException)?.statusCode ?: receivedStatusCode
    val failure =
        if (step == AuthenticationStep.SESSION_STORAGE) {
            AuthenticationFailure.SESSION_INITIALIZATION
        } else {
            when (error) {
                is CatalogException -> authenticationStatusFailure(step, error)
                else ->
                    transportFailure(error)
                        ?: if (step == AuthenticationStep.LOGIN) {
                            AuthenticationFailure.UNEXPECTED_RESPONSE
                        } else {
                            AuthenticationFailure.SESSION_INITIALIZATION
                        }
            }
        }
    return AuthenticationException(failure, step, status)
}

internal fun connectionFailure(error: Exception): AuthenticationFailure =
    when (error) {
        is UnsupportedServerCapabilitiesException -> AuthenticationFailure.UNSUPPORTED_SERVER
        is OrchestratorException ->
            connectionStatusFailure(error.statusCode)
                ?: if (error.statusCode == 403) {
                    AuthenticationFailure.ACCESS_RESTRICTED
                } else {
                    AuthenticationFailure.UNEXPECTED_RESPONSE
                }
        else -> transportFailure(error) ?: AuthenticationFailure.UNEXPECTED_RESPONSE
    }

private fun transportFailure(error: Exception): AuthenticationFailure? =
    when (error) {
        is CancellationException -> throw error
        is SSLException -> AuthenticationFailure.TLS_FAILURE
        is InterruptedIOException -> AuthenticationFailure.NETWORK_TIMEOUT
        is UnknownServiceException ->
            if (error.message?.startsWith("CLEARTEXT communication ") == true) {
                AuthenticationFailure.CLEARTEXT_BLOCKED
            } else {
                AuthenticationFailure.SERVER_UNREACHABLE
            }
        is JSONException,
        is ProtocolException -> AuthenticationFailure.UNEXPECTED_RESPONSE
        is IOException -> AuthenticationFailure.SERVER_UNREACHABLE
        else -> null
    }

private fun authenticationStatusFailure(
    step: AuthenticationStep,
    error: CatalogException,
): AuthenticationFailure =
    connectionStatusFailure(error.statusCode)
        ?: when {
            step != AuthenticationStep.LOGIN -> AuthenticationFailure.SESSION_INITIALIZATION
            error.statusCode == 401 && error.serverCode == INVALID_CREDENTIALS_CODE ->
                AuthenticationFailure.INVALID_CREDENTIALS
            error.statusCode == 403 -> AuthenticationFailure.ACCESS_RESTRICTED
            else -> AuthenticationFailure.UNEXPECTED_RESPONSE
        }

private fun connectionStatusFailure(statusCode: Int): AuthenticationFailure? =
    when (statusCode) {
        408 -> AuthenticationFailure.NETWORK_TIMEOUT
        429 -> AuthenticationFailure.RATE_LIMITED
        404,
        405,
        501 -> AuthenticationFailure.UNSUPPORTED_SERVER
        in 500..599 -> AuthenticationFailure.SERVER_UNAVAILABLE
        else -> null
    }
