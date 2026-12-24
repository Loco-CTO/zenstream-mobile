package com.zenstream.zenstreammobile.ui

import com.zenstream.zenstreammobile.data.AuthPhase
import com.zenstream.zenstreammobile.data.AuthState
import com.zenstream.zenstreammobile.model.AuthSession
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUiStateTest {
    private val session = AuthSession("https://orchestrator.example", "access", "user-1", "User")

    @Test
    fun runtimeRefreshKeepsAuthenticatedMainEligibleWhileStartupGateRemainsExplicit() {
        val refreshing =
            AppUiState(
                loading = true,
                serverUrl = session.serverUrl,
                session = session,
                authState = AuthState(AuthPhase.REFRESHING, session),
            )

        assertFalse(refreshing.showMain)
        assertTrue(refreshing.copy(loading = false).showMain)
    }

    @Test
    fun definitiveRefreshRejectionStillRoutesToLogin() {
        val rejected =
            AppUiState(
                loading = false,
                serverUrl = session.serverUrl,
                authState = AuthState(AuthPhase.REJECTED),
            )

        assertFalse(rejected.showMain)
        assertTrue(rejected.showLogin)
    }

    @Test
    fun pendingAddressDoesNotOpenLoginUntilAValidatedAddressExists() {
        val pending =
            AppUiState(
                loading = false,
                pendingServerUrl = session.serverUrl,
                authState = AuthState(AuthPhase.LOGGED_OUT),
            )

        assertTrue(pending.showSetup)
        assertFalse(pending.showLogin)
        assertTrue(pending.copy(serverUrl = session.serverUrl).showLogin)
    }

    @Test
    fun editingKeepsSetupOpenEvenWhenAnActiveServerExists() {
        val editing =
            AppUiState(
                loading = false,
                serverUrl = session.serverUrl,
                editingServer = true,
                authState = AuthState(AuthPhase.LOGGED_OUT),
            )

        assertTrue(editing.showSetup)
        assertFalse(editing.showLogin)
        assertTrue(editing.copy(editingServer = false).showLogin)
    }
}
