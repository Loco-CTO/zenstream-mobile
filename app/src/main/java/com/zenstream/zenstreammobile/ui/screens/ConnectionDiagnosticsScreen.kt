package com.zenstream.zenstreammobile.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Resources
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zenstream.zenstreammobile.BuildConfig
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.data.ACCESS_LOCAL_NETWORK_PERMISSION
import com.zenstream.zenstreammobile.data.ConnectionDiagnosticEvent
import com.zenstream.zenstreammobile.data.DiagnosticOutcome
import com.zenstream.zenstreammobile.data.DiagnosticStage
import com.zenstream.zenstreammobile.data.OrchestratorApi
import com.zenstream.zenstreammobile.data.connectionDiagnostics
import com.zenstream.zenstreammobile.data.normalizeServerUrl
import com.zenstream.zenstreammobile.data.serverRequiresLocalNetworkPermission
import com.zenstream.zenstreammobile.offline.OfflineNetworkPolicy
import com.zenstream.zenstreammobile.ui.authenticationFailureMessage
import com.zenstream.zenstreammobile.ui.components.AppModalBottomSheet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun ConnectionDiagnosticsAction(serverUrl: String?) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.connect_diagnostics))
    }
    if (open) ConnectionDiagnosticsSheet(serverUrl) { open = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConnectionDiagnosticsSheet(serverUrl: String?, onClose: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val api = remember { OrchestratorApi() }
    val revision by connectionDiagnostics.revision.collectAsStateWithLifecycle()
    val history = remember(revision) { connectionDiagnostics.snapshot() }
    val normalized =
        remember(serverUrl) {
            serverUrl?.let { runCatching { normalizeServerUrl(it) }.getOrNull() }
        }
    var running by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf<Boolean?>(null) }
    var offlineProbeBlocked by remember { mutableStateOf(false) }
    val header =
        listOf(
            resources.getString(R.string.settings_version_value, BuildConfig.ZENSTREAM_VERSION),
            resources.getString(R.string.diagnostics_android_api, Build.VERSION.SDK_INT),
            resources.getString(
                R.string.diagnostics_network,
                resources.getString(networkLabel(context)),
            ),
        )
    val diagnostics = history.map { resources.diagnosticLine(it) }
    AppModalBottomSheet(onDismissRequest = onClose) {
        Column(
            Modifier.fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                stringResource(R.string.connect_diagnostics),
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                stringResource(R.string.diagnostics_privacy),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            header.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
            Text(
                stringResource(R.string.diagnostics_recent),
                style = MaterialTheme.typography.titleMedium,
            )
            if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (offlineProbeBlocked) Text(stringResource(R.string.diagnostics_probe_offline))
            if (diagnostics.isEmpty()) Text(stringResource(R.string.diagnostics_no_events))
            diagnostics.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            OutlinedButton(
                enabled = normalized != null && !running,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val address = normalized ?: return@OutlinedButton
                    running = true
                    offlineProbeBlocked = false
                    scope.launch {
                        try {
                            if (!OfflineNetworkPolicy.allowed) {
                                offlineProbeBlocked = true
                            } else if (
                                Build.VERSION.SDK_INT >= 37 &&
                                    context.checkSelfPermission(ACCESS_LOCAL_NETWORK_PERMISSION) !=
                                        PackageManager.PERMISSION_GRANTED &&
                                    serverRequiresLocalNetworkPermission(address)
                            ) {
                                connectionDiagnostics.record(
                                    ConnectionDiagnosticEvent(
                                        DiagnosticStage.SERVER_CHECK,
                                        DiagnosticOutcome.FAILED,
                                        localNetworkPermissionMissing = true,
                                    )
                                )
                            } else {
                                api.fetchConfig(address)
                            }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            // fetchConfig records the typed failure.
                        } finally {
                            running = false
                        }
                    }
                },
            ) {
                Text(stringResource(R.string.diagnostics_test))
            }
            Button(
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val report =
                        (header +
                                connectionDiagnostics.snapshot().map {
                                    resources.diagnosticLine(it)
                                })
                            .joinToString("\n")
                    copied = copyDiagnostics(context, report)
                },
            ) {
                Text(stringResource(R.string.diagnostics_copy))
            }
            copied?.let {
                Text(
                    stringResource(
                        if (it) R.string.diagnostics_copied else R.string.diagnostics_copy_failed
                    )
                )
            }
        }
    }
}

private fun copyDiagnostics(context: Context, report: String): Boolean =
    runCatching {
            val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return false
            val clip =
                ClipData.newPlainText(context.getString(R.string.connect_diagnostics), report)
            clip.description.extras =
                PersistableBundle().apply {
                    putBoolean("android.content.extra.IS_SENSITIVE", true)
                }
            clipboard.setPrimaryClip(clip)
            true
        }
        .getOrDefault(false)

private fun networkLabel(context: Context): Int {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    val network = manager?.activeNetwork ?: return R.string.diagnostics_network_none
    val capabilities =
        manager.getNetworkCapabilities(network) ?: return R.string.diagnostics_network_other
    return when {
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ->
            R.string.diagnostics_network_vpn
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ->
            R.string.diagnostics_network_wifi
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ->
            R.string.diagnostics_network_cellular
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ->
            R.string.diagnostics_network_ethernet
        else -> R.string.diagnostics_network_other
    }
}

private fun Resources.diagnosticLine(event: ConnectionDiagnosticEvent): String {
    val stage =
        when (event.stage) {
            DiagnosticStage.SERVER_CHECK -> R.string.diagnostics_stage_server
            DiagnosticStage.SIGN_IN -> R.string.diagnostics_stage_login
            DiagnosticStage.ACCOUNT_BOOTSTRAP -> R.string.diagnostics_stage_bootstrap
            DiagnosticStage.DOWNLOAD_ACCESS -> R.string.diagnostics_stage_download
            DiagnosticStage.SESSION_STORAGE -> R.string.diagnostics_stage_storage
            DiagnosticStage.SESSION_REFRESH -> R.string.diagnostics_stage_refresh
        }
    val outcome =
        when (event.outcome) {
            DiagnosticOutcome.STARTED -> R.string.diagnostics_started
            DiagnosticOutcome.SUCCEEDED -> R.string.diagnostics_succeeded
            DiagnosticOutcome.FAILED -> R.string.diagnostics_failed
        }
    return listOfNotNull(
            getString(R.string.diagnostics_event, getString(stage), getString(outcome)),
            event.apiVersion?.let { getString(R.string.diagnostics_server_api, it) },
            event.statusCode?.let { getString(R.string.diagnostics_http_status, it) },
            if (event.localNetworkPermissionMissing)
                getString(R.string.local_network_permission_denied)
            else event.failure?.let { getString(authenticationFailureMessage(it)) },
        )
        .joinToString(" · ")
}
