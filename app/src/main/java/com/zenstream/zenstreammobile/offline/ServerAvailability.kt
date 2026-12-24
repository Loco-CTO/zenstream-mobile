package com.zenstream.zenstreammobile.offline

import com.zenstream.zenstreammobile.data.CatalogApi
import com.zenstream.zenstreammobile.data.CatalogException
import com.zenstream.zenstreammobile.model.AuthSession
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

enum class Availability {
    UNKNOWN,
    AVAILABLE,
    UNAVAILABLE,
    SIGN_IN,
    WRONG_SERVER,
    CERTIFICATE,
}

// Only these fixed probes may bypass the ordinary offline network gate. No redirects,
// cookies, download requests or queued operations. Background checks never send tokens.
internal object ServerAvailability {
    private val client =
        OkHttpClient.Builder()
            .callTimeout(4, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .build()

    suspend fun refresh(pending: AuthSession): AuthSession =
        CatalogApi(client).refreshAccessToken(pending)

    suspend fun check(
        server: String,
        token: String? = null,
        profile: OfflineProfile? = null,
    ): Availability =
        withContext(Dispatchers.IO) {
            try {
                val base = server.trimEnd('/')
                val request = Request.Builder().url(base + "/api/auth/me")
                if (token != null) request.header("Authorization", "Bearer " + token)
                client.newCall(request.build()).execute().use { response ->
                    if (response.code == 401 || response.code == 403)
                        return@withContext if (token == null) Availability.AVAILABLE
                        else Availability.SIGN_IN
                    if (!response.isSuccessful) return@withContext Availability.UNAVAILABLE
                    if (token == null) return@withContext Availability.AVAILABLE
                    val user = JSONObject(response.body.string()).optJSONObject("user")
                    if (profile == null || user?.optString("id") != profile.account)
                        return@withContext Availability.SIGN_IN
                }
                client
                    .newCall(request.url(base + "/api/offline/capabilities").build())
                    .execute()
                    .use { response ->
                        if (response.code == 401 || response.code == 403)
                            return@withContext Availability.SIGN_IN
                        if (!response.isSuccessful) return@withContext Availability.UNAVAILABLE
                        val body = JSONObject(response.body.string())
                        if (
                            body.optBoolean("enabled") &&
                                body.optString("serverInstanceId") == profile?.serverInstance
                        )
                            Availability.AVAILABLE
                        else Availability.WRONG_SERVER
                    }
            } catch (_: javax.net.ssl.SSLException) {
                Availability.CERTIFICATE
            } catch (_: IOException) {
                Availability.UNAVAILABLE
            } catch (_: org.json.JSONException) {
                Availability.UNAVAILABLE
            } catch (_: IllegalArgumentException) {
                Availability.UNAVAILABLE
            }
        }
}

private val reconnectMutex = Mutex()

internal suspend fun OfflineRuntime.reconnect(): Boolean = reconnectMutex.withLock {
    try {
        reconnectCurrentAccount()
    } catch (error: java.util.concurrent.CancellationException) {
        throw error
    } catch (error: Exception) {
        connection.noteAvailability(
            if (error is CatalogException && error.statusCode in listOf(401, 403))
                Availability.SIGN_IN
            else Availability.UNAVAILABLE
        )
        false
    }
}

private suspend fun OfflineRuntime.reconnectCurrentAccount(): Boolean {
    val state = connection.state.value
    if (state.mode != ConnectionMode.OFFLINE) return true
    val session = sessionStore.session.first()
    val profile =
        retainedForLibrary(
            database.offline().profiles().first(),
            state.profile,
            session?.serverUrl,
            session?.userId,
        )
    if (session == null || profile == null) {
        connection.noteAvailability(Availability.SIGN_IN)
        return false
    }
    var active = session
    var result = ServerAvailability.check(session.serverUrl, session.token, profile)
    if (result == Availability.SIGN_IN && !session.refreshToken.isNullOrBlank()) {
        // Persist and reuse the refresh attempt ID across process death or an interrupted response.
        val pending =
            sessionStore.beginRefreshAttempt(session, java.util.UUID.randomUUID().toString())
                ?: return false
        val refreshed = ServerAvailability.refresh(pending)
        if (!sessionStore.saveRefreshedSessionIfCurrent(pending, refreshed)) return false
        active = refreshed.copy(refreshAttemptId = null)
        result = ServerAvailability.check(active.serverUrl, active.token, profile)
    }
    if (sessionStore.session.first() != active || connection.state.value.profile != state.profile)
        return false
    connection.noteAvailability(result)
    if (result != Availability.AVAILABLE) return false
    connection.setMode(ConnectionMode.AUTOMATIC)
    return true
}
