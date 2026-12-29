package com.zenstream.zenstreammobile.ui.player

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.ui.theme.ZenStreamTheme
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

private const val VIDEO_MINI_PLAYER_TAG = "video-mini-player"

class VideoMiniPlayerTest {
    @get:Rule val compose = createComposeRule()
    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun resetPlacement() {
        context
            .getSharedPreferences("video_miniplayer", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun presentationChangesKeepTheSameLiveViewAttached() {
        val fullscreen = androidx.compose.runtime.mutableStateOf(true)
        var creations = 0
        var detaches = 0
        lateinit var output: android.view.TextureView
        compose.setContent {
            VideoMiniPlayerFrame(fullscreen = fullscreen.value) {
                androidx.compose.ui.viewinterop.AndroidView(
                    factory = { host ->
                        creations++
                        object : android.view.TextureView(host) {
                                override fun onDetachedFromWindow() {
                                    detaches++
                                    super.onDetachedFromWindow()
                                }
                            }
                            .also { output = it }
                    },
                    modifier = androidx.compose.ui.Modifier.fillMaxSize(),
                )
            }
        }
        compose.waitForIdle()
        val first = output
        repeat(4) {
            compose.runOnIdle { fullscreen.value = !fullscreen.value }
            compose.waitForIdle()
            compose.runOnIdle {
                assertSame(first, output)
                assertTrue(output.isAttachedToWindow)
                assertEquals(1, creations)
                assertEquals(0, detaches)
            }
        }
    }

    @Test
    fun fullscreenAndMiniPlayerSwitchBoundsWithoutWaitingForAnAnimation() {
        val fullscreen = androidx.compose.runtime.mutableStateOf(true)
        compose.setContent {
            Box(Modifier.fillMaxSize().testTag("player-container")) {
                VideoMiniPlayerFrame(fullscreen = fullscreen.value) {
                    Box(Modifier.fillMaxSize().testTag("player-content"))
                }
            }
        }
        compose.waitForIdle()
        val container = compose.onNodeWithTag("player-container").fetchSemanticsNode().boundsInRoot
        val content = compose.onNodeWithTag("player-content")
        val initial = content.fetchSemanticsNode().boundsInRoot
        assertEquals(container.width, initial.width, 1f)
        assertEquals(container.height, initial.height, 1f)

        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle { fullscreen.value = false }
            compose.mainClock.advanceTimeBy(32)
            compose.waitForIdle()
            val mini =
                compose.onNodeWithTag(VIDEO_MINI_PLAYER_TAG).fetchSemanticsNode().boundsInRoot
            assertTrue(mini.width < container.width)
            assertTrue(mini.height < container.height)

            compose.runOnIdle { fullscreen.value = true }
            compose.mainClock.advanceTimeBy(32)
            compose.waitForIdle()
            val restored = content.fetchSemanticsNode().boundsInRoot
            assertEquals(container.width, restored.width, 1f)
            assertEquals(container.height, restored.height, 1f)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun render(
        playing: Boolean = true,
        canControl: Boolean = true,
        onToggle: () -> Unit = {},
        onClose: () -> Unit = {},
        onExpand: () -> Unit = {},
    ) {
        compose.setContent {
            ZenStreamTheme {
                Box(
                    Modifier.fillMaxSize().background(Color(0xFF111114)).testTag("browse-surface")
                ) {
                    VideoMiniPlayerFrame {
                        Box(Modifier.fillMaxSize().background(Color(0xFF34304B))) {
                            MiniVideoControls(
                                playing,
                                canControl,
                                30.0,
                                120.0,
                                onToggle,
                                onClose,
                                onExpand,
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun controlsAreVisibleImmediatelyAndHaveSeparateActions() {
        var toggles = 0
        var closes = 0
        var expands = 0
        render(onToggle = { toggles++ }, onClose = { closes++ }, onExpand = { expands++ })
        compose
            .onNodeWithContentDescription(context.getString(R.string.pause))
            .assertIsDisplayed()
            .performClick()
        compose
            .onNodeWithContentDescription(context.getString(R.string.player_close))
            .assertIsDisplayed()
            .performClick()
        compose
            .onRoot()
            .captureToImage()
            .asAndroidBitmap()
            .compress(
                android.graphics.Bitmap.CompressFormat.PNG,
                100,
                context.filesDir.resolve("video-mini-player.png").outputStream(),
            )
        compose.onNodeWithTag(VIDEO_MINI_PLAYER_TAG).performTouchInput {
            click(Offset(center.x, height * .75f))
        }
        compose.runOnIdle {
            assertEquals(1, toggles)
            assertEquals(1, closes)
            assertEquals(1, expands)
        }
    }

    @Test
    fun viewerControlsFollowSyncplayPermissions() {
        render(canControl = false)
        compose.onNodeWithContentDescription(context.getString(R.string.pause)).assertIsNotEnabled()
        compose
            .onNodeWithContentDescription(context.getString(R.string.player_close))
            .assertIsEnabled()
        compose
            .onAllNodes(
                SemanticsMatcher.keyIsDefined(
                    androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo
                )
            )
            .assertCountEquals(0)
    }

    @Test
    fun draggingSnapsToTheOppositeCornerAndDoesNotExpand() {
        var expands = 0
        render(onExpand = { expands++ })
        val player = compose.onNodeWithTag(VIDEO_MINI_PLAYER_TAG)
        val before = player.fetchSemanticsNode().boundsInRoot
        player.performTouchInput {
            down(Offset(center.x, height * .75f))
            moveBy(Offset(-before.left, -before.top), 300)
            up()
        }
        compose.waitForIdle()
        val after = player.fetchSemanticsNode().boundsInRoot
        assertTrue(after.left < before.left)
        assertTrue(after.top < before.top)
        assertEquals(0, expands)
        val preferences = context.getSharedPreferences("video_miniplayer", Context.MODE_PRIVATE)
        assertFalse(preferences.getBoolean("right", true))
        assertFalse(preferences.getBoolean("bottom", true))
    }

    @Test
    fun twoFingerScalingStaysWithinTheScreen() {
        render()
        val player = compose.onNodeWithTag(VIDEO_MINI_PLAYER_TAG)
        val before = player.fetchSemanticsNode().boundsInRoot
        val closeButton =
            compose.onNodeWithContentDescription(context.getString(R.string.player_close))
        val closeBefore = closeButton.fetchSemanticsNode().boundsInRoot
        player.performTouchInput {
            down(0, center - Offset(30f, 0f))
            down(1, center + Offset(30f, 0f))
            moveTo(0, center - Offset(180f, 0f))
            moveTo(1, center + Offset(180f, 0f))
            up(0)
            up(1)
        }
        compose.waitForIdle()
        val after = player.fetchSemanticsNode().boundsInRoot
        val closeAfter = closeButton.fetchSemanticsNode().boundsInRoot
        val screen = compose.onNodeWithTag("browse-surface").fetchSemanticsNode().boundsInRoot
        assertTrue(after.width > before.width)
        assertTrue(after.left >= screen.left)
        assertTrue(after.right <= screen.right)
        assertTrue(after.top >= screen.top)
        assertTrue(after.bottom <= screen.bottom)
        assertEquals(closeBefore.width, closeAfter.width, 1f)
        assertEquals(closeBefore.height, closeAfter.height, 1f)
        assertTrue(closeAfter.left >= after.left)
        assertTrue(closeAfter.right <= after.right)
        val maxControlInset = with(compose.density) { 5.dp.toPx() }
        assertTrue(after.right - closeAfter.right <= maxControlInset)
    }

    @Test
    fun controlsRemainUsableAfterRepeatedMinimumAndMaximumResizing() {
        var toggles = 0
        var closes = 0
        var expands = 0
        render(onToggle = { toggles++ }, onClose = { closes++ }, onExpand = { expands++ })
        val player = compose.onNodeWithTag(VIDEO_MINI_PLAYER_TAG)
        val closeButton =
            compose.onNodeWithContentDescription(context.getString(R.string.player_close))
        val pauseButton = compose.onNodeWithContentDescription(context.getString(R.string.pause))
        val screen = compose.onNodeWithTag("browse-surface").fetchSemanticsNode().boundsInRoot
        val minimumWidth = with(compose.density) { 192.dp.toPx() }
        val initial = player.fetchSemanticsNode().boundsInRoot

        resizeByPinching(player, startRadius = 30f, endRadius = 180f)
        val maximum = player.fetchSemanticsNode().boundsInRoot
        assertTrue(maximum.width > initial.width)
        assertTrue(maximum.left >= screen.left)
        assertTrue(maximum.right <= screen.right)
        assertControlInside(closeButton, player)
        compose.runOnIdle {
            assertEquals(0, toggles)
            assertEquals(0, closes)
            assertEquals(0, expands)
        }
        pauseButton.assertIsDisplayed().performClick()
        closeButton.assertIsDisplayed().performClick()
        tapExpandSurface(player)

        // Return to the size limit, then resize rapidly twice more to catch stale bounds.
        resizeByPinching(player, startRadius = 80f, endRadius = 5f)
        val minimum = player.fetchSemanticsNode().boundsInRoot
        assertEquals(minimumWidth, minimum.width, 1f)
        assertControlInside(closeButton, player)
        compose.runOnIdle {
            assertEquals(1, toggles)
            assertEquals(1, closes)
            assertEquals(1, expands)
        }
        pauseButton.assertIsDisplayed().performClick()
        closeButton.assertIsDisplayed().performClick()
        tapExpandSurface(player)

        resizeByPinching(player, startRadius = 5f, endRadius = 80f)
        val largerAgain = player.fetchSemanticsNode().boundsInRoot
        assertTrue(largerAgain.width > minimum.width)
        assertControlInside(closeButton, player)
        resizeByPinching(player, startRadius = 80f, endRadius = 5f)
        assertEquals(minimumWidth, player.fetchSemanticsNode().boundsInRoot.width, 1f)
        assertControlInside(closeButton, player)

        compose.runOnIdle {
            assertEquals(2, toggles)
            assertEquals(2, closes)
            assertEquals(2, expands)
        }
    }

    private fun resizeByPinching(
        player: SemanticsNodeInteraction,
        startRadius: Float,
        endRadius: Float,
    ) {
        player.performTouchInput {
            down(0, center - Offset(startRadius, 0f))
            down(1, center + Offset(startRadius, 0f))
            moveTo(0, center - Offset(endRadius, 0f))
            moveTo(1, center + Offset(endRadius, 0f))
            up(0)
            up(1)
        }
        compose.waitForIdle()
    }

    private fun assertControlInside(
        closeButton: SemanticsNodeInteraction,
        player: SemanticsNodeInteraction,
    ) {
        val playerBounds = player.fetchSemanticsNode().boundsInRoot
        val closeBounds = closeButton.fetchSemanticsNode().boundsInRoot
        assertTrue(closeBounds.left >= playerBounds.left)
        assertTrue(closeBounds.right <= playerBounds.right)
        assertTrue(closeBounds.top >= playerBounds.top)
        assertTrue(closeBounds.bottom <= playerBounds.bottom)
    }

    private fun tapExpandSurface(player: SemanticsNodeInteraction) {
        player.performTouchInput { click(Offset(center.x, height * .75f)) }
    }

    @Test
    fun releaseGlidesThroughIntermediatePositionsBeforeAligning() {
        render()
        val player = compose.onNodeWithTag(VIDEO_MINI_PLAYER_TAG)
        val before = player.fetchSemanticsNode().boundsInRoot
        compose.mainClock.autoAdvance = false
        player.performTouchInput {
            down(Offset(center.x, height * .75f))
            moveBy(Offset(-before.left * .7f, -before.top * .7f), 300)
            up()
        }
        compose.mainClock.advanceTimeBy(32)
        val released = player.fetchSemanticsNode().boundsInRoot
        compose.mainClock.advanceTimeBy(80)
        val middle = player.fetchSemanticsNode().boundsInRoot
        compose.mainClock.advanceTimeBy(400)
        val aligned = player.fetchSemanticsNode().boundsInRoot
        assertTrue(
            "the first animation frames must stay away from the destination",
            released.top > aligned.top + 5f,
        )
        assertTrue(
            "the player must move through intermediate positions",
            middle.top < released.top && middle.top > aligned.top,
        )
        compose.mainClock.autoAdvance = true
    }
}
