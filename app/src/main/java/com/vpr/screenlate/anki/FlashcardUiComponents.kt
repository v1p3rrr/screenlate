package com.vpr.screenlate.anki

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vpr.screenlate.R
import com.vpr.screenlate.core.anki.settings.OverwriteMode
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.ui.components.SwitchRow
import com.vpr.screenlate.ui.components.TooltipIconButton
import com.vpr.screenlate.ui.components.doneClearsFocus

@Composable
internal fun AnkiProfileEditors(language: Language, keyId: Any?, content: @Composable () -> Unit) {
    key(language, keyId) { content() }
}

/** How this field changes when a duplicate overwrites or appends to an existing note. */
@Composable
internal fun OverwriteModeBadge(mode: OverwriteMode, onSelect: (OverwriteMode) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.clickable { expanded = true },
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    painter = painterResource(overwriteModeIcon(mode)),
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(overwriteModeShortLabel(mode)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Icon(
                    painter = painterResource(R.drawable.ic_expand_more),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            OverwriteMode.entries.forEach { option ->
                DropdownMenuItem(
                    leadingIcon = {
                        Icon(
                            painter = painterResource(overwriteModeIcon(option)),
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(stringResource(overwriteModeShortLabel(option)), style = MaterialTheme.typography.bodyMedium)
                            Text(
                                stringResource(overwriteModeDescription(option)),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    },
                )
            }
        }
    }
}

private fun overwriteModeIcon(mode: OverwriteMode): Int = when (mode) {
    OverwriteMode.COALESCE -> R.drawable.ic_shield
    OverwriteMode.COALESCE_NEW -> R.drawable.ic_new_label
    OverwriteMode.OVERWRITE -> R.drawable.ic_update
    OverwriteMode.SKIP -> R.drawable.ic_block
    OverwriteMode.APPEND -> R.drawable.ic_add
    OverwriteMode.PREPEND -> R.drawable.ic_arrow_downward
}

private fun overwriteModeShortLabel(mode: OverwriteMode): Int = when (mode) {
    OverwriteMode.COALESCE -> R.string.anki_mode_coalesce
    OverwriteMode.COALESCE_NEW -> R.string.anki_mode_coalesce_new
    OverwriteMode.OVERWRITE -> R.string.anki_mode_overwrite
    OverwriteMode.SKIP -> R.string.anki_mode_skip
    OverwriteMode.APPEND -> R.string.anki_mode_append
    OverwriteMode.PREPEND -> R.string.anki_mode_prepend
}

private fun overwriteModeDescription(mode: OverwriteMode): Int = when (mode) {
    OverwriteMode.COALESCE -> R.string.anki_overwrite_coalesce
    OverwriteMode.COALESCE_NEW -> R.string.anki_overwrite_coalesce_new
    OverwriteMode.OVERWRITE -> R.string.anki_overwrite_overwrite
    OverwriteMode.SKIP -> R.string.anki_overwrite_skip
    OverwriteMode.APPEND -> R.string.anki_overwrite_append
    OverwriteMode.PREPEND -> R.string.anki_overwrite_prepend
}

@Composable
internal fun <T> Picker(
    label: String,
    value: String?,
    options: List<T>,
    name: @Composable (T) -> String,
    description: (@Composable (T) -> String)? = null,
    onSelect: (T) -> Unit,
    onClear: (() -> Unit)? = null,
    placeholder: String? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(modifier = Modifier.weight(1f)) {
                OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            value ?: placeholder ?: stringResource(R.string.anki_choose),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Icon(
                            painter = painterResource(R.drawable.ic_expand_more),
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    options.forEach { option ->
                        DropdownMenuItem(
                            text = {
                                if (description != null) {
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(name(option), style = MaterialTheme.typography.bodyMedium)
                                        Text(
                                            description(option),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                } else {
                                    Text(name(option))
                                }
                            },
                            onClick = {
                                expanded = false
                                onSelect(option)
                            },
                        )
                    }
                }
            }
            if (value != null && onClear != null) {
                TooltipIconButton(
                    icon = R.drawable.ic_close,
                    tooltip = stringResource(R.string.action_reset),
                    onClick = onClear,
                )
            }
        }
    }
}

/**
 * A field's template with a + menu of [markers]; [hints] puts a second line under some of them.
 */
@Composable
internal fun TemplateField(
    field: String,
    template: String,
    markers: List<String>,
    hints: Map<String, Int> = emptyMap(),
    dictionaryMarkers: List<String> = emptyList(),
    overwriteMode: OverwriteMode? = null,
    onOverwriteModeSelect: ((OverwriteMode) -> Unit)? = null,
    showLabel: Boolean = true,
    addMarker: (template: String, marker: String) -> String = { text, marker -> "$text{$marker}" },
    onChange: (String) -> Unit,
) {
    var text by remember(field) { mutableStateOf(template) }
    var menu by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(template, focused) {
        if (!focused && template != text) text = template
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (showLabel || (overwriteMode != null && onOverwriteModeSelect != null)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showLabel) {
                    Text(
                        text = field,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                if (overwriteMode != null && onOverwriteModeSelect != null) {
                    OverwriteModeBadge(mode = overwriteMode, onSelect = onOverwriteModeSelect)
                }
            }
        }
        OutlinedTextField(
            value = text,
            onValueChange = {
                text = it
                onChange(it)
            },
            placeholder = { Text(field) },
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { focused = it.isFocused },
            trailingIcon = {
                Box {
                    TooltipIconButton(R.drawable.ic_add, stringResource(R.string.anki_insert_marker), onClick = { menu = true })
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        (markers + dictionaryMarkers).forEachIndexed { index, marker ->
                            if (index == markers.size && markers.isNotEmpty()) HorizontalDivider()
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text("{$marker}", fontFamily = FontFamily.Monospace)
                                        hints[marker]?.let { hint ->
                                            Text(
                                                stringResource(hint),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                },
                                onClick = {
                                    menu = false
                                    text = addMarker(text, marker)
                                    onChange(text)
                                },
                            )
                        }
                    }
                }
            },
        )
    }
}

@Composable
internal fun EditableText(
    key: String,
    initial: String,
    label: String,
    placeholder: String? = null,
    onChange: (String) -> Unit,
) {
    var text by remember(key) { mutableStateOf(initial) }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(initial, focused) {
        if (!focused && initial != text) text = initial
    }
    OutlinedTextField(
        value = text,
        onValueChange = {
            text = it
            onChange(it)
        },
        label = { Text(label) },
        placeholder = placeholder?.let { p -> { Text(p) } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = doneClearsFocus(),
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused },
    )
}

/**
 * Non-editable card media field displaying a locked monospace marker tag paired with an enable/disable switch.
 */
@Composable
internal fun FixedMediaField(
    label: String,
    marker: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    hint: String? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SwitchRow(
            label = label,
            checked = checked,
            onChange = onCheckedChange,
            hint = hint,
        )
        DisabledTemplatePreview(
            value = "{$marker}",
            alpha = if (checked) 1f else 0.5f,
        )
    }
}

/** Grey read-only monospace field box for locked media tags or currently disabled optional template fields. */
@Composable
internal fun DisabledTemplatePreview(
    value: String,
    alpha: Float = 0.5f,
) {
    OutlinedTextField(
        value = value,
        onValueChange = {},
        enabled = false,
        readOnly = true,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
        modifier = Modifier
            .fillMaxWidth()
            .alpha(alpha),
    )
}
