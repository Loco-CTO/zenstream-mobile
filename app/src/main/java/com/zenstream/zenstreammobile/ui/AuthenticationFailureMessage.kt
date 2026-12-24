package com.zenstream.zenstreammobile.ui

import androidx.annotation.StringRes
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.data.AuthenticationFailure

@StringRes
internal fun authenticationFailureMessage(failure: AuthenticationFailure): Int =
    when (failure) {
        AuthenticationFailure.INVALID_CREDENTIALS -> R.string.login_failed
        AuthenticationFailure.SERVER_UNREACHABLE -> R.string.auth_server_unreachable
        AuthenticationFailure.NETWORK_TIMEOUT -> R.string.auth_network_timeout
        AuthenticationFailure.CLEARTEXT_BLOCKED -> R.string.auth_cleartext_blocked
        AuthenticationFailure.TLS_FAILURE -> R.string.auth_tls_failure
        AuthenticationFailure.SERVER_UNAVAILABLE -> R.string.auth_server_unavailable
        AuthenticationFailure.UNSUPPORTED_SERVER -> R.string.auth_unsupported_server
        AuthenticationFailure.UNEXPECTED_RESPONSE -> R.string.auth_unexpected_response
        AuthenticationFailure.ACCESS_RESTRICTED -> R.string.auth_access_restricted
        AuthenticationFailure.RATE_LIMITED -> R.string.auth_rate_limited
        AuthenticationFailure.SESSION_INITIALIZATION -> R.string.auth_session_initialization_failed
    }
