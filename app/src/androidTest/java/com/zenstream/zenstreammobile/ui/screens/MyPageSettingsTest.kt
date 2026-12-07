package com.zenstream.zenstreammobile.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.platform.app.InstrumentationRegistry
import com.zenstream.zenstreammobile.BuildConfig
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.data.InterfaceLocaleMode
import com.zenstream.zenstreammobile.data.MobileMusicQuality
import com.zenstream.zenstreammobile.data.MobileVideoQuality
import com.zenstream.zenstreammobile.data.UpdateChannel
import com.zenstream.zenstreammobile.model.MpvVideoOutput
import com.zenstream.zenstreammobile.model.MpvVideoProfile
import com.zenstream.zenstreammobile.model.MpvVideoScaler
import com.zenstream.zenstreammobile.model.PlayerEngine
import com.zenstream.zenstreammobile.model.SubtitleStyle
import com.zenstream.zenstreammobile.ui.SettingsUiState
import com.zenstream.zenstreammobile.ui.theme.ZenStreamTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MyPageSettingsTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun settingsTabsShowAllGroupsAndOpenRequestedPage() {
        var selected: MyPageSettingsSection? = null
        composeRule.setContent {
            ZenStreamTheme {
                MyPageSettingsTabs(onOpenSection = { selected = it })
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.onNodeWithText(context.getString(R.string.appearance_group)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.player_group)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.home)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.subtitles_group)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.privacy_group)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.updates_group)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.home)).performClick()
        composeRule.runOnIdle { assertEquals(MyPageSettingsSection.Home, selected) }
    }

    @Test
    fun logoutExplainsAndReportsBothDownloadPolicies() {
        var keepLocked: Boolean? = null
        composeRule.setContent {
            ZenStreamTheme { MyPageSettingsFooter(onLogout = { keepLocked = it }) }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.onNodeWithText(context.getString(R.string.logout)).performClick()
        composeRule
            .onNodeWithText(context.getString(R.string.logout_download_policy_description))
            .assertIsDisplayed()
        composeRule
            .onNodeWithText(context.getString(R.string.logout_keep_downloads_locked))
            .performClick()
        composeRule.runOnIdle { assertEquals(true, keepLocked) }

        composeRule.onNodeWithText(context.getString(R.string.logout)).performClick()
        composeRule
            .onNodeWithText(context.getString(R.string.logout_remove_downloads))
            .performClick()
        composeRule.runOnIdle { assertEquals(false, keepLocked) }
    }

    @Test
    fun mpvAdvancedSettingsAreShownOnlyForMpvAndCanBeChanged() {
        var state by
            mutableStateOf(
                SettingsUiState(
                    playerEngine = PlayerEngine.MPV,
                    mpvVideoOutput = MpvVideoOutput.GPU,
                    mpvVideoProfile = MpvVideoProfile.FAST,
                    mpvVideoScaler = MpvVideoScaler.BILINEAR,
                )
            )
        composeRule.setContent {
            ZenStreamTheme {
                MyPageSettingsContent(
                    section = MyPageSettingsSection.Player,
                    state = state,
                    onInterfaceLocaleChange = {},
                    onMetadataLanguageChange = {},
                    onPlaybackPreferenceChange = { _, _ -> },
                    onPlayerEngineChange = { state = state.copy(playerEngine = it) },
                    onMpvVideoOutputChange = { state = state.copy(mpvVideoOutput = it) },
                    onMpvVideoProfileChange = { state = state.copy(mpvVideoProfile = it) },
                    onMpvVideoScalerChange = { state = state.copy(mpvVideoScaler = it) },
                    onShowDebugIconChange = {},
                    onAutoplayNextEpisodeChange = {},
                    onAutomaticPictureInPictureChange = {
                        state = state.copy(automaticPictureInPicture = it)
                    },
                    onCheckForUpdatesOnStartupChange = {},
                    onWatchHistoryChange = {},
                    onClearWatchHistory = {},
                    onSubtitleChange = {},
                )
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val outputTitle = context.getString(R.string.player_mpv_video_output)
        val gpuNext = context.getString(R.string.player_mpv_video_output_gpu_next)
        composeRule.onNodeWithText(outputTitle).assertIsDisplayed().performClick()
        composeRule.onNodeWithText(gpuNext).performClick()
        composeRule.runOnIdle { assertEquals(MpvVideoOutput.GPU_NEXT, state.mpvVideoOutput) }
        composeRule
            .onNodeWithText(context.getString(R.string.player_mpv_advanced_warning))
            .assertIsDisplayed()

        composeRule.runOnIdle { state = state.copy(playerEngine = PlayerEngine.MEDIA3) }
        composeRule.onNodeWithText(outputTitle).assertDoesNotExist()
        composeRule
            .onNodeWithText(context.getString(R.string.player_mpv_advanced_warning))
            .assertDoesNotExist()
    }

    @Test
    fun streamingControlsDefaultToWifiOnlyOffAndBothQualitiesAuto() {
        var state by mutableStateOf(SettingsUiState(playerEngine = PlayerEngine.MEDIA3))
        composeRule.setContent {
            ZenStreamTheme {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    MyPageSettingsContent(
                        section = MyPageSettingsSection.Player,
                        state = state,
                        onInterfaceLocaleChange = {},
                        onMetadataLanguageChange = {},
                        onPlaybackPreferenceChange = { _, _ -> },
                        onPlayerEngineChange = {},
                        onMpvVideoOutputChange = {},
                        onMpvVideoProfileChange = {},
                        onMpvVideoScalerChange = {},
                        onShowDebugIconChange = {},
                        onAutoplayNextEpisodeChange = {},
                        onAutomaticPictureInPictureChange = {},
                        onWifiOnlyStreamingChange = {
                            state =
                                state.copy(
                                    mobileStreamingSettings =
                                        state.mobileStreamingSettings.copy(wifiOnly = it)
                                )
                        },
                        onMobileMusicQualityChange = {
                            state =
                                state.copy(
                                    mobileStreamingSettings =
                                        state.mobileStreamingSettings.copy(music = it)
                                )
                        },
                        onMobileVideoQualityChange = {
                            state =
                                state.copy(
                                    mobileStreamingSettings =
                                        state.mobileStreamingSettings.copy(video = it)
                                )
                        },
                        onCheckForUpdatesOnStartupChange = {},
                        onWatchHistoryChange = {},
                        onClearWatchHistory = {},
                        onSubtitleChange = {},
                    )
                }
            }
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val wifi =
            composeRule.onNodeWithContentDescription(
                context.getString(R.string.wifi_only_streaming)
            )
        wifi.performScrollTo().assertIsOff().performClick()
        wifi.assertIsOn()
        composeRule.runOnIdle {
            assertEquals(MobileMusicQuality.AUTO, state.mobileStreamingSettings.music)
            assertEquals(MobileVideoQuality.AUTO, state.mobileStreamingSettings.video)
        }
        composeRule
            .onNodeWithText(context.getString(R.string.mobile_music_quality))
            .performScrollTo()
            .performClick()
        composeRule
            .onNodeWithText(context.getString(R.string.mobile_music_quality_bitrate, 96))
            .performClick()
        composeRule
            .onNodeWithText(context.getString(R.string.mobile_video_quality))
            .performScrollTo()
            .performClick()
        composeRule
            .onNodeWithText(context.getString(R.string.mobile_video_quality_resolution, 480))
            .performClick()
        composeRule.runOnIdle {
            assertEquals(MobileMusicQuality.AAC_96, state.mobileStreamingSettings.music)
            assertEquals(MobileVideoQuality.P480, state.mobileStreamingSettings.video)
        }
    }

    @Test
    fun automaticPictureInPictureSettingCanBeTurnedOff() {
        var state by mutableStateOf(SettingsUiState(playerEngine = PlayerEngine.MEDIA3))
        composeRule.setContent {
            ZenStreamTheme {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    MyPageSettingsContent(
                        section = MyPageSettingsSection.Player,
                        state = state,
                        onInterfaceLocaleChange = {},
                        onMetadataLanguageChange = {},
                        onPlaybackPreferenceChange = { _, _ -> },
                        onPlayerEngineChange = {},
                        onMpvVideoOutputChange = {},
                        onMpvVideoProfileChange = {},
                        onMpvVideoScalerChange = {},
                        onShowDebugIconChange = {},
                        onAutoplayNextEpisodeChange = {},
                        onAutomaticPictureInPictureChange = {
                            state = state.copy(automaticPictureInPicture = it)
                        },
                        onMeteredAudioDataSaverChange = {
                            state = state.copy(meteredAudioDataSaver = it)
                        },
                        onNetworkAwareVideoStartChange = {
                            state = state.copy(networkAwareVideoStart = it)
                        },
                        onCheckForUpdatesOnStartupChange = {},
                        onWatchHistoryChange = {},
                        onClearWatchHistory = {},
                        onSubtitleChange = {},
                    )
                }
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule
            .onNodeWithText(context.getString(R.string.automatic_picture_in_picture))
            .performScrollTo()
            .assertIsDisplayed()
        val pip =
            composeRule.onNodeWithContentDescription(
                context.getString(R.string.automatic_picture_in_picture)
            )
        val dataSaver =
            composeRule.onNodeWithContentDescription(context.getString(R.string.audio_data_saver))
        val networkAware =
            composeRule.onNodeWithContentDescription(
                context.getString(R.string.network_aware_video_start)
            )
        pip.performScrollTo().assertIsDisplayed().assertIsOn().performClick().assertIsOff()
        dataSaver.performScrollTo().assertIsDisplayed().assertIsOff().performClick().assertIsOn()
        networkAware.performScrollTo().assertIsDisplayed().assertIsOff().performClick().assertIsOn()
        composeRule.runOnIdle {
            assertFalse(state.automaticPictureInPicture)
            assertTrue(state.meteredAudioDataSaver)
            assertTrue(state.networkAwareVideoStart)
        }
    }

    @Test
    fun calendarEntryUsesTheMyPageRowPatternAndOpensTheCalendar() {
        var opened = false
        composeRule.setContent {
            ZenStreamTheme {
                MyPageCalendarEntry(onOpen = { opened = true })
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.onNodeWithText(context.getString(R.string.calendar)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.calendar)).performClick()
        composeRule.runOnIdle { assertTrue(opened) }
    }

    @Test
    fun serviceEntriesShowCalendarAndNotificationCenter() {
        var calendarOpened = false
        var notificationsOpened = false
        composeRule.setContent {
            ZenStreamTheme {
                MyPageServiceEntries(
                    onOpenCalendar = { calendarOpened = true },
                    onOpenNotifications = { notificationsOpened = true },
                )
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.onNodeWithText(context.getString(R.string.calendar)).assertIsDisplayed()
        composeRule
            .onNodeWithText(context.getString(R.string.notification_center))
            .assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.notification_center)).performClick()
        composeRule.runOnIdle {
            assertTrue(!calendarOpened)
            assertTrue(notificationsOpened)
        }
    }

    @Test
    fun settingsFooterShowsVersionAndConfirmsLogoutPolicy() {
        var keepDownloadsLocked: Boolean? = null
        composeRule.setContent {
            ZenStreamTheme {
                MyPageSettingsFooter(onLogout = { keepDownloadsLocked = it })
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val versionFooter =
            context.getString(R.string.settings_version_value, BuildConfig.ZENSTREAM_VERSION)
        composeRule.onNodeWithText(versionFooter).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.logout)).performClick()
        composeRule
            .onNodeWithText(context.getString(R.string.logout_download_policy_description))
            .assertIsDisplayed()
        composeRule
            .onNodeWithText(context.getString(R.string.logout_remove_downloads))
            .performClick()
        composeRule.runOnIdle { assertEquals(false, keepDownloadsLocked) }
    }

    @Test
    fun interfaceLanguageSelectorReturnsTheChosenDeviceMode() {
        var selected = InterfaceLocaleMode.Automatic
        composeRule.setContent {
            ZenStreamTheme {
                InterfaceLanguageSelector(
                    selected = selected,
                    enabled = true,
                    onChange = { selected = it },
                )
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.onNodeWithText(context.getString(R.string.interface_language)).performClick()
        composeRule
            .onNode(
                hasText(context.getString(R.string.interface_language_automatic)) and
                    SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)
            )
            .assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.language_japanese)).performClick()
        composeRule.runOnIdle { assertEquals(InterfaceLocaleMode.Japanese, selected) }
    }

    @Test
    fun metadataLanguageSheetCanSelectAndClearAnExplicitPreference() {
        var selected by mutableStateOf<String?>(null)
        composeRule.setContent {
            ZenStreamTheme {
                MetadataLanguageSelector(
                    languages = listOf("en", "ja"),
                    selected = selected,
                    effective = "ja",
                    enabled = true,
                    onChange = { selected = it },
                )
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val row =
            composeRule.onNodeWithText(context.getString(R.string.preferred_metadata_language))
        row.performClick()
        composeRule.onNodeWithText("en").performClick()
        composeRule.runOnIdle { assertEquals("en", selected) }

        row.performClick()
        val automatic = context.getString(R.string.metadata_language_automatic, "ja")
        composeRule.onNodeWithText(automatic).performClick()
        composeRule.runOnIdle { assertEquals(null, selected) }
    }

    @Test
    fun updatesPageShowsTheSelectedChannelInItsBottomSheet() {
        var state by mutableStateOf(SettingsUiState())
        composeRule.setContent {
            ZenStreamTheme {
                MyPageSettingsContent(
                    section = MyPageSettingsSection.Updates,
                    state = state,
                    onInterfaceLocaleChange = {},
                    onMetadataLanguageChange = {},
                    onPlaybackPreferenceChange = { _, _ -> },
                    onPlayerEngineChange = {},
                    onMpvVideoOutputChange = {},
                    onMpvVideoProfileChange = {},
                    onMpvVideoScalerChange = {},
                    onShowDebugIconChange = {},
                    onAutoplayNextEpisodeChange = {},
                    onAutomaticPictureInPictureChange = {},
                    onCheckForUpdatesOnStartupChange = {},
                    onWatchHistoryChange = {},
                    onClearWatchHistory = {},
                    onSubtitleChange = {},
                    onUpdateChannelChange = { state = state.copy(updateChannel = it) },
                )
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val channelRow = composeRule.onNodeWithText(context.getString(R.string.update_channel))
        val preview = context.getString(R.string.update_channel_preview)
        channelRow.performClick()
        composeRule.onNodeWithText(preview).performClick()
        composeRule.runOnIdle { assertEquals(UpdateChannel.PREVIEW, state.updateChannel) }

        channelRow.performClick()
        composeRule
            .onNode(
                hasText(preview) and
                    SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)
            )
            .assertIsDisplayed()
    }

    @Test
    fun subtitleColorFieldOpensVisualPickerAndRgbSliderUpdatesColor() {
        var selected by mutableStateOf("#ffffff")
        composeRule.setContent {
            ZenStreamTheme {
                SubtitleColorField(
                    label = "Text color",
                    value = selected,
                    onChange = { selected = it },
                )
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.onNodeWithText("Text color").performClick()
        composeRule
            .onNodeWithText(context.getString(R.string.subtitle_color_picker_title, "Text color"))
            .assertIsDisplayed()
        composeRule
            .onNodeWithContentDescription(
                context.getString(R.string.subtitle_color_value, "#ffffff")
            )
            .assertIsDisplayed()
        val redChannel =
            context.getString(
                R.string.subtitle_color_slider,
                context.getString(R.string.subtitle_color_red),
            )
        composeRule.onNodeWithContentDescription(redChannel).assertIsDisplayed()

        composeRule.onNodeWithContentDescription(redChannel).performSemanticsAction(
            SemanticsActions.SetProgress
        ) {
            it(128f)
        }
        composeRule.runOnIdle { assertEquals("#80ffff", selected) }
    }

    @Test
    fun subtitleBottomSpacingSliderUsesWholeDpValues() {
        var style by mutableStateOf(SubtitleStyle())
        composeRule.setContent {
            ZenStreamTheme {
                SubtitleSettings(
                    style = style,
                    onChange = { style = it(style) },
                )
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val label = context.getString(R.string.subtitle_bottom_spacing)
        composeRule.onNodeWithText(label).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(label).performSemanticsAction(
            SemanticsActions.SetProgress
        ) {
            it(217f)
        }
        composeRule.runOnIdle { assertEquals(217f, style.bottomSpacing) }
    }

    @Test
    fun changePasswordFormValidatesAndCompletes() {
        var submitted = false
        var continueToLogin = false
        composeRule.setContent {
            ZenStreamTheme {
                ChangePasswordForm(
                    onSubmitPasswordChange = { _, _, _ -> submitted = true },
                    onClose = {},
                    onContinueToLogin = { continueToLogin = true },
                )
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fields = composeRule.onAllNodes(hasSetTextAction(), useUnmergedTree = true)
        fields[0].performTextInput("current-password")
        fields[1].performTextInput("short")
        fields[2].performTextInput("short")
        composeRule.onNodeWithText(context.getString(R.string.save)).performClick()
        composeRule
            .onNodeWithText(context.getString(R.string.password_too_short))
            .assertIsDisplayed()

        fields[1].performTextInput("new-password")
        fields[2].performTextInput("new-password")
        composeRule.onNodeWithText(context.getString(R.string.save)).performClick()
        composeRule.waitForIdle()
        composeRule.runOnIdle { assertTrue(submitted) }
        composeRule.onNodeWithText(context.getString(R.string.password_changed)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.continue_to_login)).performClick()
        composeRule.runOnIdle { assertTrue(continueToLogin) }
    }
}
