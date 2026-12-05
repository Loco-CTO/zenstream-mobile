package com.zenstream.zenstreammobile.ui.components

import android.net.ConnectivityManager
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.zenstream.zenstreammobile.R

internal enum class StatusArt(@param:DrawableRes @get:DrawableRes val drawable: Int) {
    Offline(R.drawable.zeni_offline),
    ServerUnavailable(R.drawable.zeni_server_unavailable),
    NotFound(R.drawable.zeni_not_found),
    PlaybackFailed(R.drawable.zeni_playback_failed),
    NoResults(R.drawable.zeni_no_results),
    EmptyWatchlist(R.drawable.zeni_empty_watchlist),
}

@Composable
internal fun StatusIllustration(art: StatusArt, modifier: Modifier = Modifier) {
    Image(painterResource(art.drawable), contentDescription = null, modifier = modifier)
}

@Composable
internal fun IllustratedStatus(
    title: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    art: StatusArt = StatusArt.ServerUnavailable,
    onRetry: (() -> Unit)? = null,
    compact: Boolean = false,
    player: Boolean = false,
    actions: (@Composable () -> Unit)? = null,
) {
    val offline = art == StatusArt.ServerUnavailable && noActiveNetwork()
    val titleColor = if (player) Color.White else MaterialTheme.colorScheme.onSurface
    val detailColor =
        if (player) Color.White.copy(alpha = .8f) else MaterialTheme.colorScheme.onSurfaceVariant
    Box(modifier, contentAlignment = Alignment.Center) {
        val scrolling =
            if (!compact || player) Modifier.verticalScroll(rememberScrollState()) else Modifier
        Column(
            modifier =
                scrolling.padding(horizontal = 20.dp, vertical = if (compact) 8.dp else 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StatusIllustration(
                if (offline) StatusArt.Offline else art,
                Modifier.width(if (compact) 100.dp else 196.dp)
                    .heightIn(max = if (compact) 74.dp else 144.dp),
            )
            Text(
                if (offline) stringResource(R.string.status_offline_title) else title,
                color = titleColor,
                style =
                    if (compact) MaterialTheme.typography.titleMedium
                    else MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            val description = if (offline) stringResource(R.string.status_offline_hint) else detail
            if (!description.isNullOrBlank() && (offline || description != title)) {
                Text(
                    description,
                    color = detailColor,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                )
            }
            if (onRetry != null) {
                Button(onClick = onRetry) { Text(stringResource(R.string.retry)) }
            }
            actions?.invoke()
        }
    }
}

@Composable
internal fun IllustratedRetryRow(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    art: StatusArt = StatusArt.ServerUnavailable,
    accent: Color = MaterialTheme.colorScheme.primary,
) {
    val offline = art == StatusArt.ServerUnavailable && noActiveNetwork()
    Row(
        modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        StatusIllustration(if (offline) StatusArt.Offline else art, Modifier.width(56.dp))
        Text(
            if (offline) stringResource(R.string.status_offline_title) else message,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        TextButton(onClick = onRetry) {
            Text(stringResource(R.string.retry), color = accent)
        }
    }
}

@Composable
private fun noActiveNetwork(): Boolean {
    val connectivity = LocalContext.current.getSystemService(ConnectivityManager::class.java)
    return connectivity != null && connectivity.activeNetwork == null
}
