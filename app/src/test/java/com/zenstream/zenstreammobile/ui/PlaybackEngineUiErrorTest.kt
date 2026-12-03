package com.zenstream.zenstreammobile.ui

import com.zenstream.zenstreammobile.ui.player.Media3FailureKind
import com.zenstream.zenstreammobile.ui.player.Media3TerminalReason
import com.zenstream.zenstreammobile.ui.player.media3TerminalReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackEngineUiErrorTest {
    @Test
    fun appAuthoredMedia3FailuresUseTypedHdrAccessAndTrackReasons() {
        val cases =
            listOf(
                Example(
                    Media3FailureKind.HDR_UNSUPPORTED,
                    null,
                    true,
                    Media3TerminalReason.HDR_UNSUPPORTED,
                ),
                Example(
                    Media3FailureKind.AUTHENTICATION,
                    401,
                    true,
                    Media3TerminalReason.ACCESS_REJECTED,
                ),
                Example(
                    Media3FailureKind.AUTHENTICATION,
                    403,
                    false,
                    Media3TerminalReason.ACCESS_REJECTED,
                ),
                Example(Media3FailureKind.CONTAINER, null, true, Media3TerminalReason.VIDEO_TRACK),
                Example(Media3FailureKind.DECODER, null, false, Media3TerminalReason.AUDIO_TRACK),
                Example(Media3FailureKind.NETWORK, 502, true, Media3TerminalReason.VIDEO_TRACK),
            )
        for ((kind, status, video, expected) in cases) {
            val reason = media3TerminalReason(kind, status, video)
            assertEquals(
                PlaybackUiError.Media3(expected),
                playbackEngineUiError("raw support diagnostic", reason),
            )
        }
    }

    @Test
    fun untypedExternalErrorsAreNotTranslatedEvenWhenTextMatchesAnAppReason() {
        val message = "The server rejected playback access."
        assertEquals(PlaybackUiError.Literal(message), playbackEngineUiError(message, null))
    }

    @Test
    fun clearingEngineErrorDoesNotResurfaceRetainedMedia3Metadata() {
        assertNull(playbackEngineUiError(null, Media3TerminalReason.ACCESS_REJECTED))
    }

    private data class Example(
        val kind: Media3FailureKind,
        val httpStatus: Int?,
        val video: Boolean,
        val expected: Media3TerminalReason,
    )
}
