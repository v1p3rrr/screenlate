'use strict';

// Polyfill for Element.prototype.replaceChildren on older WebViews (prior to Chrome 86)
if (!Element.prototype.replaceChildren) {
    Element.prototype.replaceChildren = function (...nodes) {
        while (this.firstChild) this.removeChild(this.firstChild);
        this.append(...nodes);
    };
}

/*
 * Popup page. Kotlin drives it through Popup.render / update / push / setStyles with JSON states:
 *
 * {
 *   theme: 'light' | 'dark',
 *   pending: boolean,              OCR is still refining the text
 *   noteWait: boolean,             ➕ waits for the final text: it is grey, and a tap asks the app for a hint
 *   noteLanguage: string,          source language used for the note's destination
 *   engine: string,                OCR engine label, empty to hide
 *   ocrError: string,              why cloud recognition failed, empty without a failure; ⚠ opens it in the panel
 *   source: { text, matched, lang, position }, lookup text, its matched prefix length (code points), script tag
 *                                             for languages with several scripts, and word position in the scan
 *   results: [LookupResult],       see dictionary.api.model.LookupResult
 *   kanji: KanjiResult,            a kanji entry shown instead of results: a tapped headword kanji, or the first
 *                                  character when no word was found
 *   message: string,               shown instead of results
 *   installation: boolean,         opens the installation queue from the message
 *   ocrModels: boolean,            opens the language's on-device models from the message
 *   hideSource: boolean,           no header on the first view: it starts with the first entry, whose buttons get ✕
 *   sentence: string,              full sentence around the looked-up word, empty when unavailable
 *   compound: string,              a line above the entries of a word found only as its parts, empty otherwise
 *   rightToLeft: boolean,          the language is written right to left: the lookup text, headwords and readings run
 *                                  that way, the glossaries' blocks by their own first letters (an Arabic example
 *                                  among English meanings); the layout stays
 *   labels: { ... }                localized strings
 * }
 *
 * Sentence translation (setTranslation): the translation button sits in the header before the sentence copy button and
 * the OCR chip, or without the header in the first entry's buttons. The sentence copy button sits in the header right
 * after the translation button while a full sentence is available, independently of whether translation is enabled. A tap
 * on the translation button asks the app (onTranslate with a request number) and shows a block under the header, which
 * showTranslation fills; a second tap hides it. The block belongs to the first view: a new word drops it, a pushed
 * view hides it until back returns.
 *
 * Each entry starts with the word (with the language's name after it when the entry comes from the dictionaries of the
 * language the lookup falls back to: LookupResult.fallbackLanguage, its name in labels as language_<code>), then one row of details (inflection 🧩, the first frequency, pitch accents,
 * transcriptions) and the buttons. Tapping an inflection step, an accent or a transcription opens the info panel at the bottom of the card, and so does a
 * tag with a description: a dictionary's tag (its tag bank's notes, see setTagNotes) or a structured-content element
 * with a title, such as Jitendex's part-of-speech labels.
 *
 * Glossary rendering comes from window.YomitanRender (yomitan-render/render.js) when it is present.
 *
 * Text can be selected with a long press; in the popup, whose overlay window has no system toolbar, a Copy button
 * appears above the selection.
 *
 * Heavier text (setAppearance) applies to the whole page, or only to the language's script: then runs of it are
 * wrapped in .script-run spans as text arrives in the page.
 *
 * Pitch accent colors (setAppearance's pronunciationColors): the word carries the type of its first accent in
 * dictionary order and each accent button its own (data-pitch-category: heiban, atamadaka, nakadaka, odaka, kifuku);
 * popup.css colors them while the root's data-pronunciation-colors is on. The same switch colors Chinese pinyin: each
 * syllable carries its tone (data-tone, 1 to 5 for Chinese, 1 to 6 for Cantonese) from HeadwordReading (reading.js).
 *
 * Note buttons: ➕ adds (hold: with a picture); after adding, or for a duplicate that may not be added again, the
 * button becomes 📖, which opens the note in AnkiDroid. Hold menus also offer that action and alternatives.
 */
const Popup = (() => {
    const card = document.getElementById('card');
    const backButton = document.getElementById('back');
    const source = document.getElementById('source');
    const engine = document.getElementById('engine');
    const ocrErrorButton = document.getElementById('ocr-error');
    const translateButton = document.getElementById('translate');
    const aiButton = document.getElementById('ai-action');
    const copySentenceButton = document.getElementById('copy-sentence');
    const translationBox = document.getElementById('translation');
    const spinner = document.getElementById('spinner');
    const content = document.getElementById('content');
    const info = document.getElementById('info');
    const infoTitle = document.getElementById('info-title');
    const infoText = document.getElementById('info-text');
    const aiPanel = document.getElementById('ai-panel');
    const aiPanelTitle = document.getElementById('ai-panel-title');
    const aiPanelCopy = document.getElementById('ai-panel-copy');
    const aiPanelRegenerate = document.getElementById('ai-panel-regenerate');
    const aiPanelExpand = document.getElementById('ai-panel-expand');
    const aiPanelClose = document.getElementById('ai-panel-close');
    const aiPanelBody = document.getElementById('ai-panel-body');
    const aiPanelLoading = document.getElementById('ai-panel-loading');
    const aiPanelLoadingText = document.getElementById('ai-panel-loading-text');
    const aiPanelCancel = document.getElementById('ai-panel-cancel');
    const aiPanelCancelNote = document.getElementById('ai-panel-cancel-note');
    const aiPanelError = document.getElementById('ai-panel-error');
    const aiPanelStale = document.getElementById('ai-panel-stale');
    const aiPanelStaleText = document.getElementById('ai-panel-stale-text');
    const aiPanelStaleRefresh = document.getElementById('ai-panel-stale-refresh');
    const aiPanelContent = document.getElementById('ai-panel-content');
    const aiPanelTruncated = document.getElementById('ai-panel-truncated');
    const dictionaryStyles = document.getElementById('dictionary-styles');
    const fontFaces = document.getElementById('font-faces');
    const customCss = document.getElementById('custom-css');
    const renderer = window.YomitanRender || null;
    const HOLD_MS = 450;
    const buttonsWithHoldMenu = new WeakSet();
    const SELECTION_GAP = 8;
    const SELECTION_HANDLE_GAP = 32;
    const KANJI_STATS = ['strokes', 'grade', 'jlpt', 'freq'];
    /** Characters of a headword that open their own entry when tapped (drawSegments). */
    const HAN_CHARACTER = /[\p{Script=Han}〇]/u;
    const HAN_PIECES = /([\p{Script=Han}〇])/u;
    const CJK_CHAR = /[\u3040-\u30ff\u3400-\u4dbf\u4e00-\u9fff\uf900-\ufaff\uff66-\uff9f]/u;
    const PUNCTUATION_OR_SPACE = /\s|[\n\r.,\/#!$%\^&\*;:{}=\-_`~()\[\]<>'"?？。、！!「」『』【】（）]/;
    /** Maximum characters scanned forward from tap position for CJK scripts. */
    const MAX_SCAN_CHARS_CJK = 16;
    /** Maximum characters scanned forward from tap position for non-CJK scripts. */
    const MAX_SCAN_CHARS_DEFAULT = 32;
    /** Elements of a glossary that take the direction of their own first letter in a right-to-left language. */
    const TEXT_BLOCKS = 'div, p, li, dt, dd, td, th, summary';
    /** Pitch accents shown before "+N"; a word with more shows only its first. */
    const SHOWN_ACCENTS = 2;
    /** Transcriptions that "+N" shows before "Show all". */
    const SHOWN_TRANSCRIPTIONS = 5;
    /** The widest frequency dictionary name a chip shows whole, in Latin letters; a CJK character counts as two. */
    const SHORT_NAME_WIDTH = 4;
    const ICONS = {
        add: '<svg viewBox="0 0 24 24" width="22" height="22"><path d="M12 5v14M5 12h14" stroke="currentColor" stroke-width="2" stroke-linecap="round"/></svg>',
        copy: '<svg viewBox="0 0 24 24" width="20" height="20"><rect x="8" y="8" width="12" height="12" rx="2" fill="none" stroke="currentColor" stroke-width="1.8"/><path d="M16 8V6a2 2 0 0 0-2-2H6a2 2 0 0 0-2 2v8a2 2 0 0 0 2 2h2" fill="none" stroke="currentColor" stroke-width="1.8"/></svg>',
        open: '<svg viewBox="0 0 24 24" width="22" height="22"><path d="M12 6.5C10.3 5.2 8 4.5 5 4.5H3.5v13H5c3 0 5.3.7 7 2 1.7-1.3 4-2 7-2h1.5v-13H19c-3 0-5.3.7-7 2zM12 6.5v13" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round"/></svg>',
        openAdd: '<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M13 5.85C12.65 6.04 12.32 6.26 12 6.5 10.3 5.2 8 4.5 5 4.5H3.5v13H5c3 0 5.3.7 7 2 1.7-1.3 4-2 7-2h1.5v-6M12 6.5v13"/><path d="M18.5 2.75v5.5M15.75 5.5h5.5"/></svg>',
        openOtherDeckAdd: '<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M13 5.85C12.65 6.04 12.32 6.26 12 6.5 10.3 5.2 8 4.5 5 4.5H3.5v13H5c3 0 5.3.7 7 2 1.7-1.3 4-2 7-2h1.5v-6M12 6.5v13" stroke-dasharray="2.4 2.2"/><path d="M18.5 2.75v5.5M15.75 5.5h5.5"/></svg>',
        openUpdate: '<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M13 5.85C12.65 6.04 12.32 6.26 12 6.5 10.3 5.2 8 4.5 5 4.5H3.5v13H5c3 0 5.3.7 7 2 1.7-1.3 4-2 7-2h1.5v-6M12 6.5v13"/><path d="M22.2 5.5a3.2 3.2 0 1 1-3.2-3.2h2M19.4.7 21 2.3l-1.6 1.6" stroke-width="1.5"/></svg>',
        close: '<svg viewBox="0 0 24 24" width="20" height="20"><path d="M6 6l12 12M18 6L6 18" stroke="currentColor" stroke-width="2" stroke-linecap="round"/></svg>',
        puzzle: '<svg viewBox="0 0 24 24" width="15" height="15"><path d="M10 3.5a2 2 0 0 1 4 0V5h4a1 1 0 0 1 1 1v4h-1.5a2 2 0 0 0 0 4H19v4a1 1 0 0 1-1 1h-4v-1.5a2 2 0 0 0-4 0V19H6a1 1 0 0 1-1-1v-4h1.5a2 2 0 0 0 0-4H5V6a1 1 0 0 1 1-1h4z" fill="currentColor"/></svg>',
        audio: '<svg viewBox="0 0 24 24" width="22" height="22"><path d="M4 9v6h4l5 4V5L8 9H4z" fill="currentColor"/><path d="M16 8.5a5 5 0 0 1 0 7M18.5 6a8.5 8.5 0 0 1 0 12" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"/></svg>',
        warning: '<svg viewBox="0 0 24 24" width="18" height="18"><path d="M12 3.5 2.5 20h19z" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round"/><path d="M12 10v4.5" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"/><circle cx="12" cy="17.3" r="1.1" fill="currentColor"/></svg>',
        // Material Icons "translate" (Apache 2.0, see NOTICE).
        translate: '<svg viewBox="0 0 24 24" width="17" height="17"><path d="M12.87 15.07l-2.54-2.51.03-.03c1.74-1.94 2.98-4.17 3.71-6.53H17V4h-7V2H8v2H1v1.99h11.17C11.5 7.92 10.44 9.75 9 11.35 8.07 10.32 7.3 9.19 6.69 8h-2c.73 1.63 1.73 3.17 2.98 4.56l-5.09 5.02L4 19l5-5 3.11 3.11.76-2.04zM18.5 10h-2L12 22h2l1.12-3h4.75L21 22h2l-4.5-12zm-2.62 7l1.62-4.33L19.12 17h-3.24z" fill="currentColor"/></svg>',
        ai: '<svg viewBox="0 0 24 24" width="18" height="18"><path d="M12 2.5l2.2 6.3L20.5 11l-6.3 2.2L12 19.5l-2.2-6.3L3.5 11l6.3-2.2z" fill="currentColor"/></svg>',
        regenerate: '<svg viewBox="0 0 24 24" width="17" height="17"><path d="M19.5 12a7.5 7.5 0 1 1-2.2-5.3L20 9.4M20 4.5v4.9h-4.9" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"/></svg>',
        expand: '<svg viewBox="0 0 24 24" width="17" height="17"><path d="M15 3h6v6M21 3l-7 7M9 21H3v-6M3 21l7-7" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"/></svg>',
        collapse: '<svg viewBox="0 0 24 24" width="17" height="17"><path d="M21 3l-7 7M14 4v6h6M3 21l7-7M10 20v-6H4" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"/></svg>',
        googleImages: '<svg viewBox="0 0 24 24" width="18" height="18"><rect x="3" y="4" width="18" height="16" rx="2" fill="none" stroke="currentColor" stroke-width="1.8"/><circle cx="8.5" cy="8.5" r="1.5" fill="currentColor"/><path d="M21 16l-5-5-5 5-2-2-6 6" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"/></svg>',
        jpdb: '<svg viewBox="0 0 24 24" width="18" height="18"><rect x="2.5" y="3.5" width="19" height="17" rx="3" fill="none" stroke="currentColor" stroke-width="1.8"/><path d="M7.5 8v5a2 2 0 0 1-2 2M13.5 8h3a2 2 0 0 1 0 4h-3v4" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"/></svg>',
        nadeshiko: '<svg viewBox="0 0 24 24" width="18" height="18"><circle cx="12" cy="12" r="2.5" fill="currentColor"/><circle cx="12" cy="6" r="2.5" fill="none" stroke="currentColor" stroke-width="1.6"/><circle cx="17.7" cy="10.1" r="2.5" fill="none" stroke="currentColor" stroke-width="1.6"/><circle cx="15.5" cy="17" r="2.5" fill="none" stroke="currentColor" stroke-width="1.6"/><circle cx="8.5" cy="17" r="2.5" fill="none" stroke="currentColor" stroke-width="1.6"/><circle cx="6.3" cy="10.1" r="2.5" fill="none" stroke="currentColor" stroke-width="1.6"/></svg>',
        immersionKit: '<svg viewBox="0 0 24 24" width="18" height="18"><path d="M11 6.5C6.5 6.5 3.5 10 3.5 14.5C3.5 18.5 7 21.5 11.5 21.5C16 21.5 19.5 18.5 19.5 14.5C19.5 10.5 16.5 6.5 11.5 6.5" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"/><path d="M11.5 6.5C11 4.5 11.5 3 13 2.5" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"/><path d="M12.5 5C15.5 4 19 6 20 9.5C20.5 12 18.5 14 16.5 13.5C14.5 13 13 10 12.5 5Z" fill="currentColor"/><circle cx="8" cy="12" r="0.9" fill="currentColor"/><circle cx="7" cy="14" r="0.9" fill="currentColor"/><circle cx="9" cy="14.5" r="0.9" fill="currentColor"/></svg>',
        chevron: '<svg class="dictionary-chevron" viewBox="0 0 16 16" width="12" height="12" aria-hidden="true"><path d="M4.5 6l3.5 4 3.5-4" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"/></svg>',
        picture: '<svg viewBox="0 0 24 24" width="15" height="15" aria-hidden="true"><rect x="3" y="4" width="18" height="16" rx="2" fill="none" stroke="currentColor" stroke-width="1.8"/><circle cx="8.5" cy="8.5" r="1.5" fill="currentColor"/><path d="M21 16l-5-5-5 5-2-2-6 6" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"/></svg>',
        waveform: '<svg viewBox="0 0 24 24" width="15" height="15" aria-hidden="true"><path d="M4 12h1.5M8 8v8M12 5v14M16 8v8M18.5 12H20" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"/></svg>',
        check: '<svg class="add-menu-check" viewBox="0 0 16 16" width="13" height="13" aria-hidden="true"><path d="M3.2 8.4l3 3 6.6-6.8" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/></svg>',
        engineDevice: '<svg viewBox="0 0 24 24" width="13" height="13" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="7" y="7" width="10" height="10" rx="2"/><rect x="10" y="10" width="4" height="4" rx="0.6" fill="currentColor" stroke="none"/><path d="M10 3v2M14 3v2M10 19v2M14 19v2M3 10h2M3 14h2M19 10h2M19 14h2"/></svg>',
        engineLens: '<svg viewBox="0 0 24 24" width="13" height="13" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M6.5 18h10.5a4 4 0 0 0 .8-7.9A5.5 5.5 0 0 0 7.2 8.7 4 4 0 0 0 6.5 18z"/></svg>',
        engineAppText: '<svg viewBox="0 0 24 24" width="13" height="13" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="4" y="4" width="16" height="16" rx="2.5"/><path d="M8 9h8M12 9v7"/></svg>',
        externalOpen: '<svg viewBox="0 0 24 24" width="14" height="14" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M14 4h6v6M10 14L20 4M18 14v5a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1h5"/></svg>',
        info: '<svg viewBox="0 0 24 24" width="17" height="17" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="9"/><line x1="12" y1="16" x2="12" y2="11.5"/><circle cx="12" cy="8.2" r="0.9" fill="currentColor" stroke="none"/></svg>',
    };

    const history = [];
    let current = null;
    let drawnKey = null;
    let styles = [];
    let tagNotes = new Map();
    let actions = { anki: false, audio: false };
    /** The drawn entries' language is written right to left (state.rightToLeft). */
    let rightToLeft = false;
    const emptyNoteConfig = { markers: null, regions: [], screenshotByDefault: false, editorByDefault: false, sentenceAudioEligible: false, pronunciationColorsInAnki: false, targetKind: 'anki', naminoriDeckName: '' };
    let noteConfig = { ...emptyNoteConfig };
    let frequencyModes = {};
    let sortFrequencyMode = '';
    const screenshotAvailable = () => (noteConfig.markers || []).includes('screenshot');
    const defaultScreenshot = () => screenshotAvailable() && Boolean(noteConfig.screenshotByDefault);
    let menu = null;
    let menuAnchor = null;
    let menuDismiss = null;
    let updateAddMenu = null;
    let noteRequest = 0;
    const noteSession = Array.from(window.crypto.getRandomValues(new Uint32Array(4)), n => n.toString(16)).join('-');
    let audioView = 0;
    let audioRequests = 0;
    let pendingAudio = null;
    let pendingTranslation = null;
    /** Whether the translation button shows. */
    let translationEnabled = false;
    /** The first view's translation: null, or { request, state: 'loading' | 'done' | 'error', text, service, error }. */
    let translation = null;
    /** The translation the block was last built for. */
    let drawnTranslation = null;
    /** Enabled applicable AI menu scenarios: [{ id, title }]. Empty hides #ai-action. */
    let aiScenarios = [];
    let aiRequestId = 0;
    /** Open bottom AI panel state, or null when closed. */
    let aiPanelState = null;
    /** Dynamic theme colors injected via setAppearance. */
    let appearanceColors = null;
    let externalLinks = {
        googleImages: false,
        jpdb: false,
        nadeshiko: false,
        immersionKit: false,
        googleDomain: 'www.google.com',
    };
    let collapsedDictionaries = new Set();
    let tapLookupEnabled = true;

    function applyColors() {
        const root = document.documentElement;
        const theme = root.dataset.theme;
        if (theme === 'eink') {
            root.style.removeProperty('--accent');
            root.style.removeProperty('--matched-bg');
            root.style.removeProperty('--chip-bg');
            root.style.removeProperty('--border');
            root.style.removeProperty('--dictionary-bg');
            root.style.removeProperty('--dictionary-fg');
            return;
        }
        if (!appearanceColors) return;
        const colors = theme === 'dark' ? appearanceColors.dark : appearanceColors.light;
        for (const [property, value] of Object.entries(colors)) {
            if (value) root.style.setProperty(property, value);
            else root.style.removeProperty(property);
        }
    }
    let translationRequests = 0;

    document.getElementById('close').addEventListener('click', () => ScreenlateBridge.onClose());
    document.getElementById('info-close').addEventListener('click', hideInfo);
    ocrErrorButton.innerHTML = ICONS.warning;
    ocrErrorButton.addEventListener('click', showOcrError);
    engine.addEventListener('click', () => {
        if (menu && menu.classList.contains('popup-icon-hint') && menu.dataset.hintFor === 'engine') {
            closeMenu();
            return;
        }
        showIconHint(engine, 'engine');
    });
    translateButton.innerHTML = ICONS.translate;
    onTapOrHold(translateButton, held => {
        if (held) requestTranslationMenu(translateButton);
        else toggleTranslation();
    });
    aiButton.innerHTML = ICONS.ai;
    aiButton.addEventListener('click', () => toggleAiMenu(aiButton));
    aiPanelCopy.innerHTML = ICONS.copy;
    aiPanelCopy.addEventListener('click', () => {
        if (!aiPanelState || !aiPanelState.text) return;
        const plain = (window.AiMarkdown && typeof window.AiMarkdown.toPlainText === 'function')
            ? window.AiMarkdown.toPlainText(aiPanelState.text)
            : aiPanelState.text;
        if (plain) ScreenlateBridge.onCopy(plain);
    });
    aiPanelRegenerate.innerHTML = ICONS.regenerate;
    aiPanelRegenerate.addEventListener('click', () => {
        if (!aiPanelState || aiPanelState.loading) return;
        runAiScenario({ id: aiPanelState.scenarioId, title: aiPanelState.title }, true);
    });
    if (aiPanelStaleRefresh) {
        aiPanelStaleRefresh.addEventListener('click', () => {
            if (!aiPanelState || aiPanelState.loading) return;
            runAiScenario({ id: aiPanelState.scenarioId, title: aiPanelState.title }, true);
        });
    }
    aiPanelExpand.innerHTML = ICONS.expand;
    aiPanelExpand.addEventListener('click', toggleAiPanelExpand);
    aiPanelClose.addEventListener('click', () => closeAiPanel(true));
    aiPanelCancel.addEventListener('click', cancelAiRequest);
    copySentenceButton.innerHTML = ICONS.copy;
    copySentenceButton.addEventListener('click', () => {
        const sentence = current && current.sentence;
        if (sentence && sentence.trim()) ScreenlateBridge.onCopy(sentence);
    });
    backButton.addEventListener('click', back);
    source.addEventListener('click', openSentenceEditor);
    source.addEventListener('keydown', event => {
        if (event.key === 'Enter' || event.key === ' ') {
            if (!canEditSentence(current)) return;
            event.preventDefault();
            openSentenceEditor();
        }
    });
    for (const button of [aiButton, copySentenceButton, backButton, ocrErrorButton,
        aiPanelCopy, aiPanelRegenerate, aiPanelExpand, aiPanelClose,
        document.getElementById('close'), document.getElementById('info-close')]) {
        addIconHint(button);
    }
    content.addEventListener('click', onContentClick);

    const renderOptions = {
        mediaUrl: (dictionary, path) =>
            `/media?d=${encodeURIComponent(dictionary)}&p=${encodeURIComponent(path)}`,
        onLookup: (query, primaryReading) => ScreenlateBridge.onLookup(query, primaryReading || ''),
        onExternalLink: url => ScreenlateBridge.onOpenUrl(url),
    };

    function element(tag, className, text) {
        const node = document.createElement(tag);
        if (className) node.className = className;
        if (text !== undefined && text !== null) node.textContent = text;
        return node;
    }

    // region Header

    /** The header holds the back button, so it stays after following a link; messages keep it for ✕. */
    function compact(state) {
        return Boolean(state.hideSource) && history.length === 0 && !state.message && !state.kanji &&
            (state.results || []).length > 0;
    }

    function resolveEngineKind(state) {
        if (state && state.engineKind) return state.engineKind;
        const label = (state && state.engine) || '';
        if (!label) return '';
        if (/\blens\b/i.test(label) && !/unavailable/i.test(label)) return 'lens';
        if (/app text/i.test(label)) return 'app_text';
        if (/draft/i.test(label)) return 'draft';
        return 'device';
    }

    function engineIcon(kind) {
        if (kind === 'lens') return ICONS.engineLens;
        if (kind === 'app_text') return ICONS.engineAppText;
        return ICONS.engineDevice;
    }

    function canEditSentence(state) {
        return document.documentElement.dataset.embedded !== 'true' &&
            history.length === 0 &&
            Boolean(state && state.sentenceEditable) &&
            !state.pending &&
            !compact(state);
    }

    function openSentenceEditor() {
        if (!canEditSentence(current)) return;
        const selection = window.getSelection();
        if (selection && !selection.isCollapsed && selection.toString().trim().length > 0) {
            const overlapsSource = (typeof selection.containsNode === 'function' && selection.containsNode(source, true)) ||
                (selection.anchorNode && source.contains(selection.anchorNode)) ||
                (selection.focusNode && source.contains(selection.focusNode));
            if (overlapsSource) return;
            selection.removeAllRanges();
        }
        closeMenu();
        if (typeof ScreenlateBridge.onEditSentence === 'function') {
            ScreenlateBridge.onEditSentence((current && current.noteSourceId) || '');
        }
    }

    function focusSourceHeader() {
        if (source && source.dataset.editable === 'true' && typeof source.focus === 'function') {
            source.focus();
        }
    }

    function drawHeader(state) {
        document.documentElement.dataset.theme = state.theme || 'light';
        document.documentElement.dataset.compact = String(compact(state));
        document.documentElement.dataset.noteWait = String(Boolean(state.noteWait));
        applyColors();
        backButton.hidden = history.length === 0;
        spinner.hidden = !state.pending;
        const hasEngine = Boolean(state.engine);
        engine.hidden = !hasEngine;
        if (hasEngine) {
            const kind = resolveEngineKind(state);
            engine.dataset.engineKind = kind;
            engine.setAttribute('aria-label', state.engine);
            engine.title = state.engine;
            engine.innerHTML = engineIcon(kind);
        } else {
            delete engine.dataset.engineKind;
            engine.removeAttribute('aria-label');
            engine.title = '';
            engine.replaceChildren();
        }
        ocrErrorButton.hidden = !state.ocrError;
        ocrErrorButton.title = (state.labels && state.labels.ocrError) || '';
        placeInlineOcrWarning(state);
        drawTranslation(state);
        drawAiAction(state);
        drawCopySentence(state);
        if (aiPanelState) renderAiPanel();

        source.replaceChildren();
        const editable = canEditSentence(state);
        const modified = editable && Boolean(state.sentenceModified);
        if (editable) {
            source.setAttribute('role', 'button');
            source.tabIndex = 0;
            source.dataset.editable = 'true';
            source.dataset.modified = String(modified);
            const editLabel = modified
                ? ((state.labels && state.labels.editSentenceModified) || 'Edit sentence (edited)')
                : ((state.labels && state.labels.editSentence) || 'Edit sentence');
            source.setAttribute('aria-label', editLabel);
            source.title = editLabel;
        } else {
            source.removeAttribute('role');
            source.removeAttribute('tabindex');
            delete source.dataset.editable;
            delete source.dataset.modified;
            source.removeAttribute('aria-label');
            source.title = '';
        }
        const sourceInfo = state.source || {};
        setLang(source, sourceInfo.lang);
        setDirection(source, state.rightToLeft ? 'rtl' : '');
        if (modified) {
            const badge = element('span', 'source-edit-badge', '✎');
            badge.setAttribute('aria-hidden', 'true');
            source.append(badge);
        }
        const text = sourceInfo.text || '';
        const chars = Array.from(text);
        const matched = Math.min(sourceInfo.matched || 0, chars.length);
        if (matched > 0) source.append(element('span', 'matched', chars.slice(0, matched).join('')));
        source.append(document.createTextNode(chars.slice(matched).join('')));
    }

    // endregion

    // region Entries

    function resultsKey(state) {
        return JSON.stringify([
            compact(state),
            state.message,
            state.installation,
            state.ocrModels,
            state.source,
            (state.kanji && state.kanji.character),
            state.compound,
            (state.results || []).map(r => [r.term.expression, r.term.reading, r.term.alternativeExpressions || []]),
        ]);
    }

    /** A button under a message that opens a screen of the app. */
    function messageLink(label, url) {
        const button = element('button', 'message-link', label);
        button.addEventListener('click', () => ScreenlateBridge.onOpenUrl(url));
        return button;
    }

    function termsKey(state) {
        return JSON.stringify([
            (state && state.noteLanguage),
            (state && state.message),
            (state && state.kanji && state.kanji.character),
            ((state && state.results) || []).map(r => [r.term.expression, r.term.reading]),
        ]);
    }

    function drawResults(state) {
        drawnKey = resultsKey(state);
        content.classList.remove('restore-scroll');
        hideInfo();
        // A menu belongs to the buttons of the entries it was opened from.
        closeMenu();
        const selection = window.getSelection();
        const inAiPanel = Boolean(
            aiPanelState && selection && selection.rangeCount > 0 &&
            aiPanelBody.contains(selection.getRangeAt(0).commonAncestorContainer),
        );
        if (!inAiPanel) clearSelectionCopy();
        if (state.kanji) {
            content.replaceChildren(kanjiView(state.kanji, state.labels || {}));
            return;
        }
        const results = state.results || [];
        if (state.message || results.length === 0) {
            content.replaceChildren(element('div', 'message', state.message || (state.labels && state.labels.noResults) || ''));
            if (state.installation) {
                content.append(messageLink((state.labels && state.labels.installation) || 'Installation status', 'screenlate://installation'));
            }
            if (state.ocrModels) {
                content.append(messageLink((state.labels && state.labels.ocrModels) || 'On-device model', 'screenlate://ocr-models'));
            }
            return;
        }
        rightToLeft = Boolean(state.rightToLeft);
        const fragment = document.createDocumentFragment();
        if (state.compound) fragment.append(element('div', 'compound', state.compound));
        results.forEach((result, index) => fragment.append(entry(result, index, state.labels || {})));
        content.replaceChildren(fragment);
        updateNoteWrite();
        // Layout is known only once the entries are in the document.
        placeDictionaryNames();
        placeInlineOcrWarning(state);
        drawTranslation(state);
        drawAiAction(state);
    }

    function tagNote(chip) {
        const dictionary = tagNotes.get(chip.dataset.dictionary);
        return (dictionary && dictionary.notes.get(chip.dataset.tag)) || '';
    }

    /** A dictionary's tag; a region chip of another language's region shows the label the app gives it. */
    function tagChip(tag, dictionary) {
        const chip = element('span', 'tag', tag);
        chip.dataset.dictionary = dictionary;
        chip.dataset.tag = tag;
        markTag(chip);
        return chip;
    }

    function markTag(chip) {
        const dictionary = tagNotes.get(chip.dataset.dictionary);
        chip.textContent = (dictionary && dictionary.labels.get(chip.dataset.tag)) || chip.dataset.tag;
        chip.classList.toggle('described', Boolean(tagNote(chip)));
    }

    /** Tags inside a definition (Wiktionary's sense tags) take the labels of the dictionary's tag chips. */
    function markContentTags(body, dictionary) {
        body.querySelectorAll('[data-sc-content="tag"]').forEach(tag => {
            tag.dataset.dictionary = dictionary;
            tag.dataset.tag = tag.textContent;
            markContentTag(tag);
        });
    }

    /** A labelled tag loses its title, the tag's name in the dictionary's language, as a labelled chip has no note. */
    function markContentTag(tag) {
        const dictionary = tagNotes.get(tag.dataset.dictionary);
        const label = dictionary && dictionary.labels.get(tag.dataset.tag);
        if (!label) return;
        tag.textContent = label;
        tag.removeAttribute('title');
    }

    /**
     * A tap on a tag with a description opens it in the panel: a dictionary's tag with notes, or a structured-content
     * element whose title says more than its text. Links, images and the dictionary chip keep their own behavior.
     */
    function explainTag(event) {
        const target = event.target instanceof Element ? event.target : event.target.parentElement;
        const chip = target && target.closest('.tag');
        if (chip && content.contains(chip)) {
            const note = tagNote(chip);
            if (note) showInfo(chip.textContent, note);
            return;
        }
        const titled = target && target.closest('.definition-body [title]');
        if (!titled || titled.closest('a, summary, button, .gloss-image-link, .dictionary-name')) return;
        const title = titled.title.trim();
        const text = titled.textContent.trim();
        if (title && title !== text) showInfo(text || title, title);
    }

    function extractTapQuery(text, offset) {
        if (!text || offset < 0 || offset >= text.length) return '';
        const char = text[offset];
        if (PUNCTUATION_OR_SPACE.test(char)) {
            return '';
        }
        const isWordChar = /[\p{L}\p{N}]/u.test(char);
        const isCjk = CJK_CHAR.test(char);
        if (!isWordChar && !isCjk) return '';

        let start = offset;
        if (!isCjk) {
            while (start > 0 && /[\p{L}\p{N}]/u.test(text[start - 1])) {
                start--;
            }
        }
        let end = start;
        const maxScan = isCjk ? MAX_SCAN_CHARS_CJK : MAX_SCAN_CHARS_DEFAULT;
        const maxEnd = Math.min(text.length, start + maxScan);
        while (end < maxEnd) {
            const nextChar = text[end];
            if (PUNCTUATION_OR_SPACE.test(nextChar)) {
                if (end === start) return '';
                break;
            }
            end++;
        }
        return text.slice(start, end).trim();
    }

    function onContentClick(event) {
        const target = event.target instanceof Element ? event.target : event.target.parentElement;
        if (!target) return;
        if (target.closest('.tag') || target.closest('.definition-body [title]')) {
            explainTag(event);
            return;
        }
        if (!tapLookupEnabled) return;
        if (target.closest('button, a, summary, input, select, textarea, .audio-button, .audio-menu, .copy-definition, .dictionary-name, .dictionary-toggle, .frequency')) {
            return;
        }
        const defBody = target.closest('.definition-body, .glossary, .example-sentence');
        if (!defBody || !content.contains(defBody)) return;

        const selection = window.getSelection();
        if (selection && !selection.isCollapsed && selection.toString().trim().length > 0) {
            return;
        }

        let range = null;
        if (document.caretRangeFromPoint) {
            range = document.caretRangeFromPoint(event.clientX, event.clientY);
        } else if (document.caretPositionFromPoint) {
            const pos = document.caretPositionFromPoint(event.clientX, event.clientY);
            if (pos && pos.offsetNode) {
                range = document.createRange();
                range.setStart(pos.offsetNode, pos.offset);
                range.collapse(true);
            }
        }
        if (!range || !range.startContainer) return;

        const textNode = range.startContainer;
        if (textNode.nodeType !== Node.TEXT_NODE) return;
        const text = textNode.textContent || '';
        const offset = range.startOffset;
        if (offset < 0 || offset >= text.length) return;

        const query = extractTapQuery(text, offset);
        if (!query) return;

        if (typeof ScreenlateBridge.onLookupTap === 'function') {
            ScreenlateBridge.onLookupTap(query);
        } else {
            ScreenlateBridge.onLookup(query, '');
        }
    }

    function showOcrError() {
        if (current && current.ocrError) showInfo((current.labels && current.labels.ocrError) || '', current.ocrError);
    }

    /** Without the header, ⚠ goes to the first entry's buttons, before ✕. */
    function placeInlineOcrWarning(state) {
        const actions = content.querySelector('.entry .entry-actions');
        const inline = content.querySelector('.entry-actions > .ocr-warning');
        const wanted = Boolean(state.ocrError) && compact(state) && actions;
        if (!wanted) {
            if (inline) inline.remove();
            syncCompactEntryLayout(actions);
            return;
        }
        if (inline) {
            syncCompactEntryLayout(actions);
            return;
        }
        const button = iconButton('ocr-warning', ICONS.warning, (state.labels && state.labels.ocrError) || '');
        button.classList.add('ocr-warning');
        button.addEventListener('click', showOcrError);
        actions.prepend(button);
        orderInlineButtons(actions);
    }

    /** The AI button, translation button, then ⚠, then ✕ at the start of the first entry's buttons, matching header order. */
    function orderInlineButtons(actions) {
        const first = [
            actions.querySelector(':scope > .action-ai'),
            actions.querySelector(':scope > .action-translate'),
            actions.querySelector(':scope > .ocr-warning'),
        ];
        actions.prepend(...first.filter(Boolean));
        syncCompactEntryLayout(actions);
    }

    /** Marks the first entry head as crowded when compact mode places > 4 buttons alongside the headword. */
    function syncCompactEntryLayout(actions) {
        if (!actions) return;
        const head = actions.parentElement;
        if (!head || !head.classList || !head.classList.contains('entry-head')) return;
        const crowded = document.documentElement.dataset.compact === 'true' && actions.children.length > 4;
        head.classList.toggle('compact-crowded', crowded);
    }

    // endregion

    // region Translation

    /** The translation button on the first view while it has something to translate. */
    function translatable(state) {
        return translationEnabled && history.length === 0 && Boolean(state) && !state.message;
    }

    function drawCopySentence(state) {
        const canCopy = history.length === 0 && Boolean(state && state.sentence && state.sentence.trim()) &&
            !state.message && !compact(state);
        const label = (state && state.labels && state.labels.copySentence) || 'Copy sentence';
        copySentenceButton.hidden = !canCopy;
        copySentenceButton.setAttribute('aria-label', label);
        copySentenceButton.title = label;
    }

    function drawTranslation(state) {
        const shown = translatable(state);
        const pressed = String(shown && translation !== null);
        const label = (state && state.labels && state.labels.translate) || 'Translate';
        const waiting = Boolean(state && state.noteWait);
        translateButton.hidden = !shown || compact(state);
        translateButton.setAttribute('aria-pressed', pressed);
        translateButton.setAttribute('aria-disabled', String(waiting));
        translateButton.setAttribute('aria-label', label);
        translateButton.title = label;
        placeInlineTranslate(state, shown, pressed, label, waiting);
        translationBox.hidden = !shown || translation === null;
        if (translationBox.hidden) {
            translationBox.replaceChildren();
            drawnTranslation = null;
            return;
        }
        // Built again only when it changed: header redraws (OCR status) would lose its scroll and a tap on copy.
        if (translation === drawnTranslation) return;
        drawnTranslation = translation;
        translationBox.dataset.state = translation.state;
        if (translation.state === 'loading') {
            const loading = element('div', 'translation-loading');
            loading.append(element('div', 'spinner'), element('span', null, (state.labels && state.labels.translating) || ''));
            translationBox.replaceChildren(loading);
            return;
        }
        if (translation.state === 'error') {
            translationBox.replaceChildren(element('div', 'translation-error', translation.error));
            return;
        }
        const tools = element('span', 'translation-tools');
        if (translation.service) {
            const serviceBtn = iconButton('translation-service', ICONS.info, translation.service);
            serviceBtn.classList.add('translation-service');
            serviceBtn.title = translation.service;
            serviceBtn.addEventListener('click', () => {
                if (menu && menu.classList.contains('popup-icon-hint') && menuAnchor === serviceBtn) {
                    closeMenu();
                    return;
                }
                showIconHint(serviceBtn, 'translation-service');
            });
            tools.append(serviceBtn);
        }
        if (translation.isAi) {
            const regen = iconButton('regenerate-translation', ICONS.regenerate, labelOf('aiRegenerate', 'Regenerate'));
            regen.title = labelOf('aiRegenerate', 'Regenerate');
            regen.addEventListener('click', () => {
                closeAiPanel(true);
                translationRequests += 1;
                translation = { request: translationRequests, state: 'loading' };
                drawTranslation(current);
                if (typeof ScreenlateBridge.onRegenerateTranslation === 'function') {
                    ScreenlateBridge.onRegenerateTranslation(translationRequests);
                }
            });
            tools.append(regen);
        }
        const copy = iconButton('copy-translation', ICONS.copy, labelOf('copyTranslation'));
        copy.title = labelOf('copyTranslation');
        const copied = translation.sentence ? `${translation.sentence}\n${translation.text}` : translation.text;
        copy.addEventListener('click', () => ScreenlateBridge.onCopy(copied));
        tools.append(copy);
        const text = element('div', 'translation-text');
        text.append(tools, translation.text);
        translationBox.replaceChildren(text);
        if (translation.truncated) {
            translationBox.append(element('div', 'ai-truncated', labelOf('aiTruncated', 'Output was truncated at max token limit')));
        }
    }

    /** Without the header, the translation button goes to the first entry's buttons, before ⚠ and ✕. */
    function placeInlineTranslate(state, shown, pressed, label, waiting) {
        const actions = content.querySelector('.entry .entry-actions');
        let inline = content.querySelector('.entry-actions > .action-translate');
        if (!shown || !compact(state) || !actions) {
            if (inline) inline.remove();
            syncCompactEntryLayout(actions);
            return;
        }
        if (!inline) {
            inline = iconButton('translate', ICONS.translate, label);
            onTapOrHold(inline, held => {
                if (held) requestTranslationMenu(inline);
                else toggleTranslation();
            });
            actions.prepend(inline);
            orderInlineButtons(actions);
        }
        inline.setAttribute('aria-pressed', pressed);
        inline.setAttribute('aria-disabled', String(Boolean(waiting)));
        inline.title = label;
    }

    function clearTranslation() {
        if (translation !== null && translation.state === 'loading' &&
            typeof ScreenlateBridge.onCancelTranslation === 'function') {
            ScreenlateBridge.onCancelTranslation();
        }
        translation = null;
    }

    function toggleTranslation() {
        if (translation !== null) {
            clearTranslation();
        } else {
            if (current && current.noteWait) {
                ScreenlateBridge.onNoteWaiting();
                return;
            }
            closeAiPanel(true);
            translationRequests += 1;
            translation = { request: translationRequests, state: 'loading' };
            ScreenlateBridge.onTranslate(translationRequests);
        }
        drawTranslation(current);
    }

    /** { enabled }: whether the translation button shows. */
    function setTranslation(config) {
        translationEnabled = Boolean(config && config.enabled);
        if (!translationEnabled) clearTranslation();
        if (current) drawTranslation(current);
    }

    function clearTranslationForRequest(request) {
        if (translation !== null && translation.request === request) {
            translation = null;
            if (current) drawTranslation(current);
        }
    }

    /**
     * The answer to onTranslate(request): { text, service, sentence } or { error }; an answer to an older request is
     * dropped. The copy button copies the sentence and the translation on two lines.
     */
    function showTranslation(request, result) {
        if (translation === null || translation.request !== request) return;
        translation = result && result.error
            ? { request, state: 'error', error: result.error }
            : {
                request,
                state: 'done',
                text: (result && result.text) || '',
                service: (result && result.service) || '',
                sentence: (result && result.sentence) || '',
                isAi: Boolean(result && result.isAi),
                truncated: Boolean(result && result.truncated),
            };
        if (history.length === 0) drawTranslation(current);
    }

    // endregion

    // region AI actions & panel

    function aiAvailable(state) {
        return aiScenarios.length > 0 && history.length === 0 && Boolean(state) && !state.message;
    }

    function aiContextKey(state) {
        if (!state) return '';
        const src = state.source || {};
        const chars = Array.from(src.text || '');
        const matched = Math.min(src.matched || 0, chars.length);
        const word = matched > 0 ? chars.slice(0, matched).join('') : (src.text || '');
        return JSON.stringify([word, state.sentence || '']);
    }

    function drawAiAction(state) {
        const shown = aiAvailable(state);
        const pressed = String(shown && aiPanelState !== null);
        const label = (state && state.labels && state.labels.ai) || 'AI';
        const waiting = Boolean(state && state.noteWait);
        aiButton.hidden = !shown || compact(state);
        aiButton.setAttribute('aria-pressed', pressed);
        aiButton.setAttribute('aria-disabled', String(waiting));
        aiButton.setAttribute('aria-label', label);
        aiButton.title = label;
        placeInlineAi(state, shown, pressed, label, waiting);
    }

    function placeInlineAi(state, shown, pressed, label, waiting) {
        const actionsEl = content.querySelector('.entry .entry-actions');
        let inline = content.querySelector('.entry-actions > .action-ai');
        if (!shown || !compact(state) || !actionsEl) {
            if (inline) inline.remove();
            syncCompactEntryLayout(actionsEl);
            return;
        }
        if (!inline) {
            inline = iconButton('ai', ICONS.ai, label);
            inline.addEventListener('click', () => toggleAiMenu(inline));
            actionsEl.prepend(inline);
            orderInlineButtons(actionsEl);
        }
        inline.setAttribute('aria-pressed', pressed);
        inline.setAttribute('aria-disabled', String(Boolean(waiting)));
        inline.title = label;
    }

    function toggleAiMenu(anchor) {
        if (menu && menu.classList.contains('ai-menu')) {
            closeMenu();
            return;
        }
        if (current && current.noteWait) {
            ScreenlateBridge.onNoteWaiting();
            return;
        }
        if (!aiScenarios.length) return;
        closeMenu();
        menu = element('div', 'menu add-menu ai-menu');
        menuAnchor = anchor;
        const scroll = element('div', 'add-menu-scroll');
        const cue = element('div', 'add-menu-scroll-cue');
        cue.setAttribute('aria-hidden', 'true');
        const syncCue = () => {
            cue.hidden = scroll.scrollHeight - scroll.clientHeight - scroll.scrollTop <= 1;
        };
        scroll.addEventListener('scroll', syncCue, { passive: true });
        const list = element('div', 'add-menu-actions');
        for (const scenario of aiScenarios) {
            const row = element('button', 'menu-item ai-menu-row');
            row.type = 'button';
            row.dataset.scenarioId = scenario.id;
            if (scenario.targetKind) row.dataset.targetKind = scenario.targetKind;
            const textCol = element('span', 'ai-menu-text');
            const titleSpan = element('span', 'menu-label', scenario.title);
            titleSpan.dir = 'auto';
            textCol.append(titleSpan);
            if (scenario.targetLabel) {
                const detailSpan = element('span', 'menu-detail', scenario.targetLabel);
                detailSpan.dir = 'auto';
                textCol.append(detailSpan);
            }
            row.append(textCol);
            if (scenario.targetKind) {
                const trail = element('span', 'ai-menu-target');
                trail.setAttribute('aria-hidden', 'true');
                if (scenario.targetKind === 'app') {
                    if (scenario.iconDataUri && scenario.iconDataUri.startsWith('data:image/png;base64,')) {
                        const img = document.createElement('img');
                        img.className = 'ai-menu-app-icon';
                        img.src = scenario.iconDataUri;
                        img.alt = '';
                        trail.append(img);
                    }
                    const extIcon = element('span', 'ai-menu-badge-icon');
                    extIcon.innerHTML = ICONS.externalOpen;
                    trail.append(extIcon);
                } else if (scenario.targetKind === 'share') {
                    const extIcon = element('span', 'ai-menu-badge-icon');
                    extIcon.innerHTML = ICONS.externalOpen;
                    trail.append(extIcon);
                } else if (scenario.targetKind === 'copy') {
                    const copyIcon = element('span', 'ai-menu-badge-icon');
                    copyIcon.innerHTML = ICONS.copy;
                    trail.append(copyIcon);
                }
                row.append(trail);
            }
            onTapOrHold(row, held => {
                if (held) {
                    if (typeof ScreenlateBridge.onAiCopyPrompt === 'function') {
                        ScreenlateBridge.onAiCopyPrompt(scenario.id);
                    }
                    return;
                }
                closeMenu(true);
                // Swallow the delayed synthetic click that Android WebView dispatches after pointerup on the now-exposed layer.
                armMenuDismissShield(false);
                if (scenario.targetKind) {
                    const req = ++aiRequestId;
                    if (typeof ScreenlateBridge.onAiRun === 'function') {
                        ScreenlateBridge.onAiRun(req, scenario.id, false);
                    }
                } else {
                    runAiScenario(scenario, false);
                }
            });
            list.append(row);
        }
        scroll.append(list);
        menu.append(scroll, cue);
        document.body.append(menu);
        positionMenu(anchor);
        syncCue();
    }

    function setAiScenarios(list) {
        aiScenarios = Array.isArray(list) ? list : [];
        if (aiScenarios.length === 0 && menu && menu.classList.contains('ai-menu')) {
            closeMenu();
        }
        if (current) drawAiAction(current);
        if (aiPanelState) renderAiPanel();
    }

    function runAiScenario(scenario, forceRefresh) {
        hideInfo();
        if (translation !== null) {
            clearTranslation();
            if (current) drawTranslation(current);
        }
        const req = ++aiRequestId;
        const keepPrev = Boolean(forceRefresh && aiPanelState && aiPanelState.scenarioId === scenario.id && aiPanelState.text);
        const prevText = keepPrev ? aiPanelState.text : '';
        const prevTruncated = keepPrev ? Boolean(aiPanelState.truncated) : false;
        const prevExpanded = aiPanelState ? Boolean(aiPanelState.expanded) : false;
        const prevSavedScroll = aiPanelState ? aiPanelState.savedScrollTop : null;
        const prevRenderedContextKey = keepPrev && aiPanelState ? aiPanelState.renderedContextKey : null;
        const currentKey = aiContextKey(current);
        aiPanelState = {
            requestId: req,
            scenarioId: scenario.id,
            title: scenario.title,
            contextKey: currentKey,
            renderedContextKey: prevRenderedContextKey || currentKey,
            loading: true,
            regenerating: keepPrev,
            sentenceStale: false,
            text: prevText,
            renderedText: keepPrev && aiPanelState ? aiPanelState.renderedText : null,
            truncated: prevTruncated,
            error: '',
            expanded: prevExpanded,
            savedScrollTop: prevSavedScroll,
        };
        renderAiPanel();
        if (current) drawAiAction(current);
        if (typeof ScreenlateBridge.onAiRun === 'function') {
            ScreenlateBridge.onAiRun(req, scenario.id, Boolean(forceRefresh));
        }
    }

    function renderAiPanel() {
        if (!aiPanelState) {
            card.classList.remove('ai-panel-expanded');
            aiPanel.hidden = true;
            return;
        }
        aiPanel.hidden = false;
        aiPanelTitle.textContent = aiPanelState.title || '';
        aiPanelTitle.dir = 'auto';

        const hasText = Boolean(aiPanelState.text);
        const scenarioAvailable = aiScenarios.some(s => s.id === aiPanelState.scenarioId);
        aiPanelCopy.hidden = !hasText;
        aiPanelCopy.setAttribute('aria-label', labelOf('copy', 'Copy'));
        aiPanelCopy.title = labelOf('copy', 'Copy');

        aiPanelRegenerate.hidden = (!hasText && !aiPanelState.error) || !scenarioAvailable;
        aiPanelRegenerate.disabled = Boolean(aiPanelState.loading) || !scenarioAvailable;
        aiPanelRegenerate.setAttribute('aria-label', labelOf('aiRegenerate', 'Regenerate'));
        aiPanelRegenerate.title = labelOf('aiRegenerate', 'Regenerate');

        const expandLabel = aiPanelState.expanded ? labelOf('aiCollapse', 'Collapse') : labelOf('aiExpand', 'Expand');
        aiPanelExpand.innerHTML = aiPanelState.expanded ? ICONS.collapse : ICONS.expand;
        aiPanelExpand.setAttribute('aria-label', expandLabel);
        aiPanelExpand.title = expandLabel;

        aiPanelClose.setAttribute('aria-label', labelOf('close', 'Close'));
        aiPanelClose.title = labelOf('close', 'Close');

        aiPanelLoading.hidden = !aiPanelState.loading;
        aiPanelLoadingText.textContent = labelOf('aiLoading', 'Generating…');
        aiPanelCancel.textContent = labelOf('aiCancel', 'Cancel');
        aiPanelCancelNote.textContent = labelOf('aiCancelNote', '');
        aiPanelCancelNote.hidden = !aiPanelCancelNote.textContent;

        aiPanelBody.classList.toggle('regenerating', Boolean(aiPanelState.loading && aiPanelState.regenerating));

        if (aiPanelState.error) {
            aiPanelError.textContent = aiPanelState.error;
            aiPanelError.hidden = false;
        } else {
            aiPanelError.textContent = '';
            aiPanelError.hidden = true;
        }

        if (aiPanelStale) {
            const staleMismatch = Boolean(
                aiPanelState.renderedContextKey && aiPanelState.contextKey !== aiPanelState.renderedContextKey,
            );
            const showStale = (Boolean(aiPanelState.sentenceStale) || staleMismatch) && !aiPanelState.loading && hasText;
            aiPanelStale.hidden = !showStale;
            if (showStale) {
                if (aiPanelStaleText) aiPanelStaleText.textContent = labelOf('aiSentenceChanged', 'Sentence changed');
                if (aiPanelStaleRefresh) {
                    aiPanelStaleRefresh.textContent = labelOf('aiRegenerate', 'Regenerate');
                    aiPanelStaleRefresh.hidden = !scenarioAvailable;
                }
            }
        }

        if (hasText) {
            if (aiPanelState.renderedText !== aiPanelState.text) {
                if (window.AiMarkdown && typeof window.AiMarkdown.render === 'function') {
                    window.AiMarkdown.render(aiPanelContent, aiPanelState.text);
                } else {
                    aiPanelContent.textContent = aiPanelState.text;
                }
                aiPanelState.renderedText = aiPanelState.text;
            }
            aiPanelContent.hidden = false;
        } else {
            if (aiPanelState.renderedText !== null) {
                aiPanelContent.replaceChildren();
                aiPanelState.renderedText = null;
            }
            aiPanelContent.hidden = true;
        }

        if (hasText && aiPanelState.truncated) {
            aiPanelTruncated.textContent = labelOf('aiTruncated', 'Output was truncated at max token limit');
            aiPanelTruncated.hidden = false;
        } else {
            aiPanelTruncated.textContent = '';
            aiPanelTruncated.hidden = true;
        }
    }

    function showAiResult(requestId, text, truncated, fromCache) {
        void fromCache;
        if (!aiPanelState || aiPanelState.requestId !== requestId || aiPanelState.contextKey !== aiContextKey(current)) {
            return;
        }
        aiPanelState.loading = false;
        aiPanelState.regenerating = false;
        aiPanelState.renderedContextKey = aiPanelState.contextKey;
        aiPanelState.sentenceStale = false;
        aiPanelState.text = text || '';
        aiPanelState.truncated = Boolean(truncated);
        aiPanelState.error = '';
        renderAiPanel();
        aiPanelBody.scrollTop = 0;
    }

    function showAiError(requestId, message) {
        if (!aiPanelState || aiPanelState.requestId !== requestId || aiPanelState.contextKey !== aiContextKey(current)) {
            return;
        }
        aiPanelState.loading = false;
        aiPanelState.regenerating = false;
        aiPanelState.sentenceStale = Boolean(
            aiPanelState.renderedContextKey && aiPanelState.contextKey !== aiPanelState.renderedContextKey,
        );
        aiPanelState.error = message || '';
        renderAiPanel();
    }

    function cancelAiRequest() {
        if (!aiPanelState || !aiPanelState.loading) return;
        const req = aiPanelState.requestId;
        aiRequestId += 1;
        if (typeof ScreenlateBridge.onAiCancel === 'function') {
            ScreenlateBridge.onAiCancel(req);
        }
        if (aiPanelState.text) {
            aiPanelState.loading = false;
            aiPanelState.regenerating = false;
            aiPanelState.sentenceStale = Boolean(
                aiPanelState.renderedContextKey && aiPanelState.contextKey !== aiPanelState.renderedContextKey,
            );
            aiPanelState.requestId = 0;
            renderAiPanel();
        } else {
            closeAiPanel(false);
        }
    }

    function toggleAiPanelExpand() {
        if (!aiPanelState) return;
        if (!aiPanelState.expanded) {
            aiPanelState.savedScrollTop = content.scrollTop;
            aiPanelState.expanded = true;
            card.classList.add('ai-panel-expanded');
        } else {
            aiPanelState.expanded = false;
            card.classList.remove('ai-panel-expanded');
            if (aiPanelState.savedScrollTop !== null) {
                content.classList.toggle('restore-scroll', aiPanelState.savedScrollTop > 0);
                content.scrollTop = aiPanelState.savedScrollTop;
                aiPanelState.savedScrollTop = null;
            }
        }
        renderAiPanel();
    }

    function closeAiPanel(notifyCancel) {
        if (!aiPanelState) return;
        const shouldNotify = notifyCancel !== false;
        if (shouldNotify && aiPanelState.loading && typeof ScreenlateBridge.onAiCancel === 'function') {
            ScreenlateBridge.onAiCancel(aiPanelState.requestId);
        }
        aiRequestId += 1;
        const wasExpanded = Boolean(aiPanelState.expanded);
        const savedScroll = aiPanelState.savedScrollTop;
        aiPanelState = null;
        card.classList.remove('ai-panel-expanded');
        aiPanel.hidden = true;
        aiPanelContent.replaceChildren();
        aiPanelBody.classList.remove('regenerating');
        clearSelectionCopy();
        if (wasExpanded && savedScroll !== null) {
            content.classList.toggle('restore-scroll', savedScroll > 0);
            content.scrollTop = savedScroll;
        }
        if (current) drawAiAction(current);
    }

    // endregion

    /** A script's tag picks the glyph forms of the language's fonts (zh-Hans, zh-Hant); without one the page's applies. */
    function setLang(node, lang) {
        if (lang) node.lang = lang;
        else node.removeAttribute('lang');
    }

    /** 'rtl', 'auto', or '' for the page's own direction. */
    function setDirection(node, dir) {
        if (dir) node.dir = dir;
        else node.removeAttribute('dir');
    }

    function entry(result, index, labels) {
        const term = result.term;
        const article = element('article', 'entry');
        article.dataset.index = String(index);
        setLang(article, result.lang);

        const head = element('div', 'entry-head');
        const expression = element('span', 'expression');
        const lang = result.lang || document.documentElement.lang;
        const segments = HeadwordReading.segments(lang, term.expression, term.reading);
        if (segments || renderer) {
            if (segments) drawSegments(expression, segments);
            else renderer.furigana(expression, term.expression, term.reading, 'kanji-char');
            expression.addEventListener('click', event => {
                const target = event.target.closest('.kanji-char');
                if (target) ScreenlateBridge.onKanji(target.textContent);
            });
        } else {
            expression.textContent = term.reading && term.reading !== term.expression
                ? `${term.expression}【${term.reading}】`
                : term.expression;
        }
        const category = firstPitchCategory(term);
        if (category) expression.dataset.pitchCategory = category;
        if (rightToLeft) expression.dir = 'rtl';
        head.append(expression);
        const after = HeadwordReading.after(lang, term.expression, term.reading);
        if (after) {
            const reading = element('span', 'reading-after', after);
            reading.dir = 'ltr';
            head.append(reading);
        }
        const alts = term.alternativeExpressions || [];
        if (alts.length) {
            const sep = !lang || lang.startsWith('ja') ? '・'
                : (lang.startsWith('zh') || lang.startsWith('yue')) ? '、'
                : ' · ';
            const altSpan = element('span', 'alt-expressions', alts.join(sep));
            if (rightToLeft) altSpan.dir = 'rtl';
            head.append(altSpan);
        }
        if (result.fallbackLanguage) {
            head.append(element('span', 'tag fallback-language', labels[`language_${result.fallbackLanguage}`] || result.fallbackLanguage));
        }
        const links = entryExternalLinks(result);
        const details = entryInfo(result, labels, links.length > 1 ? links : null);
        if (details) head.append(details);
        const buttons = actionButtons(result, index, links.length === 1 ? links[0] : null);
        if (buttons) {
            head.append(buttons);
            if (index === 0) syncCompactEntryLayout(buttons);
        }
        article.append(head);

        const glossary = element('div', 'yomitan-glossary');
        for (const [dictionary, glossaries] of groupByDictionary(term.glossaries || [])) {
            glossary.append(dictionarySection(dictionary, glossaries));
        }
        article.append(glossary);
        return article;
    }

    /** Ruby from HeadwordReading: characters tappable like kanji, syllables marked with their tone. */
    function drawSegments(parent, segments) {
        for (const [text, parts] of segments) {
            const target = parts ? document.createElement('ruby') : parent;
            // The text between such characters stays one node, so that joined scripts (Arabic) shape across it.
            for (const piece of text.split(HAN_PIECES).filter(Boolean)) {
                target.append(HAN_CHARACTER.test(piece) ? element('span', 'kanji-char', piece) : piece);
            }
            if (!parts) continue;
            const rt = document.createElement('rt');
            rt.append(...syllableNodes(parts));
            target.append(rt);
            parent.append(target);
        }
    }

    /** Syllables as spans with data-tone for the tone colors, the text between them as it is. */
    function syllableNodes(parts) {
        return parts.map(part => {
            if (!part.tone) return part.text;
            const span = element('span', 'syllable', part.text);
            span.dataset.tone = String(part.tone);
            return span;
        });
    }

    function entryExternalLinks(result) {
        const entryLang = result.fallbackLanguage || result.lang;
        const hasJp = externalLinks.hasJapaneseLinks;
        const isJapanese = entryLang
            ? entryLang === 'ja'
            : (hasJp !== undefined ? Boolean(hasJp) : (document.documentElement.lang || 'ja') === 'ja');
        const expr = encodeURIComponent(result.term.expression);
        const links = [];
        if (externalLinks.googleImages) {
            const dom = externalLinks.googleDomain || 'www.google.com';
            const lang = result.lang || document.documentElement.lang || '';
            const hl = (dom === 'www.google.com' && lang && lang !== 'en') ? `&hl=${encodeURIComponent(lang)}` : '';
            links.push({
                id: 'google-images',
                icon: ICONS.googleImages,
                label: labelOf('externalGoogleImages', 'Google Images'),
                url: `https://${dom}/search?q=${expr}&tbm=isch${hl}`,
            });
        }
        if (isJapanese) {
            if (externalLinks.jpdb) {
                links.push({
                    id: 'jpdb',
                    icon: ICONS.jpdb,
                    label: labelOf('externalJpdb', 'JPDB'),
                    url: `https://jpdb.io/search?q=${expr}`,
                });
            }
            if (externalLinks.nadeshiko) {
                links.push({
                    id: 'nadeshiko',
                    icon: ICONS.nadeshiko,
                    label: labelOf('externalNadeshiko', 'Nadeshiko'),
                    url: `https://nadeshiko.co/search/sentence?query=${expr}`,
                });
            }
            if (externalLinks.immersionKit) {
                links.push({
                    id: 'immersion-kit',
                    icon: ICONS.immersionKit,
                    label: labelOf('externalImmersionKit', 'Immersion Kit'),
                    url: `https://www.immersionkit.com/dictionary?keyword=${expr}`,
                });
            }
        }
        return links;
    }

    function makeExternalLinkButton(link) {
        const ext = iconButton(link.id, link.icon, link.label);
        ext.classList.add('action-external');
        ext.dataset.external = link.id;
        ext.addEventListener('click', () => ScreenlateBridge.onOpenUrl(link.url));
        return ext;
    }

    function actionButtons(result, index, singleLink) {
        const container = element('div', 'entry-actions');
        if (index === 0 && document.documentElement.dataset.compact === 'true') {
            const close = iconButton('close', ICONS.close, labelOf('close'));
            close.addEventListener('click', () => ScreenlateBridge.onClose());
            container.append(close);
        }
        if (singleLink) {
            container.append(makeExternalLinkButton(singleLink));
        }
        const copy = iconButton('copy', ICONS.copy, labelOf('copy'));
        copy.addEventListener('click', () => ScreenlateBridge.onCopy(result.term.expression));
        container.append(copy);
        const expression = result.term.expression;
        const reading = result.term.reading || '';
        if (actions.audio) {
            const play = iconButton('play', ICONS.audio, labelOf('playAudio'));
            play.dataset.index = String(index);
            const playAudio = () => ScreenlateBridge.onPlayAudio(index, expression, reading);
            onTapOrHold(play, held => {
                if (held) requestAudioMenu(play, expression, reading, playAudio);
                else playAudio();
            });
            container.append(play);
        }
        if (actions.ankiProblem) {
            const add = iconButton('add', ICONS.add, actions.ankiProblem);
            add.classList.add('unavailable');
            add.addEventListener('click', () => toggleNoteProblem(container));
            container.append(add);
        } else if (actions.anki) {
            const add = iconButton('add', ICONS.add, labelOf(defaultScreenshot() ? 'addNoteScreenshot' : 'addNote'));
            add.dataset.index = String(index);
            // Tapping the button clears the WebView text selection before pointerup; capture it on press.
            let pressedSelection = '';
            add.addEventListener('pointerdown', () => {
                pressedSelection = selectedText(true);
            });
            let preparedRequest = null;
            const prepareNote = () => {
                const request = noteSession + ':' + (++noteRequest);
                const selection = selectedText(true) || pressedSelection;
                pressedSelection = '';
                const data = NoteData.build(result, noteContext(selection), noteConfig.markers, true);
                data.lookupSentence = (current && current.sentence) || '';
                data.noteLanguage = (current && current.noteLanguage) || null;
                data.matchedText = result.matched || '';
                data.hasDeinflectionTrace = Array.isArray(result.trace) && result.trace.length > 0;
                add.dataset.noteRequest = request;
                ScreenlateBridge.onPrepareNote(
                    request, index, JSON.stringify(data), (current && current.noteSourceId) || null, noteConfig.revision || null,
                );
                return request;
            };
            const dismissPrepared = () => {
                if (preparedRequest !== null) ScreenlateBridge.onDismissPreparedNote(preparedRequest);
                preparedRequest = null;
            };
            const openNote = () => ScreenlateBridge.onOpenNote(index);
            const openAddMenu = (state, hasPicture, hasAudio) => {
                if (current && current.noteWait) { ScreenlateBridge.onNoteWaiting(); return; }
                closeMenu();
                preparedRequest = prepareNote();
                const request = preparedRequest;
                const commit = (withScreenshot, force, withAudio) => {
                    if (preparedRequest !== request) return;
                    addNote(withScreenshot, force, withAudio);
                };
                const openInAnki = () => {
                    if (preparedRequest !== request) return;
                    openNote();
                    dismissPrepared();
                };
                showAddMenu(add, {
                    request,
                    state,
                    hasPicture,
                    hasAudio,
                    offerPictureFieldSetup: noteConfig.offerPictureFieldSetup,
                    offerAudioFieldSetup: noteConfig.offerAudioFieldSetup,
                    initialPicture: defaultScreenshot(),
                    initialAudio: Boolean(noteConfig.editorByDefault),
                    onCommit: commit,
                    onOpenInAnki: openInAnki,
                    onDismiss: dismissPrepared,
                });
            };
            const addNote = (withScreenshot, force, withAudio) => {
                if (current && current.noteWait) {
                    dismissPrepared();
                    ScreenlateBridge.onNoteWaiting();
                    return;
                }
                add.setAttribute('data-note-preparing', '');
                const request = preparedRequest !== null ? preparedRequest : prepareNote();
                preparedRequest = null;
                ScreenlateBridge.onCommitPreparedNote(request, withScreenshot, force,
                    typeof withAudio === 'boolean' ? (withAudio ? 1 : 0) : -1);
            };
            onTapOrHold(add, held => {
                const state = add.dataset.state;
                if (add.hasAttribute('data-note-writing')) { ScreenlateBridge.onNoteWaiting(); return; }
                if (add.hasAttribute('data-note-preparing')) return;
                const screenshotByDefault = defaultScreenshot();
                const hasAudio = Boolean(noteConfig.sentenceAudioEligible);
                const hasPicture = screenshotAvailable();
                if (state === 'added' || state === 'open') {
                    if (!held) openNote();
                    else openAddMenu(state, hasPicture, hasAudio);
                    return;
                }
                if (state === 'duplicate_naminori_exists') {
                    if (!held) addNote(screenshotByDefault, false);
                    else openAddMenu(state, hasPicture, hasAudio);
                    return;
                }
                if (state === 'duplicate_new' || state === 'duplicate_overwrite' || state === 'duplicate_other_deck') {
                    if (!held) addNote(screenshotByDefault, false);
                    else openAddMenu(state, hasPicture, hasAudio);
                    return;
                }
                if (!held) {
                    addNote(screenshotByDefault, false);
                } else if (state === 'duplicate_checking' || state === 'duplicate_error') {
                    openAddMenu(state, hasPicture, hasAudio);
                } else if (!hasPicture && !hasAudio && !noteConfig.offerPictureFieldSetup && !noteConfig.offerAudioFieldSetup) {
                    showIconHint(add);
                } else {
                    openAddMenu(state || '', hasPicture, hasAudio);
                }
            });
            container.append(add);
        }
        return container;
    }

    /** The reason why ➕ is grey, with a button that opens the app, below the entry's buttons. */
    function toggleNoteProblem(container) {
        const head = container.parentElement;
        const next = head.nextElementSibling;
        if (next && next.classList.contains('note-problem')) {
            next.remove();
            return;
        }
        const box = element('div', 'note-problem');
        box.append(element('span', null, actions.ankiProblem));
        const open = element('button', 'note-problem-open', labelOf('openApp'));
        open.addEventListener('click', () => ScreenlateBridge.onOpenApp());
        box.append(open);
        head.after(box);
    }

    function noteContext(selection = '') {
        return {
            styles,
            frequencyModes,
            query: (current && current.source && current.source.text) || '',
            selection,
            pronunciationColors: Boolean(noteConfig.pronunciationColorsInAnki),
        };
    }

    // region Menu

    function positionMenu(anchor) {
        const rect = anchor.getBoundingClientRect();
        const height = menu.offsetHeight;
        const width = menu.offsetWidth;
        const below = rect.bottom + 4 + height <= window.innerHeight;
        menu.style.top = `${Math.max(4, below ? rect.bottom + 4 : rect.top - 4 - height)}px`;
        menu.style.left = `${Math.max(4, Math.min(rect.right - width, window.innerWidth - width - 4))}px`;
    }

    /** A small menu under (or above) [anchor]; items: [{ label, detail?, action?, disabled? }]. */
    function showMenu(anchor, items, onDismiss = null) {
        closeMenu();
        menu = element('div', 'menu');
        menuAnchor = anchor;
        menuDismiss = onDismiss;
        for (const item of items) {
            const row = element('button', item.external ? 'menu-item ai-menu-row' : 'menu-item');
            if (item.external) {
                const textCol = element('span', 'ai-menu-text');
                textCol.append(element('span', 'menu-label', item.label));
                if (item.detail) textCol.append(element('span', 'menu-detail', item.detail));
                row.append(textCol);
                const trail = element('span', 'ai-menu-target');
                trail.setAttribute('aria-hidden', 'true');
                if (item.iconDataUri && item.iconDataUri.startsWith('data:image/png;base64,')) {
                    const img = document.createElement('img');
                    img.className = 'ai-menu-app-icon';
                    img.src = item.iconDataUri;
                    img.alt = '';
                    trail.append(img);
                }
                const extIcon = element('span', 'ai-menu-badge-icon');
                extIcon.innerHTML = ICONS.externalOpen;
                trail.append(extIcon);
                row.append(trail);
            } else {
                row.append(element('span', 'menu-label', item.label));
                if (item.detail) row.append(element('span', 'menu-detail', item.detail));
            }
            if (item.disabled || !item.action) {
                row.disabled = true;
            } else {
                row.addEventListener('click', event => {
                    event.stopPropagation();
                    closeMenu(true);
                    item.action();
                });
            }
            menu.append(row);
        }
        document.body.append(menu);
        positionMenu(anchor);
    }

    /** Variant C attachment menu for holding ➕: one-off toggle chips, explicit Save as default, and action buttons. */
    function showAddMenu(anchor, options) {
        closeMenu();
        const configRevision = noteConfig.revision;
        menu = element('div', 'menu add-menu');
        menuAnchor = anchor;
        const scroll = element('div', 'add-menu-scroll');
        const cue = element('div', 'add-menu-scroll-cue');
        cue.setAttribute('aria-hidden', 'true');
        const syncCue = () => {
            cue.hidden = scroll.scrollHeight - scroll.clientHeight - scroll.scrollTop <= 1;
        };
        scroll.addEventListener('scroll', syncCue, { passive: true });
        menu.dataset.noteRequest = options.request;
        menuDismiss = options.onDismiss;

        let pic = Boolean(options.initialPicture);
        let audio = Boolean(options.initialAudio);
        let savedPic = pic;
        let savedAudio = audio;

        if (options.hasPicture || options.hasAudio || options.offerPictureFieldSetup || options.offerAudioFieldSetup) {
            const header = element('div', 'add-menu-header');
            const chips = element('div', 'add-menu-chips');
            const makeChip = (kind, icon, labelText, initial, onToggle) => {
                const chip = element('button', 'add-menu-chip');
                chip.type = 'button';
                chip.dataset.attachment = kind;
                chip.innerHTML = icon;
                chip.append(element('span', 'add-menu-chip-label', labelText));
                const checkWrap = element('span', 'add-menu-chip-check');
                checkWrap.innerHTML = ICONS.check;
                chip.append(checkWrap);
                const sync = active => {
                    chip.classList.toggle('active', active);
                    chip.setAttribute('aria-pressed', String(active));
                };
                sync(initial);
                chip.addEventListener('click', event => {
                    event.stopPropagation();
                    const next = onToggle();
                    sync(next);
                    syncDefaultButton();
                });
                return chip;
            };
            const saveDefault = element('button', 'add-menu-default', labelOf('saveAsDefault'));
            saveDefault.type = 'button';
            const syncDefaultButton = () => {
                const changed = (options.hasPicture && pic !== savedPic) || (options.hasAudio && audio !== savedAudio);
                saveDefault.disabled = !changed;
                saveDefault.classList.toggle('changed', changed);
            };
            if (options.hasPicture) {
                chips.append(makeChip('picture', ICONS.picture, labelOf('attachPicture'), pic, () => {
                    pic = !pic;
                    return pic;
                }));
            }
            if (options.hasAudio) {
                chips.append(makeChip('audio', ICONS.waveform, labelOf('attachAudio'), audio, () => {
                    audio = !audio;
                    return audio;
                }));
            }
            const setupSuffix = noteConfig.targetKind === 'naminori'
                ? labelOf('enableInNaminori', 'Enable in Naminori')
                : labelOf('setUpAttachmentField', 'Set up Anki field');
            const setupChip = (icon, label) => {
                const chip = element('button', 'add-menu-chip add-menu-setup');
                chip.type = 'button';
                chip.innerHTML = icon;
                chip.append(element('span', 'add-menu-chip-label', `${label} · ${setupSuffix}`));
                chip.addEventListener('click', event => {
                    event.stopPropagation();
                    closeMenu();
                    ScreenlateBridge.onOpenApp();
                });
                chips.append(chip);
            };
            if (options.offerPictureFieldSetup) setupChip(ICONS.picture, labelOf('attachPicture'));
            if (options.offerAudioFieldSetup) setupChip(ICONS.waveform, labelOf('attachAudio'));
            saveDefault.addEventListener('click', event => {
                event.stopPropagation();
                if (saveDefault.disabled || configRevision !== noteConfig.revision) return;
                const nextPic = options.hasPicture ? (pic ? 1 : 0) : -1;
                const nextAudio = options.hasAudio ? (audio ? 1 : 0) : -1;
                if (options.hasPicture) {
                    savedPic = pic;
                    noteConfig.screenshotByDefault = pic;
                }
                if (options.hasAudio) {
                    savedAudio = audio;
                    noteConfig.editorByDefault = audio;
                }
                syncDefaultButton();
                refreshAddButtonLabels();
                if (ScreenlateBridge.onSaveNoteDefaults) {
                    ScreenlateBridge.onSaveNoteDefaults(nextPic, nextAudio, configRevision || null);
                }
            });
            syncDefaultButton();
            header.append(chips);
            if (options.hasPicture || options.hasAudio) header.append(saveDefault);
            scroll.append(header, element('div', 'add-menu-divider'));
        }

        const commitSelected = force => options.onCommit(
            options.hasPicture && pic,
            force,
            options.hasAudio ? audio : undefined,
        );
        const choices = element('div');
        let shownState;
        const renderChoices = state => {
            if (state === shownState) return;
            shownState = state;
            choices.replaceChildren();
            const checking = state === 'duplicate_checking';
            const statusKey = checking ? 'duplicateChecking' : state === 'duplicate_error' ? 'duplicateCheckFailed' : null;
            if (statusKey) {
                const note = element('div', 'add-menu-status', labelOf(statusKey));
                if (!checking) note.dataset.status = 'error';
                choices.append(note, element('div', 'add-menu-divider'));
            }

            const actionsContainer = element('div', 'add-menu-actions');
            const addAction = (label, action, primary = false) => {
                const row = element('button', primary ? 'menu-item add-menu-primary' : 'menu-item');
                row.type = 'button';
                row.disabled = checking;
                row.append(element('span', 'menu-label', labelOf(label)));
                row.addEventListener('click', event => {
                    if (checking || !row.isConnected) return;
                    event.stopPropagation();
                    closeMenu(true);
                    action();
                });
                actionsContainer.append(row);
            };
            const addNew = () => commitSelected(true);
            const add = () => commitSelected(false);
            if (noteConfig.targetKind === 'naminori') {
                if (state === 'duplicate_naminori_exists' || state === 'added' || state === 'open') {
                    addAction('addExample', add, true);
                } else {
                    addAction('addNoteAction', add, true);
                }
            } else if (state === 'added' || state === 'open') {
                addAction('openInAnki', options.onOpenInAnki, true);
                addAction('addAnyway', addNew);
            } else if (state === 'duplicate_new' || state === 'duplicate_other_deck') {
                addAction('addNoteAction', add, true);
                addAction(state === 'duplicate_other_deck' ? 'openInOtherDeck' : 'openInAnki', options.onOpenInAnki);
            } else if (state === 'duplicate_overwrite') {
                addAction('updateNoteAction', add, true);
                addAction('addAsNew', addNew);
                addAction('openInAnki', options.onOpenInAnki);
            } else {
                addAction('addNoteAction', add, true);
            }
            choices.append(actionsContainer);
        };
        renderChoices(options.state);
        updateAddMenu = (button, state) => {
            if (button !== anchor || state === shownState) return;
            renderChoices(state);
            positionMenu(anchor);
            syncCue();
        };
        scroll.append(choices);
        menu.append(scroll, cue);
        document.body.append(menu);
        positionMenu(anchor);
        syncCue();
    }

    const activePointerIds = new Set();
    let activeTouchCount = 0;
    let menuShield = null;
    let menuShieldTimer = 0;
    let swallowMenuUntil = 0;

    function isPointerHeld() {
        return activePointerIds.size > 0 || activeTouchCount > 0;
    }

    function clearActivePointers() {
        activePointerIds.clear();
        activeTouchCount = 0;
    }

    function removeMenuShield() {
        clearTimeout(menuShieldTimer);
        menuShieldTimer = 0;
        if (menuShield) {
            menuShield.remove();
            menuShield = null;
        }
    }

    /** Blocks ongoing touch/hold/click events from bleeding into elements underneath a closed menu or tooltip. */
    function armMenuDismissShield(whileDown) {
        swallowMenuUntil = Date.now() + 400;
        if (!whileDown) return;
        removeMenuShield();
        const shield = element('div', 'menu-touch-shield');
        const swallow = event => {
            event.preventDefault();
            event.stopPropagation();
        };
        for (const type of ['pointerdown', 'pointermove', 'touchstart', 'touchmove', 'mousedown', 'contextmenu', 'selectstart', 'click']) {
            shield.addEventListener(type, swallow);
        }
        const release = event => {
            event.preventDefault();
            event.stopPropagation();
            if (!isPointerHeld()) {
                swallowMenuUntil = Date.now() + 400;
                removeMenuShield();
            }
        };
        for (const type of ['pointerup', 'pointercancel', 'touchend', 'touchcancel', 'mouseup']) {
            shield.addEventListener(type, release);
        }
        document.body.append(shield);
        menuShield = shield;
        menuShieldTimer = setTimeout(() => {
            clearActivePointers();
            removeMenuShield();
        }, 2500);
    }

    function syncShieldOnRelease() {
        if (!isPointerHeld() && menuShield) {
            swallowMenuUntil = Date.now() + 400;
            removeMenuShield();
        }
    }

    window.addEventListener('pointerdown', event => {
        if (!menuShield) swallowMenuUntil = 0;
        activePointerIds.add(event.pointerId == null ? -1 : event.pointerId);
    }, true);
    for (const type of ['pointerup', 'pointercancel']) {
        window.addEventListener(type, event => {
            activePointerIds.delete(event.pointerId == null ? -1 : event.pointerId);
            syncShieldOnRelease();
        }, true);
    }
    window.addEventListener('touchstart', event => {
        if (!menuShield) swallowMenuUntil = 0;
        activeTouchCount = event.touches ? event.touches.length : activeTouchCount + 1;
    }, true);
    for (const type of ['touchend', 'touchcancel']) {
        window.addEventListener(type, event => {
            activeTouchCount = event.touches ? event.touches.length : Math.max(0, activeTouchCount - 1);
            syncShieldOnRelease();
        }, true);
    }
    window.addEventListener('blur', () => {
        clearActivePointers();
        removeMenuShield();
        swallowMenuUntil = 0;
    });
    document.addEventListener('visibilitychange', () => {
        if (document.hidden) {
            clearActivePointers();
            removeMenuShield();
            swallowMenuUntil = 0;
        }
    });

    document.addEventListener('click', event => {
        if (Date.now() < swallowMenuUntil && event.detail !== 0) {
            event.preventDefault();
            event.stopPropagation();
        }
    }, true);
    document.addEventListener('contextmenu', event => {
        if (menu || menuShield || Date.now() < swallowMenuUntil) event.preventDefault();
    }, true);
    document.addEventListener('selectstart', event => {
        if (menu || menuShield || Date.now() < swallowMenuUntil) event.preventDefault();
    }, true);

    function closeMenu(chosen = false, shieldIfHeld = false) {
        const hadMenu = Boolean(menu);
        const dismiss = menuDismiss;
        menuDismiss = null;
        updateAddMenu = null;
        if (!chosen && dismiss) dismiss();
        if (menu) menu.remove();
        menu = null;
        menuAnchor = null;
        pendingAudio = null;
        pendingTranslation = null;
        if (hadMenu && shieldIfHeld && isPointerHeld()) armMenuDismissShield(true);
    }

    document.addEventListener('pointerdown', event => {
        const target = event.target instanceof Element ? event.target : null;
        if (menu && menu.classList.contains('ai-menu') && target &&
            (aiButton.contains(target) || target.closest('.action-ai'))) {
            return;
        }
        if (menu && menu.classList.contains('popup-icon-hint')) {
            if (menu.contains(event.target)) {
                event.preventDefault();
                event.stopPropagation();
                closeMenu(false);
                armMenuDismissShield(true);
                return;
            }
            if (menuAnchor && target && menuAnchor.contains(target) &&
                (menuAnchor === engine || menuAnchor.classList.contains('translation-service'))) {
                return;
            }
            closeMenu(false);
            return;
        }
        if ((menu || pendingAudio || pendingTranslation) && (!menu || !menu.contains(event.target))) {
            const hadMenu = Boolean(menu);
            closeMenu(false);
            if (hadMenu) {
                event.preventDefault();
                event.stopPropagation();
                armMenuDismissShield(true);
            }
        }
    }, true);

    function cancelNotePreparation(request) {
        if (menu && menu.dataset.noteRequest === request) closeMenu();
        for (const button of document.querySelectorAll('[data-note-request]')) {
            if (button.dataset.noteRequest !== request) continue;
            delete button.dataset.noteRequest;
            button.removeAttribute('data-note-preparing');
        }
    }

    // region Selection

    const selectionCopy = element('button', 'selection-copy');
    selectionCopy.hidden = true;
    document.body.append(selectionCopy);
    // Pressing the button must not clear the selection it copies.
    selectionCopy.addEventListener('pointerdown', event => event.preventDefault());
    selectionCopy.addEventListener('mousedown', event => event.preventDefault());
    selectionCopy.addEventListener('click', () => {
        const text = selectedText(true);
        if (text) ScreenlateBridge.onCopy(text);
        const selection = window.getSelection();
        if (selection) selection.removeAllRanges();
        clearSelectionCopy();
    });
    let selectionCopyFrame = null;
    let lastCopyTop = '';
    let lastCopyLeft = '';
    function clearSelectionCopy() {
        if (selectionCopyFrame !== null) {
            cancelAnimationFrame(selectionCopyFrame);
            selectionCopyFrame = null;
        }
        selectionCopy.hidden = true;
        lastCopyTop = '';
        lastCopyLeft = '';
    }
    function scheduleSelectionCopy() {
        if (selectionCopyFrame !== null) return;
        selectionCopyFrame = requestAnimationFrame(() => {
            selectionCopyFrame = null;
            placeSelectionCopy();
        });
    }
    document.addEventListener('selectionchange', scheduleSelectionCopy);
    content.addEventListener('scroll', scheduleSelectionCopy);
    aiPanelBody.addEventListener('scroll', scheduleSelectionCopy);
    window.addEventListener('resize', scheduleSelectionCopy);
    if (typeof ResizeObserver === 'function') {
        const observer = new ResizeObserver(scheduleSelectionCopy);
        observer.observe(content);
        observer.observe(aiPanelBody);
    }

    function selectionScrollArea(range) {
        const ancestor = range.commonAncestorContainer;
        if (content.contains(ancestor)) return content;
        if (aiPanelBody.contains(ancestor)) return aiPanelBody;
        return null;
    }

    /**
     * The selected text inside the entries or AI panel, or '' when nothing there is selected. [withoutReadings] leaves out
     * furigana: the selection's text skips what is not rendered, so readings are hidden while it is taken.
     */
    function selectedText(withoutReadings = false) {
        const selection = window.getSelection();
        if (!selection || selection.isCollapsed || selection.rangeCount === 0) return '';
        if (!selectionScrollArea(selection.getRangeAt(0))) return '';
        if (!withoutReadings) return selection.toString().trim();
        document.documentElement.classList.add('copying');
        try {
            return selection.toString().trim();
        } finally {
            document.documentElement.classList.remove('copying');
        }
    }

    /** Keep Copy in the scrolling pane and clear of the selection handles when there is room. */
    function placeSelectionCopy() {
        const selection = window.getSelection();
        if (document.documentElement.dataset.embedded === 'true' || !selection ||
            selection.isCollapsed || !selection.rangeCount) {
            clearSelectionCopy();
            return;
        }
        const range = selection.getRangeAt(0);
        const area = selectionScrollArea(range);
        if (!area) {
            clearSelectionCopy();
            return;
        }
        const pane = area.getBoundingClientRect();
        const rect = range.getBoundingClientRect();
        const viewportTop = Math.max(0, pane.top);
        const viewportBottom = Math.min(window.innerHeight, pane.bottom);
        const visibleLeft = Math.max(0, pane.left, rect.left);
        const visibleRight = Math.min(window.innerWidth, pane.right, rect.right);
        if (Math.max(viewportTop, rect.top) >= Math.min(viewportBottom, rect.bottom) ||
            visibleLeft >= visibleRight || !selection.toString().trim()) {
            clearSelectionCopy();
            return;
        }
        const label = labelOf('copy');
        if (selectionCopy.textContent !== label) selectionCopy.textContent = label;
        if (selectionCopy.hidden) selectionCopy.hidden = false;
        const width = selectionCopy.offsetWidth;
        const height = selectionCopy.offsetHeight;
        const minTop = viewportTop + 4;
        const maxTop = viewportBottom - height - 4;
        const minLeft = Math.max(0, pane.left) + 4;
        const maxLeft = Math.min(window.innerWidth, pane.right) - width - 4;
        if (maxTop < minTop || maxLeft < minLeft) {
            clearSelectionCopy();
            return;
        }
        const above = rect.top - height - SELECTION_GAP;
        const below = rect.bottom + SELECTION_HANDLE_GAP;
        let top = above;
        if (above < minTop) {
            if (below <= maxTop) {
                top = below;
            } else if (rect.top < viewportTop && rect.bottom <= viewportBottom) {
                // The start handle is offscreen, so keep Copy away from the visible end handle.
                top = minTop;
            } else if (rect.bottom > viewportBottom && rect.top >= viewportTop) {
                top = maxTop;
            } else {
                top = rect.top - viewportTop >= viewportBottom - rect.bottom ? minTop : maxTop;
            }
        }
        const left = Math.max(minLeft, Math.min((visibleLeft + visibleRight - width) / 2, maxLeft));
        const topPx = `${top}px`;
        const leftPx = `${left}px`;
        if (lastCopyTop !== topPx) {
            lastCopyTop = topPx;
            selectionCopy.style.top = topPx;
        }
        if (lastCopyLeft !== leftPx) {
            lastCopyLeft = leftPx;
            selectionCopy.style.left = leftPx;
        }
    }

    // endregion

    function requestAudioMenu(button, expression, reading, playAudio) {
        if (!content.contains(button)) return;
        const request = ++audioRequests;
        pendingAudio = { request, button, playAudio };
        ScreenlateBridge.onAudioMenu(audioView, request, expression, reading);
    }

    /** Shows the answer for the current hold. A cached list arrives without a loading answer first. */
    function showAudioMenu(request, items, loading) {
        const pending = pendingAudio;
        if (!pending || pending.request !== request) return;
        const rows = (items || []).map(item => item.empty
            ? { label: item.label, disabled: true }
            : {
                label: item.label,
                detail: item.detail,
                action: () => ScreenlateBridge.onPlayClip(request, item.id),
            });
        if (loading) rows.push({ label: labelOf('audioLoading'), disabled: true });
        else if (!rows.length) rows.push({ label: labelOf('audioNone'), disabled: true });
        showMenu(pending.button, [{ label: labelOf('listen'), action: pending.playAudio }, ...rows]);
        if (loading) pendingAudio = pending;
    }

    function requestTranslationMenu(button) {
        if (!document.contains(button)) return;
        if (current && current.noteWait) {
            ScreenlateBridge.onNoteWaiting();
            return;
        }
        const request = ++translationRequests;
        pendingTranslation = { request, button };
        ScreenlateBridge.onTranslationMenu(request);
    }

    /** Shows the translation service options: [{ id, label, detail?, iconDataUri?, external? }]. */
    function showTranslationMenu(request, items) {
        const pending = pendingTranslation;
        if (!pending || pending.request !== request) return;
        const hiding = translation !== null;
        const primary = {
            label: hiding ? labelOf('hideTranslation') : labelOf('translate'),
            action: () => {
                if (translatable(current) && hiding === (translation !== null)) toggleTranslation();
            },
        };
        const rows = (items || []).map(item => ({
            label: item.label,
            detail: item.detail,
            iconDataUri: item.iconDataUri,
            external: Boolean(item.external),
            action: () => {
                if (item.external) {
                    ScreenlateBridge.onSelectTranslationService(0, item.id);
                    return;
                }
                closeAiPanel(true);
                translationRequests += 1;
                translation = { request: translationRequests, state: 'loading' };
                drawTranslation(current);
                ScreenlateBridge.onSelectTranslationService(translationRequests, item.id);
            },
        }));
        showMenu(pending.button, [primary, ...rows]);
    }

    // endregion

    function labelOf(key, fallback) {
        return (current && current.labels && current.labels[key]) || fallback || key;
    }

    function iconButton(kind, svg, label) {
        const button = element('button', `icon-button action-${kind}`);
        button.innerHTML = svg;
        button.setAttribute('aria-label', label);
        addIconHint(button);
        return button;
    }

    function showIconHint(button, hintFor) {
        const label = button.getAttribute('aria-label') || button.getAttribute('title');
        if (!label || !button.isConnected) return;
        closeMenu();
        const hint = element('div', 'menu popup-icon-hint', label);
        hint.dir = 'auto';
        hint.setAttribute('role', 'status');
        if (hintFor) hint.dataset.hintFor = hintFor;
        menu = hint;
        menuAnchor = button;
        document.body.append(hint);
        positionMenu(button);
        setTimeout(() => { if (menu === hint) closeMenu(); }, 2300);
    }

    function addIconHint(button) {
        let timer = null;
        let held = false;
        let x;
        let y;
        const cancel = () => clearTimeout(timer);
        button.addEventListener('pointerdown', event => {
            if (buttonsWithHoldMenu.has(button)) return;
            cancel();
            held = false;
            x = event.clientX;
            y = event.clientY;
            timer = setTimeout(() => {
                held = true;
                showIconHint(button);
            }, HOLD_MS);
        });
        button.addEventListener('pointermove', event => {
            if (Math.hypot(event.clientX - x, event.clientY - y) > 8) cancel();
        });
        for (const event of ['pointerup', 'pointercancel', 'pointerleave']) button.addEventListener(event, cancel);
        button.addEventListener('contextmenu', event => event.preventDefault());
        button.addEventListener('click', event => {
            if (!held || event.detail === 0) return;
            held = false;
            event.preventDefault();
            event.stopImmediatePropagation();
        }, true);
    }

    /** A short tap calls action(false), holding for HOLD_MS calls action(true). */
    function onTapOrHold(button, action) {
        buttonsWithHoldMenu.add(button);
        let timer = null;
        let held = false;
        let moved = false;
        let suppressClick = false;
        let startX = 0;
        let startY = 0;
        let pointerActive = false;
        let lastPointerUpAt = 0;
        button.addEventListener('pointerdown', event => {
            pointerActive = true;
            held = false;
            moved = false;
            suppressClick = false;
            startX = event.clientX || 0;
            startY = event.clientY || 0;
            timer = setTimeout(() => {
                held = true;
                suppressClick = true;
                action(true);
            }, HOLD_MS);
        });
        const cancel = () => clearTimeout(timer);
        button.addEventListener('pointermove', event => {
            if (!pointerActive || moved) return;
            if (Math.hypot((event.clientX || 0) - startX, (event.clientY || 0) - startY) > 8) {
                moved = true;
                cancel();
            }
        });
        button.addEventListener('pointerup', () => {
            cancel();
            if (!pointerActive) return;
            pointerActive = false;
            lastPointerUpAt = Date.now();
            const wasHeld = held;
            const wasMoved = moved;
            held = false;
            moved = false;
            if (!wasHeld && !wasMoved) action(false);
        });
        button.addEventListener('pointerleave', () => { cancel(); pointerActive = false; held = false; moved = false; });
        button.addEventListener('pointercancel', () => { cancel(); pointerActive = false; held = false; moved = false; });
        button.addEventListener('contextmenu', event => event.preventDefault());
        button.addEventListener('selectstart', event => event.preventDefault());
        button.addEventListener('click', event => {
            if (suppressClick && event.detail !== 0) {
                suppressClick = false;
                event.preventDefault();
                event.stopImmediatePropagation();
                return;
            }
            suppressClick = false;
            const fromPointer = pointerActive || (Date.now() - lastPointerUpAt < 500);
            lastPointerUpAt = 0;
            if (!fromPointer && !held && !moved) action(false);
        });
    }

    function setButtonState(button, state) {
        if (state) button.dataset.state = state;
        else delete button.dataset.state;
        if (!button.classList.contains('action-add')) return;
        const kind = (state === 'added' || state === 'open') ? 'open'
            : (state === 'duplicate_new' || state === 'duplicate_naminori_exists') ? 'openAdd'
            : state === 'duplicate_other_deck' ? 'openOtherDeckAdd'
            : state === 'duplicate_overwrite' ? 'openUpdate'
            : 'add';
        if (button.dataset.icon !== kind) {
            button.dataset.icon = kind;
            button.innerHTML = ICONS[kind];
        }
        const labelKey = state === 'duplicate_naminori_exists' ? 'addExample'
            : kind === 'open' ? 'openNote'
            : kind === 'openUpdate' ? 'updateNote'
            : kind === 'openOtherDeckAdd' ? 'addNoteOtherDeck'
            : state === 'duplicate_checking' ? 'duplicateChecking'
            : state === 'duplicate_error' ? 'duplicateCheckFailed'
            : (defaultScreenshot() ? 'addNoteScreenshot' : 'addNote');
        button.setAttribute('aria-label', labelOf(labelKey));
    }

    /** A kanji dictionary entry: the character, readings, meanings and a few statistics per dictionary. */
    function kanjiView(kanji, labels) {
        const view = element('article', 'entry kanji-entry');
        setLang(view, kanji.lang);
        view.append(element('div', 'kanji-character', kanji.character));
        for (const entry of kanji.entries || []) {
            const section = element('section', 'dictionary');
            section.append(element('div', 'dictionary-name', entry.dictionary));
            // Lists the character is on (jouyou, 교육용), as Yomitan shows them; a tap opens the tag's note.
            const tags = (entry.tags || '').split(' ').filter(Boolean);
            if (tags.length) {
                const tagRow = element('div', 'tags kanji-tags');
                tags.forEach(tag => tagRow.append(tagChip(tag, entry.dictionary)));
                section.append(tagRow);
            }
            const readings = [
                [labels.onyomi || 'On', entry.onyomi],
                [labels.kunyomi || 'Kun', entry.kunyomi],
            ];
            for (const [label, value] of readings) {
                if (!value) continue;
                const row = element('div', 'kanji-row');
                row.append(element('span', 'kanji-label', label));
                row.append(kanjiReadings(value, kanji.lang));
                section.append(row);
            }
            if ((entry.definitions || []).length) {
                const list = element('ol', 'definitions');
                entry.definitions.forEach(definition => list.append(element('li', 'definition', definition)));
                section.append(list);
            }
            const stats = element('div', 'kanji-stats');
            for (const key of KANJI_STATS) {
                const value = entry.stats && entry.stats[key];
                if (!value) continue;
                const chip = element('span', 'frequency');
                chip.append(element('span', 'frequency-dictionary', labels[`stat_${key}`] || key));
                chip.append(element('span', 'frequency-value', value));
                stats.append(chip);
            }
            if (stats.childNodes.length) section.append(stats);
            view.append(section);
        }
        return view;
    }

    /** A character's readings separated by 、; syllables marked with their tone where the language has them. */
    function kanjiReadings(value, lang) {
        const readings = element('span', 'kanji-readings');
        value.split(' ').filter(Boolean).forEach((reading, i) => {
            if (i > 0) readings.append('、');
            const parts = HeadwordReading.syllables(lang || document.documentElement.lang, reading);
            readings.append(...(parts ? syllableNodes(parts) : [reading]));
        });
        return readings;
    }

    /**
     * Inflection, frequency, pitch accent and transcription in one row: beside the word when the popup is wide, below
     * it when not. The first rule chain is shown, one frequency value, the most frequent of the first group (the lookup
     * puts the sort dictionary first), and up to [SHOWN_ACCENTS] accents or transcriptions; "+N" reveals the hidden
     * chains, values, accents or transcriptions (up to [SHOWN_TRANSCRIPTIONS] of these, then "Show all"), "−" hides
     * them again.
     */
    function entryInfo(result, labels, externalLinks) {
        const row = element('div', 'entry-info');
        const chains = [result.trace, ...(result.otherTraces || [])]
            .map(trace => (trace || []).filter(step => step.name))
            .filter(trace => trace.length);
        if (chains.length) {
            row.append(collapsible([inflectionChain(chains[0])], chains.map(inflectionChain), chains.length - 1, 'inflection-more'));
        }

        const frequencies = (result.term.frequencies || [])
            .map(group => ({ dictionary: group.dictionary, values: frequencyValues(group) }))
            .filter(group => group.values.length);
        if (frequencies.length) {
            const aggregate = aggregateFrequency(result.term, labels);
            if (aggregate) {
                const total = frequencies.reduce((count, group) => count + group.values.length, 0);
                row.append(collapsible(
                    [aggregateFrequencyChip(aggregate.label, aggregate.value)],
                    [aggregateFrequencyChip(aggregate.label, aggregate.value), ...frequencies.map(group => frequencyChip(group.dictionary, group.values, false))],
                    total,
                    'frequency-more',
                ));
            } else {
                const first = frequencies[0];
                const hidden = frequencies.reduce((count, group) => count + group.values.length, 0) - 1;
                row.append(collapsible(
                    [frequencyChip(first.dictionary, first.values.slice(0, 1))],
                    frequencies.map((group, i) => frequencyChip(group.dictionary, group.values, i === 0)),
                    hidden,
                    'frequency-more',
                ));
            }
        }

        const accents = pitchAccents(result.term).map(pitch => {
            const item = element('button', 'pitch-item');
            item.type = 'button';
            item.append(pitch.graph);
            item.append(element('span', 'pitch-position', `[${pitch.downsteps}]`));
            if (pitch.category) item.dataset.pitchCategory = pitch.category;
            item.addEventListener('click', () => showInfo(labels.pitchDictionaries || '', pitch.dictionaries.join('\n')));
            return item;
        });
        if (accents.length) {
            const shown = accents.length > SHOWN_ACCENTS ? 1 : accents.length;
            row.append(collapsible(accents.slice(0, shown), accents, accents.length - shown, 'pitch-more'));
        }

        const transcriptions = phoneticTranscriptions(result.term).map(item => {
            const chip = element('button', 'transcription');
            chip.type = 'button';
            for (const label of item.labels) chip.append(element('span', 'transcription-region', label));
            chip.append(document.createTextNode(item.ipa));
            chip.addEventListener('click', () => showInfo(labels.transcriptionDictionaries || '', item.dictionaries.join('\n')));
            return chip;
        });
        if (transcriptions.length > SHOWN_TRANSCRIPTIONS) {
            row.append(collapsible(
                transcriptions.slice(0, 1),
                transcriptions.slice(0, SHOWN_TRANSCRIPTIONS),
                transcriptions.length - 1,
                'pitch-more',
                { items: transcriptions, label: labels.showAll || '…' },
            ));
        } else if (transcriptions.length) {
            const shown = transcriptions.length > SHOWN_ACCENTS ? 1 : transcriptions.length;
            row.append(collapsible(transcriptions.slice(0, shown), transcriptions, transcriptions.length - shown, 'pitch-more'));
        }
        if (externalLinks && externalLinks.length > 0) {
            const extRow = element('span', 'entry-external-links');
            for (const link of externalLinks) {
                extRow.append(makeExternalLinkButton(link));
            }
            row.append(extRow);
        }
        return row.childNodes.length ? row : null;
    }

    /**
     * [collapsed] with a "+[hidden]" button that swaps them for [expanded] and a "−" button that swaps them back; with
     * [all] ({ items, label }), [expanded] also gets a button with the label that shows all the items.
     * The group itself takes no box, so its badges wrap with the rest of the row.
     */
    function collapsible(collapsed, expanded, hidden, buttonClass, all = null) {
        const group = element('span', 'badge-group');
        group.append(...collapsed);
        if (hidden <= 0) return group;
        const toggle = text => {
            const button = element('button', `badge-toggle ${buttonClass}`, text);
            button.type = 'button';
            return button;
        };
        const more = toggle(`+${hidden}`);
        const less = toggle('−');
        if (all) {
            const showAll = toggle(all.label);
            showAll.classList.add('show-all');
            showAll.addEventListener('click', () => group.replaceChildren(...all.items, less));
            more.addEventListener('click', () => group.replaceChildren(...expanded, showAll, less));
        } else {
            more.addEventListener('click', () => group.replaceChildren(...expanded, less));
        }
        less.addEventListener('click', () => group.replaceChildren(...collapsed, more));
        group.append(more);
        return group;
    }

    /** 🧩 and the rule chain; a rule with a description opens it in the panel below the entries. */
    function inflectionChain(trace) {
        const chain = element('span', 'inflection');
        const icon = element('span', 'inflection-icon');
        icon.innerHTML = ICONS.puzzle;
        chain.append(icon);
        trace.forEach((step, i) => {
            if (i > 0) chain.append(element('span', 'inflection-arrow', '«'));
            const name = step.label || step.name;
            if (step.description) {
                const chip = element('button', 'inflection-step', name);
                chip.type = 'button';
                chip.addEventListener('click', () => showInfo(name, step.description));
                chain.append(chip);
            } else {
                chain.append(element('span', 'inflection-step', name));
            }
        });
        return chain;
    }

    /**
     * The group's values as shown, the most frequent first: the lowest rank, or the highest count for a dictionary that
     * counts occurrences. A dictionary may give several, e.g. one for the word written in kana (marked ㋕).
     */
    function frequencyValues(group) {
        const occurrences = frequencyModes[group.dictionary] === 'occurrence-based';
        return (group.values || [])
            .map(value => ({ text: value.displayValue || String(value.value), number: frequencyNumber(value) }))
            .sort((a, b) => {
                if ((a.number > 0) !== (b.number > 0)) return a.number > 0 ? -1 : 1;
                return occurrences ? b.number - a.number : a.number - b.number;
            })
            .map(value => value.text);
    }

    /** The value, or the leading digits of the display value when the value is missing; 0 when neither is a number. */
    function frequencyNumber(value) {
        if (value.value > 0) return value.value;
        const digits = /^\d+/.exec(value.displayValue || '');
        return digits ? Number.parseInt(digits[0], 10) : 0;
    }

    /** Harmonic or arithmetic average rank across rank-based frequency dictionaries when that sort mode is active. */
    function aggregateFrequency(term, labels) {
        const mode = sortFrequencyMode;
        if (!mode) return null;
        const hasIdeograph = HAN_CHARACTER.test(term.expression || '');
        if (!term.reading || (term.reading === term.expression && hasIdeograph)) return null;
        if (typeof NoteData === 'undefined' || typeof NoteData.aggregateFrequency !== 'function') return null;
        const value = NoteData.aggregateFrequency(term, frequencyModes, mode);
        if (value === null) return null;
        const label = mode === 'harmonic'
            ? (labels.freqHarmonic || 'Harm')
            : (labels.freqAverage || 'Avg');
        return { label, value };
    }

    function aggregateFrequencyChip(label, value) {
        const chip = element('span', 'frequency frequency-aggregate');
        chip.append(element('span', 'frequency-dictionary', label), element('span', 'frequency-value', String(value)));
        return chip;
    }

    /**
     * The dictionary's name and [values]. A long name shows as its first character until a tap on the chip, which
     * shows it whole and, tapped again, shortens it; [whole] shows it whole from the start.
     */
    function frequencyChip(dictionary, values, whole = false) {
        const full = shortName(dictionary);
        const short = chipName(full);
        const value = element('span', 'frequency-value', values.join(', '));
        if (short === full) {
            const chip = element('span', 'frequency');
            chip.append(element('span', 'frequency-dictionary', full), value);
            return chip;
        }
        const chip = element('button', 'frequency');
        chip.type = 'button';
        chip.setAttribute('aria-label', `${full} ${value.textContent}`);
        const name = element('span', 'frequency-dictionary', whole ? full : short);
        let shown = whole;
        chip.addEventListener('click', () => {
            shown = !shown;
            name.textContent = shown ? full : short;
        });
        chip.append(name, value);
        return chip;
    }

    /**
     * [name] when it is up to [SHORT_NAME_WIDTH] wide (JPDB, NieR), else its first character in upper case (BCCWJ → B,
     * wordfreq zh → W, 国語辞典 → 国), by the case rules of the page's language (ingilizce → İ in Turkish).
     */
    function chipName(name) {
        const characters = Array.from(name.trim());
        const width = characters.reduce((sum, character) => sum + (isWide(character) ? 2 : 1), 0);
        return width <= SHORT_NAME_WIDTH || !characters.length ? name : upperCase(characters[0]);
    }

    function upperCase(text) {
        const lang = document.documentElement.lang;
        try {
            return lang ? text.toLocaleUpperCase(lang) : text.toUpperCase();
        } catch (e) {
            // Not a language tag the browser knows.
            return text.toUpperCase();
        }
    }

    /** Whether [character] takes the width of two Latin letters: CJK characters, kana, hangul, full-width forms. */
    function isWide(character) {
        const code = character.codePointAt(0);
        return (code >= 0x1100 && code <= 0x115f) || (code >= 0x2e80 && code <= 0xa4cf)
            || (code >= 0xac00 && code <= 0xd7a3) || (code >= 0xf900 && code <= 0xfaff)
            || (code >= 0xfe30 && code <= 0xfe4f) || (code >= 0xff00 && code <= 0xff60)
            || (code >= 0xffe0 && code <= 0xffe6) || (code >= 0x20000 && code <= 0x3fffd);
    }

    /** Distinct accents of the word; the dictionaries that list each one open from it. */
    function pitchAccents(term) {
        if (!renderer) return [];
        const accents = new Map();
        for (const group of term.pitches || []) {
            for (const accent of group.pitches || []) {
                const position = accent.pattern || accent.position;
                const key = JSON.stringify([position, accent.nasal || [], accent.devoice || []]);
                if (!accents.has(key)) {
                    accents.set(key, {
                        graph: renderer.pitchElement(term.reading || term.expression, position, accent.nasal, accent.devoice),
                        downsteps: renderer.downsteps(position).join(', '),
                        category: pitchCategory(term, accent),
                        dictionaries: [],
                    });
                }
                const dictionaries = accents.get(key).dictionaries;
                if (!dictionaries.includes(group.dictionary)) dictionaries.push(group.dictionary);
            }
        }
        return [...accents.values()];
    }

    /** The type of [accent] of the word (render.js pitchCategory); null when it has none, such as a verb's heiban. */
    function pitchCategory(term, accent) {
        return renderer.pitchCategory(term.reading || term.expression, accent.pattern || accent.position, term.rules) || null;
    }

    /** The type of the word's first pitch accent in dictionary order; null without one. */
    function firstPitchCategory(term) {
        if (!renderer) return null;
        const accent = (term.pitches || []).flatMap(group => group.pitches || [])[0];
        return accent ? pitchCategory(term, accent) : null;
    }

    /**
     * Distinct phonetic transcriptions of the word (Yomitan's `ipa` term meta) with the labels of the regions their tags
     * name and the dictionaries that list each one. They follow the order of the audio regions (`noteConfig.regions`);
     * those without a region come last. A language without audio regions keeps the dictionary's order, where the
     * standard form usually has no region (Arabic /ki.taːb/ before Egyptian [keˈtæːb]).
     */
    function phoneticTranscriptions(term) {
        const transcriptions = new Map();
        for (const group of term.pitches || []) {
            (group.transcriptions || []).forEach((ipa, i) => {
                if (!transcriptions.has(ipa)) transcriptions.set(ipa, { ipa, regions: [], dictionaries: [] });
                const item = transcriptions.get(ipa);
                for (const region of (group.transcriptionRegions && group.transcriptionRegions[i]) || []) {
                    if (!item.regions.includes(region)) item.regions.push(region);
                }
                if (!item.dictionaries.includes(group.dictionary)) item.dictionaries.push(group.dictionary);
            });
        }
        const order = noteConfig.regions || [];
        return [...transcriptions.values()]
            .map((item, index) => {
                const ranked = item.regions
                    .map((code, i) => ({ code, i, rank: regionRank(code, order) }))
                    .sort((a, b) => a.rank - b.rank || a.i - b.i);
                const labels = [...new Set(ranked.map(region => regionLabel(region.code, order)))];
                const rank = !order.length ? 0 : ranked.length ? ranked[0].rank : Number.MAX_SAFE_INTEGER;
                return { ipa: item.ipa, labels, dictionaries: item.dictionaries, rank, index };
            })
            .sort((a, b) => a.rank - b.rank || a.index - b.index);
    }

    /** The position of the audio region that has [code]; regions not listed go where `other` is, or last. */
    function regionRank(code, order) {
        const listed = order.findIndex(region => (region.codes || []).includes(code));
        if (listed >= 0) return listed;
        const other = order.findIndex(region => region.id === 'other');
        return other >= 0 ? other : order.length;
    }

    /** The name of the audio region that has [code] (`gb` is in `uk`), or the code itself, in capitals. */
    function regionLabel(code, order) {
        const region = order.find(item => (item.codes || []).includes(code));
        return (region ? region.id : code).toUpperCase();
    }

    function showInfo(title, text) {
        closeAiPanel(true);
        infoTitle.textContent = title;
        infoText.textContent = text;
        info.hidden = false;
        info.scrollTop = 0;
    }

    function hideInfo() {
        info.hidden = true;
    }

    function groupByDictionary(glossaries) {
        const groups = new Map();
        for (const glossary of glossaries) {
            if (!groups.has(glossary.dictionary)) groups.set(glossary.dictionary, []);
            groups.get(glossary.dictionary).push(glossary);
        }
        return groups;
    }

    function dictionarySection(dictionary, glossaries) {
        const section = element('section', 'dictionary');
        section.dataset.dictionary = dictionary;
        const collapsed = collapsedDictionaries.has(dictionary);
        if (collapsed) section.classList.add('collapsed');
        // A chip in the first definition, as in Yomitan, instead of a line of its own; placed after drawing.
        const name = element('button', 'dictionary-name');
        name.type = 'button';
        name.innerHTML = ICONS.chevron;
        name.append(document.createTextNode(shortName(dictionary)));
        name.title = dictionary;
        name.setAttribute('aria-expanded', String(!collapsed));
        // Placed into the first block, whose own direction its name would otherwise decide.
        if (rightToLeft) name.dir = 'auto';
        name.addEventListener('click', () => toggleDictionary(dictionary));
        const copy = element('button', 'copy-definition');
        copy.type = 'button';
        copy.innerHTML = ICONS.copy;
        copy.setAttribute('aria-label', labelOf('copyDefinition'));
        copy.addEventListener('click', () => copyDefinition(glossaries));
        addIconHint(copy);
        if (collapsed) section.append(name, copy);
        const container = glossaries.length > 1 ? element('ol', 'definitions') : section;
        for (const glossary of glossaries) {
            const definition = glossaries.length > 1 ? element('li', 'definition') : element('div', 'definition');
            if (!collapsed && glossary === glossaries[0]) definition.append(name, copy);
            const tags = (glossary.definitionTags || '').split(' ').filter(Boolean);
            if (tags.length) {
                const tagRow = element('span', 'tags');
                tags.forEach(tag => tagRow.append(tagChip(tag, dictionary)));
                definition.append(tagRow);
            }
            const body = element('div', 'definition-body');
            const content = glossaryContent(glossary);
            if (renderer) {
                renderer.renderGlossary(body, content, dictionary, renderOptions);
                markContentTags(body, dictionary);
            } else {
                body.textContent = plainText(content);
            }
            if (rightToLeft) {
                body.dir = 'auto';
                body.querySelectorAll(TEXT_BLOCKS).forEach(block => setDirection(block, block.dir || 'auto'));
            }
            definition.append(body);
            container.append(definition);
        }
        if (container !== section) section.append(container);
        return section;
    }

    function toggleDictionary(dictionary) {
        const collapsed = !collapsedDictionaries.has(dictionary);
        if (collapsed) collapsedDictionaries.add(dictionary);
        else collapsedDictionaries.delete(dictionary);
        syncDictionarySections(dictionary, collapsed);
        ScreenlateBridge.onToggleDictionary(dictionary, collapsed);
    }

    function syncDictionarySections(dictionary, collapsed) {
        const expandedNames = [];
        content.querySelectorAll('section.dictionary[data-dictionary]').forEach(section => {
            if (dictionary !== null && section.dataset.dictionary !== dictionary) return;
            const shouldCollapse = dictionary !== null ? collapsed : collapsedDictionaries.has(section.dataset.dictionary);
            const name = section.querySelector('.dictionary-name');
            if (!name) return;
            const copy = section.querySelector('.copy-definition');
            section.classList.toggle('collapsed', shouldCollapse);
            name.setAttribute('aria-expanded', String(!shouldCollapse));
            if (shouldCollapse) {
                if (name.parentElement !== section) {
                    section.prepend(name);
                    if (copy) name.after(copy);
                }
            } else if (name.parentElement === section) {
                const firstDef = section.querySelector('.definition');
                if (firstDef) {
                    firstDef.prepend(name);
                    if (copy) name.after(copy);
                    expandedNames.push(name);
                }
            }
        });
        if (expandedNames.length) placeDictionaryNames(expandedNames);
    }

    /** One dictionary's definitions, in the mode the settings chose; the button shows only when copying is on. */
    function copyDefinition(glossaries) {
        const mode = document.documentElement.dataset.definitionCopy;
        if (!mode || typeof DefinitionCopy === 'undefined') return;
        const { text, html } = DefinitionCopy.copy(glossaries, mode, document.documentElement.lang);
        if (text) ScreenlateBridge.onCopyDefinition(text, html);
    }

    const BLOCK_DISPLAYS = new Set(['block', 'list-item', 'flow-root']);
    const INLINE_DISPLAYS = new Set(['inline', 'contents', '']);

    /**
     * Moves a dictionary chip to where the definition's first line of text starts: down through blocks, list items
     * and inline wrappers of blocks, so a list that opens the definition keeps its marker in front of the chip
     * instead of under it. The chip stays outside inline elements that start with text, such as a tag.
     */
    function placeDictionaryNames(names) {
        // Read every destination before moving anything: alternating mutations and computed styles makes the browser
        // recalculate styles for the whole result set once per dictionary, delaying the popup's first frame.
        const targets = names || Array.from(content.querySelectorAll('.definition > .dictionary-name'));
        const placements = targets.map(name => {
            let container = name.parentElement;
            const next = name.nextElementSibling;
            const copy = next && next.classList.contains('copy-definition') ? next : null;
            for (;;) {
                const first = firstVisibleChild(container, name, copy);
                if (opensBlock(first)) {
                    container = first;
                    continue;
                }
                return { name, copy, container, first };
            }
        });
        for (const { name, copy, container, first } of placements) {
            container.insertBefore(name, first);
            if (copy) name.after(copy);
        }
    }

    function opensBlock(node) {
        if (!node || node.nodeType !== Node.ELEMENT_NODE) return false;
        const display = getComputedStyle(node).display;
        if (BLOCK_DISPLAYS.has(display)) return true;
        return INLINE_DISPLAYS.has(display) && opensBlock(firstVisibleChild(node));
    }

    function firstVisibleChild(node, ...ignored) {
        for (const child of node.childNodes) {
            if (ignored.includes(child)) continue;
            if (child.nodeType === Node.TEXT_NODE && child.textContent.trim()) return child;
            if (child.nodeType !== Node.ELEMENT_NODE || child.tagName === 'STYLE' || child.tagName === 'SCRIPT') continue;
            if (getComputedStyle(child).display !== 'none') return child;
        }
        return null;
    }

    /** Glossaries arrive as JSON text (see dictionary.api.model.Glossary). */
    function glossaryContent(glossary) {
        if (typeof glossary.content !== 'string') return glossary.content;
        try {
            return JSON.parse(glossary.content);
        } catch (e) {
            return [glossary.content];
        }
    }

    function plainText(content) {
        if (typeof content === 'string') return content;
        if (Array.isArray(content)) return content.map(plainText).join('; ');
        if (content && typeof content === 'object') return plainText(content.text || content.content || '');
        return '';
    }

    /** Dictionary titles often carry a revision in brackets; chips only need the name. */
    function shortName(title) {
        return (title || '').replace(/\s*[[(].*?[\])]\s*$/, '') || title;
    }

    // endregion

    // region Navigation

    function draw(state) {
        drawHeader(state);
        drawResults(state);
    }

    function audioWordKey(state) {
        const source = (state && state.source) || {};
        const word = Array.from(source.text || '').slice(0, source.matched || 0).join('');
        const term = (((state && state.results) || [])[0] || {}).term || {};
        return JSON.stringify([source.position, source.lang, word, term.expression, term.reading]);
    }

    /** { continued, refined }: continued if popup stayed open; refined if the aimed word is the same occurrence. */
    function render(state, options) {
        const first = history.length ? history[0].state : current;
        const sameTerms = options && options.continued && first && termsKey(state) === termsKey(first);
        const preserveScroll = Boolean(options && options.refined && sameTerms);
        const same = sameTerms && state.sentence && first && state.sentence === first.sentence;
        const sameAiContext = sameTerms && Boolean(first) && (state.sentence || '') === (first.sentence || '');
        if ((!options || !options.continued) || !same) {
            clearTranslation();
        }
        if ((!options || !options.continued) || !sameAiContext ||
            (aiPanelState && aiPanelState.contextKey !== aiContextKey(state))) {
            closeAiPanel(true);
        }
        if ((!options || !options.continued) || history.length || audioWordKey(state) !== audioWordKey(current)) audioView++;

        if (preserveScroll && history.length) {
            // A pushed view stays on top; update its root state and propagate header status.
            const { theme, pending, noteWait, engine, engineKind, ocrError, noteSourceId } = state;
            const status = { theme, pending, noteWait, engine, engineKind, ocrError, noteSourceId };
            history[0].state = state;
            for (let i = 1; i < history.length; i++) history[i].state = { ...history[i].state, ...status };
            current = { ...current, ...status };
            drawHeader(current);
            return;
        }

        const savedScroll = preserveScroll ? content.scrollTop : 0;
        const preserveStates = sameTerms && !history.length;
        const savedStates = preserveStates ? captureNoteStates() : null;
        history.length = 0;
        current = state;
        if (preserveScroll && resultsKey(state) === drawnKey) {
            drawHeader(state);
            updateNoteWrite();
            return;
        }
        // Reset the old, already laid-out view; writing after replacement forces layout before script marking.
        content.scrollTop = 0;
        draw(state);
        if (savedStates) setNoteStates(savedStates);
        if (savedScroll > 0) {
            content.classList.toggle('restore-scroll', true);
            content.scrollTop = savedScroll;
        }
    }

    /** Development aid (scripts/popup-eval.mjs): redraws the current results and returns the time with layout. */
    function measureRender() {
        if (!current) return null;
        const started = performance.now();
        drawResults(current);
        void content.scrollHeight;
        return { entries: (current.results || []).length, ms: Math.round(performance.now() - started) };
    }

    /**
     * Updates the first view (the app does not know about views pushed by links); pushed views keep their entries and
     * take the theme and OCR status, the ones under the top too, so going back does not bring an old status.
     */
    function update(state) {
        if (history.length) {
            const { theme, pending, noteWait, engine, engineKind, ocrError, noteSourceId, sentence, sentenceRevision, sentenceModified } = state;
            const status = { theme, pending, noteWait, engine, engineKind, ocrError, noteSourceId, sentence, sentenceRevision, sentenceModified };
            history[0].state = state;
            for (let i = 1; i < history.length; i++) history[i].state = { ...history[i].state, ...status };
            current = { ...current, ...status };
            drawHeader(current);
            return;
        }
        // Another word under the aim has another sentence; edited sentence hides translation and marks completed AI stale.
        const sameTerms = termsKey(state) === termsKey(current);
        const prevSentence = (current && current.sentence) || '';
        const nextSentence = (state && state.sentence) || '';
        const sentenceChanged = sameTerms && prevSentence !== nextSentence;
        if (!sameTerms || sentenceChanged) clearTranslation();
        if (aiPanelState) {
            if (!sameTerms) {
                closeAiPanel(true);
            } else if (sentenceChanged) {
                if (!aiPanelState.text) {
                    closeAiPanel(true);
                } else {
                    if (aiPanelState.loading) {
                        if (typeof ScreenlateBridge.onAiCancel === 'function') {
                            ScreenlateBridge.onAiCancel(aiPanelState.requestId);
                        }
                        aiRequestId += 1;
                        aiPanelState.loading = false;
                        aiPanelState.regenerating = false;
                        aiPanelState.requestId = 0;
                    }
                    const nextKey = aiContextKey(state);
                    aiPanelState.contextKey = nextKey;
                    aiPanelState.sentenceStale = nextKey !== aiPanelState.renderedContextKey;
                }
            } else if (aiPanelState.contextKey !== aiContextKey(state)) {
                closeAiPanel(true);
            }
        }
        if (audioWordKey(state) !== audioWordKey(current)) {
            audioView++;
            closeMenu();
        }
        current = state;
        drawHeader(state);
        if (resultsKey(state) !== drawnKey) drawResults(state);
        else updateNoteWrite();
    }

    function push(state) {
        closeAiPanel(true);
        if (current) history.push({ state: current, scroll: content.scrollTop });
        audioView++;
        current = state;
        content.scrollTop = 0;
        draw(state);
    }

    /** Drawing again loses the note buttons' states, so the app is told to mark them anew. */
    function back() {
        closeAiPanel(true);
        const previous = history.pop();
        if (!previous) return;
        audioView++;
        current = previous.state;
        draw(previous.state);
        // Offscreen entries normally skip layout; a saved offset belongs to their actual heights.
        content.classList.toggle('restore-scroll', previous.scroll > 0);
        content.scrollTop = previous.scroll;
        ScreenlateBridge.onViewRestored();
    }

    /** Tag descriptions and chip labels by dictionary: [{ dictionary, notes: { tag: description }, labels: { tag: text } }]. */
    function setTagNotes(list) {
        tagNotes = new Map((list || []).map(item => [item.dictionary, {
            notes: new Map(Object.entries(item.notes || {})),
            labels: new Map(Object.entries(item.labels || {})),
        }]));
        content.querySelectorAll('.tag[data-tag]').forEach(markTag);
        content.querySelectorAll('.definition-body [data-sc-content="tag"][data-tag]').forEach(markContentTag);
    }

    function setStyles(newStyles) {
        styles = newStyles || [];
        if (!renderer) return;
        dictionaryStyles.textContent = styles
            .map(style => renderer.dictionaryCss(style.css, style.dictionary))
            .join('\n');
    }

    // region Heavier text

    const NORMAL_WEIGHT = 400;
    const BOLD_WEIGHT = 600;
    /** Elements whose text is not marked: editable fields, code, and SVG (such as pitch graphs), where spans do not belong. */
    const UNMARKED_TAGS = new Set(['SCRIPT', 'STYLE', 'TEXTAREA', 'INPUT', 'SELECT', 'OPTION']);
    const UNMARKED_IDS = new Set(['audio-editor', 'sl-editor-pill', 'sl-dialog-layer']);
    const HTML_NAMESPACE = 'http://www.w3.org/1999/xhtml';

    /** { weight, runs } while the language's script is drawn heavier; runs matches a run of its characters. */
    let scriptRuns = null;
    let heavierKey = null;
    let lastFontFaces = null;
    let lastCustomCss = null;
    let lastPreloadKey = null;
    const scriptRoots = () => [source, translationBox, content, info, aiPanel].filter(Boolean);
    const scriptObserver = new MutationObserver(records => {
        const nodes = [];
        for (const record of records) {
            if (record.type === 'characterData') nodes.push(record.target);
            else nodes.push(...record.addedNodes);
        }
        markScript(nodes);
    });

    /**
     * { textWeight, textStroke, textScope, scriptPattern }: the CSS weight of normal text, the letter outline in em,
     * 'all' or 'script', and a character class of the language's script. Bold text stays at least as heavy.
     */
    function setHeavierText(appearance) {
        const weight = Math.min(Math.max(Number(appearance.textWeight) || NORMAL_WEIGHT, NORMAL_WEIGHT), 1000);
        const stroke = Math.max(Number(appearance.textStroke) || 0, 0);
        const on = weight > NORMAL_WEIGHT || stroke > 0;
        const scope = !on ? '' : appearance.textScope === 'all' ? 'all' : 'script';
        // The custom CSS may change the weights runs are compared with.
        const key = JSON.stringify([weight, stroke, scope, appearance.scriptPattern, appearance.customCss || '']);
        if (key === heavierKey) return;
        heavierKey = key;
        const root = document.documentElement;
        root.style.setProperty('--text-weight', String(weight));
        root.style.setProperty('--bold-weight', String(scope === 'all' ? Math.max(BOLD_WEIGHT, weight) : BOLD_WEIGHT));
        root.style.setProperty('--text-stroke', String(stroke));
        root.dataset.heavier = scope;
        scriptObserver.disconnect();
        scriptRuns = null;
        unmarkScript();
        if (scope !== 'script' || !appearance.scriptPattern) return;
        try {
            scriptRuns = { weight, runs: new RegExp(`${appearance.scriptPattern}+`, 'gu') };
        } catch (e) {
            return;
        }
        const roots = scriptRoots();
        for (const container of roots) {
            scriptObserver.observe(container, { childList: true, subtree: true, characterData: true });
        }
        markScript(roots);
    }

    /**
     * Wraps the runs of the language's script in the text of [nodes] in .script-run spans. Weights are read before
     * anything changes, so style is computed once; a run whose text is already as heavy keeps its weight.
     */
    function markScript(nodes) {
        if (!scriptRuns) return;
        const texts = scriptTexts(nodes);
        const heavier = new Map();
        if (scriptRuns.weight > NORMAL_WEIGHT) {
            for (const text of texts) {
                const parent = text.parentElement;
                if (!heavier.has(parent)) heavier.set(parent, scriptRuns.weight > weightOf(parent));
            }
        }
        texts.forEach(text => wrapRuns(text, heavier.get(text.parentElement)));
        // The spans just added need no second look.
        scriptObserver.takeRecords();
    }

    function scriptTexts(nodes) {
        const test = new RegExp(scriptRuns.runs.source, 'u');
        const found = new Set();
        for (const node of nodes) {
            if (!node.isConnected) continue;
            if (node.nodeType === Node.TEXT_NODE) {
                if (test.test(node.data) && !insideUnmarked(node.parentElement)) found.add(node);
                continue;
            }
            if (node.nodeType !== Node.ELEMENT_NODE || insideUnmarked(node)) continue;
            const walker = document.createTreeWalker(node, NodeFilter.SHOW_ELEMENT | NodeFilter.SHOW_TEXT, {
                acceptNode: child => {
                    if (child.nodeType === Node.ELEMENT_NODE) return unmarked(child) ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_SKIP;
                    return test.test(child.data) ? NodeFilter.FILTER_ACCEPT : NodeFilter.FILTER_SKIP;
                },
            });
            for (let text = walker.nextNode(); text; text = walker.nextNode()) found.add(text);
        }
        return [...found];
    }

    function unmarked(node) {
        return node.namespaceURI !== HTML_NAMESPACE || UNMARKED_TAGS.has(node.tagName) ||
            UNMARKED_IDS.has(node.id) || node.hasAttribute('contenteditable') ||
            node.classList.contains('script-run');
    }

    function insideUnmarked(node) {
        for (let current = node; current; current = current.parentElement) {
            if (unmarked(current)) return true;
        }
        return false;
    }

    function weightOf(node) {
        return node ? parseFloat(getComputedStyle(node).fontWeight) || NORMAL_WEIGHT : NORMAL_WEIGHT;
    }

    function wrapRuns(text, heavier) {
        const value = text.data;
        const fragment = document.createDocumentFragment();
        let last = 0;
        const runs = scriptRuns.runs;
        runs.lastIndex = 0;
        for (let match = runs.exec(value); match; match = runs.exec(value)) {
            if (match.index > last) fragment.append(value.slice(last, match.index));
            fragment.append(element('span', heavier ? 'script-run heavier' : 'script-run', match[0]));
            last = match.index + match[0].length;
        }
        if (last < value.length) fragment.append(value.slice(last));
        text.replaceWith(fragment);
    }

    function unmarkScript() {
        const parents = new Set();
        document.querySelectorAll('.script-run').forEach(span => {
            parents.add(span.parentNode);
            span.replaceWith(...span.childNodes);
        });
        parents.forEach(parent => { if (parent) parent.normalize(); });
    }

    // endregion

    /**
     * Language, fonts, text weight and the user's CSS: { lang, fontFaces, fontFamily, fontSize, textWeight, textStroke,
     * textScope, scriptPattern, customCss, preload, preloadText, definitionCopy, pronunciationColors }. The custom CSS comes after the
     * dictionaries' styles; preload names a font to load before it is first needed, for the characters of preloadText
     * (a face limited to the language's script loads only for them). See setHeavierText for the weight.
     * definitionCopy is the mode of the copy button next to each dictionary's name ('all' or 'meanings'); empty hides it.
     * pronunciationColors turns on the pitch accent colors, or the tone colors of Chinese and Cantonese.
     */
    function setAppearance(appearance) {
        tapLookupEnabled = appearance.tapLookup !== false;
        const root = document.documentElement;
        root.lang = appearance.lang || '';
        root.dataset.definitionCopy = appearance.definitionCopy || '';
        root.dataset.pronunciationColors = String(Boolean(appearance.pronunciationColors));
        const nextFontFaces = appearance.fontFaces || '';
        if (nextFontFaces !== lastFontFaces) {
            fontFaces.textContent = nextFontFaces;
            lastFontFaces = nextFontFaces;
        }
        root.style.setProperty('--font-family', appearance.fontFamily || 'sans-serif');
        if (appearance.fontSize) root.style.setProperty('--font-size-no-units', String(appearance.fontSize));
        const nextCustomCss = appearance.customCss || '';
        if (nextCustomCss !== lastCustomCss) {
            customCss.textContent = nextCustomCss;
            lastCustomCss = nextCustomCss;
        }
        setHeavierText(appearance);
        appearanceColors = {
            light: {
                '--accent': appearance.accentLight,
                '--matched-bg': appearance.matchedBgLight,
                '--border': appearance.borderLight,
                '--chip-bg': appearance.chipBgLight,
                '--dictionary-bg': appearance.dictionaryBgLight,
                '--dictionary-fg': appearance.dictionaryFgLight,
            },
            dark: {
                '--accent': appearance.accentDark,
                '--matched-bg': appearance.matchedBgDark,
                '--border': appearance.borderDark,
                '--chip-bg': appearance.chipBgDark,
                '--dictionary-bg': appearance.dictionaryBgDark,
                '--dictionary-fg': appearance.dictionaryFgDark,
            },
        };
        applyColors();
        if (appearance.preload && document.fonts) {
            const preloadKey = JSON.stringify([appearance.preload, appearance.preloadText || '', nextFontFaces]);
            if (preloadKey !== lastPreloadKey) {
                lastPreloadKey = preloadKey;
                const font = `1em "${appearance.preload.replace(/"/g, '\\"')}"`;
                document.fonts.load(font, appearance.preloadText || undefined).catch(() => {
                    if (lastPreloadKey === preloadKey) lastPreloadKey = null;
                });
            }
        } else {
            lastPreloadKey = null;
        }
        if (appearance.externalLinks) {
            const changed = JSON.stringify(appearance.externalLinks) !== JSON.stringify(externalLinks);
            externalLinks = Object.assign(externalLinks, appearance.externalLinks);
            if (changed && current) draw(current);
        }
        if (Array.isArray(appearance.collapsedDictionaries)) {
            const next = new Set(appearance.collapsedDictionaries);
            const changed = next.size !== collapsedDictionaries.size ||
                Array.from(next).some(d => !collapsedDictionaries.has(d));
            collapsedDictionaries = next;
            if (changed && current) syncDictionarySections(null, false);
        }
    }

    /** Page options: { embedded: true } drops the card frame and the close button (app screens). */
    function configure(options) {
        document.documentElement.dataset.embedded = String(Boolean(options.embedded));
    }

    function captureNoteStates() {
        const states = {};
        content.querySelectorAll('.action-add[data-index][data-state]').forEach(button => {
            states[button.dataset.index] = button.dataset.state;
        });
        return states;
    }

    /** Which entry buttons to show: { anki: boolean, audio: boolean, ankiProblem: string | null }. */
    function setActions(newActions) {
        const changed = JSON.stringify(newActions) !== JSON.stringify(actions);
        actions = newActions;
        if (!changed || !current) return;
        // Drawing again resets the ➕ buttons; the states they had carry over.
        const states = captureNoteStates();
        drawResults(current);
        setNoteStates(states);
    }

    /**
     * Marks the ➕ buttons of the current view. states: { index: 'duplicate' | 'open' | 'added' | 'error' | '' }.
     * 'duplicate' may be added again; 'open' is a duplicate that may not, 'added' was added during this scan: both show 📖.
     */
    function setNoteStates(states, keepPreparing = false) {
        for (const [index, state] of Object.entries(states)) {
            const button = content.querySelector(`.action-add[data-index="${index}"]`);
            if (button) {
                if (!keepPreparing) button.removeAttribute('data-note-preparing');
                setButtonState(button, state);
                if (updateAddMenu) updateAddMenu(button, state);
            }
        }
    }

    let noteWrite = null;
    function setNoteWrite(key) {
        noteWrite = key;
        updateNoteWrite();
    }

    function updateNoteWrite() {
        for (const button of content.querySelectorAll('.action-add[data-index]')) {
            const result = current && (current.results || [])[Number(button.dataset.index)];
            const term = result && result.term;
            const matches = term && noteWrite && noteWrite.language === current.noteLanguage &&
                noteWrite.expression === term.expression && noteWrite.reading === (term.reading || '') &&
                noteWrite.sentence === (current.sentence || '');
            if (matches) {
                button.setAttribute('data-note-writing', '');
                button.setAttribute('aria-busy', 'true');
            } else {
                button.removeAttribute('data-note-writing');
                button.removeAttribute('aria-busy');
            }
        }
    }

    /**
     * Which markers the note fields use and the audio regions in the user's order, which also order transcriptions.
     */
    function refreshAddButtonLabels() {
        const buttons = document.querySelectorAll('.action-add');
        for (let i = 0; i < buttons.length; i++) {
            const button = buttons[i];
            if (button.dataset.state === 'duplicate_naminori_exists') {
                button.setAttribute('aria-label', labelOf('addExample'));
                continue;
            }
            const icon = button.dataset.icon || 'add';
            if (icon === 'add' || icon === 'openAdd') {
                button.setAttribute('aria-label', labelOf(defaultScreenshot() ? 'addNoteScreenshot' : 'addNote'));
            }
        }
    }

    function setNoteConfig(config) {
        if (updateAddMenu && noteConfig.revision !== (config && config.revision)) closeMenu();
        noteConfig = config || { ...emptyNoteConfig };
        refreshAddButtonLabels();
    }

    function setFrequencyConfig(modes, sort) {
        const changed = sortFrequencyMode !== sort || Object.keys(frequencyModes).length !== Object.keys(modes).length ||
            Object.keys(frequencyModes).some(dictionary => frequencyModes[dictionary] !== modes[dictionary]);
        frequencyModes = modes;
        sortFrequencyMode = sort;
        if (changed && current) {
            const states = captureNoteStates();
            const scroll = content.scrollTop;
            drawResults(current);
            setNoteStates(states);
            content.scrollTop = scroll;
        }
    }

    /** Values of [markers] for every entry in the current view, for the duplicate check. */
    function allNoteData(markers, includeAlternate = false) {
        return ((current && current.results) || []).map(result => {
            const note = NoteData.build(result, noteContext(), markers, includeAlternate);
            return includeAlternate ? { values: note.values, alternatePronunciation: note.alternatePronunciation } : note.values;
        });
    }

    /** Terms of the current view as [expression, reading] pairs. */
    function terms() {
        return ((current && current.results) || []).map(result => [result.term.expression, result.term.reading || '']);
    }

    // endregion

    return {
        cancelNotePreparation,
        configure,
        render,
        update,
        push,
        setStyles,
        setTagNotes,
        setAppearance,
        setActions,
        setNoteStates,
        setNoteWrite,
        setNoteConfig,
        setFrequencyConfig,
        setTranslation,
        showTranslation,
        clearTranslation: clearTranslationForRequest,
        setAiScenarios,
        showAiResult,
        showAiError,
        closeAiPanel,
        focusSourceHeader,
        allNoteData,
        terms,
        showAudioMenu,
        showTranslationMenu,
        measureRender,
        extractTapQuery,
    };
})();

ScreenlateBridge.onReady();
