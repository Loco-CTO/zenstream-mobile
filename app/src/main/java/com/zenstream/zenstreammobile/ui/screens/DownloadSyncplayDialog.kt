package com.zenstream.zenstreammobile.ui.screens

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.ui.DownloadSyncplayPrompt
import com.zenstream.zenstreammobile.ui.components.GraphiteAlertDialog
import com.zenstream.zenstreammobile.ui.components.GraphitePrimaryDialogButton
import com.zenstream.zenstreammobile.ui.components.GraphiteSecondaryDialogButton

@Composable
internal fun DownloadSyncplayDialog(
    prompt: DownloadSyncplayPrompt,
    onStream: () -> Unit,
    onContinueSolo: () -> Unit,
    onClosePlayer: () -> Unit = {},
) {
    val (title, message) =
        when (prompt) {
            DownloadSyncplayPrompt.StreamConfirmation ->
                R.string.syncplay_download_stream_title to R.string.syncplay_download_stream_message
            DownloadSyncplayPrompt.Reconnecting ->
                R.string.syncplay_download_reconnect_title to
                    R.string.syncplay_download_reconnect_message
            DownloadSyncplayPrompt.RoomEnded ->
                R.string.syncplay_download_ended_title to R.string.syncplay_download_ended_message
        }
    GraphiteAlertDialog(
        onDismissRequest = {
            if (prompt == DownloadSyncplayPrompt.Reconnecting) onClosePlayer()
        },
        title = { Text(stringResource(title)) },
        text = { Text(stringResource(message)) },
        confirmButton =
            when (prompt) {
                DownloadSyncplayPrompt.StreamConfirmation -> {
                    {
                        GraphitePrimaryDialogButton(onClick = onStream) {
                            Text(stringResource(R.string.syncplay_download_stream_confirm))
                        }
                    }
                }
                DownloadSyncplayPrompt.RoomEnded -> {
                    {
                        GraphitePrimaryDialogButton(onClick = onContinueSolo) {
                            Text(stringResource(R.string.syncplay_download_continue_solo))
                        }
                    }
                }
                DownloadSyncplayPrompt.Reconnecting -> null
            },
        dismissButton =
            if (prompt == DownloadSyncplayPrompt.StreamConfirmation) {
                {
                    GraphiteSecondaryDialogButton(onClick = onContinueSolo) {
                        Text(stringResource(R.string.syncplay_download_stop_watching))
                    }
                }
            } else null,
    )
}
