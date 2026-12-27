package com.zenstream.zenstreammobile.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.model.MediaItem
import com.zenstream.zenstreammobile.ui.theme.ZenStreamTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ResponsiveDetailActionsTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun narrowVideoKeepsPlayAndWatchedAndOffersOnlyApplicableSecondaryActions() {
        val item = mutableStateOf(MediaItem("show", "Example series", type = "Series"))
        val width = mutableStateOf(300.dp)
        val actions = mutableListOf<String>()
        compose.setContent {
            ZenStreamTheme {
                Box(Modifier.requiredWidth(width.value)) {
                    DetailActions(
                        item = item.value,
                        busy = false,
                        onPlay = { actions += "play" },
                        onTogglePlayed = { actions += "watched" },
                        onToggleFavorite = { actions += "favorite" },
                        onToggleFollowing = { actions += "follow" },
                    )
                }
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val favorite = context.getString(R.string.add_favorite)
        val follow = context.getString(R.string.follow)
        val more = compose.onNodeWithContentDescription(context.getString(R.string.show_more))
        compose.onNodeWithText(context.getString(R.string.play)).performClick()
        compose
            .onNodeWithContentDescription(context.getString(R.string.mark_watched))
            .performClick()
        compose.onNodeWithContentDescription(favorite).assertDoesNotExist()
        compose.onNodeWithContentDescription(follow).assertDoesNotExist()
        more.performClick()
        compose.onNodeWithText(favorite).performClick()
        more.performClick()
        compose.onNodeWithText(follow).performClick()
        compose.runOnIdle {
            assertEquals(listOf("play", "watched", "favorite", "follow"), actions)
            item.value = item.value.copy(type = "Episode")
        }

        more.performClick()
        compose.onNodeWithText(favorite).assertIsDisplayed()
        compose.onNodeWithText(follow).assertDoesNotExist()
        compose.onNodeWithText(favorite).performClick()
        compose.runOnIdle {
            item.value = item.value.copy(type = "Movie")
            width.value = 400.dp
        }
        more.assertDoesNotExist()
        compose.onNodeWithContentDescription(favorite).assertExists()
        compose.onNodeWithContentDescription(follow).assertExists()
    }
}
