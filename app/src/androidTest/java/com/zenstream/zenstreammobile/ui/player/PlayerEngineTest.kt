package com.zenstream.zenstreammobile.ui.player

import android.view.View
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.zenstream.zenstreammobile.model.MpvPlaybackSettings
import com.zenstream.zenstreammobile.model.MpvVideoOutput
import com.zenstream.zenstreammobile.model.MpvVideoProfile
import com.zenstream.zenstreammobile.model.MpvVideoScaler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlayerEngineTest {
    @Test
    fun media3PlayerViewHidesNativeSubtitleRendering() {
        val engine = Media3PlaybackEngine()
        var playerView: PlayerView? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            playerView =
                engine.createView(InstrumentationRegistry.getInstrumentation().targetContext)
                    as PlayerView
        }

        assertNotNull(playerView?.subtitleView)
        assertEquals(View.GONE, playerView?.subtitleView?.visibility)
        InstrumentationRegistry.getInstrumentation().runOnMainSync { engine.release() }
    }

    @Test
    fun hostedMedia3TransformsItsVideoTogetherWithTheControls() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val engine = Media3PlaybackEngine().apply { hosted = true }
            try {
                val view = engine.createView(instrumentation.targetContext) as PlayerView
                org.junit.Assert.assertTrue(view.videoSurfaceView is android.view.TextureView)
                org.junit.Assert.assertSame(view, engine.createView(instrumentation.targetContext))
                assertEquals(View.GONE, view.subtitleView?.visibility)
            } finally {
                engine.release()
            }
        }
    }

    @Test
    fun media3ActivePlaybackClearsStaleErrors() {
        val failed = EngineState(error = "old playback failed")

        assertNull(media3PlaybackState(failed, Player.STATE_BUFFERING).error)
        assertNull(media3PlaybackState(failed, Player.STATE_READY).error)
    }

    @Test
    fun media3InactivePlaybackStatePreservesErrors() {
        val failed = EngineState(error = "active playback failed")

        assertEquals("active playback failed", media3PlaybackState(failed, Player.STATE_IDLE).error)
        assertEquals(
            "active playback failed",
            media3PlaybackState(failed, Player.STATE_ENDED).error,
        )
    }

    @Test
    fun mpvCaptionOptionsDisableNativeSubtitleTracks() {
        assertEquals(
            mapOf("sub-auto" to "no", "sid" to "no", "secondary-sid" to "no"),
            mpvCaptionOptions,
        )
    }

    @Test
    fun mpvDefaultsUseStableLowCostVideoRendering() {
        val settings = MpvPlaybackSettings()

        assertEquals(MpvVideoOutput.GPU, settings.videoOutput)
        assertEquals(MpvVideoProfile.FAST, settings.profile)
        assertEquals(MpvVideoScaler.BILINEAR, settings.scaler)
        assertEquals(
            listOf(
                "profile" to "fast",
                "scale" to "bilinear",
                "cscale" to "bilinear",
            ),
            mpvVideoRenderingOptions(settings),
        )
    }

    @Test
    fun mpvAdvancedSettingsMapToNativeOptions() {
        val settings =
            MpvPlaybackSettings(
                videoOutput = MpvVideoOutput.GPU_NEXT,
                profile = MpvVideoProfile.GPU_HQ,
                scaler = MpvVideoScaler.LANCZOS,
            )

        assertEquals("gpu-next", settings.videoOutput.storageValue)
        assertEquals(
            listOf(
                "profile" to "gpu-hq",
                "scale" to "lanczos",
                "cscale" to "lanczos",
            ),
            mpvVideoRenderingOptions(settings),
        )
    }

    @Test
    fun mpvPresentationReusesOneTextureViewAndRejectsAReleasedOwner() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        instrumentation.runOnMainSync {
            val engine = MpvPlaybackEngine(context)
            val fullscreen = engine.createView(context)
            org.junit.Assert.assertTrue(fullscreen is android.view.TextureView)
            org.junit.Assert.assertSame(fullscreen, engine.createView(context))
            engine.release()
            org.junit.Assert.assertTrue(runCatching { engine.createView(context) }.isFailure)
        }
    }

    @Test
    fun releasedMpvEngineDoesNotTouchNativeState() {
        val engine = MpvPlaybackEngine(InstrumentationRegistry.getInstrumentation().targetContext)

        engine.release()
        engine.release()
        engine.play()
        engine.pause()
        engine.seekTo(10.0)
        engine.setSpeed(1.25f)

        assertEquals(0.0, engine.currentPositionSeconds(), 0.0)
    }
}
