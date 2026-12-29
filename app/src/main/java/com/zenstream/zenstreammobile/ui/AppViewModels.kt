package com.zenstream.zenstreammobile.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.zenstream.zenstreammobile.data.AppUpdate
import com.zenstream.zenstreammobile.data.AuthLifecycleLog
import com.zenstream.zenstreammobile.data.AuthPhase
import com.zenstream.zenstreammobile.data.AuthState
import com.zenstream.zenstreammobile.data.AuthenticationException
import com.zenstream.zenstreammobile.data.AuthenticationFailure
import com.zenstream.zenstreammobile.data.AuthenticationStep
import com.zenstream.zenstreammobile.data.CatalogException
import com.zenstream.zenstreammobile.data.CatalogRepository
import com.zenstream.zenstreammobile.data.FavoritesDataSource
import com.zenstream.zenstreammobile.data.GitHubUpdateChecker
import com.zenstream.zenstreammobile.data.HomeDataSource
import com.zenstream.zenstreammobile.data.LibraryDataSource
import com.zenstream.zenstreammobile.data.NativeAppDeepLink
import com.zenstream.zenstreammobile.data.PlaybackPreference
import com.zenstream.zenstreammobile.data.SearchDataSource
import com.zenstream.zenstreammobile.data.StoredSessionState
import com.zenstream.zenstreammobile.data.SyncplaySession
import com.zenstream.zenstreammobile.data.UpdateChannel
import com.zenstream.zenstreammobile.data.UpdateSource
import com.zenstream.zenstreammobile.data.authenticationException
import com.zenstream.zenstreammobile.data.deriveAuthState
import com.zenstream.zenstreammobile.data.isInitialAuthResolutionPending
import com.zenstream.zenstreammobile.data.parseNativeAppDeepLink
import com.zenstream.zenstreammobile.data.sameNativeAppServer
import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.model.BazarrSearchResult
import com.zenstream.zenstreammobile.model.BazarrStatus
import com.zenstream.zenstreammobile.model.CatalogFilterOptions
import com.zenstream.zenstreammobile.model.DetailData
import com.zenstream.zenstreammobile.model.FavoriteSort
import com.zenstream.zenstreammobile.model.HomeData
import com.zenstream.zenstreammobile.model.HomeLayoutPreferences
import com.zenstream.zenstreammobile.model.Library
import com.zenstream.zenstreammobile.model.LibraryFilters
import com.zenstream.zenstreammobile.model.LibrarySort
import com.zenstream.zenstreammobile.model.LibrarySortBy
import com.zenstream.zenstreammobile.model.MediaItem
import com.zenstream.zenstreammobile.model.MediaRow
import com.zenstream.zenstreammobile.model.MediaSource
import com.zenstream.zenstreammobile.model.NotificationItem
import com.zenstream.zenstreammobile.model.PlaybackTrackSelection
import com.zenstream.zenstreammobile.model.RowTitle
import com.zenstream.zenstreammobile.model.SearchFacets
import com.zenstream.zenstreammobile.model.SearchFilter
import com.zenstream.zenstreammobile.model.SortOrder
import com.zenstream.zenstreammobile.model.orderedHomeRows
import java.io.IOException
import java.security.GeneralSecurityException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import org.json.JSONException

enum class AppUpdateCheckStatus {
    NOT_CHECKED,
    CHECKING,
    UP_TO_DATE,
    UPDATE_AVAILABLE,
    FAILED,
}

data class AppUiState(
    val loading: Boolean = true,
    val pendingServerUrl: String? = null,
    val serverUrl: String? = null,
    val session: AuthSession? = null,
    val authState: AuthState = AuthState(AuthPhase.RESTORING),
    val locale: String = com.zenstream.zenstreammobile.data.ENGLISH_LOCALE,
    val availableUpdate: AppUpdate? = null,
    val pendingDeepLink: NativeAppDeepLink? = null,
    val serverSwitchRequest: NativeAppDeepLink? = null,
    val appUpdateCheckStatus: AppUpdateCheckStatus = AppUpdateCheckStatus.NOT_CHECKED,
    val editingServer: Boolean = false,
) {
    val showSetup
        get() = !loading && (editingServer || serverUrl.isNullOrBlank())

    val showLogin
        get() =
            !loading &&
                !showSetup &&
                authState.phase in setOf(AuthPhase.LOGGED_OUT, AuthPhase.REJECTED)

    val showMain
        get() =
            !loading &&
                !showSetup &&
                session != null &&
                authState.phase in
                    setOf(
                        AuthPhase.AUTHENTICATED,
                        AuthPhase.ACCESS_EXPIRED_REFRESHABLE,
                        AuthPhase.REFRESHING,
                        AuthPhase.TEMPORARILY_UNAVAILABLE,
                    )

    val showAuthRecovery
        get() =
            !loading &&
                !showSetup &&
                session == null &&
                authState.phase == AuthPhase.TEMPORARILY_UNAVAILABLE
}

internal suspend fun <T> captureSessionRefreshResult(refresh: suspend () -> T): Result<T> {
    val result = runCatching { refresh() }
    val error = result.exceptionOrNull() ?: return result
    if (error is CancellationException || !error.isExpectedSessionRefreshFailure()) throw error
    return result
}

private fun Throwable.isExpectedSessionRefreshFailure(): Boolean =
    this is CatalogException ||
        this is IOException ||
        this is JSONException ||
        this is SecurityException ||
        this is GeneralSecurityException ||
        this is IllegalStateException ||
        this is IllegalArgumentException

class AppViewModel(
    private val repository: CatalogRepository,
    private val updateSource: UpdateSource = GitHubUpdateChecker(),
) : ViewModel() {
    private var accountRefreshToken: String? = null
    private val _availableUpdate = MutableStateFlow<AppUpdate?>(null)
    private val _appUpdateCheckStatus = MutableStateFlow(AppUpdateCheckStatus.NOT_CHECKED)
    private var appUpdateCheckJob: Job? = null
    private var checkedUpdateChannel: UpdateChannel? = null
    private val _pendingDeepLink = MutableStateFlow<NativeAppDeepLink?>(null)
    private val _serverSwitchRequest = MutableStateFlow<NativeAppDeepLink?>(null)
    private val editingServer = MutableStateFlow(false)
    private val lastKnownSession = MutableStateFlow<AuthSession?>(null)
    private val initialAuthResolutionComplete = MutableStateFlow(false)

    val authState: StateFlow<AuthState> =
        combine(repository.sessionState, repository.authRefreshState, lastKnownSession) {
                stored,
                refresh,
                lastSession ->
                deriveAuthState(stored, refresh, lastSession, System.currentTimeMillis())
            }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(5_000),
                AuthState(AuthPhase.RESTORING),
            )

    val uiState: StateFlow<AppUiState> =
        combine(
                repository.pendingServerUrl,
                repository.serverUrl,
                repository.locale,
                _availableUpdate,
                authState,
            ) { pendingServer, server, locale, availableUpdate, auth ->
                AppUiState(
                    pendingServerUrl = pendingServer,
                    serverUrl = server,
                    session = auth.session,
                    authState = auth,
                    locale = locale,
                    availableUpdate = availableUpdate,
                )
            }
            .combine(initialAuthResolutionComplete) { state, resolved ->
                state.copy(loading = !resolved)
            }
            .combine(_pendingDeepLink) { state, pendingDeepLink ->
                state.copy(pendingDeepLink = pendingDeepLink)
            }
            .combine(_serverSwitchRequest) { state, serverSwitchRequest ->
                state.copy(serverSwitchRequest = serverSwitchRequest)
            }
            .combine(_appUpdateCheckStatus) { state, appUpdateCheckStatus ->
                state.copy(appUpdateCheckStatus = appUpdateCheckStatus)
            }
            .combine(editingServer) { state, editing -> state.copy(editingServer = editing) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppUiState())

    init {
        viewModelScope.launch {
            authState.collect { state ->
                if (!isInitialAuthResolutionPending(state.phase)) {
                    initialAuthResolutionComplete.value = true
                }
                AuthLifecycleLog.event(
                    "auth_state_changed",
                    state.session,
                    detail = state.phase.name.lowercase(),
                )
            }
        }
        viewModelScope.launch {
            repository.sessionState.collect { stored ->
                when (stored) {
                    StoredSessionState.Loading -> Unit
                    is StoredSessionState.TemporarilyUnavailable -> Unit
                    is StoredSessionState.Loaded -> {
                        val session = stored.session
                        lastKnownSession.value = session
                        if (session == null) {
                            accountRefreshToken = null
                            return@collect
                        }
                    }
                }
            }
        }
        viewModelScope.launch {
            repository.updateChannel.collect { channel ->
                if (checkedUpdateChannel != null && checkedUpdateChannel != channel) {
                    appUpdateCheckJob?.cancel()
                    checkedUpdateChannel = null
                    _availableUpdate.value = null
                    _appUpdateCheckStatus.value = AppUpdateCheckStatus.NOT_CHECKED
                }
            }
        }
        viewModelScope.launch {
            if (!com.zenstream.zenstreammobile.offline.ConnectionCoordinator.onlineStartupAllowed())
                return@launch
            if (!repository.checkForUpdatesOnStartup.first()) return@launch
            startUpdateCheck()
        }
    }

    fun checkForUpdatesManually() {
        startUpdateCheck()
    }

    private fun startUpdateCheck() {
        viewModelScope.launch {
            val channel = repository.updateChannel.first()
            if (appUpdateCheckJob?.isActive == true && checkedUpdateChannel == channel)
                return@launch
            appUpdateCheckJob?.cancel()
            if (checkedUpdateChannel != channel) _availableUpdate.value = null
            checkedUpdateChannel = channel
            _appUpdateCheckStatus.value = AppUpdateCheckStatus.CHECKING
            appUpdateCheckJob = launch {
                val update =
                    runCatching { updateSource.checkForUpdate(channel) }
                        .getOrElse { error ->
                            if (error is CancellationException || error !is Exception) throw error
                            _appUpdateCheckStatus.value = AppUpdateCheckStatus.FAILED
                            return@launch
                        }
                _availableUpdate.value = update
                _appUpdateCheckStatus.value =
                    if (update == null) AppUpdateCheckStatus.UP_TO_DATE
                    else AppUpdateCheckStatus.UPDATE_AVAILABLE
            }
        }
    }

    fun dismissAvailableUpdate() {
        _availableUpdate.value = null
    }

    suspend fun onServerNetworkAccessReady(serverUrl: String) {
        val session =
            lastKnownSession.value?.takeIf { sameNativeAppServer(it.serverUrl, serverUrl) }
                ?: return
        refreshSessionAccountOnce(session)
    }

    private suspend fun refreshSessionAccountOnce(session: AuthSession) {
        if (accountRefreshToken == session.token) return

        // Wait for the UI to confirm this server's local-network classification and permission
        // before sending any restored-session request to it.
        accountRefreshToken = session.token
        val restored =
            try {
                captureSessionRefreshResult { repository.refreshCurrentAccount() }
                    .getOrElse { error ->
                        AuthLifecycleLog.event(
                            "session_restoration_retryable_failure",
                            session,
                            errorType = error::class.java.simpleName,
                        )
                        return
                    }
            } catch (error: CancellationException) {
                if (accountRefreshToken == session.token) accountRefreshToken = null
                throw error
            }

        val current = lastKnownSession.value
        if (
            current == null ||
                current.userId != session.userId ||
                !sameNativeAppServer(current.serverUrl, session.serverUrl) ||
                (current.token != session.token && current.token != restored.token)
        ) {
            return
        }
        lastKnownSession.value = restored
        accountRefreshToken = restored.token
        runCatching { repository.syncInterfaceLocale(restored) }
        runCatching { repository.loadWatchHistoryPreference() }
    }

    fun retryAuthentication() {
        viewModelScope.launch {
            val session = authState.value.session
            if (session == null) {
                repository.retrySessionRestore()
                return@launch
            }
            try {
                val restored = repository.refreshCurrentAccount()
                lastKnownSession.value = restored
                accountRefreshToken = restored.token
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                // The repository publishes a retryable auth state and retains the session.
            }
        }
    }

    fun useSignInInstead() {
        viewModelScope.launch {
            repository.clearSession("user_requested_sign_in")
            lastKnownSession.value = null
            accountRefreshToken = null
        }
    }

    suspend fun configureServer(value: String) {
        repository.configureOrchestrator(value)?.let { previous ->
            viewModelScope.launch {
                try {
                    repository.revokePreviousServerSession(previous)
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    AuthLifecycleLog.event("previous_server_logout_failed")
                }
            }
        }
        val pending = _pendingDeepLink.value
        val configured = repository.serverUrl.first()
        if (
            pending != null &&
                (configured == null || !sameNativeAppServer(pending.serverUrl, configured))
        ) {
            _pendingDeepLink.value = null
        }
        editingServer.value = false
    }

    fun handleNativeAppLink(uri: String?) {
        val link = parseNativeAppDeepLink(uri) ?: return
        viewModelScope.launch {
            val configured = repository.serverUrl.first()
            if (configured.isNullOrBlank()) {
                _pendingDeepLink.value = link
                return@launch
            }
            if (sameNativeAppServer(configured, link.serverUrl)) {
                _serverSwitchRequest.value = null
                _pendingDeepLink.value = link
            } else {
                _pendingDeepLink.value = null
                _serverSwitchRequest.value = link
            }
        }
    }

    fun consumeNativeAppLink() {
        _pendingDeepLink.value = null
    }

    fun cancelNativeAppServerSwitch() {
        _serverSwitchRequest.value = null
    }

    fun confirmNativeAppServerSwitch() {
        val request = _serverSwitchRequest.value ?: return
        _serverSwitchRequest.value = null
        _pendingDeepLink.value = request
        editingServer.value = true
    }

    fun logout(keepDownloadsLocked: Boolean) = viewModelScope.launch {
        val active = repository.session.first()
        if (active != null) {
            try {
                repository.offline?.prepareForLogout(active, keepDownloadsLocked)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                AuthLifecycleLog.event("offline_logout_policy_failed")
                return@launch
            }
        }
        if (active != null) runCatching { repository.revokeSession(active) }
        SyncplaySession.clear()
        repository.clearSession()
    }

    fun passwordChanged() = viewModelScope.launch {
        repository.session.first()?.let { session ->
            repository.offline?.prepareForLogout(session, keepDownloadsLocked = true)
        }
        SyncplaySession.clear()
        repository.clearSession()
    }

    fun changeServer() {
        _pendingDeepLink.value = null
        _serverSwitchRequest.value = null
        editingServer.value = true
    }

    fun cancelServerEdit() {
        _pendingDeepLink.value = null
        editingServer.value = false
    }

    class Factory(private val repository: CatalogRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = AppViewModel(repository) as T
    }
}

data class NotificationsUiState(
    val loading: Boolean = true,
    val items: List<NotificationItem> = emptyList(),
    val unreadCount: Int = 0,
    val nextCursor: String? = null,
    val error: Boolean = false,
    val loadingMore: Boolean = false,
)

class NotificationsViewModel(
    private val repository: CatalogRepository,
    private val session: AuthSession,
) : ViewModel() {
    private val _uiState = MutableStateFlow(NotificationsUiState())
    val uiState = _uiState.asStateFlow()
    private var loadJob: Job? = null

    init {
        refresh()
    }

    fun refresh(markOnOpen: Boolean = false) {
        loadJob?.cancel()
        _uiState.value = _uiState.value.copy(loading = true, error = false)
        loadJob = viewModelScope.launch {
            runCatching { repository.notifications(session) }
                .onSuccess { page ->
                    val markedRead =
                        if (markOnOpen && page.unreadCount > 0) {
                            try {
                                repository.markAllNotificationsRead(session)
                                true
                            } catch (error: Exception) {
                                if (error is CancellationException) throw error
                                if ((error as? CatalogException)?.statusCode == 401) {
                                    repository.clearSessionIfCurrent(session)
                                }
                                false
                            }
                        } else {
                            false
                        }
                    _uiState.value =
                        NotificationsUiState(
                            loading = false,
                            items =
                                page.items.map {
                                    if (markedRead && it.readAt == null) it.copy(readAt = "local")
                                    else it
                                },
                            unreadCount = if (markedRead) 0 else page.unreadCount,
                            nextCursor = page.nextCursor,
                        )
                }
                .onFailure {
                    if ((it as? CatalogException)?.statusCode == 401) {
                        repository.clearSessionIfCurrent(session)
                    }
                    _uiState.value = _uiState.value.copy(loading = false, error = true)
                }
        }
    }

    fun loadMore() {
        val cursor = _uiState.value.nextCursor ?: return
        if (_uiState.value.loading || _uiState.value.loadingMore) return
        _uiState.value = _uiState.value.copy(loadingMore = true)
        loadJob = viewModelScope.launch {
            runCatching { repository.notifications(session, cursor = cursor) }
                .onSuccess { page ->
                    _uiState.update { state ->
                        state.copy(
                            loadingMore = false,
                            items = (state.items + page.items).distinctBy { it.id },
                            unreadCount = page.unreadCount,
                            nextCursor = page.nextCursor,
                        )
                    }
                }
                .onFailure {
                    if ((it as? CatalogException)?.statusCode == 401) {
                        repository.clearSessionIfCurrent(session)
                    }
                    _uiState.update { state -> state.copy(loadingMore = false, error = true) }
                }
        }
    }

    fun setRead(item: NotificationItem, read: Boolean) {
        val current = _uiState.value
        if ((item.readAt != null) == read) return
        val marker = if (read) "local" else null
        _uiState.value =
            current.copy(
                items =
                    current.items.map { if (it.id == item.id) it.copy(readAt = marker) else it },
                unreadCount = (current.unreadCount + if (read) -1 else 1).coerceAtLeast(0),
            )
        viewModelScope.launch {
            runCatching { repository.setNotificationRead(session, item.id, read) }
                .onFailure {
                    _uiState.value = current
                    if ((it as? CatalogException)?.statusCode == 401) {
                        repository.clearSessionIfCurrent(session)
                    }
                }
        }
    }

    fun markAllRead() {
        val current = _uiState.value
        if (current.unreadCount == 0) return
        _uiState.value =
            current.copy(
                items =
                    current.items.map { if (it.readAt == null) it.copy(readAt = "local") else it },
                unreadCount = 0,
            )
        viewModelScope.launch {
            runCatching { repository.markAllNotificationsRead(session) }
                .onFailure {
                    _uiState.value = current
                    if ((it as? CatalogException)?.statusCode == 401) {
                        repository.clearSessionIfCurrent(session)
                    }
                }
        }
    }

    fun remove(item: NotificationItem) {
        val current = _uiState.value
        if (current.items.none { it.id == item.id }) return
        _uiState.value =
            current.copy(
                items = current.items.filterNot { it.id == item.id },
                unreadCount =
                    (current.unreadCount - if (item.readAt == null) 1 else 0).coerceAtLeast(0),
            )
        viewModelScope.launch {
            runCatching { repository.deleteNotification(session, item.id) }
                .onFailure {
                    _uiState.value = current
                    if ((it as? CatalogException)?.statusCode == 401) {
                        repository.clearSessionIfCurrent(session)
                    }
                }
        }
    }

    class Factory(
        private val repository: CatalogRepository,
        private val session: AuthSession,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            NotificationsViewModel(repository, session) as T
    }
}

data class LoginUiState(
    val username: String = "",
    val busy: Boolean = false,
    val error: AuthenticationFailure? = null,
)

class LoginViewModel
internal constructor(
    private val authenticate: suspend (username: String, password: String) -> Unit
) : ViewModel() {
    private val _uiState = MutableStateFlow(LoginUiState())
    val uiState = _uiState.asStateFlow()

    fun updateUsername(value: String) {
        _uiState.value = _uiState.value.copy(username = value, error = null)
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    fun login(password: String) {
        val state = _uiState.value
        val username = state.username.trim()
        if (username.isBlank() || password.isBlank() || state.busy) return
        _uiState.value = state.copy(busy = true, error = null)
        viewModelScope.launch {
            try {
                authenticate(username, password)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val failure =
                    error as? AuthenticationException
                        ?: authenticationException(AuthenticationStep.LOGIN, error)
                AuthLifecycleLog.event(
                    "login_failed",
                    statusCode = failure.statusCode,
                    detail = "${failure.step.name}_${failure.failure.name}",
                )
                _uiState.update { it.copy(error = failure.failure) }
            } finally {
                _uiState.update { it.copy(busy = false) }
            }
        }
    }

    class Factory(private val repository: CatalogRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            LoginViewModel { username, password ->
                AuthLifecycleLog.event("login_started")
                repository.authenticate(username, password)
                AuthLifecycleLog.event("login_succeeded")
            }
                as T
    }
}

data class HomeUiState(
    val loading: Boolean = true,
    val data: HomeData? = null,
    val error: Boolean = false,
    val pendingSections: Int = 0,
    val successfulSections: Int = 0,
    val layoutPreferences: HomeLayoutPreferences = HomeLayoutPreferences(),
)

class HomeViewModel(
    private val repository: HomeDataSource,
    private val session: AuthSession,
    private val homeLayoutPreferences: Flow<HomeLayoutPreferences> =
        flowOf(HomeLayoutPreferences()),
) : ViewModel() {
    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState = _uiState.asStateFlow()
    private var loadingJob: Job? = null

    private companion object {
        const val INITIAL_SECTION_COUNT = 6
    }

    init {
        load()
        viewModelScope.launch {
            homeLayoutPreferences.collectLatest { preferences ->
                _uiState.update { it.copy(layoutPreferences = preferences) }
            }
        }
        viewModelScope.launch {
            repository.catalogRefreshRevision.drop(1).collectLatest {
                load(force = true)
            }
        }
    }

    fun load(force: Boolean = false) {
        if (loadingJob?.isActive == true) {
            if (!force) return
            loadingJob?.cancel()
        }
        val state = _uiState.value
        if (!force && !state.loading && !state.error && state.data != null) return
        _uiState.value =
            if (force) {
                HomeUiState(
                    loading = true,
                    data = HomeData(),
                    pendingSections = INITIAL_SECTION_COUNT,
                    layoutPreferences = _uiState.value.layoutPreferences,
                )
            } else {
                HomeUiState(
                    loading = true,
                    pendingSections = INITIAL_SECTION_COUNT,
                    layoutPreferences = _uiState.value.layoutPreferences,
                )
            }
        loadingJob = viewModelScope.launch {
            supervisorScope {
                launch {
                    loadSection(
                        request = { repository.homeFeatured(session) },
                        apply = { data, items -> data.copy(featured = items) },
                    )
                }
                launch {
                    loadSection(
                        request = { repository.homeContinueWatching(session) },
                        apply = { data, items ->
                            data.withRow(RowTitle.ContinueWatching, items, wide = true)
                        },
                    )
                }
                launch {
                    loadSection(
                        request = { repository.homeNextUp(session) },
                        apply = { data, items ->
                            data.withRow(RowTitle.NextUp, items, wide = true)
                        },
                    )
                }
                launch {
                    loadSection(
                        request = { repository.homeRecommendations(session) },
                        apply = { data, items ->
                            data.withRow(RowTitle.Recommendations, items, wide = false)
                        },
                    )
                }
                launch {
                    loadSection(
                        request = { repository.homeDerived(session) },
                        apply = { data, derived -> data.withDerivedRows(derived.rows()) },
                    )
                }
                launch { loadLibraries() }
            }
        }
    }

    fun refresh() = load(force = true)

    private suspend fun CoroutineScope.loadLibraries() {
        try {
            val libraries = repository.homeLibraries(session)
            if (libraries.isNotEmpty()) addPendingSections(libraries.size)
            completeSection(success = true)
            if (libraries.isEmpty()) return
            libraries.chunked(3).forEach { batch ->
                batch
                    .map { library ->
                        launch {
                            loadSection(
                                request = {
                                    repository.homeLibraryData(session, library)
                                },
                                apply = { data, libraryData ->
                                    data.withLibraryData(libraries, libraryData)
                                },
                            )
                        }
                    }
                    .joinAll()
            }
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            handleFailure(error)
            completeSection(success = false)
        }
    }

    private suspend fun <T> loadSection(
        request: suspend () -> T,
        apply: (HomeData, T) -> HomeData,
    ) {
        try {
            val result = request()
            _uiState.update { state -> state.copy(data = apply(state.data ?: HomeData(), result)) }
            completeSection(success = true)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            handleFailure(error)
            completeSection(success = false)
        }
    }

    private suspend fun handleFailure(error: Throwable) {
        if ((error as? CatalogException)?.statusCode == 401) {
            repository.clearSessionIfCurrent(session)
        }
    }

    private fun addPendingSections(count: Int) {
        _uiState.update { it.copy(pendingSections = it.pendingSections + count) }
    }

    private fun completeSection(success: Boolean) {
        _uiState.update { state ->
            val pending = (state.pendingSections - 1).coerceAtLeast(0)
            val successful = state.successfulSections + if (success) 1 else 0
            state.copy(
                loading = pending > 0,
                error = pending == 0 && successful == 0,
                pendingSections = pending,
                successfulSections = successful,
            )
        }
    }

    class Factory(private val repository: CatalogRepository, private val session: AuthSession) :
        ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            HomeViewModel(repository, session, repository.homeLayoutPreferences(session)) as T
    }
}

private fun HomeData.withRow(title: RowTitle, items: List<MediaItem>, wide: Boolean): HomeData {
    val globalRows =
        rows.filter { it.libraryName == null && it.title != title } +
            listOfNotNull(
                items.takeIf { it.isNotEmpty() }?.let { MediaRow(title, items = it, wide = wide) }
            )
    return copy(rows = orderedHomeRows(globalRows + rows.filter { it.libraryName != null }))
}

private fun HomeData.withDerivedRows(derivedRows: List<MediaRow>): HomeData {
    val derivedTitles = setOf(RowTitle.MyList, RowTitle.FavoriteMusic, RowTitle.Genre)
    val globalRows =
        rows.filter { it.libraryName == null && it.title !in derivedTitles } + derivedRows
    return copy(rows = orderedHomeRows(globalRows + rows.filter { it.libraryName != null }))
}

private fun HomeData.withLibraryData(
    libraries: List<Library>,
    libraryData: com.zenstream.zenstreammobile.model.LibraryData,
): HomeData {
    val byLibrary = rows.filter { it.libraryName != null }.groupBy { it.libraryName }.toMutableMap()
    byLibrary[libraryData.library.name] = libraryData.rows
    return copy(
        rows =
            orderedHomeRows(
                rows.filter { it.libraryName == null } +
                    libraries.flatMap { byLibrary[it.name].orEmpty() }
            )
    )
}

data class LibraryUiState(
    val loading: Boolean = true,
    val libraries: List<Library> = emptyList(),
    val selected: Library? = null,
    val sort: LibrarySort = LibrarySort(),
    val filters: LibraryFilters = LibraryFilters(),
    val filterOptions: CatalogFilterOptions = CatalogFilterOptions(),
    val items: List<MediaItem> = emptyList(),
    val totalRecordCount: Int = 0,
    val loadingMore: Boolean = false,
    val error: Boolean = false,
    val loadMoreError: Boolean = false,
) {
    // The ViewModel stores only normalized filters applicable to the selected library.
    val activeFilterCount: Int
        get() =
            filters.genres.size +
                filters.officialRatings.size +
                (if (filters.yearFrom != null || filters.yearTo != null) 1 else 0) +
                (if (filters.watchState != null) 1 else 0) +
                (if (filters.favoritesOnly) 1 else 0) +
                filters.artists.size +
                filters.albumArtists.size +
                filters.albumTypes.size
}

class LibraryViewModel(
    private val repository: LibraryDataSource,
    private val session: AuthSession,
) : ViewModel() {
    private val _uiState = MutableStateFlow(LibraryUiState())
    val uiState = _uiState.asStateFlow()
    private var requestGeneration = 0L
    private var requestJob: Job? = null

    init {
        loadLibraries()
        viewModelScope.launch {
            repository.catalogRefreshRevision.drop(1).collectLatest {
                refresh()
            }
        }
    }

    fun loadLibraries(preferredLibraryId: String? = null) {
        requestJob?.cancel()
        val generation = ++requestGeneration
        _uiState.value =
            _uiState.value.copy(
                loading = true,
                loadingMore = false,
                error = false,
                loadMoreError = false,
            )
        requestJob = viewModelScope.launch {
            val result = runCatching { repository.libraries(session) }
            if (generation != requestGeneration) return@launch
            result
                .onSuccess { libraries ->
                    val currentState = _uiState.value
                    val currentId = currentState.selected?.id
                    val selected =
                        libraries.firstOrNull { it.id == preferredLibraryId }
                            ?: libraries.firstOrNull { it.id == currentId }
                            ?: libraries.firstOrNull()
                    _uiState.value =
                        _uiState.value.copy(
                            loading = selected != null,
                            libraries = libraries,
                            selected = selected,
                            filters =
                                if (selected?.id == currentId) currentState.filters
                                else LibraryFilters(),
                            filterOptions =
                                if (selected?.id == currentId) currentState.filterOptions
                                else CatalogFilterOptions(),
                            items = emptyList(),
                            totalRecordCount = 0,
                        )
                    selected?.let { library ->
                        viewModelScope.launch {
                            val storedSort =
                                normalizeLibrarySort(
                                    library,
                                    repository.cachedLibrarySort(session.userId, library.id)
                                        ?: LibrarySort(),
                                )
                            if (generation != requestGeneration) return@launch
                            _uiState.update { it.copy(sort = storedSort) }
                            loadFirstPage(library, generation, storedSort)
                        }
                    }
                }
                .onFailure {
                    if ((it as? CatalogException)?.statusCode == 401) {
                        repository.clearSessionIfCurrent(session)
                    }
                    _uiState.value = _uiState.value.copy(loading = false, error = true)
                }
        }
    }

    fun refresh() = loadLibraries(_uiState.value.selected?.id)

    fun select(library: Library) {
        if (_uiState.value.selected?.id == library.id && !_uiState.value.loading) return
        requestJob?.cancel()
        val generation = ++requestGeneration
        _uiState.value =
            _uiState.value.copy(
                selected = library,
                loading = true,
                loadingMore = false,
                error = false,
                loadMoreError = false,
                items = emptyList(),
                totalRecordCount = 0,
                sort = LibrarySort(),
                filters = LibraryFilters(),
                filterOptions = CatalogFilterOptions(),
            )
        requestJob = viewModelScope.launch {
            val storedSort =
                normalizeLibrarySort(
                    library,
                    repository.cachedLibrarySort(session.userId, library.id) ?: LibrarySort(),
                )
            if (generation != requestGeneration) return@launch
            _uiState.update { it.copy(sort = storedSort) }
            loadFirstPage(library, generation, storedSort)
        }
    }

    fun setSort(sort: LibrarySort) {
        val library = _uiState.value.selected ?: return
        val normalizedSort = normalizeLibrarySort(library, sort)
        if (_uiState.value.sort == normalizedSort) return
        requestJob?.cancel()
        val generation = ++requestGeneration
        _uiState.value =
            _uiState.value.copy(
                sort = normalizedSort,
                loading = true,
                loadingMore = false,
                error = false,
                loadMoreError = false,
                items = emptyList(),
                totalRecordCount = 0,
            )
        requestJob = viewModelScope.launch {
            repository.saveLibrarySort(session.userId, library.id, normalizedSort)
            if (generation != requestGeneration) return@launch
            loadFirstPage(library, generation, normalizedSort)
        }
    }

    suspend fun previewFilterCount(filters: LibraryFilters): Int? {
        val state = _uiState.value
        val library = state.selected ?: return null
        return runCatching { repository.libraryResultCount(session, library, state.sort, filters) }
            .getOrElse { error ->
                if (error is CancellationException || error !is Exception) throw error
                null
            }
    }

    fun setFilters(filters: LibraryFilters) {
        val library = _uiState.value.selected ?: return
        val from = filters.yearFrom
        val to = filters.yearTo
        val reversed = from != null && to != null && from > to
        val normalizedFilters =
            LibraryFilters(
                genres = filters.genres.distinct().sortedBy(String::lowercase),
                officialRatings =
                    if (library.collectionType == "music") emptyList()
                    else filters.officialRatings.distinct().sortedBy(String::lowercase),
                yearFrom = if (reversed) to else from,
                yearTo = if (reversed) from else to,
                watchState =
                    filters.watchState?.lowercase()?.takeIf {
                        library.collectionType != "music" && it in setOf("watched", "unwatched")
                    },
                favoritesOnly = filters.favoritesOnly,
                artists =
                    if (library.collectionType == "music") {
                        filters.artists.distinct().sortedBy(String::lowercase)
                    } else {
                        emptyList()
                    },
                albumArtists =
                    if (library.collectionType == "music") {
                        filters.albumArtists.distinct().sortedBy(String::lowercase)
                    } else {
                        emptyList()
                    },
                albumTypes =
                    if (library.collectionType == "music") {
                        filters.albumTypes.distinct().sortedBy(String::lowercase)
                    } else {
                        emptyList()
                    },
            )
        if (_uiState.value.filters == normalizedFilters) return
        requestJob?.cancel()
        val generation = ++requestGeneration
        _uiState.value =
            _uiState.value.copy(
                filters = normalizedFilters,
                loading = true,
                loadingMore = false,
                error = false,
                loadMoreError = false,
                items = emptyList(),
                totalRecordCount = 0,
            )
        requestJob = viewModelScope.launch {
            loadFirstPage(library, generation, _uiState.value.sort, normalizedFilters)
        }
    }

    fun loadMore() {
        val state = _uiState.value
        val library = state.selected ?: return
        if (state.loading || state.loadingMore || state.items.size >= state.totalRecordCount) return
        val generation = requestGeneration
        val startIndex = state.items.size
        _uiState.value = state.copy(loadingMore = true, loadMoreError = false)
        requestJob?.cancel()
        requestJob = viewModelScope.launch {
            runCatching {
                    repository.libraryPage(
                        session,
                        library,
                        startIndex = startIndex,
                        limit = LIBRARY_PAGE_SIZE,
                        sort = _uiState.value.sort,
                        filters = state.filters,
                    )
                }
                .onSuccess { page ->
                    if (generation != requestGeneration) return@onSuccess
                    _uiState.update { current ->
                        current.copy(
                            items = uniqueItems(current.items + page.items),
                            totalRecordCount = page.totalRecordCount,
                            loadingMore = false,
                            loadMoreError = false,
                        )
                    }
                }
                .onFailure {
                    if (generation != requestGeneration) return@onFailure
                    if ((it as? CatalogException)?.statusCode == 401) {
                        repository.clearSessionIfCurrent(session)
                    }
                    _uiState.update { current ->
                        current.copy(loadingMore = false, loadMoreError = true)
                    }
                }
        }
    }

    private suspend fun loadFirstPage(
        library: Library,
        generation: Long,
        sort: LibrarySort = _uiState.value.sort,
        filters: LibraryFilters = _uiState.value.filters,
    ) {
        runCatching {
                repository.libraryPage(
                    session,
                    library,
                    startIndex = 0,
                    limit = LIBRARY_PAGE_SIZE,
                    sort = sort,
                    filters = filters,
                )
            }
            .onSuccess { page ->
                if (generation != requestGeneration) return@onSuccess
                _uiState.update {
                    it.copy(
                        loading = false,
                        items = uniqueItems(page.items),
                        totalRecordCount = page.totalRecordCount,
                        filterOptions = page.filterOptions ?: it.filterOptions,
                        error = false,
                        loadMoreError = false,
                    )
                }
            }
            .onFailure {
                if (generation != requestGeneration) return@onFailure
                if ((it as? CatalogException)?.statusCode == 401) {
                    repository.clearSessionIfCurrent(session)
                }
                _uiState.update { current -> current.copy(loading = false, error = true) }
            }
    }

    private fun uniqueItems(items: List<MediaItem>): List<MediaItem> {
        val seen = HashSet<String>()
        return items.filter { seen.add(it.id) }
    }

    class Factory(private val repository: LibraryDataSource, private val session: AuthSession) :
        ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            LibraryViewModel(repository, session) as T
    }
}

private fun normalizeLibrarySort(library: Library, sort: LibrarySort): LibrarySort =
    when {
        library.collectionType == "music" &&
            sort.sortBy !in setOf(LibrarySortBy.Title, LibrarySortBy.Year, LibrarySortBy.Added) ->
            LibrarySort(LibrarySortBy.Title, SortOrder.Ascending)
        !library.supportsLastAdded && sort.sortBy == LibrarySortBy.LastAdded ->
            sort.copy(sortBy = LibrarySortBy.Added)
        else -> sort
    }

data class SearchUiState(
    val query: String = "",
    val resultQuery: String = "",
    val selectedFilter: SearchFilter = SearchFilter.All,
    val facets: SearchFacets = SearchFacets(),
    val loading: Boolean = false,
    val results: List<MediaItem> = emptyList(),
    val totalRecordCount: Int = 0,
    val nextPage: Int = 1,
    val loadingMore: Boolean = false,
    val error: Boolean = false,
    val loadMoreError: Boolean = false,
)

class SearchViewModel(
    private val repository: SearchDataSource,
    private val session: AuthSession,
) : ViewModel() {
    private val _uiState = MutableStateFlow(SearchUiState())
    val uiState = _uiState.asStateFlow()
    private var searchJob: Job? = null
    private var requestGeneration = 0L

    init {
        viewModelScope.launch {
            repository.catalogRefreshRevision.drop(1).collectLatest {
                refresh()
            }
        }
    }

    fun updateQuery(value: String) {
        val generation = ++requestGeneration
        val normalized = value.trim()
        searchJob?.cancel()
        _uiState.value =
            _uiState.value.copy(
                query = value,
                loading = normalized.isNotEmpty(),
                error = false,
                loadingMore = false,
                loadMoreError = false,
                nextPage = 1,
            )
        if (normalized.isEmpty()) {
            _uiState.value =
                _uiState.value.copy(
                    loading = false,
                    resultQuery = "",
                    results = emptyList(),
                    totalRecordCount = 0,
                    facets = SearchFacets(),
                    nextPage = 1,
                )
            return
        }
        searchJob = viewModelScope.launch {
            search(generation, value, page = 1, filter = _uiState.value.selectedFilter)
        }
    }

    fun selectFilter(filter: SearchFilter) {
        val current = _uiState.value
        if (current.selectedFilter == filter) return

        val generation = ++requestGeneration
        val query = current.query
        searchJob?.cancel()
        _uiState.value =
            current.copy(
                selectedFilter = filter,
                loading = query.trim().isNotEmpty(),
                resultQuery = "",
                results = emptyList(),
                totalRecordCount = 0,
                facets = SearchFacets(),
                nextPage = 1,
                error = false,
                loadingMore = false,
                loadMoreError = false,
            )
        if (query.trim().isEmpty()) return
        searchJob = viewModelScope.launch { search(generation, query, page = 1, filter = filter) }
    }

    fun retry() {
        val query = _uiState.value.query
        if (query.trim().isEmpty()) return
        searchJob?.cancel()
        val generation = ++requestGeneration
        val filter = _uiState.value.selectedFilter
        _uiState.value =
            _uiState.value.copy(
                loading = true,
                error = false,
                loadingMore = false,
                loadMoreError = false,
                nextPage = 1,
            )
        searchJob = viewModelScope.launch { search(generation, query, page = 1, filter = filter) }
    }

    fun loadMore() {
        val state = _uiState.value
        val query = state.resultQuery.ifBlank { state.query }.trim()
        if (
            query.isEmpty() ||
                state.loading ||
                state.loadingMore ||
                state.results.size >= state.totalRecordCount
        )
            return
        val generation = requestGeneration
        val page = state.nextPage
        val filter = state.selectedFilter
        _uiState.value = state.copy(loadingMore = true, loadMoreError = false)
        searchJob = viewModelScope.launch {
            runCatching { repository.search(session, query, page, filter) }
                .onSuccess { result ->
                    if (generation != requestGeneration) return@onSuccess
                    _uiState.update { current ->
                        current.copy(
                            results = uniqueSearchItems(current.results + result.items),
                            totalRecordCount = result.totalRecordCount,
                            facets = result.facets,
                            nextPage = page + 1,
                            loadingMore = false,
                            loadMoreError = false,
                        )
                    }
                }
                .onFailure {
                    if (generation != requestGeneration) return@onFailure
                    if ((it as? CatalogException)?.statusCode == 401) {
                        repository.clearSessionIfCurrent(session)
                    }
                    _uiState.update { current ->
                        current.copy(loadingMore = false, loadMoreError = true)
                    }
                }
        }
    }

    private suspend fun search(
        generation: Long,
        query: String,
        page: Int,
        filter: SearchFilter,
    ) {
        if (generation != requestGeneration) return
        _uiState.value = _uiState.value.copy(loading = page == 1)
        runCatching { repository.search(session, query, page, filter) }
            .onSuccess { result ->
                if (generation != requestGeneration) return@onSuccess
                _uiState.value =
                    _uiState.value.copy(
                        loading = false,
                        resultQuery = query.trim(),
                        selectedFilter = filter,
                        facets = result.facets,
                        results = uniqueSearchItems(result.items),
                        totalRecordCount = result.totalRecordCount,
                        nextPage = page + 1,
                        error = false,
                        loadMoreError = false,
                    )
            }
            .onFailure {
                if (generation != requestGeneration) return@onFailure
                if ((it as? CatalogException)?.statusCode == 401) {
                    repository.clearSessionIfCurrent(session)
                }
                _uiState.value = _uiState.value.copy(loading = false, error = true)
            }
    }

    fun refresh() {
        retry()
    }

    class Factory(private val repository: SearchDataSource, private val session: AuthSession) :
        ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            SearchViewModel(repository, session) as T
    }
}

data class FavoritesUiState(
    val loading: Boolean = true,
    val sort: FavoriteSort = FavoriteSort(),
    val items: List<MediaItem> = emptyList(),
    val totalRecordCount: Int = 0,
    val loadingMore: Boolean = false,
    val error: Boolean = false,
    val loadMoreError: Boolean = false,
)

class FavoritesViewModel(
    private val repository: FavoritesDataSource,
    private val session: AuthSession,
) : ViewModel() {
    private val _uiState = MutableStateFlow(FavoritesUiState())
    val uiState = _uiState.asStateFlow()
    private var requestGeneration = 0L
    private var requestJob: Job? = null

    init {
        viewModelScope.launch {
            val stored = runCatching { repository.cachedFavoriteSort(session.userId) }.getOrNull()
            _uiState.update { it.copy(sort = stored ?: FavoriteSort()) }
            load()
        }
        viewModelScope.launch {
            repository.catalogRefreshRevision.drop(1).collectLatest { refresh() }
        }
    }

    fun refresh() = load()

    fun setSort(sort: FavoriteSort) {
        if (_uiState.value.sort == sort) return
        _uiState.update { it.copy(sort = sort) }
        val generation = beginLoad()
        requestJob = viewModelScope.launch {
            runCatching { repository.saveFavoriteSort(session.userId, sort) }
            if (generation == requestGeneration) loadPages(generation, sort)
        }
    }

    private fun load() {
        val generation = beginLoad()
        val sort = _uiState.value.sort
        requestJob = viewModelScope.launch { loadPages(generation, sort) }
    }

    private fun beginLoad(): Long {
        requestJob?.cancel()
        val generation = ++requestGeneration
        _uiState.update {
            it.copy(
                loading = true,
                items = emptyList(),
                totalRecordCount = 0,
                error = false,
                loadMoreError = false,
                loadingMore = false,
            )
        }
        return generation
    }

    private suspend fun loadPages(generation: Long, sort: FavoriteSort) {
        var startIndex = 0
        var allItems = emptyList<MediaItem>()
        var total = 0
        try {
            while (generation == requestGeneration) {
                if (startIndex > 0) _uiState.update { it.copy(loadingMore = true) }
                val page = repository.favoritesPage(session, startIndex, FAVORITES_PAGE_SIZE, sort)
                total = page.totalRecordCount
                val merged = uniqueItems(allItems + page.items)
                val madeProgress = merged.size > allItems.size
                allItems = merged
                _uiState.update {
                    it.copy(
                        loading = false,
                        loadingMore = startIndex + page.items.size < total,
                        items = allItems,
                        totalRecordCount = total,
                        error = false,
                        loadMoreError = false,
                    )
                }
                if (allItems.size >= total || page.items.isEmpty() || !madeProgress) break
                startIndex += page.items.size
            }
            if (generation == requestGeneration) {
                _uiState.update { it.copy(loading = false, loadingMore = false) }
            }
        } catch (error: Throwable) {
            if (error is CancellationException || generation != requestGeneration) throw error
            if ((error as? CatalogException)?.statusCode == 401) {
                repository.clearSessionIfCurrent(session)
            }
            _uiState.update {
                it.copy(
                    loading = false,
                    loadingMore = false,
                    error = it.items.isEmpty(),
                    loadMoreError = it.items.isNotEmpty(),
                )
            }
        }
    }

    private fun uniqueItems(items: List<MediaItem>): List<MediaItem> {
        val seen = HashSet<String>()
        return items.filter { seen.add(it.id) }
    }

    class Factory(private val repository: FavoritesDataSource, private val session: AuthSession) :
        ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            FavoritesViewModel(repository, session) as T
    }
}

private const val FAVORITES_PAGE_SIZE = 100

private fun uniqueSearchItems(items: List<MediaItem>): List<MediaItem> {
    val seen = HashSet<String>()
    return items.filter { seen.add(it.id) }
}

private const val LIBRARY_PAGE_SIZE = 40

data class DetailUiState(
    val loading: Boolean = true,
    val data: DetailData? = null,
    val error: Boolean = false,
    val notFound: Boolean = false,
    val seasonLoading: Boolean = false,
    val actionBusy: Boolean = false,
    val actionError: Boolean = false,
    val trackError: Boolean = false,
    val trackSource: MediaSource? = null,
    val trackSelection: PlaybackTrackSelection? = null,
    val bazarrStatus: BazarrStatus? = null,
    val bazarrSearch: BazarrSearchResult? = null,
    val bazarrBusy: Boolean = false,
    val bazarrError: Boolean = false,
)

internal fun defaultTrackSelection(
    source: MediaSource,
    preference: PlaybackPreference? = null,
): PlaybackTrackSelection {
    val audio = source.mediaStreams.filter { it.type.equals("audio", true) }
    val subtitles = source.mediaStreams.filter { it.type.equals("subtitle", true) }
    return PlaybackTrackSelection(
        audioStreamId = preferredTrackIndex(audio, preference?.audioLanguage),
        subtitleStreamIndex = preferredSubtitleIndex(subtitles, preference?.subtitleLanguage),
        hasSubtitleSelection = subtitles.isNotEmpty(),
    )
}

internal fun loadedDetailState(data: DetailData, preference: PlaybackPreference?): DetailUiState {
    val source =
        data.playbackSource?.takeIf { data.item.type == "Movie" || data.item.type == "Episode" }
    return DetailUiState(
        loading = false,
        data = data,
        trackError = false,
        trackSource = source,
        trackSelection = source?.let { defaultTrackSelection(it, preference) },
    )
}

internal suspend fun awaitStoredDetailSource(load: suspend () -> DetailData): MediaSource? {
    // A detail response can precede the background probe that stores track metadata.
    for (wait in listOf(1500L, 3500L, 8000L)) {
        delay(wait)
        val detail = load()
        detail.playbackSource?.let {
            return it
        }
        if (!detail.playbackSourcePending) return null
    }
    return null
}

class DetailViewModel(
    private val repository: CatalogRepository,
    private val session: AuthSession,
    private val itemId: String,
) : ViewModel() {
    private val _uiState = MutableStateFlow(DetailUiState())
    val uiState = _uiState.asStateFlow()
    private var loadGeneration = 0L
    private var loadJob: Job? = null
    private var trackLoadJob: Job? = null
    private var bazarrSearchGeneration = 0L
    private var bazarrSearchJob: Job? = null

    init {
        load()
        viewModelScope.launch {
            repository.catalogRefreshRevision.drop(1).collectLatest {
                load()
            }
        }
    }

    fun load() {
        loadJob?.cancel()
        val generation = ++loadGeneration
        val requestedSeasonId = _uiState.value.data?.selectedSeasonId
        loadJob = viewModelScope.launch {
            _uiState.value =
                _uiState.value.copy(
                    loading = true,
                    seasonLoading = false,
                    error = false,
                )
            runCatching {
                    repository.detail(
                        session,
                        itemId,
                        requestedSeasonId,
                    )
                }
                .onSuccess {
                    if (generation != loadGeneration) return@onSuccess
                    val data = keepSelectedSeason(it, requestedSeasonId)
                    publishDetail(generation, data)
                }
                .onFailure {
                    if (generation != loadGeneration) return@onFailure
                    if ((it as? CatalogException)?.statusCode == 401) {
                        repository.clearSessionIfCurrent(session)
                    }
                    _uiState.value =
                        _uiState.value.copy(
                            loading = false,
                            seasonLoading = false,
                            error = true,
                            notFound = (it as? CatalogException)?.statusCode == 404,
                        )
                }
        }
    }

    fun selectSeason(seasonId: String) {
        val currentData = _uiState.value.data ?: return
        if (currentData.selectedSeasonId == seasonId) return
        loadJob?.cancel()
        val generation = ++loadGeneration
        _uiState.value =
            _uiState.value.copy(
                loading = true,
                seasonLoading = true,
                error = false,
                data =
                    currentData.copy(
                        selectedSeasonId = seasonId,
                        episodes = emptyList(),
                    ),
            )
        loadJob = viewModelScope.launch {
            runCatching { repository.detail(session, itemId, seasonId) }
                .onSuccess {
                    if (generation != loadGeneration) return@onSuccess
                    val data = keepSelectedSeason(it, seasonId)
                    publishDetail(generation, data)
                }
                .onFailure {
                    if (generation != loadGeneration) return@onFailure
                    if ((it as? CatalogException)?.statusCode == 401) {
                        repository.clearSessionIfCurrent(session)
                    }
                    _uiState.value =
                        DetailUiState(
                            loading = false,
                            data = currentData,
                            error = true,
                        )
                }
        }
    }

    fun togglePlayed() =
        toggleItemState(playedAction = true) { item, value ->
            repository.setPlayed(session, item.id, value)
        }

    fun toggleFavorite() =
        toggleItemState(playedAction = false) { item, value ->
            repository.setFavorite(session, item.id, value)
        }

    fun toggleFollowing() {
        val current = _uiState.value.data ?: return
        val previous = current.item
        if (previous.type !in setOf("Movie", "Series")) return
        viewModelScope.launch {
            val targetValue = !(previous.following ?: false)
            _uiState.value =
                _uiState.value.copy(
                    data = current.copy(item = previous.copy(following = targetValue)),
                    actionBusy = true,
                    actionError = false,
                )
            runCatching { repository.setFollowing(session, previous.id, targetValue) }
                .onFailure {
                    if ((it as? CatalogException)?.statusCode == 401) {
                        repository.clearSessionIfCurrent(session)
                    }
                    _uiState.value =
                        _uiState.value.copy(
                            data = current,
                            actionBusy = false,
                            actionError = true,
                        )
                }
                .onSuccess { _uiState.value = _uiState.value.copy(actionBusy = false) }
        }
    }

    fun selectAudioTrack(streamIndex: Int) {
        val current = _uiState.value
        val source = current.trackSource ?: return
        if (source.mediaStreams.none { it.type.equals("audio", true) && it.index == streamIndex })
            return
        _uiState.value =
            current.copy(
                trackSelection =
                    (current.trackSelection ?: defaultTrackSelection(source)).copy(
                        audioStreamId = streamIndex
                    )
            )
    }

    fun selectSubtitleTrack(streamIndex: Int?) {
        val current = _uiState.value
        val source = current.trackSource ?: return
        if (
            streamIndex != null &&
                source.mediaStreams.none {
                    it.type.equals("subtitle", true) && it.index == streamIndex
                }
        )
            return
        _uiState.value =
            current.copy(
                trackSelection =
                    (current.trackSelection ?: defaultTrackSelection(source)).copy(
                        subtitleStreamIndex = streamIndex,
                        hasSubtitleSelection = true,
                    )
            )
    }

    fun playbackTrackSelection(): PlaybackTrackSelection? = _uiState.value.trackSelection

    fun searchBazarrSubtitles() {
        val current = _uiState.value
        val item = current.data?.item ?: return
        val sourceId = current.trackSource?.id ?: return
        if (item.type !in setOf("Movie", "Episode")) return
        val detailGeneration = loadGeneration
        val searchGeneration = ++bazarrSearchGeneration
        bazarrSearchJob?.cancel()
        bazarrSearchJob = viewModelScope.launch {
            _uiState.update {
                it.copy(bazarrBusy = true, bazarrError = false, bazarrSearch = null)
            }
            runCatching { repository.searchBazarrSubtitles(session, item.id, sourceId) }
                .onSuccess { result ->
                    if (
                        searchGeneration != bazarrSearchGeneration ||
                            detailGeneration != loadGeneration ||
                            _uiState.value.data?.item?.id != item.id ||
                            _uiState.value.trackSource?.id != sourceId
                    ) {
                        return@onSuccess
                    }
                    _uiState.update { it.copy(bazarrBusy = false, bazarrSearch = result) }
                }
                .onFailure {
                    if (
                        searchGeneration != bazarrSearchGeneration ||
                            detailGeneration != loadGeneration ||
                            _uiState.value.data?.item?.id != item.id ||
                            _uiState.value.trackSource?.id != sourceId
                    ) {
                        return@onFailure
                    }
                    if ((it as? CatalogException)?.statusCode == 401) {
                        repository.clearSessionIfCurrent(session)
                    }
                    _uiState.update { state -> state.copy(bazarrBusy = false, bazarrError = true) }
                }
        }
    }

    fun downloadBazarrSubtitle(matchId: String) {
        val current = _uiState.value
        val item = current.data?.item ?: return
        val sourceId = current.trackSource?.id ?: return
        if (item.type !in setOf("Movie", "Episode") || matchId.isBlank()) return
        viewModelScope.launch {
            _uiState.value = current.copy(bazarrBusy = true, bazarrError = false)
            runCatching { repository.downloadBazarrSubtitle(session, item.id, sourceId, matchId) }
                .onSuccess {
                    _uiState.value =
                        _uiState.value.copy(
                            bazarrBusy = false,
                            bazarrSearch = null,
                            bazarrStatus =
                                _uiState.value.bazarrStatus?.copy(state = "download_started"),
                        )
                }
                .onFailure {
                    if ((it as? CatalogException)?.statusCode == 401) {
                        repository.clearSessionIfCurrent(session)
                    }
                    _uiState.value = _uiState.value.copy(bazarrBusy = false, bazarrError = true)
                }
        }
    }

    private fun publishDetail(generation: Long, data: DetailData) {
        trackLoadJob?.cancel()
        val cached = repository.freshPlaybackPreference(session)
        val ready = loadedDetailState(data, cached)
        val previous = _uiState.value
        val previousSource =
            previous.trackSource?.takeIf {
                previous.data?.item?.id == data.item.id
            }
        val keepPrevious =
            previousSource != null &&
                (data.playbackSourcePending || ready.trackSource?.id == previousSource.id)
        val displayed =
            if (keepPrevious) {
                ready.copy(
                    trackSource = ready.trackSource ?: previousSource,
                    trackSelection = previous.trackSelection,
                )
            } else ready
        // Play can use the selection immediately. On a new screen keep selector layout
        // off the first frame. Refreshes can reuse the already composed controls.
        _uiState.value =
            if (_uiState.value.data == null && displayed.trackSource != null)
                displayed.copy(trackSource = null)
            else displayed
        val item = data.item
        if (item.type != "Movie" && item.type != "Episode") return
        if (ready.trackSource != null && cached != null) return
        trackLoadJob = viewModelScope.launch {
            // Reading the session on a cache miss must not compete with the first detail draw.
            val preference =
                async(Dispatchers.IO) {
                    runCatching {
                        val policy = repository.offline?.connection?.state?.value
                        cached
                            ?: if (
                                policy?.mode ==
                                    com.zenstream.zenstreammobile.offline.ConnectionMode.OFFLINE
                            )
                                repository.cachedPlaybackPreference(policy.profile)
                                    ?: PlaybackPreference(null, null, emptyList(), emptyList())
                            else repository.loadPlaybackPreference()
                    }
                }
            val source =
                ready.trackSource
                    ?: runCatching {
                            if (data.playbackSourcePending) {
                                awaitStoredDetailSource {
                                    repository.detail(session, item.id, headerOnly = true)
                                }
                            } else {
                                repository.playbackSource(session, item.id)
                            }
                        }
                        .getOrNull()
            if (generation != loadGeneration) return@launch
            if (source == null) {
                preference.cancel()
                _uiState.update { it.copy(trackError = it.trackSource == null) }
                return@launch
            }
            val initial =
                _uiState.value.trackSelection?.takeIf {
                    _uiState.value.trackSource?.id == source.id
                } ?: ready.trackSelection ?: defaultTrackSelection(source, cached)
            if (ready.trackSource == null) {
                _uiState.update { it.copy(trackSource = source, trackSelection = initial) }
            }
            val defaults = preference.await()
            if (generation != loadGeneration) return@launch
            val preferred = defaults.getOrNull()?.let { defaultTrackSelection(source, it) }
            val preserveSelection = previousSource?.id != null && previousSource.id == source.id
            if (!preserveSelection && preferred != initial) {
                _uiState.update {
                    it.copy(
                        trackError = false,
                        trackSelection =
                            if (it.trackSelection === initial && preferred != null) preferred
                            else it.trackSelection,
                    )
                }
            }
        }
    }

    fun onDetailComposed() {
        _uiState.update { state ->
            val source = state.data?.playbackSource
            if (state.trackSelection != null && state.trackSource == null && source != null)
                state.copy(trackSource = source)
            else state
        }
    }

    suspend fun loadSubtitleAvailability(source: MediaSource) {
        if (
            repository.offline?.connection?.state?.value?.mode ==
                com.zenstream.zenstreammobile.offline.ConnectionMode.OFFLINE
        )
            return
        val id = source.id ?: return
        val generation = loadGeneration
        if (_uiState.value.trackSource !== source) return
        val status =
            try {
                awaitBazarrStatus {
                    if (generation != loadGeneration || _uiState.value.trackSource?.id != id) {
                        throw CancellationException("Subtitle source changed")
                    }
                    repository.bazarrStatus(session, itemId, id)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                return
            }
        if (generation == loadGeneration && _uiState.value.trackSource?.id == id) {
            _uiState.update { it.copy(bazarrStatus = status) }
        }
    }

    fun toggleSeasonPlayed(seasonId: String) =
        toggleSeasonState(seasonId, playedAction = true) { item, value ->
            repository.setPlayed(session, item.id, value)
        }

    fun toggleSeasonFavorite(seasonId: String) =
        toggleSeasonState(seasonId, playedAction = false) { item, value ->
            repository.setFavorite(session, item.id, value)
        }

    private fun toggleItemState(
        playedAction: Boolean,
        action: suspend (MediaItem, Boolean) -> Unit,
    ) {
        val current = _uiState.value.data ?: return
        val previous = current.item
        viewModelScope.launch {
            val targetValue = if (playedAction) !previous.played else !previous.favorite
            val optimistic =
                if (playedAction) {
                    previous.copy(played = targetValue)
                } else {
                    previous.copy(favorite = targetValue)
                }
            _uiState.value =
                _uiState.value.copy(
                    data = current.copy(item = optimistic),
                    actionBusy = true,
                    actionError = false,
                )
            runCatching { action(previous, targetValue) }
                .onFailure {
                    if ((it as? CatalogException)?.statusCode == 401) {
                        repository.clearSessionIfCurrent(session)
                    }
                    _uiState.value =
                        _uiState.value.copy(
                            data = current,
                            actionBusy = false,
                            actionError = true,
                        )
                }
                .onSuccess {
                    _uiState.value = _uiState.value.copy(actionBusy = false)
                }
        }
    }

    private fun toggleSeasonState(
        seasonId: String,
        playedAction: Boolean,
        action: suspend (MediaItem, Boolean) -> Unit,
    ) {
        val current = _uiState.value.data ?: return
        val previous = current.seasons.firstOrNull { it.id == seasonId } ?: return
        viewModelScope.launch {
            val targetValue = if (playedAction) !previous.played else !previous.favorite
            val optimisticSeason =
                if (playedAction) {
                    previous.copy(played = targetValue)
                } else {
                    previous.copy(favorite = targetValue)
                }
            _uiState.value =
                _uiState.value.copy(
                    data =
                        current.copy(
                            seasons =
                                current.seasons.map { season ->
                                    if (season.id == seasonId) optimisticSeason else season
                                }
                        ),
                    actionBusy = true,
                    actionError = false,
                )
            runCatching { action(previous, targetValue) }
                .onFailure {
                    if ((it as? CatalogException)?.statusCode == 401) {
                        repository.clearSessionIfCurrent(session)
                    }
                    _uiState.value =
                        _uiState.value.copy(
                            data = current,
                            actionBusy = false,
                            actionError = true,
                        )
                }
                .onSuccess {
                    _uiState.value = _uiState.value.copy(actionBusy = false)
                }
        }
    }

    class Factory(
        private val repository: CatalogRepository,
        private val session: AuthSession,
        private val itemId: String,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            DetailViewModel(repository, session, itemId) as T
    }
}

internal fun keepSelectedSeason(data: DetailData, requestedSeasonId: String?): DetailData {
    val availableSeasonIds = data.seasons.map { it.id }.toSet()
    val selectedSeasonId =
        requestedSeasonId?.takeIf { it in availableSeasonIds }
            ?: data.selectedSeasonId?.takeIf { it in availableSeasonIds }
            ?: data.seasons.firstOrNull { it.indexNumber == 1 }?.id
            ?: data.seasons.firstOrNull()?.id
    return data.copy(selectedSeasonId = selectedSeasonId)
}
