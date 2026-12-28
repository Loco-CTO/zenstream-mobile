package com.zenstream.zenstreammobile.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.composables.icons.lucide.R as LucideR
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.data.CatalogRepository
import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.offline.ConnectionMode
import com.zenstream.zenstreammobile.offline.PROFILE_CONNECTION_LEASE_MILLIS
import com.zenstream.zenstreammobile.offline.profileAvatarRefreshAllowed
import com.zenstream.zenstreammobile.offline.profileChangesAllowed
import com.zenstream.zenstreammobile.ui.AppUpdateCheckStatus
import com.zenstream.zenstreammobile.ui.HomeLayoutViewModel
import com.zenstream.zenstreammobile.ui.SettingsViewModel
import com.zenstream.zenstreammobile.ui.components.AppAlertDialog
import com.zenstream.zenstreammobile.ui.components.AppModalBottomSheet
import com.zenstream.zenstreammobile.ui.components.PrimaryDialogButton
import com.zenstream.zenstreammobile.ui.components.SecondaryDialogButton
import com.zenstream.zenstreammobile.ui.components.UserAvatar
import com.zenstream.zenstreammobile.ui.navigation.LocalBottomOverlayHeight
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MyPageScreen(
    repository: CatalogRepository,
    session: AuthSession,
    onLogout: (keepDownloadsLocked: Boolean) -> Unit,
    outerPadding: PaddingValues = PaddingValues(),
    onPickAvatar: () -> Unit = {},
    avatarPickerResult: Uri? = null,
    onAvatarPickerResultConsumed: () -> Unit = {},
    onPasswordChanged: () -> Unit = {},
    onOpenItem: (String) -> Unit = {},
    onOpenNotifications: () -> Unit = {},
    navigationResetKey: Int = 0,
    onScrollabilityChanged: (Boolean) -> Unit = {},
    appUpdateCheckStatus: AppUpdateCheckStatus = AppUpdateCheckStatus.NOT_CHECKED,
    onCheckForUpdates: () -> Unit = {},
) {
    val layoutDirection = LocalLayoutDirection.current
    val statusBarTopPadding =
        with(LocalDensity.current) {
            WindowInsets.statusBarsIgnoringVisibility.getTop(this).toDp()
        }
    // The root scaffold hides its top bar on My Page, so preserve the system status-bar inset here.
    val screenPadding =
        PaddingValues(
            start = outerPadding.calculateStartPadding(layoutDirection),
            top = outerPadding.calculateTopPadding().coerceAtLeast(statusBarTopPadding),
            end = outerPadding.calculateEndPadding(layoutDirection),
            bottom = outerPadding.calculateBottomPadding(),
        )
    val settingsViewModel: SettingsViewModel =
        viewModel(
            key = "settings",
            factory = SettingsViewModel.Factory(repository),
        )
    val settingsState by settingsViewModel.uiState.collectAsStateWithLifecycle()
    val connection = repository.offline?.connection?.state?.collectAsStateWithLifecycle()?.value
    val canEditProfile = profileChangesAllowed(connection, session)
    val lifecycleOwner = LocalLifecycleOwner.current
    val lease = connection?.profileLease
    LaunchedEffect(lease, lifecycleOwner) {
        if (lease != null) {
            lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                val remaining =
                    lease.verifiedAtMillis + PROFILE_CONNECTION_LEASE_MILLIS -
                        System.currentTimeMillis()
                if (remaining > 0) kotlinx.coroutines.delay(remaining + 1)
                repository.offline?.connection?.expireProfileLease(lease)
            }
        }
    }
    LaunchedEffect(
        repository,
        session.serverUrl,
        session.userId,
        session.token,
        connection?.initialized,
        connection?.mode,
        lifecycleOwner,
    ) {
        if (connection?.initialized == true && connection.mode == ConnectionMode.AUTOMATIC) {
            lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                repository.offline?.connection?.let { coordinator ->
                    coordinator.state.value.profileLease?.let(coordinator::expireProfileLease)
                }
                while (true) {
                    val state = repository.offline?.connection?.state?.value
                    val verified =
                        if (profileAvatarRefreshAllowed(state)) {
                            repository.verifyProfileConnection(session)
                        } else false
                    kotlinx.coroutines.delay(if (verified) 20_000L else 5_000L)
                }
            }
        }
    }
    val homeLayoutViewModel: HomeLayoutViewModel =
        viewModel(
            key = "home-layout-${session.serverUrl}-${session.userId}",
            factory = HomeLayoutViewModel.Factory(repository, session),
        )
    val homeLayoutState by homeLayoutViewModel.uiState.collectAsStateWithLifecycle()
    var avatarActionsOpen by remember { mutableStateOf(false) }
    var editorOpen by remember { mutableStateOf(false) }
    var deleteConfirmationOpen by remember { mutableStateOf(false) }
    var removingAvatar by remember { mutableStateOf(false) }
    var avatarError by remember { mutableStateOf<String?>(null) }
    var settingsSection by remember { mutableStateOf<MyPageSettingsSection?>(null) }
    var profileOpen by remember { mutableStateOf(false) }
    var calendarOpen by remember { mutableStateOf(false) }
    var passwordEditorOpen by remember { mutableStateOf(false) }
    var passwordChangeSucceeded by remember { mutableStateOf(false) }
    var clearWatchHistoryOpen by remember { mutableStateOf(false) }
    var clearingWatchHistory by remember { mutableStateOf(false) }
    var clearWatchHistoryError by remember { mutableStateOf(false) }
    var homeLayoutCanScroll by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val removeFailed = stringResource(R.string.avatar_remove_failed)
    val listState = rememberLazyListState()
    ObserveScrollability(
        canScroll = {
            !calendarOpen &&
                (listState.canScrollForward || listState.canScrollBackward || homeLayoutCanScroll)
        },
        onScrollabilityChanged = onScrollabilityChanged,
    )

    LaunchedEffect(navigationResetKey) {
        if (navigationResetKey == 0) return@LaunchedEffect
        avatarActionsOpen = false
        editorOpen = false
        deleteConfirmationOpen = false
        removingAvatar = false
        avatarError = null
        settingsSection = null
        profileOpen = false
        calendarOpen = false
        passwordEditorOpen = false
        passwordChangeSucceeded = false
        clearWatchHistoryOpen = false
        clearingWatchHistory = false
        clearWatchHistoryError = false
        listState.scrollToItem(0)
    }

    LaunchedEffect(canEditProfile) {
        if (!canEditProfile) avatarActionsOpen = false
    }

    LaunchedEffect(settingsSection) {
        if (settingsSection == MyPageSettingsSection.Home) {
            homeLayoutViewModel.load(force = true)
        } else {
            homeLayoutCanScroll = false
        }
    }

    BackHandler(
        enabled = calendarOpen || settingsSection != null || profileOpen || passwordEditorOpen
    ) {
        if (passwordEditorOpen) {
            if (passwordChangeSucceeded) {
                onPasswordChanged()
            } else {
                passwordEditorOpen = false
            }
        } else if (calendarOpen) {
            calendarOpen = false
        } else if (profileOpen) {
            profileOpen = false
        } else {
            settingsSection = null
        }
    }

    LaunchedEffect(avatarPickerResult) {
        if (avatarPickerResult != null) {
            editorOpen = true
        }
    }

    if (calendarOpen) {
        CalendarScreen(
            repository = repository,
            session = session,
            modifier = Modifier.padding(screenPadding),
            onBack = { calendarOpen = false },
            onOpenItem = onOpenItem,
            onScrollabilityChanged = onScrollabilityChanged,
        )
    } else {
        PullToRefreshLayout(
            isRefreshing = settingsState.refreshing,
            onRefresh = settingsViewModel::refresh,
            modifier = Modifier.padding(screenPadding),
        ) {
            val activeSection = settingsSection
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth(),
                contentPadding =
                    PaddingValues(
                        start = 16.dp,
                        top =
                            if (activeSection == null && !profileOpen && !passwordEditorOpen) 20.dp
                            else 8.dp,
                        end = 16.dp,
                        bottom = 28.dp + LocalBottomOverlayHeight.current,
                    ),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                if (passwordEditorOpen) {
                    item {
                        ChangePasswordSectionHeader(
                            onBack = {
                                if (passwordChangeSucceeded) {
                                    onPasswordChanged()
                                } else {
                                    passwordEditorOpen = false
                                }
                            }
                        )
                    }
                    item {
                        ChangePasswordForm(
                            canEdit = canEditProfile,
                            onSubmitPasswordChange = {
                                currentPassword,
                                newPassword,
                                confirmNewPassword ->
                                repository.changePassword(
                                    session,
                                    currentPassword,
                                    newPassword,
                                    confirmNewPassword,
                                )
                            },
                            onClose = { passwordEditorOpen = false },
                            onContinueToLogin = onPasswordChanged,
                            onSuccessStateChanged = { passwordChangeSucceeded = it },
                        )
                    }
                } else if (profileOpen) {
                    item {
                        ProfileSettingsPage(
                            session = session,
                            canEdit = canEditProfile,
                            avatarError = avatarError,
                            onBack = { profileOpen = false },
                            onEditAvatar = { avatarActionsOpen = true },
                            onChangePassword = {
                                passwordChangeSucceeded = false
                                passwordEditorOpen = true
                            },
                        )
                    }
                } else if (activeSection == null) {
                    item {
                        Text(
                            text = stringResource(R.string.my_page),
                            style = MaterialTheme.typography.headlineMedium,
                        )
                    }
                    item {
                        ProfileCard(
                            session = session,
                            onOpenProfile = { profileOpen = true },
                            avatarError = avatarError,
                        )
                    }
                    item {
                        Text(
                            text = stringResource(R.string.services),
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.semantics { heading() },
                        )
                    }
                    item {
                        MyPageServiceEntries(
                            onOpenCalendar = { calendarOpen = true },
                            onOpenNotifications = onOpenNotifications,
                        )
                    }
                    item {
                        Text(
                            text = stringResource(R.string.settings),
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.semantics { heading() },
                        )
                    }
                    item {
                        MyPageSettingsTabs(onOpenSection = { settingsSection = it })
                    }
                    item {
                        MyPageSettingsFooter(onLogout = onLogout, serverUrl = session.serverUrl)
                    }
                } else {
                    item {
                        MyPageSectionHeader(
                            title =
                                stringResource(
                                    when (activeSection) {
                                        MyPageSettingsSection.Appearance ->
                                            R.string.appearance_group
                                        MyPageSettingsSection.Home -> R.string.home
                                        MyPageSettingsSection.Player -> R.string.player_group
                                        MyPageSettingsSection.Subtitles -> R.string.subtitles_group
                                        MyPageSettingsSection.Privacy -> R.string.privacy_group
                                        MyPageSettingsSection.Updates -> R.string.updates_group
                                    }
                                ),
                            onBack = { settingsSection = null },
                        )
                    }
                    item {
                        if (activeSection == MyPageSettingsSection.Home) {
                            MyPageHomeLayoutContent(
                                state = homeLayoutState,
                                onRetry = { homeLayoutViewModel.load(force = true) },
                                onVisibilityChange = homeLayoutViewModel::setHidden,
                                onReorder = homeLayoutViewModel::reorder,
                                onScrollabilityChanged = { homeLayoutCanScroll = it },
                            )
                        } else {
                            MyPageSettingsContent(
                                section = activeSection,
                                state = settingsState,
                                canEditAccountSettings = canEditProfile,
                                onInterfaceLocaleChange = settingsViewModel::setInterfaceLocaleMode,
                                onMetadataLanguageChange = settingsViewModel::setMetadataLanguage,
                                onPlaybackPreferenceChange =
                                    settingsViewModel::setPlaybackPreference,
                                onPlayerEngineChange = settingsViewModel::setPlayerEngine,
                                onMpvVideoOutputChange = settingsViewModel::setMpvVideoOutput,
                                onMpvVideoProfileChange = settingsViewModel::setMpvVideoProfile,
                                onMpvVideoScalerChange = settingsViewModel::setMpvVideoScaler,
                                onShowDebugIconChange = settingsViewModel::setShowDebugIcon,
                                onAutoplayNextEpisodeChange =
                                    settingsViewModel::setAutoplayNextEpisode,
                                onContinueVideoInMiniPlayerChange =
                                    settingsViewModel::setContinueVideoInMiniPlayer,
                                onAutomaticPictureInPictureChange =
                                    settingsViewModel::setAutomaticPictureInPicture,
                                onWifiOnlyStreamingChange = settingsViewModel::setWifiOnlyStreaming,
                                onMobileMusicQualityChange =
                                    settingsViewModel::setMobileMusicQuality,
                                onMobileVideoQualityChange =
                                    settingsViewModel::setMobileVideoQuality,
                                onMeteredAudioDataSaverChange =
                                    settingsViewModel::setMeteredAudioDataSaver,
                                onNetworkAwareVideoStartChange =
                                    settingsViewModel::setNetworkAwareVideoStart,
                                onCheckForUpdatesOnStartupChange =
                                    settingsViewModel::setCheckForUpdatesOnStartup,
                                onWatchHistoryChange = settingsViewModel::setWatchHistoryEnabled,
                                onClearWatchHistory = {
                                    clearWatchHistoryError = false
                                    clearWatchHistoryOpen = true
                                },
                                onSubtitleChange = settingsViewModel::updateSubtitle,
                                appUpdateCheckStatus = appUpdateCheckStatus,
                                onCheckForUpdates = onCheckForUpdates,
                                onUpdateChannelChange = settingsViewModel::setUpdateChannel,
                            )
                        }
                    }
                }
            }
        }
    }

    if (avatarActionsOpen) {
        AvatarActionSheet(
            hasAvatar = session.avatarVersion != null,
            onDismiss = { avatarActionsOpen = false },
            onUpload = {
                scope.launch {
                    avatarActionsOpen = false
                    onPickAvatar()
                }
            },
            onDelete = {
                scope.launch {
                    avatarActionsOpen = false
                    deleteConfirmationOpen = true
                }
            },
        )
    }

    if (deleteConfirmationOpen) {
        AvatarDeleteConfirmationDialog(
            deleting = removingAvatar,
            canEdit = canEditProfile,
            onDismiss = { deleteConfirmationOpen = false },
            onConfirm = {
                if (session.avatarVersion != null) {
                    removingAvatar = true
                    avatarError = null
                    scope.launch {
                        runCatching { repository.removeAvatar(session) }
                            .onSuccess { deleteConfirmationOpen = false }
                            .onFailure {
                                avatarError = removeFailed
                                deleteConfirmationOpen = false
                            }
                        removingAvatar = false
                    }
                } else {
                    deleteConfirmationOpen = false
                }
            },
        )
    }

    if (editorOpen) {
        AvatarEditorDialog(
            session = session,
            repository = repository,
            canEdit = canEditProfile,
            onSessionChanged = {},
            onDismiss = { editorOpen = false },
            pickedUri = avatarPickerResult,
            onPickImage = onPickAvatar,
            onPickedImageConsumed = onAvatarPickerResultConsumed,
        )
    }

    if (clearWatchHistoryOpen) {
        ClearWatchHistoryDialog(
            clearing = clearingWatchHistory,
            canEdit = canEditProfile,
            error = clearWatchHistoryError,
            onDismiss = { clearWatchHistoryOpen = false },
            onConfirm = {
                clearingWatchHistory = true
                clearWatchHistoryError = false
                scope.launch {
                    runCatching { settingsViewModel.clearWatchHistory() }
                        .onSuccess { clearWatchHistoryOpen = false }
                        .onFailure { clearWatchHistoryError = true }
                    clearingWatchHistory = false
                }
            },
        )
    }
}

@Composable
internal fun MyPageSectionHeader(
    title: String,
    onBack: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        IconButton(onClick = onBack) {
            Icon(
                painter = painterResource(LucideR.drawable.lucide_ic_arrow_left),
                contentDescription = stringResource(R.string.back),
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() },
        )
    }
}

@Composable
private fun ChangePasswordSectionHeader(onBack: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        IconButton(onClick = onBack) {
            Icon(
                painter = painterResource(LucideR.drawable.lucide_ic_arrow_left),
                contentDescription = stringResource(R.string.back),
            )
        }
        Text(
            text = stringResource(R.string.change_password),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() },
        )
    }
}

@Composable
internal fun ChangePasswordForm(
    onSubmitPasswordChange: suspend (String, String, String) -> Unit,
    canEdit: Boolean = true,
    onClose: () -> Unit,
    onContinueToLogin: () -> Unit,
    onSuccessStateChanged: (Boolean) -> Unit = {},
) {
    var currentPassword by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var confirmNewPassword by remember { mutableStateOf("") }
    var submitting by remember { mutableStateOf(false) }
    var success by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val passwordTooShortMessage = stringResource(R.string.password_too_short)
    val passwordsDoNotMatchMessage = stringResource(R.string.passwords_do_not_match)
    val passwordChangeFailedMessage = stringResource(R.string.password_change_failed)

    if (success) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = stringResource(R.string.password_changed),
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                text = stringResource(R.string.password_changed_description),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
            Button(onClick = onContinueToLogin, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.continue_to_login))
            }
        }
        return
    }

    fun submit() {
        if (submitting || !canEdit) return
        error =
            when {
                newPassword.length < 8 -> passwordTooShortMessage
                newPassword != confirmNewPassword -> passwordsDoNotMatchMessage
                else -> null
            }
        if (error != null) return

        submitting = true
        scope.launch {
            runCatching {
                    onSubmitPasswordChange(currentPassword, newPassword, confirmNewPassword)
                }
                .onSuccess {
                    success = true
                    onSuccessStateChanged(true)
                }
                .onFailure { error = passwordChangeFailedMessage }
            submitting = false
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.password_change_description),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
        if (!canEdit) ProfileConnectionNotice()
        PasswordField(
            label = stringResource(R.string.current_password),
            value = currentPassword,
            onValueChange = {
                currentPassword = it
                error = null
            },
            imeAction = ImeAction.Next,
            enabled = !submitting && canEdit,
        )
        PasswordField(
            label = stringResource(R.string.new_password),
            value = newPassword,
            onValueChange = {
                newPassword = it
                error = null
            },
            imeAction = ImeAction.Next,
            enabled = !submitting && canEdit,
        )
        PasswordField(
            label = stringResource(R.string.confirm_new_password),
            value = confirmNewPassword,
            onValueChange = {
                confirmNewPassword = it
                error = null
            },
            imeAction = ImeAction.Done,
            onDone = ::submit,
            enabled = !submitting && canEdit,
        )
        error?.let {
            Text(
                text = it,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TextButton(onClick = onClose, enabled = !submitting) {
                Text(stringResource(R.string.cancel))
            }
            Button(
                onClick = ::submit,
                enabled =
                    !submitting &&
                        canEdit &&
                        currentPassword.isNotBlank() &&
                        newPassword.isNotBlank() &&
                        confirmNewPassword.isNotBlank(),
                modifier = Modifier.weight(1f),
            ) {
                if (submitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                } else {
                    Text(stringResource(R.string.save))
                }
            }
        }
    }
}

@Composable
private fun PasswordField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    imeAction: ImeAction,
    enabled: Boolean,
    onDone: (() -> Unit)? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        enabled = enabled,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions =
            KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = imeAction,
            ),
        keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
        modifier = Modifier.fillMaxWidth(),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AvatarActionSheet(
    hasAvatar: Boolean,
    onDismiss: () -> Unit,
    onUpload: () -> Unit,
    onDelete: () -> Unit,
) {
    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        scrimColor = Color.Black.copy(alpha = .72f),
    ) {
        Column(
            modifier =
                Modifier.fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 16.dp)
        ) {
            Box(
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.avatar_actions_title),
                    style = MaterialTheme.typography.titleLarge,
                )
            }
            Spacer(Modifier.height(16.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(20.dp),
            ) {
                Column(Modifier.fillMaxWidth()) {
                    AvatarActionRow(
                        icon = LucideR.drawable.lucide_ic_image,
                        label = stringResource(R.string.avatar_upload_image),
                        onClick = onUpload,
                    )
                    if (hasAvatar) {
                        HorizontalDivider(color = Color.White.copy(alpha = .12f))
                        AvatarActionRow(
                            icon = LucideR.drawable.lucide_ic_trash_2,
                            label = stringResource(R.string.avatar_delete),
                            contentColor = MaterialTheme.colorScheme.error,
                            onClick = onDelete,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun AvatarDeleteConfirmationDialog(
    deleting: Boolean,
    canEdit: Boolean = true,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AppAlertDialog(
        onDismissRequest = { if (!deleting) onDismiss() },
        title = { Text(stringResource(R.string.avatar_delete_confirmation_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.avatar_delete_confirmation_message))
                if (!canEdit) ProfileConnectionNotice()
            }
        },
        confirmButton = {
            PrimaryDialogButton(
                onClick = onConfirm,
                enabled = !deleting && canEdit,
            ) {
                if (deleting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                } else {
                    Text(stringResource(R.string.avatar_delete))
                }
            }
        },
        dismissButton = {
            SecondaryDialogButton(onClick = onDismiss, enabled = !deleting) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun AvatarActionRow(
    icon: Int,
    label: String,
    onClick: () -> Unit,
    contentColor: Color = Color.White,
) {
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .heightIn(min = 68.dp)
                .clickable(onClick = onClick)
                .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        androidx.compose.material3.Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = contentColor.copy(alpha = .84f),
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = label,
            color = contentColor,
            style = MaterialTheme.typography.titleMedium,
        )
    }
}

@Composable
internal fun ProfileSettingsPage(
    session: AuthSession,
    avatarError: String?,
    canEdit: Boolean = true,
    onBack: () -> Unit,
    onEditAvatar: () -> Unit,
    onChangePassword: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        MyPageSectionHeader(
            title = stringResource(R.string.account_settings),
            onBack = onBack,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            UserAvatar(
                session = session,
                userId = session.userId,
                username = session.username,
                modifier = Modifier.size(112.dp),
            )
            ProfileDetails(session, avatarError, Modifier.weight(1f))
        }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!canEdit) ProfileConnectionNotice()
            ProfileSettingsActionButton(
                enabled = canEdit,
                icon = LucideR.drawable.lucide_ic_image,
                label =
                    stringResource(
                        if (session.avatarVersion == null) R.string.add_avatar
                        else R.string.change_avatar
                    ),
                onClick = onEditAvatar,
                primary = true,
            )
            ProfileSettingsActionButton(
                enabled = canEdit,
                icon = LucideR.drawable.lucide_ic_lock,
                label = stringResource(R.string.change_password),
                onClick = onChangePassword,
                primary = false,
            )
        }
    }
}

@Composable
private fun ProfileSettingsActionButton(
    enabled: Boolean,
    icon: Int,
    label: String,
    onClick: () -> Unit,
    primary: Boolean,
) {
    val buttonModifier = Modifier.fillMaxWidth().heightIn(min = 64.dp)
    if (primary) {
        Button(
            onClick = onClick,
            enabled = enabled,
            modifier = buttonModifier,
            shape = RoundedCornerShape(18.dp),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        ) {
            ProfileSettingsActionContent(icon = icon, label = label)
        }
    } else {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            modifier = buttonModifier,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = .82f)),
            colors =
                ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.primary
                ),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        ) {
            ProfileSettingsActionContent(icon = icon, label = label)
        }
    }
}

@Composable
private fun ProfileConnectionNotice() {
    Text(
        text = stringResource(R.string.profile_changes_require_connection),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
private fun ProfileSettingsActionContent(icon: Int, label: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium,
        )
        Icon(
            painter = painterResource(LucideR.drawable.lucide_ic_chevron_right),
            contentDescription = null,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
internal fun ProfileCard(
    session: AuthSession,
    onOpenProfile: () -> Unit,
    avatarError: String? = null,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenProfile),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            UserAvatar(
                session = session,
                userId = session.userId,
                username = session.username,
                modifier = Modifier.size(72.dp),
            )
            ProfileDetails(session, avatarError, Modifier.weight(1f))
            Icon(
                painter = painterResource(LucideR.drawable.lucide_ic_chevron_right),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

@Composable
private fun ProfileDetails(
    session: AuthSession,
    avatarError: String?,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(
            text = stringResource(R.string.profile),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = session.username,
            style = MaterialTheme.typography.titleLarge,
        )
        avatarError?.let { message ->
            Spacer(Modifier.height(8.dp))
            Text(
                text = message,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
