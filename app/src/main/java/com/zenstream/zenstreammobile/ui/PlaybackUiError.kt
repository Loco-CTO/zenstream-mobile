package com.zenstream.zenstreammobile.ui

import com.zenstream.zenstreammobile.ui.player.Media3TerminalReason

/** Playback failures kept in UI state, before any selected interface language is applied. */
sealed interface PlaybackUiError {
    data class Literal(val message: String) : PlaybackUiError

    data class Media3(val reason: Media3TerminalReason) : PlaybackUiError

    data object OfflineModeStreamStopped : PlaybackUiError

    data object WifiStreamingRequired : PlaybackUiError

    data object InitialVideoProfileUnavailable : PlaybackUiError
}

internal fun playbackEngineUiError(
    diagnostic: String?,
    terminalReason: Media3TerminalReason?,
): PlaybackUiError? {
    // Engine playback can retain diagnostic metadata after the actual error has cleared.
    if (diagnostic == null) return null
    return if (terminalReason != null) PlaybackUiError.Media3(terminalReason)
    else PlaybackUiError.Literal(diagnostic)
}
