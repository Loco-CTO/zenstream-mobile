package com.zenstream.zenstreammobile.ui.navigation

import android.content.ContextWrapper
import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.dialog
import androidx.navigation.compose.rememberNavController
import androidx.test.platform.app.InstrumentationRegistry
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.data.AuthPhase
import com.zenstream.zenstreammobile.data.AuthState
import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.model.MediaItem
import com.zenstream.zenstreammobile.ui.AppUiState
import com.zenstream.zenstreammobile.ui.screens.HomeHeroSlot
import com.zenstream.zenstreammobile.ui.theme.ZenStreamTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MainNavigationTest {
    @get:Rule val composeRule = createComposeRule()

    private val session = AuthSession("https://example.test", "token", "user", "Test")

    @Test
    fun destinationsAreHomeFavoritesLibraryAndMyPageWithoutSearch() {
        assertEquals(
            listOf("home", "favorites", "library", "my-page"),
            mainNavigationDestinations().map { it.route },
        )
        assertTrue(mainNavigationDestinations().none { it.route == "search" })
    }

    @Test
    fun searchActionIsLimitedToMainContentRoutes() {
        assertTrue(shouldShowMainSearchAction("home"))
        assertTrue(shouldShowMainSearchAction("favorites"))
        assertTrue(shouldShowMainSearchAction("library"))
        assertTrue(!shouldShowMainSearchAction("search"))
        assertTrue(!shouldShowMainSearchAction("my-page"))
        assertTrue(!shouldShowMainSearchAction("detail"))
    }

    @Test
    fun releasePageWithoutAnExternalHandlerDoesNotCrash() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext

        assertFalse(openReleasePage(context, "zenstream-release-test://page"))
    }

    @Test
    fun releasePageAddsNewTaskFlagForNonActivityContexts() {
        val baseContext = InstrumentationRegistry.getInstrumentation().targetContext
        var launchedIntent: Intent? = null
        val context =
            object : ContextWrapper(baseContext) {
                override fun startActivity(intent: Intent) {
                    launchedIntent = intent
                }
            }

        assertTrue(
            openReleasePage(
                context,
                "https://github.com/example/zenstream-mobile/releases/tag/v1.2.0",
            )
        )
        val intent = requireNotNull(launchedIntent)
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test
    fun myPageUsesUsernameInitialWhenAvatarIsUnavailable() {
        composeRule.setContent {
            ZenStreamTheme {
                MainNavigationBar(
                    currentRoute = "home",
                    session = session,
                    onDestinationClick = {},
                )
            }
        }

        composeRule.onNodeWithText("T", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun destinationLabelsRenderInRequestedOrder() {
        composeRule.setContent {
            ZenStreamTheme {
                MainNavigationBar(
                    currentRoute = "home",
                    session = session,
                    onDestinationClick = {},
                )
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val labels =
            listOf(
                    R.string.home,
                    R.string.my_lists,
                    R.string.library,
                    R.string.my_page,
                )
                .map { resource ->
                    composeRule
                        .onNodeWithText(context.getString(resource))
                        .getUnclippedBoundsInRoot()
                }

        assertTrue(labels.zipWithNext().all { (left, right) -> left.left < right.left })
    }

    @Test
    fun myPageCrossfadesWithoutMovingTheListOrItsToolbar() {
        val navigate = mutableStateOf<(String) -> Unit>({})
        val listRoutes = listOf("favorites", "library")
        composeRule.setContent {
            ZenStreamTheme {
                val controller = rememberNavController()
                LaunchedEffect(controller) {
                    navigate.value = { route -> navigateToMainDestination(controller, route) }
                }
                MainRouteNavHost(controller, Modifier.fillMaxSize()) {
                    composable("home") { Text("Home fixture") }
                    listRoutes.forEach { route ->
                        composable(route) {
                            MainTabChromeScaffold(
                                topBar = {
                                    StatusBarAwareTopBarSlot(
                                        visibilityFraction = 1f,
                                        statusBarInsets = WindowInsets(top = 48),
                                    ) {
                                        Box(
                                            Modifier.fillMaxWidth()
                                                .height(64.dp)
                                                .testTag("$route-toolbar")
                                        )
                                    }
                                }
                            ) { padding ->
                                Box(Modifier.fillMaxSize().padding(padding)) {
                                    Text("List fixture", Modifier.testTag("$route-content"))
                                }
                            }
                        }
                    }
                    composable("my-page") {
                        Text("My Page fixture", Modifier.testTag("my-page-content"))
                    }
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.mainClock.autoAdvance = false
        try {
            for (route in listRoutes) {
                composeRule.runOnIdle { navigate.value(route) }
                composeRule.mainClock.advanceTimeBy(850)
                val toolbar = composeRule.onNodeWithTag("$route-toolbar")
                val content = composeRule.onNodeWithTag("$route-content")
                val beforeToolbar = toolbar.getUnclippedBoundsInRoot()
                val beforeContent = content.getUnclippedBoundsInRoot()
                assertTrue(beforeToolbar.top > 0.dp)
                assertTrue(beforeContent.top >= beforeToolbar.bottom)

                composeRule.runOnIdle { navigate.value("my-page") }
                composeRule.mainClock.advanceTimeBy(200)
                composeRule.onNodeWithTag("my-page-content").assertIsDisplayed()
                assertEquals(beforeToolbar, toolbar.getUnclippedBoundsInRoot())
                assertEquals(beforeContent, content.getUnclippedBoundsInRoot())
                composeRule.mainClock.advanceTimeBy(650)
                toolbar.assertDoesNotExist()
                content.assertDoesNotExist()

                composeRule.runOnIdle { navigate.value(route) }
                composeRule.mainClock.advanceTimeBy(200)
                composeRule.onNodeWithTag("my-page-content").assertIsDisplayed()
                assertEquals(beforeToolbar, toolbar.getUnclippedBoundsInRoot())
                assertEquals(beforeContent, content.getUnclippedBoundsInRoot())
                composeRule.mainClock.advanceTimeBy(650)
                composeRule.onNodeWithTag("my-page-content").assertDoesNotExist()
            }
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun partiallyCollapsedChromeReleasesItsMatchingLayoutFootprint() {
        val chromeVisibilityFraction = mutableStateOf(1f)

        composeRule.setContent {
            ZenStreamTheme {
                Column(Modifier.fillMaxSize()) {
                    ChromeVisibilitySlot(
                        visibilityFraction = chromeVisibilityFraction.value,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Box(Modifier.fillMaxWidth().height(104.dp).testTag("chrome-slot-content"))
                    }
                    Box(Modifier.fillMaxWidth().weight(1f).testTag("chrome-following-content"))
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.runOnIdle { chromeVisibilityFraction.value = 0.5f }
        composeRule.waitForIdle()

        val partiallyCollapsedBounds =
            composeRule.onNodeWithTag("chrome-following-content").getUnclippedBoundsInRoot()
        assertEquals(52f, partiallyCollapsedBounds.top.value, 0.5f)

        composeRule.runOnIdle { chromeVisibilityFraction.value = 0f }
        composeRule.waitForIdle()

        val hiddenBounds =
            composeRule.onNodeWithTag("chrome-following-content").getUnclippedBoundsInRoot()
        assertEquals(0f, hiddenBounds.top.value, 0.5f)
    }

    @Test
    fun partiallyCollapsedTopBarKeepsStatusBarInset() {
        val chromeVisibilityFraction = mutableStateOf(0.5f)
        val statusBarInset = 24.dp
        val topBarBodyHeight = 104.dp

        composeRule.setContent {
            ZenStreamTheme {
                val density = LocalDensity.current
                val statusBarInsets =
                    WindowInsets(
                        0,
                        with(density) { statusBarInset.roundToPx() },
                        0,
                        0,
                    )
                Column(Modifier.fillMaxSize()) {
                    StatusBarAwareTopBarSlot(
                        visibilityFraction = chromeVisibilityFraction.value,
                        modifier = Modifier.fillMaxWidth(),
                        statusBarInsets = statusBarInsets,
                    ) {
                        Box(Modifier.fillMaxWidth().height(topBarBodyHeight))
                    }
                    Box(Modifier.fillMaxWidth().weight(1f).testTag("status-bar-following-content"))
                }
            }
        }

        composeRule.waitForIdle()
        val partiallyCollapsedBounds =
            composeRule.onNodeWithTag("status-bar-following-content").getUnclippedBoundsInRoot()
        assertEquals(
            (statusBarInset + 52.dp).value,
            partiallyCollapsedBounds.top.value,
            0.5f,
        )

        composeRule.runOnIdle { chromeVisibilityFraction.value = 0f }
        composeRule.waitForIdle()

        val hiddenBounds =
            composeRule.onNodeWithTag("status-bar-following-content").getUnclippedBoundsInRoot()
        assertEquals(statusBarInset.value, hiddenBounds.top.value, 0.5f)
    }

    @Test
    fun homeRowsStayBelowChromeWhenHeroHasNotLoaded() {
        val hasHero = mutableStateOf(false)
        val fraction = mutableStateOf(1f)
        composeRule.setContent {
            ZenStreamTheme {
                val density = LocalDensity.current
                val statusInsets = WindowInsets(0, with(density) { 24.dp.roundToPx() }, 0, 0)
                MainTabChromeScaffold(
                    topBar = {
                        HomeTopBarSlot(
                            scrolled = !hasHero.value,
                            visibilityFraction = fraction.value,
                            statusBarInsets = statusInsets,
                        ) {
                            Box(Modifier.fillMaxWidth().height(56.dp))
                        }
                    }
                ) { padding ->
                    Column(Modifier.fillMaxSize()) {
                        HomeHeroSlot(
                            items =
                                if (hasHero.value) listOf(MediaItem("movie", "Movie", "Movie"))
                                else emptyList(),
                            session = session,
                            padding = padding,
                            showEmptyLibrary = false,
                        )
                        Box(Modifier.fillMaxWidth().height(24.dp).testTag("home-row"))
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val initialRow = composeRule.onNodeWithTag("home-row").getUnclippedBoundsInRoot()
        assertTrue(initialRow.top.value >= 80f)

        composeRule.runOnIdle { hasHero.value = true }
        composeRule.waitForIdle()
        val hero =
            composeRule
                .onNodeWithTag("featured_hero", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
        assertEquals(0f, hero.top.value, 0.5f)

        composeRule.runOnIdle {
            hasHero.value = false
            fraction.value = 0.5f
        }
        composeRule.waitForIdle()
        val collapsedRow = composeRule.onNodeWithTag("home-row").getUnclippedBoundsInRoot()
        assertTrue(collapsedRow.top.value >= 52f)
    }

    @Test
    fun partiallyCollapsedBottomBarKeepsNavigationInsetFixed() {
        val chromeVisibilityFraction = mutableStateOf(1f)
        val bottomBarBodyHeight = 104.dp

        composeRule.setContent {
            ZenStreamTheme {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxWidth().weight(1f).testTag("bottom-bar-following-content"))
                    ChromeVisibilitySlot(
                        visibilityFraction = chromeVisibilityFraction.value,
                        modifier = Modifier.fillMaxWidth(),
                        collapseFromBottom = true,
                        applyNavigationBarsPadding = true,
                    ) {
                        Box(Modifier.fillMaxWidth().height(bottomBarBodyHeight))
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val fullyVisibleBounds =
            composeRule.onNodeWithTag("bottom-bar-following-content").getUnclippedBoundsInRoot()

        composeRule.runOnIdle { chromeVisibilityFraction.value = 0.5f }
        composeRule.waitForIdle()

        val partiallyCollapsedBounds =
            composeRule.onNodeWithTag("bottom-bar-following-content").getUnclippedBoundsInRoot()
        assertEquals(
            (bottomBarBodyHeight / 2).value,
            (partiallyCollapsedBounds.bottom - fullyVisibleBounds.bottom).value,
            0.5f,
        )
    }

    @Test
    fun bottomOverlayPaddingLeavesSystemNavigationInsetToChildScreens() {
        assertEquals(80, bottomOverlayContentPaddingPx(104, 24))
        assertEquals(0, bottomOverlayContentPaddingPx(16, 24))
    }

    @Test
    fun hiddenTopBarKeepsStatusBarInsetAndDoesNotPutContentAtScreenEdge() {
        val chromeVisible = mutableStateOf(true)
        val statusBarInset = 24.dp
        val topBarBodyHeight = 104.dp

        composeRule.setContent {
            ZenStreamTheme {
                val density = LocalDensity.current
                val statusBarInsets =
                    WindowInsets(
                        0,
                        with(density) { statusBarInset.roundToPx() },
                        0,
                        0,
                    )
                Column(Modifier.fillMaxSize()) {
                    StatusBarAwareTopBarSlot(
                        visibilityFraction = if (chromeVisible.value) 1f else 0f,
                        modifier = Modifier.fillMaxWidth(),
                        statusBarInsets = statusBarInsets,
                    ) {
                        Box(Modifier.fillMaxWidth().height(topBarBodyHeight))
                    }
                    Box(Modifier.fillMaxWidth().weight(1f).testTag("status-bar-following-content"))
                }
            }
        }

        composeRule.waitForIdle()
        val visibleBounds =
            composeRule.onNodeWithTag("status-bar-following-content").getUnclippedBoundsInRoot()
        assertEquals(
            (statusBarInset + topBarBodyHeight).value,
            visibleBounds.top.value,
            0.5f,
        )

        composeRule.runOnIdle { chromeVisible.value = false }
        composeRule.waitForIdle()

        val hiddenBounds =
            composeRule.onNodeWithTag("status-bar-following-content").getUnclippedBoundsInRoot()
        assertEquals(statusBarInset.value, hiddenBounds.top.value, 0.5f)
        assertTrue(hiddenBounds.top.value > 0f)
    }

    @Test
    fun selectingHomeAfterSearchRemovesSearchRoute() {
        composeRule.setContent {
            ZenStreamTheme {
                val navController = rememberNavController()
                val backStackEntry by navController.currentBackStackEntryAsState()
                val currentRoute = backStackEntry?.destination?.route ?: "home"

                LaunchedEffect(Unit) { navController.navigate("search") }
                Column {
                    NavHost(navController = navController, startDestination = "home") {
                        composable("home") { Text("Home content") }
                        dialog(
                            "search",
                            dialogProperties =
                                DialogProperties(
                                    usePlatformDefaultWidth = false,
                                    decorFitsSystemWindows = false,
                                    dismissOnClickOutside = false,
                                ),
                        ) {
                            Text("Search content")
                        }
                    }
                    MainNavigationBar(
                        currentRoute = currentRoute,
                        session = session,
                        onDestinationClick = { route ->
                            navigateToMainDestination(navController, route)
                        },
                    )
                }
            }
        }

        composeRule.onNodeWithText("Search content").assertIsDisplayed()
        composeRule
            .onNodeWithText(
                InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.home)
            )
            .performClick()
        composeRule.onNodeWithText("Home content").assertIsDisplayed()
        composeRule.onNodeWithText("Search content").assertDoesNotExist()
    }

    @Test
    fun tokenRotationDuringRefreshKeepsTheCurrentAuthenticatedRoute() {
        composeRule.setContent {
            ZenStreamTheme {
                val navController = rememberNavController()
                val token = androidx.compose.runtime.remember { mutableStateOf("before") }
                val phase =
                    androidx.compose.runtime.remember { mutableStateOf(AuthPhase.AUTHENTICATED) }
                val currentSession = session.copy(token = token.value)
                val appState =
                    AppUiState(
                        loading = false,
                        serverUrl = currentSession.serverUrl,
                        session = currentSession,
                        authState = AuthState(phase.value, currentSession),
                    )

                LaunchedEffect(navController) { navController.navigate("detail") }
                Column {
                    if (appState.showMain) {
                        NavHost(navController = navController, startDestination = "home") {
                            composable("home") { Text("Home content") }
                            composable("detail") { Text("Detail page remains open") }
                        }
                    } else {
                        Text("Loading app")
                    }
                    Button(
                        onClick = {
                            token.value = "after"
                            phase.value = AuthPhase.REFRESHING
                        }
                    ) {
                        Text("Rotate token")
                    }
                }
            }
        }

        composeRule.onNodeWithText("Detail page remains open").assertIsDisplayed()
        composeRule.onNodeWithText("Rotate token").performClick()
        composeRule.onNodeWithText("Detail page remains open").assertIsDisplayed()
        composeRule.onNodeWithText("Loading app").assertDoesNotExist()
    }
}
