@file:Suppress("UnsafeOptInUsageError")

package com.zenstream.zenstreammobile.ui.navigation

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.composables.icons.lucide.R as LucideR
import com.zenstream.zenstreammobile.BuildConfig
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.audio.AudioCommandResult
import com.zenstream.zenstreammobile.audio.AudioPlayerCoordinator
import com.zenstream.zenstreammobile.data.AppUpdate
import com.zenstream.zenstreammobile.data.AuthLifecycleLog
import com.zenstream.zenstreammobile.data.CatalogRepository
import com.zenstream.zenstreammobile.data.LocalNetworkPermissionStatus
import com.zenstream.zenstreammobile.data.NativeAppDeepLink
import com.zenstream.zenstreammobile.data.NativeAppDestination
import com.zenstream.zenstreammobile.data.SyncplayManager
import com.zenstream.zenstreammobile.data.canUseServerWithLocalNetworkPermission
import com.zenstream.zenstreammobile.data.initialLocalNetworkPermissionStatus
import com.zenstream.zenstreammobile.data.resolvedLocalNetworkPermissionStatus
import com.zenstream.zenstreammobile.data.runSyncplayAction
import com.zenstream.zenstreammobile.data.sameNativeAppServer
import com.zenstream.zenstreammobile.data.serverRequiresLocalNetworkPermission
import com.zenstream.zenstreammobile.launchPlayback
import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.model.MediaItem
import com.zenstream.zenstreammobile.model.SyncplayGroup
import com.zenstream.zenstreammobile.model.mediaItemId
import com.zenstream.zenstreammobile.offline.Availability
import com.zenstream.zenstreammobile.offline.ServerAvailability
import com.zenstream.zenstreammobile.offline.reconnect
import com.zenstream.zenstreammobile.ui.AppUiState
import com.zenstream.zenstreammobile.ui.AppUpdateCheckStatus
import com.zenstream.zenstreammobile.ui.AppViewModel
import com.zenstream.zenstreammobile.ui.NotificationsViewModel
import com.zenstream.zenstreammobile.ui.components.AppAlertDialog
import com.zenstream.zenstreammobile.ui.components.AppOverlayTheme
import com.zenstream.zenstreammobile.ui.components.IllustratedStatus
import com.zenstream.zenstreammobile.ui.components.PrimaryDialogButton
import com.zenstream.zenstreammobile.ui.components.SecondaryDialogButton
import com.zenstream.zenstreammobile.ui.components.SyncplayToastNotifications
import com.zenstream.zenstreammobile.ui.components.ToastHost
import com.zenstream.zenstreammobile.ui.components.UserAvatar
import com.zenstream.zenstreammobile.ui.components.rememberToastHostState
import com.zenstream.zenstreammobile.ui.detailShareUrl
import com.zenstream.zenstreammobile.ui.screens.AudioMiniPlayer
import com.zenstream.zenstreammobile.ui.screens.DetailScreen
import com.zenstream.zenstreammobile.ui.screens.FavoritesScreen
import com.zenstream.zenstreammobile.ui.screens.HomeScreen
import com.zenstream.zenstreammobile.ui.screens.LibraryScreen
import com.zenstream.zenstreammobile.ui.screens.LoginScreen
import com.zenstream.zenstreammobile.ui.screens.MusicAlbumScreen
import com.zenstream.zenstreammobile.ui.screens.MusicArtistScreen
import com.zenstream.zenstreammobile.ui.screens.MyPageScreen
import com.zenstream.zenstreammobile.ui.screens.NotificationDestination
import com.zenstream.zenstreammobile.ui.screens.NotificationsScreen
import com.zenstream.zenstreammobile.ui.screens.NowPlayingScreen
import com.zenstream.zenstreammobile.ui.screens.PlaylistLibraryContent
import com.zenstream.zenstreammobile.ui.screens.SearchOverlayScreen
import com.zenstream.zenstreammobile.ui.screens.ServerSetupScreen
import com.zenstream.zenstreammobile.ui.screens.SyncplayGroupMenu
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val HOME = "home"
private const val SEARCH = "search"
private const val LIBRARY = "library"
private const val FAVORITES = "favorites"
private const val MYPAGE = "my-page"
private const val NOTIFICATIONS = "notifications"
private const val DETAIL = "detail/{itemId}"
private const val ALBUM = "album/{albumId}?trackId={trackId}"
private const val PLAYLIST = "playlist/{playlistId}"
private const val ARTIST = "artist/{artistId}"
private const val NOW_PLAYING = "now-playing"

internal fun shouldShowMainSearchAction(route: String): Boolean =
    route == HOME || route == FAVORITES || route == LIBRARY

internal fun shouldKeepMainBottomBarVisible(route: String): Boolean = route == MYPAGE

internal fun shouldResetMyPageNavigationOnRouteChange(
    previousRoute: String,
    currentRoute: String,
): Boolean = previousRoute == MYPAGE && currentRoute != MYPAGE

internal fun shouldResetMyPageNavigationOnReselection(
    currentRoute: String,
    selectedRoute: String,
): Boolean = currentRoute == MYPAGE && selectedRoute == MYPAGE

@Composable
fun ZenStreamApp(
    appState: AppUiState,
    repository: CatalogRepository,
    appViewModel: AppViewModel,
    localNetworkPermissionGranted: Boolean = true,
    onRequestLocalNetworkPermission: ((Boolean) -> Unit) -> Unit = { result -> result(true) },
    onOpenLocalNetworkSettings: () -> Unit = {},
    onPickAvatar: () -> Unit = {},
    avatarPickerResult: Uri? = null,
    onAvatarPickerResultConsumed: () -> Unit = {},
    startupInProgress: Boolean = false,
    onStartupDestinationReady: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val offline = repository.offline
    var localSession: AuthSession? = null
    val offlineConnection by
        offline?.connection?.state?.collectAsStateWithLifecycle()
            ?: remember {
                mutableStateOf<com.zenstream.zenstreammobile.offline.ConnectionState?>(null)
            }
    val offlineProfiles by
        offline
            ?.database
            ?.offline()
            ?.profiles()
            ?.collectAsStateWithLifecycle(initialValue = emptyList())
            ?: remember {
                mutableStateOf(emptyList<com.zenstream.zenstreammobile.offline.OfflineProfile>())
            }

    // Retained downloads render first; automatic authentication may restore independently.
    LaunchedEffect(appState.serverUrl, offlineConnection?.mode, localNetworkPermissionGranted) {
        if (
            offline != null &&
                com.zenstream.zenstreammobile.offline.OfflineRuntime.ENABLED &&
                offlineConnection?.mode ==
                    com.zenstream.zenstreammobile.offline.ConnectionMode.AUTOMATIC &&
                localNetworkPermissionGranted
        )
            appState.serverUrl?.let { appViewModel.onServerNetworkAccessReady(it) }
    }
    if (offline != null && com.zenstream.zenstreammobile.offline.OfflineRuntime.ENABLED) {
        if (offlineConnection?.initialized != true) {
            if (startupInProgress) SideEffect { onStartupDestinationReady(false) }
            LoadingScreen(showIndicator = !startupInProgress)
            return
        }
        val state = requireNotNull(offlineConnection)
        val retained =
            com.zenstream.zenstreammobile.offline.retainedForLibrary(
                offlineProfiles,
                state.profile,
                appState.session?.serverUrl ?: appState.serverUrl,
                appState.session?.userId,
            )
        val unavailable =
            appState.showAuthRecovery ||
                appState.authState.phase ==
                    com.zenstream.zenstreammobile.data.AuthPhase.TEMPORARILY_UNAVAILABLE
        val automatic = state.mode == com.zenstream.zenstreammobile.offline.ConnectionMode.AUTOMATIC
        val denied =
            appState.showLogin ||
                appState.showSetup ||
                state.authentication ==
                    com.zenstream.zenstreammobile.offline.OnlineAuthentication.NEEDS_SIGN_IN
        val unreachable =
            state.reachability ==
                com.zenstream.zenstreammobile.offline.ServerReachability.UNREACHABLE
        val scope = rememberCoroutineScope()
        var prompt by remember(retained?.id, automatic, denied) { mutableStateOf(false) }
        var dismissed by remember(retained?.id, automatic, denied) { mutableStateOf(false) }
        LaunchedEffect(
            retained?.id,
            automatic,
            denied,
            localNetworkPermissionGranted,
            unreachable,
            unavailable,
        ) {
            if (
                retained == null ||
                    denied ||
                    (!localNetworkPermissionGranted &&
                        serverRequiresLocalNetworkPermission(retained.serverUrl))
            )
                return@LaunchedEffect
            if (!automatic) {
                while (true) {
                    offline.connection.noteAvailability(
                        ServerAvailability.check(retained.serverUrl),
                        background = true,
                    )
                    kotlinx.coroutines.delay(60000)
                }
            }
            if (!unreachable && !unavailable) {
                prompt = false
                dismissed = false
                return@LaunchedEffect
            }
            var misses = 0
            while (true) {
                kotlinx.coroutines.delay(if (misses < 2) 4000L else 30000L)
                when (ServerAvailability.check(retained.serverUrl)) {
                    Availability.UNAVAILABLE -> {
                        misses++
                        if (
                            com.zenstream.zenstreammobile.offline.requiresOfflineChoice(
                                misses,
                                dismissed,
                            )
                        )
                            prompt = true
                    }
                    Availability.AVAILABLE -> {
                        prompt = false
                        if (unavailable) appViewModel.retryAuthentication()
                        else offline.connection.report(retained.serverUrl, 200, null)
                        return@LaunchedEffect
                    }
                    else -> {
                        prompt = false
                        return@LaunchedEffect
                    }
                }
            }
        }
        if (prompt && automatic && retained != null && !denied) {
            AppAlertDialog(
                onDismissRequest = {
                    prompt = false
                    dismissed = true
                },
                title = { Text(stringResource(R.string.offline_unreachable_label)) },
                text = { Text(stringResource(R.string.offline_server_unavailable)) },
                confirmButton = {
                    PrimaryDialogButton(
                        onClick = {
                            prompt = false
                            dismissed = true
                            appViewModel.retryAuthentication()
                        }
                    ) {
                        Text(stringResource(R.string.retry))
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            scope.launch {
                                offline.connection.selectProfile(retained.id)
                                offline.connection.setMode(
                                    com.zenstream.zenstreammobile.offline.ConnectionMode.OFFLINE
                                )
                            }
                        }
                    ) {
                        Text(stringResource(R.string.offline_choose_local))
                    }
                },
            )
        }
        if (!automatic && !denied && retained != null && !retained.deletePending) {
            val stored by
                offline.sessionStore.session.collectAsStateWithLifecycle(initialValue = null)
            localSession =
                (appState.session ?: stored)?.takeIf {
                    it.serverUrl == retained.serverUrl && it.userId == retained.account
                }
        }
    }
    val activeServerUrl = appState.session?.serverUrl ?: appState.serverUrl
    val shouldGateServerAccess =
        appState.showMain || appState.showLogin || appState.showAuthRecovery
    var localNetworkPermissionStatus by
        remember(activeServerUrl) {
            mutableStateOf(initialLocalNetworkPermissionStatus(activeServerUrl))
        }
    LaunchedEffect(activeServerUrl) {
        localNetworkPermissionStatus =
            resolvedLocalNetworkPermissionStatus(
                activeServerUrl?.let { serverRequiresLocalNetworkPermission(it) } == true
            )
    }
    val canUseActiveServer =
        localSession != null ||
            canUseServerWithLocalNetworkPermission(
                localNetworkPermissionStatus,
                localNetworkPermissionGranted,
            )

    val showLocalNetworkPermission =
        localSession == null &&
            shouldGateServerAccess &&
            localNetworkPermissionStatus == LocalNetworkPermissionStatus.REQUIRED &&
            !localNetworkPermissionGranted
    if (startupInProgress) {
        val destinationReady =
            localSession != null ||
                appState.showSetup ||
                (shouldGateServerAccess && (canUseActiveServer || showLocalNetworkPermission))
        SideEffect { onStartupDestinationReady(destinationReady) }
    }

    when {
        appState.loading && localSession == null ->
            LoadingScreen(showIndicator = !startupInProgress)
        appState.showSetup ->
            ServerSetupScreen(
                initialServerUrl =
                    appState.pendingDeepLink?.serverUrl
                        ?: appState.pendingServerUrl
                        ?: appState.serverUrl,
                localNetworkPermissionGranted = localNetworkPermissionGranted,
                onRequestLocalNetworkPermission = onRequestLocalNetworkPermission,
                onOpenAppSettings = onOpenLocalNetworkSettings,
                onCancel = if (appState.editingServer) appViewModel::cancelServerEdit else null,
                onConfigured = appViewModel::configureServer,
            )

        appState.showAuthRecovery && localSession == null ->
            if (canUseActiveServer) {
                AuthRestoreUnavailableScreen(
                    onRetry = appViewModel::retryAuthentication,
                    onUseSignIn = appViewModel::useSignInInstead,
                )
            } else {
                LoadingScreen(showIndicator = !startupInProgress)
            }

        appState.showLogin ->
            if (canUseActiveServer) {
                LoginScreen(repository, appViewModel::changeServer)
            } else {
                LoadingScreen(showIndicator = !startupInProgress)
            }

        appState.showMain || localSession != null -> {
            if (canUseActiveServer) {
                MainScaffold(
                    repository = repository,
                    session = requireNotNull(localSession ?: appState.session),
                    onReconnect = { appViewModel.retryAuthentication() },
                    appUpdateCheckStatus = appState.appUpdateCheckStatus,
                    onCheckForUpdates = appViewModel::checkForUpdatesManually,
                    pendingDeepLink = appState.pendingDeepLink,
                    onNativeAppLinkConsumed = appViewModel::consumeNativeAppLink,
                    onLogout = appViewModel::logout,
                    onPasswordChanged = appViewModel::passwordChanged,
                    onPickAvatar = onPickAvatar,
                    avatarPickerResult = avatarPickerResult,
                    onAvatarPickerResultConsumed = onAvatarPickerResultConsumed,
                )
            } else {
                LoadingScreen(showIndicator = !startupInProgress)
            }
        }
        else -> LoadingScreen(showIndicator = !startupInProgress)
    }

    LaunchedEffect(
        appState.showMain,
        activeServerUrl,
        localNetworkPermissionStatus,
        localNetworkPermissionGranted,
    ) {
        if (appState.showMain && canUseActiveServer && activeServerUrl != null) {
            appViewModel.onServerNetworkAccessReady(activeServerUrl)
        }
    }

    LaunchedEffect(appState.showLogin) {
        if (appState.showLogin) AuthLifecycleLog.event("navigation_login", appState.session)
    }

    // Dialogs use their own windows and must appear after the branded surface leaves.
    if (startupInProgress) return

    appState.availableUpdate?.let { update ->
        UpdateAvailableDialog(
            update = update,
            onDismiss = appViewModel::dismissAvailableUpdate,
            onOpenPage = { url -> openReleasePage(context, url) },
        )
    }

    if (!shouldGateServerAccess || canUseActiveServer) {
        appState.serverSwitchRequest?.let { request ->
            AppAlertDialog(
                onDismissRequest = appViewModel::cancelNativeAppServerSwitch,
                title = { Text(stringResource(R.string.native_app_switch_title)) },
                text = {
                    Text(stringResource(R.string.native_app_switch_message, request.serverUrl))
                },
                confirmButton = {
                    PrimaryDialogButton(onClick = appViewModel::confirmNativeAppServerSwitch) {
                        Text(stringResource(R.string.native_app_switch_confirm))
                    }
                },
                dismissButton = {
                    SecondaryDialogButton(onClick = appViewModel::cancelNativeAppServerSwitch) {
                        Text(stringResource(R.string.cancel))
                    }
                },
            )
        }
    }

    if (showLocalNetworkPermission) {
        LocalNetworkPermissionDialog(
            onRequestPermission = { onRequestLocalNetworkPermission {} },
            onOpenSettings = onOpenLocalNetworkSettings,
        )
    }
}

@Composable
private fun LocalNetworkPermissionDialog(
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    AppAlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.local_network_permission_required_title)) },
        text = { Text(stringResource(R.string.local_network_permission_required_message)) },
        confirmButton = {
            PrimaryDialogButton(onClick = onRequestPermission) {
                Text(stringResource(R.string.local_network_permission_allow))
            }
        },
        dismissButton = {
            SecondaryDialogButton(onClick = onOpenSettings) {
                Text(stringResource(R.string.local_network_permission_open_settings))
            }
        },
    )
}

internal fun openReleasePage(context: Context, url: String): Boolean {
    val intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    return runCatching { context.startActivity(intent) }.isSuccess
}

@Composable
internal fun UpdateAvailableDialog(
    update: AppUpdate,
    onDismiss: () -> Unit,
    onOpenPage: (String) -> Boolean,
) {
    var browserUnavailable by remember(update) { mutableStateOf(false) }

    fun reportOpen(opened: Boolean) {
        if (opened) onDismiss() else browserUnavailable = true
    }

    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.update_available_title)) },
        text = {
            Column {
                Text(stringResource(R.string.update_available_message, update.version))
                Text(stringResource(R.string.settings_version_value, BuildConfig.ZENSTREAM_VERSION))
                if (browserUnavailable) {
                    Spacer(Modifier.size(8.dp))
                    Text(
                        text = stringResource(R.string.update_browser_unavailable),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            PrimaryDialogButton(
                onClick = {
                    reportOpen(onOpenPage(update.releaseNotesUrl) || onOpenPage(update.releaseUrl))
                }
            ) {
                Text(stringResource(R.string.update_open_release))
            }
        },
        dismissButton = {
            SecondaryDialogButton(onClick = onDismiss) {
                Text(stringResource(R.string.update_not_now))
            }
            SecondaryDialogButton(onClick = { reportOpen(onOpenPage(update.releaseUrl)) }) {
                Text(stringResource(R.string.update_open_github))
            }
        },
    )
}

@Composable
private fun LoadingScreen(showIndicator: Boolean) {
    if (!showIndicator) return
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun AuthRestoreUnavailableScreen(
    onRetry: () -> Unit,
    onUseSignIn: () -> Unit,
) {
    IllustratedStatus(
        title = stringResource(R.string.status_session_unavailable),
        detail = stringResource(R.string.auth_restore_unavailable),
        modifier = Modifier.fillMaxSize(),
        onRetry = onRetry,
        actions = {
            com.zenstream.zenstreammobile.offline.LocalDownloadUi.current?.let { downloads ->
                TextButton(onClick = downloads.openDownloads) {
                    Text(stringResource(R.string.offline_downloads))
                }
            }
            TextButton(onClick = onUseSignIn) {
                Text(stringResource(R.string.auth_use_sign_in))
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun MainScaffold(
    onReconnect: () -> Unit,
    repository: CatalogRepository,
    session: AuthSession,
    appUpdateCheckStatus: AppUpdateCheckStatus,
    onCheckForUpdates: () -> Unit,
    pendingDeepLink: NativeAppDeepLink?,
    onNativeAppLinkConsumed: () -> Unit,
    onLogout: (keepDownloadsLocked: Boolean) -> Unit,
    onPasswordChanged: () -> Unit,
    onPickAvatar: () -> Unit,
    avatarPickerResult: Uri?,
    onAvatarPickerResultConsumed: () -> Unit,
) {
    val context = LocalContext.current
    val playbackHost = androidx.activity.compose.LocalActivity.current ?: context
    val audio =
        remember(session.serverUrl, session.userId) { AudioPlayerCoordinator(context, session) }
    val audioState by audio.state.collectAsStateWithLifecycle()
    DisposableEffect(audio) {
        onDispose { audio.release() }
    }
    val syncplay =
        remember(session.serverUrl, session.userId) { repository.syncplayManager(session) }
    LaunchedEffect(syncplay, session.token) { syncplay.updateSession(session) }
    val syncplayState by syncplay.state.collectAsStateWithLifecycle()
    val notificationsViewModel: NotificationsViewModel =
        viewModel(
            key = "notifications-${session.serverUrl}-${session.userId}",
            factory = NotificationsViewModel.Factory(repository, session),
        )
    val notificationsState by notificationsViewModel.uiState.collectAsStateWithLifecycle()
    val toast = rememberToastHostState()
    val queueSnackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val videoHandoffError = stringResource(R.string.audio_video_handoff_failed)
    val linkCopiedMessage = stringResource(R.string.link_copied)
    val copyLinkFailedMessage = stringResource(R.string.copy_link_failed)
    val copyShareLinkLabel = stringResource(R.string.copy_share_link)
    val shareLinkUnavailableMessage = stringResource(R.string.share_link_unavailable)
    val copyShareLink: (String) -> Unit = { path ->
        scope.launch {
            val publicWebUrl =
                try {
                    repository.fetchPublicWebUrl(session)
                } catch (error: kotlinx.coroutines.CancellationException) {
                    throw error
                } catch (_: Throwable) {
                    queueSnackbarHostState.showSnackbar(copyLinkFailedMessage)
                    return@launch
                }
            val shareUrl = detailShareUrl(publicWebUrl, path)
            if (shareUrl == null) {
                queueSnackbarHostState.showSnackbar(shareLinkUnavailableMessage)
                return@launch
            }
            try {
                val clipboard =
                    context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        ?: error("Clipboard service is unavailable")
                clipboard.setPrimaryClip(
                    ClipData.newPlainText(
                        copyShareLinkLabel,
                        shareUrl,
                    )
                )
                queueSnackbarHostState.showSnackbar(linkCopiedMessage)
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Throwable) {
                queueSnackbarHostState.showSnackbar(copyLinkFailedMessage)
            }
        }
    }
    val onAudioFavorite: (MediaItem) -> Unit = { item ->
        val favorite = !item.favorite
        audio.updateFavorite(item.id, favorite)
        scope.launch {
            try {
                repository.setFavorite(session, item.id, favorite)
            } catch (error: kotlinx.coroutines.CancellationException) {
                audio.updateFavorite(item.id, !favorite)
                throw error
            } catch (error: Throwable) {
                if (
                    error is com.zenstream.zenstreammobile.data.CatalogException &&
                        error.statusCode == 401
                ) {
                    repository.clearSessionIfCurrent(session)
                }
                audio.updateFavorite(item.id, !favorite)
            }
        }
    }
    val navController = rememberNavController()
    LaunchedEffect(pendingDeepLink, session.serverUrl, session.userId) {
        val link = pendingDeepLink ?: return@LaunchedEffect
        if (!sameNativeAppServer(session.serverUrl, link.serverUrl)) {
            return@LaunchedEffect
        }
        navigateToNativeAppLink(navController, link)
        onNativeAppLinkConsumed()
    }
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = routeName(backStackEntry?.destination?.route) ?: HOME
    val mainRoute =
        if (currentRoute == SEARCH) {
            routeName(navController.previousBackStackEntry?.destination?.route) ?: HOME
        } else {
            currentRoute
        }
    val density = LocalDensity.current
    val playbackFollower = remember(syncplay) { SyncplayPlaybackFollower() }
    SyncplayPlaybackNavigationEffect(
        follower = playbackFollower,
        state = syncplayState,
        currentState = { syncplay.state.value },
        pauseAudio = { audio.pauseForVideoAndDetach() == AudioCommandResult.Applied },
        openPlayer = { itemId -> launchPlayback(playbackHost, itemId, "") },
        onHandoffFailed = { queueSnackbarHostState.showSnackbar(videoHandoffError) },
    )
    val bottomBarVisibility =
        remember(density) {
            ScrollVisibilityController(
                hideDistance = with(density) { HIDE_DISTANCE_DP.dp.toPx() },
                revealDistance = with(density) { REVEAL_DISTANCE_DP.dp.toPx() },
            )
        }
    val topBarVisibility =
        remember(density) {
            ScrollVisibilityController(
                hideDistance = with(density) { HIDE_DISTANCE_DP.dp.toPx() },
                revealDistance = with(density) { REVEAL_DISTANCE_DP.dp.toPx() },
            )
        }
    var bottomBarVisibilityFraction by remember { mutableStateOf(1f) }
    val topBarFractions = remember { mutableStateMapOf<String, Float>() }
    val activeRoute by rememberUpdatedState(mainRoute)
    var contentScrollable by remember { mutableStateOf(false) }
    var homeScrolled by remember { mutableStateOf(false) }
    var bottomOverlayHeightPx by remember { mutableStateOf(0) }
    var myPageNavigationResetKey by remember { mutableStateOf(0) }
    var lastMainRoute by remember { mutableStateOf(mainRoute) }
    val onContentScrollabilityChanged: (Boolean) -> Unit = remember {
        { isScrollable -> contentScrollable = isScrollable }
    }
    val scrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                bottomBarVisibilityFraction =
                    bottomBarVisibility.onNestedScroll(
                        consumedY = consumed.y,
                        availableY = available.y,
                        isScrollable = contentScrollable,
                    )
                topBarFractions[activeRoute] =
                    topBarVisibility.onNestedScroll(
                        consumedY = consumed.y,
                        availableY = available.y,
                        isScrollable = contentScrollable,
                    )
                return Offset.Zero
            }
        }
    }

    LaunchedEffect(mainRoute) {
        if (shouldResetMyPageNavigationOnRouteChange(lastMainRoute, mainRoute)) {
            myPageNavigationResetKey += 1
        }
        lastMainRoute = mainRoute
        contentScrollable = false
        bottomBarVisibilityFraction = bottomBarVisibility.resetForRoute()
        topBarFractions[mainRoute] = topBarVisibility.resetForRoute()
        if (mainRoute == NOTIFICATIONS) notificationsViewModel.refresh(markOnOpen = true)
    }
    LaunchedEffect(session.serverUrl, session.userId) {
        if (mainRoute != NOTIFICATIONS) notificationsViewModel.refresh()
    }

    val detailRoute =
        mainRoute in
            setOf(
                DETAIL.substringBefore("/"),
                ALBUM.substringBefore("/"),
                PLAYLIST.substringBefore("/"),
                ARTIST.substringBefore("/"),
                NOW_PLAYING,
            )
    val miniPlayerUsesNavigationInset =
        detailRoute || mainRoute == NOTIFICATIONS || currentRoute == SEARCH

    val modeState by
        repository.offline?.connection?.state?.collectAsStateWithLifecycle()
            ?: remember {
                mutableStateOf<com.zenstream.zenstreammobile.offline.ConnectionState?>(null)
            }
    val tabTopBar: @Composable (String) -> Unit = { route ->
        val content: @Composable () -> Unit = {
            MainTopBar(
                containerColor =
                    if (route == HOME) Color.Transparent else MaterialTheme.colorScheme.background,
                windowInsets = WindowInsets(0, 0, 0, 0),
                syncplay = syncplay,
                session = session,
                connectionAction = {
                    val runtime = repository.offline
                    if (runtime != null && modeState?.profile != null) {
                        val local =
                            modeState?.mode ==
                                com.zenstream.zenstreammobile.offline.ConnectionMode.OFFLINE
                        val label =
                            when (modeState?.availability) {
                                Availability.AVAILABLE -> R.string.offline_server_ready
                                Availability.SIGN_IN -> R.string.offline_sign_in_manage
                                Availability.WRONG_SERVER -> R.string.offline_wrong_server
                                Availability.UNAVAILABLE,
                                Availability.CERTIFICATE -> R.string.offline_unreachable_label
                                else -> R.string.offline_mode_label
                            }
                        var menu by remember { mutableStateOf(false) }
                        androidx.compose.foundation.layout.Box {
                            IconButton(onClick = { menu = true }) {
                                Icon(
                                    painterResource(
                                        if (local) LucideR.drawable.lucide_ic_wifi_off
                                        else LucideR.drawable.lucide_ic_wifi
                                    ),
                                    stringResource(
                                        if (local) label else R.string.offline_choose_local
                                    ),
                                )
                            }
                            androidx.compose.material3.DropdownMenu(
                                expanded = menu,
                                onDismissRequest = { menu = false },
                            ) {
                                if (local)
                                    androidx.compose.material3.DropdownMenuItem(
                                        text = { Text(stringResource(label)) },
                                        enabled = false,
                                        onClick = {},
                                    )
                                androidx.compose.material3.DropdownMenuItem(
                                    text = {
                                        Text(
                                            stringResource(
                                                if (local) R.string.offline_go_online
                                                else R.string.offline_choose_local
                                            )
                                        )
                                    },
                                    onClick = {
                                        scope.launch {
                                            if (local) {
                                                if (runtime.reconnect()) {
                                                    menu = false
                                                    onReconnect()
                                                }
                                            } else {
                                                menu = false
                                                runtime.connection.setMode(
                                                    com.zenstream.zenstreammobile.offline
                                                        .ConnectionMode
                                                        .OFFLINE
                                                )
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                },
                showSearchAction = shouldShowMainSearchAction(route),
                onSearch = { navigateToSearch(navController) },
                unreadCount = notificationsState.unreadCount,
                onNotifications = {
                    navController.navigate(NOTIFICATIONS) { launchSingleTop = true }
                },
                onReturnToView = { group ->
                    group.mediaItemId()?.let { itemId ->
                        scope.launch {
                            if (audio.pauseForVideoAndDetach() == AudioCommandResult.Applied) {
                                launchPlayback(playbackHost, itemId, "")
                            } else {
                                queueSnackbarHostState.showSnackbar(videoHandoffError)
                            }
                        }
                    }
                },
            )
        }
        if (route == HOME) {
            HomeTopBarSlot(
                scrolled = homeScrolled,
                visibilityFraction = topBarFractions[route] ?: 1f,
                modifier = Modifier.fillMaxWidth(),
                content = content,
            )
        } else {
            StatusBarAwareTopBarSlot(
                visibilityFraction = topBarFractions[route] ?: 1f,
                modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background),
                content = content,
            )
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Player and navigation chrome remain in the transparent overlay below.
        Scaffold(containerColor = Color.Transparent) { padding ->
            val bottomOverlayHeight = with(density) { bottomOverlayHeightPx.toDp() }
            Box(modifier = Modifier.fillMaxSize()) {
                CompositionLocalProvider(LocalBottomOverlayHeight provides bottomOverlayHeight) {
                    MainRouteNavHost(
                        navController = navController,
                        modifier = Modifier.fillMaxSize().nestedScroll(scrollConnection),
                    ) {
                        composable(HOME) {
                            MainTabChromeScaffold(topBar = { tabTopBar(HOME) }) { tabPadding ->
                                HomeScreen(
                                    repository,
                                    session,
                                    tabPadding,
                                    bottomContentPadding = bottomOverlayHeight + 20.dp,
                                    onItemClick = { item -> navigateToMedia(navController, item) },
                                    onScrollabilityChanged = onContentScrollabilityChanged,
                                    onHomeScrolledChanged = { homeScrolled = it },
                                )
                            }
                        }
                        composable(SEARCH) {
                            AppOverlayTheme {
                                SearchOverlayScreen(
                                    repository = repository,
                                    session = session,
                                    currentRoute = mainRoute,
                                    onDestinationClick = { route ->
                                        if (
                                            shouldResetMyPageNavigationOnReselection(
                                                mainRoute,
                                                route,
                                            )
                                        ) {
                                            myPageNavigationResetKey += 1
                                        }
                                        navigateToMainDestination(navController, route)
                                    },
                                    onDismiss = { navController.popBackStack() },
                                    onItemClick = { item ->
                                        navigateToMedia(navController, item)
                                    },
                                )
                            }
                        }
                        composable(LIBRARY) {
                            MainTabChromeScaffold(topBar = { tabTopBar(LIBRARY) }) { tabPadding ->
                                LibraryScreen(
                                    repository = repository,
                                    session = session,
                                    padding = tabPadding,
                                    onItemClick = { item -> navigateToMedia(navController, item) },
                                    onScrollabilityChanged = onContentScrollabilityChanged,
                                )
                            }
                        }
                        composable(FAVORITES) {
                            MainTabChromeScaffold(topBar = { tabTopBar(FAVORITES) }) { tabPadding ->
                                FavoritesScreen(
                                    repository = repository,
                                    session = session,
                                    padding = tabPadding,
                                    onItemClick = { item -> navigateToMedia(navController, item) },
                                    onPlayTracks = { tracks, index, shuffle, preserveSelectedFirst
                                        ->
                                        audio.playPlaylistTracks(
                                            tracks,
                                            index,
                                            shuffle = shuffle ?: audioState.shuffle,
                                            preserveSelectedFirst = preserveSelectedFirst,
                                        )
                                    },
                                    onScrollabilityChanged = onContentScrollabilityChanged,
                                    onOpenPlaylist = { playlistId ->
                                        navigateToPlaylist(navController, playlistId)
                                    },
                                )
                            }
                        }
                        composable(
                            PLAYLIST,
                            arguments =
                                listOf(navArgument("playlistId") { type = NavType.StringType }),
                        ) { entry ->
                            val playlistId =
                                Uri.decode(entry.arguments?.getString("playlistId").orEmpty())
                            PlaylistLibraryContent(
                                repository = repository,
                                session = session,
                                onPlayTracks = { tracks, index, shuffle, preserveSelectedFirst ->
                                    audio.playPlaylistTracks(
                                        tracks,
                                        index,
                                        shuffle = shuffle ?: audioState.shuffle,
                                        preserveSelectedFirst = preserveSelectedFirst,
                                    )
                                },
                                onScrollabilityChanged = onContentScrollabilityChanged,
                                initialPlaylistId = playlistId,
                                onBack = { navController.popBackStack() },
                                outerPadding =
                                    PaddingValues(
                                        top = padding.calculateTopPadding(),
                                        bottom = padding.calculateBottomPadding(),
                                    ),
                            )
                        }
                        composable(MYPAGE) {
                            MyPageScreen(
                                repository = repository,
                                session = session,
                                appUpdateCheckStatus = appUpdateCheckStatus,
                                onCheckForUpdates = onCheckForUpdates,
                                onLogout = { keepDownloadsLocked ->
                                    audio.stopAndClear()
                                    onLogout(keepDownloadsLocked)
                                },
                                onPasswordChanged = onPasswordChanged,
                                outerPadding = padding,
                                onPickAvatar = onPickAvatar,
                                avatarPickerResult = avatarPickerResult,
                                onAvatarPickerResultConsumed = onAvatarPickerResultConsumed,
                                onOpenItem = { itemId -> navigateToDetail(navController, itemId) },
                                onOpenNotifications = {
                                    navController.navigate(NOTIFICATIONS) { launchSingleTop = true }
                                },
                                navigationResetKey = myPageNavigationResetKey,
                                onScrollabilityChanged = onContentScrollabilityChanged,
                            )
                        }
                        composable(NOTIFICATIONS) {
                            NotificationsScreen(
                                vm = notificationsViewModel,
                                session = session,
                                // The nested Material top bar owns status-bar insets.
                                // Only carry the root mini-player slot into detail content.
                                outerPadding =
                                    PaddingValues(bottom = padding.calculateBottomPadding()),
                                onBack = { navController.popBackStack() },
                                onOpenDestination = { destination ->
                                    when (destination) {
                                        is NotificationDestination.Album ->
                                            navigateToAlbum(navController, destination.albumId)
                                        is NotificationDestination.Video ->
                                            navigateToDetail(navController, destination.itemId)
                                    }
                                },
                            )
                        }
                        composable(
                            ALBUM,
                            arguments =
                                listOf(
                                    navArgument("albumId") { type = NavType.StringType },
                                    navArgument("trackId") {
                                        type = NavType.StringType
                                        nullable = true
                                        defaultValue = null
                                    },
                                ),
                        ) { entry ->
                            val albumId =
                                Uri.decode(entry.arguments?.getString("albumId").orEmpty())
                            val trackId = entry.arguments?.getString("trackId")?.let(Uri::decode)
                            MusicAlbumScreen(
                                repository = repository,
                                session = session,
                                albumId = albumId,
                                selectedTrackId = trackId,
                                currentTrackId = audioState.currentEntry?.track?.id,
                                outerPadding =
                                    PaddingValues(bottom = padding.calculateBottomPadding()),
                                onBack = { navController.popBackStack() },
                                onOpenArtist = { artistId ->
                                    navigateToArtist(navController, artistId)
                                },
                                onOpenAlbum = { relatedId ->
                                    navigateToAlbum(navController, relatedId)
                                },
                                onPlayTracks = { tracks, index, shuffle ->
                                    audio.playTracks(tracks, index, shuffle)
                                },
                                onAddToQueue = { tracks ->
                                    audio.addToQueue(tracks)
                                    scope.launch {
                                        queueSnackbarHostState.showSnackbar(
                                            queueAddedMessage(context, tracks.size)
                                        )
                                    }
                                },
                                onScrollabilityChanged = onContentScrollabilityChanged,
                                onCopyShareLink = copyShareLink,
                            )
                        }
                        composable(
                            ARTIST,
                            arguments =
                                listOf(navArgument("artistId") { type = NavType.StringType }),
                        ) { entry ->
                            val artistId =
                                Uri.decode(entry.arguments?.getString("artistId").orEmpty())
                            MusicArtistScreen(
                                repository = repository,
                                session = session,
                                artistId = artistId,
                                // The detail route owns its transparent overlay and status-bar
                                // inset;
                                // carry only the root mini-player/navigation slot into it.
                                outerPadding =
                                    PaddingValues(bottom = padding.calculateBottomPadding()),
                                currentTrackId = audioState.currentEntry?.track?.id,
                                onBack = { navController.popBackStack() },
                                onOpenArtist = { relatedId ->
                                    navigateToArtist(navController, relatedId)
                                },
                                onOpenAlbum = { relatedId ->
                                    navigateToAlbum(navController, relatedId)
                                },
                                onPlayTracks = { tracks, index, shuffle ->
                                    audio.playTracks(tracks, index, shuffle)
                                },
                                onAddToQueue = { tracks ->
                                    audio.addToQueue(tracks)
                                    scope.launch {
                                        queueSnackbarHostState.showSnackbar(
                                            queueAddedMessage(context, tracks.size)
                                        )
                                    }
                                },
                                onShuffleTracks = { tracks -> audio.playTracks(tracks, 0, true) },
                                onScrollabilityChanged = onContentScrollabilityChanged,
                                onCopyShareLink = copyShareLink,
                            )
                        }
                        composable(NOW_PLAYING) {
                            NowPlayingScreen(
                                repository = repository,
                                session = session,
                                coordinator = audio,
                                onBack = { navController.popBackStack() },
                                onOpenArtist = { artistId ->
                                    navigateToArtist(navController, artistId)
                                },
                                onOpenAlbum = { albumId ->
                                    navigateToAlbum(navController, albumId)
                                },
                                onFavorite = onAudioFavorite,
                            )
                        }
                        composable(
                            DETAIL,
                            arguments = listOf(navArgument("itemId") { type = NavType.StringType }),
                        ) { entry ->
                            val itemId = Uri.decode(entry.arguments?.getString("itemId").orEmpty())
                            DetailScreen(
                                repository = repository,
                                session = session,
                                itemId = itemId,
                                // DetailScreen owns its transparent overlay and status-bar inset;
                                // carry only the root mini-player/navigation slot into the route.
                                outerPadding =
                                    PaddingValues(bottom = padding.calculateBottomPadding()),
                                onBack = { navController.popBackStack() },
                                onOpenItem = { item -> navigateToDetail(navController, item.id) },
                                onPlay = { item, tracks ->
                                    scope.launch {
                                        val handoff = audio.pauseForVideoAndDetach()
                                        if (handoff != AudioCommandResult.Applied) {
                                            queueSnackbarHostState.showSnackbar(videoHandoffError)
                                            return@launch
                                        }
                                        val active = syncplay.state.value.active
                                        if (
                                            active == null ||
                                                syncplay.state.value.canControl(session.userId)
                                        ) {
                                            if (active != null) {
                                                val commandSucceeded =
                                                    runSyncplayAction {
                                                        syncplay.command(
                                                            "media",
                                                            0.0,
                                                            true,
                                                            item.id,
                                                        )
                                                    } != null
                                                if (!commandSucceeded) return@launch
                                            }
                                            val request =
                                                syncplay.state.value.playbackRequest()?.takeIf {
                                                    it.groupId == active?.id && it.itemId == item.id
                                                }
                                            if (
                                                launchPlayback(
                                                    playbackHost,
                                                    item.id,
                                                    item.name,
                                                    tracks,
                                                ) && request != null
                                            ) {
                                                playbackFollower.markLaunched(request)
                                            }
                                        }
                                    }
                                },
                                onCopyShareLink = copyShareLink,
                            )
                        }
                    }
                }
            }
        }
        Column(
            modifier =
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged {
                    bottomOverlayHeightPx = it.height
                }
        ) {
            AnimatedVisibility(
                visible =
                    audioState.currentEntry != null &&
                        currentRoute != NOW_PLAYING &&
                        currentRoute != SEARCH,
                enter =
                    slideInVertically(
                        initialOffsetY = { it },
                        animationSpec = tween(durationMillis = 260),
                    ) + fadeIn(animationSpec = tween(durationMillis = 180)),
                exit =
                    slideOutVertically(
                        targetOffsetY = { it },
                        animationSpec = tween(durationMillis = 150),
                    ) + fadeOut(animationSpec = tween(durationMillis = 110)),
            ) {
                AudioMiniPlayer(
                    state = audioState,
                    session = session,
                    coordinator = audio,
                    modifier =
                        if (miniPlayerUsesNavigationInset) {
                            Modifier.navigationBarsPadding()
                        } else {
                            Modifier
                        },
                    onOpenNowPlaying = {
                        navController.navigate(NOW_PLAYING) { launchSingleTop = true }
                    },
                    onFavorite = onAudioFavorite,
                )
            }
            if (!detailRoute && mainRoute != NOTIFICATIONS && currentRoute != SEARCH) {
                ChromeVisibilitySlot(
                    visibilityFraction =
                        if (shouldKeepMainBottomBarVisible(mainRoute)) 1f
                        else bottomBarVisibilityFraction,
                    modifier =
                        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background),
                    collapseFromBottom = true,
                    applyNavigationBarsPadding = true,
                ) {
                    MainNavigationBar(
                        currentRoute = mainRoute,
                        session = session,
                        onDestinationClick = { route ->
                            if (shouldResetMyPageNavigationOnReselection(mainRoute, route)) {
                                myPageNavigationResetKey += 1
                            }
                            navigateToMainDestination(navController, route)
                        },
                    )
                }
            }
        }
        SnackbarHost(
            hostState = queueSnackbarHostState,
            modifier =
                Modifier.align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = if (detailRoute) 88.dp else 176.dp)
                    .zIndex(10f),
        )
        SyncplayToastNotifications(
            manager = syncplay,
            repository = repository,
            session = session,
            toast = toast,
        )
        ToastHost(state = toast)
    }
}

/** Keep the chrome inside its animated destination so its measured insets leave with it. */
@Composable
internal fun MainTabChromeScaffold(
    topBar: @Composable () -> Unit,
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(topBar = topBar, containerColor = Color.Transparent, content = content)
}

@Composable
internal fun MainRouteNavHost(
    navController: NavHostController,
    modifier: Modifier = Modifier,
    builder: NavGraphBuilder.() -> Unit,
) {
    NavHost(
        navController = navController,
        startDestination = HOME,
        modifier = modifier,
        enterTransition = { fadeIn(animationSpec = tween(700)) },
        exitTransition = { fadeOut(animationSpec = tween(700)) },
        builder = builder,
    )
}

private fun queueAddedMessage(context: Context, trackCount: Int): String =
    context.resources.getQuantityString(
        R.plurals.queue_added_tracks,
        trackCount,
        trackCount,
    )

private fun navigateToDetail(navController: androidx.navigation.NavHostController, itemId: String) {
    navController.navigate("detail/${Uri.encode(itemId)}") {
        launchSingleTop = true
    }
}

private fun navigateToNativeAppLink(
    navController: androidx.navigation.NavHostController,
    link: NativeAppDeepLink,
) {
    when (val destination = link.destination) {
        NativeAppDestination.Home -> navigateToMainDestination(navController, HOME)
        NativeAppDestination.Library -> navigateToMainDestination(navController, LIBRARY)
        NativeAppDestination.Favorites -> navigateToMainDestination(navController, FAVORITES)
        NativeAppDestination.Notifications ->
            navigateToMainDestination(navController, NOTIFICATIONS)
        is NativeAppDestination.Album ->
            navigateToAlbum(navController, destination.albumId, destination.trackId)
        is NativeAppDestination.Artist -> navigateToArtist(navController, destination.artistId)
        is NativeAppDestination.Detail -> navigateToDetail(navController, destination.itemId)
    }
}

private fun navigateToAlbum(
    navController: androidx.navigation.NavHostController,
    albumId: String,
    trackId: String? = null,
) {
    val route =
        "album/${Uri.encode(albumId)}" + (trackId?.let { "?trackId=${Uri.encode(it)}" } ?: "")
    navController.navigate(route) { launchSingleTop = true }
}

private fun navigateToPlaylist(
    navController: androidx.navigation.NavHostController,
    playlistId: String,
) {
    navController.navigate("playlist/${Uri.encode(playlistId)}") { launchSingleTop = true }
}

private fun navigateToArtist(
    navController: androidx.navigation.NavHostController,
    artistId: String,
) {
    navController.navigate("artist/${Uri.encode(artistId)}") { launchSingleTop = true }
}

private fun navigateToMedia(navController: androidx.navigation.NavHostController, item: MediaItem) {
    when (item.type) {
        "MusicArtist" ->
            item.id.takeIf(String::isNotBlank)?.let { navigateToArtist(navController, it) }
        "MusicAlbum" ->
            item.id.takeIf(String::isNotBlank)?.let { navigateToAlbum(navController, it) }
        "Audio" -> {
            val albumId = item.albumId
            if (!albumId.isNullOrBlank()) navigateToAlbum(navController, albumId, item.id)
        }
        else -> navigateToDetail(navController, item.id)
    }
}

internal fun navigateToMainDestination(
    navController: androidx.navigation.NavHostController,
    route: String,
) {
    // Search is a transient route pushed above the main destinations. Remove it before restoring
    // the selected tab so a saved Search entry cannot remain visible over the requested page.
    if (routeName(navController.currentDestination?.route) == SEARCH) {
        navController.popBackStack()
    }
    if (navController.currentDestination?.route == route) return

    navController.navigate(route) {
        popUpTo(HOME) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

private fun navigateToSearch(navController: androidx.navigation.NavHostController) {
    navController.navigate(SEARCH) {
        launchSingleTop = true
        restoreState = true
    }
}

private fun routeName(route: String?): String? = route?.substringBefore("/")?.substringBefore("?")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MainTopBar(
    connectionAction: @Composable () -> Unit = {},
    syncplay: SyncplayManager? = null,
    session: AuthSession? = null,
    onReturnToView: (SyncplayGroup) -> Unit = {},
    showSearchAction: Boolean = false,
    onSearch: () -> Unit = {},
    unreadCount: Int = 0,
    onNotifications: () -> Unit = {},
    windowInsets: WindowInsets = TopAppBarDefaults.windowInsets,
    containerColor: Color = MaterialTheme.colorScheme.background,
) {
    TopAppBar(
        title = {
            Image(
                painter = painterResource(com.zenstream.zenstreammobile.R.mipmap.zenstream_logo),
                contentDescription =
                    stringResource(com.zenstream.zenstreammobile.R.string.app_logo_description),
                modifier = Modifier.size(32.dp),
            )
        },
        actions = {
            if (syncplay != null && session != null) {
                SyncplayGroupMenu(
                    manager = syncplay,
                    session = session,
                    onReturnToView = onReturnToView,
                )
            }
            Box {
                IconButton(onClick = onNotifications) {
                    Icon(
                        painter = painterResource(LucideR.drawable.lucide_ic_bell),
                        contentDescription = stringResource(R.string.notifications),
                    )
                }
                if (unreadCount > 0) {
                    Box(
                        modifier =
                            Modifier.align(Alignment.TopEnd)
                                .padding(top = 4.dp, end = 4.dp)
                                .size(16.dp)
                                .background(MaterialTheme.colorScheme.primary, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (unreadCount > 9) "9+" else unreadCount.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                }
            }
            connectionAction()
            if (showSearchAction) {
                IconButton(onClick = onSearch) {
                    Icon(
                        painter = painterResource(LucideR.drawable.lucide_ic_search),
                        contentDescription = stringResource(R.string.search),
                    )
                }
            }
        },
        colors =
            TopAppBarDefaults.topAppBarColors(
                containerColor = containerColor,
                scrolledContainerColor = containerColor,
            ),
        windowInsets = windowInsets,
    )
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun HomeTopBarSlot(
    scrolled: Boolean,
    visibilityFraction: Float,
    modifier: Modifier = Modifier,
    statusBarInsets: WindowInsets = WindowInsets.statusBarsIgnoringVisibility,
    content: @Composable () -> Unit,
) {
    val scrimAlpha by
        animateFloatAsState(
            targetValue = if (scrolled) 1f else 0f,
            animationSpec = tween(durationMillis = 260),
            label = "home top bar scrim",
        )
    StatusBarAwareTopBarSlot(
        visibilityFraction = visibilityFraction,
        modifier = modifier.testTag("home_top_bar_slot"),
        statusBarInsets = statusBarInsets,
        statusBarColor = Color.Black.copy(alpha = scrimAlpha),
        toolbarModifier = Modifier.background(Color.Black.copy(alpha = scrimAlpha)),
        content = content,
    )
}

internal data class NavigationDestination(
    val route: String,
    val label: Int,
    @androidx.annotation.DrawableRes val icon: Int? = null,
)

internal fun mainNavigationDestinations(): List<NavigationDestination> =
    listOf(
        NavigationDestination(
            HOME,
            com.zenstream.zenstreammobile.R.string.home,
            LucideR.drawable.lucide_ic_house,
        ),
        NavigationDestination(
            FAVORITES,
            com.zenstream.zenstreammobile.R.string.my_lists,
            LucideR.drawable.lucide_ic_layout_grid,
        ),
        NavigationDestination(
            LIBRARY,
            com.zenstream.zenstreammobile.R.string.library,
            LucideR.drawable.lucide_ic_library_big,
        ),
        NavigationDestination(
            MYPAGE,
            com.zenstream.zenstreammobile.R.string.my_page,
        ),
    )

@Composable
internal fun MainNavigationBar(
    currentRoute: String,
    session: AuthSession?,
    onDestinationClick: (String) -> Unit,
    destinations: List<NavigationDestination> = mainNavigationDestinations(),
) {
    androidx.compose.material3.NavigationBar(
        containerColor = MaterialTheme.colorScheme.background,
        tonalElevation = 0.dp,
        windowInsets = WindowInsets(0, 0, 0, 0),
    ) {
        destinations.forEach { destination ->
            NavigationBarItem(
                selected = currentRoute == destination.route,
                onClick = { onDestinationClick(destination.route) },
                colors =
                    androidx.compose.material3.NavigationBarItemDefaults.colors(
                        selectedIconColor = MaterialTheme.colorScheme.primary,
                        selectedTextColor = MaterialTheme.colorScheme.primary,
                        indicatorColor = Color.Transparent,
                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                icon = {
                    if (destination.route == MYPAGE && session != null) {
                        Box(Modifier.size(24.dp)) {
                            UserAvatar(
                                session = session,
                                userId = session.userId,
                                username = session.username,
                                modifier = Modifier.size(24.dp),
                                contentDescription = stringResource(R.string.my_page),
                            )
                            if (currentRoute == destination.route) {
                                Box(
                                    Modifier.fillMaxSize()
                                        .border(
                                            width = 1.5.dp,
                                            color = MaterialTheme.colorScheme.primary,
                                            shape = CircleShape,
                                        )
                                )
                            }
                        }
                    } else {
                        destination.icon?.let { icon ->
                            Icon(
                                painter = painterResource(icon),
                                contentDescription =
                                    if (session == null) stringResource(destination.label)
                                    else null,
                            )
                        }
                    }
                },
                label = {
                    androidx.compose.material3.Text(stringResource(destination.label))
                },
            )
        }
    }
}

/**
 * Measures the chrome body at full height, then exposes only the fraction that the scroll gesture
 * has left visible. The body is clipped while its parent slot shrinks, so Scaffold gives content
 * the matching amount of newly available space.
 */
@Composable
internal fun ChromeVisibilitySlot(
    visibilityFraction: Float,
    modifier: Modifier = Modifier,
    collapseFromBottom: Boolean = false,
    applyNavigationBarsPadding: Boolean = false,
    content: @Composable () -> Unit,
) {
    val fraction = visibilityFraction.coerceIn(0f, 1f)
    val slotModifier =
        if (applyNavigationBarsPadding) modifier.navigationBarsPadding() else modifier
    Box(modifier = slotModifier) {
        Layout(
            content = content,
            modifier =
                Modifier.fillMaxWidth().graphicsLayer {
                    alpha = fraction
                    clip = true
                },
        ) { measurables, constraints ->
            val placeable = measurables.single().measure(constraints.copy(minHeight = 0))
            val visibleHeight = (placeable.height * fraction).roundToInt()
            layout(placeable.width, visibleHeight) {
                val y = if (collapseFromBottom) 0 else visibleHeight - placeable.height
                placeable.placeRelative(0, y)
            }
        }
    }
}

/**
 * Keeps the status-bar region measured and covered while the shared toolbar body animates out. The
 * toolbar content receives zero insets because this wrapper owns that space.
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun StatusBarAwareTopBarSlot(
    visibilityFraction: Float,
    modifier: Modifier = Modifier,
    statusBarInsets: WindowInsets = WindowInsets.statusBarsIgnoringVisibility,
    statusBarColor: Color? = null,
    toolbarModifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(modifier = modifier) {
        Column(Modifier.fillMaxWidth()) {
            Spacer(
                Modifier.fillMaxWidth()
                    .windowInsetsTopHeight(statusBarInsets)
                    .background(statusBarColor ?: Color.Transparent)
            )
            ChromeVisibilitySlot(
                visibilityFraction = visibilityFraction,
                modifier = Modifier.fillMaxWidth().then(toolbarModifier),
                content = content,
            )
        }
    }
}

internal class ScrollVisibilityController(
    private val hideDistance: Float,
    private val revealDistance: Float,
) {
    private var visibilityFraction = 1f

    /**
     * Applies consumed child movement, or unconsumed movement when the child has no current scroll
     * range. This lets a short page settle into a partial chrome state instead of resetting during
     * the remeasure caused by the shrinking slot.
     */
    fun onNestedScroll(
        consumedY: Float,
        availableY: Float,
        isScrollable: Boolean = true,
    ): Float {
        val deltaY =
            when {
                consumedY != 0f -> consumedY
                !isScrollable -> availableY
                availableY > 0f -> availableY
                else -> 0f
            }
        return onScroll(deltaY)
    }

    fun onScroll(deltaY: Float): Float {
        if (deltaY == 0f) {
            return visibilityFraction
        }

        val distance = if (deltaY < 0f) hideDistance else revealDistance
        visibilityFraction = (visibilityFraction + deltaY / distance).coerceIn(0f, 1f)
        return visibilityFraction
    }

    fun resetForRoute(): Float {
        visibilityFraction = 1f
        return visibilityFraction
    }
}

internal const val HIDE_DISTANCE_DP = 56f
internal const val REVEAL_DISTANCE_DP = 64f

internal val LocalBottomOverlayHeight = compositionLocalOf { 0.dp }

internal fun bottomOverlayContentPaddingPx(
    overlayHeightPx: Int,
    systemNavigationBarInsetPx: Int,
): Int = (overlayHeightPx - systemNavigationBarInsetPx).coerceAtLeast(0)
