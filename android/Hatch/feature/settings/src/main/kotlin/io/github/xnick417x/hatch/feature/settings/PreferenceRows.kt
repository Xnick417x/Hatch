package io.github.xnick417x.hatch.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

// Past this font scale three segments stop fitting.
private const val LARGE_FONT_SCALE = 1.5f

private const val DISABLED_ALPHA = 0.38f

@Composable
private fun rowColors(enabled: Boolean): ListItemColors {
    if (enabled) return ListItemDefaults.colors()
    val c = MaterialTheme.colorScheme
    return ListItemDefaults.colors(
        headlineColor = c.onSurface.copy(alpha = DISABLED_ALPHA),
        supportingColor = c.onSurfaceVariant.copy(alpha = DISABLED_ALPHA),
        leadingIconColor = c.onSurfaceVariant.copy(alpha = DISABLED_ALPHA),
        trailingIconColor = c.onSurfaceVariant.copy(alpha = DISABLED_ALPHA),
    )
}

@Composable
private fun RowIcon(icon: ImageVector?) {
    if (icon != null) Icon(icon, contentDescription = null)
}

@Composable
internal fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = summary?.let { { Text(it) } },
        leadingContent = icon?.let { { RowIcon(it) } },
        // The whole row toggles, so the switch itself takes no clicks of its own.
        trailingContent = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
        colors = rowColors(enabled),
        modifier = modifier.toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange),
    )
}

@Composable
internal fun <T> ChoiceRow(
    title: String,
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val selectedText = stringResource(R.string.settings_selected)
    Box(modifier) {
        ListItem(
            headlineContent = { Text(title) },
            supportingContent = { Text(label(selected)) },
            leadingContent = icon?.let { { RowIcon(it) } },
            trailingContent = { Icon(Icons.Outlined.UnfoldMore, contentDescription = null) },
            colors = rowColors(enabled),
            modifier = Modifier.clickable(enabled = enabled, role = Role.DropdownList) { open = true },
        )
        DropdownMenu(
            expanded = open && enabled,
            onDismissRequest = { open = false },
            modifier = Modifier.selectableGroup(),
        ) {
            options.forEach { option ->
                val isSelected = option == selected
                DropdownMenuItem(
                    text = { Text(label(option)) },
                    onClick = {
                        open = false
                        if (!isSelected) onSelect(option)
                    },
                    trailingIcon = if (isSelected) {
                        { Icon(Icons.Outlined.Check, contentDescription = selectedText) }
                    } else {
                        null
                    },
                )
            }
        }
    }
}

// Exclusive choices; big fonts turn them into a radio list.
@Composable
internal fun <T> SegmentedRow(
    title: String,
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) {
    val large = LocalDensity.current.fontScale >= LARGE_FONT_SCALE
    Column(modifier.fillMaxWidth()) {
        ListItem(
            headlineContent = { Text(title) },
            leadingContent = icon?.let { { RowIcon(it) } },
        )
        if (large) {
            Column(Modifier.selectableGroup()) {
                options.forEach { option ->
                    ListItem(
                        headlineContent = { Text(label(option)) },
                        leadingContent = { RadioButton(selected = option == selected, onClick = null) },
                        modifier = Modifier.selectable(selected = option == selected, role = Role.RadioButton) { onSelect(option) },
                    )
                }
            }
        } else {
            SingleChoiceSegmentedButtonRow(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            ) {
                options.forEachIndexed { index, option ->
                    SegmentedButton(
                        selected = option == selected,
                        onClick = { onSelect(option) },
                        shape = SegmentedButtonDefaults.itemShape(index, options.size),
                    ) { Text(label(option)) }
                }
            }
        }
    }
}

@Composable
internal fun SliderRow(
    title: String,
    summary: String,
    valueText: String,
    position: Float,
    positions: Int,
    onPositionChange: (Float) -> Unit,
    onPositionChangeFinished: () -> Unit,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    canDecrease: Boolean,
    canIncrease: Boolean,
    decreaseDescription: String,
    increaseDescription: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    Column(modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        ListItem(
            headlineContent = { Text(title) },
            supportingContent = { Text(summary) },
            leadingContent = icon?.let { { RowIcon(it) } },
            colors = rowColors(enabled),
        )
        Text(
            valueText,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        ) {
            IconButton(onClick = onDecrease, enabled = enabled && canDecrease) {
                Icon(Icons.Outlined.Remove, contentDescription = decreaseDescription)
            }
            Slider(
                value = position,
                onValueChange = onPositionChange,
                onValueChangeFinished = onPositionChangeFinished,
                valueRange = 0f..positions.toFloat(),
                steps = (positions - 1).coerceAtLeast(0),
                enabled = enabled,
                // Forty stops crowd the track, so ticks are left out.
                colors = SliderDefaults.colors(
                    activeTickColor = Color.Transparent,
                    inactiveTickColor = Color.Transparent,
                    disabledActiveTickColor = Color.Transparent,
                    disabledInactiveTickColor = Color.Transparent,
                ),
                // Without this, TalkBack reads the slider as a bare percentage.
                modifier = Modifier
                    .weight(1f)
                    .semantics { stateDescription = valueText },
            )
            IconButton(onClick = onIncrease, enabled = enabled && canIncrease) {
                Icon(Icons.Outlined.Add, contentDescription = increaseDescription)
            }
        }
    }
}

@Composable
internal fun LinkRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    icon: ImageVector? = null,
    external: Boolean = false,
    enabled: Boolean = true,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = summary?.let { { Text(it) } },
        leadingContent = icon?.let { { RowIcon(it) } },
        trailingContent = if (external) {
            { Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null) }
        } else {
            null
        },
        colors = rowColors(enabled),
        modifier = modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    )
}

@Composable
internal fun InfoRow(
    title: String,
    value: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    note: String? = null,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(value)
                if (note != null) Text(note, style = MaterialTheme.typography.bodySmall)
            }
        },
        leadingContent = icon?.let { { RowIcon(it) } },
        modifier = modifier,
    )
}

// A row with a status line and an optional action, for permissions.
@Composable
internal fun StatusRow(
    title: String,
    summary: String,
    status: String,
    granted: Boolean,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    action: (@Composable () -> Unit)? = null,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(summary)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (granted) {
                        Icon(
                            Icons.Outlined.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Text(
                        status,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    )
                }
                if (action != null) Box(Modifier.padding(top = 4.dp)) { action() }
            }
        },
        leadingContent = icon?.let { { RowIcon(it) } },
        modifier = modifier,
    )
}

@Composable
internal fun NoticeCard(
    icon: ImageVector,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, contentDescription = null)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(body, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
