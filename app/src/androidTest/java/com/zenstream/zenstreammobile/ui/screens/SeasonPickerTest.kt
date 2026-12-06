package com.zenstream.zenstreammobile.ui.screens

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.model.DetailData
import com.zenstream.zenstreammobile.model.MediaItem
import com.zenstream.zenstreammobile.ui.theme.ZenStreamTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SeasonPickerTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun seasonPickerExposesSelectedSeasonAndSwitchesToAnother() {
        val firstSeason = MediaItem("first-season", "First Season", indexNumber = 1)
        val secondSeason = MediaItem("second-season", "Second Season", indexNumber = 2)
        val data =
            DetailData(
                item = MediaItem("example-series", "Example Series", type = "Series"),
                seasons = listOf(firstSeason, secondSeason),
                selectedSeasonId = firstSeason.id,
            )
        val session = AuthSession("https://example.com", "token", "profile", "Viewer")
        var selectedSeasonId: String? = null
        composeRule.setContent {
            ZenStreamTheme {
                DetailContent(
                    data = data,
                    session = session,
                    padding = PaddingValues(),
                    actionBusy = false,
                    actionError = false,
                    onPlay = {},
                    onOpenItem = {},
                    onSelectSeason = { selectedSeasonId = it },
                    onTogglePlayed = {},
                    onToggleFavorite = {},
                )
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val firstSeasonLabel = context.getString(R.string.season_number, 1)
        val secondSeasonLabel = context.getString(R.string.season_number, 2)
        composeRule.onNodeWithText(firstSeasonLabel).performClick()

        val inSeasonDrawer = hasAnyAncestor(hasTestTag("season_drawer_list"))
        composeRule.onNode(inSeasonDrawer and hasText(firstSeasonLabel)).assertIsSelected()
        composeRule
            .onNode(inSeasonDrawer and hasText(secondSeasonLabel))
            .assertIsNotSelected()
            .performClick()
        assertEquals(secondSeason.id, selectedSeasonId)
    }
}
