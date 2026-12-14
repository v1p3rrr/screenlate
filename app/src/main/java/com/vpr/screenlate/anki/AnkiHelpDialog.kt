package com.vpr.screenlate.anki

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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

private const val ANKI_DOWNLOADS_URL = "https://apps.ankiweb.net/#downloads"

@Composable
internal fun AnkiHelpButton(modifier: Modifier = Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    TooltipIconButton(R.drawable.ic_help, stringResource(R.string.anki_help_tooltip), { open = true }, modifier = modifier)
    if (open) AnkiHelpDialog(onDismiss = { open = false })
}

@Composable
internal fun AnkiHelpDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.anki_help_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.anki_help_body))
            }
        },
        dismissButton = {
            TextButton(onClick = { openUrl(context, ANKI_DOWNLOADS_URL) }) { Text(stringResource(R.string.anki_help_downloads)) }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        },
    )
}
