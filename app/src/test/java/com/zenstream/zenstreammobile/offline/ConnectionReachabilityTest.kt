package com.zenstream.zenstreammobile.offline

import com.zenstream.zenstreammobile.data.StoredSessionState
import com.zenstream.zenstreammobile.model.AuthSession
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import org.junit.Assert.*
import org.junit.Test

class ConnectionReachabilityTest {
    @Test
    fun onlyRestoresOnlineAfterAConfirmedSignOut() {
        val offline = ConnectionState(initialized = true, mode = ConnectionMode.OFFLINE)
        val signedOut = StoredSessionState.Loaded(null)
        val session = AuthSession("https://server.example", "token", "user", "User")
        assertTrue(shouldRestoreOnlineForSignedOutSession(signedOut, offline))
        assertFalse(shouldRestoreOnlineForSignedOutSession(StoredSessionState.Loading, offline))
        assertFalse(
            shouldRestoreOnlineForSignedOutSession(
                StoredSessionState.TemporarilyUnavailable("storage"),
                offline,
            )
        )
        assertFalse(
            shouldRestoreOnlineForSignedOutSession(StoredSessionState.Loaded(session), offline)
        )
        assertFalse(
            shouldRestoreOnlineForSignedOutSession(signedOut, offline.copy(initialized = false))
        )
        assertFalse(
            shouldRestoreOnlineForSignedOutSession(
                signedOut,
                offline.copy(mode = ConnectionMode.AUTOMATIC),
            )
        )
    }

    @Test
    fun serverErrorResponsesStillProveTheServerIsReachable() {
        for (status in listOf(200, 401, 403, 404, 500, 502, 503)) {
            assertEquals(ServerReachability.REACHABLE, reportedServerReachability(status, null))
        }
    }

    @Test
    fun timeoutsAndInterruptedRequestsDoNotInvalidateReachability() {
        assertNull(reportedServerReachability(null, SocketTimeoutException("slow request")))
        assertNull(reportedServerReachability(null, IOException("Canceled")))
        assertNull(reportedServerReachability(null, IOException("stream was reset")))
    }

    @Test
    fun connectionAndCertificateFailuresRemainDistinct() {
        assertEquals(
            ServerReachability.UNREACHABLE,
            reportedServerReachability(null, ConnectException()),
        )
        assertEquals(
            ServerReachability.UNREACHABLE,
            reportedServerReachability(null, UnknownHostException()),
        )
        assertEquals(
            ServerReachability.CERTIFICATE_ERROR,
            reportedServerReachability(null, SSLHandshakeException("certificate")),
        )
    }

    @Test
    fun aSingleFailureDoesNotPromptAndDismissalSuppressesRepeats() {
        assertFalse(requiresOfflineChoice(1, false))
        assertTrue(requiresOfflineChoice(2, false))
        assertFalse(requiresOfflineChoice(4, true))
    }
}
