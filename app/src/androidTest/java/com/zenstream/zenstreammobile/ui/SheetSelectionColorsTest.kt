package com.zenstream.zenstreammobile.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.filters.SdkSuppress
import com.zenstream.zenstreammobile.ui.components.AppModalBottomSheet
import com.zenstream.zenstreammobile.ui.components.SheetOption
import com.zenstream.zenstreammobile.ui.theme.ZenStreamTheme
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalMaterial3Api::class)
@SdkSuppress(minSdkVersion = 26)
class SheetSelectionColorsTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun selectedOptionUsesAppAccentAndMovesWhenSelectionChanges() {
        val accent = AtomicReference(Color.Unspecified)
        val surface = AtomicReference(Color.Unspecified)

        composeRule.setContent {
            ZenStreamTheme {
                val appAccent = MaterialTheme.colorScheme.primaryContainer
                SideEffect { accent.set(appAccent) }
                var selected by remember { mutableStateOf("First") }
                AppModalBottomSheet(onDismissRequest = {}) {
                    val sheetSurface = MaterialTheme.colorScheme.surface
                    SideEffect { surface.set(sheetSurface) }
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        SheetOption(label = "First", selected = selected == "First") {
                            selected = "First"
                        }
                        SheetOption(label = "Second", selected = selected == "Second") {
                            selected = "Second"
                        }
                    }
                }
            }
        }

        composeRule.onNodeWithText("First").assertIsSelected()
        composeRule.onNodeWithText("Second").assertIsNotSelected()
        assertNotEquals(surface.get(), accent.get())
        assertRowColor("First", accent.get())
        assertRowColor("Second", surface.get())

        composeRule.onNodeWithText("Second").performClick()
        composeRule.onNodeWithText("First").assertIsNotSelected()
        composeRule.onNodeWithText("Second").assertIsSelected()
        assertRowColor("First", surface.get())
        assertRowColor("Second", accent.get())
    }

    private fun assertRowColor(label: String, expected: Color) {
        val image = composeRule.onNodeWithText(label).captureToImage()
        val pixels = image.toPixelMap()
        assertEquals(expected.toArgb(), pixels[image.width - 4, image.height / 2].toArgb())
    }
}
