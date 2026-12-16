package com.vpr.screenlate.yomitan

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vpr.screenlate.R
import com.vpr.screenlate.settings.openUrl
import com.vpr.screenlate.ui.components.TooltipIconButton

@Composable
internal fun YomitanHelpButton() {
    var open by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    TooltipIconButton(R.drawable.ic_help, "Yomitan", { open = true })
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text("Yomitan") },
            text = { Text(stringResource(R.string.yomitan_help_body), Modifier.verticalScroll(rememberScrollState())) },
            dismissButton = { TextButton(onClick = { openUrl(context, "https://yomitan.wiki/") }) { Text("yomitan.wiki") } },
            confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.action_close)) } },
        )
    }
}
