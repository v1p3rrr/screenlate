package com.vpr.screenlate.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.vpr.screenlate.R
import com.vpr.screenlate.core.ai.AiExternalApp
import com.vpr.screenlate.core.ai.AiExternalDeliveryMode
import com.vpr.screenlate.core.ai.AiSettings
import com.vpr.screenlate.core.ai.AiTargetRef
import com.vpr.screenlate.overlay.ai.AiExternalHandoff
import com.vpr.screenlate.overlay.ai.InstalledAppOption
import com.vpr.screenlate.ui.components.Hint
import com.vpr.screenlate.ui.theme.AccentDefaults
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private object AppIconBitmapCache {
    private val cache = LruCache<String, ImageBitmap>(64)

    fun load(context: Context, packageName: String, sizePx: Int = 96): ImageBitmap? {
        if (packageName.isBlank()) return null
        if (!AiExternalHandoff.isAppInstalled(context, packageName)) {
            cache.remove(packageName)
            return null
        }
        cache.get(packageName)?.let { return it }
        val drawable = runCatching { context.packageManager.getApplicationIcon(packageName) }.getOrNull()
            ?: return null
        val bitmap = runCatching {
            val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            drawable.setBounds(0, 0, sizePx, sizePx)
            drawable.draw(canvas)
            bmp.asImageBitmap()
        }.getOrNull() ?: return null
        cache.put(packageName, bitmap)
        return bitmap
    }
}

/** Displays the real launcher icon of [packageName], loaded off the main thread with a vector fallback. */
@Composable
fun InstalledAppIcon(
    packageName: String,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    refreshKey: Int = 0,
) {
    val context = LocalContext.current
    val icon by produceState<ImageBitmap?>(initialValue = null, packageName, refreshKey) {
        value = withContext(Dispatchers.IO) {
            AppIconBitmapCache.load(context, packageName)
        }
    }
    val bmp = icon
    if (bmp != null) {
        Image(
            bitmap = bmp,
            contentDescription = null,
            modifier = modifier
                .size(size)
                .clip(RoundedCornerShape(6.dp)),
        )
    } else {
        Icon(
            painter = painterResource(R.drawable.ic_open_in_new),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier.size(size),
        )
    }
}

/** Compact leading icon matching the concrete destination of [target] (app icon, external arrow, or copy). */
@Composable
fun TargetLeadingIcon(
    target: AiTargetRef,
    settings: AiSettings,
    size: Dp = 18.dp,
) {
    when (val effective = settings.effectiveTarget(target)) {
        is AiTargetRef.ExternalApp -> {
            val pkg = settings.resolveExternalApp(effective)?.packageName.orEmpty()
            InstalledAppIcon(packageName = pkg, size = size)
        }
        AiTargetRef.ShareSheet -> Icon(
            painter = painterResource(R.drawable.ic_open_in_new),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(size),
        )
        AiTargetRef.CopyPrompt -> Icon(
            painter = painterResource(R.drawable.ic_content_copy),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(size),
        )
        AiTargetRef.Default, is AiTargetRef.ApiProfile -> Unit
    }
}

/**
 * Searchable dialog for picking an installed Android app as an external AI prompt destination.
 * Defaults to apps declaring `ACTION_PROCESS_TEXT` or `ACTION_SEND` (`text/plain`), with a toggle
 * to list all installed launcher apps (which use copy-and-open fallback).
 */
@Composable
fun AiExternalAppPickerDialog(
    existingPackages: Set<String>,
    onSelect: (InstalledAppOption) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var showAllApps by rememberSaveable { mutableStateOf(false) }
    var textApps by remember { mutableStateOf<List<InstalledAppOption>?>(null) }
    var allApps by remember { mutableStateOf<List<InstalledAppOption>?>(null) }

    LaunchedEffect(Unit) {
        textApps = withContext(Dispatchers.IO) { AiExternalHandoff.queryTextApps(context) }
    }
    LaunchedEffect(showAllApps) {
        if (showAllApps && allApps == null) {
            allApps = withContext(Dispatchers.IO) { AiExternalHandoff.queryAllLauncherApps(context) }
        }
    }

    val activeList = if (showAllApps) allApps else textApps
    val trimmed = query.trim()
    val filtered = remember(activeList, trimmed) {
        val list = activeList ?: return@remember emptyList()
        if (trimmed.isEmpty()) {
            list
        } else {
            list.filter {
                it.label.contains(trimmed, ignoreCase = true) ||
                    it.packageName.contains(trimmed, ignoreCase = true)
            }
        }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(trimmed, showAllApps) { listState.scrollToItem(0) }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier
            .padding(16.dp)
            .fillMaxHeight(0.85f),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        title = { Text(stringResource(R.string.ai_external_app_picker_title)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxHeight(),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.ai_external_apps_search)) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showAllApps = !showAllApps }
                        .padding(vertical = 2.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.ai_external_apps_show_all),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Hint(stringResource(R.string.ai_external_apps_show_all_hint))
                    }
                    Switch(
                        checked = showAllApps,
                        onCheckedChange = { showAllApps = it },
                        colors = AccentDefaults.switchColors(),
                    )
                }
                HorizontalDivider()
                when {
                    activeList == null -> Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = AccentDefaults.progress)
                    }
                    filtered.isEmpty() -> Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        Hint(stringResource(R.string.ai_external_apps_empty))
                    }
                    else -> LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    ) {
                        items(filtered, key = { it.packageName }, contentType = { "app" }) { option ->
                            val alreadyAdded = option.packageName in existingPackages
                            val capabilities = capabilitySummary(option)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelect(option) }
                                    .padding(vertical = 8.dp, horizontal = 4.dp),
                            ) {
                                InstalledAppIcon(option.packageName, size = 32.dp)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        option.label,
                                        style = MaterialTheme.typography.bodyLarge,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Hint(capabilities)
                                }
                                if (alreadyAdded) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_check),
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        },
    )
}

@Composable
private fun capabilitySummary(option: InstalledAppOption): String {
    val parts = buildList {
        if (option.supportsProcessText) add(stringResource(R.string.ai_external_delivery_process_text))
        if (option.supportsSend) add(stringResource(R.string.ai_external_delivery_send))
    }
    return if (parts.isEmpty()) {
        stringResource(R.string.ai_external_delivery_copy_open)
    } else {
        parts.joinToString(" · ")
    }
}

/** Dialog to change how rendered prompts are delivered to a saved external app. */
@Composable
fun ExternalAppDeliveryDialog(
    app: AiExternalApp,
    onSave: (AiExternalDeliveryMode) -> Unit,
    onDismiss: () -> Unit,
) {
    var selected by remember(app.id, app.delivery) { mutableStateOf(app.delivery) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                InstalledAppIcon(app.packageName, size = 28.dp)
                Text(
                    app.label,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.verticalScroll(rememberScrollState()),
            ) {
                Text(
                    stringResource(R.string.ai_external_delivery_title),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
                AiExternalDeliveryMode.entries.forEach { mode ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selected = mode }
                            .padding(vertical = 4.dp),
                    ) {
                        RadioButton(
                            selected = selected == mode,
                            onClick = { selected = mode },
                            colors = AccentDefaults.radioButtonColors(),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                stringResource(externalDeliveryLabelRes(mode)),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Hint(stringResource(externalDeliveryHintRes(mode)))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(selected) }) {
                Text(stringResource(R.string.ai_action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
