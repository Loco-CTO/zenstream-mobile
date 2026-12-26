package com.zenstream.zenstreammobile.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.composables.icons.lucide.R as LucideR
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.data.AuthLifecycleLog
import com.zenstream.zenstreammobile.data.CatalogRepository
import com.zenstream.zenstreammobile.data.ConnectionDiagnosticEvent
import com.zenstream.zenstreammobile.data.DiagnosticOutcome
import com.zenstream.zenstreammobile.data.DiagnosticStage
import com.zenstream.zenstreammobile.data.OrchestratorException
import com.zenstream.zenstreammobile.data.connectionDiagnostics
import com.zenstream.zenstreammobile.data.connectionFailure
import com.zenstream.zenstreammobile.data.normalizeServerUrl
import com.zenstream.zenstreammobile.data.serverRequiresLocalNetworkPermission
import com.zenstream.zenstreammobile.ui.LoginViewModel
import com.zenstream.zenstreammobile.ui.authenticationFailureMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun ServerSetupScreen(
    initialServerUrl: String? = null,
    localNetworkPermissionGranted: Boolean = true,
    isLocalNetworkEndpoint: suspend (String) -> Boolean = {
        serverRequiresLocalNetworkPermission(it)
    },
    onRequestLocalNetworkPermission: ((Boolean) -> Unit) -> Unit = { result -> result(true) },
    onOpenAppSettings: () -> Unit = {},
    onCancel: (() -> Unit)? = null,
    onConfigured: suspend (String) -> Unit,
) {
    var server by rememberSaveable { mutableStateOf(initialServerUrl.orEmpty()) }
    var errorResource by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    var localNetworkPermissionDenied by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    if (onCancel != null) BackHandler(onBack = onCancel)

    suspend fun validate(serverUrl: String) {
        try {
            onConfigured(serverUrl)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            val failure = connectionFailure(error)
            AuthLifecycleLog.event(
                "server_validation_failed",
                statusCode = (error as? OrchestratorException)?.statusCode,
                detail = failure.name,
            )
            errorResource = authenticationFailureMessage(failure)
        } finally {
            busy = false
        }
    }
    LaunchedEffect(initialServerUrl) {
        if (!initialServerUrl.isNullOrBlank()) server = initialServerUrl
    }
    LaunchedEffect(localNetworkPermissionGranted) {
        if (localNetworkPermissionGranted && localNetworkPermissionDenied) {
            localNetworkPermissionDenied = false
            if (errorResource == R.string.local_network_permission_denied) errorResource = null
        }
    }
    AuthContainer {
        Icon(
            painter = painterResource(LucideR.drawable.lucide_ic_lock),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(R.string.server_setup_title),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            stringResource(R.string.server_setup_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.padding(8.dp))
        OutlinedTextField(
            value = server,
            onValueChange = {
                server = it
                errorResource = null
                localNetworkPermissionDenied = false
            },
            label = { Text(stringResource(R.string.orchestrator_url)) },
            placeholder = { Text(stringResource(R.string.server_url_hint)) },
            singleLine = true,
            keyboardOptions =
                KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Done,
                ),
            isError = errorResource != null,
            enabled = !busy,
            supportingText = { errorResource?.let { Text(stringResource(it)) } },
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = {
                if (busy) return@Button
                busy = true
                scope.launch {
                    val normalizedServer = runCatching { normalizeServerUrl(server) }.getOrNull()
                    if (normalizedServer == null) {
                        errorResource = R.string.server_url_invalid
                        busy = false
                        return@launch
                    }
                    errorResource = null
                    if (isLocalNetworkEndpoint(normalizedServer)) {
                        focusManager.clearFocus()
                        onRequestLocalNetworkPermission { granted ->
                            if (granted) {
                                scope.launch {
                                    localNetworkPermissionDenied = false
                                    validate(normalizedServer)
                                }
                            } else {
                                connectionDiagnostics.record(
                                    ConnectionDiagnosticEvent(
                                        DiagnosticStage.SERVER_CHECK,
                                        DiagnosticOutcome.FAILED,
                                        localNetworkPermissionMissing = true,
                                    )
                                )
                                localNetworkPermissionDenied = true
                                errorResource = R.string.local_network_permission_denied
                                busy = false
                            }
                        }
                    } else {
                        validate(normalizedServer)
                    }
                }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().navigationBarsPadding(),
        ) {
            AuthButtonContent(loading = busy) {
                Text(stringResource(R.string.continue_label))
            }
        }
        if (localNetworkPermissionDenied) {
            TextButton(onClick = onOpenAppSettings, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.local_network_permission_open_settings))
            }
        }
        ConnectionDiagnosticsAction(serverUrl = server)
        if (onCancel != null) {
            TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.cancel))
            }
        }
    }
}

@Composable
fun LoginScreen(repository: CatalogRepository, onChangeServer: () -> Unit) {
    val vm: LoginViewModel = viewModel(factory = LoginViewModel.Factory(repository))
    val state by vm.uiState.collectAsStateWithLifecycle()
    var password by remember { mutableStateOf("") }
    AuthContainer {
        Icon(
            painter = painterResource(LucideR.drawable.lucide_ic_lock),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(R.string.welcome),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            stringResource(R.string.login_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.padding(8.dp))
        OutlinedTextField(
            value = state.username,
            onValueChange = vm::updateUsername,
            label = { Text(stringResource(R.string.username)) },
            enabled = !state.busy,
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = password,
            onValueChange = {
                password = it
                vm.clearError()
            },
            label = { Text(stringResource(R.string.password)) },
            enabled = !state.busy,
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions =
                KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                ),
            keyboardActions = KeyboardActions(onDone = { vm.login(password) }),
            modifier = Modifier.fillMaxWidth(),
        )
        state.error?.let { failure ->
            Text(
                stringResource(authenticationFailureMessage(failure)),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Button(
            onClick = { vm.login(password) },
            enabled = !state.busy && state.username.isNotBlank() && password.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            AuthButtonContent(loading = state.busy) {
                Text(stringResource(R.string.login))
            }
        }
        OutlinedButton(
            onClick = onChangeServer,
            enabled = !state.busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.change_server))
        }
        val serverUrl by repository.serverUrl.collectAsStateWithLifecycle(initialValue = null)
        ConnectionDiagnosticsAction(serverUrl = serverUrl)
        com.zenstream.zenstreammobile.offline.LocalDownloadUi.current?.let { downloads ->
            TextButton(onClick = downloads.openDownloads, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.offline_downloads))
            }
        }
    }
}

@Composable
private fun AuthButtonContent(loading: Boolean, label: @Composable () -> Unit) {
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
            )
        } else {
            label()
        }
    }
}

@Composable
private fun AuthContainer(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 480.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}
