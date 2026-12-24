package com.zenstream.zenstreammobile.offline

import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.platform.app.InstrumentationRegistry
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.ui.theme.ZenStreamTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class OfflineDownloadUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun automaticMediaSettingDefaultsOffAndRemainsUsableWithLargeText() {
        verifyAutomaticMediaSetting(false, 1.5f)
    }

    @Test
    fun automaticMediaSettingRemainsUsableInLandscape() {
        verifyAutomaticMediaSetting(true, 1f)
    }

    private fun verifyAutomaticMediaSetting(landscape: Boolean, fontScale: Float) {
        compose.activity.requestedOrientation =
            if (landscape) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        compose.waitUntil(5000) {
            compose.activity.resources.configuration.orientation ==
                if (landscape) android.content.res.Configuration.ORIENTATION_LANDSCAPE
                else android.content.res.Configuration.ORIENTATION_PORTRAIT
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val runtime = OfflineRuntime.get(context)
        val oldAuto = runtime.connection.autoUpdateMedia.value
        val previous = runBlocking { runtime.connection.state.first { it.initialized } }
        val profile =
            OfflineProfile(
                OfflineProfile.identity("update-ui", "user"),
                "update-ui",
                "user",
                "https://example.invalid",
                "Download updates",
            )
        runBlocking {
            runtime.database.offline().putProfile(profile)
            runtime.connection.selectProfile(profile.id)
            runtime.connection.setModeAndAwait(ConnectionMode.OFFLINE)
            runtime.setAutoUpdateMedia(false)
        }
        try {
            compose.setContent {
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.ui.platform.LocalDensity provides
                        androidx.compose.ui.unit.Density(
                            androidx.compose.ui.platform.LocalDensity.current.density,
                            fontScale,
                        )
                ) {
                    ZenStreamTheme { DownloadSettings(runtime, profile, listOf(profile)) }
                }
            }
            val label = context.getString(R.string.offline_auto_media_updates)
            compose
                .onNodeWithContentDescription(label)
                .performScrollTo()
                .assertIsOff()
                .performClick()
            compose.waitUntil(5000) { runtime.connection.autoUpdateMedia.value }
            compose.onNodeWithContentDescription(label).assertIsOn()
            compose
                .onNodeWithText(context.getString(R.string.offline_refresh_metadata))
                .performScrollTo()
                .assertIsDisplayed()
            val image = compose.onRoot().captureToImage().asAndroidBitmap()
            java.io
                .File(
                    context.filesDir,
                    if (landscape) "download-update-settings-landscape.png"
                    else "download-update-settings-large-text.png",
                )
                .outputStream()
                .use {
                    image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                }
            compose
                .onNodeWithText(context.getString(R.string.offline_refresh_metadata))
                .performScrollTo()
                .assertIsDisplayed()
        } finally {
            runBlocking {
                runtime.setAutoUpdateMedia(oldAuto)
                runtime.storage.removeProfile(profile.id)
                runtime.connection.selectProfile(previous.profile)
                runtime.connection.setModeAndAwait(previous.mode)
            }
        }
    }

    @Test
    fun downloadSettingsSheetChangesTheSelectedProfile() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val runtime = OfflineRuntime.get(context)
        val previous = runBlocking { runtime.connection.state.first { it.initialized } }
        val serverInstance = "profile-picker"
        val first =
            OfflineProfile(
                OfflineProfile.identity(serverInstance, "primary"),
                serverInstance,
                "primary",
                "https://primary.example.invalid",
                "Primary",
            )
        val second =
            OfflineProfile(
                OfflineProfile.identity(serverInstance, "backup"),
                serverInstance,
                "backup",
                "https://backup.example.invalid",
                "Backup",
            )
        try {
            runBlocking {
                runtime.database.offline().putProfile(first)
                runtime.database.offline().putProfile(second)
                runtime.connection.selectProfile(first.id)
                runtime.connection.setModeAndAwait(ConnectionMode.OFFLINE)
            }
            compose.setContent {
                ZenStreamTheme { DownloadSettings(runtime, first, listOf(first, second)) }
            }

            compose.onNodeWithText(context.getString(R.string.profile)).performClick()
            compose.onNodeWithText("Backup · backup.example.invalid").performClick()
            compose.waitUntil(5_000) { runtime.connection.state.value.profile == second.id }
        } finally {
            runBlocking {
                runtime.storage.removeProfile(first.id)
                runtime.storage.removeProfile(second.id)
                runtime.connection.selectProfile(previous.profile)
                runtime.connection.setModeAndAwait(previous.mode)
            }
        }
    }

    @Test
    fun downloadsRemainNavigableWhenExplicitlyOffline() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val runtime = OfflineRuntime.get(context)
        val profile = OfflineProfile.identity("offline-ui-test", "user")
        val previous = runBlocking { runtime.connection.state.first { it.initialized } }
        runBlocking {
            runtime.database
                .offline()
                .putProfile(
                    OfflineProfile(
                        profile,
                        "offline-ui-test",
                        "user",
                        "https://example.invalid",
                        "Offline test",
                    )
                )
            runtime.connection.selectProfile(profile)
            runtime.connection.setModeAndAwait(ConnectionMode.AUTOMATIC)
        }
        try {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                compose.activity.window.addFlags(
                    android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                )
            }
            compose.setContent { ZenStreamTheme { DownloadsScreen(runtime, onOnline = {}) } }
            compose
                .onNodeWithText(context.getString(R.string.offline_downloads))
                .assertIsDisplayed()
            compose
                .onNodeWithContentDescription(context.getString(R.string.offline_download_settings))
                .performClick()
            compose
                .onNodeWithContentDescription(context.getString(R.string.offline_use_mode))
                .performClick()
            compose.waitUntil(5000) {
                runtime.connection.state.value.mode == ConnectionMode.OFFLINE
            }
            compose
                .onNodeWithText(context.getString(R.string.offline_mode_label))
                .assertIsDisplayed()
            compose.onNodeWithContentDescription(context.getString(R.string.back)).performClick()
            compose
                .onNodeWithText(context.getString(R.string.offline_manage_downloads))
                .performClick()
            compose
                .onNodeWithText(context.getString(R.string.offline_resume_all))
                .assertIsDisplayed()
            compose.onNodeWithContentDescription(context.getString(R.string.back)).performClick()
            compose.waitUntil(5000) {
                runCatching {
                        compose
                            .onNodeWithText(context.getString(R.string.offline_empty))
                            .assertIsDisplayed()
                    }
                    .isSuccess
            }
            runBlocking {
                val retained = requireNotNull(runtime.database.offline().profile(profile))
                runtime.database.offline().putProfile(retained.copy(locked = true))
            }
            compose.waitUntil(5000) {
                runCatching {
                        compose
                            .onNodeWithText(context.getString(R.string.offline_locked))
                            .assertIsDisplayed()
                    }
                    .isSuccess
            }
            runBlocking {
                runtime.database.offline().deleteProfileRecord(profile)
            }
            val remaining = runBlocking { runtime.database.offline().profiles().first() }
            compose.waitUntil(5000) {
                runCatching {
                        if (remaining.any { !it.locked }) {
                            compose
                                .onNodeWithText(context.getString(R.string.offline_locked))
                                .assertDoesNotExist()
                            compose
                                .onNodeWithText(context.getString(R.string.offline_downloads))
                                .assertIsDisplayed()
                        } else {
                            compose
                                .onNodeWithText(
                                    context.getString(
                                        if (remaining.isEmpty()) R.string.offline_empty
                                        else R.string.offline_locked
                                    )
                                )
                                .assertIsDisplayed()
                        }
                    }
                    .isSuccess
            }
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                compose.activity.window.clearFlags(
                    android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                )
            }
            runBlocking {
                runtime.connection.setModeAndAwait(previous.mode)
                runtime.connection.selectProfile(previous.profile)
                runtime.database.offline().deleteProfileRecord(profile)
            }
        }
    }

    @Test
    fun groupedTitlesOpenLocallyAndBackRestoresMusicFilterAfterRecreation() =
        verifySavedNavigation(false)

    @Test fun normalNavigationOpensLocalSeriesAndDetails() = verifySavedNavigation(true)

    private fun verifySavedNavigation(shell: Boolean) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val runtime = OfflineRuntime.get(context)
        val dao = runtime.database.offline()
        val id = OfflineProfile.identity("offline-navigation-test", "user")
        val previous = runBlocking { runtime.connection.state.first { it.initialized } }
        val restoration = StateRestorationTester(compose)
        var played: String? = null
        val items =
            listOf(
                Triple("series", "series", null),
                Triple("season", "season", "series"),
                Triple("episode", "episode", "season"),
                Triple("series-b", "series", null),
                Triple("season-b", "season", "series-b"),
                Triple("episode-b", "episode", "season-b"),
                Triple("album", "release", null),
                Triple("track", "track", "album"),
            )
        val libraryByItem =
            mapOf(
                "series" to "tv-a",
                "season" to "tv-a",
                "episode" to "tv-a",
                "series-b" to "tv-b",
                "season-b" to "tv-b",
                "episode-b" to "tv-b",
                "album" to "music-library",
                "track" to "music-library",
            )
        runBlocking {
            dao.putProfile(
                OfflineProfile(
                    id,
                    "offline-navigation-test",
                    "user",
                    "https://example.invalid",
                    "Navigation test",
                )
            )
            dao.putLibraryNames(
                listOf(
                    OfflineLibraryName(id, "tv-a", "TV Library A", "tvshows"),
                    OfflineLibraryName(id, "tv-b", "TV Library B", "tvshows"),
                    OfflineLibraryName(id, "music-library", "Music", "music"),
                    OfflineLibraryName(id, "empty-music", "No downloads", "music"),
                )
            )
            items.forEach { (item, type, parent) ->
                val libraryId = libraryByItem.getValue(item)
                val payload =
                    JSONObject()
                        .put("id", item)
                        .put("name", item)
                        .put("type", type)
                        .put("parentId", parent)
                        .put("libraryId", libraryId)
                        .put("seasonNumber", 1)
                        .put("episodeNumber", 1)
                dao.putItems(
                    listOf(
                        OfflineCatalogItem(
                            id,
                            item,
                            libraryId,
                            parent,
                            type,
                            item,
                            season = 1,
                            episode = 1,
                            payload = payload.toString(),
                        )
                    )
                )
            }
            listOf("episode", "episode-b", "track").forEach { item ->
                dao.putAsset(
                    OfflineAsset(
                        id,
                        "asset-$item",
                        item,
                        "original",
                        "source",
                        "r",
                        1,
                        "hash",
                        "video/mp4",
                        "{}",
                        "path",
                        state = "complete",
                    )
                )
            }
            runtime.connection.selectProfile(id)
            runtime.connection.setModeAndAwait(ConnectionMode.OFFLINE)
        }
        try {
            restoration.setContent {
                ZenStreamTheme {
                    DownloadsScreen(
                        runtime,
                        onOnline = {},
                        libraryShell = shell,
                        activeProfile = id,
                        onItem = { _, item -> played = item.id },
                    )
                }
            }
            compose.waitUntil(10000) {
                runCatching { compose.onNodeWithText("series").assertIsDisplayed() }.isSuccess
            }
            if (shell) {
                compose.onNodeWithText(context.getString(R.string.library)).performClick()
                compose.waitUntil(10000) {
                    runCatching { compose.onNodeWithText("TV Library A").assertIsDisplayed() }
                        .isSuccess
                }
                compose.onNodeWithText(context.getString(R.string.search)).performClick()
                compose
                    .onNodeWithText(context.getString(R.string.offline_search))
                    .performTextInput("epis")
                compose.waitUntil(10000) {
                    runCatching { compose.onNodeWithText("episode").assertIsDisplayed() }.isSuccess
                }
                compose.onNodeWithText("episode").performClick()
                compose.waitUntil(10000) {
                    runCatching {
                            compose
                                .onNodeWithText(context.getString(R.string.play))
                                .assertIsDisplayed()
                        }
                        .isSuccess
                }
                compose.onNodeWithText(context.getString(R.string.play)).performClick()
                compose.runOnIdle { assertEquals("episode", played) }
                return
            }
            compose.onNodeWithText("series-b").assertIsDisplayed()
            compose.onNodeWithText("TV Library A").assertIsDisplayed()
            compose.onNodeWithText("TV Library B").assertIsDisplayed()
            compose.onNodeWithText("No downloads").assertDoesNotExist()
            compose.onNodeWithText("track").assertDoesNotExist()
            compose.onNodeWithText("TV Library A").performClick()
            compose.waitUntil(10000) {
                runCatching { compose.onNodeWithText("series").assertIsDisplayed() }.isSuccess
            }
            compose.onNodeWithText("series-b").assertDoesNotExist()
            compose.onNodeWithText("TV Library B").performClick()
            compose.waitUntil(10000) {
                runCatching { compose.onNodeWithText("series-b").assertIsDisplayed() }.isSuccess
            }
            compose.onNodeWithText("series").assertDoesNotExist()
            compose.onNodeWithText(context.getString(R.string.search_filter_all)).performClick()
            compose.onNodeWithText("season").assertDoesNotExist()
            compose.waitUntil(10000) {
                runCatching { compose.onNodeWithText("series").assertIsDisplayed() }.isSuccess
            }
            compose.onNodeWithText("series").performClick()
            compose.waitUntil(10000) {
                runCatching {
                        compose
                            .onNodeWithContentDescription(
                                context.getString(R.string.play_description, "episode")
                            )
                            .assertIsDisplayed()
                    }
                    .isSuccess
            }
            compose
                .onNodeWithText(context.getString(R.string.offline_season_number, 1))
                .assertIsDisplayed()
            compose
                .onNodeWithContentDescription(
                    context.getString(R.string.play_description, "episode")
                )
                .performClick()
            compose.runOnIdle { assertEquals("episode", played) }
            compose.onNodeWithContentDescription(context.getString(R.string.back)).performClick()
            compose.onNodeWithText(context.getString(R.string.offline_music)).performClick()
            compose.waitUntil(10000) {
                runCatching { compose.onNodeWithText("album").assertIsDisplayed() }.isSuccess
            }
            compose.onNodeWithText("series").assertDoesNotExist()
            compose.onNodeWithText("album").performClick()
            compose.waitUntil(10000) {
                runCatching { compose.onNodeWithText("track").assertIsDisplayed() }.isSuccess
            }
            restoration.emulateSavedInstanceStateRestore()
            compose.waitUntil(10000) {
                runCatching { compose.onNodeWithText("track").assertIsDisplayed() }.isSuccess
            }
            compose.onNodeWithText(context.getString(R.string.play_all)).performClick()
            compose.waitUntil(5000) { played == "track" }
            compose.onNodeWithContentDescription(context.getString(R.string.back)).performClick()
            compose.waitUntil(10000) {
                runCatching { compose.onNodeWithText("album").assertIsDisplayed() }.isSuccess
            }
            compose.onNodeWithText("series").assertDoesNotExist()
            compose
                .onNodeWithContentDescription(context.getString(R.string.offline_search))
                .performClick()
            compose
                .onNodeWithText(context.getString(R.string.offline_search))
                .performTextInput("track")
            compose.waitUntil(10000) {
                runCatching {
                        compose
                            .onNodeWithContentDescription(
                                context.getString(R.string.play_description, "track")
                            )
                            .assertIsDisplayed()
                    }
                    .isSuccess
            }
            compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.onNodeWithText(context.getString(R.string.offline_search)).assertDoesNotExist()
            compose
                .onNodeWithText(context.getString(R.string.offline_downloads))
                .assertIsDisplayed()
        } finally {
            runBlocking {
                runtime.connection.setModeAndAwait(previous.mode)
                runtime.connection.selectProfile(previous.profile)
                listOf("episode", "episode-b", "track").forEach { dao.deleteAsset(id, "asset-$it") }
                dao.deleteAllLibraryNames(id)
                dao.deleteAllCatalog(id)
                dao.deleteProfileRecord(id)
            }
        }
    }
}
