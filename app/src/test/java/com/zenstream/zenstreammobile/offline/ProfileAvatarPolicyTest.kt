package com.zenstream.zenstreammobile.offline

import com.zenstream.zenstreammobile.model.AuthSession
import java.net.SocketTimeoutException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileAvatarPolicyTest {
    private val session = AuthSession("https://server.example", "token", "user", "User")
    private val connected =
        ConnectionState(
            initialized = true,
            mode = ConnectionMode.AUTOMATIC,
            reachability = ServerReachability.REACHABLE,
            authentication = OnlineAuthentication.AUTHENTICATED,
            profileLease = ProfileConnectionLease(profileConnectionKey(session), 1_000L),
        )

    @Test
    fun profileChangesRequireAFreshMatchingAuthenticatedConnection() {
        assertTrue(profileChangesAllowed(connected, session, 1_000L))
        assertTrue(profileChangesAllowed(connected, session, 46_000L))
        assertFalse(profileChangesAllowed(connected, session, 46_001L))
        assertFalse(profileChangesAllowed(connected, session, 999L))
        assertFalse(profileChangesAllowed(null, session, 1_000L))
        assertFalse(profileChangesAllowed(connected.copy(initialized = false), session, 1_000L))
        assertFalse(profileChangesAllowed(connected.copy(profileLease = null), session, 1_000L))
        assertFalse(
            profileChangesAllowed(connected.copy(mode = ConnectionMode.OFFLINE), session, 1_000L)
        )
        assertFalse(profileChangesAllowed(connected, session.copy(userId = "other"), 1_000L))
        assertFalse(
            profileChangesAllowed(
                connected,
                session.copy(serverUrl = "https://other.example"),
                1_000L,
            )
        )
        assertFalse(profileChangesAllowed(connected, session.copy(token = "rotated"), 1_000L))
        for (reachability in
            ServerReachability.entries.filter { it != ServerReachability.REACHABLE }) {
            assertFalse(
                profileChangesAllowed(connected.copy(reachability = reachability), session, 1_000L)
            )
        }
        for (authentication in
            OnlineAuthentication.entries.filter { it != OnlineAuthentication.AUTHENTICATED }) {
            assertFalse(
                profileChangesAllowed(
                    connected.copy(authentication = authentication),
                    session,
                    1_000L,
                )
            )
        }
    }

    @Test
    fun avatarRefreshCanEstablishInitialReachabilityButNeverRunsOffline() {
        assertTrue(profileAvatarRefreshAllowed(connected))
        assertTrue(
            profileAvatarRefreshAllowed(connected.copy(reachability = ServerReachability.UNKNOWN))
        )
        assertFalse(profileAvatarRefreshAllowed(null))
        assertFalse(profileAvatarRefreshAllowed(connected.copy(initialized = false)))
        assertFalse(profileAvatarRefreshAllowed(connected.copy(mode = ConnectionMode.OFFLINE)))
        assertTrue(
            profileAvatarRefreshAllowed(
                connected.copy(authentication = OnlineAuthentication.NEEDS_SIGN_IN)
            )
        )
        for (reachability in
            listOf(
                ServerReachability.UNREACHABLE,
                ServerReachability.CERTIFICATE_ERROR,
                ServerReachability.PERMISSION_DENIED,
            )) {
            assertFalse(profileAvatarRefreshAllowed(connected.copy(reachability = reachability)))
        }
    }

    @Test
    fun serverErrorsAndTimeoutsInvalidateProfileHealth() {
        assertTrue(profileRequestFailed(null, SocketTimeoutException()))
        assertTrue(profileRequestFailed(401, null))
        assertTrue(profileRequestFailed(503, null))
        assertFalse(profileRequestFailed(200, null))
        assertFalse(profileRequestFailed(404, null))
    }
}
