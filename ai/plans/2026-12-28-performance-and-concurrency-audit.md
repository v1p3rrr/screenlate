# Repo-Wide Performance, Concurrency & Redundant-Update Audit Plan

**Date:** 2026-12-28  
**Baseline:** `v1.3.0` (`main`), building on [performance-audit-2026-12-24.md](../notes/performance-audit-2026-12-24.md) (already-fixed items `G1`, `G2`, `C2` catalog/tasks, `C3`–`C7`, `O1`–`O5`, `O9`–`O11`, `K2`, `K3` are excluded) and separate from the urgent `v1.3.1` hotfix plan [2026-12-28-dialog-capture-and-accessibility-deadlock-fix.md](2026-12-28-dialog-capture-and-accessibility-deadlock-fix.md).  
**Methodology:** Two-pass static audit across all four repository slices (`app/`, `overlay/` + `dictionary/render-yomitan/`, `core/*` + owned JNI glue, `dictionary/*` + owned C++/JNI glue):
1. Broad per-module scan + repo-wide pattern greps (`SharingStarted.Eagerly`, `runBlocking`, `CoroutineScope(`, `Language.entries`, `dataStore.data`, `deleteRecursively`, `packageManager.`, `Settings.Secure.`/`System.`).
2. Independent adversarial ("skeptic") verification of every finding against live callers, callees, dispatchers, and `StateFlow` equality semantics.

---

## Skeptic Verification Summary

Every finding in this document was re-checked independently before finalizing:
- **Removed false positives (2):**
  - `DictionaryRepository.sortDictionaryId(language)` — zero production callers (`DictionariesViewModel` uses `sortDictionaryIds()` which already has `.distinctUntilChanged()` at `DictionaryRepository.kt:95`).
  - `BubbleView.loading` — already guarded with `if (field == value) return` at `BubbleView.kt:163`.
- **Corrected / downgraded claims (7 major refinements):**
  - `SearchViewModel.results` / `SearchScreen` (`P1-2`): WebView flicker & scroll reset while `dictionaryReady == true` is **disproved** (`SearchResults` and nested lookup types are `data class`es with `installation = null` when ready, so `StateFlow` absorbs identical emissions). Real remaining cost (**Medium**): `lookup.lookupQuery()` still re-runs on `Dispatchers.Default` on every download tick for `selected`, and when `dictionaryReady == false`, `installation` changes on every tick and re-renders the same static message.
  - `CompositeOcr` / `MlKitOcrEngine` / `LensOcrEngine` (`P2-3`): downgraded to **Medium** (`CompositeOcr`) / **Low** (`MlKit`, `Lens`). ML Kit inference runs via async GMS `Task` (alignment already on `Default`) and `LensOcrEngine` already dispatches on `Default`/`IO`/`Default`. Real Main-thread work is narrower: `NetworkStatus.isOnline()` IPC (including on `ACTION_DOWN` in `prepareLens()`), one-time `TextRecognition.getClient()`, `LensProtocol.buildRequest` byte copy, and `OcrPage.inLanguage()`.
  - `DictionaryRepository.restore()` & `import()` (`P2-3`): do **not** run on Main (`BackupManager` uses `Dispatchers.IO`; `DictionaryImportWorker` is a worker). Real issue (**Medium**): they hold `DictionaryRepository.mutex` across `deleteRecursively()`, blocking concurrent overlay lookups / WebView media reads. (`load()`, `delete()`, `deleteAll()` remain **Confirmed High** on Main.)
  - `OverlayController.refreshPopup()` (`P1-1`): short-circuits when the popup is closed; when the popup **is** open, unrelated DataStore writes genuinely fire it **twice** (`themeMode` + `eInk`), and `applySettings()` has no `new == previous` guard and fires twice (`overlaySettings` + `offlineMode`).
  - `AudioPages.kt` regexes (`P5-3`): static regexes are already precompiled (`:19-22, 43`); `:205` and `:272` are dynamic per-term regexes that cannot be module constants, though they should be hoisted out of $O(N \log N)$ comparators (`linguaLibre` / `byRegion`).
  - `DictionaryLookup` caching (`P3-3` safety caveat): `cachedStyles` **must** remain keyed on `loadedGeneration` (not `registryGeneration`), because `engine.styles()` reflects only the currently loaded language.
  - `OfflineAudioWork.kt:77-84` (`P5-3` safety caveat): re-reading WorkManager state inside `lock.withLock` prevents stale emission races with `enqueue`/`cancel`; replace blocking `.get()` with suspending `.await()` instead of blindly reusing the pre-lock emitted list.
- **Added from repo-wide grep sweep (1):**
  - `FieldTemplate.LANGUAGE_MARKERS` (`core/anki/.../FieldTemplate.kt:69`) eagerly initializes all ~70 `LanguageSupport` objects on first `FieldTemplate` access, even though it is only read by `isKnown()` (`P2-1`).
- **Additional low-impact downgrades** (preserved for completeness in `P5-3` or marked **Low** inline): `DictionaryReset`, `BubbleTileService`, `OcrModelChoices.all` (already has `.distinctUntilChanged()` at `:43`), `OcrModelsViewModel`, `UpdateViewModel.<init>`, `LocalNetworkAskEffect`, `DictionaryImports.dismiss()`, `FirstRunScreen`, `form_of.cpp:150-156`, double `shownBy()`.

---

## Executive Summary

- **Deadlocks:** Beyond the `ScreenlateAccessibilityService` main-thread `window.root` self-deadlock covered in the `v1.3.1` hotfix plan, lock hierarchies across `SentenceRecorder`, `PlaybackCoordinator`, `AnkiNotes`, `AiService`, `DictionaryRepository`, `HoshidictsEngine`, `DictionaryImports`, and `DictionaryCatalog` were audited and confirmed **acyclic** (no classic AB-BA mutex deadlocks).
- **Systemic Root Cause #1 — Shared `DataStore` fan-out & missing `distinctUntilChanged()`:** Nearly all preference repositories share one `DataStore<Preferences>` (`"settings"`) without raw-key projection or `.distinctUntilChanged()`. Every unrelated write (docking the bubble, collapsing a dictionary, saving `lastSavedNoteId`, toggling aim mode) triggers cascading JSON re-parsing, popup redraws (when open), CSS/palette regeneration, and `PackageManager` IPCs.
- **Systemic Root Cause #2 — Multi-language `LanguageInstallation.observe()` fan-out & eager teardowns:** `CameraRecognitionController` (leaked `@Singleton` `SharingStarted.Eagerly`), `HomeViewModel`, and `SearchViewModel` subscribe to redundant or overly broad `LanguageInstallation` trees, triggering repeated disk scans (`missingFiles()`, `localCatalog()`) and redundant background lookups on download progress ticks.
- **Systemic Root Cause #3 — Main-thread blocking I/O & Binder IPC:** Cold start (`BackgroundTip` up to 23× `PackageManager` IPC, `OcrModelStore.init` double disk scan, eager `HEADWORD_MARKS` & `LANGUAGE_MARKERS`), overlay drags (`placeDocked`/`dockScreen`/`usableBounds` 3× `WindowManager` IPC per move), lookups (`DictionaryRepository.load`/`isIntactQuick`, `DictionaryLookup` sorting/merging + conditional regex timeouts, `noteSource`/`appLabel`), and deletions (`deleteRecursively` on Main under `DictionaryRepository.mutex`).
- **Systemic Root Cause #4 — Hot-path CPU & DOM churn:** C++ `strip_form_of()` parsing & discarding every structured-content glossary JSON on every lookup, `YomitanSorter` regex/`IntStream` work inside $O(N \log N)$ comparators, and `audio-editor.js` rebuilding full SVG `innerHTML` + triple forced synchronous layouts at 20 Hz during playback and dragging.

---

## Batch 1: Shared `DataStore` Storm & `LanguageInstallation` Fan-Out (Highest Systemic Impact)

### P1-1. Add raw-key projection & `.distinctUntilChanged()` across shared `DataStore<Preferences>` repositories
- **Severity:** High (core overlay/appearance/AI repos), Medium (`Anki`/`Audio`/`Translation`/`Lookup`), Low (`CropArea`/`Recording`/`UpdateSettings`/`BubbleTileService`/`OcrModelChoices`/`DictionaryReset`)
- **Files:**
  - **High impact:**
    - `core/common/src/main/java/com/vpr/screenlate/core/common/settings/AppSettingsRepository.kt:28, 64, 97, 114, 127, 134, 160, 167, 180, 190, 213`
    - `overlay/src/main/java/com/vpr/screenlate/overlay/settings/OverlaySettingsRepository.kt:180`
    - `overlay/src/main/java/com/vpr/screenlate/overlay/settings/PopupAppearanceRepository.kt:118` & `PageAppearance.kt:45-54`
    - `core/ai/src/main/java/com/vpr/screenlate/core/ai/AiSettingsRepository.kt:31-32, 313-333` & `AiExternalHandoff.kt:138`
    - `overlay/src/main/java/com/vpr/screenlate/overlay/OverlayController.kt:675-751, 913`
  - **Medium impact:**
    - `core/anki/src/main/java/com/vpr/screenlate/core/anki/settings/AnkiSettings.kt:200`
    - `core/anki/src/main/java/com/vpr/screenlate/core/anki/audio/AudioSettings.kt:241-243` (`settings(language)`)
    - `core/translate/src/main/java/com/vpr/screenlate/core/translate/TranslationSettings.kt:54, 108-127`
    - `dictionary/api/src/main/java/com/vpr/screenlate/dictionary/api/settings/LookupSettings.kt:80-94, 142-153`
  - **Low impact (clean up in same pass):**
    - `core/anki/src/main/java/com/vpr/screenlate/core/anki/settings/CropAreaSettings.kt:107`
    - `core/media/src/main/java/com/vpr/screenlate/core/media/RecordingSettingsRepository.kt:17-18, 50` (calls `prefs.asMap()` 10× per emission; keep single `val map = prefs.asMap()` to preserve type-safety against corrupted keys)
    - `app/src/main/java/com/vpr/screenlate/update/UpdateSettings.kt:46-59` & `UpdateViewModel.kt:28-29, 61-67` (subscribes twice; decodes `INSTALLED_RELEASE` JSON twice when non-null)
    - `overlay/src/main/java/com/vpr/screenlate/overlay/BubbleTileService.kt:26-36` (active while Quick Settings shade is open)
    - `core/ocr/src/main/java/com/vpr/screenlate/core/ocr/model/OcrModelChoices.kt:41-43, 55` (already has `.distinctUntilChanged()` at `:43`, but allocates ~65 `Preferences.Key` objects on unrelated writes while `OcrModelsScreen` is open)
    - `dictionary/api/src/main/java/com/vpr/screenlate/dictionary/api/registry/DictionaryReset.kt:46, 49`
- **Problem:** `SnapshotDataStore.data` delegates directly to AndroidX `DataStore.data`, emitting on every write to any key in `"settings"`. Unguarded `.map { decode(...) }` flows trigger:
  - When the popup is open, every unrelated write (e.g., collapsing a dictionary, saving `lastSavedNoteId`) fires `OverlayController.refreshPopup()` **twice** (`themeMode` + `eInk`), cancelling the first and running full `popupStateOffMain` + `popup.update(state)`.
  - Every unrelated write fires `OverlayController.applySettings()` **twice** (`overlaySettings` + `offlineMode`) with no `new == previous` guard, calling `BackgroundDiagnostics.update` and `updateAimVisuals()` (`layerView.clearAim()` + `bubbleView.showCenterDot = ...`).
  - Full `PageAppearance.build()` (CSS analysis + `PaletteGenerator` + font-faces JSON) runs on both `appearance(language)` and `paletteConfig` emissions before downstream `.distinctUntilChanged()` at `PageAppearance.kt:54`.
  - 5-key AI JSON re-decoding + 2× `PackageManager.getApplicationInfo` IPC per external AI app × 2 emissions (`aiServices.settings.settings` + `offlineMode` in `OverlayController.kt:689-729`, calling `isAppInstalled` and then `loadAppIconDataUri` which calls `isAppInstalled` again at `AiExternalHandoff.kt:138` before checking `iconCache`).
  - Repeated `AnkiSettings` / `AudioSettings` / `TranslationSettings` / `LookupSettings` JSON decoding on unrelated writes.
- **Fix:**
  1. For simple scalar flows (`AppSettingsRepository`, `DictionaryReset`), append `.distinctUntilChanged()`.
  2. For JSON-backed repositories (`AiSettingsRepository`, `AnkiSettingsRepository`, `AudioSettingsRepository.settings(language)`, `TranslationSettingsRepository`, `CropAreaSettingsRepository`, `LookupSettingsRepository`, `UpdateSettingsRepository`, `OverlaySettingsRepository`, `PopupAppearanceRepository`), project raw preference key values first → `.distinctUntilChanged()` → `.map(::decode)` (matching `AudioSettingsRepository.localAudioUrls()`).
  3. Cache `Preferences.Key` instances (per-language key maps in `LookupSettingsRepository` and `OcrModelChoices`), and snapshot `val map = prefs.asMap()` once per read in `RecordingSettingsRepository.readSettings()`.
  4. In `OverlayController`, guard `themeMode`/`eInk`/`offlineMode` collectors with `distinctUntilChanged()`, add a `new == previous` short-circuit in `applySettings()`, pass `ApplicationInfo` or avoid double `isAppInstalled` in `AiExternalHandoff.loadAppIconDataUri`, and narrow `BubbleTileService` to the specific keys it needs.

### P1-2. Fix `LanguageInstallation` fan-out, lifetime leaks, and Search download-tick re-lookups
- **Severity:** High (`CameraRecognitionController`, `HomeViewModel`), Medium (`SearchViewModel`, `LanguageInstallation.observe`), Low (`OcrModelsViewModel`)
- **Files:**
  - `app/src/main/java/com/vpr/screenlate/camera/CameraRecognition.kt:116, 133-152, 198-199`
  - `app/src/main/java/com/vpr/screenlate/home/HomeViewModel.kt:219, 232-234`
  - `app/src/main/java/com/vpr/screenlate/search/SearchViewModel.kt:95-98, 109-112` & `SearchScreen.kt:460`
  - `overlay/src/main/java/com/vpr/screenlate/overlay/install/LanguageInstallation.kt:87-109`
  - `app/src/main/java/com/vpr/screenlate/languages/OcrModelsViewModel.kt:42-49`
- **Problem:**
  1. `CameraRecognitionController` is a `@Singleton` (bound via `@Binds` in `SingletonComponent`) with `SharingStarted.Eagerly` on a never-cancelled `scope`. Once Camera is opened once, it stays subscribed forever to `N + 1` `installation.observe(...)` trees (`selected` duplicated) and tears down/rebuilds all `N + 1` trees (running `N + 1` `missingFiles()` disk scans + `localCatalog()` reads) on every `selected`/`active`/flag change.
  2. `HomeViewModel.languageInstallations` flatMaps directly on `profiles.state` instead of `profiles.state.map { it.turnedOn }.distinctUntilChanged()`, tearing down and rebuilding all `N` `installs.observe` trees on every active-language switch, star toggle, or flag change, and duplicating `active` at `:219`.
  3. `SearchViewModel.results` combines `query` with raw `installation.observe(selected)`: every download progress tick emits a new `InstallationStatus` (`tasks.percent`), re-running `lookup.lookupQuery()` on `Dispatchers.Default` (wasted background CPU/JNI). When `dictionaryReady == true`, `StateFlow` absorbs the identical `SearchResults` (so `SearchScreen` does *not* flicker); when `dictionaryReady == false`, `installation` changes on every tick and redundantly re-renders the same static status string.
  4. `LanguageInstallation.observe()` combines the entire 25-field `OverlaySettings` instead of `(textSource, ocrEngines)`, re-running `installationStatus()` on every unrelated write (`:109` already deduplicates downstream `InstallationStatus`).
  5. `OcrModelsViewModel.lists` combines full `languageProfiles.state` and unfiltered `imports.tasks` (low impact: already uses `.flowOn(Dispatchers.IO)`, `WhileSubscribed(5_000)`, and `StateFlow` dedup).
- **Fix:**
  1. Narrow `LanguageInstallation.observe()`'s `OverlaySettings` input via `.map { it.textSource to it.ocrEngines }.distinctUntilChanged()`. Consider a shared multi-language observation helper reading `missingFiles()` and `localCatalog()` once per batch rather than `N` times.
  2. In `CameraRecognitionController`: switch to `SharingStarted.WhileSubscribed(5_000)`, share one `enabled` observation and project `selected` status from it without duplicating `N + 1`, and key the `gaps` flatMap on `enabled.distinctUntilChanged()`.
  3. In `HomeViewModel`: key `languageInstallations` on `profiles.state.map { it.turnedOn }.distinctUntilChanged()`, and derive `installation` for the active language from it instead of opening a duplicate `installs.observe`.
  4. In `SearchViewModel.results`: project `installation.observe(selected)` to `if (it.dictionaryReady) null else it.summaryKey` (or `it.takeUnless { it.dictionaryReady }?.copy(tasks = ...)` ignoring percent ticks) with `.distinctUntilChanged()`, so download ticks neither re-run `lookupQuery()` nor re-render the static missing-dictionary prompt.
  5. In `OcrModelsViewModel`: project `profiles.state` to `turnedOn` and filter `imports.tasks` to OCR-model tasks before combining.

### P1-3. Fast-path `AppSettingsRepository.blocksRemoteAccess()` & guard `CameraPreferences.languages` `store.edit`
- **Severity:** Medium
- **Files:**
  - `core/common/src/main/java/com/vpr/screenlate/core/common/settings/AppSettingsRepository.kt:196-203`
  - `core/photos/src/main/java/com/vpr/screenlate/core/photos/CameraPreferences.kt:42-49`
- **Problem:**
  - `blocksRemoteAccess()` unconditionally executes `runBlocking { offlineMode.first() }` on every HTTP request (`OfflineInterceptor`), WebView non-local `shouldInterceptRequest`, `AudioPlayer`, and `SearchViewModel`, even when `cachedOfflineMode` already holds the live in-memory snapshot.
  - `CameraPreferences.languages` runs `.onEach { store.edit { ... } }` upstream of `.distinctUntilChanged()`, acquiring DataStore's exclusive write lock on every `store.data` (`highAccuracy`/`autoSave`) and `profiles.state` emission even when `LANGUAGE` is already stored (DataStore skips disk write if unmutated, so the waste is lock/coroutine contention).
- **Fix:**
  - Return `cachedOfflineMode` directly when non-null, falling back to `runBlocking { offlineMode.first() }` only before the first snapshot arrives.
  - Check `preferences[LANGUAGE]` in memory before calling `store.edit` in `CameraPreferences.languages`.

---

## Batch 2: Main-Thread Blocking I/O & Binder IPC Elimination

### P2-1. Remove Main-thread cold-start & startup-adjacent blockers
- **Severity:** High (`BackgroundTip`, `OcrModelStore`, `HoshidictsEngine.HEADWORD_MARKS`, `FieldTemplate.LANGUAGE_MARKERS`), Low (`PopupFonts`, `UpdateViewModel`, `LocalNetworkAskEffect`)
- **Files:**
  - `app/src/main/java/com/vpr/screenlate/background/BackgroundTip.kt:41-52` (`ScreenlateNavHost.kt:234`, `SettingsScreen.kt:74`, `BackgroundWorkScreen.kt:60`)
  - `core/ocr/src/main/java/com/vpr/screenlate/core/ocr/model/OcrModelStore.kt:60-93, 175-184`
  - `dictionary/engine-hoshidicts/src/main/java/com/vpr/screenlate/dictionary/engine/hoshidicts/HoshidictsEngine.kt:275-307`
  - `core/anki/src/main/java/com/vpr/screenlate/core/anki/note/FieldTemplate.kt:69` *(caught by repo-wide grep)*
  - `overlay/src/main/java/com/vpr/screenlate/overlay/fonts/PopupFonts.kt:78, 288-297`
  - `app/src/main/java/com/vpr/screenlate/update/UpdateViewModel.kt:36-43, 51` & `AppUpdates.kt:179`
  - `app/src/main/java/com/vpr/screenlate/audio/LocalNetworkAccess.kt:69-70`
- **Problem:**
  - `rememberBackgroundTipBadge()` runs up to **23** synchronous `PackageManager.getActivityInfo` Binder IPCs (`StartupScreens.known`) + `PowerManager.isIgnoringBatteryOptimizations` IPC on the first cold-start frame even when `seen == true` (and repeats on `SettingsScreen` and `BackgroundWorkScreen`).
  - `OcrModelStore` is injected on Main during Home cold start (`HomeViewModel:211`) and `ScreenlateAccessibilityService` startup (`CompositeOcr` / `LanguageInstallation`). Its `init` runs 4× `listFiles()`, parses `model.properties` twice (`revisions()` + `scan()`), and runs `deleteRecursively()` synchronously on Main. `OcrModelStore.release()` also runs `deleteRecursively()` synchronously inside `synchronized(lock)`.
  - `HoshidictsEngine.HEADWORD_MARKS` is triggered during `Application.onCreate()` on Main (`ScreenlateApplication` → `DictionaryRepository` → `HoshidictsEngine`), eagerly initializing all 65+ `LanguageSupport` objects and serializing JSON in `<clinit>`, even though it is only read during `import()` on `Dispatchers.IO`.
  - `FieldTemplate.LANGUAGE_MARKERS` (`FieldTemplate.kt:69`) eagerly runs `Language.entries.flatMap { it.support.ankiMarkers }.distinct()` on first `FieldTemplate` access, initializing all ~70 `LanguageSupport` objects even though `LANGUAGE_MARKERS` is only used by `isKnown()`.
  - `PopupFonts.<init>` runs `readIndex()` (`File.exists`, `readText`, JSON decode, per-font `exists()`) synchronously on Main when AccessibilityService constructs `PageAppearance` before `cleanupStagedFonts()` wins the race (low: single small file, once per process).
  - `UpdateViewModel.<init>` runs `updates.installedVersionCode` + Markdown parsing on Main only when `installedRelease != null` (after an in-app update; short-circuits when `null`).
  - `LocalNetworkAskEffect` evaluates `hiltViewModel()` default parameter on Android < 17 before the API check returns (low: flow is uncollected and injected singletons are already alive).
- **Fix:**
  - Short-circuit `rememberBackgroundTipBadge()` when `seen != false`, and cache OEM startup screen resolution in memory on `Dispatchers.IO` (computed once per process).
  - Move `OcrModelStore` startup recovery/scan to lazy/IO initialization (`ensureInitialized()` or IO coroutine with `CompletableDeferred`), eliminate the duplicate `revisions()` pass, and perform `deleteRecursively()` in `release()` outside `synchronized(lock)` on `Dispatchers.IO`.
  - Change both `HoshidictsEngine.HEADWORD_MARKS` and `FieldTemplate.LANGUAGE_MARKERS` to `by lazy`.
  - Load `PopupFonts` index on `Dispatchers.IO` (or via lazy IO init).
  - Move `UpdateViewModel` installed-notes Markdown parsing / `installedVersionCode` off Main; split `LocalNetworkAskEffect` so `hiltViewModel()` runs only on `Build.VERSION.SDK_INT >= LOCAL_NETWORK_SDK`.

### P2-2. Eliminate Overlay Main-thread IPC storms, bitmap copies, and `invalidate()` churn
- **Severity:** High (`placeDocked`/`dockScreen`/`usableBounds`), Medium (`FloatingCaptureBar`, `noteSource`/`appLabel`, `ScreenNoteImage.crop`, `AudioPlayer`), Low-Medium (`VideoAutoPauseController`, `LayerView`, `PopupNotes`), Low (`BubbleView.showCenterDot`/`glyph`, `CropView`, `PopupController.dragBy`)
- **Files:**
  - `overlay/src/main/java/com/vpr/screenlate/overlay/OverlayController.kt:1151-1222, 1247-1259, 1714-1718, 2241-2259, 2589-2593, 2784-2787`
  - `overlay/src/main/java/com/vpr/screenlate/overlay/ui/FloatingCaptureBar.kt:150, 350-374`
  - `overlay/src/main/java/com/vpr/screenlate/overlay/anki/NoteImage.kt:39-48` (`ScreenNoteImage.crop`)
  - `overlay/src/main/java/com/vpr/screenlate/overlay/media/VideoAutoPauseController.kt:150, 229, 245-266`
  - `core/anki/src/main/java/com/vpr/screenlate/core/anki/audio/AudioPlayer.kt:45-46, 107-141` & `AndroidFileAudioOutput.kt:8-30`
  - `overlay/src/main/java/com/vpr/screenlate/overlay/ui/BubbleView.kt:133-151` *(note: `loading` at `:163` is already guarded)*
  - `overlay/src/main/java/com/vpr/screenlate/overlay/ui/LayerView.kt:112-120, 169-178`
  - `overlay/src/main/java/com/vpr/screenlate/overlay/ui/CropView.kt:86-93`
  - `overlay/src/main/java/com/vpr/screenlate/overlay/popup/PopupController.kt:436-450`
  - `overlay/src/main/java/com/vpr/screenlate/overlay/anki/PopupNotes.kt:272-277, 609-618`
- **Problem:**
  1. `placeDocked()` ignores cached `screenAtDown`, and `dockScreen()` + `usableBounds()` call `windowManager.maximumWindowMetrics` / `currentWindowMetrics` **3× per move** → 180–360 `WindowManager` IPCs/sec while sliding the docked bubble, and 2× IPCs on every lookup and `onPhotoMoved` pan frame.
  2. `FloatingCaptureBar.moveTo()` calls `usableBox()` (2× `maximumWindowMetrics` IPCs) and `updateViewLayout()` even when clamped at an edge on every `ACTION_MOVE`.
  3. `OverlayController.noteSource()` eagerly calls `appLabel(foregroundPackage)` (`getApplicationInfo` + `getApplicationLabel` IPC + APK string load on Main, uncached). Called 250 ms after every lookup by `PopupNotes.markNotes()` (`PopupNotes.kt:402`) whenever the Anki first field uses a sentence marker, even though `markNotes()` only reads `.sentence` and discards `documentTitle`.
  4. `ScreenNoteImage.crop()` copies full-resolution bitmaps (up to ~14 MB) synchronously on Main when called from `CropEditor.kt:120`.
  5. `VideoAutoPauseController` calls `hasPermission()` (`Settings.Secure` IPC) twice per pull-out and reads `controller.playbackState` (cross-process Binder IPC) twice per matching session in `tryMediaSession` and twice in `onDock` on Main.
  6. `AudioPlayer` runs `MediaPlayer()` construction, `setDataSource(path)`, and blocking `MediaPlayer.release()` (Binder IPC to `mediaserver`) synchronously on `Dispatchers.Main.immediate` (note: `prepareAsync()` is already async).
  7. `BubbleView` (`showCenterDot`, `glyph`, `glyphLanguage`), `LayerView` (`clearAim`, `setAim` + `postDelayed` even when `GONE`), `CropView.onTouchEvent` (`Drag.NONE`), and `PopupController.dragBy` lack equality/no-op guards.
  8. `PopupNotes.refreshActions()` calls `audioSettings.current(language)` twice per lookup; `cleanupPreparedNote()` calls `File.delete()` on Main.
- **Fix:**
  - Pass `screenAtDown` into `placeDocked(position, screen)`, reuse `metrics.bounds` inside `usableBounds(metrics)` (1 IPC instead of 2–3), and cache `usableBounds` during `FloatingCaptureBar` drags and `onPhotoMoved` pans.
  - Make `documentTitle` lazy/cached (bounded map by package name, resolved on `Dispatchers.IO` only when an actual Anki note template uses `{document-title}`).
  - Wrap `ScreenNoteImage.crop()` in `withContext(Dispatchers.Default)`.
  - Snapshot `controller.playbackState` once per controller in `VideoAutoPauseController` and remove duplicate `hasPermission()` check.
  - Offload `MediaPlayer` create/`setDataSource`/`release` in `AndroidFileAudioOutput` / `AudioPlayer` to a dedicated single-thread or `Dispatchers.IO` dispatcher.
  - Add equality/no-op guards in `BubbleView`, `LayerView`, `CropView`, and `PopupController.dragBy`; deduplicate `audioSettings.current` in `PopupNotes.refreshActions()` and move `File.delete()` in `cleanupPreparedNote()` to `Dispatchers.IO`.

### P2-3. Move Dictionary & OCR Main-thread disk I/O, mutex contention, and IPC off Main
- **Severity:** High (`DictionaryRepository.load`/`delete`/`deleteAll`, `DictionaryLookup` from Overlay), Medium (`DictionaryRepository.restore`/`import` mutex hold, `CompositeOcr`), Low (`MlKitOcrEngine`, `LensOcrEngine`, `DictionaryImports.dismiss`)
- **Files:**
  - `dictionary/api/src/main/java/com/vpr/screenlate/dictionary/api/registry/DictionaryRepository.kt:173-222, 349-365, 401-446, 493-496, 591-630`
  - `dictionary/api/src/main/java/com/vpr/screenlate/dictionary/api/DictionaryLookup.kt:67-184, 200-235`
  - `dictionary/api/src/main/java/com/vpr/screenlate/dictionary/api/imports/DictionaryImports.kt:364-370, 421-425`
  - `core/ocr/src/main/java/com/vpr/screenlate/core/ocr/CompositeOcr.kt:99-158, 262, 273-286`
  - `core/ocr/src/main/java/com/vpr/screenlate/core/ocr/mlkit/MlKitOcrEngine.kt:69-75, 91-93`
  - `core/ocr/src/main/java/com/vpr/screenlate/core/ocr/lens/LensOcrEngine.kt:85-98`
- **Problem:**
  - `DictionaryRepository.load()` runs `isIntactQuick()` (JSON parses, `RandomAccessFile` seeks, `canonicalFile` syscalls) on caller's dispatcher (`Main` from `OverlayController`), and `delete()`/`deleteAll()` run `deleteRecursively()` on `Main` while holding `DictionaryRepository.mutex`. `restore()` and `import()` already run off Main (`Dispatchers.IO` / worker), **but** also hold `DictionaryRepository.mutex` across `deleteRecursively()`, blocking concurrent WebView `media()` and overlay lookups.
  - `DictionaryLookup.lookup()` / `lookupQuery()` run `load()`, sorting/merging, and (when user text-replacement rules are configured) blocking `replaceWithTimeout()` (`FutureTask.get(50ms)` per regex rule) on `Main` when called from `OverlayController` or `PopupNotes:1168` (`SearchViewModel.search()` already uses `Dispatchers.Default`).
  - `CompositeOcr.recognize()`, `warmUp()`, and `prepareLens()` execute `NetworkStatus.isOnline()` (`ConnectivityManager` IPC, including on `ACTION_DOWN` in `prepareLens()`), one-time `TextRecognition.getClient()`, `LensProtocol.buildRequest` byte copy, and `OcrPage.inLanguage(language)` on `Main` (ML Kit inference itself is async GMS `Task` with alignment on `Default`; `LensOcrEngine` network/parse already run off Main).
  - `DictionaryImports.dismiss()` unlinks 2 archive/state files on `Main` (Low).
- **Fix:**
  - Wrap `DictionaryRepository.load()`'s `isIntactQuick()` checks in `withContext(Dispatchers.IO)`, and in `delete()`/`deleteAll()`/`restore()`/`import()` collect directories to delete under `mutex` then execute `deleteRecursively()` *outside* `mutex` on `Dispatchers.IO` (matching `cleanUp()`).
  - Wrap `DictionaryLookup.lookup()` / `lookupQuery()` in `withContext(Dispatchers.Default)` (preserving `CancellationException`).
  - Wrap `DictionaryImports.dismiss()` file deletion in `withContext(Dispatchers.IO)`.
  - Move `CompositeOcr` `isOnline()`, `warmUp()`, `prepareLens()`, one-time `MlKitOcrEngine` client creation, `LensProtocol.buildRequest()`, and `OcrPage.inLanguage()` onto `Dispatchers.Default` / `IO`.

---

## Batch 3: Dictionary Hot Lookup Path & C++/JNI Performance

### P3-1. Fix C++ `strip_form_of()` full JSON parse & discarded copy on every structured-content lookup
- **Severity:** High
- **Files:**
  - `dictionary/engine-hoshidicts/src/main/cpp/form_of.cpp:75-98`
  - `dictionary/engine-hoshidicts/src/main/cpp/jni_bridge.cpp:580-585`
  - `dictionary/engine-hoshidicts/src/main/cpp/language/candidate_lookup.cpp:207-212`
- **Problem:** `glossary.find('[', 1)` always matches `'['` inside `{"type":"structured-content","content":[...]}`. Every structured-content glossary is fully parsed via `glz::read_json` into heap-copied `std::vector<glz::raw_json>`, concatenated into a multi-KB `std::string rest`, and then **discarded** when `!removed`. In `candidate_lookup.cpp`, it also re-runs on deep-copied `TermResult`s even for dictionaries already split into `form_of.bin` at import time.
- **Fix:**
  1. Scan top-level JSON array elements (or deserialize into `std::vector<glz::raw_json_view>`) and check whether any top-level element begins with `'['` (the `["lemma", ["inflection", ...]]` form-of tuple) **before** allocating or building `rest`.
  2. Skip `strip_form_of` for dictionaries known to have been split into `form_of.bin` (or cache stripped results per headword in `candidate_lookup.cpp`), and run `follow_form_of` cleanly without redundant copies.

### P3-2. Eliminate C++ `std::istringstream` & uncached comparator work in lookup hot loops
- **Severity:** Medium (`japanese_lookup.cpp`, `candidate_lookup.cpp`), Low (`form_of.cpp:150-156`)
- **Files:**
  - `dictionary/engine-hoshidicts/src/main/cpp/japanese_lookup.cpp:17-25, 86, 173-220`
  - `dictionary/engine-hoshidicts/src/main/cpp/language/candidate_lookup.cpp:69-78, 91-101, 344-378`
  - `dictionary/engine-hoshidicts/src/main/cpp/form_of.cpp:150-156`
- **Problem:** `split_whitespace`, `flags_of`, and `has_tag` allocate `std::istringstream` (touching global `std::locale` locks) inside innermost per-candidate × per-term loops. `std::stable_sort` comparators recompute `utf8::distance`, shortest chain lengths, and frequency lookups on both operands per comparison. `form_of.cpp` recomputes `normalize_kana` per target term instead of per source (Low: only when inline form-of hits).
- **Fix:** Replace `std::istringstream` helpers with zero-allocation `std::string_view` whitespace scanners; precompute sort keys in an indexed vector before `std::stable_sort`; hoist `normalize_kana(sources[i].reading)` outside the inner loop.

### P3-3. Optimize Kotlin `YomitanSorter`, `ShownResults`, `DictionaryLookup` caching & `DictionaryIntegrityFiles`
- **Severity:** High (`YomitanSorter.sort`, `missingFiles()`), Medium (`ShownResults.inScript`/`joined`, `DictionaryLookup` generation split), Low-Medium (`readingWords`), Low (`shownBy`, `checkQuick` `canonicalFile`)
- **Files:**
  - `dictionary/api/src/main/java/com/vpr/screenlate/dictionary/api/YomitanSorter.kt:34-72, 88-98`
  - `dictionary/api/src/main/java/com/vpr/screenlate/dictionary/api/ShownResults.kt:62-68, 158-174, 216-243`
  - `dictionary/api/src/main/java/com/vpr/screenlate/dictionary/api/DictionaryLookup.kt:41-48, 97, 118, 123, 209, 238-241, 265, 288-346`
  - `dictionary/api/src/main/java/com/vpr/screenlate/dictionary/api/registry/DictionaryRepository.kt:537-541, 630`
  - `dictionary/api/src/main/java/com/vpr/screenlate/dictionary/api/registry/DictionaryIntegrity.kt:120-131, 200-206`
- **Problem:**
  1. `YomitanSorter.sort()` recomputes frequency ranks (`LEADING_DIGITS.find` + intermediate lists), `isReadingless()` (Java `IntStream` allocation), `codePointCount`, and `dictionaryIndex` inside the $O(N \log N)$ comparator.
  2. `ShownResults.inScript()` is $O(N^2)$ with repeated `normalizeReading()`; `joined()` rebuilds `dictionaryOrder` rank maps on every merge call and uses linear `List.contains` on multi-KB glossary strings.
  3. `DictionaryRepository.load(language)` increments the same global `changes` generation as registry edits, invalidating cross-language caches (`cachedTagNotes`, `cachedTranscriptionTags`, `cachedFrequencyModes`) on every language switch.
  4. `DictionaryRepository.missingFiles()` has no cache and re-scans all dictionaries on disk on every language tab switch; `DictionaryIntegrityFiles.checkQuick()` calls `root.canonicalFile` (`realpath`) per manifest file instead of once per dictionary.
  5. `DictionaryLookup.readingWords()` runs `inScript()` on all matched words before `.take(80)`, and `shownBy()` runs twice in `shown()`.
- **Fix:**
  - Precompute a lightweight `SortKey` array in $O(N)$ before sorting in `YomitanSorter.sort()`, and replace `expression.codePoints().anyMatch(...)` in `isReadingless()` with a direct codepoint `while` loop.
  - Index `inScript()` by `(expression, normalizedReading)` in $O(N)$, pass prebuilt rank map into `joined()`, and use a `HashSet` for glossary dedup.
  - Split `DictionaryRepository` into `registryGeneration` (mutations) vs `loadedGeneration` (engine language load), and cache `readingIndexes` per `Language` keyed by `registryGeneration`. **Safety invariant:** `cachedStyles` **must stay keyed on `loadedGeneration`** because `engine.styles()` reflects only the loaded language.
  - Hoist `root.canonicalFile` outside the loop in `checkQuick()` and cache `missingFiles()` per `(registryGeneration, integrityGeneration)`.
  - Cap `readingWords()` before script conversion and remove the redundant `shownBy()` pass.

---

## Batch 4: WebView JS (`audio-editor.js` & `popup.js`) Frame Smoothness

### P4-1. Eliminate 20 Hz full SVG rebuilds & triple forced layouts in `audio-editor.js`
- **Severity:** High
- **Files:**
  - `overlay/src/main/assets/popup/audio-editor.js:541-620, 1063-1173, 1175-1315, 1433-1474, 2178-2197`
  - `overlay/src/main/java/com/vpr/screenlate/overlay/anki/AudioEditorController.kt:97-121, 239-286, 825`
- **Problem:**
  - During playback, `AudioPreviewPlayer` emits progress every 50 ms (**20 Hz**). In `audio-editor.js:611-620`, `receive()` does **not** return early after `updateCursor(data.cursor)`: every 20 Hz tick runs `drawWave(waveSvg, false)` (full `waveSvg.innerHTML` rebuild of ~100 `<rect>`s), `updateScrollbar()` synchronously + in rAF, `updateBusy()` (sweeping 17 buttons), and `requestWaveform()` (`buildTimelineMap()` + segment loop + `JSON.stringify` when cuts exist).
  - During handle drag / pan / zoom, every `pointermove` runs `syncStatusLineWrap()` **twice** (`:1296` and `:1309` = 2 forced synchronous layouts) + `updateScrollbar()` / `reportPreferredSize()` (3rd+ forced layout) + rebuilds `cutsContainer.innerHTML` and both `overviewSvg.innerHTML` and `waveSvg.innerHTML`.
  - `AudioEditorController` runs on `Dispatchers.Main` (`edit` wraps in `withContext(Dispatchers.Main)`), unconditionally re-fetching `waveformSummary(..., 200, ...)` and re-encoding 200 overview floats on Main on every pan/zoom request even when `sourceRevision` is unchanged.
- **Fix:**
  - In `updateCursor(frame)`: move only the dedicated cursor `<line id="sl-wave-cursor">` (`x1`/`x2`/`visibility`) and `#sl-playhead`; return early in `receive()` on pure cursor-only messages so `drawWave`, `updateScrollbar`, `updateBusy`, and `requestWaveform` do not run.
  - In `render()`: merge status updates so `syncStatusLineWrap()` runs at most once (only when status text or container width actually changed), memoize `cutsContainer` HTML, and skip rebuilding `overviewSvg` when only the pan/zoom viewport changes (update only the viewport highlight rect).
  - In `AudioEditorController`: send `overviewSummary` only when `sourceRevision` changes, and encode waveform JSON off Main.

### P4-2. Fix `popup.js` `MutationObserver` scope and redundant stylesheet replacement
- **Severity:** Medium
- **Files:**
  - `overlay/src/main/assets/popup/popup.js:2890-2972, 3020-3064`
  - `overlay/src/main/assets/popup/popup.html:72`
- **Problem:**
  - `scriptObserver` observes all of `document.body`; `<section id="audio-editor">` is a direct child of `document.body`, and `unmarked()` skips SVG but does not exclude `#audio-editor`. When heavier text/stroke with `script` scope is active, every Audio Editor HTML mutation triggers `MutationObserver` + `TreeWalker`, and for Latin/Cyrillic learning languages runs `getComputedStyle` and wraps Audio Editor UI labels in `.script-run` spans.
  - `Popup.setAppearance()` unconditionally overwrites `#font-faces` and `#custom-css` `<style>` nodes and calls `document.fonts.load(...)` on every dictionary collapse/expand tap (which updates `collapsedDictionaries` in `PageAppearance`).
- **Fix:**
  - Scope `scriptObserver` to the dictionary content container (or skip mutations inside `#audio-editor`).
  - Cache previous `fontFaces` and `customCss` strings in `setAppearance()` and update `<style>` / call `document.fonts.load()` only when the value actually changed.

---

## Batch 5: Compose Screens, ViewModels & Storage/Import I/O Churn

### P5-1. Compose recomposition & sorting fixes
- **Severity:** Medium-High (`LanguagesState.rest`), Medium (`LanguageSetupViewModel`, `PopupAppearanceViewModel`, `AnkiSettingsViewModel`, `AiSettingsViewModel`, `DictionariesViewModel`, `TipAnimations`), Low-Medium (`SearchScreen`, `HomeViewModel.refresh`), Low (`FirstRunScreen`, `AboutScreen`)
- **Files:**
  - `app/src/main/java/com/vpr/screenlate/languages/LanguagesViewModel.kt:51-57` & `LanguagesScreen.kt:148-153`
  - `app/src/main/java/com/vpr/screenlate/languages/LanguageSetupViewModel.kt:103-110, 146, 153`
  - `app/src/main/java/com/vpr/screenlate/settings/PopupAppearanceViewModel.kt:91-92, 104, 205-209, 237-242, 255-284`
  - `app/src/main/java/com/vpr/screenlate/anki/AnkiSettingsViewModel.kt:161-168, 189-215` & `AnkiSettingsScreen.kt:101-104`
  - `app/src/main/java/com/vpr/screenlate/ai/AiSettingsViewModel.kt:71-86`
  - `app/src/main/java/com/vpr/screenlate/dictionaries/DictionariesViewModel.kt:283-304`
  - `app/src/main/java/com/vpr/screenlate/settings/TipAnimations.kt:94-118, 521-562` (`WelcomeIllustrationBox`) & `TipsScreen.kt:290-303`
  - `app/src/main/java/com/vpr/screenlate/search/SearchScreen.kt:244-250`
  - `app/src/main/java/com/vpr/screenlate/home/HomeViewModel.kt:320, 356, 472-480`
  - `app/src/main/java/com/vpr/screenlate/languages/FirstRunScreen.kt:58, 97-99, 128-167` (Low: fresh install only)
  - `app/src/main/java/com/vpr/screenlate/settings/AboutScreen.kt:75-80, 110, 117, 123, 229-230` (Low)
- **Fix:**
  - Store `rest: List<Language>` as a precomputed field on `LanguagesState` (not a computed getter running a 70-language `Collator` sort on every recomposition), and remove the duplicate `Collator` sort + migrate `FirstRunScreen` to `LazyColumn`.
  - Run `LanguageSetupViewModel` `build()` / `freeBytes()` on `Dispatchers.IO` (`.flowOn(Dispatchers.IO)`) and remove synchronous `File.lastModified()` from `PopupAppearanceViewModel` `stateIn` `initialValue` (plus add exception handling in `onCleared` and single-snapshot read in `delete(font)`).
  - Deduplicate initial `AnkiSettingsScreen` refresh so `init` and initial `ON_RESUME` don't fire two full AnkiDroid ContentProvider refreshes back-to-back.
  - Project `AiSettingsViewModel`'s Keystore refresh collector to `profiles.map { it.id }.distinctUntilChanged()`.
  - Switch `DictionariesViewModel.state` `FileChecks` from `.map` to `.mapLatest` and separate `remoteCss(shown)` from language-independent `withoutFilesList()` / `sizes()` / `catalog.local()`.
  - Defer `TipAnimations` `animateFloat` reads (`:94-118` and `WelcomeIllustrationBox` at `:521-562`) into `Canvas` draw lambdas (and use `LazyColumn` on `TipsScreen` so off-screen animations pause).
  - Move `SearchScreen`'s `styles` and `tagNotes` JSON encoding to `Dispatchers.Default`, move `HomeViewModel.refresh()` `WebViewCompat.getCurrentWebViewPackage` off Main, and `remember` `versionName` + load `appIcon` via `produceState` on `Dispatchers.IO` in `AboutScreen`.

### P5-2. Storage, SQLite, Recording, Catalog & Import I/O optimization
- **Severity:** High (`OfflineAudioCollections`/`AudioFinder`, `PhotoStore`/`PhotoRecognitionJobs`, `DictionaryCatalog`), Medium (`PcmHistory`, double SHA-256, `form_of_table.cpp`), Low-Medium (`PaddleOcrEngine`, `YomitanBackup`, `archive_split.cpp`), Low (`WordfreqDictionary`/`CorpusCountsDictionary`)
- **Files:**
  - `core/anki/src/main/java/com/vpr/screenlate/core/anki/audio/OfflineAudioCollections.kt:94-100, 214-243, 308-387, 403-420` & `AudioFinder.kt:175, 297, 303, 336`
  - `core/photos/src/main/java/com/vpr/screenlate/core/photos/store/PhotoStore.kt:122-126, 177-198, 252-256, 313-321, 397-411`, `PhotoRecognitionJobs.kt:64-78, 133-147`, `PhotoDatabase.kt:50, 132`
  - `dictionary/api/src/main/java/com/vpr/screenlate/dictionary/api/catalog/DictionaryCatalog.kt:412-463`
  - `core/media/src/main/java/com/vpr/screenlate/core/media/PcmHistory.kt:16-23, 70-96, 150-164` & `PcmStorageCoordinator.kt:252-270`
  - `dictionary/api/src/main/java/com/vpr/screenlate/dictionary/api/imports/ResumableDownload.kt:101, 116` & `DictionaryImportWorker.kt:693, 710, 1022`
  - `dictionary/engine-hoshidicts/src/main/cpp/form_of_table.cpp:102-116, 187-205`
  - `core/ocr/src/main/java/com/vpr/screenlate/core/ocr/paddle/PaddleOcrEngine.kt:71-89, 107-110`
  - `dictionary/api/src/main/java/com/vpr/screenlate/dictionary/api/imports/YomitanBackup.kt:120-131, 384-411` & `dictionary/engine-hoshidicts/src/main/cpp/archive_split.cpp:626-637`
  - `dictionary/api/src/main/java/com/vpr/screenlate/dictionary/api/imports/WordfreqDictionary.kt:48` & `CorpusCountsDictionary.kt:126`
- **Fix:**
  - **`OfflineAudioCollections`:** Reuse cached read-only `SQLiteDatabase` handles (closed on remove/replace/uninstall) instead of opening/closing per query; remove per-lookup `refresh()` stat storm in `AudioFinder`; release `synchronized(lock)` during `fsync`, file deletion, and `MediaExtractor` materialization (use per-pack read/write locking or lock-free snapshot + temp file).
  - **`PhotoStore` + `PhotoRecognitionJobs`:** In `PhotoRecognitionJobs.init`, observe only `currentId` (not full `PhotoStore.current` deserialization); throttle/skip `fsync` on intermediate tile checkpoints (keep atomic rename; `fsync` only on final recognition save); exclude `attemptFile` changes from triggering full history directory rescans; add SQLite index on `(saved, savedAt, id)` in the next Room schema migration.
  - **`DictionaryCatalog`:** Add in-flight request sharing, `ETag`/`If-None-Match` conditional GET, and a short freshness TTL (e.g., 15–30 min, bypassed on explicit manual refresh/update check) for the ~1.02 MB `dictionaries-v2.json`.
  - **`PcmHistory`:** Keep the current chunk's `RandomAccessFile` open until chunk rotation (close on rotate/stop) and run `usableSpace` / `prune()` on chunk boundaries (~1 Hz) instead of every 100 ms block (10 Hz).
  - **`PaddleOcrEngine`:** Clear `DeferredRelease.pending` when a new `recognize()` acquires `mutex` (matching `DeviceOcr.kt:91`) so a queued scan doesn't immediately unload its own models.
  - **Import & archive efficiency:** Avoid hashing the same verified download twice between `ResumableDownload` and `DictionaryImportWorker`; flush `YomitanBackup` pending bank buffers when each Dexie table ends; write `FormOfTableBuilder` sections sequentially via `fwrite` instead of duplicating into a second full `std::vector<uint8_t>`; reuse row vectors in `archive_split.cpp:626-637`; wrap `GZIPInputStream` in `.use { ... }` in `WordfreqDictionary` and `CorpusCountsDictionary`.

### P5-3. Low-priority hygiene & micro-optimizations (bundle into touching PRs)
- Precompile module-level `Regex` constants in `AiPromptRenderer.kt`, `FieldTemplate.kt`, `DictionaryTitles.kt`, `DownloadRouting.kt`, `SettingsIndex.kt`; in `AudioPages.kt:205, 272`, hoist the dynamic per-term regexes out of the $O(N \log N)$ `linguaLibre`/`byRegion` comparators (static regexes at `:19-22, 43` are already precompiled).
- Fix `PhotoViewer.kt:129` (`patch.bitmap.asImageBitmap()` inside `Canvas` draw lambda → remember per patch).
- Fix `OfflineAudioWork.kt:77-84`: replace blocking `getWorkInfosByTag(...).get()` inside `lock.withLock` with suspending `.await()` (keep the re-read inside the lock to preserve race safety against `enqueue`/`cancel`).
- Add disk cache TTL/pruning for `AudioFinder`'s `cacheDir/audio`, eliminate `BingTranslator.kt:166-175` double JSON parse, mark `AppLanguageResources.kt:23` `cached` `@Volatile`, move `LogFile.kt:53-58` formatting onto its background executor, replace `DictionaryRepository.deleteAll()` per-row deletes with a bulk SQL `@Query`, pause debug-only `DiagnosticsHud` on screen-off, and `remember` `Formatter.formatShortFileSize` / `DateUtils.formatSameDayTime` in Compose rows.

---

## Remaining Blind Spots & Follow-Up Scanning Checklist

The static per-module audit above covers the vast majority of architectural hotspots, **but four classes of performance/concurrency bugs cannot be fully ruled out by horizontal module reading alone**. Run this checklist in a dedicated follow-up scanning / profiling session if you want near-complete coverage:

### 1. End-to-End Cross-Module User-Journey Traces (Vertical Slices)
Trace these 6 flows end-to-end across module boundaries, recording every thread hop, Binder IPC, lock acquisition, DataStore write, Flow emission, and JS bridge message to catch multi-module feedback loops:
1. **Overlay scan & lookup:** bubble pull-out → drag → hover → OCR (`CompositeOcr`) → `DictionaryLookup` → `PopupNotes.markNotes` → `PageState` → `PopupController.show` → WebView render → audio check.
2. **Anki export ripple:** tap `+` → `NoteImage.crop` + sentence audio encode → AnkiDroid `ContentProvider` insert → `lastSavedNoteId` DataStore write → verify zero unintended downstream re-runs across `OverlayController`, `HomeViewModel`, `SearchViewModel`, `CameraRecognitionController`.
3. **Camera tiled recognition:** capture/pick photo → `PhotoStore` + `PhotoRecognitionJobs` tile loop → `PhotoViewer` pan/zoom → tap lookup.
4. **Background download/import storm:** download 2–3 dictionaries + an offline audio pack while browsing `Home`, `Search`, `Dictionaries`, and using the overlay.
5. **Sentence audio lifecycle:** start recording (`PcmHistory`) → open Audio Editor → play/pause/scrub/cut/zoom → add to Anki → stop recording.
6. **Cold start (both processes / entry points):** cold launch `MainActivity` AND cold restart of `ScreenlateAccessibilityService` (verify every `@Singleton` init chain created on Main).

### 2. Compose Compiler Stability & Skippability Reports
Static code review cannot reliably identify `@Composable` functions that Compose marks **unskippable** due to unstable parameters (`List<T>`, `Map<K, V>`, domain models from `core:*` / `dictionary:api` modules that don't depend on Compose runtime, or capturing lambdas).
- Temporarily enable `composeCompiler { reportsDestination = ...; metricsDestination = ... }` in `build-logic` and run `:app:compileReleaseKotlin`.
- Inspect `*-composables.txt` and `*-classes.txt` for all high-frequency or `v1.3.0` screens: `HomeScreen`, `SearchScreen`, `DictionariesScreen`, `LanguagesScreen`, `CameraScreen`, `AiSettingsScreen`, `AudioSettingsSection`, `OfflineAudioCard`, `UpdateCards`, `SentenceAudioGuide`, `AnkiSettingsScreen`.
- Fix any hot unskippable composables via `@Immutable`/`@Stable` (or Compose stability configuration file for pure `core:*` / `dictionary:api` data classes).

### 3. Additional Static Pattern Sweeps (Not Yet Exhaustively Grepped)
Our first sweep exhaustively grepped `SharingStarted.Eagerly`, `runBlocking`, `CoroutineScope(`, `Language.entries`, `dataStore.data`, `deleteRecursively`, `packageManager.`, and `Settings.Secure.`/`System.`. A follow-up scan can systematically sweep:
- **`View.onDraw` / `Canvas` allocations:** `Paint(`, `Rect(`, `RectF(`, `Path(`, `Shader`, `Typeface` allocated per draw frame in `overlay/ui/*`.
- **Bitmap & native resource lifecycle:** every `Bitmap.createBitmap`, `BitmapFactory.decode*`, `Bitmap.compress`, `Cursor`, `ParcelFileDescriptor`, `MediaExtractor`, `MediaMetadataRetriever`, `SQLiteDatabase`, `ResponseBody` — check off-Main execution, `.use` closing, and peak memory.
- **Lock hold scopes:** every `synchronized(`, `ReentrantLock`, and `Mutex.withLock` — verify no disk I/O, network I/O, or Binder IPC happens inside a lock, and no blocking I/O sits on `Dispatchers.Default`.
- **Room `@Dao` queries vs `@Entity` indices:** check every `@Query` `WHERE`/`ORDER BY`/`GROUP BY` clause in `PhotoDatabase`, `DictionaryDatabase`, and any other Room DB for missing composite indices or N+1 query loops.
- **WebView JS beyond `audio-editor.js`:** audit `popup.js`, `anki.js`, `note.js`, and `dictionary/render-yomitan` JS/HTML output for forced synchronous layouts (`offsetHeight`, `getBoundingClientRect`, `getComputedStyle` interleaved with DOM writes), unthrottled `scroll`/`resize`/`pointermove` handlers, and large `evaluateJavascript` string allocations.
- **Long-lived AccessibilityService memory hygiene:** check all `@Singleton` maps/caches in `overlay`, `core/*`, and `dictionary/*` for unbounded growth over days of uptime without process restart.

### 4. Runtime `StrictMode` + Perfetto Verification (Catches Framework & OEM Hidden Work)
Static code analysis cannot observe hidden disk reads, `SharedPreferences` loads, Binder IPCs, or locks inside Android Framework, AndroidX (`WebView`, `EmojiCompat`, `WorkManager`, `Room`, `DataStore`), GMS/ML Kit, or OEM ROMs.
- Run a temporary debug build with `StrictMode.ThreadPolicy` (`detectDiskReads`, `detectDiskWrites`, `detectNetwork`, `detectCustomSlowCalls`, `penaltyLog`) and `VmPolicy` (`detectLeakedClosableObjects`, `detectLeakedSqlLiteObjects`, `detectActivityLeaks`) across the 6 user journeys above.
- Capture a Perfetto trace on a physical device during: (a) cold start, (b) docked bubble drag + pull-out + lookup, and (c) Audio Editor playback + handle scrub — this exposes actual frame drops (`Choreographer` / `RenderThread` / `Binder` stalls) that code review can mis-rank.

---

## Execution & Verification Guidelines

1. **Execute one batch per PR / milestone** (Batch 1 → Batch 2 → Batch 3 → Batch 4 → Batch 5), keeping each diff reviewable and running an adversarial code review round after each batch.
2. **Required gates per batch:**
   - JVM unit tests: `./gradlew testDebugUnitTest :build-logic:convention:test` (add regression tests for DataStore `distinctUntilChanged`, `SearchViewModel` download-tick stability, `LanguageInstallation` fan-out, C++ `strip_form_of` / lookup parity, `YomitanSorter`, `OfflineAudioCollections` concurrent reads).
   - WebView page tests (for Batch 4): `npm --prefix scripts/page-tests test` (add tests for `audio-editor.js` cursor-only updates without SVG rebuild and `popup.js` `scriptObserver` ignoring `#audio-editor`).
   - Lint & release checks: `./gradlew lintDebug :app:lintVitalRelease` and `scripts/check-dex-method-sizes.py` on any built APK.
   - Device / emulator spot checks on API 30 / 34 for Batch 1, 2, 4, and 5 (bubble drag smoothness, Audio Editor playback/scrubbing, Search during dictionary download, cold-start responsiveness).
