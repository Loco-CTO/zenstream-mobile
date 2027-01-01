package com.zenstream.zenstreammobile.offline

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.zenstream.zenstreammobile.data.SessionStore
import com.zenstream.zenstreammobile.data.StoredSessionState
import com.zenstream.zenstreammobile.model.AuthSession
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket

enum class ConnectionMode {
    AUTOMATIC,
    OFFLINE,
}

enum class ServerReachability {
    UNKNOWN,
    REACHABLE,
    UNREACHABLE,
    CERTIFICATE_ERROR,
    PERMISSION_DENIED,
}

enum class OnlineAuthentication {
    UNKNOWN,
    AUTHENTICATED,
    NEEDS_SIGN_IN,
}

data class ConnectionState(
    val availability: Availability = Availability.UNKNOWN,
    val initialized: Boolean = false,
    val mode: ConnectionMode = ConnectionMode.AUTOMATIC,
    val reachability: ServerReachability = ServerReachability.UNKNOWN,
    val authentication: OnlineAuthentication = OnlineAuthentication.UNKNOWN,
    val profile: String? = null,
    val profileLease: ProfileConnectionLease? = null,
)

internal fun shouldRestoreOnlineForSignedOutSession(
    session: StoredSessionState,
    connection: ConnectionState,
): Boolean =
    session is StoredSessionState.Loaded &&
        session.session == null &&
        connection.initialized &&
        connection.mode == ConnectionMode.OFFLINE

internal fun reportedServerReachability(status: Int?, error: Throwable?): ServerReachability? =
    when {
        status != null -> ServerReachability.REACHABLE
        error is SSLException -> ServerReachability.CERTIFICATE_ERROR
        error is SecurityException -> ServerReachability.PERMISSION_DENIED
        error is ConnectException ||
            error is NoRouteToHostException ||
            error is UnknownHostException -> ServerReachability.UNREACHABLE
        else -> null
    }

/** Never pick another account just because it happens to have downloads. */
internal fun retainedForLibrary(
    rows: List<OfflineProfile>,
    selected: String?,
    server: String?,
    account: String?,
): OfflineProfile? = rows.singleOrNull { row ->
    !row.locked &&
        row.serverUrl == server &&
        (selected == null || row.id == selected) &&
        (account == null || row.account == account) &&
        (account != null || selected != null)
}

internal fun requiresOfflineChoice(consecutiveFailures: Int, dismissed: Boolean): Boolean =
    consecutiveFailures >= 2 && !dismissed

class OfflinePolicyException : IOException("Network access is disabled in Offline mode.")

/** Shared by HTTP, artwork, sockets, transfers, and reconciliation. */
object OfflineNetworkPolicy {
    @Volatile private var ready = CountDownLatch(0)
    @Volatile
    var allowed: Boolean = true
        private set

    private val clients = Collections.newSetFromMap(WeakHashMap<OkHttpClient, Boolean>())
    private val sockets = Collections.newSetFromMap(WeakHashMap<WebSocket, Boolean>())

    fun initialize() {
        ready = CountDownLatch(1)
        allowed = false
    }

    fun publish(online: Boolean) {
        allowed = online
        ready.countDown()
        if (!online) {
            synchronized(clients) { clients.toList() }.forEach { it.dispatcher.cancelAll() }
            synchronized(sockets) {
                sockets.toList().forEach { it.cancel() }
                sockets.clear()
            }
        }
    }

    fun requireNetwork() {
        if (!ready.await(10, TimeUnit.SECONDS) || !allowed) throw OfflinePolicyException()
    }

    fun client(base: OkHttpClient = OkHttpClient()): OkHttpClient =
        base.newBuilder().addInterceptor(PolicyInterceptor()).build().also {
            synchronized(clients) { clients.add(it) }
        }

    fun track(socket: WebSocket): WebSocket = socket.also {
        synchronized(sockets) { sockets.add(it) }
        if (!allowed) it.cancel()
    }

    private class PolicyInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            requireNetwork()
            val url = chain.request().url.toString()
            return try {
                chain.proceed(chain.request()).also { response ->
                    ConnectionCoordinator.current?.report(
                        url,
                        response.code,
                        null,
                        chain.request().header("Authorization")?.startsWith("Bearer ") == true,
                    )
                }
            } catch (error: IOException) {
                if (allowed && !chain.call().isCanceled())
                    ConnectionCoordinator.current?.report(url, null, error)
                throw error
            }
        }
    }
}

class ConnectionCoordinator(context: Context, sessionStore: SessionStore = SessionStore(context)) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val preferences =
        PreferenceDataStoreFactory.create(scope = scope) {
            context.applicationContext.preferencesDataStoreFile("offline_settings")
        }
    private val modeKey = stringPreferencesKey("connection_mode")
    private val profileKey = stringPreferencesKey("retained_profile")
    private val limitKey = longPreferencesKey("download_limit_bytes")
    private val meteredKey = booleanPreferencesKey("allow_metered_downloads")
    private val _allowMetered = MutableStateFlow(false)
    val allowMetered = _allowMetered.asStateFlow()
    private val autoMediaKey = booleanPreferencesKey("automatically_update_media")
    private val _autoUpdateMedia = MutableStateFlow(false)
    val autoUpdateMedia = _autoUpdateMedia.asStateFlow()
    private val _downloadLimitBytes = MutableStateFlow<Long?>(null)
    val downloadLimitBytes = _downloadLimitBytes.asStateFlow()
    private val _state = MutableStateFlow(ConnectionState())
    val state = _state.asStateFlow()
    @Volatile var serverUrl: String? = null
    private val profileHealthLock = Any()
    private var profileFailureGeneration = 0L

    internal fun profileCheckGeneration(): Long =
        synchronized(profileHealthLock) { profileFailureGeneration }

    internal fun invalidateProfileHealth() =
        synchronized(profileHealthLock) {
            profileFailureGeneration++
            _state.update { it.copy(profileLease = null) }
        }

    internal fun expireProfileLease(lease: ProfileConnectionLease) =
        synchronized(profileHealthLock) {
            val age = System.currentTimeMillis() - lease.verifiedAtMillis
            if (_state.value.profileLease == lease && age !in 0..PROFILE_CONNECTION_LEASE_MILLIS) {
                profileFailureGeneration++
                _state.update { it.copy(profileLease = null) }
            }
        }

    internal fun noteProfileVerified(session: AuthSession, generation: Long): Boolean =
        synchronized(profileHealthLock) {
            val state = _state.value
            if (
                generation != profileFailureGeneration ||
                    serverUrl != session.serverUrl ||
                    !state.initialized ||
                    state.mode != ConnectionMode.AUTOMATIC ||
                    state.reachability != ServerReachability.REACHABLE ||
                    state.authentication != OnlineAuthentication.AUTHENTICATED
            )
                return@synchronized false
            _state.update {
                it.copy(
                    profileLease =
                        ProfileConnectionLease(
                            profileConnectionKey(session),
                            System.currentTimeMillis(),
                        )
                )
            }
            true
        }

    init {
        current = this
        OfflineNetworkPolicy.initialize()
        scope.launch {
            sessionStore.sessionState.collect { session ->
                val state = state.first { it.initialized }
                // Recover both a logout and an installation left offline by an older version.
                if (shouldRestoreOnlineForSignedOutSession(session, state)) {
                    setMode(ConnectionMode.AUTOMATIC)
                }
            }
        }
        scope.launch {
            preferences.data
                .catch {
                    if (it is IOException) emit(emptyPreferences()) else throw it
                }
                .collect { prefs ->
                    _allowMetered.value = prefs[meteredKey] ?: false
                    _autoUpdateMedia.value = prefs[autoMediaKey] ?: false
                    _downloadLimitBytes.value = prefs[limitKey]
                    val mode =
                        if (prefs[modeKey] == "offline") ConnectionMode.OFFLINE
                        else ConnectionMode.AUTOMATIC
                    _state.update {
                        it.copy(
                            initialized = true,
                            mode = mode,
                            profile = prefs[profileKey],
                            profileLease =
                                if (mode == ConnectionMode.OFFLINE) null else it.profileLease,
                        )
                    }
                    OfflineNetworkPolicy.publish(mode == ConnectionMode.AUTOMATIC)
                }
        }
    }

    internal fun noteAvailability(value: Availability, background: Boolean = false) {
        _state.update {
            if (
                background &&
                    it.availability in setOf(Availability.SIGN_IN, Availability.WRONG_SERVER)
            )
                it
            else it.copy(availability = value)
        }
    }

    suspend fun setMode(mode: ConnectionMode) {
        if (mode == ConnectionMode.OFFLINE) {
            invalidateProfileHealth()
            OfflineNetworkPolicy.publish(false)
            _state.update { it.copy(mode = mode, availability = Availability.UNKNOWN) }
        }
        preferences.edit {
            it[modeKey] = if (mode == ConnectionMode.OFFLINE) "offline" else "automatic"
        }
    }

    internal suspend fun retainLibraryOrder(profile: String, ids: List<String>) {
        if (ids.isNotEmpty())
            preferences.edit {
                it[stringPreferencesKey("library_order_" + profile)] =
                    org.json.JSONArray(ids).toString()
            }
    }

    internal suspend fun libraryOrder(profile: String): Map<String, Int> {
        val saved =
            preferences.data.first()[stringPreferencesKey("library_order_" + profile)]
                ?: return emptyMap()
        return try {
            val array = org.json.JSONArray(saved)
            (0 until array.length()).associate { array.getString(it) to it }
        } catch (_: org.json.JSONException) {
            emptyMap()
        }
    }

    suspend fun selectProfile(id: String?) {
        preferences.edit { if (id == null) it.remove(profileKey) else it[profileKey] = id }
    }

    suspend fun setDownloadLimit(bytes: Long?) {
        require(bytes == null || bytes >= 0)
        preferences.edit { prefs ->
            if (bytes == null) prefs.remove(limitKey) else prefs[limitKey] = bytes
        }
    }

    suspend fun setAllowMetered(value: Boolean) {
        preferences.edit { it[meteredKey] = value }
    }

    suspend fun setAutoUpdateMedia(value: Boolean) {
        _autoUpdateMedia.value = value
        preferences.edit { it[autoMediaKey] = value }
    }

    suspend fun maintenanceCursor(profile: String): Int =
        preferences.data.first()[intPreferencesKey("maintenance_$profile")] ?: 0

    suspend fun saveMaintenanceCursor(profile: String, value: Int) {
        preferences.edit { it[intPreferencesKey("maintenance_$profile")] = value }
    }

    fun report(url: String, status: Int?, error: Throwable?, authorized: Boolean = false) {
        val expected = serverUrl?.toHttpUrlOrNull() ?: return
        val actual = url.toHttpUrlOrNull() ?: return
        if (
            expected.host != actual.host ||
                expected.port != actual.port ||
                expected.scheme != actual.scheme
        )
            return
        val reachability = reportedServerReachability(status, error)
        // Reachability and permission to change an account have different failure rules.
        val failed = profileRequestFailed(status, error)
        synchronized(profileHealthLock) {
            if (failed) profileFailureGeneration++
            _state.update {
                it.copy(
                    reachability = reachability ?: it.reachability,
                    profileLease = if (failed) null else it.profileLease,
                    authentication =
                        when (status) {
                            401 -> OnlineAuthentication.NEEDS_SIGN_IN
                            in 200..299 ->
                                if (authorized) OnlineAuthentication.AUTHENTICATED
                                else it.authentication
                            else -> it.authentication
                        },
                )
            }
        }
    }

    companion object {
        @Volatile
        var current: ConnectionCoordinator? = null
            private set

        suspend fun onlineStartupAllowed(): Boolean =
            current?.state?.first { it.initialized }?.mode != ConnectionMode.OFFLINE
    }
}
