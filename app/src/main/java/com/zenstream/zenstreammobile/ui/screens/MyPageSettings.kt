package com.zenstream.zenstreammobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.R as LucideR
import com.zenstream.zenstreammobile.BuildConfig
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.data.InterfaceLocaleMode
import com.zenstream.zenstreammobile.data.MobileMusicQuality
import com.zenstream.zenstreammobile.data.MobileVideoQuality
import com.zenstream.zenstreammobile.data.PlaybackLanguageOption
import com.zenstream.zenstreammobile.model.MpvVideoOutput
import com.zenstream.zenstreammobile.model.MpvVideoProfile
import com.zenstream.zenstreammobile.model.MpvVideoScaler
import com.zenstream.zenstreammobile.model.PlayerEngine
import com.zenstream.zenstreammobile.model.SubtitleStyle
import com.zenstream.zenstreammobile.ui.AppUpdateCheckStatus
import com.zenstream.zenstreammobile.ui.SettingsUiState
import com.zenstream.zenstreammobile.ui.components.AppAlertDialog
import com.zenstream.zenstreammobile.ui.components.PrimaryDialogButton
import com.zenstream.zenstreammobile.ui.components.SecondaryDialogButton

internal enum class MyPageSettingsSection {
    Appearance,
    Home,
    Player,
    Subtitles,
    Privacy,
    Updates,
}

@Composable
internal fun MyPageCalendarEntry(onOpen: () -> Unit) {
    SettingsTabRow(
        title = stringResource(R.string.calendar),
        supporting = stringResource(R.string.calendar_settings_summary),
        icon = {
            Icon(
                painter = painterResource(LucideR.drawable.lucide_ic_calendar_days),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        },
        onClick = onOpen,
    )
}

@Composable
internal fun MyPageServiceEntries(
    onOpenCalendar: () -> Unit,
    onOpenNotifications: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        MyPageCalendarEntry(onOpen = onOpenCalendar)
        MyPageNotificationsEntry(onOpen = onOpenNotifications)
        com.zenstream.zenstreammobile.offline.LocalDownloadUi.current?.let { downloads ->
            SettingsTabRow(
                title = stringResource(R.string.offline_downloads),
                supporting = stringResource(R.string.offline_local_available),
                icon = {
                    Icon(
                        painterResource(LucideR.drawable.lucide_ic_download),
                        null,
                        modifier = Modifier.size(22.dp),
                    )
                },
                onClick = downloads.openDownloads,
            )
        }
    }
}

@Composable
internal fun MyPageNotificationsEntry(onOpen: () -> Unit) {
    SettingsTabRow(
        title = stringResource(R.string.notification_center),
        supporting = stringResource(R.string.notification_center_summary),
        icon = {
            Icon(
                painter = painterResource(LucideR.drawable.lucide_ic_bell),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        },
        onClick = onOpen,
    )
}

@Composable
internal fun MyPageSettingsTabs(onOpenSection: (MyPageSettingsSection) -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SettingsTabRow(
            title = stringResource(R.string.appearance_group),
            supporting = stringResource(R.string.appearance_settings_summary),
            icon = {
                Icon(
                    painter = painterResource(LucideR.drawable.lucide_ic_settings),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
            },
            onClick = { onOpenSection(MyPageSettingsSection.Appearance) },
        )
        SettingsTabRow(
            title = stringResource(R.string.player_group),
            supporting = stringResource(R.string.player_settings_summary),
            icon = {
                Icon(
                    painter = painterResource(LucideR.drawable.lucide_ic_play),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
            },
            onClick = { onOpenSection(MyPageSettingsSection.Player) },
        )
        SettingsTabRow(
            title = stringResource(R.string.home),
            supporting = stringResource(R.string.home_sections_settings_summary),
            icon = {
                Icon(
                    painter = painterResource(LucideR.drawable.lucide_ic_layout_grid),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
            },
            onClick = { onOpenSection(MyPageSettingsSection.Home) },
        )
        SettingsTabRow(
            title = stringResource(R.string.subtitles_group),
            supporting = stringResource(R.string.subtitles_settings_summary),
            icon = {
                Icon(
                    painter = painterResource(LucideR.drawable.lucide_ic_captions),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
            },
            onClick = { onOpenSection(MyPageSettingsSection.Subtitles) },
        )
        SettingsTabRow(
            title = stringResource(R.string.privacy_group),
            supporting = stringResource(R.string.privacy_settings_summary),
            icon = {
                Icon(
                    painter = painterResource(LucideR.drawable.lucide_ic_lock),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
            },
            onClick = { onOpenSection(MyPageSettingsSection.Privacy) },
        )
        SettingsTabRow(
            title = stringResource(R.string.updates_group),
            supporting = stringResource(R.string.updates_settings_summary),
            icon = {
                Icon(
                    painter = painterResource(LucideR.drawable.lucide_ic_refresh_cw),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
            },
            onClick = { onOpenSection(MyPageSettingsSection.Updates) },
        )
    }
}

@Composable
internal fun MyPageSettingsContent(
    section: MyPageSettingsSection,
    state: SettingsUiState,
    onInterfaceLocaleChange: (InterfaceLocaleMode) -> Unit,
    onMetadataLanguageChange: (String?) -> Unit,
    onPlaybackPreferenceChange: (String?, String?) -> Unit,
    onPlayerEngineChange: (PlayerEngine) -> Unit,
    onMpvVideoOutputChange: (MpvVideoOutput) -> Unit,
    onMpvVideoProfileChange: (MpvVideoProfile) -> Unit,
    onMpvVideoScalerChange: (MpvVideoScaler) -> Unit,
    onShowDebugIconChange: (Boolean) -> Unit,
    onAutoplayNextEpisodeChange: (Boolean) -> Unit,
    onContinueVideoInMiniPlayerChange: (Boolean) -> Unit = {},
    onAutomaticPictureInPictureChange: (Boolean) -> Unit,
    onWifiOnlyStreamingChange: (Boolean) -> Unit = {},
    onMobileMusicQualityChange: (MobileMusicQuality) -> Unit = {},
    onMobileVideoQualityChange: (MobileVideoQuality) -> Unit = {},
    onMeteredAudioDataSaverChange: (Boolean) -> Unit = {},
    onNetworkAwareVideoStartChange: (Boolean) -> Unit = {},
    onCheckForUpdatesOnStartupChange: (Boolean) -> Unit,
    onWatchHistoryChange: (Boolean) -> Unit,
    onClearWatchHistory: () -> Unit,
    onSubtitleChange: (SubtitleStyle.() -> SubtitleStyle) -> Unit,
    appUpdateCheckStatus: AppUpdateCheckStatus = AppUpdateCheckStatus.NOT_CHECKED,
    onCheckForUpdates: () -> Unit = {},
) {
    when (section) {
        MyPageSettingsSection.Home -> Unit

        MyPageSettingsSection.Appearance ->
            SettingsSectionContent {
                InterfaceLanguageSelector(
                    selected = state.interfaceLocaleMode,
                    enabled = !state.interfaceLocaleSaving,
                    onChange = onInterfaceLocaleChange,
                )
                Spacer(Modifier.height(16.dp))
                MetadataLanguageSelector(
                    languages = state.metadataLanguages,
                    selected = state.metadataLanguage,
                    effective = state.effectiveMetadataLanguage,
                    enabled = !state.metadataSaving,
                    onChange = onMetadataLanguageChange,
                )
                if (state.interfaceLocaleSaveError) {
                    SettingsErrorText(R.string.interface_language_save_failed)
                }
                if (state.metadataSaveError) {
                    SettingsErrorText(R.string.metadata_language_save_failed)
                }
            }

        MyPageSettingsSection.Player ->
            SettingsSectionContent {
                PlaybackLanguageSelector(
                    title = stringResource(R.string.audio_language),
                    options = state.playbackPreference.audioLanguages,
                    selected = state.playbackPreference.audioLanguage,
                    offAllowed = false,
                    enabled = !state.playbackSaving,
                    onChange = { audio ->
                        onPlaybackPreferenceChange(
                            audio,
                            state.playbackPreference.subtitleLanguage,
                        )
                    },
                )
                Spacer(Modifier.height(16.dp))
                PlaybackLanguageSelector(
                    title = stringResource(R.string.subtitle_language),
                    options = state.playbackPreference.subtitleLanguages,
                    selected = state.playbackPreference.subtitleLanguage,
                    offAllowed = true,
                    enabled = !state.playbackSaving,
                    onChange = { subtitle ->
                        onPlaybackPreferenceChange(
                            state.playbackPreference.audioLanguage,
                            subtitle,
                        )
                    },
                )
                if (state.playbackSaveError) {
                    SettingsErrorText(R.string.playback_language_save_failed)
                }
                Spacer(Modifier.height(16.dp))
                EngineSelector(state.playerEngine, onPlayerEngineChange)
                if (state.playerEngine == PlayerEngine.MPV) {
                    Spacer(Modifier.height(24.dp))
                    Text(
                        text = stringResource(R.string.player_mpv_advanced_warning),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.player_mpv_settings_apply_note),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                    Spacer(Modifier.height(8.dp))
                    MpvVideoOutputSelector(state.mpvVideoOutput, onMpvVideoOutputChange)
                    Spacer(Modifier.height(8.dp))
                    MpvVideoProfileSelector(state.mpvVideoProfile, onMpvVideoProfileChange)
                    Spacer(Modifier.height(8.dp))
                    MpvVideoScalerSelector(state.mpvVideoScaler, onMpvVideoScalerChange)
                }
                Spacer(Modifier.height(16.dp))
                SettingSwitchRow(
                    title = stringResource(R.string.wifi_only_streaming),
                    supporting = stringResource(R.string.wifi_only_streaming_description),
                    checked = state.mobileStreamingSettings.wifiOnly,
                    onCheckedChange = onWifiOnlyStreamingChange,
                )
                Spacer(Modifier.height(16.dp))
                MobileQualitySelector(
                    title = stringResource(R.string.mobile_music_quality),
                    selected = state.mobileStreamingSettings.music,
                    options =
                        mapOf(
                            MobileMusicQuality.AUTO to stringResource(R.string.player_quality_auto),
                            MobileMusicQuality.AAC_96 to
                                stringResource(R.string.mobile_music_quality_bitrate, 96),
                            MobileMusicQuality.AAC_128 to
                                stringResource(R.string.mobile_music_quality_bitrate, 128),
                        ),
                    onChange = onMobileMusicQualityChange,
                )
                Spacer(Modifier.height(16.dp))
                MobileQualitySelector(
                    title = stringResource(R.string.mobile_video_quality),
                    selected = state.mobileStreamingSettings.video,
                    options =
                        mapOf(
                            MobileVideoQuality.AUTO to stringResource(R.string.player_quality_auto),
                            MobileVideoQuality.P480 to
                                stringResource(R.string.mobile_video_quality_resolution, 480),
                            MobileVideoQuality.P720 to
                                stringResource(R.string.mobile_video_quality_resolution, 720),
                        ),
                    onChange = onMobileVideoQualityChange,
                )
                Spacer(Modifier.height(16.dp))
                SettingSwitchRow(
                    title = stringResource(R.string.network_aware_video_start),
                    supporting = stringResource(R.string.network_aware_video_start_description),
                    checked = state.networkAwareVideoStart,
                    onCheckedChange = onNetworkAwareVideoStartChange,
                )
                Spacer(Modifier.height(16.dp))
                SettingSwitchRow(
                    title = stringResource(R.string.audio_data_saver),
                    supporting = stringResource(R.string.audio_data_saver_description),
                    checked = state.meteredAudioDataSaver,
                    onCheckedChange = onMeteredAudioDataSaverChange,
                )
                Spacer(Modifier.height(16.dp))
                SettingSwitchRow(
                    title = stringResource(R.string.autoplay_next_episode),
                    supporting = stringResource(R.string.autoplay_next_episode_description),
                    checked = state.autoplayNextEpisode,
                    onCheckedChange = onAutoplayNextEpisodeChange,
                )
                Spacer(Modifier.height(16.dp))
                SettingSwitchRow(
                    title = stringResource(R.string.continue_video_in_miniplayer),
                    supporting = stringResource(R.string.continue_video_in_miniplayer_description),
                    checked = state.continueVideoInMiniPlayer,
                    onCheckedChange = onContinueVideoInMiniPlayerChange,
                )
                Spacer(Modifier.height(16.dp))
                SettingSwitchRow(
                    title = stringResource(R.string.automatic_picture_in_picture),
                    supporting = stringResource(R.string.automatic_picture_in_picture_description),
                    checked = state.automaticPictureInPicture,
                    onCheckedChange = onAutomaticPictureInPictureChange,
                )
                Spacer(Modifier.height(16.dp))
                SettingSwitchRow(
                    title = stringResource(R.string.player_show_debug_icon),
                    supporting = stringResource(R.string.player_show_debug_icon_description),
                    checked = state.showDebugIcon,
                    onCheckedChange = onShowDebugIconChange,
                )
            }

        MyPageSettingsSection.Subtitles ->
            SettingsSectionContent {
                SubtitleSettings(style = state.subtitleStyle, onChange = onSubtitleChange)
                if (state.subtitleSaveError) {
                    SettingsErrorText(R.string.subtitle_save_failed)
                }
            }

        MyPageSettingsSection.Privacy ->
            SettingsSectionContent {
                SettingSwitchRow(
                    title = stringResource(R.string.watch_history),
                    supporting = stringResource(R.string.watch_history_description),
                    checked = state.watchHistoryEnabled,
                    enabled = !state.watchHistorySaving,
                    onCheckedChange = onWatchHistoryChange,
                )
                if (state.watchHistorySaveError) {
                    SettingsErrorText(R.string.watch_history_save_failed)
                }
                Spacer(Modifier.height(8.dp))
                SettingActionRow(
                    title = stringResource(R.string.clear_watch_history),
                    supporting = stringResource(R.string.clear_watch_history_description),
                    actionLabel = stringResource(R.string.clear),
                    destructive = true,
                    onClick = onClearWatchHistory,
                )
            }

        MyPageSettingsSection.Updates ->
            SettingsSectionContent {
                SettingSwitchRow(
                    title = stringResource(R.string.check_for_updates_on_startup),
                    supporting = stringResource(R.string.check_for_updates_on_startup_description),
                    checked = state.checkForUpdatesOnStartup,
                    onCheckedChange = onCheckForUpdatesOnStartupChange,
                )
                Spacer(Modifier.height(8.dp))
                SettingActionRow(
                    title = stringResource(R.string.app_update_check_title),
                    supporting = stringResource(R.string.app_update_check_description),
                    actionLabel =
                        stringResource(
                            if (appUpdateCheckStatus == AppUpdateCheckStatus.CHECKING)
                                R.string.app_update_checking
                            else R.string.app_update_check_action
                        ),
                    enabled = appUpdateCheckStatus != AppUpdateCheckStatus.CHECKING,
                    loading = appUpdateCheckStatus == AppUpdateCheckStatus.CHECKING,
                    onClick = onCheckForUpdates,
                )
                when (appUpdateCheckStatus) {
                    AppUpdateCheckStatus.UP_TO_DATE ->
                        SettingsStatusText(R.string.app_update_up_to_date)
                    AppUpdateCheckStatus.UPDATE_AVAILABLE ->
                        SettingsStatusText(
                            R.string.app_update_available,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    AppUpdateCheckStatus.FAILED ->
                        SettingsErrorText(R.string.app_update_check_failed)
                    AppUpdateCheckStatus.NOT_CHECKED,
                    AppUpdateCheckStatus.CHECKING -> Unit
                }
            }
    }
}

@Composable
internal fun MyPageSettingsFooter(onLogout: (keepDownloadsLocked: Boolean) -> Unit) {
    var logoutConfirmationOpen by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OutlinedButton(
            onClick = { logoutConfirmationOpen = true },
            modifier = Modifier.fillMaxWidth(),
            colors =
                ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
        ) {
            Text(stringResource(R.string.logout))
        }
        Text(
            text = stringResource(R.string.settings_version_value, BuildConfig.ZENSTREAM_VERSION),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    if (logoutConfirmationOpen)
        AppAlertDialog(
            onDismissRequest = { logoutConfirmationOpen = false },
            title = { Text(stringResource(R.string.logout)) },
            text = { Text(stringResource(R.string.logout_download_policy_description)) },
            confirmButton = {
                PrimaryDialogButton(
                    onClick = {
                        logoutConfirmationOpen = false
                        onLogout(false)
                    }
                ) {
                    Text(stringResource(R.string.logout_remove_downloads))
                }
            },
            dismissButton = {
                SecondaryDialogButton(
                    onClick = {
                        logoutConfirmationOpen = false
                        onLogout(true)
                    }
                ) {
                    Text(stringResource(R.string.logout_keep_downloads_locked))
                }
            },
        )
}

@Composable
private fun SettingsTabRow(
    title: String,
    supporting: String,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .heightIn(min = 72.dp)
                .clickable(onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        icon()
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                supporting,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Icon(
            painter = painterResource(LucideR.drawable.lucide_ic_chevron_right),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun SettingsSectionContent(content: @Composable ColumnScope.() -> Unit) {
    Column(modifier = Modifier.fillMaxWidth(), content = content)
}

@Composable
private fun SettingsErrorText(message: Int) {
    Text(
        text = stringResource(message),
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
    )
}

@Composable
internal fun InterfaceLanguageSelector(
    selected: InterfaceLocaleMode,
    enabled: Boolean,
    onChange: (InterfaceLocaleMode) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedLabel =
        when (selected) {
            InterfaceLocaleMode.Automatic -> stringResource(R.string.interface_language_automatic)
            InterfaceLocaleMode.English -> stringResource(R.string.language_english)
            InterfaceLocaleMode.Japanese -> stringResource(R.string.language_japanese)
        }
    SettingChoiceRow(
        title = stringResource(R.string.interface_language),
        supporting = selectedLabel,
        enabled = enabled,
        onClick = { expanded = true },
    )
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        listOf(
                InterfaceLocaleMode.Automatic to R.string.interface_language_automatic,
                InterfaceLocaleMode.English to R.string.language_english,
                InterfaceLocaleMode.Japanese to R.string.language_japanese,
            )
            .forEach { (mode, label) ->
                DropdownMenuItem(
                    text = { Text(stringResource(label)) },
                    onClick = {
                        onChange(mode)
                        expanded = false
                    },
                )
            }
    }
}

@Composable
internal fun MetadataLanguageSelector(
    languages: List<String>,
    selected: String?,
    effective: String,
    enabled: Boolean,
    onChange: (String?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    SettingChoiceRow(
        title = stringResource(R.string.preferred_metadata_language),
        supporting = selected ?: stringResource(R.string.metadata_language_automatic, effective),
        enabled = enabled,
        onClick = { expanded = true },
    )
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.metadata_language_automatic, effective)) },
            onClick = {
                onChange(null)
                expanded = false
            },
        )
        languages.forEach { language ->
            DropdownMenuItem(
                text = { Text(language) },
                onClick = {
                    onChange(language)
                    expanded = false
                },
            )
        }
    }
}

@Composable
internal fun PlaybackLanguageSelector(
    title: String,
    options: List<PlaybackLanguageOption>,
    selected: String?,
    offAllowed: Boolean,
    enabled: Boolean,
    onChange: (String?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedLabel =
        when {
            selected == null -> stringResource(R.string.language_automatic)
            selected == "off" -> stringResource(R.string.subtitles_off)
            else ->
                options.firstOrNull { it.value == selected }?.label
                    ?: stringResource(R.string.language_automatic)
        }
    SettingChoiceRow(
        title = title,
        supporting = selectedLabel,
        enabled = enabled,
        onClick = { expanded = true },
    )
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.language_automatic)) },
            onClick = {
                onChange(null)
                expanded = false
            },
        )
        options.forEach { option ->
            DropdownMenuItem(
                text = { Text(option.label) },
                onClick = {
                    onChange(option.value)
                    expanded = false
                },
            )
        }
        if (offAllowed) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.subtitles_off)) },
                onClick = {
                    onChange("off")
                    expanded = false
                },
            )
        }
    }
}

@Composable
private fun <T> MobileQualitySelector(
    title: String,
    selected: T,
    options: Map<T, String>,
    onChange: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    SettingChoiceRow(
        title = title,
        supporting = options.getValue(selected),
        onClick = { expanded = true },
    )
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        options.forEach { (option, label) ->
            DropdownMenuItem(
                text = { Text(label) },
                onClick = {
                    expanded = false
                    onChange(option)
                },
            )
        }
    }
}

@Composable
private fun EngineSelector(selected: PlayerEngine, onChange: (PlayerEngine) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    SettingChoiceRow(
        title = stringResource(R.string.player_engine),
        supporting =
            if (selected == PlayerEngine.MEDIA3) {
                stringResource(R.string.player_engine_media3)
            } else {
                stringResource(R.string.player_engine_mpv)
            },
        onClick = { expanded = true },
    )
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.player_engine_media3)) },
            onClick = {
                onChange(PlayerEngine.MEDIA3)
                expanded = false
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.player_engine_mpv)) },
            onClick = {
                onChange(PlayerEngine.MPV)
                expanded = false
            },
        )
    }
}

@Composable
private fun MpvVideoOutputSelector(
    selected: MpvVideoOutput,
    onChange: (MpvVideoOutput) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    SettingChoiceRow(
        title = stringResource(R.string.player_mpv_video_output),
        supporting = mpvVideoOutputLabel(selected),
        onClick = { expanded = true },
    )
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.player_mpv_video_output_gpu)) },
            onClick = {
                onChange(MpvVideoOutput.GPU)
                expanded = false
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.player_mpv_video_output_gpu_next)) },
            onClick = {
                onChange(MpvVideoOutput.GPU_NEXT)
                expanded = false
            },
        )
    }
}

@Composable
private fun MpvVideoProfileSelector(
    selected: MpvVideoProfile,
    onChange: (MpvVideoProfile) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    SettingChoiceRow(
        title = stringResource(R.string.player_mpv_profile),
        supporting = mpvVideoProfileLabel(selected),
        onClick = { expanded = true },
    )
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.player_mpv_profile_fast)) },
            onClick = {
                onChange(MpvVideoProfile.FAST)
                expanded = false
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.player_mpv_profile_gpu_hq)) },
            onClick = {
                onChange(MpvVideoProfile.GPU_HQ)
                expanded = false
            },
        )
    }
}

@Composable
private fun MpvVideoScalerSelector(
    selected: MpvVideoScaler,
    onChange: (MpvVideoScaler) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    SettingChoiceRow(
        title = stringResource(R.string.player_mpv_scaler),
        supporting = mpvVideoScalerLabel(selected),
        onClick = { expanded = true },
    )
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.player_mpv_scaler_bilinear)) },
            onClick = {
                onChange(MpvVideoScaler.BILINEAR)
                expanded = false
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.player_mpv_scaler_lanczos)) },
            onClick = {
                onChange(MpvVideoScaler.LANCZOS)
                expanded = false
            },
        )
    }
}

@Composable
private fun mpvVideoOutputLabel(value: MpvVideoOutput): String =
    when (value) {
        MpvVideoOutput.GPU -> stringResource(R.string.player_mpv_video_output_gpu)
        MpvVideoOutput.GPU_NEXT -> stringResource(R.string.player_mpv_video_output_gpu_next)
    }

@Composable
private fun mpvVideoProfileLabel(value: MpvVideoProfile): String =
    when (value) {
        MpvVideoProfile.FAST -> stringResource(R.string.player_mpv_profile_fast)
        MpvVideoProfile.GPU_HQ -> stringResource(R.string.player_mpv_profile_gpu_hq)
    }

@Composable
private fun mpvVideoScalerLabel(value: MpvVideoScaler): String =
    when (value) {
        MpvVideoScaler.BILINEAR -> stringResource(R.string.player_mpv_scaler_bilinear)
        MpvVideoScaler.LANCZOS -> stringResource(R.string.player_mpv_scaler_lanczos)
    }

@Composable
private fun SettingChoiceRow(
    title: String,
    supporting: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .heightIn(min = 64.dp)
                .clickable(enabled = enabled, onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = supporting,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Icon(
            painter = painterResource(LucideR.drawable.lucide_ic_chevron_down),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    supporting: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = supporting,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Switch(
            enabled = enabled,
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.semantics { contentDescription = title },
        )
    }
}

@Composable
private fun SettingActionRow(
    title: String,
    supporting: String,
    actionLabel: String,
    destructive: Boolean = false,
    enabled: Boolean = true,
    loading: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = supporting,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        TextButton(
            enabled = enabled,
            onClick = onClick,
            colors =
                ButtonDefaults.textButtonColors(
                    contentColor =
                        if (destructive) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.primary
                ),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (loading) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                }
                Text(actionLabel)
            }
        }
    }
}

@Composable
private fun SettingsStatusText(
    message: Int,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Text(
        text = stringResource(message),
        color = color,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(horizontal = 16.dp),
    )
}

@Composable
internal fun SubtitleSettings(
    style: SubtitleStyle,
    onChange: (SubtitleStyle.() -> SubtitleStyle) -> Unit,
) {
    var fontExpanded by remember { mutableStateOf(false) }
    SettingChoiceRow(
        title = stringResource(R.string.subtitle_font),
        supporting = subtitleFontLabel(style.fontFamily),
        onClick = { fontExpanded = true },
    )
    DropdownMenu(expanded = fontExpanded, onDismissRequest = { fontExpanded = false }) {
        listOf(
                "sans" to R.string.subtitle_font_sans,
                "serif" to R.string.subtitle_font_serif,
                "mono" to R.string.subtitle_font_mono,
            )
            .forEach { (family, label) ->
                DropdownMenuItem(
                    text = { Text(stringResource(label)) },
                    onClick = {
                        onChange { copy(fontFamily = family) }
                        fontExpanded = false
                    },
                )
            }
    }
    Spacer(Modifier.height(16.dp))
    SettingSwitchRow(
        title = stringResource(R.string.subtitle_bold),
        supporting = stringResource(R.string.subtitle_bold_description),
        checked = style.bold,
        onCheckedChange = { onChange { copy(bold = it) } },
    )
    Spacer(Modifier.height(24.dp))
    Text(
        text = stringResource(R.string.subtitle_typography_group),
        color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
    )
    SliderRow(stringResource(R.string.subtitle_text_size), style.textScale, 50f..200f, "%d%%") {
        onChange { copy(textScale = it) }
    }
    Spacer(Modifier.height(24.dp))
    Text(
        text = stringResource(R.string.subtitle_position_group),
        color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
    )
    SliderRow(
        stringResource(R.string.subtitle_bottom_spacing),
        style.bottomSpacing,
        0f..300f,
        "%d dp",
        steps = 299,
    ) {
        onChange { copy(bottomSpacing = it) }
    }
    Spacer(Modifier.height(24.dp))
    Text(
        text = stringResource(R.string.subtitle_colors_group),
        color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
    )
    SubtitleColorField(stringResource(R.string.subtitle_font_color), style.fontColor) {
        onChange { copy(fontColor = it) }
    }
    SubtitleColorField(stringResource(R.string.subtitle_border_color), style.borderColor) {
        onChange { copy(borderColor = it) }
    }
    SliderRow(stringResource(R.string.subtitle_border_size), style.borderSize, 0f..8f, "%.0f") {
        onChange { copy(borderSize = it) }
    }
    SubtitleColorField(stringResource(R.string.subtitle_background_color), style.backgroundColor) {
        onChange { copy(backgroundColor = it) }
    }
    SliderRow(
        stringResource(R.string.subtitle_background_opacity),
        style.backgroundOpacity,
        0f..100f,
        "%d%%",
    ) {
        onChange { copy(backgroundOpacity = it) }
    }
    Spacer(Modifier.height(24.dp))
    Text(
        text = stringResource(R.string.subtitle_preview),
        color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
    )
    Text(
        text = stringResource(R.string.subtitle_preview_sample),
        color =
            runCatching { Color(android.graphics.Color.parseColor(style.fontColor)) }
                .getOrDefault(Color.White),
        fontFamily =
            when (style.fontFamily) {
                "serif" -> FontFamily.Serif
                "mono" -> FontFamily.Monospace
                else -> FontFamily.SansSerif
            },
        fontWeight = if (style.bold) FontWeight.Bold else FontWeight.Normal,
        fontSize = (20f * style.textScale / 100f).sp,
        modifier =
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(16.dp),
    )
}

@Composable
private fun subtitleFontLabel(family: String): String =
    stringResource(
        when (family) {
            "serif" -> R.string.subtitle_font_serif
            "mono" -> R.string.subtitle_font_mono
            else -> R.string.subtitle_font_sans
        }
    )

@Composable
internal fun ClearWatchHistoryDialog(
    clearing: Boolean,
    error: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AppAlertDialog(
        onDismissRequest = { if (!clearing) onDismiss() },
        title = { Text(stringResource(R.string.clear_watch_history_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.clear_watch_history_description))
                if (error) {
                    Text(
                        text = stringResource(R.string.clear_watch_history_failed),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            PrimaryDialogButton(
                onClick = onConfirm,
                enabled = !clearing,
            ) {
                Text(stringResource(R.string.clear_watch_history_confirm))
            }
        },
        dismissButton = {
            SecondaryDialogButton(onClick = onDismiss, enabled = !clearing) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun SliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    format: String,
    steps: Int = 0,
    onChange: (Float) -> Unit,
) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(
                if (format.contains("%d")) format.format(value.toInt()) else format.format(value),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelLarge,
            )
        }
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            steps = steps,
            modifier = Modifier.semantics { contentDescription = label },
        )
    }
}
