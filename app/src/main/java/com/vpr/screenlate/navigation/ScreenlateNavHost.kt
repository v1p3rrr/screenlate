package com.vpr.screenlate.navigation

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.vpr.screenlate.R
import com.vpr.screenlate.ai.AiScenarioEditorScreen
import com.vpr.screenlate.ai.AiSettingsScreen
import com.vpr.screenlate.anki.AnkiSettingsScreen
import com.vpr.screenlate.anki.FlashcardProfileEditorScreen
import com.vpr.screenlate.audio.AudioSettingsScreen
import com.vpr.screenlate.audio.SentenceAudioGuideScreen
import com.vpr.screenlate.background.BackgroundTipViewModel
import com.vpr.screenlate.background.BackgroundWorkScreen
import com.vpr.screenlate.background.rememberBackgroundTipBadge
import com.vpr.screenlate.backup.BackupScreen
import com.vpr.screenlate.bubble.BubbleSettingsScreen
import com.vpr.screenlate.bubble.HiddenAppsScreen
import com.vpr.screenlate.camera.CameraScreen
import com.vpr.screenlate.camera.CameraSettingsScreen
import com.vpr.screenlate.camera.CameraViewModel
import com.vpr.screenlate.camera.PhotoHistoryScreen
import com.vpr.screenlate.camera.PhotoHistoryViewModel
import com.vpr.screenlate.core.common.settings.ThemeMode
import com.vpr.screenlate.debug.ImageViewerScreen
import com.vpr.screenlate.debug.OcrTestScreen
import com.vpr.screenlate.dictionaries.DictionariesScreen
import com.vpr.screenlate.home.HomeScreen
import com.vpr.screenlate.languages.FirstRunIntroScreen
import com.vpr.screenlate.languages.FirstRunScreen
import com.vpr.screenlate.languages.LanguageSetupScreen
import com.vpr.screenlate.languages.LanguagesScreen
import com.vpr.screenlate.lookup.LookupSettingsScreen
import com.vpr.screenlate.recognition.RecognitionSettingsScreen
import com.vpr.screenlate.search.SearchScreen
import com.vpr.screenlate.settings.AboutScreen
import com.vpr.screenlate.settings.AppearanceScreen
import com.vpr.screenlate.settings.LibrariesScreen
import com.vpr.screenlate.settings.NoticesScreen
import com.vpr.screenlate.settings.PopupSettingsScreen
import com.vpr.screenlate.settings.SettingsPage
import com.vpr.screenlate.settings.SettingsScreen
import com.vpr.screenlate.settings.TipsScreen
import com.vpr.screenlate.translate.TranslationSettingsScreen
import kotlinx.serialization.Serializable

@Serializable
private object HomeRoute

@Serializable
private object SettingsRoute

@Serializable
private object OcrTestRoute

/** @property language the code of the language the page opens on, as `DictionariesViewModel` reads it. */
@Serializable
private data class DictionariesRoute(val language: String? = null)

/**
 * @property language the code of the language the page opens on, as `AnkiSettingsViewModel` reads it; null for the
 *   active one.
 * @property profileId optional profile ID to jump straight into its editor when 2+ profiles exist.
 */
@Serializable
private data class AnkiRoute(val language: String? = null, val profileId: String? = null)

@Serializable
private data class FlashcardProfileEditorRoute(
    val language: String,
    val profileId: String? = null,
    val kind: String? = null,
)

/** @property language the code of the language the page opens on, as `AudioSettingsViewModel` reads it. */
@Serializable
private data class AudioRoute(val language: String? = null)

@Serializable
private object SentenceAudioGuideRoute

@Serializable
private object BubbleRoute

@Serializable
private object HiddenAppsRoute

/**
 * @property showAppText scrolls to the app text switches.
 * @property ocrModels opens the on-device models of the language with this code.
 */
@Serializable
private data class RecognitionRoute(val showAppText: Boolean = false, val ocrModels: String? = null)

/**
 * Opens a page on the language with [language] (its code), or on the active one when null; [number] tells repeated
 * requests apart.
 */
data class LanguagePageRequest(val language: String?, val number: Int)

@Serializable
private object LookupRoute

@Serializable
private object PopupRoute

@Serializable
private data class TranslationRoute(val scrollToLanguage: Boolean = false)

@Serializable
private object AiRoute

@Serializable
private data class AiScenarioEditorRoute(val scenarioId: String? = null, val duplicateFromId: String? = null)

@Serializable
private object BackgroundRoute

@Serializable
private object AppearanceRoute

/** @property yomitan opens the page at the Yomitan import. */
@Serializable
private data class BackupRoute(val yomitan: Boolean = false, val collection: Boolean = false)

@Serializable
private object AboutRoute

@Serializable
private object TipsRoute

@Serializable
private object LibrariesRoute

@Serializable
private object NoticesRoute

@Serializable
private data class SearchRoute(val query: String = "")

@Serializable
private object CameraRoute

@Serializable
private object CameraHistoryRoute

private const val HISTORY_PHOTO_RESULT = "historyPhotoResult"

@Serializable
private object CameraSettingsRoute

@Serializable
private object FirstRunIntroRoute

@Serializable
private object FirstRunRoute

@Serializable
private object LanguagesRoute

/** Argument names as `LanguageSetupViewModel` reads them. */
@Serializable
private data class LanguageSetupRoute(val code: String, val firstRun: Boolean = false)

@Serializable
private data class ImageViewerRoute(val path: String, val caption: String = "")

/** The pages of the navigation bar, left to right, with the route each one starts on. */
private enum class Tab(@param:StringRes val label: Int, @param:DrawableRes val icon: Int, val root: Any) {
    HOME(R.string.nav_home, R.drawable.ic_home, HomeRoute),
    SEARCH(R.string.nav_search, R.drawable.ic_search, SearchRoute()),
    CAMERA(R.string.camera_title, R.drawable.ic_photo_camera, CameraRoute),
    SETTINGS(R.string.settings_title, R.drawable.ic_settings, SettingsRoute),
}

/**
 * The app's pages under a navigation bar. Each tab keeps its own pages: switching tabs saves the open tab's back stack
 * and restores the other's, and a page opened from a tab stays in it. Back on the first page of a tab goes to Home.
 *
 * @param debugImagePath when set, starts on the debug image viewer instead of the home screen.
 * @param debugImageCaption text shown above the debug image, to test app text next to text in an image.
 * @param ankiSettingsRequest opens the Anki settings of the request's language (from the overlay's grey ➕).
 * @param dictionariesRequest opens the Dictionaries screen of the request's language (from search or a popup without a
 *   dictionary). Either request replaces the same page already on top.
 * @param ocrModelsRequest opens a language's on-device models (from the overlay's message that the device cannot read).
 * @param cameraRequests each increment opens the Camera page (an image shared to the app), except during the first run.
 * @param firstRun starts on the question which language the user learns.
 */
@Composable
fun ScreenlateNavHost(
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    firstRun: Boolean = false,
    debugImagePath: String? = null,
    debugImageCaption: String = "",
    ankiSettingsRequest: LanguagePageRequest? = null,
    dictionariesRequest: LanguagePageRequest? = null,
    ocrModelsRequest: LanguagePageRequest? = null,
    cameraRequests: Int = 0,
    tip: BackgroundTipViewModel = hiltViewModel(),
) {
    val navController = rememberNavController()
    val start: Any = debugImagePath?.let { ImageViewerRoute(it, debugImageCaption) } ?: if (firstRun) FirstRunIntroRoute else HomeRoute
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    // Until the first run ends at the home screen it stays under every page it opens, and no bar can leave it.
    var inFirstRun by rememberSaveable { mutableStateOf(start == FirstRunIntroRoute) }
    val entry by navController.currentBackStackEntryAsState()
    val settingsBadge = rememberBackgroundTipBadge(tip)
    val back: () -> Unit = { navController.fromResumed { popBackStack() } }
    val go: (Any) -> Unit = { route -> navController.fromResumed { navigate(route) } }
    val select: (Tab) -> Unit = { next ->
        if (next == tab) {
            navController.popBackStack(next.root::class, inclusive = false)
        } else {
            // Leaving the settings list with the badge shown counts as having seen the tip.
            if (settingsBadge && entry?.destination?.hasRoute<SettingsRoute>() == true) tip.markSeen()
            navController.navigate(next.root) {
                popUpTo(navController.graph.id) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
            tab = next
        }
    }
    // After the first run nothing before the home screen stays on the back stack.
    val home: () -> Unit = {
        navController.navigate(HomeRoute) { popUpTo(navController.graph.id) { inclusive = true } }
        tab = Tab.HOME
        inFirstRun = false
    }
    // Requests from the overlay open their page in the Settings tab; during the first run, over it. The same page
    // already on top is replaced: its view model keeps the language it was opened on.
    val inSettings: (Any) -> Unit = { route ->
        if (!inFirstRun && tab != Tab.SETTINGS) select(Tab.SETTINGS)
        if (navController.currentDestination?.hasRoute(route::class) == true) navController.popBackStack()
        navController.navigate(route)
    }
    LaunchedEffect(ankiSettingsRequest) {
        ankiSettingsRequest?.let { inSettings(AnkiRoute(it.language)) }
    }
    LaunchedEffect(dictionariesRequest) {
        dictionariesRequest?.let { inSettings(DictionariesRoute(it.language)) }
    }
    LaunchedEffect(ocrModelsRequest) {
        ocrModelsRequest?.language?.let { inSettings(RecognitionRoute(ocrModels = it)) }
    }
    val onTabRoot = entry?.destination?.hasRoute(tab.root::class) == true
    BackHandler(enabled = tab != Tab.HOME && onTabRoot) { select(Tab.HOME) }
    val barShown = !inFirstRun && (entry?.let(::showsBar) ?: (start == HomeRoute))
    // The Camera page imports the image when it opens; during the first run it waits until the user goes there.
    LaunchedEffect(cameraRequests) {
        if (cameraRequests > 0 && barShown) {
            if (tab != Tab.CAMERA) select(Tab.CAMERA)
            // A tab switch can restore history or settings above the Camera page that imports the image.
            navController.popBackStack(CameraRoute::class, inclusive = false)
        }
    }
    // One Scaffold for every page: the NavHost is not recreated when the bar shows or hides.
    Scaffold(
        bottomBar = { if (barShown) TabBar(tab, settingsBadge, select) },
        contentWindowInsets = WindowInsets(0),
    ) { padding ->
        // Screens switch at once. A cross-fade let the window's background shine through both half-transparent
        // screens (a white flash in the dark theme), showed the old screen over the new one, and held taps until it
        // ended, as the screen is not resumed before (see fromResumed).
        NavHost(
            navController = navController,
            startDestination = start,
            modifier = Modifier.padding(padding).consumeWindowInsets(padding),
            enterTransition = { EnterTransition.None },
            exitTransition = { ExitTransition.None },
            popEnterTransition = { EnterTransition.None },
            popExitTransition = { ExitTransition.None },
        ) {
            composable<HomeRoute> {
                HomeScreen(
                    onOpenDictionaries = { go(DictionariesRoute()) },
                    onOpenAnki = { language, profileId -> go(AnkiRoute(language?.code, profileId)) },
                    onOpenAudio = { language -> go(AudioRoute(language?.code)) },
                    onOpenAppText = { go(RecognitionRoute(showAppText = true)) },
                    onOpenLanguages = { go(LanguagesRoute) },
                    onOpenOcrModels = { language -> go(RecognitionRoute(ocrModels = language.code)) },
                    onOpenTips = { go(TipsRoute) },
                    onOpenAi = { go(AiRoute) },
                    onOpenTranslation = { go(TranslationRoute()) },
                )
            }
            composable<LanguagesRoute> {
                LanguagesScreen(
                    onBack = back,
                    onOpenLanguageSetup = { go(LanguageSetupRoute(it.code)) },
                    onOpenDictionaries = { go(DictionariesRoute(it.code)) },
                )
            }
            composable<FirstRunIntroRoute> {
                FirstRunIntroScreen(onContinue = { go(FirstRunRoute) })
            }
            composable<FirstRunRoute> {
                FirstRunScreen(onSetup = { go(LanguageSetupRoute(it.code, firstRun = true)) }, onDone = home)
            }
            composable<LanguageSetupRoute> { entry ->
                val firstRunSetup = entry.toRoute<LanguageSetupRoute>().firstRun
                LanguageSetupScreen(onBack = back, onDone = if (firstRunSetup) home else back)
            }
            composable<SettingsRoute> {
                SettingsScreen(
                    onOpen = { page ->
                        go(
                            when (page) {
                                SettingsPage.BUBBLE -> BubbleRoute
                                SettingsPage.RECOGNITION -> RecognitionRoute()
                                SettingsPage.BACKGROUND -> BackgroundRoute
                                SettingsPage.LOOKUP -> LookupRoute
                                SettingsPage.POPUP -> PopupRoute
                                SettingsPage.TRANSLATION -> TranslationRoute()
                                SettingsPage.AI -> AiRoute
                                SettingsPage.CAMERA -> CameraSettingsRoute
                                SettingsPage.DICTIONARIES -> DictionariesRoute()
                                SettingsPage.ANKI -> AnkiRoute()
                                SettingsPage.AUDIO -> AudioRoute()
                                SettingsPage.APPEARANCE -> AppearanceRoute
                                SettingsPage.BACKUP -> BackupRoute()
                                SettingsPage.ABOUT -> AboutRoute
                            },
                        )
                    },
                    onOpenTips = { go(TipsRoute) },
                )
            }
            composable<BubbleRoute> { BubbleSettingsScreen(onBack = back, onOpenHiddenApps = { go(HiddenAppsRoute) }) }
            composable<HiddenAppsRoute> { HiddenAppsScreen(onBack = back) }
            composable<RecognitionRoute> { entry ->
                val route = entry.toRoute<RecognitionRoute>()
                RecognitionSettingsScreen(
                    onBack = back,
                    onOpenOcrTest = { go(OcrTestRoute) },
                    showAppText = route.showAppText,
                    ocrModels = route.ocrModels,
                )
            }
            composable<LookupRoute> { LookupSettingsScreen(onBack = back) }
            composable<PopupRoute> { PopupSettingsScreen(onBack = back) }
            composable<TranslationRoute> { entry ->
                val route = entry.toRoute<TranslationRoute>()
                TranslationSettingsScreen(
                    onBack = back,
                    scrollToLanguage = route.scrollToLanguage,
                    onOpenAiSettings = { go(AiRoute) },
                )
            }
            composable<AiRoute> {
                AiSettingsScreen(
                    onBack = back,
                    onEditScenario = { scenarioId -> go(AiScenarioEditorRoute(scenarioId = scenarioId)) },
                    onNewScenario = { go(AiScenarioEditorRoute()) },
                )
            }
            composable<AiScenarioEditorRoute> { entry ->
                val route = entry.toRoute<AiScenarioEditorRoute>()
                AiScenarioEditorScreen(
                    scenarioId = route.scenarioId,
                    duplicateFromId = route.duplicateFromId,
                    onBack = back,
                    onDuplicate = { sourceId -> go(AiScenarioEditorRoute(duplicateFromId = sourceId)) },
                    onOpenTranslationLanguage = { go(TranslationRoute(scrollToLanguage = true)) },
                )
            }
            composable<BackgroundRoute> { BackgroundWorkScreen(onBack = back) }
            composable<AppearanceRoute> { AppearanceScreen(themeMode, onThemeModeChange, onBack = back) }
            composable<BackupRoute> { entry ->
                val route = entry.toRoute<BackupRoute>()
                BackupScreen(
                    onBack = back,
                    onOpenDictionaries = { go(DictionariesRoute()) },
                    showYomitan = route.yomitan,
                    showCollection = route.collection,
                )
            }
            composable<AboutRoute> {
                AboutScreen(
                    onBack = back,
                    onOpenLibraries = { go(LibrariesRoute) },
                    onOpenNotices = { go(NoticesRoute) },
                )
            }
            composable<TipsRoute> {
                TipsScreen(
                    onBack = back,
                    onOpenBubble = { go(BubbleRoute) },
                    onOpenPopup = { go(PopupRoute) },
                    onOpenTranslation = { go(TranslationRoute()) },
                    onOpenRecognition = { go(RecognitionRoute()) },
                    onOpenAi = { go(AiRoute) },
                    onOpenBackground = { go(BackgroundRoute) },
                    onOpenAnki = { go(AnkiRoute()) },
                    onOpenAudio = { go(AudioRoute()) },
                    onOpenSentenceAudioGuide = { go(SentenceAudioGuideRoute) },
                    onOpenBackup = { yomitan -> go(BackupRoute(yomitan = yomitan)) },
                )
            }
            composable<LibrariesRoute> { LibrariesScreen(onBack = back) }
            composable<NoticesRoute> { NoticesScreen(onBack = back) }
            composable<SearchRoute> { entry ->
                SearchScreen(
                    onBack = null,
                    onOpenAnkiSettings = { language -> go(AnkiRoute(language.code)) },
                    onOpenDictionaries = { language -> go(DictionariesRoute(language.code)) },
                    initialQuery = entry.toRoute<SearchRoute>().query,
                )
            }
            composable<CameraRoute> { cameraEntry ->
                val camera: CameraViewModel = hiltViewModel()
                LaunchedEffect(cameraEntry, camera) {
                    cameraEntry.savedStateHandle.getStateFlow(HISTORY_PHOTO_RESULT, false).collect { opened ->
                        if (opened) {
                            camera.showHistoryPhoto()
                            cameraEntry.savedStateHandle[HISTORY_PHOTO_RESULT] = false
                        }
                    }
                }
                CameraScreen(onOpenDictionaries = { language -> inSettings(DictionariesRoute(language.code)) },
                    onOpenModels = { language -> inSettings(RecognitionRoute(ocrModels = language.code)) },
                    onOpenLanguages = { inSettings(LanguagesRoute) },
                    onOpenHistory = { go(CameraHistoryRoute) },
                    onOpenSettings = { go(CameraSettingsRoute) },
                    viewModel = camera,
                )
            }
            composable<CameraHistoryRoute> { historyEntry ->
                val history: PhotoHistoryViewModel = hiltViewModel()
                val openedPhoto by history.openedPhoto.collectAsStateWithLifecycle()
                val current = entry === historyEntry
                LaunchedEffect(openedPhoto, current) {
                    // Keep the result while another tab is on top or the activity is paused.
                    if (openedPhoto && navController.currentBackStackEntry === historyEntry) {
                        navController.previousBackStackEntry?.takeIf { it.destination.hasRoute<CameraRoute>() }
                            ?.savedStateHandle?.set(HISTORY_PHOTO_RESULT, true)
                        navController.popBackStack()
                    }
                }
                PhotoHistoryScreen(
                    onBack = { if (navController.currentBackStackEntry === historyEntry) navController.popBackStack() },
                    viewModel = history,
                )
            }
            composable<CameraSettingsRoute> {
                CameraSettingsScreen(onBack = back, onOpenEngines = { go(RecognitionRoute()) })
            }
            composable<AnkiRoute> { entry ->
                val route = entry.toRoute<AnkiRoute>()
                AnkiSettingsScreen(
                    onBack = back,
                    initialProfileId = route.profileId,
                    onOpenAiSettings = { go(AiRoute) },
                    onEditProfile = { language, profileId ->
                        go(FlashcardProfileEditorRoute(language = language.code, profileId = profileId))
                    },
                    onAddProfile = { language, kind ->
                        go(FlashcardProfileEditorRoute(language = language.code, kind = kind.name))
                    },
                )
            }
            composable<FlashcardProfileEditorRoute> { entry ->
                val route = entry.toRoute<FlashcardProfileEditorRoute>()
                FlashcardProfileEditorScreen(
                    languageCode = route.language,
                    profileId = route.profileId,
                    kindName = route.kind,
                    onBack = back,
                )
            }
            composable<AudioRoute> {
                AudioSettingsScreen(
                    onBack = back,
                    onOpenAnkiSettings = { language -> go(AnkiRoute(language.code)) },
                    onOpenGuide = { go(SentenceAudioGuideRoute) },
                )
            }
            composable<SentenceAudioGuideRoute> { SentenceAudioGuideScreen(onClose = back) }
            composable<DictionariesRoute> {
                DictionariesScreen(
                    onBack = back,
                    onOpenYomitanImport = { go(BackupRoute(collection = true)) },
                    onOpenLanguages = { go(LanguagesRoute) },
                )
            }
            composable<OcrTestRoute> { OcrTestScreen(onBack = back) }
            composable<ImageViewerRoute> { entry ->
                entry.toRoute<ImageViewerRoute>().let { ImageViewerScreen(it.path, it.caption) }
            }
        }
    }
}

/** The debug image viewer fills the window; every other page after the first run has the navigation bar. */
private fun showsBar(entry: NavBackStackEntry): Boolean = !entry.destination.hasRoute<ImageViewerRoute>()

@Composable
private fun TabBar(selected: Tab, settingsBadge: Boolean, onSelect: (Tab) -> Unit) {
    NavigationBar {
        Tab.entries.forEach { tab ->
            val badge = tab == Tab.SETTINGS && settingsBadge
            NavigationBarItem(
                selected = tab == selected,
                onClick = { onSelect(tab) },
                icon = {
                    BadgedBox(badge = { if (badge) Badge() }) {
                        Icon(
                            painterResource(tab.icon),
                            contentDescription = if (badge) stringResource(R.string.settings_badge) else null,
                        )
                    }
                },
                label = {
                    Text(
                        stringResource(tab.label),
                        maxLines = 1,
                        autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = LocalTextStyle.current.fontSize),
                    )
                },
            )
        }
    }
}

/**
 * Runs [action] only while the current screen is resumed. During a transition it is not, so a second tap on back or
 * on a button does nothing: two backs would leave the start screen too, and the app would show an empty window.
 */
private fun NavController.fromResumed(action: NavController.() -> Unit) {
    if (currentBackStackEntry?.lifecycle?.currentState == Lifecycle.State.RESUMED) action()
}
