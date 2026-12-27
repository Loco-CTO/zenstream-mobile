package com.zenstream.zenstreammobile.offline

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.R as LucideR
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.ui.components.SettingsChoiceSelector
import kotlinx.coroutines.launch

@Composable
internal fun DownloadSettings(
    runtime: OfflineRuntime,
    profile: OfflineProfile,
    profiles: List<OfflineProfile>,
) {
    val used by runtime.database.offline().storageUsed(profile.id).collectAsState(initial = 0L)
    val connection by runtime.connection.state.collectAsState()
    val metered by runtime.connection.allowMetered.collectAsState()
    val autoMedia by runtime.connection.autoUpdateMedia.collectAsState()
    val lastCheck by
        runtime.database.offline().lastMetadataSuccess(profile.id).collectAsState(initial = null)
    val maintenance by
        runtime.database.offline().maintenanceStatus(profile.id).collectAsState(initial = null)
    var checking by remember { mutableStateOf(false) }
    val limit by runtime.connection.downloadLimitBytes.collectAsState()
    var text by
        remember(limit) {
            mutableStateOf(limit?.toDouble()?.div(OFFLINE_FREE_RESERVE)?.toString().orEmpty())
        }
    var invalid by remember { mutableStateOf(false) }
    val actions = LocalDownloadUi.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val offlineLabel = stringResource(R.string.offline_use_mode)
    val meteredLabel = stringResource(R.string.offline_allow_metered)
    val noLimitLabel = stringResource(R.string.offline_no_limit)
    val autoMediaLabel = stringResource(R.string.offline_auto_media_updates)
    Column(
        Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (profiles.size > 1) {
            SettingsChoiceSelector(
                title = stringResource(R.string.profile),
                selected = profile.id,
                options =
                    profiles.associate { saved ->
                        val host = android.net.Uri.parse(saved.serverUrl).host
                        saved.id to
                            if (host.isNullOrBlank()) saved.displayName
                            else "${saved.displayName} · $host"
                    },
                selectedLabel = profile.displayName,
                onChange = { id -> scope.launch { runtime.connection.selectProfile(id) } },
            )
        }
        Text(
            stringResource(R.string.offline_connection_settings),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surface) {
            Column {
                Row(
                    Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(offlineLabel, style = MaterialTheme.typography.titleSmall)
                        Text(
                            stringResource(R.string.offline_mode_help),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        connection.mode == ConnectionMode.OFFLINE,
                        modifier = Modifier.semantics { contentDescription = offlineLabel },
                        onCheckedChange = { enabled ->
                            scope.launch {
                                if (enabled) runtime.connection.setMode(ConnectionMode.OFFLINE)
                                else runtime.reconnect()
                            }
                        },
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                Row(
                    Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        meteredLabel,
                        Modifier.weight(1f).padding(end = 12.dp),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Switch(
                        metered,
                        modifier = Modifier.semantics { contentDescription = meteredLabel },
                        onCheckedChange = {
                            scope.launch {
                                runtime.connection.setAllowMetered(it)
                                runtime.database.offline().retryDeferredMetadata(profile.id)
                                runtime.checkDownloadedLibrary(profile.id)
                                if (
                                    runtime.database
                                        .offline()
                                        .mediaUpdateTransfers(profile.id)
                                        .any { row ->
                                            row.state !in
                                                setOf("complete", "cancelled", "failed", "paused")
                                        }
                                )
                                    DownloadExecution.scheduleMediaUpdates(
                                        context,
                                        profile.id,
                                        replace = true,
                                    )
                            }
                        },
                    )
                }
            }
        }
        DownloadNotificationSettings()
        DownloadBatterySettings()
        AccountTransferDownloadSettings(runtime, profile.id)
        Text(
            stringResource(R.string.offline_storage_settings),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(
                        R.string.offline_storage_used,
                        Formatter.formatFileSize(context, used),
                    ),
                    style = MaterialTheme.typography.titleMedium,
                )
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.offline_no_limit),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Switch(
                        limit == null,
                        modifier = Modifier.semantics { contentDescription = noLimitLabel },
                        onCheckedChange = { unlimited ->
                            scope.launch {
                                runtime.connection.setDownloadLimit(
                                    if (unlimited) null else 10L * OFFLINE_FREE_RESERVE
                                )
                            }
                        },
                    )
                }
                if (limit != null) {
                    OutlinedTextField(
                        text,
                        {
                            text = it
                            invalid = false
                        },
                        label = { Text(stringResource(R.string.offline_limit_size)) },
                        supportingText = {
                            if (invalid) Text(stringResource(R.string.offline_limit_invalid))
                        },
                        isError = invalid,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = {
                            val value = text.toDoubleOrNull()
                            if (value == null || !value.isFinite() || value <= 0 || value > 1048576)
                                invalid = true
                            else
                                scope.launch {
                                    runtime.connection.setDownloadLimit(
                                        (value * OFFLINE_FREE_RESERVE).toLong()
                                    )
                                }
                        }
                    ) {
                        Text(stringResource(R.string.save))
                    }
                }
                Text(
                    stringResource(R.string.offline_storage_help),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surface) {
            Row(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        stringResource(R.string.offline_auto_media_updates),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        stringResource(R.string.offline_auto_media_updates_help),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    autoMedia,
                    modifier =
                        Modifier.semantics {
                            contentDescription = autoMediaLabel
                        },
                    onCheckedChange = { enabled ->
                        if (enabled && actions?.requireBatteryExemption?.invoke() == false)
                            return@Switch
                        scope.launch {
                            runtime.setAutoUpdateMedia(enabled)
                            if (enabled) runtime.refreshMetadata(profile.id)
                        }
                    },
                )
            }
        }
        Text(
            stringResource(R.string.offline_automatic_updates_help),
            style = MaterialTheme.typography.bodySmall,
        )
        lastCheck?.let { timestamp ->
            Text(
                stringResource(
                    R.string.offline_last_checked,
                    java.text.DateFormat.getDateTimeInstance(
                            java.text.DateFormat.SHORT,
                            java.text.DateFormat.SHORT,
                        )
                        .format(java.util.Date(timestamp)),
                ),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (checking) Text(stringResource(R.string.offline_checking_updates))
        maintenance?.error?.let { error ->
            Text(
                stringResource(
                    if (error == "checking") R.string.offline_checking_updates
                    else if (error == "manual_update_required")
                        R.string.offline_update_manual_needed
                    else if (error == "waiting_for_network")
                        R.string.offline_updates_waiting_network
                    else R.string.offline_update_check_failed
                ),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        LaunchedEffect(maintenance?.lastChecked) { checking = false }
        LaunchedEffect(checking) {
            if (checking) {
                kotlinx.coroutines.delay(30_000)
                checking = false
            }
        }
        TextButton(
            enabled =
                connection.mode == ConnectionMode.AUTOMATIC &&
                    actions?.canDownload?.invoke(profile) == true,
            onClick = { scope.launch { checking = runtime.refreshMetadata(profile.id) } },
        ) {
            Icon(painterResource(LucideR.drawable.lucide_ic_refresh_cw), null, Modifier.size(18.dp))
            Text(stringResource(R.string.offline_refresh_metadata), Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun AccountTransferDownloadSettings(runtime: OfflineRuntime, profileId: String) {
    val scope = rememberCoroutineScope()
    var busy by remember(profileId) { mutableStateOf(false) }
    var status by remember(profileId) { mutableStateOf<Int?>(null) }
    fun perform(recover: Boolean) {
        busy = true
        scope.launch {
            try {
                val result =
                    if (recover) runtime.recoverStagedDownloads(profileId)
                    else runtime.stageDownloadsForAccountTransfer(profileId)
                status =
                    when (result) {
                        OfflineStageResult.STAGED -> R.string.offline_account_stage_ready
                        OfflineStageResult.WAITING -> R.string.offline_account_stage_waiting
                        OfflineStageResult.RECOVERED -> R.string.offline_account_stage_recovered
                        OfflineStageResult.RELEASED -> R.string.offline_account_stage_released
                        OfflineStageResult.NO_PREPARATION -> R.string.offline_account_stage_missing
                    }
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                status = R.string.offline_account_stage_error
            } finally {
                busy = false
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(R.string.offline_account_stage_title),
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            stringResource(R.string.offline_account_stage_help),
            style = MaterialTheme.typography.bodySmall,
        )
        TextButton(onClick = { perform(false) }, enabled = !busy) {
            Text(stringResource(R.string.offline_account_stage_action))
        }
        TextButton(onClick = { perform(true) }, enabled = !busy) {
            Text(stringResource(R.string.offline_account_stage_recover_action))
        }
        if (status == R.string.offline_account_stage_ready) {
            TextButton(
                enabled = !busy,
                onClick = {
                    busy = true
                    scope.launch {
                        try {
                            runtime.switchStagedDownloadAccount(profileId)
                        } catch (error: Exception) {
                            if (error is kotlinx.coroutines.CancellationException) throw error
                            status = R.string.offline_account_stage_error
                        } finally {
                            busy = false
                        }
                    }
                },
            ) {
                Text(stringResource(R.string.offline_account_stage_switch_account))
            }
        }
        status?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall) }
    }
}
