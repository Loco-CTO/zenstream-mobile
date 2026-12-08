package com.zenstream.zenstreammobile.ui

import com.zenstream.zenstreammobile.data.InterfaceLocaleMode
import com.zenstream.zenstreammobile.data.InterfaceLocalePreference
import com.zenstream.zenstreammobile.data.MetadataPreference
import com.zenstream.zenstreammobile.data.MobileMusicQuality
import com.zenstream.zenstreammobile.data.MobileStreamingSettings
import com.zenstream.zenstreammobile.data.MobileVideoQuality
import com.zenstream.zenstreammobile.data.PlaybackPreference
import com.zenstream.zenstreammobile.data.SettingsDataSource
import com.zenstream.zenstreammobile.data.UpdateChannel
import com.zenstream.zenstreammobile.model.MpvVideoOutput
import com.zenstream.zenstreammobile.model.MpvVideoProfile
import com.zenstream.zenstreammobile.model.MpvVideoScaler
import com.zenstream.zenstreammobile.model.PlayerEngine
import com.zenstream.zenstreammobile.model.SubtitleStyle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        kotlinx.coroutines.Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        kotlinx.coroutines.Dispatchers.resetMain()
    }

    @Test
    fun networkAwareVideoStartUpdatesIndependentlyOfMusicDataSaver() = runTest {
        val source = FakeSettingsDataSource()
        val viewModel = SettingsViewModel(source)
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.networkAwareVideoStart)
        viewModel.setNetworkAwareVideoStart(true)
        advanceUntilIdle()
        assertTrue(source.networkAwareVideoStart.value)
        assertTrue(viewModel.uiState.value.networkAwareVideoStart)
        assertFalse(viewModel.uiState.value.meteredAudioDataSaver)
    }

    @Test
    fun meteredMusicDataSaverIsOptInAndSavesDeviceSetting() = runTest {
        val source = FakeSettingsDataSource()
        val viewModel = SettingsViewModel(source)
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.meteredAudioDataSaver)
        viewModel.setMeteredAudioDataSaver(true)
        advanceUntilIdle()
        assertTrue(source.meteredAudioDataSaver.value)
        assertTrue(viewModel.uiState.value.meteredAudioDataSaver)
    }

    @Test
    fun failedPreferenceSavesRollbackToTheLastConfirmedValues() = runTest {
        val source = FakeSettingsDataSource()
        val viewModel = SettingsViewModel(source)
        advanceUntilIdle()
        source.localeSave = { error("locale failed") }
        source.metadataSave = { error("metadata failed") }

        viewModel.setInterfaceLocaleMode(InterfaceLocaleMode.Japanese)
        advanceUntilIdle()
        assertEquals(InterfaceLocaleMode.Automatic, viewModel.uiState.value.interfaceLocaleMode)
        assertTrue(viewModel.uiState.value.interfaceLocaleSaveError)

        viewModel.setMetadataLanguage("ja")
        advanceUntilIdle()
        assertEquals(null, viewModel.uiState.value.metadataLanguage)
        assertTrue(viewModel.uiState.value.metadataSaveError)
    }

    @Test
    fun localeSavesAreSerializedAndOnlyTheLatestResultUpdatesState() = runTest {
        val firstSave = CompletableDeferred<Unit>()
        val requests = mutableListOf<InterfaceLocaleMode>()
        val source = FakeSettingsDataSource()
        source.localeSave = { mode ->
            requests += mode
            if (mode == InterfaceLocaleMode.English) firstSave.await()
            source.interfaceLocaleMode.value = mode
            InterfaceLocalePreference(mode, mode.storageValue, source.metadataPreference)
        }
        val viewModel = SettingsViewModel(source)
        advanceUntilIdle()

        viewModel.setInterfaceLocaleMode(InterfaceLocaleMode.English)
        runCurrent()
        viewModel.setInterfaceLocaleMode(InterfaceLocaleMode.Japanese)
        runCurrent()
        assertTrue(viewModel.uiState.value.interfaceLocaleSaving)

        firstSave.complete(Unit)
        advanceUntilIdle()

        assertEquals(
            listOf(InterfaceLocaleMode.English, InterfaceLocaleMode.Japanese),
            requests,
        )
        assertEquals(InterfaceLocaleMode.Japanese, viewModel.uiState.value.interfaceLocaleMode)
        assertFalse(viewModel.uiState.value.interfaceLocaleSaving)
    }

    @Test
    fun localeRefreshCannotOverwriteANewerMetadataSave() = runTest {
        val localeSave = CompletableDeferred<Unit>()
        val source = FakeSettingsDataSource()
        source.localeSave = { mode ->
            localeSave.await()
            source.interfaceLocaleMode.value = mode
            InterfaceLocalePreference(
                mode,
                "ja",
                MetadataPreference(listOf("en", "ja"), null, "en"),
            )
        }
        val viewModel = SettingsViewModel(source)
        advanceUntilIdle()

        viewModel.setInterfaceLocaleMode(InterfaceLocaleMode.Japanese)
        runCurrent()
        viewModel.setMetadataLanguage("ja")
        runCurrent()
        assertEquals("ja", viewModel.uiState.value.metadataLanguage)

        localeSave.complete(Unit)
        advanceUntilIdle()

        assertEquals("ja", viewModel.uiState.value.metadataLanguage)
        assertEquals("ja", viewModel.uiState.value.effectiveMetadataLanguage)
        assertFalse(viewModel.uiState.value.metadataSaving)
    }

    @Test
    fun startupUpdatePreferenceIsPersistedAndReflectedInState() = runTest {
        val source = FakeSettingsDataSource()
        val viewModel = SettingsViewModel(source)
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.checkForUpdatesOnStartup)
        viewModel.setCheckForUpdatesOnStartup(false)
        advanceUntilIdle()

        assertFalse(source.checkForUpdatesOnStartup.value)
        assertFalse(viewModel.uiState.value.checkForUpdatesOnStartup)
    }

    @Test
    fun previewUpdateChannelIsPersistedAndReflectedInState() = runTest {
        val source = FakeSettingsDataSource()
        val viewModel = SettingsViewModel(source)
        advanceUntilIdle()

        assertEquals(UpdateChannel.STABLE, viewModel.uiState.value.updateChannel)
        viewModel.setUpdateChannel(UpdateChannel.PREVIEW)
        advanceUntilIdle()

        assertEquals(UpdateChannel.PREVIEW, source.updateChannel.value)
        assertEquals(UpdateChannel.PREVIEW, viewModel.uiState.value.updateChannel)
    }

    @Test
    fun autoplayAndWatchHistoryPreferencesAreReflectedInState() = runTest {
        val source = FakeSettingsDataSource()
        val viewModel = SettingsViewModel(source)
        advanceUntilIdle()

        viewModel.setAutoplayNextEpisode(false)
        viewModel.setWatchHistoryEnabled(false)
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.autoplayNextEpisode)
        assertFalse(viewModel.uiState.value.watchHistoryEnabled)
        assertFalse(viewModel.uiState.value.watchHistorySaving)
    }

    @Test
    fun automaticPictureInPicturePreferenceIsPersistedAndReflectedInState() = runTest {
        val source = FakeSettingsDataSource()
        val viewModel = SettingsViewModel(source)
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.automaticPictureInPicture)
        viewModel.setAutomaticPictureInPicture(false)
        advanceUntilIdle()

        assertFalse(source.automaticPictureInPicture.value)
        assertFalse(viewModel.uiState.value.automaticPictureInPicture)
    }

    @Test
    fun mpvRenderingSettingsArePersistedAndReflectedInState() = runTest {
        val source = FakeSettingsDataSource()
        val viewModel = SettingsViewModel(source)
        advanceUntilIdle()

        viewModel.setMpvVideoOutput(MpvVideoOutput.GPU_NEXT)
        viewModel.setMpvVideoProfile(MpvVideoProfile.GPU_HQ)
        viewModel.setMpvVideoScaler(MpvVideoScaler.LANCZOS)
        advanceUntilIdle()

        assertEquals(MpvVideoOutput.GPU_NEXT, source.mpvVideoOutput.value)
        assertEquals(MpvVideoProfile.GPU_HQ, source.mpvVideoProfile.value)
        assertEquals(MpvVideoScaler.LANCZOS, source.mpvVideoScaler.value)
        assertEquals(MpvVideoOutput.GPU_NEXT, viewModel.uiState.value.mpvVideoOutput)
        assertEquals(MpvVideoProfile.GPU_HQ, viewModel.uiState.value.mpvVideoProfile)
        assertEquals(MpvVideoScaler.LANCZOS, viewModel.uiState.value.mpvVideoScaler)
    }

    @Test
    fun subtitleBottomSpacingUpdatesAndUsesTheExistingSavePath() = runTest {
        val saved = mutableListOf<SubtitleStyle>()
        val source =
            FakeSettingsDataSource().also {
                it.subtitleSave = { style ->
                    saved += style
                    style
                }
            }
        val viewModel = SettingsViewModel(source)
        advanceUntilIdle()

        viewModel.updateSubtitle { copy(bottomSpacing = 217f) }
        advanceUntilIdle()

        assertEquals(217f, viewModel.uiState.value.subtitleStyle.bottomSpacing)
        assertEquals(217f, saved.single().bottomSpacing)
    }

    @Test
    fun leavingPlayerPreferenceDefaultsToMiniAndPersistsStopChoice() = runTest {
        val source = FakeSettingsDataSource()
        val viewModel = SettingsViewModel(source)
        advanceUntilIdle()
        assertEquals(true, viewModel.uiState.value.continueVideoInMiniPlayer)
        viewModel.setContinueVideoInMiniPlayer(false)
        advanceUntilIdle()
        assertEquals(false, source.continueVideoInMiniPlayer.value)
        assertEquals(false, viewModel.uiState.value.continueVideoInMiniPlayer)
    }
}

private class FakeSettingsDataSource : SettingsDataSource {
    override val interfaceLocaleMode = MutableStateFlow(InterfaceLocaleMode.Automatic)
    override val playerEngine = MutableStateFlow(PlayerEngine.MEDIA3)
    override val mpvVideoOutput = MutableStateFlow(MpvVideoOutput.GPU)
    override val mpvVideoProfile = MutableStateFlow(MpvVideoProfile.FAST)
    override val mpvVideoScaler = MutableStateFlow(MpvVideoScaler.BILINEAR)
    override val showDebugIcon = MutableStateFlow(false)
    override val autoplayNextEpisode = MutableStateFlow(true)
    override val continueVideoInMiniPlayer = MutableStateFlow(true)
    override val automaticPictureInPicture = MutableStateFlow(true)
    override val checkForUpdatesOnStartup = MutableStateFlow(true)
    override val updateChannel = MutableStateFlow(UpdateChannel.STABLE)
    override val mobileStreamingSettings = MutableStateFlow(MobileStreamingSettings())

    override suspend fun saveWifiOnlyStreaming(enabled: Boolean) {
        mobileStreamingSettings.value = mobileStreamingSettings.value.copy(wifiOnly = enabled)
    }

    override suspend fun saveMobileMusicQuality(quality: MobileMusicQuality) {
        mobileStreamingSettings.value = mobileStreamingSettings.value.copy(music = quality)
    }

    override suspend fun saveMobileVideoQuality(quality: MobileVideoQuality) {
        mobileStreamingSettings.value = mobileStreamingSettings.value.copy(video = quality)
    }

    override val meteredAudioDataSaver = MutableStateFlow(false)
    override val networkAwareVideoStart = MutableStateFlow(false)
    override val watchHistoryEnabled = MutableStateFlow(true)
    var metadataPreference = MetadataPreference(listOf("en", "ja"), null, "en")
    var localeSave: suspend (InterfaceLocaleMode) -> InterfaceLocalePreference = { mode ->
        interfaceLocaleMode.value = mode
        InterfaceLocalePreference(mode, mode.storageValue, metadataPreference)
    }
    var metadataSave: suspend (String?) -> MetadataPreference = { language ->
        metadataPreference = MetadataPreference(listOf("en", "ja"), language, language ?: "en")
        metadataPreference
    }
    var subtitleSave: suspend (SubtitleStyle) -> SubtitleStyle = { it }
    var playbackPreference = PlaybackPreference(null, null, emptyList(), emptyList())

    override suspend fun loadMetadataPreference() = metadataPreference

    override suspend fun saveMetadataPreference(language: String?) = metadataSave(language)

    override suspend fun saveInterfaceLocaleMode(mode: InterfaceLocaleMode) = localeSave(mode)

    override suspend fun savePlayerEngine(engine: PlayerEngine) {
        playerEngine.value = engine
    }

    override suspend fun saveMpvVideoOutput(output: MpvVideoOutput) {
        mpvVideoOutput.value = output
    }

    override suspend fun saveMpvVideoProfile(profile: MpvVideoProfile) {
        mpvVideoProfile.value = profile
    }

    override suspend fun saveMpvVideoScaler(scaler: MpvVideoScaler) {
        mpvVideoScaler.value = scaler
    }

    override suspend fun saveShowDebugIcon(enabled: Boolean) {
        showDebugIcon.value = enabled
    }

    override suspend fun saveAutoplayNextEpisode(enabled: Boolean) {
        autoplayNextEpisode.value = enabled
    }

    override suspend fun saveContinueVideoInMiniPlayer(enabled: Boolean) {
        continueVideoInMiniPlayer.value = enabled
    }

    override suspend fun saveAutomaticPictureInPicture(enabled: Boolean) {
        automaticPictureInPicture.value = enabled
    }

    override suspend fun saveUpdateChannel(channel: UpdateChannel) {
        updateChannel.value = channel
    }

    override suspend fun saveCheckForUpdatesOnStartup(enabled: Boolean) {
        checkForUpdatesOnStartup.value = enabled
    }

    override suspend fun saveMeteredAudioDataSaver(enabled: Boolean) {
        meteredAudioDataSaver.value = enabled
    }

    override suspend fun saveNetworkAwareVideoStart(enabled: Boolean) {
        networkAwareVideoStart.value = enabled
    }

    override suspend fun loadWatchHistoryPreference() = watchHistoryEnabled.value

    override suspend fun saveWatchHistoryPreference(enabled: Boolean): Boolean {
        watchHistoryEnabled.value = enabled
        return enabled
    }

    override suspend fun clearWatchHistory() = Unit

    override suspend fun loadSubtitleStyle() = SubtitleStyle()

    override suspend fun saveSubtitleStyle(style: SubtitleStyle) = subtitleSave(style)

    override suspend fun loadPlaybackPreference() = playbackPreference

    override suspend fun savePlaybackPreference(
        audioLanguage: String?,
        subtitleLanguage: String?,
    ): PlaybackPreference {
        playbackPreference = playbackPreference.copy(audioLanguage, subtitleLanguage)
        return playbackPreference
    }
}
