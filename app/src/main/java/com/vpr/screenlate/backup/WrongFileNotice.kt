package com.vpr.screenlate.backup

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign

/** Keeps the current error available for retry until the destination accepts the document. */
internal inline fun <T> redirectImport(document: T, open: (T) -> Boolean, onAccepted: () -> Unit) {
    if (open(document)) onAccepted()
}

@Composable
internal fun WrongFileNotice(
    @StringRes message: Int,
    @StringRes action: Int? = null,
    enabled: Boolean = true,
    onAction: (() -> Unit)? = null,
) {
    Text(stringResource(message), color = MaterialTheme.colorScheme.error)
    if (action != null && onAction != null) {
        OutlinedButton(onClick = onAction, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(action), textAlign = TextAlign.Center)
        }
    }
}
