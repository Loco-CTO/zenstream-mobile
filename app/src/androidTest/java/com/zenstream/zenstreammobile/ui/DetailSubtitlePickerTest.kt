package com.zenstream.zenstreammobile.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.model.BazarrStatus
import com.zenstream.zenstreammobile.model.MediaSource
import com.zenstream.zenstreammobile.model.MediaStream
import com.zenstream.zenstreammobile.model.PlaybackTrackSelection
import com.zenstream.zenstreammobile.ui.screens.DetailTrackChoices
import com.zenstream.zenstreammobile.ui.theme.ZenStreamTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DetailSubtitlePickerTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun findSubtitlesAppearsWhenAvailabilityChangesWhilePickerIsOpen() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val status = mutableStateOf(BazarrStatus("checking"))
        val source = MediaSource("source", mediaStreams = listOf(MediaStream(2, "Subtitle")))
        var searched = false
        composeRule.setContent {
            ZenStreamTheme {
                DetailTrackChoices(
                    source = source,
                    selection = PlaybackTrackSelection(),
                    onSelectAudio = {},
                    onSelectSubtitle = {},
                    bazarrStatus = status.value,
                    bazarrSearch = null,
                    bazarrBusy = false,
                    bazarrError = false,
                    onSearchBazarr = { searched = true },
                    onDownloadBazarr = {},
                )
            }
        }

        val findSubtitles = context.getString(R.string.bazarr_find_subtitles)
        composeRule.onNodeWithText(context.getString(R.string.subtitle_track)).performClick()
        composeRule.onNodeWithText(findSubtitles).assertDoesNotExist()
        composeRule.runOnIdle { status.value = BazarrStatus("matched") }
        composeRule.onNodeWithText(findSubtitles).assertIsDisplayed().performClick()
        composeRule.onNodeWithText(context.getString(R.string.bazarr_subtitles)).assertIsDisplayed()
        composeRule.onNodeWithText(findSubtitles).performClick()
        composeRule.runOnIdle { assertTrue(searched) }
    }
}
