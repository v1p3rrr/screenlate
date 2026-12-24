# Plan: Editable Sentence Scope in the Popup (2026-12-24)

## Motivation

On languages where sentence boundaries are ambiguous (especially **Thai**, where spaces separate both sentences and intra-sentence clauses/pauses), and whenever OCR splits a single sentence across multiple paragraphs (e.g., staggered vertical manga speech bubbles or wrapped subtitles), automatic sentence extraction in `Sentence.extract()` cannot always pick the exact right span.

Users want to tap the source header text in the popup to inspect the surrounding context, expand/shrink the sentence boundaries in 1–2 taps without opening the keyboard, or switch to manual text editing when needed (e.g., OCR typos or mid-segment splits). The edited sentence must flow consistently to **Anki export, AI scenarios, popup translation, and sentence copy**.

---

## Decision Table (Binding)

| # | Decision | Choice | Notes |
|---|---|---|---|
| D1 | **UX Pattern** | **Two-phase editor**: Phase 1 = read-only context preview (before / highlighted / after) + `← +` / `−` and `−` / `+ →` boundary buttons + `✎ Edit text` link. Phase 2 = `<textarea>` with assembled sentence, `← Back to boundaries (resets text)`, `↺ Reset`, and `Done`. | Avoids conflicts between manual text edits and boundary stepping. No keyboard pops up during Phase 1. |
| D2 | **Entry point** | Tapping the popup header `source` text (`popup.js:331-339`, currently read-only with no click handler). | Shows a subtle `✎` indicator / dot when the sentence differs from the auto-extracted one. No new permanent icon in the crowded header row. |
| D3 | **Neighboring OCR paragraphs** | Include **`±2` neighboring `Paragraph`s** from the same scan, ordered using the page's reading order (`TextSelectionModel` — right-to-left vertical order for manga pages where the majority of paragraphs are vertical). | Show a subtle `↵` / divider marker between chunks from different `Paragraph`s so block boundaries stay clear. |
| D4 | **Segment splitting per language** | Reuse `LanguageSupport` rules: **Thai/Lao/Khmer** → spaces & newlines; **CJK (`ja`/`zh`/`yue`)** → sentence terminators (`。！？…\n`) + soft clause breaks (`、` `，` `；`); **Spaced scripts (`en`/`ru`/etc.)** → `support.endsSentence()` terminators (`!`, `?`, `.`, `…`, `;`, `\n`, respecting abbreviations/decimals). | Works logically across LTR and RTL (`dir="auto"`) with no reversed-arrow confusion. |
| D5 | **Joining paragraphs & punctuation** | Preserve original punctuation between segments/paragraphs (e.g. a period must stay intact). Join with `support.lineEndSeparator` / `support.wordSeparator` (`""` for `ja`/`zh`/`yue`, `" "` for spaced languages). **Explicit nuance for Thai:** verify whether joining two adjacent Thai `Paragraph`s uses `" "` (since spaces separate sentences/clauses in Thai, unlike `wordSeparator = ""`). | Document and unit-test joining for `ja`, `zh`, `en`, `ru`, and `th`. |
| D6 | **Consumers of edited sentence** | **All** consumers of the current popup view use the edited sentence: Anki (`{sentence}`, `{cloze-prefix}`, `{cloze-body}`, `{cloze-suffix}`, `{sentence-furigana}`, `{sentence-translation}`), AI scenarios (`{{sentence}}`), popup translation button, and header copy-sentence button. | Recompute `{sentence-furigana}` on the edited text, never the stale original. |
| D7 | **Lifetime & caching** | In-memory map **per scan**, keyed by **`(paragraphIndex, originalStart, originalEnd)`** (the original auto-extracted sentence span). | Moving aim to another word *inside the same original sentence* preserves the user's edit and recomputes cloze around the new word. Moving to a different sentence starts fresh. Cleared in `onClosed()`. |
| D8 | **Cloze degradation** | If only boundaries changed, keep exact word indices. If manual text edit changed/removed the target word (`body`): **never fail** — pass edited text to `{sentence}`, AI, and translation; if `body` occurs once, split around it; if multiple times, pick the match closest to the original offset; if absent, set `prefix = ""`, `body = ""`, `suffix = edited`. | Unit-test 0, 1, and multiple occurrences. |
| D9 | **Draft OCR refinement** | Disable opening the sentence editor while `state.pending` (cloud OCR refining an on-device draft), matching the existing guard for AI and Translate buttons. | Prevents late Lens OCR from silently clobbering an active edit. |
| D10 | **Empty `<textarea>` in Phase 2** | Disable the **`Done`** button while the manual text field is empty/blank. | Prevents accidentally saving an empty sentence to Anki/AI; user can tap `↺ Reset` instead. |
| D11 | **Single-paragraph / `app_text` input** | Show only the available paragraph; boundary buttons are disabled at the edges (or when there is only 1 segment), while **`✎ Edit text`** remains active. | Works gracefully without requiring OCR neighbors. |
| D12 | **Beyond `±2` OCR paragraphs** | Start with `±2` neighboring paragraphs, and when the user reaches either edge while more paragraphs exist in the same scan, show a compact **"Load more"** action on that side to pull in the next paragraph (`±3`, `±4`, …). | Keeps initial editor compact while still handling rare 4–5 block OCR splits. |
| D13 | **Window placement (separate overlay window)** | Open the sentence editor in its **own separate overlay window / modal** (similar to `BubbleMenu` / `CropEditor`), **not** inline inside the popup WebView. | When the popup sits at the bottom of the screen, an inline `<textarea>` would collide with the soft keyboard (IME). A separate window stays anchored above the keyboard in the upper/center area with `ADJUST_RESIZE` and keeps the popup's own `FLAG_NOT_FOCUSABLE` untouched. |

---

## Architecture & Scope

### 1. Segment & Join Model (`core/anki` + `core/common`)
- Add a pure, unit-tested helper (e.g. `SentenceSegments.kt` in `core/anki/note/`):
  - Input: neighboring paragraphs (`±2` around current paragraph in reading order), current paragraph index, looked-up word range `(start, length)`, `Language`, and optional `variantMatched`.
  - Output:
    - `segments: List<SentenceSegment>` (each with `text`, `paragraphIndex`, `joinBefore`, `isParagraphBreak`)
    - `defaultStartSeg`, `defaultEndSeg` (matching the existing `Sentence.extract()` result!)
    - `targetSegStart`, `targetSegEnd`, `targetCharOffset`
    - `buildSentence(startSeg, endSeg)` — joins selected range cleanly preserving punctuation
    - `resolveCloze(editedText, originalBody, originalOffset)` — implements D8
- Expose `val paragraphJoinSeparator: String get() = wordSeparator` (or override to `" "` in `ThaiSupport.kt` / `SegmentedLanguageSupport` as appropriate — verify Lao/Khmer too).

### 2. In-Memory Override Store (`overlay/`)
- Add a small state holder (e.g., `SentenceOverrides.kt`) owned by `OverlayController` / cleared on `onClosed()` (and on new scan / language change):
  - Key: `SentenceKey(paragraphIndex: Int, originalStart: Int, originalEnd: Int)`
  - Value: `SentenceOverride(text: String, startSeg: Int?, endSeg: Int?, isManual: Boolean)`
- When building `NoteContext` (`PopupNotes`), `translation`, AI prompt context, and header copy text, always resolve the effective `Sentence` through this override store.
- When `PopupNotes.onPrepareNote` fires, freeze the resolved `Sentence` immediately (just like today's `NoteContext`).

### 3. Separate Overlay Window, Focus & Back Key (`overlay/ui/`)
- Implement the editor as its **own overlay window** (e.g., `SentenceEditorOverlay.kt`, following `BubbleMenu.kt` / `CropEditor.kt` patterns) rather than toggling `FLAG_NOT_FOCUSABLE` on the popup WebView (D13):
  - **Phase 1:** window uses `FLAG_NOT_FOCUSABLE` (or standard menu flags) and anchors cleanly over the screen.
  - **Phase 2 (`✎ Edit text`):** window clears `FLAG_NOT_FOCUSABLE` and positions itself in the upper/center area with `SOFT_INPUT_ADJUST_RESIZE`, so the `<textarea>`, `↺ Reset`, and `Done` stay visible **above** the soft keyboard even when the lookup popup is at the bottom of the screen.
  - Dismissing/closing the editor cleanly removes its window and restores the popup untouched.
- **Back key handling:** Android Back closes only the sentence editor window (never the whole scan/popup).
- **No-op edits:** if `Done` is tapped with unchanged boundaries/text, do not record an override, do not show `✎`, and do not invalidate cached translation or duplicate checks.
- **Language/theme/scan change:** close the editor window cleanly on `onClosed()`, `onPopupForceClosed()`, or language/theme change.

### 4. Popup UI (`overlay/src/main/assets/popup/popup.js`, `popup.css`)
- Make the header `source` element clickable when `!state.pending && hasSentenceData`:
  - Add subtle `cursor: pointer`, accessible `role="button"` / `aria-expanded`, and a small `✎` indicator when `isModified`.
- Compact expandable panel below header:
  - **Phase 1:** context preview (`before` muted, `selected` highlighted with target word underlined, `after` muted, `↵` at paragraph boundaries), boundary buttons `← +` / `−` and `−` / `+ →` (disabled cleanly at edges and never allowed to shrink past the segment containing the target word), `✎ Edit text` link, `↺ Reset`, `Done`.
  - **Phase 2:** `<textarea dir="auto" rows="3">`, `← Back to boundaries (resets text)` link, `↺ Reset`, `Done`.
- **Android 7 WebView syntax baseline:** keep ES syntax compatible with `webview-syntax.test.mjs` (no `??`, no optional chaining if disallowed).
- **E-ink mode (`[data-theme="eink"]`):** flat 1px border, bold/underline/inverted highlight instead of translucent tints, no shadows or animations.
- **RTL support (`dir="auto"`):** apply logical alignment; verify buttons still make clear sense in Arabic/Hebrew/Persian/Urdu.
- **Long paragraphs:** cap panel height (`max-height` with `overflow-y: auto`) so `Done` and `Reset` always stay visible on screen.

### 5. Invalidation & Side Effects on Commit
- On tapping **`Done`** (or applying an edit):
  - Persist override into `SentenceOverrides` keyed by `SentenceKey`.
  - Clear any cached **popup translation** for the old sentence (so tapping Translate fetches the new one instead of showing a stale translation).
  - If an **AI panel** is already open showing output for the old sentence, mark it stale or show a small hint / let the user re-run (do not silently claim the old answer matches the new sentence).
  - If Anki duplicate check markers include `sentence` / `sentence-furigana` / `sentence-furigana-plain`, re-run `markNotes()`.
  - Keep `AudioEditor` completely independent (audio trimming uses PCM timestamps, not text boundaries).

### 6. Localization (All 27 Locales)
Add short, dry strings to `overlay/src/main/res/values*/strings.xml`:
- Editor title / aria-label ("Sentence")
- Expand / shrink boundary labels (for accessibility)
- "Edit text"
- "Back to boundaries (resets text)"
- "Reset" (reuse existing if available)
- "Done" (reuse existing if available)
- Optional notice when manual edit removed the target word ("Word not found in sentence; cloze left empty")

---

## Edge Cases Checklist

1. **Vertical manga with staggered lines split across 2–3 `Paragraph`s** → covered by D3 (`±2` neighboring paragraphs in `TextSelectionModel` reading order).
2. **Thai/Lao/Khmer spaces inside sentences** → spaces become segment boundaries; 1–2 taps include surrounding clause/sentence.
3. **Punctuation between paragraphs** (e.g., period or comma at line end) → preserved verbatim when joined.
4. **Target word appears 2+ times in edited sentence** → pick occurrence closest to original offset.
5. **Target word edited/deleted in Phase 2** → safe cloze degradation (D8), never throws or blocks Anki/AI/translate.
6. **Switching to another word inside the same original sentence** → keeps edited sentence via `SentenceKey(paragraphIndex, originalStart, originalEnd)` (D7).
7. **Switching to a word in a different sentence or closing scan** → resets cleanly; no memory leaks across scans.
8. **Empty text in `<textarea>`** → `Done` button is disabled while text is empty/blank (D10).
9. **Outside tap while editing** → prevent accidental loss/dismiss while IME keyboard is open (or commit/dismiss cleanly on explicit close).
10. **IME keyboard + `FLAG_NOT_FOCUSABLE`** → cleared only during Phase 2 and always restored on dismiss/crash/close (`onPopupForceClosed()` / `onClosed()`).
11. **Draft OCR refinement (ML Kit → Lens)** → edit entry disabled while `state.pending` (D9).
12. **Prepared Anki note (`+` long-press menu)** → freezes edited sentence when `+` is pressed.
13. **E-ink / small screens / font scaling** → scrollable body, pinned action row, high-contrast flat styling.
14. **Sentence copy button & AI prompt `{{sentence}}`** → read the overridden sentence, not the raw OCR sentence.

---

## Open Questions

All design decisions (D1–D13) are settled; ready for implementation in a dedicated session.

---

## Verification Plan

1. **Unit tests (`core/anki` + `overlay`)**:
   - `SentenceSegmentsTest`: splitting for `ja`, `zh`, `th`, `en`, `ru`, `ar`; abbreviations (`Mr.`, `т.д.`) not split; `±2` neighbor joining preserving punctuation; `ja`/`zh` join without space vs `th`/`en`/`ru` join with space.
   - `resolveCloze` tests: boundary-only edit, 1 match, multiple matches (closest offset), 0 matches (safe degradation).
   - `SentenceOverridesTest`: persists across words in same original sentence, isolated across different sentences, clears on `onClosed()`.
2. **Page script tests (`scripts/page-tests`)**:
   - Header click opens editor; disabled while `state.pending`; Phase 1 boundary stepping clamps to target segment; Phase 2 locks boundaries and back-to-boundaries resets manual text; `Reset` restores default; `Done` updates header badge and `copySentence`; Android 7 syntax baseline passes.
3. **Device verification (`ai/test-model.md`)**:
   - Thai screen with intra-sentence spaces (expand/shrink + Anki + AI + Translate).
   - Vertical Japanese manga bubble split across 2–3 paragraphs.
   - Phase 2 keyboard opening/closing, Back key closes editor first (not scan), `FLAG_NOT_FOCUSABLE` restored afterwards.
   - Dark, light, and e-ink themes; RTL sample.
