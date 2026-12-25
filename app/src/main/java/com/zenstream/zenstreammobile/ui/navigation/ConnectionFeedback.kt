package com.zenstream.zenstreammobile.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.R as LucideR
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.offline.Availability
import kotlinx.coroutines.delay

private const val OUTAGE_NOTICE_DURATION_MILLIS = 15_000L

@Composable
internal fun ServerOutageNotice(
    canWorkOffline: Boolean,
    onAction: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dismiss by rememberUpdatedState(onDismiss)
    val timeout =
        LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(
            OUTAGE_NOTICE_DURATION_MILLIS,
            containsIcons = true,
            containsText = true,
            containsControls = true,
        ) ?: OUTAGE_NOTICE_DURATION_MILLIS
    LaunchedEffect(timeout) {
        delay(timeout)
        dismiss()
    }
    Snackbar(
        modifier =
            modifier
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(start = 12.dp, end = 12.dp, top = 64.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        actionOnNewLine = LocalDensity.current.fontScale >= 1.3f,
        action = {
            TextButton(
                onClick = onAction,
                colors =
                    ButtonDefaults.textButtonColors(
                        contentColor = SnackbarDefaults.actionContentColor
                    ),
            ) {
                Text(
                    stringResource(
                        if (canWorkOffline) R.string.offline_choose_local else R.string.retry
                    )
                )
            }
        },
        dismissAction = {
            IconButton(onClick = onDismiss) {
                Icon(
                    painterResource(LucideR.drawable.lucide_ic_x),
                    stringResource(R.string.toast_dismiss),
                )
            }
        },
    ) {
        Text(stringResource(R.string.offline_unreachable_label))
    }
}

@Composable
internal fun OfflineConnectionStatus(
    availability: Availability,
    reconnecting: Boolean,
    onReconnect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        AssistChip(
            onClick = { expanded = true },
            enabled = !reconnecting,
            label = {
                Text(
                    stringResource(
                        if (reconnecting) R.string.offline_reconnecting
                        else R.string.offline_mode_label
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (availability != Availability.UNKNOWN) {
                DropdownMenuItem(
                    enabled = false,
                    text = { Text(stringResource(offlineAvailabilityMessage(availability))) },
                    onClick = {},
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.offline_go_online)) },
                onClick = {
                    expanded = false
                    onReconnect()
                },
            )
        }
    }
}

internal fun offlineAvailabilityMessage(availability: Availability): Int =
    when (availability) {
        Availability.AVAILABLE -> R.string.offline_server_ready
        Availability.SIGN_IN -> R.string.offline_sign_in_manage
        Availability.WRONG_SERVER -> R.string.offline_wrong_server
        Availability.CERTIFICATE -> R.string.auth_tls_failure
        Availability.UNKNOWN,
        Availability.UNAVAILABLE -> R.string.offline_unreachable_label
    }
