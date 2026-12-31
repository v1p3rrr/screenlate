package com.vpr.screenlate.search

import android.content.Intent
import android.view.View
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vpr.screenlate.R
import com.vpr.screenlate.core.anki.note.Sentence
import com.vpr.screenlate.core.anki.settings.FlashcardProfileKind
import com.vpr.screenlate.core.anki.settings.LanguageFlashcardSettings
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.displayName
import com.vpr.screenlate.core.common.language.support
import com.vpr.screenlate.core.common.settings.isDark
import com.vpr.screenlate.core.common.settings.LanguageProfilesState
import com.vpr.screenlate.dictionary.api.model.DictionaryStyle
import com.vpr.screenlate.dictionary.api.model.DictionaryTagNotes
import com.vpr.screenlate.languages.ChipFlag
import com.vpr.screenlate.overlay.R as OverlayR
import com.vpr.screenlate.overlay.anki.NoteContext
import com.vpr.screenlate.overlay.anki.NoteSource
import com.vpr.screenlate.overlay.anki.PopupNotes
import com.vpr.screenlate.overlay.web.LookupPage
import com.vpr.screenlate.overlay.web.PageState
import com.vpr.screenlate.overlay.web.PageTheme
import com.vpr.screenlate.overlay.web.noResultsText
import com.vpr.screenlate.ui.components.BackButton
import com.vpr.screenlate.ui.components.Hint
import com.vpr.screenlate.ui.components.TooltipIconButton
import com.vpr.screenlate.ui.theme.LocalEInk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Dictionary search: the same result page as the overlay popup, embedded in a screen with a text field.
 *
 * @param onBack the back arrow's action; null for none, as on the Search tab.
 * @param initialQuery text to search right away, e.g. from the text selection menu.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    onBack: (() -> Unit)?,
    onOpenAnkiSettings: (Language) -> Unit,
    onOpenDictionaries: (Language) -> Unit,
    initialQuery: String = "",
    allowLanguageSelection: Boolean = true,
    viewModel: SearchViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val query by viewModel.query.collectAsStateWithLifecycle()
    val results by viewModel.results.collectAsStateWithLifecycle()
    val dictionaryInputs by viewModel.dictionaryInputs.collectAsStateWithLifecycle()
    val language by viewModel.language.collectAsStateWithLifecycle()
    val profiles by viewModel.profilesState.collectAsStateWithLifecycle()
    val flashcardSettings by viewModel.flashcardSettings.collectAsStateWithLifecycle()
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val offlineMode by viewModel.offlineMode.collectAsStateWithLifecycle()
    val dark = themeMode.isDark(isSystemInDarkTheme())
    val eInk = LocalEInk.current
    val theme = when {
        eInk -> PageTheme.E_INK
        dark -> PageTheme.DARK
        else -> PageTheme.LIGHT
    }
    val currentTheme by rememberUpdatedState(theme)
    val noKanji by rememberUpdatedState(stringResource(OverlayR.string.overlay_no_kanji))
    val openAnkiSettings by rememberUpdatedState(onOpenAnkiSettings)

    // The page and its buttons live as long as the screen; the view model only does lookups.
    val holder = remember {
        object {
            lateinit var page: LookupPage
            lateinit var notes: PopupNotes
            var displayed by mutableStateOf<DisplayedSearch?>(null)
            var nextSourceId = 0L
        }
    }
    fun isCurrent(page: DisplayedSearch) =
        page.matches(viewModel.results.value, viewModel.language.value, viewModel.query.value)

    fun currentPage(): DisplayedSearch? = holder.displayed?.takeIf(::isCurrent)

    var webViewAvailable by remember { mutableStateOf(true) }
    var rendererEpoch by remember { mutableIntStateOf(0) }

    val page = remember {
        LookupPage(
            context,
            object : LookupPage.Callbacks {
                override fun onClose() = Unit

                override fun onLookup(query: String, primaryReading: String?, fromTap: Boolean) {
                    val shown = currentPage() ?: return
                    scope.launch {
                        val found = viewModel.search(query, shown.results.language, primaryReading = primaryReading)
                        if (fromTap && found.results.isEmpty() && found.kanji == null) return@launch
                        val state = state(context, currentTheme, found, shown.sourceId)
                        // A new search text replaced the page meanwhile; this lookup belonged to the old one.
                        if (currentPage() !== shown) return@launch
                        holder.page.push(state)
                        holder.notes.onResultsShown(found.results)
                    }
                }

                override fun onOpenUrl(url: String) {
                    guardSearchCallback(currentPage() != null) {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }
                    }
                }

                override fun onCopy(text: String, html: String?) {
                    guardSearchCallback(currentPage() != null) {
                        PageState.copy(context, text, html)
                    }
                }

                override fun onKanji(character: String) {
                    val shown = currentPage() ?: return
                    scope.launch {
                        val result = viewModel.kanji(character)
                        if (currentPage() !== shown) return@launch
                        holder.notes.onResultsHidden()
                        holder.page.push(
                            PageState.kanji(context, currentTheme, result, noKanji, shown.results.language),
                        )
                    }
                }

                override fun media(dictionary: String, path: String): ByteArray? =
                    runBlocking { viewModel.dictionaryLookup.media(dictionary, path, viewModel.language.value) }

                override fun onToggleDictionary(dictionary: String, collapsed: Boolean) {
                    guardSearchCallback(currentPage() != null) {
                        viewModel.setDictionaryCollapsed(dictionary, collapsed)
                    }
                }

                override fun onRendererReset(available: Boolean) {
                    holder.displayed = null
                    holder.notes.onClosed()
                    webViewAvailable = available
                    if (available) rendererEpoch++
                }
            },
            embedded = true,
            isOffline = viewModel.isOffline,
        ).also {
            holder.page = it
            webViewAvailable = it.webViewAvailable
        }
    }
    remember {
        PopupNotes(
            context = context,
            scope = scope,
            page = page,
            anki = viewModel.ankiDroid,
            notes = viewModel.notes,
            audio = viewModel.audio,
            audioSettings = viewModel.audioSettings,
            player = viewModel.audioPlayer,
            lookup = viewModel.dictionaryLookup,
            language = { viewModel.language.value },
            isShowing = { page.container.isShown && currentPage() != null },
            // The search text is the sentence; there is no screenshot.
            noteSource = {
                val query = currentPage()?.results?.text.orEmpty()
                NoteSource { NoteContext(Sentence("", query, ""), null) }
            },
            translation = viewModel.translation,
            cropEditor = null,
            isOffline = viewModel.isOffline,
            currentNoteSourceId = { currentPage()?.sourceId },
            onAnkiOpened = {},
            // The app's own search keeps its results: auto-hide is for the popup over other apps.
            onNoteAdded = {},
            onOpenAnkiSettings = { currentPage()?.let { openAnkiSettings(it.results.language) } },
        ).also { holder.notes = it }
    }
    DisposableEffect(Unit) {
        onDispose {
            holder.notes.release()
            page.destroy()
        }
    }

    LaunchedEffect(Unit) {
        if (initialQuery.isNotBlank() && viewModel.query.value.isBlank()) viewModel.query.value = initialQuery
    }
    LaunchedEffect(language, dictionaryInputs) {
        val inputs = dictionaryInputs?.takeIf { it.first == language }?.second ?: return@LaunchedEffect
        page.setFrequencyConfig(inputs.frequencyModes, inputs.sortFrequencyMode)
        val tagNotes = viewModel.tagNotes(context.resources)
        val encoded = withContext(Dispatchers.Default) {
            Json.encodeToJsonElement(ListSerializer(DictionaryTagNotes.serializer()), tagNotes)
        }
        page.setTagNotes(encoded)
        val styles = viewModel.styles(language)
        val encodedStyles = withContext(Dispatchers.Default) {
            Json.encodeToJsonElement(ListSerializer(DictionaryStyle.serializer()), styles)
        }
        page.setStyles(encodedStyles)
    }
    var observedProfileKey by remember { mutableStateOf<Pair<Language, String?>?>(null) }
    LaunchedEffect(language, flashcardSettings.activeProfileId) {
        val next = language to flashcardSettings.activeProfileId
        val previous = observedProfileKey
        observedProfileKey = next
        if (previous != null &&
            previous.first == language &&
            previous.second != next.second &&
            holder.displayed?.results?.language == language
        ) {
            holder.notes.onActiveProfileChanged(language)
        }
    }
    var observedOffline by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(offlineMode) {
        val previous = observedOffline
        observedOffline = offlineMode
        if (previous != null && previous != offlineMode && holder.displayed != null) {
            holder.notes.onOfflineModeChanged()
        }
    }
    LaunchedEffect(Unit) { viewModel.appearance.collect { page.setAppearance(it) } }
    LaunchedEffect(language, results, query.trim(), rendererEpoch) {
        if (holder.displayed?.results?.language?.let { it != language } == true) {
            holder.displayed = null
            holder.notes.onClosed()
        }
        if (query.isNotBlank() && !webViewAvailable) {
            webViewAvailable = page.prepare()
        }
        val current = results ?: return@LaunchedEffect
        val next = DisplayedSearch(current, (++holder.nextSourceId).toString())
        if (!isCurrent(next)) return@LaunchedEffect
        val rendered = state(context, currentTheme, current, next.sourceId)
        if (!isCurrent(next)) return@LaunchedEffect
        holder.notes.refreshActions()
        if (!isCurrent(next)) return@LaunchedEffect
        holder.displayed = next
        if (page.prepare()) {
            webViewAvailable = true
            page.render(rendered)
            holder.notes.onResultsShown(current.results)
        } else {
            webViewAvailable = false
        }
    }
    // A theme change restyles the page and keeps the view shown, e.g. a kanji opened from the results.
    var styledTheme by remember { mutableStateOf(theme) }
    LaunchedEffect(theme) {
        if (theme == styledTheme) return@LaunchedEffect
        styledTheme = theme
        val current = currentPage() ?: return@LaunchedEffect
        val state = state(context, theme, current.results, current.sourceId)
        if (currentPage() !== current) return@LaunchedEffect
        page.update(state)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.search_title)) },
                navigationIcon = {
                    if (onBack != null) BackButton(onBack)
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
            SearchInputRow(
                query = query,
                onQueryChange = { viewModel.query.value = it },
                language = language,
                profiles = profiles,
                allowLanguageSelection = allowLanguageSelection,
                onSelectLanguage = viewModel::selectLanguage,
                flashcardSettings = flashcardSettings,
                onSelectProfile = viewModel::selectFlashcardProfile,
            )
            // Nothing can be found until a dictionary with definitions is on; the page says why.
            if (query.isNotBlank() && results?.language == language &&
                (results?.noTermDictionary != null || results?.installation != null)) {
                OutlinedButton(
                    onClick = { onOpenDictionaries(language) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                ) { Text(stringResource(OverlayR.string.installation_open), textAlign = TextAlign.Center) }
            }
            Box(modifier = Modifier.fillMaxSize()) {
                if (!webViewAvailable) {
                    WebViewUnavailable(
                        onRetry = {
                            if (page.prepare()) {
                                webViewAvailable = true
                                rendererEpoch++
                            }
                        },
                    )
                } else {
                    val showPage = shouldShowSearchPage(query, holder.displayed?.results?.language, language, webViewAvailable)
                    // The page stays alive while hidden so the next search renders without a reload.
                    AndroidView(
                        factory = { page.container },
                        update = { it.visibility = if (showPage) View.VISIBLE else View.GONE },
                        modifier = Modifier
                            .fillMaxSize()
                            .alpha(if (showPage) 1f else 0f),
                    )
                    if (query.isBlank()) EmptySearch()
                }
            }
        }
    }
}

private val SearchControlSize = 48.dp
private val PreferredSearchFieldWidth = 144.dp

@Composable
internal fun SearchInputRow(
    query: String,
    onQueryChange: (String) -> Unit,
    language: Language,
    profiles: LanguageProfilesState,
    allowLanguageSelection: Boolean,
    onSelectLanguage: (Language) -> Unit,
    flashcardSettings: LanguageFlashcardSettings,
    onSelectProfile: (String) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val showLanguageButton = allowLanguageSelection && profiles.several
    val spacing = 8.dp
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        val languageWidth = if (showLanguageButton) SearchControlSize + spacing else 0.dp
        val profileMaxWidth = (maxWidth - languageWidth - spacing - PreferredSearchFieldWidth)
            .coerceIn(SearchControlSize, 128.dp)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = { Text(stringResource(R.string.search_hint)) },
                singleLine = true,
                textStyle = LocalTextStyle.current.copy(localeList = LocaleList(language.support.languageTag)),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        TooltipIconButton(R.drawable.ic_close, stringResource(R.string.action_clear), onClick = { onQueryChange("") })
                    }
                },
                modifier = Modifier.weight(1f),
            )
            if (showLanguageButton) SearchLanguageButton(language, profiles, onSelectLanguage)
            SearchFlashcardProfileButton(flashcardSettings, profileMaxWidth, onSelectProfile)
        }
    }
}

@Composable
private fun SearchLanguageButton(language: Language, profiles: LanguageProfilesState, onSelect: (Language) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val label = stringResource(R.string.search_language_label, language.displayName())
    Box {
        OutlinedIconButton(
            onClick = { expanded = true },
            modifier = Modifier.size(SearchControlSize).semantics { contentDescription = label },
            shape = MaterialTheme.shapes.extraSmall,
        ) {
            ChipFlag(language, profiles.flagCountry(language), sizeDp = 24)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, modifier = Modifier.heightIn(max = 480.dp)) {
            Hint(stringResource(R.string.search_language), modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
            profiles.turnedOn.forEach { item ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(item.displayName())
                            if (item == profiles.active) Hint(stringResource(R.string.languages_active))
                        }
                    },
                    onClick = {
                        expanded = false
                        onSelect(item)
                    },
                    leadingIcon = { ChipFlag(item, profiles.flagCountry(item), sizeDp = 24) },
                    trailingIcon = if (item == language) {
                        { Icon(painterResource(R.drawable.ic_check), contentDescription = null) }
                    } else null,
                    modifier = Modifier.semantics { selected = item == language },
                )
            }
        }
    }
}

@Composable
private fun SearchFlashcardProfileButton(
    flashcardSettings: LanguageFlashcardSettings,
    maxWidth: Dp,
    onSelect: (String) -> Unit,
) {
    val configured = remember(flashcardSettings.profiles) {
        flashcardSettings.profiles.filter { it.configured }
    }
    if (configured.size < 2) return
    val active = flashcardSettings.activeProfile ?: configured.first()
    var expanded by remember { mutableStateOf(false) }
    val activeName = active.displayName()
    val description = stringResource(R.string.search_flashcards_profile_label, activeName)
    Box {
        OutlinedButton(
            onClick = { expanded = true },
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            shape = MaterialTheme.shapes.extraSmall,
            modifier = Modifier
                .heightIn(min = SearchControlSize)
                .widthIn(max = maxWidth)
                .semantics { contentDescription = description },
        ) {
            Text(
                text = activeName,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelLarge,
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, modifier = Modifier.heightIn(max = 480.dp)) {
            Hint(stringResource(R.string.flashcards_profiles_title), modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
            configured.forEach { profile ->
                val subtitle = when (profile.kind) {
                    FlashcardProfileKind.ANKI -> listOfNotNull(profile.deckName, profile.modelName)
                        .filter { it.isNotBlank() }
                        .joinToString(" · ")
                        .ifEmpty { "AnkiDroid" }
                    FlashcardProfileKind.NAMINORI -> profile.naminori.deckName?.takeIf { it.isNotBlank() }
                        ?.let { "Naminori · $it" }
                        ?: "Naminori"
                }
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(profile.displayName())
                            Hint(subtitle)
                        }
                    },
                    onClick = {
                        expanded = false
                        onSelect(profile.id)
                    },
                    trailingIcon = if (profile.id == active.id) {
                        { Icon(painterResource(R.drawable.ic_check), contentDescription = null) }
                    } else null,
                    modifier = Modifier.semantics { selected = profile.id == active.id },
                )
            }
        }
    }
}

@Composable
private fun WebViewUnavailable(onRetry: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Text(
            stringResource(OverlayR.string.webview_unavailable_title),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(OverlayR.string.webview_unavailable_message),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Button(onClick = onRetry) {
            Text(stringResource(OverlayR.string.audio_editor_retry))
        }
    }
}

/** Shown instead of an empty page before anything is typed. */
@Composable
private fun EmptySearch() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {}
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            painterResource(R.drawable.ic_search),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(top = 48.dp)
                .size(48.dp),
        )
        Text(
            stringResource(R.string.search_empty_title),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(R.string.search_empty_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/** Large result JSON is prepared away from the thread that handles typing and composition. */
private suspend fun state(context: android.content.Context, theme: PageTheme, results: SearchResults, noteSourceId: String): String =
    withContext(Dispatchers.Default) {
        PageState.build(
            context = context,
            theme = theme,
            text = results.text,
            matched = PageState.matchedLength(results.results, results.kanji),
            results = results.results,
            message = when {
                results.installation != null -> results.installation.message(context)
                results.results.isNotEmpty() || results.kanji != null -> null
                else -> context.getString(noResultsText(results.noTermDictionary))
            },
            kanji = results.kanji,
            language = results.language,
            noteSourceId = noteSourceId,
        )
    }

internal class DisplayedSearch(val results: SearchResults, val sourceId: String) {
    fun matches(current: SearchResults?, language: Language, query: String): Boolean =
        results === current && results.language == language && results.text == query.trim()
}

internal fun shouldShowSearchPage(
    query: String,
    displayedLanguage: Language?,
    activeLanguage: Language,
    webViewAvailable: Boolean,
): Boolean = webViewAvailable && query.isNotBlank() && displayedLanguage == activeLanguage

internal inline fun guardSearchCallback(hasCurrentPage: Boolean, action: () -> Unit) {
    if (hasCurrentPage) action()
}
