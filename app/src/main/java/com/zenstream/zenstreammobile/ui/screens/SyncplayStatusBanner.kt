package com.zenstream.zenstreammobile.ui.screens

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.R as LucideR
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.model.SyncplayGroup
import kotlinx.coroutines.delay

private const val ServerUnreachableDelayMillis = 12_000L

internal data class SyncplayBannerMessage(
    @param:StringRes val title: Int,
    @param:DrawableRes val icon: Int,
    val argument: Any? = null,
    @param:StringRes val detail: Int? = null,
    val spinning: Boolean = false,
)

internal fun syncplayBannerMessage(
    room: SyncplayGroup?,
    interrupted: Boolean,
    unreachable: Boolean,
    canControl: Boolean,
    waitingForMembers: Boolean,
    ended: Boolean,
): SyncplayBannerMessage? {
    if (ended)
        return SyncplayBannerMessage(
            R.string.syncplay_status_ended,
            LucideR.drawable.lucide_ic_users,
        )
    if (room == null) return null
    if (interrupted) {
        return SyncplayBannerMessage(
            title =
                if (unreachable) R.string.syncplay_status_unreachable
                else R.string.syncplay_status_reconnecting,
            icon = LucideR.drawable.lucide_ic_wifi_off,
            detail = R.string.syncplay_status_retrying,
            spinning = !unreachable,
        )
    }
    if (room.hostDisconnectedAt != null) {
        return SyncplayBannerMessage(
            R.string.syncplay_status_host_disconnected,
            LucideR.drawable.lucide_ic_wifi_off,
            detail = R.string.syncplay_status_waiting_for_host,
        )
    }
    if (room.playbackState == "playing") return null

    val watching = room.members.filter { it.watchingTogether }
    val disconnected = watching.filter { it.disconnected == true }
    if (disconnected.isNotEmpty()) {
        val single = disconnected.singleOrNull()
        return SyncplayBannerMessage(
            title =
                if (single != null) R.string.syncplay_status_viewer_disconnected
                else R.string.syncplay_status_viewers_disconnected,
            icon = LucideR.drawable.lucide_ic_wifi_off,
            argument = single?.username ?: disconnected.size,
            detail = R.string.syncplay_status_waiting_for_viewers,
        )
    }
    val readyToResume = room.pauseReason == "background" || room.pauseReason == "host-disconnected"
    if (readyToResume) {
        val away = watching.filter { !it.viewing && it.loading }
        if (away.isNotEmpty()) {
            val single = away.singleOrNull()?.takeIf { it.disconnected == false }
            return SyncplayBannerMessage(
                title =
                    if (single != null) R.string.syncplay_status_viewer_away
                    else R.string.syncplay_status_waiting_for_viewers,
                icon = LucideR.drawable.lucide_ic_users,
                argument = single?.username,
            )
        }
    }
    if (
        waitingForMembers ||
            room.resumeWhenReady ||
            (room.pauseReason == "seek" && watching.any { it.loading })
    ) {
        val waiting = watching.filter {
            it.loading || (it.viewing && it.readyGeneration != room.mediaGeneration)
        }
        val buffering = waiting.singleOrNull()?.takeIf { room.pauseReason == "buffering" }
        return SyncplayBannerMessage(
            title =
                when {
                    buffering != null -> R.string.syncplay_status_buffering
                    waiting.size > 1 -> R.string.syncplay_status_waiting_count
                    else -> R.string.syncplay_status_syncing
                },
            icon = LucideR.drawable.lucide_ic_users,
            argument = buffering?.username ?: waiting.size.takeIf { it > 1 },
            spinning = true,
        )
    }
    return SyncplayBannerMessage(
        title =
            if (readyToResume) R.string.syncplay_status_ready else R.string.syncplay_status_paused,
        icon =
            if (readyToResume) LucideR.drawable.lucide_ic_play
            else LucideR.drawable.lucide_ic_pause,
        detail = R.string.syncplay_status_host_resumes.takeUnless { canControl },
    )
}

@Composable
internal fun SyncplayStatusBanner(
    room: SyncplayGroup?,
    interrupted: Boolean,
    canControl: Boolean,
    waitingForMembers: Boolean,
    ended: Boolean,
    onContinueSolo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var unreachable by remember(interrupted) { mutableStateOf(false) }
    LaunchedEffect(interrupted) {
        if (interrupted) {
            delay(ServerUnreachableDelayMillis)
            unreachable = true
        }
    }
    val status =
        syncplayBannerMessage(room, interrupted, unreachable, canControl, waitingForMembers, ended)
            ?: return
    val shape = RoundedCornerShape(12.dp)
    val accent = Color(0xFFE5D8FF)
    val argument = status.argument
    Row(
        modifier =
            modifier
                .widthIn(max = 400.dp)
                .testTag("syncplay-status-banner")
                .background(Color(0xED18181B), shape)
                .border(1.dp, Color.White.copy(alpha = .15f), shape)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier =
                Modifier.size(32.dp)
                    .background(accent.copy(alpha = .13f), RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (status.spinning) {
                CircularProgressIndicator(Modifier.size(15.dp), color = accent, strokeWidth = 2.dp)
            } else {
                Icon(painterResource(status.icon), null, Modifier.size(16.dp), tint = accent)
            }
        }
        Column(
            Modifier.weight(1f, fill = false).semantics {
                liveRegion = LiveRegionMode.Polite
            }
        ) {
            Text(
                text =
                    if (argument == null) stringResource(status.title)
                    else stringResource(status.title, argument),
                style = MaterialTheme.typography.labelLarge,
                color = Color.White,
            )
            status.detail?.let {
                Text(
                    stringResource(it),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = .72f),
                )
            }
        }
        if (ended) {
            TextButton(onClick = onContinueSolo) {
                Text(stringResource(R.string.syncplay_status_continue_solo), color = accent)
            }
        }
    }
}
