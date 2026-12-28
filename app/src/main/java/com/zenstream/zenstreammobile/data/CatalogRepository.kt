package com.zenstream.zenstreammobile.data

import android.content.ContentResolver
import android.net.Uri
import com.zenstream.zenstreammobile.model.AudioLyrics
import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.model.BazarrSearchResult
import com.zenstream.zenstreammobile.model.BazarrStatus
import com.zenstream.zenstreammobile.model.CalendarResponse
import com.zenstream.zenstreammobile.model.DerivedHomeData
import com.zenstream.zenstreammobile.model.FavoriteSort
import com.zenstream.zenstreammobile.model.HomeData
import com.zenstream.zenstreammobile.model.HomeLayoutPreferences
import com.zenstream.zenstreammobile.model.Library
import com.zenstream.zenstreammobile.model.LibraryData
import com.zenstream.zenstreammobile.model.LibraryFilters
import com.zenstream.zenstreammobile.model.LibrarySort
import com.zenstream.zenstreammobile.model.MediaItem
import com.zenstream.zenstreammobile.model.MediaRow
import com.zenstream.zenstreammobile.model.MpvVideoOutput
import com.zenstream.zenstreammobile.model.MpvVideoProfile
import com.zenstream.zenstreammobile.model.MpvVideoScaler
import com.zenstream.zenstreammobile.model.MusicAlbumData
import com.zenstream.zenstreammobile.model.MusicArtistData
import com.zenstream.zenstreammobile.model.PagedFavorites
import com.zenstream.zenstreammobile.model.PagedLibrary
import com.zenstream.zenstreammobile.model.PagedSearch
import com.zenstream.zenstreammobile.model.PlaybackData
import com.zenstream.zenstreammobile.model.PlaybackOptions
import com.zenstream.zenstreammobile.model.PlaybackTimeDisplayMode
import com.zenstream.zenstreammobile.model.PlayerEngine
import com.zenstream.zenstreammobile.model.PlaylistData
import com.zenstream.zenstreammobile.model.PlaylistSummary
import com.zenstream.zenstreammobile.model.SearchFilter
import com.zenstream.zenstreammobile.model.SubtitleStyle
import com.zenstream.zenstreammobile.model.ViewerCommandAck
import com.zenstream.zenstreammobile.model.ViewerEnd
import com.zenstream.zenstreammobile.model.ViewerHeartbeat
import com.zenstream.zenstreammobile.model.homeSectionId
import com.zenstream.zenstreammobile.model.orderedHomeRows
import com.zenstream.zenstreammobile.offline.localCatalogue
import java.io.IOException
import java.time.Instant
import java.util.LinkedHashMap
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

private data class AudioLyricsCacheKey(
    val serverUrl: String,
    val userId: String,
    val itemId: String,
)

private sealed interface AudioLyricsLookup {
    data class Cached(val value: AudioLyrics?, val savedAt: Long) : AudioLyricsLookup

    data class InFlight(val request: Deferred<AudioLyrics?>) : AudioLyricsLookup
}

/** Reuses lyrics across panel opens and shares requests for the same track. */
private object AudioLyricsCache {
    private const val MAX_ENTRIES = 48
    private const val MISS_TTL_NANOS = 60_000_000_000L

    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val values =
        LinkedHashMap<AudioLyricsCacheKey, AudioLyricsLookup.Cached>(
            MAX_ENTRIES,
            .75f,
            true,
        )
    private val inFlight = mutableMapOf<AudioLyricsCacheKey, Deferred<AudioLyrics?>>()

    suspend fun getOrLoad(
        key: AudioLyricsCacheKey,
        loader: suspend () -> AudioLyrics?,
    ): AudioLyrics? {
        val lookup = mutex.withLock {
            values[key]?.takeIf {
                it.value != null || System.nanoTime() - it.savedAt < MISS_TTL_NANOS
            }
                ?: AudioLyricsLookup.InFlight(
                    inFlight.getOrPut(key) {
                        scope.async {
                            val job = coroutineContext[Job]
                            try {
                                loader().also { value ->
                                    mutex.withLock {
                                        if (inFlight[key] === job) {
                                            values[key] =
                                                AudioLyricsLookup.Cached(value, System.nanoTime())
                                            if (values.size > MAX_ENTRIES) {
                                                val iterator = values.entries.iterator()
                                                iterator.next()
                                                iterator.remove()
                                            }
                                        }
                                    }
                                }
                            } finally {
                                withContext(NonCancellable) {
                                    mutex.withLock {
                                        if (inFlight[key] === job) inFlight.remove(key)
                                    }
                                }
                            }
                        }
                    }
                )
        }
        return when (lookup) {
            is AudioLyricsLookup.Cached -> lookup.value
            is AudioLyricsLookup.InFlight -> lookup.request.await()
        }
    }

    suspend fun clear() {
        val requests = mutex.withLock {
            values.clear()
            val pending = inFlight.values.toList()
            inFlight.clear()
            pending
        }
        requests.forEach { it.cancel() }
    }
}

private val accountRefreshMutex = Mutex()
private const val REFRESH_EXPIRY_SKEW_MILLIS = 5_000L
private const val MAX_CACHED_REFRESH_RECOVERIES = 2

interface CatalogRefreshSource {
    val catalogRefreshRevision: Flow<Long>
        get() = kotlinx.coroutines.flow.emptyFlow()

    suspend fun clearSession()

    suspend fun clearSessionIfCurrent(session: AuthSession) {
        clearSession()
    }

    suspend fun setFollowing(session: AuthSession, itemId: String, following: Boolean) {}
}

interface HomeDataSource : CatalogRefreshSource {
    override suspend fun clearSession()

    suspend fun homeFeatured(session: AuthSession): List<MediaItem>

    suspend fun homeContinueWatching(session: AuthSession): List<MediaItem>

    suspend fun homeNextUp(session: AuthSession): List<MediaItem>

    suspend fun homeRecommendations(session: AuthSession): List<MediaItem>

    suspend fun homeDerived(session: AuthSession): DerivedHomeData

    suspend fun homeLibraries(session: AuthSession): List<Library>

    suspend fun homeLibraryData(session: AuthSession, library: Library): LibraryData
}

interface HomeLayoutDataSource {
    fun homeLayoutPreferences(session: AuthSession): Flow<HomeLayoutPreferences>

    suspend fun saveHomeLayoutPreferences(
        session: AuthSession,
        preferences: HomeLayoutPreferences,
    )

    suspend fun homeLayoutRows(session: AuthSession): List<MediaRow>
}

interface LibraryDataSource : CatalogRefreshSource {
    override suspend fun clearSession()

    suspend fun libraries(session: AuthSession): List<Library>

    suspend fun libraryPage(
        session: AuthSession,
        library: Library,
        startIndex: Int,
        limit: Int,
        sort: LibrarySort,
        filters: LibraryFilters = LibraryFilters(),
    ): PagedLibrary

    suspend fun libraryResultCount(
        session: AuthSession,
        library: Library,
        sort: LibrarySort,
        filters: LibraryFilters,
    ): Int = libraryPage(session, library, 0, 1, sort, filters).totalRecordCount

    suspend fun cachedLibrarySort(userId: String, libraryId: String): LibrarySort?

    suspend fun saveLibrarySort(userId: String, libraryId: String, sort: LibrarySort)
}

interface SearchDataSource : CatalogRefreshSource {
    override suspend fun clearSession()

    suspend fun search(session: AuthSession, query: String, page: Int): PagedSearch

    suspend fun search(
        session: AuthSession,
        query: String,
        page: Int,
        filter: SearchFilter,
    ): PagedSearch = search(session, query, page)
}

interface PlaylistDataSource {
    suspend fun watchlist(session: AuthSession): List<MediaItem> = unsupportedPlaylistOperation()

    suspend fun playlists(
        session: AuthSession,
        membershipSourceId: String? = null,
    ): List<PlaylistSummary> = unsupportedPlaylistOperation()

    suspend fun playlist(
        session: AuthSession,
        playlistId: String,
        page: Int? = null,
    ): PlaylistData = unsupportedPlaylistOperation()

    suspend fun sharedPlaylist(
        session: AuthSession,
        shareToken: String,
        page: Int? = null,
    ): PlaylistData = unsupportedPlaylistOperation()

    suspend fun createPlaylist(
        session: AuthSession,
        name: String,
        description: String?,
        isPrivate: Boolean,
        entityId: String? = null,
    ): PlaylistData = unsupportedPlaylistOperation()

    suspend fun updatePlaylist(
        session: AuthSession,
        playlistId: String,
        name: String,
        description: String?,
        isPrivate: Boolean,
    ): PlaylistData = unsupportedPlaylistOperation()

    suspend fun deletePlaylist(session: AuthSession, playlistId: String) =
        unsupportedPlaylistOperation<Unit>()

    suspend fun addPlaylistItems(
        session: AuthSession,
        playlistId: String,
        entityIds: List<String>,
    ): PlaylistData = unsupportedPlaylistOperation()

    suspend fun removePlaylistEntry(
        session: AuthSession,
        playlistId: String,
        entryId: String,
    ): PlaylistData = unsupportedPlaylistOperation()

    suspend fun removePlaylistSource(
        session: AuthSession,
        playlistId: String,
        sourceId: String,
    ): PlaylistData = unsupportedPlaylistOperation()

    suspend fun movePlaylistEntry(
        session: AuthSession,
        playlistId: String,
        entryId: String,
        beforeEntryId: String? = null,
        afterEntryId: String? = null,
    ): PlaylistData = unsupportedPlaylistOperation()

    suspend fun reorderPlaylist(
        session: AuthSession,
        playlistId: String,
        entryIds: List<String>,
    ): PlaylistData = unsupportedPlaylistOperation()
}

private suspend fun <T> unsupportedPlaylistOperation(): T =
    throw UnsupportedOperationException("Playlists are not supported by this data source")

interface FavoritesDataSource : CatalogRefreshSource, PlaylistDataSource {
    override suspend fun clearSession()

    suspend fun favoritesPage(
        session: AuthSession,
        startIndex: Int,
        limit: Int,
        sort: FavoriteSort,
    ): PagedFavorites

    suspend fun cachedFavoriteSort(userId: String): FavoriteSort?

    suspend fun saveFavoriteSort(userId: String, sort: FavoriteSort)

    suspend fun setFavorite(session: AuthSession, itemId: String, favorite: Boolean) =
        unsupportedPlaylistOperation<Unit>()
}

interface MusicDataSource : CatalogRefreshSource, PlaylistDataSource {
    override suspend fun clearSession()

    suspend fun musicAlbum(session: AuthSession, albumId: String): MusicAlbumData

    suspend fun musicArtist(session: AuthSession, artistId: String): MusicArtistData

    suspend fun musicArtistTracks(session: AuthSession, artistId: String): List<MediaItem>

    suspend fun audioLyrics(session: AuthSession, itemId: String): AudioLyrics?

    suspend fun recordAudioPlayStart(
        session: AuthSession,
        itemId: String,
        playbackInstanceId: String,
    )

    suspend fun setFavorite(session: AuthSession, itemId: String, favorite: Boolean)
}

interface CalendarDataSource : CatalogRefreshSource {
    override suspend fun clearSession()

    suspend fun calendar(
        session: AuthSession,
        start: Instant,
        end: Instant,
    ): CalendarResponse

    suspend fun setCalendarFollowing(
        session: AuthSession,
        eventId: String,
        following: Boolean,
    ): Boolean
}

interface SettingsDataSource {
    val interfaceLocaleMode: Flow<InterfaceLocaleMode>
    val playerEngine: Flow<PlayerEngine>
    val mpvVideoOutput: Flow<MpvVideoOutput>
    val mpvVideoProfile: Flow<MpvVideoProfile>
    val mpvVideoScaler: Flow<MpvVideoScaler>
    val showDebugIcon: Flow<Boolean>
    val autoplayNextEpisode: Flow<Boolean>
    val continueVideoInMiniPlayer: Flow<Boolean>

    val automaticPictureInPicture: Flow<Boolean>
    val checkForUpdatesOnStartup: Flow<Boolean>
    val updateChannel: Flow<UpdateChannel>
    val mobileStreamingSettings: Flow<MobileStreamingSettings>

    val meteredAudioDataSaver: Flow<Boolean>
    val networkAwareVideoStart: Flow<Boolean>
    val watchHistoryEnabled: Flow<Boolean>

    suspend fun loadMetadataPreference(): MetadataPreference

    suspend fun saveMetadataPreference(language: String?): MetadataPreference

    suspend fun saveInterfaceLocaleMode(mode: InterfaceLocaleMode): InterfaceLocalePreference

    suspend fun savePlayerEngine(engine: PlayerEngine)

    suspend fun saveMpvVideoOutput(output: MpvVideoOutput)

    suspend fun saveMpvVideoProfile(profile: MpvVideoProfile)

    suspend fun saveMpvVideoScaler(scaler: MpvVideoScaler)

    suspend fun saveShowDebugIcon(enabled: Boolean)

    suspend fun saveAutoplayNextEpisode(enabled: Boolean)

    suspend fun saveContinueVideoInMiniPlayer(enabled: Boolean)

    suspend fun saveAutomaticPictureInPicture(enabled: Boolean)

    suspend fun saveCheckForUpdatesOnStartup(enabled: Boolean)

    suspend fun saveUpdateChannel(channel: UpdateChannel)

    suspend fun saveWifiOnlyStreaming(enabled: Boolean)

    suspend fun saveMobileMusicQuality(quality: MobileMusicQuality)

    suspend fun saveMobileVideoQuality(quality: MobileVideoQuality)

    suspend fun saveMeteredAudioDataSaver(enabled: Boolean)

    suspend fun saveNetworkAwareVideoStart(enabled: Boolean)

    suspend fun loadWatchHistoryPreference(): Boolean

    suspend fun saveWatchHistoryPreference(enabled: Boolean): Boolean

    suspend fun clearWatchHistory()

    suspend fun loadSubtitleStyle(): SubtitleStyle

    suspend fun saveSubtitleStyle(style: SubtitleStyle): SubtitleStyle

    suspend fun loadPlaybackPreference(): PlaybackPreference

    suspend fun savePlaybackPreference(
        audioLanguage: String?,
        subtitleLanguage: String?,
    ): PlaybackPreference
}

data class InterfaceLocalePreference(
    val mode: InterfaceLocaleMode,
    val locale: String,
    val metadataPreference: MetadataPreference?,
)

class CatalogRepository(
    private val api: CatalogApi,
    private val sessionStore: SessionStore,
    private val orchestratorApi: OrchestratorApi = OrchestratorApi(),
    val offline: com.zenstream.zenstreammobile.offline.OfflineRuntime? = null,
) :
    HomeDataSource,
    HomeLayoutDataSource,
    LibraryDataSource,
    SearchDataSource,
    FavoritesDataSource,
    MusicDataSource,
    CalendarDataSource,
    SettingsDataSource {

    suspend fun revokeSession(session: AuthSession) {
        authenticatedCatalogRequest(session) { current -> api.logout(current) }
    }

    suspend fun offlineRequest(
        session: AuthSession,
        path: String,
        method: String = "GET",
        body: JSONObject? = null,
    ): JSONObject =
        authenticatedCatalogRequest(session) { current ->
            api.offlineRequest(current, path, method, body)
        }

    suspend fun offlineBinaryRequest(
        session: AuthSession,
        path: String,
        headers: Map<String, String>,
        receive: suspend (okhttp3.Response) -> Unit,
    ) =
        authenticatedCatalogRequest(session) { current ->
            api.offlineBinaryRequest(current, path, headers, receive)
        }

    suspend fun offlineSourceDetails(session: AuthSession, itemId: String): JSONObject =
        authenticatedCatalogRequest(session) { api.offlineSourceDetails(it, itemId) }

    internal suspend fun offlineAccountTransferReceipt(
        session: AuthSession,
        operationId: String,
    ): JSONObject =
        authenticatedCatalogRequest(session) { api.offlineAccountTransferReceipt(it, operationId) }

    private val homeMutex = Mutex()
    private val interfaceLocaleMutex = Mutex()
    private val playbackPreferenceMutex = Mutex()
    private val sessionRestoreRevision = MutableStateFlow(0L)
    private val _authRefreshState = MutableStateFlow<AuthRefreshState>(AuthRefreshState.Idle)
    val authRefreshState: StateFlow<AuthRefreshState> = _authRefreshState.asStateFlow()
    private var homeCache: Pair<Long, HomeData>? = null

    private data class CachedPlaybackPreference(
        val session: AuthSession,
        val timestamp: Long,
        val value: PlaybackPreference,
    )

    @Volatile private var playbackPreferenceCache: CachedPlaybackPreference? = null
    private val _catalogRefreshRevision = MutableStateFlow(0L)
    override val catalogRefreshRevision: StateFlow<Long> = _catalogRefreshRevision
    val serverUrl: Flow<String?> = sessionStore.serverUrl
    val pendingServerUrl: Flow<String?> = sessionStore.pendingServerUrl
    private val serverConfigurationMutex = Mutex()
    @OptIn(ExperimentalCoroutinesApi::class)
    val sessionState: Flow<StoredSessionState> = sessionRestoreRevision.flatMapLatest {
        sessionStore.sessionState
    }
    val session: Flow<AuthSession?> =
        sessionState
            .filterNot { it is StoredSessionState.Loading }
            .map { state -> (state as? StoredSessionState.Loaded)?.session }
    val locale: Flow<String> = sessionStore.locale
    override val interfaceLocaleMode: Flow<InterfaceLocaleMode> = sessionStore.interfaceLocaleMode
    val metadataLanguage: Flow<String> = sessionStore.metadataLanguage
    override val playerEngine: Flow<PlayerEngine> = sessionStore.playerEngine
    override val mpvVideoOutput: Flow<MpvVideoOutput> = sessionStore.mpvVideoOutput
    override val mpvVideoProfile: Flow<MpvVideoProfile> = sessionStore.mpvVideoProfile
    override val mpvVideoScaler: Flow<MpvVideoScaler> = sessionStore.mpvVideoScaler
    val playbackTimeDisplayMode: Flow<PlaybackTimeDisplayMode> =
        sessionStore.playbackTimeDisplayMode
    override val showDebugIcon: Flow<Boolean> = sessionStore.showDebugIcon
    override val autoplayNextEpisode: Flow<Boolean> = sessionStore.autoplayNextEpisode
    override val continueVideoInMiniPlayer: Flow<Boolean> = sessionStore.continueVideoInMiniPlayer
    override val automaticPictureInPicture: Flow<Boolean> = sessionStore.automaticPictureInPicture
    override val checkForUpdatesOnStartup: Flow<Boolean> = sessionStore.checkForUpdatesOnStartup
    override val updateChannel: Flow<UpdateChannel> = sessionStore.updateChannel
    override val mobileStreamingSettings = sessionStore.mobileStreamingSettings
    override val meteredAudioDataSaver: Flow<Boolean> = sessionStore.meteredAudioDataSaver
    override val networkAwareVideoStart: Flow<Boolean> = sessionStore.networkAwareVideoStart
    override val watchHistoryEnabled: Flow<Boolean> = sessionStore.watchHistoryEnabled

    fun retrySessionRestore() {
        sessionRestoreRevision.update { it + 1L }
    }

    suspend fun configureOrchestrator(value: String): AuthSession? =
        serverConfigurationMutex.withLock {
            val orchestrator = normalizeServerUrl(value)
            sessionStore.savePendingServerUrl(orchestrator)
            orchestratorApi.fetchConfig(orchestrator)
            val current = sessionStore.currentServerUrl()
            if (current == null || sameNativeAppServer(current, orchestrator)) {
                sessionStore.saveServerConfig(current ?: orchestrator)
                return@withLock null
            }
            accountRefreshMutex.withLock {
                val previousSession = sessionStore.session.first()
                offline?.prepareForServerChange()
                clearSessionLocalState()
                sessionStore.clearAll(replacementServer = orchestrator)
                _authRefreshState.value = AuthRefreshState.Idle
                previousSession
            }
        }

    internal suspend fun revokePreviousServerSession(session: AuthSession) = api.logout(session)

    suspend fun fetchPublicWebUrl(session: AuthSession): String? =
        orchestratorApi.fetchPublicWebUrl(session.serverUrl)

    suspend fun authenticate(username: String, password: String): AuthSession {
        val server =
            authenticationStep(AuthenticationStep.SESSION_STORAGE) {
                checkNotNull(sessionStore.currentServerUrl())
            }
        return accountRefreshMutex.withLock {
            val deviceId =
                authenticationStep(AuthenticationStep.SESSION_STORAGE) {
                    // A queued sign-in must stay bound to the server selected at submission.
                    check(server == sessionStore.currentServerUrl())
                    sessionStore.deviceId()
                }
            val session = api.authenticate(server, username, password, deviceId)
            authenticationStep(AuthenticationStep.SESSION_STORAGE) {
                sessionStore.saveSession(session)
            }
            _authRefreshState.value = AuthRefreshState.Idle
            session
        }
    }

    suspend fun refreshCurrentAccount(): AuthSession {
        val current = session.first() ?: error("Authentication required")
        AuthLifecycleLog.event("startup_account_refresh_started", current)
        _authRefreshState.value = AuthRefreshState.Refreshing(current)
        return runCatching {
                val refreshed =
                    authenticatedCatalogRequest(current) { value -> api.refreshAccount(value) }
                val saved =
                    sessionStore.saveSessionIfCurrent(current, refreshed) ||
                        sessionStore.saveSessionIfCurrent(refreshed, refreshed)
                if (!saved) {
                    _authRefreshState.value = AuthRefreshState.Idle
                    throw IllegalStateException("Authentication session changed during restoration")
                }
                _authRefreshState.value = AuthRefreshState.Idle
                AuthLifecycleLog.event("startup_account_refresh_completed", refreshed)
                refreshed
            }
            .onFailure { error ->
                if (error !is Exception) return@onFailure
                if (error is CancellationException) {
                    _authRefreshState.value =
                        AuthRefreshState.TemporarilyUnavailable(current, "RefreshCancelled")
                    AuthLifecycleLog.event(
                        "startup_account_refresh_cancelled",
                        current,
                        errorType = error::class.java.simpleName,
                    )
                    return@onFailure
                }
                if (_authRefreshState.value !is AuthRefreshState.Rejected) {
                    val currentSession = session.first()
                    if (currentSession != null) {
                        _authRefreshState.value =
                            AuthRefreshState.TemporarilyUnavailable(
                                currentSession,
                                error::class.java.simpleName,
                            )
                    }
                }
                AuthLifecycleLog.event(
                    "startup_account_refresh_failed",
                    session.first(),
                    errorType = error::class.java.simpleName,
                )
            }
            .getOrThrow()
    }

    internal val profileAvatarCache: ProfileAvatarCache
        get() = sessionStore.avatarCache

    internal suspend fun cacheCurrentAvatar(session: AuthSession): Boolean {
        if (
            session.avatarVersion.isNullOrBlank() ||
                profileAvatarCache.fileFor(session) != null ||
                !profileAvatarCache.mayRetry(session)
        )
            return true
        val (requested, bytes) =
            authenticatedCatalogRequest(session) { current ->
                if (current.avatarVersion.isNullOrBlank())
                    return@authenticatedCatalogRequest current to null
                current to api.ownAvatar(current)
            }
        return bytes != null &&
            profileAvatarCache.saveIfCurrent(requested, bytes) { sessionStore.session.first() }
    }

    internal suspend fun verifyProfileConnection(session: AuthSession): Boolean {
        val connection = offline?.connection ?: return false
        val generation = connection.profileCheckGeneration()
        return try {
            val verified =
                authenticatedCatalogRequest(session) { current ->
                    api.verifyProfileConnection(current)
                    current
                }
            val active = sessionStore.session.first()
            active != null &&
                active.serverUrl == verified.serverUrl &&
                active.userId == verified.userId &&
                active.token == verified.token &&
                connection.noteProfileVerified(verified, generation)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            connection.invalidateProfileHealth()
            false
        }
    }

    internal suspend fun requireProfileChangesAllowed(session: AuthSession) {
        val active = sessionStore.session.first()
        if (
            active == null ||
                active.serverUrl != session.serverUrl ||
                active.userId != session.userId ||
                active.token != session.token ||
                !com.zenstream.zenstreammobile.offline.profileChangesAllowed(
                    offline?.connection?.state?.value,
                    active,
                )
        )
            throw IOException("Connect to the server to change your profile.")
    }

    suspend fun uploadAvatar(
        session: AuthSession,
        resolver: ContentResolver,
        uri: Uri,
        crop: AvatarCrop,
    ): AuthSession {
        requireProfileChangesAllowed(session)
        val version =
            authenticatedCatalogRequest(session) { current ->
                requireProfileChangesAllowed(current)
                api.uploadAvatar(current, resolver, uri, crop)
            }
        return updateAvatarVersionIfCurrent(session, version)
    }

    suspend fun removeAvatar(session: AuthSession): AuthSession {
        requireProfileChangesAllowed(session)
        authenticatedCatalogRequest(session) { current ->
            requireProfileChangesAllowed(current)
            api.deleteAvatar(current)
        }
        return updateAvatarVersionIfCurrent(session, null)
    }

    suspend fun changePassword(
        session: AuthSession,
        currentPassword: String,
        newPassword: String,
        confirmNewPassword: String,
    ) {
        requireProfileChangesAllowed(session)
        authenticatedCatalogRequest(session) { current ->
            requireProfileChangesAllowed(current)
            api.changePassword(current, currentPassword, newPassword, confirmNewPassword)
        }
    }

    suspend fun syncInterfaceLocale(current: AuthSession) = interfaceLocaleMutex.withLock {
        val mode = interfaceLocaleMode.first()
        val resolvedLocale = sessionStore.resolveInterfaceLocale(mode)
        val remoteLocale =
            authenticatedOrchestratorRequest(current) { value ->
                orchestratorApi.fetchLocale(value.serverUrl, value.token)
            }
        var localeChanged = false
        if (remoteLocale != resolvedLocale) {
            val savedLocale =
                authenticatedOrchestratorRequest(current) { value ->
                    orchestratorApi.setLocale(value.serverUrl, value.token, resolvedLocale)
                }
            check(savedLocale == resolvedLocale) { "Orchestrator returned a different locale" }
            localeChanged = true
        }

        val previousMetadataLanguage = metadataLanguage.first()
        val metadataPreference = loadMetadataPreferenceOrNull(current)
        if (metadataPreference != null) {
            sessionStore.saveMetadataLanguage(metadataPreference.effectiveLanguage)
        }
        if (
            localeChanged ||
                metadataPreference?.effectiveLanguage != null &&
                    metadataPreference.effectiveLanguage != previousMetadataLanguage
        ) {
            invalidateCatalogMetadata()
        }
    }

    override suspend fun saveInterfaceLocaleMode(
        mode: InterfaceLocaleMode
    ): InterfaceLocalePreference = interfaceLocaleMutex.withLock {
        val current = session.first() ?: error("Authentication required")
        val resolvedLocale = sessionStore.resolveInterfaceLocale(mode)
        val savedLocale =
            authenticatedOrchestratorRequest(current) { value ->
                requireProfileChangesAllowed(value)
                orchestratorApi.setLocale(value.serverUrl, value.token, resolvedLocale)
            }
        check(savedLocale == resolvedLocale) { "Orchestrator returned a different locale" }
        sessionStore.saveInterfaceLocaleMode(mode)

        val metadataPreference = loadMetadataPreferenceOrNull(current)
        if (metadataPreference != null) {
            sessionStore.saveMetadataLanguage(metadataPreference.effectiveLanguage)
        }
        invalidateCatalogMetadata()
        InterfaceLocalePreference(mode, savedLocale, metadataPreference)
    }

    private suspend fun loadMetadataPreferenceOrNull(current: AuthSession): MetadataPreference? =
        try {
            authenticatedOrchestratorRequest(current) { value ->
                orchestratorApi.fetchMetadataPreference(value.serverUrl, value.token)
            }
        } catch (error: OrchestratorException) {
            if (error.statusCode == 401) throw error
            null
        }

    private suspend fun refreshAfterUnauthorized(expected: AuthSession): AuthSession? =
        accountRefreshMutex.withLock {
            val stored = sessionState.first { it !is StoredSessionState.Loading }
            val current = (stored as? StoredSessionState.Loaded)?.session
            if (current == null) {
                if (stored is StoredSessionState.TemporarilyUnavailable) {
                    _authRefreshState.value =
                        AuthRefreshState.TemporarilyUnavailable(
                            expected,
                            stored.errorType,
                        )
                    AuthLifecycleLog.event(
                        "refresh_skipped_storage_unavailable",
                        expected,
                        errorType = stored.errorType,
                    )
                } else {
                    AuthLifecycleLog.event("refresh_skipped_no_session", expected)
                }
                return@withLock null
            }
            if (current.serverUrl != expected.serverUrl || current.userId != expected.userId) {
                AuthLifecycleLog.event("refresh_skipped_session_identity_changed", current)
                return@withLock null
            }
            if (current.token != expected.token || current.refreshToken != expected.refreshToken) {
                AuthLifecycleLog.event("refresh_reused_newer_session", current)
                return@withLock current
            }
            var pending =
                runCatching {
                        sessionStore.beginRefreshAttempt(current, UUID.randomUUID().toString())
                    }
                    .onFailure { error ->
                        if (error !is Exception || error is CancellationException) return@onFailure
                        _authRefreshState.value =
                            AuthRefreshState.TemporarilyUnavailable(
                                current,
                                error::class.java.simpleName,
                            )
                        AuthLifecycleLog.event(
                            "refresh_attempt_persist_failed",
                            current,
                            errorType = error::class.java.simpleName,
                        )
                    }
                    .getOrThrow() ?: return@withLock null
            _authRefreshState.value = AuthRefreshState.Refreshing(pending)
            AuthLifecycleLog.event("refresh_started", pending)
            val refresh =
                runCatching<AuthSession?> {
                    repeat(MAX_CACHED_REFRESH_RECOVERIES) { recoveryIndex ->
                        val refreshed = api.refreshAccessToken(pending)
                        AuthLifecycleLog.event(
                            "refresh_response_received",
                            pending,
                            statusCode = 200,
                        )
                        val saved = sessionStore.saveRefreshedSessionIfCurrent(pending, refreshed)
                        if (!saved) {
                            val latest = session.first()
                            _authRefreshState.value = AuthRefreshState.Idle
                            AuthLifecycleLog.event(
                                "refresh_result_discarded_session_changed",
                                latest,
                            )
                            return@withLock latest?.takeIf {
                                it.serverUrl == expected.serverUrl && it.userId == expected.userId
                            }
                        }
                        val persisted = refreshed.copy(refreshAttemptId = null)
                        AuthLifecycleLog.event(
                            "refresh_succeeded",
                            persisted,
                            attemptId = pending.refreshAttemptId,
                        )
                        val expiresAt = persisted.accessExpiresAtMillis
                        if (
                            expiresAt == null ||
                                expiresAt > System.currentTimeMillis() + REFRESH_EXPIRY_SKEW_MILLIS
                        ) {
                            _authRefreshState.value = AuthRefreshState.Idle
                            return@withLock persisted
                        }
                        if (recoveryIndex == MAX_CACHED_REFRESH_RECOVERIES - 1) {
                            _authRefreshState.value =
                                AuthRefreshState.TemporarilyUnavailable(
                                    persisted,
                                    "ExpiredRecoveredAccessToken",
                                )
                            throw CatalogException(
                                502,
                                "Refresh recovery returned an expired access token",
                            )
                        }
                        pending =
                            sessionStore.beginRefreshAttempt(
                                persisted,
                                UUID.randomUUID().toString(),
                            )
                                ?: run {
                                    _authRefreshState.value = AuthRefreshState.Idle
                                    return@withLock session.first()
                                }
                        _authRefreshState.value = AuthRefreshState.Refreshing(pending)
                        AuthLifecycleLog.event("refresh_recovery_rotation_started", pending)
                    }
                    error("Refresh recovery loop completed without a result")
                }
            refresh.getOrElse { failure ->
                val error = failure as? Exception ?: throw failure
                if (error !is CatalogException) {
                    val cancelled = error is CancellationException
                    val recentSession = session.first() ?: pending
                    val errorType = error::class.java.simpleName
                    _authRefreshState.value =
                        AuthRefreshState.TemporarilyUnavailable(
                            recentSession,
                            if (cancelled) "RefreshCancelled" else errorType,
                        )
                    AuthLifecycleLog.event(
                        if (cancelled) "refresh_cancelled_retryable"
                        else "refresh_failed_retryable",
                        recentSession,
                        errorType = errorType,
                    )
                    throw error
                }
                if (error.statusCode == 401) {
                    _authRefreshState.value = AuthRefreshState.Rejected(pending)
                    val cleared = clearSessionLocalStateIfCurrent(pending, "refresh_rejected")
                    if (!cleared) {
                        val latest = session.first()
                        if (
                            latest != null &&
                                latest.serverUrl == expected.serverUrl &&
                                latest.userId == expected.userId
                        ) {
                            // A newer login or session rotation won while this
                            // refresh was in flight. Do not let its stale 401
                            // turn that session into a login navigation.
                            _authRefreshState.value = AuthRefreshState.Idle
                            AuthLifecycleLog.event(
                                "refresh_rejection_stale_session_preserved",
                                latest,
                            )
                            return@withLock latest
                        }
                    }
                } else {
                    _authRefreshState.value =
                        AuthRefreshState.TemporarilyUnavailable(
                            session.first() ?: pending,
                            error::class.java.simpleName,
                        )
                    AuthLifecycleLog.event(
                        "refresh_failed_retryable",
                        session.first() ?: pending,
                        statusCode = error.statusCode,
                        errorType = error::class.java.simpleName,
                    )
                    throw error
                }
                null
            }
        }

    private suspend fun <T> authenticatedOrchestratorRequest(
        current: AuthSession,
        block: suspend (AuthSession) -> T,
    ): T {
        val requestSession = currentSessionForRequest(current)
        return try {
            AuthLifecycleLog.firstProtectedRequest(requestSession)
            block(requestSession).also { clearRetryableAuthState(requestSession) }
        } catch (error: OrchestratorException) {
            if (error.statusCode != 401) throw error
            AuthLifecycleLog.event("protected_request_401", requestSession, statusCode = 401)
            val refreshed = refreshAfterUnauthorized(requestSession) ?: throw error
            try {
                block(refreshed).also { clearRetryableAuthState(refreshed) }
            } catch (retryError: OrchestratorException) {
                if (retryError.statusCode == 401) {
                    AuthLifecycleLog.event("protected_retry_401", refreshed, statusCode = 401)
                }
                throw retryError
            }
        }
    }

    private suspend fun <T> authenticatedCatalogRequest(
        current: AuthSession,
        block: suspend (AuthSession) -> T,
    ): T {
        val requestSession = currentSessionForRequest(current)
        return try {
            AuthLifecycleLog.firstProtectedRequest(requestSession)
            block(requestSession).also { clearRetryableAuthState(requestSession) }
        } catch (error: CatalogException) {
            if (error.statusCode != 401) throw error
            AuthLifecycleLog.event("protected_request_401", requestSession, statusCode = 401)
            val refreshed = refreshAfterUnauthorized(requestSession) ?: throw error
            try {
                block(refreshed).also { clearRetryableAuthState(refreshed) }
            } catch (retryError: CatalogException) {
                if (retryError.statusCode == 401) {
                    AuthLifecycleLog.event("protected_retry_401", refreshed, statusCode = 401)
                }
                throw retryError
            }
        }
    }

    internal suspend fun authenticatedSyncplayRequest(
        current: AuthSession,
        block: suspend (AuthSession) -> JSONObject,
    ): JSONObject {
        val requestSession = currentSessionForRequest(current)
        return try {
            AuthLifecycleLog.firstProtectedRequest(requestSession)
            block(requestSession).also { clearRetryableAuthState(requestSession) }
        } catch (error: SyncplayException) {
            if (error.statusCode != 401) throw error
            AuthLifecycleLog.event("protected_request_401", requestSession, statusCode = 401)
            val refreshed =
                try {
                    refreshAfterUnauthorized(requestSession)
                } catch (refreshError: CatalogException) {
                    throw SyncplayException(
                        refreshError.statusCode,
                        refreshError.message ?: "Authentication refresh failed",
                    )
                } ?: throw error
            try {
                block(refreshed).also { clearRetryableAuthState(refreshed) }
            } catch (retryError: SyncplayException) {
                if (retryError.statusCode == 401) {
                    AuthLifecycleLog.event("protected_retry_401", refreshed, statusCode = 401)
                }
                throw retryError
            }
        }
    }

    private suspend fun currentSessionForRequest(expected: AuthSession): AuthSession {
        val latest =
            (sessionState.first { it !is StoredSessionState.Loading } as? StoredSessionState.Loaded)
                ?.session
        return latest?.takeIf {
            it.serverUrl == expected.serverUrl && it.userId == expected.userId
        } ?: expected
    }

    private fun clearRetryableAuthState(session: AuthSession) {
        val unavailable = _authRefreshState.value as? AuthRefreshState.TemporarilyUnavailable
        if (
            unavailable?.session?.serverUrl == session.serverUrl &&
                unavailable.session.userId == session.userId
        ) {
            _authRefreshState.value = AuthRefreshState.Idle
            AuthLifecycleLog.event("authenticated_request_recovered", session)
        }
    }

    private suspend fun updateAvatarVersionIfCurrent(
        expected: AuthSession,
        avatarVersion: String?,
    ): AuthSession {
        val latest = currentSessionForRequest(expected)
        val updated = latest.copy(avatarVersion = avatarVersion)
        return if (sessionStore.saveSessionIfCurrent(latest, updated)) {
            updated
        } else {
            expected.copy(avatarVersion = avatarVersion)
        }
    }

    private suspend fun clearSessionLocalStateIfCurrent(
        expected: AuthSession,
        reason: String,
    ): Boolean {
        if (sessionStore.clearSessionIfCurrent(expected, reason)) {
            clearSessionLocalState()
            AuthLifecycleLog.event("refresh_rejected_session_cleared", expected, detail = reason)
            return true
        }
        return false
    }

    override suspend fun loadMetadataPreference(): MetadataPreference {
        val current = session.first() ?: error("Authentication required")
        return authenticatedOrchestratorRequest(current) { value ->
                orchestratorApi.fetchMetadataPreference(value.serverUrl, value.token)
            }
            .also { sessionStore.saveMetadataLanguage(it.effectiveLanguage) }
    }

    override suspend fun saveMetadataPreference(language: String?): MetadataPreference {
        val current = session.first() ?: error("Authentication required")
        return authenticatedOrchestratorRequest(current) { value ->
                requireProfileChangesAllowed(value)
                orchestratorApi.setMetadataPreference(value.serverUrl, value.token, language)
            }
            .also {
                sessionStore.saveMetadataLanguage(it.effectiveLanguage)
                invalidateCatalogMetadata()
            }
    }

    override suspend fun clearSession() = clearSession("explicit")

    suspend fun clearSession(reason: String) {
        accountRefreshMutex.withLock {
            clearSessionLocalState()
            sessionStore.clearSession(reason)
            _authRefreshState.value = AuthRefreshState.Idle
        }
    }

    internal suspend fun clearSessionForAccountTransfer(expected: AuthSession) {
        accountRefreshMutex.withLock {
            val current = requireNotNull(session.first())
            check(current.userId == expected.userId && current.serverUrl == expected.serverUrl)
            check(sessionStore.clearSessionIfCurrent(current, "account_transfer_switch"))
            clearSessionLocalState()
            _authRefreshState.value = AuthRefreshState.Idle
        }
    }

    override suspend fun clearSessionIfCurrent(session: AuthSession) {
        accountRefreshMutex.withLock {
            val rejected = _authRefreshState.value as? AuthRefreshState.Rejected
            if (rejected?.session?.token != session.token) return@withLock
            if (sessionStore.clearSessionIfCurrent(rejected.session, "refresh_rejected")) {
                clearSessionLocalState()
            }
        }
    }

    private suspend fun clearSessionLocalState() {
        SyncplaySession.clear()
        homeMutex.withLock { homeCache = null }
        playbackPreferenceMutex.withLock { playbackPreferenceCache = null }
        AudioLyricsCache.clear()
    }

    override suspend fun homeFeatured(session: AuthSession) =
        offline?.localCatalogue(session)?.entries()?.take(8)
            ?: authenticatedCatalogRequest(session) { current -> api.fetchHomeFeatured(current) }

    override suspend fun homeContinueWatching(session: AuthSession) =
        offline?.localCatalogue(session)?.resume()
            ?: authenticatedCatalogRequest(session) { current ->
                api.fetchHomeContinueWatching(current)
            }

    override suspend fun homeNextUp(session: AuthSession) =
        offline?.localCatalogue(session)?.next()
            ?: authenticatedCatalogRequest(session) { current -> api.fetchHomeNextUp(current) }

    override suspend fun homeRecommendations(session: AuthSession) =
        offline?.localCatalogue(session)?.let { emptyList<MediaItem>() }
            ?: authenticatedCatalogRequest(session) { current ->
                api.fetchHomeRecommendations(current)
            }

    override suspend fun homeDerived(session: AuthSession) =
        offline?.localCatalogue(session)?.let {
            DerivedHomeData(
                myList = it.watchlist(),
                favoriteMusic =
                    it.entries(all = true).filter { row ->
                        row.favorite && row.type in listOf("Audio", "MusicAlbum")
                    },
            )
        } ?: authenticatedCatalogRequest(session) { current -> api.fetchHomeDerived(current) }

    override suspend fun homeLibraries(session: AuthSession) =
        offline?.localCatalogue(session)?.libraries()
            ?: authenticatedCatalogRequest(session) { current ->
                api.getLibraries(current, CatalogApi.HOME_REQUEST_TIMEOUT_MILLIS)
            }

    override suspend fun homeLibraryData(session: AuthSession, library: Library) =
        offline?.localCatalogue(session)?.libraryData(library)
            ?: authenticatedCatalogRequest(session) { current ->
                api.fetchHomeLibraryData(current, library, CatalogApi.HOME_REQUEST_TIMEOUT_MILLIS)
            }

    override fun homeLayoutPreferences(session: AuthSession) =
        sessionStore.homeLayoutPreferences(session.serverUrl, session.userId)

    override suspend fun saveHomeLayoutPreferences(
        session: AuthSession,
        preferences: HomeLayoutPreferences,
    ) = sessionStore.cacheHomeLayoutPreferences(session.serverUrl, session.userId, preferences)

    override suspend fun homeLayoutRows(session: AuthSession): List<MediaRow> {
        val continueWatching = homeContinueWatching(session)
        val nextUp = homeNextUp(session)
        val recommendations =
            try {
                homeRecommendations(session)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                emptyList()
            }
        val derived = homeDerived(session)
        val libraries = homeLibraries(session)
        val libraryRows =
            libraries.chunked(3).flatMap { batch ->
                coroutineScope {
                    batch
                        .map { library -> async { homeLibraryData(session, library).rows } }
                        .awaitAll()
                        .flatten()
                }
            }
        return orderedHomeRows(
                listOfNotNull(
                    continueWatching
                        .takeIf { it.isNotEmpty() }
                        ?.let {
                            MediaRow(
                                com.zenstream.zenstreammobile.model.RowTitle.ContinueWatching,
                                items = it,
                                wide = true,
                            )
                        },
                    nextUp
                        .takeIf { it.isNotEmpty() }
                        ?.let {
                            MediaRow(
                                com.zenstream.zenstreammobile.model.RowTitle.NextUp,
                                items = it,
                                wide = true,
                            )
                        },
                    recommendations
                        .takeIf { it.isNotEmpty() }
                        ?.let {
                            MediaRow(
                                com.zenstream.zenstreammobile.model.RowTitle.Recommendations,
                                items = it,
                            )
                        },
                ) + derived.rows() + libraryRows
            )
            .distinctBy(::homeSectionId)
    }

    override suspend fun libraries(session: AuthSession) =
        offline?.localCatalogue(session)?.libraries()
            ?: authenticatedCatalogRequest(session) { current -> api.getLibraries(current) }

    suspend fun library(
        session: AuthSession,
        library: Library,
    ) =
        offline?.localCatalogue(session)?.libraryData(library)
            ?: authenticatedCatalogRequest(session) { current ->
                api.fetchLibraryData(current, library)
            }

    override suspend fun libraryPage(
        session: AuthSession,
        library: Library,
        startIndex: Int,
        limit: Int,
        sort: LibrarySort,
        filters: LibraryFilters,
    ): PagedLibrary =
        offline?.localCatalogue(session)?.page(library, startIndex, limit, sort, filters)
            ?: authenticatedCatalogRequest(session) { current ->
                api.fetchLibraryPage(current, library, startIndex, limit, sort, filters)
            }

    override suspend fun libraryResultCount(
        session: AuthSession,
        library: Library,
        sort: LibrarySort,
        filters: LibraryFilters,
    ): Int =
        offline?.localCatalogue(session)?.page(library, 0, 0, sort, filters)?.totalRecordCount
            ?: authenticatedCatalogRequest(session) { current ->
                api.fetchLibraryPage(
                        current,
                        library,
                        0,
                        1,
                        sort,
                        filters,
                        includeFilterOptions = false,
                    )
                    .totalRecordCount
            }

    override suspend fun search(session: AuthSession, query: String, page: Int) =
        offline?.localCatalogue(session)?.search(query, page, SearchFilter.All)
            ?: authenticatedCatalogRequest(session) { current -> api.search(current, query, page) }

    override suspend fun search(
        session: AuthSession,
        query: String,
        page: Int,
        filter: SearchFilter,
    ) =
        offline?.localCatalogue(session)?.search(query, page, filter)
            ?: authenticatedCatalogRequest(session) { current ->
                api.search(current, query, page, filter)
            }

    override suspend fun favoritesPage(
        session: AuthSession,
        startIndex: Int,
        limit: Int,
        sort: FavoriteSort,
    ) =
        offline?.localCatalogue(session)?.favorites(startIndex, limit, sort)
            ?: authenticatedCatalogRequest(session) { current ->
                api.fetchFavoritesPage(current, startIndex, limit, sort)
            }

    override suspend fun watchlist(session: AuthSession): List<MediaItem> =
        offline?.localCatalogue(session)?.watchlist()
            ?: authenticatedCatalogRequest(session) { current -> api.fetchWatchlist(current) }

    override suspend fun playlists(
        session: AuthSession,
        membershipSourceId: String?,
    ): List<PlaylistSummary> =
        offline?.localCatalogue(session)?.lists()
            ?: authenticatedCatalogRequest(session) { current ->
                api.fetchPlaylists(current, membershipSourceId)
            }

    override suspend fun playlist(
        session: AuthSession,
        playlistId: String,
        page: Int?,
    ): PlaylistData =
        offline?.localCatalogue(session)?.playlist(playlistId)
            ?: authenticatedCatalogRequest(session) { current ->
                api.fetchPlaylist(current, playlistId, page)
            }

    override suspend fun sharedPlaylist(
        session: AuthSession,
        shareToken: String,
        page: Int?,
    ): PlaylistData =
        authenticatedCatalogRequest(session) { current ->
            api.fetchSharedPlaylist(current, shareToken, page)
        }

    override suspend fun createPlaylist(
        session: AuthSession,
        name: String,
        description: String?,
        isPrivate: Boolean,
        entityId: String?,
    ): PlaylistData {
        if (isPrivate && entityId == null) {
            offline?.createPrivatePlaylist(session, name, description)?.let { local ->
                invalidateCatalogState()
                return local
            }
        }
        val result =
            authenticatedCatalogRequest(session) { current ->
                api.createPlaylist(current, name, description, isPrivate, entityId)
            }
        invalidateCatalogState()
        return result
    }

    override suspend fun updatePlaylist(
        session: AuthSession,
        playlistId: String,
        name: String,
        description: String?,
        isPrivate: Boolean,
    ): PlaylistData {
        val runtime = offline
        if (isPrivate && runtime != null) {
            val local =
                runtime.mutateCachedPlaylist(session, playlistId) { profile ->
                    runtime.playlists.updateDetails(profile, playlistId, name, description)
                }
            if (local != null) {
                invalidateCatalogState()
                return requireNotNull(local.data) { "Cached playlist state is unavailable." }
            }
        }
        val result =
            authenticatedCatalogRequest(session) { current ->
                api.updatePlaylist(current, playlistId, name, description, isPrivate)
            }
        invalidateCatalogState()
        return result
    }

    override suspend fun deletePlaylist(session: AuthSession, playlistId: String) {
        val runtime = offline
        if (runtime != null) {
            val local =
                runtime.mutateCachedPlaylist(session, playlistId) { profile ->
                    runtime.playlists.delete(profile, playlistId)
                }
            if (local != null) {
                invalidateCatalogState()
                return
            }
        }
        authenticatedCatalogRequest(session) { current -> api.deletePlaylist(current, playlistId) }
        invalidateCatalogState()
    }

    override suspend fun addPlaylistItems(
        session: AuthSession,
        playlistId: String,
        entityIds: List<String>,
    ): PlaylistData {
        val runtime = offline
        if (runtime != null) {
            val local =
                runtime.mutateCachedPlaylist(
                    session,
                    playlistId,
                    canApply = { profile -> runtime.playlists.canAddTracks(profile, entityIds) },
                ) { profile ->
                    runtime.playlists.addTracks(profile, playlistId, entityIds) > 0
                }
            if (local != null) {
                invalidateCatalogState()
                return requireNotNull(local.data) { "Cached playlist state is unavailable." }
            }
        }
        val result =
            authenticatedCatalogRequest(session) { current ->
                api.addPlaylistItems(current, playlistId, entityIds)
            }
        invalidateCatalogState()
        return result
    }

    override suspend fun removePlaylistEntry(
        session: AuthSession,
        playlistId: String,
        entryId: String,
    ): PlaylistData {
        val runtime = offline
        if (runtime != null) {
            val local =
                runtime.mutateCachedPlaylist(
                    session,
                    playlistId,
                    canApply = {
                        runtime.playlists.trackForEntry(it, playlistId, entryId) != null
                    },
                ) { profile ->
                    val track = runtime.playlists.trackForEntry(profile, playlistId, entryId)
                    track != null && runtime.playlists.removeTrack(profile, playlistId, track)
                }
            if (local != null) {
                invalidateCatalogState()
                return requireNotNull(local.data) { "Cached playlist state is unavailable." }
            }
        }
        val result =
            authenticatedCatalogRequest(session) { current ->
                api.removePlaylistEntry(current, playlistId, entryId)
            }
        invalidateCatalogState()
        return result
    }

    override suspend fun removePlaylistSource(
        session: AuthSession,
        playlistId: String,
        sourceId: String,
    ): PlaylistData {
        val result =
            authenticatedCatalogRequest(session) { current ->
                api.removePlaylistSource(current, playlistId, sourceId)
            }
        invalidateCatalogState()
        return result
    }

    override suspend fun movePlaylistEntry(
        session: AuthSession,
        playlistId: String,
        entryId: String,
        beforeEntryId: String?,
        afterEntryId: String?,
    ): PlaylistData {
        val runtime = offline
        if (runtime != null) {
            val local =
                runtime.mutateCachedPlaylist(
                    session,
                    playlistId,
                    canApply = { profile ->
                        val ids =
                            runtime.playlists.entries(profile, playlistId, 10_000).map {
                                it.entryId
                            }
                        entryId in ids &&
                            (beforeEntryId == null || beforeEntryId in ids) &&
                            (afterEntryId == null || afterEntryId in ids)
                    },
                ) { profile ->
                    runtime.playlists.moveEntry(
                        profile,
                        playlistId,
                        entryId,
                        beforeEntryId,
                        afterEntryId,
                    )
                }
            if (local != null) {
                invalidateCatalogState()
                return requireNotNull(local.data) { "Cached playlist state is unavailable." }
            }
        }
        val result =
            authenticatedCatalogRequest(session) { current ->
                api.movePlaylistEntry(current, playlistId, entryId, beforeEntryId, afterEntryId)
            }
        invalidateCatalogState()
        return result
    }

    override suspend fun reorderPlaylist(
        session: AuthSession,
        playlistId: String,
        entryIds: List<String>,
    ): PlaylistData {
        val runtime = offline
        if (runtime != null) {
            val local =
                runtime.mutateCachedPlaylist(
                    session,
                    playlistId,
                    canApply = { profile ->
                        val current =
                            runtime.playlists.entries(profile, playlistId, 10_000).map {
                                it.entryId
                            }
                        entryIds.size == current.size &&
                            entryIds.distinct().size == entryIds.size &&
                            entryIds.toSet() == current.toSet()
                    },
                ) { profile ->
                    runtime.playlists.reorderEntries(profile, playlistId, entryIds)
                }
            if (local != null) {
                invalidateCatalogState()
                return requireNotNull(local.data) { "Cached playlist state is unavailable." }
            }
        }
        val result =
            authenticatedCatalogRequest(session) { current ->
                api.reorderPlaylist(current, playlistId, entryIds)
            }
        invalidateCatalogState()
        return result
    }

    override suspend fun musicAlbum(session: AuthSession, albumId: String): MusicAlbumData =
        offline?.localCatalogue(session)?.album(albumId)
            ?: authenticatedCatalogRequest(session) { current -> api.musicAlbum(current, albumId) }

    override suspend fun musicArtist(session: AuthSession, artistId: String): MusicArtistData =
        offline?.localCatalogue(session)?.artist(artistId)
            ?: authenticatedCatalogRequest(session) { current ->
                api.musicArtist(current, artistId)
            }

    override suspend fun musicArtistTracks(
        session: AuthSession,
        artistId: String,
    ): List<MediaItem> =
        offline?.localCatalogue(session)?.artist(artistId)?.tracks
            ?: authenticatedCatalogRequest(session) { current ->
                api.musicArtistTracks(current, artistId)
            }

    override suspend fun audioLyrics(session: AuthSession, itemId: String): AudioLyrics? {
        if (offline != null && com.zenstream.zenstreammobile.offline.OfflineRuntime.ENABLED) {
            val policy = offline.connection.state.first { it.initialized }
            val identity = offline.audio.identity(policy.profile, session)
            val profile = identity?.profile
            if (
                profile != null &&
                    offline.database.offline().playable(profile.id, itemId).isNotEmpty()
            ) {
                offline.audio.lyrics(profile.id, itemId)?.let {
                    return it
                }
            }
            if (policy.mode == com.zenstream.zenstreammobile.offline.ConnectionMode.OFFLINE)
                return null
        }
        return AudioLyricsCache.getOrLoad(
            AudioLyricsCacheKey(session.serverUrl, session.userId, itemId)
        ) {
            authenticatedCatalogRequest(session) { current -> api.audioLyrics(current, itemId) }
        }
    }

    override suspend fun recordAudioPlayStart(
        session: AuthSession,
        itemId: String,
        playbackInstanceId: String,
    ) {
        if (
            offline?.submitOnlineMutation(
                session,
                itemId,
                "music_play",
                JSONObject().put("playbackInstanceId", playbackInstanceId),
            ) == true
        ) {
            invalidateCatalogState()
            return
        }
        authenticatedCatalogRequest(session) { current ->
            api.recordAudioPlayStart(current, itemId, playbackInstanceId)
        }
        invalidateCatalogState()
    }

    override suspend fun cachedFavoriteSort(userId: String): FavoriteSort? =
        sessionStore.cachedFavoriteSort(userId)

    override suspend fun saveFavoriteSort(userId: String, sort: FavoriteSort) =
        sessionStore.cacheFavoriteSort(userId, sort)

    override suspend fun cachedLibrarySort(userId: String, libraryId: String): LibrarySort? =
        sessionStore.cachedLibrarySort(userId, libraryId)

    override suspend fun saveLibrarySort(userId: String, libraryId: String, sort: LibrarySort) =
        sessionStore.cacheLibrarySort(userId, libraryId, sort)

    suspend fun detail(session: AuthSession, itemId: String, seasonId: String? = null) =
        offline?.localCatalogue(session)?.detail(itemId, seasonId)
            ?: authenticatedCatalogRequest(session) { current ->
                api.detail(current, itemId, seasonId)
            }

    suspend fun catalogItem(
        session: AuthSession,
        itemId: String,
        requestTimeoutMillis: Long? = null,
    ): MediaItem =
        offline?.localCatalogue(session)?.item(itemId)
            ?: authenticatedCatalogRequest(session) { current ->
                api.catalogItem(current, itemId, requestTimeoutMillis)
            }

    override suspend fun setFavorite(session: AuthSession, itemId: String, favorite: Boolean) {
        if (
            offline?.submitOnlineMutation(
                session,
                itemId,
                if (favorite) "favorite" else "unfavorite",
            ) == true
        ) {
            invalidateCatalogState()
            return
        }
        authenticatedCatalogRequest(session) { current ->
            api.setFavorite(current, itemId, favorite)
        }
        invalidateCatalogState()
    }

    suspend fun setPlayed(session: AuthSession, itemId: String, played: Boolean) {
        if (
            offline?.submitOnlineMutation(
                session,
                itemId,
                if (played) "watched" else "unwatched",
            ) == true
        ) {
            invalidateCatalogState()
            return
        }
        authenticatedCatalogRequest(session) { current -> api.setPlayed(current, itemId, played) }
        invalidateCatalogState()
    }

    suspend fun completePlayback(session: AuthSession, itemId: String, durationSeconds: Double) {
        if (
            offline?.submitOnlineMutation(
                session,
                itemId,
                "complete",
                JSONObject().put("durationSeconds", durationSeconds),
            ) != true
        ) {
            // The progress API enforces automatic watch-history privacy on older servers too.
            authenticatedCatalogRequest(session) { current ->
                api.reportPlayback(current, itemId, durationSeconds, true, null, durationSeconds)
            }
        }
        invalidateCatalogState()
    }

    override suspend fun setFollowing(session: AuthSession, itemId: String, following: Boolean) {
        if (
            offline?.submitOnlineMutation(
                session,
                itemId,
                if (following) "follow" else "unfollow",
            ) == true
        ) {
            invalidateCatalogState()
            return
        }
        authenticatedCatalogRequest(session) { current ->
            api.setFollowing(current, itemId, following)
        }
        invalidateCatalogState()
    }

    override suspend fun calendar(
        session: AuthSession,
        start: Instant,
        end: Instant,
    ): CalendarResponse =
        authenticatedCatalogRequest(session) { current -> api.calendar(current, start, end) }

    override suspend fun setCalendarFollowing(
        session: AuthSession,
        eventId: String,
        following: Boolean,
    ): Boolean {
        val result =
            authenticatedCatalogRequest(session) { current ->
                api.setCalendarFollowing(current, eventId, following)
            }
        invalidateCatalogState()
        return result
    }

    suspend fun notifications(
        session: AuthSession,
        limit: Int = 50,
        cursor: String? = null,
    ) =
        authenticatedCatalogRequest(session) { current ->
            api.notifications(current, limit, cursor)
        }

    suspend fun notificationSummary(session: AuthSession) =
        authenticatedCatalogRequest(session) { current -> api.notificationSummary(current) }

    suspend fun setNotificationRead(
        session: AuthSession,
        notificationId: String,
        read: Boolean,
    ) =
        authenticatedCatalogRequest(session) { current ->
            api.setNotificationRead(current, notificationId, read)
        }

    suspend fun deleteNotification(session: AuthSession, notificationId: String) =
        authenticatedCatalogRequest(session) { current ->
            api.deleteNotification(current, notificationId)
        }

    suspend fun markAllNotificationsRead(session: AuthSession) =
        authenticatedCatalogRequest(session) { current -> api.markAllNotificationsRead(current) }

    suspend fun playback(
        session: AuthSession,
        itemId: String,
        options: PlaybackOptions = PlaybackOptions(),
    ): PlaybackData {
        api.setDeviceId(sessionStore.deviceId())
        return authenticatedCatalogRequest(session) { current ->
            api.playback(current, itemId, options)
        }
    }

    suspend fun resolvePlayback(
        session: AuthSession?,
        itemId: String,
        options: PlaybackOptions = PlaybackOptions(),
        preference: com.zenstream.zenstreammobile.offline.PlaybackSourcePreference =
            com.zenstream.zenstreammobile.offline.PlaybackSourcePreference.PREFER_DOWNLOAD,
        profileId: String? = null,
        assetId: String? = null,
        prepareRemoteOptions: suspend (AuthSession, PlaybackOptions) -> PlaybackOptions =
            { _, value ->
                value
            },
        requiredDownloadSource: com.zenstream.zenstreammobile.offline.DownloadPlaybackSourceMatch? =
            null,
    ): com.zenstream.zenstreammobile.offline.ResolvedPlaybackSource {
        if (offline != null && com.zenstream.zenstreammobile.offline.OfflineRuntime.ENABLED)
            return offline.playbackSources.resolve(
                itemId,
                session,
                options,
                preference,
                profileId,
                assetId,
                prepareRemoteOptions,
                requiredDownloadSource,
            )
        if (
            preference ==
                com.zenstream.zenstreammobile.offline.PlaybackSourcePreference.DOWNLOAD_ONLY
        )
            throw com.zenstream.zenstreammobile.offline.LocalPlaybackUnavailable(
                com.zenstream.zenstreammobile.offline.LocalPlaybackFailure.UNAVAILABLE
            )
        val account =
            session
                ?: throw com.zenstream.zenstreammobile.offline.LocalPlaybackUnavailable(
                    com.zenstream.zenstreammobile.offline.LocalPlaybackFailure
                        .AUTHENTICATION_REQUIRED
                )
        val data = playback(account, itemId, prepareRemoteOptions(account, options))
        return com.zenstream.zenstreammobile.offline.ResolvedPlaybackSource.Remote(
            data,
            playbackUrl(account, itemId, data.source.copy(url = data.url ?: data.source.url)),
        )
    }

    internal suspend fun videoStreamingProfiles(session: AuthSession): Set<String> =
        orchestratorApi.fetchVideoStreamingProfiles(session.serverUrl)

    internal suspend fun audioStreamingProfiles(session: AuthSession): Set<String> =
        orchestratorApi.fetchAudioStreamingProfiles(session.serverUrl)

    suspend fun playbackSource(session: AuthSession, itemId: String) =
        offline?.localCatalogue(session)?.playbackSource(itemId)
            ?: authenticatedCatalogRequest(session) { current ->
                api.playbackSource(current, itemId)
            }

    suspend fun refreshPlaybackAccess(
        session: AuthSession,
        itemId: String,
        sourceId: String,
        playbackSessionId: String? = null,
        playbackAccessMode: String? = null,
        playbackLeaseToken: String? = null,
    ) =
        authenticatedCatalogRequest(session) { current ->
            api.refreshPlaybackAccess(
                current,
                itemId,
                sourceId,
                playbackSessionId,
                playbackAccessMode,
                playbackLeaseToken,
            )
        }

    suspend fun bazarrStatus(session: AuthSession, itemId: String, sourceId: String): BazarrStatus =
        authenticatedCatalogRequest(session) { current ->
            api.bazarrStatus(current, itemId, sourceId)
        }

    suspend fun searchBazarrSubtitles(
        session: AuthSession,
        itemId: String,
        sourceId: String,
    ): BazarrSearchResult =
        authenticatedCatalogRequest(session) { current ->
            api.searchBazarrSubtitles(current, itemId, sourceId)
        }

    suspend fun downloadBazarrSubtitle(
        session: AuthSession,
        itemId: String,
        sourceId: String,
        matchId: String,
    ) =
        authenticatedCatalogRequest(session) { current ->
            api.downloadBazarrSubtitle(current, itemId, sourceId, matchId)
        }

    suspend fun episodeNeighbors(session: AuthSession, item: MediaItem): EpisodeNeighbors =
        authenticatedCatalogRequest(session) { current -> api.episodeNeighbors(current, item) }

    suspend fun cancelPlaybackSession(session: AuthSession, sessionId: String) =
        authenticatedCatalogRequest(session) { current ->
            api.cancelPlaybackSession(current, sessionId)
        }

    internal suspend fun playbackSocketTicket(session: AuthSession): String =
        authenticatedCatalogRequest(session, api::playbackSocketTicket)

    suspend fun heartbeatPlaybackViewer(
        session: AuthSession,
        viewerSessionId: String,
        positionSeconds: Double,
        durationSeconds: Double,
        paused: Boolean,
        workerSessionId: String?,
        commandAcks: List<ViewerCommandAck> = emptyList(),
    ): ViewerHeartbeat {
        api.setDeviceId(sessionStore.deviceId())
        return authenticatedCatalogRequest(session) { current ->
            api.heartbeatPlaybackViewer(
                current,
                viewerSessionId,
                positionSeconds,
                durationSeconds,
                paused,
                workerSessionId,
                commandAcks,
            )
        }
    }

    suspend fun endPlaybackViewer(
        session: AuthSession,
        viewerSessionId: String,
    ): ViewerEnd =
        authenticatedCatalogRequest(session) { current ->
            api.endPlaybackViewer(current, viewerSessionId)
        }

    suspend fun trickplay(session: AuthSession, itemId: String, sourceId: String?) =
        authenticatedCatalogRequest(session) { current -> api.trickplay(current, itemId, sourceId) }

    suspend fun subtitleWebVtt(
        session: AuthSession,
        itemId: String,
        sourceId: String?,
        streamIndex: Int,
    ): String =
        authenticatedCatalogRequest(session) { current ->
            api.subtitleWebVtt(current, itemId, sourceId, streamIndex)
        }

    suspend fun reportPlayback(
        session: AuthSession,
        itemId: String,
        positionSeconds: Double,
        isPaused: Boolean,
        playSessionId: String?,
        durationSeconds: Double? = null,
    ) {
        if (
            offline?.submitOnlineMutation(
                session,
                itemId,
                "checkpoint",
                JSONObject()
                    .put("positionSeconds", positionSeconds)
                    .put("durationSeconds", durationSeconds ?: 0.0),
            ) == true
        ) {
            invalidateHomeCache()
            return
        }
        authenticatedCatalogRequest(session) { current ->
            api.reportPlayback(
                current,
                itemId,
                positionSeconds,
                isPaused,
                playSessionId,
                durationSeconds,
            )
        }
        invalidateHomeCache()
    }

    override suspend fun savePlayerEngine(engine: PlayerEngine) =
        sessionStore.savePlayerEngine(engine)

    override suspend fun saveMpvVideoOutput(output: MpvVideoOutput) =
        sessionStore.saveMpvVideoOutput(output)

    override suspend fun saveMpvVideoProfile(profile: MpvVideoProfile) =
        sessionStore.saveMpvVideoProfile(profile)

    override suspend fun saveMpvVideoScaler(scaler: MpvVideoScaler) =
        sessionStore.saveMpvVideoScaler(scaler)

    suspend fun savePlaybackTimeDisplayMode(mode: PlaybackTimeDisplayMode) =
        sessionStore.savePlaybackTimeDisplayMode(mode)

    override suspend fun saveShowDebugIcon(enabled: Boolean) =
        sessionStore.saveShowDebugIcon(enabled)

    override suspend fun saveAutoplayNextEpisode(enabled: Boolean) =
        sessionStore.saveAutoplayNextEpisode(enabled)

    override suspend fun saveContinueVideoInMiniPlayer(enabled: Boolean) =
        sessionStore.saveContinueVideoInMiniPlayer(enabled)

    override suspend fun saveWifiOnlyStreaming(enabled: Boolean) =
        sessionStore.saveWifiOnlyStreaming(enabled)

    override suspend fun saveMobileMusicQuality(quality: MobileMusicQuality) =
        sessionStore.saveMobileMusicQuality(quality)

    override suspend fun saveMobileVideoQuality(quality: MobileVideoQuality) =
        sessionStore.saveMobileVideoQuality(quality)

    override suspend fun saveMeteredAudioDataSaver(enabled: Boolean) =
        sessionStore.saveMeteredAudioDataSaver(enabled)

    override suspend fun saveNetworkAwareVideoStart(enabled: Boolean) =
        sessionStore.saveNetworkAwareVideoStart(enabled)

    override suspend fun saveAutomaticPictureInPicture(enabled: Boolean) =
        sessionStore.saveAutomaticPictureInPicture(enabled)

    override suspend fun saveCheckForUpdatesOnStartup(enabled: Boolean) =
        sessionStore.saveCheckForUpdatesOnStartup(enabled)

    override suspend fun saveUpdateChannel(channel: UpdateChannel) =
        sessionStore.saveUpdateChannel(channel)

    fun syncplayManager(session: AuthSession): SyncplayManager =
        SyncplaySession.manager(
            session,
            sessionStore,
            SyncplayApi(
                requestAuthenticator = SyncplayRequestAuthenticator(::authenticatedSyncplayRequest)
            ),
        )

    override suspend fun loadSubtitleStyle(): SubtitleStyle {
        return sessionStore.cachedSubtitleStyle() ?: DEFAULT_SUBTITLE_STYLE
    }

    override suspend fun saveSubtitleStyle(style: SubtitleStyle): SubtitleStyle {
        val normalized = normalizeSubtitleStyle(style)
        sessionStore.cacheSubtitleStyle(normalized)
        return normalized
    }

    override suspend fun loadWatchHistoryPreference(): Boolean {
        val current = session.first() ?: error("Authentication required")
        return authenticatedOrchestratorRequest(current) { value ->
                orchestratorApi.fetchWatchHistoryPreference(value.serverUrl, value.token)
            }
            .also { sessionStore.saveWatchHistoryEnabled(it) }
    }

    override suspend fun saveWatchHistoryPreference(enabled: Boolean): Boolean {
        val current = session.first() ?: error("Authentication required")
        return authenticatedOrchestratorRequest(current) { value ->
                requireProfileChangesAllowed(value)
                orchestratorApi.setWatchHistoryPreference(
                    value.serverUrl,
                    value.token,
                    enabled,
                )
            }
            .also { sessionStore.saveWatchHistoryEnabled(it) }
    }

    override suspend fun clearWatchHistory() {
        val current = session.first() ?: error("Authentication required")
        authenticatedOrchestratorRequest(current) { value ->
            requireProfileChangesAllowed(value)
            orchestratorApi.clearWatchHistory(value.serverUrl, value.token)
        }
        invalidateCatalogState()
    }

    internal fun freshPlaybackPreference(session: AuthSession): PlaybackPreference? =
        playbackPreferenceCache
            ?.takeIf {
                it.session == session &&
                    System.currentTimeMillis() - it.timestamp in 0L until 30_000L
            }
            ?.value

    override suspend fun loadPlaybackPreference(): PlaybackPreference =
        playbackPreferenceMutex.withLock {
            val current = session.first() ?: error("Authentication required")
            freshPlaybackPreference(current)?.let {
                return@withLock it
            }
            authenticatedOrchestratorRequest(current) { value ->
                    orchestratorApi.fetchPlaybackPreference(value.serverUrl, value.token)
                }
                .also {
                    playbackPreferenceCache =
                        CachedPlaybackPreference(current, System.currentTimeMillis(), it)
                    runCatching {
                        sessionStore.cachePlaybackPreference(
                            current.serverUrl,
                            current.userId,
                            it,
                        )
                    }
                }
        }

    suspend fun cachedPlaybackPreference(offlineProfileId: String? = null): PlaybackPreference? {
        val profile = offlineProfileId?.let { id ->
            runCatching { offline?.database?.offline()?.profile(id) }.getOrNull()
        }
        val current = session.first()
        val serverUrl = profile?.serverUrl ?: current?.serverUrl ?: return null
        val userId = profile?.account ?: current?.userId ?: return null
        return sessionStore.cachedPlaybackPreference(serverUrl, userId)
    }

    override suspend fun savePlaybackPreference(
        audioLanguage: String?,
        subtitleLanguage: String?,
    ): PlaybackPreference = playbackPreferenceMutex.withLock {
        val current = session.first() ?: error("Authentication required")
        authenticatedOrchestratorRequest(current) { value ->
                requireProfileChangesAllowed(value)
                orchestratorApi.setPlaybackPreference(
                    value.serverUrl,
                    value.token,
                    audioLanguage,
                    subtitleLanguage,
                )
            }
            .also {
                playbackPreferenceCache =
                    CachedPlaybackPreference(current, System.currentTimeMillis(), it)
                runCatching {
                    sessionStore.cachePlaybackPreference(
                        current.serverUrl,
                        current.userId,
                        it,
                    )
                }
            }
    }

    suspend fun home(session: AuthSession, forceRefresh: Boolean = false): HomeData =
        offline?.localCatalogue(session)?.let {
            HomeData(it.entries().take(8), homeLayoutRows(session))
        }
            ?: homeMutex.withLock {
                val cached = homeCache
                if (
                    !forceRefresh &&
                        cached != null &&
                        cached.first > System.currentTimeMillis() - 30_000
                ) {
                    return@withLock cached.second
                }
                authenticatedCatalogRequest(session) { current ->
                        api.fetchHome(current)
                    }
                    .also { homeCache = System.currentTimeMillis() to it }
            }

    private suspend fun invalidateHomeCache() {
        homeMutex.withLock { homeCache = null }
    }

    private suspend fun invalidateCatalogState() {
        homeMutex.withLock {
            homeCache = null
            _catalogRefreshRevision.value += 1
        }
        playbackPreferenceMutex.withLock { playbackPreferenceCache = null }
    }

    private suspend fun invalidateCatalogMetadata() {
        homeMutex.withLock {
            homeCache = null
            _catalogRefreshRevision.value += 1
        }
        playbackPreferenceMutex.withLock { playbackPreferenceCache = null }
    }
}
