package com.zenstream.zenstreammobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.SheetState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.composables.icons.lucide.R as LucideR

private val OverlaySurface = Color(0xFF242424)
private val Selection = Color(0xFF494949)
private val Foreground = Color(0xFFF7F7F7)
private val Secondary = Color(0xFFB8B8B8)
private val Handle = Color(0xFF747474)

private val OverlayColors =
    darkColorScheme(
        primary = Foreground,
        onPrimary = OverlaySurface,
        primaryContainer = Selection,
        onPrimaryContainer = Foreground,
        inversePrimary = Selection,
        secondary = Secondary,
        onSecondary = OverlaySurface,
        secondaryContainer = Selection,
        onSecondaryContainer = Foreground,
        tertiary = Secondary,
        onTertiary = OverlaySurface,
        tertiaryContainer = Selection,
        onTertiaryContainer = Foreground,
        background = Color(0xFF181818),
        onBackground = Foreground,
        surface = OverlaySurface,
        onSurface = Foreground,
        surfaceVariant = Color(0xFF303030),
        onSurfaceVariant = Secondary,
        surfaceTint = OverlaySurface,
        inverseSurface = Foreground,
        inverseOnSurface = OverlaySurface,
        error = Foreground,
        onError = OverlaySurface,
        errorContainer = Selection,
        onErrorContainer = Foreground,
        outline = Handle,
        outlineVariant = Selection,
        scrim = Color.Black,
        surfaceBright = Selection,
        surfaceDim = Color(0xFF181818),
        surfaceContainerLowest = Color(0xFF181818),
        surfaceContainerLow = Color(0xFF202020),
        surfaceContainer = OverlaySurface,
        surfaceContainerHigh = Color(0xFF303030),
        surfaceContainerHighest = Selection,
    )

@Composable
internal fun AppOverlayTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = OverlayColors, content = content)
}

@Composable
internal fun AppDialog(
    onDismissRequest: () -> Unit,
    properties: DialogProperties = DialogProperties(),
    content: @Composable () -> Unit,
) {
    Dialog(onDismissRequest = onDismissRequest, properties = properties) {
        AppOverlayTheme(content)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: (@Composable () -> Unit)? = null,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    properties: DialogProperties = DialogProperties(),
) {
    AppOverlayTheme {
        BasicAlertDialog(onDismissRequest = onDismissRequest, properties = properties) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ) {
                Column(Modifier.padding(horizontal = 24.dp, vertical = 20.dp)) {
                    Column(
                        modifier =
                            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (title != null) {
                            Column(Modifier.semantics { heading() }) {
                                ProvideTextStyle(MaterialTheme.typography.titleLarge, title)
                            }
                        }
                        if (text != null) {
                            CompositionLocalProvider(
                                LocalContentColor provides
                                    MaterialTheme.colorScheme.onSurfaceVariant
                            ) {
                                ProvideTextStyle(MaterialTheme.typography.bodyMedium, text)
                            }
                        }
                    }
                    if (confirmButton != null || dismissButton != null) {
                        DialogActions {
                            dismissButton?.invoke()
                            confirmButton?.invoke()
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DialogActions(content: @Composable () -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(top = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        content()
    }
}

@Composable
internal fun PrimaryDialogButton(
    onClick: () -> Unit,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.heightIn(min = 48.dp),
        content = content,
    )
}

@Composable
internal fun SecondaryDialogButton(
    onClick: () -> Unit,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.heightIn(min = 48.dp),
        colors =
            ButtonDefaults.textButtonColors(
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
            ),
        content = content,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppModalBottomSheet(
    onDismissRequest: () -> Unit,
    sheetState: SheetState = rememberModalBottomSheetState(),
    sheetMaxWidth: Dp = BottomSheetDefaults.SheetMaxWidth,
    scrimColor: Color = Color.Black.copy(alpha = .58f),
    content: @Composable ColumnScope.() -> Unit,
) {
    val appColors = MaterialTheme.colorScheme
    val sheetColors =
        OverlayColors.copy(
            primary = appColors.primary,
            onPrimary = appColors.onPrimary,
            primaryContainer = appColors.primaryContainer,
            onPrimaryContainer = appColors.onPrimaryContainer,
            secondary = appColors.secondary,
            onSecondary = appColors.onSecondary,
            secondaryContainer = appColors.primaryContainer,
            onSecondaryContainer = appColors.onPrimaryContainer,
        )
    MaterialTheme(colorScheme = sheetColors) {
        ModalBottomSheet(
            onDismissRequest = onDismissRequest,
            sheetState = sheetState,
            sheetMaxWidth = sheetMaxWidth,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = 0.dp,
            scrimColor = scrimColor,
            dragHandle = { BottomSheetDefaults.DragHandle(color = Handle) },
            content = content,
        )
    }
}

@Composable
internal fun SheetHeading(title: String, icon: Int) {
    Row(
        modifier =
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp).semantics {
                heading()
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(22.dp))
        Text(title, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
internal fun SheetOption(
    label: String,
    selected: Boolean?,
    icon: Int? = null,
    iconContentDescription: String? = null,
    onClick: () -> Unit,
) {
    val interaction =
        if (selected != null)
            Modifier.selectable(selected, role = Role.RadioButton, onClick = onClick)
        else Modifier.clickable(role = Role.Button, onClick = onClick)
    val contentColor =
        if (selected == true) MaterialTheme.colorScheme.onPrimaryContainer
        else MaterialTheme.colorScheme.onSurface
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .heightIn(min = 52.dp)
                .clip(MaterialTheme.shapes.small)
                .background(
                    if (selected == true) MaterialTheme.colorScheme.primaryContainer
                    else Color.Transparent
                )
                .then(interaction)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        icon?.let {
            Icon(
                painterResource(it),
                iconContentDescription,
                modifier = Modifier.size(20.dp),
                tint = contentColor,
            )
        }
        Text(
            label,
            modifier = Modifier.weight(1f),
            color = contentColor,
            style = MaterialTheme.typography.bodyLarge,
        )
        if (selected == true) {
            Icon(
                painterResource(LucideR.drawable.lucide_ic_check),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = contentColor,
            )
        }
    }
}
