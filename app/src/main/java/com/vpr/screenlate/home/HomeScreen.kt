package com.vpr.screenlate.home

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vpr.screenlate.R
import com.vpr.screenlate.audio.LocalNetworkAllowButton
import com.vpr.screenlate.audio.audioErrorText
import com.vpr.screenlate.audio.localNetworkMissing
import com.vpr.screenlate.core.anki.label
import com.vpr.screenlate.core.anki.message
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.displayName
import com.vpr.screenlate.dictionaries.rememberImportNotificationsAsk
import com.vpr.screenlate.dictionaries.rememberNotificationsPermission
import com.vpr.screenlate.dictionary.api.catalog.CatalogCategory
import com.vpr.screenlate.dictionary.api.registry.displayTitle
import com.vpr.screenlate.languages.LanguageFlag
import com.vpr.screenlate.languages.label
import com.vpr.screenlate.overlay.BubbleKeepAliveService
import com.vpr.screenlate.overlay.OverlayServiceStatus
import com.vpr.screenlate.overlay.install.InstallationStatus
import com.vpr.screenlate.overlay.media.NotificationAccess
import com.vpr.screenlate.overlay.R as OverlayR
import com.vpr.screenlate.ui.components.Hint
import com.vpr.screenlate.ui.components.LabelWithInfo
import com.vpr.screenlate.settings.EInkHint
import com.vpr.screenlate.ui.components.SectionCard
import com.vpr.screenlate.ui.components.TooltipIconButton
import com.vpr.screenlate.ui.components.listSeparator
import com.vpr.screenlate.ui.theme.AccentDefaults
import com.vpr.screenlate.update.UpdateAnnouncementCard
import com.vpr.screenlate.update.UpdateViewModel

/** The languages, the accessibility service, and whatever broke; search and settings have their own tabs. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onOpenDictionaries: () -> Unit,
    onOpenAnki: (Language?, String?) -> Unit,
    onOpenAudio: (Language?) -> Unit,
    onOpenAppText: () -> Unit,
    onOpenLanguages: () -> Unit,
    onOpenOcrModels: (Language) -> Unit = {},
    onOpenTips: () -> Unit = {},
    onOpenAi: () -> Unit = {},
    onOpenTranslation: () -> Unit = {},
    viewModel: HomeViewModel = hiltViewModel(),
    updates: UpdateViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val dictionaries by viewModel.dictionaries.collectAsStateWithLifecycle()
    val problems by viewModel.problems.collectAsStateWithLifecycle()
    var serviceEnabled by remember { mutableStateOf(OverlayServiceStatus.isEnabled(context)) }
    val serviceRunning by OverlayServiceStatus.running.collectAsStateWithLifecycle()
    val bubbleVisible by viewModel.bubbleVisible.collectAsStateWithLifecycle()
    val videoAutoPauseEnabled by viewModel.videoAutoPauseEnabled.collectAsStateWithLifecycle()
    val keepAliveEnabled by viewModel.keepAliveEnabled.collectAsStateWithLifecycle()
    val resetGaveUpUntold by viewModel.resetGaveUpUntold.collectAsStateWithLifecycle()
    val offlineMode by viewModel.offlineMode.collectAsStateWithLifecycle()
    var notificationAccessGranted by remember(context) { mutableStateOf(NotificationAccess.isGranted(context)) }
    val notificationsPermission = rememberNotificationsPermission(
        onGranted = { if (keepAliveEnabled) BubbleKeepAliveService.repost(context) },
    )
    val openAccessibilitySettings = rememberOpenAccessibilitySettings()
    LaunchedEffect(Unit) { updates.checkIfDue() }
    LaunchedEffect(context) {
        NotificationAccess.changes.collect {
            notificationAccessGranted = NotificationAccess.isGranted(context)
        }
    }
    LifecycleResumeEffect(Unit) {
        serviceEnabled = OverlayServiceStatus.isEnabled(context)
        notificationAccessGranted = NotificationAccess.isGranted(context)
        viewModel.refresh()
        onPauseOrDispose { }
    }
    val needsVideoPermission = videoAutoPauseEnabled && !notificationAccessGranted
    val needsKeepAlivePermission = keepAliveEnabled && !notificationsPermission.allowed
    val displayedProblems = remember(problems, needsVideoPermission, needsKeepAlivePermission) {
        buildList {
            addAll(problems)
            if (needsVideoPermission) add(HomeProblem.VideoAutoPausePermission)
            if (needsKeepAlivePermission) add(HomeProblem.KeepAliveNotifications)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_title)) },
                actions = {
                    TooltipIconButton(R.drawable.ic_help, stringResource(R.string.tips_title), onOpenTips)
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            UpdateAnnouncementCard(updates)
            EInkHint(onOpenAppText)
            if (resetGaveUpUntold) {
                ResetGaveUpDialog(
                    onOpen = {
                        viewModel.markResetGaveUpTold()
                        onOpenDictionaries()
                    },
                    onClose = viewModel::markResetGaveUpTold,
                )
            }
            if (displayedProblems.isNotEmpty()) {
                ProblemsCard(
                    problems = displayedProblems,
                    viewModel = viewModel,
                    offlineMode = offlineMode,
                    onOpenDictionaries = onOpenDictionaries,
                    onOpenAnki = onOpenAnki,
                    onOpenAudio = onOpenAudio,
                    onOpenAi = onOpenAi,
                    onOpenTranslation = onOpenTranslation,
                    onRequestNotifications = notificationsPermission.request,
                )
            }

            LanguagesCard(
                viewModel = viewModel,
                onOpenInstallation = onOpenDictionaries,
                onOpenLanguages = onOpenLanguages,
                onOpenOcrModels = onOpenOcrModels,
            )

            SectionCard(title = stringResource(R.string.onboarding_service_title)) {
                Text(
                    text = stringResource(
                        if (serviceEnabled) R.string.onboarding_service_enabled else R.string.onboarding_service_disabled,
                    ),
                    color = if (serviceEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
                if (!serviceEnabled) Text(stringResource(R.string.onboarding_service_explanation))
                if (dictionaries.importing) Hint(stringResource(R.string.home_dictionaries_installing))
                if (serviceEnabled) {
                    HorizontalDivider()
                    BubbleControls(serviceRunning, bubbleVisible, viewModel::setBubbleVisible, openAccessibilitySettings)
                    OutlinedButton(
                        onClick = openAccessibilitySettings,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.onboarding_open_accessibility_settings), textAlign = TextAlign.Center) }
                } else {
                    Button(
                        onClick = openAccessibilitySettings,
                        modifier = Modifier.fillMaxWidth(),
                        colors = AccentDefaults.buttonColors(),
                    ) { Text(stringResource(R.string.onboarding_open_accessibility_settings), textAlign = TextAlign.Center) }
                }
                HorizontalDivider()
                LabelWithInfo(
                    stringResource(R.string.onboarding_device_title),
                    stringResource(R.string.onboarding_device_restricted_settings),
                )
            }
        }
    }
}

/**
 * The quick languages as flags, the active one ringed and named, and its installation status; the Languages screen
 * has the rest.
 */
@Composable
private fun LanguagesCard(
    viewModel: HomeViewModel,
    onOpenInstallation: () -> Unit,
    onOpenLanguages: () -> Unit,
    onOpenOcrModels: (Language) -> Unit,
) {
    val context = LocalContext.current
    val languages by viewModel.languages.collectAsStateWithLifecycle()
    val installation by viewModel.installation.collectAsStateWithLifecycle()
    val catalogEntries by viewModel.catalogEntries.collectAsStateWithLifecycle()
    SectionCard(title = stringResource(R.string.home_languages_title)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val quick = languages.quick
            quick.forEach { language ->
                LanguageFlag(
                    language,
                    languages.flagCountry(language),
                    selected = quick.size > 1 && language == languages.active,
                    onClick = { viewModel.setActive(language) }.takeIf { quick.size > 1 },
                )
            }
            Text(
                languages.active.displayName(),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 4.dp),
            )
        }
        installation?.takeIf { it.language == languages.active }?.let { status ->
            Text(
                status.message(context, scanning = true),
                color = if (!status.scanReady && status.tasks.isEmpty()) MaterialTheme.colorScheme.error else Color.Unspecified,
            )
            Hint(
                stringResource(
                    when {
                        status.deviceReady -> OverlayR.string.installation_device_ready
                        status.offlineMode -> OverlayR.string.installation_device_missing_offline
                        else -> OverlayR.string.installation_device_missing
                    },
                ),
            )
            if (status.tasks.isNotEmpty()) {
                Text(stringResource(OverlayR.string.installation_remaining, status.tasks.size))
                installProgress(status.tasks, catalogEntries)?.let { InstallProgressLine(it) }
            }
            if (status.failures > 0) Text(stringResource(OverlayR.string.installation_errors, status.failures), color = MaterialTheme.colorScheme.error)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onOpenInstallation) { Text(stringResource(installationButtonLabel(status))) }
                if (status.needsDeviceModel) {
                    TextButton(onClick = { onOpenOcrModels(status.language) }) {
                        Text(stringResource(OverlayR.string.overlay_open_ocr_models))
                    }
                }
            }
        }
        if (languages.several && languages.quick.size == 1) Hint(stringResource(R.string.home_languages_star_hint))
        OutlinedButton(onClick = onOpenLanguages, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.home_languages_all), textAlign = TextAlign.Center)
        }
    }
}

/** Label for the button opening dictionary management or active installation status. */
internal fun installationButtonLabel(status: InstallationStatus): Int =
    if (status.tasks.isNotEmpty() || status.failures > 0) OverlayR.string.installation_open
    else R.string.home_dictionaries_open

/** What the home screen tells about the bubble. A service the phone stopped wins over the user's own hiding. */
internal enum class BubbleState { SHOWN, HIDDEN, STOPPED }

internal fun bubbleState(serviceRunning: Boolean, visible: Boolean): BubbleState = when {
    !serviceRunning -> BubbleState.STOPPED
    visible -> BubbleState.SHOWN
    else -> BubbleState.HIDDEN
}

/**
 * The bubble's state and the button that changes it. With the service stopped by the phone the button can only open
 * the accessibility settings: an app may not turn its own accessibility service back on.
 */
@Composable
private fun BubbleControls(
    serviceRunning: Boolean,
    visible: Boolean,
    onVisible: (Boolean) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
) {
    val state = bubbleState(serviceRunning, visible)
    Text(
        text = stringResource(
            when (state) {
                BubbleState.STOPPED -> R.string.home_bubble_stopped
                BubbleState.SHOWN -> R.string.home_bubble_shown
                BubbleState.HIDDEN -> R.string.home_bubble_hidden
            },
        ),
        color = when (state) {
            BubbleState.STOPPED -> MaterialTheme.colorScheme.error
            BubbleState.SHOWN -> MaterialTheme.colorScheme.primary
            BubbleState.HIDDEN -> MaterialTheme.colorScheme.onSurfaceVariant
        },
    )
    if (state == BubbleState.STOPPED) Hint(stringResource(R.string.home_bubble_stopped_hint))
    if (state == BubbleState.SHOWN) {
        OutlinedButton(onClick = { onVisible(false) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.home_bubble_hide), textAlign = TextAlign.Center)
        }
    } else {
        Button(
            onClick = {
                if (state == BubbleState.HIDDEN) onVisible(true) else onOpenAccessibilitySettings()
            },
            modifier = Modifier.fillMaxWidth(),
            colors = AccentDefaults.buttonColors(),
        ) { Text(stringResource(R.string.home_bubble_show), textAlign = TextAlign.Center) }
    }
}

@Composable
private fun ProblemsCard(
    problems: List<HomeProblem>,
    viewModel: HomeViewModel,
    offlineMode: Boolean,
    onOpenDictionaries: () -> Unit,
    onOpenAnki: (Language?, String?) -> Unit,
    onOpenAudio: (Language?) -> Unit,
    onOpenAi: () -> Unit,
    onOpenTranslation: () -> Unit,
    onRequestNotifications: () -> Unit,
) {
    val context = LocalContext.current
    val askNotifications = rememberImportNotificationsAsk()
    val removeError by viewModel.removeError.collectAsStateWithLifecycle()
    SectionCard(title = stringResource(R.string.problems_title)) {
        problems.forEachIndexed { index, problem ->
            if (index > 0) HorizontalDivider()
            Row(verticalAlignment = Alignment.Top) {
                Icon(
                    painterResource(R.drawable.ic_warning),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(end = 12.dp, top = 2.dp),
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    when (problem) {
                        is HomeProblem.FlashcardProfile -> {
                            val header = buildList {
                                if (problem.showLanguage) add(problem.language.displayName())
                                if (problem.showProfileName) add(problem.profileName)
                            }.joinToString(" · ")
                            if (header.isNotEmpty()) {
                                Text(header, style = MaterialTheme.typography.titleSmall)
                            }
                            Text(stringResource(problem.problem.message))
                            TextButton(onClick = { onOpenAnki(problem.language, problem.profileId) }) {
                                Text(stringResource(R.string.problems_open_anki))
                            }
                        }
                        is HomeProblem.NaminoriOffline -> {
                            Text(
                                stringResource(R.string.home_problem_naminori_offline_title),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                stringResource(
                                    R.string.home_problem_naminori_offline_body,
                                    problem.language.displayName(),
                                ),
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (problem.hasAnkiProfile) {
                                    TextButton(onClick = { viewModel.switchToConfiguredAnki(problem.language) }) {
                                        Text(stringResource(R.string.home_problem_naminori_switch_anki))
                                    }
                                    TextButton(onClick = { onOpenAnki(problem.language, null) }) {
                                        Text(stringResource(R.string.problems_open_anki))
                                    }
                                } else {
                                    TextButton(onClick = { onOpenAnki(problem.language, null) }) {
                                        Text(stringResource(R.string.home_problem_naminori_configure_anki))
                                    }
                                }
                            }
                        }
                        is HomeProblem.MissingDictionaries -> {
                            Text(stringResource(R.string.problems_dictionaries_missing))
                            problem.dictionaries.forEach { missing ->
                                Text("• " + missing.dictionary.displayTitle(), style = MaterialTheme.typography.bodyMedium)
                                Row {
                                    if (missing.catalogEntry != null) {
                                        TextButton(
                                            onClick = {
                                                askNotifications()
                                                viewModel.downloadAgain(missing)
                                            },
                                            enabled = !offlineMode,
                                        ) {
                                            Text(stringResource(R.string.problems_download_again))
                                        }
                                    } else {
                                        Hint(stringResource(R.string.problems_import_again), modifier = Modifier.weight(1f))
                                    }
                                    TextButton(onClick = { viewModel.remove(missing) }) {
                                        Text(stringResource(R.string.problems_remove))
                                    }
                                }
                            }
                            removeError?.let { error ->
                                Text(
                                    stringResource(R.string.dictionaries_delete_failed, error),
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                        is HomeProblem.DamagedModels -> {
                            Text(stringResource(R.string.problems_models_damaged))
                            problem.models.forEach { model ->
                                Text("• " + (model.catalogEntry?.displayTitle() ?: model.id), style = MaterialTheme.typography.bodyMedium)
                                Row {
                                    if (model.catalogEntry != null) {
                                        TextButton(
                                            onClick = {
                                                askNotifications()
                                                viewModel.downloadAgain(model)
                                            },
                                            enabled = !offlineMode,
                                        ) {
                                            Text(stringResource(R.string.problems_download_again))
                                        }
                                    }
                                    TextButton(onClick = { viewModel.remove(model) }) {
                                        Text(stringResource(R.string.problems_remove))
                                    }
                                }
                            }
                        }
                        is HomeProblem.NoTermDictionaries -> {
                            problem.languages.forEach { (language, categories) ->
                                if (CatalogCategory.MAIN in categories) {
                                    Text(
                                        if (problem.several) {
                                            stringResource(R.string.problems_no_dictionaries_language, language.displayName())
                                        } else {
                                            stringResource(R.string.problems_no_dictionaries)
                                        },
                                    )
                                }
                                val others = categories - CatalogCategory.MAIN
                                if (others.isNotEmpty()) {
                                    Text(
                                        stringResource(
                                            R.string.problems_missing_categories,
                                            language.displayName(),
                                            others.map { stringResource(it.label) }.joinToString(listSeparator()),
                                        ),
                                    )
                                }
                            }
                            TextButton(onClick = onOpenDictionaries) { Text(stringResource(R.string.home_dictionaries_open)) }
                        }
                        is HomeProblem.AudioSources -> {
                            problem.language?.let { Text(it.displayName(), style = MaterialTheme.typography.titleSmall) }
                            Text(stringResource(R.string.problems_audio_sources))
                            problem.failures.forEach { failure ->
                                val name = stringResource(failure.source.type.label)
                                Text(
                                    stringResource(
                                        R.string.problems_audio_source_line,
                                        failure.source.address?.let { "$name ($it)" } ?: name,
                                        audioErrorText(failure.error, failure.source),
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            if (problem.failures.any { localNetworkMissing(LocalContext.current, it.source.url) }) LocalNetworkAllowButton()
                            Row {
                                TextButton(onClick = { onOpenAudio(problem.language) }) { Text(stringResource(R.string.problems_open_audio)) }
                                TextButton(onClick = viewModel::dismissAudioFailures) {
                                    Text(stringResource(R.string.problems_dismiss))
                                }
                            }
                        }
                        is HomeProblem.OutdatedWebView -> {
                            Text(
                                stringResource(R.string.problems_outdated_webview_title, problem.version),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                stringResource(R.string.problems_outdated_webview_text),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        HomeProblem.VideoAutoPausePermission -> {
                            Text(
                                stringResource(R.string.video_auto_pause_card_title),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                stringResource(R.string.video_pause_notification_missing),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            TextButton(
                                onClick = {
                                    if (!NotificationAccess.openSettings(context)) {
                                        Toast.makeText(
                                            context,
                                            R.string.video_pause_permission_unavailable,
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                },
                            ) {
                                Text(stringResource(R.string.video_pause_notification_grant))
                            }
                        }
                        HomeProblem.KeepAliveNotifications -> {
                            Text(
                                stringResource(R.string.background_keep_alive_title),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                stringResource(R.string.background_keep_alive_notifications_off),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            TextButton(onClick = onRequestNotifications) {
                                Text(stringResource(R.string.background_keep_alive_notifications_allow))
                            }
                        }
                        is HomeProblem.MissingExternalAiApps -> {
                            Text(stringResource(R.string.problems_ai_external_apps_missing))
                            problem.labels.forEach { label ->
                                Text("• $label", style = MaterialTheme.typography.bodyMedium)
                            }
                            TextButton(onClick = onOpenAi) { Text(stringResource(R.string.problems_open_ai)) }
                        }
                        is HomeProblem.MissingExternalTranslator -> {
                            Text(stringResource(R.string.problems_translator_app_missing, problem.label))
                            TextButton(onClick = onOpenTranslation) { Text(stringResource(R.string.problems_open_translation)) }
                        }
                    }
                }
            }
        }
    }
}

/** The imports still to finish, the running one's name and its progress. */
@Composable
private fun InstallProgressLine(progress: InstallProgress) {
    progress.current?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    val percent = progress.percent
    if (percent != null) {
        LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth())
    } else {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    }
}

/** Told once: a dictionary reset was given up; the Dictionaries page keeps a card until it is closed or resolved. */
@Composable
private fun ResetGaveUpDialog(onOpen: () -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.reset_dictionaries_gave_up_title)) },
        text = {
            Text(
                stringResource(R.string.reset_dictionaries_gave_up_text),
                modifier = Modifier.verticalScroll(rememberScrollState()),
            )
        },
        confirmButton = { TextButton(onClick = onOpen) { Text(stringResource(R.string.reset_dictionaries_gave_up_open)) } },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.action_close)) } },
    )
}
