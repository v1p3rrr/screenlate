package com.vpr.screenlate.settings

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vpr.screenlate.BuildConfig
import com.vpr.screenlate.R
import com.vpr.screenlate.core.common.diagnostics.ProcessDiagnosticSnapshot
import com.vpr.screenlate.core.common.diagnostics.ProcessDiagnostics
import com.vpr.screenlate.logs.ExitReasons
import com.vpr.screenlate.logs.ExitRecord
import com.vpr.screenlate.ui.components.Hint
import com.vpr.screenlate.ui.components.SectionCard
import com.vpr.screenlate.ui.components.SwitchRow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

internal object AboutDiagnosticsSupport {
    fun isAvailable(context: Context): Boolean =
        (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0 || BuildConfig.DEBUG

    fun searchIndexItems(): List<SettingsIndexItem> = listOf(
        SettingsIndexItem(
            page = SettingsPage.ABOUT,
            titleRes = R.string.diagnostics_hud_title,
            summaryRes = R.string.diagnostics_hud_summary,
            sectionRes = R.string.about_title,
            iconRes = R.drawable.ic_info,
            keywords = listOf("ram", "pss", "heap", "cpu", "hud"),
        ),
    )

    fun lastExitFlow(context: Context): Flow<ExitRecord?> = flow {
        emit(ExitReasons.lastExit(context))
    }

    fun snapshotFlow(): Flow<ProcessDiagnosticSnapshot> = flow {
        while (true) {
            emit(ProcessDiagnostics.snapshot())
            delay(1000)
        }
    }
}

@Composable
internal fun AboutDiagnosticsCard(viewModel: AboutViewModel) {
    if (!viewModel.isDiagnosticsAvailable) return
    val lastExit by viewModel.lastExitRecord.collectAsStateWithLifecycle()
    val diagnostics by viewModel.diagnosticsSnapshot.collectAsStateWithLifecycle()
    val hudEnabled by viewModel.diagnosticsHudEnabled.collectAsStateWithLifecycle()
    SectionCard(title = stringResource(R.string.about_diagnostics_title)) {
        Hint(stringResource(R.string.about_diagnostics_hint))

        val exitText = lastExit?.let { record ->
            val timeFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()) }
            stringResource(
                R.string.about_diagnostics_last_exit,
                ExitReasons.describe(record) { timeFormat.format(Date(it)) },
            )
        } ?: stringResource(R.string.about_diagnostics_no_exit)
        Text(exitText, style = MaterialTheme.typography.bodyMedium)

        val trimText = diagnostics.lastTrim?.let { trim ->
            val agoSec = ((System.currentTimeMillis() - trim.timestamp) / 1000).coerceAtLeast(0)
            val agoText = if (agoSec < 60) "${agoSec}s" else "${agoSec / 60}m"
            stringResource(
                R.string.about_diagnostics_memory_trim,
                ProcessDiagnostics.trimLevelName(trim.level),
                agoText,
            )
        } ?: stringResource(R.string.about_diagnostics_no_trim)
        Text(trimText, style = MaterialTheme.typography.bodyMedium)

        Text(
            stringResource(
                R.string.about_diagnostics_ram,
                diagnostics.totalPssMb,
                diagnostics.heapUsedMb,
                diagnostics.heapMaxMb,
                diagnostics.nativeAllocatedMb,
            ),
            style = MaterialTheme.typography.bodyMedium,
        )

        Text(
            stringResource(
                R.string.about_diagnostics_cpu,
                diagnostics.cpuTimeMs / 1000,
            ),
            style = MaterialTheme.typography.bodyMedium,
        )

        HorizontalDivider()

        SwitchRow(
            label = stringResource(R.string.diagnostics_hud_title),
            hint = stringResource(R.string.diagnostics_hud_summary),
            checked = hudEnabled,
            onChange = viewModel::setDiagnosticsHud,
        )
    }
}
