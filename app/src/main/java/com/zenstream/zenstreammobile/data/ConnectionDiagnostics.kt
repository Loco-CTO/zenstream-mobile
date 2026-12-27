package com.zenstream.zenstreammobile.data

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class DiagnosticStage {
    SERVER_CHECK,
    SIGN_IN,
    ACCOUNT_BOOTSTRAP,
    DOWNLOAD_ACCESS,
    SESSION_STORAGE,
    SESSION_REFRESH,
}

internal enum class DiagnosticOutcome {
    STARTED,
    SUCCEEDED,
    FAILED,
}

internal data class ConnectionDiagnosticEvent(
    val stage: DiagnosticStage,
    val outcome: DiagnosticOutcome,
    val failure: AuthenticationFailure? = null,
    val statusCode: Int? = null,
    val apiVersion: Int? = null,
    val localNetworkPermissionMissing: Boolean = false,
)

internal class ConnectionDiagnosticHistory(private val elapsedMillis: () -> Long) {
    private data class Entry(val time: Long, val event: ConnectionDiagnosticEvent)

    private val entries = ArrayDeque<Entry>()
    private val _revision = MutableStateFlow(0L)
    val revision = _revision.asStateFlow()

    @Synchronized
    fun record(event: ConnectionDiagnosticEvent) {
        val now = elapsedMillis()
        removeExpired(now)
        if (entries.lastOrNull()?.event == event) entries.removeLast()
        if (entries.size == MAX_EVENTS) entries.removeFirst()
        entries.addLast(
            Entry(
                now,
                event.copy(
                    statusCode = event.statusCode?.takeIf { it in 100..599 },
                    apiVersion = event.apiVersion?.takeIf { it > 0 },
                ),
            )
        )
        _revision.value++
    }

    @Synchronized
    fun snapshot(): List<ConnectionDiagnosticEvent> {
        removeExpired(elapsedMillis())
        return entries.map { it.event }.asReversed()
    }

    private fun removeExpired(now: Long) {
        while (entries.firstOrNull()?.let { now - it.time >= RETENTION_MILLIS } == true) {
            entries.removeFirst()
        }
    }

    private companion object {
        const val MAX_EVENTS = 12
        const val RETENTION_MILLIS = 30 * 60 * 1000L
    }
}

internal val connectionDiagnostics = ConnectionDiagnosticHistory(SystemClock::elapsedRealtime)

internal fun authDiagnosticEvent(
    name: String,
    statusCode: Int?,
    detail: String?,
): ConnectionDiagnosticEvent? {
    val stage =
        when (name) {
            "login_started",
            "login_succeeded",
            "login_failed" ->
                when {
                    detail?.startsWith("BOOTSTRAP_") == true -> DiagnosticStage.ACCOUNT_BOOTSTRAP
                    detail?.startsWith("RESOURCE_TICKET_") == true ->
                        DiagnosticStage.DOWNLOAD_ACCESS
                    detail?.startsWith("SESSION_STORAGE_") == true ->
                        DiagnosticStage.SESSION_STORAGE
                    else -> DiagnosticStage.SIGN_IN
                }
            "session_load_started",
            "session_loaded",
            "session_load_unavailable" -> DiagnosticStage.SESSION_STORAGE
            "startup_account_refresh_started",
            "startup_account_refresh_completed",
            "startup_account_refresh_failed",
            "refresh_started",
            "refresh_succeeded",
            "refresh_failed_retryable",
            "refresh_rejected_session_cleared" -> DiagnosticStage.SESSION_REFRESH
            else -> return null
        }
    val outcome =
        when (name) {
            "login_started",
            "session_load_started",
            "startup_account_refresh_started",
            "refresh_started" -> DiagnosticOutcome.STARTED
            "login_succeeded",
            "session_loaded",
            "startup_account_refresh_completed",
            "refresh_succeeded" -> DiagnosticOutcome.SUCCEEDED
            else -> DiagnosticOutcome.FAILED
        }
    val failure =
        when {
            name == "login_failed" ->
                AuthenticationFailure.entries.firstOrNull {
                    detail?.endsWith("_${it.name}") == true
                }
            name == "session_load_unavailable" -> AuthenticationFailure.SESSION_INITIALIZATION
            name == "refresh_failed_retryable" && statusCode == 429 ->
                AuthenticationFailure.RATE_LIMITED
            name == "refresh_failed_retryable" && statusCode != null && statusCode in 500..599 ->
                AuthenticationFailure.SERVER_UNAVAILABLE
            else -> null
        }
    return ConnectionDiagnosticEvent(stage, outcome, failure, statusCode)
}
