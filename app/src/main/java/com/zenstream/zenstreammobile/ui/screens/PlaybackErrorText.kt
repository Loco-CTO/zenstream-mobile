package com.zenstream.zenstreammobile.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.ui.PlaybackUiError
import com.zenstream.zenstreammobile.ui.player.Media3TerminalReason

@Composable
internal fun PlaybackUiError.displayText(): String =
    when (this) {
        is PlaybackUiError.Literal -> message
        is PlaybackUiError.Media3 ->
            stringResource(
                when (reason) {
                    Media3TerminalReason.HDR_UNSUPPORTED -> R.string.player_media3_hdr_unsupported
                    Media3TerminalReason.ACCESS_REJECTED -> R.string.player_media3_access_rejected
                    Media3TerminalReason.VIDEO_TRACK -> R.string.player_media3_video_track_failed
                    Media3TerminalReason.AUDIO_TRACK -> R.string.player_media3_audio_track_failed
                }
            )
        PlaybackUiError.OfflineModeStreamStopped ->
            stringResource(R.string.offline_video_stream_paused)
        PlaybackUiError.WifiStreamingRequired -> stringResource(R.string.wifi_streaming_required)
        PlaybackUiError.InitialVideoProfileUnavailable ->
            stringResource(R.string.network_aware_video_start_unavailable)
    }
