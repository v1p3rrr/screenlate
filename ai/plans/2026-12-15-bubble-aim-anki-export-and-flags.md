# Implementation Plan: Below-Finger Bubble Aim, On-Screen Text Selection, Colored Anki Export, Cross-Deck Duplicates, and Flag Region Localization

**Date:** 2026-12-15

**Status:** Implemented on `codex/sentence-audio-recording`. Verification is recorded in [status](../status.md).

**Target audience:** Any implementing agent (including smaller models). Every file path, symbol name, data contract, algorithm, edge case, and verification command below is verified against the repository.

---

## 0. Execution Guardrails (Read Before Touching Code)

1. **Check git branch & working tree first:**
   - Run `git status` and `git branch --show-current`. On Windows PowerShell where `git` may not be in default `PATH`, prepend `C:\Program Files\Git\cmd` to `$env:PATH`.
   - Do **not** revert, stage, or touch unrelated untracked or modified files in the working tree.
2. **Build & test environment (Windows PowerShell):**
   ```powershell
   $env:JAVA_HOME = "C:\Program Files\Java\jdk-21"
   $env:PATH = "C:\Program Files\Git\cmd;$env:PATH"
   ```
   - Gradle verification: `.\gradlew.bat assembleDebug testDebugUnitTest lintDebug :app:lintVitalRelease :build-logic:convention:test`
   - JS page-script tests (runs `node:test` + `jsdom` + WebView ES compatibility check `webview-syntax.test.mjs`): `npm --prefix scripts/page-tests test`
3. **Architecture & legal boundaries (`AGENTS.md`):**
   - **GPL-3.0 boundary:** GPL-3.0 code lives **only** in `dictionary:engine-hoshidicts` and `dictionary:render-yomitan`. Do **not** copy code out of `dictionary/render-yomitan/src/main/assets/yomitan-render/anki.js` into `overlay` or `core:anki`. Workstream 4 wraps `YomitanAnki.pronunciation(...)` output from `overlay/.../note.js` without duplicating GPL logic.
   - **No "Google Lens" in user-facing UI/docs:** Never write "Google Lens" in `strings.xml`, `docs/`, `README.md`, or UI copy (use "cloud recognition" or omit).
   - **Privacy:** Never log recognized text, selected text, looked-up words, or Anki note contents. Only log counts/booleans/types (e.g. `Copied ${text.length} characters`).
   - **JS WebView compatibility:** Keep `overlay/src/main/assets/popup/note.js` and `popup.js` compatible with older Android WebView (verified automatically by `overlay/src/test/js/webview-syntax.test.mjs`). Avoid `Object.hasOwn`, `Array.prototype.at`, `replaceAll`, or optional chaining if the syntax test rejects them — run `npm --prefix scripts/page-tests test` after every JS edit.
   - **27 interface locales:** Every new UI string must be added to `values/strings.xml` (English) and all 26 translated `values-*/strings.xml` folders (see `ai/notes/translations.md`). Escape apostrophes (`\'`) and check formatting placeholders (`%1$s`).
   - **No AnkiWeb sync / no live user data:** Never touch AnkiWeb accounts. Unit tests use fakes (`AnkiBackend`, `MemoryDataStore`).

---

## 1. Binding Decision Table

| # | Area | Decision | Key Constraint |
|---|---|---|---|
| D1 | Bubble aim UI | **Variant A** in `BubbleSettingsScreen`: 3-segment `Segments` (`Above \| Center \| Below`) + compact row of 3 `FilterChip`s for double-tap cycle (`[✓ Above] [✓ Center] [ Below ]`). | Default `aimMode = ABOVE_FINGER`, default `aimCycle = setOf(ABOVE_FINGER, BUBBLE_CENTER)`. |
| D2 | Bubble double-tap minimum | **Minimum 2 checked modes required** in the double-tap cycle chips. | Attempt to uncheck when `aimCycle.size <= 2` is a no-op (keep chip full-color, not disabled/greyed). If active `aimMode` is not in `aimCycle`, double-tap jumps to the first checked mode; otherwise advances cyclically in enum order (`ABOVE_FINGER → BUBBLE_CENTER → BELOW_FINGER`). |
| D3 | Bubble aim geometry | Symmetric below offset: `cy + (bubbleSize / 2f + AIM_GAP_DP * density)` (`AIM_GAP_DP = 20f`), drawn on `LayerView` identically to `ABOVE_FINGER`. | `bubbleView.showCenterDot = settings.aimMode == AimMode.BUBBLE_CENTER`. |
| D4 | Colored Anki export toggle | **Per-language toggle in Anki settings** (`AnkiSettings.pronunciationColorsInAnki = false`), affecting existing markers without editing templates. | Shown only for languages where `language.pronunciationColorStrings != null` (`JAPANESE`, `CHINESE`, `CANTONESE`). |
| D5 | Colored Anki export markers | **Japanese:** `{pitch-accents}`, `{pitch-accent-graphs}`, `{pitch-accent-graphs-jj}`, `{pitch-accent-positions}` (each accent pattern colored by its own pitch category). **Chinese & Cantonese:** `{reading}`, `{furigana}`, `{sentence-furigana}` (each syllable colored by its tone). | `{expression}`, `{pitch-accent-categories}`, `{furigana-plain}`, `{sentence-furigana-plain}` are **never** colored. |
| D6 | Colored Anki HTML format | **Inline `style="color:#..."`** using balanced mid-tone hex colors legible on both light and dark Anki card themes. | No `<style>` tags injected into note fields; works in AnkiDroid, Desktop Anki, and AnkiMobile without card CSS changes. |
| D7 | Cross-deck duplicate policy | Generalize `AnkiSettings.duplicateScopeDeckOnly` (default **`true`**) to apply to **both `DuplicateBehavior.PREVENT` and `DuplicateBehavior.OVERWRITE`** when `duplicateScope == DuplicateScope.COLLECTION`. | Duplicate **only in another deck** → popup shows cross-deck indicator, tap adds a new note to the target deck (never blocking, updating, or moving the other deck's note). Duplicate in target deck (even if also in another deck) → target-deck duplicate takes priority under normal `PREVENT`/`OVERWRITE` rules. |
| D8 | Cross-deck subdeck semantics | Under `DuplicateScope.DECK_ROOT`, sibling subdecks in the same root tree (`Root::A` and `Root::B`) count as the target area and follow normal `PREVENT`/`OVERWRITE` rules. | The "current deck only" cross-deck rule applies only under `DuplicateScope.COLLECTION`. |
| D9 | Cross-deck popup visual & menu | New popup button state `duplicate_other_deck`: **dashed-book + solid `+` SVG icon** (`openOtherDeckAdd`) on a **faded/muted green pill**. | Tap adds a new note to the target deck. Long-press menu offers primary **"Add note"** + **"Open in another deck"** (opens existing note(s) in AnkiDroid). |
| D10 | Subdivision flag localization | Localize **all 6 ISO 3166-2 subdivision flag codes** (`es-ct`, `es-ga`, `gb-wls`, `gb-sct`, `ru-ta`, `ru-ba`) across all 27 interface locales. | Prevents raw `ES-CT` in Catalan's Flag dialog and gives localized names for TalkBack/tooltips everywhere. |
| D11 | Text selection entry point | Always-available **"Select text"** item in the floating bubble's long-press menu whenever recognized text is present, **replacing** `"Copy all recognized text"` (`overlay_copy_all`). Keep `"Copy this paragraph"`. | No extra Settings toggle needed; keeps bubble menu length unchanged; works on live screens (OCR + App Text) and Camera photos (`LookupSource.Photo`). |
| D12 | Text selection gesture | **Google Lens-style**: all recognized lines softly highlighted; **tap** selects a word, **drag** (including smooth diagonal sweeps across lines/paragraphs) selects a range live, and **two teardrop handles** adjust start/end character-by-character across lines and paragraphs (LTR, RTL, vertical Japanese `tategaki`). | Uses 2-stage Line-First Projection + line-stickiness hysteresis + grab-offset tracking (exact algorithm in Phase 5). |
| D13 | Text selection toolbar | Compact floating bar with single-line live OCR text preview + **Copy**, **Select all**, **Share**, **Close (`✕`)**. Remove obsolete `overlay_copy_all` from code and all 27 locales. | Copy & Share enabled only when selection is non-empty; bar flips to top safe area if selection covers bottom bar area. |
| D14 | Post-copy exit behavior | Pressing **Copy** copies text, shows toast (on API < 33 via existing `copyText`), **closes selection mode**, and **keeps the bubble floating** on the same scan. Back / Close (`✕`) also returns to the floating bubble. | Preserves `layout`, `frame`, and active `VideoAutoPause` pause state. |

---

## 2. Recommended Execution Order

Implement and verify in 5 independent, self-contained phases (smallest and lowest-risk first). Run the listed unit/JS tests after **each** phase before moving to the next:

1. **Phase 1:** Subdivision Flag Region Localization (`ES-CT` + 5 sibling codes)
2. **Phase 2:** Bubble Below-Finger Aim Position (`BELOW_FINGER`) & Double-Tap Cycle
3. **Phase 3:** Cross-Deck Anki Duplicate Handling & Dashed-Book Indicator
4. **Phase 4:** Colored HTML Export for Japanese Pitch Accent & Chinese/Cantonese Tones
5. **Phase 5:** On-Screen Interactive Text Selection Mode (replacing "Copy all recognized text")

---

## 3. Phase-by-Phase Execution Specs

### Phase 1: Subdivision Flag Region Localization (D10)

#### Exact Files to Modify
1. `overlay/src/main/res/values/strings.xml` and all 26 `overlay/src/main/res/values-*/strings.xml`
2. `overlay/src/main/java/com/vpr/screenlate/overlay/ui/Flags.kt`
3. `app/src/main/java/com/vpr/screenlate/languages/LanguagesScreen.kt`
4. `overlay/src/test/java/com/vpr/screenlate/overlay/ui/FlagsTest.kt`

#### Exact Implementation Steps
1. **Add 6 region string resources to all 27 `overlay` locales:**
   - `flag_region_es_ct` → `Catalonia` (ru: `Каталония`)
   - `flag_region_es_ga` → `Galicia` (ru: `Галисия`)
   - `flag_region_gb_wls` → `Wales` (ru: `Уэльс`)
   - `flag_region_gb_sct` → `Scotland` (ru: `Шотландия`)
   - `flag_region_ru_ta` → `Tatarstan` (ru: `Татарстан`)
   - `flag_region_ru_ba` → `Bashkortostan` (ru: `Башкортостан`)
2. **Update `Flags.kt`:**
   - Add map:
     ```kotlin
     private val regionNames = mapOf(
         "es-ct" to R.string.flag_region_es_ct,
         "es-ga" to R.string.flag_region_es_ga,
         "gb-wls" to R.string.flag_region_gb_wls,
         "gb-sct" to R.string.flag_region_gb_sct,
         "ru-ta" to R.string.flag_region_ru_ta,
         "ru-ba" to R.string.flag_region_ru_ba,
     )
     ```
   - Add public APIs:
     ```kotlin
     /** Localized region name resource for an ISO 3166-2 subdivision flag (e.g. `es-ct`), or null for countries/languages. */
     @StringRes
     fun regionNameRes(country: String): Int? = regionNames[country]

     /** The country or subdivision's localized name using [context] resources for regions not in [Locale]. */
     fun countryName(context: Context, country: String, locale: Locale = Locale.getDefault()): String =
         regionNameRes(country)?.let(context::getString) ?: countryName(country, locale)
     ```
   - Keep existing `fun countryName(country: String, locale: Locale = Locale.getDefault()): String` intact as the pure-JVM fallback.
   - Expose `internal val allCountries: Set<String> get() = drawables.keys` (or check directly in `FlagsTest`) so tests verify coverage.
3. **Update `LanguagesScreen.kt`:**
   - Add helper composable inside `LanguagesScreen.kt`:
     ```kotlin
     @Composable
     private fun flagCountryName(country: String, locale: Locale): String =
         Flags.regionNameRes(country)?.let { stringResource(it) } ?: Flags.countryName(country, locale)
     ```
   - Replace `Flags.countryName(country, locale)` at **both** call sites in `LanguagesScreen.kt`:
     - `LanguageFlagControl` (~line 339): `val label = stringResource(R.string.languages_flag, flagCountryName(country, locale))`
     - `FlagDialog` (~line 489): `Text(flagCountryName(country, locale), style = MaterialTheme.typography.bodyLarge)`
4. **Update `FlagsTest.kt`:**
   - Keep existing test for pure-JVM `Flags.countryName("gb-wls", Locale.ENGLISH)` fallback (or update its assertion comment to document it is the resource-less fallback).
   - Add test asserting:
     - Every key in `Flags.allCountries` containing `'-'` has a non-null `Flags.regionNameRes(key)`.
     - Every key in `Flags.regionNameRes` is also present in `Flags.drawable(key) != null`.

#### Phase 1 Verification
```powershell
.\gradlew.bat :overlay:testDebugUnitTest --tests "com.vpr.screenlate.overlay.ui.FlagsTest" :app:compileDebugKotlin
```

---

### Phase 2: Bubble Below-Finger Aim Position & Double-Tap Cycle (D1–D3)

#### Exact Files to Modify
1. `overlay/src/main/java/com/vpr/screenlate/overlay/settings/OverlaySettingsRepository.kt`
2. `overlay/src/main/java/com/vpr/screenlate/overlay/OverlayController.kt`
3. `app/src/main/java/com/vpr/screenlate/bubble/BubbleSettingsScreen.kt`
4. `app/src/main/res/values/strings.xml` and all 26 `app/src/main/res/values-*/strings.xml`
5. Tests:
   - New `overlay/src/test/java/com/vpr/screenlate/overlay/settings/AimSettingsTest.kt`
   - Update `app/src/test/java/com/vpr/screenlate/settings/SettingsKeysTest.kt`
   - Update `app/src/test/java/com/vpr/screenlate/backup/BackupFormatTest.kt`

#### Exact Implementation Steps
1. **`OverlaySettingsRepository.kt`:**
   - Extend `AimMode`:
     ```kotlin
     enum class AimMode {
         /** Aim point floats above the finger so the finger does not cover the text. */
         ABOVE_FINGER,

         /** Aim point is the bubble center. */
         BUBBLE_CENTER,

         /** Aim point floats below the finger; useful near the bottom edge without covering text. */
         BELOW_FINGER,
     }
     ```
   - Update `OverlaySettings`:
     - Add field: `val aimCycle: Set<AimMode> = DEFAULT_AIM_CYCLE`
     - Add companion constant: `val DEFAULT_AIM_CYCLE: Set<AimMode> = setOf(AimMode.ABOVE_FINGER, AimMode.BUBBLE_CENTER)`
     - Add pure method:
       ```kotlin
       /** Next aim mode in [aimCycle] (ordered by [AimMode.entries]); jumps to the first checked mode if [aimMode] is outside it. */
       fun nextAimMode(): AimMode {
           val ordered = AimMode.entries.filter { it in aimCycle }
           if (ordered.size < 2) {
               val fallback = AimMode.entries.filter { it in DEFAULT_AIM_CYCLE }
               val index = fallback.indexOf(aimMode)
               return if (index < 0) fallback.first() else fallback[(index + 1) % fallback.size]
           }
           val index = ordered.indexOf(aimMode)
           return if (index < 0) ordered.first() else ordered[(index + 1) % ordered.size]
       }
       ```
   - Add DataStore key in `OverlaySettingsRepository` companion:
     - `private val AIM_CYCLE = stringSetPreferencesKey("overlay_aim_cycle")`
     - *(Note: prefix `overlay_` automatically routes to `SettingsSection.BUBBLE` in `SettingsKeys.sectionOf` and `BackupSection.BUBBLE` in `BackupFormat.sectionOf`! Verify in `SettingsKeysTest` and `BackupFormatTest`.)*
   - In `readOverlaySettings`:
     ```kotlin
     val aimCycle = prefs[AIM_CYCLE]
         ?.mapNotNull { stored -> AimMode.entries.firstOrNull { it.name == stored } }
         ?.toSet()
         ?.takeIf { it.size >= 2 }
         ?: defaults.aimCycle
     ```
   - Add repository setter:
     ```kotlin
     suspend fun setAimCycle(modes: Set<AimMode>) {
         if (modes.size < 2) return
         dataStore.edit { it[AIM_CYCLE] = modes.mapTo(mutableSetOf()) { mode -> mode.name } }
     }
     ```
2. **`OverlayController.kt`:**
   - Update `aimPoint()` (~line 1127):
     ```kotlin
     private fun aimPoint(): Pair<Float, Float> {
         val (cx, cy) = bubbleCenter()
         val offset = bubbleSize / 2f + AIM_GAP_DP * density
         return when (settings.aimMode) {
             AimMode.ABOVE_FINGER -> cx to (cy - offset)
             AimMode.BUBBLE_CENTER -> cx to cy
             AimMode.BELOW_FINGER -> cx to (cy + offset)
         }
     }
     ```
   - Update `updateAimVisuals()` (~line 1135):
     ```kotlin
     bubbleView.showCenterDot = settings.aimMode == AimMode.BUBBLE_CENTER
     val (x, y) = aimPoint()
     if (settings.aimMode != AimMode.BUBBLE_CENTER) layerView.setAim(x, y) else layerView.clearAim()
     ```
   - Update `toggleAimMode()` (~line 1306):
     ```kotlin
     private fun toggleAimMode() {
         val next = settings.nextAimMode()
         settings = settings.copy(aimMode = next)
         haptic()
         updateAimVisuals()
         val (x, y) = aimPoint()
         onAim(x, y, moving = true)
         scope.launch { overlaySettings.setAimMode(next) }
     }
     ```
3. **`BubbleSettingsScreen.kt`:**
   - In `BubbleSettingsViewModel`, add:
     ```kotlin
     fun toggleAimCycle(mode: AimMode) = launch {
         val current = settings.value?.aimCycle ?: OverlaySettings.DEFAULT_AIM_CYCLE
         val next = if (mode in current) current - mode else current + mode
         if (next.size >= 2) repository.setAimCycle(next)
     }
     ```
   - In `BubbleSettingsScreen`, update the `Aim point` block (~lines 126–137):
     - Helper `@StringRes fun aimModeLabel(mode: AimMode)`:
       - `AimMode.ABOVE_FINGER -> R.string.bubble_aim_above`
       - `AimMode.BUBBLE_CENTER -> R.string.bubble_aim_center`
       - `AimMode.BELOW_FINGER -> R.string.bubble_aim_below`
     - `Segments(options = AimMode.entries, selected = settings.aimMode, label = { stringResource(aimModeLabel(it)) }, onSelect = viewModel::setAimMode)`
     - Directly underneath, render the double-tap cycle selector:
       ```kotlin
       Text(stringResource(R.string.bubble_aim_cycle), style = MaterialTheme.typography.labelLarge)
       FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
           AimMode.entries.forEach { mode ->
               val checked = mode in settings.aimCycle
               FilterChip(
                   selected = checked,
                   onClick = { viewModel.toggleAimCycle(mode) },
                   label = { Text(stringResource(aimModeLabel(mode))) },
                   leadingIcon = if (checked) {
                       {
                           Icon(
                               painterResource(R.drawable.ic_check),
                               contentDescription = null,
                               modifier = Modifier.size(16.dp),
                           )
                       }
                   } else {
                       null
                   },
                   colors = AccentDefaults.filterChipColors(),
               )
           }
       }
       Hint(stringResource(R.string.bubble_aim_hint))
       ```
     - *(Do NOT disable the 2 checked chips when `aimCycle.size == 2` — keep them full-color and let `toggleAimCycle` ignore uncheck below 2, matching D2.)*
4. **Strings (27 locales in `app`):**
   - Add `bubble_aim_below` (MUST be a short 1-word label for the 3-segment `Segments` row: `"Below"`, ru: `"Снизу"`).
   - Add `bubble_aim_cycle` (`"Double-tap switches between"`, ru: `"Двойной тап переключает"`).
   - Update `bubble_aim_hint` to describe all 3 positions (above, center, below) and that double-tapping the floating bubble cycles through the checked positions (at least two).
   - Check `app/src/main/res/values*/strings.xml` for `tips_gestures` / guide strings mentioning double-tap switching between "above and center" and update if needed.
5. **Unit tests:**
   - Create `AimSettingsTest.kt` testing:
     - Default `aimCycle == setOf(ABOVE_FINGER, BUBBLE_CENTER)`.
     - `nextAimMode()` with 2 modes (`ABOVE ↔ CENTER`, `ABOVE ↔ BELOW`, `CENTER ↔ BELOW`).
     - `nextAimMode()` with all 3 modes (`ABOVE → CENTER → BELOW → ABOVE`).
     - `nextAimMode()` when `aimMode == BELOW_FINGER` and `aimCycle == setOf(ABOVE_FINGER, BUBBLE_CENTER)` → jumps to `ABOVE_FINGER`.
     - `setAimCycle(setOf(ABOVE_FINGER))` is ignored (keeps previous valid set of ≥ 2).
     - Reading corrupted/1-element `overlay_aim_cycle` from DataStore falls back to `DEFAULT_AIM_CYCLE`.
     - Persisting and reading `AimMode.BELOW_FINGER`.
   - Add `"overlay_aim_cycle"` assertions to `SettingsKeysTest.kt` (`SettingsSection.BUBBLE`) and `BackupFormatTest.kt` (`BackupSection.BUBBLE`).

#### Phase 2 Verification
```powershell
.\gradlew.bat :overlay:testDebugUnitTest --tests "com.vpr.screenlate.overlay.settings.AimSettingsTest" :app:testDebugUnitTest --tests "com.vpr.screenlate.settings.SettingsKeysTest" --tests "com.vpr.screenlate.backup.BackupFormatTest"
```

---

### Phase 3: Cross-Deck Anki Duplicate Handling & Dashed-Book Indicator (D7–D9)

#### Exact Files to Modify
1. `core/anki/src/main/java/com/vpr/screenlate/core/anki/AnkiNotes.kt`
2. `app/src/main/java/com/vpr/screenlate/anki/AnkiSettingsScreen.kt`
3. `overlay/src/main/java/com/vpr/screenlate/overlay/anki/PopupNotes.kt`
4. `overlay/src/main/java/com/vpr/screenlate/overlay/web/PageState.kt`
5. `overlay/src/main/assets/popup/popup.js`
6. `overlay/src/main/assets/popup/popup.css`
7. `app/src/main/res/values*/strings.xml` & `overlay/src/main/res/values*/strings.xml` (all 27 locales)
8. Tests:
   - `core/anki/src/test/java/com/vpr/screenlate/core/anki/AnkiNotesTest.kt`
   - `overlay/src/test/js/popup.test.mjs`

#### Exact Implementation Steps
1. **`AnkiNotes.kt` (core duplicate classification & prevention logic):**
   - Add top-level data model:
     ```kotlin
     enum class DuplicateMatchKind { NONE, IN_TARGET_DECK, OTHER_DECK_ONLY }

     data class DuplicateLookup(
         val kind: DuplicateMatchKind,
         val noteIds: List<Long>,
     ) {
         companion object {
             val NONE = DuplicateLookup(DuplicateMatchKind.NONE, emptyList())
         }
     }
     ```
   - Add private helper:
     ```kotlin
     private suspend fun partitionByTargetDeck(
         settings: AnkiSettings,
         existing: List<ExistingNote>,
     ): Pair<List<ExistingNote>, List<ExistingNote>> {
         val deckId = settings.deckId ?: return emptyList<ExistingNote>() to existing
         val targetDecks = targetDeckIds(settings, deckId)
         return existing.partition { note -> note.deckIds.any { it in targetDecks } }
     }
     ```
     *(Notes with empty `deckIds` go to `otherOnly`, never wrongly matched as `inTarget`.)*
   - Add `suspend fun duplicateLookup(language: Language, values: Map<String, String>): DuplicateLookup`:
     ```kotlin
     suspend fun duplicateLookup(language: Language, values: Map<String, String>): DuplicateLookup {
         val settings = settings(language)
         if (!settings.configured || !settings.duplicateCheck || anki.availability() != AnkiAvailability.READY) {
             return DuplicateLookup.NONE
         }
         val existing = duplicates(settings, values)
         if (existing.isEmpty()) return DuplicateLookup.NONE
         val (inTarget, otherOnly) = partitionByTargetDeck(settings, existing)
         val deckOnlyCollection = settings.duplicateScope == DuplicateScope.COLLECTION && settings.duplicateScopeDeckOnly
         return when (settings.duplicateBehavior) {
             DuplicateBehavior.PREVENT -> when {
                 !deckOnlyCollection -> DuplicateLookup(DuplicateMatchKind.IN_TARGET_DECK, existing.map { it.id })
                 inTarget.isNotEmpty() -> DuplicateLookup(DuplicateMatchKind.IN_TARGET_DECK, inTarget.map { it.id })
                 else -> DuplicateLookup(DuplicateMatchKind.OTHER_DECK_ONLY, otherOnly.map { it.id })
             }
             DuplicateBehavior.OVERWRITE -> {
                 val target = resolveUpdateTarget(settings, existing)
                 when {
                     target != null -> DuplicateLookup(DuplicateMatchKind.IN_TARGET_DECK, listOf(target.id))
                     deckOnlyCollection && otherOnly.isNotEmpty() ->
                         DuplicateLookup(DuplicateMatchKind.OTHER_DECK_ONLY, otherOnly.map { it.id })
                     else -> DuplicateLookup.NONE
                 }
             }
             DuplicateBehavior.NEW -> when {
                 settings.duplicateScope == DuplicateScope.COLLECTION && inTarget.isEmpty() && otherOnly.isNotEmpty() ->
                     DuplicateLookup(DuplicateMatchKind.OTHER_DECK_ONLY, otherOnly.map { it.id })
                 else -> DuplicateLookup(DuplicateMatchKind.IN_TARGET_DECK, existing.map { it.id })
             }
         }
     }
     ```
   - Keep `suspend fun duplicateIds(language: Language, values: Map<String, String>): List<Long> = duplicateLookup(language, values).noteIds` if anything external/tests call `duplicateIds`, so backwards-compatible callers keep working cleanly.
   - Update `prepare(...)` in `AnkiNotes.kt` (~lines 332–335):
     ```kotlin
     val existing = if (settings.duplicateCheck && !force) duplicates(settings, request.values) else emptyList()
     if (existing.isNotEmpty() && settings.duplicateBehavior == DuplicateBehavior.PREVENT) {
         val blocked = if (settings.duplicateScope == DuplicateScope.COLLECTION && settings.duplicateScopeDeckOnly) {
             partitionByTargetDeck(settings, existing).first
         } else {
             existing
         }
         if (blocked.isNotEmpty()) {
             return NotePreparationResult.Stopped(AddResult.Duplicate(blocked.map { it.id }))
         }
     }
     ```
     - **Double check:**
       - `OVERWRITE` already calls `resolveUpdateTarget(settings, existing)`, which already returns `null` when `COLLECTION && duplicateScopeDeckOnly && no note in target deck` → creates a new note in `settings.deckId`.
       - `shouldSkipSentenceAudioForDuplicate` already calls `resolveUpdateTarget` → returns `false` when duplicate is only in another deck, so sentence audio is NOT skipped!
       - `DECK_ROOT`: `deckOnlyCollection` is `false`, `targetDeckIds` includes root + all subdecks → sibling subdecks behave as target area (D8).
2. **`AnkiSettingsScreen.kt` (~lines 381–390):**
   - Change visibility condition from:
     ```kotlin
     if (settings.duplicateScope == DuplicateScope.COLLECTION &&
         settings.duplicateBehavior == DuplicateBehavior.OVERWRITE
     )
     ```
     to:
     ```kotlin
     if (settings.duplicateScope == DuplicateScope.COLLECTION &&
         (settings.duplicateBehavior == DuplicateBehavior.PREVENT ||
             settings.duplicateBehavior == DuplicateBehavior.OVERWRITE)
     ) {
         val isPrevent = settings.duplicateBehavior == DuplicateBehavior.PREVENT
         SwitchRow(
             label = stringResource(
                 if (isPrevent) R.string.anki_duplicate_deck_only_prevent else R.string.anki_duplicate_deck_only,
             ),
             checked = settings.duplicateScopeDeckOnly,
             onChange = viewModel::setDuplicateScopeDeckOnly,
             hint = stringResource(
                 if (isPrevent) R.string.anki_duplicate_deck_only_prevent_hint else R.string.anki_duplicate_deck_only_hint,
             ),
         )
     }
     ```
3. **`PopupNotes.kt` (`markNotes()`, ~lines 400–424):**
   - Replace `notes.duplicateIds(language(), values)` with `notes.duplicateLookup(language(), values)`.
   - Handle `DuplicateLookup`:
     ```kotlin
     val lookup = try {
         notes.duplicateLookup(language(), values)
     } catch (e: CancellationException) {
         throw e
     } catch (e: Exception) {
         Log.w(TAG, "Duplicate check failed", e.redacted())
         DuplicateLookup.NONE
     }
     if (index in addingEntries) return@forEachIndexed
     if (lookup.kind == DuplicateMatchKind.NONE || lookup.noteIds.isEmpty()) {
         openableNotes.remove(index)
         page.setNoteStates(mapOf(index to ""))
         return@forEachIndexed
     }
     openableNotes[index] = lookup.noteIds
     val state = when {
         lookup.kind == DuplicateMatchKind.OTHER_DECK_ONLY -> "duplicate_other_deck"
         settings.duplicateBehavior == DuplicateBehavior.PREVENT -> "open"
         settings.duplicateBehavior == DuplicateBehavior.NEW -> "duplicate_new"
         else -> "duplicate_overwrite"
     }
     page.setNoteStates(mapOf(index to state))
     ```
4. **`PageState.kt` (~lines 90–106):**
   - Add two label entries to the labels map:
     ```kotlin
     "addNoteOtherDeck" to context.getString(R.string.overlay_add_note_other_deck),
     "openInOtherDeck" to context.getString(R.string.overlay_open_in_other_deck),
     ```
5. **`popup.js`:**
   - Add SVG icon `openOtherDeckAdd` inside `ICONS` (same silhouette as `openAdd`, with `stroke-dasharray="2.4 1.8"` on the book path and solid stroke on the `+` path):
     ```js
     openOtherDeckAdd: '<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M13 5.85C12.65 6.04 12.32 6.26 12 6.5 10.3 5.2 8 4.5 5 4.5H3.5v13H5c3 0 5.3.7 7 2 1.7-1.3 4-2 7-2h1.5v-6M12 6.5v13" stroke-dasharray="2.4 1.8"/><path d="M18.5 2.75v5.5M15.75 5.5h5.5"/></svg>',
     ```
   - In `onTapOrHold` (~line 831): include `'duplicate_other_deck'`:
     ```js
     if (state === 'duplicate_new' || state === 'duplicate_overwrite' || state === 'duplicate_other_deck') {
         if (!held) addNote(screenshotByDefault, false);
         else openAddMenu(state, hasPicture, hasAudio);
         return;
     }
     ```
   - In `showAddMenu` (~line 995): add branch for `options.state === 'duplicate_other_deck'`:
     ```js
     } else if (options.state === 'duplicate_other_deck') {
         menuActions.push({ label: labelOf('addNoteAction'), primary: true, action: () => commitSelected(false) });
         menuActions.push({ label: labelOf('openInOtherDeck'), action: options.onOpenInAnki });
     ```
   - In `setButtonState` (~line 1197):
     ```js
     const kind = (state === 'added' || state === 'open') ? 'open'
         : state === 'duplicate_new' ? 'openAdd'
         : state === 'duplicate_other_deck' ? 'openOtherDeckAdd'
         : state === 'duplicate_overwrite' ? 'openUpdate'
         : 'add';
     ```
     And for `labelKey`:
     ```js
     const labelKey = kind === 'open' ? 'openNote'
         : kind === 'openUpdate' ? 'updateNote'
         : kind === 'openOtherDeckAdd' ? 'addNoteOtherDeck'
         : (defaultScreenshot() ? 'addNoteScreenshot' : 'addNote');
     ```
   - In `refreshAddButtonLabels()` (~line 2120): keep `openOtherDeckAdd` untouched (its `aria-label` is `addNoteOtherDeck`).
6. **`popup.css`:**
   - Add faded green CSS variables:
     - In `:root` (light): `--other-deck-bg: rgba(30, 107, 53, 0.08); --other-deck-fg: #4b7a57;`
     - In `:root[data-theme="dark"]`: `--other-deck-bg: rgba(166, 220, 180, 0.10); --other-deck-fg: #7eb08b;`
     - In `:root[data-theme="eink"]`: `--other-deck-bg: #f0f0f0; --other-deck-fg: #000000;`
   - Style rule after `.action-add[data-state="duplicate_overwrite"]` (~line 508):
     ```css
     .action-add[data-state="duplicate_other_deck"] {
         color: var(--other-deck-fg);
         background: var(--other-deck-bg);
     }
     ```
   - Add `:not([data-state="duplicate_other_deck"])` to the `:root[data-note-wait="true"] .action-add` selector (~line 511).
7. **Tests:**
   - `AnkiNotesTest.kt`: cover all matrix rows:
     - `COLLECTION + PREVENT + deckOnly=true` with duplicate only in other deck → `DuplicateLookup(OTHER_DECK_ONLY, ids)` & `add()` returns `AddResult.Added` in target deck.
     - `COLLECTION + PREVENT + deckOnly=true` with duplicate in target deck (and in both decks) → `DuplicateLookup(IN_TARGET_DECK, targetIds)` & `add()` returns `AddResult.Duplicate`.
     - `COLLECTION + PREVENT + deckOnly=false` with duplicate in other deck → `DuplicateLookup(IN_TARGET_DECK, ids)` & `add()` returns `AddResult.Duplicate`.
     - `COLLECTION + OVERWRITE + deckOnly=true` with duplicate only in other deck → `DuplicateLookup(OTHER_DECK_ONLY, ids)`, `add()` returns `AddResult.Added` in target deck, `shouldSkipSentenceAudioForDuplicate` returns `false`.
     - `COLLECTION + OVERWRITE + deckOnly=true` with duplicate in target deck → `DuplicateLookup(IN_TARGET_DECK, [id])` & `add()` returns `AddResult.Updated`.
     - `COLLECTION + NEW` with duplicate only in other deck → `DuplicateLookup(OTHER_DECK_ONLY, ids)` & `add()` returns `AddResult.Added`.
     - `DECK_ROOT` with duplicate in sibling subdeck → `DuplicateLookup(IN_TARGET_DECK, ids)` (respects `PREVENT`/`OVERWRITE`).
   - `popup.test.mjs`: verify `duplicate_other_deck` renders `openOtherDeckAdd` (with `stroke-dasharray`), tap commits new note (`force=false`), long-press menu shows primary `"Add note"` + `"Open in another deck"` invoking `onOpenNote`.

#### Phase 3 Verification
```powershell
.\gradlew.bat :core:anki:testDebugUnitTest --tests "com.vpr.screenlate.core.anki.AnkiNotesTest" :overlay:compileDebugKotlin :app:compileDebugKotlin
npm --prefix scripts/page-tests test
```

---

### Phase 4: Colored HTML Export for Japanese Pitch Accent & Chinese/Cantonese Tones (D4–D6)

#### Exact Balanced Mid-Tone Color Table (Use Exact Hex Values)

| Pitch Category / Tone | Hex Value | Visual Color |
|---|---|---|
| `heiban` / Tone 4 (`zh` & `yue`) | `#3b82f6` | Blue |
| `atamadaka` / Tone 1 (`zh` & `yue`) | `#e53935` | Red |
| `nakadaka` / Tone 2 (`zh` & `yue`) | `#ea7a1a` | Orange |
| `odaka` / Tone 3 (`zh` & `yue`) | `#2e9e44` | Green |
| `kifuku` / Cantonese Tone 5 (`yue`) | `#a855f7` | Purple |
| Chinese Neutral Tone 5 (`zh`) | `#888888` | Neutral gray |
| Cantonese Tone 6 (`yue`) | `#00a3b4` | Teal |

#### Exact Files to Modify
1. `core/anki/src/main/java/com/vpr/screenlate/core/anki/settings/AnkiSettings.kt`
2. `app/src/main/java/com/vpr/screenlate/anki/AnkiSettingsViewModel.kt`
3. `app/src/main/java/com/vpr/screenlate/anki/AnkiSettingsScreen.kt`
4. `app/src/main/java/com/vpr/screenlate/languages/LanguageStrings.kt`
5. `overlay/src/main/java/com/vpr/screenlate/overlay/anki/PopupNotes.kt`
6. `overlay/src/main/assets/popup/popup.js`
7. `overlay/src/main/assets/popup/note.js`
8. `app/src/main/res/values*/strings.xml` (all 27 locales)
9. Tests:
   - `overlay/src/test/js/note.test.mjs`
   - `core/anki/src/test/java/com/vpr/screenlate/core/anki/AnkiNotesTest.kt` (settings serialization round-trip)

#### Exact Implementation Steps
1. **`AnkiSettings.kt`:**
   - Add property to `AnkiSettings`:
     ```kotlin
     val pronunciationColorsInAnki: Boolean = false,
     ```
   - *(Note: `AnkiSettings` uses `Json { ignoreUnknownKeys = true; coerceInputValues = true }`, so existing saved JSON cleanly defaults to `false`, and `AnkiNotes.effective()` preserves `pronunciationColorsInAnki` automatically.)*
2. **`LanguageStrings.kt`:**
   - Add per-language Anki pronunciation color strings helper (mirrors `Language.pronunciationColorStrings`):
     ```kotlin
     val Language.ankiPronunciationColorStrings: PronunciationColorStrings?
         get() = when (this) {
             Language.JAPANESE -> PronunciationColorStrings(R.string.anki_pitch_colors, R.string.anki_pitch_colors_hint)
             Language.CHINESE -> PronunciationColorStrings(R.string.anki_tone_colors, R.string.anki_tone_colors_hint)
             Language.CANTONESE -> PronunciationColorStrings(R.string.anki_tone_colors_yue, R.string.anki_tone_colors_hint_yue)
             else -> null
         }
     ```
     *(Use an exhaustive `when` listing all `Language` entries if the repo enforces exhaustive `when` without `else`, matching `pronunciationColorStrings` at lines 63–70 of `LanguageStrings.kt`!)*
3. **`AnkiSettingsViewModel.kt` & `AnkiSettingsScreen.kt`:**
   - In `AnkiSettingsViewModel`: add `fun setPronunciationColorsInAnki(enabled: Boolean) = updateSettings { it.copy(pronunciationColorsInAnki = enabled) }`.
   - In `AnkiSettingsScreen` inside `SectionCard(title = stringResource(R.string.anki_note))` (above or below the `translation` switch):
     ```kotlin
     state.language.ankiPronunciationColorStrings?.let { colorStrings ->
         SwitchRow(
             label = stringResource(colorStrings.label),
             checked = settings.pronunciationColorsInAnki,
             onChange = viewModel::setPronunciationColorsInAnki,
             hint = stringResource(colorStrings.hint),
         )
     }
     ```
4. **`PopupNotes.kt`:**
   - In `refreshActions()` (~line 283), add to `config`:
     ```kotlin
     put("pronunciationColorsInAnki", JsonPrimitive(ankiSettings.pronunciationColorsInAnki))
     ```
   - Update `sentenceFurigana(sentence: String, noteLanguage: Language, colored: Boolean)` (~line 974):
     - Call `sentenceFurigana(s, noteLanguage, target.settings.pronunciationColorsInAnki)` at line 704 (using the frozen `target.settings`!).
     - Evaluate:
       ```kotlin
       "JSON.stringify(NoteData.sentenceFurigana(${json.encodeToString(parts)}, " +
           "${json.encodeToString(noteLanguage.support.languageTag)}, $colored))"
       ```
5. **`popup.js`:**
   - Initialize `pronunciationColorsInAnki: false` in `noteConfig` default (~line 133).
   - In `noteContext(selection = '')` (~line 863):
     ```js
     function noteContext(selection = '') {
         return {
             styles,
             frequencyModes: noteConfig.frequencyModes || {},
             query: (current && current.source && current.source.text) || '',
             selection,
             pronunciationColors: Boolean(noteConfig.pronunciationColorsInAnki),
         };
     }
     ```
6. **`note.js` (NO GPL code copied; pure wrapper around `YomitanAnki` and `HeadwordReading`):**
   - Add color constants:
     ```js
     const PITCH_EXPORT_COLORS = {
         heiban: '#3b82f6',
         atamadaka: '#e53935',
         nakadaka: '#ea7a1a',
         odaka: '#2e9e44',
         kifuku: '#a855f7',
     };
     const TONE_EXPORT_COLORS = {
         1: '#e53935',
         2: '#ea7a1a',
         3: '#2e9e44',
         4: '#3b82f6',
         5: '#888888',
     };
     const YUE_TONE_EXPORT_COLORS = {
         5: '#a855f7',
         6: '#00a3b4',
     };
     ```
   - Add pure color helpers:
     ```js
     function isCantonese(lang) {
         return String(lang || '').toLowerCase().split('-')[0] === 'yue';
     }

     function toneExportColor(tone, lang) {
         if (!tone) return null;
         if (isCantonese(lang) && YUE_TONE_EXPORT_COLORS[tone]) return YUE_TONE_EXPORT_COLORS[tone];
         return TONE_EXPORT_COLORS[tone] || null;
     }

     function coloredSyllablesHtml(parts, lang) {
         return parts.map(part => {
             const escaped = escapeHtml(part.text);
             const color = toneExportColor(part.tone, lang);
             return color ? `<span style="color:${color}">${escaped}</span>` : escaped;
         }).join('');
     }
     ```
   - **Chinese / Cantonese `{reading}`:**
     ```js
     function readingHtml(reading, lang, colored) {
         if (!colored || !reading || typeof HeadwordReading === 'undefined') return escapeHtml(reading);
         const parts = HeadwordReading.syllables(lang, reading);
         if (!parts || !parts.some(part => part.tone)) return escapeHtml(reading);
         return coloredSyllablesHtml(parts, lang);
     }
     ```
   - **Chinese / Cantonese `{furigana}`:**
     - Add `rubyHtmlColored(text, parts, lang)`:
       - If `!parts || !parts.length` → `escapeHtml(text)`.
       - If `!parts.some(p => p.tone)` → `rubyHtml(text, parts.map(p => p.text).join(''))`.
       - Else → `<ruby>${escapeHtml(text)}<rt>${coloredSyllablesHtml(parts, lang)}</rt></ruby>`.
     - Update `furiganaHtml(expression, reading, lang, colored = false)`:
       - If `colored && typeof HeadwordReading !== 'undefined'`:
         - Call `const syllables = HeadwordReading.segments(lang, expression, reading);`
         - If `syllables`: handle the `kept` case (`syllables.length === 1 && !syllables[0][1] && syllables[0][0] === expression`) by falling back to `readingHtml` inside `<rt>` if `reading && reading !== expression`, else map each `[text, parts]` through `rubyHtmlColored(text, parts, lang)`!
         - Remember: for Russian (`reading-ru.js`), `parts` has no `tone`, so `rubyHtmlColored` falls back to identical uncolored output!
       - Otherwise use existing `segments(expression, reading, lang).map(...)`.
   - **Chinese / Cantonese `{sentence-furigana}`:**
     - Update `sentenceFurigana(parts, lang, colored = false)`:
       - Keep `plain` completely uncolored!
       - For `html`: when `colored && syllables && part.expression`:
         - Obtain raw `HeadwordReading.sentenceSegments(...)` or `HeadwordReading.segments(lang, part.text, part.reading || '')`; render each `[text, segParts]` with `rubyHtmlColored(text, segParts, lang)` (falling back to `rubyHtml` when uncolored or non-tonal).
   - **Japanese pitch accent markers (`{pitch-accents}`, `{pitch-accent-graphs}`, `{pitch-accent-graphs-jj}`, `{pitch-accent-positions}`):**
     - Update `pitchList(term, format, colored = false)`:
       ```js
       function pitchList(term, format, colored = false) {
           const reading = term.reading || term.expression;
           const wordClasses = (term.rules || '').split(' ').filter(Boolean);
           const items = [];
           for (const group of term.pitches || []) {
               for (const accent of group.pitches || []) {
                   const value = accent.pattern || accent.position;
                   let html = anki ? anki.pronunciation(format, reading, value, accent.nasal || [], accent.devoice || []) : '';
                   if (colored && html && anki) {
                       const category = anki.pitchCategory(reading, value, wordClasses);
                       const color = category ? PITCH_EXPORT_COLORS[category] : null;
                       if (color) html = `<span style="color:${color}">${html}</span>`;
                   }
                   items.push(html);
               }
           }
           if (items.length === 0) return '';
           if (items.length === 1) return items[0];
           return `<ol>${items.map(item => `<li>${item}</li>`).join('')}</ol>`;
       }
       ```
     - In `build(result, context = {}, markers = null)`:
       - `const colored = Boolean(context.pronunciationColors);`
       - `reading: () => readingHtml(reading, lang, colored)`
       - `furigana: () => furiganaHtml(term.expression, term.reading, lang, colored)`
       - `'pitch-accents': () => pitchList(term, 'text', colored)`
       - `'pitch-accent-graphs': () => pitchList(term, 'graph', colored)`
       - `'pitch-accent-graphs-jj': () => pitchList(term, 'graph-jj', colored)`
       - `'pitch-accent-positions': () => pitchList(term, 'position', colored)`
       - Leave `expression`, `furigana-plain`, `pitch-accent-categories` untouched!
7. **Tests (`note.test.mjs`):**
   - Japanese: `pronunciationColors: false` produces identical uncolored output; `pronunciationColors: true` wraps each accent in `{pitch-accents}`, `{pitch-accent-graphs}`, `{pitch-accent-graphs-jj}`, `{pitch-accent-positions}` with its category color (`heiban` `#3b82f6`, `atamadaka` `#e53935`, `nakadaka` `#ea7a1a`, `odaka` `#2e9e44`, `kifuku` `#a855f7`), supports multiple accents in `<ol><li><span style="color:...">...</span></li></ol>`, and keeps `{expression}` & `{pitch-accent-categories}` uncolored.
   - Chinese: `pronunciationColors: true` colors every pinyin syllable in `{reading}`, `{furigana}` (`<rt>` only, base hanzi uncolored), and `NoteData.sentenceFurigana(..., 'zh', true).html` (tones 1–5 including neutral `#888888`), while `{expression}`, `{furigana-plain}`, and `sentenceFurigana.plain` stay uncolored.
   - Cantonese (`yue`): tone 5 uses `#a855f7`, tone 6 uses `#00a3b4`, tones 1–4 match standard colors.
   - Non-tonal languages (e.g. Russian/English): `pronunciationColors: true` leaves `{reading}`, `{furigana}`, `{sentence-furigana}` unchanged.

#### Phase 4 Verification
```powershell
npm --prefix scripts/page-tests test
.\gradlew.bat :core:anki:testDebugUnitTest :overlay:compileDebugKotlin :app:compileDebugKotlin
```

---

### Phase 5: On-Screen Interactive Text Selection Mode (D11–D14)

#### Exact Files to Create / Modify
1. **Create** `overlay/src/main/java/com/vpr/screenlate/overlay/ui/TextSelectionModel.kt` (pure Kotlin, zero Android View dependencies — 100% JVM testable!)
2. **Create** `overlay/src/main/java/com/vpr/screenlate/overlay/ui/TextSelectionOverlay.kt` (full-screen overlay window, `SelectionCanvasView`, floating toolbar, Back/ScreenOff/e-ink handling)
3. **Modify** `overlay/src/main/java/com/vpr/screenlate/overlay/ui/OverlayWindows.kt` (add `selectionParams()`)
4. **Modify** `overlay/src/main/java/com/vpr/screenlate/overlay/OverlayController.kt` (replace `overlay_copy_all` with `overlay_select_text`, wire `TextSelectionOverlay` lifecycle)
5. **Modify** `overlay/src/main/java/com/vpr/screenlate/overlay/CopyMenuText.kt` & `overlay/src/test/java/com/vpr/screenlate/overlay/CopyMenuTextTest.kt` (remove unused `CopyMenuText.all` if unused anywhere else)
6. **Modify** `overlay/src/main/res/values*/strings.xml` (all 27 locales: add selection strings, remove obsolete `overlay_copy_all`)
7. **Create** `overlay/src/test/java/com/vpr/screenlate/overlay/ui/TextSelectionModelTest.kt`

#### Exact Technical Specification of `TextSelectionModel.kt`

##### 1. Data Classes
```kotlin
data class SelectableChar(
    val globalIndex: Int,
    val paragraphIndex: Int,
    val lineIndex: Int,
    val text: String,
    val trailingSeparator: String,
    val box: Box,
    val vertical: Boolean,
    val rightToLeft: Boolean,
    val wordStart: Int,
    val wordEnd: Int,
)

data class SelectableLine(
    val globalLineIndex: Int,
    val paragraphIndex: Int,
    val lineIndex: Int,
    val box: Box,
    val vertical: Boolean,
    val rightToLeft: Boolean,
    val firstCharIndex: Int,
    val lastCharIndex: Int,
)

data class SelectionRange(val start: Int, val endInclusive: Int) {
    init {
        require(start <= endInclusive)
    }
}

data class HandleAnchor(
    val x: Float,
    val y: Float,
    /** True if the teardrop leans left (LTR start / RTL end); ignored for vertical text. */
    val leanLeft: Boolean,
    /** True if flipped above the line to avoid bottom edge / gesture strip. */
    val above: Boolean,
    val vertical: Boolean,
    /** For vertical text: true for top handle (points down), false for bottom handle (points up). */
    val isTop: Boolean = false,
)
```

##### 2. Building `TextSelectionModel` from `(TextLayout, TextFrame, clip: Box?)`
- **Visual paragraph ordering (critical for mixed App Text + OCR `withMissingFrom`):**
  - Collect `(paragraph, screenLineBoxes)` for every paragraph in `layout.readingParagraphs` that has at least one visible line inside `clip` (if `clip != null`, keep lines whose screen box intersects `clip`).
  - Determine if page is vertical-dominant: `val verticalPage = paragraphs.isNotEmpty() && paragraphs.all { p -> p.lines.all { it.vertical } }`.
  - Sort paragraphs visually:
    - If `verticalPage`: sort by `maxRight` descending, tie-break `minTop` ascending (Japanese right-to-left columns!).
    - Else: sort by `minTop` ascending, tie-break `minLeft` ascending (or `maxRight` descending if all lines in both compared paragraphs are `rightToLeft`).
  - Inside each paragraph, keep `ReadingOrder`'s exact line order.
- **Populating `chars` and `lines` WITHOUT zero-width separator bugs:**
  - For each sorted paragraph `pIdx`, for each line `lIdx`, for each `word` in `line.words`:
    - Split `word.text` into Unicode code points (`codePoints(word.text)`).
    - Compute glyph boxes in page coords using the exact same logic as `TextLayout` (reuse `word.characterBoxes?.takeIf { it.size == glyphs.size }` else split `word.box` proportionally along `line.vertical` / `isRightToLeftWord(word.text, line.rightToLeft)` — or even cleaner, extract a small shared `internal` helper in `core:ocr` `TextLayout` or map directly from `layout.paragraphs[originalIndex]` skipping zero-width separator characters while copying `word.separator` onto the preceding glyph's `trailingSeparator`!).
      - **Tip for implementer:** Mapping directly from `layout.readingParagraphs` + a small `internal` or `public` `wordGlyphBoxes(word, line)` helper on `TextLayout` (in `core:ocr`) guarantees 100% identical Thai/Khmer combining-mark and RTL-inside-LTR box splitting with ZERO code duplication!
    - Map each glyph box through `frame.toScreen(pageBox)`.
    - Record `wordStart = chars.size`, append each glyph with `trailingSeparator = if (glyphIdx == glyphs.lastIndex) word.separator else ""`, then backfill `wordEnd = chars.size - 1` for that word's glyphs.
  - Record each non-empty line into `lines` with `firstCharIndex..lastCharIndex` and `box = Box.unionOf(lineCharBoxes)`.

##### 3. The 2-Stage Line-First Projection Algorithm (Smooth Diagonal Drag!)
```kotlin
/**
 * Projects a pointer at ([x], [y]) onto the best character index using 2-stage Line-First Projection:
 *   1. Pick the target [SelectableLine] using anisotropic cross-axis weighting + hysteresis for [preferredLine].
 *   2. Project 1D along the chosen line's reading axis, clamping cleanly at short-line ends.
 *
 * Returns Pair(charIndex, globalLineIndex), or null if the model has no characters.
 */
fun projectPointer(x: Float, y: Float, preferredLine: Int? = null): Pair<Int, Int>?
```
- **Stage 1 — Pick target line:**
  - First check **hysteresis** on `preferredLine` (if non-null):
    - Let `prev = lines[preferredLine]`.
    - For a horizontal line (`!prev.vertical`): if `y in (prev.box.top - prev.box.height * 0.25f)..(prev.box.bottom + prev.box.height * 0.25f)` AND no *other* line's box strictly contains `(x, y)` (handles side-by-side columns on the same row!), keep `prev` unless another line's center is strictly closer vertically past the midpoint!
    - For a vertical line (`prev.vertical`): symmetric check on `x` with `0.25f * prev.box.width`.
  - Otherwise score every line `line` in `lines`:
    - Horizontal line:
      - `dy = when { y < line.box.top -> line.box.top - y; y > line.box.bottom -> y - line.box.bottom; else -> 0f }`
      - `dx = when { x < line.box.left -> line.box.left - x; x > line.box.right -> x - line.box.right; else -> 0f }`
      - `score = dy * 4f + dx * 0.25f` (If `dy == 0f`, tie-break by `dx` so columns on the same row pick the column under `x`!)
    - Vertical line:
      - `dx` and `dy` as above; `score = dx * 4f + dy * 0.25f`!
  - Pick the line with minimum `score`.
- **Stage 2 — 1D projection along chosen line `line`:**
  - Iterate `i` in `line.firstCharIndex..line.lastCharIndex`:
    - Horizontal line: pick `i` minimizing `abs(chars[i].box.centerX - x)` (if `x` is past the right edge of a short LTR line, this naturally clamps to `line.lastCharIndex` without jumping to a longer line below!).
    - Vertical line: pick `i` minimizing `abs(chars[i].box.centerY - y)`.
  - Return `bestCharIndex to line.globalLineIndex`.

##### 4. Other Pure Functions in `TextSelectionModel`
- `charIndexAt(x: Float, y: Float, tolerance: Float): Int?`:
  - Strict initial hit test for `ACTION_DOWN` on text vs empty space: finds character minimizing `box.distanceTo(x, y)` (preferring `box.contains(x, y)` with closest center), returning `null` if distance > `tolerance`.
- `wordRangeAt(x: Float, y: Float, tolerance: Float): SelectionRange?`:
  - Calls `charIndexAt(x, y, tolerance)` → returns `SelectionRange(char.wordStart, char.wordEnd)`.
- `updateHandle(range: SelectionRange, draggingStart: Boolean, targetIndex: Int): Pair<SelectionRange, Boolean>`:
  - If `draggingStart`:
    - If `targetIndex <= range.endInclusive` → `SelectionRange(targetIndex, range.endInclusive) to true`
    - Else (crossed over!) → `SelectionRange(range.endInclusive, targetIndex) to false`
  - If `!draggingStart`:
    - If `targetIndex >= range.start` → `SelectionRange(range.start, targetIndex) to false`
    - Else (crossed over!) → `SelectionRange(targetIndex, range.start) to true`
- `selectionBoxes(range: SelectionRange): List<Box>`:
  - Slice `chars.subList(range.start, range.endInclusive + 1)`, group by `(it.paragraphIndex to it.lineIndex)`, return `Box.unionOf(group.map { it.box })` for each group.
- `handleAnchors(range: SelectionRange, usableBounds: Box, handleClearancePx: Float): Pair<HandleAnchor, HandleAnchor>`:
  - `first = chars[range.start]`, `last = chars[range.endInclusive]`.
  - For horizontal `first`:
    - `above = first.box.bottom + handleClearancePx > usableBounds.bottom`
    - `y = if (above) first.box.top else first.box.bottom`
    - `x = if (first.rightToLeft) first.box.right else first.box.left`
    - `leanLeft = !first.rightToLeft`
  - For horizontal `last`:
    - `above = last.box.bottom + handleClearancePx > usableBounds.bottom`
    - `y = if (above) last.box.top else last.box.bottom`
    - `x = if (last.rightToLeft) last.box.left else last.box.right`
    - `leanLeft = last.rightToLeft`
  - For vertical `first` / `last`:
    - `first`: `(first.box.centerX, first.box.top, vertical = true, isTop = true)`
    - `last`: `(last.box.centerX, last.box.bottom, vertical = true, isTop = false)`
- `extractText(range: SelectionRange, lineSeparator: String = System.lineSeparator()): String`:
  - Walk `i` in `range.start..range.endInclusive`:
    - Append `chars[i].text`.
    - If `i < range.endInclusive`:
      - If `chars[i + 1].paragraphIndex != chars[i].paragraphIndex` → append `lineSeparator`.
      - Else → append `chars[i].trailingSeparator`.
  - Return `sb.toString().trim()`.

#### Exact Technical Specification of `TextSelectionOverlay.kt`
- **Window creation (`OverlayWindows.selectionParams()`):**
  ```kotlin
  /** Full-screen, focusable (for Back), touchable overlay without IME: on-screen text selection. */
  fun selectionParams(): LayoutParams = base(
      LayoutParams.FLAG_ALT_FOCUSABLE_IM or LayoutParams.FLAG_HARDWARE_ACCELERATED,
  ).apply {
      width = LayoutParams.MATCH_PARENT
      height = LayoutParams.MATCH_PARENT
  }
  ```
- **Root layout (`FrameLayout`):**
  - Handles `KEYCODE_BACK` in `dispatchKeyEvent` (API 24–32) and `OnBackInvokedCallback` on `findOnBackInvokedDispatcher()` (API 33+), identical to `BubbleMenu.kt`.
  - Registers `ACTION_SCREEN_OFF` receiver (`RECEIVER_NOT_EXPORTED`) to auto-dismiss on screen lock, identical to `BubbleMenu.kt`.
  - Child 1: `SelectionCanvasView` (`MATCH_PARENT × MATCH_PARENT`).
  - Child 2: Compact rounded floating toolbar card (`LinearLayout`, `WRAP_CONTENT × WRAP_CONTENT`) positioned inside `usableBounds` (bottom center by default, with `12 dp` margin; flips to top center with `12 dp` margin whenever any `selectionBoxes` or handle hit-circle overlaps the bottom toolbar's Y band!).
    - Row 1 (shown when selection is non-empty, `GONE` when empty; when empty show short `overlay_selection_hint`): single-line `TextView` (`maxLines = 1`, `ellipsize = TruncateAt.MIDDLE`, `textSize = 13sp`, muted color) displaying live `model.extractText(range, " ")` so the user sees the exact OCR text before copying!
    - Row 2 (horizontal buttons, scrollable if needed on narrow screens):
      - **Copy** (`overlay_selection_copy`, primary accent/enabled only when `range != null`)
      - **Select all** (`overlay_selection_select_all`, always enabled)
      - **Share** (`overlay_selection_share`, enabled only when `range != null`)
      - **Close** (`ic_close` icon button with `contentDescription = overlay_selection_close`)
- **`SelectionCanvasView` drawing & touch details:**
  - Pre-allocate all `Paint`, `RectF`, `Path` instances as fields (zero allocations in `onDraw`).
  - **Colors:**
    - Non-e-ink: unselected line boxes = soft translucent tint (like `LayerView.ALL_LINES_COLOR` at alpha `~65`, or subtle theme-tinted white/yellow); selected boxes = `primaryColor` at alpha `~0x66` (`102/255`) with `3 dp` corner radius; teardrop handles = opaque `primaryColor` fill with `1.5 dp` contrasting stroke (`LayerView.aimColors`).
    - E-ink (`eInk = true`): unselected line boxes = `1 dp` black stroke (`Paint.Style.STROKE`); selected boxes = light grey fill `#D0D0D0` + `2 dp` black stroke; handles = solid black fill with `1.5 dp` white stroke; flat white toolbar with `2 dp` black border, `elevation = 0f`.
  - **Teardrop geometry (`handleBulbCenter(anchor)`):**
    - Teardrop radius `R = 11 dp`, tip touches `(anchor.x, anchor.y)`.
    - For horizontal normal (`!above`): bulb center at `(anchor.x + (if (leanLeft) -R * 0.85f else R * 0.85f), anchor.y + R * 1.15f)`.
    - For horizontal flipped (`above`): bulb center at `(anchor.x + (if (leanLeft) -R * 0.85f else R * 0.85f), anchor.y - R * 1.15f)`.
    - For vertical: top handle bulb at `(anchor.x, anchor.y - R * 1.15f)`; bottom handle bulb at `(anchor.x, anchor.y + R * 1.15f)`.
    - Hit test radius around each bulb center: `30 dp`!
    - Update `systemGestureExclusionRects` on API 29+ whenever handles move (two `60 dp × 60 dp` rects centered on the two bulbs, clamped to view bounds).
  - **Touch state machine:**
    - `IDLE`, `DRAGGING_START`, `DRAGGING_END`, `PENDING_TEXT`, `SWEEPING`, `PENDING_EMPTY`.
    - `ACTION_DOWN`:
      1. If `range != null`, compute distance to start bulb & end bulb; if nearest ≤ `30 dp`:
         - Enter `DRAGGING_START` or `DRAGGING_END`.
         - Let `anchorChar = model.chars[if (start) range.start else range.endInclusive]`.
         - Store `grabOffsetX = anchorChar.box.centerX - event.x`, `grabOffsetY = anchorChar.box.centerY - event.y`.
         - Store `activeLine = ...` of `anchorChar`.
         - Trigger light haptic feedback (`HapticFeedbackConstants.LONG_PRESS` / `CLOCK_TICK` if `hapticsEnabled`).
      2. Else call `model.charIndexAt(event.x, event.y, HIT_TOLERANCE_DP * density)`:
         - If non-null → enter `PENDING_TEXT`, store `downX`, `downY`, `sweepAnchor = hitIndex`, `activeLine`.
         - Else → enter `PENDING_EMPTY`, store `downX`, `downY`.
    - `ACTION_MOVE`:
      - `DRAGGING_START` / `DRAGGING_END`:
        - Call `model.projectPointer(event.x + grabOffsetX, event.y + grabOffsetY, activeLine)` → `(nextIdx, nextLine)`.
        - Call `model.updateHandle(range, draggingStart, nextIdx)` → `(nextRange, nextDraggingStart)`.
        - Only if `nextRange != range`: update `range`, `activeLine`, dragging mode, `invalidate()`, update toolbar preview/position, and trigger throttled haptic (`TEXT_HANDLE_MOVE` on API 27+ if `hapticsEnabled`).
      - `PENDING_TEXT`:
        - If `hypot(event.x - downX, event.y - downY) > touchSlop`: transition to `SWEEPING` and immediately run `SWEEPING` projection!
      - `SWEEPING`:
        - Call `model.projectPointer(event.x, event.y, activeLine)` → `(currIdx, nextLine)`.
        - `nextRange = SelectionRange(minOf(sweepAnchor, currIdx), maxOf(sweepAnchor, currIdx))`.
        - Only if `nextRange != range`: update `range`, `activeLine`, `invalidate()`, update toolbar preview/position.
    - `ACTION_UP`:
      - `PENDING_TEXT` (never moved past `touchSlop`): select `model.wordRangeAt(downX, downY, HIT_TOLERANCE_DP * density)`, `invalidate()`, update toolbar.
      - `PENDING_EMPTY` (never moved past `touchSlop`): if `range != null` clear selection (`range = null`, `invalidate()`, update toolbar); else call `dismiss()`.
      - Reset touch state to `IDLE`.
    - `ACTION_CANCEL`: reset touch state to `IDLE` (keep any current selection intact).

#### Exact Integration in `OverlayController.kt`
- Field: `private val textSelection = TextSelectionOverlay(service, windowManager)`
- In `showBubbleMenu()` (~lines 1237–1242):
  - Check `val hasText = layout != null && layout.paragraphs.any { it.isNotEmpty() }` (no longer needs `CopyMenuText.all`).
  - Keep: `if (paragraph.isNotEmpty()) add(BubbleMenu.Item(service.getString(R.string.overlay_copy_paragraph)) { copyText(paragraph) })`
  - **Replace** `overlay_copy_all` line with:
    `if (hasText) add(BubbleMenu.Item(service.getString(R.string.overlay_select_text)) { openTextSelection(layout) })`
- Add `openTextSelection(layout: TextLayout)`:
  ```kotlin
  private fun openTextSelection(layout: TextLayout) {
      val clip = (scanSource as? LookupSource.Photo)?.let { photoClip }
      val model = TextSelectionModel.from(layout, frame, clip)
      if (model.chars.isEmpty()) return
      bubbleMenu.dismiss()
      popup.hide()
      layerView.clearAll()
      bubbleView.showCenterDot = false
      setBubbleVisible(false)
      textSelection.show(
          model = model,
          usableBounds = usableBounds(),
          primaryColor = primaryColor,
          dark = isDarkTheme(),
          eInk = eInk,
          haptics = settings.haptics,
          onCopy = { selected ->
              copyText(selected)
          },
          onShare = { selected ->
              shareText(selected)
          },
          onDismiss = {
              if (attached && state != State.DOCKED && !deferredCaptureActive) {
                  setBubbleVisible(true)
                  updateAimVisuals()
              }
          },
      )
  }

  private fun shareText(text: String) {
      Log.d(TAG, "Shared ${text.length} characters from text selection")
      val send = Intent(Intent.ACTION_SEND)
          .setType("text/plain")
          .putExtra(Intent.EXTRA_TEXT, text)
      val chooser = Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      runCatching { service.startActivity(chooser) }
  }
  ```
- Dismiss `textSelection.dismiss()` everywhere `bubbleMenu.dismiss()` is called:
  - `onForegroundApp(...)` (~line 634)
  - `detach()` (~line 767)
  - `closeScan()` (~line 1118)
  - `deferredCaptureActive` (`setDeferredCaptureActive(true)`, ~line 308)
  - `onConfigurationChanged()` (so rotated boxes are never stale)
- Cleanup `CopyMenuText.kt` & `CopyMenuTextTest.kt`:
  - Remove `CopyMenuText.all` (verify no other callers exist via grep) and remove its test case in `CopyMenuTextTest.kt`.

#### Phase 5 Verification
```powershell
.\gradlew.bat :overlay:testDebugUnitTest --tests "com.vpr.screenlate.overlay.ui.TextSelectionModelTest" --tests "com.vpr.screenlate.overlay.CopyMenuTextTest" :app:compileDebugKotlin
```

---

## 4. Complete String Matrix (All 27 Locales)

Follow `ai/notes/translations.md` for all 27 locales (`values/` + 26 translated `values-*/`).

### `app/src/main/res/values*/strings.xml`

| Key | English (`values/`) | Russian (`values-ru/`) | Notes |
|---|---|---|---|
| `bubble_aim_below` | `Below` | `Снизу` | **Must be 1 short word** (3-segment `Segments` row) |
| `bubble_aim_cycle` | `Double-tap switches between` | `Двойной тап переключает` | Label above 3 `FilterChip`s |
| `bubble_aim_hint` *(update)* | `Where the bubble reads text: above the finger, at the center, or below the finger. Double-tap the floating bubble to switch between the checked positions (at least two).` | `Точка чтения относительно бабла: сверху, в центре или снизу. Двойной тап по раскрытому баблу переключает отмеченные варианты (минимум два).` | Replaces old 2-mode hint |
| `anki_pitch_colors` | `Color pitch accents in HTML` | `Цвета питч-акцента в HTML` | Japanese Anki switch |
| `anki_pitch_colors_hint` | `Adds inline HTML colors to pitch accent markers ({pitch-accents}, graphs, positions) legible on light and dark cards. Leaves {expression} and {pitch-accent-categories} unchanged.` | `Добавляет inline-цвета HTML в маркеры питч-акцента ({pitch-accents}, графики, позиции), читаемые на светлой и тёмной теме. Не меняет {expression} и {pitch-accent-categories}.` | Japanese Anki switch hint |
| `anki_tone_colors` | `Color pinyin tones in HTML` | `Цвета тонов пиньиня в HTML` | Chinese Anki switch |
| `anki_tone_colors_hint` | `Adds inline HTML colors per syllable to {reading}, {furigana}, and {sentence-furigana}, legible on light and dark cards. Leaves {expression} unchanged.` | `Окрашивает слоги в {reading}, {furigana} и {sentence-furigana} через inline-цвета HTML, читаемые на светлой и тёмной теме. Не меняет {expression}.` | Chinese Anki switch hint |
| `anki_tone_colors_yue` | `Color Jyutping tones in HTML` | `Цвета тонов ютпхина в HTML` | Cantonese Anki switch |
| `anki_tone_colors_hint_yue` | `Adds inline HTML colors per syllable to {reading}, {furigana}, and {sentence-furigana}, legible on light and dark cards. Leaves {expression} unchanged.` | `Окрашивает слоги в {reading}, {furigana} и {sentence-furigana} через inline-цвета HTML, читаемые на светлой и тёмной теме. Не меняет {expression}.` | Cantonese Anki switch hint |
| `anki_duplicate_deck_only_prevent` | `Current deck only` | `Только в текущей колоде` | Shown for `COLLECTION + PREVENT` |
| `anki_duplicate_deck_only_prevent_hint` | `Duplicates in other decks are shown as a hint, while tapping still adds a new note to the current deck.` | `Дубликаты в других колодах показываются подсказкой, но нажатие всё равно добавляет новую карточку в текущую колоду.` | Hint for `COLLECTION + PREVENT` |
| `anki_duplicate_deck_only_hint` *(update)* | `Duplicates in other decks stay untouched and are shown as a hint; a new note is added to the current deck.` | `Дубликаты в других колодах остаются без изменений и показываются подсказкой; новая карточка создаётся в активной колоде.` | Updated hint for `COLLECTION + OVERWRITE` |

### `overlay/src/main/res/values*/strings.xml`

| Key | Action | English (`values/`) | Russian (`values-ru/`) |
|---|---|---|---|
| `flag_region_es_ct` | Add | `Catalonia` | `Каталония` |
| `flag_region_es_ga` | Add | `Galicia` | `Галисия` |
| `flag_region_gb_wls` | Add | `Wales` | `Уэльс` |
| `flag_region_gb_sct` | Add | `Scotland` | `Шотландия` |
| `flag_region_ru_ta` | Add | `Tatarstan` | `Татарстан` |
| `flag_region_ru_ba` | Add | `Bashkortostan` | `Башкортостан` |
| `overlay_open_in_other_deck` | Add | `Open in another deck` | `Открыть в другой колоде` |
| `overlay_add_note_other_deck` | Add | `Duplicate in another deck — add to current deck` | `Дубликат в другой колоде — добавить в текущую` |
| `overlay_select_text` | Add | `Select text` | `Выделить текст` |
| `overlay_selection_copy` | Add | `Copy` | `Копировать` |
| `overlay_selection_select_all` | Add | `Select all` | `Выделить всё` |
| `overlay_selection_share` | Add | `Share` | `Поделиться` |
| `overlay_selection_close` | Add | `Close` | `Закрыть` |
| `overlay_selection_hint` | Add | `Tap or drag text to select` | `Нажмите или проведите по тексту` |
| `overlay_copy_all` | **Remove** | *(remove from all 27 locales)* | *(remove from all 27 locales)* |

---

## 5. Final Verification & Documentation Gate

After all 5 phases are implemented:

1. **Full automated gates:**
   ```powershell
   $env:JAVA_HOME = "C:\Program Files\Java\jdk-21"
   $env:PATH = "C:\Program Files\Git\cmd;$env:PATH"
   npm --prefix scripts/page-tests test
   .\gradlew.bat assembleDebug testDebugUnitTest lintDebug assembleDebugAndroidTest :build-logic:convention:test :app:lintVitalRelease
   ```
2. **Documentation updates (keep generic, no vendor/device/Lens mentions in human docs):**
   - `docs/usage.md`: document below-finger aim & double-tap cycle, on-screen text selection (replacing copy-all), colored HTML export toggle for Japanese/Chinese/Cantonese, and cross-deck duplicate indicator/behavior.
   - `docs/architecture.md`: mention `TextSelectionModel` / `TextSelectionOverlay` in the overlay summary if appropriate.
   - `ai/test-model.md`: update `BUB4` and add new test cases for below-finger aim, on-screen text selection (tap, diagonal drag, handles, bottom-edge flip, Share, Copy, Back, e-ink), colored HTML Anki export, cross-deck duplicate indicator, and Catalan Flag dialog localization.
   - `ai/backlog.md`: mark items `1.2.6`–`1.2.10` completed once verified.
   - `ai/status.md`: record session summary & test results.
3. **Emulator / device smoke check (when running on emulator/phone):**
   - Bubble Settings: verify 3-segment `Aim point` renders cleanly without truncation, 3 `FilterChip`s respect min-2 rule, double-tapping floating bubble cycles through checked modes, `BELOW_FINGER` places reticle 20 dp below bubble and reads text near bottom edge.
   - Bubble long-press → `Select text`: verify soft highlight on all lines, tap-word, smooth diagonal drag across multiple lines, handle drag & crossover, live OCR preview in toolbar, toolbar flip on bottom-edge text, `Copy` closes selection and restores floating bubble, `Back` closes selection.
   - Anki Settings + Popup: verify `Current deck only` toggle appears for both `PREVENT` and `OVERWRITE` under `Collection`, cross-deck duplicate shows dashed-book `+` on faded green pill, tap adds to target deck and turns into solid green `📖`, long-press shows `"Open in another deck"`; verify colored HTML export writes inline `<span style="color:#...">` for JP/ZH/YUE when enabled.
   - Languages → Catalan Flag dialog: verify `Catalonia` / `Каталония` displays instead of `ES-CT`.

---

## 6. Changelog

- **2026-12-15:** Initial plan created after codebase audit and owner confirmation of all decisions (D1–D10).
- **2026-12-15:** Added Workstream 3.5 (On-screen interactive text selection mode, D11–D14) after owner confirmation of entry point, gestures, toolbar actions, and post-copy exit behavior.
- **2026-12-15:** Updated D11 & D13 per owner decision to remove `"Copy all recognized text"` (`overlay_copy_all`) from the bubble long-press menu (replaced by `"Select text"`, which provides visual `"Select all"` + `"Copy"`).
- **2026-12-15:** Implemented D1–D14. Review fixes preserve duplicate checks across HTML coloration changes, segment words in App Text lines, keep selection visible and reachable at screen edges, and close it when the foreground changes. The device matrix is tracked in BUB25–BUB27, ANK52–ANK53, and LNG50.
- **2026-12-15:** Verified RTL and e-ink selection, the vertical overlay, and the Catalan flag dialog on API 30. Fixed selection boxes on blank App Text lines and flattened explicit line breaks for the single-line preview while preserving them in copied text.
- **2026-12-15:** Rewrote into an execution-grade, step-by-step handoff specification with exact file paths, verified Kotlin/JS signatures, balanced hex palette, 2-stage Line-First Projection algorithm for smooth diagonal dragging, edge-case guards, complete 27-locale string matrix, and per-phase verification commands.
