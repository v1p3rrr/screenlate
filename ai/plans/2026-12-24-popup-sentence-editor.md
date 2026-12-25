# Plan: Editable Sentence Scope in the Popup (2026-12-24)

## Changelog

- **2026-12-26 (Real-device Honor Android 15 bug fixes & Material 3 UI redesign):**
  - Replaced `TYPE_ACCESSIBILITY_OVERLAY` hosting with a lightweight translucent helper `Activity` (`SentenceEditorActivity`, matching `ImagePickerActivity`'s `excludeFromRecents="true"` + `taskAffinity=""` pattern) while concealing/restoring the popup and bubble (`D13`). Fixes AOSP layer-31 > layer-24 3-button nav bar blockage and IME covering the nav bar, gives 100% native floating Copy/Paste ActionMode and Android 13–15 Predictive Back, and eliminates sub-panel `ForegroundWindow` hijacking.
  - Also hardened `ForegroundWindow.pick()` / `ScreenlateAccessibilityService` to exclude accessibility-overlay child sub-panels (`parent` ancestor + `layer >= focusedOverlay.layer`) and seeded `OverlayController.foregroundPackage` at `start()`.
  - Redesigned the dialog UI (`D1`, `D12`, `D14`): Material 3 segmented tab toggle **`Boundaries | Text`** at the top, clean header **`↺`** Reset button (with confirmation when discarding manual typing), clean paragraph breaks without inline `↵`, direct tap on any preview segment to extend/shrink boundaries, pinned labeled **`Start` (`+`/`−`)** and **`End` (`−`/`+`)** controls below the bounded scrollable preview (auto-loading additional OCR paragraphs on `+` at the edge without separate `"Load more"` oval pills), native internally-scrollable `EditText` outside `ScrollView`, and outside-tap dismissal (immediate when `!state.isDirty` including from Text tab; discard confirmation when `state.isDirty`).
  - Fixed all remaining audit findings: `OverlayController` `onCommit`/`refreshPopup`/`PopupNotes.onSentenceChanged` ordering, `refineBand` guard during editor open, `SentenceSegments` `appendTrimmedPiece` off-by-one, per-side `loadedCharCount` budget, case-insensitive spaced-script manual cloze fallback, `SentenceEditorState` quoted-newline `NoOp`, `popup.js` `#source`-scoped selection check, and `pushedViewDepth` sync.

- **2026-12-25 (Review incorporation & owner decisions D14–D16):** Resolved all findings from `popup-sentence-editor-review.md` and confirmed all open UX decisions with the owner:
  - Unified on a single native Android modal overlay window (`SentenceEditorOverlay.kt`) for both phases (removed contradictory inline WebView panel description), with a very subtle dim scrim, outside-tap ignore, IME-first Back, and dirty-draft discard confirmation (D1, D13).
  - Settled reopen/reset/no-op semantics with two Phase 2 reset actions (`Back to boundaries` with dirty confirmation + `Reset` to OCR auto) applied only on `Done` (D14).
  - Settled compact mode opt-out (plus updating `popup_show_source_hint` across all 27 locales), root kanji eligibility, and pushed-view/embedded opt-out (D15).
  - Settled post-apply behavior: hide visible translation while keeping exact-text cache; keep completed AI panel open with a "Sentence changed" notice and Regenerate button while cancelling in-flight requests (D16).
  - Settled context scope: include all recognized paragraphs on zoomed Camera photos (even off-viewport) and allow stepping across neighboring App text nodes without mixing App text with OCR (D3, D11).
  - Settled manual cloze rematching (whole-word in spaced scripts, earlier tie-break, inline missing-word notice in Phase 2), single-line collapse of pasted line breaks on commit, 2,000-character safety cap, and Thai/Khmer paragraph join rules (removing non-existent Lao reference) (D4, D5, D8, D10).
  - Added full integration design for source/layout identity, exact `Sentence.extract` source offsets, stable layout endpoints, `PopupNotes.markNotes()` sentence/cloze materialization, sentence-scoped `ScanNotes`, and lifecycle teardown.

---

## Motivation

On languages where sentence boundaries are ambiguous (especially **Thai**, where spaces separate both sentences and intra-sentence clauses/pauses), and whenever OCR splits a single sentence across multiple paragraphs (e.g., staggered vertical manga speech bubbles or wrapped subtitles), automatic sentence extraction in `Sentence.extract()` cannot always pick the exact right span.

Users want to tap the source header text in the popup to inspect the surrounding context, expand/shrink the sentence boundaries in 1–2 taps without opening the keyboard, or switch to manual text editing when needed (e.g., OCR typos or mid-segment splits). The edited sentence must flow consistently to **Anki export, AI scenarios, popup translation, and sentence copy**.

---

## Decision Table (Binding)

| # | Decision | Choice | Notes |
|---|---|---|---|
| D1 | **UX Pattern** | **Two-phase Material 3 modal dialog (`Boundaries \| Text`)**: Top segmented toggle `Boundaries` \| `Text` + header `↺` Reset button. `Boundaries`: bounded scrollable preview with clean newline paragraph breaks (no inline `↵`) and direct segment tap to expand/shrink, plus pinned labeled `Start` (`+`/`−`) and `End` (`−`/`+`) controls below. `Text`: native internally-scrollable multiline `EditText` with keyboard above 3-button nav bar. Pinned footer: `Cancel`, `Done`. | Avoids conflicts between manual text edits and boundary stepping. No keyboard pops up in `Boundaries`. Controls stay pinned and never scroll off-screen. |
| D2 | **Entry point** | Tapping the popup header `#source` text (`popup.js`, when `showSourceText` is ON). | Shows a subtle `✎` indicator when the sentence differs from auto-extracted. Real button semantics (`role="button"`, `tabindex="0"`, localized `aria-label` including modified state); preserves long-press text selection (click ignored while selection is non-empty); restores focus on close. |
| D3 | **Neighboring blocks & reading order** | Start with **`±2` neighboring paragraphs** from the same scan in page reading order (vertical-majority pages right-to-left then top-to-bottom; horizontal pages top-to-bottom then LTR/RTL), skipping blank blocks, using `TextLayout` paragraph IDs. On zoomed **Camera photos**, include **all recognized paragraphs** (even off-viewport). Show a subtle `↵` / divider marker at block boundaries. | Never mix App text nodes with OCR blocks: stay within the aimed block's source family (`ACCESSIBILITY` with `ACCESSIBILITY`; OCR with OCR). |
| D4 | **Segment splitting per language** | Reuse `LanguageSupport` rules: **Thai & Khmer** (`SegmentedLanguageSupport`) → spaces & newlines (Lao is not in `Language.kt`); **CJK (`ja`/`zh`/`yue`)** → sentence terminators (`。！？…\n`) + soft clause breaks (`、` `，` `；`); **Spaced scripts (`en`/`ru`/etc.)** → `support.endsSentence()` terminators (respecting abbreviations, decimals, initials, ordinals, quotes). | Untouched default selection must match `Sentence.extract()` byte-for-byte. Protect the entire matched range if it crosses a soft break or repaired hyphenation. Keep valid Unicode (surrogate-pair) boundaries. |
| D5 | **Joining segments & paragraphs** | Preserve original punctuation verbatim. Expose `val paragraphJoinSeparator: String` on `LanguageSupport`: defaults to `wordSeparator` (`" "` for spaced scripts, `""` for `ja`/`zh`/`yue`), overridden to `" "` in `SegmentedLanguageSupport` (**Thai & Khmer**) so adjacent blocks never glue words together. When joining two CJK blocks where ASCII/Latin alphanumeric meets alphanumeric, insert `" "`. | Do not guess hyphen repair across separate paragraphs (only within-paragraph dictionary-confirmed `hyphenBreakVariant` applies). Document and unit-test `ja`, `zh`, `en`, `ru`, `th`, `km`. |
| D6 | **Consumers of edited sentence** | **All** consumers of the current popup view use the effective edited sentence: Anki (`{sentence}`, `{cloze-prefix}`, `{cloze-body}`, `{cloze-suffix}`, `{sentence-furigana}`, `{sentence-furigana-plain}`, `{sentence-translation}`), AI scenarios (`{{sentence}}`, `hasSentenceContextFlow`, `wordStartOffset`), popup translation button, and header copy-sentence button. | Recompute `{sentence-furigana}` and Anki duplicate checks on the effective sentence, never the stale original. |
| D7 | **Lifetime & caching** | In-memory map (`SentenceOverrides`) per live scan, keyed by **`(scanId, layoutIdentity, paragraphIndex, originalStart, originalEnd)`** (original auto-extracted UTF-16 span within that exact `TextLayout` instance). | Moving aim to another word *inside the same original sentence* preserves the edit and recomputes cloze around the new word. Moving to a word in an expanded neighboring paragraph opens that paragraph's own original sentence; returning to the original paragraph restores its saved override. Cleared on `resetScan()` / `closeScan()` / language change. |
| D8 | **Cloze resolution & manual rematching** | Boundary-only edits keep exact source offsets (no rematching). Manual edits rematch deterministically: in spaced scripts (`wordSeparator != ""`), require whole-word boundaries; in unspaced scripts (`ja`/`zh`/`yue`/`th`/`km`), match substring (respecting cluster boundaries for `th`/`km`); pick match closest to original offset, tie-breaking to **earlier** occurrence. If absent: `prefix = ""`, `body = ""`, `suffix = edited` (never fail) and show a subtle inline notice in Phase 2 that the word was not found so Anki highlight will be empty. | Concatenating `prefix + body + suffix` always equals the effective sentence text. Unit-test 0, 1, multiple, tie-break, and substring-inside-word cases. |
| D9 | **Draft OCR refinement & view guards** | Disable opening while `state.pending` (cloud OCR refining an on-device draft), matching AI and Translate guards. Independently validate in Kotlin that `shownLookup` is current, not pending, not in pushed history, and matches the active `noteSourceId` / `sentenceRevision` on both open and commit. | Handles retained draft lookups cleanly when final OCR misses the aim (`shownLookup.layout` is read, not blindly `this.layout`). |
| D10 | **Validation, line breaks & size cap** | Disable `Done` while text is empty, whitespace-only, or invisible-format-only (preserving meaningful ZWJ/ZWNJ/combining marks inside real text). Collapse line breaks (`\r\n`, `\r`, `\n`, `\u2028`, `\u2029`) on commit into a single line using `paragraphJoinSeparator`. Enforce a **2,000-character** safety limit in Phase 2 and "Load more" with an inline limit message without silently truncating user text. | Prevents empty cards, runaway furigana/network cost, and accidental multi-line breaks in Anki/AI/translation. |
| D11 | **App text & single-block input** | App text (`OcrEngineType.ACCESSIBILITY`) allows stepping into neighboring App text nodes (skipping blank ones), never mixing with OCR blocks. When only 1 block / 1 segment exists, boundary buttons are disabled cleanly while `✎ Edit text` remains active. | Works cleanly in pure App text mode and mixed App text + OCR mode. |
| D12 | **Beyond `±2` paragraphs** | Start with `±2` neighboring paragraphs; pressing `Start +` or `End +` at the loaded edge automatically loads the next paragraph in the same source family (within the per-side safety budget) and immediately includes it, eliminating bulky `"Load more"` pill buttons. | Stored overrides record stable layout source endpoints (paragraph ID + UTF-16 offset), never slice-relative indices that shift when earlier blocks load. |
| D13 | **Window host, scrim & dismissal** | Hosted in a lightweight translucent helper `Activity` (`SentenceEditorActivity`, `excludeFromRecents="true"`, `taskAffinity=""`, `adjustResize`) while concealing and restoring the dictionary popup and bubble (matching `ImagePickerActivity`). Subtle dim scrim outside the card (flat/transparent on e-ink); **tapping outside the card**, Back, or Cancel closes immediately whenever `!state.isDirty` (including from `Text` tab), and asks discard confirmation only when `state.isDirty`. Forced closures (rotation ending scan, screen off, new scan, renderer loss, service unbind, foreground app switch) discard the draft cleanly. | Guarantees uncovered, clickable 3-button Android nav bar, native keyboard above nav bar, native floating Copy/Paste ActionMode, and native Android 13–15 Predictive Back on all OEMs including MagicOS 9. |
| D14 | **Reopen, Reset & No-op** | Three distinct states: auto-extracted OCR sentence, last saved override, and current draft. Reopening a saved manual override opens directly in `Text` tab with its exact text. Switching `Text` → `Boundaries` is instant when unmodified, or confirms discarding manual edits when modified. Header `↺` Reset restores auto boundaries (confirming first if discarding unsaved manual edits). All resets take effect only on `Done`. Unchanged `Done` is a no-op (keeps prior override); `Reset` → `Done` removes override and clears `✎`. | Reopening a saved manual override and choosing `Boundaries` returns to the auto-extracted boundaries (since no prior boundary-only selection is active). |
| D15 | **Eligible views & compact mode** | Disabled/hidden when `showSourceText` is OFF (compact mode, matching `copy-sentence`); update `popup_show_source_hint` across all 27 locales to mention hiding sentence copy and sentence editing. Enabled on root dictionary results AND root kanji cards (when OCR sentence exists). Disabled on pushed dictionary-link/kanji views (`history.length > 0`), error/no-results messages, and in-app `SearchScreen` (`embedded = true`). | Keeps compact mode uncluttered and matches existing header/sentence-copy policy. |
| D16 | **Post-apply behavior** | On committing a changed sentence: **hide** any visible translation box and cancel in-flight translation requests (no automatic network request; keep exact-text cache in `PopupTranslationSession` for instant revert). Cancel any in-flight AI request (close panel if loading without prior answer; stop spinner if regenerating). If a completed AI answer is already visible in `#ai-panel`, **keep it visible** with a `"Sentence changed"` banner and a **Regenerate** button that runs the scenario on the new sentence (disable/hide Regenerate if sentence context was lost for a `{sentence}`-only scenario). Recompute `hasSentenceContextFlow`, refresh popup header `✎` & copy text, and re-run Anki duplicate checks. | Never fires unexpected paid AI calls on apply while keeping an open AI explanation readable until the user chooses to refresh. |

---

## Architecture & Scope

### 1. Exact Source Extraction, Segmentation & Cloze Model (`core/common` + `core/anki`)
- **`core/common/language/`**:
  - Add `val paragraphJoinSeparator: String get() = wordSeparator` to `LanguageSupport`.
  - Override `override val paragraphJoinSeparator: String = " "` in `SegmentedLanguageSupport` (covers Thai and Khmer).
  - Add `open val softClauseBreaks: Set<Char> get() = emptySet()` on `LanguageSupport`, overridden in `JapaneseSupport`, `ChineseSupport`, and `CantoneseSupport` to `setOf('、', '，', '；')` (and check whether any other CJK punctuation should be included).
- **`core/anki/note/Sentence.kt`**:
  - Add `data class ExtractedSentence(val sentence: Sentence, val rawStart: Int, val rawEnd: Int, val trimmedStart: Int, val trimmedEnd: Int, val wordStart: Int, val wordEnd: Int)` and `Sentence.extractWithRanges(...)` so `Sentence.extract(...)` simply delegates to `extractWithRanges(...).sentence` — guaranteeing **100% identical output** for untouched defaults!
- **`core/anki/note/SentenceSegments.kt`** (pure Kotlin, JVM-tested):
  - **Stable layout endpoints:** `data class SourceEndpoint(val paragraphIndex: Int, val utf16Offset: Int)` and `data class SourceSpan(val start: SourceEndpoint, val end: SourceEndpoint)`.
  - **Context ordering & slicing:**
    - Accept all non-blank paragraphs from the same source family (`ACCESSIBILITY` vs OCR) in a `TextLayout`, ordered by page reading order (sharing the vertical-majority right-to-left / horizontal top-to-bottom + LTR/RTL sorting logic with `TextSelectionModel` without clipping to viewport!).
    - Start with `±2` paragraphs around the aimed paragraph, supporting incremental `loadMoreBefore()` / `loadMoreAfter()` up to the 2,000-character preview safety cap.
  - **Segment construction:**
    - Split each paragraph into segments using `LanguageSupport` rules (`endsSentence`, `quotePairs`, `softClauseBreaks`, Thai/Khmer spaces & newlines), preserving exact UTF-16 source ranges `(paragraphIndex, startOffset, endOffset)` and delimiter ownership (quotes/closing punctuation stay attached to their segment).
    - Guarantee the untouched default `Sentence.extractWithRanges(...)` span aligns cleanly to exact segment boundaries `(defaultStartSeg..defaultEndSeg)` — if a quote, abbreviation, decimal, OCR separator, or matched word would otherwise straddle a segment boundary, keep that span indivisible (merging across soft breaks that fall inside the matched word or protected default range).
    - Mark the target segment range `[targetSegStart..targetSegEnd]` (covering the entire matched word, even if multi-word or repaired hyphenation) so boundary shrinking can never exclude the looked-up word.
  - **Assembly (`assemble(startSeg, endSeg)`):**
    - Joins segments using exact source text within each paragraph (preserving exact original separators/punctuation) and `joinBetweenParagraphs(prevText, nextText, language)` at paragraph boundaries (preserving punctuation, inserting `paragraphJoinSeparator` unless adjacent whitespace already exists, and inserting `" "` between two Latin/ASCII alphanumeric runs in CJK).
    - Computes exact `Sentence(prefix, body, suffix)` directly from the protected matched range's offsets inside the assembled text (zero rematching for boundary-only edits!), applying `variantMatched` hyphen repair on `body` identically to `Sentence.extract()`.
  - **Manual text normalization & cloze (`resolveManual(rawInput, originalBody, expectedOffset, language)`):**
    - Normalizes line breaks (`\r\n`, `\r`, `\n`, `\u2028`, `\u2029`) to single line via `paragraphJoinSeparator` (collapsing adjacent redundant horizontal spaces cleanly around the collapsed break) and trims outer whitespace.
    - Rejects empty, whitespace-only, or invisible-format-only strings (`isMeaningfulText`: at least one code point that is not whitespace and not Unicode `Cf`/`Cc`/`Cn`/`Zl`/`Zp` control/format), while keeping ZWJ/ZWNJ/combining marks intact inside meaningful text.
    - Rematches `originalBody` deterministically:
      - Spaced scripts (`wordSeparator.isNotEmpty()`): require whole-word boundaries around the match (neither preceding nor following code point is a letter, digit, combining mark, or word connector).
      - Unspaced scripts: substring match; for `SegmentedLanguageSupport` (Thai/Khmer), require valid cluster boundaries (`isClusterStart`) at match start/end where applicable.
      - Pick match with minimum `abs(matchStart - expectedOffset)`; on exact tie, pick **earlier** index.
      - If no match: return `Sentence(prefix = "", body = "", suffix = normalized)` with `wordFound = false`.

### 2. In-Memory Override Store & Revision Tracking (`overlay/`)
- **`SentenceOverrides.kt`**:
  - Key: `data class SentenceKey(val scanId: Int, val layoutIdentity: Int, val paragraphIndex: Int, val originalStart: Int, val originalEnd: Int)` (using `System.identityHashCode(layout)` alongside a weak/direct reference check or monotonic `layoutId` assigned when `TextLayout` enters `OverlayController` — a monotonic `layoutId: Long` on `LookupView` is collision-free!).
  - Value:
    ```kotlin
    sealed interface SentenceOverride {
        val text: String
        data class Boundaries(val span: SourceSpan, override val text: String) : SentenceOverride
        data class Manual(override val text: String) : SentenceOverride
    }
    ```
  - Monotonic `sentenceRevision: Long` incremented on every committed change (so `refreshPopup`, translation, AI, and Anki duplicate checks drop stale async work).
  - Cleared in `resetScan()` (which runs on `closeScan()`, new scan, `dock()`, and `detachOverlay()`) and on language change.
- **`OverlayController` integration**:
  - Assign a monotonic `layoutId: Long` whenever `onLayout()` or `attachPhoto()` produces a `TextLayout` and store it on `LookupView`.
  - `effectiveSentence(view: LookupView)` resolves `Sentence.extractWithRanges(...)` on `view.layout` + `view.start`, checks `SentenceOverrides` using `(scanId, view.layoutId, paragraphIndex, origStart, origEnd)`, and returns `EffectiveSentence(sentence, isModified, override, originalKey, wordStartOffset)`.
  - Pass `sentence`, `sentenceEditable`, `sentenceModified`, and `sentenceRevision` into `PageState.build(...)`.
  - Guard `onEditSentence(noteSourceId)` in Kotlin: ignore if `shownLookup == null`, `view.noteSourceId != noteSourceId`, `pending` (cloud OCR refining), `popup.isAudioEditorActive`, `textSelection.isShowing`, `externalImageUiActive`, `popupNotes.retainsContext`, or `sentenceEditor.isShowing`.

### 3. Native Modal Overlay Window (`overlay/ui/SentenceEditorOverlay.kt` + `OverlayWindows.kt`)
- **Window params (`OverlayWindows.sentenceEditorParams()`):**
  - `TYPE_ACCESSIBILITY_OVERLAY`, `PixelFormat.TRANSLUCENT`, `MATCH_PARENT × MATCH_PARENT`, `FLAG_HARDWARE_ACCELERATED`.
  - **No `FLAG_LAYOUT_NO_LIMITS`** (so Android dispatches real system bar & IME insets and `SOFT_INPUT_ADJUST_RESIZE` works properly!).
  - Phase 1: `FLAG_ALT_FOCUSABLE_IM` (focusable for Back key without opening IME).
  - Phase 2: clear `FLAG_ALT_FOCUSABLE_IM`, set `softInputMode = SOFT_INPUT_ADJUST_RESIZE or SOFT_INPUT_STATE_VISIBLE`, update layout via `windowManager.updateViewLayout`, request focus on `EditText` and open IME via `InputMethodManager`.
  - Apply `OnApplyWindowInsetsListener` (API 30+ `ime() | systemBars() | displayCutout()`) + fallback `usableBounds` / `onWindowsChanged` keyboard inset measurement for API 24–29 so the dialog card and its `Cancel` / `Reset` / `Done` footer stay reachable above the soft keyboard even in landscape or with 200% system font scale!
- **Visual design & theming (Light / Dark / E-ink):**
  - Full-screen root container with a very subtle dim scrim (`#26000000` light / `#38000000` dark; transparent or light flat backdrop without shadow/animation on e-ink) that consumes touches without dismissing.
  - Centered/upper-anchored Material-style card matching `BubbleMenu` / `TextSelectionOverlay` theme tokens (`ContextThemeWrapper` + system font scale + `accent` color from palette; e-ink: white background, 2 dp black border, bold/underlined highlight, zero animations/shadows).
  - **Header:** Title ("Sentence") + optional subtle character count indicator when approaching/exceeding 2,000 chars.
  - **Phase 1 body (scrollable):**
    - Context preview `TextView` (`dir="auto"`, selectable? plain styled `SpannableStringBuilder`): muted `before`, highlighted `selected` with target word bold/underlined, muted `after`, subtle `↵` markers between paragraphs.
    - Optional compact `Load more` buttons above/below (or inline at start/end of context) when more paragraphs exist in the same source family and within the 2,000-char limit.
    - Boundary control row (RTL-safe, labeled in reading order: start earlier/later, end earlier/later, with full localized `contentDescription` for TalkBack): `← +` / `−` (start edge) and `−` / `+ →` (end edge), cleanly disabled at outer edges or target segment boundary.
    - Secondary action link/button: `✎ Edit text`.
    - Footer row (always visible, pinned below scroll area): `Reset` (enabled when not at auto boundaries), `Cancel`, `Done`.
  - **Phase 2 body (scrollable):**
    - Native multiline `EditText` (`InputType.TYPE_CLASS_TEXT or TYPE_TEXT_FLAG_MULTI_LINE`, `imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_EXTRACT_UI` on API 26+, `textDirection = TEXT_DIRECTION_ANY_RTL`, plain text only — strip rich formatting on paste via `onTextContextMenuItem(android.R.id.pasteAsPlainText)` or `Editable` span cleanup).
    - Inline subtle warning text (hidden unless triggered):
      - When target word is not found in current text: `"Word not found in sentence; Anki highlight will be empty"`
      - When text exceeds 2,000 characters: `"Maximum 2,000 characters"` (keeps user's text intact; disables `Done` until trimmed).
    - Secondary action row: `← Back to boundaries` (confirms if manual edits exist) and `↺ Reset` (restores auto OCR sentence & returns to Phase 1).
    - Footer row (pinned above IME): `Cancel`, `Done` (disabled when blank/invisible-only or over 2,000 chars).
- **Back key, Predictive Back & Lifecycles:**
  - Handle both `dispatchKeyEvent(KEYCODE_BACK)` and API 33+ `OnBackInvokedCallback`:
    - If IME is visible in Phase 2: hide IME first and keep modal open.
    - Else if an inner confirmation dialog (Discard changes / Back to boundaries) is open: dismiss that inner dialog.
    - Else if draft is dirty: show inline/nested confirmation ("Discard changes?" / "Keep editing" / "Discard").
    - Else: dismiss cleanly and notify `onCancel` (which restores popup WebView focus and re-enables outside-tap catcher & bubble visibility/interaction).
  - Register `ACTION_SCREEN_OFF` receiver (dismissing cleanly on screen off, matching `BubbleMenu` / `TextSelectionOverlay`).
  - While `SentenceEditorOverlay` is showing: temporarily disable popup outside-tap catcher and hide/block bubble touches (similar to `TextSelectionOverlay`).
  - Force-dismiss cleanly (discarding unsaved draft) in `closePopup()`, `closeScan()`, `detachWindows()`, `onConfigurationChanged()` (when scan closes/resizes), `onForegroundApp()`, `onAudioEditorVisibilityChanged(true)`, and `LookupPage` renderer crash.
  - Never log raw sentence text, drafts, or overrides; never persist drafts across process death.

### 4. Popup Header, AI Stale Banner & JS Bridge (`popup.js`, `popup.css`, `LookupPage.kt`)
- **`PageState.kt` & `popup.js`**:
  - Add `sentenceEditable: Boolean = false`, `sentenceModified: Boolean = false`, `sentenceRevision: Long = 0L` to `StateDto`.
  - When `!embedded && history.length === 0 && state.sentenceEditable && !state.pending && !compact(state)`:
    - Set `role="button"`, `tabindex="0"`, `data-editable="true"`, `data-modified="true|false"` on `#source`, with localized `aria-label` (e.g. "Edit sentence" / "Edit sentence (edited)").
    - Render subtle `✎` badge inside `#source` when `sentenceModified` is true.
    - On click (or Enter/Space key): ignore if `window.getSelection()` has non-empty selected text (preserving long-press selection!) or if `state.pending`; close any open popup menu; call `ScreenlateBridge.onEditSentence(current.noteSourceId || '')`.
  - On returning from editor (commit or cancel): restore focus to `#source` if appropriate.
  - **`Popup.update(state)` & Translation / AI panel handling (D16):**
    - Track `sentenceRevision` alongside `termsKey(state)` and `state.sentence`.
    - When `state.sentence !== current.sentence` on `Popup.update(state)`:
      - Hide visible translation box (`clearTranslation()` — cancelling any loading translation and clearing `translation` state, without triggering a new request).
      - For `#ai-panel`:
        - If `aiPanelState` is currently `loading` with no prior answer: close panel (`closeAiPanel(true)`).
        - If `aiPanelState` is `loading` while regenerating over a prior answer: cancel in-flight request, stop loading spinner, and mark `aiPanelState.sentenceStale = true`.
        - If `aiPanelState` has a completed answer: keep panel open, set `aiPanelState.sentenceStale = true`, and show a compact banner at the top of `#ai-panel-body` (`"Sentence changed"` + `Regenerate` button, hidden/disabled if the scenario requires sentence context and `hasSentenceContext` is now false). Tapping Regenerate runs the same scenario on the new edited sentence and clears `sentenceStale`.
  - **Android 7 WebView syntax baseline:** verify `webview-syntax.test.mjs` passes (no disallowed syntax).

### 5. Anki Duplicate Check, `ScanNotes`, and Snapshot Consistency (`PopupNotes.kt`, `ScanNotes.kt`)
- **Materialize sentence & cloze in `PopupNotes.markNotes()`:**
  - Right now `Popup.allNoteData(markers, true)` omits `sentence`, `cloze-prefix`, `cloze-body`, `cloze-suffix`.
  - Share a small helper `putSentenceValues(sentence, values)` between `markNotes()` and `runPrepareNote()` so first-field templates using `{sentence}` or `{cloze-*}` run accurate duplicate checks!
  - If the first field uses `{sentence-translation}`: check `translationSession.getTranslation(sentence.text)` (zero network calls!) — if unavailable, do NOT issue an implicit network translation for a duplicate badge; treat as unchecked/not-duplicate cleanly without crashing or false blocking.
- **Sentence-aware `ScanNotes` & stale target clearing:**
  - When the first field depends on sentence/cloze/furigana markers, key `ScanNotes` by `(term, effectiveSentence)` instead of `term` alone so adding word X in Sentence 1 does not falsely mark word X as `"added"` after editing to Sentence 2 (or aiming at word X in another sentence).
  - Add `PopupNotes.onSentenceChanged()`: cancels in-flight `duplicateJob`, clears `openableNotes`, and re-runs `markNotes()` against the updated sentence snapshot.
- **Snapshot isolation & `noteSourceId`:**
  - Increment `noteSourceId` (or pair `noteSourceId` with `sentenceRevision`) on sentence commit so a `+` tap racing between Kotlin commit and WebView redraw cannot mix an old JS payload with a new Kotlin sentence (or vice versa).
  - Already-prepared notes (`onPrepareNote` / `CropEditor` / `AudioEditor`) keep their frozen `NoteContext` snapshot unchanged; opening the sentence editor is blocked while a prepared note is active (`popupNotes.retainsContext`).
  - Keep `AudioEditor` trim state completely independent of text edits.

### 6. Localization (All 27 Locales)
- **`app/src/main/res/values*/strings.xml`** (all 27 locales):
  - Update `popup_show_source_hint` to state clearly that turning it off also hides sentence copying and sentence editing (in addition to starting with the first entry and moving controls to its action row).
- **`overlay/src/main/res/values*/strings.xml`** (all 27 locales):
  - Short, dry strings:
    - `overlay_sentence_editor_title` ("Sentence")
    - `overlay_edit_sentence` ("Edit sentence")
    - `overlay_edit_sentence_modified` ("Edit sentence (edited)")
    - `overlay_sentence_expand_start` / `overlay_sentence_shrink_start` / `overlay_sentence_expand_end` / `overlay_sentence_shrink_end` (accessible labels for TalkBack, reading-order wording for RTL)
    - `overlay_sentence_load_more` ("Load more")
    - `overlay_sentence_edit_text` ("Edit text")
    - `overlay_sentence_back_to_boundaries` ("Back to boundaries")
    - `overlay_sentence_reset` ("Reset")
    - `overlay_sentence_done` ("Done")
    - `overlay_sentence_cancel` ("Cancel")
    - `overlay_sentence_discard_title` ("Discard changes?")
    - `overlay_sentence_discard_message` ("Your changes to this sentence will be lost.")
    - `overlay_sentence_discard_confirm` ("Discard")
    - `overlay_sentence_keep_editing` ("Keep editing")
    - `overlay_sentence_back_to_boundaries_confirm` ("Discard manual edits and return to boundary selection?")
    - `overlay_sentence_word_missing` ("Looked-up word not found in sentence; Anki highlight will be empty.")
    - `overlay_sentence_too_long` ("Maximum %1$d characters.")
    - `overlay_ai_sentence_changed` ("Sentence changed")

---

## Edge Cases & High-Value Regression Scenarios

1. **Default fidelity across tricky punctuation:** Quotes, `Mr.`, `т.д.`, `3.14`, `?!`, Thai NBSP (`\u00A0`), Japanese soft commas (`、`), Khmer `។` → untouched `Done` yields byte-for-byte identical text and cloze as `Sentence.extract()`, and stepping is reversible while preserving punctuation.
2. **Soft break / repaired hyphenation / non-BMP characters:** Matched phrase crossing a soft break or repaired hyphenation with a non-BMP character (emoji / Extension B kanji) before it → full match stays protected in selection and exact UTF-16 cloze offsets survive boundary expansion.
3. **Manual rematching:** Repeated match with new leading context, equal-distance tie-break (picks earlier), substring inside another word in spaced scripts (rejected), and removed match (safe empty cloze + inline notice). Concatenating `prefix + body + suffix` always yields effective text.
4. **Dynamic Load more + Reopen + Override lifetime:** Load earlier and later paragraphs twice on each side, save, reopen (exact endpoints preserved), move to another word in same sentence (keeps override, updates cloze), move to word in expanded neighbor (opens neighbor's own sentence), return to original sentence (restores override), reset → `Done` (removes override & `✎`). Same-coordinate paragraphs across different layout versions never collide.
5. **In-flight Translation / AI / Copy / Anki:** Start translation or AI, edit sentence while reply is delayed, commit → stale replies are dropped, visible translation hides (cache kept for revert), completed AI panel stays visible with `"Sentence changed"` + Regenerate, Copy and Anki use committed snapshot, prepared notes keep original snapshot.
6. **Anki first field using `{sentence}` / `{cloze-*}` / `{sentence-furigana}`:** Same term in two different sentences → duplicate badge, `+`/`📖` action, `ScanNotes`, and final write all agree under `PREVENT`, `NEW`, and `OVERWRITE` (including existing-note audio preservation).
7. **Retained draft layout & lifecycle teardown:** Open editor on a retained draft lookup after final OCR missed the aim; rescan, rotate, lock screen, switch app, or lose WebView renderer before `Done` → no commit reaches the new view; window, input focus, bubble, and outside-tap catcher recover cleanly.
8. **Landscape + IME + Large font + Accessibility + E-ink + RTL:** Bottom-aligned popup in landscape with keyboard open and 200% font scale → `Cancel` / `Done` stay reachable above IME; outside tap ignores; Back hides IME first, then confirms if dirty; TalkBack labels, RTL with embedded Latin, e-ink flat styling, and Android 7 window/JS baselines all pass.
9. **Paste safety & privacy:** Pasting HTML markup, CRLF/LF multi-line text, emoji sequences, ZWJ/ZWNJ, invisible-only characters, and >2,000-character blocks → plain text only, line breaks collapsed cleanly by language on commit, no broken surrogate pairs, no silent truncation, and zero raw text in logs or persisted state.

---

## Verification Plan

1. **JVM unit tests (`core:common`, `core:anki`, `overlay`)**:
   - `SentenceTest` & `SentenceSegmentsTest`: exact `Sentence.extract` fidelity, `ja`/`zh`/`yue`/`th`/`km`/`en`/`ru`/`ar` splitting & joining, abbreviations/decimals/quotes/NBSP/non-BMP, `±2` + Load more, stable `SourceSpan` across prepends, whole-word manual rematch, tie-break, missing word, line-break collapsing, invisible-only rejection, 2,000-char limit.
   - `SentenceOverridesTest`: keying by `(scanId, layoutId, paragraphIndex, origStart, origEnd)`, persistence within same sentence, isolation across neighbor/different layouts, clearing on scan close.
   - `PopupNotes` & `ScanNotes` tests: first-field `{sentence}`/`{cloze-*}`/`{sentence-furigana}` duplicate checks, sentence-scoped `ScanNotes`, `{sentence-translation}` badge safety (no implicit network calls).
   - `TranslationsTest`: validates all 27 locales (XML, placeholders, completeness).
2. **Page script tests (`scripts/page-tests`)**:
   - `#source` button semantics, `✎` modified badge, disabled while `pending` / `compact` / pushed `history` / `embedded`, long-press text selection guard.
   - `Popup.update` on sentence change: hides visible translation, cancels in-flight AI or marks completed AI panel with `"Sentence changed"` + Regenerate, updates `copy-sentence`.
   - `webview-syntax.test.mjs` Android 7 syntax check.
3. **Full Gradle gate**:
   - `./gradlew assembleDebug testDebugUnitTest lintDebug assembleDebugAndroidTest :build-logic:convention:test :app:lintVitalRelease`
4. **Device / emulator verification (`ai/test-model.md`, API 30 emulator)**:
   - Add new cases to `ai/test-model.md`.
   - Test Thai intra-sentence spaces, vertical Japanese multi-paragraph manga, App text neighbor stepping, Phase 2 IME positioning in portrait & landscape with bottom popup, subtle dim scrim & outside-tap ignore, IME-first Back + dirty confirmation, Reset / Back to boundaries, AI stale banner + Regenerate, Anki `{sentence}` export + duplicate check, light/dark/e-ink themes, RTL.
5. **Iterative adversarial code review & Dev delivery**:
   - Run an independent code review over the full diff, verify every finding against live code/tests to filter out false positives, fix confirmed defects, and repeat review rounds until zero critical/high issues remain.
   - Build and verify the minified ARM64 Dev APK (`com.vpr.screenlate.debug`, debug-signed, R8-minified, diagnostics enabled, ZIP-aligned, SHA-256 + mapping saved in `testdata/local-research/builds/`).
