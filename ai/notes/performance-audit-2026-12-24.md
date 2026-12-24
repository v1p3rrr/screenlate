# Performance Audit Handoff (2026-12-24)

## Prompt for the Next Agent

> Read this document and independently **verify every finding against the current codebase** before changing any code. For each item:
> 1. Confirm the issue actually exists at the cited file and line (or mark it stale/false-positive/already-fixed).
> 2. Confirm the runtime impact is real (not negligible or already mitigated by another layer).
> 3. Implement clean, minimal fixes only for verified High and worthwhile Medium findings; add or update unit/JS tests where behavior could regress.
> 4. Also check the **Areas Not Yet Audited** section at the end for similar patterns (especially fan-out over `Language.entries`, uncached `Regex`, repeated Binder IPC, `DataStore` reads in loops, and Compose recomposition storms).
> 5. Run the relevant checks (`./gradlew ...`, `npm --prefix scripts/page-tests test`, and `scripts/check-dex-method-sizes.py` on the built APK). Commit and push verified fixes.

---

## Global Fan-Out Findings (Highest Priority)

These match the earlier `SearchScreen` pattern where per-language flow fan-out caused redundant work across every configured and unconfigured language.

### G1. `LocalNetworkViewModel` subscribes to `AudioSettingsRepository.settings(it)` for ALL `Language.entries` at the root of `MainActivity`
- **File:** `app/src/main/java/com/vpr/screenlate/audio/LocalNetworkAccess.kt:56-65`
- **Evidence:**
  ```kotlin
  private val audioLocalSources = combine(Language.entries.map { repository.settings(it) }) { all ->
      all.flatMap { settings -> settings.sources.filter { it.type.hasUrl && LocalNetwork.isLocalUrl(it.url) }.map { it.url } }
  }
  ```
- **Why it matters:** `LocalNetworkAskEffect()` is mounted directly inside `MainActivity.setContent` (`MainActivity.kt`). Each `repository.settings(language)` (`core/anki/src/main/java/com/vpr/screenlate/core/anki/audio/AudioSettings.kt:129`) performs `combine(dataStore.data, installed) { prefs, packs -> read(prefs, language).withCollections(language, packs) }`. On Android 17+ (`LOCAL_NETWORK_SDK`), any DataStore write or audio-pack change wakes up 50+ subscriptions and re-parses audio settings JSON for every language, including unconfigured ones.
- **Suggested fix:** Add a single `localAudioUrls(): Flow<List<String>>` (or equivalent) on `AudioSettingsRepository` that reads `dataStore.data` once and parses only language keys actually present in `prefs`.

### G2. `DictionariesViewModel.sortDictionaryIds()` subscribes to `sortDictionaryId(it)` for ALL `Language.entries`
- **File:** `app/src/main/java/com/vpr/screenlate/dictionaries/DictionariesViewModel.kt:481-482`
- **Evidence:**
  ```kotlin
  private fun sortDictionaryIds(): Flow<Map<Language, Long?>> =
      combine(Language.entries.map { language -> repository.sortDictionaryId(language).map { language to it } }) { it.toMap() }
  ```
- **Why it matters:** Creates 50+ DataStore flow subscriptions solely to construct a single `Map<Language, Long?>`, then feeds it into `DictionariesViewModel.state`.
- **Suggested fix:** Expose a single `sortDictionaryIds(): Flow<Map<Language, Long?>>` on `DictionaryRepository` reading `preferences.data` once.

---

## Compose UI & Scrolling (`app/`)

### C1. `debuggable = true` dev-release APKs omit `baseline.prof` and disable AOT compilation
- **Verified evidence:** `testdata/local-research/builds/screenlate-dev-55315d90-arm64-min.apk` (built with `release.debuggable = true`) contains **0** `baseline.prof` / `dexopt` entries. AGP skips `compileReleaseArtProfile` and ART skips AOT compilation for Compose on `debuggable = true` builds.
- **Context:** The popup WebView renders in the system Chromium/Skia GPU process (native C++), which stays 120 Hz even when the host APK is `debuggable = true`. `MainActivity.kt` and `AndroidManifest.xml` do not restrict refresh rate (`preferredDisplayModeId` / `preferredRefreshRate` / `frameRate`).
- **Verification step:** Compare scrolling smoothness on device between identical builds with `release.debuggable = true` and `release.debuggable = false`. Only consider explicit refresh-rate window hints if the `debuggable = false` build still feels capped at 60 Hz.

### C2. [High] Eager non-lazy `Column` rendering in `DictionariesScreen`
- **File:** `app/src/main/java/com/vpr/screenlate/dictionaries/DictionariesScreen.kt:140-150, 265-391`
- **Finding:** Uses `Column(... verticalScroll(scroll))` and renders every installed `DictionaryCard`, `TaskCard`, and expanded catalog section's `CatalogCard` eagerly with `forEach`.
- **Additional unremembered allocations in the same file:**
  - `:191` `turnedOn = state.languages.map { it.code }`
  - `:201` `taskItems(state.tasks)`
  - `:268-270` `section.dictionaries.count { ... }`
  - `:310-318` `onRepair = if (...) { { ... } } else null`
  - `:319` `SortChoice(dictionary.id == state.sortDictionaryId) { viewModel.setSortDictionary(dictionary) }` (new object + capturing lambda per card per recomposition)
  - `:353-366` unremembered `download` and `card` lambdas capturing `state.waitingForNetwork` / `state.offlineMode`
  - `:1222`, `:555`, `:819` `Formatter.formatShortFileSize(LocalContext.current, ...)` on every recomposition (also in `LanguagesScreen.kt:412, 424`).
- **Suggested fix:** Start with `remember` for derived lists/sizes and stable callbacks; evaluate migrating the screen to `LazyColumn` with `key` + `contentType`.

### C3. [High] Unremembered `filter` + `sortedWith` in `HiddenAppsScreen` `LazyColumn`
- **File:** `app/src/main/java/com/vpr/screenlate/bubble/HiddenAppsScreen.kt:88-91`
- **Finding:** Re-filters, allocates `it.label.lowercase()`, and re-sorts all installed apps on every recomposition (each checkbox toggle or search keystroke); missing `contentType`.
- **Suggested fix:** `remember(apps, filter, hiddenPackages)` (or `derivedStateOf`) and add `contentType = "app"`.

### C4. [High] Synchronous `PackageManager` IPC inside composition in `BubbleSettingsScreen`
- **File:** `app/src/main/java/com/vpr/screenlate/bubble/BubbleSettingsScreen.kt:111-113`
- **Finding:** `remember(settings.hiddenPackages) { settings.hiddenPackages.count { context.packageManager.getLaunchIntentForPackage(it) != null } }` executes Binder IPC per hidden package on the Main thread.
- **Suggested fix:** Use `produceState(initialValue = 0, settings.hiddenPackages)` with `withContext(Dispatchers.IO)` (matching `AiSettingsScreen.kt:122-128`).

### C5. [High] Broad root flow collection in `HomeScreen`
- **File:** `app/src/main/java/com/vpr/screenlate/home/HomeScreen.kt:90-101, 119-123`
- **Finding:** Collects 10+ `StateFlow`s at the top of `HomeScreen` (including `installation` and `catalogEntries`) and rebuilds `displayedProblems = buildList { ... }` on every recomposition.
- **Suggested fix:** Scope `installation` / `catalogEntries` collection inside `LanguagesCard` and `remember` `displayedProblems`.

### C6. [Medium] Unremembered `ColorScheme` / `Accent` in `ScreenlateTheme`
- **File:** `app/src/main/java/com/vpr/screenlate/ui/theme/Theme.kt:85-99`
- **Finding:** `dynamicDarkColorScheme` / `dynamicLightColorScheme` / `toColorScheme()` / `toAccent()` run directly in composition without `remember`.
- **Suggested fix:** Wrap in `remember(eInk, useSystem, darkTheme, generatedPalette, context)`.

### C7. [Medium] Missing `key` / `contentType` in `LazyColumn`s
- `app/src/main/java/com/vpr/screenlate/settings/SettingsScreen.kt:203` — missing both `key` and `contentType`.
- `app/src/main/java/com/vpr/screenlate/ai/AiSettingsScreen.kt:1189` — missing `contentType`.
- `app/src/main/java/com/vpr/screenlate/ai/AiExternalAppPicker.kt:257` — missing `contentType`.
- `app/src/main/java/com/vpr/screenlate/translate/TranslationLanguageDialog.kt:96, 102` — missing `contentType`.

### C8. [Medium] Non-lazy `Column` in `LanguagesScreen`
- **File:** `app/src/main/java/com/vpr/screenlate/languages/LanguagesScreen.kt:105-175`
- **Finding:** Eagerly renders all turned-on, leftover, and disabled languages inside `verticalScroll`.

### C9. [Low] Boxed float state & minor allocations
- `app/src/main/java/com/vpr/screenlate/bubble/BubbleSettingsScreen.kt:225` — `mutableStateOf(sizeDp.toFloat())` -> `mutableFloatStateOf`.
- `app/src/main/java/com/vpr/screenlate/audio/AudioSettingsCards.kt:394` — `mutableStateOf(volume.toFloat())` -> `mutableFloatStateOf`.
- `app/src/main/java/com/vpr/screenlate/bubble/BubbleSettingsScreen.kt:163` — `DockSide.entries.filterNot { it.horizontal }` -> constant list.
- `app/src/main/java/com/vpr/screenlate/navigation/ScreenlateNavHost.kt:229-233` — unremembered navigation lambdas.
- Consider checking Compose compiler reports for `CatalogSection`, `CatalogItem`, `LanguageProfilesState`, `InstallationStatus`, `AiSettings` stability (note `compose-stability.conf` already covers core types).

---

## Overlay, Bubble, Popup & WebView (`overlay/`)

### O1. [High] `distanceFromDockEdge()` calls `screenBounds()` twice per `ACTION_MOVE`
- **File:** `overlay/src/main/java/com/vpr/screenlate/overlay/OverlayController.kt:1613-1627, 1132-1174, 1677-1683`
- **Finding:** After `moved` becomes true, `distanceFromDockEdge()` calls `screenBounds()` (WindowManager IPC) twice per move event even when `alongDock == false` (floating drag). `dragTo()` also issues `updateViewLayout` per touch event without frame coalescing.
- **Suggested fix:** Guard with `if (moved && alongDock)`, cache `screenBounds` per drag gesture, and skip `updateViewLayout` when rounded `(x, y, w, h)` are unchanged.

### O2. [High] `refreshPopup()` serializes `LookupResult` JSON on Main thread
- **File:** `overlay/src/main/java/com/vpr/screenlate/overlay/OverlayController.kt:2676-2697`
- **Finding:** Calls `popupState(view)` synchronously on Main (unlike `showLookup` which uses `popupStateOffMain` on `Dispatchers.Default`).
- **Suggested fix:** Move `PageState.build` off Main.

### O3. [High] Boxed `listOf(...)` allocations on every popup move/draw
- **File:** `overlay/src/main/java/com/vpr/screenlate/overlay/popup/PopupController.kt:219-221, 238-243, 257-259`
- **Finding:** Constructs two `listOf(params.flags, params.x, params.y, params.width, params.height)` solely to compare primitive `Int` fields.
- **Suggested fix:** Compare primitive fields directly.

### O4. [High] Double JSON decode & repeated `evaluateJavascript` in `PopupNotes.kt`
- **File:** `overlay/src/main/java/com/vpr/screenlate/overlay/anki/PopupNotes.kt:423-425, 467-468, 731-739`
- **Finding:** `markNotes()` and `currentTerms()` run `JSON.stringify(...)` inside WebView and then double-deserialize via `json.decodeFromString<T>(json.decodeFromString<String>(raw))`.
- **Suggested fix:** Return raw JS objects/arrays directly from `evaluateJavascript` and decode once.

### O5. [High] Synchronous `getComputedStyle` passes in `popup.js`
- **Files:** `overlay/src/main/assets/popup/popup.js:2342-2380` (`placeDictionaryNames`), `:2599-2644` (`markScript`, `weightOf`)
- **Finding:** Forces synchronous style recalculation on large dictionary entries after DOM insertion. In `markScript`, a `MutationObserver` on `document.body` queries `getComputedStyle(node).fontWeight` on every matching text node's parent.
- **Suggested fix:** Cache `weightOf(element)` in a `Map<Element, number>` per `markScript` pass; skip `getComputedStyle` for known HTML block/inline tags when dictionary CSS doesn't override `display`.

### O6. [Medium] Per-frame `measureText` during `BubbleView` spinner
- **File:** `overlay/src/main/java/com/vpr/screenlate/overlay/ui/BubbleView.kt:61-69, 232-240`
- **Suggested fix:** Cache `measuredGlyphWidth` when glyph/language/size changes.

### O7. [Medium] Per-touch allocations in `CropView.pick()` / `corners()`
- **File:** `overlay/src/main/java/com/vpr/screenlate/overlay/ui/CropView.kt:99-112`
- **Finding:** Allocates `Pair`s, `listOf`, `.zip()`, and calls `hypot()` twice on `ACTION_DOWN`.
- **Suggested fix:** Simple 4-way squared-distance comparison using primitive `Float`s.

### O8. [Medium] `TextSelectionOverlay` gesture exclusion IPC & luminance recomputation
- **File:** `overlay/src/main/java/com/vpr/screenlate/overlay/ui/TextSelectionOverlay.kt:238-262, 356`
- **Suggested fix:** Precompute handle stroke color from immutable `accent` in `init`; reuse `Rect` instances and list for `systemGestureExclusionRects`.

### O9. [Medium] `OverlayController.loadDictionaryStyles()` JSON encoding on Main
- **File:** `overlay/src/main/java/com/vpr/screenlate/overlay/OverlayController.kt:2602-2625`
- **Suggested fix:** Move `json.encodeToJsonElement` to `Dispatchers.Default`; cache by language/dictionary version.

### O10. [Medium] File operations in `PopupNotes.resolveGlossaryMedia()`
- **File:** `overlay/src/main/java/com/vpr/screenlate/overlay/anki/PopupNotes.kt:1106-1126`
- **Suggested fix:** Wrap `anki.mediaDirectory()` and `file.delete()` in `withContext(Dispatchers.IO)`.

### O11. [Medium] `AudioEditorController` 1 s polling loop pushes unchanged status JSON
- **File:** `overlay/src/main/java/com/vpr/screenlate/overlay/anki/AudioEditorController.kt:445-456`
- **Suggested fix:** Diff against the previous status snapshot before calling `evaluateJavascript`, or stop polling when idle.

### O12. [Low] Redundant calls & stringify equality in `popup.js`
- `overlay/src/main/assets/popup/popup.js:322-324` & `402-403`: `placeInlineOcrWarning`, `drawTranslation`, and `drawAiAction` run twice on full `draw()`.
- `overlay/src/main/assets/popup/popup.js:343-354, 363-370`: `resultsKey` / `termsKey` use `JSON.stringify(state.results.map(...))` on every `update()`; replace with field-by-field loop.
- `overlay/src/main/java/com/vpr/screenlate/overlay/anki/AudioEditorController.kt:610-611`: explicitly close `session.waveforms` channel on teardown.

---

## Core, Anki, Dictionary, OCR & Media (`core/`, `dictionary/`)

### K1. [High] N+1 AnkiDroid `ContentProvider` IPC & redundant `decks()`/`fields()` calls
- **Files:**
  - `core/anki/src/main/java/com/vpr/screenlate/core/anki/AnkiDroid.kt:89-103` (`findDuplicatesOrNull` calls `noteDecksOrNull(note.id)` per matching note, plus uncached `scopeDecksOrNull` -> `api.deckList`).
  - `core/anki/src/main/java/com/vpr/screenlate/core/anki/AnkiNotes.kt:382-399` (`prepare` bypasses `fieldNames(modelId)` cache; calls `anki.decks()` twice via `targetDeckIds` at `:326-332`).
  - `core/anki/src/main/java/com/vpr/screenlate/core/anki/AnkiNotes.kt:483-507` (`writeClaimed` re-queries `fields`, `models`, `decks` right after `prepare`).
- **Suggested fix:** Pass fetched `decks` into `targetDeckIds()`, reuse `fieldNames(modelId)` in `prepare()`, batch card-deck lookup where possible, and reuse validated state between `prepare()` and `writeClaimed()` where safe.

### K2. [High] Per-lookup `Regex` recompilation & double `TextReplacements.applyMapped`
- **Files:**
  - `dictionary/api/src/main/java/com/vpr/screenlate/dictionary/api/LookupVariants.kt:48-57, 118-122` (no compiled `Regex` cache; `replaceWithTimeout` at `:59-105` also takes lock/semaphore + allocates `FutureTask` + dispatches to executor per rule per lookup).
  - `dictionary/api/src/main/java/com/vpr/screenlate/dictionary/api/DictionaryLookup.kt:78-80, 106` (`applyMapped` runs twice per lookup).
- **Suggested fix:** Bounded LRU cache of compiled `Regex` keyed by `(pattern, ignoreCase)` and reuse the mapped result from `hasStart`.

### K3. [High] Tesseract full-screen pixel array duplication & per-pixel JNI loop
- **File:** `core/ocr/src/main/java/com/vpr/screenlate/core/ocr/tesseract/TesseractOcrEngine.kt:105-128`
- **Finding:** `isDark` calls `image.getPixel(x, y)` in a nested loop (~40k JNI calls on 1080×2400). `prepared` allocates both `IntArray(width * height)` (~10.4 MB) and a new `Bitmap` (~10.4 MB) simultaneously.
- **Suggested fix:** Invert with `Canvas` + `ColorMatrixColorFilter`; sample luminance via row reads or small downscaled bitmap.

### K4. [Medium] Per-line / per-row allocations in Paddle & ML Kit OCR
- `core/ocr/src/main/java/com/vpr/screenlate/core/ocr/paddle/PaddlePipeline.kt:66-74` — allocates `Matrix`, `BitmapShader`, `Bitmap`, `Canvas`, `Paint`, `IntArray` per detected line.
- `core/ocr/src/main/java/com/vpr/screenlate/core/ocr/paddle/TextDetection.kt:122-132` — `floatArrayOf(...).copyInto(...)` per row.
- `core/ocr/src/main/java/com/vpr/screenlate/core/ocr/paddle/TextRecognition.kt:31` — new `FloatArray(3 * 48 * width)` per line.
- `core/ocr/src/main/java/com/vpr/screenlate/core/ocr/mlkit/MlKitOcrEngine.kt:125-133` — new `IntArray(area.width() * area.height())` per word with ≥3 symbols.
- `core/ocr/src/main/java/com/vpr/screenlate/core/ocr/lens/LensOcrEngine.kt:145-147` — default 32-byte `ByteArrayOutputStream` (pre-size to ~64 KB).

### K5. [Medium] Raw `Thread` creation on every preview play/pause/seek
- **File:** `core/media/src/main/java/com/vpr/screenlate/core/media/AudioPreviewPlayer.kt:97, 154`
- **Suggested fix:** Reuse a bounded executor.

### K6. [Medium] Debug-only `BackgroundDiagnostics` unthrottled IPC & screen-off polling
- **File:** `core/common/src/debug/java/com/vpr/screenlate/core/common/diagnostics/BackgroundDiagnostics.kt:71-76, 124, 130-136, 147-189`
- **Note:** Zero release impact (`src/debug/`). In debug builds, `event()` calls `systemState()` outside `DiagnosticSampleGate`, and the 60 s timer keeps running during `screen_off` / `deviceIdle`.

### K7. [Medium] Global mutex in `HoshidictsEngine` & uncached package lookup in `AnkiDroid.sendMedia`
- `dictionary/engine-hoshidicts/src/main/java/com/vpr/screenlate/dictionary/engine/hoshidicts/HoshidictsEngine.kt:194-199` — single `Mutex` serializes `load`, `lookup`, `styles`, `media`, `kanji` (verify if native session requires full serialization).
- `core/anki/src/main/java/com/vpr/screenlate/core/anki/AnkiDroid.kt:116` — `AddContentApi.getAnkiDroidPackageName(context)` runs on every media attachment.

---

## Verified Clean / Low Risk
- `AiSettingsScreen.kt:122-128`, `PhotoHistoryScreen.kt:443-449`, `HiddenAppsScreen.kt:123-134` properly offload IO/bitmap/PackageManager work to `Dispatchers.IO`.
- `AudioPlayer.kt:42`, `SentenceRecorder.kt`, `AudioExporter.kt` properly keep IO/encoding off `Dispatchers.Main`.
- `PopupNotes.release()`, `AudioEditorController.release()`, and `OverlayController.stop()` cancel jobs and clear listeners cleanly.
- `SearchScreen.kt:187-188` and `OverlayController.kt:2792-2793` use `runBlocking` inside `LookupPage.Callbacks.media()` — verify caller thread (`shouldInterceptRequest` normally runs on a WebView IO thread).

## Areas Not Yet Audited (Check Next)
1. **Compose compiler stability reports** — run with `reportsDestination` enabled to see actual skippability / instability across `DictionariesScreen`, `AnkiSettingsScreen`, `AiSettingsScreen`, `HomeScreen`.
2. **All remaining `combine(...)` / `DataStore.data` collectors** — especially in `BackupManager.kt`, `CameraRecognition.kt`, `LanguagesViewModel.kt`, `HomeViewModel.kt`, and `LanguageInstallation.kt` (verify none re-emit or re-parse for all enabled languages when an unrelated preference changes).
3. **Startup time (`ScreenlateApplication.onCreate` and Hilt eager singletons)** — measure cold-start work before first frame on a `debuggable = false` release build.
4. **Native `engine-hoshidicts` lookup & `dictionary/render-yomitan` JS/CSS** — memory/time on large dictionaries (e.g., Jitendex, BKRS) and `markScript` / `definition.js` overhead.
5. **Memory / GC churn in `AudioEditor` waveform rendering** (`audio-editor.js` canvas redraws) and `CropEditor` bitmap copies.
6. **App-wide `Language.entries` loops in `SettingsReset.kt` and `OcrModelChoices.kt`** (minor unless called frequently, verify call sites).
