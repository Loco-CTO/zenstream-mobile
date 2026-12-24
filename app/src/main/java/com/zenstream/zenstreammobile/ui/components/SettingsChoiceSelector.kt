package com.zenstream.zenstreammobile.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.R as LucideR

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T> SettingsChoiceSelector(
    title: String,
    selected: T,
    options: Map<T, String>,
    enabled: Boolean = true,
    selectedLabel: String = options.getValue(selected),
    onChange: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    SettingChoiceRow(
        title = title,
        supporting = selectedLabel,
        enabled = enabled,
        onClick = { open = true },
    )
    if (open) {
        val choices = options.entries.toList()
        val selectedIndex = choices.indexOfFirst { it.key == selected }.coerceAtLeast(0)
        AppModalBottomSheet(
            onDismissRequest = { open = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Text(
                title,
                modifier =
                    Modifier.padding(horizontal = 20.dp, vertical = 8.dp).semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
            )
            LazyColumn(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                state = rememberLazyListState(initialFirstVisibleItemIndex = selectedIndex),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(choices) { (option, label) ->
                    SheetOption(label = label, selected = selected == option) {
                        open = false
                        onChange(option)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingChoiceRow(
    title: String,
    supporting: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .heightIn(min = 64.dp)
                .clickable(enabled = enabled, onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = supporting,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Icon(
            painter = painterResource(LucideR.drawable.lucide_ic_chevron_down),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}
