package com.zenstream.zenstreammobile.offline

import com.zenstream.zenstreammobile.model.AuthSession
import java.security.MessageDigest

internal const val PROFILE_CONNECTION_LEASE_MILLIS = 45_000L

internal fun profileRequestFailed(status: Int?, error: Throwable?): Boolean =
    error != null || status == 401 || (status != null && status >= 500)

/** The key binds a short-lived connection check to the current account and credentials. */
internal fun profileConnectionKey(session: AuthSession): String =
    MessageDigest.getInstance("SHA-256")
        .digest("${session.serverUrl}\u0000${session.userId}\u0000${session.token}".toByteArray())
        .joinToString("") { "%02x".format(it) }

data class ProfileConnectionLease(val key: String, val verifiedAtMillis: Long)

/** Account changes require a recent authenticated response from this server. */
internal fun profileChangesAllowed(
    state: ConnectionState?,
    session: AuthSession,
    nowMillis: Long = System.currentTimeMillis(),
): Boolean {
    val lease = state?.profileLease ?: return false
    return state.initialized &&
        state.mode == ConnectionMode.AUTOMATIC &&
        state.reachability == ServerReachability.REACHABLE &&
        state.authentication == OnlineAuthentication.AUTHENTICATED &&
        lease.key == profileConnectionKey(session) &&
        nowMillis - lease.verifiedAtMillis in 0..PROFILE_CONNECTION_LEASE_MILLIS
}

/** An initial unknown reachability may be resolved by an authenticated request itself. */
internal fun profileAvatarRefreshAllowed(state: ConnectionState?): Boolean =
    state != null &&
        state.initialized &&
        state.mode == ConnectionMode.AUTOMATIC &&
        state.reachability in setOf(ServerReachability.UNKNOWN, ServerReachability.REACHABLE)
