package com.zenstream.zenstreammobile.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.data.AppUpdate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UpdateAvailableDialogTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun browserFailureKeepsTheReleaseChoiceAvailable() {
        val update =
            AppUpdate(
                version = "1.13.0-rc.4",
                releaseUrl =
                    "https://github.com/Loco-CTO/zenstream-mobile/releases/tag/v1.13.0-rc.4",
                downloadUrl = "https://example.invalid/update.apk",
            )
        val opened = mutableListOf<String>()
        var githubAvailable = false
        var dismissed = 0
        compose.setContent {
            UpdateAvailableDialog(
                update = update,
                onDismiss = { dismissed++ },
                onOpenPage = { url ->
                    opened.add(url)
                    githubAvailable && url == update.releaseUrl
                },
            )
        }
        compose
            .onNodeWithText(compose.activity.getString(R.string.update_open_release))
            .performClick()
        compose
            .onNodeWithText(compose.activity.getString(R.string.update_browser_unavailable))
            .assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(listOf(update.releaseNotesUrl, update.releaseUrl), opened)
            assertEquals(0, dismissed)
            githubAvailable = true
        }
        compose
            .onNodeWithText(compose.activity.getString(R.string.update_open_github))
            .performClick()
        compose.runOnIdle {
            assertEquals(
                listOf(update.releaseNotesUrl, update.releaseUrl, update.releaseUrl),
                opened,
            )
            assertEquals(1, dismissed)
        }
    }
}
