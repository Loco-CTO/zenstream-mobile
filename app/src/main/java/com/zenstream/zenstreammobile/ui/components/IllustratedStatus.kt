package com.zenstream.zenstreammobile.ui.components

import android.net.ConnectivityManager
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
    EmptyLibrary(R.drawable.zeni_empty_library),
    NoDownloads(R.drawable.zeni_no_downloads),
    SignInAgain(R.drawable.zeni_sign_in_again),
}

@Composable
private fun StatusIllustration(art: StatusArt, modifier: Modifier = Modifier) {
    Image(painterResource(art.drawable), contentDescription = null, modifier = modifier)
}

@Composable
internal fun IllustratedStatus(
    title: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    art: StatusArt = StatusArt.ServerUnavailable,
    onRetry: (() -> Unit)? = null,
    player: Boolean = false,
    actions: (@Composable () -> Unit)? = null,
) {
    val offline = art == StatusArt.ServerUnavailable && noActiveNetwork()
    val scrollState = rememberScrollState()
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        // In a lazy list, the parent supplies scrolling and measures this item unbounded.
        val scrollModifier =
            if (constraints.hasBoundedHeight) Modifier.verticalScroll(scrollState) else Modifier
        Column(
            modifier =
                scrollModifier.padding(horizontal = 20.dp, vertical = if (player) 8.dp else 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StatusIllustration(
                if (offline) StatusArt.Offline else art,
                Modifier.width(if (player) 100.dp else 196.dp)
                    .heightIn(max = if (player) 74.dp else 144.dp),
            )
            IllustratedStatusMessage(
                title = if (offline) stringResource(R.string.status_offline_title) else title,
                detail =
                    if (offline) stringResource(R.string.status_offline_hint)
                    else detail?.takeUnless { it == title },
                player = player,
            )
            if (onRetry != null) {
                Button(onClick = onRetry) { Text(stringResource(R.string.retry)) }
            }
            actions?.invoke()
        }
    }
}

@Composable
private fun IllustratedStatusMessage(title: String, detail: String?, player: Boolean) {
    Text(
        title,
        color = if (player) Color.White else MaterialTheme.colorScheme.onSurface,
        style =
            if (player) MaterialTheme.typography.titleMedium
            else MaterialTheme.typography.titleLarge,
        textAlign = TextAlign.Center,
        modifier = Modifier.semantics { heading() },
    )
    if (!detail.isNullOrBlank()) {
        Text(
            detail,
            color =
                if (player) Color.White.copy(alpha = .8f)
                else MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun noActiveNetwork(): Boolean {
    val connectivity = LocalContext.current.getSystemService(ConnectivityManager::class.java)
    return connectivity != null && connectivity.activeNetwork == null
}
