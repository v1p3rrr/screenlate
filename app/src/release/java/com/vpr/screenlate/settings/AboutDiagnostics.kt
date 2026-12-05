package com.vpr.screenlate.settings

import android.content.Context
import androidx.compose.runtime.Composable
import com.vpr.screenlate.core.common.diagnostics.ProcessDiagnosticSnapshot
import com.vpr.screenlate.logs.ExitRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** No-op release stub: About diagnostics card and live polling exist only in the debug source set. */
internal object AboutDiagnosticsSupport {
    fun isAvailable(@Suppress("UNUSED_PARAMETER") context: Context): Boolean = false

    fun searchIndexItems(): List<SettingsIndexItem> = emptyList()

    fun lastExitFlow(@Suppress("UNUSED_PARAMETER") context: Context): Flow<ExitRecord?> = emptyFlow()

    fun snapshotFlow(): Flow<ProcessDiagnosticSnapshot> = emptyFlow()
}

@Composable
internal fun AboutDiagnosticsCard(@Suppress("UNUSED_PARAMETER") viewModel: AboutViewModel) = Unit
