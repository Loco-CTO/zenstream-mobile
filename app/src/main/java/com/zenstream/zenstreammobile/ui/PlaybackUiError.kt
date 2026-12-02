package com.zenstream.zenstreammobile.ui

/** Playback failures kept in UI state, before any selected interface language is applied. */
sealed interface PlaybackUiError {
    data class Literal(val message: String) : PlaybackUiError

    data object OfflineModeStreamStopped : PlaybackUiError

    data object InitialVideoProfileUnavailable : PlaybackUiError
}
