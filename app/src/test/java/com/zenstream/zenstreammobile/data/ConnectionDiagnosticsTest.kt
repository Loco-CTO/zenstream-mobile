package com.zenstream.zenstreammobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionDiagnosticsTest {
    @Test
    fun keepsTheLatestTwelveEventsAndExpiresOldEvents() {
        var elapsed = 0L
        val history = ConnectionDiagnosticHistory { elapsed }
        repeat(15) {
            history.record(
                ConnectionDiagnosticEvent(
                    DiagnosticStage.SERVER_CHECK,
                    DiagnosticOutcome.FAILED,
                    statusCode = 500 + it,
                )
            )
        }
        assertEquals((503..514).reversed().toList(), history.snapshot().map { it.statusCode })
        elapsed = 30 * 60 * 1000L
        assertTrue(history.snapshot().isEmpty())
    }

    @Test
    fun projectsOnlyKnownAuthStagesAndCategories() {
        val event = authDiagnosticEvent("login_failed", 401, "BOOTSTRAP_SESSION_INITIALIZATION")
        assertEquals(DiagnosticStage.ACCOUNT_BOOTSTRAP, event?.stage)
        assertEquals(AuthenticationFailure.SESSION_INITIALIZATION, event?.failure)
        assertEquals(401, event?.statusCode)

        val secret = "name password private.example token cookie response"
        val unrecognized = authDiagnosticEvent("login_failed", null, secret)
        assertEquals(DiagnosticStage.SIGN_IN, unrecognized?.stage)
        assertNull(unrecognized?.failure)
        assertFalse(unrecognized.toString().contains(secret))

        assertNull(authDiagnosticEvent(secret, null, secret))
    }

    @Test
    fun rejectsOutOfRangeStatusAndInvalidApiVersion() {
        val history = ConnectionDiagnosticHistory { 0L }
        history.record(
            ConnectionDiagnosticEvent(
                DiagnosticStage.SERVER_CHECK,
                DiagnosticOutcome.FAILED,
                statusCode = 999,
                apiVersion = -1,
            )
        )
        assertNull(history.snapshot().single().statusCode)
        assertNull(history.snapshot().single().apiVersion)
    }
}
