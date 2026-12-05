package com.zenstream.zenstreammobile.ui.locale

import android.content.res.Configuration
import android.view.ContextThemeWrapper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.espresso.Espresso.pressBack
import com.zenstream.zenstreammobile.data.LibraryDataSource
import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.model.Library
import com.zenstream.zenstreammobile.model.LibraryFilters
import com.zenstream.zenstreammobile.model.LibrarySort
import com.zenstream.zenstreammobile.model.MediaItem
import com.zenstream.zenstreammobile.model.PagedLibrary
import com.zenstream.zenstreammobile.offline.NotificationPermissionDialog
import com.zenstream.zenstreammobile.offline.OfflineDownloadHost
import com.zenstream.zenstreammobile.ui.screens.LibraryScreen
import com.zenstream.zenstreammobile.ui.theme.ZenStreamTheme
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ZenStreamWindowLocaleTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun englishLibraryUsesEnglishSortPopupAndFilterSheetOnJapaneseHost() {
        verifyLibraryWindows(
            hostLanguage = "ja",
            appLanguage = "en",
            sort = "Sort by",
            title = "Title",
            year = "Year",
            filters = "Filters",
            genre = "Genre",
            releaseYear = "Release year",
            fromYear = "From year",
            showTitles = "Show 1 title",
        )
    }

    @Test
    fun japaneseLibraryUsesJapaneseSortPopupAndFilterSheetOnEnglishHost() {
        verifyLibraryWindows(
            hostLanguage = "en",
            appLanguage = "ja",
            sort = "並び順",
            title = "タイトル",
            year = "年",
            filters = "フィルター",
            genre = "ジャンル",
            releaseYear = "公開年",
            fromYear = "開始年",
            showTitles = "1件を表示",
        )
    }

    @Test
    fun permissionDialogUpdatesItsLanguageWithoutRelaunchingTheActivity() {
        val language = mutableStateOf("ja")
        setWindowContent(hostLanguage = "ja") {
            ZenStreamLocale(language.value) {
                OfflineDownloadHost(runtime = null, session = null) {
                    var showPrompt by remember { mutableStateOf(true) }
                    if (showPrompt) {
                        NotificationPermissionDialog(
                            startup = true,
                            canRequest = true,
                            onConfirm = { error("This test does not request system permissions") },
                            onDismiss = { showPrompt = false },
                        )
                    }
                }
            }
        }
        compose.onNodeWithText("ダウンロードの状況を確認").assertIsDisplayed()
        compose.runOnIdle { language.value = "en" }
        compose.onNodeWithText("Keep track of your downloads").assertIsDisplayed()
        compose.onNodeWithText("ダウンロードの状況を確認").assertDoesNotExist()
        compose.onNodeWithText("Not now").performClick()
        compose.onNodeWithText("Keep track of your downloads").assertDoesNotExist()
    }

    private fun verifyLibraryWindows(
        hostLanguage: String,
        appLanguage: String,
        sort: String,
        title: String,
        year: String,
        filters: String,
        genre: String,
        releaseYear: String,
        fromYear: String,
        showTitles: String,
    ) {
        val session = AuthSession("https://example.invalid", "fixture", "user", "Test")
        setWindowContent(hostLanguage) {
            ZenStreamLocale(appLanguage) {
                LibraryScreen(FixtureLibrary, session, PaddingValues()) {}
            }
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Fixture movie").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription(sort).assertIsDisplayed().performClick()
        compose.onNodeWithText(title).assertIsDisplayed()
        compose.onNodeWithText(year).assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription(filters).assertIsDisplayed().performClick()
        compose.onNodeWithText(filters).assertIsDisplayed()
        compose.onNodeWithText(genre).assertIsDisplayed()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(showTitles).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(showTitles).assertIsDisplayed()
        compose.onNodeWithText(releaseYear).assertIsDisplayed().performClick()
        compose.onNodeWithText(fromYear).assertIsDisplayed()
        compose.onNodeWithText(showTitles).assertIsDisplayed()
        pressBack()
        compose.onNodeWithText(fromYear).assertDoesNotExist()
        compose.onNodeWithText(showTitles).assertDoesNotExist()
        compose.onNodeWithContentDescription(sort).assertIsDisplayed()
    }

    private fun setWindowContent(hostLanguage: String, content: @Composable () -> Unit) {
        compose.runOnUiThread {
            val activity = compose.activity
            // The actual popup and sheet get the real Compose view's context. Its override
            // simulates the opposite Android locale without changing device settings or
            // permissions.
            val host =
                ContextThemeWrapper(activity, activity.theme).apply {
                    applyOverrideConfiguration(
                        Configuration().apply { setLocale(Locale.forLanguageTag(hostLanguage)) }
                    )
                }
            assertEquals(hostLanguage, host.resources.configuration.locales[0].language)
            activity.setContentView(
                ComposeView(host).apply { setContent { ZenStreamTheme { content() } } }
            )
        }
    }

    private object FixtureLibrary : LibraryDataSource {
        private val library = Library("movies", "Fixture Library", "movies")

        override suspend fun clearSession() = Unit

        override suspend fun libraries(session: AuthSession) = listOf(library)

        override suspend fun libraryPage(
            session: AuthSession,
            library: Library,
            startIndex: Int,
            limit: Int,
            sort: LibrarySort,
            filters: LibraryFilters,
        ) = PagedLibrary(library, listOf(MediaItem("movie", "Fixture movie", type = "Movie")), 1)

        override suspend fun cachedLibrarySort(userId: String, libraryId: String): LibrarySort? =
            null

        override suspend fun saveLibrarySort(userId: String, libraryId: String, sort: LibrarySort) =
            Unit
    }
}
