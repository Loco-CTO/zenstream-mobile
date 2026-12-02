package com.zenstream.zenstreammobile.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.ui.PlaybackUiError

@Composable
internal fun PlaybackUiError.displayText(): String =
    when (this) {
        is PlaybackUiError.Literal -> message
        PlaybackUiError.OfflineModeStreamStopped ->
            stringResource(R.string.offline_video_stream_paused)
        PlaybackUiError.InitialVideoProfileUnavailable ->
            stringResource(R.string.network_aware_video_start_unavailable)
    }
