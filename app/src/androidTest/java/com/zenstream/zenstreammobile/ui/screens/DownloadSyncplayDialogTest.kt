package com.zenstream.zenstreammobile.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.ui.DownloadSyncplayPrompt
import com.zenstream.zenstreammobile.ui.theme.ZenStreamTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DownloadSyncplayDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun rendersEveryPromptAndRunsTheOfferedActions() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        val prompt = mutableStateOf(DownloadSyncplayPrompt.StreamConfirmation)
        var streamed = false
        var continuedSolo = false
        compose.setContent {
            ZenStreamTheme {
                Box(Modifier.fillMaxSize().background(Color.Black))
                DownloadSyncplayDialog(prompt.value, { streamed = true }, { continuedSolo = true })
            }
        }

        fun capture(name: String) {
            if (
                InstrumentationRegistry.getArguments().getString("captureDownloadSyncplay") !=
                    "true"
            )
                return
            compose.waitForIdle()
            val bitmap = instrument.uiAutomation.takeScreenshot()
            context.filesDir.resolve("syncplay-$name.png").outputStream().use {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }

        compose
            .onNodeWithText(context.getString(R.string.syncplay_download_stream_title))
            .assertIsDisplayed()
        capture("stream-confirmation")
        compose
            .onNodeWithText(context.getString(R.string.syncplay_download_stream_confirm))
            .performClick()
        compose.runOnIdle { assertTrue(streamed) }
        compose
            .onNodeWithText(context.getString(R.string.syncplay_download_stop_watching))
            .performClick()
        compose.runOnIdle {
            assertTrue(continuedSolo)
            continuedSolo = false
            prompt.value = DownloadSyncplayPrompt.Reconnecting
        }
        compose
            .onNodeWithText(context.getString(R.string.syncplay_download_reconnect_title))
            .assertIsDisplayed()
        capture("reconnecting")
        compose.runOnIdle { prompt.value = DownloadSyncplayPrompt.RoomEnded }
        compose
            .onNodeWithText(context.getString(R.string.syncplay_download_ended_title))
            .assertIsDisplayed()
        capture("room-ended")
        compose
            .onNodeWithText(context.getString(R.string.syncplay_download_continue_solo))
            .performClick()
        compose.runOnIdle { assertTrue(continuedSolo) }
    }
}
