# Status

## v1.3.3 release preparation (2027-01-01)

- Prepared the release notes in `.github/release-notes/v1.3.3.md` for the changes from `v1.3.2` through `338d8ccc8`.
- Built `screenlate-dev-338d8ccc8-pre-v1.3.3-min.apk` (28,281,129 bytes) from the clean `main` snapshot. Verified the package, ARM64 ABI, signing certificate, version code and packaged scripts. Preserved the R8 mapping.
- Passed the full local Gradle verification and all 357 page tests on `338d8ccc8`. The owner approved release after checking the Dev build on the phone.
- Updated the flashcard profile CRUD test to await Naminori token-store changes across the IO dispatcher. The app JVM suite passed with the updated test.

## Anki screenshot default (2027-01-01)

- New Anki profiles enable Screenshot by default, including new profiles created by Yomitan settings import. Existing profiles keep their saved value, with missing flags still read as off. Explicitly prefilling from an existing profile copies its saved value.
- Passed the app and core Anki JVM suites, debug and test APK builds, and all three profile editor tests on API 30 (ANK69).
- The standalone change passed the standards and spec review and the same JVM and API 30 checks. The usage guide specifies the scan popup as the source of the screenshot.

## AnkiDroid glossary preview compatibility (2026-12-31)

- Export dictionary CSS in glossary fields without physical line breaks so AnkiDroid's **Replace newlines with HTML** preview setting preserves dictionary styling. Definition text keeps its HTML line breaks.
- Three review rounds found and resolved CSS tokenization and export-scoping edge cases. All 357 page tests passed. Chromium retained tag styling, note borders and tables for both Jitendex and Kolobok across the three formatted glossary markers under simulated AnkiDroid newline replacement.
- Built `screenlate-dev-2e31084a-anki-css-preview-min.apk` (37,094,238 bytes) from the current working tree and preserved the R8 mapping. Verified the Dev package, ARM64 ABI, matching debug signing key, packaged export scripts and DEX limits.
- The owner confirmed that badges and notes in newly exported Kolobok and Jitendex cards render in the AnkiDroid editor preview on the phone with **Replace newlines with HTML** enabled (ANK68).

## Review since v1.3.1 (2026-12-31)

- Reviewed the four release commits through `v1.3.2` and their affected callers. Rounds 1 and 2 covered the full scope. Rounds 3 and 4 covered the fixes and adjoining contracts. Round 5 covered the final dictionary integrity changes and glossary export commit `607168192`. Rounds 4 and 5 found no blocking issues.
- Fixed settings snapshot resynchronization after a cancelled DataStore write and kept URI grants until WorkManager acknowledges offline-audio imports. Search now receives frequency display settings from the registry projection and retries transient registry reads. Integrity checks refresh the currently loaded dictionary set after a language switch and retire it after cancellation.
- Bound lookup-page note preparation and attachment defaults to the rendered profile. Naminori writes use one credential for media, mining and tags. Outdated account or deck responses cannot update the main status cache. Removing a Naminori profile clears its saved reference within the settings write. Updated the credential Done behavior and shortcut documentation.
- Restored the registry generation change with no engine session loaded and used in-memory settings for the frequency test to avoid the Windows DataStore rename failure. The final Gradle run passed `assembleDebug`, `testDebugUnitTest`, `lintDebug`, `assembleDebugAndroidTest`, `:build-logic:convention:test` and `:app:lintVitalRelease`, including all 20 dictionary integrity tests.
- All 357 page tests passed. A Chromium fixture submitted a popup note with the configured source and profile revision, then verified the three formatted glossary markers with Kolobok CSS under simulated AnkiDroid newline replacement. Badge color, note border and the explicit definition break survived. A separate Chromium fixture covered popup text selection and copying. The final debug APK contained the expected popup and glossary scripts.
- Passed 10 API 30 instrumented tests: profile editing and credential entry, the Search input row, the bubble profile switcher and WebView smoke tests.
- Dismissed the minimum-Android discrepancy because the build sets `minSdk` to 24. Exporting a pinned photo only reads its image and geometry. Catalog task progress joins by work ID. The interruption window between the final camera checkpoint and the OCR commit predates v1.3.1.
- Follow-up P2 items: partition the popup's per-scan Naminori marks by account and deck, guard saved-card metadata against a late success from the previous deck, and prevent an older concurrent success from clearing a newer 401 or 404 status.
- Other nonblocking follow-ups: write bundled tag-note backfills atomically so a concurrent Search refresh cannot cache partial content. Encode physical line breaks in dictionary names when writing glossary HTML attributes so AnkiDroid preview preserves their scoped CSS selectors.

## v1.3.2 release preparation (2026-12-30)

- An open flashcard profile editor follows the screenshot default saved from the Add menu. Explicit draft edits are preserved until the editor saves or discards them.
- Passed the app JVM tests and both profile editor regression tests on API 30. Built the minified ARM64 Dev APK for the owner's device check.
- Prepared the v1.3.2 release notes and local tag. Pushing main and the tag triggers the existing release workflow.

## Recent UI review loop and popup selection (2026-12-30)

- Fixed the Camera test fixture compile failures, refresh of a reopened bubble menu after a pending profile switch, and stale screenshot defaults on saving an unrelated profile draft edit.
- Keep Copy inside the visible definition or AI pane, leave space for the selection handle, hide it when the selection scrolls offscreen, and update it after pane resize. Adapt WTY sense label and selection colors for the dark theme.
- Four review passes closed with no confirmed blocking findings. The API 30 credential test now waits for Compose to apply focus release after platform IME insets report dismissal.
- Passed normal debug APK and Android test builds without exclusions, 398 app and 515 overlay JVM tests, release vital lint, 352 page tests, and seven targeted API 30 instrumented tests. A real Chromium fixture verified pane resize and scrolling, copy delivery, and both palettes. Phone WebView selection handles remain to be checked. Full Debug lint was stopped after prolonged execution in BidirectionalTextDetector.

- Built the minified ARM64 Dev APK for the phone check: screenlate-dev-c0a91ffe-popup-copy-min.apk (37,079,294 bytes). Verified both packaged popup assets, the unchanged Dev package and signing certificate, and the DEX method size limit.

## Attachment default hints and recent UI review (2026-12-30)

- Updated both settings hints in all 27 locales to describe the Add hold menu, a one-card change, and Save as default. The audio hint retains the sentence-recording prerequisite.
- The initial review found an instrumented APK compilation blocker and two profile-setting races. The review loop above fixed all three.
- App and overlay JVM tests, Android resource compilation, and 351 page tests passed.

## Search field width with flashcard profiles (2026-12-30)

- Size the Search profile button from the available row width, reserving 144 dp for the query field when possible. The button keeps its 128 dp cap where there is room.
- An API 30 layout test with a long profile name verified the query field and profile button at 320 dp and 384 dp, including the 320 dp layout without a language button. The app JVM suite passed. The isolated test APK used the existing verification exclusions for two incompatible PhotoViewer tests.

## Release focus when hiding API credentials (2026-12-30)

- The owner confirmed system screenshots work on MagicOS when the keyboard is dismissed, even with text left in the credential field. Android 11 also captured the editor with a nonempty test token. This matches the scope of MagicOS Secure Input while editing.
- Hiding a revealed AI key or Naminori token keeps the field focused while the keyboard is visible. Dismissing the keyboard releases focus if the credential is masked. Hiding a credential after keyboard dismissal also releases focus. The draft stays intact. The capture and Google gesture on MagicOS still need a device check.
- Passed 397 app JVM tests and both targeted credential UI cases using the software keyboard on API 30. The targeted test APK excluded the existing PhotoViewer tests that still pass PhotoDocument to the PhotoFrame-based viewer. Those sources were left untouched.

## Bubble profile switching and masked credential capture (2026-12-30)

- Keep the bubble menu open after a flashcard profile switch. Refresh the selection and flashcard shortcut after the settings write. Back and outside taps still dismiss the menu, and a late write does not reopen it.
- Verified 515 overlay JVM tests, overlay debug lint, app debug Kotlin compilation, and ANK62's instrumented menu test on API 30. The device test covers repeated taps during a write, refreshed options and shortcuts, late completion after Back, and outside dismissal.
- System screenshots on API 30 included the AI and Naminori settings with their credential fields masked and focused. No app-window screenshot restriction was found on either screen. The reported device behavior and a scan through the bubble on those screens remain unverified.

## Performance audit follow-up implementation (2026-12-30)

- Implemented all three Medium items from the [follow-up audit](plans/2026-12-29-performance-and-concurrency-follow-up-audit.md) on `adad324e7`. Camera writes incremental tile files and retains legacy checkpoint reads. Search uses language-scoped dictionary inputs and preserves offline-mode handling. Offline audio reconciles grants on job identity, lifecycle and tag changes.
- Implemented the three selected Low items. The popup coalesces selection positioning per frame, accessibility diagnostics classifies packages on IO with bounded caches, and Dictionaries reuses catalog sections while applying live task progress.
- Two full Medium review rounds, one full Low review, and targeted review of final cleanup left zero blocking findings. The Medium review found and fixed photo cache retention on photo transitions.
- Verified 1,482 JVM tests across app, overlay, photos and dictionary API, 350 page tests, and all 10 `PhotoDatabaseTest` cases on API 30. Debug lint, release vital lint and convention tests passed. A standalone Chromium smoke test with the popup's CSP verified real selection geometry, bridge copying and suppression of stale placement. The API 37 AVD did not appear in ADB, so the Android WebView confirmation remains pending.
- Verified the handoff fixes for package classification expiry, selection copy lifecycle, Search batching, grant reconciliation, and Home and Dictionaries progress projections. A fresh full Gradle gate (`assembleDebug testDebugUnitTest lintDebug :build-logic:convention:test :app:lintVitalRelease`), 351 page tests, and the Chromium smoke test passed on the reviewed working tree.
- The other three Low items remain deferred per owner scope.

## Language-switch regression, BubbleMenu shortcut & systemic sync/cache fixes (2026-12-30)

- Fixed the `v1.3.1` overlay language-switch regression and seven confirmed systemic sync, cache, and main-thread I/O bugs (`C1`–`C7`), plus updated the `BubbleMenu` flashcard shortcut behavior (`D14`):
  - **Snapshot coherence (`SettingsSnapshot.kt`, `OverlayController.kt`):** Backed `SnapshotDataStore.data` with an internal `SnapshotState` (`Loading | Loaded | Failed`) that updates `mutableSnapshot` under `writeMutex` strictly before emitting to collectors (with `NonCancellable` resync on write failure), and made `OverlayController`'s active-language collector pass the emitted `saved` language directly to `onActiveLanguage(saved)` instead of reading `cachedState`. Added regression tests in `SettingsDataStoreTest`.
  - **BubbleMenu flashcard shortcut (`AnkiSettings.kt`, `AnkiNotes.kt`, `OverlayController.kt`, `AnkiSettingsViewModel.kt`, `BubbleFlashcardShortcutTest.kt`):** Scoped the bubble menu shortcut to the active profile of the current language, decoupled `LAST_SAVED_NOTE` (Anki note ID) from Naminori saves, cleared `LastSavedNote.Naminori` on Naminori profile deletion (guarded against `IOException`), and always showed "Open in/on Naminori" when an active configured Naminori profile has a usable token (observed off Main via `naminoriTokenVersion`). Fixed docked-bubble menu over Camera Photo Lookup to resolve `activeSource = scanSource ?: lookupSources.source.value`, guarded `lastObservedFlashcardProfile` with `flashcardLanguage == scanLanguage.value`, and used non-blocking fail-closed `cachedOfflineMode ?: true`.
  - **Popup/Search Anki & offline-mode reactivity (`PopupNotes.kt`, `AnkiStatusCache.kt`, `OverlayController.kt`, `SearchViewModel.kt`, `SearchScreen.kt`):** Keyed `AnkiStatusCache` by `(language, activeProfile, tokenVersion, tokenInvalid, deckMissing, offline)` across both `refreshActions()` and `markNotes()`, wired external active-profile and `offlineMode` observers in Overlay and Search, added `actionsJob`/`actionsRevision`/`configRevision` retry serialization and `viewRevision` post-`currentTerms()` re-checks in `PopupNotes`, moved Keystore/`isOffline()` checks off Main, and removed dead `naminoriOpenMode()` IPC.
  - **Inline Anki deck refresh & non-blocking `isOffline` (`AnkiSettingsViewModel.kt`, `NetworkStatus.kt`, `DictionaryCatalog.kt`, `DictionaryImports.kt`, `PopupFonts.kt`, `AudioFinder.kt`):** Fixed `selectInlineDeck`/`clearInlineDeck` race in `updateInlineAnkiProfile()` with post-write `refresh(language)` (guarded by `language == shown.language.value`) and switched remaining `isOffline` gates to `appSettings::blocksRemoteAccess` (off Main where needed).
- Completed 4 rounds of fresh-context `/review-loop` (`0 Blocking` remaining) plus a targeted post-fix review of `AnkiStatusCache` (`0 Blocking`).
- Verification: `assembleDebug testDebugUnitTest lintDebug :build-logic:convention:test :app:lintVitalRelease` (`BUILD SUCCESSFUL`, 1,099 tasks) and `npm --prefix scripts/page-tests test` (`350/350` passed).

## Physical phone acceptance & backlog update (2026-12-29)

- Owner confirmed physical-device verification of:
  - Android 17 `ACCESS_LOCAL_NETWORK` system prompt flow and UI adjustment (`1.1.1`).
  - Naminori card creation from the phone with image and audio (`1.1.3`).
  - Animated Sentence Audio Guide (`1.1.5`).
  - Popup sentence editor (`1.1.6`).
  - In-app release notes Markdown rendering (`1.2.4`).
- Updated `ai/backlog.md` accordingly (also reflecting that `1.1.3` is merged on `main`, live-API-tested, and uses **Open Naminori** in the bubble menu instead of a card-specific popup link).

## Post-audit concurrency and cache hardening + Dev APK (2026-12-29)

- Fixed five concurrency and cache edge cases surfaced by independent verification of the performance commits, plus in-place C++ `strip_form_of`, `AudioFinder` disk-prune stat snapshotting, and `OverlayController` locale-change `appLabelCache` clearing:
  - `LanguageInstallation.observeAll()` now awaits `OcrModelStore.ensureInitialized()` before emitting `models.models` (eliminating cold-start false "OCR model missing" aborts in `current()`) and combines `DictionaryRepository.registryChanges`.
  - `MlKitOcrEngine.recognize()` checks `ensureActive()` then runs `process().await()` inside one `withContext(NonCancellable + Dispatchers.Default)` block so cancellation cannot recycle the `Bitmap` while GMS ML Kit still reads pixels.
  - `OcrModelStore` tracks in-flight `deleting` and `retired` directories in `revisions()`, marks held retired revisions with `.deleted` in `retireLocked()`, and excludes `.deleted` from `InstalledOcrModel.files` (with regression coverage in `OcrModelStoreTest`).
  - `DictionaryRepository` exposes `registryChanges: StateFlow<Int>`, clears `missingFilesCache` before emitting in `reloadLocked()` (wired into `LanguageInstallation` and `DictionariesViewModel`), and bumps `registryChanges` in `verifyIntegrity()` `finally` when `scannedAny && !reloaded` so non-active-language caches (`DictionaryLookup.cachedReadingIndexes`) invalidate reliably (with regression coverage in `DictionaryIntegrityTest`).
  - Made `screenlate_form_of::strip_form_of` in-place (`void strip_form_of(std::string&, ...)`) in `form_of.hpp` / `form_of.cpp` / `candidate_lookup.cpp` for zero-copy fast paths.
- Completed 2 full-scope fresh-context review-loop rounds (`0 Blocking` remaining).
- Verification: `assembleDebug testDebugUnitTest lintDebug :build-logic:convention:test :app:lintVitalRelease` (`BUILD SUCCESSFUL`, 1,103 tasks), `npm --prefix scripts/page-tests test` (`350/350`), and `scripts/check-dex-method-sizes.py` (`OK`, largest `27,228 <= 32,768` units).
- Built minified ARM64 Dev APK `testdata/local-research/builds/screenlate-dev-06805b85-min.apk` (`38,751,187` bytes, `debuggable = true`, mapping `screenlate-dev-06805b85-min.mapping.prt`).

## Multi-profile Flashcards (Anki) + Naminori (2026-12-29)

- Implemented, live-verified, reviewed, and rebased onto `main` (`15324ee75`):
  - `core:anki`: `FlashcardProfile`, `NaminoriProfileConfig`, `LanguageFlashcardSettings`, `LastSavedNote`, lossless v1->v2 migration, `KeystoreNaminoriSecretStore`, `NaminoriClient` / `NaminoriTextFormatter` / `NaminoriStatusCache` / `NaminoriMediaPrep`, refactored `AnkiNotes` / `NotePreparation`, 27-locale error strings, unit + `MockWebServer` tests.
  - `app`: `Flashcards (Anki)` multi-profile UI (0–1 inline / 2+ list, **Add profile** above single inline profile), DEX-split Anki & Naminori profile editors (top-bar Save, Cancel/Discard/Save dialog, double-tap guard, `FixedMediaField` slots for `{screenshot}`/`{audio}`/`{sentence-audio}` inside **Fields**), cross-language prefill & matching-model template copy, non-blocking AnkiDroid card, Yomitan multi-format import, Search top-bar profile chip, sentence audio active-profile hint, Home broken-profile & Naminori offline warnings, Keystore token exclusion/wipe in `BackupManager` / `SettingsReset`, `fun.naminori.app` manifest `<queries>`.
  - `overlay`: `BubbleMenu` inline profile switcher (`Flashcards profile` single-line header, fixed vertical side via `MenuPlacement.chooseSide()` + `positionFixedSide()`), animated dot checking badge (`·`->`··`->`···`, static on e-ink), `PopupNotes`/`popup.js` Naminori duplicate check, non-blocking add, example adding, `Save as default`, and `Open last note` for Anki & Naminori.
  - Live Naminori API fixes: always send required `text.sourceUrl`, `text.sourceTitle`, and `text.snippet` strings when `text` is present; match real server Zod bounds (`jp`/`kana`/`written` <= 60, `ru` <= 1500, `sourceUrl` <= 2000, media path `{1,80}`); parse nested `statuses.<key>.deck.name` and string/boolean `context`; restrict `summarizeSafeErrorBody` strictly to schema metadata (no free-form ASCII/non-ASCII text, URLs, or `nmn_*` tokens in logs). Verified live against `https://naminori.fun` across text-only, pure-kana, written override, screenshot, word audio, sentence audio, 1500-char `ru`, silent WAV `422`, duplicate example (`status=exists`), `addTags`, and batch status checks.
  - Verification after rebase onto `15324ee75`: `npm --prefix scripts/page-tests test` (`350/350`), full Gradle gate (`1547` tasks: `assembleDebug`, `testDebugUnitTest`, `lintDebug`, `assembleDebugAndroidTest`, `:build-logic:convention:test`, `:app:lintVitalRelease`), `check-dex-method-sizes.py` (`OK`, max `26,374 <= 32,768`), API 30 emulator (`FlashcardProfilesDeviceTest` 2/2, `BubbleProfileSwitcherDeviceTest` 1/1), and 2 rounds of post-rebase adversarial review (`0 Blocking`, all Batch 1–5 optimizations preserved).
- Completed 5-round `/review-loop` (parallel fresh-context Standards + Spec reviews; `0` Blocking findings remaining on both axes):
  - Fixed active Naminori profile flags vs legacy projection in `PopupNotes`, profile-scoped `ScanNotes`, coroutine cancellation propagation in `NaminoriClient`, `NonCancellable` + shared `profileMutationMutex` across profile/token saves, deletes, and `testAndLoadNaminori`, `tokenOverride` validation before Keystore write (`persistOnSuccess = false` in full-screen editor), `deckMissing` clear on inline and editor deck changes, off-main Keystore/compression I/O, `silentAudioDropped` for `wordAudio` 422, active Naminori readiness in `AudioSettingsViewModel`, scrollable `BubbleMenu` selector, open-scan `flashcardLanguage`, NUL stripping, empty-file handling in `NaminoriSecretStore`, and `LanguageTestFixture` `SearchViewModel` constructor call.
- Phase 6 verification:
  - `npm --prefix scripts/page-tests test`: `344/344` passed (including Android 7 WebView syntax baseline).
  - `./gradlew.bat assembleDebug testDebugUnitTest lintDebug assembleDebugAndroidTest :build-logic:convention:test :app:lintVitalRelease`: `BUILD SUCCESSFUL` in `2m 23s` (`1,547` tasks, `0` lint errors).
  - `python scripts/check-dex-method-sizes.py app/build/outputs/apk/debug/app-debug.apk`: OK (all DEX methods `<= 32,768`; max `26,374` in `YomitanInflections.<clinit>`).
  - API 30 emulator (`Screenlate_API30_x86`, headless): `FlashcardProfilesDeviceTest` (`OK (2 tests)`, `5.454 s`, real Android Keystore round-trip + Light/Dark/E-ink Compose rendering), `BubbleProfileSwitcherDeviceTest` (`OK (1 test)`, `2.6 s`, Light/Dark/E-ink dropdown expand & switch). Visually inspected all 7 screenshots (no clipping, overlap, or contrast issues); uninstalled test/debug APKs and powered off emulator cleanly.

## Upstream wiktextract #1734 resolved (2026-12-29)

- Verified closure of `tatuylonen/wiktextract#1734` (closed `2026-12-07` via merged PR `#1756`; our PR `#1757` closed as duplicate) and sub-issue `#1758` (Khakas/Altai/Shor `<td>` header cells, closed `2026-12-15` via merged PR `#1795`).
- Verified live `daxida/wty-release` `latest` (`2026.12.13`) already carries the `#1756` fixes for `wty-tt-ru` (`китапның` → `genitive singular`, `китапларның` → `genitive plural`, `китаптан` → `ablative singular`, `китаплардан` → `ablative plural`), `wty-ba-ru` (`китаптың` → `genitive singular`, `китапта` → `locative singular`, `китаптан` → `ablative singular`), and `wty-ky-ru` (`китептин` → `genitive singular`, `китепке` → `dative singular`, `китептен` → `ablative singular`). `wty-kk-ru` is also at `2026.12.13`.
- No code or catalog changes needed (`formTagNames` fallback was never added; `resolveLatest: true` is already set for all four catalog entries). Marked §6.3 resolved in `ai/backlog.md`.

## Performance and concurrency audit fixes (2026-12-29)

- Completed five sequential performance and concurrency hardening commits on `main` (`ba4fc3e3e`, `33dd35916`, `f3b6d1daa`, `c88f37d26`, `9c564e2f5`), each passing full Gradle verification and fresh-context multi-round adversarial review (`0 Blocking` findings remaining):
  - **Shared DataStore & reactive fan-out (`ba4fc3e3e`):** Deduplicated `SettingsRepository`, `PopupAppearanceRepository`, `AiSettingsRepository`, `AudioSettingsRepository`, `RecordingSettingsRepository` (single type-safe `prefs.asMap()`), `AnkiSettingsRepository`, `UpdateSettingsRepository`, and `OcrSettingsRepository` with process-scoped `shareIn(Eagerly/WhileSubscribed)` flows; converted `LanguageInstallation.state` into a shared `Flow` backed by `MutableSharedFlow` and eliminated per-language subscription storms.
  - **Cold-start I/O, overlay IPC, and off-mutex dictionary deletion (`33dd35916`):** Eliminated main-thread cold-start `runBlocking` / disk I/O in `ScreenlateApplication`, `MainActivity`, `OverlayController`, `ScreenlateAccessibilityService`, and `AudioPlayer`; removed remaining hot-path overlay IPC storms; moved dictionary file deletions outside `DictionaryRepository.mutex` using race-free generation/staging invariants.
  - **Dictionary lookup hot path, C++ scanning, sorting, and generation caches (`f3b6d1daa`):** Added zero-allocation `has_top_level_array_element()` and per-headword `CachedTerm` in `form_of.cpp` / `candidate_lookup.cpp`; replaced `std::istringstream` with `std::string_view` tokenizers (`for_each_token`) and indirect `SortKey` sorting in `japanese_lookup.cpp` / `candidate_lookup.cpp`; optimized Kotlin `YomitanSorter` (`SortKey` + regex-free `parseLeadingDigits`) and `ShownResults` (`isReadingless()`, O(N) `inScript()`, shared `dictionaryRank` + `HashSet` dedup); split `DictionaryRepository` `registryGeneration` vs `loadedGeneration` (keeping `cachedStyles` strictly on `loadedGeneration`, cross-language caches + `ConcurrentHashMap` `readingIndexes` on `registryGeneration`, cancellation-safe `verifyIntegrity()` `try/finally`, and cached `missingFiles()`); hoisted `canonicalFile` in `DictionaryIntegrity` and bounded `readingWords(..., limit)`.
  - **Audio editor 20 Hz rendering & popup script observer (`c88f37d26`):** Eliminated 20 Hz full `#sl-wave` SVG rebuilds in `audio-editor.js` via persistent `<line id="sl-wave-cursor">`, fast cursor-only `updateCursor()`, `previewOnly` early return, memoized `syncStatusLineWrap()` / `totalWrap` / `cutsContainer` HTML, viewport-only `#sl-overview-viewport` updates, rAF scrollbar coalescing, and revision-scoped overview application; moved `AudioEditorController` JSON encoding onto `Dispatchers.Default` with cached overview payloads and staleness-gated silence toasts; scoped `popup.js` `scriptObserver` to `[source, translationBox, content, info, aiPanel]` + `UNMARKED_IDS` and cached unchanged `setAppearance()` styles/font preloads (with `.catch()` recovery).
  - **Compose screens, offline audio SQLite, photo storage, catalog, and PCM I/O (`9c564e2f5`):** Moved `LanguagesState.rest`, `LanguageSetupViewModel`, `SearchScreen` JSON encoding, `HomeViewModel` WebView check, and `AboutScreen` icon loading off the main thread; refactored `FirstRunScreen` and `TipsScreen` to `LazyColumn` with draw-phase `TipAnimations`; optimized `PopupAppearanceViewModel`/`Repository`, `AnkiSettingsViewModel`, `AiSettingsViewModel`, and `DictionariesViewModel`; added refcounted cached read-only `SQLiteDatabase` handles and off-lock generation commits/deletions in `OfflineAudioCollections` + `AudioFinder.ensureLoaded()` and disk cache pruning; bumped `PhotoDatabase` to v4 (`index_photos_saved_savedAt_id`, `MIGRATION_3_4`, committed schema `4.json`, `PhotoDatabaseTest`) with `PhotoStore.saveAttempt(sync = false)` and `attemptFile`-free `entries` projection; added single-flight `fetchScope.async` + `ETag`/`304` + 15-min TTL in `DictionaryCatalog`; kept `PcmHistory` chunk `RandomAccessFile` open and gated `PcmStorageCoordinator` `usableSpace()`/`retain()` to 1 Hz chunk boundaries (plus immediate suspend-gap `retain()`); added `PaddleOcrEngine` `DeferredRelease.cancel()`, single-pass SHA-256 in `DictionaryImportWorker`, table-end flush in `YomitanBackup`, sequential `fwrite` in `form_of_table.cpp`, buffer reuse in `archive_split.cpp`, suspending `OfflineAudioWork` `.await()` preserving `lock.withLock` re-reads, precompiled regexes, `LogFile` background formatting, bulk `DictionaryDao.deleteAll()`, and `DiagnosticsHud` screen-off pause (`RECEIVER_NOT_EXPORTED`).
- **Verification:** `assembleDebug testDebugUnitTest lintDebug assembleDebugAndroidTest :build-logic:convention:test` (`BUILD SUCCESSFUL`), `:app:lintVitalRelease` (`BUILD SUCCESSFUL`), `npm --prefix scripts/page-tests test` (`349/349` passed, incl. Android 7 WebView ES2018 baseline), and `scripts/check-dex-method-sizes.py` (`OK`, largest method `26,374 <= 32,768` units). No physical phone attached during this session; device spot-checks remain for manual verification on hardware.

## Dialog capture offset and accessibility deadlock hotfix (2026-12-28)

- Eliminated main-thread `AccessibilityWindowInfo.root` / `windows` self-deadlocks (5 s freezes / ANRs) and 60–120 Hz bubble-drag IPC storms (`ScreenlateAccessibilityService`, `OverlayController`, `AutoPauseWindowCoordinator`, `ServiceStopDiagnostics`, `ScreenCapturer`):
  - Moved `foregroundAppPackage()`, `visibleAppPackages()` (with per-window-ID `root` caching), `noteWindowsChange()` window lookup, `foregroundCheckJob`, and `ScreenCapturer`'s `planWindowCapture()` onto `Dispatchers.Default` with API < 33 `AccessibilityWindowInfo`/`AccessibilityNodeInfo` recycling.
  - Filtered non-structural `TYPE_WINDOWS_CHANGED` events (`WINDOWS_CHANGE_BOUNDS`, `WINDOWS_CHANGE_TITLE`, `WINDOWS_CHANGE_ACCESSIBILITY_FOCUSED`) on API 28+ via `isStructuralWindowsChange()`, and gated + debounced (50 ms) visible-package lookups behind `VideoAutoPauseController.hasActivePauseOwnership` in `AutoPauseWindowCoordinator`, preventing IPCs when auto-pause is inactive or on dock without ownership/auto-resume, and releasing stale ownership on dock→re-pull-out races.
  - Made `beginSentenceEditorReturnWindow()` resolve `currentForegroundPackage()` before mutating `sentenceEditorReturning` / `pendingSentenceReturnReveal`, and sorted `ServiceStopDiagnostics.report()` recent events by timestamp.
- Fixed Android 14+ (API 34+) floating dialog OCR coordinate shift (~102 px shadow `surfaceInsets` offset) in `ScreenCapturer`:
  - Added `hasOverlappingModalOrLowerWindow()` to switch directly to single-shot `withoutOverlays { captureDisplay() }` when the target window overlaps a lower app window or an overlying/same-layer non-PiP window (covering both direct dialog taps and edge pull-outs from the dock while keeping fast `takeScreenshotOfWindow` for fullscreen, split-screen, and PiP-over-fullscreen when targeting the main app).
  - Added `matchesWindowBounds()` post-capture size-mismatch fallback (recycling the mismatched bitmap before falling back to display capture) and filtered zero-sized active windows in `pickAppWindow()`.
- Completed 2 rounds of adversarial code review (Round 1 resolved 1 HIGH, 2 MEDIUM, 3 LOW; Round 2 resolved 2 LOW -> `0 CRITICAL, 0 HIGH, 0 MEDIUM, 0 LOW` remaining).
- Verification: `:overlay:testDebugUnitTest :app:testDebugUnitTest :overlay:lintDebug :app:lintDebug :app:assembleDebug :app:lintVitalRelease` (`BUILD SUCCESSFUL`).

## TinyASR feasibility research (2026-12-28)

- Compared the published TinyASR models, Android integration, C API and timestamp implementation with Screenlate's PCM snapshots, audio editor and Anki export. Documented optional range suggestions and subtitle continuation, Android capture limits, licensing, resource evidence and the physical measurements needed to judge clipping quality. [Research notes](notes/tinyasr-sentence-audio-research.md)
- Expanded the note into a non-binding handoff with code entry points and ownership, native API/data contracts, source-frame mapping, continuation edge cases, download/offline precedents, and a comparison matrix for future measurement.
- The research used source and published results. TinyASR was not benchmarked on a phone, and no integration or product decisions were made.

## Release gating on instrumented tests, API 34 emulator fixes, and unconfigured-Anki button revert (2026-12-28)

- Tagged and published `v1.3.0` (`0ef42cf9c`) via GitHub Actions `Release` (`52233980820`).
- Gated release publication on instrumented emulator tests (`.github/workflows/release.yml`, `.github/workflows/instrumented.yml`, `docs/development.md`): converted `instrumented.yml` into a reusable workflow (`workflow_call` + `workflow_dispatch`), ran `build` and `instrumented` in parallel inside `release.yml`, and made `publish` depend on `needs: [build, instrumented]` with `summary` reporting blocked/unsigned/branch runs (`(!cancelled()) && needs.publish.result != 'success'`). Added `overwrite: true` and `${{ github.run_attempt }}` to prevent artifact collisions on job re-runs.
- Fixed the three API 34 CI instrumented test failures:
  - Reverted showing the grey `.action-add.unavailable` button when Anki is simply unconfigured (`AnkiStatus.NotConfigured`) in `PopupNotes.refreshActions()` (preserving `.action-add.unavailable` for `AnkiStatus.Broken` and keeping the `statusCache.clear()` guard), removed the three now-unused `overlay_anki_no_{deck,model,fields}` strings across all 27 `overlay` locales, and kept `SearchLanguageTest` asserting no `.action-add` for unconfigured Anki.
  - Set `profile: pixel_6` on the CI API 34 emulator in `instrumented.yml` and guarded the initial native-width single-row/gap checks in `AudioEditorTouchTest` with `screenWidthDp >= 360f` (keeping the explicit `360dp` relayout assertions unconditional).
  - Changed `CapturePermissionDeviceTest`'s initial `RECORD_AUDIO == DENIED` precondition to `assumeTrue(...)` so Gradle's `connectedDebugAndroidTest` (`-g`) skips it cleanly, and extracted `scripts/ci-run-instrumented.sh` (invoked as a single line by `android-emulator-runner@v2`) to run `CapturePermissionDeviceTest#screenshotSurvivesAudioDenialAndReusesProjectionAfterGrant` separately via `adb install -r -t` (without `-g`) and `am instrument -w -r`, verifying `INSTRUMENTATION_STATUS_CODE: 0` and `OK (1 test)` with no failure or assumption skip.
- Completed 2 rounds of adversarial code review (`0` CRITICAL, `0` HIGH, `0` MEDIUM, `0` LOW remaining).
- Verification: LF/YAML/`bash -n` checks, `:overlay:testDebugUnitTest :app:testDebugUnitTest :overlay:lintDebug :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest :overlay:assembleDebugAndroidTest :app:lintVitalRelease` (`BUILD SUCCESSFUL`), local API 30 emulator checks, and **green GitHub Actions `Instrumented tests` run `52290229798` on API 34 `pixel_6`** (`1e055e5c9`: `CapturePermissionDeviceTest` without `-g` using `dumpsys` button tap + `AudioRecordSource`, plus all 12 modules via `./gradlew connectedDebugAndroidTest`, after fixing CI timing flakes in `AudioEditorTouchTest`, `AiSettingsDeviceTest`, and `PhotoViewerTest`).

## Pre-release polish, 2-round code review, and Dev APK cbed4c74 (2026-12-28)

- Fixed the tumbling oval spinner on the AI connection test button (`AiSettingsScreen.kt`: applied `Modifier.padding(end = 8.dp).size(18.dp)` instead of `.size().padding()`; confirmed no other `.size().padding()` indicator exists in the codebase).
- Fixed Bing sentence translation failing with `BAD_ANSWER` (`body too large`) by adding a `maxBytes` parameter to `Translator.Response.successBody()` and passing a 2 MiB limit for Bing's HTML token page in `BingTranslator.fetchToken()` (desktop page is ~633–643 KiB), with a 700 KiB regression test in `ServiceRequestsTest`.
- Excluded decorative Wikipedia footer `[W]` icons (`data.wikipedia === 'footer'` or non-collapsible `wikipedia-icon`/`wikipedia-logo` small icons) from Anki definition export (`render.js`) so they stay in the popup without leaking into card image carousels, while preserving monolingual `gaiji` and real dictionary illustrations (`note.test.mjs`).
- Completed 2 rounds of adversarial code review over all pre-release changes (`0` CRITICAL, `0` HIGH, `0` MEDIUM, `0` LOW remaining): fixed `onTapOrHold` implicit touch-capture bleed-through and post-hold keyboard/programmatic clicks, Android WebView delayed synthetic `click` swallowing on AI menu row taps, `blur`/`visibilitychange`/timeout pointer-state cleanup and multi-touch shield release, Android 7–10 `.menu-touch-shield` bounds (`top/right/bottom/left: 0` instead of `inset: 0`), `AppUpdates` lazy `installedVersionCode` and zero-timestamp guard, `UpdateSettings` dismiss-flag reset on release change, `UpdateViewModel` cached initial state + `distinctUntilChanged()`, `SentenceTranslation` model/profile trimming, `OfflineUpdateDeviceTest` `Mutex` guards, and AI outbound request disclosure under `README.md` Privacy.
- Verification (`cbed4c74c`): `npm --prefix scripts/page-tests test` (`343/343` passed, including Android 7 syntax baseline), full Gradle gate (`assembleDebug testDebugUnitTest lintDebug assembleDebugAndroidTest :build-logic:convention:test :app:lintVitalRelease`, `BUILD SUCCESSFUL`), and API 30 emulator `OfflineUpdateDeviceTest` (`OK (2 tests)` in `4.129 s`).
- Dev APK `testdata/local-research/builds/screenlate-dev-cbed4c74-min.apk` (`1.2.0-cbed4c74-min`, `com.vpr.screenlate.debug`, ARM64, R8-minified, debuggable with diagnostics) is `36,491,400` bytes. Verified Dev certificate (`3d48893b...7c3d22`), `zipalign -c -v 4`, DEX method size limit (largest `27,219 <= 32,768` units), and saved R8 mapping (`mapping-cbed4c74.txt`). SHA-256: `54C6753B26F9DD5ED8E4A729851F7D7D4C6500E7BB60572489F9FC574E7E8FDB`. No release tag created yet.

## Pre-release popup & AI hotfixes and Dev APK d80fc5c6 (2026-12-28)

- Fixed the squeezed local-network permission hint in the AI profile dialog (`AiSettingsScreen.kt`: stacked `Hint` and `LocalNetworkAllowButton` vertically in a `Column` instead of a `Row`).
- Made the popup sentence translation bar and bottom AI panel mutually exclusive (`popup.js`): starting an AI scenario closes and cancels translation, and starting/regenerating translation closes and cancels the AI panel.
- Replaced the long `.translation-service` text pill with a compact `ⓘ` icon button in `.translation-tools` (`popup.js`, `SentenceTranslation.kt`, 27-locale `translation_service_ai_model`), toggling a tooltip with `Model: <name>` for AI translations or the translator name for standard services.
- Fixed touch/hold bleed-through across popup menus and `.popup-icon-hint` (`popup.js`, `popup.css`): removed `pointer-events: none` from `.popup-icon-hint`, kept the AI menu open on long-press prompt copy while blocking selection/release clicks, and added `.menu-touch-shield` to swallow ongoing pointer/selection/click events whenever any menu or tooltip closes during a press.
- Updated `ai/backlog.md` with owner's physical phone checks (camera, DeepSeek cloud AI, sentence audio recording, video auto-pause).
- Verification: `npm --prefix scripts/page-tests test` (`342/342`), `:overlay:testDebugUnitTest :app:testDebugUnitTest :overlay:lintDebug :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest :app:lintVitalRelease` (`BUILD SUCCESSFUL`), and emulator capture of the post-update Home card and changelog dialog.
- Dev APK `testdata/local-research/builds/screenlate-dev-d80fc5c6-min.apk` (`1.2.0-d80fc5c6-min`, `com.vpr.screenlate.debug`, ARM64, R8-minified, debuggable with diagnostics) is `36,489,928` bytes. Verified Dev certificate (`3d48893b...7c3d22`), `zipalign -c -v 4`, DEX method size limit (largest `27,219 <= 32,768` units), and saved R8 mapping (`mapping-d80fc5c6.txt`). SHA-256: `28BB4EBBBF2F4FCE992DABD39B5D4E1D4D958B55F2A304A7FA92D00493DBB06A`.

## v1.3.0 release preparation and post-update changelog (2026-12-28)

- Moved **Language** directly after **Theme** in Appearance settings (`AppearanceScreen.kt`).
- Added post-update release notes strictly for releases installed via the in-app updater (`UpdateSettings`, `AppUpdates`, `UpdateViewModel`, `UpdateCards`, 27-locale `update_installed_title` and `update_whats_new_current`): `restorePendingUpdate()` promotes matching `update_pending` notes (including `v1.2.0` -> `v1.3.0` upgrades) and `STATUS_SUCCESS` persists notes before clearing `update_pending`. Home shows a dismissible "Updated to X.Y.Z" card when no newer update announcement is active, and About -> Updates keeps a "What's new in X.Y.Z" button until replaced or cleared on a manual upgrade. Fresh installs never show post-update notes.
- Added `.github/release-notes/v1.3.0.md`, updated `README.md` with current features (AI, sentence audio recording and editor, offline audio collections, in-popup sentence editor, external translators, video auto-pause, interactive text selection, below-bubble aim, colored Anki export, guides, and Android 7.0+ requirement), and refreshed `ai/backlog.md` against `main`.
- Verification: `npm --prefix scripts/page-tests test` (`341/341`), full Gradle gate (`assembleDebug testDebugUnitTest lintDebug assembleDebugAndroidTest :build-logic:convention:test :app:lintVitalRelease`, `BUILD SUCCESSFUL`), `check-dex-method-sizes.py` (`OK`, largest method `26,374 <= 32,768` units), API 30 emulator `OfflineUpdateDeviceTest` (`OK (2 tests)` in `6.115 s`), and API 30 visual capture of `.github/release-notes/v1.3.0.md` inside `InfoDialog` + `ReleaseNotesView` (3 clean scrollable screens). No tag or release was created yet.

## Audio editor scroll chevron (2026-12-27)

- Added the popup menu's down chevron to the audio editor's existing scroll cue. It appears above the fixed playback controls while more content is below and keeps gestures available underneath the fade.
- All 341 page tests passed. The Android 11 WebView touch test verified the chevron in the dark theme, checked that it disappears at the bottom, and scrolled back to verify that it returns.
- Added a thinner upper fade without a chevron. The lower cue is unchanged. All 341 page tests passed again, and the Android 11 touch test verified both edges of the scroll area and the state with both fades visible.
- Dev APK `testdata/local-research/builds/screenlate-dev-c6cca744-min.apk` (`1.2.0-c6cca744-min`, `com.vpr.screenlate.debug`, ARM64, R8-minified, debuggable with diagnostics) is 36,471,848 bytes. Verified the previous Dev certificate, APK v2 signature, ZIP alignment, packaged scroll assets, and DEX method size limit (largest method 27,219 code units). Saved R8 mappings as `mapping-c6cca744.txt` and `mapping-c6cca744.prt`. APK SHA-256 `6E2F535792E5C5C777BECA31CDE4AE336381BAC0251FB94AE38E510C4DB09F2A`.

## Primary actions in hold menus (2026-12-27)

- Added Open in AnkiDroid as the first action for a newly saved note or a blocked duplicate, before Add anyway. The menu uses the book button's open path and releases the prepared add request.
- Put Listen, Translate sentence or Hide translation, and Scan first in the corresponding hold menus. Listen uses the ordinary playback path, and the translation action uses the configured default or hides the current result. The floating bubble uses the normal tap scan, and the docked bubble keeps its shortcuts. The existing divider separates the quick-language flags from the action list.
- Verification: 341 page tests and all four translation resource tests passed. Two Android WebView tests passed on API 30, covering the saved-note bridge callback and the external translator row. On the emulator, the floating bubble's Scan invoked the tap path, the docked menu omitted Scan, and the divider appeared below the two quick-language flags.
- Dev APK `testdata/local-research/builds/screenlate-dev-946987df-min.apk` (`1.2.0-946987df-min`, `com.vpr.screenlate.debug`, ARM64, R8-minified, debuggable with diagnostics) is 36,471,696 bytes. The local Dev certificate, APK v2 signature, ZIP alignment, and DEX method size check passed. The largest DEX method is 27,219 code units. Saved R8 mappings as `mapping-946987df.txt` and `mapping-946987df.prt`. APK SHA-256 `564628A400452ECAEDC2029ECF332EBBE1500A0107C1A4A837E6D87355282500`.

## Yomitan import help and library licenses (2026-12-27)

- Moved the help button to the trailing edge of the Yomitan import card header. On the API 30 emulator, the heading and button were on opposite ends of the same row, and tapping and dismissing the help dialog worked.
- Compared the release library reports with the previous metadata update (`bb8616f3c`). Commons Compress, Commons Codec, Commons IO, Commons Lang and XZ for Java are new Maven entries. No entries were removed and no existing versions changed. Added entries for liblzma and NIO desugaring, which ship in the APK outside the regular Maven runtime report.
- Kept the API module's LGPL attribution in the library screen and filtered the full AnkiDroid app's GPL tag from that entry.
- The debug APK and release license report built successfully. Verified the new liblzma and desugaring rows and the corrected AnkiDroid API row on the API 30 emulator.

## Audio warnings when switching offline (2026-12-26)

- The shared client marks pronunciation requests before cancelling them for Forced Offline Mode. Audio lookup reports the offline reason and keeps the existing source failure count. A streaming loopback-server regression test covers the interrupted response between two genuine failures and verifies that the warning appears only after the second genuine failure.
- Verification: 79 targeted JVM tests passed across the shared offline interceptor, audio lookup and errors, and popup playback.
- Dev APK `testdata/local-research/builds/screenlate-dev-fcfc2090-min.apk` (`1.2.0-fcfc2090-min`, `com.vpr.screenlate.debug`, ARM64, R8-minified, debuggable with diagnostics) is 36,466,496 bytes. APK v2 signature matches the previous Dev build, ZIP alignment passed, and the largest DEX method was 27,219 code units (limit 32,768). SHA-256 `E3A6F71EAA692E2D0A60D0BBB5430A0BE4628F5ABE35CC482208523DFA79D689`.

## ML Kit telemetry research (2026-12-26)

- Documented the installed transport's 24-hour minimum scheduling delay, idle and unmetered-network requirements, the absence of a distinct roaming constraint, and the payload sizes from an existing emulator queue. No upload was triggered. Google publishes neither a byte budget nor an upload cadence. [OCR notes](notes/ocr-engines.md#metrics-transport-2026-12-26)

## Forced Offline Mode fixes (2026-12-26)

- The shared HTTP client and unresolved WebView resources read the persisted offline preference before allowing remote access. App update checks skip the daily timer while offline. The shared client cancels active online requests, including synchronous response bodies that have left the dispatcher, and the updater removes partial APKs and keeps the release available.
- Loopback HTTP uses direct connections and local address resolution. The client rejects redirects outside loopback before DNS when offline. The emulator's host alias is only treated as loopback on Android emulators.
- System speech selects an installed offline voice and rechecks the active voice and playback ownership before submitting live speech or file synthesis. Network voices are still available when the mode is off.
- Android grants `INTERNET` at install time. An offline-only APK could strip it from the merged manifest. A user-approved VPN can instead filter Screenlate's traffic while connected. The standard APK still includes the recognition SDK's own transport. SDK isolation would require a separate compatibility and network verification pass.
- Self-review moved the playback ownership check immediately before submitting text and preserved the available release when an offline transition interrupts a check. API 30 tests passed for offline voice selection with a network default and for update controls in an isolated app package.
- Verification: 91 targeted JVM tests passed, with two existing DataStore file tests skipped on Windows. Debug lint reported zero errors and no warnings in the changed code. The debug app and instrumentation APKs compiled, and both API 30 checks passed.

## Forced Offline Mode review (2026-12-26)

- Reviewed `main` at `591e39896`, including changes since the original offline mode, OCR and camera, dictionary and model downloads, updates, fonts, AI and translation, pronunciation and audio packs, and the sentence and audio editors.
- The shared HTTP gate admits requests while the settings snapshot is uninitialized. Its loopback check also accepts DNS names with the loopback prefix, and automatic redirects can leave loopback without passing the application interceptor again. Enabling the mode cancels dictionary/model and audio-pack downloads, while an in-progress APK download can continue.
- The on-device ML Kit SDK has its own metrics transport. The merged debug manifest includes it, and the API 30 emulator showed a network-constrained job under the Screenlate Dev UID. No offline packet capture was performed. The system speech fallback also leaves voice selection to Android without requiring an installed offline voice.
- The sentence and audio editors, offline collection import, and source ordering did not introduce a separate HTTP client or a direct outbound request. New AI API requests read the persisted offline flag before dispatch. User-initiated external AI handoff remains available by design.
- Verification: 69 targeted JVM tests passed across the shared interceptor, AI, audio lookup, WebView request filtering, and app updates. The tests do not establish that the app generates zero network traffic.

## Real-device polish for sentence editor & audio editor (merged to `main`, 2026-12-26)

- Fixed regressions surfaced on physical Honor phone (`7e91a73a4`):
  - **Sentence editor tabs & compact chrome (`SentenceEditorActivity.kt`):** Replaced plain `MATCH_PARENT` divider `View`s in `tabsRow` and `stepperGroup` with `VerticalDividerView` (returns `0` under `AT_MOST`/`UNSPECIFIED`, fills uniform height under `EXACTLY`) so `tabsWrapper` no longer inflates to full viewport height and gets collapsed to `0px`; also prevented `DialogCardLayout.onMeasure` from keeping the title row alone when tabs collapse in extreme tight viewports.
  - **Overlay aim dot & word highlight hiding (`LayerView.kt`, `OverlayController.kt`):** Added `LayerView.concealed` (`visibility = GONE` without losing boxes) and checked `popup.isSentenceEditorActive` in `updateAimVisuals()`, eliminating the purple aim dot and word highlight boxes bleeding over `SentenceEditorActivity`.
  - **Audio editor button spacing & status line wrap (`popup.html`, `audio-editor.css`, `audio-editor.js`):** Added explicit trailing margin before `.sl-push` items (`.sl-fine-toggle`, `.sl-range-summary`, `.sl-segments`, `.sl-step-stepper`, `#sl-suggestion-label`) across LTR/RTL and `<= 340px` so `flex-grow` siblings never collapse the gap to `0px`; added `syncStatusLineWrap()` + `.sl-status-break` so wrapping `Retained` under `Refresh` hides the dangling `·` separator and aligns `Retained` with the status label and allowance line.
  - **Verification (`7e91a73a4`):** `npm --prefix scripts/page-tests test` (`339/339`), `:overlay:testDebugUnitTest`, `:overlay:lintDebug`, and API 30 emulator `SentenceEditorDeviceTest` (asserting real `height >= 36dp` on both tabs) + `AudioEditorTouchTest` (asserting `>= 3.5px` Fine-Tune/Undo gap at both normal & narrow widths and wrapped status dot hiding) = `OK (5 tests)`.
  - **Verified Dev APK (`7e91a73a4`):** `testdata/local-research/builds/screenlate-dev-7e91a73a-min.apk`, `1.2.0-7e91a73a-min`, ARM64, R8-minified, debuggable + diagnostics, `36,404,600` bytes (`34.72 MB`), `zipalign` & `apksigner` (`3d48893b...7c3d22`) verified, R8 mapping saved (`mapping-7e91a73a.txt` / `.prt`), SHA-256 `140374779CA1431ADB5BDC13E9A14BEC8F6BBB105AD01ED92CD181EAC0D1B090`.

## Audio editor UI redesign, waveform pan stability, floating bar shadows & Audio Guide refresh (merged to `main`, 2026-12-26)

- Redesigned and verified the sentence audio editor UI, waveform rendering, floating capture bar shadow, info dialog copy across 27 locales, and the in-app Audio Guide (`ed12aecb3`):
  - **Audio editor layout & UX (`popup.html`, `audio-editor.css`, `audio-editor.js`):** Consolidated top recording metadata + conditional Refresh (`↻ +0:XX`) pill into a single top status area (eliminating contradictory "Recording continues" + "Limit reached" states and removing the 3rd bottom bar so at most 2 bars are pinned at the bottom: Playback + Footer); moved zoom controls (`⊡ ⊖ ⊕`) beside the waveform range summary with `8px` spacing and moved playback speed (`1× ▾`) into the Playback bar beside `Listen` and `Result | Original`; moved Fine-Tune into the main edit toolbar with proportional button stretching (all 5 Russian edit tools fit on one row even at `360dp`) and placed the Suggestions and 2-column Material 3 Start/End Fine-Tune drawers below the toolbar so tools never jump; moved `.sl-toast` inside `.sl-editor-body` (`bottom: 8px`) so toasts never cover playback controls; fixed clipped rectangular shadow behind the collapsed `.sl-editor-pill` (`box-shadow: none` + border).
  - **Waveform anti-flicker (`audio-editor.js`):** Anchored detailed waveform bars to timeline world coordinates (`wx`) with interval MAX peak sampling (`maxPeakInRange`) and power-of-2 `Math.ceil` quantized ±35% overscan caching in `requestWaveform()`, eliminating bar-height aliasing flicker during horizontal panning and cancelling stale in-flight requests on cache hit.
  - **Floating bar shadow & 27-locale `ⓘ` copy (`FloatingCaptureBar.kt`, `overlay/src/main/res/values*/strings.xml`):** Removed clipped window elevation on `FloatingCaptureBar` (`elevation = 0f` with high-contrast 1.5dp accent border), and rewrote `audio_editor_info_body` clearly across all 27 locales (LF-normalized, locale-consistent quotes/button labels).
  - **Audio Guide (`SentenceAudioGuideScenes.kt`):** Updated scenes to match the new Audio Editor layout (top Refresh pill with stationary waveform instead of leftward shrinking, Suggestions below edit toolbar, zoom under waveform, 2-column Fine-Tune controls, Speed in playback bar, accent-filled collapsed pill) and added unclipped touch-finger indicators across tap steps.
  - **3 rounds of adversarial code review (`0` CRITICAL, `0` HIGH, `0` MEDIUM remaining):** Fixed `measurePreferredSize()` / `childNaturalWidth()` flex-grow and `.sl-status-meta` width ratcheting, `data.status` visibility-change relayout, `Math.ceil` overscan bucket clamping & rAF cancellation, fixed overlay scrollbar without `.sl-has-scroll` hysteresis, LTR/RTL `.sl-range-bar` & `.sl-suggestions` spacing, `.sl-toast` inside `.sl-editor-body`, `.sl-dialog-body p` margins, `+0:01` minimum delta badge, unclipped guide touch fingers, and `iw`/`ur` quoting & LF endings.
  - **Verification (`ed12aecb3`):** `npm --prefix scripts/page-tests test` (`339/339` passed, including pan-stability test); `:overlay:testDebugUnitTest`, `:app:testDebugUnitTest` (including `TranslationsTest` across all 27 locales and `SentenceAudioGuideMotionTest`), `:overlay:lintDebug`, `:app:lintDebug`, and `:app:lintVitalRelease` all passed with 0 errors; API 30 emulator (`Screenlate_API30_x86`) passed `AudioEditorTouchTest` + `SentenceEditorDeviceTest` (`OK (5 tests)` in `23.03 s`).
  - **Verified final combined Dev APK (`ed12aecb3`, includes all offline-audio, native multithreaded `liblzma 5.8.5`, popup sentence editor, audio editor UI redesign, waveform stability, and Audio Guide updates):** `testdata/local-research/builds/screenlate-dev-ed12aecb-min.apk`, package `com.vpr.screenlate.debug` (`Screenlate Dev`), version `1.2.0-ed12aecb-min` (`10200`), ARM64 (`arm64-v8a`), R8-minified, `application-debuggable` with diagnostics enabled, `36,447,784` bytes (`34.76 MB`). Verified `lib/arm64-v8a/libscreenlate_xz.so` (76,904 B / 51,135 B compressed), signature v2 (`3d48893b...7c3d22`), `zipalign -c -v 4`, and DEX method size check (`max 27,219 <= 32,768` units); R8 mapping saved alongside (`mapping-ed12aecb.txt` / `mapping-ed12aecb.prt`). SHA-256: `75A9DB753A5E6D734BDE8E83AEEC286BD9619FCDC96CBAD34D2DFB65E91F9235`.

## Popup sentence editor redesign, Activity host & 4-round review (`features/popup-sentence-editor`, 2026-12-26)

- Redesigned and hardened the popup sentence editor (`0145f1af2..f78dba917`) after Honor Android 15 real-device testing revealed `TYPE_ACCESSIBILITY_OVERLAY` 3-button nav-bar / IME layering bugs and `InsertionHandleView` focus collapse:
  - **Translucent Activity host (`SentenceEditorActivity` + `SentenceEditorCoordinator`):** Hosts the editor at application window layer (`excludeFromRecents="true"`, `taskAffinity=""`, `FLAG_ACTIVITY_MULTIPLE_TASK`) while concealing/restoring the lookup popup and bubble, keeping Android's 3-button nav bar clickable in both tabs, keeping IME above the nav bar, and giving native Copy/Paste ActionMode & Predictive Back. Also hardened `ForegroundWindow` + `ScreenlateAccessibilityService` against overlay child sub-panels.
  - **Material 3 UI & interactions:** Top `Boundaries | Text` segmented tab toggle (`overlay_sentence_tab_boundaries`, `overlay_sentence_tab_text` across all 27 locales), header `↺` Reset button (confirming before discarding manual edits), clean newline paragraph breaks (no inline `↵`), direct segment tap to expand/shrink, auto-loading neighboring paragraphs on edge `+` (skipping empty/NBSP/invisible-only paragraphs), pinned labeled `Start` (`+`/`−`) and `End` (`−`/`+`) controls, native internally-scrollable `PlainPasteEditText`, clean outside tap (immediate close when `!state.isDirty`, confirmation when dirty), pre-draw preview auto-scrolling, and compact landscape+IME chrome collapsing without clipping `Cancel`/`Done`.
  - **4 rounds of adversarial code review (`0` CRITICAL, `0` HIGH, `0` MEDIUM remaining):** Fixed Camera Photo Lookup `ON_PAUSE`/`ON_RESUME` same-photo generation adoption in `OverlayController.onLookupSource()` and `noteSource().valid()`, `refreshPopup(onUpdated, onComplete)` `try/finally` reveal safety, `PopupController.detach()` `deferredConcealed = false` reset, backgrounded (`Home`/`Recents`) dismiss reconciliation, `BoundedSectionLayout.onMeasure` `EditText` min-height via `MeasureSpec.EXACTLY` (eliminating continuous redraw loop), RTL tab corner radii, API 24–29 & API 30–34 cutout/insets handling, and `SentenceEditorState.isDirty` reset/re-enter consistency.
  - **Verification (`f78dba917`):** `npm --prefix scripts/page-tests test` (`338/338` passed); `:core:anki:testDebugUnitTest`, `:overlay:testDebugUnitTest`, `:app:testDebugUnitTest`, `:overlay:lintDebug`, `:app:lintDebug`, `:app:lintVitalRelease` all passed with 0 errors; API 30 emulator `SentenceEditorDeviceTest` passed (`OK (2 tests)` in `1.995 s`).
  - **Verified Dev APK (`f78dba917`):** `testdata/local-research/builds/screenlate-dev-f78dba91-min.apk`, package `com.vpr.screenlate.debug` (`Screenlate Dev`), version `1.2.0-f78dba91-min` (`10200`), ARM64 (`arm64-v8a`), R8-minified, `application-debuggable` with diagnostics enabled, `36,413,760` bytes (`34.73 MB`). Verified `lib/arm64-v8a/libscreenlate_xz.so` (76,904 B / 51,135 B compressed), signature v2 (`3d48893b...7c3d22`), `zipalign -c -v 4`, and DEX method size check (`max 27,219 <= 32,768` units); R8 mapping saved alongside (`mapping-f78dba91.txt` / `mapping-f78dba91.prt`). SHA-256: `83E46E5F8F23D95DAD26FCDBD2E4AFE9504322BE054718FD30C3E65D9269C42D`.

## Offline audio follow-ups, native multithreaded XZ, progress notifications, copy audit & third-party notices (`features/offline-audio-sorting` + `features/popup-sentence-editor`, 2026-12-25)

- Implemented follow-up commits on `features/offline-audio-sorting` (`ad5a42f79..fb77e5493`) per [2026-12-25-offline-audio-sorting-and-labels.md](plans/2026-12-25-offline-audio-sorting-and-labels.md) (`D1`–`D11`), then rebased `features/popup-sentence-editor` cleanly on top (`782124468`):
  - **Unified mixed offline + online audio sorting (`897ac19db`):** Extended `AudioSource` with backward-compatible `collectionId`, `subSource`, and `enabled` fields; reconciled installed offline collections' sub-sources directly into the unified **Audio sources** list (`AudioSettings.reconcileOfflineSources`) with `HorizontalDivider` visual separation, Variant 1 subtitles (`Offline audio` / `Offline audio · <cleanName>`), compact visibility enable/disable toggle (`ic_visibility`/`ic_visibility_off`) aligned with online delete icons, and dimmed-but-reorderable online rows while **Offline collections only** is active. Preserved exact-reading priority (`readingRank = 0` before `1`) across contiguous offline runs in `AudioFinder`.
  - **Universal audio archive formats, speedups & storage cleanup (`66d8b08ff`):** Decoupled container detection (`.tar.xz`, `.tar.gz`/`.tgz`, `.tar.bz2`/`.tbz2`, `.tar`, `.zip`, `.db`) from content layout (Japanese Local Audio vs Forvo), rejecting non-audio ZIPs (APKs, Yomitan dictionaries, backups). Added 2-thread SQLite write pipeline (single-thread `LocalAudioArchive` ownership, `<= 4 MiB` byte-bounded queue), `PRAGMA page_size=16384` (with `NO_LOCALIZED_COLLATORS`), `temp_store=MEMORY`, `cache_size=-32768`, compiled `media_info` `SQLiteStatement`, exact-size TAR reads, single reused `Inflater` + streaming index verification in `ForvoZipReader`, conditional `PRAGMA quick_check(1)` skip for locally built archives, and immediate cache-clip (`${generation}-*`) + WAL/SHM/journal cleanup on pack remove/replace/failure. Updated format hints across all 27 locales.
  - **Native multi-threaded `liblzma 5.8.5` decoder via JNI (`6575928a0`, `d361ff2aa`, `fb77e5493`):** Benchmarked `testdata/local-yomichan-audio-collection-2023-06-11-opus.tar.xz` (1.69 GB, 86 independent 24 MiB CRC64 blocks, 8 MiB dictionary): pure-Java `org.tukaani:xz` 123.9 s → native C `liblzma` 1T 75.0 s (1.65×) → 2T 36.8 s (3.37×) → 4T 19.7 s (6.30×) → 6T 13.5 s (9.17×). Added shallow submodule `core/anki/src/main/cpp/xz` (`XZ Utils v5.8.5`, 0BSD, decoder-only static `liblzma` with `XZ_THREADS=posix`, `-O2 -DNDEBUG`, 16 KB ELF aligned `libscreenlate_xz.so`, 76.9 KiB stripped on `arm64-v8a` / 50 KiB compressed in APK), `native_xz.c`, `NativeXzInputStream` (`lzma_stream_decoder_mt` up to 4 threads / 256 MiB on 64-bit, 2 threads / 128 MiB on 32-bit, synchronized handle lifecycle, zero-read handling, automatic fallback to `XZInputStream` on host JVM), R8 `consumer-rules.pro`, and `NOTICE` attribution.
  - **Unified offline audio error handling (`bfc4bbc49`, `e5ce6c15a`):** Pre-checked magic headers (`OfflineAudioImport.isSupportedHeader`) before conflict prompts or WorkManager enqueuing (fixing silent failure when replacing a pack with an image/non-archive), unified `queueError`, `WorkInfo.FAILED`, and `remove` failures into `resolveOfflineAudioError`, and surfaced all offline audio errors exclusively in a single `AlertDialog` (removing the duplicate inline banner in `OfflineAudioCard` per owner feedback) across all 27 locales.
  - **Determinate, throttled foreground progress notifications (`9c3aaf9c1`, `81bb41315`, `d361ff2aa`, `fb77e5493`):** Added shared `NotificationProgressThrottle` (500 ms throttle, configurable `maxProgress`, immediate stage/completion/regression pass-through, cached `PendingIntent` & channel creation); synced `OfflineAudioWorker` (starting immediately at determinate `0%` / resumed partial offset when size is known instead of indeterminate full-bar flash, using `0..1000` permille steps to match in-app progress smoothly on multi-GB archives) and `DictionaryImportWorker`.
  - **Third-party authorship notices (`02a1de0aa`):** Added clear third-party authorship & license notices for dictionaries, on-device OCR models, and offline audio packs across `LanguageSetupScreen`, `DictionariesScreen`, `OcrModelsSettings`, `OfflineAudioCard`, `AboutScreen`, `README.md`, and `docs/usage.md` (all 27 locales).
  - **1-month UI copy & 27-locale translation audit (`5a0c67e7f`):** Audited strings added since `fddc13ddf` against `AGENTS.md`, `ai/notes/translations.md`, dry-text-tone, and terse-settings-labels rules across all 27 locales (104 XML files).
- **Adversarial code reviews:** 3 rounds on the initial follow-ups + 2 rounds on native `liblzma` & notification permille/startup fixes closed with **0 CRITICAL, 0 HIGH** remaining (fixing `NativeXzInputStream` `nativeLock` & `@Volatile closed` lifecycle, zero-read loop, CMake normal-variable `-O2` override & symbol-friendly stripping, real `flags=0xC0` multi-block MT device test, `OfflineAudioWorker` background `setProgressAsync`, `getForegroundInfo` IO dispatch, resumed partial progress/restart reset, and `pack.valid()` guard).
- **Verification (`fb77e5493` & combined `782124468`):** Unit tests & `lintDebug` passed across `:core:common`, `:core:anki`, `:overlay`, and `:app` (including `TranslationsTest` across all 27 locales); `:app:lintVitalRelease` passed with 0 errors; API 30 emulator (`Screenlate_API30_x86`) passed `OfflineAudioSortingDeviceTest` (`OK (6 tests)`, exercising real `libscreenlate_xz.so` multi-threaded `flags=0xC0` worker pool, mid-stream close, `LZMA_FAIL_FAST` corruption, zero-byte upstream reads, truncation, and trailing garbage) and `OfflineAudioDeviceTest` (`OK (6 tests)`).
- **Verified combined Dev APK (`782124468`, includes native multi-threaded `liblzma 5.8.5`, smooth 0%-start permille notifications, single-dialog errors, 27-locale copy audit fixes, and popup sentence editor):** `testdata/local-research/builds/screenlate-dev-78212446-min.apk`, package `com.vpr.screenlate.debug` (`Screenlate Dev`), version `1.2.0-78212446-min` (`10200`), ARM64 (`arm64-v8a`), R8-minified, `application-debuggable` with diagnostics enabled, `36,404,980` bytes (`34.72 MB`). Verified `lib/arm64-v8a/libscreenlate_xz.so` (76,904 B / 51,135 B compressed) + kept R8 JNI symbols (`dexdump`), signature v2 (`3d48893b...7c3d22`), `zipalign -c -v 4`, and DEX method size check (`max 27,219 <= 32,768` units); R8 mapping saved alongside (`mapping-78212446.txt` / `mapping-78212446.prt`). SHA-256: `2283C5C2C84212C412EE9D671DC103C3AC9A3D7F39157C8674E670464A7EC22C`. Physical phone verification pending.

## Popup sentence editor (`features/popup-sentence-editor`, 2026-12-25)

- Implemented the native two-phase popup sentence editor (`SentenceSegments`, `SentenceContextBuilder`, `SentenceOverrides`, `SentenceEditorState`, `SentenceEditorOverlay`) per [2026-12-24-popup-sentence-editor.md](plans/2026-12-24-popup-sentence-editor.md) (D1–D16), rebased cleanly onto `features/offline-audio-sorting` (`b10333a23`):
  - **Entry point & popup sync:** Tap the popup header source line (`#source`, root dictionary & root kanji cards; disabled on compact mode, pending OCR refinement, error/no-results messages, pushed views, and embedded Search). Committed edits show a leading `✎` badge, flow to Anki `{sentence}` / `{cloze-*}` / `{sentence-furigana}` / `{sentence-translation}`, popup copy, translation, and AI (with updated `wordStartOffset`). Editing hides visible translation (keeping exact-text cache for revert), cancels in-flight translation/AI, keeps completed AI answers visible with a `"Sentence changed"` banner + `Regenerate`, recomputes Anki duplicate marks when the first field uses sentence markers (skipping implicit network calls for `{sentence-translation}`), and scopes `ScanNotes` by sentence.
  - **Two-phase native modal:** Phase 1 steps start/end boundaries across same-family reading-order paragraphs (starting at `±2` with dynamic `Load more`, Thai/Khmer NBSP & intra-sentence space stepping, CJK soft clause breaks, all recognized photo paragraphs) without opening the keyboard; Phase 2 opens plain-text multiline editing with `IME_FLAG_NO_PERSONALIZED_LEARNING`, single-line collapse on commit, 2,000-char cap, inline missing-word notice, subtle dim scrim (transparent on e-ink, outside tap ignored), Back (IME first, then discard confirmation if dirty), `Back to boundaries`, and `Reset`.
  - **Localization & docs:** Added 21 `overlay_sentence_*` / `overlay_ai_sentence_changed` strings and updated `popup_show_source_hint` across all 27 locales (`app` + `overlay`); updated `docs/usage.md`, `docs/architecture.md`, `ai/backlog.md` §1.1.6, and `ai/test-model.md` (`POP66`–`POP70`).
- **4 rounds of adversarial code review** closed with **0 CRITICAL, 0 HIGH, 0 MEDIUM, 0 LOW** remaining (fixing API 30+ double insets via `setFitInsetsTypes(0)` + `DialogCardLayout` tight wrapping, nested `EditText` scroll, `pushedViewDepth` / `willRefine` tracking, rotation & excluded-app bubble restoration, `Popup.update` stale AI panel preservation & revert/cancel/error handling, `SentenceEditorState` no-op/dirty/reopen edge cases, within-paragraph `\n` collapse, NBSP handling, quote/elision/hyphen cloze rematching, late sentence-scoped `showState`, and 200% font-scale footer scrolling).
- **Verification (`4e956f3f2`, combined with `features/offline-audio-sorting`):** Post-rebase seam review closed with 0 CRITICAL / 0 HIGH / 0 MEDIUM; `npm --prefix scripts/page-tests test` (`338/338` passed, including Android 7 syntax baseline); Gradle verification (`:core:anki:testDebugUnitTest`, `:overlay:testDebugUnitTest`, `:app:testDebugUnitTest`, `:core:anki:lintDebug`, `:overlay:lintDebug`, `:app:lintDebug`, `:app:lintVitalRelease`) passed with 0 lint errors; API 30 emulator (`Screenlate_API30_x86`) `SentenceEditorDeviceTest` (`OK (2 tests)`) and `OfflineAudioSortingDeviceTest` (`OK (4 tests)`) passed.
- **Verified combined Dev APK (`4e956f3f2`, includes both offline audio sorting/labels and popup sentence editor):** `testdata/local-research/builds/screenlate-dev-4e956f3f-min.apk`, package `com.vpr.screenlate.debug` (`Screenlate Dev`), version `1.2.0-4e956f3f-min` (`10200`), ARM64 (`arm64-v8a`), R8-minified, `application-debuggable` with diagnostics enabled, `36,281,941` bytes (`34.60 MB`). Signature v2 (`3d48893b...7c3d22`, matching previous Dev APKs), `zipalign -c -v 4`, and DEX method size check (`max 27,219 <= 32,768` units) all verified; R8 mapping saved alongside (`mapping-4e956f3f.txt` / `mapping-4e956f3f.prt`). SHA-256: `4CC479B93BA722FA6EFCB4A3AE38CF362288126FFC016BCB8E83AC9A1D5CFFF4`. Physical phone verification pending (`AUD52`–`AUD54`, `POP66`–`POP70`).

## Offline audio sorting, duplicate protection, and popup labels (`features/offline-audio-sorting`, 2026-12-25)

- Implemented per [2026-12-25-offline-audio-sorting-and-labels.md](plans/2026-12-25-offline-audio-sorting-and-labels.md):
  - **Pack and internal sub-source ordering:** Added `↑`/`↓` reordering for multiple installed offline audio packs per language (`OfflineAudioCollections.move()`) and per-language ordering + Reset for internal recording sources (`nhk16`, `shinmeikai8`, `forvo`, `jpod`, `jpod_alternate`, and any custom `entries.source` discovered in installed SQLite packs) via `AudioSettings.offlineSubSources`, `OfflineAudioOrdering`, SQLite `ORDER BY CASE ... LIMIT 32` (capped at 256 bind parameters), and 4-key clip ordering `(reading rank, pack order, sub-source order, source)` without sub-source UI for `URL` / `CUSTOM_JSON`. Included `offlineSubSources` in `AudioFinder.ClipKey` and `PopupNotes.onAudioMenu` cache keys.
  - **Duplicate archive import protection:** Persisted `sourceSha256` and `sourceSize` per installed collection (computed during streaming `.tar.xz`/`.zip`/`.db` import via `CountingNonClosingInputStream` with cancellable SHA-256 and trailing-byte drain, plus fast size-matched pre-check before copy). Re-importing an identical archive is rejected with a localized duplicate error without duplicating storage; broken/missing matching-hash packs auto-repair; importing a different archive with the same filename as an existing usable manual pack shows an immediate **Replace / Add separately / Cancel** dialog (disambiguating `(2)` if added separately). Non-blocking background `sources` backfill updates existing packs without stalling lookups.
  - **Variant 1 popup audio labels:** Popup long-press audio menu labels offline clips as localized `Offline audio` when 1 pack is installed for the language, and `Offline audio · <cleanName>` (stripping archive/DB extensions such as `.tar.xz`, `.zip`, `.db`, `.sqlite3` while preserving catalog names and `(2)` suffixes) when 2+ packs are installed, read lock-free from `OfflineAudioCollections` state. Localized all 8 new UI strings (`7` in `:app`, `1` in `:overlay`) across all 27 locales and updated `docs/usage.md` and `ai/test-model.md` (`AUD52`–`AUD54`).
- **Adversarial review (3 rounds):** Round 1 resolved 1 CRITICAL (`.tar.xz` stream closed before trailing SHA-256 drain) and 5 HIGH findings (SQLite `LIMIT 32` starving preferred sub-sources, blocking `refresh()` I/O on lookups, same-filename / cross-pack replace duplicate bypasses, non-cancellable SHA-256, and main-thread `offlineCollectionCount()` disk/lock read). Round 2 resolved 3 MEDIUM and 2 LOW polish items (backfill retryability, 256-param SQLite bind cap, `importCheckJob` lifecycle guard, `moveOfflineCollection` error handling). Round 3 verified 0 CRITICAL / 0 HIGH / 0 MEDIUM / 0 LOW.
- **Verification (`556037d56`):**
  - Host: full Gradle verification gate (`assembleDebug testDebugUnitTest lintDebug assembleDebugAndroidTest :build-logic:convention:test :app:lintVitalRelease`) passed with 0 lint errors; 334/334 JS page tests passed.
  - API 30 emulator (`Screenlate_API30_x86`): `OfflineAudioSortingDeviceTest` passed (`OK (4 tests)` in `1.929 s`), covering real SQLite `ORDER BY CASE` with >32 rows, pack + sub-source reordering in `AudioFinder`, duplicate SHA-256 rejection + broken-pack auto-repair + `(2)` disambiguation, and real `.tar.xz` `CountingNonClosingInputStream` full-archive hashing. Test APK uninstalled cleanly.
  - Physical phone verification (`AUD52`–`AUD54`) remains pending.
- **Verified Dev APK (`556037d56`):** `testdata/local-research/builds/screenlate-dev-556037d5-min.apk`, package `com.vpr.screenlate.debug` (`Screenlate Dev`), version `1.2.0-556037d5-min` (`10200`), ARM64 (`arm64-v8a`), R8-minified, diagnostics enabled, `36,185,649` bytes (`34.51 MB`), SHA-256 `639868FEE84DD7F6AD42CECAE82C5E0398AEF77052297A294BCDEF5BEE5B7879`. Signature v2 (`3d48893b...7c3d22`), `zipalign -c -v 4`, and `check-dex-method-sizes.py` (max `27,219` <= `32,768`) passed; R8 mapping saved alongside at `testdata/local-research/builds/mapping-556037d5.txt`.

## Review fixes (2026-12-25)

- Added format 2 for backups with per-section language masks. The global backup selection bounds export and restore of all language-specific settings.
- Incomplete Anki duplicate checks stop protected writes. The open Add menu follows duplicate state changes while keeping its prepared request and selected attachments.
- The release workflow checks all packaged APKs for oversized DEX methods before publishing. Regression tests cover the backup, Anki, menu, and DEX changes.
- Follow-up 3-round review of the last 24 hours on `main` fixed: grey `.action-add.unavailable` and disabled Add-menu primary button styling, `markNotes()` preserving `data-note-preparing` and already-added entries without leaving `duplicate_checking` stuck on cancellation, `PopupNotes.refreshActions()` reporting missing AnkiDroid/permission and clearing stale `NotConfigured` cache, `DECK_ROOT` empty-deck handling in `AnkiNotes`/`AnkiDroid`, backup section checkbox and narrowed-section exclusion/resurrection consistency, early `BackupArchive.readHead()` format validation, `BubbleMenu` `colorBackgroundFloating` `ColorStateList` resolution, `BubbleSettingsScreen` empty/resume hidden-app count, `DictionaryCatalog` ID deduplication, `TesseractOcrEngine` bitmap cleanup on error, `OverlayController` job cancellations, Italian `overlay_anki_no_fields` typo, and `check-dex-method-sizes.py` root-DEX and corrupt-input handling. Verified with JVM unit tests, debug lint, release vital lint, 334 JS page tests, and Python DEX tests.

## Performance audit fixes (2026-12-24)

- Replaced per-language preference collectors for local audio URLs and dictionary sort choices. The catalog and import tasks use keyed lazy rows, and Bubble settings read the hidden app count off the UI thread.
- Reduced drag, popup, and WebView work. Cache compiled lookup patterns, reuse the aimed text transformation, and preprocess Tesseract images with a row buffer.
- Passed JVM and page tests, the debug APK DEX limit, and targeted API 30 checks. The [audit verification](notes/performance-audit-2026-12-24.md#code-verification-on-main-at-6329d3f89) records the disposition of each finding and the remaining profiling.

## Camera history and settings copy (2026-12-22)

- Fixed reopening the already current saved photo from the live camera. History retains a completed selection until the route can return its result to Camera.
- Review also fixed lost closure after saving camera history limits and incoming images landing behind a restored Camera child screen.
- Verified ARM64 Dev APK from 94dd40e3 with R8 and diagnostics. Package com.vpr.screenlate.debug, version 1.2.0-94dd40e3-min, size 36105869 bytes, SHA-256 9FC277C8852A09BA725C26DE22D5307120C093FEC18272D8F1572AC08D90ABD1. The signature matches the previous Dev APK and ZIP alignment passed. APK and mappings are stored under testdata/local-research/builds.
- Updated 16 verified settings and guide keys across all 27 locales. Checked XML and placeholders. Full Gradle verification and 330 page tests passed. The isolated API 30 shared-image navigation test passed. The revised history navigation instrumented test was assembled.


## Minified Dev delivery for the resilience review (2026-12-21)

- Built from commit `1cc6b8b49` using the existing ARM64 Dev profile with diagnostics. R8 and `:app:assembleRelease` succeeded.
- The APK is `testdata/local-research/builds/screenlate-dev-1cc6b8b4-min.apk`, package `com.vpr.screenlate.debug`, version `1.2.0-1cc6b8b4-min` (10200). APK signature v2 matches the preceding Dev delivery. ZIP alignment passed.
- Size is 36122845 bytes. SHA-256 is A8AA5E892F6536AB7004DB100776B482A2E7BCFCB99BD9AB9F4ADFF5823587FC. R8 mappings are saved alongside the APK.

## Edge-case & resilience FMEA audit (`features/ai-integration`, 2026-12-21)

- **Consolidated adversarial review complete.** Reviewed the six batches against `c21f79c9b`, corrected verified regressions, and repeated the review. The final pass found no new serious defects in the diff. The [findings register](notes/resilience-audit-findings.md#consolidated-review-against-c21f79c9b) records the fixes.
- Full Gradle verification passed, including debug assembly, JVM tests, debug lint, Android test APK assembly, convention tests, and `:app:lintVitalRelease`. Page tests passed 330/330. On the API 30 emulator, one MNN corrupt-model test and 20 WebView recovery and crop editor tests passed. Release installer process-death recovery was checked by session-state tests and code review.

- **Batch 5 + Batch 6 implemented (`11 items`: 1 P0 + 10 P1 — all 44 P0/P1 audit items now Done):**
  - **Batch 5 (Anki, Word Audio, Crop & Sentence Audio UX):** Cancellation/timeout reset + stale engine shutdown and stale `OnInitListener` guard in `AndroidSpeechOutput` (`D5-4`), transient `AnkiStatus.NoAnswer` (uncached in `AnkiStatusCache`) and retryable `AddResult.Failed` on empty `fields()`+`models()` / `decks()` in `AnkiNotes` (`D5-2`), corrupt `collections.json` reset in `OfflineAudioCollections.load()` (`D5-3`), bounded `1 MiB` / `512 KiB` HTTP reads in `AudioFinder.fetch()` and `Translator.successBody()` (`D5-5`), `CropPlacement.forViewport()` scaling screenshots that overflow rotated/split-screen viewports in `CropEditor` (`D5-8`), delegating `{sentence-translation}` directly to `SentenceTranslation.translateForAnki()` in `PopupNotes` (`D5-10`), per-`PcmCoordinatorFailure` localized Toasts via `RecordingFailureTracker` in `OverlayController` (`D8-1`), exact digital-silence detection (`isDigitalSilence`) in `PcmAudioEncoder`/`AudioExporter`/`SentenceRecorder`/`WaveformSummary` with blocked-capture warning in `AudioEditorController` (`D8-2`), and `CaptureException.AudioPermissionBlocked` with Toast, App Settings notification, and `SentenceRecordingCard` inline recovery banner (`D8-3`). Added 10 localized strings in `overlay` and 1 in `app` across all 27 locales.
  - **Batch 6 (App UI Flows: Camera & Self-Update):** `UnsavedPhotoDialog` confirmation on `camera_new_photo` with `CameraViewModel.newPhoto(saveCurrent = true)` and defensive `closingAsks` guard in `capture()` (`D7-1`), and persisted `PendingUpdate(release, sessionId)` in `UpdateSettingsRepository` with cold-start restoration, `onInstallStatus()` fallback, and confirmation notification in `AppUpdates` (`D9-2`).
  - **Verification:** `./gradlew.bat :core:anki:testDebugUnitTest :core:translate:testDebugUnitTest :core:media:testDebugUnitTest :overlay:testDebugUnitTest :app:testDebugUnitTest :core:anki:lintDebug :core:translate:lintDebug :core:media:lintDebug :overlay:lintDebug :app:lintDebug --max-workers=2` -> `BUILD SUCCESSFUL` (all unit tests including `TranslationsTest` across all 27 locales and all new regression tests passed; 0 lint errors). The consolidated review and its verification are recorded above.
- **Batch 3 + Batch 4 implemented (`17 items`: 3 P0 + 14 P1):**
  - **Batch 3 (OCR Native, Accessibility Text & Overlay Capture):** Null-tensor guards in `mnn_network.cpp` (`nativeLoad`, `nativeRun`, `nativeTrim`, `nativeOutputShape`, `nativeMemory`, `nativeRelease`) throwing `IllegalStateException` instead of SIGSEGV (`D3-1`), monotonic `InstalledOcrModel.generation` + deferred old-dir deletion across active holds in `OcrModelStore` and cache keys in `PaddleOcrEngine`/`TesseractOcrEngine` (`D3-2`), empty/HTML/>4 MiB response validation in `LensOcrEngine` + `NET_CAPABILITY_VALIDATED` check in `NetworkStatus` (`D3-3`), `SmallTextMode.ALWAYS` band guard on failed scans and null layout in `OverlayController` (`D3-4`), `MediaProjectionHolder.invalidateIfMatches` on `LegacyMediaProjectionCapturer` failures (`D3-5`), `TextSelectionOverlay` Share dismissing before `onShare` (`D3-6`), `cancelPendingSingleTap()` on drag/menu/detach/closeScan (`D3-7`), `runCatching` + `try/finally` window/receiver teardown in `OverlayController`/`PopupController`/`TextSelectionOverlay`/`BubbleMenu` (`D3-11`), `AccessibilityReadBudget` (1500 ms / 1500 nodes / 200 text nodes / cancellation) + 2 s `withTimeoutOrNull` in `AccessibilityText`/`OverlayController` (`D3-12`), and `reconcileLookupSource()` replay after deferred capture / gallery / note preparation retirement (`D10-2`).
  - **Batch 4 (WebView, Search, Popup & AI Resilience):** Guarded `LookupPage.createWebView()`/`prepare()` + `webViewAvailable` with throttled Toast fallback in `OverlayController` and scrollable retry fallback card in `SearchScreen` (`D4-2`, adding 2 localized strings across all 27 `overlay` locales), `ProviderException` fail-closed handling in `KeystoreAiSecretStore` (`D6-1`), `View.GONE` + pointer-consuming `EmptySearch()` + `currentPage() != null` callback guards in `SearchScreen` (`D4-1`), `onRendererRecreated()` + `rendererEpoch` re-render in `LookupPage`/`SearchScreen` (`D4-3`), `noteWait` guard on `openAddMenu` + `dismissPrepared()` in `popup.js` + `PendingNoteController` choice timeout (`D4-8`), Forced Offline Mode blocking external `http:`/`https:` requests in `LookupPage.PageClient` (`D4-10`), and synchronous `AiPanelRunner` tracking for `onAiRun()`/`onAiCancel()` (`D6-2`).
  - **Verification:** `npm --prefix scripts/page-tests test` (`330/330` passed, `0` failed); `./gradlew.bat :core:ocr:testDebugUnitTest :core:ai:testDebugUnitTest :overlay:testDebugUnitTest :app:testDebugUnitTest :core:ocr:lintDebug :core:ai:lintDebug :overlay:lintDebug :app:lintDebug :core:ocr-mnn:compileDebugAndroidTestKotlin --max-workers=2` -> `BUILD SUCCESSFUL` (all unit tests including `TranslationsTest` across all 27 locales and all new regression tests passed; 0 lint errors). Consolidated code review deferred until all 6 batches complete.
- **Batch 1 + Batch 2 + D1/D2 P2 implemented (`24 items`: 3 P0 + 13 P1 + 8 P2):**
  - **Batch 1 (Backup, Languages & Storage Hygiene):** Two-phase atomic `BackupManager.restoreFrom()` (`D1-1`), active-import confirmation dialog + `DictionaryRepository.updateStates()` mutex serialization (`D1-3`), separated `BackupChoice.selectedLanguages()` vs `chosenLanguages()` so restoring Slovak/Galician/Afrikaans does not enable/overwrite Czech/Spanish/Dutch (`D10-4`), terminal `.partial`/`.state` cleanup + startup orphan sweep + `Dismiss` button in `OfflineAudioWorker`/`OfflineAudioWork`/`OfflineAudioCard` (`D10-3`), startup sweeps for `.restore-*`/`.new`/`.old` OCR model staging and `cacheDir/backup-fonts-*` (`D1-2`), offline gating in `LanguageSetupViewModel`/`LanguageSetupScreen` (`D1-4`), and offline-audio lifecycle/cancellation/leftovers in `LanguageFiles`/`OfflineAudioCard` (`D10-1`). Added 6 new UI strings across all 27 locales (`app`).
  - **Batch 2 (Dictionary Engine, Lookup & Download Resilience):** Pure-Kotlin ReDoS circuit-breaker + 256-char input cap + bounded 4-thread pool/semaphore in `TextReplacements` (`D2-2`), single-language `DictionariesViewModel.remoteCss(shown)` (`D2-1`), immediate `ENOSPC`/`EDQUOT` detection + partial cleanup throwing `NotEnoughSpaceException` (`D2-3`), bounded ZIP reads in `ArchiveTitles`/`TagBanks`/`archive_split.cpp` (`D2-4`), `KEY_ROUTE`/`KEY_EXPECTED_SHA256`/`KEY_EXPECTED_SIZE`/`KEY_ALLOW_ROUTE_FALLBACK` preserved in `DictionaryImports.RESUME_KEYS` (`D2-5`), repair route-fallback unlocking (`D2-6`), per-dictionary `try/catch` in `jni_bridge.cpp` `load()` (`D2-8`), live `isOffline` check inside `ResumableDownload` + cancelling active network downloads when Forced Offline Mode turns on (`D2-9`), and HTML captive-portal rejection + `ORIGINAL` corrupt-archive mirror fallback (`D2-10`).
  - **D1/D2 P2 Watchlist:** `NonCancellable` around `LanguageSetupViewModel.confirm()` (`D1-5`) and `YomitanImportViewModel.apply()` (`D1-6`), 256 KiB cap on imported `customPopupCss` (`D1-7`), `SettingsReset` awaiting `BackupManager.awaitIdle()` (`D1-8`), per-task-ID `HomeViewModel.downloading` tracking (`D1-9`), bounded `BackupArchive` JSON reads (`D1-10`), atomic temp-and-rename `TranscriptionTags.Builder.write()` (`D2-7`), and negative-offset + per-index `runCatching` guards in `ReadingIndex`/`DictionaryLookup` (`D2-11`).
  - **Verification:** `./gradlew.bat :core:ocr:testDebugUnitTest :dictionary:api:testDebugUnitTest :dictionary:engine-hoshidicts:testDebugUnitTest :app:testDebugUnitTest :core:ocr:lintDebug :dictionary:api:lintDebug :dictionary:engine-hoshidicts:lintDebug :app:lintDebug` -> `BUILD SUCCESSFUL` (all unit tests including `TranslationsTest` across all 27 locales and all new regression tests passed; 0 lint errors). Consolidated code review deferred until all 6 batches complete.
- Completed the full read-only two-wave + D2/D3 top-up FMEA audit (`ai/plans/2026-12-07-edge-cases-and-resilience-audit.md`) against `features/ai-integration` (`c21f79c9b`) across all 10 functional domains (68 code-verified candidates screened by independent Skeptic-Realist passes and designed by Solution Architect passes).
- **Verified totals:** **7 P0** (non-atomic backup restore wiping Keystore AI keys before archive completion, Android ICU ReDoS wedging `regexExecutor`, unchecked null MNN tensors SIGSEGV loop, unguarded `WebView(context)` crash during System WebView update, TTS 5 s timeout bricking `AndroidSpeechOutput`, uncaught Keystore2 `ProviderException` crash loop in `KeystoreAiSecretStore`, and permanent non-evictable multi-GB `.partial` leak in `noBackupFilesDir/audio-downloads/`), **37 P1**, **21 P2 Watchlist**, and **3 Rejected (`INTENTIONAL`)**.
- Recorded the complete living register (with fix status tracking and 6 consolidated implementation batches) in `ai/notes/resilience-audit-findings.md`, linked from `ai/backlog.md` §3.3 and `AGENTS.md`. Ready for batched implementation in clean session(s) followed by one consolidated code review over the diff.

## Clipboard paste focus crash (2026-12-21)

- On Android 17, the Dev build could crash during window focus dispatch as soon as Paste was tapped, including with an empty clipboard. The app resumed with a newly created bubble after the process restart.
- The clipboard probe now posts its focus signal to the main queue and uses ordinary window removal. The previous probe resumed the reader inline and detached from inside the system focus callback. The regression failed before the fix and passed afterward on API 30. All 428 overlay unit tests and 22 device tests for focus, crop and picker behavior passed. Physical verification of image and empty-clipboard paste remains pending (ANK56).
- The older picker log recorded a timeout waiting for the host to take focus. The photo-picker-to-Files fallback applies once the host is ready. Both missing-host and picker-launch failures restore the attachment controls. API 30 covered silent launch failure, fallback, and cancellation. The reported device has yet to confirm gallery recovery. The picker host now starts selection after its resume callback without waiting for window focus. A device-test case makes the host window non-focusable and asserts that launch and fallback still run. The updated code was built and its focused device tests passed. Picker diagnostics record host request, attachment and readiness, system picker and Files launch, and the result without logging the selected URI or its contents.
- Verified Dev APK from 71330d5a on the AI integration branch: testdata/local-research/builds/screenlate-dev-71330d5a-min.apk, version 1.2.0-71330d5a-min, package com.vpr.screenlate.debug, ARM64. The APK passed signature and alignment checks and uses the same certificate as 6e9d2f9e. SHA-256: 75CB3DEA2C717EA9D163E075AD1987E5A82A5746AE00F4128FA9EF46F070E771.
- API 30 emulator: ClipboardFocusDeviceTest and ImagePickerDeviceTest passed (3 tests). The run covered paste window cleanup after focus dispatch, the gallery host without window focus, picker launch failure, fallback, and cancellation. Physical checks on the two reported devices remain pending.


## AI integration (`features/ai-integration`, 2026-12-20)

- **External translator apps & uninstalled external app warnings (`a9929489`, 2026-12-21):**
  - Added curated external translator app support (`ExternalTranslatorApps`: `DeepL`, `Papago`, `Yandex Translate`, auto-detected when installed and supporting `ACTION_PROCESS_TEXT` / `ACTION_SEND`, using live `PackageManager` icons and localized names with zero bundled third-party icons) in Settings → Translation (`translation_external_app`, covered by `SettingsSection.TRANSLATION` reset and `BackupSection.TRANSLATION`) and the popup `文A` hold menu (keeping the standard `文A` icon in the popup header).
  - Enforced mutual exclusion between selecting an external translator app for single-tap translation and **Use AI for default translation**; launching an external translator docks cleanly without resuming paused video (`dock(resumeVideo = false)`) and clears JS loading state (`Popup.clearTranslation`); Anki `{sentence-translation}` never invokes external translator apps and continues using built-in services or AI; Offline mode continues hiding `文A`.
  - Added uninstalled external app handling across all surfaces: `AiExternalHandoff.isAppInstalled` with stale icon-cache eviction in both `:overlay` and `:app`, red **Not installed** labels in Settings → AI and Settings → Translation (refreshed on resume), automatic filtering of scenarios targeting uninstalled external apps in `.ai-menu` (refreshed on scan start), graceful fallback to built-in translation cascade if the chosen external translator was removed, and Home `ProblemsCard` alerts (`HomeProblem.MissingExternalAiApps` for actively used apps, `HomeProblem.MissingExternalTranslator`) linking directly to Settings → AI / Translation across all 27 locales.
  - **Verification (`a9929489`):**
    - Host: `npm --prefix scripts/page-tests test` (`328/328` passed, `0` failed); `./gradlew.bat assembleDebug testDebugUnitTest lintDebug assembleDebugAndroidTest :build-logic:convention:test :app:lintVitalRelease` (`BUILD SUCCESSFUL` in `3m 23s`, `1,535` tasks, `0` lint errors).
    - API 30 emulator (`Screenlate_API30_x86`, headless, no LM Studio, AnkiWeb untouched): `AiPopupDeviceTest` (`OK (4 tests)`, `3.38 s`), `AiSettingsDeviceTest` (`OK (6 tests)`, `11.02 s`), covering `AI18` and `AI01`–`AI17`; test/debug APKs uninstalled and AVD powered off (`adb devices` empty).
  - **Verified Dev APK (`a9929489`):** `testdata/local-research/builds/screenlate-dev-a9929489-min.apk`, version `1.2.0-a9929489-min` (`10200`), package `com.vpr.screenlate.debug` (`Screenlate Dev`), ARM64 (`arm64-v8a`), R8-minified, `application-debuggable` with diagnostics enabled, `35,979,329` bytes. Signature (v2, matching previous Dev signer `3d48893b...7c3d22`) and `zipalign -c 4` verified; R8 mapping saved alongside. SHA-256: `8FC7485D970B6C547DA8522454B05C7AE148A1FFDCCE20B56A9A9407DF1CCF8C`.

- **External AI app handoff, prompt copy, OCR badges & Tips guide (`00be09ef`, 2026-12-21):**
  - Added user-selected installed Android apps via `<queries>` (`ACTION_PROCESS_TEXT` / `ACTION_SEND` `text/plain` + all launcher apps with copy-and-open fallback), per-app delivery modes (`Auto`, `Process text`, `Share`, `Copy & open`), `System share sheet`, and `Copy prompt` as global default or per-scenario targets (`AiTargetRef`, `AiExternalHandoff`, `AiExternalAppPicker`, `AiSettingsScreen`, `AiScenarioEditorScreen`) — works with 0 API profiles and in Offline Mode, never enters automatic translation or Anki auto-translation, and renders real installed app icons in Settings, Scenario Editor, and `.ai-menu`.
  - Added hidden long-press-to-copy-prompt on any scenario row in `.ai-menu` (with 8 px scroll-drag guard), compact tinted popup header OCR source icon badges (`.engine-badge`: chip, dashed draft chip + spinner, cloud, framed `T`) with localized tap tooltips, refinement wait lock (`noteWait`) dimming/disabling `#ai-action` and `#translate`, and updated `TipsScreen` guide with AI actions (linking to `AiRoute`), Recognition source badges + 4-icon legend, and expanded popup icon list across all 27 locales (`app` + `overlay`).
  - Completed 3 rounds of adversarial code review covering spend/redirect/secret invariants, external handoff docking and `AUTO` fallback, XML delimiter stripping on literal OCR text, e-ink dashed draft badge preservation, and dialog scrolling (`0` CRITICAL / `0` HIGH remaining).
  - **Verification (`00be09ef`):**
    - Host: `npm --prefix scripts/page-tests test` (`327/327` passed, `0` failed); `./gradlew.bat assembleDebug testDebugUnitTest lintDebug assembleDebugAndroidTest :build-logic:convention:test :app:lintVitalRelease` (`BUILD SUCCESSFUL` in `3m 32s`, `1,539` tasks, `0` failures/errors, `0` lint errors).
    - API 30 emulator (`Screenlate_API30_x86`, local loopback mock servers, no LM Studio, AnkiWeb untouched): `KeystoreAiSecretStoreDeviceTest` (`OK (2 tests)`, `0.559 s`), `AiPopupDeviceTest` (`OK (3 tests)`, `2.853 s`), `AiSettingsDeviceTest` (`OK (5 tests)`, `9.809 s`), covering `AI01`–`AI12` and `AI15`–`AI17`; visually inspected Settings → AI, app picker, external app list with real icons, Scenario Editor target picker, and Tips & gestures; test APKs uninstalled and AVD powered off (`adb devices` empty).
  - **Verified Dev APK (`00be09ef`):** `testdata/local-research/builds/screenlate-dev-00be09ef-min.apk`, version `1.2.0-00be09ef-min` (`10200`), package `com.vpr.screenlate.debug` (`Screenlate Dev`), ARM64 (`arm64-v8a`), R8-minified, `application-debuggable` with diagnostics enabled, `35,932,353` bytes. Signature (v2, matching previous Dev signer `3d48893b...7c3d22`) and `zipalign -c 4` verified; R8 mappings (`mapping.txt` + `mapping.prt`) saved alongside. SHA-256: `7ABDD6FE69D86AB9B530B5392535FF320E6064BE27B4A281A3F55F02140450CC`.

- On December 21, the `94099ab40` debug APK passed a live API 30 smoke test against local LM Studio with `google/gemma-3n-e4b`. Both keyless adapters, the popup explanation and Markdown list, translation and cache reuse, and Forced Offline Mode passed. The [run log](test-model.md#2026-12-21-live-ai-smoke-test-with-lm-studio) records the measurements and Windows memory incidents.

- Implemented API-backed AI integration per [2026-12-20-ai-integration.md](plans/2026-12-20-ai-integration.md) (`D1`–`D19`) with zero new third-party dependencies:
  - **`:core:ai`:** Connection profiles and cloud/local presets (`AiPresets`), built-in & custom scenarios (`AiBuiltInPrompts`), DataStore persistence (`AiSettingsRepository`), Android Keystore AES-256-GCM secret store (`KeystoreAiSecretStore` in `noBackupFilesDir/ai_secrets.bin`), single-pass placeholder renderer (`AiPromptRenderer`), OpenAI-compatible and Anthropic-compatible wire adapters (`OpenAiChatAdapter`, `AnthropicMessagesAdapter`), redirect/HTTP/LAN safety policy (`AiHttpPolicy` with `retryOnConnectionFailure(false)`, 3-hop bounded redirects refusing `https -> http` downgrades, cross-origin credential stripping, per-hop LAN permission check, pre-header key validation, and cancellable 2 MiB response ceiling), bounded RAM-only cache (`AiResponseCache`, 50 entries, 1-hour TTL, 512 KiB cap), and single outbound gateway with in-flight deduplication (`AiService`).
  - **`:app` & 27 locales:** Settings → AI screen (`AiSettingsScreen`, `AiSettingsViewModel`), scenario editor with cursor-position variable insertion and live prompt preview (`AiScenarioEditorScreen`), cross-links from Translation and Popup settings, `BackupSection.AI` (exporting/restoring profiles & prompts while strictly excluding API keys and clearing Keystore/cache on restore), `SettingsSection.AI` reset, and localized strings across all 27 locales (`app` + `overlay`, passing `TranslationsTest`).
  - **`:core:translate` & `:overlay`:** Opt-in AI-first popup translation with fallback to free translators (never free → AI and never AI → AI profile), separate opt-in Anki AI translation with configurable timeout (15 s default) and `PopupTranslationSession` reuse (0 extra HTTP calls when popup translation is visible; long-press `➕` suspends on attachment choice before firing translation), popup `#ai-action` scenario menu (`#ai-menu`), bottom `#ai-panel` (copy, cancel, regenerate bypassing cache, retry, truncation notice, scroll preservation), and zero-`innerHTML` DOM Markdown renderer (`ai-markdown.js`).
- Completed 4 rounds of independent adversarial code review verifying zero unintended/duplicate AI calls and zero API-key/screen-text leaks across logs, WebView, DataStore, and backups (`0` CRITICAL / `0` HIGH remaining).
- **Verification:**
  - Host: `npm --prefix scripts/page-tests test` (`323/323` passed, `0` failed); `./gradlew.bat assembleDebug testDebugUnitTest lintDebug assembleDebugAndroidTest :build-logic:convention:test :app:lintVitalRelease` (`BUILD SUCCESSFUL` in `3m 20s`, `1,535` tasks; `2,761` JVM tests passed, `4` skipped, `0` failures/errors, `0` lint errors).
  - API 30 emulator (`Screenlate_API30_x86`, local loopback mock servers, no paid API calls, AnkiWeb untouched): `KeystoreAiSecretStoreDeviceTest` (`OK (2 tests)`, `0.197 s`), `AiPopupDeviceTest` (`OK (2 tests)`, `1.617 s`), `AiSettingsDeviceTest` (`OK (3 tests)`, `8.186 s`), covering `AI01`–`AI12`; test APKs uninstalled and AVD powered off (`adb devices` empty). Live cloud provider smoke tests, Android 17 `ACCESS_LOCAL_NETWORK` system prompt, and physical device visual acceptance remain tracked in `AI13`–`AI14` ([test-model.md](test-model.md)).

## Anki write indicator and bubble language handoff (`codex/sentence-audio-recording`, 2026-12-20)

- The popup marks an outstanding write by language, headword, reading and sentence. It restores the ring after a redraw, docking or rescan of the same context. After ten seconds the ring clears and a new manual save is possible while the old reply is still outstanding. There is no automatic replay. New scans apply their own duplicate checks.
- Selecting a bubble language makes it available to the next scan immediately, before the asynchronous preference write. Requests from a stale or mismatched lookup cannot submit to the previous language's profile. An unconfigured Russian profile has no Japanese fallback.
- All 680 Anki and overlay JVM tests and 308 page tests passed, with zero overlay lint errors. API 30 WebView verification covered the mismatched-language request, a different sentence, returning to the original sentence after scan closure, deadline and manual retry.

## Anki write confirmation deadline (`codex/sentence-audio-recording`, 2026-12-20)

- After 10 seconds from the AnkiDroid write attempt, the popup clears the busy button and explains that confirmation is still pending. Lookups continue. A shared write guard prevents another submission until the provider returns. The existing note ID and popup state follow the actual late result, with a confirmation message after a delayed success.
- All 680 Anki and overlay JVM tests passed, with zero overlay lint errors. On API 30 the WebView test held a fake provider response, observed the busy button reset, attempted to submit again and verified only one write.

## Audio capture startup and Anki attachment review (`codex/sentence-audio-recording`, 2026-12-20)

- Capture consent distinguishes a missing host, launch rejection and a response deadline from user cancellation. A stalled platform input start releases the pending start for retry and closes the late input. A missing attachment startup reply restores lookup controls, and an explicitly requested recording that expired before preparation is reported.
- AnkiDroid audio transport owns a separate staged file until its provider call returns. The caller can stop waiting before note submission and retry a sentence audio transfer without retrying a card mutation. A refused pronunciation is reported and preserves its previous field on update. Pronunciation downloads publish complete cache files atomically.
- All 869 JVM tests in `overlay`, `core:anki` and `core:media` passed. Overlay lint reported zero errors. Emulator verification covered capture permission and projection reuse on API 29 and 30, four Opus export checks on API 30, and two localized AnkiDroid 2.25.3 round trips in a fresh API 29 test collection (byte equality, native decoding, playback, omission, replacement and retry after media refusal).

## Anki image attachment recovery and review (`codex/sentence-audio-recording`, 2026-12-20)

- Empty clipboard paste explains how to retry and keeps the floating bar or crop editor. Gallery cancellation retains the same crop session. The picker temporarily conceals the underlying lookup and checks the foreground again before restoring it, including after a display resize.
- Clipboard and Gallery reads have startup-independent completion deadlines and can retry when a provider remains blocked. An unreadable preview returns to the original screenshot or capture bar. Missing screenshot callbacks return a capture error and release late image resources. Search launch errors keep the capture bar available and display feedback.
- An optional picture that AnkiDroid refuses is reported and an existing picture field stays intact on update. All 672 JVM tests in `overlay` and `core:anki` passed, overlay lint reported zero errors, and all 21 isolated device tests passed on API 30. The final review pass found no further confirmed defects. The affected phone remains pending.
- Built `testdata/local-research/builds/screenlate-dev-b4247a7c-min.apk`, version `1.2.0-b4247a7c-min` (10200), from `b4247a7c`. The 35,220,613-byte ARM64 Dev package is R8-minified, has diagnostics enabled, matches the previous Dev signer, and passed ZIP alignment and resource checks. SHA-256 `D98EAA7910BE37B13824E271615FCDFE8521EE6C83C40C97108D799CC3ED7B85`. The matching R8 partitioned mapping is saved alongside it.

## Floating Anki capture bar gallery report (`codex/sentence-audio-recording`, 2026-12-19)

- A user reported that tapping Gallery on the floating capture bar closes the bar without showing the photo chooser. The bar is intentionally removed before the launch. If the picker reports cancellation, note preparation requests the bar again. The crop editor uses the same overlay picker, while Camera import uses the AndroidX photo picker contract.
- Launch the photo picker once the internal activity has window focus. If a picker fails to start, try Files with `ACTION_OPEN_DOCUMENT`, `CATEGORY_OPENABLE`, and `image/*`. If neither picker opens or the internal activity never gains focus, restore the note's controls and report the launch failure. Startup deadlines leave an open picker available until the user finishes.
- All 414 overlay JVM tests pass and overlay lint reports zero errors. Both instrumented tests pass on API 30 and 37. They cover a silently dropped host launch, a retry that opens the real picker and waits for Back without imposing a selection deadline, and a silently dropped Files launch. On API 37 the launch-failure test also checks that a silently dropped Photo Picker launch attempts Files. End-to-end overlay UI acceptance and verification on the affected phone are pending.
- Built `testdata/local-research/builds/screenlate-dev-6134c0fc-min.apk` from `6134c0fc` with diagnostics enabled, R8, and ARM64 packaging. Version `1.2.0-6134c0fc-min` (10200), 35,206,589 bytes. The package and signing certificate match the previous Dev APK, ZIP alignment passed, and the new picker error resource is present. SHA-256 `875D3A92A6C1E73DD172A5482847ECCF7EFEE0EF31913C6DE6A8B4D82F0373B3`. The current R8 partitioned mapping is saved alongside the APK.

## Latest saved Anki note and large text (`codex/sentence-audio-recording`, 2026-12-17)

- The bubble opens the latest successful addition or update across languages. On API 30, the local collection contained the two fixtures from the preceding acceptance run. Updating the earlier note replaced the stored ID, and the bubble opened its card in AnkiDroid 2.25.3. The JVM test covers updating from a different lookup language.
- At 200% system font, the bubble menu scaled and wrapped around its trailing action, and the audio guide showed its full two-line title with explanatory text visible below the shorter page 7 illustration. At 320 dp, the Add menu showed the scroll cue until the final action was visible. The older emulator WebView needed individual CSS offsets for the cue. Font and display settings were restored.
- The affected Anki and overlay JVM suites and all 307 page tests passed.
- Built and verified the signed, aligned R8 ARM64 Dev APK from `8eb4279c` at `testdata/local-research/builds/screenlate-dev-8eb4279c-min.apk`. Version `1.2.0-8eb4279c-min`, 35,202,037 bytes. SHA-256 `3B86B3ACBA5294CFBD819F1E8D8D0FCEB0A9684F41A790353AADED2A66CFBEC7`.

## Last Anki note and system text size acceptance (`codex/sentence-audio-recording`, 2026-12-16)

- API 30 with local, unsynced AnkiDroid 2.25.3. Added two fixture notes through Screenlate, updated the first, and verified the stored ID still referred to the second. The actual bubble menu opened the second note and displayed its card. The default deck filter initially hid a note in another deck, and All decks revealed it.
- Two review rounds led to reading the current ID when the menu item is tapped and directing the deep link to the package that owns the provider. The JVM regression updates a note in a different Screenlate language and checks the previous creation's shared ID.
- Checked system text at 130% and 200% and the Add menu at 320 dp. The bubble menu labels stayed the same size, the Add menu needed scrolling at 320 dp, the top audio guide title truncated, and its illustration occupied most of page 7 before scrolling. Device font and display settings were restored. Typography changes await the owner's decision.

## Popup help and Anki shortcuts (`codex/sentence-audio-recording`, 2026-12-16)

- Added attachment field setup links to the Add menu, a persistent last-created Anki note shortcut in the bubble menu, clearer duplicate icons and guide entries, and hold hints for popup icons without menus. Added the Yomitan explanation to Tips & gestures and the import card. Short Auto previews play the whole selection when the output fits five seconds.
- JVM regressions cover note creation versus update and cancellation after the provider inserts the note. All 306 page tests passed. API 30 smoke checks covered duplicate icons, the disclosure list, and opening the Yomitan dialog from both locations. The AnkiDroid browser can still keep a different deck selected. A new external-collection round trip was not run.
- Built and verified the signed, aligned R8 ARM64 Dev APK from `aaeae278` at `testdata/local-research/builds/screenlate-dev-aaeae278-min.apk`, version `1.2.0-aaeae278-min`, 35,201,633 bytes. SHA-256 `8F7B599DE75F5F4B1D9B72903224387F40DD4CE1A9CCB742CE88E34AC6E194F8`. The R8 mapping is alongside it.

## Sentence audio guide animation refresh (`codex/sentence-audio-recording`, 2026-12-16)

- Revised the guide's waveform, cut display and touch gestures. Page 7 demonstrates the additional controls in sequence. Page 8 shows the recording stop action, with a short retained-audio tip in all 27 locales.
- Three review rounds verified against the live editor's implementation. Confirmed and fixed aim alignment, centered pinch zoom, RTL fine controls, Original transport timing, and the Urdu menu reference. No major findings remained. Debug assembly, app unit tests and Android lint passed. API 30 screenshots covered the animated sequence before the final targeted corrections, with the final code checked by the closure review.
- Follow-up editor UX shipped with inward resize arrows, a viewport extension after Refresh, a stronger scroll cue, a two-handle fine-tune button, and a visible silence result. Signed and aligned R8 ARM64 Dev APK `testdata/local-research/builds/screenlate-dev-87bf4f4a-min.apk`, SHA-256 `9CB0A2ABB8AFA54A8A3B9751F102F6AE2C4421642F6F90D350295ADDF9498E33`. The API 30 touch test reached the new control assertions, then failed on the later speed-restart assertion with a false restart flag. Final checks in the three themes and a device speed check were left for manual acceptance.

## RTL, vertical text, e-ink, and Catalan device follow-up (`codex/sentence-audio-recording`, 2026-12-15)

- API 30 emulator checks covered RTL word selection and sweeping in a Hebrew edit field, e-ink outlines and previews, vertical Japanese column order and handle dragging, and the Catalan flag picker in English and Russian. The Russian accessibility label was checked in the UI hierarchy. The vertical overlay passed an instrumented test with known OCR boxes. A separate live scan exposed the built-in recognizer's existing vertical-text accuracy limit.
- Fixed blank App Text characters appearing as selectable boxes and explicit line breaks truncating the single-line preview. Copied text retains line breaks. The model regression, the new overlay device test, and the full Gradle gate passed at `827ba292`. See [test model](test-model.md#2026-12-15-rtl-vertical-text-e-ink-and-catalan-flag-follow-up).
- Rebuilt the development-signed, R8-minified ARM64 APK `testdata/local-research/builds/screenlate-dev-827ba292-min.apk`, version `1.2.0-827ba292-min`, 35,146,055 bytes. Signature and zip alignment verified. SHA-256 `93BD274F83E900B22E60FC4BE17F7DFCCC40D8094B4C93C979B54E1A545C79D3`. Preserved `screenlate-dev-827ba292-min.mapping.prt` alongside it.

## Bubble aim, on-screen selection, and Anki export controls (`codex/sentence-audio-recording`, 2026-12-15)

- Implemented the [plan](plans/2026-12-15-bubble-aim-anki-export-and-flags.md). The bubble has a third aim position and a configurable double-tap cycle. The bubble menu opens character-level selection over live scans and saved camera photos. Subdivision flag names are localized in all 27 interface locales.
- Anki export can color Japanese pitch patterns and Chinese and Cantonese syllables. Collection duplicate prevention and overwrite can be limited to the destination deck. A dashed book identifies matches confined to other decks. Duplicate checks query both HTML representations when the first field contains a colored marker.
- Four code-review rounds checked the plan and project standards. Confirmed fixes cover foreground dismissal, late OCR messages, selection on App Text and cropped photos, short lines and mixed writing directions, handle reach, readable e-ink highlights, and duplicate matches across HTML variants. The closure review found no remaining critical or major issue.
- Verification at `3dce722a`: all 299 page-script tests passed; the full Gradle gate passed, including debug assembly, unit tests, debug lint, instrumentation APK assembly, convention tests and release vital lint. Three instrumented tests passed on a new local AnkiDroid collection with no account, including an addition to the target deck and exact first-field lookup across both HTML variants.
- API 30 emulator smoke with the debug variant covered the three aim options and minimum two checked chips, reticle position below the bubble, word taps, a diagonal drag and handle crossover on an imported photo, toolbar relocation, Copy, Share, Back and foreground dismissal. Remaining device cases, including visual Catalan flag labels and the RTL, vertical and e-ink matrix, are tracked in the [test model](test-model.md).
- R8-minified, development-signed ARM64 package `com.vpr.screenlate.debug`, version `1.2.0-3dce722a-min`: `testdata/local-research/builds/screenlate-dev-3dce722a-min.apk` (35,145,631 bytes). APK SHA-256 `227B613C95739AA33BB4140B22FE26C22AE1DCF553561D164B639069F31A0145`. Signature and zip alignment verified. R8 mapping is `screenlate-dev-3dce722a-min.mapping.prt` in the same directory.

## Multi-round sentence audio code review and playback bug fixes (`codex/sentence-audio-recording`, 2026-12-15)

- Conducted three adversarial review rounds across the full sentence audio pipeline (including recent silence-refinement, phase-aligned crossfading, fine-boundary controls, autofocus zoom, auto-preview, bubble guide, and auto-pause commits), reproducing and fixing the intermittent Play button failure reported during trim-handle editing:
  - **Audio editor JS/HTML/CSS & controller (`audio-editor.js`, `audio-editor.css`, `popup.html`, `AudioEditorController.kt`, `AudioEditorOperation.kt`):** Rounded frame coordinates on boundary/cut-edge drags, waveform tap-to-seek, and playhead input so `state.b` never holds a fractional remainder below `Math.round(state.b)` that prevented replaying after completion; reset cursor to `a` on Play when inside a trailing cut in `Result` mode and check `send()` return values; added `window` `pointerup`/`pointercancel`/`blur` and `finishWrapTouch` fallback cleanup for `#sl-playhead`, boundary/cut drags, and holds; committed active nudge/step holds on interruption, guarded `setSilenceProposals` against stale results during drags/holds, cleared `state.playing` optimistically on `edit`, filtered out-of-selection cuts from `#sl-target-menu` and clamped partially outside cut nudges without backward jumps, deferred `reportPreferredSize()` during drags/holds and removed it from `updateCursor()`, replaced `inset:` shorthand for older Android WebViews, applied RTL `dir` to `#sl-editor-pill`/`#sl-dialog-layer` plus ARIA roles, prevented `−0:00.0`, chained `nudgeSettings`/`silenceSettings` persistence with `UNDISPATCHED` + `NonCancellable`, read fresh settings on editor open, used `roundToLong()` for `minPauseSeconds`, synced `AudioEditorOperation.wantsPlayback` via single-delivery `finished()`, and validated `play`/`pause` bounds and `OPENING` phase.
  - **Media & capture (`AndroidAudioTrackSink.kt`, `AudioSplicePlan.kt`, `AudioPreviewPlayer.kt`, `PcmHistory.kt`, `PcmStorageCoordinator.kt`, `AudioRecordSource.kt`, `ScanAudioTimeline.kt`, `SentenceRecorder.kt`, `SilenceDetector.kt`, `SonicTimeStretcher.kt`, `RecordingSettingsRepository.kt`):** Made `PlaybackHeadTracker` ignore small backward HAL jitter while handling 32-bit wrap; preserved phase alignment when `AudioSplicePlan.slice()` trims left seams and re-resolved NCC when trimming right seams; aligned `normalize = false` `Result` preview with full-edit splice plans, guarded snapshot/stream closing, passed monotonic `lastHead` to `mapSourceFrame`, and cleared stale `latestProgress` before completion; closed `RandomAccessFile` on `seek()` failure; drained accepted blocks and closed the 288 KiB `PcmBlockQueue` pool on capture failures in `PcmStorageCoordinator.fail()`, added backoff on repeated zero reads, validated `AudioRecordSource` timestamps and stopped-state reads; returned `null` source from `ScanAudioTimeline.prepareEditor()` when empty; prevented duplicate/spurious `onStopped` in `SentenceRecorder`, preserved `normalize = null` in `seekPreview()`, redacted log exceptions, validated non-negative silence parameters, preserved `SonicTimeStretcher.flush()` fallback sample, and guarded `RecordingSettingsRepository` against type-mismatched restored keys.
  - **Anki, overlay & settings (`AnkiDroid.kt`, `SentenceAudioStaging.kt`, `TtsWorkspace.kt`, `AnkiNotes.kt`, `PopupController.kt`, `BubbleMenu.kt`, `OverlayController.kt`, `OverlayIntents.kt`, `SentenceAudioGuideActivity.kt`, `MediaProjectionService.kt`, `NotificationAccess.kt`, `ScreenlateNotificationListenerService.kt`, `VideoAutoPauseCard.kt`, `SentenceRecordingCard.kt`, `SettingsReset.kt`):** Recreated evicted cache staging directories in `SentenceAudioStaging`/`TtsWorkspace` without Main-thread `mkdirs()`; skipped false `{sentence-audio}` preservation/toast on empty existing fields; prevented `PopupController.hide()`/`detach()` from re-activating `outsideCatcher` or recursively firing `dismissFromOutside()` when closing an active editor, stopped pill drags from pinning restored editor bounds, and clamped collapsed pill bounds; replaced `BubbleMenu` trailing-action row with an RTL-safe `ViewGroup` (`onMeasure`/`onLayout`) and vertically scrollable item list; fixed guide Activity flags/`onNewIntent`, bubble docking on first-start guide, duplicate `?` icon, `readAppTextOnly` context release, `SettingsReset` clearing `onboarding_sentence_audio_seen`, `VideoAutoPauseCard` only enabling auto-pause when settings open, scrollable dialogs, `NotificationAccess` `SecurityException` fallback, `ScreenlateNotificationListenerService.onDestroy`, and `MediaProjectionService` idle `stopSelf`.
- **Verification:**
  - `npm --prefix scripts/page-tests test`: `294/294` passed (including new fractional-handle replay, trailing-cut Play, playhead `window` `pointerup`, hold-interruption Undo, silence-hold race, and RTL tests).
  - `./gradlew.bat assembleDebug testDebugUnitTest lintDebug assembleDebugAndroidTest :build-logic:convention:test :app:lintVitalRelease`: `BUILD SUCCESSFUL` (1,415 tasks, all unit tests and release vital lint clean).

## Seamless silence cuts and phase-aligned splice crossfading (`codex/sentence-audio-recording`, 2026-12-15)

- Implemented owner-approved silence detection precision and cut-splicing improvements in `core:media`, plus docs and plan changelog (`ai/plans/2026-12-15-seamless-silence-cuts.md`, `ai/plans/2026-11-19-sentence-audio-recording.md`, `docs/architecture.md`):
  - **Fine pause-edge refinement & digital-silence zero margin (`SilenceDetector.kt`, `PcmHistory.kt`, `SentenceRecorder.kt`):** Added `PcmHistory.Snapshot.openStream(subRange)` / `readBytes(subRange)` for bounded edge-only reads within an existing pinned snapshot. `SilenceDetector` now keeps its 50 ms coarse pass (within the existing 296 KiB RAM ceiling), includes a `−2 * window` candidate slack so pauses just above `minSilenceMillis` are not lost across window edges, refines pause and leading-quiet edges using 5 ms windows (2 ms hop) plus exact near-zero sample trimming, and automatically applies `0 ms` edge padding to hard digital silence (paused video playback, interior RMS ≤ 0.0005 / −66 dBFS) while preserving the configured edge padding (`150 ms` default) for ambient pauses.
  - **Phase-aligned raised-cosine crossfading across preview, normalization, and export (`AudioSplicePlan.kt`, `AudioEditInputStream.kt`, `AudioPreviewPlayer.kt`, `AudioExporter.kt`, `SentenceRecorder.kt`):** Added `AudioSplicePlan` resolving a 16 ms raised-cosine (Hann) overlap-add crossfade with 2-stage coarse/fine normalized cross-correlation phase alignment (up to 10 ms lag, skipping quiet edges below RMS 0.005 and safely clamping or disabling seams on short fragments < 4 ms). Unified `AudioPreviewPlayer` (`Result` mode, including bounded `endFrame` auto-preview via `AudioSplicePlan.slice`), `AudioNormalizer`, and `AudioExporter` onto `AudioEditInputStream` with the exact same resolved `AudioSplicePlan`, guaranteeing bit-for-bit agreement between preview and exported Opus while keeping `Original` preview raw PCM.
- **Verification:**
  - Host: `./gradlew.bat assembleDebug testDebugUnitTest lintDebug assembleDebugAndroidTest :build-logic:convention:test :app:lintVitalRelease` -> `BUILD SUCCESSFUL` (`2,645` passed, `4` skipped, `0` failed, `0` errors; `core:media` `181/181`, including new `AudioSplicePlanTest`, expanded `SilenceDetectorTest`, `AudioEditInputStreamTest`, `AudioPreviewPlayerTest`, and `PcmHistoryTest`).
  - Page scripts: `npm --prefix scripts/page-tests test` -> `289/289` passed.
  - API 30 emulator (`emulator-5562`, x86): `AudioExporterDeviceTest` (`decodedHeadMiddleAndTailFollowSeveralCuts`, `decodedSplicedCutExportPreservesDurationAndSeamlessTone`, `decodedSpeedClipsScaleDurationAndPreserveTone`) -> `OK (3 tests)` (`4.691 s`); `com.vpr.screenlate.core.media.test` uninstalled.

## Sentence audio fine boundary controls, autofocus zoom & contextual auto-preview (`codex/sentence-audio-recording`, 2026-12-15)

- Implemented owner-approved precision editing UX in the sentence audio editor across `core:media`, `overlay`, all 27 `overlay` locales, `docs/usage.md`, `docs/architecture.md`, `ai/test-model.md` (`REC84`–`REC88`), and `ai/plans/2026-11-19-sentence-audio-recording.md`:
  - **Collapsible fine-tuning card (`.sl-nudge-panel`) & persistence:** Toggled via `#sl-action-fine-tune` grouped cleanly at the end of `.sl-range-summary`; persists `sentence_audio_fine_controls_open` (default `false`) and `sentence_audio_nudge_step_millis` (`20/50/100/200/500/1000 ms`, default `100 ms`) in `RecordingSettingsRepository` via sequence-neutral `nudgeSettings` commands (covered by `BackupSection.AUDIO`, never marks `dirty`).
  - **Direct boundary nudging & target switcher:** Separate `Start` / `End` arrow pairs (`direction: ltr` invariant) with single-tap and hold-to-repeat (`380 ms` delay / `110 ms` interval, 1 Undo per gesture), 8% edge-margin auto-pan preserving zoom, sub-second timestamps (`Start`/`End`/`To card`/cut chips: 1 decimal for `≥ 0.1 s`, 2 decimals for `< 0.1 s`), and custom overlay-safe `#sl-target-menu` switching across `Clip`, applied cuts, and drafts with accent vs red color coding.
  - **Autofocus zoom (`#sl-action-fit-selection`):** Placed beside `[🔍−][🔍+]` in `.sl-zoom-controls`; solves piecewise-linear `buildTimelineMap` via 24-step binary search to frame the active target (`Clip` or active `Cut`/`Draft`) to ~80% of waveform width (~12.5% target padding each side) across collapsed seams while respecting the `1 s` min-zoom floor and source bounds without marking `dirty`.
  - **Contextual auto-preview:** Per-session opt-in toggle (`Auto`, always resets to OFF on `open()`) that triggers after `220 ms` debounce following button nudge release or manual handle drag release when moved. `Result` mode measures effective kept audio skipping cuts (3.0 s from Start, 1.5 s before End, 1.0 s + 1.0 s around applied or transient draft cut splices via `previewExclusions` without mutating committed `operation.edit`); `Original` mode plays linear windows. `AudioPreviewPlayer` supports bounded `endFrame` playback while computing normalization gain over full `edit.kept`.
- **Verification:**
  - `npm --prefix scripts/page-tests test`: `289/289` passed (including new `audio-editor-nudge.test.mjs` and Android 7 WebView syntax baseline).
  - `./gradlew.bat testDebugUnitTest lintDebug :overlay:assembleDebugAndroidTest :core:media:assembleDebugAndroidTest :build-logic:convention:test` and `:app:lintVitalRelease`: `BUILD SUCCESSFUL` (including `TranslationsTest` across all 27 locales, `RecordingSettingsRepositoryTest`, `AudioPreviewPlayerTest`, and `AudioEditorOperationTest`).
  - API 30 emulator (`Screenlate_API30_x86`): `AudioEditorTouchTest` (`3/3`), `AudioEditorResizeTest` (`1/1`), `AudioEditorDeviceTest` (`4/4`): `OK (8 tests)` (`48.603 s`), with live visual inspection of collapsed/expanded 360 dp, cut target red theme, 320 dp, and compact landscape screenshots; uninstalled `com.vpr.screenlate.overlay.test`.

## Backup, Search and Languages UX and video auto-pause access (2026-12-15)

- Grouped create and restore under Screenlate backup, clarified the Yomitan pickers, and added bounded format detection with redirects that reuse the selected document. Added backup and Yomitan tips, Anki help entry points, and alphabetical field markers with a separate dictionary marker group.
- Search has a session-only language picker and uses its selected language for lookup and settings shortcuts. Languages has per-language Dictionaries shortcuts and inline flag pickers, with 24 additional drawable assets from the pinned circle-flags source. Updated all 27 locales and the usage and device test documents.
- Video auto-pause refreshes notification-listener access in both settings cards. The warning and recovery button update on revocation and regrant. The controller checks access again before automatic resume. Android's active media sessions API requires notification-listener access for Screenlate to control another app's player.
- Android 11 emulator evidence covers Screenlate restore to Yomitan settings and collection import to Screenlate restore, the Search language choice surviving tab changes independently of the active language, choosing Canada for English, and the notification access prompt and live warning on revocation and regrant. A foreground fixture player paused and resumed with recording off, kept playing on pull-out without notification access, and paused again after access returned. The revoke-before-resume regression failed on the old controller and passes with the new check.
- `assembleDebug testDebugUnitTest lintDebug assembleDebugAndroidTest` passed. JVM results total 2,623 passed and four skipped. Updated older recording and playback test fixtures to use the current audio repository and collection constructors.

## Add menu redesign, deferred/alternative note images, draggable audio pill & marker cleanup (2026-12-14)

- Implemented the approved plan across `overlay`, `core:anki`, `app`, all 27 locales, and `docs/usage.md`:
  - **Redesigned `➕` long-press menu (Variant C):** Replaced the old silent 2-option hold-to-toggle and multi-row duplicate list in `popup.js`/`popup.css` with one-off toggle chips (`Picture`, `Audio`), an explicit `Save as default` button (muted/disabled until changed; persists per-language `AnkiSettings.screenshotByDefault` and global `RecordingSettings.defaultEditor` via `LookupPage.NoteActions.onSaveNoteDefaults` / `PopupNotes.onSaveNoteDefaults` / `AnkiNotes.setScreenshotByDefault`), and clear action buttons (`Add`, or `Update note` / `Add as new` / `Open in AnkiDroid` / `Add anyway`).
  - **Alternative image sources & deferred screenshots:** Added `ImagePickerActivity` (transparent trampoline Activity using `ACTION_PICK_IMAGES` / `ACTION_GET_CONTENT` and copying to a private temp file while URI grants are active), `NoteImageSources` (`FileNoteImage` with EXIF orientation + `NOTE_MAX_PIXELS` cropping, and focus-aware Android 10+ `readClipboardImage` with MIME/bounds validation and `SecurityException` handling; clipboard UI hidden on API < 29), `CropEditor.CropResult` + compact single-row alternative source toolbar (`Find image`, `Another screen`, `Gallery`, `Clipboard`) with `RememberControl` restricted to original scan screenshots, and draggable `FloatingCaptureBar` (tap-to-copy word label, `Capture`, quick `Clipboard`/`Gallery`, `✕` menu with `Add without picture` / `Back to original screenshot` / `Cancel note`, conceal-before-capture, and orientation re-clamping), wired through `NoteImageHost` in `PopupNotes` and `OverlayController`.
  - **Draggable collapsed audio editor pill:** Attached touch-slop pointer dragging to `#sl-editor-pill` in `audio-editor.js` / `audio-editor.css` so dragging moves the pill via `drag` IPC without expanding it.
  - **Anki marker picker cleanup:** Removed `{url}`, `{url-plain}`, and `{clipboard-image}` from `FieldTemplate.markersFor` (kept in `FieldTemplate.isKnown` via `LEGACY_MARKERS`), stripped `{url}`/`{url-plain}` and mapped `{clipboard-image}` → `{screenshot}` on Yomitan import (`YomitanSettings.kt`), auto-migrated saved `{clipboard-image}` templates in `AnkiSettingsRepository`, and removed the old blind `readClipboardImage` path from `PopupNotes.kt`.
- **Verification:**
  - `npm --prefix scripts/page-tests test`: `281/281` passed (including new Variant C menu tests, collapsed pill drag test, and Android 7 WebView syntax baseline).
  - `./gradlew :core:anki:testDebugUnitTest :overlay:testDebugUnitTest :app:testDebugUnitTest :overlay:lintDebug` and `:app:lintVitalRelease`: `BUILD SUCCESSFUL`.
  - Live Android 11 emulator (`Screenlate_API30_glide`) visual verification of the redesigned `➕` menu (capsule chips + outlined `Save as default` button), compact 1-row `CropEditor` source toolbar, draggable `FloatingCaptureBar`, and `✕` exit menu.
  - Multi-round adversarial subagent code review resolved all CRITICAL and HIGH findings.

## Sentence audio guide Dev build (2026-12-08)

- Built `testdata/local-research/builds/screenlate-dev-21947ed7-min.apk` from `21947ed7`. R8-minified, ARM64-only, debug-signed, diagnostics enabled, package `com.vpr.screenlate.debug`, version `1.2.0-21947ed7-min`, 34,197,011 bytes. Mapping: `screenlate-dev-21947ed7-min.mapping.prt`.
- Verified the app and guide activity metadata, ZIP alignment, and the same signer as the previous Dev build. APK SHA-256 `717fabf3594f8cf55129664ade356c126cfd8f50ab70f004d2b107fc9f1435a0`.
- Standard release vital lint and all 637 Anki and overlay JVM tests passed on the build source.

## Sentence audio guide and Anki field checks (2026-12-08)

- Implemented the [animated sentence audio guide](plans/2026-12-08-sentence-audio-guide.md) on `codex/sentence-audio-recording`. It opens once after a successful start from Audio or the bubble, and can be reopened from Audio and Hidden features. Eight pages cover setup, capture, Add, video continuation, Refresh, cutting, saving and recovery in 27 locales.
- Recording start requires the active Anki setup for the initiating language. Setup links open Anki for that language. Running capture can be stopped after a language switch. The popup and Anki settings now gate screenshot actions and defaults on the active template marker.
- Debug assembly and lint pass, along with 1,123 JVM tests across the four affected modules and all 280 popup page tests. The guide resources have matching keys and format arguments in all 27 locales.
- Verified all eight pages and swipe and button navigation on an isolated Android 10 x86_64 emulator at 320 dp. The guide opened from Audio and Tips & gestures. Done and the standalone activity's Skip returned to Audio. With no configured Anki field, the recording switch was disabled and the setup link opened Anki. Automatic opening through successful capture and the paused-video note export remain device acceptance items. See REC67–REC70 in the [test model](test-model.md#rec-sentence-audio-recording).

## Playback speed and cut editor review (2026-12-08)

- Reviewed speed and editor changes from `b82162529` through the two feature commits. Fixed Refresh races, stable drag coordinates, pinch cancellation, seam taps, draft preservation, and right-to-left speed labels.
- Rebased `codex/sentence-audio-recording` onto `origin/main` at `9e93334b`. Preserved both locale additions and reconciled the pronunciation lookup fixture with the incoming API. The post-rebase review also closed a Refresh race affecting edit, preview and save commands.
- Built `testdata/local-research/builds/screenlate-dev-a61de263-min.apk` from `a61de263`. R8-minified, ARM64-only, debug-signed, diagnostics enabled, package `com.vpr.screenlate.debug`, version `1.2.0-a61de263-min`, 34,015,011 bytes. APK SHA-256 `68bcb85849999c0f07a250be12246daa343d4a6ede5d9e688028e22f42c68d18`. The mapping is `screenlate-dev-a61de263-min.mapping.prt`.
- All 278 page tests passed after the final review fixes. Verified the package metadata, development signer, zip alignment, and packaged audio-editor assets.
- Debug assembly, debug test APK assembly, convention tests, debug lint, and release vital lint passed. JVM results total 2,618 passed and four skipped. The API 30 codec fixture decoded the 0.5× and 2× exports with the expected duration and pitch.
- Follow-up at `4378796b`: Result collapses all applied exclusions, including short cuts along trim boundaries. Short seams use half the corresponding linear width up to the existing width cap. All 279 page tests passed. [GitHub Actions run 47992178465](https://github.com/v1p3rrr/screenlate/actions/runs/47992178465) passed on this commit, including the debug build, unit tests, lint, test APK assembly, and page tests.
- Built `testdata/local-research/builds/screenlate-dev-4378796b-min.apk`, 34,015,115 bytes. Verified the development signer, ARM64 ABI, zip alignment, and packaged audio-editor assets. APK SHA-256 `69c0d03962d5349c3d839876adc865ecea59c7b16bfcbacf3bfd1631fab33806`. The mapping is `screenlate-dev-4378796b-min.mapping.prt`.

## Two-stage cuts, zoom preservation, > 2 s seam collapsing & pinch (`codex/sentence-audio-recording`, 2026-12-08)

- Implemented owner-requested audio-editor waveform and cutting UX refinements (`overlay`, all 27 locales, `docs/usage.md`, `docs/architecture.md`, `ai/test-model.md`, and the `2026-11-19` plan changelog):
  - Preserved zoom and viewport across `Cut`, `Find silence`, `Apply`, and cut selection (panning off-screen cuts only).
  - Unified `Cut` and `Find silence` into a two-stage editable draft workflow (`suggestions` + `#sl-suggestions` `[Apply]`/`[Dismiss]`) with `< 0.1 s` internal gap auto-merging on `Apply` and handle release.
  - Collapsed committed `> 2 s` exclusions into `~26 px` interactive `.sl-cut-seam` buttons (`#sl-cut-seams`) in `Result` mode via piecewise-linear `buildTimelineMap`, keeping handles, playhead, overview viewport, `segments` waveform requests (capped at 32 with `AudioEditorController.parseWaveformSegments`/`allocateSegmentBuckets`/`buildWaveformJson`), and `Result <-> Original` midpoint anchoring accurate.
  - Added smooth midpoint-anchored two-finger pinch (`TouchEvent`/`PointerEvent` down to `1 s` min floor while preserving 1-finger vertical scroll) with unconditional 2-finger rollback of active `#sl-start`/`#sl-end`/`cutEdge`/`#sl-playhead` drags (sending `seek` back if playing) and no spurious `Undo`/`dirty`.
  - Resolved all adversarial review findings (fractional left-edge anchor rounding, `points` multi-touch/cancel cleanup, 32-segment fallback & early cancellation, symmetric 24 px pinch min distance, linear `state.width` retention across seams/`Original`, mixed draft label, `initialSequence` preservation, and `AudioEditorWaveformSegmentsTest`).
- **Verification on `codex/sentence-audio-recording`:**
  - Host: `npm --prefix scripts/page-tests test` (`269/269`), `./gradlew.bat assembleDebug testDebugUnitTest lintDebug assembleDebugAndroidTest :build-logic:convention:test :app:lintVitalRelease --max-workers=2 --console=plain` (`BUILD SUCCESSFUL` in `4m 25s`; `2,551` passed, `4` skipped, `0` failures/errors; `overlay` `389`).
  - API 30 emulator (`Screenlate_API30_x86`): `AudioEditorTouchTest` (`2/2`), `AudioEditorResizeTest` (`1/1`), `AudioEditorDeviceTest` (`4/4`): `OK (7 tests)` (`38.669 s`, visual verification of collapsed seam & two-stage draft screenshots); uninstalled `com.vpr.screenlate.overlay.test` and powered off emulator (`adb devices` empty).

## Sentence audio playback & export speed (`codex/sentence-audio-recording`, 2026-12-07)

- Implemented speed control (`0.5×`, `0.75×`, `1×` default, `1.25×`, `1.5×`, `1.75×`, `2×`, `2.5×`) across sentence-audio preview playback and Anki `.ogg` Opus export (`PlaybackSpeeds`, `SonicTimeStretcher` Apache-2.0 attribution added to `NOTICE`, `AudioPreviewPlayer`, `PcmAudioEncoder`, `AudioExporter`, `SentenceRecorder`, `AudioEditorOperation`, `AudioExportPreparation`, `AudioEditorController`, `popup.html`/`audio-editor.css`/`audio-editor.js`, all 27 `strings.xml` locales, plus `docs/architecture.md`, `docs/usage.md`, and the `2026-11-19` plan changelog).
- Behavior follows owner-confirmed decisions: resets to `1×` on every editor open (preserved across `Retry`), placed as a custom `#sl-action-speed` dropdown button + `#sl-speed-menu` listbox in `.sl-edit-tools` (safe inside `AccessibilityService` overlays and Chromium 69 WebViews), `Original` always stays at `1×`, `Result` preview and exported `.ogg` apply pitch-preserving Sonic time-stretching + post-stretch normalization, `To card` displays speed-scaled duration (`seconds / speed`), and speed changes never trigger the dirty discard dialog.
- Completed two independent adversarial code-review passes (`0` remaining Critical/High issues) and fixed all findings (`SonicTimeStretcher` hysteresis & buffer guards, paused `seek` speed retention, backdrop `click` vs `pointerdown` ghost-click prevention, Chromium 69 positioning, concurrent `refresh`/`seek` completion sync, `#sl-speed-label` `5ch` stability, and `AudioEditorTouchTest` synchronization).
- **Verification on `codex/sentence-audio-recording`:**
  - Host: `npm --prefix scripts/page-tests test` (`264/264`), `./gradlew.bat assembleDebug testDebugUnitTest lintDebug assembleDebugAndroidTest :build-logic:convention:test :app:lintVitalRelease --max-workers=2` (`BUILD SUCCESSFUL` in `4m 23s`; root debug JVM totals `2,547` passed, `4` skipped, `0` failures/errors across `app` 315, `build-logic/convention` 12, `core:anki` 232, `core:common` 642 [3 skipped], `core:media` 164, `core:ocr` 217, `core:photos` 117, `core:translate` 48, `dictionary:api` 388 [1 skipped], `dictionary:engine-hoshidicts` 27, `overlay` 385).
  - API 30 emulator (`Screenlate_API30_x86`): `AudioExporterDeviceTest` (`OK (5 tests)`, `146.339 s`: 4 executed incl. decoded `0.5×`/`2.0×` frequency + duration checks, plus 1 `assumeTrue`-gated long test) and `AudioEditorTouchTest`, `AudioEditorResizeTest`, `AudioEditorDeviceTest` (`OK (6 tests)`, `34.974 s`, with visual inspection of `#sl-speed-menu`); both test APKs uninstalled and AVD powered off (`adb devices` verified empty).

## Full sentence audio branch review (2026-12-06)

- Reviewed `codex/sentence-audio-recording` from `51d044ad` through the editor and video auto-pause changes. Repeated the independent standards and specification reviews after fixing confirmed defects. The final review found no open critical items.
- A failed or cancelled start keeps the stopped scan's audio. Revoking capture during startup cancels the startup, and fully closing the overlay releases the legacy projection. Notifications follow the actual recorder state. Changing history length updates the rolling PCM buffer while a scan keeps its original limits. Android 11 now uses its longer screenshot retry interval.
- Late OCR and dictionary navigation leave the active editor usable. Stale Add requests cannot pick up a newer word's sentence or screenshot area. The attachment menu applies the selected combination explicitly, and the duplicate warning uses the actual Anki field overwrite rules. Stopped or changed player sessions cannot auto-resume, and a restored auto-resume opt-out survives re-enabling auto-pause.
- Full Gradle checks pass with 2,535 JVM tests passed and four skipped. All 260 page tests pass. Android 10 and 11 emulator evidence, including the split touch run, is recorded in [the test model](test-model.md#full-sentence-audio-branch-review--2026-12-06).
- Physical routes, audibility, interruptions, desktop Anki, and endurance remain open in [the backlog](backlog.md#21-sentence-audio--video-auto-pause-physical-testing-current-branch).

## Audio editor oscillation fix, Undo wrap alignment & multi-round review (`codex/sentence-audio-recording`, 2026-12-05)

- Fixed post-`4c393333` regressions and completed two independent adversarial code reviews (`0` remaining Critical/High issues) in `b28acf72`:
  - **Window oscillation:** Replaced viewport-height `@media (max-height: ...)` feedback rules with host-driven `.sl-short-window` / `.sl-tiny-window` classes via `LookupPage.setAudioEditorHostBounds` (`data-editor-host-bounds="true"`), added monotonic `editorLayoutGeneration` tokens in `PopupController.kt` + `AudioEditorCommand` + `audio-editor.js`, and settled `awaitingHostResize` against host target dp dimensions so stale out-of-phase `fit` IPC messages are dropped.
  - **Wrapped Undo alignment & one-row portrait tools:** Removed `sl-push` from `#sl-action-undo` in `popup.html`, replaced `@supports (gap)` with universal negative-margin flex wrap spacing in `audio-editor.css`, and tuned compact spacing so Russian `[Вырезать] [Найти тишину] [⚙️] [↩️]` stays on one row in `360 dp` portrait while any narrower wrap aligns from the start edge.
  - **Adversarial review fixes (10 findings from pass 1 + 2 hygiene items from pass 2):** Allowed `'settings'` in `duplicateKeep` `openingAllowed`; added `roundedOutputFrames()` check + Kotlin empty-output phase recovery; persisted `editorBoundsBeforeCollapse` across drag + collapse + relayout; uncollapsed collapsed editor before showing dirty-discard Back modal; added `OverlayController.dock(resumeVideo = false)` on all 7 external navigation sites so video auto-pause does not resume behind Settings/Anki/browser; guarded `PopupController.enterAudioEditor()` cleanly for non-interactive/hidden-attached windows while keeping headless unattached test fixtures working (and resetting editor state in `detach()`); guarded `openEditor() == null` cancellation; added RTL layout support + LTR waveform lock; reset `showTooltip()` inline position before measuring `offsetWidth`; handled `lostpointercapture`, modal `Escape`, and `pointercancel`; removed shadowed JS size-measurement duplicates.
- **Verification on `b28acf72` (`codex/sentence-audio-recording`):**
  - Host: `assembleDebug`, `testDebugUnitTest`, `lintDebug`, `assembleDebugAndroidTest`, `:build-logic:convention:test`, `:app:lintVitalRelease` (`BUILD SUCCESSFUL` in `3m 32s`, `1412` actionable tasks; total `2533` unit tests: `app` 315, `build-logic/convention` 12, `core:anki` 231, `core:common` 645 [3 skipped], `core:media` 152, `core:ocr` 217, `core:photos` 117, `core:translate` 48, `dictionary:api` 389 [1 skipped], `dictionary:engine-hoshidicts` 27, `overlay` 380; `0` failures/errors, `4` skipped), and `npm --prefix scripts/page-tests test` (`260/260`).
  - API 30 emulator (`Screenlate_API30_x86`): combined `am instrument` across `AudioEditorTouchTest`, `AudioEditorResizeTest`, and `AudioEditorDeviceTest` passed `6/6` (`37.138 s`); test package uninstalled and AVD powered off (`adb devices` verified clean).
- **Minified ARM64 Dev APK (`testdata/local-research/builds/dev-release-b28acf72.gradle`, `"-Pscreenlate.diagnostics=true"`):** `testdata/local-research/builds/screenlate-dev-b28acf72-min.apk`, `33,814,111` bytes, `com.vpr.screenlate.debug`, `Screenlate Dev`, `1.2.0-b28acf72-min` (`arm64-v8a`, `application-debuggable`, diagnostics enabled), signer SHA-256 `3d48893b7563cfa738335edcd9bcd0f148e4d76ef4086511b6eefb2d4e7c3d22`, APK SHA-256 `7640DE81E7104144FFE372781A82ED1FED73A0F2E4EB576260AA5326EB2792DE`, R8 mapping `testdata/local-research/builds/screenlate-dev-b28acf72-min.mapping.txt`.

## Hosting, private archive and offline word audio discovery (2026-12-05)

- Reviewed backlog items 4.1, 4.2 and 1.1.2 against the language plan and the hosting, archive and audio-source notes. The project already publishes 12 PaddleOCR archives. Dictionary ZIP imports and revision checks already exist, and a fallback host needs to cover both its archive and update index.
- Compared the private archive manifest with the bundled catalog on local `main` (`51d044ad`). The manifest has no matching path for 335 of 788 downloadable dictionary or frequency-source files and 305 of 713 update indexes. These are path counts before checking file contents, alternate paths, current upstream revisions or OCR models. The archive refresh script is present and defaults to `languages/main`.
- The first public release will include approved Screenlate conversions and priority mirrors such as Jiten. The source setting above downloads defaults to original first with Screenlate fallback. The second mode serves mirrored files from Screenlate and uses the original for files with no mirror.
- The owner confirmed both audio installation paths. Personal imports copy the selected file to app-private storage and get a visible marker. Downloaded packs get a manual update check. [Audio research](notes/audio-pack-research.md) found an indexed `android.db` export and dated upstream snapshots. The in-memory query check passed. A real export and Android playback have not been tested.
- The owner wants to start with the private archive. The [coverage audit](notes/dictionary-archive.md#coverage-audit-2026-12-05) verified the local hashes of all 1,083 existing entries and found 89 of 138 current OCR download paths absent from the model manifest. No files were downloaded or pruned.
- The owner chose shared public hosting and prefers a free option. Start with GitHub and Hugging Face, then choose from full mobile transfers and resume checks, including access from Russia. [Hosting research](notes/hosting-provider-research.md) distinguishes site availability from archive delivery.
- [Dictionary repair research](notes/dictionary-engine.md#installed-file-integrity-and-repair-2026-12-05) found that the current repair scan can miss a partially populated directory. The plan includes a dedicated manual integrity action.
- The owner included the Home warning as a separate task in the download and offline audio plan. The warning reads process-local failures from real audio requests. A successful test clears the corresponding failure. The rule for displaying recent errors remains open. [Audio source notes](notes/audio-sources.md#home-warning-for-network-audio)
- Expanded the [implementation plan](plans/2026-12-05-download-hosting-and-offline-audio.md) on 2026-12-06. It now covers the archive refresh, hosting pilot, app download routing, offline audio, dictionary integrity and Home audio warning with dependencies and acceptance checks. Implementation awaits owner review.
- Verified the current dictionary flow in source. A manually imported ZIP with a usable Yomitan update index can update through that index. A matching catalog entry with its own update index can offer to replace a copy that cannot update itself. Without either source the user can reimport a file. The registry records whether a dictionary is bundled and does not record manual ZIP provenance separately.

## Adaptive audio editor sizing & trimmed waveform frame (`codex/sentence-audio-recording`, 2026-12-05)

- Committed owner-requested follow-up refinements in `4c393333`:
  - Restored portrait compact height ceiling from `60%` back to `55%` in `PopupPlacement.audioEditorSize`.
  - Shortened `.sl-wave` / `drawWave` (`h = 94`, CSS `.sl-wave-wrap`/`.sl-wave`: `112/94 px`, `88/70 px` at `421–520 px` for `:not(.sl-expanded)`, `64/46 px` at `<= 420 px`) so the bordered waveform ends symmetrically with `.sl-boundary` (`top: 4 px; bottom: 22 px`), removing empty slack inside `.sl-wave` while keeping the playhead dot directly below the frame.
  - Replaced fixed editor height with adaptive content-fit sizing (`fit` command -> `PopupPlacement.fitAudioEditor` / `PopupController.fitAudioEditor`) up to each mode's height ceiling (`55%`/`88%` portrait, `90%`/`95%` landscape) in both compact and expanded states, and added locale-adaptive width sizing in compact landscape within `[max(50% screen, 95% maxWidth), min(72% screen, 135% maxWidth)]` (keeping `fit`/`expand`/`collapse`/`drag` sequence-neutral so edit/preview ACKs are never dropped).
- **Verification on `codex/sentence-audio-recording` (`4c393333`):**
  - Host: `assembleDebug`, `testDebugUnitTest` (`app` 315, `build-logic/convention` 12, `core:anki` 231, `core:common` 645 [3 skipped], `core:media` 152, `core:ocr` 217, `core:photos` 117, `core:translate` 48, `dictionary:api` 389 [1 skipped], `dictionary:engine-hoshidicts` 27, `overlay` 380; 0 failures/errors), `lintDebug`, `assembleDebugAndroidTest`, `:app:lintVitalRelease` (`BUILD SUCCESSFUL` in 3m 43s), and `npm --prefix scripts/page-tests test` (`257/257`).
  - API 30 emulator (`Screenlate_API30_x86`): `AudioEditorTouchTest` (`1/1`, `10.229 s` on final CSS via `am instrument`) passed and screenshots (`touch-compact.png`, `touch-compact-scroll.png`, `touch-expanded.png`, `touch-landscape-compact.png`) were visually inspected; `AudioEditorResizeTest` (`1/1`) and `AudioEditorDeviceTest` (`4/4`) passed (`22.744 s`) prior to the final `@media (min-height: 421px)` specificity fix; test package uninstalled and AVD powered off.
- **Minified ARM64 Dev APK (`testdata/local-research/builds/dev-release-4c393333.gradle`, `"-Pscreenlate.diagnostics=true"`):** `testdata/local-research/builds/screenlate-dev-4c393333-min.apk`, `33,810,847` bytes, `com.vpr.screenlate.debug`, `Screenlate Dev`, `1.2.0-4c393333-min` (`arm64-v8a`, `application-debuggable`, diagnostics enabled), signer SHA-256 `3d48893b7563cfa738335edcd9bcd0f148e4d76ef4086511b6eefb2d4e7c3d22`, APK SHA-256 `0545846F7EE407FCA49D85B3B14023B31D7D54D739A12809794A8A7A6A460561`, R8 mapping `testdata/local-research/builds/screenlate-dev-4c393333-min.mapping.txt`.

## Merged `exp/video-auto-pause` + audio editor UI & scrollability fixes (`codex/sentence-audio-recording`, 2026-12-05)

- Fast-forward merged `exp/video-auto-pause` (`e476684e`) into `codex/sentence-audio-recording` (`5cbd6e7a` -> `e476684e`), then committed UI/UX and test fixes in `e4f0cb59`:
  - Auto-dismissing (`3500 ms`) and tap-dismissible `.sl-toast` for refresh (`data.refresh`) and oversized-packet notifications while keeping fatal `data.error` persistent.
  - Increased portrait compact editor height to `60%` (`PopupPlacement.audioEditorSize`), removed the `<details>` disclosure wrapper so Cut / Find silence / Silence parameters / Undo live directly in `.sl-editor-body`, compacted pinned bottom rows with a top border separating `.sl-controls-row`, added permanent draggable `.sl-scrollbar` + `.sl-scroll-hint`, thinned `.sl-boundary` (`14 px`) and `.sl-cut-edge` (`11 px`) visual handles with ~44 px hit targets preserved via `::after`, and added 450 ms long-press tooltips (`#sl-tooltip`) on all `.sl-icon` buttons (including `aria-disabled="true"` Undo) plus a dedicated `audio_editor_silence_params` label across all 27 locales.
  - Fixed `AudioEditorResizeTest` (`additions == 1` when `hideOnOutsideTap == false`) and `AudioEditorDeviceTest` (`QuietThenSpeechSource` real-time pacing against `origin` so `PcmStorageCoordinator`'s `SUSPEND_GAP_NANOS` gate does not seal before speech).
- **Verification on `codex/sentence-audio-recording` (`e4f0cb59`):**
  - Host: `assembleDebug`, `testDebugUnitTest` (`app` 315, `build-logic/convention` 12, `core:anki` 231, `core:common` 645 [3 skipped], `core:media` 152, `core:ocr` 217, `core:photos` 117, `core:translate` 48, `dictionary:api` 389 [1 skipped], `dictionary:engine-hoshidicts` 27, `overlay` 379; 0 failures/errors), `lintDebug`, `assembleDebugAndroidTest`, `:app:lintVitalRelease` (`BUILD SUCCESSFUL` in 1m 59s), and `npm --prefix scripts/page-tests test` (`256/256`).
  - API 30 emulator (`Screenlate_API30_x86`): `AudioEditorTouchTest` (`1/1`, `10.202 s`), `AudioEditorResizeTest` (`1/1`, `0.597 s`), `AudioEditorDeviceTest` (`4/4`, `22.308 s`). Visual screenshots (`touch-compact.png`, `touch-expanded.png`, `touch-landscape-compact.png`, `touch-compact-scroll.png`) inspected; test package uninstalled and AVD powered off.
- **Minified ARM64 Dev APK (`testdata/local-research/builds/dev-release-e4f0cb59.gradle`, `"-Pscreenlate.diagnostics=true"`):** `testdata/local-research/builds/screenlate-dev-e4f0cb59-min.apk`, `33,807,427` bytes, `com.vpr.screenlate.debug`, `Screenlate Dev`, `1.2.0-e4f0cb59-min` (`arm64-v8a`, `application-debuggable`, diagnostics enabled), signer SHA-256 `3d48893b7563cfa738335edcd9bcd0f148e4d76ef4086511b6eefb2d4e7c3d22`, APK SHA-256 `DA6F98DA87455C47D695BDE9BD36F5862417AD3D77183069F5040F7EACF21521`, R8 mapping `testdata/local-research/builds/screenlate-dev-e4f0cb59-min.mapping.txt`.

## Offline word audio (2026-12-08)

- Registered the offline audio worker with the app Hilt compiler and show a failure when WorkManager returns no error detail. An Android 11 regression test failed before the factory registration and passed after it. The Audio settings download installed the full 44.43 MB Shtooka Russian pack on the emulator.
- Enabled NIO desugaring in the overlay test APK. The failing AAR metadata check and overlay test APK assembly passed locally.

- Work is scoped to the offline word audio stage in the download and hosting plan. The owner confirmed direct Japanese TAR.XZ import, Android export compatibility, a reorderable source, a per-language local-only switch and a link to the upstream full archive. Host only standalone collections with confirmed redistribution terms and substantial coverage.
- The full supplied Japanese TAR.XZ passed on API 30 without Wi-Fi or mobile data. Installation took 915,777 ms, the database used 2,110,173,184 bytes, and cold/warm lookup took 42/6 ms. Added private import of per-language Forvo ZIPs and a link to the upstream instructions.
- Hugging Face hosts the published Shtooka Russian and French packs (5,189 and 14,605 recordings, CC BY 2.0 France). Anonymous complete downloads, SHA-256, HTTP Range and notices passed. The bundled audio catalog pins both immutable revisions. [Hosting inventory](notes/hosting-files.md)

- The final archive check on API 24 passed with an independently exported Android database, ZIP/ZIP64, and TAR fixtures. The Forvo reader checks every central entry and verifies each clip CRC. NIO desugaring provides the older-runtime compatibility required by the TAR library.

## Pinned catalog updates, `installRoute` tracking, open Vietnamese dictionaries & BKRS rebuild (`codex/download-hosting-archive`, 2026-12-07)

- **Catalog-driven updates & per-dictionary `installRoute` (`dictionary:api`, `app`):**
  - Added optional `CatalogEntry.revision` + `CatalogEntry.isPinnedBuild` (`!hasMirror && (!resolveLatest || usesStaticHuggingFaceCatalogUrl)`), `DictionaryCatalog.fetch` locking (`fetchMutex` + `cacheLock` + `.tmp` write), and `RoutedUpdateChecker.checkPinnedBuild` comparing installed revisions against catalog revisions.
  - Added `DictionaryEntity.installRoute: DownloadRouteKind?` (Room DB `version = 2`, `MIGRATION_1_2`, `2.json`), `BackupFormat` round-trip, `DownloadRouting` `lockRoute` / `planRoutesForTask`, and `RoutedUpdateChecker` per-install route pinning so original-installed dictionaries check updates from original and mirror-installed/unique pinned dictionaries check against the catalog/mirror; verified via unit tests and two-axis code review.
- **Open Vietnamese dictionaries (`dictionaries-v2.json`, `NOTICE`, `CatalogFileTest.kt`):**
  - Added 4 open Vietnamese dictionaries from `thu-tram/viet-yomitan`: `vnedict-vi-en`, `vntk-vi-vi` (MIT), `fvdp-vi-en`, `fvdp-vi-vi` (GFDL 1.2).
- **BKRS (`zh → ru`) structured-content rebuild & HF upload (`scripts/bkrs/`, `dictionaries-v2.json`, `ai/notes/hosting-files.md`):**
  - Rebuilt `bkrs-zh-ru.zip` with `structured-content` formatting and ReDoS-safe linear regexes (`2026-12-01-dabkrs_261201`, `70,140,129` B, SHA-256 `d9cf67cbfac3852cd040abb642da8c8821494964f3764d7e408a3278d47df2eb`), uploaded to `vprlol/screenlate-dictionaries` (`eadc184531450ea47369f3c99137e30e8063f8cb`), verified anonymous HTTP 200, SHA-256, and HTTP 206 `Range` resume, and pinned `bkrs-zh-ru` in `dictionaries-v2.json` with `"revision": "2026-12-01-dabkrs_261201"`.

## BKRS Chinese–Russian dictionary & streaming ReadingIndex (`codex/download-hosting-archive`, 2026-12-07)

- **BKRS (`zh → ru`) converter & catalog entry (`scripts/bkrs/`, `dictionaries-v2.json`, `NOTICE`):**
  - Added `scripts/bkrs/bkrs_yomitan.py` + `test_bkrs_yomitan.py` (`4/4` pass) merging curated Simplified (`BKRS-Simpl_yomichan.zip`, 872,413 entries with examples) and Traditional addon (`BKRS-Trad-Addon_yomichan.zip`, 650,507 entries) builds from `bkrs.info` (`dabkrs_261201`) via `etsune/bkrs2yomi` into deterministic `bkrs-zh-ru.zip` (1,522,861 deduplicated entries, `64,032,475` B, SHA-256 `0d705668d97961dc6033bd17a32ab4997d45f942897699ef02dd401883862744`), stripping residual DSL tags, underscore reading placeholders, and dangling punctuation while adding author and non-commercial attribution metadata.
  - Published `dictionaries/bkrs/bkrs-zh-ru.zip` + sidecar `NOTICE.txt` and updated `README.md`, `NOTICE.md`, and `SHA256SUMS.txt` on Hugging Face (`vprlol/screenlate-dictionaries` commit `03a8708f58e6986769944066cfc64f434c5ee23c`), verified anonymous HTTP 200 download and SHA-256.
  - Wired `bkrs-zh-ru` (`MAIN`, `zh → ru`, `recommended: true`, `nonCommercial: true`, `"Non-commercial use (I. M. Oshanin, bkrs.info)"`, measured `installedSize: 246,255,616` B) into `dictionaries-v2.json`, `installed-sizes.json`, `CatalogFileTest.kt`, `NOTICE`, `ai/notes/hosting-files.md`, `ai/notes/languages.md`, and `ai/notes/store-publishing.md`.
- **Streaming `ReadingIndex` write fix (`dictionary:api`):**
  - Importing `bkrs-zh-ru.zip` (1.52M entries) on the emulator caught an `OutOfMemoryError` in `ReadingIndex.Builder.write` caused by doubling a contiguous `ByteArrayOutputStream` alongside duplicate entry lists. Changed `ReadingIndex.Builder.write` to sort in place and stream blob bytes through a temporary file (`reading-blob-*.tmp`) with zero heap buffer growth, verified with `ReadingIndexTest` and a full APK re-import + typed pinyin search (`tushuguan` → `图书馆`) + Simplified/Traditional/multi-reading lookups on `Screenlate_API30_glide`.

## Pass 3 review fixes (`codex/download-hosting-archive`, 2026-12-07)

- **Critical & Major fixes:**
  - `DictionaryRepository.import` now tracks applied DB mutations and restores Room state (plus `reloadLocked()` under `NonCancellable`) before deleting `adopted` when post-update steps fail; `verifyIntegrity()` is serialized via a dedicated `integrityMutex`, checks `ensureActive()`, skips entries modified/deleted mid-scan, uses `update { it + 1 }`, and triggers `reloadLocked()` on both newly damaged and newly recovered active dictionaries; `DictionaryIntegrityFiles.writeBaseline` attempts atomic `tmp.renameTo(target)` before falling back to deleting `target`.
  - `DictionaryImportWorker` catches `OfflineModeException` (`isFatalDownloadError`) before entering the `IOException` retry/offline wait loop and fails fast before starting non-`asset:///` routes in Forced Offline Mode; `DictionariesViewModel` / `DictionariesScreen` distinguish `bundledRepairableIds`, keep bundled repairs active while disabling catalog-only `Repair` / `Download again` buttons in Forced Offline Mode (`canRepairDictionary`), handle exceptions cleanly in `checkIntegrity()`, remove deleted damaged dictionaries from `IntegrityCheckCard`, and wrap card action buttons in `FlowRow`.
  - `jni_bridge.cpp` (`verify_directory` + `MappedFileGuard` RAII) and `HoshidictsEngine.isComplete` validate `hash.table` (`capacity > 0`, exact size), `bloom.filter` (`num_bits >= 64`, power of two, exact size), symmetric `media.bin`/`media.idx` presence and `media.idx` count header (`count * 8`), and non-empty `dict.zstd` (`ZSTD_getDictID_fromDDict(zdict) != 0`).
  - `scripts/catalog/check-links.mjs` keeps the `AbortController` timeout and retry loop wrapped around full streaming body reads for `--verify-sha256` and rejects invalid/conflicting CLI flags (`parseArgs`); `planDownloadRoutes` restores `entry.downloadUrl` / `entry.indexUrl` whenever `preferredRoute == DownloadRouteKind.MIRROR` and preference switches to `ORIGINAL_FIRST`; updated `dictionaries_integrity_ok` across locales and Hebrew (`values-iw`) strings; synced `ai/notes/hosting-files.md`.
- **Verification:**
  - `./gradlew assembleDebug testDebugUnitTest lintDebug assembleDebugAndroidTest :build-logic:convention:test :app:lintVitalRelease` -> `BUILD SUCCESSFUL` (`2,340` JUnit tests across `306` suites: `2,335` passed, `5` pre-existing skipped, `0` failed, `0` errors).
  - `Screenlate_API30_glide`: `:dictionary:engine-hoshidicts:connectedDebugAndroidTest` (`LanguageLookupTest#missingOrDamagedEngineFilesFailStructuralVerification` `1/1` pass).
  - `node --test scripts/catalog/generate.test.mjs scripts/catalog/check-links.test.mjs` (`14/14`), `npm --prefix scripts/page-tests test` (`201/201`), `python -m unittest discover -s scripts/mueller` (`4/4`).

## Home audio warning (Stage 6) & brief popup failure feedback (`codex/download-hosting-archive`, 2026-12-07)

- **Audio failure state machine (`core:common`, `core:anki`, `app`):**
  - Updated `AudioFinder` (`FailureRecord`, `ConcurrentHashMap.compute`, lazy expiry prune in `recentFailures()`) so transient/network/server failures (`TIMEOUT`, `REFUSED` including stopped loopback servers in Forced Offline Mode, `SECURE_CONNECTION`, `HTTP >= 500`, `HTTP 429`, `CommonsErrorException`, `OTHER`) require **2 consecutive failures within 10 minutes** (`FAILURE_WINDOW_MS = 10 min`) to trigger a Home warning and auto-expire **10 minutes** (`FAILURE_EXPIRY_MS = 10 min`) after the latest failure without background probes on Home.
  - Marked explicit misconfiguration/format errors (`NotAudioListException`, `SourceListException`, and client `4xx` except `429` via `Throwable.isImmediateAudioFailure`) to warn immediately on the 1st failure (also auto-expiring after 10 minutes).
  - Kept existing exclusions (`CancellationException`, `UnknownHostException`, `OfflineModeException`, normal missing-recording answers), moved `failures.remove(source to language)` in `firstClip()` to `.onSuccess` after `downloadChecked`, and shared `LocalNetwork.isAllowed` / `isPermissionMissing` cleanly in `core:common`.
- **Brief "No audio found" failure reason in popup (`overlay`):**
  - Added `AudioLookupFailure`, `PronunciationLookup`, `CandidateLookup`, and `ClipDownload` (`resolvePronunciation`, `findCandidates`, `downloadClip`), reporting the highest-priority failed source's reason only when all queried sources fail with an error (or Forced Offline blocks remote sources with no cached/local/TTS clip), leaving normal missing-word responses as plain `No audio found.`.
  - Updated `PopupAudioPlayback`, `PopupAudioMenu` (`cacheable = failure == null`), `PopupNotes`, `popup.js` (`showAudioMenu` `item.empty`), and added brief localized reason strings (`audio_not_found_reason`, `audio_reason_*`) across all 27 `overlay` locales.
- **Verification:**
  - `./gradlew assembleDebug testDebugUnitTest lintDebug assembleDebugAndroidTest :build-logic:convention:test :app:lintVitalRelease` -> `BUILD SUCCESSFUL` (`2,335` JUnit tests across `306` suites: `2,330` passed, `5` pre-existing skipped, `0` failed, `0` errors).
  - `npm --prefix scripts/page-tests test` -> `201/201` passed (`0` failed, `0` skipped).
  - Live emulator (`Screenlate_API30_glide`, API 30, local HTTP server at `10.0.2.2:18088`): confirmed 1st `503` leaves Home warning absent (0 probes on Home open), 2nd `503` shows Home card `Ошибка сервера (HTTP 503)` (0 probes on Home), Search word `дом` 🔊 tap Toast & long-press menu both display `Аудио не найдено (HTTP 503).`, Settings `Проверить` returning `200` clears Home card, and 1st `404` on `/list` shows Home warning immediately.

## Pass 2 review fixes, dictionary integrity (Stage 5) & monthly catalog link check (`codex/download-hosting-archive`, 2026-12-07)

- **Pass 2 code-review fixes:**
  - Preserved `KEY_EXPECTED_REVISION` in `DictionaryImports.RESUME_KEYS` while keeping `KEY_ROUTE`, `KEY_EXPECTED_SHA256`, and `KEY_EXPECTED_SIZE` clear across resumes; cleared mirror-pinned checksum/size on `originalRoute` when toggling a mirror-queued `resolveLatest` download to `ORIGINAL_FIRST` (`DownloadRouting.kt`).
  - Allowed explicit `formerTitles` matches across the `formsOnly` title boundary in `CatalogEntry.matches` (`bin-is-forms` now matches `"BÍN is (forms)"`) and scoped `LanguageSetup.ownEdition` to `CatalogCategory.MAIN`.
  - Fixed `mueller_yomitan.py` `restore_russian_stress` to preserve capitalized proper nouns inside unaccented parenthetical remarks and common country/region names, rebuilt `mueller7-en-ru.zip` (`3,421,017` B, SHA-256 `3d3ceb2b130772763d556c403f88cfe346759b55694b318d06a98773c66b1747`, 45,984 entries), published archive + `mueller_yomitan.py` to `vprlol/screenlate-dictionaries` (`9a686447db65df1c1ce689374a731e3064aa3296`), and updated `dictionaries-v2.json` and `ai/notes/hosting-files.md`.
- **Stage 5 — Dictionary integrity & recovery:**
  - Added per-directory `integrity.json` baselines + `.integrity_failed` marker in `DictionaryIntegrity.kt` (`DictionaryStorage`, `DictionaryRepository`, `DictionaryRepair`), `DictionaryEngine.verifyStructure`, and JNI `HoshidictsNative.verify` (`verify_directory` in `jni_bridge.cpp`, version-aware `HoshidictsEngine.isComplete`). New imports verify structure and write SHA-256 baselines before replacing prior copies; pre-existing legacy installs pass full structural validation and automatically save SHA-256 baselines on pass; broken dictionaries are isolated from `load()` while healthy dictionaries keep running.
  - Added manual **Check integrity** button, `IntegrityCheckCard`, per-card damaged banner and repair actions on `DictionariesScreen` / `DictionariesViewModel` across all 27 `strings.xml` locales, plus unit (`DictionaryIntegrityTest`, `UpdateCheckTest`) and instrumentation (`LanguageLookupTest`) coverage (`DIC57`).
- **Monthly catalog URL reachability check:**
  - Added `scripts/catalog/check-links.mjs` (deduplicated `HEAD` + 1-byte `Range` GET checks across `dictionaries-v2.json` and `fonts/catalog.json`, optional `--verify-sha256`), unit tests in `scripts/catalog/check-links.test.mjs`, and `.github/workflows/catalog-links.yml` (`cron: '0 6 1 * *'` + `workflow_dispatch`), plus updated `docs/usage.md`, `docs/development.md`, `ai/backlog.md`, and `ai/plans/2026-12-05-download-hosting-and-offline-audio.md`.
- **Verification (branch uncommitted):**
  - `./gradlew assembleDebug testDebugUnitTest lintDebug assembleDebugAndroidTest :build-logic:convention:test :app:lintVitalRelease` -> `BUILD SUCCESSFUL` (`2,324` JUnit total: `2,319` passed, `5` skipped, `0` failed, `0` errors).
  - `node --test scripts/catalog/generate.test.mjs scripts/catalog/check-links.test.mjs` -> `13/13` pass; `npm --prefix scripts/page-tests test` -> `200/200` pass; `python -m unittest discover -s scripts/mueller` -> `4/4` pass.
  - `Screenlate_API30_glide`: `LanguageLookupTest` (`cutTableFailsTheCompletenessCheck`, `missingOrDamagedEngineFilesFailStructuralVerification`) 2/2 pass; 1st manual check baselined 15 legacy dictionaries (`Проверено структурно (хэши сохранены): 15`), 2nd verified 15/15 by SHA-256, 1-byte same-size `blobs.bin` edit to `Monier-Williams sa-en` caught on card & Home and repaired cleanly to 15/15 SHA-256 pass.

## Hosted dictionaries Batch 2, 15 mirrors & download routing (`codex/download-hosting-archive`, 2026-12-07)

- **Converters & new Batch 2 dictionaries:**
  - Fixed `panlex_yomitan.py` `VARIETIES` for Cyrillic Tatar (`tat-001`), added Tatar/Bashkir and Afrikaans/Catalan/Danish/Norwegian unit tests (`unittest`: `panlex` 16, `freedict` 18).
  - Implemented and unit-tested 4 new converters: `scripts/bin/bin_yomitan.py` (3/3), `scripts/mueller/mueller_yomitan.py` (3/3), `scripts/zaliznyak/zaliznyak_yomitan.py` (2/2), and `scripts/monier_williams/monier_williams_yomitan.py` (2/2), plus updated `scripts/catalog/generate.mjs` (11/11) so manual `FORMS` entries with `recommended: true` populate `mandatory`.
  - Built all 12 Batch 2 ZIPs (`freedict-af-en`, `freedict-cat-rus`, `wikdict-da-ru`, `wikdict-no-ru`, `panlex-{tt,ba}-{en,ru}`, `bin-is-forms`, `mueller7-en-ru`, `openrussian-zaliznyak-ru`, `monier-williams-sa-en`), verified `testzip()` & deterministic output, synced into `dictionary-archive/sources/manifest.tsv`.
- **Hugging Face Batch 2 + 15 upstream mirrors (`vprlol/screenlate-dictionaries` `805082d9119299426351936e5dd6960214110044`):**
  - Published all 28 converted dictionary ZIPs + 15 mirrors (`jiten-global` `26-12-06` + `jiten-global-index.json` + 14 Leipzig `.tar.gz` corpora matching catalog SHA-256) + sidecar notices/licenses and GPL source packages (`freedict-sl-en`, `freedict-af-en`, `mueller`). Verified anonymous HTTP 200 downloads, SHA-256 checksums, `cdn-lfs-us-1.hf.co` CDN redirect host, and HTTP 206 `Range` resume.
- **Stage 3 Download Routing & UI (`core:common`, `dictionary:api`, `app`):**
  - Added `DownloadSourcePreference` (`ORIGINAL_FIRST` default, `SCREENLATE_FIRST`) in `AppSettingsRepository`, mirror metadata (`mirrorUrl`, `mirrorIndexUrl`, `mirrorSha256`, `mirrorRevision`, `mirrorSize`) on `CatalogEntry`, `DownloadRouting.kt` (`planDownloadRoutes`, `RevisionOrder`, `ScreenlateRoutePolicy`; enforces `expectedSize` only alongside a verified `sha256` or explicit `mirrorSize`), `ResumableDownload` source-identity sidecar + verified-hash/size enforcement, `DictionaryUpdates` / `RoutedUpdateChecker`, `DictionaryImportWorker` routed execution & online fallback, and `DownloadSourceCard` above catalog downloads on `DictionariesScreen` with strings across all 27 locales (`TranslationsTest`).
  - Updated `dictionaries-v2.json` (`1,146` entries: all 12 new Batch 2 entries, `mandatory["is"] = ["MAIN", "FORMS"]`, and all 15 mirror configurations), `CatalogFileTest.kt`, `NOTICE`, `docs/usage.md`, `ai/notes/hosting-files.md`, `ai/backlog.md`, `ai/test-model.md` (`DIC55`, `DIC56`), and deleted the 5 temporary 2026-12-06 research notes (`ai/notes/*-2026-12-06*`).
  - Verified on `Screenlate_API30_glide` emulator (`catalog-v2.json` staged with `chmod 444`, restored to `chmod 600` afterward): toggled `Download source` to `Screenlate`, downloaded & looked up `OpenRussian Zaliznyak` (`рука́`, `за́мок`/`замо́к` with `wordfreq ru` sort preserved), `Jiten` from HF mirror (`mirrors/jiten/26-12-06/jiten-global.zip`), `Mueller 7 en-ru` (`shop` IPA + `go shopping`, `abandon`), `BÍN is` mandatory forms (`skildi` → `skilja`/`skjöldur`, `handar` → `hönd`), `Monier-Williams sa-en` (`योग`, `अकार`), and fixed/re-verified upstream `Kanjium Pitch Accents` download after catching approximate `downloadSize` enforcement.
- **Post-review fix pass (`49d010131a6184e9f3d18de57c85918c94909258`, 2026-12-07):**
  - **Routing & resume (`dictionary:api`):** Replaced network interceptor with `followRedirects(false)` + pre-connect application interceptor (`ScreenlateRoutePolicy`, supporting IPv6 `::1` & port 443 check); stopped swallowing `RouteViolationException` on moved `indexUrl` hops (`fetchRemoteIndex`, `IndexMoves.follow`); fixed `networkLost(0L)` (`isNetworkLost`); hardened `ResumableDownload` (case-insensitive SHA-256 comparison, legacy 1-line sidecar discard on mirror, no cross-host `If-Range`, always update sidecar on append); dropped stale route/pin keys from `RESUME_KEYS`, cleared `mirrorRouteOf` `expectedRevision` on fresh installs, guarded `checkMirror` size check by `sha != null`, fixed `DictionaryUpdates.check()` offline check (`offlineMode.first()`), hardened `RevisionOrder` separator & suffix-extension handling, and removed dead code.
  - **UI, settings & translations (`app`):** Cleared stale `updateCheck` on `setDownloadSource` change, renamed `DownloadSourceSection`, wired `download_source` into `SettingsKeys.globalOnly`, `BackupPreferences.general`, and `SettingsIndex`, and polished `pl`/`bn`/`de`/`iw`/`fa` localization strings.
  - **Converters & HF republish:** Fixed Mueller `Ё`/`ё` double stress, capitalized initial + later-stress words, single initial-vowel lowercase stress, Cyrillic `а>`/`б>` subsenses, tar error handling, CSS opacity, and stale docs; added Monier-Williams SLP1 `L -> ळ`/`ḻ`, `<chg>`/`<br/>`/residual tag stripping, multi-hop `Lbody`, and CSS opacity; renamed Zaliznyak to `Zaliznyak (gramdict)` with root `dictionary/` ZIP matching and empty-rows guard; normalized BÍN UTF-8-SIG/strip/sorted targets and removed `"build": "forms"` from `bin-is-forms` (`installedTitle: "BÍN is"`, `formerTitles: ["BÍN is (forms)"]`); fixed FreeDict `"gpl"` license header check. Rebuilt & published updated ZIPs + `mueller_yomitan.py` + `SHA256SUMS.txt` + `README.md` at `49d010131a6184e9f3d18de57c85918c94909258`, updated `NOTICE`, removed dangling links to deleted `*-2026-12-06*.md` notes, strengthened `CatalogFileTest`, and normalized LF line endings. No git commit made yet.

## Hosted dictionaries publication & app catalog integration (`codex/download-hosting-archive`, 2026-12-06)

- **Converter updates (`scripts/{freedict,openrussian,monwn,panlex}`):** Fixed deterministic `ZipInfo` timestamps (`1980-01-01`), added explicit license links, attribution notices, and change descriptions, and fixed PanLex's broken `panlex.org/license` reference to point to CC0 1.0 with an archived snapshot note (`unittest`: 17 + 11 + 10 + 15 = 53 tests pass). Rebuilt all 16 ZIPs deterministically and synced copies + `manifest.tsv` into local `dictionary-archive/sources/`.
- **Hugging Face publication (`vprlol/screenlate-dictionaries`):** Uploaded the 16 converted dictionary ZIPs, dataset card `README.md`, `NOTICE.md`, per-group `LICENSE*`/`NOTICE.txt` sidecars, GPL Corresponding Source (`dictionaries/freedict-sl-en/source/`), and `SHA256SUMS.txt` at commit `25fc84e8a93726a7077e4f34ce51f91d84c590be`. Verified anonymous full downloads, SHA-256 checksums, and HTTP 206 `Range`/`If-Range` resume.
- **App catalog & download integrity (`dictionary:api`):**
  - Added templates (`openrussian`, `freedict`, `panlex`) and all 16 entries to `dictionaries-v2.json` pinned to commit `25fc84e8a93726a7077e4f34ce51f91d84c590be` with `sha256`, `downloadSize`, `installedTitle`, `license`, `homepage`, and 14-locale titles/descriptions. Marked `openrussian-ru-en`, `openrussian-ru-de`, `monwn-mn-en`, `panlex-ky-en`, and `panlex-ky-ru` as `recommended: true` (clearing `recommended` on the 5 corresponding `wiktionary-*` pairs per `generate.mjs` / `CatalogFileTest`); kept FreeDict/WikDict `*->ru`, `espdic-eo-en`, `freedict-sl-en`, and `panlex-kk-*` unticked.
  - Added `pinnedDownloadSha256` and `requireDownloadChecksum` in `DictionaryImportWorker.kt` so catalog ZIP downloads without `indexUrl` verify SHA-256 before import (and discard partial/corrupt files on mismatch), plus unit tests in `DictionaryImportsTest.kt` and `CatalogFileTest.kt`. Updated `ai/notes/hosting-files.md` and `ai/test-model.md` (`DIC55`).
- **Verification (`Screenlate_API30_glide` emulator + CI gates):**
  - `./gradlew assembleDebug testDebugUnitTest lintDebug assembleDebugAndroidTest :build-logic:convention:test :app:lintVitalRelease` passed (`BUILD SUCCESSFUL`; 2,298 unit tests passed, 5 skipped, 0 failed).
  - `node --test scripts/catalog/generate.test.mjs` (11/11 pass) and `npm --prefix scripts/page-tests test` (200/200 pass).
  - Emulator (`Screenlate_API30_glide`, API 30, staged new `catalog-v2.json`): verified `MonWN (mn–en)` and `OpenRussian (ru–en)` appear ticked on Language Setup, downloaded both from Hugging Face (`713 KB` and `7,032 KB`), imported with `mediaCount = 0` (`24,590` and `486,805` terms), verified attribution on Dictionaries, and verified popup lookups (`хүн`, `домо́й`, `домы́ть`) via `mn-sample.png` and `ru-sample.png`.
  - No git commit made yet; licensing/hosting research files remain uncommitted (`ai/notes/*research*`, `archive-*`, `dictionary-license-catalog*`).
  - Note: `Pixel_10_Pro.avd` failed to boot with `userdata-qemu.img.qcow2: qcow2: Image is corrupt`.

## Dictionary license and hosting research (2026-12-06)

- Inventoried 796 catalog records against main commit 51d044ad (temporary per-file research notes deleted per owner request after Batch 1/Batch 2 publication).

## Rebased Dev build with language list ordering & search (`exp/video-auto-pause`, 2026-12-05)

- Rebased `codex/sentence-audio-recording` (`5cbd6e7a`) onto `main` (`51d044ad`) and `exp/video-auto-pause` (`75ebea6c`) onto `codex/sentence-audio-recording` (`5cbd6e7a`).
- **Verification on `exp/video-auto-pause` (`75ebea6c`):** `assembleDebug`, `testDebugUnitTest` (`app` 315, `build-logic/convention` 12, `core:anki` 231, `core:common` 645 [3 skipped], `core:media` 152, `core:ocr` 217, `core:photos` 117, `core:translate` 48, `dictionary:api` 389 [1 skipped], `dictionary:engine-hoshidicts` 27, `overlay` 379), `lintDebug`, `assembleDebugAndroidTest`, `:app:lintVitalRelease` (`BUILD SUCCESSFUL`), and `npm --prefix scripts/page-tests test` (253/253).
- **Minified ARM64 Dev APK (`testdata/local-research/builds/dev-release-75ebea6c.gradle`, `-Pscreenlate.diagnostics=true`):** `testdata/local-research/builds/screenlate-dev-75ebea6c-min.apk`, `33,802,383` bytes, `com.vpr.screenlate.debug`, `Screenlate Dev`, `1.2.0-75ebea6c-min` (`arm64-v8a`, `application-debuggable`, diagnostics enabled), signer SHA-256 `3d48893b7563cfa738335edcd9bcd0f148e4d76ef4086511b6eefb2d4e7c3d22`, APK SHA-256 `1A950FE6662AC70F054951D586A16CB99BCE1E9297DBBB3E0E88CCA9C7C3BDF3`, R8 mapping `testdata/local-research/builds/screenlate-dev-75ebea6c-min.mapping.txt`.

## Language list ordering & search (`main`, 2026-12-05)

- Added shared `LanguageOrder` and `LanguagePickerWidgets` (`LanguageSearchField`, `LanguageSectionHeading`) unifying language ordering and filtering on both `FirstRunScreen` and `LanguagesScreen` ("Not enabled").
- Both screens list the 13 popular languages first in fixed order (`ja, en, zh, ko, es, fr, de, it, pt, ru, ar, hi, tr`) under "Popular", followed by remaining candidates sorted via `Collator` under "Other languages" (or a single flat list on `LanguagesScreen` once all 13 popular ones are active/leftover), plus an inline search bar without autofocus matching localized name, English name, autonym, and 2+ letter ISO code.
- Added `languages_popular` and `languages_other` across all 27 `strings.xml` locales, `LanguageOrderTest`, updated `docs/usage.md`, and recorded `LNG01` in `ai/test-model.md`.
- **Verification:** `assembleDebug`, `testDebugUnitTest` (`app` 315, `build-logic/convention` 12, `core:anki` 204, `core:common` 641 [3 skipped], `core:ocr` 217, `core:photos` 117, `core:translate` 48, `dictionary:api` 389 [1 skipped], `dictionary:engine-hoshidicts` 27, `overlay` 331), `lintDebug`, `assembleDebugAndroidTest`, `:app:lintVitalRelease` (`BUILD SUCCESSFUL`), and `FirstRunRequestTest` (1/1 on `Screenlate_API24`).

## Backlog 1.2 refinements (`main`, 2026-12-05)

- **Japanese deinflection rule chains under `+N` (`dictionary:engine-hoshidicts`):** Added `japanese_lookup.hpp`/`japanese_lookup.cpp` (outside the `hoshidicts` submodule) using `text_processor::process`, `Deinflector::deinflect`, `Deinflector::pos_to_conditions`, and `DictionaryQuery::query` with per-lookup caching. Each `(expression, reading)` entry keeps all unique deinflection chains sharing its winning `(matched, preprocessor_steps)` and passing its POS `rules` filter, sorted shortest first (`trace` + `otherTraces`), while `form_of.cpp` stays single-chain and `HoshidictsEngine.lookupNative` localizes both `trace` and `otherTraces`. Verified on `Screenlate_API24` emulator (`HoshidictsEngineTest` 8/8, `LookupPipelineTest` 9/9, `JapaneseInflectionsLocaleTest` 2/2).
- **Dutch & Swedish compounds:** Confirmed already implemented and covered in `main` (`DutchSupport`, `SwedishSupport`, `CompoundsTest`, `LanguageRulesIsolationTest`).
- **In-app release notes Markdown (`app`):** Added `ReleaseNotesMarkdown` and `ReleaseNotesView` (own Compose parser/renderer without extra dependencies) rendering headings, collapsible category sections (expanded by default), bullet/ordered lists with nesting, inline bold/italic/strikethrough/code, safe HTTP(S) links, blockquotes, fenced code blocks, and dividers in light, dark, and e-ink themes (`ReleaseNotesMarkdownTest` in `:app:testDebugUnitTest`).
- **Diagnostics `src/debug/` vs `src/release/` isolation (`core:common`, `overlay`, `app`, `build-logic`):** Moved `BackgroundDiagnostics`, `BackgroundDiagnosticState`, `ProcessDiagnostics`, `DiagnosticsHud`, `AboutDiagnosticsCard`, `AboutDiagnosticsSupport`, and the About HUD search index item to `src/debug/` with no-op `src/release/` stubs. Added `allowReleaseDiagnosticsFromProperty()` (`-Pscreenlate.diagnostics`) in `ProjectExtensions.kt` (swapping both `java.directories` and `kotlin.directories` for AGP 9). Verified pure release JAR omits `Monitor` and `:app:lintVitalRelease` + `-Pscreenlate.diagnostics=true` release compilation both pass, plus `BackgroundDiagnosticsDeviceTest` (1/1) on `Screenlate_API24`.
- **Verification:** `assembleDebug`, `testDebugUnitTest` (`app` 310, `overlay` 331, `core:common` 641 [3 skipped], `core:anki` 204, `core:ocr` 217, `core:photos` 117, `core:translate` 48, `dictionary:api` 389 [1 skipped], `dictionary:engine-hoshidicts` 27), `lintDebug`, `assembleDebugAndroidTest`, `:build-logic:convention:test`, `:app:lintVitalRelease` (`BUILD SUCCESSFUL`), and `npm --prefix scripts/page-tests test` (200/200).

## Combined Dev build & backlog update (`exp/video-auto-pause`, 2026-12-05)

- Merged `languages/group-6` (`83a0ec8a`) into `main`, then merged updated `main` into `codex/sentence-audio-recording` (`8721e5f9`) and `exp/video-auto-pause` (`7ef9395c`), resolving additive conflicts in `ai/test-model.md` and all 27 `strings.xml` locales.
- Full verification on `7ef9395c` passed (`BUILD SUCCESSFUL`: debug/test/lint/androidTest/`:app:lintVitalRelease`/convention tests, `npm --prefix scripts/page-tests test` 253/253, `glue.test.mjs` 169 pass / 1 skipped).
- Minified ARM64 Dev APK (`testdata/local-research/builds/dev-release-7ef9395c.gradle`): `testdata/local-research/builds/screenlate-dev-7ef9395c-min.apk`, `26,010,916` bytes, `com.vpr.screenlate.debug`, `Screenlate Dev`, `1.2.0-7ef9395c-min` (`arm64-v8a`), signer SHA-256 `3d48893b7563cfa738335edcd9bcd0f148e4d76ef4086511b6eefb2d4e7c3d22`, APK SHA-256 `FC790A76AB968D1AA458875F343012EF1307A1D86404CF78485AE3E6FB9E53B4`.
- Updated [backlog.md](backlog.md) (`2026-12-05`): closed Group 6 (`6.1`) and Group 5f (`6.2` — Urdu implemented, Yiddish/Egyptian Arabic/Assyrian cancelled), updated 62 → 70 languages and `AudioFocus` removal note (`34b3d076`), aligned PaddleOCR model hosting state with [hosting-files.md](notes/hosting-files.md), and confirmed stopping at 70 source languages and 27 interface locales.

## Group 6 Languages (`languages/group-6`, 2026-12-05)

- **Tatar (`tt`) & Bashkir (`ba`):** Implemented `TatarSupport`, `BashkirSupport`, `TurkicEntryFilter` (Question 27 nominal-beside-entry filter with vowel harmony, consonant assimilation, stem voicing, and authentic-letter checks), `Җ/җ → Ж/ж` folding in `own-processors.js` and `archive_split.cpp`, `tatarTransforms`/`bashkirTransforms` in `own-transforms.js` (including finite-verb 3pl and Bashkir `-ырға/-ергә` infinitives), `ru-ta`/`ru-ba` flags, Leipzig corpus frequency entries (`corpus_catalog.py`), PanLex mappings, Wiktionary catalog entries (`tt-tr` excluded), 27-locale UI/inflection strings, `glue.test.mjs` (166/166), and unit tests across `:core:common`, `:dictionary:api`, `:dictionary:engine-hoshidicts`, `:overlay`, and `:app`.
- **Icelandic (`is`) & Afrikaans (`af`):** Implemented `IcelandicSupport` (`Đ/đ/ž/š → Ð/ð` in `ocrWord`, `P/p → Þ/þ` and `AE/ae → Æ/æ` in `misreadSpellings`, ordinals, compounds), `AfrikaansSupport` (`'n`/`'s`/`'t` apostrophe word-start and `ŉ`/curly apostrophe normalization, Cape Malay Arabic-script headword hiding, Dutch fallback), `is.js`/`af.js` bundles + `afrikaansApostropheN`, `is`/`za` flags, `wordfreq-is` + Leipzig `afr_mixed_2019_100K` (`leipzig-mixed` template in 14 locales), Tesseract (`isl`/`afr`) + Paddle (`paddle-v6` for `is`, `paddle-latin` for `af`), Wiktionary catalog entries, 27-locale strings, `glue.test.mjs` (167/167), and unit tests.
- **Catalan (`ca`) & Galician (`gl`):** Implemented `CatalanSupport` (elisions, `·` connector, `l·l` variant normalization and OCR `ll → l·l` `misreadSpellings`, `Il·lm.` abbreviation support in `SpacedLanguageSupport`), `GalicianSupport` (Spanish fallback, `galicianTransforms` demonstrative contractions kept only without own entry, 27-locale `inflections_gl.xml`), `ca.js`/`gl.js` bundles, `es-ct`/`es-ga` flags, `wordfreq-ca` + Leipzig `glg_newscrawl_2016_100K`, Tesseract (`cat`/`glg`) + Paddle (`paddle-latin`), Wiktionary catalog entries, 27-locale strings, `glue.test.mjs` (168/168), and unit tests.
- **Urdu (`ur`):** Implemented `UrduSupport` (RTL, `۔`/`؟` sentence terminators, Arabic-script `HeadwordMarks` & `urduLetters` normalization of `ك/ي/ى/ه/ۀ/ة` and ZWNJ without mark folding), `ur.js` bundle, `Noto Nastaliq Urdu` in `fonts/catalog.json`, `pk` flag, `wordfreq-ur` + Tesseract (`urd`) + `paddle-arabic` (recommended), Wiktionary catalog entries including `wty-ur-ru` (~1,353 words) per owner threshold exception, 27-locale strings, `glue.test.mjs` (169/169), and unit tests.
- **Sanskrit (`sa`):** Implemented `SanskritSupport` (`SearchResolution.LETTER` with akshara-safe `shownMatchLengths`, Vedic accent & 20-pair homorganic nasal `HeadwordMarks`, `S/s/5 → ऽ` OCR fix, danda/double-danda terminators), `MarkStripper` `UTF8PROC_CATEGORY_MC` fix in `archive_split.cpp`, `sa.js` bundle + `sanskritAnusvara` + `sanskritTransforms` (`inflections_sa.xml`), `Tiro Devanagari Sanskrit` + Mukta/Tiro Hindi in `fonts/catalog.json`, `in` flag (6 India languages), Tesseract (`san`) + `paddle-devanagari` (ML Kit remains recommended), Wiktionary catalog entries, 27-locale strings, `glue.test.mjs` (170/170), and unit tests.
- **Documentation & Verification (`languages/group-6`):** Updated `README.md`, `docs/index.html`, `docs/usage.md`, `docs/development.md`, and `NOTICE` to 70 languages, recorded rules in `ai/notes/language-rules.md` and test cases in `ai/test-model.md`, and completed two-axis senior code review fixes and full verification gates.

## Tips & gestures screen (2026-12-05)

- Added `FirstRunIntroScreen` (`FirstRunIntroCatalog` + `WelcomeIllustrationBox` in `TipAnimations.kt`), shown once on first launch before language selection (`FirstRunIntroRoute` → `FirstRunRoute`), summarizing Screenlate's pop-up dictionary workflow in four compact blocks with lightweight animations and static `LocalEInk` diagrams.
- Added `TipsScreen` and `TipAnimations` (`BubbleGestureAnimation`, `TipBadgeVisual`, `TipIconVisual`) summarizing floating bubble gestures (with looping Compose Canvas animations and static high-contrast diagrams under `LocalEInk`), popup hold/tap interactions, background work troubleshooting, and off-by-default features with direct settings links (`Bubble`, `Popup`, `Translation`, `Text recognition`, `Background work`, `Anki`, and `Audio` for sentence audio recording and video auto-pause).
- Added the `?` (`ic_help`) action button to the top bar of `HomeScreen` and `SettingsScreen` (positioned on the far right in Settings, to the right of Search and Reset) wired via `TipsRoute` in `ScreenlateNavHost`.
- Added localized `tips.xml` strings across all 27 locales, `TipsCatalogTest`, updated `FirstRunRequestTest`, and documentation in [docs/usage.md](../docs/usage.md).

## Sentence audio normalization & video auto-pause refinement (2026-11-30)

- **Sentence audio volume normalization (`core:media`, `app`, `overlay`, 27 locales):**
  - Added `AudioNormalizer` in `core:media` measuring active non-silent speech RMS over 50 ms windows of `edit.kept` (relative `-12 dB` gate below 85th-percentile reference, upper spike capping, silent/noise floor bypass below `-54 dBFS` peak / `-62 dBFS` RMS), scaling toward `-16 dBFS` target (gain bounded `[0.1x, 8.0x]`, max `+18 dB`) with a C1-continuous soft peak limiter (`knee -3.74 dBFS`, ceiling `-1.0 dBFS`).
  - Integrated into both Opus export (`SentenceRecorder.export` -> `AudioExporter.exportOpus` -> `PcmAudioEncoder.encode`) and `PreviewMode.RESULT` playback (`SentenceRecorder.startPreview`/`seekPreview` -> `AudioPreviewPlayer.playRun`); `PreviewMode.ORIGINAL` stays untouched at `1.0x` unity gain.
  - Added `RecordingSettings.normalizeAudio` (default `true`), `sentence_audio_normalize` DataStore toggle in **Audio → Recording sentences** (`SentenceRecordingCard`, hidden on Android 7–9, indexed in `SettingsIndex` for API 29+, reset/backup under Audio), and `AudioExportPreparation` cache-key invalidation so mid-retry normalization toggles re-encode cleanly.
  - Updated 27 `strings.xml` locales, `docs/usage.md`, `docs/architecture.md`, [2026-11-19-sentence-audio-recording.md](plans/2026-11-19-sentence-audio-recording.md), [backlog.md](backlog.md) (1.1.4), and [test-model.md](test-model.md) (`REC83`), plus unit tests in `AudioNormalizerTest`, `AudioPreviewPlayerTest`, `PcmAudioEncoderTest`, `RecordingSettingsRepositoryTest`, `AudioExportPreparationTest`, `SettingsKeysTest`, and `BackupFormatTest`.
- **Video auto-pause & multi-window capture (`exp/video-auto-pause` at `6be93611`):**
  - Removed `AudioFocus` pause mode after Android 17 physical log diagnosis (`screenlate-log-20261129-232610.txt`); retained foreground-matched `MediaSession` pause on pull-out and conservative auto-resume on dock return (warning dialog before enabling without notification access; auto-resume auto-enabled on first activation unless manually changed).
  - Added API 34+ `recognition_multi_window_capture` toggle (default OFF) capturing full `DEFAULT_DISPLAY` only when multiple `TYPE_APPLICATION` windows or PiP are visible, ignoring system bars/widgets.

## Master backlog consolidation (2026-11-30)

- Scoured all plans (`ai/plans/`), research notes (`ai/notes/`), and task handoffs to consolidate all uncompleted future features, improvements, physical device verifications, code reviews, hosting requirements, Google Play compliance tasks, and language research into a single master document: [backlog.md](backlog.md).
- Organized backlog into categorized sections:
  1. Features & functional improvements (major: text dispatch to AI apps, offline word audio packs, multiple Anki note types, sentence audio normalization; minor: Japanese rule chains under "+N", Dutch/Swedish compounds, diagnostics source isolation, in-app release notes markdown).
  2. Verification, device testing & acceptance (sentence audio acoustics/routes, video auto-pause player matrix, hardware camera 50MP, 62-language test model coverage, OEM background limits).
  3. Code reviews & quality audits (full 18+ module review, 27-locale native translation review).
  4. Hosting & infrastructure (public dictionary/model hosting, private archive cleanup).
  5. Google Play publishing & store compliance (policy-compliant build variant, beta flavor & update stream).
  6. Future languages & upstream tracking (Group 6: ca, gl, is, af, tt, ba, sa; Group 5f: yi, arz, aii, ur; wiktextract #1734).

## Release v1.2.0 preparation (2026-11-28)

- Gated `AboutScreen` diagnostics flow subscriptions (`lastExitRecord`, `diagnosticsSnapshot`, `diagnosticsHudEnabled`) inside `if (viewModel.isDiagnosticsAvailable)` so release builds neither show nor poll diagnostics in About (`SettingsIndex` already gates the item behind `BuildConfig.DEBUG`, and `DiagnosticsHud.show()` / `BackgroundDiagnostics.install()` already require `FLAG_DEBUGGABLE`).
- Added [.github/release-notes/v1.2.0.md](../.github/release-notes/v1.2.0.md) (confirmed `docs/index.html` already lists 27 interface languages).
- Recorded post-release backlog items in [2026-11-20-background-diagnostics.md](plans/2026-11-20-background-diagnostics.md): `src/debug/` + `src/release/` isolation for diagnostics, improved in-app release notes display, and future consolidation of scattered plans into a single document.

## Popup header sentence copy & pinned first-run bar (2026-11-27)
## Sentence audio: recoverable pre-note preparation in progress (2026-11-22)
## Sentence audio: verified editor transfer checkpoint and dev delivery (2026-11-22)
## Sentence editor touch repair verified; compact Dev delivery pending (2026-11-24)
## Review fixes, open-latency parallelization, editor UX and Dev delivery (2026-11-27)

- Source commit `de67a6f0` on `codex/sentence-audio-recording` completes three code-review passes over the branch delta:
  - Lifecycle & screen-off (`B1`): `PopupController` suppresses outside-tap dismissal and `ACTION_SCREEN_OFF` registration/broadcast dismissal while `isAudioEditorActive`, and `OverlayController.dismissPopup()` calls `PopupNotes.onPopupForceClosed()` -> `AudioEditorController.cancelActive()` + `PendingNoteController.cancel()` (with `Session.cancelled` guarding cancellation prior to `AudioEditorOperation` initialization).
  - Suspend gaps & clock skew (`B2`): `PcmStorageCoordinator` detects capture gaps exceeding 5 s (`SUSPEND_GAP_NANOS`), `ScanAudioTimeline.onSuspendGap` captures any pre-gap expired `WAITING_LIMIT`/`EDITOR_LIMIT` cutoff frame before `PcmClock.recalibrate`, stops active contexts without bridging across the sleep gap, and advances `discontinuityFloor`. `acquireScan` bounds clock skew safely.
  - Cold-startup cleanup & memory pressure (`B3`): `SentenceRecorder.cleanupOrphanedStorage`, `SentenceAudioStaging.cleanupOrphansOnStartup`, and `TtsWorkspace.cleanupOrphansOnStartup` run in `ScreenlateApplication.onCreate()` without instantiating `SentenceRecorder`, and `onTrimMemory` checks `SentenceRecorder.hasInitializedInstance`.
  - Backup & validation (`B4`): `BackupFormat` excludes `sentence_recording_enabled` from export/restore; `RecordingSettingsRepository` validates `historyMillis`, `waitingMillis`, and `editorMillis` independently.
  - Page script & docs (`B5`/`B6`): `audio-editor.js` dismisses open modal dialogs on Back (cancelling only on `duplicateKeep`), HTML-escapes interpolated labels, localizes cut handle/chip `aria-label`s, and toggles `data-editor-collapsed`; session `sampleRate` propagates end-to-end through `AudioTimelineView`, preview playback, silence search, and export; `docs/usage.md` and `docs/development.md` are aligned.
  - Open latency & fault isolation: `PopupNotes` runs translation, word-audio lookup, `sentenceFurigana` (`BackgroundAttachment`), and `Dispatchers.Default` temp-file `saveScreenshot` concurrently while `AudioEditorController` opens immediately using `initialBounds` and `cachedSettingsOrNull`. `BackgroundAttachment` isolates non-cancellation failures from cancelling `PendingNoteController.Operation`, memoizes first success, and supports retry; clipboard-image and glossary media import into AnkiDroid stays lazy inside `ensurePreparation()` until confirmation; `saveScreenshot` registers temp files before IO and deletes them on failure/cancellation.
  - Editor UX: `PopupPlacement.audioEditorSize` widens landscape/expanded caps (`1.45x`/`1.80x` landscape, `1.15x` portrait expanded), zoom buttons sit in `.sl-controls-row`, 0%/100% boundary handles remain unclipped with 44 px hit targets, `drawWave()` sets `preserveAspectRatio="none"` so SVG bars align horizontally in short viewports, `@media (max-height: 420px)` fits overview, waveform, and `Start/End/To card` above the scroll fold on 360 dp landscape screens, `.sl-filled`/`.sl-boundary`/`.sl-editor-pill` use `color: var(--bg)`, `.sl-toast` floats above the footer, and the collapsed pill (`216x48 dp`) fills its frame cleanly.
- Cleanup: ~150 disposable emulator files (~72.4 GB logical) under `testdata/local-research/` and a temporary API 29 AVD (`screenlate_verify_api29`) were removed after device verification, leaving zero running `qemu`/`emulator` processes.
- Verification after final code edits:
  - Full debug build, JVM tests, debug lint, androidTest assembly, convention tests (`4m31s`, zero warnings): `291` app, `231` core-Anki, `143` core-media, `356` overlay, `217` core-OCR, `117` core-photos, `47` core-translate, `389` dictionary-api (`1` skipped pre-existing), `27` hoshidicts, `610` core-common (`3` skipped pre-existing) unit cases with zero failures/errors; `npm --prefix scripts/page-tests test`: `250/250`; `:app:lintVitalRelease`: `56s`.
  - API 29 x86_64 emulator (`emulator-5554`): `core:media` (`RecordingProcessDeathDeviceTest`, `SentenceRecorderDeviceTest`) `4/4`, `core:anki` (`SentenceAudioProcessDeathDeviceTest`) `1/1`, `app` (`RecordingSettingsDeviceTest`) `2/2`, `overlay` (`AudioEditorTouchTest`, `AudioEditorResizeTest`, `OwnPlaybackDeviceTest`, `OverlayAudioLifecycleDeviceTest` [2]) `5/5`. Un-cheated R8 `MinifiedSentenceAudioDeviceTest` passed `2/2` with `LookupPage$Bridge` and `AudioEditorCommand` genuinely obfuscated (`app/build/outputs/mapping/release/mapping.txt`). API 29 lacks Ogg/Opus encoder support so Opus export remains backed by prior API 30/37 receipts.
- Compact Dev APK (`testdata/local-research/builds/dev-release-de67a6f0.gradle`, `2m56s`): `testdata/local-research/builds/screenlate-dev-de67a6f0-min.apk`, `25,427,792` bytes, `com.vpr.screenlate.debug`, `Screenlate Dev`, `1.1.0-de67a6f0-min`, `arm64-v8a`; signer SHA-256 `3d48893b7563cfa738335edcd9bcd0f148e4d76ef4086511b6eefb2d4e7c3d22`, APK SHA-256 `195d2e0384bc5fbc08a001bf0db7341d0e76f2a195a14bdd93fe8ce255950994`. Physical phone audibility/audio routing, external-engine TTS exclusion, desktop Anki, and unattended endurance remain open for live phone testing.

## Legacy matrix, minified runtime and short-editor verification (2026-11-27)

- The real API 29 touch fixture exposed a short-viewport defect: at a 376 CSS-pixel WebView height, the main waveform
  extended about 12 px below its initially visible content area. At heights up to 400 px the waveform is now 72 px high;
  the complete vertical-scroll/horizontal-pan/playhead/Play/Cut/Undo scenario then passes on API 25, 26, 28 and 29.
  The fixture now reports geometry on failure and uses the correct pre-API 26 overlay window type.
- API 25, 26 and 28 each cover 25 overlay cases and two file-backed recording-settings cases. The overlay set includes
  real legacy consent/frame acquisition and consent reuse, editor resize/touch, own MediaPlayer/AudioTrack playback,
  13 crop cases and six LookupPage cases. Failures caused by old system-dialog/window-type fixture assumptions were
  repaired and rerun green. API 27 boots its x86 image, but the x86_64 verification APK is rejected with
  `INSTALL_FAILED_NO_MATCHING_ABIS`; the known local x86 MNN link incompatibility remains, so API 27 is not claimed.
- API 29 final editor/bridge coverage passes nine cases in 17.242 s, plus all 13 crop cases in 0.414 s; the opening-speech
  and sleeping-display cases also passed in the initial editor run. Two Opus-export cases on that image are not counted as
  passes: it lacks an Opus encoder, and the first cold run also hit a WebView timeout. Existing API 30 real export evidence
  remains the codec receipt; no production codec workaround was added.
- `MinifiedSentenceAudioDeviceTest` passes against the actual R8-minified release app on API 29 in 1.152 s after the CSS
  change. It verifies production FileProvider bytes and real WebView Cut/Save operation identity, Main-thread callbacks,
  failed-state button recovery and close. The local release/test keep configuration is isolated and does not change
  production R8 rules.
- Final full build/unit/lint/androidTest-assembly/convention/release-vital gate completes successfully in 36 s with 1,412
  actionable tasks after the initial cold/lint work. XML totals are 231 core-Anki, 136 core-media, 354 overlay and 291 app
  cases with zero failures/errors; all 247 page cases pass. The first two broad invocations exceeded the 300 s tool limit,
  so their remaining work was completed incrementally before this final successful run. Logs: `final-full-gates-complete.log`,
  `final-release-vital.log` and `final-page-tests.log` in the same evidence directory.
- All owned test packages were removed and owned AVDs powered off. API 37 WebView remains blocked by its documented
  emulator deadlock. Physical sources/routes/audibility/UX/accessibility, external-engine TTS exclusion, desktop Anki,
  independent translation review and power/thermal/unattended endurance remain open. Music-only gap detection is deferred.
- Evidence is under ignored `testdata/local-research/audio-final-local-2026-11-26/`; final logs include
  `minified-api29-final-run.log`, `api29-editor-bridge-final-run.log`, `api29-crop-editor-run.log`,
  `api25-fixture-repair-run.log`, `api26-consent-fixture-run.log` and `api28-final-fixtures-run.log`.

## Modern lifecycle, Anki retry and memory-pressure verification (2026-11-26)

- `SentenceRecorder.releaseRebuildableCaches()` drops only the derived waveform pyramid under its cache mutex. The
  application invokes it from `onTrimMemory`/`onLowMemory` on IO. A regression proves that leased PCM bytes survive,
  the cache reaches zero and an identical waveform is rebuilt on demand; protected audio and source leases are not evicted.
- Final API 37 system consent/FGS coverage passes two cases in 11.370 s, with the legacy case SDK-skipped. It exercises
  real consent, revoke during audio permission, denial/retry, real `AudioRecord`, both acquisition orders, projection
  stop/reacquisition and foreground-service transitions. `ModernAccessibilityCapturer` separately acquires two real
  window frames without MediaProjection in 1.289 s. The modern WebView editor was not rerun because of the documented
  API 37 emulator WebView deadlock.
- Final legacy/API 29 receipt: API 24 runs one active real legacy-capture case and SDK-skips two in 2.470 s; API 29 runs
  the consent/audio and legacy-capture cases and SDK-skips modern accessibility in 8.904 s. API 25–28 and the complete
  manual overlay matrix remain uncovered. API 37 also passes focused real process-death, Main/off-Main recorder and
  repeated record/stop/close cleanup fixtures.
- In the fresh local API 29 AnkiDroid collection, a granted but absent Opus source returns sentence `MediaFailed` with
  no note mutation. Retrying the same preparation after creating the source transfers byte-identical decodable media;
  platform `MediaPlayer` reaches completion. Focused sentence tests pass 2/2 in 2.373 s and the whole core-Anki device
  suite passes 6/6 in 4.139 s. Headless completion is not physical audibility, and desktop Anki remains unchecked.
- API 37 settled production export reaches a short native-heap plateau over 20 seven-second cycles in 142.747 s:
  6,621,600→6,620,768 bytes; descriptors are 104 for four samples then 103. A separate 40-cycle no-settle exporter profile
  grows native 6,628,256→7,036,736 and FD 104→264, settling at 6,914,304/259: this is the known asynchronous Codec2-pool
  profile, not a new leak finding. Twenty settled cycles are not phone endurance or the whole-feature resource matrix.
- Final full build/unit/lint/androidTest-assembly/convention/release-vital gates pass in 1m50s (1,412 tasks), with
  231 core-Anki, 136 core-media, 354 overlay and 291 app unit cases. All 247 page cases pass. Logs are under ignored
  `testdata/local-research/audio-lifecycle-2026-11-26/`; final legacy logs are `capture-permission-final-api24.log` and
  `capture-permission-final-api29.log`. Test packages were removed and owned AVDs powered off.
- Remaining acceptance is physical audibility/source policy/routes/Bluetooth/headset, calls/lock/revocation with real
  speech, external-TTS self-exclusion, modern WebView editor acceptance, desktop Anki, UX/accessibility, power/thermal/
  unattended endurance, independent translation review and the minified device build. REC rows stay N/partial as
  recorded in the test model. Music-only gap detection remains deferred.

## API 30 Ogg muxer native-leak diagnosis (2026-11-26)

- Added opt-in isolated codec/container allocation fixtures; production source did not change. After warm-up and 40 measured
  cycles, Ogg `muxer-write` grows native heap by 1,133,616 bytes whether writing every packet or only one, while codec-only,
  muxer-without-stream, and extractor lifecycle controls grow by only 13,008, 1,616, and 12,544 bytes respectively.
- The full production exporter grows by 1,282,400 bytes and remux by 1,138,896 bytes over the same matrix. This confirms a
  fixed approximately 28.3 KiB leak per started/written Ogg container on this API 30 x86 image, not growth per audio packet,
  missing `MediaCodec.release()`, Java finalization, or a file/descriptor leak.
- AOSP Android 11 and 12 destructors only `free(mOs)`; Android 13, 14, 15 and current main call `ogg_stream_clear(mOs)` first.
  This exactly matches the isolated libogg internal-buffer leak. It does not establish which vendor/security backports exist or
  guarantee a runtime plateau on every Android 13+ device.
- A 100-cycle one-second-settle exporter run continues growing without a plateau. Its old immediate-FD assertion fails at 75;
  the same short-settle FD effect was already identified as Codec2 asynchronous pool retirement. The API 30 20-cycle production
  exporter check with seven seconds per cycle passes its FD/thread assertions but retains the diagnosed native growth:
  3,420,480 to 3,972,624 bytes, descriptors exactly 59 and `Thread.activeCount` exactly 7. The thread count is only a
  Java/active-thread sample, not a native-thread census. The newer API 37 settled comparison is recorded above.
- No production GC, codec reuse, custom Ogg writer, format change or other workaround was introduced. REC70/71 remain open for
  physical long-session plateaus and the full comparative matrix; REC31/32/33/50/51 retain their separate partial coverage.

## Device lifecycle, local Anki and resource measurements (2026-11-26)

- Added test-only real process-death fixtures. A new PID removes abandoned PCM `.pcm`/`.tmp` and sentence Opus files,
  preserves unrelated files and keeps subsequent same-process staging creations; production source did not change.
- API 29 file-backed reset/restore passes two cases: AUDIO reset preserves capture, unrelated preferences and existing
  scan limits; restored invalid silence values fall back independently and `recordingEnabled=true` never auto-starts.
- At this earlier checkpoint a fresh API 29 package passed real screenshot/audio consent and shared projection; API 24
  showed only the Android 10+ recording explanation and own-playback passed. The newest section supersedes its remaining
  legacy-screenshot/modern-FGS gap with final API 24/29 capture and API 37 consent/FGS/accessibility receipts. API 25–28,
  real source/routes and the complete manual overlay matrix remain unverified.
- Official AnkiDroid 2.25.3, hash/signer verified, was used only in a fresh local API 29 collection without an account
  or sync. At this checkpoint all five core-Anki device cases passed, including text add/update and real sentence Opus
  transfer, byte equality, decoding, Without audio preservation and explicit replacement. The newer six-case suite adds
  real provider fault/retry and platform playback completion. Physical audibility and desktop Anki remain unchecked.
- API 30 media suite passes nine cases. The separate 30-minute export completed 86,400,000 frames to 9,810,093 Opus
  bytes in 282.176 s with 58,124 KiB peak PSS. PCM simulation retained at most 97,920,000 bytes/1,020 files and kept
  descriptors at 71; 20 record/stop/close cycles left zero audio files and descriptors at 71. This is emulator cached IO.
- Codec descriptors stayed flat, but native heap grew linearly over 20 encode-only cycles (3,419,472→3,972,064 bytes),
  with forced GC/finalization (3,419,904→3,973,216) and encode/decode (3,424,640→4,015,328). The following isolated
  diagnosis proves the API 30 x86 platform Ogg-container leak; the API 37 short settled run does not reproduce its slope.
  No production GC or speculative codec change was added.
- Full build/unit/lint/androidTest-assembly/convention/release-vital gates pass in 2m2s; all 247 page cases pass.
  Evidence is under ignored `testdata/local-research/audio-lifecycle-2026-11-26/`. Test packages/local collection were
  removed and owned AVDs powered off. REC31/32/33/50/51 remain N/partial; physical, unattended and full acceptance stay open.

## Silence settings validation and 27-locale parity (2026-11-26)

- Silence settings now share explicit ranges everywhere: minimum pause 100–30,000 ms and edge margin 0–2,000 ms.
  Invalid restored negative/overflow values independently fall back to the existing 1,500/150 ms defaults; setters and
  the data class reject out-of-range values. Compose, native editor guards and page input attributes use the same bounds,
  removing the app's former 10-second ceiling and the page's former 5-second/500-ms attributes. Defaults are unchanged.
- Replaced the 52 English `audio_editor_*` placeholders and seven English audio attachment-menu commands in each of the
  23 affected overlay locales. German, Russian and Japanese were already translated, so all 27 locales now have resource
  coverage. The remaining English-identical audit entries are formats, units, proper names or ordinary shared words.
  Android apostrophe escaping is normalized in the touched keys. This is not an independent native-speaker review.
- Two restored-invalid regressions were red before validation and now pass. Final checks: 231 core-Anki, 135 core-media,
  354 overlay, 291 app and 247 page cases pass with zero failures/errors. `TranslationsTest`, affected unit/lint/app/
  test-APK/release-vital gates pass in 3m32s (`settings-locales-final-gates.log`, ignored November 25 evidence).
- REC31/32/33/50/51 remain N: this was not a complete reset/restore, crash/restart, device or acceptance run. External-TTS
  transient writes, codec native memory, actual lifecycle/source/route checks, disposable local Anki, physical audibility/
  UX and unattended/endurance plateaus remain open. Music/VAD/neural processing stays deferred.

## Sentence export orphan cleanup and no-backup audit (2026-11-26)

- A process-scoped `SentenceAudioStaging` owner now removes only abandoned `screenlate_sentence_*.opus` files before
  creating its first export in `cache/anki-media`. Subsequent exports and pre-note Retry preserve current-process
  files. Failed orphan deletion rejects new creation and remains retryable; unrelated audio/extensions are untouched.
  The existing operation/pending-note owners still handle ordinary failure, cancellation and successful transfer.
- The no-backup audit found no configuration gap: the app manifest has `allowBackup=false` and
  `fullBackupContent=false`; data-extraction rules exclude every cloud/device-transfer domain. PCM already uses
  no-backup storage, while TTS/export/retry staging uses cache. No backup behavior changed.
- Final checks: 231 core-Anki, 132 core-media, 354 overlay and 291 app cases pass with zero failures/errors. Affected
  unit/lint/app/test-APK/release-vital gates pass in 1m55s (`resource-staging-final-gates.log`, ignored November 25
  evidence). The new cleanup cases use real temporary files, not a real process-crash/native run.
- Remaining F/G work includes external-engine transient writes, codec native and unattended/physical plateau
  measurements, broader lifecycle/fault coverage and settings/locale parity. REC31/32/33/50/51 remain N.

## TTS synthesis admission and result limits (2026-11-26)

- Private pronunciation synthesis now requires 64 MiB of prospective WAV space in addition to the existing 50 MiB
  safety reserve before creating its file or submitting text to the engine. After synthesis, playback accepts only a
  nonempty WAV no larger than 67,108,864 bytes and rechecks the 52,428,800-byte reserve. Existing operation ownership
  deletes rejected/cancelled/finished files; live-speech exclusion during capture is unchanged.
- The ceiling is a provisional resource bound, not an engine-quality or duration measurement. Android's external TTS
  engine writes the path outside Screenlate's write loop, so preflight/final checks do not prove a hard transient cap
  while it is writing. The existing five-second synthesis timeout and acknowledged stop remain the in-flight bounds.
- Preview inventory found no new code defect: replacement waits for the prior run before starting another, each run
  owns one 4,096-byte PCM read buffer and its sink, and the Android sink owns 4,096 padding bytes plus its platform
  AudioTrack buffer. This does not measure the complete native playback plateau.
- Final checks: 229 core-Anki, 132 core-media, 354 overlay and 291 app cases pass with zero failures/errors. Affected
  unit/lint/app/test-APK/release-vital gates pass in 2m18s (`resource-tts-final-gates.log`, ignored November 25
  evidence). No new native/device/endurance run. Codec native memory, external-engine write observation, broader
  cleanup/fault coverage and settings/locale parity remain; REC50/51 remain N.

## PCM queue pool released after capture stops (2026-11-26)

- `PcmStorageCoordinator.stop()` now closes the bounded block queue immediately after draining its accepted prefix.
  Sealing still prevents new offers, including from a capture worker that outlives the stop timeout; queued PCM is
  drained before closure and retained history/snapshots are not deleted. The capture scratch array remains owned by
  its worker until that worker exits.
- The production queue pool is 30 * 9,600 = 288,000 bytes. `PcmBlockQueue.retainedBytes` accounts for free, ready
  and borrowed arrays; after close, only an already borrowed block remains valid/accounted until its own close.
  Coordinator regressions prove the 2,000-byte configured fixture pool at start, zero queue bytes after an ordinary
  drained stop and byte-exact snapshot reads afterward. Queue coverage proves borrowed-buffer validity and release.
- Focused queue/storage checks pass. Final checks: 132 core-media, 354 overlay and 291 app cases with zero
  failures/errors. Affected unit/lint/app/test-APK/release-vital gates pass in 3m13s
  (`resource-queue-final-gates.log`, ignored November 25 evidence). No new native/device/endurance run.
- Next F work is preview/TTS workspace accounting and remaining codec native/aggregate plateau measurements, broader
  cleanup/fault coverage and settings/locale parity. REC50/51 remain N; this is not complete resource acceptance.

## Single waveform cache and bounded streaming analysis (2026-11-26)

- `SentenceRecorder` now retains one rebuildable waveform pyramid across current and leased contexts instead of one
  permanent pyramid per context. Switching context/source replaces only the cache; protected PCM and old readers stay
  intact. The existing 360,000-base-bucket pyramid remains below 2,880,000 float bytes, excluding object overhead.
- Silence and leading-quiet analysis are serialized per recorder and capped at 36,000 50ms windows (30 minutes).
  Window RMS now uses primitive arrays plus one primitive sorting copy and a read buffer of at most 8,192 bytes:
  at most 296,192 array bytes per active analysis, excluding returned cuts and small object overhead. Per-window objects
  and boxed sorting entries are gone; detector thresholds are unchanged.
- Analysis fills exact PCM16 input, refuses over-budget work before reading and propagates cancellation through both
  public analysis paths. A leased-session regression proves cache replacement preserves the old source bytes and close
  drops the cache. Two detector regressions cover pre-read budget refusal and cancellation checkpoints.
- Final checks: 132 core-media, 354 overlay and 291 app cases pass with zero failures/errors. Affected unit/lint/app/
  test-APK/release-vital gates pass in 3m22s (`resource-analysis-final-gates.log`, ignored November 25 evidence).
- Isolated API30 passes all 19 editor/crop/resize/touch cases in 28.723s after granting the test-only overlay appop.
  Test package removed; owned AVD powered off. This is not physical-source, long-endurance or complete-resource acceptance.
- Next F work is queue/preview/TTS workspace accounting and remaining codec native/aggregate plateau measurements,
  broader cleanup/fault coverage and settings/locale parity. REC50/51 remain partial.

## Bounded audio export workspace and retry (2026-11-26)

- `AudioExporter` now admits an export before codec creation using a conservative ceiling of two bytes per kept
  frame plus 65,536 container bytes, in addition to the existing 50 MiB free-space reserve. This is raw-PCM-based
  admission, not a compressed-bitrate estimate; the measured 30-minute Opus file remains 9,810,093 bytes.
- Every actual muxer write rechecks the output ceiling and reserve. Finalization repeats both checks because
  MediaMuxer can flush buffered bytes on close. The existing exporter caller still owns failed/cancelled output
  deletion, so a refused workspace leaves the editor in its existing Failed/Retry/Without audio state.
- Four workspace regressions cover pre-codec refusal, the exact PCM-plus-slack boundary, actual-write free-space
  rechecks and final flushed bytes/reserve. An overlay regression confirms that failed encoding retains the edit,
  Retry encodes again and failed transfer still reuses the existing encoded file.
- Final checks: 129 core-media, 354 overlay and 291 app cases pass with zero failures/errors. Affected unit/lint/
  app/test-APK/release-vital gates pass in 3m34s (`resource-export-final-gates.log`, ignored November 25 evidence).
- Isolated API30 `AudioExporterDeviceTest`: decoded cut fidelity and valid export after 16 failed container
  constructions pass in 2.275s. The runner reports `OK (3 tests)`, but the long maximum-duration case was skipped
  by its `longAudioExport` assumption; this is not a new 30-minute run. Test package removed; owned AVD powered off.
- Next F work is aggregate waveform/analysis/preview/queue/TTS memory and workspace accounting, broader cleanup/
  fault/device coverage and settings/locale parity. Codec native memory and unattended/physical plateaus remain open;
  this checkpoint is not REC50/51 or complete resource acceptance.

## Aggregate PCM admission and low-space writes (2026-11-26)

- `SentenceRecorder` now shares one process-local PCM byte/file ledger across current, stopped and leased old
  sessions. The existing provisional 128 MiB / 1,500-file ceilings are unchanged numerically, but are now
  aggregate limits instead of independent per-session allowances. New writes cannot evict protected old audio.
- `PcmHistory` reserves each complete byte write, rolls back its unwritten reservation after failure, reserves
  chunk creation and releases file/byte accounting only after actual deletion. Current/high-water counters make
  the arithmetic testable. Shared byte/file tests were red before enforcement and now pass.
- PCM write preflight requires free space for both the safety reserve and the entire next block. The old check
  omitted the block and was reproduced red with an injected filesystem measurement. A second fixture confirms
  that a later low-space failure preserves the exact already committed prefix.
- Final checks: 125 core-media, 353 overlay and 291 app cases pass. Affected unit/lint/app/test-APK/release-vital
  gates pass in 4m15s (`resource-storage-final-gates.log` under the ignored November 25 evidence directory).
- Next F work is aggregate RAM/cache and export/retry/TTS workspace accounting, broader cleanup/fault coverage
  and settings/locale parity. No new native/device/endurance run; this is not REC50/51 or whole-resource acceptance.

## Conservative silence proposals repaired (2026-11-26)

- The review's RMS 0.10 background / 0.22 louder-region fixture is now a permanent regression. It was red
  before the fix: the old 2.0 contrast gate admitted the signal while its 2.5x quiet threshold classified
  even the louder region as silent. Shared cut/leading-quiet analysis now requires 3.0x contrast and uses
  a 2.0x noise-floor threshold (with the existing absolute minimum). Uniform nonzero quiet audio and
  deterministic uniform noise abstain; a normal pause over nonzero background is still found.
- Manual cuts remain separate from suggestions and are preserved when fresh proposals are accepted. Manual
  edits, Undo, Refresh source changes, a new search and Dismiss invalidate obsolete page proposals. Native
  analysis checks both source and edit revisions, and Refresh cancels obsolete analysis work.
- Red evidence is in ignored silence-low-contrast-red.log and silence-stale-page-red.log under
  testdata/local-research/audio-repair-2026-11-25/. Final checks: 120 core-media, 353 overlay, 291 app and
  247 page cases pass. Affected unit/lint/app/test-APK/release-vital gate passes in 4m45s
  (silence-affected-gates.log). No new native/device or local-Anki run; those acceptance gaps remain.
- Next F work is the measured aggregate resource policy, cleanup/fault coverage and remaining parity audit.
  Do not interpret this detector checkpoint as full REC50/51 or whole-feature acceptance.

## Resume index consolidated (2026-11-25)

- Current sentence-audio source: `c2eced4f`; compact Dev delivery receipt: `e1e361dd`. Application code
  unchanged since the November 24 delivery. Start at the **Current resume instructions** section in
  `ai/notes/sentence-audio-handoff.md`; older checkpoints there are explicitly historical.
- Execution plan section 8 now distinguishes implemented transfer recovery/saved silence UI from the
  remaining detector/resource work and actual device/local-Anki/full acceptance. Next order and safety,
  build, branch and usage constraints are recorded. Music remains deferred.
- Owner requested confirming handoff completeness only; no further implementation or tests started.


## Compact Dev delivery after touch repair (2026-11-24)

- Source c2eced4f, committed/pushed to codex/sentence-audio-recording. Affected overlay/app unit and debug
  lint plus release vital lint pass in 4m25s (353 overlay/291 app unit cases). Final page suite 245/245.
  Native 19 cases plus final touch-layout rerun pass; test package removed and owned silent AVD off.
- assembleRelease plus lintVitalRelease using dev-release-c2eced4f.gradle pass in 2m2s. Frozen APK:
  testdata/local-research/builds/screenlate-dev-c2eced4f-min.apk, 25370420 bytes (24.2 MiB),
  com.vpr.screenlate.debug, Screenlate Dev, 1.1.0-c2eced4f-min, versionCode 10100, ARM64 only.
  R8 mapping preserved alongside as screenlate-dev-c2eced4f-min.mapping.txt.
- apksigner verifies; signer SHA256 matches previous Dev exactly:
  3d48893b7563cfa738335edcd9bcd0f148e4d76ef4086511b6eefb2d4e7c3d22.
  APK SHA256: dfe41a6470694b9f7984b40b3243c574b2284b5b1eac43042fde47102afffa88.
- No phone installation or owner Anki access. Owner-device finger comfort/audibility and previously
  documented full-feature acceptance remain pending; music work explicitly deferred.

## Sentence editor touch repair and compact Dev delivered (2026-11-24)

- Implemented the approved compact secondary-tool disclosure, directional waveform/overview gestures,
  26px free scroll gutters and persistent listening/mode, Refresh and completion actions. Compact portrait
  host is 55% available height; short-window padding/wave height keep the whole main waveform visible.
  Primary controls retain 44px minimum heights; playhead is a 22px dot with nonintercepting empty track.
- Fixed actual CSS hidden/flex conflict for cut edges/proposals, pointer ownership, overlap merging on
  release and reversible cuts outside trim. Saved silence parameter UI preserves zero margin, reads
  actual preferences and waits for pending writes before searching. Music work deferred by owner.
- 245 page cases pass. API30 isolated editor/crop/resize/touch: 19 cases pass; final short-layout touch
  rerun passes in 5.951s. Native swipes/taps and inspected screenshots verify scrolling/pan/dot seeking,
  disclosure/Cut/Undo. Nonzero PCM waveform and production AudioTrack preview/mode switch/pause,
  export/copy failure/retry/omit are covered. Physical audibility/finger comfort remain owner-device checks.
- Test package removed; owned silent headless AVD off. No owner app update or Anki collection access.
  Affected overlay/app unit and debug lint plus app release vital lint pass in 4m25s (353/291 unit cases). Same-key minified ARM64 Dev delivery is recorded below.
- Full silence abstention/resources/source/service/physical/endurance/local-Anki acceptance remains
  pending as recorded in the repair plan; this checkpoint does not claim all feature acceptance.

## Sentence audio: owner device feedback and UX investigation (2026-11-24)

- Owner reports preliminary real-device capture and attachment to an Anki note succeeded on the compact
  minified build. Preview playback is uncertain (not a confirmed failure or pass).
- Investigate cut handles/intervals escaping or colliding after changing outer trim, all editor buttons,
  and compact-panel touch/scroll usability. Owner requests usable scroll space without covering excessive
  screen area or shrinking controls below convenient finger targets. Preserve compact/expanded interaction.
- Owner answered: disclose secondary tools; combine directional waveform gestures with an expanded
  free scroll area; optional music handling means cutting music-only gaps between speech.
- Reproduced two active cut handles outside outer trim in production page without native bridge.
  Corrected visibility/drag bounds while keeping original cut coordinates for undo; wholly/partially
  trimmed cases and undo are covered. 239 page cases pass; native/touch verification is still pending.
- Layout/scrolling, multiple-cut collision, button audit and audible preview remain work items. No claim
  that this first geometry fix resolves all reported UX symptoms; no replacement APK built yet.
- Optional music idea is low priority: evaluate lightweight conservative pause proposals, no heavy
  source-separation models and no promise of reliable voice detection. No feature commitment yet.
- Follow diagnosing-bugs: reproduce exact symptom with production page before attributing cause or fixing.


## Corrected compact development APK delivered (2026-11-23)

- Owner requested the established minified ARM64 Dev package signed with the same local development key,
  for in-place update, and a full repair summary. Ordinary debug delivery below is superseded.
- No application source changed. Build checkpoint 3d2835b0 (source repair e32a3228). Recipe:
  testdata/local-research/builds/dev-release-3d2835b0.gradle. assembleRelease and lintVitalRelease pass
  (min-dev-delivery.log, 3m19s), with R8/resource shrinking and compressed native libraries/DEX.
- APK: testdata/local-research/builds/screenlate-dev-3d2835b0-min.apk, 25367696 bytes (~24.2 MiB),
  version 1.1.0-3d2835b0-min, com.vpr.screenlate.debug, Screenlate Dev, ARM64 only. Certificate matches
  the prior screenlate-dev-ea86ccb3-min.apk exactly:
  3d48893b7563cfa738335edcd9bcd0f148e4d76ef4086511b6eefb2d4e7c3d22.
- APK SHA256: be2b791b9734599ab959db2c6081875634c322a27f48165abe82f50bc2065552.
  Mapping: testdata/local-research/builds/screenlate-dev-3d2835b0-min.mapping.txt.
- Owner authorized this build/report despite the prior weekly stop, then reported resetting the limit.
  No reset was consumed by the agent. Finish delivery/report and stop; do not resume other repair blocks.
  Remaining work and verified code/test results are recorded below and in the repair plan.

## Sentence audio: editor transfer checkpoint and dev APK delivered (2026-11-22)

- Owner requests finishing this checkpoint and delivering the usual development APK before the usage
  limit. Do not start another repair block before delivery. Preliminary manual development testing is
  appropriate; remaining compatibility/endurance work does not mean the feature is only a prototype.
- Predecessors: waveform/status 0e450261 and core-Anki preparation 0de82257 are committed/pushed.
  Current code keeps one encoded edit and its source through failed pre-note media transfer. Retry
  reuses encoding and known successful attachment copies; changed edits replace staging. Without/Cancel
  retire copy work before cleanup, and pending-note staging is tracked before any copy/return suspension.
- Anki preparation does not mutate notes. Only its latest prepared revision can submit once; uncertain
  provider acknowledgement never renews that claim. Actual schema/deck/permission/effective target are
  rechecked. Without audio preserves the whole affected field, including mixed text, with a translated
  notice after update. Retry/error/notice additions are translated in all 27 locales.
- Actual URI regression reproduced cache-root staging outside FileProvider paths. Encoding now uses the
  existing Anki media directory via its shared helper; provider permissions/paths were not broadened.
- Rejected opening while the screen sleeps reproduced a 3s owner-join timeout. The operation now cancels
  child work before returning. Editor messages/timers reset between operations and on Retry.
- Gate: 226 core-Anki, 353 overlay, 291 app and 237 page cases pass. Affected unit/lint/app/test-APK/release-
  vital gate passes (transfer-and-sleep-final-gates.log, 4m37s). Isolated API30 passes all 18 editor/crop
  cases in 22.846s, including actual FileProvider URI, copy failure/Retry/Without/Back, sleeping display,
  initial refinement, source restart and resize. Test package removed; owned silent headless AVD off.
- Source checkpoint e32a3228 is committed/pushed on codex/sentence-audio-recording. Ordinary
  assembleDebug passes (dev-delivery-build.log, 1m). Frozen artifact:
  testdata/apk/Screenlate-Dev-1.1.0-e32a3228.apk, 106969038 bytes, version 1.1.0-e32a3228,
  package com.vpr.screenlate.debug, label Screenlate Dev. apksigner verifies v2; actual manifest has
  minSdk 24/target 37 and arm64-v8a/armeabi-v7a/x86_64. SHA256:
  1311f49a4eed1fa4916a6005e855a71b7bde19f3101f44d83d603f9be5e4be78.
  No phone installation or owner Anki access. Stop this work block after delivering the artifact.
- Remaining: E real disposable local-Anki media playback/updates; F saved silence UI and conservative
  detection, settings/menu/unsupported-device parity, aggregate PCM/cache/staging/queue/FD/workspace
  resource policy and crash/pressure cleanup; G actual service/source/routes/TTS/current-platform/physical
  and full regression/endurance acceptance. Several older locale recording strings are still English
  placeholders outside EN/RU; the three new translated keys do not certify that older work.
- Product decisions remain binding. Latest weekly usage 97%; stop below 2% remaining, no reset credits.

## Sentence audio: waveform detail and live status (2026-11-22)

- Ready-refinement checkpoint a502846a is committed/pushed. Continue D/E/F/G without yielding.
- A bounded source-frame amplitude pyramid now builds once per context, appends only newly shown PCM
  and answers overview/detail queries without rereading the whole history for each pan. Base resolution
  is 5ms at 48kHz; maximum 30-minute admitted source uses less than 2.88MB of float storage, excluding
  object/allocation overhead. This is a cache bound, not whole-feature memory acceptance.
- The page sends a small viewport request; native retains one active and only the latest waiting request.
  Request/source identities reject obsolete detail. Opening no longer waits for a full-history waveform;
  unknown amplitude is drawn as a placeholder, not invented signal. Source/edit/export bytes are unchanged.
- Read-only retention/availability updates every second without refreshing shown bounds, rebuilding SVG,
  moving edits or granting allowance. Every capped Refresh explains exhaustion, including the final tail;
  manual Stop is distinguished from a duration/resource limit. Existing translated messages are reused.
- 116 core-media, 350 overlay and 236 page cases pass. New regressions are red then green for
  viewport/detail identity, metadata-only status and repeated cap feedback. Affected integration gate
  passes (waveform-integration-gates.log, 4m47s), final assets/lint/app/vital gate passes (1m7s).
- Isolated API30 passes 17 editor/crop native cases in 20.7s, including actual viewport/detail replies and
  new-audio metadata without moving shown bounds. Package removed; owned silent headless AVD off.
  These fixtures do not certify real source/system overlay gestures or aggregate resource acceptance.
- Weekly limit last read: 91% used; stop immediately below 2% remaining, no reset credits.
- Next: commit this coherent waveform/status block, then E retained draft/media-copy recovery,
  F settings/silence/aggregate resources, G actual service/source/device and full checks.

## Sentence audio: first selection across Ready (2026-11-22)

- Codec checkpoint 58e943e6 is committed/pushed. Continue remaining D/E/F/G autonomously.
- New Android fixture records quiet history, holds page Ready, then commits speech before releasing
  Ready. Production is red (ready-speech-native-red.log, 14.022s): initial leading-quiet refinement
  is not recomputed for the Ready snapshot. Two owner tests cover guarded one-shot refinement.
- Source-revision/command guards and Ready-snapshot refinement are implemented; 350 overlay owner
  cases pass. Native two-case run confirms the quiet→speech path now works, but exposed in-flight edit
  replacement (100800→328800 frames, initial-inflight-native-red.log, 17.312s).
- Ready now admits its command sequence. A separate initialSequence on both sides rejects late initial
  suggestions after editing/playback but preserves presentation-only actions. Grabbing a trim handle
  protects it before the first move; accepted suggestions redraw immediately. 233 page cases pass.
- 350 overlay and 233 page cases pass. Owner/sequence gate passes (initial-refinement-final-gates.log,
  2m23s); final asset/lint/app/test-APK/vital gate passes (initial-refinement-assets-gates.log, 50s).
  Actual source revision is captured before analysis awaits. API30 passes 17 native cases in 19.777s,
  including late speech and in-flight edit preserved through real export. Extra time is deliberate quiet/
  speech fixture waiting, not a comparable 15-case performance run. Package removed; owned AVD off.
- Next D bounded waveform detail/status. Then E media-copy retry with retained draft/source, F complete
  settings/resource policy, and G actual service/source/device acceptance. Commit this coherent checkpoint.
- The last action of the previous turn was rejected before execution by approval-review usage limits.
  Tools resumed after reset; latest weekly check was 87% used. The leftover owned emulator/test package has
  now been removed/powered off. No extra credits. Weekly stop remains less than 2% remaining.
- Pending documentation spacing corrections are harmless; preserve unrelated submodules/photos.

## Sentence audio: streaming encoder verification in progress (2026-11-22)

- Byte-reader checkpoint 6f7bf752 is committed/pushed. Continue D/E/F/G without yielding.
- PcmAudioEncoder now drives bounded exact PCM input, cumulative timestamps, one codec/container lifetime,
  cancellation checkpoints and independent overall/stall limits. AudioExporter uses it and cleans codec
  creation if muxer/config/start fails; every resource is attempted on final close. Input availability is
  non-blocking so pending encoded packets drain without the old avoidable 10 ms input wait per packet.
- 111 core-media cases and core unit/lint/test-APK gate pass (codec-fidelity-build.log, 38s). New deadline/
  cancellation regressions were red, then green. Candidate limits are 10s without progress and
  30s + 2x selected duration overall; actual long-clip measurement is pending, not a final measured policy.
- Isolated API30 AudioExporterDeviceTest passes 3 cases (-e longAudioExport true, codec-fidelity-native.log,
  306.08s total). Package removed; owned silent headless emulator-5556 powered off.
  Decoded head/middle/tail/cuts pass (192648 vs 192000 frames, 13.5ms extra tail, 21716 bytes).
  Sixteen failed container constructions followed by valid export pass, but FD count rose 78→92;
  descriptor diagnosis is resolved below. Long export completes 86,400,000
  frames in 303294ms, 9810093 output bytes; own-process baseline/peak PSS 33625/57880KiB. This follows
  earlier construction stress, excludes remote codec services and is not whole-feature resource acceptance.
- Two additional encoder unit cases (truncated-input cleanup and slow-progress overall deadline) were
  added after the 111-case gate now pass (113 core cases, codec-fd-build.log, unit/lint/test-APK 1m12s).
  Short FD loop is red: four identical batches yield [63,67,71,75] (codec-fd-native.log, 1.476s).
  Success-only also reproduces [63,67,71,75] (0.957s): growth is four ashmem descriptors per valid export,
  without new file/socket/looper handles. Waiting7s per batch gives [63,59,59,59] (28.35s), without forced
  GC; own-PID logs show Codec2 BufferPoolAccessor eviction/destruction. Immediate total-FD equality was
  a false signal for leaked run resources; F must account for bounded asynchronous platform caches.
  Temporary flags/GC/category probes and strict FD assertion are removed. Owned AVD/test package off.
  Rebuild the cleaned native test and run affected integration gates before committing this codec block.
- Final affected unit/lint/app/core+overlay test-APK/vital gate passes (codec-final-gates.log, 4m46s).
  Cleaned native rerun: 4 media tests in 3.76s and 15 editor/crop tests in 1.945s, including production
  AudioTrack→Main→WebView, real editor/export, resize and restart retention. Both packages removed; AVD off.
- Remaining D: waveform detail/status requests; audit first-selection refinement when new speech arrives
  between preparation and Ready (never overwrite a user command/edit). E must retain draft/
  PCM through retryable transfer UI; F includes full aggregate resource/settings policy; G actual sources/
  services/routes/gestures/physical acceptance. Do not claim encoder helper tests certify those gates.

## Sentence audio: byte-exact PCM reads (2026-11-22)

- Active-source checkpoint 3418a9ce is committed/pushed. Continue D/E/F/G without yielding.
- Reproduced single-byte reads bypassing cuts and odd waveform reads losing half-samples. Kept-range
  streaming now tracks exact source bytes; short/odd reads retain framing. Premature EOF in kept/cut
  data fails instead of accepting a partial result. Waveform/preview fill complete PCM frames and can
  reject cancellation during a fill; waveform failure cannot invent a quiet tail.
- 107 core-media tests and core lint pass (pcm-reader-gates.log, 52s). The codec adapter
  still needs the common reader, deterministic construction/cleanup, cooperative cancellation and a
  measured replacement for the fixed 30-second timeout. Native decoded fidelity remains pending.
- Then finish bounded waveform/detail/status scheduling, E transfer retry, F complete resources/settings
  and G actual service/source/device acceptance. Preserve unrelated submodule dirt and photos.

## Sentence audio: active source leases across restart (2026-11-22)

- Navigation/preview checkpoint ae7e4e8e is committed/pushed. Continue remaining D/E/F/G autonomously.
- Prepare reserves a metadata-only source lease before attachment choice. Pending-note retirement owns
  cleanup even when cancellation prevents the body from starting; it also retires the busy/menu UI then.
- A stopped session with live consumers remains addressable by its context ID after capture restarts.
  New scans use the new session. UI release/restart removes future old-scan eligibility without cancelling
  its active editor; old source status cannot claim that new-session capture is continuation.
- Replacement scans cannot invalidate a reserved same-session source. Context revocation/reservation uses
  one short metadata monitor; worker/IO calls stay outside it. Final consumer release retires only its
  original session. Recorder Close keeps live consumers, stops native input and revokes future acquisition.
- Current evidence: 103 core-media and 348 overlay cases pass, including old-session byte identity,
  new-session isolation, final cleanup/idempotent close and cancellation before Prepare starts. Affected
  unit/lint/app/test-APK/vital checks pass (source-lease-gates.log, 4m38s). Isolated API30 passes 15 tests
  in 2.198s, including export of the old editor after capture restart. Package removed, owned AVD powered off.
- E must extend PCM/draft ownership through its future retryable media-transfer UI. Current lease closes
  after successful file export/explicit omission, when the current editor has no remaining source work.
- Next D: waveform detail/status scheduling and streaming PCM/codec integrity/deadlines. F must account
  for retained stopped-session PCM as well as the new ring; G still supplies actual service/source/device gates.

## Sentence audio: source navigation and preview scheduling (2026-11-22)

- Continue D/E/F/G autonomously on codex/sentence-audio-recording. Lifecycle checkpoint 7d3be01f is
  committed/pushed. Preserve unrelated submodule dirt and untracked photos; stop below 2% weekly remaining.
- D navigation now uses the retained source span/start, not the absolute end frame. Zoom/pan/overview and
  trim/cut handles stay within short or nonzero-start sources. Old gestures and zero-width relayout cannot
  mutate a new draft or corrupt coordinates. Overview drag preserves grab offset; mode changes submit seek.
- AudioEditorOperation now owns one preparing preview plus one conflated replacement. Playback intent
  survives preparation, Pause invalidates it, and stale requests cannot start native output or move/stop
  newer page playback. Small Pause/terminal commands do not require a full edit packet.
- Red/green evidence: 101 core-media, 347 overlay and 230 page tests pass. Affected lint/app/test-APK/vital
  checks pass (navigation-preview-gates.log, 5m31s); final overlay unit/lint/native APK rebuild passes in
  1m23s. Isolated API30: 15 tests pass in 2.484s, including production Play/Pause, export, nonzero-start
  WebView navigation/resize and crop regressions. Test package removed; owned silent headless AVD shut down.
- Still D: source leases for an already active note/editor across capture restart (old scans must not gain
  new actions), bounded waveform detail/status requests, PCM/codec fidelity and measured deadlines. Then
  E pre-note transfer recovery, F resource/settings policy, G full service/source/device acceptance.

## Sentence audio: lifecycle ownership implemented (2026-11-22)

- Continue autonomously through D/E/F/G; do not yield between milestones. The weekly stop rule is less
  than 2% remaining, with no reset credits. Committed preparation/Ready/resize base is 5b027fcd; the
  lifecycle checkpoint described here has completed all affected gates and the final 32-case Notes test run.
- Token-bound finish/cancel-then-scan waits for all owned cleanup. Only successful note completion or
  explicit discard runs the queued intent; failed finish, stale token, host shutdown, external context
  closure and profile invalidation cannot launch it. Success auto-hide runs after retiring ownership and
  before scan intent, with a fresh scan-identity check, so it cannot dismiss a later lookup.
- Active-language changes cancel preparation. AnkiNotes announces the collection-mutation boundary only
  after media preparation, so profile/settings cancellation remains effective through copying; an already
  attempted write keeps its real acknowledgement. New and updated notes use the same boundary.
- Native Back uses the existing dirty-cancel page dialog, editor-only focus and API33+ predictive-back
  registration. Outside touches remain non-modal. A screen-off closes a focused editor; detached/non-
  interactive hosts reject late scan intent. Existing BubbleMenu resolves Save card and scan / Discard
  card and scan / Keep editing; unavailable/loading stages do not offer Finish. All strings cover 27 locales.
- Bridge rejection cannot leave Save stuck: oversized edit metadata is refused visibly before sending,
  malformed identified commands return an error/phase, and the old arbitrary 256-cut rejection is gone.
- Receipts: 345 overlay unit tests; 223 page tests; focused AnkiNotes boundary cases. Affected unit/lint/
  app/test-APK/release-vital gate passes (lifecycle-write-boundary.log, 3m3s). Final update-boundary test
  receipt is lifecycle-update-boundary.log (32/32, 56s). API30 isolated native rerun passes 4 tests in 1.979s: external
  editor Save + native Back, focus/non-modal flags/resize, crop rotation and one-shot external crop Finish.
  Test package removed and owned no-window/no-audio AVD shut down.
- C lifecycle software is implemented; acceptance still crosses E's pre-note transfer retry and G's real
  service/source/API33+ gesture/physical checks. Do not claim the old media-copy failure UI is recoverable.
- Next D: fix absolute source-start/end navigation/handles and short-source bounds, then bounded waveform
  detail/refresh/preview scheduling and streaming codec deadlines/fidelity. Continue E transfer recovery,
  F complete resources/settings and G actual acceptance afterwards. Preserve unrelated submodule dirt/photos.


## Sentence audio: preparation, Ready and resize (2026-11-22)

- Current owner authorization: continue through all remaining repair milestones autonomously, committing
  coherent checkpoints and keeping this file current. Do not return control between milestones. The
  account-wide weekly stop threshold remains less than 2% remaining; do not use reset credits.
- Note preparation now starts before the attachment menu. Identified Prepare/Commit/Dismiss commands
  reserve one PendingNoteController operation; the original word/values, sentence/source, language,
  scan/audio context, defaults and effective Anki target are captured before choosing attachments.
  A closed menu cannot commit later; recreated pages use independent random request namespaces.
  Screenshot capture/permission is deferred until explicitly chosen and uses the frozen source identifier.
- Split ScanAudioTimeline.prepareEditor from openEditor/Ready. Loading retains R and never spends E;
  matching page Ready admits E once and includes committed sound through that point. Waiting expiry
  during loading cannot grant E; duplicate Ready/reopening cannot replace edits or renew the allowance.
- Owned sentence preparation, loading, pending crop, editing, preview and export survive resize without
  docking or closing the scan. PopupController relayout changes only native geometry; JS redraw keeps
  draft, source/edit identity, cursor/mode and viewport. Ordinary screenshot-only rotation behavior remains.
  Dictionary/OCR updates cannot replace an active audio editor's page.
- Evidence so far: 100 core-media and 341 overlay unit cases pass; 221 page cases pass, including recreated-page identity rejection. Three isolated API30 native tests pass
  in 1.473s: production Ready/editor/PCM/Opus path; compact/expanded/collapsed resize; pending crop frame
  preservation. Test package removed and owned headless/no-audio AVD powered off.
- Full project gate passed (ready-prepare-full.log, 12m38s, single worker with report/cache
  output disabled after environment timeouts). Block committed/pushed as 5b027fcd. Continue C's
  Back/language/new-scan arbitration, followed by D/E/F/G.
  C is not complete; Anki transfer recovery, whole-feature resource accounting and physical gates remain.


## Sentence audio: operation and editor ownership (2026-11-22)

- Replaced AudioEditorController's shared context/edit/continuation with AudioEditorOperation: one result,
  owned child work, immutable normalized edits, source/edit revisions, one export and explicit terminal
  cleanup. Stale/cancelled exports cannot complete another editor; late files are removed off Main.
- Replaced primitive audio bridge calls with identified JSON commands and matching native replies. Play,
  Seek and Save atomically submit the current edit; append-only Refresh updates actual source bounds.
  Export remains visible and blocks editing until success/failure; failed encoding supports retry,
  Without audio and Cancel. Existing approved waveform, playhead and overview gestures remain.
- PendingNoteController owns the real crop/audio/note pipeline. Repeated Add cannot open a concurrent
  operation. Context closure cancels audio preparation while ordinary note writes keep their prior
  behavior. A remembered edit is promoted only after Added/Updated, not after export alone.
- Anki NoteTarget freezes effective configuration at the native Add request; duplicate policy, markers
  and write use it. Relevant settings changes cancel preparation with a 27-locale notice; default
  screenshot/remembered templates do not. A second check before note mutation prevents changed-target
  writes, while an attempted mutation retains its actual acknowledgement. No owner collection accessed.
- Regression evidence: 5 editor-owner tests, 3 pending-note tests, 3 new frozen-target Anki tests, one
  cross-scan media regression, 215 page tests. Two isolated API30 tests cover real WebView/Main transport
  and the production editor + real PCM/Opus export + confirmed-selection reuse. Full verification results
  and native logs are recorded in sentence-audio-engineering.md. Final full checks pass (3m34s);
  affected final unit/lint/APK/vital gates pass (42s). Three final API30 tests pass (1.285s), including
  shared playback and teardown without WebView resurrection. Test package removed; owned AVD powered off.
- C remains partial: original Add/hold snapshot before attachment chooser, operable-Ready admission,
  rotation/pending-crop rehosting, active-language invalidation, Back/dirty cancellation and new-scan
  arbitration are next. Anki media-copy recovery is still E; resource and physical acceptance gates remain.
- Continue on codex/sentence-audio-recording; preserve unrelated submodule dirt and untracked photos.


## Sentence audio: TTS and shared playback ownership (2026-11-22)

- Implemented shared `core:common` PlaybackCoordinator leases for pronunciation and sentence preview,
  without a reverse media/Anki dependency or external focus/player commands. Replacement invalidates old
  work and waits for native shutdown; failed/busy output retains ownership and declines replacement/capture.
- Capture protection starts before consent, transfers to actual input lifetime and survives failed Stop.
  Removed the singleton callback that captured OverlayController. While protected, TTS renders privately
  and plays at the configured volume once through Screenlate; there is no live-speak fallback.
- AudioPlayer owns preparation/output/temp files through Stop, cancellation, completion/error and stale
  callbacks. Initial cleanup removes only abandoned owned WAVs once. MediaPlayer stays on Main; engine IPC
  uses one bounded native lane. Stop requires engine acknowledgement plus the utterance's terminal callback.
- Regression evidence: original production AudioPlayer left a private WAV after Stop in the isolated API30
  fixture (native red). The repaired fixture also passes the live-utterance barrier check.
- Eight AudioPlayer and four coordinator JVM cases pass; core-media suite is 97 tests. New coverage includes
  shared preview/pronunciation replacement, stale seek/queued busy feedback, queue-drain protection and
  very short live speech completing before submission returns. All 12 popup playback tests pass, including
  cancelled dictionary lookup while the window stays hosted by the editor. Editor entry cancels queued
  auto-play/resolution and stops the current pronunciation before it can interfere with preview.
- Full assemble/unit/lint/test-APK/convention/release-vital checks pass (2m29s), plus 212 page tests.
  Final popup integration unit/lint/app/test-APK/release-vital recheck passes (1m45s); final pronunciation
  unit recheck passes. API30 native: private TTS cleanup/live-stop barrier 1 test (0.466 s), existing real
  preview/WebView/cleanup 2 tests (1.451 s), real MediaPlayer/AudioTrack mutual replacement 1 test (0.261 s).
  Interruption delivery is checked on Main, capture survives the switches and the old engine setting is
  restored. Logs: ignored `testdata/local-research/audio-repair-2026-11-22/tts-*.log`.
- Next: C's pending-note/editor operation identity and revision protocol. Physical external-engine/UID,
  route/mute/source policy, resources and C–G acceptance remain open. REC7/8/48/78 and the whole feature
  are not certified by the isolated software fixtures. Temporary test packages are removed and the owned
  host-silent emulator powered off after verification; no owner app/collection was opened.

## Sentence audio: terminal session retirement (2026-11-21)

- Facade-owned sessions now retire their owner/queue/ring after Stop or failure once no scan context
  remains. A stopped live context stays editable until its matching release; foreign releases do nothing.
  Existing snapshots/readers retain independent PCM leases after the worker retires. Final lease release
  deletes PCM and the empty owned session directory; ordinary history fixtures keep their caller-owned root.
- A failed but still-stopping native input keeps isCaptureActive true. Another source is still rejected until
  actual release, and pronunciation must not choose live external TTS based only on the Failed UI state.
- Three new facade regressions and the strengthened stuck-Stop assertion pass (94 core-media tests total).
  Red evidence: idle stopped ring remained on disk; stuck native Stop incorrectly reported no active capture.
  The Android Main fixture now requires automatic directory cleanup after release before explicit close.
- Full assemble/unit/lint/test-APK/convention/release-vital checks pass (3m24s); 212 page tests pass.
  API30 strengthened `SentenceRecorderDeviceTest`: both tests pass (1.915 s), including automatic storage
  cleanup on final context release and real silent AudioTrack→Main→WebView preview. Final test-APK/lint
  recheck passes. Logs: ignored `testdata/local-research/audio-review-2026-11-21/retire-*.log`.
- TTS file/output ownership is the next B item. Then continue C's pending-note/editor identity, incoming
  request coalescing and revision protocol. Resource accounting/physical/Anki acceptance remains open.

## Sentence audio: isolated permissions and cancelled consent hosts (2026-11-21)

- Screenshot-only capture no longer requests RECORD_AUDIO. Enabling recording with an existing projection
  asks only for missing audio permission; denial preserves that projection and its screenshot consumer.
  Permission-only results never enter getMediaProjection as if they contained a screen-capture token.
- System/manual Stop invalidate and clear the session before waking suspended consent callers. The native
  revocation scenario exposed the previous reentrant stale-session window. Each consent request now uses
  an independent ephemeral task: an immediately retried request cannot reuse the cancelled host still closing.
- Three new permission-policy JVM regressions pass; overlay unit/lint, app assembly and test-APK assembly
  pass. The independent API29 device fixture executes actual system consent, denial/retry, revocation while
  audio permission is pending, real screenshot frames and concurrent AudioRecord initialization. It saves
  no image/audio content and uses no owner app or collection. See engineering/test-model for final run evidence.
- The native regression is red with the former existing-projection early return restored, then green with
  the repair. API29's permission window is intermittently absent from UiAutomation's node tree; the fixture
  waits for the actual system activity and uses keyboard events with an explicit keyboard input source.
- B remains partial: TTS cleanup/own-playback arbitration, stopped-session retirement and physical capture/
  route checks remain, followed by C's operation/revision protocol. Other REC rows are not certified by this fix.

## Sentence audio: preview lifetime and Main callback repair (2026-11-21)

- Replaced shared preview stop state with owned playback generations. One retiring run must release before
  another sink opens; late source reads cannot revive output or clear a replacement's state. Facade retains
  an unreleased player instead of creating another one around it. Natural/error/cancel paths release sinks.
- Cursor uses native played frames, handles partial/failed/non-progressing writes, and drains the genuine
  tail before completion. API30 exposed a real short-stream startup stall; bounded native-buffer tail padding
  fixes it without changing logical source/edit/export frames. No gain or external audio-focus/player controls.
- Production callbacks use Main and revalidate generation at delivery. Progress retains one latest pending
  update rather than an event per frame report; no periodic native-position messages are posted to Main.
  Preview error feedback is localized in all 27 locales; UI cannot overwrite an immediate error with Playing.
- 91 core-media tests pass (7 additional preview cases); app/overlay unit tests and localization checks pass.
  Full assemble/unit/lint/test-APK/convention/release-vital checks pass; focused core lint/tests/assembly also
  pass after the final bounded native-wait adjustment. API30 `SentenceRecorderDeviceTest`: 2 tests pass,
  including real AudioTrack + WebView at 24,000 / 240 / 1 source frames through the production facade.
- Logs: ignored `testdata/local-research/audio-review-2026-11-21/preview-*.log`. Source is synthetic silent
  PCM, not a real spoken utterance or AudioRecord capture. Consent-purpose/TTS work and C–G remain open.
  Next fix screenshot-only versus recording consent, then TTS lifetime/own-playback arbitration and stopped
  session retirement. C must also coalesce incoming Seek/Refresh jobs and validate operation/view revisions.

## Sentence audio: serialized recording-session foundation (2026-11-21)

- Implemented on `codex/sentence-audio-recording`: one background owner now serializes recording commands,
  processing-clock advancement, timeline retention and PCM publication. Capture feeds a bounded pool;
  control admission is bounded too. No independent writer mutates the scan timeline.
- `SentenceRecorder` now suspends file/platform/worker work off Main and observes the backend's actual
  Starting/Recording/Stopping/Stopped/Failed transitions. Overlay settings/bubble/notification observe that
  state; async read failure cannot be overwritten by an unconditional successful-start dot.
- Failed and cancelled startup release transferred input; cancelled lease/context delivery cleans up.
  Stop exceptions and a provisional 2 s timeout report failure; another source is rejected until the old one
  releases. A rejected restart preserves the existing context. Stop/Start operations are serialized in overlay.
- Independent session directories and shared leases preserve old readers across restart. Initial abandoned
  PCM cleanup does not sweep live previous sessions. Changed H/R/E apply to the next scan without restarting
  capture; existing context limits remain frozen. Source creation, waveform/silence and encode work are off Main.
- 84 core-media unit tests pass, including 11 new regression tests; 212 page tests pass. An independent
  API30 `SentenceRecorderDeviceTest` passed from Android Main using real synthetic PCM files and off-Main
  source assertions. No projection/playback/owner collection used; owned silent read-only AVD powered off.
- Full project build/unit/lint/androidTest assembly/convention/release-vital checks passed during integration;
  the final retired-session idempotence fix was rechecked with core/overlay unit tests, core lint and test-APK
  assembly. Logs: ignored
  `testdata/local-research/audio-review-2026-11-21/repair-*.log`.
- A/B remain partial: next are preview-run ownership, real outbound WebView thread test, API29 consent-purpose
  isolation and TTS cleanup/self-capture checks. Editor protocol/operation identity, Refresh bounds, Anki retry
  and final resource/codec/physical-device acceptance are still open. No feature-complete claim or main merge.
  Also retire stopped-session storage/workers after the final context/reader ends; capture itself already stops.

## Sentence audio repair plan (2026-11-21)

- Owner authorized selective redesign in the review order. [Current execution plan](plans/2026-11-21-sentence-audio-repair.md)
  inherits every binding product decision and the approved prototype from the original plan; no new product
  question blocks the work. The approved prototype hash was rechecked and matches the original plan.
- Ordered milestones: regression foundation; session/preview lifetime and permission safety; pending-note/editor
  operation protocol; editing/Refresh/sample fidelity; Anki pre-note retry/omission; settings/silence/full resource
  accounting; device/endurance/regression acceptance. Every S1–S7/F1–F8 finding and additional gap has a gate.
- Registered REC75–82 as N for review regressions; REC1–74 and prior results remain unchanged. Actual device,
  codec/Anki playback and numeric resource-policy gates remain required, not assumed from green unit tests.
- Planning only: no production fixes or new test execution claimed. Next implementation starts with A then B
  on `codex/sentence-audio-recording`. Original plan/handoff now point to the current execution checkpoint.
- Documentation validation: local Markdown file targets exist; all 15 primary review findings have repair
  mappings; REC75–82 are unique and remain N; `git diff --check` passes. No device/Anki operations performed.

## Sentence audio branch audit (2026-11-21)

- Reviewed `codex/sentence-audio-recording` at `cfc637fa`, scoped from rebased handoff `c82be1e5`
  (same core/probe handoff content as `ba5bacd0`). [Full review](notes/sentence-audio-review-2026-11-21.md)
  separates Standards/Spec, reproducible bugs, additional gaps and selective repair boundaries.
- Stack/module direction is viable; full rewrite is not justified. Live-session ownership, thread/state
  synchronization and JS/native editor operation/revision protocol need selective redesign. Important
  current failures include preview/export divergence, inaccessible refreshed tail, stranded export errors,
  stale note completions, configuration/rotation lifetime violations and missing media-copy recovery.
- Confirmed three core defects with isolated regressions: asynchronous source failure leaves facade Recording,
  failed startup does not close source, and Refresh/writer interleaving throws the monotonic-time exception.
  Found direct playback-worker→WebView calls and Main-blocking IO/monitor ownership. See report for exact lines.
- Existing scoped unit baseline passes; restored normal core tests rerun successfully; all 212 page tests pass.
  Four review-only regressions fail as evidence (also reproducing near-total silence cuts over a louder signal),
  stored under ignored `testdata/local-research/audio-review-2026-11-21/`.
  No production code, device settings, playback or Anki collection changed. No implementation fixes claimed.
- Final assessment distinguishes code to retain, coordination/playback/editor operation logic to redesign,
  local adapter/settings fixes and a six-step repair order. Full source rewrite or UI framework migration is
  not justified by the findings. Current standard `core:media` suite has 73 passing tests; review regressions
  remain isolated evidence, not silently added failing tests in the normal source set.

## Honor background force-stop investigation (2026-11-20)

- Added a sentence copy button directly to the right of the translate button in the popup header (`popup.html`, `popup.css`, `popup.js`, `PageState.kt`): shown whenever the top source header is visible and a full sentence exists (regardless of whether sentence translation is enabled), copies the full sentence (`state.sentence`) on tap, and hides in compact mode, on pushed views (returning on Back), on message views, and when the sentence is blank (`SearchScreen`). Added `overlay_copy_sentence` across all 27 locales and documented under `Popup elements` in [docs/usage.md](docs/usage.md).
- Pinned the Continue button and hint at the bottom of `FirstRunScreen.kt` (`FirstRunConfirmBar` in `Scaffold.bottomBar` with `navigationBarsPadding()` matching `LanguageSetupScreen`) so users do not have to scroll past all languages on first launch; strengthened `FirstRunRequestTest.kt` (`onScreen = true` bounds/visibility check) and added cases `FR9` and `POP64` in [test-model.md](test-model.md).
- Two-axis `/code-review` (2 passes: Standards + Spec) passed cleanly after fixing header CSS grouping, JS schema doc comment, `FirstRunRequestTest` on-screen bounds assertion, and `FR9` test-coverage wording. Verified via `npm --prefix scripts/page-tests test` (199/199 passed) and `./gradlew assembleDebug testDebugUnitTest lintDebug assembleDebugAndroidTest :build-logic:convention:test` (`BUILD SUCCESSFUL`).

## Fresh-disabled/audio comparison and reported old baseline (2026-11-24)

- Owner supplied Nov 23 21:13 journal and confirms trying archived c129a5e7 plus audio 3d2835b0, both reportedly
  stopping. [Verified evidence and attribution limits](notes/oem-background-limits.md#fresh-disabled-and-audio-branch-follow-up-2026-11-24).
- New explicit PowerGenie: c834 fresh-disabled processes at Nov 21 19:12 and Nov 23 03:55; audio 3d2835b0 at Nov 23
  11:22 and 20:38. No new matching main CRASH/ANR or prior audio invariant exception. Other restarts lack exit records.
- Fresh-disabled processes never attached a catcher from startup and still died with stable low resources/FGS and
  exemption present. Clean-start control is now complete; outside-tap behavior is not a required trigger/remedy.
- The old c129 trial is owner-confirmed, but its new start rows/Nov 22 journal are absent. PID 23070 has an unassigned
  Nov 22 cached SIGNALED exit, not explicit PowerGenie. Preserve the distinction between report and verified reason.
- Common log path/source are unchanged between c129 and audio; missing-interval cause unresolved. Audio branch lacks
  the expanded monitor; no edits/merges to it. OEM/per-package policy is leading, without proof of global phone change.
- No further builds, app resource changes, reinstall or system mutation. Separate release remains an optional control;
  direct system-side read-only evidence needs the currently disconnected phone. Findings only, no runtime decision.

## Historical baseline APK identification (2026-11-22)

- Owner requested onset, last pre-onset Dev, a longer-lived older control, retained APKs and release suitability.
  [Verified chronology/artifacts](notes/oem-background-limits.md#historical-apk-baselines-and-release-comparison-2026-11-22).
- First explicit PowerGenie: 41155f1d, installed Nov 17 23:41, stopped Nov 18 02:01. Immediate predecessor c129a5e7
  ran only 2h46m until update; ee0d57cd is the strong 75h27m multi-day baseline. 486cf819 ran 7h29m on Nov 15.
  773efde3 had a CRASH and 229c72e3 REMOVE TASK/SIGNALED; do not call them free of all terminations.
- Verified original ARM64 Dev APKs and same signing certificate; copies of c129a5e7/229c72e3/486cf819/ee0d57cd plus
  inventory.json are prepared under ignored testdata/local-research/builds/baselines. c129a5e7 keeps numeric code
  10100 and the same exported Room schemas; older strong baseline ee0d57cd is code 10000, requiring separate rollback
  handling if selected. No installation/data reset or rebuild performed.
- Latest published release verified as v1.1.0 (Nov 15), downloaded unchanged and digest/signature checked. It is a
  separate com.vpr.screenlate package, so useful as secondary control with different data/OEM identity; old Dev is
  the cleaner same-package comparison. No experiment choice imposed; runtime scope unchanged.

## Disabled-window physical result (2026-11-21 evening)

- Owner's 18:10 export is c834fd65. [Experiment result](notes/oem-background-limits.md#disabled-window-experiment-result-2026-11-21-evening).
- PID 19274 still receives PowerGenie inactive clean at 14:26:43.317, after the catcher had been absent for 71 minutes.
  This rejects continued catcher presence as a necessary condition; removal did not prevent this cleanup. Catcher
  existed briefly at startup, so the next process is the cleaner fresh-start control.
- Last recorded screen-off is 14:15:13.394, 11m30s earlier, not 2-3 s. OEM duration instead points near the last
  activity pause at 13:15:49. Activity task removal is recorded; owner does not remember the action, so provenance
  stays unknown. Foreground service continues and source has no stop on task removal.
- Final 15-minute main PSS 209-210 MB, low CPU, stable threads/FDs and about 4 GB available system RAM do not support
  resource escalation. Standard exemption/actual FGS remain present. Total retained PowerGenie exits now 21.
- Current PID 28278 at 18:10 starts with outside-tap already OFF and never attaches the catcher through export;
  continued ordinary use supplies the clean-start observation without another build or periodic reopening.
- No app/system changes or new builds. Phone ADB is disconnected; system-side read-only evidence remains unavailable.

## Midday previous-build log follow-up (2026-11-21)

- Owner supplied the 13:07 export from 3a277a89 (logging-only), explicitly before optional-window removal; do not
  treat it as an experiment result. [Midday evidence](notes/oem-background-limits.md#midday-follow-up-on-the-previous-diagnostic-build-2026-11-21).
- Two new PowerGenie exits: 12:11:26.077 and 12:59:15.889, 2.471/2.346 s after screen-off. Second process lived only
  6.878 s, with no activity-start/resume event. An hour of current-process lifetime is not required.
- First process made no scans or popup opens. Hidden catcher stayed attached; renderer disappeared without a reported
  renderer crash at 11:20:30, WebView stayed absent, and main lived another 50 min 56 s. Active OCR/WebView is not
  necessary for this incident. Final 15-minute main PSS 158-162 MB and low CPU do not support a resource escalation.
- Retained PowerGenie total now 20; November 21 has four. Current prepared experiment remains c834fd65 with the setting
  OFF. No application changes, rebuild, phone operations or optimizations from this analysis; physical result pending.

## Disabled outside-tap window experiment (2026-11-21)

- Owner authorized a test build that either removes the disabled feature's window or disables the feature, plus
  redesign analysis. Implemented no optional window/receiver while the existing setting is OFF; the option remains
  available and its stored value is preserved. [Experiment and alternatives](notes/oem-background-limits.md#optional-outside-tap-window-experiment-2026-11-21).
- Mode changes close the scan/dock and rebuild window order; the same WebView and OCR models remain loaded. Ordinary
  popup opens keep the existing fast window path. Dev logs report absent catcher as false/0x0.
- Regression fails on old code (two windows, expected one), passes after the change. 330 overlay JVM tests and overlay
  debug lint pass. Three API 30 popup instrumentation cases pass, including real WindowManager/input pass-through,
  consumed outside taps, bubble stacking and off/on/off lifecycle. Synthetic screenshot inspected.
- A real-window test uses APPLICATION_OVERLAY in its independent package rather than an accessibility token; no
  manufacturer selector/prevention claim. Natural overnight observation on the phone remains pending.
- Preferred later redesign candidate reuses the existing highlight layer as an active-only touch target, avoiding an
  extra window; a single popup/backdrop window is broader. ACTION_OUTSIDE would change the consume/cancel contract.
  No redesign, model unloading, resource tuning, audio-branch edits or phone-system changes were implemented.
- Final checks: 630 JVM cases (629 pass, one existing skip), three popup device cases, overlay debug lint and normal
  release vital lint pass. ARM64 minified Dev packaging succeeds, package/debuggable/ABI and signature verified.
- Code c834fd65 is pushed to origin/main. APK: `testdata/local-research/builds/screenlate-dev-c834fd65-outside-tap-min.apk`,
  version 1.1.0-c834fd65-outside-tap-min (10100), 32,588,514 bytes, same Dev certificate. Original partitioned R8 map
  retained beside it. APK SHA-256: 8A45A7AEF4EE40FB5FB54304E35F6B405118EF7CD10551466899AE350A73FF13.
- Owner phone not installed/modified. Own independent test package uninstalled, owned emulator stopped, temporary
  source junctions removed. Existing setting is preserved: choose OFF for the experiment, use normally, export the
  complete journal after a natural disappearance or the overnight observation. No hourly reopening required.

## First affected build code audit (2026-11-21)

- Rechecked the owner's exact installed transition: c129a5e7 (November 17 20:55) to 41155f1d (23:41), before the
  first PowerGenie exit at November 18 02:01. [Source audit](notes/oem-background-limits.md#first-affected-build-source-audit-2026-11-21).
- The added outside-tap window is the strongest code candidate: attached even with its setting off, retained hidden
  on popup close. Related screen-off handling is conditional and closes only the popup, not either service.
- Crop preference synchronization is editor-scoped; no added periodic idle work or direct service-policy change was
  found. Neither static inspection nor chronology proves what the private OEM selector uses.
- No runtime changes or new tests/builds. Any no-catcher experiment remains subject to the logs-only decision and
  the owner's choice about temporary outside-tap dismissal loss; preserve models, WebView and warm responsiveness.

## PowerGenie exclusion feasibility and onset confirmation (2026-11-21)

- Owner requires persistent operation without hourly activity reopening and without sacrificing functionality or warm
  performance. [Primary-source option check](notes/oem-background-limits.md#powergenie-exclusion-options-source-check-2026-11-21).
- The retained log confirms the first PowerGenie inactive-clean exit on November 18 at 02:01:07.930, build 41155f1d.
  Counts by exit day: November 18 = 3, November 19 = 6, November 20 = 7, November 21 = 2. Before that, two main
  processes ran 75.46 and 74.60 hours and ended with package updates. This supports the reported onset, not proof that
  the contemporaneous catcher change caused it; other crash/task-removal exits existed earlier.
- Official HONOR consumer controls include manual launch, battery exemption and Recents lock; the first two already
  apply. Recents lock is explicitly documented against clear-all, not guaranteed inactive-clean exemption.
- HONOR MDM addPersistentApp is a real vendor-authorized persistent whitelist, but needs security permission,
  device-admin activation and HONOR certification; enterprise-account/mainland scope makes it unsuitable as an assumed
  personal/global-phone solution. No verified ordinary per-app ADB whitelist for this selector was found.
- Disabling an identified OEM component would be a separate, reversible-if-supported device-wide experiment, not a
  proven per-app fix. Package identity, shell permission and efficacy on this firmware are unverified; no ADB device
  is currently connected and no system changes were made. Recents-lock status was asked, not assumed.
- Source/documentation analysis only; no application changes, new builds, Anki access or runtime optimizations.

## Overnight force-stop evidence and popup telemetry correction (2026-11-21)

- Parsed the owner's new 2,523,077-byte log. [Detailed overnight findings](notes/oem-background-limits.md#honor-overnight-follow-up-2026-11-21).
- Two diagnostic-build main-process exits at 01:10:28.702 and 02:36:08.661 explicitly report PowerGenie inactive clean,
  2.294/2.627 s after screen-off. Foreground service and standard battery exemption are present; recognition jobs are
  zero and pre-exit CPU/memory are stable, with roughly 4 GB available system memory. WebView child identity is now explicit.
- The OEM duration points to the last activity pause plus 600/672 ms. Survived screen-off at 58 minutes versus stopped
  at 63 minutes strengthens an activity-background-age plus screen-off hypothesis; it does not establish the private rule.
- Corrected an instrumentation bug: normal PopupController.hide() did not clear popupVisible; the update was misplaced
  in detach(). The stale popup=true bit in the supplied trace must not be treated as a visible-window leak. Actual
  hiding and WebView retention were already correct. Added activity started/stopped/destroyed log events.
- PopupDiagnosticsTest reproduces the stale log on API 30 before the fix and passes afterward while verifying GONE,
  attached window proxies and the same retained WebView. All application optimizations remain deferred.
- 945 affected-module JVM cases and debug lint pass. New ARM64 Dev APK 1.1.0-3a277a89-min and its original R8 map
  are saved in this worktree under testdata/local-research/builds; package/debuggable/ABI/signature checks pass.
  Normal release vital lint passes; test package/emulator and temporary source junctions are cleaned up.
  No owner app/device changes or claimed PowerGenie prevention; all runtime optimizations remain deferred.

## Dev background diagnostics (2026-11-20)

- Owner selected Dev-only expanded logs, state events plus background minute samples, and no application
  optimizations in this change. [Binding scope and preliminary proposals](plans/2026-11-20-background-diagnostics.md).
- Added service/foreground/window/scan/screen/power-state events and process resource snapshots, interval CPU/elapsed/
  awake time, thread/descriptor counts and system memory state. No alarms, wake locks, recognized text or note data.
  Short state summaries accompany Android 11+ historical exits. Normal export requests a fresh background snapshot.
- Exit history retains main and external-process metadata; About selects the latest main-process exit. Memory is
  labelled last sampled, and USER_REQUESTED is no longer indiscriminately labelled force-stop.
- The sentence-recording stop crash has an exact mapping-based handoff in the plan and remains owned by that branch.
  No OCR/model/WebView lifecycle, dictionary result, existing HUD/About sampling or audio behavior changed.
- Verification: 1,245 JVM cases, zero failures/errors (four existing skips), affected-module debug lint, and one real
  API 30 independent-package instrumentation test pass. Physical OEM cleanup/latency acceptance remains pending.
- ARM64 Dev APK from e8124d7b is saved under original-checkout `testdata/local-research/builds/`, with matching
  partitioned R8 mapping. Package/signature/debuggable/ABI checks pass; normal release vital lint and five real-WebView
  tests pass. The page-only fixture omits unused MNN JNI due to an unrelated x86/elf_i386 native build failure.
- Test packages and the owned emulator are cleaned up. Implementation uses an isolated worktree from main;
  the sentence-audio checkout and its in-progress edits stay intact.

## Manual translation picker, settings search, and diagnostics (2026-11-20)

- Implemented on branch `features/translation-picker-settings-search-diagnostics` and merged into `main` (`46fd825d`):
  - **Manual translation service picker (`popup.js`, `LookupPage.kt`, `OverlayController.kt`, `PopupNotes.kt`, `PopupTranslationSession.kt`, `SentenceTranslation.kt`):**
    - Long-pressing either the header translation button or compact inline button in the lookup popup displays a menu with choices: Auto (cascade), Bing, Google, and Edge.
    - Choosing a service translates the current sentence with that specific service immediately (`explicitService`), displaying the service label in the translation card.
    - The chosen translation is session-scoped and seamlessly flows into Anki card export via `{sentence-translation}`. Selecting "Auto (cascade)" resets manual overrides and restores default automatic cascading. State clears automatically on popup dismissal or new scan.
  - **Deep live settings search across all categories (`SettingsIndex.kt`, `SettingsScreen.kt`, `SettingsRows.kt`, `SettingsIndexTest.kt`):**
    - Search action in the top app bar switches to an interactive search field with clear and back controls.
    - Deep indexing covers all 13 settings sections with real-time multi-token keyword, title, summary, and section matching, normalized for case and diacritics.
    - Clicking a search result navigates directly to the corresponding settings sub-screen (`onOpen(page)`). Summary text wraps naturally without truncation.
  - **Memory, CPU, trim, and process exit diagnostics (`ProcessDiagnostics.kt`, `DiagnosticsHud.kt`, `AboutScreen.kt`, `AboutViewModel.kt`, `ExitReasons.kt`):**
    - Real-time diagnostic tracking of PSS (Total/Dalvik/Native), Java Heap (used/max), Native Heap, CPU process time, `onTrimMemory` trim callbacks, and historical process exit reasons (`getHistoricalProcessExitReasons` / `REASON_USER_REQUESTED` force-stop) on API 30+.
    - Draggable floating semi-transparent HUD overlay toggleable in `AboutScreen` (debug/dev builds only) showing live memory metrics, CPU time, and overlay lifecycle states (`Idle`, `Scanning`, `OCR`, `Lookup`, `Translate`). Includes a convenient `✕` dismiss button.
  - **Code review:** Completed 4 iterative passes of two-axis code review (`/code-review`), finding and resolving all issues across standards (Kotlin formatting, diacritics, localized string cleanup, kotlinx JSON serialization, and `remember` in composables) and spec (accurate HUD lifecycle casing, session scoping, and cascade cache invalidation). All tests pass: 198 JS page tests, 100% Gradle unit tests, and lintDebug.
- Minified ARM64 Dev APK from `8849e5f7` (on `main`): package `com.vpr.screenlate.debug`, label `Screenlate Dev`, version `1.1.0-8849e5f7-min` (`10100`), `32,572,738` bytes, debug-signed, `application-debuggable`. SHA-256 `C283E0E392A9F496B632C23A537061A3182E17D20CE3D3CFD8E7951C910B0302`.
  - APK and R8 mapping (`screenlate-dev-8849e5f7-min.mapping.txt`) saved under ignored `testdata/local-research/builds/`.
## Sentence audio: Stop time race fix, window sizing and drag handle (`ea86ccb3`) (2026-11-20)

- Completed on branch `codex/sentence-audio-recording`:
  - **Stop Time Race Fix (`IllegalArgumentException: Elapsed time must not move backwards`):**
    - Fixed race in `PcmStorageCoordinator.stop()`: stop timestamp was captured before stopping audio source and draining writer thread; while writer drained queued blocks, it advanced `ContextRetention` with later timestamps, after which applying the stale stop timestamp caused `require(nowMillis >= lastMillis)` to throw.
    - Updated `PcmStorageCoordinator.stop()` to coordinate the final stop timestamp after the writer finishes draining (`maxOf(stopMillis ?: nowMillis(), nowMillis())`), retaining the entire accepted audio prefix and maintaining retention rules.
    - Added monotonicity guards in `ScanAudioTimeline.stop()` (`effectiveMillis = maxOf(nowMillis, lastSeenMillis)`) and `ContextRetention.stop()` (`effectiveMillis = maxOf(nowMillis, lastMillis)`).
    - Simplified `SentenceRecorder.stop()` to invoke `coord.stop()` without passing pre-drain timestamps.
    - Added unit test `stopCoordinatesWithWriterDrainWhenWriterAdvancesTime` in `PcmStorageCoordinatorTest`, reproducing the exact race and verifying clean shutdown and prefix retention.
    - Added boundary regression tests in `ContextRetentionTest` and `ScanAudioTimelineTest`.
  - **Overlay Editor Sizing and Window Dragging:**
    - Fixed audio editor window sizing in `PopupPlacement.audioEditorSize()`: allocates comfortable 65% screen height in portrait (88% when expanded) and 90%/95% in landscape, replacing cramped 35% dictionary popup height.
    - Added draggable window header with visual drag handle (`.sl-drag-handle`) and pointer capture in `audio-editor.js`, wired via `LookupPage.onDragWindow(dx, dy)` and `AudioEditorController.onAudioDragWindow` to `PopupController.dragBy(dx, dy)` bounded within screen margins.
    - Hid dictionary header (`.header[hidden] { display: none !important; }`) when audio editor opens, regaining ~40px of vertical space.
    - Hid floating bubble (`bubbleView.visibility = View.GONE` with `FLAG_NOT_TOUCHABLE`) while audio editor is active to prevent touch interception and accidental popup dismissals when nudging or dragging.
    - Fixed timeline display relative to actual retained bounds `[sourceStart, sourceEnd]` rather than raw session duration.
  - **Verification:**
    - Full project unit tests (`./gradlew testDebugUnitTest :build-logic:convention:test`) passed.
    - Page tests (`npm --prefix scripts/page-tests test`): all 212 tests passed.
  - **Dev APK build (`ea86ccb3`):**
    - Minified ARM64 Dev APK: `testdata/local-research/builds/screenlate-dev-ea86ccb3-min.apk` (25, 291,428 bytes, SHA-256 `D830D5C7703EEAE9A1E0A3252042342B3C7BA48A8A7BB06C3A723B426BD99CB2`), debug-signed with standard certificate (`3d48893b...`) for seamless in-place update.
    - R8 Mapping: `testdata/local-research/builds/screenlate-dev-ea86ccb3-min.mapping.txt`.

## Sentence audio: Two-way settings recording control and Dev update build (2026-11-20)

- Completed on branch `codex/sentence-audio-recording`:
  - **Shared Runtime Recording Control:**
    - Created `SentenceRecordingControl` bridge in `:overlay` connecting the UI/Settings layer to `OverlayController.startSentenceRecording()` and `stopSentenceRecording()`.
    - `AudioSettingsViewModel` now observes `sentenceRecorder.recordingState` directly, exposing real-time `isRecording: StateFlow<Boolean>`.
    - Toggling the recording switch in Audio Settings now initiates the actual Android `MediaProjection` consent flow via `ScreenlateAccessibilityService` and starts capture with the red dot indicator on the bubble, rather than merely writing a decoupled boolean to DataStore.
    - If the Accessibility Service is stopped when toggling recording from Settings, the user is alerted with a localized warning toast (`R.string.home_bubble_stopped`).
    - Added quick-navigation button from the `{sentence-audio}` missing-marker hint directly to Anki settings (`AnkiRoute`).
  - **Verification:**
    - Full project unit tests (`./gradlew testDebugUnitTest :build-logic:convention:test`) passed.
    - Page tests (`npm --prefix scripts/page-tests test`): 211 tests passed.
    - Translations test (`com.vpr.screenlate.TranslationsTest`) passed across all 27 locales.
  - **Dev APK build (`11f7e14a`):**
    - Minified ARM64 Dev APK: `testdata/local-research/builds/screenlate-dev-11f7e14a-min.apk` (25,289,416 bytes, SHA-256 `49EE24D28E8927E431AB27F28AB06E83204F1BB01D354C59658F8949CCF5A93A`), debug-signed with the standard Dev certificate (`3d48893b...`) allowing in-place update over existing install without data loss.
    - R8 Mapping: `testdata/local-research/builds/screenlate-dev-11f7e14a-min.mapping.txt`.

## Sentence audio: Code review fixes, docs, and validation (2026-11-20)

- Completed on branch `codex/sentence-audio-recording`:
  - Addressed code review feedback (Standards and Spec):
    - `AudioPreviewPlayer`: Seeking during active playback now seamlessly resumes playback from the new frame position without requiring a manual pause/play toggle.
    - `AnkiNotes`: Note creation halts and returns `AddResult.Failed` if sentence audio media export to AnkiDroid fails, eliminating silent card creation without requested audio.
    - `SentenceAudioAttachment`: Explicitly models `None`, `Attached(file)`, `Omitted`, and `Failed` intents in `NoteRequest`; updates preserve existing Anki fields when audio is omitted.
    - `PcmBlockQueue` / `PcmStorageCoordinator`: Replaced busy-wait sleep in the writer thread with timed wait/notify `poll(timeoutMillis)` in `PcmBlockQueue`.
    - `SentenceRecordingCard`: Default-editor switch, H/R/E limit controls, and silence search button remain visible and configurable on Android 10+ even when capture is currently stopped.
    - Preserved fragment accessibility: Stopping capture does not remove access to the current scan's preserved audio fragment.
    - Active audio editor scan guard: Warns the user with a localized toast if a new scan is triggered while the audio editor is open.
    - Low-amplitude warning: `AudioExporter` calculates normalized peak amplitude and warns if audio is very quiet (< 0.02), while allowing save/preview/without audio.
    - Duplicate Keep resolution: If duplicate update policy retains existing sentence audio, the audio editor explains before editing and offers "Continue without audio" or "Change settings" (which opens Anki settings and cancels the note).
    - Localized all UI strings across all 27 locales (duration +/- step controls, empty export toast, export failure toast, quiet warning, duplicate keep dialog, active scan warning).
    - `audio-editor.js` and `AudioEditorController.kt`: Dynamic label localization, empty export guard, and localized toast notifications on export errors.
    - `LookupPage.kt`, `PopupNotes.kt`, `OverlayController.kt`: Shared `defaultEditor` preference correctly wired when `withAudio` is not explicitly set.
  - **Phase 7 (Docs & Validation):**
    - Updated `docs/architecture.md`, `docs/development.md`, and `docs/usage.md` with sentence audio recording, overlay editor, and Anki pipeline details.
    - Updated `ai/test-model.md` run log and REC cases.
    - Verified with full unit tests (`./gradlew testDebugUnitTest :build-logic:convention:test`), page tests (`npm --prefix scripts/page-tests test`: 209 tests passed), and lint checks (`./gradlew lintDebug :app:lintVitalRelease`).
  - **Dev APK builds (`c7e9b08e`):**
    - Minified ARM64 Dev APK: `testdata/local-research/builds/screenlate-dev-c7e9b08e-min.apk` (25,289,512 bytes, SHA-256 `6B4442B0932114705FA56A4BFB0FF1C3004AC610AC8EF33D2AE6CF19C8E2308F`), debug-signed with the standard Dev certificate (`3d48893b...`), identical to previous worktree Dev builds for direct update over the existing installation, with R8 mapping `screenlate-dev-c7e9b08e-min.mapping.txt`.
    - Unminified all-ABI debug APK: `app/build/outputs/apk/debug/app-debug.apk` (106,779,886 bytes, SHA-256 `EC6382C0B1C56E4716F63E5CAE3D89F0A8DEAED535FFC0E389E6F2A884D4101A`).

## Sentence audio: Overlay editor UI, Kotlin bridge, Anki export and settings integration (2026-11-19)

- Completed on branch `codex/sentence-audio-recording`:
  - **Phase 4 (Audio Preview):** `AudioPreviewPlayer` with `AndroidAudioTrackSink` supporting play, pause, seek, mode toggle (Result vs Original), and progress tracking with unit tests.
  - **Phase 5 (Overlay Editor UI & Bridge):**
    - `audio-editor.js` and `audio-editor.css` strictly adhering to Android 7 WebView syntax baseline (Chrome 53, ES2016).
    - 10 new unit tests in `overlay/src/test/js/audio-editor.test.mjs`; all 206 page tests pass.
    - Kotlin bridge in `LookupPage.kt`, `PopupController.kt`, `PopupNotes.kt`, and `AudioEditorController.kt` coordinating timeline updates, silence search, pause cuts, preview playback, outside-touch pass-through, and Opus export.
  - **Phase 6 (Anki Pipeline, Presets and Settings):**
    - Added `{sentence-audio}` marker to `FieldTemplate`, note presets and inference.
    - Updated `AnkiNotes.add`: exports sentence audio media via `anki.addMedia` into `values["sentence-audio"] = "[sound:...]"`. When updating an existing note without sentence audio, fields containing `{sentence-audio}` retain the existing note's field value instead of being cleared or overwritten.
    - Created `SentenceRecordingCard` on Audio settings screen: Android 10+ recording toggle, shared "Audio editor by default" switch, 3 adjacent H/R/E duration step controls (30s increments, 30s–10min), silence search parameters dialog, info dialog, and conditional missing-marker hint; on Android 7–9, displays Android 10+ requirement notice.
    - Added shared "Audio editor by default" toggle in Anki settings immediately after "Screenshot by default".
    - Added 22 localized strings across all 27 locales; verified with `TranslationsTest`.
    - Added sentence recording preference keys to settings reset (`SettingsSection.AUDIO`) and backup preferences (`BackupSection.AUDIO`); verified with `SettingsKeysTest` and `BackupFormatTest`.
  - **Verification:** All project unit tests pass (`./gradlew testDebugUnitTest :build-logic:convention:test`), all 206 page tests pass, `assembleDebug`, `lintDebug`, and `:app:lintVitalRelease` pass without errors.

## Sentence audio: API 29 verified, storage coordinator, silence detection and export (2026-11-19)

- Continuing on `codex/sentence-audio-recording`.
- Completed runtime platform check on Android 10 (API 29) on isolated headless AVD with `-no-audio`:
  successfully captured 10 seconds of 48 kHz mono playback (480,000 frames in 9,997 ms, external tone amplitude
  ~2,066 vs excluded own tone ~0.47) while concurrently draining 74 screenshot frames (1080 × 1920) via
  `VirtualDisplay` and `ImageReader` over the **same** `MediaProjection` session. Confirms shared projection design.
- API 37 check: official `google_apis_playstore_ps16k` 16k page size image mandates 4096 MB RAM and triggered host
  Windows commit exhaustion (`System.OutOfMemoryException`). Documented as a host environment memory constraint.
- Implemented `core:media` live foundation:
  - `PcmStorageCoordinator`: manages separate capture worker and writer worker threads, coordinating `AudioSource`,
    `PcmBlockQueue`, `PcmHistory` and `ScanAudioTimeline`. Bounded memory queue, quota enforcement, safety reserve
    check, graceful drain on stop, and abandoned `.pcm`/`.tmp` file cleanup.
  - `AudioRecordSource`: concrete API 29+ `AudioRecord` wrapper with `AudioTimestamp` BOOTTIME calibration.
  - `WaveformSummary`: streaming peak-envelope downsampler for waveform rendering without whole-PCM copies.
  - `SilenceDetector`: implements >5 s leading-quiet detection with 150 ms margin for initial selection refinement,
    and >=1.5 s internal silence cuts with 150 ms edge preservation and dynamic-range abstention.
  - `AudioExporter`: single-encoder streaming Opus/Ogg export via `MediaCodec` and `MediaMuxer` on API 29+.
- 55 unit tests pass in `core:media` (including 11 new tests in `PcmStorageCoordinatorTest`, `WaveformSummaryTest`,
  and `SilenceDetectorTest`). Full project unit tests, all 195 JS page tests, convention tests and release vital lint pass.
- Pre-existing untracked files and submodules are untouched. Anki data is untouched.

## Sentence audio handoff checkpoint (2026-11-19)

- Owner requested a fresh-session handoff and stopping implementation when account weekly remaining usage
  falls below 2%. [Exact handoff](notes/sentence-audio-handoff.md) records branch, tested code, remaining work,
  commands, environment and that usage rule; account identifiers/actual usage values stay out of the repo.
- Branch `codex/sentence-audio-recording`: `51f0d44a` and `e2e92de6` are pushed. Latest probe adds optional
  shared projection screenshot/audio capture and API34+ full-display consent; build/lint pass, runtime
  API29/API37 checks are NOT completed. App recording UI/integration remains unimplemented.
- API29 image installed and isolated AVD created. Launch hit host Windows commit-memory exhaustion;
  API37 stayed offline, its owned PID 13292 was stopped for handoff. Original populated/corrupt AVD data is
  untouched. No intentional tone remains running; pre-existing API24 emulator 5554 was left alone.
- Resume from the handoff's next action after reading the binding plan. Do not restart the design or mark
  whole phases complete. Latest core validation remains 44 JVM tests, module lint/Android-test assembly;
  earlier full project checks and 195 page tests passed.

## Protected audio timelines and capture queue (2026-11-19)

- Continuing on `codex/sentence-audio-recording`; first verified milestone `51f0d44a` is pushed to origin.
- Added integer frame-clock conversion, session/scan context IDs, fixed displayed revisions with explicit
  Refresh, and bounded reusable PCM capture buffers. Overflow/discontinuity preserves the accepted prefix
  and prohibits resuming across a gap; source/input arrays and active reader buffers are isolated.
- 44 JVM tests pass, including combined timeline/actual-file retention across long reading and cap/ring
  rollover, stale-session rejection and concurrent producer/writer frame checks. Module lint and Android-test
  assembly pass. No app UI/recorder coordinator integration yet; phases remain partial.
- Next platform work: Android10/API29 shared projection and current API37 audio-only capture. API29 image
  installation is being prepared; all sound-generating test emulators use `-no-audio` and bounded sources.
- Resume references: [plan](plans/2026-11-19-sentence-audio-recording.md),
  [measurement/gate note](notes/sentence-audio-engineering.md). Existing unrelated submodule/untracked images
  are untouched. App and Anki collection data are untouched.

## Sentence audio implementation started on a separate branch (2026-11-19)

- Branch `codex/sentence-audio-recording` from `main` `5c1e5cce`; no app/UI/Anki integration yet.
  [Current plan](plans/2026-11-19-sentence-audio-recording.md),
  [engineering evidence and pending gate](notes/sentence-audio-engineering.md).
- Added `core:media` deadline/edit/initial-selection models and bounded PCM file history with immutable
  snapshot prefixes, independent reader leases, disjoint protected/ring retention, quotas and fault handling.
- Isolated API30 playback probe confirms external playback capture/local own-UID exclusion at 48/44.1 kHz.
  Current AAC probe loses its final partial block; Opus candidate preserves the end-marker but needs further
  quality/compatibility checks. Neither final codec nor production resource constants are claimed selected.
- Android storage test passed: accelerated 30-minute PCM writes, 97.92 MB maximum retained, 1,020 files,
  descriptors 52→52, cleanup to zero. This is not a power/flash or whole-app OCR benchmark.
- Owner clarified Android7–9 UI: only Android10+ availability text, no recording controls/activation/attachments.
  Added to binding plan/REC1. Owner also reported the probe's audible tone: stopped owned emulator and
  added a 30-second tone lifetime; further sound tests require a host-silent run and explicit cleanup.
- Phase 1 and Phase 2 are partial; remaining gates and exact resume work are in the plan/engineering note.
- Checks passed: 26 `core:media` JVM tests, its Android storage test, full `assembleDebug testDebugUnitTest
  lintDebug assembleDebugAndroidTest :build-logic:convention:test :app:lintVitalRelease`, and all 195 page
  tests. Updated probe APKs build/lint without errors. Repeated capture on API30 with `-no-audio` succeeds;
  automatic source release verified. Current owned emulator is silent (`emulator-5556`).

## Dictionary lookup fixes and nested definition tap-lookup (2026-11-20)

- Implemented on branch `features/lookup-fixes-and-tap-definitions` and merged into `main` (`e7287187`):
  - **Unambiguous reading-less entry merging (`ShownResults.kt`, `ShownResultsTest.kt`):**
    - Reading-less dictionary entries (`reading.isEmpty()` or `reading == expression` on ideographic headwords, e.g. from `wty-ja-ja` or `JMnedict`) merge cleanly into entries with distinct readings when all other entries for that expression in the lookup results share an unambiguous reading (`感心` -> `かんしん`, `思想` -> `しсоу`). If multiple readings exist (e.g. `つの` and `かど` for `角`), merging is skipped to prevent false conflation.
  - **Harmonic & average frequency suppression for reading-less entries (`YomitanSorter.kt`, `popup.js`, `YomitanSorterTest.kt`, `popup.test.mjs`):**
    - Suppressed aggregate (harmonic/arithmetic) frequency ranking on reading-less entries so reading-less duplicate cards cannot rank above full entries with readings. In `popup.js`, aggregate frequency chips are hidden on reading-less entries (`!term.reading` or `term.reading === term.expression && hasIdeograph`) while preserved on kana-only and non-CJK entries.
  - **Form-of reading filtering in deinflection (`form_of.cpp`, `HoshidictsEngineTest.kt`):**
    - When following `form_of` redirects (`item.lemma`): if the deinflected base form or reading had a known kana reading (e.g. `それた` -> `それる`), filtered out candidate lemmas whose non-empty reading mismatches the source reading (e.g. discards `逸れる` with reading `はぐれる`, retaining `逸れる` read as `それる`). Verified with native engine tests.
  - **Nested tap-lookup in definitions & examples (`popup.js`, `LookupPage.kt`, `OverlayController.kt`, `SearchScreen.kt`, `PopupAppearanceRepository.kt`, `PopupSettingsScreen.kt`):**
    - Added single-tap word lookup within `.definition-body`, `.glossary`, and `.example-sentence` via `caretRangeFromPoint`.
    - Differentiated tap lookups (`fromTap = true`) from explicit hyperlinks: empty lookups from taps silently do nothing and do not push disruptive error cards, while explicit links preserve the "No results found" card.
    - Added a user toggle `tapLookup` in Popup settings ("Lookup on tap in definitions" / "Поиск по тапу в определениях"), with full translations across all 27 locales.
  - **Code review:** Completed iterative two-axis `/code-review` passes (Standards + Spec) until zero critical issues remained (Pass 4: `SPEC FULLY SATISFIED, NO DEFECTS FOUND`, `NO STANDARDS VIOLATIONS FOUND`). Fixed Bengali script (`শব্দ`), German lookup terminology (`Nachschlagen`), circular callback delegation, and readingless aggregation checks across all languages.
- Minified ARM64 Dev APK from `e7287187` (on `main`): package `com.vpr.screenlate.debug`, label `Screenlate Dev`, version `1.1.0-e7287187-min` (`10100`), `25,094,923` bytes, debug-signed. SHA-256 `58091837CCCC6B9395939649C80A04BE9B57A01EBB083CB91D1813702AE82E4C`.
  - APK, R8 mapping (`mapping.txt`), and init script saved under ignored `testdata/local-research/builds/`.

## Sentence audio implementation plan ready (2026-11-19)

- Current plan: [plans/2026-11-19-sentence-audio-recording.md](plans/2026-11-19-sentence-audio-recording.md).
  Consolidates the complete accepted behavior and tested mockup, H/R/E state/deadlines, file/resource contracts,
  `core:media` boundaries, settings/Anki omission semantics, errors, seven implementation gates and validation.
- Resolved final details: initial scan−15 s / scan+5 s range, >5 s leading-quiet refinement with 150 ms margin
  and all-quiet preservation; 30 s–10 min/30 s duration controls; Back cancels both editor sizes; separate
  `core:media`. Defaults stay 5/5/2. Product questions are settled; format and numeric resource budgets are
  delegated to measured Phase 1, not claimed as tested. Localization targets all 27 current locales.
- Added 74 **N, unexecuted** REC cases to [test-model.md](test-model.md#rec-sentence-audio-recording), covering
  platform/capture, continuity/races, storage/faults, editor/UI, Anki/settings and physical-device endurance.
  Linked the historical discussion to the authoritative plan. No application or device/collection changes.
- Next implementation action, when requested: platform/format/resource feasibility gate; no production
  implementation has started. The shared generic Anki uncertain-commit redesign remains outside this scope.
- Planning checks: relative links resolve; REC1–74 are unique/contiguous; declared locale count is 27;
  `git diff --check` passes. No application builds or device tests were run for this documentation-only change.

## Audio playhead and overview mockup refined (2026-11-19)

- Replaced the filled seek bar with a dot attached to the playback-position line; both hide when outside the visible waveform. Added continuous overview-window dragging with no grab jump; tap navigation remains. Clarified relative visible-window times and the default-editor switch's ordinary-Add versus long-press meaning in both settings copies.
- Recorded accepted behavior and targeted browser checks in [notes/video-audio-mining-context.md](notes/video-audio-mining-context.md). Canonical preliminary limits remain 5/5/2; no Android implementation changes.

## Audio mockup approved with small settings edits (2026-11-19)

- Owner tested and approved the in-chat editor/settings mockup. Removed the static Anki field row from Audio recording settings and clarified the shared recorded-sentence/default-attachment switch title and hint in both copies.
- Recorded mixed-field Without audio preservation, old-scan audio ineligibility until manual rescan, unified duplicate/attachment menu, and scope deferral of the shared Anki uncertainty issue in [notes/video-audio-mining-context.md](notes/video-audio-mining-context.md). No app implementation changes.

## Continued audio correctness analysis (2026-11-19)

- Continued the owner-requested analysis after showing the mockup. Verified pinned Anki SDK can return null after note insertion, current fields/tags update is partial, and cancellation may lose a committed result; recorded truthful outcomes/readback/retry boundaries and event-order tests in [notes/video-audio-mining-context.md](notes/video-audio-mining-context.md).
- Recorded absolute-deadline/stale-timer, late-writer, context/first-editor, queued-scan and TTS start/stop invariants. Resolved four follow-ups: general Anki uncertainty stays outside audio scope; Without audio preserves the entire existing mixed sentence-audio field with explanation; audio is unavailable on a pre-recording scan until manual rescan; one long-press menu preserves existing commands and attachment choices.
- Documentation/source analysis only. No app, device or collection changes; no new plan/defaults chosen.

## Audio UI answers, mockup and parallel audits (2026-11-19)

- Recorded the owner's answers to all 32 UI/settings questions and four clarifications in [notes/video-audio-mining-context.md](notes/video-audio-mining-context.md): preliminary 5/5/2, adjacent controls on Audio, static red bubble dot, shared default switch on Audio/Anki, long-press attachment chooser, nested/expandable editor, playhead/pan distinction, silence 1.5 s/150 ms, no old-field migration, Anki-change cancellation and unity-gain/system-volume preview.
- Confirmed the existing Fill templates action already supports empty-only/all replacement. Owner also chose preserving existing sentence audio for Without audio updates and allowing full retained selections with export-workspace checks.
- Created and browser-checked the in-chat editor/settings mockup; no Android implementation or device measurements. At the owner's explicit parallel request, audited extra design/NFR issues, including partial Anki success/retry, stable chooser targets, API29 projection sharing, popup lifecycle overrides, file ownership, quotas, output fidelity and stress testing.
- File-backed PCM remains provisionally recommended; actual IO/power/seek/OCR measurements and a few exact UI/lifecycle details remain before an implementation plan. No app code, device or Anki collection changes.

## Remaining audio UI/settings questions sent (2026-11-18)

- Owner requested the rest of the UI/settings and behavior choices. Sent 32 questions in eight batches covering activation/placement, retention controls and preliminary values, storage/quality, editor flow/layout/gestures, cuts/preview/silence, Anki setup/duplicates and lifecycle/recovery. Full question inventory and pending status are in [notes/video-audio-mining-context.md](notes/video-audio-mining-context.md); first options are recommendations, not approvals.
- Recorded a verified proposed synthesize-to-file/own-player path for excluding external TTS pronunciation from all-source capture. Needs device validation and normal async/error handling; no app code changed.

## Whole audio-feature readiness audit (2026-11-18)

- Owner requested remaining product/technical gaps beyond retention. Audited capture-source selection, preview/focus/TTS contamination, editor lifetime/reuse, marker/presets, cancel/partial Anki failure, duplicates, supported lookup sources, storage/format, settings/docs and device/acceptance coverage in [notes/video-audio-mining-context.md](notes/video-audio-mining-context.md).
- Owner answered all eight foundational questions: all eligible internal sound except Screenlate, explicit retry/save-without on Anki audio failure, last confirmed clip suggested for another word of the scan, one active editor before a new scan, separate `{sentence-audio}`, cancellation cancels the note, mode stop preserves current protected audio, and screen/app-text scans only. Deferred UX and technical measurements remain recorded. Verified Android primary sources and current Anki/crop/player code; no other defaults silently approved.
- Documentation/research only; no application, device or Anki collection changes.

## Audio retention split into three stages (2026-11-18)

- Owner accepted separate bounded pre-scan history, waiting history through first audio-editor opening, and a one-time editor continuation allowance. Screenshot cropping belongs to waiting and does not consume editor continuation. Recorded stages, cap handling/races and added acceptance cases in [notes/video-audio-mining-context.md](notes/video-audio-mining-context.md).
- This revises the earlier shared post-scan allowance with one controlled stage transition. Repeated Refresh/editor opening/word changes do not renew it; an already capped context remains sealed. Existing stable editor, append-only Refresh, cap message, continuous global ring, optional listening and no joining across missing history remain binding.
- Durations (including the illustrative five minutes per stage), byte budgets, storage/format and settings/UI are unchosen; no implementation plan or application changes.

## Audio editor refresh and bounded retention discussed (2026-11-18)

- Recorded the owner's fixed-waveform/Refresh proposal, preview/scrub and multiple internal cuts, optional silence assistance, ring rollover, unattended growth, RAM/disk alternatives and failure handling in [notes/video-audio-mining-context.md](notes/video-audio-mining-context.md).
- Proposed an independent bounded global ring plus protected scan history with capped continuation, explicit refresh preserving edits, reversible original-coordinate cuts and proactive byte/time budgets. Five minutes and five additional minutes are examples, not defaults. Owner accepted first display through editor opening with a scan marker, Refresh appending while preserving edits, and proposed silence exclusions with optional listening. Owner also accepted retaining the protected fragment at its cap while the ring continues: Refresh first exposes all retained continuation through the limit, then explains that further additions are unavailable; repeated presses repeat the explanation. Joining across missing history is prohibited, including with confirmation; fresh ring history requires a separate context. The owner clarified the long-reading case (four and a half minutes can overwrite needed pre-scan audio). Owner accepted scan-time protection of history and bounded continuation, shared across word lookups, with editor/processing deferred until the card/audio workflow; moving between words creates no new snapshot. No implementation plan or numeric defaults approved.

## Audio buffer and continuation scenarios clarified (2026-11-18)

- Recorded the owner's completed visual-novel utterance and paused-video/mid-word continuation cases in [notes/video-audio-mining-context.md](notes/video-audio-mining-context.md), including natural speech pauses, missing subtitle timing, stale popup context, optional segmentation and deferred UX.
- Revised recommendation: C with continuous retained audio, scan-time context, reversible ranges and editable continuation joins. VAD can suggest edits but cannot identify sentences or distinguish player pauses reliably. Owner follow-up requires uninterrupted capture through popup and note creation: continuation extends the same history. A shared workflow for live mining and paused-video continuation is recommended; two scenario-specific interactions were also considered, with no UX selected. C remains tentative; no implementation or defaults approved. Automatic pause/resume and screenshot-history extensions are outside this discussion.

## Forced offline mode readiness and missing on-device OCR model handling (2026-11-18)

- Fixed missing on-device OCR model detection and UX under Forced Offline Mode (`appSettings.offlineMode = true`):
  - **Readiness (`LanguageInstallation`, `LanguageTestFixture`):** Combined `AppSettingsRepository.offlineMode` into `LanguageInstallation.observe()`, applied `settings.effectiveOcrEngines(offlineMode)`, added `InstallationStatus.offlineMode`, extracted `InstallationStatus.messageRes()` and shared `noDeviceOcrMessageRes(offlineMode)`, and returned `overlay_error_no_device_ocr_offline` when scanning while offline without a local model (while `TextSource.APP_TEXT_ONLY` screen scans stay ready and Camera `imageSource = true` still blocks and flags the missing model).
  - **Overlay scan (`OverlayController`):** Pre-scan check now blocks missing local models before taking a screenshot, while trying `screenReads.readAppText(generation)` first when `TextSource.APP_TEXT` is active so readable app text still works without an OCR model (tracking `screenshotSkipped` so Anki `{screenshot}` capture still works on demand). Reused `noDeviceOcrMessageRes(offlineMode)` in the `NoDeviceOcrException` fallback.
  - **Home screen & Camera (`HomeScreen`, `ScreenlateNavHost`, `CameraScreen`):** Home highlights non-ready status in error color when idle, replaces the cloud hint with `installation_device_missing_offline` when offline, and adds a direct "On-device model" button opening `RecognitionRoute(ocrModels = language.code)` when `needsDeviceModel` is true. `CameraScreen`'s readiness dialog routes and labels its action button via `blocked.status.needsDeviceModel` so combined dictionary+model gaps open Dictionaries instead of Models.
  - **On-device models dialog (`OcrModelsViewModel`, `OcrModelsSettings`, `RecognitionSettingsScreen`):** Observed `appSettings.offlineMode` (seeded from `cachedOfflineMode` to avoid first-frame flicker) to display `OfflineNoticeCard` (`ocr_models_offline_notice`) and disable model downloads (keeping switching/deleting installed models enabled, and guarding `download()` against offline mode). Allowed `RecognitionRoute(ocrModels = ...)` deep links to open the dialog via `allowOpen` even when `TextSource.APP_TEXT_ONLY` keeps the rows disabled.
  - **Localization, docs & verification:** Added `overlay_error_no_device_ocr_offline`, `installation_device_missing_offline`, and `ocr_models_offline_notice` across all 17 locales, updated `docs/architecture.md`, and added unit tests in `LanguageInstallationTest`. Completed two-axis `/code-review` (Standards + Spec) and fixed all verified findings. Full `assembleDebug`, `testDebugUnitTest` (including `TranslationsTest`), `lintDebug`, `assembleDebugAndroidTest`, and `:build-logic:convention:test` passed.
- Minified ARM64 Dev APK from `0fe5b2a6` (on `main`): package `com.vpr.screenlate.debug`, label `Screenlate Dev`, version `1.1.0-0fe5b2a6-min` (`10100`), `23,406,555` bytes, debug-signed. SHA-256 `cbaae5815593ae19fa1249f4cc9b1c8c55ddf5bac7ab883e31c413cf3a6ae28e`.
  - APK, R8 mapping, and init script saved under ignored `testdata/local-research/builds/`.

## Video audio mining context recovered (2026-11-18)

- Owner requested the deferred sentence-audio recording variants, approval status and implementation context.
- Consolidated the 2026-10-12 experimental branch (`origin/claude/gallant-hawking-pr16aj`, `a39dc968`), A-H concepts, C1-C4 editors, private sketch link, 2026-10-16 follow-up, current code seams and freshly verified Android requirements in [notes/video-audio-mining-context.md](notes/video-audio-mining-context.md).
- No recorded concept selection or implementation approval was found. The owner explored instant replay/manual trimming in detail; all defaults, UI, markers and scope remain proposals. Offline pronunciation packs are a separate backlog item.
- Research/documentation only; no application code or device state changed. Historical CPU, battery, latency and audio-only lock/call claims remain unmeasured or device-specific. Current legacy MediaProjection code is for screenshots, not an implemented audio recorder.

## Yomitan parity features and Anki UX improvements (2026-11-18)

- Implemented on branch `features/yomitan-features` and merged into `main` (`d2341119`):
  - **Anki UX fixes & markers (`AnkiSettingsScreen`, `AnkiNotes`, `PopupNotes`, `popup.js`, `note.js`):**
    - Restored 3-button `Segments` row (`PREVENT` / `OVERWRITE` / `NEW`) for Anki duplicate behavior.
    - Fixed `OVERWRITE` duplicate button icon mismatch: `AnkiNotes.duplicateIds()` shares `resolveUpdateTarget()` with `add()` so foreign-deck duplicates under `COLLECTION` + `duplicateScopeDeckOnly` show `+` instead of misleading `📖↻`; `PopupNotes.markNotes()` emits states progressively per entry (100 ms initial delay) while guarding in-flight `"busy"` entries via `addingEntries` and preserving `openableNotes` and button states across refined re-renders of the same word.
    - Implemented `{popup-selection-text}` (captured on `pointerdown` of `.action-add` before WebView clears selection) and `{clipboard-text}` / `{clipboard-image}` (`primaryClip` read on Main for Android 7–8 compatibility, stream/MIME/downsampled bitmap decode on `Dispatchers.IO`).
  - **Collapsible dictionaries in popup (`PopupAppearanceRepository`, `PageAppearance`, `LookupPage`, `OverlayController`, `SearchViewModel`, `SearchScreen`, `popup.js`, `popup.css`):**
    - Made `.dictionary-name` a compact toggle button with a rotating chevron that collapses/expands all sections of that dictionary, hides definitions and `.copy-definition`, and persists `popup_collapsed_dictionaries` in DataStore (backed up and reset under Popup).
  - **Harmonic / average frequency sorting & popup chip (`DictionaryEngine`, `DictionaryRepository`, `YomitanSorter`, `DictionaryLookup`, `BackupManager`, `DictionariesViewModel`, `DictionariesScreen`, `PopupNotes`, `PageState`, `popup.js`, `note.js`):**
    - Added `FrequencySort` sentinel modes (`HARMONIC_ID`, `AVERAGE_ID`) inside the Frequency section of `DictionariesScreen` when 2+ rank-based frequency dictionaries are enabled, backed up and restored by sentinel title (`__harmonic__` / `__average__`).
    - Sorts results by harmonic/arithmetic mean rank (skipping occurrence-based dictionaries) and shows the localized aggregate chip first in the popup (`Harm` / `Avg`, `Гарм.` / `Сред.`) via shared `NoteData.aggregateFrequency`, with `+N` expanding all individual frequency chips.
  - **Custom text replacements & spelling-variant merging (`LookupSettings`, `LookupVariants`, `MappedText`, `ShownResults`, `DictionaryLookup`, `YomitanSettings`, `YomitanSettingsImporter`, `YomitanImportCard`, `LookupSettingsScreen`, `LookupSettingsViewModel`, `popup.js`, `popup.css`):**
    - Added per-language `textReplacements` (`lookup_text_replacements`) with literal/regex/ignoreCase rules, guarded against ReDoS by both `BoundedCharSequence` (`MAX_REGEX_STEPS`) and a 50 ms wall-time daemon executor timeout (`TextReplacements`), compactly managed via a dialog with live async test preview in `LookupSettingsScreen`, and imported from Yomitan settings JSON (`translation.textReplacements.groups`).
    - Added per-language `mergeVariants` (`lookup_merge_variants`, shown for `LanguageSupport.hasCharacterEntries` languages) combining entries sharing matched prefix, normalized reading, and primary-dictionary glossary content (deduplicating glossaries by `(dictionary, content)`), displaying alternative spellings beside the headword with language-appropriate separators.
  - **Localization, docs & tests:** Updated all 17 locales in `app` and `overlay`, updated `docs/usage.md` and `docs/architecture.md`, and added Kotlin and jsdom tests (195 JS tests + full JVM unit tests, `lintDebug`, and `assembleDebugAndroidTest` passing).
  - **Code review:** Completed three two-axis `/code-review` passes (Standards + Spec) until zero critical issues remained, fixing collapsed copy-button CSS specificity, variant glossary deduplication with differing `termTags`, pushed-view note state isolation, Android libcore regex timeout + async preview, Android 7–8 main-thread `ClipboardManager` acquisition, `openableNotes` preservation on refined renders, and `addingEntries` busy-state race.
- Minified ARM64 Dev APK from `d2341119` (on `main`): package `com.vpr.screenlate.debug`, label `Screenlate Dev`, version `1.1.0-d2341119-min` (`10100`), `23,395,507` bytes, debug-signed. SHA-256 `a80cf2f46f9bda9c8c19eadf32e07af2581e43e927e9641967f715ebc1c3ade6`.
  - APK, R8 mapping, and init script saved under ignored `testdata/local-research/builds/`.

## UI microcopy audit, segmented button fixes, and 10 new interface locales (2026-11-18)

- **UI strings microcopy audit (`features/ui-strings-audit`, `41155f1d` & `88ed8bbc`):**
  - Audited and refactored all UI string resources across English (`values/`) and all 16 existing translations (`ru, ja, de, es, fr, it, ko, pl, pt, tr, vi, b+zh+Hans, b+zh+Hant, ar, fa, iw`) into concise, impersonal, nominal technical UI microcopy.
  - Preserved `?` on all 19 genuine confirmation dialogs (`AlertDialog` / `ConfirmDelete` + `eink_home_title`) while keeping non-dialog headers nominal.
  - Verified against Kotlin/Compose call sites via a semantic fidelity audit and 17 independent native-language reviewers (one per locale).
  - Audited all `Segments(...)` (`SingleChoiceSegmentedButtonRow`) controls after truncation appeared on `popup_copy_mode_meanings` ("Только значен...") and shortened long labels across locales (`popup_copy_mode_meanings` → "Meanings" / «Значения», `anki_scope_deck_root` → «Корневая» / "Stamm" / "Główna" / "Racine", `bubble_small_text_on_demand` → «По запросу», `bubble_aim_center` → "En el centro"); no layout redesign required.
- **10 new interface locales (`features/more-locales`, `d0cab252`, `cd997e10`, `8e493b39`):**
  - Added Indonesian (`values-in`, config `id`), Thai (`th`), Ukrainian (`uk`), Hindi (`hi`), Bengali (`bn`), Urdu (`ur`, RTL), Romanian (`ro`), Czech (`cs`), Hungarian (`hu`) and Greek (`el`), bringing interface coverage to **27 locales** (33 XML files, 2,187 keys each = 330 new XML files).
  - Updated `app/src/main/res/xml/locales_config.xml`, `LanguageOptions.kt` (`FLAG_REGIONS` for `in`, `hi`, `bn`, `ur`, `ro`, `hu`), `LanguageOptionsTest.kt`, and `TranslationsTest.kt` (CLDR plural rules + `in` → `id` mapping).
  - Translated all 10 locales via language-specific translators and reviewed each independently with a separate native-language reviewer subagent (including segmented button length checks, RTL conventions for `ur`, Greek `;` question marks for `el`, and kanji terms in `inflections_ja.xml`).
  - Updated documentation and GitHub Pages (`README.md`, `docs/index.html`, `docs/usage.md`, `docs/architecture.md`, `AGENTS.md`, `ai/notes/translations.md`) for 27 interface languages and 4 RTL mirrored locales.
  - Verified with full cross-locale integrity check (`27 locales × 33 XML files × 2,187 keys`, `0` count mismatches, `0` errors, `0` Google Lens mentions, `0` truncation warnings on 2/3/4-segment rows) and forced `:app:testDebugUnitTest --rerun` (`TranslationsTest`, `LanguageOptionsTest`).
- Minified ARM64 Dev APK from `8e493b39` (on `features/more-locales`): package `com.vpr.screenlate.debug`, label `Screenlate Dev`, version `1.1.0-8e493b39-min` (`10100`), `25,016,339` bytes, debug-signed (matching prior Dev cert `3d48893b...`). SHA-256 `f518a2878ab70f1e32fc3c01c5967b57d3dc936fcb073add9c6e22c90312f960`.
  - APK, R8 mapping, and init script saved under ignored `testdata/local-research/builds/`.

## Bubble aim dot color, outside-tap popup dismissal, and screenshot crop memory (2026-11-17)

- Implemented on branch `features/overlay-ux-fixes` and merged into `main` (`e1373f64`):
  - **Bubble aim dot color & contrast outline bug fix:** Separated `LayerView.aimColor` (bound to the effective bubble color in `OverlayController`) from `LayerView.primaryColor` (word highlight box, bound to the app theme seed). The aim dot now uses an opaque bubble color fill and inverts its outline to dark charcoal (`#1C1B20`) on light colors via `PaletteGenerator.bubbleForegroundColor`, while e-ink mode continues forcing a black dot with a white outline and restores cleanly when turned off.
  - **Close popup on tap outside:** Added `hideOnOutsideTap` (default off, key `popup_hide_outside_tap`) under Popup settings → Auto-hide. `PopupController` attaches a transparent full-screen `outsideCatcher` window directly below `page.container` (and below `bubbleView`), activating it only when the popup is visible and the setting is on. Outside taps close the popup and consume the touch without passing it to the app below, `ACTION_CANCEL` edge gestures are ignored, and `ACTION_SCREEN_OFF` + `PowerManager.isInteractive` guard against blocking the lock screen.
  - **Remember screenshot crop area:** Added global `CropAreaSettings` / `CropAreaRepository` in `core:anki` (`anki_remember_crop_area` backed up and reset under Anki; per-orientation normalized rects `anki_crop_portrait` and `anki_crop_landscape` reset under Anki). Added a synchronized switch under Settings → Anki → Adding notes (below "Screenshot by default") and a compact pill toggle above the bottom buttons in `CropEditor` for screen screenshots only (hidden for camera photos). Toggling keeps the current frame unchanged, serializes writes via `ToggleSync` without echo races, isolates DataStore errors, and reuses the last confirmed screen area separately for portrait and landscape (with "Whole screen" restoring as whole screen and "Frame" falling back to the word's paragraph).
  - **Localization, docs & tests:** Added localized strings across all 17 locales in `app` and `overlay`, updated `docs/usage.md` and `ai/test-model.md` (`BUB24`, `POP63`, `ANK51`), and added unit/instrumented tests (`LayerViewAimColorsTest`, `PopupAutoHideSettingsTest`, `PopupOutsideTapTest`, `CropAreaSettingsTest`, `CropInitialStateTest`, `CropToggleSyncTest`, `SettingsKeysTest`, `CropEditorTest`).
  - **Verification & reviews:** Completed three two-axis `/code-review` rounds (Standards & Spec), verifying and fixing all findings (bitmap recycling on cancellation, lock-screen `ACTION_SCREEN_OFF` + `isInteractive` guard, `ToggleSync` echo/reconciliation & error isolation, scan-close guard after `cropAreaSettings.current()`, wrapping pill label). Full debug build, all JVM unit tests (`TranslationsTest` included), `lintDebug`, `:app:lintVitalRelease`, `:app/:overlay/:core:anki:assembleDebugAndroidTest`, and all 186 JS page tests passed.
- Minified ARM64 Dev APK from `e1373f64` (on `main`): package `com.vpr.screenlate.debug`, label `Screenlate Dev`, version `1.1.0-e1373f64-min` (`10100`), `23,355,303` bytes, debug-signed (matching prior Dev builds). SHA-256 `36f180405642a1042ff7495c6bdb0b08d391d84f48df5cf15dcefccb020667dd`.
  - APK, R8 mapping, and init script saved under ignored `testdata/local-research/builds/`.

## Definition copy, Anki duplicate merge, and confirmation dialogs (2026-11-17)

- **Definition copy (`definition.js`, `popup.css`, `PopupAppearanceRepository`, `PopupSettingsScreen`):**
  - Fixed `ALL` mode plain text (`allText`): keeps list markers inline with nested content (no orphan `①` line breaks), respects inline `display` on `div`s, and separates `reference-label` from adjacent links.
  - Replaced raw Yomitan `<div>`-soup in `ALL` mode clipboard HTML (`cleanHtml`) with clean portable semantic HTML (flattened layout divs, stripped `<rt>`/`<rp>` so Android `Html.fromHtml()` does not mash readings into kanji, real `<b>`/`<i>`/`<a>`/`<br>`/`<ul>`/`<ol>`, external HTTP links kept, internal `?query=` links unwrapped, table rows rendered cleanly).
  - Added 3rd copy mode `DefinitionCopyMode.HTML` (`"html"`), copying raw dictionary HTML (without app-internal `<img>`s) as plain text (`ClipData.newPlainText`) for direct pasting into Anki card fields.
- **Anki duplicate behavior simplification (`AnkiSettings`, `AnkiNotes`, `PopupNotes`, `AnkiSettingsScreen`, `AnkiSettingsViewModel`):**
  - Merged redundant `DuplicateBehavior.APPEND` into `DuplicateBehavior.OVERWRITE` ("Update" / "Обновить"), matching Yomitan's 3-option model (`PREVENT`, `OVERWRITE`, `NEW`) with per-field `OverwriteMode` badges defaulting to `COALESCE`.
  - Added `DuplicateBehaviorSerializer` mapping legacy `"APPEND"` to `OVERWRITE` (and unknown values to `PREVENT`) for seamless backward compatibility.
- **Confirmation dialogs for destructive/overwrite settings actions:**
  - `AnkiSettingsScreen`: "Fill in suggested templates" now asks when any field is already filled, offering "Fill empty only" (`suggestEmptyTemplates`), "Replace all" (`suggestTemplates`), or "Cancel" (or "Replace all" / "Cancel" when no empty fields remain), and clears focus first.
  - `AudioSettingsCards`: "Reset sources" is disabled when already matching defaults and shows a confirmation dialog when modified; deleting a custom URL audio source (`source.type.hasUrl && source.url.isNotBlank()`) asks confirmation via `ConfirmDelete`.
- **Localization & verification:** Updated all 17 locales, verified with `TranslationsTest`, `StoredNamesTest`, `:core:anki:testDebugUnitTest`, `:overlay:testDebugUnitTest`, `:app:testDebugUnitTest`, `:app:lintDebug`, `:overlay:lintDebug`, and all 186 JS page tests passing.

## Camera photo rotation (2026-11-17)

- Added single-tap 90-degree clockwise rotation (↻) for captured and imported camera photos:
  - **Orientation Model:** Added `PhotoOrientation.rotateClockwise()` supporting all 8 EXIF orientation states with cyclical 360° rotation.
  - **Storage & Atomicity:** Implemented `PhotoDocuments.rotate(documentId)` in `PhotoStore` and `PhotoDao`. Updates orientation in Room, increments `recognitionRevision`, resets recognition state to `PhotoText.None`, and regenerates the thumbnail bitmap atomically. Handled Windows atomic rename overwrite semantics in `writeAtomically`.
  - **Recognition Lifecycle:** Added active recognition cancellation (`PhotoRecognitionJobs.cancel` and `CameraRecognition.cancel`) to prevent stale in-flight OCR results from overwriting newly rotated images.
  - **UI & Controls:** Added overflow menu item "Rotate 90°" / "Повернуть на 90°" (`camera_rotate`) using `ic_rotate_right` vector drawable as the first item under the three-dot overflow menu in `CameraScreen`.
  - **Viewer Invalidation:** Updated `PhotoViewer` remember keys to include `document.orientation`, ensuring immediate viewport refit and redraw when rotation occurs.
  - **Tests:** Added unit tests in `PhotoOrientationTest`, `PhotoStoreTest`, and `CameraViewModelTest`; verified full suite with `./gradlew testDebugUnitTest` and all 184 page tests passing.

## External links in popup (2026-11-17)

- Implemented configurable external link buttons for popup word entries on branch `features/external-links` and merged to `main`:
  - **Supported Services:**
    - Japanese: Google Images (`www.google.co.jp`), JPDB (`jpdb.io`), Nadeshiko (`nadeshiko.co`), and Immersion Kit (`www.immersionkit.com`). Jisho excluded per design.
    - Other languages: exclusively Google Images mapped to language-specific regional domains via `GoogleDomains` (e.g. `www.google.ru`, `www.google.de`, `www.google.fr`, `www.google.com`).
  - **Adaptive Layout:**
    - Single active external link: placed on the left of `.entry-actions` before Copy/Audio/Anki; wraps cleanly below the headword if horizontal space is constrained.
    - Multiple active external links: placed inside `.entry-info` immediately after frequency and pitch/transcription chips as an atomic non-shrinking group (`flex-shrink: 0`) so they follow the chips on the same line when they all fit, or wrap together onto the next row between the chips and the first dictionary name when they don't.
  - **Popup Settings Screen:** Relocated "External links" (`popup_external_links_title`) into the language card right above fonts (`FontChoice`), showing all 4 switches when viewing Japanese and only Google Images for other languages. Added explicit "Fonts" subtitle (`popup_font_title`) with divider above font settings. All links are disabled by default.
  - **Icons & Brand Design:**
    - Replaced Immersion Kit video-play icon with custom yuzu/lemon vector matching the site's brand favicon.
    - Replaced Anki `OverwriteMode.COALESCE_NEW` micro-text icon `ic_new_label.xml` with standard Material Design `auto_awesome` vector.
    - Sized multiple external link buttons in `.entry-info` (`1.6rem × 1.4rem`, `4px` radius, `1.05rem` SVG) to match `.copy-definition`, while single-link buttons in `.entry-actions` keep the standard action button size.
  - **Bug Fixes:**
    - Fixed Immersion Kit URL dropping query parameter by pointing directly to `https://www.immersionkit.com/dictionary?keyword=${expr}` (bypassing apex domain redirect).
    - Added missing `camera_rotate` translations across all 15 non-EN/RU locales so `TranslationsTest` passes cleanly.
  - **Localization & Tests:**
    - Localized strings across all 17 supported project locales; verified with `TranslationsTest`.
    - Unit tests in `GoogleDomainsTest`, `PopupAppearanceRepositoryTest`, `PageFontsTest`, and `SettingsKeysTest`.
    - All 184 JS page tests in `overlay/src/test/js/popup.test.mjs` passing. Full test suites passing in `:core:common`, `:overlay`, and `:app`.
  - **Code Review & Refinements:**
    - Added localized overlay action labels (`overlay_external_*`) across all 17 locales and plumbed through `PageState.labels()`.
    - Routed language capability checks through `LanguageSupport.hasJapaneseExternalLinks`.
    - Added fallback language scoping (`result.fallbackLanguage`) so non-Japanese dictionary results in Japanese lookup do not display Japanese-specific links.
    - Deduplicated action button DOM construction in `popup.js`.
- Minified ARM64 Dev APK from `86d146ed` (on `main` & `features/external-links`): version `1.1.0-86d146ed-min` (10100), 23,319,831 bytes, signed with the local debug key. SHA-256 `0893c51e56217d66779be8a70707ab3b936d8acd8d8b669420b77593e200b2c4`.
  - The APK, mapping and init script are under ignored `testdata/local-research/builds/`.

## About screen icon, license audit, and notice wrapping (2026-11-17)

- Added app icon to the About screen next to the app title in `SectionCard` (36.dp with 8.dp rounded corners, using `LocalDensity` for pixel scaling, aligned `Alignment.CenterVertically` with 12.dp spacing).
- Refactored `SectionCard` to support optional `leadingContent` with a unified title renderer, eliminating duplicate conditionals and redundant `Row` wrapping.
- Wrapped third-party notices (`NOTICE.txt`) in `LicenseScreens.kt` by removing horizontal scroll so that long text wraps to screen width and only scrolls vertically.
- Audited licenses across data and libraries:
  - Fixed missing license metadata in AboutLibraries for `cz.adaptech.tesseract4android:tesseract4android-openmp` via custom configuration (`app/config/aboutlibraries/libraries/tesseract4android.json`) declaring Apache-2.0.
  - Specified `LGPL-3.0-or-later` for `com.github.ankidroid:Anki-Android` (`app/config/aboutlibraries/libraries/ankidroid.json`) in AboutLibraries.
  - Moved Words.hk frequency from `NOTICE` top section to Third-party data (unbundled).
  - Updated status for JMdict, Jiten, and Kanjium in `ai/notes/references.md` from bundled to catalog download.
  - Conducted two-axis code review (Standards & Spec), addressed findings, and verified with all unit tests and 180 page tests passing.

## Senren scene switching, field appending and deck-scoped duplicate updates (2026-11-16)

- Implemented Senren (洗練) scene switching support, field appending, and safe deck-scoped duplicate resolution:
  - Added `DuplicateBehavior.APPEND` ("Дополнить") as a first-class duplicate handling mode alongside `PREVENT`, `OVERWRITE`, and `NEW`.
  - In `OverwriteMode.apply`, implemented automatic `<br>` separator for text fields while concatenating media tags (`<img>`, `[sound:...]`) and scene groups directly without extra line breaks. Added idempotency guard (`split("<br>").any { it.trim() == new.trim() }`) to prevent repeating identical sentences on accidental repeated taps.
  - Added target deck scoping (`duplicateScopeDeckOnly` toggle, enabled by default): when searching collection-wide (`duplicateScope == COLLECTION`), note updates and appends are confined to cards within the active target deck. If a duplicate exists only in an external deck, a new note is safely created in the target deck rather than mutating foreign cards.
  - Prioritized in-deck duplicate notes and resolved ties by newest note ID (`maxByOrNull { it.id }`), fixing Yomitan's upstream bug of overwriting the oldest card across arbitrary decks.
  - Added compact field header badge button (`[ ➕ Дополнять ▾ ]`) next to field names in `TemplateField`, conserving vertical space without redundant subtitle rows.
  - Added localized strings across all 14 supported locales; verified with `TranslationsTest`, unit tests, and all 139 page tests passing.
- Code review and verification fixes:
  - Made `OverwriteModeBadge` reflect `AnkiNotes.suggestedAppendMode` for uncustomized fields when `DuplicateBehavior.APPEND` is selected, keeping UI and backend defaults in sync.
  - Added `Modifier.weight(1f, fill = false)` to `Text(field)` in `TemplateField` so long field labels cannot push the overwrite badge off screen.
  - Hardened in-deck candidate scoping in `AnkiNotes.kt` to require notes to explicitly match target decks (`note.deckIds.any { it in targetDecks }`), ensuring notes with unknown decks create new cards in the target deck when `duplicateScopeDeckOnly` is enabled.
  - Enhanced `OverwriteMode.merge` idempotency check with `Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE)` to match XHTML line break variants (`<br/>`, `<br />`).
  - Updated KDoc in `AnkiSettings.kt` for `overwriteModes` and `duplicateScopeDeckOnly`.
  - Added unit tests for unknown deck notes and XHTML line-break idempotency; verified with `./gradlew testDebugUnitTest` and all 139 page tests passing.
- Minified ARM64 Dev APK from `909c98c6` (on `main`): version `1.1.0-909c98c6-min` (10100), 23,288,395 bytes, signed with the local debug key. SHA-256 `756f026b9d4cb95f814e9fc199e2cbed5ec8bf7327a323934538e59c9ec98931`.
  - Replaced cramped 4-segment row for duplicate behavior with a dropdown `Picker` displaying full option names and descriptions without clipping.
  - Added hint for `anki_duplicate_all_models` across all 17 locales explaining first-field searching across note types.
  - Fixed field append heuristics in `AnkiNotes.suggestedAppendMode`: word pronunciation fields (`WordAudio`, `expressionAudio`) correctly default to `COALESCE` (Keep), while sentence fields (`SentenceAudio`, `SentenceFurigana`, `SentenceTranslation`) and media context fields default to `APPEND`. Card generation switches (`SentenceCard`, etc.) default to `COALESCE`.
  - Replaced emoji icons in `OverwriteModeBadge` with Material Design vector drawables (`ic_add`, `ic_arrow_downward`, `ic_shield`, `ic_new_label`, `ic_update`, `ic_block`).
  - Removed Senren mention from Russian `anki_behavior_append_hint` string.
  - The APK, mapping and init script are under ignored `testdata/local-research/builds/`.

## Screenlate v1.1.0 released and pipeline resilience hardened (2026-11-15)

- Stable [v1.1.0](https://github.com/v1p3rrr/screenlate/releases/tag/v1.1.0) published. The annotated tag points to `be8b04b0`; the [release workflow](https://github.com/v1p3rrr/screenlate/actions/runs/43755405374) was triggered to build and publish the release APKs signed with the production release key.
- Root cause analysis and comprehensive fixes for pipeline failures:
  - **Lint checks:** Disabled AnkiDroid library's internal `"DirectDateInstantiation"` check in `disableAnkiDroidLintChecks()` (`ProjectExtensions.kt`) so release builds with AnkiDroid dependency pass `:app:lintVitalRelease`.
  - **Android 7 (API 24) compatibility lint:** Fixed 50+ API level compatibility issues caught by `lintDebug` when minSdk was lowered to 24:
    - `core:common`: Annotated `Base64Compat.JvmBackend` with `@SuppressLint("NewApi")`.
    - `core:photos`: Added Android 7-8 fallback using `BitmapFactory` in `PhotoImports.kt` to avoid calling `ImageDecoder` (API 28).
    - `overlay`: Guarded `AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY` (API 26), `WebViewClient.onRenderProcessGone` (`@RequiresApi(O)`), `Vibrator` / `VibrationEffect` (API 26/29), `Bitmap.CompressFormat.WEBP_LOSSY` (API 30), and `SystemFonts` (API 29) with SDK guards and fallbacks.
    - `dictionary:api`: Guarded `TextClassificationManager` (API 26/29) in `DictionaryLanguageDetector.kt`.
    - `app`: Added Android 7 fallbacks in `AppUpdates.kt` (`canInstall`), `UpdateCards.kt` (`ACTION_MANAGE_UNKNOWN_APP_SOURCES`), `OcrTestViewModel.kt` (`BitmapFactory` fallback for `ImageDecoder`), and `PopupAppearanceViewModel.kt` (`Typeface.createFromFile` fallback for `Font.Builder`).
  - **Instrumented test compilation:** Exposed secondary test constructors (`constructor` instead of `internal constructor`) in `DictionaryCatalog`, `DictionaryImports`, and `PopupFonts` so `:app:compileDebugAndroidTestKotlin` compiles cleanly across module boundaries.
  - **CI & workflow hardening:**
    - Updated `.github/workflows/ci.yml` to trigger on `features/**` and `languages/**` branch pushes in addition to `main`, so bugs are caught immediately during feature development rather than at release time.
    - Added `assembleDebugAndroidTest` to CI's Gradle step to guarantee instrumented test code is always compiled in CI.
    - Added `scripts/verify-release.sh` and `scripts/verify-release.ps1` for local pre-release verification (runs `assembleDebug testDebugUnitTest lintDebug assembleDebugAndroidTest :app:lintVitalRelease :build-logic:convention:test` + page script tests).
    - Updated `AGENTS.md`, `docs/development.md`, and `ai/notes/build-environment.md` with the full test and lint commands.
  - **GitHub Pages landing page:** Updated `docs/index.html` to reflect multilingual lookup across 62 languages and 17 interface languages, camera and photo lookup, expanded gallery with English and camera examples, and Android 7.0+ support.
- Merged feature branch `features/forced-offline-mode` into `main` (`d9422070`).
- The release contains:
  - **Forced Offline Mode:** Full on-device operation with socket-level network blocking (`OfflineInterceptor`), automatic lock to on-device OCR engines, pronunciation via cached audio or system TTS fallback, hidden online sentence translation, disabled update checks, and contextual offline notices across Dictionaries, Translation, and Audio screens.
  - **Color Themes:** Customizable color palettes for the app and floating bubble (presets, system wallpaper Material You colors, or 2D gradient custom picker dialog with achromatic pure monochrome support for black/white/grays). Dynamic palette variables injected into popup WebView CSS.
  - **Android 7.0+ Support:** Full compatibility backported to Android 7.0 (Nougat, API 24), including legacy `MediaProjection` capture consent, ISRG Root X1 TLS backport, vector drawables, and WebView compatibility.
  - **Popup & Anki:** Preserved scroll position during refined scan of the current word, duplicate note actions in the popup (`openAdd`, `openUpdate`), and "Screenshot by default" setting for notes.
  - **Home Screen:** Dynamic languages card button label showing "Manage dictionaries" when idle and "Installation status" during active tasks.
- Four APKs (`arm64-v8a`, `armeabi-v7a`, `x86_64`, universal) and full source archive are generated for Android 7.0 or newer.

## Forced offline feedback and popup scroll preservation (2026-11-15)

- Refined Forced Offline Mode UX and fixed draft promotion popup scroll jump:
  - Allowed localhost and loopback hosts (`localhost`, `127.0.0.1`, `::1`, `10.0.2.2`) through `OfflineInterceptor` so local custom audio endpoints continue working in offline mode.
  - Added dedicated `AudioError.Kind.OFFLINE_MODE` and `TranslationError.Kind.OFFLINE_MODE`, replacing obfuscated R8 class names with clear messages ("Forced Offline Mode is active" / "Включён принудительный офлайн-режим").
  - Added persistent informational banner in Translation settings screen when Forced Offline Mode is active.
  - Added informational banner `OfflineNoticeCard` in Audio settings screen when Forced Offline Mode is active, explaining that online audio sources are disabled and text-to-speech (TTS) or cached clips are used for pronunciation (even if TTS is not listed in sources). Added localized strings for `audio_offline_notice` across all 17 locales.
  - Deduplicated `OfflineNoticeCard` component across Dictionaries, Translation, and Audio settings screens.
  - Disabled "Check for updates" buttons with explanatory hints in both Dictionaries screen and About screen when offline.
  - Moved Forced Offline Mode switch in App Settings to sit cleanly between Backup and About, separated by subtle dividers.
  - In `PopupController` and `popup.js`, tracked word screen anchor bounds (`IoU >= 0.4`) and passed `refined: Boolean`: moving the aim point to another instance of the same word resets scroll to 0, while a refined whole-screen scan arriving for the current aimed word preserves scroll position and pushed link views.
  - In `HomeScreen.kt`, changed the languages card button from "Installation status" (`installation_open`) to "Manage dictionaries" (`home_dictionaries_open`) when no installation tasks are running or failed, keeping "Installation status" only while an installation is active or has errors. Verified with `InstallingTest`.
  - Implemented pure monochrome palette generation in `PaletteGenerator` and neutral color detection in `ColorMath.isAchromatic`: seeds of black (`#000000`), white (`#FFFFFF`) or neutral grays generate clean grayscale surfaces and high-contrast charcoal/silver controls without unwanted reddish-brown tint.
  - Added localized strings for all new options across all 17 supported locales; verified with `TranslationsTest` and all 180 page tests passing.
- Minified ARM64 Dev APK from `f1d57c1b`: version `1.0.1-f1d57c1b-min` (10001), 23,259,423 bytes, signed with the local debug key. SHA-256 `074dbdec40e4b21f3ed40b3e3a34e1dfdb587f96fd7d256afc6621c66aade9fe`. The APK, mapping and init script are under ignored `testdata/local-research/builds/`.


## Anki duplicate icon refinement (2026-11-15)

- Refined `openAdd` and `openUpdate` SVG book icons in `popup.js`:
  - Unified book geometry with the standard `open` book (`M12 6.5...`), trimming the top-right page (`v-6` instead of `v-13`) to carve space for badges.
  - In `openUpdate`, positioned the refresh arrow at the top pointing right (`M19.4 .7 21 2.3l-1.6 1.6`) with a horizontal entry (`h2`) and a lighter 1.5px stroke.
  - Verified with all 178 page tests passing.
- Minified ARM64 Dev APK from `116f4a11`: version `1.0.1-116f4a11-min` (10001), 23,243,907 bytes, signed with the local debug key. SHA-256 `75dbdc57e8441011c743b4d10232581901ba5d70b56f39ccf85a20b6fa5833d4`. The APK, mapping and init script are under ignored `testdata/local-research/builds/`.

## Forced Offline Mode implementation (2026-11-15)

- Implemented app-wide Forced Offline Mode (`offlineMode`) on branch `features/forced-offline-mode`:
  - Added `offlineMode` preference in `AppSettingsRepository` with instant synchronous cache access.
  - Implemented fail-safe `OfflineInterceptor` throwing `OfflineModeException` on any outbound network request through the shared `@Singleton OkHttpClient`.
  - Network status and imports online state immediately reflect offline status, silencing background dictionary downloads, app updates, and font downloads.
  - OCR automatically coerced to `OcrEngines.DEVICE`; cloud recognition requests skipped; engine selector locked with explanatory hint `bubble_ocr_engines_offline_locked`.
  - Sentence translation button completely hidden in popup and skipped for Anki note creation.
  - Audio pronunciations bypass remote sources, playing disk cache or falling back immediately to on-device `TextToSpeech`.
  - Added global Offline Mode switch at the top of App Settings with `ic_cloud_off` icon.
  - Added localized strings for `settings_offline_mode` and `settings_offline_mode_hint` across all 17 supported locales.
  - Verified with `TranslationsTest`, full unit test suite (`./gradlew testDebugUnitTest`), and all 139 page tests passing. Built debug APK.
  - Minified ARM64 Dev APK from `4d283d36`: version `1.0.1-4d283d36-min` (10001), 23,238,359 bytes, signed with the local debug key. SHA-256 `78bf33d2e6a3699cfc882d3a9f064ff69123f8f739f1c095c46b9f23e28b1b26`. The APK, mapping and init script are under ignored `testdata/local-research/builds/`.

## Dynamic OCR engine hints and Forced Offline Mode plan (2026-11-15)

- Added dynamic descriptive hints under OCR engine selection (`BOTH`, `CLOUD`, `DEVICE`) in `RecognitionSettingsScreen`:
  - `BOTH`: explains instant on-device draft + high-accuracy cloud text, with offline fallback if the network drops.
  - `CLOUD`: explains highest accuracy, device storage/battery savings, and internet requirement.
  - `DEVICE`: explains complete privacy, zero mobile data, offline operation, and slightly lower accuracy on complex fonts.
  - Added localized strings across all 17 supported locales; verified with `TranslationsTest` passing.
- Created architectural plan for Forced Offline Mode (`ai/plans/2026-11-15-forced-offline-mode.md`):
  - Confirmed decisions: toggle in App Settings only, hide popup translation button when offline, lock OCR engine selector to "Device" when offline, automatically fall back to on-device TTS for pronunciation when audio is not cached.
  - Fail-safe network interceptor (`OfflineInterceptor`) to guarantee zero socket/network leakage.

## Anki screenshot by default setting and card reorganization (2026-11-15)

- Added `screenshotByDefault` setting in `AnkiSettings` and reorganized note creation controls in `AnkiSettingsScreen`:
  - Combined screenshot behavior and duplicate handling into a unified "Adding notes" section placed above the note type and deck configuration ("Card"), so users do not have to scroll past extensive field templates.
  - Added "Screenshot by default" switch with localized hints explaining tap vs hold actions.
  - In `popup.js`, when `screenshotByDefault` is active:
    - Tap captures a screenshot area; hold adds note directly without picture.
    - For `DuplicateBehavior.NEW`, tap adds with picture; hold opens menu with "Open in AnkiDroid" and "Add without picture".
    - For `DuplicateBehavior.OVERWRITE`, tap updates with picture; hold opens 4-item menu: "Open in AnkiDroid", "Update without picture", "Add anyway", and "Add anyway, with a picture".
    - Button aria-label dynamically reflects default action (`addNoteScreenshot` vs `addNote`).
  - Added localized strings for all new options across all 17 supported locales; verified with `TranslationsTest`.
  - All 178 page tests and 278 Gradle unit test tasks passed.
  - Minified ARM64 Dev APK from `486cf819`: version `1.0.1-486cf819-min` (10001), 23,224,515 bytes, signed with the local debug key. SHA-256 `3f7a5f9ccf32d76ae259d296dd88a3c8dbc57f761ff148d1bcfd20cb86d5af3c`. The APK, mapping and init script are under ignored `testdata/local-research/builds/`.

## Anki duplicate icons and color harmonization (2026-11-15)

- Added dedicated icons for Anki duplicate behavior:
  - `DuplicateBehavior.NEW` displays a book with a small plus (`📖⁺`), tapping adds a new note, and holding opens a menu to view the card in AnkiDroid or add with a picture.
  - `DuplicateBehavior.OVERWRITE` displays a book with refresh arrows (`📖↻`), tapping updates the note, and holding opens a menu with options to view in AnkiDroid, update with picture, or force add a new card.
  - Duplicate cards in both modes receive the green highlight styling and preserve note IDs for AnkiDroid navigation.
  - Menu options localized in all 17 locales with full TranslationsTest coverage.
- Harmonized theme colors across overlay and popup:
  - `LayerView` now dynamically binds `primaryColor` to the app theme seed, recoloring the aim dot and word highlight box to match the active theme.
  - Dictionary name tags (`.dictionary-name`) in popup CSS now dynamically bind to theme container and on-container colors in light and dark modes instead of static violet.
  - Adjusted preset seeds: Cobalt blue to `#4169E1` (Royal Blue), Lavender to `#9333EA` (Purple/Lilac), and Teal to `#0097A7` (Cyan) to eliminate hue collisions with neighboring presets.
- Minified ARM64 Dev APK from `f09afda6`: version `1.0.1-f09afda6-min` (10001), 23,214,679 bytes, signed with the local debug key. SHA-256 `91c100e42565361f60ac4d70db9ab6c5e9bb99ae86a81378dc8515a15dbb4b30`. The APK, mapping and log are under ignored `testdata/local-research/builds/`.

## Cobalt blue and Graphite presets (2026-11-15)

- Added Cobalt blue and Graphite to the existing eight presets in the app and bubble color selectors.
  Both labels are localized in all 17 locales. Existing presets keep their saved IDs and colors.
- The palette tests include both new presets in light and dark mode, and storage tests verify their IDs.

## Adjacent control accent hues (2026-11-15)

- Generated palettes now shift the accent hue by 15° and keep neutral seeds neutral. The Violet preset keeps
  its original pink colors. Slider and radio accents use lightness to maintain contrast against their surfaces.
- JVM palette tests cover all presets, 216 custom colors around the hue wheel, custom violet, and neutral seeds.
  The full JVM suite passed 2,135 tests with four skipped. No emulator check was requested for this change.
- Minified ARM64 Dev APK from `b50f43d7`: version `1.0.1-b50f43d7-min`, 23,203,379 bytes, signed
  with the existing Dev certificate. SHA-256 `b1b1fb00ac05bdae7f2ae4dd3c49f6d53ab3dfc06e01f59351f53ad87e5558e1`.
  The APK, mapping and log are under ignored `testdata/local-research/builds/`.

## Dev review fixes and Android 7 verification (2026-11-15)

- Fixed the capture consent lifecycle, old WebView syntax and text formatting, and the API 26 bitmap-config
  check in ML Kit symbol alignment. System accent colors now reach the bubble and dictionary popup. Added
  contrast checks for custom palettes, shared the color picker's drag handling, and updated the usage guide.
- On the API 24 emulator, denial returned to the viewer, an unanswered consent closed after 30 seconds,
  and a new scan opened a fresh request. After granting access, MediaProjection and on-device ML Kit read
  a synthetic image. The dictionary popup rendered the fixture definition and matched highlight in stock
  WebView 69. Rotation produced a new 1920 x 1080 screenshot. The five real-WebView tests passed on API 24.
- JVM tests: 2,133 passed, four skipped. Page tests: 176 passed. Coverage on API 30+ in this run is
  limited to backend selection and JVM/page tests. The API 30 emulator is x86-only, and the API 37 image did
  not boot in the available environment. Physical Android 7 hardware and a full performance regression remain open.
- Local minified ARM64 Dev APK from `3609bd97`, package `com.vpr.screenlate.debug`, version
  `1.0.1-3609bd97-min` (10001), minSdk 24. The ZIP and signature passed verification, and the
  certificate matches the previous local Dev build. Size 23,203,355 bytes, SHA-256
  `55a16929227bd604230fd92e0b306db4ce6f6573332b908150adf2645e1857b6`.
  APK, mapping and log are under ignored `testdata/local-research/builds/`.

## Android 7 and color customization Dev integration (2026-11-14)

- Reviewed both branches against their plans and project standards, using `95d8b88b` as the baseline.
  Merged `features/color-scheme-customization` into `features/android-7-support` for the local Dev build.
- Open Android 7 findings: stock WebView cannot parse the popup scripts, capture consent can leave the spinner
  running or resolve a later request after a timeout, and session state crosses threads. Lifecycle tests and
  the remaining device and performance checks are pending.
- Open color findings: some custom seeds have insufficient contrast, and wallpaper colors apply only to the
  Compose theme. The usage guide and the feature scenarios in the test model still need updates.
- Verified merge `c0a82d90`: 2,129 JVM tests passed and four were skipped, and 164 page tests passed.
  The x86_64 debug APK installed and launched on API 24. The home screen reported WebView 69, and the
  Appearance page saved the Emerald preset and restored Violet. The full capture and lookup flows remain open.
- Built the minified ARM64 APK from `c0a82d90`, package `com.vpr.screenlate.debug`, version
  `1.0.1-c0a82d90-min` (10001), minSdk 24. It is 23,205,071 bytes, and the signature matches the previous
  local Dev APK. The APK, R8 mapping and build log are in ignored `testdata/local-research/builds/`.
  APK SHA-256: `09cf49640581695bb3a5b95667d3071e29bdf3cab1eec07a8ed20234e3887103`.

## Color scheme customization and verification (2026-11-14)

- Implemented the full "Color Scheme Customization" feature on branch `features/color-scheme-customization`:
  - Pure Kotlin palette math engine (`ColorMath`, `PaletteGenerator`, `AppPaletteConfig`, `ColorPreset`) in `core:common`, compatible with Android 7.0+ (API 24+) to Android 15 (API 35).
  - 8 curated presets (`Violet`, `Ocean`, `Emerald`, `Amber`, `Coral`, `Sunset`, `Lavender`, `Teal`) with dynamic 45-60° hue shift for controls.
  - DataStore persistence in `AppSettingsRepository` and `OverlaySettingsRepository` with snapshot backup & restore.
  - Floating bubble contrast engine: automatic luminance calculation with inverted charcoal (`#1C1B20`) glyph/ring/dot for light backgrounds (> 0.60) and white for dark.
  - Independent bubble color selection in "Bubble settings" with "Use app theme color" toggle.
  - Compose theme integration supporting dynamic palette with e-ink override.
  - Popup WebView CSS dynamic bridge (`--accent`, `--matched-bg`, `--chip-bg`, `--border`) in `popup.js`.
  - Settings UI: `AppColorsSection` with `ColorPaletteSelector`, dedicated synchronized `BubbleColorSection` in both Appearance settings and Bubble settings, and redesigned `ColorPickerDialog` with an interactive 2D saturation/brightness gradient canvas (finger drag), rainbow hue spectrum bar, and HEX field.
  - Complete translations across all 16 project locales (`TranslationsTest` passing).
  - All test suites passing: `./gradlew testDebugUnitTest` and `npm --prefix scripts/page-tests test` (163/163 JS tests).
  - Verified on emulator (`Screenlate_API30_x86`): preset switching, 2D gradient color picker canvas touch interaction, and synchronized bubble color setting across screens.
  - UI screenshots captured and presented to the owner.
  - Completed two-axis code review (Standards & Spec): added adaptive high-contrast Tone 80 accent in popup dark theme, synchronized custom selection in `ColorPaletteSelector`, ensured bubble color resets with Appearance section, declared `AppPaletteConfig` in `compose-stability.conf`, and pruned unused strings. All 163 JS page tests and Gradle unit tests passing.

## Work in progress (2026-11-14): Android 7.0–7.1 (API 24–25) support

Branch `features/android-7-support` (worktree `.worktrees/lang`).
MinSdk lowered from 30 to 24 (targetSdk/compileSdk stay 37).
- Architecture: single universal package, no desugar_jdk_libs (zero APK size bloat).
- Screen capture:
  - API 30+: untouched modern capture (`AccessibilityService.takeScreenshot()` and `takeScreenshotOfWindow()` on API 34+).
  - API 24–29: `LegacyMediaProjectionCapturer` using `VirtualDisplay` + `ImageReader` (RGBA_8888, stride alignment handling).
  - Background permission lifecycle: transparent `MediaProjectionConsentActivity` + lightweight FGS `MediaProjectionService` with quiet channel notification. Fixed `android:noHistory="true"` gotcha that broke `onActivityResult` callbacks from the system consent dialog.
- UI & Overlay compatibility:
  - Overlay remains `TYPE_ACCESSIBILITY_OVERLAY` (API 24+), zero `SYSTEM_ALERT_WINDOW` needed. Verified live on Android 7.0 AVD: floating bubble attaches, docks, and responds to touch gestures.
  - `WindowMetricsCompat` provides unified bounds/insets fallback for API 24–37.
  - Guarded insets, display cutouts, notification channels, package signatures, and system gesture exclusion rects.
- Runtime SDK Differences fixed on Android 7.0 AVD:
  - `NotificationChannel` guard on API < 26 in `DictionaryImportWorker`.
  - `setRendererPriorityPolicy` guard on API < 26 in `LookupPage`.
  - `AccessibilityEvent.windowChanges` guard on API < 28 and `isInPictureInPictureMode` guard on API < 26 in `ScreenlateAccessibilityService`.
  - `Base64Compat` created in `core:common`: replaces `java.util.Base64` (added in API 26) with `android.util.Base64` on Android and `java.util.Base64` in desktop JVM unit tests.
  - TLS/SSL Let's Encrypt support: bundled `ISRG Root X1` in `app/src/main/res/raw/isrgrootx1.der` and added to `network_security_config.xml` to fix `CertPathValidatorException` on Android 7.0.
- Storage & Media:
  - Private external storage fallback (`getExternalFilesDir`) for photo gallery and log export on API < 29, MediaStore Scoped Storage on API 29+. Zero `WRITE_EXTERNAL_STORAGE` permission needed.
- Time & Formatting:
  - Replaced all `java.time` usages in logging and backup with `SimpleDateFormat` / `System.currentTimeMillis()`.
- WebView:
  - Polyfill for `Element.prototype.replaceChildren` in `popup.js` for WebViews < Chrome 86.
  - Home card warning `OutdatedWebView` for WebView < 80 via `WebViewCompat`. Verified live on Android 7.0 AVD showing warning card for stock WebView 69.
- Adaptive launcher icons:
  - Moved adaptive icons to `mipmap-anydpi-v26/` with `<layer-list>` fallback in `mipmap-anydpi/`. Updated `scripts/icon/icon.py`.
- Translations:
  - All new string keys added across all 17 supported locales. `TranslationsTest` passed.
- Full verification:
  - Live smoke-tested on real `Screenlate_API24` emulator (Android 7.0, API 24, x86_64).
  - All unit tests passed across all modules (`testDebugUnitTest`).
  - Page tests (`npm --prefix scripts/page-tests test`, 162 tests) passed.

## Screenlate v1.0.1 released (2026-11-11)

- Stable [v1.0.1](https://github.com/v1p3rrr/screenlate/releases/tag/v1.0.1) is the latest app release. The annotated
  tag points to `3a83d7ca`; the [release workflow](https://github.com/v1p3rrr/screenlate/actions/runs/43074715579)
  completed successfully and published the release with the production signing key.
- The release contains the short approved English note about dictionary lookup for words split at a hyphenated line
  break. Four APKs (`arm64-v8a`, `armeabi-v7a`, `x86_64`, universal) and the full source archive are uploaded.
  The `releases/latest` API already points to v1.0.1, so the in-app update feed sees it.

## Local Dev update for hyphenated line ends (2026-11-11)

- Built the local minified ARM64 release variant from `ee0d57cd`: version `1.0.0-ee0d57cd-min` (10000), package
  `com.vpr.screenlate.debug`, label `Screenlate Dev`, debug-signed and non-debuggable. The APK contains only
  `arm64-v8a` native libraries and passed the ZIP integrity check.
- APK size: 23,075,879 bytes. SHA-256: `44173b7c79fe605f74ef3500c1dbb27275ad498ff84696823652dbb13cb3f7cb`.
  Its signing certificate exactly matches `screenlate-dev-112158a4-min.apk`, so it updates the owner's installed Dev
  package without uninstalling or clearing data. Nothing was installed on the phone.
- APK, R8 mapping, init script and build log are in ignored `testdata/local-research/builds/` under the
  `screenlate-dev-ee0d57cd-min` and `dev-release-ee0d57cd` names.

## Dictionary-confirmed repair of hyphenated line ends (2026-11-11)

- The owner's screenshots showed uppercase Russian `ЗАКОН- ЧИЛИ` finding only `закон`, while the sentence kept the
  break. The existing spelling rule tried a joined variant only before a lowercase second half, and sentence extraction
  always used the source text rather than the variant found by the dictionary.
- Spaced-language lookup now also tries a joined word when uppercase letters surround the break. `LookupResult` keeps
  the matched spelling outside the page JSON, and `OverlayController` passes the first result's spelling to
  `Sentence.extract`. Only an exact joined or hyphen-kept variant replaces the sentence body; prefixes, dashes, numbers,
  mixed-case names and unconfirmed text stay unchanged.
- Unit cases cover lowercase and uppercase Russian, English joined and hyphen-kept words, `Max-Planck`, German
  `Haus- und Gartenarbeit`, digit compounds and non-spaced languages. Targeted common, Anki, dictionary API and overlay
  tests passed, followed by the full `assembleDebug testDebugUnitTest`. No emulator or phone run was needed or done.

## Screenlate v1.0.0 released (2026-11-10)

- Stable [v1.0.0](https://github.com/v1p3rrr/screenlate/releases/tag/v1.0.0) is the latest app release. The tag
  points to `f688e41b`. The [release workflow](https://github.com/v1p3rrr/screenlate/actions/runs/42878032434)
  published the approved notes, four APKs and the source archive.
- Downloaded and verified the checksums, manifests and native ABIs of all four APKs. They use package
  `com.vpr.screenlate`, version `1.0.0` (10000), Android 11 minimum and the same signing certificate as `v0.2.3`.
- The [instrumented run](https://github.com/v1p3rrr/screenlate/actions/runs/42878032360) succeeded on API 34.
  The downloaded XML contains 200 cases. Of these, 185 passed and 15 stopped on `AssumptionViolatedException`.
  The XML labels those as failures, while the runner treats them as skips. Fourteen require an isolated test package,
  explicit fixture arguments or staged data. The live camera case requires the `CAMERA` permission. Both
  AnkiDroid round-trip tests passed. The downloaded report is in ignored `testdata/local-research/release-v1.0.0/`.
- The owner accepted the audio fix on the phone before publication. The Turkic form-tag follow-up waits for
  [wiktextract #1734](https://github.com/tatuylonen/wiktextract/issues/1734) to close.

## Stable release authorization (2026-11-10)

- The owner confirmed audio works on the phone in the minified Dev build `0.2.3-112158a4-min` and authorized the
  stable `1.0.0` release from `main`. CI passed on `fb013a68` before the release documentation update.
- The owner deferred the Turkic form-tag fix until [wiktextract #1734](https://github.com/tatuylonen/wiktextract/issues/1734)
  closes. The issue is open at release time. The release uses the current upstream dictionaries.

## Cancel audio requests when their popup word goes away (2026-11-10)

- The popup cancels pending playback and its queued audio toasts when the word or view changes or closes. The
  player checks the request after volume and voice initialization and again before a prepared recording starts.
- Holding the audio button only lists available candidates. An empty list shows its message in the menu. The toast
  comes from playback, which can also be requested by autoplay.
- All 739 app, overlay and Anki JVM tests passed, including 11 playback lifecycle regressions. All 162 page tests
  passed, including the hold and short-tap cases. App and overlay lint passed. Emulator checks were waived.
- Built the local minified ARM64 Dev APK from `112158a4` for the owner's phone check. Version `0.2.3-112158a4-min`
  (203), package `com.vpr.screenlate.debug`, 23,073,187 bytes. SHA-256
  `211be1a0f06f21c2e1a94f42a0feec5725cfa0405bd6c8d99e2d21d8dc448ea0`. The signing certificate matches the prior Dev
  build. Checked the manifest, bundled popup script and playback methods in the R8 mapping. The APK, mapping,
  init script and build log are in ignored `testdata/local-research/builds/`.

## Popup audio menu and local Dev update (2026-11-10)

- A repeated hold reuses the recording list for the word the popup still shows. Moving to another word, navigating
  the popup or closing it starts a fresh list. A request number ties each answer and selected clip to its menu.
- The regression reproduced the loading state on a second hold before the fix. After the fix, all 280 overlay
  and 175 Anki JVM tests, 160 page tests, and overlay and app lint passed. The owner will check AUD45 on the phone.
- Built the minified ARM64 Dev APK from `3397056e`. Version `0.2.3-3397056e-min` (203), package
  `com.vpr.screenlate.debug`, 23,074,823 bytes. SHA-256 `c8b1dd8336608adc3411ebdca8727e31f4e27b4d1088dda165cca70d71ea2820`.
  The certificate matches the previous local Dev APK. Verified the manifest, bundled popup script and retained R8
  bridge method. The APK, R8 mapping, init script and log are in ignored `testdata/local-research/builds/`.

## Stable release decision (2026-11-10)

- The owner used the minified Dev build with no major concerns and chose to go directly to stable `1.0.0`.
- The tag-driven release workflow already supports publication. A manual version override was discussed for
  rehearsing a production-signed upgrade from `0.2.3` and is optional.
- The owner initially deferred publication. The versioned release notes are ready in `main`.

## Release readiness check (2026-11-10)

- Simplified the interface-language bullet in the publication notes. The agreed release version is `1.0.0`
  (languages plan, decision table), so the notes now use the filename the release workflow will read.
- Placed the English and camera screenshots after the first two Japanese examples. The five portrait screenshots
  use a common 419 px display height to align their edges while preserving their original aspect ratios.
- GitHub reports `main` as default and `v0.2.3` as the latest app release. All four signing secret names are present.
  The newest completed CI run at the time of the audit passed. The release workflow has not yet built the multilingual app.
- All 633 distinct wty archive paths in the catalog are present upstream with matching download sizes. All 172
  Paddle catalog entries match the 12 assets of `ocr-models-1` by filename, size and SHA-256.
- wiktextract issue #1734 is open. The current Kyrgyz–Russian archive still labels genitives `singular possessive`
  and `plural possessive`; the Kazakh–Russian archive still labels a sampled ablative plural `plural`. The agreed
  local fallback for unambiguous tags is pending (group 6 plan, question 30). Ambiguous `plural` labels need the
  context of the form to identify the case.
- The stable release still needs a `1.0.0` APK with the production package and signing certificate, and release
  authorization before creating the tag. A manual branch run builds artifacts with the preceding stable version.
  The separate beta flavor, feed and tag workflow are still pending if a beta is requested. The optional converted
  dictionaries and private archive remain separate from the verified catalog. No release or build was started.

## README screenshots (2026-11-10)

- Added full-resolution WebP screenshots of English phrasal-verb lookup and Japanese lookup on a photographed book
  page. Both appear at the top of the README with alternative text and dictionary credits.

## Release documentation (2026-11-09)

- Updated the README for the multilingual main branch, with all 62 lookup languages and 17 interface languages,
  photo lookup, the recognition model choices and dictionary setup.
- Aligned the Persian, Tamil and Telugu recognition descriptions in the usage guide with the current model catalog.
- Compared the multilingual main at `42f9760e` with `v0.2.3`. The [change inventory](release-notes/since-v0.2.3.md)
  and the [condensed notes](../.github/release-notes/v1.0.0.md) were drafted for review.

## Release-type local phone update from the new main (2026-11-06)

- Built the minified ARM64 release variant from `main`/`languages/main` `d5ddb876`, with the established Dev package,
  label, icon and debug signing. Version `0.2.3-d5ddb876-min`, package `com.vpr.screenlate.debug`, version code 203;
  the manifest has no debuggable flag and the APK contains only `arm64-v8a` native libraries.
- APK size: 23,072,079 bytes. SHA-256: `75bef73a5911384c68761d988b45456b6a5f2ff22fe17f042a04adb05e948142`.
  Its signing certificate exactly matches `screenlate-dev-2e7463c5-min.apk`, so it updates the owner's installed Dev
  package without uninstalling or clearing data. Nothing was installed on the phone.
- APK, R8 mapping, init script and build log are in ignored `testdata/local-research/builds/` under the
  `screenlate-dev-d5ddb876-min` and `dev-release-d5ddb876` names. This is not a published beta or stable release.

## Default branch, model downloads and catalog compatibility (2026-11-06)

- The former Japanese-only `main` is now `japanese/main`; the multi-language line from `languages/main` is the new
  default `main`. CI push triggers include both `main` and `japanese/main` in the respective workflows.
- The legacy catalog generator now excludes OCR-model entries, which have no `kind` or `installedTitle` in format 2.
  The regenerated format 1 catalog has 41 Japanese dictionary entries. Its current parser checks pass 43/43, and the
  old Japanese parser accepts the new file with its three catalog tests passing.
- The regular `ocr-models-1` release description lists all 12 uploaded archives, including the five new recognizers.
  An opt-in instrumentation acceptance used the app's real catalog, import queue and model store to download and
  install Devanagari, Thai, Arabic, Tamil, Telugu and their shared detector. It passed on the API 30 emulator,
  including SHA-256 installation checks, versions and file integrity. The temporary test and debug entry-point
  methods were removed; the source and successful log remain in ignored `testdata/local-research/release-audit-2026-11-06/`.

## Release preparation: models, dictionaries and bubble gestures (2026-11-06)

- The real catalog audit covers all 62 language profiles with at least one main term dictionary from its publisher,
  without our hosting (`hr`/`sr` correctly share `sh`). No language needs a self-hosted dictionary for basic lookup.
- Five Paddle recognizers (Devanagari, Thai, Arabic, Tamil and Telugu) are now generated by
  `scripts/ocr-models/paddle_models.py` and listed in the catalog. Their archives are uploaded to the existing regular
  release `ocr-models-1` (12 assets total), with sizes and SHA-256 verified through GitHub and a repeated download.
  The six model-generator tests, app JVM tests and app lint pass. Exact sizes and hashes are in
  `notes/hosting-files.md`.
- Two defects from the camera review are fixed in `OverlayController`: double tap now retargets the active lookup
  immediately after changing aim mode, and a resize during a touch no longer docks the bubble under the finger.
  Verified on the isolated API 30 emulator: the center-dot mode and persisted setting changed on double tap; during
  1080→900 px resize the floating bubble stayed under the finger. Screen size was restored afterwards.
- `assembleDebug` and overlay JVM tests pass after the gesture fixes. The camera review's third old item about Search
  is not a defect under the approved active-profile behavior.

## Log sharing caption removed (2026-11-06)

The owner reported that Telegram shows the log filename both on the attachment and as an extra message caption.
`LogExport.shareIntent` no longer sets `Intent.EXTRA_SUBJECT`; the `EXTRA_STREAM` attachment and its filename are
unchanged. The same fix is applied on `main` and `languages/main`. App JVM tests and app lint pass on both branches.
A messenger share check on the phone remains pending.

## Local phone update build (2026-11-06)

- Owner authorized fast-forwarding `languages/main` through `2e7463c5`; it is pushed to origin. This includes the
  Home rebind fix and all earlier backlog changes, without merging into `main`.
- Built the local minified ARM64 update from that commit: `0.2.3-2e7463c5-min`, package
  `com.vpr.screenlate.debug`, version code 203 (same as the previous Dev build), non-debuggable, 23,073,283 bytes.
  SHA-256: `7bcfe2a130088bcd8ed45c1777700f2a5124e79af64de33249d91075d0e7d43e`.
- APK and R8 mapping are in ignored `testdata/local-research/builds/screenlate-dev-2e7463c5-min.*`.
  Its signing certificate exactly matches `screenlate-dev-7430d083-min.apk`, so it can update that package without
  uninstalling or clearing data. Nothing was installed on the phone.

## Device acceptance and regression (2026-11-05)

Continuation of `codex/backlog-2026-11-04` in `.worktrees/camera`; no merge or owner-phone release is authorized.

- Home no longer reports a requested running service as stopped while Android is rebinding it. `HomeStatusDeviceTest`
  passed 12 phone rebind cycles without a false stopped card. Fix committed separately as `0d2362b4`; the phone
  remains on `0.2.3-7430d083-min`, and its original accessibility settings were restored.
- LNG49 passed on the phone: a Russian first launch names the languages in Russian from initial composition.
  ANK37/ANK38 manual acceptance confirmed that the note-id browser deep link opens the right note but retains
  AnkiDroid's previously selected deck filter. The owner chose to preserve that behavior; no production change.
- DIC51/DIC52 and LNG48 passed on the emulator: Tamil/Telugu forms remain mandatory until the full English
  dictionary is selected, full native archives import and look up inflected forms, and Home/leftover-card navigation
  follows the same requirement. These cases moved from N to F.
- DIC54's archive download, CRC/import and all five agreed frequency ranks pass (34,933 rows). Its download/popup UI
  remains unverified. OCR59 has geometry, host replay and phone MNN evidence (18 content rows, six paragraphs), but
  its manual popup check remains open. Both are blocked by the fresh API 37 image's WebView freeze described below.
- CAM59 has a successful phone loading scenario and all three emulator loading scenarios: running OCR, already
  committed text and network failure. The spinner starts/stops correctly, old text does not replace current state,
  and failure clears loading. The full physical-device acceptance case remains partial, not complete.
- LNG47's remaining reachable first-run and setup-title screens passed for HI/MR/TA/TE/KN, with screenshots reviewed.
  Welsh has only `gb-wls`, so the old Great Britain flag-dialog subcheck is not applicable; `FlagsTest` covers the
  hypothetical coded flag. E-ink and TalkBack portions remain unverified.
- Final root `assembleDebug testDebugUnitTest lintDebug` passed (602 tasks): 2,078 JVM tests, no failures/errors,
  four skipped. Page scripts passed 157/157. Logs: `final-gradle.log`, `final-page-tests.log` and the named device
  logs under ignored `testdata/local-research/backlog-2026-11-04/`.
- Remaining from this backlog are the WebView-dependent DIC54 UI and OCR59 popup checks, full CAM59 device
  acceptance, and LNG47's e-ink/TalkBack portions. The fresh API 37 WebView 149.0.5875.69 freezes screenshots/first
  rendering even in system Chrome; this is recorded in `notes/build-environment.md`, not treated as an app regression.

## Sequential backlog work (2026-11-04)

Owner request 84 authorizes the remaining listed tasks in sequence. Branch `codex/backlog-2026-11-04` in
`.worktrees/camera`, based on `languages/main` `a184cadf`. Existing decisions still bind.

- Group 4e question 26 implemented: 15 whole-word Kyrgyz case forms and 19 Kazakh forms missing from the Russian
  dictionary. The English Kazakh dictionary already covers them; ол's other forms, present in both pairs, get no
  extra rule. Public wty pairs were audited at revision 2026.10.22. Kyrgyz English already has анын; the other
  basic forms are missing. Case names reuse the existing localized strings.
- A separate condition admits only the explicit pronoun forms; regular endings still cannot reach the six
  irregular pronouns. All 170 language tests pass; 222,952 candidate calls on the other 58 bundles are unchanged
  (ordinary text and OCR passed as the fourth argument). Engine JVM tests and lint pass.
- Native test cases are added and the test APK builds. ADB sees no phone. API 37's emulator exits during startup
  with WHPX; a software-graphics retry also exits, and the API 30 fallback exits with 0xc0000005. The Android rerun
  is pending; continue independent backlog work instead of waiting. No device app or owner data changed.
- Group 5e question 27 built: `wordshk-frequency` follows `corpus-yue` in the catalog, recommended and marked
  non-commercial, with titles and descriptions in all 17 interface locales. Static upstream archive: 458,065 bytes,
  34,933 unique words; all five agreed examples have ranks (我哋 279, 佢哋 391, 你哋 1110, 喺度 870, 為咗 1172).
  CRC, metadata and SHA-256 checked. Eleven catalog JS tests, all 376 dictionary API JVM tests and 33 app checks
  (setup, catalog items/order and translations) pass. Device download/import remains a manual check.
- Group 4e question 23 measured and implemented. Alternating initial consonants follow the stem, with each
  language's plural classes and Russian twins. Causatives and Kyrgyz temporal ablatives stay unrestricted after
  the prototype lost useful forms; Kazakh ownership paths stay. On the top 30,000 forms, readings change for
  218 kk forms (8,047 tokens) and 117 ky (7,832); the plan records the coverage loss, review and modeling limits.
  All 171 language tests pass; 87,076 calls in other changed bundles are identical. Native cases added, rerun pending.
- Group 4e question 28 accepted and built (request 85): Kazakh dictionary form rows win ties at the same shortest
  chain length; Kyrgyz and broad verb priority stay unchanged. LanguageSupport owns the policy; native best-match,
  chain and pre-limit result order and the final Kotlin sorter apply it consistently. New all-language JVM checks
  and a native maxResults=1/alternative-chain fixture pass. All 53 LanguageLookupTest cases pass on the phone.
- Group 5e question 28 measured and built: all five agreed Marathi irregular stems pass the coverage review.
  Thirty-six forms / 9,502 news tokens gain a verb reading; 23 already listed forms stay protected. Exact whole
  words under past/perfect-participle endings only, existing labels and particles reused. All 172 language tests,
  engine JVM tests, lint and test-APK build pass; other changed bundles match in 39,960 calls. Native rerun pending.
- Folded-marks question 3 measured and enabled in Hungarian, Tamil and Telugu. Three actual Russian + English
  forms-only dictionary pairs: affected tokens 1,793 / 4,150 / 606; the conservative known-wrong lower bounds
  (1,136 / 2,204 / 356) exceed even the useful-loss upper bounds (657 / 1,946 / 250). The plan records useful
  losses, source corpora and modeling limits. Common and engine JVM suites, lints and test-APK build pass.
  Added native import/filter/old-import checks; Android rerun pending.
- Public test dictionaries, audit reports and run logs are under the worktree's ignored
  `testdata/local-research/backlog-2026-11-04/`.
- Approved photo-loading bubble state implemented: only a shown photo without committed text and its own running
  recognition wait with the existing spinner. Progress keeps the generation, text attaches, failure clears loading;
  no screen reads or new recognition. Photo/overlay/camera tests, full debug assembly and lint pass. CAM59 visual
  acceptance remains pending on a device.
- Uzbek Lingua Libre apostrophe mismatch fixed: the per-language two-character group matches normative ʻ and title ‘
  in one query and in speaker extraction. Public Commons listing: 298 files, formerly 286 matched their dictionary
  spelling, now all 298; 12 gained, none lost. Two live searches confirm both spellings. The failing AudioFinder
  reproduction is green; all 175 Anki tests and common tests (575 total, three existing skips) pass, as do both lints.
- One final API 37 software/acceleration-off retry exits with 0x40000015 before ADB attaches. Device acceptance is
  still pending.
- PaddleOCR line splitting/overlap fix implemented after failing geometry and paragraph tests: horizontal fragments
  join before cropping, contained islands are not read twice, nearby rows form paragraphs. Detached tall compact
  shapes stay separate from labels; long vertical crops keep their existing boundaries after their merge prototype
  showed mixed quality. The Russian page has 18 content rows and six paragraphs rather than 38 fragments.
- Geometry replay: 86 saved pages / 2,277 regions → 2,010 crops. Paired host recognition: 44 cases / 38 unique
  screenshots, 18 improved and 26 unchanged, none worse; normalized-character errors 1,337 → 495 over 16,056
  truth characters (case totals include the two saved Russian/Ukrainian output sets). The two Russian fixtures
  now pass the full Android/MNN replay below; broader manual popup checks remain.
- Remaining device-dependent investigations: first-start language names, Home service-state card after rebind,
  and AnkiDroid browser retaining a deck filter. No speculative fix applied without a failing Android loop. The
  public AnkiDroid source confirms that the current browser link uses the right search parameter but retains deck
  selection; this is not proof against the installed version. Group 4e sorting question 28 was accepted and implemented below.

## Small backlog task completed: Kazakh and Kyrgyz without ending (2026-11-03)

The owner requested the next easy task with verification (language-plan request 83). Group 4e question 25 is built
on `codex/turkic-without-2026-11-03` in `.worktrees/camera`, based on `languages/main` `7234e2c7`. Questions 23, 24
and 26 remain implementation work; questions 25 and 27 in older pending lists below are complete.

- The separate `without` rule covers Kazakh -сыз/-сіз and Kyrgyz -сыз/-сиз/-суз/-сүз, including OCR twins. It can
  follow plural or possessive endings and take outer noun endings; the existing minimum stem checks remain.
- The single-ending result shows the correct name first, with the polite second-person chain still available.
  Labels are translated in all 17 locales; each language has its own generated ending description.
- Checks passed: 169 language tests (none skipped), 27 engine JVM tests, four app translation checks, module lint;
  all 60 bundles rebuild byte-for-byte. The other changed bundles give identical output on 49,036 candidate calls.
- Three isolated phone tests pass: native Kazakh and Kyrgyz lookup, old cases included, primary and alternative
  chains, surrounding endings, and Android resources in all 17 locales. LK96 and the rule inventory record coverage.
- Temporary test package uninstalled. No installed-app data or settings changed; the phone still has
  `0.2.3-7430d083-min`. Logs and comparison tools are in the worktree's ignored
  `testdata/local-research/turkic-without-2026-11-03/`. This is code for the next app build, not a new release.

## Small backlog task completed: PanLex Title Case filter (2026-11-03)

The owner asked to finish an easy remaining task, one at a time. Group 4e question 27 is implemented on
`codex/panlex-title-case-2026-11-03` in `.worktrees/camera`, starting from `languages/main` `b01469fc`.
Questions 23-26 remain implementation work; question 27 is no longer pending in older lists below.

- `join` drops phrases of at least two words starting with capitals only when every retained translation is
  lowercase, across every meaning and before the ten-translation display limit. Names with a capitalized
  translation stay. The agreed rule is casing-based and also drops Аллаһ Тағала → бог and Солтүстік Шотландия →
  гэльский; no semantic exception was added.
- Fifteen converter tests pass, including end-to-end ZIP output, stress marks, mixed meanings and a capitalized
  translation beyond the display limit. New filter cases were red before the implementation.
- All four archives rebuilt from pinned snapshot `0422f0e60f39`, with source sizes and SHA-256/Git hashes checked.
  kk-ru: 18,519 → 18,509 headwords; ky-ru: 7,123 → 7,094. kk-en stays 17,645 and ky-en 7,431. Every retained
  translation and its order matches the previous converter; ZIP CRC, language pairs, bank counts and byte
  reproducibility pass. All 39 removed entries were reviewed.
- Archives: ignored `testdata/local-research/panlex-title-case-2026-11-03/converted/`, with the source metadata and
  comparison report beside them. Hosting is still postponed, no upload is approved, and the private archive was
  not refreshed. `notes/hosting-files.md` records the exact sizes. No Android app code or phone data changed.

## Phone lookup fixes and search input (2026-11-03)

Source: `codex/popup-diagnostics-2026-11-02` in `.worktrees/camera`, based on `languages/main` `d8fdfc5a`.
Application fixes are committed through `7430d083`; requests 80-81 of the language plan record the scope.
The development audit of 2026-11-02 below is preserved; its popup-delay investigation is handled by this work.

- IPA (`5a4cb3d6`): a dedicated local system phonetic face keeps IPA letters and combining marks readable when the
  default UI font lacks them. Klee One remains selected only for Japanese. The final phone check uses the bundled
  CSS with the custom CSS field restored to its originally empty value.
- Vertical continuation (`8b886cad`): the live cloud result gave a 73 px kanji column and a 51 px kana column at the
  same approximately 54 px character advance. ReadingOrder now compares text size using advance as well as ink
  width. The phone scan highlights all of `壊したくない` and shows its negative ending; the lower balloon stays apart.
- Popup rendering (`9bb7e33e`): dictionary-chip style reads are batched before mutations, offscreen entries skip
  layout, and new lookups reset scrolling before replacing their old content. A 32-entry page repeatedly hit the
  600 ms visual fallback before; optimized visual callbacks were observed at about 0.38-0.57 s, small entries at
  54-180 ms. The original recording's highlight-to-popup delay is about 1.4 s. These are different stages, not an
  assertion that cloud recognition or every large lookup is instant. Back restored 1800 px exactly; focus and a
  selection reached the last of 32 entries.
- Search input (`7430d083`): real keyboard input of `いつまでも` found main-thread JSON preparation up to 54.239 ms
  and sorting up to 22.366 ms. Search preparation and page JSON now run on workers. The repeated phone profile
  observed the page build on a worker and none on main, with the complete query and its matching article visible.
  The existing 150 ms results debounce is unchanged.
- Checks passed: 157 page tests; full-project JVM run, 2054 tests with no failures or errors (4 skipped), including
  203 OCR and 272 overlay tests; the isolated native negative-ending lookup test on the phone; app lint and the
  final minified arm64 build. The installed non-debuggable build was checked again for IPA, the negative form and
  real keyboard input of the complete `いつまでも` query.
- Cleanup: temporary source probes are removed; temporary phone OCR fixtures, recordings, method traces and the
  DevTools forwarding port are removed. The test package is uninstalled, the emulator is shut down and its own
  lock is removed. `stay_on_while_plugged_in` is restored to its original 0. Raw captures, logs and profiling tools
  remain only in ignored local test data.
- Installed: `0.2.3-7430d083-min`, package `com.vpr.screenlate.debug`, matching the original signing certificate,
  without `DEBUGGABLE`. APK (23,057,283 bytes) and R8 mapping are in ignored
  `testdata/local-research/popup-bugs-2026-11-02/screenlate-dev-7430d083-min.*`. Code is pushed to
  `origin/languages/main` and `origin/codex/popup-diagnostics-2026-11-02`; changed AI records are copied to `main`.

## Development status audit (2026-11-02)

The owner requested an overview of completed work and everything still open. This was a read-only development
audit: no application changes, builds, device operations or new review runs. Remote refs were refreshed. Sources:
`origin/languages/main` at `d8fdfc5a`, `origin/main` at `a1055501`, their plans and test log, and the additional
phone-log note `9658bda2` on `origin/cloud/group-6-research-2026-10-29` (not merged into the integration branch).
This audit records evidence and existing decisions; it does not change the implementation order or approve work.

- Latest release tag: v0.2.3. The integration branch implements 62 source languages, through group 5e, camera/photo
  lookup, the settings rework, shared flag badges and the 17 interface locales. Group 5e is merged; its final
  follow-ups are separate from the group's initial implementation. The recorded Cantonese merge checks include
  2,048 unit tests, lint, page/glue/catalog/Python checks, 60 reproducible bundles and 81 engine instrumented tests.
  Later follow-ups have their own narrower checks; these counts are not a new final regression run.
- Already approved, still to build: group 4e questions 23-27 (Kazakh/Kyrgyz suffix consonants and result ordering,
  the "without" rule, pronoun cases and PanLex Title Case filtering); group 5e questions 27-28 (words.hk frequency
  and measured Marathi irregular past stems); folded-marks question 3 (measure headword filtering for Hungarian,
  Tamil and Telugu before enabling it where justified). They were deferred until the weekly limit reset.
- Additional approved camera work is recorded only on `9658bda2`: a bubble held out over a photo being recognized
  shows the loading state until text attaches or recognition fails. Not built; CAM4's loading variant is unchecked.
- Open defects/investigations: delayed popup rendering (measure the whole path on the phone), PaddleOCR paragraph
  lines and overlapping Russian boxes, the duplicate button opening an empty AnkiDroid browser, English language
  names on the first start under a Russian interface, and the false Home service-stopped card after a quick rebind.
  The Anki browser defect is distinct from the single failed duplicate query the owner chose to leave in the
  phone-log session. An Uzbek Lingua Libre apostrophe mismatch is also recorded in the earlier summary.
- Release dependencies: decide stable hosting for converted dictionaries; catch up the private archive and show
  the duplicate list before deletion; publish the five waiting Paddle models only on the owner's chosen date
  (Thai, Devanagari, Arabic, Tamil, Telugu). `notes/hosting-files.md` is the inventory. Some dictionaries remain
  unbuilt, including Mueller and the OpenRussian morphology dictionary.
- Validation still needed: final regression on the chosen release build, outstanding new cases (including
  LK92-LK94, DIC51-DIC52, LNG48 and the remaining LNG47 screens), phone-only camera/overlay behavior, popup and
  scan performance, release/R8 and upgrade checks. The complete 62-language test-model composition is itself a
  separate backlog task; writing its missing cases and executing them are separate jobs.
- New language work waits for the owner's command: group 6's seven languages (Catalan, Galician, Icelandic,
  Afrikaans, Tatar, Bashkir, Sanskrit) are researched, not implemented; group 5f (Yiddish, Egyptian Arabic,
  Assyrian Neo-Aramaic, Urdu) remains listed in the language plan, without an implementation in `Language`.
- Larger deferred work: the module review (the existing 18-module progress table is empty), the later repeated
  full review, a separate translation review per locale (including Arabic/Persian/Hebrew catalog and font texts),
  network audit/offline mode, local audio collections, sending text to other apps, and additional interface locales.
  Beta packaging and update feeds are planned before the full language release; no release is authorized here.
- Upstream follow-up: wiktextract issue 1734 and propagation through kaikki/wty. Its current online state could
  not be verified in this audit. The existing fallback decision remains: rename the affected Turkic form tags
  locally if corrected releases do not arrive in time.

Corrections to stale open-item lists below:

- DIC24 and DIC25 have successful device runs in `test-model.md` (2026-10-22; DIC24 also on main 2026-10-28).
- The bubble glyph, docked hold menu, RTL interface release, converter rebuilds, flag badges, Marathi regular verb
  endings, Tamil/Telugu word forms and Uzbek/Azerbaijani forms-headword filtering are implemented. Earlier "to
  build" or "open question" wording is historical; use later progress entries and the decisions.
- The phone's regular Dev-build log was already read on `9658bda2`; it reports no application crash or vendor kill
  in that interval. This does not establish that the separate temporary diagnostics branch has been exported and
  cleaned up. Its export/removal state still needs confirmation.
- The old root checkout is now 538 commits behind `origin/languages/main`, not the 340 recorded below. Its local
  `languages/ocr-engines` status and the local `languages/main` ref are stale. The main worktree was fast-forwarded
  to the fetched `origin/main` before this documentation update; no feature branches were merged or deleted.

## Start here: open items of all work (2026-10-29)

A session that opens this file in another checkout may read an older copy: the current one is on `languages/main`
(`git show origin/languages/main:ai/status.md`), and `main`'s `ai/` is a copy of it. The sections below this one hold
the details.

### Branches and checkouts

- `origin/languages/main` is the integration line. Since 2026-10-28 it holds the camera feature, its review and the
  follow-ups from the phone build (a fast-forward to `features/camera-followups`, which started from
  `features/camera-lookup` `be79b43c`). Both feature branches are merged; deleting them is the owner's decision.
  Since the night of 2026-10-28 it also holds the settings rework and the docked bubble's hold menu (a fast-forward to
  `features/settings-rework` `9c26bae8`, worktree `.worktrees/camera`).
- The main checkout `D:/Documents/ClaudeProjects/Screenlate` is on `languages/ocr-engines`, 340 commits behind
  `languages/main`, with the local commit `db08588a` not pushed; its `ai/status.md` is old. The `.worktrees/lang`
  checkout of `languages/main` is up to date (`9c26bae8`).
- `languages/main` has, through the camera branch, the two small commits of `main` and `languages/ocr-engines`: the
  `AGENTS.md` step that reads the local memory index (`9bf66117`) and the `/testdata/local-research/` ignore rule
  (`db08588a`, on `main` as `6dd947ca`). The status entry of the second: a static comparison of
  dictionary import, lookup and Japanese rules (2026-10-26), kept only in the main checkout's
  `testdata/local-research/`.
- `git worktree list` shows about fifteen old worktrees (detached ones in `.claude/worktrees/` and in Claude's temp
  folders); cleaning them up is the owner's decision.
- `main` CI passes again (every run since 2026-10-22).

### Camera feature (on `languages/main`)

- Phone checks the emulator cannot do: sharpness, focus, flash, capture delay, memory over repeated captures, the
  photo picker and a share from the phone's gallery, a second import after a restart from the recent apps. The e-ink
  history button has not been checked by hand.
- Speed to recheck: on 2026-10-27 the emulator ran about three times slower than the day before (ML Kit's band 3-4 s
  instead of 1.1 s, so the device draft never came before the cloud result; bubble drag frames 113 ms median instead
  of 30-34 ms). The screen OCR path had not changed. Recheck NF1 and NF3 on the phone or after a host restart.
- Not run on a device: a tap on a Latin word or a number inside an Arabic line read by cloud recognition (no
  character boxes); only `TextLayoutTest` covers it, and the change applies to screen scans in right-to-left
  languages too. CAM33 (zoom kept when the status strip changes height) has only its unit test.
- The owner's phone runs the diagnostics build `0.2.3-2a65358f` (2026-10-19; the latest diagnostics build is
  `9937cc41`). The owner got `screenlate-dev-a16ceda7-arm64-min.apk` (same package and debug key, so it installs over
  it and keeps the data); whether it is installed is not known. Installing it ends the diagnostics recording, so the
  diagnostics export comes first if those days are wanted. On the night of 2026-10-28 the owner also got
  `screenlate-dev-fe1afd9a-min.apk` and then `screenlate-dev-9c26bae8-min.apk` (settings rework, the docked hold menu,
  the catalog layout), and on 2026-10-29 evening `screenlate-dev-4a637b67-min.apk` (`languages/main` `4a637b67`, 22 MB,
  mapping in the main checkout's `testdata/local-research/builds/`), which bring the bug badge back (the init script adds `src/debug/res` to the release source set).
  They are release-type builds: not debuggable (no WebView DevTools, no `debug_image` or `debug_fullscreen` extras), Check
  for updates active. Recipe and R8 mapping: `notes/build-environment.md`, the main checkout's
  `testdata/local-research/builds/`.
- Possible defects the review left, each judged rare or harmless (reasons under "Findings" in
  `plans/2026-10-26-camera-review.md`):
  - process death between a recognition's last tile and its commit: Retry is not offered; a new recognition
    recovers;
  - a camera error after binding (disabled by a policy, a fatal device error) leaves a black preview instead of
    "Camera unavailable"; leaving and returning to the tab recreates the camera;
  - a dismissed first permission request counts as blocked: the page offers the system settings instead of asking
    again;
  - a history photo whose opening ends while the app is paused opens, but the history page stays on top;
  - a failed history read looks like an empty history;
  - with automatic saving, Save to history is enabled for a moment after a capture;
  - Camera settings: a close that arrives while the app is paused is dropped (the limit is stored, the page stays);
  - the crop editor's 48 dp margin around a photo frame is approximate (more for a tall photo);
  - photo recognition: a device fallback tile next to a cloud tile can keep both readings of a line (only when the
    cloud fails for some tiles); a word of one repeated glyph across a seam can lose one or two repeats; an engine
    line holding two rows would join every line of the other tile it shares a word with (no engine is known to do
    it); NFD text with a box per code point loses its boxes (not seen); a joined line whose tile parts disagree takes
    the language's direction (a Hebrew sign in a photo set to English whose part in one tile holds only a number);
  - efficiency: each tile re-encodes the attempt so far, collectors of the current photo re-read it on each row
    change, `PhotoEntity.imageBytes` is written and never read, renames have no directory fsync.
- Seen in older code outside the feature, left for the full review:
  - a double tap on the bubble switches the aim mode but keeps the old mode's aim point until the bubble moves
    (`OverlayController.toggleAimMode`); the photo's moves keep it too;
  - a screen size change during a touch docks the bubble under the finger (`onConfigurationChanged` calls `dock()`);
  - the Search page and the selection menu's search open the Anki settings and the dictionaries of the active
    language, not of the searched one (`SearchScreen`, `ProcessTextActivity`);
  - a screen scan's popup stays after a tab change inside the app (a scan is a snapshot).

### Emulators (2026-10-29: both shut down)

- 2026-10-29 evening: API 37 (emulator-5554) ran the debug app of `combine-cloud` with the evening's work (interface
  Russian through the per-app setting; Japanese, Hindi and Cantonese quick, Cantonese active; Tamil, Telugu, Kannada,
  Marathi, Uzbek and Azerbaijani on; one Kannada camera photo in the history) and was shut down; the lock
  `.worktrees/emulator.lock` is free.
- 2026-10-29: the main session last ran API 37 with the debug app of `combine-cloud` `19801288` (the app's language
  Russian through the per-app setting; Azerbaijani and Uzbek turned on, Uzbek active) and shut it down; the lock
  `.worktrees/emulator.lock` is free. The notes below are
  of 2026-10-28.
- API 37 (`Pixel_10_Pro`): the debug app of the settings rework (`0.2.3-9c26bae8` built before its commit, x86_64
  only; the app's language back to the system's), Slovenian active, Korean unstarred, the photo language Japanese, no current photo and
  an empty photo history; `/sdcard/Pictures/market-4000.jpg` (4000 × 3000, English) for photo cases. The updates of
  YouTube, YouTube Music, Maps, Gmail, Photos and the Google app were uninstalled to free about 1 GB (`/data` 1.6 GB free); the Play Store brings them back, and installs fail again when
  space runs out. The local AnkiDroid deck "Default" holds test notes. `/sdcard/AnkiDroid-owner-backup` (1.1 GB,
  the same as `testdata/anki-backup/`) stays until the owner decides.
- API 30 (`Screenlate_API30_glide`): the debug app of `a16ceda7` at its first run.

### Host

- Nothing left outside the project: the owner deleted `D:/tmp_apk` and `D:/tmp_sl` (2026-10-28). Scratch paths go
  inside the project from now on (`notes/build-environment.md`).

### Outside the camera feature

- Release from `main` ("Release from `main`" below): the fixes are ported on `claude/port-fixes-to-main-3e7385`
  (2026-10-28 night). A separate review found one bug, which `languages/main` had too: the start-up clean-up deleted
  the old `cache/dictionary-downloads/` outright, so a file or collection import queued by an older version failed
  after the update. It also found two smaller issues:
  - WorkManager's exponential backoff grew with every network stop, so after a few losses the next run waited long;
  - the clean-up and the download loop's choice between a lost network and a break-off had no tests.
  The port session fixed all three in one round, and the same fixes for `languages/main` are merged from
  `claude/download-fixes-lang`: the old cache folder keeps the files a queued import reads, and a download whose
  network went waits in its run with WorkManager's least linear backoff. The emulator checks of the downloads passed
  on both branches, and the port is merged into `main` (`b61b7a24`, 2026-10-28 morning). Next: the checks listed
  below and the release notes. The version number is asked at release time.
- Seen on the emulator by group 5a (2026-10-28): while the NFC HAL crash-loops, the system rebinds Screenlate's
  accessibility service about every 10 s, and Home keeps showing "The bubble is not shown: the system stopped the
  service" while the service runs. Not checked yet: whether the card should ignore a rebind that follows within
  seconds.
- The ColorOS report ("User report (2026-10-20)", `notes/oem-background-limits.md`): settled on 2026-10-28, adding
  Screenlate to the security app's allowlist stopped the switch-offs; Background work now says so on every phone
  (settings rework).
- The temporary diagnostics build: waiting for the owner's export after a few days of use; then the branch is removed.
- Languages ("Work in progress (2026-10-22, night)" and "(2026-10-19)" below): open questions 69 (pre-connect) and
  72-76 and those the block sessions added to their plans; not checked on a device: the Kazakh pronoun skip, the
  Russian label of the -ыш rule, the other three PanLex archives; from the checks: the timing run's row "Default OCR
  engines", the speed marks in words and the Both-mode hint; DIC24 (resume after Clear cache) and DIC25 not run; the
  owner re-imports the Russian dictionaries (the stress-mark rule changes them at import).
- Group 5a (`plans/2026-10-19-group-5a.md`), resumed 2026-10-28. Merged into `languages/main`:
  - the four answers of 2026-10-22 (`languages/5a-answers`, 9a401674);
  - Esperanto (`languages/eo`, cc6e26cf);
  - Albanian (`languages/sq`, 33dab0fb);
  - Swahili (`languages/sw`, rebased as 7e27b4fe), the group's last language.
  The group is done (Basque and Maltese stay unbuilt, as the plan decided); group 5b follows. Question 30 is answered
  (b) and built (merged 2026-10-29): in recognized text a " after a full stop closes the quote open, a " at a
  word's start with none open is the language's opening quote, and a " that ends a word closes the quote open.
  The plan's questions 28-34 were answered by the owner on 2026-10-28; none is open.
- Group 5b (`plans/2026-10-19-group-5b.md`), built overnight 2026-10-28 one branch per language for the main session
  to check and merge: Welsh (`languages/cy`), Irish (`languages/ga`) and Scottish Gaelic (`languages/gd`, `ad94d287`)
  merged; the group is done. Technical choices changed while building are marked provisional in the plan's rows and
  changelog. Cloud recognition's missing line-end space: screens now put the language's separator after every line
  end without one, except Korean's unhyphenated ones (merged 2026-10-29).
- Text rules answered on 2026-10-28 evening, built on `claude/text-rules-1028` and merged into `languages/main`
  (`14c9b591`, 2026-10-29, together with the app fixes): the screen line-end separator (group 5b follow-up), straight quotes after a
  full stop (5a question 30), the
  Czech era parted from a word ML Kit glues to it ("n.l.a" → "n.l. a", languages plan question 80), Thai sara am in
  two parts read as one only in recognized text (4c question 15). Checked on the emulator (ANK34, ANK36, ANK38, run
  log 2026-10-29). The instrumented `LanguageLookupTest` (its Thai case changed) passed after the merge (2026-10-29).
- Group 5c (`plans/2026-10-19-group-5c.md`), built overnight 2026-10-28 one branch per language for the main session
  to check and merge, in the order Finnish (`languages/fi`), Hungarian (`languages/hu`), Estonian (`languages/et`),
  Azerbaijani (`languages/az`, rebased by the main session as `17336e2e`), Uzbek (`languages/uz`, `81654777`): all
  merged into `languages/main` by 2026-10-29 01:10. The Finnish branch carries the shared pieces: the "Word forms" item (the English dictionary's
  forms without its definitions, listed while the whole English dictionary is not ticked), the colon endings, the
  hyphen-ending scope per language and the translated cases and moods of form rows. Hungarian adds the verb prefix
  rule, ő ű tried for ö ü ú in words from recognition, the hyphen endings after numbers and capitals, the word forms
  item, a language's own names for form tags (Hungarian definite = the definite conjugation). Estonian adds the
  whole-word rule pole, polnud, poleks, poldud, polevat → olema (after the word's own entry), õ tried for ö in words
  from recognition, the Leipzig news frequency and PaddleOCR v6 marked. Azerbaijani adds the Turkic ending rules
  with a copula slot and k/q restored from y/ğ (a stem of three letters at least), the Turkish case pairs, ə and ı
  tried for e and i in words from recognition, rule results only without an entry, şəh. and küç. holding the
  sentence, and 14 more form tags. Uzbek adds the same rules without harmony (k/q restored from g/gʻ), the
  question particle after nouns (shared), the typed apostrophes written as ʻ and ʼ, headwords also found without
  the ʻ of oʻ and gʻ, Cyrillic text looked up in Latin letters, rule results only without an entry, and the form
  tags habitual and intentive. Finnish, Hungarian, Estonian, Azerbaijani and Uzbek checked on the emulator (run
  logs 2026-10-28 and 2026-10-29). The owner answered questions 13-16: Finnish rule results show after the entries, a result a
  form row also reaches keeps the row's chain only (13 (b), built on `languages/uz`); 14-16 as built. Open for the
  owner: question 17 (ə and ı tried for e and i after recognition), question 18 (Azerbaijani rule results beside an
  entry) and question 19 (the same for Uzbek), provisional and built. The next step, the languages plan's "Marks folded in the lookup" and
  "Language flags in more places", was built on `languages/marks` and merged into `languages/main` (`a6fe33ca`,
  2026-10-29; `plans/2026-10-29-folded-marks-and-flags.md`): every Latin- and Cyrillic-script
  language but Vietnamese keys headwords and form rows also without marks (the Hungarian and Estonian misread variants
  removed; Norwegian marks now also reach nb and nn dictionaries), text from recognition is also looked up folded, and
  flags stand in the language chips, the OCR model list, the download screen's title, the turned-off languages' cards
  and the first-run list. Checked on the emulator (run log 2026-10-29, `languages/marks`; the first-run list not).
  Open for the owner: the plan's question 1 (extra results through the fold: a third or more of running text in
  Italian, Portuguese, Spanish, Irish and French gets one or two below the words as written; Irish was looked up as
  written by group 5b's question 11; the folded keys also grow a dictionary's index, by up to 79% of its rows in
  Hungarian, 76% in Turkish, 72% in Czech) and question 2 (the word forms import without the dictionary's
  headwords: Davom
  finds davo "my" with uz–ru alone). Follow-up: 14 of Lingua Libre's Uzbek titles write ‘ for ʻ, so those
  recordings are not found. With uz–ru and the word forms alone, Davom finds davo with "my": the forms dictionary
  brings forms, not headwords, so the rule-only filter does not know davom (the import could keep the lemmas).
  Seen while checking Hungarian, older than the group and left for later: after the service was turned off and on
  within a second, Home said "the system stopped the service" while the bubble worked; right after the interface
  language went from Russian back to System, the language chips of the Anki and Audio settings stayed Russian until
  the screen was opened again.
- Group 5d (`plans/2026-10-19-group-5d.md`), built on 2026-10-29 while the owner was away on `languages/5d`
  (rebased on `languages/main` `9cf24772`) and merged into `languages/main` (`f14819a5`, a fast-forward; the main
  session's check: every bundle rebuilt to the same sizes, the same suites pass): Bulgarian,
  Macedonian and Mongolian with their support classes, bundles and ending lists (Bulgarian 9 rules for words without
  an entry, Mongolian 25 in every vowel-harmony variant with the Turkic names, Macedonian on the Bulgarian bundle
  without its endings), catalog entries (Wiktionary, wordfreq for bg and mk, Leipzig's Mongolian news built on the
  phone, PaddleOCR's Cyrillic model recommended, Tesseract unticked), flags, bubble letters Б, М, М with the codes БГ,
  МК, МН, fonts (Sofia Sans for Bulgarian only; Montserrat and Commissioner, which draw the Bulgarian letter forms in
  Bulgarian text), the import cleanup of Wiktionary's export faults for every language, the Macedonian fixes after
  recognition and the retry for recognized words (Л → Љ, then С → Ѕ), strings in the 17 locales. Checked on the
  emulator (run log 2026-10-29, `languages/5d`); left out there and run afterwards (below): ANK45 (the Anki sentences), Bulgarian and Mongolian with
  on-device recognition, Montserrat under Macedonian. After the rebase the Bulgarian and Mongolian descriptors were
  marked pure for the bundle check (bg.js 86 to 58 KB), every bundle was rebuilt and the new strings got Arabic,
  Persian and Hebrew; unit tests (1,945, four skipped), lint, page (146), glue and mutation (146, one skipped),
  catalog and Python tests pass, the engine's instrumented tests 72 of 72. Open for the owner: the plan's questions 17
  (Mongolian о and у find ө and ү through the folded marks, provisional), 18 (С → Ѕ in the Macedonian retry,
  provisional) and 19 (hosting the Mongolian WordNet dictionary, parked); Macedonian is past the folding plan's
  threshold (10.3% of typed words get an extra result: и → ѝ, се → сѐ), one more line under its question 1.
  Two import rules apply to every language's Wiktionary import, not only these three: a row that repeats an earlier
  one word for word is kept once (a set of 64-bit row hashes over all term banks of the archive: by estimate, not
  measured, some 40 bytes of native memory a row during the import, tens of MB for a million rows), and a form-of item whose form is a lone ending of its lemma (at
  most three letters, fewer than the lemma's, another first letter, only number and definiteness tags) is left out;
  a gender after a lemma's name ("куќа f") is dropped too. Fixed after the merge (main session): the Audio settings'
  test word follows the shown language also when the active one changes elsewhere, as from the bubble menu (SET21,
  `testWordAfter`); the Slovak import row of `notes/language-rules.md`'s Engine table is whole again.
  The three checks left out ran on `languages/main` `ff87b33c` (run log 2026-10-29, `ff87b33c`), all passed:
  PaddleOCR v5 alone reads the Bulgarian and Mongolian samples (ѝ as и, кнѝгата as книгата, which still find ѝ and
  книга; ө and ү right) and its words look up as with cloud recognition; Montserrat under
  Macedonian draws the Russian letter forms; the Bulgarian and Macedonian Anki sentences keep г., пр. н. е., проф.,
  ул. and нпр. and end after и т.н. / итн. before a capital (ANK45 now F; PaddleOCR's one-line paragraphs cut them
  at the line ends).
- Wikipedia as a corpus (owner's remark, 2026-10-28 night): some small Wikipedia editions were written largely by
  non-speakers (Scots in 2020; Greenlandic, machine-translated, closed in 2025; neither is in the app). Checked with a
  few web searches, not a full audit, as the owner asked. Wikipedia text gives the frequency dictionary of Latin (Esperanto's and
  Swahili's moved to Leipzig's web and news texts) and the mutation exception lists of Welsh and Scottish Gaelic; groups 5c and 5d use Leipzig
  news corpora (Estonian, Azerbaijani, Uzbek, Mongolian), and group 6's research names Bashkir's Wikipedia as its only
  Leipzig corpus. Found: Uzbek Wikipedia had machine-translation trouble after 2022 (the app uses Uzbek news, so
  nothing changes), and a 2026 study (arXiv 2608.21821, a username heuristic) counts 41.5% of the Swahili articles it
  sampled as bot- or translation-made, the highest of its editions. At the owner's word the Swahili frequency
  dictionary now comes from Leipzig's Swahili news (`swa_news_2020_30K`, missed before, as only the 100K names were
  tried): the Wikipedia's top words carry the stubs about languages and places (`notes/languages.md`, Swahili).
  Nothing was found for the others, Scottish Gaelic included; the Gaelic exception list's seven words are common
  Gaelic words.
- Decided and built on 2026-10-28 night and 2026-10-29 (main session):
  - the bubble glyph is the first letter of the language's own name, and quick languages whose letters look alike
    show their codes, Cyrillic ones in Cyrillic (`8f51b2db`; languages plan row "Bubble glyph"); BUB19 passed on the
    emulator (run log 2026-10-29);
  - Esperanto's frequency dictionary comes from Leipzig's web texts of 2012 (`cb3c1d7e`; DIC39 due again);
  - language flags in more places are decided (languages plan row "Language flags in more places"), built and merged;
  - the language chain stops after group 5d; groups 5e and 6 start only at the owner's word (5e: given on 2026-10-29,
    its session started that afternoon; one language a branch, each merged before the next starts: Marathi
    `languages/mr` `0a6364c7` is merged, with the language-coded flags in the bubble menu and the fonts and backup
    files shared by Hindi and Marathi; the main session's recheck: 1,974 unit tests, lint, page, glue, catalog and
    Python tests, every bundle rebuilt byte for byte; the session's own device run and engine tests 73 of 73 are in
    the run log; Tamil `languages/ta` `7520bf41` is merged, with `DravidianSupport` for what Tamil, Telugu and
    Kannada share and a soft hyphen inside a word read in every spaced language; the main session's recheck: 1,992
    unit tests, lint, page (148), glue (155), catalog (11) and Python (86) tests, all 57 bundles rebuilt byte for
    byte; the session's device run and engine tests 74 of 74 are in the run log; Telugu `languages/te` `b0bfb95f` is
    merged, with the word-end import key (`HeadwordMarks.endingReplacements`, Telugu -ము as -ం); the main session's
    recheck: 2,007 unit tests, lint, page (148), glue (159), catalog (11) and Python (86) tests, all 58 bundles
    rebuilt byte for byte; the session's device run and engine tests 75 of 75 are in the run log; Kannada
    `languages/kn` `ec6c47e0` is merged; the main session's recheck: 2,023 unit tests, lint, page (148), glue (163),
    catalog (11) and Python (86) tests, all 59 bundles rebuilt byte for byte, and the device cases the branch's run
    did not reach (Anki sentences, audio, fonts); the session's engine tests 76 of 76 are in the run log; Cantonese
    `languages/yue` `4f787dde` is merged, with Jyutping search and readings, the Hong Kong and Taiwan variant
    characters in lookup and frequency, tones 5 and 6 colored and the zh-HK voice when the phone has no yue-HK one;
    the main session's recheck: 2,048 unit tests, lint, page (154), glue (166), catalog (11) and Python (89) tests,
    all 60 bundles rebuilt byte for byte; the session's device run and engine tests 81 of 81 are in the run log; the
    group is done). Group 5d (Bulgarian,
    Mongolian, Macedonian) is merged into `languages/main` (bullet above);
  - a cloud session did five backlog tasks (section "Cloud session 2026-10-29"): `cloud/backlog-2026-10-29` (interface
    translation check, candidate interface languages, smaller language bundles, converter data) is merged into
    `languages/main` (`3e82e306`; every bundle rebuilt from the merged sources, the 5c, marks and az/uz bundles shrank
    by 25-28 KB too; 1,909 unit tests, lint, the engine's instrumented tests 68 of 68 with the text rules' Thai case).
    Strings added after `772bbad7` did not go through the translation check. The right-to-left strings had their
    mirrored screens checked on 2026-10-29 and are merged into `languages/main` (section below).
  - a second cloud session rechecked group 6's research against `languages/main` (section "Cloud session 2026-10-29,
    group 6"): branch `cloud/group-6-research-2026-10-29` (plan, notes, a draft patch and three measuring tools; no
    app code); the owner answered its questions 27 and 29, left 28 to the main session and deferred 30 for later.
  - the main session on 2026-10-29 afternoon (merged into `languages/main`): the owner's answers on folding, word
    forms, Anki wording, the French tab and the right-to-left release recorded (`66a27013`); a wty region chip of
    another country (🇧🇷🎯) shows its direction in the interface language, also inside a definition; Arabic elative,
    non-past, subjunctive and Vietnamese Northern and Southern form tags named; lists built in the app joined with
    the interface language's separator (`Lists.kt`); the French Search tab reads "Rechercher". The FreeDict converter
    keeps Spanish subject labels in parentheses and the text of cut links (its residue rule had dropped 3,869 of the
    10,093 Spanish definitions); FreeDict de, en, es, fr, it, pl, zh → ru and OpenRussian ru-en rebuilt, checked entry
    by entry and on the emulator, the private archive's copies and manifest rows replaced. POP53, POP54, SET22 and
    DIC50 passed (run log 2026-10-29, `combine-cloud`; POP53's en-en part not run). The group 6 recheck is merged
    (`52af6f7d`); its question 28 is settled by the folded plan's question 1 (a).
  - `notes/hosting-files.md` lists every file to host with source, license, size, status and plan rows; the plans
    and docs it contradicted are fixed (`ocr-models-1` is a regular release never marked latest, wordfreq lists are
    built on the phone, PanLex uses the pinned CC0 dump). Open there: whether the archive's copies of the catalog's
    files are ever served from our hosting.
  - Answered by the owner on 2026-10-29 after the measurement: the folded plan's question 2 (a), a headword list in
    the word forms import for Uzbek and Azerbaijani (Uzbek: 1,445 wrong results removed, no right one), to build;
    group 5c's questions 18 and 19 (a), as built. Found while
    measuring: the rule filter (`RuleOnlyResults.throughAny`) takes a form row whose tag is named as a rule (uz
    dative, genitive, accusative, locative; az plural, converb) for a rule's result and drops it beside an entry
    (75 Uzbek tokens, 693 Azerbaijani: deyil → demək); a plain bug, fixed apart from the question (form-of steps
    marked by the native lookup, `notes/language-rules.md` bug 48; engine instrumented tests 72 of 72, LK82's
    kengligiga → kenglik on the emulator).
  - Group 5e's questions answered on 2026-10-29: 18, 19 and 24 as built; 21 widened (a language whose flag another
    language also shows carries its code badge wherever its flag is shown); 22 and 23 a "Word forms" item for Tamil
    and Telugu; 20 the present, past and -ून Marathi endings that pass a check of right against wrong results; 25 as
    built (row "Cantonese frequency" changed); 26 (sentences across a recognition paragraph break) kept as is. To
    build: 20-23 and the folded plan's question 2; the owner asked for nothing new beyond them until the weekly limit
    resets.
  - Answered the same day, to build after the weekly limit resets: group 4e's questions 23 (ending consonants by the
    grammar) and 24 (dictionary form rows and verb chains first at the same length), each with a count first; 25-27
    as bugs (the "without" rule, the pronouns' case forms, PanLex Title Case phrases); group 5e's question 27
    (words.hk's frequency list for Cantonese, ticked, once checked to hold 我哋 佢哋 你哋 喺度 為咗); the folded plan's question 3 (the headword list in Hungarian, Tamil and Telugu: measure first) and group 5e's question 28 (a short list of irregular Marathi past stems, each kept by a count). Group 6's
    question 30: a report to wiktextract only (the agent drafts it, the owner files it); the renaming of the Turkic
    Russian-Wiktionary tags goes to the Backlog, to build if the fix does not reach wty's releases.
  - Built on 2026-10-29 evening (main session and four subagents, `combine-cloud`): the "Word forms" item for Tamil
    and Telugu (ta-en, te-en; mandatory unless the whole dictionary is ticked) and Telugu place words found from their
    dative (`1027f4a4`); Marathi present, past, perfect participle and -ून/-ऊन verb endings, each kept where its right
    results outnumber the wrong ones, with नेते, नेता, चाहते, चाहता, सांगली and सलून left as written (`69e62589`; the
    irregular आली, आल्या and their participles still find nothing, as no list of irregular stems is built); a headword
    list in every word forms import, counted as entries by the Uzbek and Azerbaijani rule filter (`d8a69c1c`; Hungarian,
    Tamil and Telugu could take it with one line each, a question for the owner; word forms imported earlier work as
    before until updated); the code badge on every flag another language shows, wherever the flag is drawn (`3a8e0195`,
    checked on the emulator by its agent except the first run, the not turned-on list and the flag dialog); Home's word
    forms status counts the whole dictionary they are cut from, as turning a language on did (a plain bug, seen on the
    emulator with ta-en installed). Engine instrumented `LanguageLookupTest` 51 of 51; cases LK92-94, DIC51-52 and
    LNG47-48 added, BUB21 changed. The wiktextract report draft was widened after a check of 21 Turkic languages'
    tables (group 6 plan, question 30) and filed from the owner's account as
    https://github.com/tatuylonen/wiktextract/issues/1734.
  - Found on the emulator, to look into after the weekly limit resets: the first screen after the app is installed or
    updated names languages in English under a Russian interface (Home's "Cantonese"); reopening the app gives
    "Кантонский". `Language.displayName` reads `Locale.getDefault()`, which seems not yet to carry the per-app locale
    on that first start.
  - Child sessions at the end of 2026-10-29 (owner: archive those with no planned work): archived group 5c research,
    group 5e research, the app and download fixes and the OCR text rules (their branches are in `languages/main`);
    group 5a and 5d research could not be archived while a Remote Control client holds them (the owner archives them
    from the sidebar); group 5b research shares its worktree with the private dictionary copies and stays with it.
    Kept for planned work: group 5e (Cantonese frequency, irregular Marathi pasts, the Tamil and Telugu headword
    measurement), group 4e research (its questions 23-27), the port to main, the private dictionary copies (hosting),
    the emulator checks and the diagnostics build (its export).
  - Before the full release of the languages branch, remind the owner of the five waiting Paddle models (Thai,
    Devanagari, Arabic, Tamil, Telugu; `notes/hosting-files.md`); until then they stay unreleased (owner, 2026-10-29).
  - The translation review by separate agents waits for the owner's command (languages plan, Backlog).
- Backlog: composing the test model for all 62 languages (owner's question, 2026-10-29, made precise the same day): a
  pass over the plans, the language rules, the code and the existing cases that writes the missing cases, not one that
  runs them. It looks for each language's own points (script, rules, sources, the engines chosen) and for rules made for
  a set of languages, and gives each point a case of the fitting kind: an emulator case, a check on corpus data, an
  integration or a unit test. About 12 rule families, one session each, with a closing pass that merges the cases into
  `test-model.md`; estimated for the owner at 15-25% of a weekly limit. Running the cases (the corpus checks above all)
  is a separate task. Starts on the owner's command, after the limit resets.
- Backlog: revisit the Turkic form tags of Russian Wiktionary when
  https://github.com/tatuylonen/wiktextract/issues/1734 closes (group 6, question 30; owner, 2026-11-10). Check that the
  next kaikki.org ruwiktionary dump and wty's next release (tt-ru, ba-ru, ky-ru) carry genitive and ablative. If wty
  still shows the old tags after its input is corrected, follow up with wty.
- Backlog: the network audit with an offline mode (request 54), sending text to AI and translator apps (request 47,
  far). The bubble menu on the docked bubble (request 75) is done (settings rework below). The full code review per module (`notes/module-map.md`)
  and `plans/2026-10-15-full-code-review.md` start only on the owner's command.
- Phone-only cases: "Not on the emulator" in `ai/test-model.md`.

## Right-to-left interface languages (2026-10-29, merged into `languages/main`)

`cloud/rtl-strings-2026-10-29` (Arabic, Persian and Hebrew strings) merged onto `languages/main` `3e82e306`; the 26
strings added since the cloud branch started (the debug app's text action, two font notes, 16 form-of tags, 7 Turkic
inflection labels) translated into the three. Checked on the emulator in the three locales (run log 2026-10-29,
SET18-SET20) and fixed: the back arrow and chevrons mirror (`autoMirrored`, also the volume, lookup and dictionaries
icons), expand arrows use their own icon, the bubble's side segments keep screen order, menu paths in the three
scripts take ←, Persian Lookup is told from Search, and text not in the interface language keeps its direction
(`ownDirection`; a catalog description falling back to English names the languages in English). Released,
provisionally: `locales_config.xml` lists ar, fa and he (17 languages), `unlisted` is empty. Unit tests 1,915 (four
skipped), lint and page tests (146) passed.

- Provisional, for the owner (languages plan questions 94-100): ← in menu paths, the side segments, the mirrored icon
  set, Persian Lookup's name, the release with the flags SA, IR, IL, English catalog texts.
- Open: question 93 (Arabic form tags); lists joined with ", " in code (question 100); catalog and font texts in the
  three (question 99); Wiktionary has no ar, fa or he gloss edition.

## App fixes from the owner's answers of 2026-10-28 evening (2026-10-29, merged into `languages/main`)

Built on `claude/app-fixes-1028` and merged into `languages/main` (`14c9b591`); the network timing also on `main`
(`f4b33207`, from `claude/network-timing-main`). Plan: questions 72 (2), 77, 81-85 of the languages plan, question
16 of the group 4c plan.
- Downloads: a lost network gets 3 s to show (was 2 s) and the run waits 15 s for it (was 30 s).
- The debug build's selection menu item is "Look up in Screenlate Dev" (`app/src/debug/res`, 14 locales).
- The text detectors are one item, "PaddleOCR v6 text detector" (v5 the same), in every locale.
- The import notification hides Cancel while a dictionary is registered (`DictionaryRepository.import`'s
  `onRegister`); the task card's Cancel stays and still comes too late there.
- Home's "Download again" card stays hidden while the dictionary's download waits or runs, also after the app is
  left and opened again (it was not fixed before: the set was per ViewModel).
- Every Tesseract model of every language says it misreads busy screens; `LanguageSupport.tesseractMisreadsBusyScreens`
  and its Thai and Khmer overrides were removed after the merge with the OCR text rules.
- The download screen's size after import: measured sizes (`catalog/installed-sizes.json`, 137 entries, written by
  `scripts/catalog/installed_sizes.py`), else shares per kind; the free space check takes a quarter more or a share
  above the largest measured. Chinese's defaults read 69 MB, as their import takes (43 MB with the old ×3). Refresh the
  file after new catalog dictionaries are imported on an emulator.
- DIC9 no longer expects a spinner.
- Checked on the emulator (run log 2026-10-29): BUB20, DIC11, DIC47 (one archive), DIC48, LNG17, LNG37; the
  instrumented `DictionaryRepositoryTest` 18 of 18. Not tried: a task with several archives (Cancel back for the next).
- `AudioFinderTest > a source that does not answer in time is skipped` failed once under load (a wall-clock bound),
  passed on the rerun.

## Settings rework and the docked bubble's menu (2026-10-28 night, merged into `languages/main`)

Plan `plans/2026-10-28-settings-rework.md` (decisions, the owner's later catalog messages, deferred questions).

- Done: Text recognition page (engines, OCR boost, reduce load, on-device models, app text, OCR test; About lost its
  Tools card); Bubble keeps its own settings and a row to the hidden apps page with their count; Anki and Audio are
  two pages with their own resets; Background work ends with the allowlist note; the dictionary catalog is collapsed
  by groups with English, the language itself and the interface language on top, the other translation languages in
  "Other languages" and the frequency, pitch and kanji groups under "Supplementary dictionaries", headings without
  arrows; holding the docked bubble opens the hold menu (flags and Open Screenlate, no copy items).
- Fixed on the way: catalog and language setup headings showed lowercase language names in Russian (a capitalizing
  helper shadowed by an import, `notes/build-environment.md`); the Audio hint's "Auto play".
- Checked on Pixel_10_Pro (run log of 2026-10-28 night). Not reached there: the e-ink hint's link to App text (shows
  only on e-ink models), the overlay's models link, Home's failed-audio link, an uninstalled hidden app in the count,
  the hold menu's flags (one quick language) and other dock sides.
- The questions deferred overnight (layout of Text recognition and Audio, the catalog's heading name, the order and
  default state of its top groups) were answered on 2026-10-28 evening (plan, "Questions answered").

## Camera follow-ups from the phone build (2026-10-27 to 2026-10-28, merged into `languages/main`)

The owner's feedback on the phone build, worked in the coordinating session's worktree `.worktrees/camera` on
`features/camera-followups` (from `features/camera-lookup` `be79b43c`). Decisions in the camera plan (rows "Photo
reading", "Camera settings: recognition", "Bubble menu over a photo"; changelog 2026-10-27):

- A photo is read whole once by default, scaled to 1500 px; High accuracy (Camera settings, a "Recognition" group
  first, with an Engines row that opens Bubble → Screen recognition) reads by tiles plus the overview as before;
  Recognize more accurately, first in ⋮, reads a large photo read whole by tiles once. Stored recognitions carry the
  mode (`RecognitionCodec` version 4; older ones read as tiled). A photo read whole is pending while High accuracy is
  on; a tiled one is not while it is off.
- With Both, a photo tile is read by the cloud alone and by the device only when the cloud fails (it waited for the
  device before).
- The popup no longer shows the previous word for a moment: a popup opened again stays transparent until the new view
  is drawn (`LookupPage.whenDrawn`), and an open one moves to the new word only then. Screen scans too.
- The bubble's hold menu has no Open Screenlate while Screenlate is in front; a menu without items does not open.
- New cases: BUB17, POP39, CAM56–CAM58; CAM7 and CAM55 reworded.

Checked on API 37 on 2026-10-28 (run log in `ai/test-model.md`): POP39 frame by frame, BUB17, CAM7 and CAM56–CAM58
pass. Not seen on the emulator: BUB17's vibration (the AVD records none) and CAM58 for a photo up to 1500 px (unit
test only). The phone keeps its own checks (above, "Camera feature").

## Camera code review (2026-10-26 to 2026-10-27, done)

Plan: `ai/plans/2026-10-26-camera-review.md` (its "Current position" is the place to continue from). Checkout:
`C:/Users/vpr/.codex/worktrees/camera-lookup/Screenlate`, branch `features/camera-lookup`. Areas 1–3 are reviewed
(runs 1–4) and pushed. Area 4 (photo recognition in `core:ocr`): runs 1–4 are recorded and fixed, committed in
`a16ceda7` and pushed. The owner answered questions 1–8 on 2026-10-27; the work from the answers (the plan's "Work from the
owner's answers") is done with unit tests and checked on the API 37 emulator: the overview pass, the 4 MP picture,
`{document-title}`, the popup's follow (cheap: no redraw of its own), the 100 MB message and the camera language's
return. Run 2 covered that work too. The final E regression on API 37, the instrumented tests on API 37 and API 30
and a manual CI run passed (run log in `ai/test-model.md`, 2026-10-27). That day the emulator ran about three times
slower (ML Kit's band 3–4 s, so the device draft never came before the cloud; drag frames 113 ms median): recheck NF1
and NF3. The owner got a minified arm64 Dev build of `a16ceda7` (20.6 MB, debug-signed; R8 mapping in
`testdata/local-research/builds/`). The emulator lock is released.

## Camera photo lookup (2026-10-25)

Every phase is complete: phase 3 (images from the phone) after phase 2 (internal photo history), phase 1.5 (emulator
acceptance) and the restyle after the owner's chosen design; all on `features/camera-lookup`, rebased onto
`languages/main` at `073c50a4`. Checkout: `C:/Users/vpr/.codex/worktrees/camera-lookup/Screenlate`. Latest commit:
"Import images from the photo picker and the share sheet" (find the hash with `git log -1`).

Images from the phone: the round button left of the shutter, ⋮ Import from gallery over a photo and over the live
camera, and a button on the camera-access page open the system photo picker for one image; "Share → Screenlate" for
an image opens the Camera tab with it (during the first run it waits until the Camera tab is opened). The image
becomes the current photo and is recognized at once; automatic saving applies; an unsaved current photo gets the
three-button question after the pick. JPEG, PNG, WebP and HEIF are kept as they came, other formats become a PNG.
1652 JVM tests pass; `PhotoImportDeviceTest` 3/3 on API 37; the flows checked by hand on API 37 and API 30
(CAM42–CAM46). Found and fixed: a share without a read grant did nothing (now "The image could not be opened."); any
app could share a link to the app's own files (lint), now only another app's `content:` link is taken.
Not checked by hand: no second import after a restart from the recent apps.

History: manual Save to history in ⋮ or Save automatically after each capture; a grid page newest first with date and
language flag, tap to open with the stored text, long press to select and delete; ✕ closes a photo, asking about one
outside the history with manual saving; the latest thumbnail right of the shutter; Camera settings (from ⋮ and
Settings, before Appearance) with the switch, photo and MB limits (0 = none, a question before lowering below the
history), usage and Clear history. Owner's change at the end: a photo that leaves the history is deleted, the one open
on the Camera tab included. 1636 JVM tests pass; checked on API 37 by hand and API 30 by `UnsavedPhotoDialogTest`
(CAM34–CAM41). Two bugs found and fixed on the emulator (the question's Save on the history page did nothing; a
deleted photo's thumbnail decode). Not checked by hand: the e-ink history button.

Restyle (design A with the owner's changes): a status strip above the photo with the language chip, the warning,
Recognize, the status line and progress; the chip's dropdown with flags, "Active", missing dictionary or model and
Manage languages, also floating over the live camera; Save to gallery always in ⋮; the 4:3 live preview at its viewer
size with a blurred live fill around it (black on e-ink); the ring shutter and the zoom pill; the permission view with
an icon and title. Checked on API 37 by hand and on API 30 by instrumented tests; CAM27–CAM32 moved to F, CAM33 (zoom
kept when the strip changes height) has only its unit test so far.

Phase 1.5 ran the remaining CAM/NAV cases on API 37 and API 30 and found two bugs, both fixed: highlight margins
bled over the toolbar above a zoomed photo (highlights are now clipped to the photo's visible part), and a pull-out
right after tapping the Camera tab scanned the previous page (the page now becomes the source from its start, not
when resumed). CAM3, CAM4, CAM6, CAM7 and NAV3 moved to F. Ordinary screen regressions pass: pull-out/OCR draft and
cloud final, moving without rescans, Anki add/duplicate/picture/audio/translation, audio list, the translation
button, logs without terms, the home languages card. Root checks: 1586 JVM tests, 0 failures, 5 skipped; no new lint
findings. Evidence in the `ai/test-model.md` run log. Physical sharpness/focus/flash/delay/memory checks remain.

The "Open Screenlate" second-screen fix is in `languages/main` (`073c50a4`); `main`'s `ai/` copy is not updated.
Decided: the Search tab no longer opens the keyboard by itself (it covered the bottom bar).

Phase 1.4 adds retained original-image leases, source-specific NoteImage adapters, fitted photo crop coordinates,
original-pixel/EXIF crop decoding and explicit gallery export with pending-write rollback. Notes pin source text and
language; a closed scan cannot open a late editor after preview decoding. Screen placement/ownership stays covered.
Gallery copies original bytes without OCR data and remains independent of private-photo deletion. All new strings
are translated in 14 locales; no new backup integration or broad storage permission.

Required checks pass: root debug assembly/JVM tests/lint, 1585 tests with no failures, and 146 page tests. On both
API 30 and API 37: original-photo/MediaStore tests 3/3, crop editor/screen regression tests 8/8. Actual API 37 popup→
photo crop→local Anki succeeded with a generated Japanese sentence and a 1541×1257 original-pixel attachment while
app active language was Slovenian. The temporary Japanese Anki settings were restored. Gallery success, byte identity
and survival after private deletion were verified. No owner's collection, account, sync or AnkiWeb operation.

Next: the physical-device checks on the phone (sharpness, focus, flash, capture delay, memory, and now the picker and
a share from the phone's gallery); merging is the owner's decision. No merge of the camera branch into either main
branch. Emulators, test APKs and the shared lock are cleaned up; API 37 has no current photo, automatic saving off and
no limits; API 30 has the universal debug APK at its original unanswered first run.

## Release from `main`: open items (2026-10-23, updated 2026-10-28; owner: come back to it later)

No release is planned yet (`plans/2026-10-15-main-fixes-and-backups.md`, decision "Release"). Before one, from the
check of `main` at `fee4c9fb` against v0.2.3:

- Ported to `main` on `claude/port-fixes-to-main-3e7385` (from `main` 2df1e55c; merged into `main` as `b61b7a24` on 2026-10-28), one commit each:
  the own input merger (`e16394c6`: a download queued after a stopped one fetched the stopped dictionary), partial
  downloads in `no_backup` (`16225ee0`), the wait for a network instead of stopping, with the "Waiting for a network"
  labels of `fa1b0863` (`fd5e8dd0`, adapted to `main`'s single chain and its retry count: a lost network counts no
  retry, ends are recorded so a dropped result is not run again), the app opened with the launcher's intent
  (`5f4a75d6`), the audio clip directory made again after a cache clear (`ca52b3da`), the popup hidden until its new
  view is drawn (`bc6d36de`, without the camera's `move`), no Open Screenlate in the hold menu over the app
  (`a597e88f`, without the photo part), the downloadable popup fonts named in NOTICE (from `c08f5f64`), and ignore
  rules for JVM replay logs, Python bytecode and `testdata/apk/`. Checked: unit tests 622, page tests 107, lint; on
  the emulator DIC23, DIC24, DIC29, DIC31, BUB16 (the hold menu path), BUB17 and POP39 (`test-model.md`, run of
  2026-10-28).
- Left on `languages/main`: every language-specific fix (they fix code `main` does not have), the camera's fixes
  (its review found nothing outside the camera code that `main` has: the WebP side limit only matters for photos, the
  first-run page requests and the language of the pages the app opens have no counterpart), the two import chains
  and the shared waiting card (`4c1df97e`, `c38082a8`: a feature; `main`'s catalog card already keeps a download from
  being queued twice), the localized catalog titles (`9aec26d9`: `main` has none), the reset button's removal and
  the interrupted reset message (`17a01c5a`, `5c0e041c`), the Search tab without the keyboard (`290217bb`: `main` has
  no tabs). The neutral "characters of the word" wording (`c08f5f64`) stays out: `main` is Japanese only.
- Fix round after the review of the port (2026-10-28 night, `72ad5f68`, `0bf33bd9` and `d1f8ee9f` on the same
  branch; the parts `languages/main` has the code for on `claude/download-fixes-lang`):
  - The first import of a process deleted the whole cache folder older versions kept archives in, so a picked file or
    collection copy queued there before an update was missing when its import ran. The folder now follows the
    downloads folder's rules (kept while a queued import names the file; with the archives in use unknown, kept for
    six hours) and goes once it is empty (`StorageCleanUpTest`).
  - WorkManager counts every run, also those it stops for a lost network, and its exponential backoff grew with each:
    after seven lost networks a download waited about half an hour for its next run, and a break-off after that an
    hour for its retry. On `main` a download that broke off waits 30 s, 1 and 2 minutes in its run (shown as
    retrying) and continues; `languages/main` already queues its retries anew (`requeue`). On both, a download whose
    network went keeps waiting in its run and tries again every 30 s instead of a retry result, and downloads have
    the least linear backoff (10 s a run), which only applies after a stop. The choice between a lost network and a
    break-off is `failedRead`, with tests.
  - Checks: `main` unit tests 629, page tests 107, lint; `languages/main` unit tests 1750, lint. On the emulator
    (`test-model.md`, 2026-10-28 morning), all passed: DIC24 as an update from `main` 2df1e55c with a file import
    queued behind a download (it installed, the emptied old folder went with the next process) and Clear cache with a
    download waiting for a network; DIC29 on both branches; DIC31 on `main` with the retries waiting in the run.
- Answered (owner, 2026-10-28 evening): `am instrument` force-stops its target, so the app module's instrumented
  tests (`OpenAppTest`) run only against a build installed under its own package (as `com.vpr.screenlate.debugmain`
  was), never against the `languages/main` app whose service is on. `OpenAppTest` on `main` was checked by hand.
- Not checked yet: `OpenAppTest` on `main` (it was run on `languages/main`), the E cases on `main`'s final build
  (each change was checked alone when built), the upgrade from
  the v0.2.3 release (last run 2026-10-14, on the language branch), a release build with R8 (CI builds debug only),
  the own log, the service-off notification and the overlay crash fix on a real phone (the owner's diagnostics build
  predates them; the ColorOS user gets the CI debug build `fee4c9f`). The crash fix and the delayed notification were
  checked on the emulator on `languages/main` with the commits cherry-picked, not on a `main` build.
- To weigh: the "Screenlate service is off" notification also comes when the user turns the service off, as the app
  cannot tell the two apart; the code review of the new code (`plans/2026-10-15-full-code-review.md`, which covers
  `main`'s changes) has not started and says no releases; the ColorOS user's logs may call for an allowlist hint.
- Release notes draft: drop the romaji item (`94f5ed9e` was reverted by `ce6e7c81`, owner's choice of 2026-10-15);
  add the ported fixes above.
  The version number is asked at release time.

## User report (2026-10-20): the bubble disappears on a ColorOS phone

A user of v0.2.3 sent a screen recording: the bubble and popup vanish 2–3 s after most scans and the accessibility
switch goes off by itself; once it came back by itself. Analysis, ranked causes (a crash during recognition, or a
force-stop by the phone's background manager), the questions and log steps for the user and the app-side options are in
`ai/notes/oem-background-limits.md`. The user's first log (Android 16) covers only a fresh process: no crash on record
and, if saved right after a disappearance, no force-stop either, so ColorOS turning the service off without a force-stop
is now a candidate too. The 2026-10-22 logs settle the scan-time case: the system unbinds the service ~1.2 s after the
finger leaves the floating bubble, the process lives on (no crash, no kill); one later stop was a force-stop. Which
ColorOS component does it is not in the app's log; experiments for the user are in the note. An r/Oppo thread (seen by
the owner) reports ColorOS 16 builds turning off every downloaded app's service and an update resetting app permissions;
the user is asked to test with a second app's service on. Web reports (in the note) say ColorOS 16 restricts the
accessibility services of apps installed outside a store and that its security app's allowlist may help; the user is
asked about both. Outcome (relayed by the owner, 2026-10-28): the user added Screenlate to the allowlist, and the
service is no longer turned off. Built on `claude/competent-rhodes-6bde05` (owner's choices, regular builds) and merged into `main`
(687f7029) and `languages/main` on 2026-10-22: the app's own log file (request 71 of the languages plan: 8 MB,
`noBackupFilesDir/logs`, exported before the logcat part, exit reasons at each start), a stop report in the log and a
"Screenlate service is off" notification at every stop. Test model UPD4-UPD7, all passed on the emulators on 2026-10-22
(run log); the check added naming of system packages hidden from the app.

The overlay crash when the service comes back (languages plan, request 78; fixed on `claude/jolly-cray-bc8ce9` from
`main`, for the coordinating session to merge into `main` and `languages/main`): the system takes the service's window
token at unbind before the service hears of it, and the controller's first settings could arrive in between and add
the overlay with the dead token (`BadTokenException`). `OverlayWindows.add` catches that exception only and logs it;
the overlay adds its windows whole or not at all, the bubble menu and crop editor skip theirs. Reproduced and checked
with jdb on the emulator (UPD8, `OverlayWindowsTest`); build, unit tests, lint and 107 page tests pass on the branch.
It plays no part in the user's ColorOS logs (no crash there; `notes/oem-background-limits.md`).

The "Screenlate service is off" notification (owner, 2026-10-22; same branch): posted with the check 3 s after a
stop, and only when the service has not connected again since (`StopFollowUp`, a count of connections in
`OverlayServiceStatus`), so `uiautomator dump`, which pauses the service for about 1.5 s, no longer flashes a banner.
The stop report and the 3 s line stay; with notifications off, a log line. UPD6 changed, UPD9 new; both passed
on the emulator on 2026-10-22 (run log), as did 615 unit tests, lint and 107 page tests.

## Work in progress (2026-10-22, night): the build chain

Day of 2026-10-22. wty's release 2026.10.22 fixed both reports (contractions back, Tatar added) and reverses every
alt-of row (languages plan, requests 73 and 77, question 87: misspelling redirects shown as they are); the follow-up
session of request 77 waits as a card for the owner. Disk D: ran full (0 bytes; the project itself holds a few tens of
GB, the rest is outside it): with the owner's leave the build folders of 13 idle worktrees were deleted (17 GB free;
`elegant-carson`'s build kept some files Windows refused to delete); groups 5a and 4e were paused and resumed. Group 5a's
chain (sv, no, da, ro, la, lt on `languages/lt`, checked on the emulator) and group 4e's follow-ups with its wty recheck
(`languages/kk-followups`) are merged into `languages/main`; build, unit tests, lint, 145 page tests and the glue tests
pass on the merge. 4e's new device cases are LK61-LK63 (LK63, one-letter words, checked on `f7161a80` the same day). Every language bundle was
rebuilt from the merged scripts (5a had rebuilt only `ro.js` after its last glue change; `notes/build-environment.md`).
5a's wty recheck is merged as well (no behavior change). Slovak (`languages/sk`, with the Czech dictionaries as its
fallback) is merged too: build, unit tests, lint, 146 page tests and 64 glue tests pass on the merge, its eight cases
passed on the emulator, the owner answered its questions 24-26 as built; its run found an overlay crash when the
service comes back (languages plan, request 78). 5a's device checks are done (no recommendation changes). Slovenian
(`languages/sl`, below) is merged: build, unit tests, lint, 146 page tests and 67 glue tests pass on the merge, its
six cases passed on the emulator; the owner answered 5a's questions 21-23 and 27 (all built in the later run). The
chain pauses here (owner, to keep the week's usage limit): Esperanto, Albanian,
Swahili, groups 5b-5e and group 6 run later. Group 4e's answers to its questions 16 and 18-22 (`languages/kk-answers`)
are merged; their four cases passed on the emulator. The ColorOS branch is merged into main and languages/main (owner).

The night of 2026-10-22 runs on its own (languages plan, request 76): the build order of request 72 to the end, one
block at a time, each checked and merged into `languages/main` by the coordinating session before the next starts, every
block verified on the emulator and by tests. Group 4c (question 9's line under the Thai and Khmer Tesseract models, with
the measurements first) resumed after an API error stopped it at 00:23; then the fixes for questions 67 and 71 (download
stopped for a lost network, Home's audio-failure card), group 4e's follow-ups, 5a-5e and group 6. The emulator is shared
through `.worktrees/emulator.lock` in the root checkout. Group 4c's part is merged (`languages/km-answers`, 814490c6;
build, unit tests, lint and 145 page tests pass on the merge); its questions 15 (Thai ํา from Tesseract) and 16 (the
same line in other languages) wait for the morning. The fixes for questions 67 and 71 are merged
(`claude/download-audio-fixes-a83144`): a download whose network goes waits for it and resumes, a task that ended never
runs again, Home's audio cards are per lookup language, and a plain bug found on the way is fixed (WorkManager's input
merger gave a download queued after a stopped one that one's URL; `OwnInputMerger`); DIC29-DIC31 and AUD18 passed on the
emulator, build, 1,317 unit tests, lint and 145 page tests pass on the merge; questions 77 and 78 come from it. Left by
that session: `D:/tmp_sl` (84 MB of APK scratch outside the project, for the owner to delete), and its worktree needs
`git submodule deinit --all -f` before removal. Group 4e's follow-ups (`languages/kk-followups`, uncommitted code for
questions 14 and 15) have waited since 01:46 for the owner's answer to a built-in browser prompt (web.archive.org, the
PanLex license recheck); the session cannot be stopped from here, so the blocks wait for the morning (one block at a
time, request 72). Meanwhile the checks session runs the open emulator checks of request 74 (a) and the download fix's
unchecked cases on `languages/checks-2`. The open checks are done and merged (`languages/checks-2`, run log 2026-10-22):
ANK14's Chinese part, LK40, DIC9, DIC20-DIC22, DIC24, DIC25, DIC28 and others passed; fixed on the way: the Czech era's
l over any word split of the OCR engines (the audit's fix did not hold on the device; LK54 for Arabic ک ی passed),
transcription tags of large dictionaries in a mapped file (wty-zh-ipa ran out of memory and installed without tags;
DIC32), the interrupted reset's message, five Turkic labels. Questions 79-86 come from it. Its worktree
`.worktrees/checks2` needs its submodules deinitialized before removal. Morning: the owner ruled that a waiting session
never holds the chain; group 5a's build started at once (request 72).

Group 4e's follow-ups (Kazakh, Kyrgyz; `languages/kk-followups` from 11dd9eb8, for the coordinating session to merge):
every engine measured on the emulator (cloud, PaddleOCR Cyrillic, Tesseract kaz/kir fast and best; numbers in the
group 4e plan, "Measurements"); question 14 (a) built (later parts of a hyphenated word looked up with the hyphen
first; a lookup from a hyphen keeps only suffix entries spanning the part) and question 15 (b) built (keyed words
after the written ones, at lengths nothing matches exactly as written), both guards provisional. The rules checked on
Leipzig's news found three ending gaps, fixed: Kazakh у takes a linking vowel (болуы, оқуым), -нша/-ндай and Kyrgyz
-нча/-ндай after a possessive, the converb тауып. Questions 16 and 18 counted, not built; new open questions 19
(initials), 20 (verbs tagged as nouns in wty) and 21 (Kyrgyz -ыш). PanLex's license page changed from CC0 to CC BY-NC-SA 4.0
between 2025-05 and 2026-06; the 2024 dump the converter uses stays CC0. Build, unit tests, lint, 145 page tests, glue tests and LK51-LK53, LK61, LK62, DIC28
on the emulator pass. Rechecked against wty 2026.10.22 (alt-of rows reversed): counts redone, nothing in the device
cases changes; the filter for Arabic-script, romanized and Yañalif rows kept provisionally (open question 22), and
one-letter words no longer show an Arabic letter's entry (tag `Cyrillic` added; core:common and dictionary:api unit
tests pass; device case LK63 passes on the merge `f7161a80`).

Group 4e's answers (`languages/kk-answers` from f2b9cd74, for the coordinating session to merge): the owner's answers
to questions 16, 18, 19 and 21 built. Kazakh and Kyrgyz noun endings skip the six pronouns whose case forms change
their stem (алды finds алуу); PanLex keeps capitalized headwords without time zones and interface strings (kk-ru
18,519 headwords, ky-ru 7,123); a single capital letter with a period before a capitalized word holds the sentence in
every spaced language (К. Бакиев, A. Smetona; settles group 5a's item on initials); the Kyrgyz verbal noun in -ыш
(болушу finds болуу), named in all 14 locales; question 22's filter is final, 20 needs nothing. Every language bundle
rebuilt (only the glue change, and the rule in ky.js). The wider checks asked by the owner (noun endings and the -ыш
rule on Leipzig's 30,000 top forms, the PanLex recount) are in the group 4e plan, "Measurements"; no plain bug; new
questions 23-27 (ending consonants, verb forms behind a noun at equal chain length, -сыз "without", the pronouns'
case forms, PanLex Title Case strings). Build, 1,416 unit tests, lint, 145 page tests, 65 glue tests and the PanLex
tests pass. On the emulator: Kyrgyz алды finds алуу without ал, бизге finds биз, болушу finds
болуу and иш only иш; a Kyrgyz note for келди keeps "Президент К. Бакиев Ошко келди."; the rebuilt PanLex ky-ru
imports and shows "Иран риалы". Not checked on a device: the Kazakh pronoun skip, the Russian label of the -ыш rule,
the other three PanLex archives.

Done on 2026-10-22 before the night: wty issues #399 (alt-of senses dropped or reversed) and #400 (Tatar) filed from the
owner's account; wty fixed both the same day in its release 2026.10.22 (request 73); the completeness check of every
session (request 74, `lintDebug` passes on `languages/main`); questions 67, 68 and 70 answered, 71 fixed as a plain bug;
request 75 (the bubble menu on the docked bubble) in the Backlog. Open for the morning: questions 69 (pre-connect on the
phone: both diagnostics builds have it), 72-76, and whatever the block sessions add to their plans.

Group 5a (plan `2026-10-19-group-5a.md`, "Progress" and "Measurements"): built language by language in the plan's
order, one branch each. Swedish on `languages/sv`: code, catalog, bundle, docs and tests; its rules checked on Leipzig
text (st. moved to the abbreviations that end nothing, osv., m.m. and etc. end a sentence only before a capital); the
engine measurements and its emulator cases wait for the emulator lock. Norwegian on `languages/no` (from
`languages/sv`): the same parts plus the genitive -s matched by definition tags and the catalog read from wty's nb, no
and nn folders (plan questions 14 and 15, decided provisionally); its emulator cases wait as well. Danish on
`languages/da` (from `languages/no`): the same parts, »…« and “…” as its quote pairs; its emulator cases wait too.
Romanian on `languages/ro` (from `languages/da`): the cedilla processor, keys without marks, a new word after a
pronoun joined with a hyphen, the app's article and agreement endings applied only where the text has no entry
(an engine filter), Cyrillic headwords left out; plan questions 16 and 17 decided provisionally; its emulator cases
wait as well.
Latin on `languages/la` (from `languages/ro`): lemma names without macrons, u read as v, the enclitics as rules
with the same entry filter, praenomina held only when capitalized, the classical and ecclesiastical pronunciations
as audio regions, Latin's own flag, and a letter check for catalog fonts across languages; plan questions 18-20
decided provisionally; its emulator cases wait as well.
Lithuanian on `languages/lt` (from `languages/la`): forms keyed without stress, every headword also without the
marks of its letters (one `HeadwordMarks` with per-mark bases and a letters' level, in Kotlin and the native
import), the OCR letter fix Ü ü é ị → Ū ū ė į, abbreviations and paired letters from the corpus, Tesseract fast as
the more accurate model; no new plan questions; its emulator cases wait as well.
Slovak on `languages/sk` (from `languages/main` with Lithuanian merged): every headword also keyed without
the acute, caron, circumflex and diaeresis; Czech as a fallback language (the first one: Czech's results show,
named "Czech" after the word, only when Slovak's dictionaries find nothing; Czech's main dictionaries offered
unticked on Slovak's download screen and counted as Slovak's on the Dictionaries screen, in kept files and backups);
abbreviations, paired letters and ordinals from the corpus; Tesseract fast as the more accurate model; plan
questions 24-26 decided provisionally. Its emulator cases (LK64, LK65, OCR40, POP37, AUD25, ANK29, DIC34, LNG24)
passed on 2026-10-22 after two fixes: form rows keyed without marks count as respelled (robit showed urobiť first),
and deleting Czech's files while Slovak is on keeps the Czech definitions Slovak reads.

Slovenian on `languages/sl` (from `languages/main` at `9736102b`): forms keyed without the tonemic marks of
Wiktionary's Slovenian forms (the macron added; ł and ə read as l and e) and every headword also without the caron
(the native letters' key now made after the replacements); abbreviations, paired letters t i, ordinals, »…« and „…“
from the corpus; PaddleOCR v5 Latin as the more accurate model; plan question 27 (FreeDict slv-eng) deferred.

The owner's answers of 2026-10-22 on `languages/5a-answers` (2026-10-28, from `languages/main` 913c5e29): a scan
length of 24 for Swedish, Danish and Norwegian; quotes that OCR writes in ASCII written as the language's (>> << as
» «, a " after ! or ? as the open quote's closer; OCR pages only); a Latin frequency dictionary built on the device
from Leipzig's Latin Wikipedia, words counted without vowel lengths; the FreeDict converter reads older headers and
slv-eng is converted (listed once hosted).

Esperanto on `languages/eo` (2026-10-28, rebased onto `languages/main` 9a401674): every headword keyed without the hats
(cu finds ĉu, si shows si, then ŝi), the x-system read in any text (cxu), the letters engines give for the hat
letters fixed in OCR text (š → ŝ, ǔ → ŭ, the capitals too: plan question 29, decided provisionally), the
abbreviations and quotes from the corpus (“ closes „…“ and opens “…”: `Sentence.extract` now keeps a stack of open
quotes), Esperanto's own flag, Tesseract fast as the more accurate model, no PaddleOCR; ESPDIC converted, listed
once hosted; a frequency dictionary built on the device from Leipzig's Esperanto web texts of 2012 (question 28; Wikipedia
until 2026-10-29, when the owner chose the web corpus). Checked on the emulator; plan question 30 (straight quotes after a full stop in OCR text) is open.

Albanian on `languages/sq` (2026-10-28, rebased onto `languages/main` at `d5bd5919`): Yomitan's 94 Albanian rules and our 18
endings, which are fallback rules (looked up by rank only when nothing else finds an entry; the engine's candidate
lookup takes the rank and a headword-only flag from the glue); the elisions s' ç' t' m'; abbreviations and quotes
from the corpus; ě read as ë in OCR text; Leipzig's Albanian news counts as the frequency dictionary; PaddleOCR v5
Latin as the more accurate model. Plan questions 31 (t' and m') and 32 (the frequency dictionary) decided
provisionally. Checked on the emulator; the Lingua Libre recordings of AUD28 are left for a run when Wikimedia
answers (HTTP 503 throughout).

Swahili (`languages/sw`, 2026-10-28, merged into `languages/main` as `7e27b4fe`): 21 verb prefix rules of our own
(subject, tense, object, relative and the negative, peeled from the outside in; the stem looked up with ku- and with
a hyphen; a one-syllable verb keeps its ku-, so Angela is not read as a-nge-la), applied only to verbs and only to
words without an entry of their own, in a bundle built from Czech's descriptor; the rule names as labels in all 14
locales; abbreviations (Bw., Bi., tar., k.m., n.k.), no ordinal period and “…” from the corpus; the apostrophe of ng'
kept inside the word; Leipzig's Swahili Wikipedia counts as the frequency dictionary; ML Kit alone recommended;
Tanzania's flag; Wiktionary first among the audio sources. Plan questions 33 (the frequency dictionary) and 34 (the
prefixes beyond the plan's row) decided provisionally. Checked on the emulator; AUD29's recordings are left for a run
when Wikimedia answers (HTTP 503 again), and ANK36's quoted sentence waits on question 30.

Welsh (`languages/cy`, 2026-10-28, on `languages/main` `b883ed27`): our own mutation rules (soft, nasal, aspirate, h
before a vowel; one per word, two letters of the radical kept, any part of speech) with their names in all 14
locales; 94 common words left as written (mae, ar, dŵr), chosen with `mutation-exceptions.mjs` on Leipzig's Welsh
Wikipedia; the dictionaries' mutation rows shown under the rules' names, chains of two mutations and single-letter
lemmas dropped; words without the circumflex find the marked headword when nothing matches as written (ty → tŷ,
twr → twr); the lookup knows whether its text was recognized, and ý û read as ŷ ŵ only then (the piece group 5c's
Hungarian reuses); the apostrophes of mae'r kept inside the word; abbreviations; Tesseract cym fast and accurate and
PaddleOCR v5 and v6 marked more accurate; the Welsh flag; fonts with ŵ ŷ; Wiktionary first, titles without the
circumflex. Checked on the emulator (LNG29, OCR45, LK75, POP43, AUD30, ANK37). Left as limits: the French edition's
rows that name another word (nghath shows cathod first), dwr finds twr.

Irish (`languages/ga`, 2026-10-28, on `languages/main` `e3776224`): our own mutation rules in place of Yomitan's
noun eclipsis (lenition, eclipsis, t and h before a vowel, the lowercase prefix before a capital: nGaillimh, tSín,
hÉireann; one per word, any part of speech), the build failing when Yomitan's Irish rules change; their names in all
14 locales; 10 common words left as written (chun, thar, cheana), chosen on Leipzig's Irish news corpus; the
dictionaries' mutation rows under the rules' names, the French edition's radical rows ignored; d', m', b' elided as
French l'; Gaelic type's dotted consonants read with h (ḃean → bhean); both apostrophes; abbreviations; Tesseract gle
and PaddleOCR v5 and v6 listed, none marked; Ireland's flag; Lingua Libre first. Checked on the emulator (LNG30,
OCR46, LK76, POP44, AUD31, ANK38). Found there, open for the owner: cloud recognition can give a line's last word
no space ("Cheannaigh sítorthaí" in a note), for any language; the plan's follow-up and `notes/ocr-engines.md`.

Scottish Gaelic (`languages/gd`, 2026-10-28, merged into `languages/main` as `ad94d287`): our own mutation rules (lenition with
t-s for s after the article, eclipsis as n- before a vowel, t and h before a vowel, each prefix taken off only with its
hyphen; one per word) named as Wiktionary's Gaelic rows name them, in all 14 locales; 7 common words left as written
(bhathar, chan, the), chosen on the article text of a Gaelic Wikipedia dump, as Leipzig has no Gaelic corpus; the
dictionaries' mutation rows under the rules' names, the radical rows ignored; the acute read as the grave in any text
(mór → mòr); words without the grave find the marked headword when nothing matches as written (bith → bìth, bata
stays bata); dh', m', d', b', th', bh' elided (th'ann → ann); both apostrophes; abbreviations (m.e., Urr., msaa.
only before a lowercase word); Tesseract gla listed unmarked, PaddleOCR v5 and v6 marked more accurate; Scotland's
flag; the Russian name «Шотландский гэльский»; Lingua Libre first. Checked on the emulator (LNG31, OCR47, LK77,
POP45, AUD32, ANK39). Seen there: ML Kit reads the capital I of Iain as l, a look-alike of every Latin language.

## Work in progress (2026-10-19): OCR missing parts, the download queue, the checks merged, the diagnostics build

The owner tests the Dev build on the phone. On `languages/ocr-engines` (pushed, up to `34450a0`):

- the missing parts of the OCR plan are built (scan holds and deferred model deletes, damaged model files with a home
  card, model updates in "Check for updates", the device-only scan message opening the language's models);
- ML Kit comes first at setup for the languages it reads (OCR plan, questions 38 and 40);
- the region order is shown only while used (question 28), and a compound part's nouns come first (question 29);
- docs and test-model cases OCR22-OCR25, AUD12, LK27 (all N).

Request 67 (download queue) is built on `languages/ocr-engines` (`4c1df97`, pushed): two tasks at a time with the
imports one by one, a download queued once, a stalled one retried at the end of the queue (20 s without data), one
card for waiting tasks; decision rows "Download queue" and "Waiting tasks card". Jiten's host gives no range support
and the owner's mobile network freezes it (`notes/audio-sources.md`). Its emulator cases DIC3, DIC20-DIC22 (N) were
sent to the checks session. Request 68 (scan times, default engines; OCR plan questions 36-40, answered) is in the
languages plan.

The emulator checks of groups 1-3 and the OCR cases are done (session "Emulator checks of groups 1-3 and OCR
engines", run log in `test-model.md`, 2026-10-18 and 2026-10-19): every case passed. `languages/checks` (its rule
fixes, the scan changes and the language rules audit) was reviewed and merged into `languages/ocr-engines`
(`2a3676a`). After the merge, built on `languages/ocr-engines`:

- partial downloads in `no_backup/dictionary-downloads/` instead of the cache (owner), the old cache directory deleted
  with the import leftovers;
- "Waiting for a network" on waiting download cards and catalog cards (owner; rows "Partial downloads", "Waiting for
  a network");
- review fixes: decomposed Vietnamese app text was rejected as shared boxes; a PaddleOCR release during a trim or a
  scan is deferred until it ends (`DeferredRelease`);
- Home: no "no dictionary with definitions" for categories being installed, no "Installing dictionaries…" for a model
  download alone; model update rows name their languages.
- New cases DIC23-DIC25: DIC23 passed on the emulator (moved to F), DIC24 partly (the directory; the resume after
  Clear cache not run), DIC25 not run yet.

Still to do from the checks: the timing run's row "Default OCR engines", the speed marks in words and the Both-mode
hint; fast-forward `languages/main` through the stack. `main` CI failed from 2026-10-15 on lint `RestrictedApi`
(`Data.Builder.put`, `Result.Retry` in the import worker); it passes again (every run since 2026-10-22).

TEMPORARY diagnostics build (open item, remove after the analysis): branch `claude/diagnostics-build-9fbbc9`
(session "Temporary diagnostics build: logs and metrics", `notes/diagnostics.md` on that branch) records timings,
memory and process events; it is never merged into a working branch, and the latest `languages/ocr-engines` is merged
into it for each phone build. The owner installs local builds of it (`testdata/apk/screenlate-diag-<sha>.apk`, this
machine's debug key, so later ones install over it; the latest is `screenlate-diag-9937cc41.apk`, diagnostics
commit `9937cc4` with `languages/ocr-engines` at `fa1b086`), uses the phone for a few days and sends the export
(About → Logs). After the analysis: follow "Removal" in that note (delete the branch and worktree; "Delete collected data" on
the phone; ask whether a normal build should delete leftover `no_backup/diagnostics` files).

Group 4a (nl, cs, id, ms, tl, sh, uk, be, el): researched (`notes/languages.md`, "Group 4a research"), questions
41-54 answered (decision rows from "Serbo-Croatian" on), work list in the plan's Stage E. Started on 2026-10-19 (the
OCR plan's timing items wait for the phone). Done on chained branches and fast-forwarded into `languages/main`: the
shared pieces, nl, cs, id, ms, tl (LK31-LK35), the "Compound:" line, Serbo-Croatian (first as two script entries,
then at the owner's request as two languages, Croatian and Serbian, on `languages/sr`: LK36), uk and be (LK37, LK38; Belarusian takes Ukrainian's stress mark and
apostrophe processors), el (LK39; every headword keyed without its tonos at import, wordfreq's final σ as ς, Latin
look-alikes in Greek words; `paddle-el` uploaded to the `ocr-models-1` release). Found with Greek: the Lingua Libre
search took only the ISO 639-3 code, and Greek recordings also carry `gre` and `mis`; it takes any code now, for every
language. Group 4a is done. Croatian and Serbian: Serbian reads both scripts (look-alikes fixed per line; the voice
gets Latin words in Cyrillic; translation as sr-Latn), Croatian audio tries Hr- recordings, then Serbian ones; the
Commons search now drops matches inside titles. Questions 65-66 are answered: look-alikes by the line, Latin words in
capitals kept outside headings in capitals; no ML Kit for Serbian. Left: the owner re-imports the Russian dictionaries (the stress-mark rule changes them at import). The emulator's /data has 465 MB
free with the storage thresholds lowered (`sys_storage_threshold_percentage` 1, `sys_storage_threshold_max_bytes`
100 MB); deleting the two settings puts it into low storage until some language's files go.

Small limits of the language rules review (owner: which are worth fixing), on `languages/sr`: fixed ML Kit's
line-end hyphen (put back into the line's last word; checked by an instrumented test on the emulator), Roman ordinals
before a lowercase word, `{phonetic-transcriptions}` tags as Yomitan writes them, and the compound split (fewest
parts, then the longest shortest part; row "German compounds" changed by the owner after a check on 20,000 headwords,
see the plan's changelog). The rest stays, with reasons, in `notes/language-rules.md`. New cases LK40, LK41, ANK15,
ANK16 (N, not run on the emulator yet). The owner does not want a new phone build for now. Running in separate
sessions since 2026-10-19: "Private copies of every catalog dictionary" and "Group 4b: Hindi, Georgian, Armenian,
Bengali" (research and questions first, then the build).

Group 5 (owner, 2026-10-19; the plan's Stage F and rows "Group 5", "Group 5 research", "Group 5 release"): six
blocks, researched in parallel sessions started on 2026-10-19, each writing `plans/2026-10-19-group-5x.md` on its own
branch: 5a Latin, 5b Celtic, 5c long suffix chains, 5d Cyrillic, 5e other scripts; 5f right to left starts after
group 4d's research. Groups 4d (Arabic, Persian, Hebrew) and 4e (Kazakh, Kyrgyz) are researched in sessions of their
own too. Their branches are merged into `languages/main` by this session when they report. Group 4c (Thai, Khmer, Lao) is researched
(`notes/languages.md`, "Group 4c research") and its questions 1-8 answered (`plans/2026-10-19-group-4c.md`; question
9, a note on weak on-device recognition, is asked later). Lao is deferred, for a while or for good (owner); Thai and
Khmer are built in the overnight queue (below). Group 4e (Kazakh, Kyrgyz) is researched (`notes/languages.md`, "Group 4e
research") and its questions 1-12 answered (`plans/2026-10-19-group-4e.md`): own ending rules, the Kazakh letters
OCR loses matched to their Russian twins, Leipzig frequency lists, a PanLex converter for both; it is built fourth
in the overnight queue below, after 4d. Group 5b (Welsh, Irish, Scottish Gaelic; Breton researched and dropped) is
researched (`notes/languages.md`, "Group 5b research"; `plans/2026-10-19-group-5b.md`) and all its questions are
answered: own initial-mutation rule with the mutation's name and a short list of common words it leaves alone (mae
stays mae), Irish and Gaelic elisions as French, regional flags, the Russian Gaelic name, no frequency dictionaries,
bubble letters Ŵ Á Ò, branches Welsh, Irish, Gaelic; recognition measured on the emulator (ML Kit stays main; ML
Kit never reads Welsh ŵ ŷ, so the lookup tries ý as ŷ and û as ŵ for OCR words only, which needs the lookup to know
a word's source, a piece shared with 5c's Hungarian ő ű; Welsh and Gaelic words typed without marks also find the
marked headwords when they find nothing, in any text). Not started: its order is the owner's call. The research
downloads (wty files, kaikki's Breton extracts, corpora, Tesseract models) were in the session scratchpad only and are
removed; the measurement scripts are in the shared session notes (`group-5b-scripts`).
Group 5c (Finnish, Estonian, Hungarian, Azerbaijani, Uzbek) is researched (`notes/languages.md`, "Group 5c research";
`plans/2026-10-19-group-5c.md`) and all its questions are answered: all five, branches in the order Finnish, Hungarian,
Estonian, Azerbaijani, Uzbek; own ending lists for all five; the compound split for Finnish, Estonian and Hungarian; a
"Word forms" item from the English dictionary when English is not chosen; Hungarian ö ü also matching ő ű for words from
any recognition, cloud included, not for app text (the same source piece as Welsh); Uzbek o g matching oʻ gʻ in any
text; Uzbek Cyrillic transliterated to Latin; Leipzig frequency lists for Estonian, Azerbaijani and Uzbek; scan length
24 for Finnish; bubble letters Ä Õ Ő Ə Oʻ; recognition measured on the emulator (ML Kit main; Paddle v6 marked more
accurate for Estonian and Azerbaijani; Google's engine has no Azerbaijani or Uzbek voice). Not started: its order is the
owner's call. The measurement scripts are in the shared session notes (`group-5c-scripts`).

Group 6 (request 70: Catalan, Galician, Icelandic, Afrikaans, Tatar, Bashkir, Sanskrit) is researched by an
autonomous session (`notes/languages.md`, "Group 6 research"; `plans/2026-10-20-group-6-research.md`): four proposed
blocks (6a Catalan, Galician; 6b Icelandic, Afrikaans; 6c Tatar, Bashkir after group 4e; 6d Sanskrit), 26 questions,
10 deferred (among them Galician's fallback language and enclitic rule, Tatar's missing wty dictionary, Sanskrit
sandhi and Monier-Williams's license) and 16 decided provisionally, to be asked when the owner is back. Recognition
was measured on the PC only (Paddle); ML Kit, Tesseract and cloud wait for the emulator. Not started. On 2026-10-29
morning the owner gave the research to the cloud session to bring up to date (`cloud/group-6-research-2026-10-29`,
research only; plan changelog).

Overnight plan (owner, 2026-10-19 evening): the sessions work on their own while the owner is away and asks nothing.
Group 4 is built to the end, one session at a time, each with the full cycle (code, tests, translations, docs, notes,
test-model cases run on the emulator) and merged into `languages/main` before the next starts: 4b (Bengali, Georgian,
Armenian), 4c (Thai, Khmer), 4d (Arabic, Persian, Hebrew), 4e (Kazakh, Kyrgyz, after its research). The research
sessions of 5a-5e finish their plans without the answers. Open questions go into each plan file under "Questions for
the owner (overnight)", marked deferred (the part waits) or decided provisionally (with what was implemented), to be
asked when the owner is back. Sessions share the emulator through a lock folder, `.worktrees/emulator.lock` in the
root checkout (git-ignored). This session checks hourly after the usage limit resets and restarts stopped sessions.

Overnight progress (2026-10-20, 03:30): group 4b is done (Georgian and Armenian built, LK42-LK45 passed on the
emulator, no open questions). The research of 5a-5e is done and merged; each plan file lists its open questions
under "Questions for the owner (overnight)". Group 4d has its build plan (`plans/2026-10-19-group-4d.md`), 4e its
plan from the research. Group 4c builds Thai and Khmer now; 4d and 4e follow in turn.

Group 4b (hi, bn, ka, hy; `plans/2026-10-19-group-4b.md`): questions 1-9 answered; question 10 fell away, as ML
Kit's Devanagari recognizer reads Bengali (0.5% errors on clean screens). Hindi is done on `languages/hi` (LK42
passed after one fix). Bengali is done on `languages/bn` (LK43 passed): own noun endings matched to Wiktionary's
entries without a part of speech, form rows with template leftovers cleaned at import for every language, all bundles
rebuilt. Both are fast-forwarded into `languages/main`. Georgian is built on `languages/ka` (Yomitan's rules, filed
under `kat`, now loaded and matched to untyped entries; decapitalize for Mtavruli; scan length 24) and Armenian on
`languages/hy` (marks inside words, the ligature և, classical spellings, sentences at ։ and the colon); unit, glue,
page and catalog tests pass, and the emulator checks LK44 and LK45 passed. Both are merged into `languages/main`;
group 4c (Thai, Khmer) builds next.

Group 4c (th, km; `plans/2026-10-19-group-4c.md`; Lao deferred): Thai is done on `languages/th`. Words come from
Android's ICU segmenter (earlier starts two ICU words back, shorter matches only at ICU boundaries), sentences end at
a space between Thai letters, Tesseract `tha` only (the Thai Paddle model waits for the upload), Tesseract clusters
joined by gap, the app's own text processors for sara am, tone-mark order and the spaces around ๆ, a frequency
dictionary built from the Thai National Corpus counts, Noto Serif Thai by `local()` and four downloadable fonts.
LK46 passed on the emulator after one fix (a space after ๆ was taken into the match). Test screens for scripts with
stacked marks are drawn by `scripts/TextImage.java` (Pillow does not shape them). Overnight questions 10 (a space
beside any ฯ holds) and 11 (ๆ and a space never end a sentence) are in the plan, implemented as recommended.

Khmer is done on `languages/km` (2026-10-20): the same segmentation with the coeng holding the next consonant, ៗ
with the word before and zero-width spaces passed over; sentences end at ។ ៕; own text processors for zero-width
spaces and subscript TA read as DA, TA headwords keyed under DA at import; Tesseract `khm` fast with a space gap of
0.15 of the line height; Noto Serif Khmer by `local()`, Kantumruy Pro and Hanuman downloadable. LK47 passed on the
emulator after one fix: ICU joins some phrases into one word (ក្រុងភ្នំពេញ), so the lookup of Thai and Khmer now also
starts inside the aimed word when nothing found reaches the aimed letter (overnight question 12, provisional).
The owner answered questions 10-14 on 2026-10-20. 10-12 were measured on text with known boundaries (ORCHID, the
Asian Language Treebank's Thai and Khmer): the implemented variants had the fewest errors and stay. 14: Commons has
Lingua Libre and Wiktionary recordings for every language (Khmer 13 and 9), so no source is skipped. 13: sessions may
delete, on the emulator, the dictionaries of languages already checked. The
emulator's `/data` has about 390 MB free: a full debug build no longer installs, an x86_64-only copy does
(`notes/build-environment.md`).

2026-10-22, on `languages/km-answers`: question 9 is built (under the Tesseract models of Thai and Khmer, in the
model dialog and on the download screen: "Often misreads text on busy screens; cloud recognition is more accurate.",
all 14 locales; LNG17 passed on the emulator). Every engine of both languages was measured again on the emulator
(the errors match 2026-10-16/17) and each rule's premise counted on ALT, ORCHID, wty and the engines' output (plan,
"Measurements"): every rule holds except that Thai ํา is a Tesseract misreading nobody types (question 15: OCR-only
once groups 5b and 5c bring the word's source to the lookup). Question 16: the same line in the other languages where
Tesseract is the main on-device model, as Tesseract misreads busy screens in every language.

Dictionary archive (2026-10-19, Backlog "Own copies of the dictionaries"): done. Every catalog file of
`languages/main` (`3dfb14c`), the Wiktionary pairs of hi, ka, hy, bn, th, ar, kk, ky that pass the catalog threshold,
the FreeDict, OpenRussian, Mueller and Unihan sources with our conversions, and the OCR models (also for those
languages): 1,083 files, 2.4 GiB, checked against their hosts' hashes where published, in a git-ignored folder on the
owner's computer with the refresh script `mirror/mirror.mjs` inside it (`notes/dictionary-archive.md`). Nothing from
it is committed or uploaded.

Group 4d (Arabic, Persian, Hebrew) is researched (`notes/languages.md`, "Group 4d research") and its questions 69-86
answered (`plans/2026-10-19-group-4d.md`): Urdu later, on its own (block 5f); right-to-left interface languages in
the backlog; the popup keeps its layout with right-to-left text in place; a `dir="rtl"` span around the markers of
right-to-left text in the Anki field templates, put there by "Suggest templates" and the marker picker, never in the
first field; broad Arabic spellings; own Persian ending and Hebrew prefix rules;
scan length 24. Persian has no on-device model until the Paddle upload (Tesseract `fas` is unusable). Plain fixes
found on the way, among them two audio bugs for every language (a Commons error answer cached as no recording, a
redirect's target dropped) and the glue's transform key, which leaves Georgian without deinflection. To measure on
the emulator first: the Arabic bundle in QuickJS, `local()` font names, Google's Hebrew voice, the ar-en import. The
implementation plan is in the plan's "Work" (Arabic with the shared pieces, then Persian, then Hebrew); the build
follows group 4c in the overnight queue.

Arabic is done on `languages/ar` (2026-10-20) with the shared right-to-left pieces: `LanguageSupport.rightToLeft`,
reading order for Paddle (digits, Latin runs, mirrored brackets), cloud recognition (Latin runs of Hebrew and Persian
lines by their boxes), app text (paragraph direction) and Tesseract; marks without a share of a word box; the popup's
`dir` on the source, headwords and glossary blocks, the vowelled headword (`reading-ar.js`); the Anki span in field
templates; audio titles with vowel marks ranked (word as written, vowelled reading, the rest) and a Commons error
answer failing the source. Arabic itself: Yomitan's rules with its hamza processors replaced by import keys (hamza
alefs, final ى and ة), noun rules for untyped entries, form-of cleanup (template names, romanized forms), 50 rule
names in 14 locales, wordfreq, Tesseract `ara`, Noto Naskh Arabic by `local()`, Noto Sans Arabic and Amiri
downloadable, flag sa, bubble ض, scan length 24. LK48, POP26, AUD13, ANK17 and OCR29 passed on the emulator after
three fixes (Tesseract word boxes over earlier words, transcriptions out of the dictionary's order in languages
without audio regions, the Naskh `local()` names). Overnight question 2 (Arabic homographs through form rows: ذهبت
shows ذَهَب, gold, before ذَهَبَ, to go) was answered by the owner: as Yomitan does, kept.

Persian is done on `languages/fa` (2026-10-20): `PersianSupport` (؟ ends a sentence, abbreviations ص. ج. ر.ک. ق.م.,
the non-joiner and vowel marks inside words, a separate می/نمی and ها/های/تر/ترین tried joined to their word, OCR
words in Persian letters, import keys without the non-joiner and with ي ك ى ۀ as ی ک ی ه, Cyrillic Tajik form rows
dropped, audio with Arabic-letter titles, wordfreq spellings without the non-joiner); the bundle's own processors and
32 own rules (enclitics, plurals, comparatives, verb prefixes) matching entries without a part of speech, each with a
name and a description in 14 locales (overnight question 1, answered "names and descriptions"; the generator now
takes the app's own rules); the Latin reading after the word (`reading-fa.js`); wty fa-en, ru, fr, pl, zh, the
transcriptions and wordfreq `small_fa`; Vazirmatn; flag ir, bubble پ; cloud recognition only. Coverage: 11,017 of
wordfreq's 20,000 commonest words are entries as they are, 15,033 with the rules, the word itself first in all
11,017. LK49, POP27, AUD14, ANK18 and OCR30 passed on the emulator. Found: hoshidicts keeps a headword's JSON escapes
(`\u200C`) as written, so a dictionary that writes them escaped imports but finds nothing (wty and Yomitan exports
write the characters; a follow-up, `notes/dictionary-engine.md`). Overnight questions 3 (order of transcriptions) and
4 (colloquial endings) are decided provisionally. Hebrew follows.

Hebrew is done on `languages/he` (2026-10-20): `HebrewSupport` (vowel points and cantillation dropped in the text and
in import keys, the geresh, the gershayim, ASCII quotes between letters and the maqaf inside words, „…” quotes in
sentences, Modern Israeli transcriptions first, pointed recording titles, wordfreq's ASCII quotes as ״ ׳); the
bundle's own processors and eight prefix rules (ו ש כש ב כ ל מ ה, in the grammar's order, three letters at most)
matching entries without a part of speech, each with a name and a description in 14 locales; wty he-en, ru, es, ja,
pl, zh, the transcriptions and wordfreq `large_he`; Tesseract heb (fast recommended, best offered); Heebo and Frank
Ruhl Libre; flag il, bubble א; scan length 24. Coverage: 10,911 of wordfreq's 20,000 commonest words are entries as
they are, 17,552 with the rules, the word itself first in all 10,911. LK50, POP28, AUD15, ANK19 and OCR31 passed on
the emulator after three fixes: transcriptions written `//a/ [b]/` split in two (all languages), cloud recognition's
right-to-left lines that come in neither order put in the order of their boxes, and Hebrew's `{reading}` (the word
itself) in the right-to-left span. Overnight questions 5 (Modern Israeli transcriptions first) and 6 (form tags beside
a plain word, שלום "singular construct") are decided provisionally. Group 4d is done; 4e (Kazakh, Kyrgyz) follows.

The owner's answers to overnight questions 3-6 are built on `languages/fa-he-followups` (2026-10-20, from
`languages/main` while 4e builds there; main merges it): Iranian Persian transcriptions first (🇮🇷, 🇮🇷TE, "Iran…"
tags), the rest behind "+N"; Hebrew as built; the engine leaves out the tags of a form whose lemma is the headword
the text is itself, in every language (kuća, שלום; kućama and pointed שְׁלוֹם keep theirs); the spoken Persian
endings measured on wordfreq's words with hand judgments (numbers in `notes/language-rules.md`, "Owner decisions"):
-مون, -تون, -شون and the ordinal -مین → -م after a number added, the copula -ه, the object marker -و/-رو, the
plural -ا and -ین left out. Question 7 (the plural -ا also read as the adverb ending -اً) is decided provisionally:
left out. The hoshidicts JSON-escape follow-up is a separate task of main's.

Kazakh is done on `languages/kk` (2026-10-20, group 4e, `plans/2026-10-19-group-4e.md`): the app's own Turkic
ending rules for Kazakh and Kyrgyz (`own-transforms.js`, noun and verb slots, verb endings only on entries tagged
as verbs, the endings in д and т only after a consonant), headwords keyed with the Kazakh letters as their Russian
twins ("он" finds он, оң, өң; "оң" only оң; Қазакстан, which keeps some letters and loses others, is looked up
again keyed), Latin i I ə h read as і І ә һ in any text, the parts of a hyphenated word in every spaced language
(the first part's words stay out when the whole word covers the aim), endings after digits and abbreviations with
their hyphen (1990-ға → -ға), Leipzig's news word list built on the phone as the frequency list; six Wiktionary
pairs, the transcriptions, PaddleOCR's Cyrillic model recommended and Tesseract kaz offered; PT Serif and PT Sans
among the fonts; flag kz, bubble Қ. LK51, LK52, OCR32, POP29, AUD16, ANK20, DIC26 and LNG15 passed on the
emulator after two fixes. Overnight question 14 (particles after a hyphen: сондай-ақ shows ақ, not -ақ) is
deferred.

Kyrgyz is done on the same branch (2026-10-20): `KyrgyzSupport` on the shared Turkic base (headwords keyed with ң ө ү
as н о у, the barred o ɵ read as ө in OCR results only, abbreviations ж. жж. к. кк. б.а. мис. обл. түн. түш. and
the spaced ж. б. and б. з. ч. ending no sentence before a lowercase word, проф. ending none), the four-way harmony
endings with the question particle (барасыңбы → баруу), Wiktionary ky-en and ky-ru, the transcription, Leipzig's
Kyrgyz news list, PaddleOCR recommended and Tesseract kir offered; flag kg, bubble Ң. LK53, OCR33, POP30, AUD17,
ANK21, DIC27 and LNG16 passed on the emulator with no fixes. Overnight questions 15 (Түштук finds түшүү through a
twin-spelled ending, and the keyed lookup is not tried) and 16 (алды shows the pronoun ал with a noun ending first)
are deferred.

The PanLex converter is done on the same branch (2026-10-20): `scripts/panlex/panlex_yomitan.py` joins two files of
the CC0 mirror `cointegrated/panlex-meanings` (2024-03-01 dump, pinned revision) on their meaning and writes one
definition per headword, translations comma-separated by support, at most ten; headwords outside the lowercase
alphabet, loose groups, lists and other-script translations are left out (kk-ru 16,374 headwords, kk-en 13,835,
ky-ru 5,729, ky-en 6,357). DIC28 passed on the emulator. The archives are not hosted or in the catalog: hosting and
the license check (the live site says CC BY-NC-SA 4.0; since settled: the pinned CC0 dump, group 4e row "PanLex")
come first, then the catalog entries with Kyrgyz PanLex ticked
and a NOTICE entry. Overnight questions 17 (entry layout) and 18 (names left out) are decided provisionally.

## Work in progress (2026-10-17): OCR engines and the owner's build

Resume from the "Progress" section of [plans/2026-10-17-ocr-engines.md](plans/2026-10-17-ocr-engines.md). Branch
`languages/ocr-engines` (pushed) holds the whole group 1-3 stack plus ML Kit Latin, Tesseract, the model choice per
language and Paddle on MNN; its CI run (workflow_dispatch) gives the owner's "Screenlate Dev" APK (artifact
`screenlate-debug-<sha7>`). The Paddle model archives are on `ocr-models-1` (a regular release since 2026-10-19, never marked latest). Next: docs (`usage.md`,
`architecture.md`), the remaining test-model cases, the emulator checks of groups 1-3 and the OCR cases, a phone timing
run, then fast-forward `languages/main`; the module code review comes after the owner has tried the build. The
comparison session (`languages/ocr-compare`, `.worktrees/lang`) is finished. Leftovers to clean when done: the
http server on port 8000, `/data/local/tmp` on the emulator, the scratchpad's `venv-ocr`.

Research-only session (2026-10-16): preliminary scope/cost estimates and four reusable prompts for still-camera
lookup and playback audio mining are in [notes/camera-and-audio-feasibility.md](notes/camera-and-audio-feasibility.md),
with Android audio/session constraints in [notes/audio-capture-platform-research.md](notes/audio-capture-platform-research.md).
These are proposals, not approved decisions or an implementation plan; application code and device state were not changed.

Current plan: [plans/2026-10-10-languages-implementation.md](plans/2026-10-10-languages-implementation.md) (phase 8,
languages beyond Japanese, branch `languages/main`); the earlier phases followed
[plans/2026-09-26-initial-plan.md](plans/2026-09-26-initial-plan.md).
Work on `main` since 2026-10-15: [plans/2026-10-15-main-fixes-and-backups.md](plans/2026-10-15-main-fixes-and-backups.md)
(fixes and changes brought from the language branches, download lag, Anki check, backups).

## Work in progress (2026-10-15)

The owner asked to work on autonomously and keep questions until they are back. Resume from the "Progress" section
of [plans/2026-10-15-main-fixes-and-backups.md](plans/2026-10-15-main-fixes-and-backups.md). Steps 1-5 are done on
`main` and pushed (`e6e20bf`). Step 6 is done on `languages/main`: `main` merged (`41bf4ff`), the Languages item with
recognition models added to backups (`9a8db2e`, SET12), the merge checked on the emulator (ANK11 with the English Anki
settings, SET11, SET3, DIC7 with the update check closing, the segment fill as SET13; run log at `99085b9`), pushed.
The owner reviewed the choices made without asking: all stay. Item 13 of that plan (romaji inside a joined Latin
word) was built, then rolled back by the owner's choice (single syllables and letters in the popup); `main` at
`4a92c96`, `languages/main` at the merge `8145fc4`, both pushed. Item 14 (wty-ja-ja form-of rows shown as empty
numbered items in Japanese lookups) is fixed: Japanese lookups follow form-of items as Yomitan does, with the
dictionary's tags (owner's choice), also for Jitendex's and Kolobok's redirect rows; `main` `328c062`, merged into
`languages/main` (`18b634a`), checked on the emulator (LK15), both pushed.
The owner answered the ten questions of the languages plan (decision rows from "Font lists across languages" on):
the recommended options stay, except that the lookup page turns `&quot;` and `&apos;` left in dictionary text into
quote marks (`main` `35863a4`, merged `0116c88`, POP22) and that a catalog font will also show for every language
whose script it covers (built with the first Latin fonts, stage C). The hanja dictionary stays in the APK for good.
The full code review by module (`ai/notes/module-map.md`, code-review at xhigh) runs in its own session, started
2026-10-15; its plan and progress go into a new file in `ai/plans/`.
Untracked items that stay out of commits: `testdata/apk|unihan|wordfreq` (and on `main` the QuickJS submodule folder
`dictionary/engine-hoshidicts/src/main/cpp/quickjs/`, which only `languages/main` tracks).

## Work in progress on the language branches (2026-10-16)

The owner asked to work on autonomously (groups 2 and 3, fonts, Japanese downloads, the converters, the OCR
comparison), keep questions in the plan and leave group 4 alone. The module review session holds the root checkout,
`.worktrees/main` and the emulator, so this work is in `.worktrees/lang` only, nothing merged into
`languages/main` and nothing checked on the emulator since the review started. Each branch is stacked on the
previous one and pushed:

- `languages/latin-fonts` (Latin fonts, German compounds), `languages/ja-downloads` (Japanese dictionaries
  downloaded, character dictionaries ticked), `languages/converters` (FreeDict and OpenRussian converters, the OCR
  comparison's setup in the plan);
- `languages/pl`, `languages/tr`, `languages/lv`, `languages/vi`, `languages/ru`: group 3, one language each (see the
  plan's stage D progress paragraph); `languages/lv` also stops tracking two Python bytecode files committed by
  mistake and adds `__pycache__/` to `.gitignore`;
- `languages/ocr-compare`: the OCR comparison's harness, not to be merged as it is.

When the review is done: run the OCR comparison on the emulator and build in the chosen engine (Cyrillic has an
`OcrScript` that no on-device engine reads yet); fast-forward `languages/main` through the stack in the order above
after the emulator checks (FR1, LNG12, LNG14, DIC9, the FreeDict and OpenRussian imports, LK22-LK26); copy
`.worktrees/lang/testdata/ocr/{pl,tr,lv,vi}-sample.png` into `testdata/ocr/`. Questions 11-25 of the plan wait for
the owner; 16 and 23 postpone their part.

Downloaded for building and testing (official sources, in the session scratchpad, nothing installed system-wide):
Wiktionary (wty) dictionaries es, fr, de, it, pt → en with the transcriptions of de, es, fr, it, pt; pl, tr, lv, vi,
ru → en; the vi transcriptions; the Hugging Face file listing of wty-release; wordfreq lists (large de, en, es, fr,
it, pl, pt, ru, zh; small ko, lv, tr); FreeDict deu, eng, fra, ita, pol, spa, zho → rus and its database listing;
OpenRussian's CSV export; the Latin and Cyrillic fonts (Literata, Inter, Atkinson Hyperlegible Next, Lexend, PT Sans,
PT Serif); PP-OCRv5 mobile detector and recognizers (Latin, Cyrillic, East Slavic, Greek, Arabic, Thai); Tesseract
tessdata fast and best; MNN 3.6.1 source; a Python virtual environment with mnn 3.6.1, onnxruntime 1.23.2, numpy,
pillow; a Yomitan checkout at the pinned commit for the language bundles.

## Next session (handoff, 2026-10-15)

- Group 1 is built on `languages/main`: English, Chinese (`languages/zh`) and Korean (`languages/ko`), both language
  branches merged. Every case of `ai/test-model.md` passed on the emulator in its last run; the run log lists the
  known limits. Upgrades from v0.2.3 and v0.2.3 backups were checked on the emulator (request 32: FR4 to FR7).
- Open for the owner:
  - (answered 2026-10-15) questions 1 to 10 in the plan's "Questions for the owner" (font lists across languages, Chinese script fields in
    Anki, phrasal verbs, and seven from the Korean work); the recommended options are in use;
  - the postponed items before group 1 counts as done: bundled Japanese dictionaries, and hosting (request 30;
    FreeDict zho-rus and eng-rus, Mueller and OpenRussian wait for it);
  - a test of `languages/main` on the phone (timings, real screenshots from apps).
- Next: stage C (es, fr, de, it, pt), each on its own `languages/<code>` branch, its questions asked first (the
  plan's per-language checklist).
- Emulator: the AVD `Pixel_10_Pro` holds the debug build with Japanese, English, Chinese and Korean installed,
  AnkiDroid with a local collection (no account) and test zips in `/sdcard/Download`.

## Earlier handoff (2026-10-11)

- Stage A (shared base) and English are built on `languages/main`, checked on the emulator, and both review runs of
  request 23 are done (see the log entry "languages: stage A, English, two reviews"). Next: the owner tests the debug
  build of `languages/main` (CI builds only pushes to main and pull requests; a manual run of `ci.yml` on
  `languages/main` gives its APK); then the rest of the plan's "Done when" (Japanese on the phone as before, an upgrade over the current
  release, backup and restore), then stage B (Chinese, Korean).
- v0.2.3 is released (2026-10-11, tag on main 3f2123c): 0.2.2 plus the bubble glide fix, checked by the owner on
  the phone. `languages/main` has the same fix.
- Open: where the wordfreq frequency archives are hosted (English top 100K is a 1.0 MB archive, built by
  `scripts/frequency/`). Superseded on 2026-10-14: they are built on the phone, nothing hosted.
- The findings from all three delegated reviews against `2215893` are fixed on `languages/main`; see the
  "language isolation review fixes", "follow-up language review fixes" and "language installation readiness" entries.
  Request 27 is also built: explicit active-language readiness on Home, queue links in Search/popup and a scan gate
  before recognition while mandatory components are missing. The phone checks above are still pending.

## Earlier handoff (phase 7, 2026-10-01)

- State (2026-10-09): last release v0.2.2, see the log entry "release v0.2.2". Earlier: v0.2.1 (2026-10-01, tagged by the owner on bec507b). All module reviews and
  answers Q1-Q11 are done and committed. Request 11 (bring the bubble back) is done, see the 2026-10-01 log entry.
  Requests 12 (spinner while the hidden-apps list loads), 13 (kanji entry when no word is found) and 14 (bundled
  KANJIDIC, kept aside when one is installed) are done. 15 (popup above/below instead of squeezed at the side) is done.
  16 is done: the branch `claude/elegant-allen-xmu3fx` (requests 18, settings order, and 19, bubble hold menu; 13 and
  14 there) is cherry-picked onto main and checked on the emulator. 17 (`/code-review xhigh --fix` since 764ae60) is
  done: six findings fixed. The owner answered Q1-Q6; requests 20 (popup never low or narrow, covering the word
  instead) and 21 (bubble menu above first, Back and any outside tap close it) are done. The tap that closes the menu
  stays consumed (owner). The merged branch `claude/elegant-allen-xmu3fx` is deleted on GitHub and locally. Nothing
  is open from those. Request 22 (open review findings, bundled dictionary updates) is done, see the 2026-10-01
  log entry; request 23 (settings resets, tooltips) is done, see its log entry. Requests 24 (spinner instead of the
  Dictionaries reset icon) and 25 (imports and resets cut short by a killed app) are done, see their log entry.
  Request 26 (error handling of imports, deletes and resets) is done together with `/code-review xhigh --fix` over
  9ed170e..HEAD, see the log entry "import errors, cancel, retry limits". Request 27 (every string translated, and
  translated well, in all 14 languages) is done, see the log entry "translation audit". The review of its code
  (ae3bf5b) and request 30 (logs of imports, deletions and resets) are done, see the log entry "review of the import
  error handling, logs".
- Done since (2026-10-01, local session, on main): 28 (explanation dialog before every notification permission
  request; checked on the emulator), 33 (download ring with ✕ and a stage line on catalog cards; checked on the
  emulator), 34 (collapsed frequency values and pitch accents in the popup, "+N" and "−"; page tests only, no
  emulator check recorded). The plan's changelog has the details; this status was not updated in those commits.
- Done in a cloud session on branch `claude/elegant-allen-xmu3fx` (merged into main since; checked on the emulator
  2026-10-02): 31 (own violet colors, pink accent, "Colors" setting Screenlate/System in Appearance), 35 (Wiktionary in
  the catalog: wty-* on Hugging Face, kty-* kept as former titles, update checks follow a moved index), and the static
  part of 29 (see the log entry "updates over an installed version"). Strings of all modules checked in all 14
  languages: none missing, none left stale since v0.1.4.
- Checked on the emulator 2026-10-02: the colors in Dark, Light and System with screenshots for the owner, the
  Colors switch, Russian labels, a Wiktionary update over an old kty-* copy and request 29 over v0.1.0 (see the log
  entry "checks of the cloud work"). Not checked: e-ink with the new colors, Android 11 (no Colors card), 34 on the
  emulator's 20 dictionaries. 32 (bubble color picker) stays deferred by the owner.
- The code review of v0.1.4..HEAD is finished (2026-10-01, cloud session, `/code-review --fix` over the 19 files left):
  7 findings, 5 fixed in 2f7744b (stale OCR status on popup views under the top after going back; "Only meanings"
  taking a gloss like "24 hours" for a numbered meaning; single-kanji entries cut by the engine before the dictionary
  order; `noTermDictionary` failures ending the search results; the scoper's statement end duplicating the token
  reader). Left for the owner: `definition.js` hard-codes Japanese dictionary markup (ルビ, 語釈, 【】) in a page shared by
  all languages (CLAUDE.md wants language rules behind the support class); the Popup settings re-read the system
  font on every slider move (small cost, would need a cache). Page tests 85/85 in the cloud; Kotlin via CI.
- To revisit (collected 2026-10-01 by the cloud session's reviews), all settled in the local session of 2026-10-01:
  1. Fixed: the reset dialogs, the backup's General hint and the Appearance row name the Colors setting (owner's
     wording, 14 languages).
  2. Ruled out: the startup repair next to a resumed reset. `missingFiles` reads rows outside the repository mutex,
     but `deleteAll` removes rows before files with an engine reload in between, and in every order the repair's
     extra bundled task installs nothing new or the same archives.
  3. Fixed: WorkManager raises `runAttemptCount` for every run (`WorkerWrapper.trySetRunning`), also after a stop by
     the system; the worker now records its stops (`dictionary_imports_stopped`) and counts only the other runs.
  4. Fixed: the Japanese markup moved from `definition.js` to `definition-ja.js` (owner: now).
  5. Done 2026-10-01 (`PopupTypefaces`): the system font is no longer read again on every weight or font change.
  6. Fixed: `sameDictionary` gave up on two bundled copies with the same key, so an update added a third; it now
     replaces the last imported bundled copy.
  7. Kept: `remoteCss` loads the engine, as the styles exist only in the engine's own format; the load is shared
     with lookups, cached per registry change, and the list does not wait for it.
- Minor items fixed in the cloud: shipped archives' indexes are read once
  per run (`markDeleted` and tag notes inflated archives again), `remoteCss` logs why it failed. The `CssCheck` item
  (`user@host`, `/*` in strings) was already fixed by the security work; a test now pins it.
- Emulator state: the user's Jiten copy there is a test archive with the revision "Jiten 26-12-01" (imported to
  check that updates leave a user's copy alone); content equals the real Jiten.
- To check on the phone: grey ➕ during a slow cloud scan and its hint; CSS warnings with a real dictionary.
- Security review of the whole project (2026-09-30): fixed — a dictionary's `styles.css` or title could close the
  `<style>` that `note.js` puts into glossary fields and store HTML with event handlers in Anki notes (`styleElement`
  writes `</style` as `<\/style`). Kept by the owner's decision: dictionary `@font-face` is not scoped and can add
  faces to the page's own families ("Screenlate Sans"/"Screenlate Chosen"), so remote per-character fonts can see the
  OCR header text (Q7: the CSS is not rewritten); `javascript:` hrefs from structured content reach exported notes
  (needs a tap); `scopeCss` ends a block at a `}` inside a CSS string, which lets the next rule apply to the whole page
  (the owner chose not to touch the scoper). Fixed: the remote-file warning (`CssCheck.remoteFiles`) now reads CSS as
  a browser does (string-aware comments, decoded escapes, `\\`/tabs in addresses; checked in Chromium); after the PR
  review also CRLF/CR/form feed as line breaks, a hex escape taking the line break after it, `/*` inside an unquoted
  `url(...)`, and escaped whitespace inside an unquoted address (each confirmed in Chromium). `scopeCss` now looks
  for the `;` of a dropped statement at-rule outside comments, strings and escapes (owner's go-ahead for this narrow
  change), so `@x /*;` no longer uncovers commented rules the check does not see; a string left open still ends at
  its `;` as before (owner: keep a broken `@charset "utf-8;` from taking the next rule), which the check reports since it
  reads `url(` inside strings. Output byte-identical to before on the catalog's real `styles.css` (Jitendex,
  Wiktionary) and synthetic and broken at-rule cases. Low: build-time dictionary downloads have no checksum.
- Review of the security-fix branch (2026-09-30, xhigh, with fixes): `atStatementEnd` ended a string only at a
  line feed and read an unquoted `url(...)` address as CSS, so `@x "a<CR>/*" ;` and `@x url(a") /*;` both made
  the scoper drop the at-rule and uncover an `@font-face` that `remoteFiles` reports as commented out - a remote
  font with no ⚠. Fixed with `rawStringEnd` and `urlTokenEnd`; `@import url(a;b.css);` no longer eats the next
  rule either. `remoteFiles` now also reads a bare string of `image-set()`/`-webkit-image-set()` as an address
  (Chromium fetches it, the check saw nothing). Gradle build and unit tests and the page tests run clean here.
  Fixed later in 0a087b9 (scoper hardening): `scopeCss` found the block's `{` with a plain `indexOf`, so a `{` inside a comment split the
  rule and `@media /*{*/ screen { .a { ... } }` yields `& .a`, which Chromium resolves against the document root
  and applies to the whole page (checked in Chromium) - needs the owner's go-ahead, being wider than the narrow
  scoper change approved. Also open: `remoteFiles` scans string contents, so `content: "url(https://x/)"` raises
  a ⚠ for a host nothing loads from, and it reports a percent-encoded or IDN host as written rather than as a
  browser resolves it. Not checked here: the ⚠ and a note with dictionary CSS on a device.

## Phases

- [x] Phase 0 — infrastructure
- [x] Phase 1 — overlay + OCR
- [x] Phase 2 — dictionaries
- [x] Phase 3 — Anki + audio
- [x] Phase 4 — polish (except the Yomitan settings backup, which needs an interview)
- [x] Phase 5 — first phone test feedback
- [x] Phase 6 — build and publishing (first release v0.1.0 published 2026-09-27)
- [x] Phase 7 — release readiness (the owner's open questions pending)
- [ ] Phase 8 — languages beyond Japanese: stage A and group 1 (English, Chinese, Korean) built, stages C to E open

## Log

### 2026-10-26 ("Open Screenlate" started a second main screen; `claude/nifty-faraday-59a7fb` from languages/main)

- Bug seen during the camera-lookup acceptance, older than it: after the selection menu's search opened the app
  (`ProcessTextActivity.openApp`), the bubble's "Open Screenlate" and the launcher icon started a second MainActivity
  on top; Back showed the first copy. Cause: the search started MainActivity with an explicit intent, which became the
  task's root intent; a launcher-style start into that task with a different intent filter adds a new instance
  (`ActivityStarter.complyActivityFlags`). Also, `CLEAR_TOP` without `SINGLE_TOP` recreated MainActivity, so its
  `onNewIntent` handling never ran.
- `OverlayIntents.openScreen`: the launch intent with `NEW_TASK | CLEAR_TOP | SINGLE_TOP`; the search, the overlay's
  Anki-settings button, the installation link and the OCR models link use it. `openApp` adds `SINGLE_TOP` for a task
  started by another intent. Manifest unchanged.
- `OpenAppTest` (app, instrumented, 4 cases) and test-model case BUB16; run log 2026-10-26. Checked on Pixel_10_Pro.

### 2026-10-13 to 2026-10-15 (group 1: Languages screen, Chinese, Korean; languages/main, languages/zh, languages/ko)

- Requests 30 to 44 of the languages plan, with the owner's answers as decision rows; details in its changelog.
- Shared work on `languages/main`: the Languages screen (turned-on languages, active one, two quick languages,
  flags), downloads that wait for the network, retry and resume, transcription regions, wordfreq frequency
  dictionaries built on the phone, Japanese pitch accent colors, the tone audit of every text, the test model
  (`ai/test-model.md`) with a full regression on 2026-10-14.
- Chinese: Simplified and Traditional from a generated character table, pinyin over each character, typed pinyin
  through a reading index, Mandarin audio by pinyin, fonts, Anki fields per script, Wiktionary tags, radical
  look-alikes. English: phrasal verbs in the past with dictionaries that give phrases no part of speech. Frequency
  chips show the dictionary's short name (request 43).
- Korean: support class, KRDICT and other catalog entries, the hanja dictionary carried in the APK and installed
  through an `asset:///` catalog URL, Korean Wiktionary form-of tags, fonts, tags on character entries.
- Tests at the merge of Korean (`0805427`): JVM 782 (4 skipped), page tests 127, engine instrumented 29; every new
  test model case passed on the emulator.
- Notes: `languages.md` (Chinese and Korean sections), `yomitan-behavior.md` (surrogates, form-of lemmas by
  frequency, Korean irregular rules, reading normalizer), `ocr-engines.md` (Korean on-device recognition),
  `webview-fonts.md` (Korean local font names).

### 2026-10-11 (language installation readiness; languages/main)

- Owner: fix the third review's two findings as before (request 26), then expose installation/readiness for an
  immediately activated language (request 27). Decisions: active-language status and queue link on Home; explanation
  and link in Search/popup when blocked; do not start recognition before mandatory components are ready.
- Code, tests and human docs committed in `d6a28f1` on `languages/main`.
- Confirming setup enables selected installed dictionaries, including disabled copies kept after turning a language
  off, without downloading them again. Search results carry the language; a switch closes the old note/audio session.
  The Anki status cache is language-scoped and rejects late answers after closing; late audio-menu downloads cannot
  restore chosen clips from the old session.
- Shared `LanguageInstallation` checks complete files, enabled mandatory categories, OCR model versions and the
  configured recognition mode. Home keeps remaining optional downloads and failures visible after lookup is ready.
  Search observes dictionary readiness and reruns when it changes. A blocked scan shows a popup message and queue
  link before app-text reads or screenshot capture. Catalog task tags keep language and entry independently of
  progress names; legacy paused bundled tasks retain their language, and a newer retry supersedes an old failure.
- Added 13 JVM regression tests, four Android tests and one page test; all 14 locales have the new status strings.
- Verified: debug/test APKs, the full JVM suite, page tests (103/103), five Android scenarios on API 37 (Search,
  popup link, reactivation and cancellation), and app lint (0 errors). The earlier five Compose/queue checks passed
  on API 30; its old WebView cannot render the existing popup page. The new page checks use ActivityScenario and
  direct WebView callbacks on API 37, bypassing Espresso's incompatible input injector.
- Home readiness and navigation to Dictionaries were checked visually; the real popup page's installation message
  and button were captured and checked. APK: `app/build/outputs/apk/debug/app-debug.apk`.
- Owner asked about invisible emulator windows: the checks used `-no-window`. On completion the session's API 37
  emulator (`emulator-5554`, frontend 89760, QEMU 46476) was closed and its processes verified gone. The pre-existing
  offline `Screenlate_API30_x86` process (70992 / emulator-5556) was left alone. The earlier API 30 test instance and
  two intermediate API 37 launches from this session had already been closed.
- The owner's local `CLAUDE.md` deletion and untracked `AGENTS.md` are untouched.

### 2026-10-11 (follow-up language review fixes; languages/main)

- Owner: fix the four findings from the follow-up delegated review, verify as before, and push (request 25).
- Code and tests committed in `4cfde62` on `languages/main`.
- Import tasks carry their source kind in a stable WorkManager tag, separately from the displayed name. Bundled
  progress also carries it for older queued tasks. Deleting the bundled language cancels its install even while
  the task displays an asset stem; deletion waits for cancelled runs to release their files and reads the registry
  again so a dictionary registered just before cancellation is removed too.
- Dictionary media reads now take the page or note's language and hold `withLookup` through the engine read. A CSS
  check or lookup of another language cannot leave a note reading images from the wrong native set.
- Sentence parsing uses the language captured when the note was requested for every term. Its parser was extracted
  without changing the matching or formatting rules, enabling coroutine regression tests of a mid-parse switch.
- Audio selection snapshots sources and the resolved regional order together. That order is in the clip cache key,
  and every source of the request uses the same snapshot; changing US/UK priority immediately changes the next choice.
- Added nine regression tests (seven JVM, two Android); the existing WorkManager queue test now also verifies that
  turning English off preserves the bundled Japanese task and turning Japanese off cancels it before files exist.
- Verified: debug and test APK builds, the JVM suite, page tests (102/102), registry tests (17/17) and app Compose/queue
  tests (5/5) on API 30. Final app lint passed (0 errors; no warnings in changed files).
- Human docs and technical notes updated. The owner's local `CLAUDE.md` deletion and untracked `AGENTS.md` are untouched.

### 2026-10-11 (language isolation review fixes; languages/main)

- Owner: fix all four findings from the review against `2215893`, verify them and add tests (request 24).
- Code and tests committed in `5bc3cf3` on `languages/main`.
- `DictionaryRepository.withLookup` holds its mutex through preparation and all term/character/CSS queries, including
  language sampling. Registry mutations wait too; cancellation releases the lock. The old split preparation API is
  private so callers cannot accidentally query another language's loaded set.
- Yomitan dictionary settings now match only the imported profile's language (plus dictionaries without a source
  language, as in lookups); their order changes within their existing slots. Other languages' switches and positions
  stay unchanged, and the sort frequency dictionary must be applicable to the imported language.
- Anki editors are keyed by the language of the loaded settings and note type; selecting another language clears
  focus. The connection refresh follows the shown-language flow, uses that language explicitly and ignores late
  answers for another profile. A transient mismatch is dimmed until the matching answer arrives.
- A language's unfinished catalog downloads count when deciding whether to show the file deletion checkbox, even
  before its first file is installed (size zero). The existing checked default cancels them; unticking keeps them.
- Added 10 regression tests: three JVM tests of dictionary settings import, two Android registry concurrency tests,
  four Compose editor/dialog tests and a WorkManager-backed queue cancellation test with an isolated registry and
  preferences. Delayed test jobs never download and are cancelled individually afterward.
- Verified: debug and test APK builds, unit suite, page tests (102/102), registry tests on API 37 (15/15), app tests on
  API 30 (5/5); the queue test also passed on API 37. Final app lint passed (0 errors; no warnings in changed files).
  The initial parallel build ran out of
  memory; the serial build with a smaller heap passed. API 37 Compose tests fail in Espresso before the UI checks
  (`InputManager.getInstance`); the same tests pass on API 30, noted in `notes/build-environment.md`.
- Human docs updated. The owner's local `CLAUDE.md` deletion and untracked `AGENTS.md` are left untouched.

### 2026-09-26

- Phase 0: separate git repo; convention plugins in `build-logic/`; modules `app`, `overlay`, `core:{common,ocr,anki}`, `dictionary:{api,engine-hoshidicts,render-yomitan}`; Hilt 2.60.1, Room 2.8.5, KSP 2.3.12, Kotlin 2.4.20 on AGP 9.4.1; DataStore theme setting; accessibility service stub; onboarding screen (en/ru); debug/release signing; GPL-3.0 LICENSE, NOTICE, README, CLAUDE.md, `ai/` notes.

- Phase 1: Lens client (hand-written protobuf, JPEG ≤1500 px) and ML Kit draft combined in `CompositeOcr`; `TextLayout` hit testing (horizontal, vertical, rotated lines); accessibility overlay with bubble/dock/aim/highlight layer, window screenshots (API 34+) with display fallback, WebView popup shell with placement logic, Quick Settings tile, OCR debug screen and debug image viewer. Verified on the emulator: undock → Lens → popup on the X screenshot and on vertical manga text, rescan tap with line flash, double tap aim toggle, docking by dragging to the edge, offline ML Kit path, tile toggle. Lens measurements are in `notes/lens-protocol.md`.

- Phase 2: hoshidicts submodule + own JNI (`jni_bridge.cpp`, UTF-8 byte arrays in, JSON out); `DictionaryEngine` in `dictionary:api` with Room registry (`DictionaryRepository`, `DictionaryStorage`), WorkManager import queue (`DictionaryImports`, foreground `dataSync`), bundled Jitendex/Jiten/Kanjium downloaded at build time (`DownloadAssetsTask`) and installed on first launch (~5 s on the emulator), download catalog fetched from the repo (`catalog/dictionaries.json` in `dictionary:api` assets) grouped by language pair; `YomitanSorter` adds dictionary priority; renderer module `render-yomitan` (structured content, images, scoped styles.css, furigana, pitch); popup cards with frequency/pitch/deinflection chips, glossary links with a back stack; dictionaries screen with sections by type and drag reordering. Verified on the emulator: X screenshot, vertical manga text, Kolobok download and priority, link navigation (`scripts/popup-eval.mjs`).

- Phase 3: `core:anki` (AnkiDroid API from JitPack, `AnkiNotes` with duplicate scope/behavior, `FieldTemplate` markers, `Sentence` extraction, `AudioFinder` with JapanesePod101/URL/custom JSON); Anki and audio settings screen; popup ➕ (tap: note, hold: crop editor with the paragraph pre-selected) and 🔊, duplicate marks, auto-play setting; glossary images copied into AnkiDroid media. Verified on the emulator with AnkiDroid 2.24.1: Basic note with glossary (two dictionaries), sentence, JapanesePod101 audio and a cropped screenshot; duplicate mark after adding.

- Phase 4 (most of it): `LookupPage` shared by the popup and the search screen; `ProcessTextActivity`; update check via `indexUrl` with in-place replacement; sort dictionary choice; KANJIDIC in the catalog and kanji entries on tapping a headword kanji; bubble settings (aim, dock side, highlight, haptics, text source, hidden apps); app text from the accessibility tree (`AccessibilityText`); Yomitan dictionary collection import (`YomitanBackup`, tested with a synthetic export only); release build verified with R8 (keep rules for ML Kit registrars and the JS bridge); `docs/architecture.md`, `docs/usage.md`.

- Later on 2026-09-26: copy button on entries; glossaries passed as JSON text (3–4× faster lookups for long entries); lint clean (API 30 fixes); dark theme, audio playback and clipboard checked on the emulator.

### 2026-09-27

- First test on the owner's phone produced phase 5 (see the plan). Done so far: bubble/popup placement (bubble above the popup, dock only at the edge, size setting), OCR boost bands (off by default), app text + OCR merge with per-paragraph source labels, Lens pause after 429/403, UI language picker with generated locale config, search screen rename and empty state, no popup without results, Anki export in Yomitan's marker format with Senren/Lapis presets, templates per note type, 📖 for added notes and prevented duplicates (default prevent), per-field overwrite modes, audio clip menu on long press and volume, crash fix for missing AnkiDroid note types.
- Owner interview for the rest of phases 5–8 is complete; decisions are in the plan's table and changelog. CLAUDE.md got the working rules agreed in this session.
- The emulator's AnkiDroid was reset to a local collection without an account after backing up the owner's collection.
- Later on 2026-09-27 (steps 1–10 of the list below done, all committed and pushed): logs without user text (`redacted()`, `redactUrl`); docs and descriptive texts say "cloud recognition" (popup chip keeps "Lens"); `LanguageSupport`/`JapaneseSupport` (lookup start rule, Mozc romaji, sentence rules, kanji, OCR script, Anki markers, audio defaults); lookup settings (scan length, entries per lookup 32, text replacement groups with `MappedText` source mapping, romaji, kanji of the word); one Settings screen, home with problems; broken Anki setup (grey ➕ with reason → Anki settings; field list update), dictionary repair (bundled reinstall, catalog re-download, remove); audio sources LanguagePod101/Jisho/Lingua Libre/Wiktionary/TTS, source dialog with Test, test panel, `AudioPlayer`; Yomitan settings import (profiles, sections, summary; tested with the owner's export on the emulator); collection import rewritten (`RawJsonScanner`, keyless `{"$":[key,row]}` rows were lost before, checklist, read by URI, 2.7 GB: 32 s on desktop JVM, ~5.5 min on the emulator); catalog +19 entries (JMdict languages, JMnedict, KANJIDIC variants, Wiktionary, JPDB v2.2, BCCWJ, Aozora); popup header setting (owner request); landscape popup size, dock only on screen size change.
- Owner feedback, same day: text replacement settings removed (the owner did not ask for the editor); the owner's Yomitan rules are built into Japanese lookups as one spelling variant (`JapaneseSupport.spellingVariants`); popup fonts (system Japanese font by local name, catalog of OFL fonts, own files, size, hint when the phone lacks a Japanese font) and custom CSS with a checker (warnings above the field) and fallback appended to every `font-family`; Yomitan import brings text size and custom popup CSS. Findings in `notes/webview-fonts.md` (the page's `lang` decides glyph forms through `locl`).
- Step 11 (tests) done: page scripts under node:test + jsdom (31 tests); `AnkiBackend` interface with `AnkiNotes` tests (found and fixed: the duplicate check searched for a literal `{marker}` when a value was missing); `AudioFinder` against MockWebServer; `CompositeOcr` with fake engines and virtual time; instrumented: lookup pipeline on hoshidicts, `LookupPage` in a WebView (font serving refuses `..`), AnkiDroid round trip on the emulator's local collection ("Screenlate Test" deck and note type, one note per run).
- Step 12 done: README, `docs/usage.md` (settings, audio sources, Yomitan import, warnings, appearance), `docs/architecture.md` (languages, privacy, tests).
- Phase 6: GitHub Actions (`ci.yml` green on every push: build, unit/page/build-logic tests, lint, debug APK artifact, last three kept; `release.yml` by tag or by hand: per-ABI + universal APKs, source archive, changelog, publishes only with the signing secrets; `instrumented.yml` by tag or by hand on an API 34 emulator with AnkiDroid; `scripts/ci-ankidroid-init.sh` grants AnkiDroid's storage access and taps "Get started", so the AnkiDroid round trip runs there too — 19 instrumented tests, none skipped). Release notes: `.github/release-notes/<tag>.md` if present, else commits since the previous tag. armeabi-v7a added after the engine tests passed under ARM translation on a local API 30 x86 image (AVD `Screenlate_API30_x86`). Versions from tags (`ScreenlateVersion`, `version.txt` in source archives). Dock glyph あ.
- Phase 7: About (updates, AboutLibraries list, NOTICE, dictionary attributions behind ⓘ, share logs via `LogExport`), in-app updates (`update/AppUpdates`, PackageInstaller, owner's rules: announced once per version, skippable, no system notifications, manual check, setting), plain HTTP for 127.0.0.1/localhost (local audio servers), owner's rule "details behind ⓘ" applied to About, release notes, bubble, Anki, home and appearance texts. Self-update tested on the emulator up to the install permission (check, notes, permission page); the install itself needs "Install unknown apps" for the test app, which the owner turns on (security setting). The emulator now has the published v0.1.0 as `com.vpr.screenlate` (release-signed; the debug-signed test builds were removed).
- First release v0.1.0 published 2026-09-27 (https://github.com/v1p3rrr/screenlate/releases/tag/v0.1.0): release key made by the owner (PKCS12, alias `screenlate`, `CN=Screenlate`, RSA 4096; kept outside the repo, `keystore.properties` in the repo root; never read its values), four repository secrets set by the owner. Certificate SHA-256 `20b7d9c9d1320be02226842591e05afa4e8486036c76304d5a56a7b8cb720343`: the same in the local build and in all four published APKs (versionCode 100). The published x86_64 APK starts on the emulator, installs the bundled dictionaries, and its update check against GitHub reports 0.1.0 as the latest version.
- Emulator state: 20 dictionaries (owner's collection imported), romaji on, audio sources from the owner's Yomitan profile (localhost sources fail there, expected), Anki still points at the missing Basic note type, popup header off, OCR boost on demand, text source app text first, M PLUS 1p downloaded and selected, the owner's desktop-profile CSS imported (text size 14). AnkiDroid has a "Screenlate Test" deck and note type from the round-trip test. Portrait fixed (accelerometer_rotation 0).
- Research (owner question): the Yomitan fork with faster imports was reviewed; hoshidicts already does what it does for zip imports; only our collection export converter can gain. Findings in `notes/dictionary-engine.md`, the phase 7 later item refined. No code changed.
- Collection import speed-up on branch `claude/elegant-allen-xmu3fx` (cloud session, owner's 2.73 GB export from Google Drive): the converter was ~90% of the import time (46 s vs 5.4 s for hoshidicts on desktop). `RawJsonScanner`/`YomitanBackup` now work on UTF-8 bytes and copy values in buffer runs; archives are stored uncompressed when they fit (`CollectionSpace`, measuring pass `YomitanBackup.measure`), with a "not enough space" message otherwise (new stage "Checking free space", error card with sizes). Conversion ~10 s uncompressed, 21.5 s deflated; output byte-identical to the old converter. JVM tests pass (25) in a plain-JVM harness; CI run on the branch by hand (build, unit tests, lint, page tests) passed. Instrumented tests, the UI and on-device timings are not checked yet (no Android SDK or device in the cloud). Details in `notes/dictionary-engine.md`.

- App icon on branch `claude/elegant-allen-xmu3fx` (cloud session, owner chose every step in galleries): a word lifted out of a line of text with the bubble's aim dot on its place, white background, the overlay's violet; debug build with a bug badge; the same silhouette on the Quick Settings tile and the import notification; icon in the README. Generated by `scripts/icon/icon.py` (plain filled paths, holes cut with skia-pathops), checked by `scripts/icon/check.mjs` (drawables rendered back and compared with the design, safe zone) and aapt2 9.4.1 with API 37 (links without warnings). Legacy WebP mipmaps removed. CI run on the branch by hand passed (build, unit tests, lint without errors, page tests): https://github.com/v1p3rrr/screenlate/actions/runs/36332781284, debug APK in the artifact `screenlate-debug-32f3657`. Not seen on a device yet. Details in `notes/app-icon.md`.

- After v0.1.0 (owner's feedback): JMdict (English) replaces Jitendex in the APK (universal APK 93 → 70 MB), Jitendex stays in the catalog; bundled archives fill slots, so upgrades that have Jitendex keep it without a duplicate JMdict (checked on the emulator: v0.1.0 → new build keeps Jitendex; fresh install gets JMdict ja → en). Missing languages come from the catalog on import. Catalog order: interface language, English, source language, ru, es, fr, de, rest by name. Vibration: a vibrator click with media usage (view haptics were ignored with touch feedback off), once per new word shown in the popup; checked with `dumpsys vibrator_manager`.
- Latin words without romaji (owner's request): `LanguageSupport.lookupStart` returns `LookupStart.Any` or `Whole(length)`; a Latin word on its own (letters and digits joined by - . & /, at least two characters with a letter) only accepts a match of the whole word, single letters never (JMdict lists all 52). `wordStartOffset` moves the overlay lookup to the word's first letter. hoshidicts already converts widths (OL ↔ ＯＬ), case counts as in Yomitan. Checked on the engine (LookupPipelineTest) and on the emulator (aim on L of OL finds ＯＬ, whole word highlighted).
- Phone feedback round (2026-09-27, owner's answers in the plan): ✕ only closes the popup (bubble and scan stay); pulling out of the dock wins over moving it (ratio 1.7, 24 dp from the touch point); OCR boost ⓘ in paragraphs; inflections: 🧩 chain, a tapped step opens a panel at the bottom with its description; names and descriptions of hoshidicts' 72 rules in string resources (en from the engine via `dictionary/engine-hoshidicts/tools/generate_inflections.py`, ru translated), `Transform.label` for display, `name` stays for `{conjugation}`; entry header in one row when the page is ≥420 px wide (word, 🧩, first frequency = sort dictionary with +N, distinct pitch accents without dictionary names, which open in the panel); dictionary name as a floating chip at the start of its first definition; landscape popup beside the word (half width, 90% height, shrinks to ≥260 dp, else above/below); interface language as a drop-down from the generated locale config with flags. Checked on the emulator in portrait (header, panel in en and ru, drop-down); landscape placement only by unit tests so far.
- README for users (2026-09-27): features, screenshots, install, requirements, limitations, privacy, license; developer parts moved to `docs/development.md`. Screenshots (`docs/images/*.webp`) were taken on the emulator with a local release build over the published v0.1.0 (clean settings, JMdict + Jitendex from the catalog, "App text first", text header off so no OCR source chip shows) and own test pages (`scratchpad/readme/*.html`, opened in the system HTML viewer through a MediaStore content URI with `--grant-read-uri-permission`; the viewer has no network, and Chrome's first-run terms are not accepted). Landscape popup checked on the emulator: beside the word, 420 dp wide, ~90% of the height.
- Found while taking them: a WebView answered character-location requests with the node's bounds for every character (whole paragraph highlighted, lookup from its first character); `sharesBoxes` now leaves such nodes to OCR. The floating dictionary chip covered a list marker when a definition opened with a list (Jitendex "＊", JMdict's glossary list); `placeDictionaryName` now puts the chip inline where the first line of text starts.

### 2026-09-28

- Branch `claude/elegant-allen-xmu3fx` (faster collection import, app icon) checked on the emulator and merged through https://github.com/v1p3rrr/screenlate/pull/1 with CI green; collection import skips the counting pass with four times the export free.
- Words broken across lines: horizontal text was already fine (Lens groups wrapped lines); vertical columns are now read right to left and split columns joined (`ReadingOrder`), checked with a synthetic page and the manga page (手に|入れたい).
- On-device draft: a band around the aim first (`FocusBand`), then the whole screen; ML Kit warm-up at start; scan logs with timings.
- Popup: ⚠ with the cloud recognition failure (common causes named, only for recognized words), violet border, #F8F6FD background; tag descriptions on tap (tag banks saved at import as `tag_notes.json`, bundled ones filled from the APK; structured-content titles).
- Notification permission asked at the first import or download, card on the Dictionaries screen; self-update ABI choice checked.
- Dictionary languages: index.json → catalog → content (`LanguageGuess`, `DictionarySample`, Android's TextClassifier for Latin/Cyrillic); installed ones filled once from sample lookups (`InstalledLanguages`), all of the owner's dictionaries came out right; manual edit in the details.
- Fixes: raw JSON escapes in index texts (decoded at import, stored ones once); another revision of an installed dictionary replaces it.
- Logs can be saved to `Download/Screenlate`; catalog +8 entries from MarvNC's list (JLPT, NWJC, CSJ, CEJC, Wiktionary kanji, mozc variants, jitai, JA Wikipedia); grammar dictionaries need no special support.
- v0.1.1 released (https://github.com/v1p3rrr/screenlate/releases/tag/v0.1.1, APKs: arm64-v8a 44 MB, armeabi-v7a 39 MB, x86_64 45 MB, universal 66 MB) from 7e70b42 with CI green.
- After the release (on main, not released): text in the popup can be selected and copied (`SelectionHost` gives Chromium a toolbar-less action mode, the window takes focus while selecting so the handles show, the page's own Copy button, furigana left out); pasted into AnkiDroid's note editor on the emulator as plain lines (note discarded). "Look up in Screenlate" (`PROCESS_TEXT`) is registered and found by the system; the emulator's Android 17 selection toolbar in WebView shows only its first four actions without an overflow, so it was not seen in a menu there.
- Also after the release: holding the floating bubble opens a menu to copy the paragraph under the aim (lines joined) or all recognized text (checked: pasted text is the whole paragraph); the rescan highlight stays amber and about 3 s long (owner, after trying violet and 5 s); with "App text first" OCR lines around the app's text flash too. Not released yet: offer v0.1.2.
- Logging pass (owner, after v0.1.1): scan stages with timings (capture, app text, Lens status/size/time, bands, draft/final), service start/stop, dock/pull-out, note results by kind, audio lookups, Yomitan settings import summary, why the app thinks it is offline (Android reports no network when the system blocks the app's traffic). Logs showed app text read only after the screenshot; now both run in parallel (Files app: app text 128 ms, ready before the 432 ms capture). "App text first" checked on the emulator in the Files app: exact lookups, immediate flash of app lines, bubble copy menu (paragraph and all text), no ⚠ for app text words. Unused drawables and strings removed (lint).
- The owner's phone (v0.1.1) showed "On-device (offline)" with ⚠ on a screenshot of the emulator: either no internet at that moment or the system blocking the app's traffic (MagicOS per-app network switches, background data); the next build logs which.
- Background work screen (Settings → Background work): battery optimization state with a request and the system list, the vendor launch-management hint; GitHub issue templates for the About report button (`ProblemReport`).
- Load and battery measured on the emulator (details in the plan's changelog): docked ~0.2% of a core, no alarms or jobs; a scan costs 4.5–10 s of CPU, most of it ML Kit. Changes: "Engines" setting (Both / Cloud / Device) and "Reduce load on the device" (whole-screen on-device pass waits 3 s for the cloud) in a "Screen recognition" block of the bubble settings; the highlight layer no longer stays composited; a recycled-bitmap fix; the popup's WebView renderer can be reclaimed while docked.
- Highlight shift (owner report): ML Kit's symbol boxes lag ~0.4 character behind the glyphs in some words; `SymbolLag` moves the inner boundaries onto the gaps when the pixels clearly say so (checked on five screenshots, exact words untouched). Compose text fields report character boxes offset by the field's padding; such fields (first box at the node's corner) are left to OCR. Both fixes also correct which character the aim finds, not only the highlight.
- Russian UI calls the bubble «плавающая кнопка» (owner decision; English keeps "bubble").
- App text read time: 68–144 ms in other apps (Settings, photo picker, HTML viewer; one 1.5 s outlier), ~6.7 s on Screenlate's own screens (cause unknown; OCR waits for it).

### 2026-09-28 (later session)

- Owner decisions: "App text first" stays off by default and is marked experimental in its ⓘ (with the speed benefit named); OCR results no longer wait for app text (`OverlayController.startScan`: whichever source is ready is shown, merged with the other; checked on the emulator with an artificial 5 s app text delay: ML Kit draft at 1 s, Lens final at 2 s, app text merged at 5 s).
- The 6.7 s app text read on Screenlate's own screens did not reproduce (170–620 ms on home, search and settings, with and without the popup); unrelated to the reclaimable popup renderer. Findings in `notes/ocr-engines.md` (new, linked from CLAUDE.md).
- Owner question answered: the popup is never scanned (window screenshots on API 34+, overlays hidden on older versions, app text reads application windows only), and text under it is recognized.
- Docs: `docs/usage.md` (Background work, Screen recognition, experimental app text, troubleshooting), `docs/architecture.md` (parallel app text, trusted boxes, `OcrOptions`, `SymbolLag`, renderer priority). Release notes `.github/release-notes/v0.1.2.md`.
- v0.1.2 released (https://github.com/v1p3rrr/screenlate/releases/tag/v0.1.2, APKs: arm64-v8a 44 MB, armeabi-v7a 39 MB, x86_64 45 MB, universal 66 MB) from aff0905; CI, release and instrumented runs green.

### 2026-09-29

- Everything before phase 8 done (owner's instruction: autonomously, checked on the emulator, then released):
  - Dock pull: the bubble docks when its center (the aim in center mode) crosses the edge, or as before when the finger is lifted within 12 dp of it.
  - "App text only" (`TextSource.APP_TEXT_ONLY`): a second switch under "Read app text" (formerly "App text first") with a confirmation; engines, OCR boost and reduce load are disabled; no screenshot unless a note needs a picture; a message when the app exposes no text. The cloud engine hint names its mobile data use.
  - E-ink mode (Appearance): black and white app theme, no ripples or animations, black bubble and aim, frames instead of fills, popup with a black border; turning it on offers a 56 dp bubble and larger popup text; a one-time home hint on known e-ink makers links to "App text only".
  - Backup and restore (`app/backup/`): one zip with a manifest, typed preferences by section, the dictionary list, popup fonts and optionally the converted dictionaries; restore through a checklist that replaces checked sections, adds or replaces dictionaries (never removes), and ends with a summary. Checked on the emulator: 58 MB backup with three dictionaries, full restore, lookups work after it.
  - Dictionary details link to the website and the download.
  - Vertical text in the middle of a narrow screen: the popup goes beside the column down to 140 dp (`narrowMinWidth`), else above or below.
  - "Look up in Screenlate": instrumented `ProcessTextTest` (the system offers our activity for `PROCESS_TEXT`, and it opens with the text).
  - A rescan on the emulator draws frames only on the manga, never on the popup (the owner's question).
- Fixes found while checking: switching e-ink mode returned the app to the home screen (the theme composed the content on separate paths; now one path, see `notes/build-environment.md`); the "no app text" message kept the popup spinner.
- Not checked on the emulator (for the phone): the e-ink home hint and its link to the switch, a picture attached to a note in app text only mode, the restore of downloaded fonts.
- v0.1.3 released (https://github.com/v1p3rrr/screenlate/releases/tag/v0.1.3, APKs: arm64-v8a 44 MB, armeabi-v7a 39 MB, x86_64 45 MB, universal 66 MB) from 092a8d6; CI, release and instrumented runs (with `ProcessTextTest`) green.

### 2026-09-29 (after v0.1.3)

- Home problems grouped: one card for failed audio sources (a line per source with its host and a readable reason) and one for missing dictionaries (a line per dictionary with its own buttons). Failures of sources edited or removed since are left out.
- About: one sentence on what the app is for and "Made by vpr".
- Mentions of the apps that inspired the project and of forks named in research removed from the repository, `ai/` included (git history left as is, owner's choice).
- Default audio sources checked on the emulator: JapanesePod101, LanguagePod101 and Jisho find and play 読む (JapanesePod101 starts after ~1.5 s because of its redirect).
- The owner's audio server (see `notes/references.md` → audio server) works through its https domain: 5 clips found and played on the emulator. Why the phone got nothing is not proven; the proxy's URL rewrite dates from 2026-09-27 20:37 UTC, and before it the list named files as `http://0.0.0.0:5050/...` (the phone itself). The proxy logs show no file download from a phone ever.
- Audio source changes (owner decisions): plain HTTP allowed for any address; a list's local file URLs (`0.0.0.0`, localhost, loopback) are fetched from the list's server when the list came from elsewhere; errors read as a phrase plus the error type (`AudioError`); on Android 17 the local network permission (`ACCESS_LOCAL_NETWORK`) is asked when a source on the home network appears (added, imported, restored, or on start) and offered again in a failed test and the home card. Checked on the emulator (Android 17) with a mock list server at `10.0.2.2`: denied → "No access to the local network" with an Allow button; allowed → list over http, `0.0.0.0` rewritten, clip played.

### 2026-09-29 (interface translations)

- Interface in 12 more locales (de, fr, es, it, pt, pl, tr, vi, ja, ko, zh-Hans, zh-Hant) in all four string modules; `TranslationsTest` checks that every string exists with the same format arguments, plurals have the CLDR categories of their locale, and quotes are escaped. Disclaimer about AI translations in README and under the language picker.
- Every locale checked on the emulator (home, search, all settings screens, the language picker; montages in the session scratchpad). Found and fixed: the picker showed "System" for system-set tags like pt-BR, zh-TW, zh-Hans-CN (`LanguageOptions.selected`); long segment labels were cut (they shrink to 10 sp now); the language chosen in the app reached activities only, so the bubble, popup, crop editor and notifications kept the system language (`AppLanguageResources` in the application and the accessibility service; instrumented test in core:common).
- Owner requests on the way: no offline error with only on-device recognition (the chip says "On-device"); the crop frame starts around the paragraph with 48 dp (`CropFocus`), never at the corner for Lens elements without a size (dropped in `LensProtocol`); "Whole screen" toggles back to "Frame". Checked on the emulator in German with network off, and the crop frame in app-text-only mode (Settings app in Japanese).
- The OCR boost ⓘ now opens with "not needed by default, only when small text is not recognized, more mobile data" (owner request) in all locales.
- Module map for the pending full code review: `notes/module-map.md`.
- Emulator state: the debug app has AnkiDroid access and Anki set to the "Screenlate Test" deck with Basic (Back = `{screenshot}`); app language back to system.
- v0.1.4 released (https://github.com/v1p3rrr/screenlate/releases/tag/v0.1.4, APKs: arm64-v8a 44 MB, armeabi-v7a 40 MB, x86_64 45 MB, universal 67 MB) from 3f0dc60; CI, release and instrumented runs (API 34, including the new `AppLanguageResourcesTest`) green.

### 2026-09-29 (feedback after v0.1.4)

- Owner feedback in `plans/2026-09-29-feedback-after-0.1.4.md`, all done on main, not released (owner: release on command):
  - Engines ⓘ explains "Both".
  - E-ink off restores the bubble and popup text sizes from before "Make larger", each only if unchanged since (`EInkEnlargement`, keys `e_ink_*` outside backups); the hint says it is for e-book readers and similar screens.
  - Popup font: "Only for Japanese text" switch, on by default; the chosen font is declared again as "Screenlate Chosen" with the script's `unicode-range` (`notes/webview-fonts.md`).
  - Bubble copy menu: the paragraph under the aim, else the paragraph of the word in the popup, else only "Copy all" (`CopyMenuText`); before, the last hit was kept after the aim left text.
  - Yomitan import names the single-dictionary import with a button to Dictionaries; "manufacturer's" instead of "maker's"; the AI translation note names no languages.
- Emulator: the debug app's language is English (set for the checks); Noto Serif JP stays downloaded, the phone font is selected.
- Full review of module 10, appearance and fonts (owner's command; findings in the plan). Fixed: `@font-face` in custom CSS is left alone and its family counts as known; the CSS draft survives rotation and is saved when the screen closes; a backup restore that turns e-ink off restores the sizes like the switch (`EInkSizes`); the popup text size is clamped when read; own fonts are copied to a file and read in place, get a new file name on every import, and a restored `fonts.json` with non-plain file names is ignored; `fonts.json` is replaced by rename; the app draws nothing until the theme and e-ink setting are read; `popup.js` no longer sets `lang="ja"`; the add-font button lists `.woff`/`.woff2` in all locales. Left as is (owner): the Japanese punctuation `unicode-range`.
- Checked on the emulator: `@font-face` CSS without a warning and passed to the page untouched, the draft after two rotations and after leaving right after typing, import and re-import of a font file (same id, new file, old deleted, served to the page), e-ink on/off, restoring only "General" from a backup with e-ink off (e-ink off, text size back), 骨 in the Japanese form. A cold start showed the empty window until the settings were read (about 1–1.5 s on the emulator, AOT-compiled); by the owner's choice the splash screen with the icon (`core-splashscreen`, `Theme.Screenlate.Starting`) now stays until then, in the main screen and in "Look up in Screenlate"; checked on the emulator (icon, then content, no empty frame).
- Second review of module 10 (owner's command; 13 findings in the plan), all fixed: font import errors no longer crash and the old files go only after the new one is in place; the chosen font is always named by its "Screenlate Chosen" alias; own files are separate fonts named by family and style with their `OS/2` weight or variable range; WOFF/WOFF2 refused on import; slider rounding; restore summary counts fonts; failed downloads clean up; e-ink switch and "Make larger" serialized; restored font lists checked; font requests for deleted files answer 404; `CssCheck` line numbers by binary search. New tests: `FontFilesTest`, `PageFontsTest`, `CssCheckTest`, page tests, instrumented `PopupFontsTest` and `LookupPageTest`.
- Heavier popup text (owner request, "the phone's font is very thin"): weight (normal to bold) and letter thickness (outline 0–5) sliders under "Text size", off by default, following "Only for Japanese text" (the phone's font: only the script); script runs wrapped by `popup.js`, details in `notes/webview-fonts.md`. Checked on the emulator: sliders, ⓘ, preview, search page in both scopes, the web-font error; with the phone's font the disabled switch now shows on. Emulator state: the phone font selected, weight and thickness off, the test WOFF font and file removed.
- Final check of those changes (owner's command): the phone's font weights and the preview now come from the file the page's `local()` names resolve to (before, `NotoSerifHentaigana.ttf`, also listed for `ja`, could lend the serif face its variable range and stop synthetic bold); a variable font's name leaves out the weight of its default instance; heavier-text marks are recomputed when the custom CSS changes. Tests: `FontFilesTest`, a page test, instrumented `SystemFontFilesTest` (with `PopupFontsTest` and `LookupPageTest`, 12/12 on the emulator).

- Definition copying (owner request): with the switch on (Settings → Popup, off by default), a copy button next to each dictionary's name chip copies that dictionary's definitions for the entry, without the headword. "Everything" copies HTML plus plain text (`ClipData.newHtmlText`); "Only meanings" copies numbered meanings found by `definition.js` (shapes in `notes/yomitan-behavior.md`), else the whole text. A new "Popup" settings screen holds the font, text size and weight, custom CSS and copying; Appearance keeps theme, e-ink and language. Tests: `definition.test.mjs`, a popup page test, `PageFontsTest`; instrumented overlay tests pass. Checked on the emulator in the app's search (both modes, pasted back); the overlay popup uses the same page code and was not opened (the emulator's accessibility service is off).
- Highlight boxes of app text and ML Kit are line-height tall and a bit wider than the glyphs; the owner decided to leave them.
- Review of module 9, overlay runtime (owner's command; 15 findings in the plan). Fixed: the scan screenshot is use-counted (`SharedScreenshot`: the scan and each note being added hold it, the last frees it), so "Whole screen" in the crop editor no longer hands out and recycles the screenshot (`CropView.cropped` copies), and rotation, hiding or docking close an open crop editor as cancelled (`closeScan`, `CropEditor.cancel`); a note's sentence and crop frame come from the layout of the word shown; cancelled duplicate checks and sentence furigana lookups stop instead of writing stale results; hiding the bubble clears highlights and note state; scan errors stop the popup spinner; a cancelled capture no longer falls back to a display capture, and a late screenshot is freed; a cancelled touch no longer opens the copy menu; the cloud response, ML Kit's line building and the screenshot copies and crops run off the main thread; styles, tag descriptions and frequency modes are cached until the dictionaries change (`DictionaryRepository.generation`, `PerGeneration`); the media failure log no longer names the path. Left (owner): the popup in display screenshots; the hard-coded Japanese waits for phase 8. The fixes were reviewed again with their callers; nothing new. Tests: `SharedScreenshotTest`, `PerGenerationTest`, instrumented `CropViewTest` (2/2) and `DictionaryRepositoryTest` (9/9). Not run on the emulator: the overlay needs the accessibility service, which is off there.
- Second review of module 9 (owner's command; 9 findings, all fixed). ➕ now fixes the note's sentence from the view shown when pressed (`NoteSource`) and withdraws the scan's cloud request (`CompositeOcr.recognize(stopCloud)`: the on-device result becomes final; OCR boost stops for that scan) (owner). A note already being added is not cancelled by docking (owner), but a picture is taken only while its scan is open, so the crop editor never opens after a dock. The note's result goes to the entry of its term (`entryOf`), ✕ keeps the scan's note memory, OCR boost is off in app-text-only mode, band crops run off the main thread and retain the shared screenshot, and a note releases the screenshot as soon as the editor returns. Tests: 4 new `CompositeOcrTest` cases (26/26), `NoteEntryTest`, instrumented `CropEditorTest` (4/4) and `CropViewTest` (2/2). Checked on the emulator with the accessibility service on (note add, 📖 after ✕, crop editor, rotation, ➕ during a slow cloud request); two bugs found there and fixed: ➕ after the final result no longer stops OCR boost, and a withdrawn cloud request labels the result "On-device" without a warning. A review of these fixes (7 findings, all fixed) moved the withdrawal signal into the final OCR update (`cloudWithdrawn`), kept offline labels, stopped an ML Kit failure after a withdrawal from showing an OCR error, and kept notes finished after a dock out of the next scan (`ScanNotes`); new `OcrStatusTest`, `ScanNotesTest` and 3 `CompositeOcrTest` cases (29/29).

### 2026-09-30 (module reviews)

- Module reviews (owner's command, `plans/2026-09-30-module-reviews.md`), module 1 build, CI and release (three runs): the bundled dictionary cache downloads a file again when its URL changes, checks that a `.zip` is an archive, has timeouts and names failed URLs (`DownloadCache`, `DownloadCacheTest`); release builds take the version from the tag (`version.txt`), and version lookups skip pre-release tags; a failed publish keeps the APKs as artifacts; foundation-layout comes from the Compose BOM. Question Q3 (a deleted bundled Jiten list comes back when the unversioned file changes) waits for the owner.
- Module 2 common and language support (three runs): `redacted()` survives a loop of causes, a damaged settings file is replaced with the defaults instead of crashing every start, IPv4-mapped IPv6 addresses of private hosts count as local network. Two small items deferred to modules 8 and 9–11 (a test for the default audio source names, one helper for the theme mode's dark mapping).
- Module 3 OCR (four runs): a Lens timeout is a `SocketTimeoutException` in every path, so a timeout with a failed on-device run shows an error instead of a silent stuck scan, and cloud only calls it a timeout; a cancelled ML Kit task fails the scan instead of cancelling it; band refinement propagates cancellation; the Lens response is closed when the call was cancelled; the protobuf reader rejects negative and overflowing lengths; the screenshot copy is freed when a scan is cancelled around it; reading order compares effective engines; warm-up takes the language; unused `TextLayout` members removed. Two overlay items deferred to module 9.
- Module 4 dictionaries (three runs): an archive title with `..` or a leading `/` no longer makes the native importer write or delete files outside its staging directory (`ArchiveTitles`); a failed import no longer fails every import queued after it (failures are results with an error); a collection import goes on past a failing dictionary and names the failed ones; an update that takes another dictionary's title replaces it cleanly; catalog matches need the same kind (Jiten vs Jitendex); import tasks are listed in queue order; the revision is decoded like other index texts; a language fill failure no longer fails the bundled install. Question Q4 (the failed card names the reason, not the dictionary) waits for the owner.
- Module 5 lookup and engine (four runs): the no-dictionary check follows the lookup (language, switch, files) instead of counting every term dictionary, so nothing found no longer hides the popup silently when no usable dictionary exists; dictionary links in the popup and the search field look up the whole query (up to 100 characters) instead of the scan length, which also bounds long texts from the selection menu; the sort's last tiebreaks follow Yomitan (longer term, term text, more definitions); restored lookup settings are clamped. Questions Q5 (the no-dictionary text) and Q6 (the engine cuts the list before dictionary priority) wait for the owner.
- Module 6 lookup page and rendering (four runs): the popup's back button marks notes again (`onViewRestored`), a queued render survives other scripts, `evaluate` returns when the renderer dies, `scopeCss` handles statement at-rules and keyframes, audio menus stay closed and close on redraw, entry-button changes keep note states, kanji views get the common labels, structured-content styles follow Yomitan's list, extension kanji get furigana, and status updates no longer replace a pushed view. Question Q7 (no CSP).
- Module 7 Anki export (four runs): furigana and cloze markers are HTML-escaped, a cancelled add is not an error, settings of a newer version keep what this version knows (enum values and overwrite modes fall back to defaults), glossary media keep their own extension and no temp files stay behind, AnkiDroid query errors are redacted, the Anki settings screen applies only the latest refresh, keeps saved templates when AnkiDroid does not answer, shows outside template changes after typing and no longer flashes "not installed", a refused note has a translated message, and the note screenshot file is always deleted.
- Module 8 audio (three runs): audio settings updates are atomic and survive unknown source types of newer versions, the clip cache follows source changes and does not remember offline misses, clip files get a sane extension and a 10 MB limit, test clips and dialog tests keep only the latest request, Yomitan's `jpod101-alternate` imports as LanguagePod101, URL templates take `{language}`, and every language's default sources are checked by a test.
- Module 11 app shell, home, search and localization (three runs): back and screen buttons act only on the resumed screen, so a double tap during the fade no longer empties the window or opens a screen twice; the home check cancels an older one, hides a dictionary while it downloads again, checks files off the main thread, follows the dictionary language like lookups, and no longer crashes on a failed check (nor does app start); the scan length slider keeps imported values above 40; late link or kanji lookups no longer land on new search results; a theme change keeps a pushed view; search lookups pass cancellation on; the OCR test scales large photos; `TranslationsTest` checks multi-line strings. Questions Q8 (maker-specific launch hint), Q9 (dark mode switch loses a pushed view) and Q10 (keyboard over selection-menu results) wait for the owner.
- Module 12 backup and Yomitan settings import (three runs): a backup from a newer version with sections this one does not know opens without them instead of being refused; restoring without dictionary files stops reading where they start; a Yomitan settings file is read up to 16 MB, a newer pick replaces an older one still loading, and a failed import says so instead of crashing; the collection import cannot be queued twice and says when queuing fails; custom audio sources without a URL are skipped; Yomitan's dictionary switches apply with the order in one engine reload.
- Module 13 updates, About and logs (three runs): the manifest declares the permission Android needs to install updates without a prompt; a check left unfinished no longer keeps "Checking" with the button off; an install prompt that did not show can be opened with "Continue installing"; the text says the app closes after an update instead of restarting; a failed install session is abandoned; a failed log save leaves no pending file.
- Modules 9/10 deferred fixes: shared `ThemeMode.isDark`, cloud-only scan errors name the reason, the display capture (and the 34+ fallback) hides the popup too, stale kanji and link pushes are dropped. Module reviews are complete; the owner's answers to Q1-Q10 are in `ai/plans/2026-09-30-module-review-questions.md`.

### 2026-09-30 (answers to the review questions)

- All answers implemented (owner's command to work autonomously): search opens without the keyboard when text comes from the selection menu (Q10); the vendor launch path shows only on that vendor (Q8); a failed import card names the dictionary and the reason (Q4); bundled dictionaries the user deleted stay deleted, also after updates, with a one-time check for older installs (`BundledDictionaries.markDeleted`, Q3); "installing" and "no dictionary with definitions is on" are two texts, and the last enabled dictionary with definitions of a language can be neither switched off nor deleted (toast; `isLastTermDictionary`; search then offers "Manage dictionaries", not yet seen on the emulator, whose only dictionary cannot be switched off; Q5); the lookup page has a CSP that lets only stylesheets and fonts come from the internet, and the custom CSS field and dictionary cards warn about CSS loading files from the internet (`CssCheck.remoteFiles`, Q7); with several dictionaries with definitions the engine returns every candidate and the cut follows the dictionary order (`engineLimit`; measured: 5-32 candidates, no slower, Q6); ➕ is grey until the scan's final text with a hint on tap, active at once for app-text words, a new scan closes the old popup, and ➕ no longer withdraws the cloud request (the `stopCloud`/`cloudWithdrawn` path is gone, Q1/Q2).
- Checked on the emulator: search without keyboard, bundled worker, last-dictionary toasts, CSP blocking a remote image (no errors for the normal page), both CSS warnings (a test dictionary was imported and deleted again), a new scan closing the popup. Later the same day, with a hanging proxy: the grey ➕ on the draft, its hint toast and ➕ turning active on the final result; the search's "Manage dictionaries" button (JMdict's language was switched to Russian and back for it) opens the Dictionaries screen.
- A bundled update with a new revision mark replaced the old dictionary already (`dictionaryKey`); only with several copies installed it added another, now it takes the bundled copy (`sameDictionary`). A Yomitan settings import or a backup restore that would switch off every dictionary with definitions of a language keeps the first of them on and lists it in the summary (`keptTermDictionaries`).
- Code review (xhigh) of everything since 011c8fd: 11 findings. Fixed: deleting a dictionary no longer stops halfway when the screen is left (`NonCancellable`); "still being installed" shows only while an import runs, an empty registry otherwise says no dictionary with definitions is on. Q11 answered: a word kept from the draft goes into the note with the draft's sentence, as the note always holds the word the popup shows (behavior unchanged, comments updated). Left as known, minor: the last-dictionary rule counts dictionaries without files and lives in the callers; ➕'s wait follows the aimed engine; `markDeleted` inflates every bundled zip; `baseTitle` next to `dictionaryKey`; two bundled copies still get a third on update; `remoteCss` may load the engine and swallows errors; `CssCheck` misreads `user@host` and `/*` inside strings.

## Next

- Next release on the owner's command (feedback after v0.1.4 is on main).
- Waiting for the owner's phone feedback on v0.1.4 (interface languages, overlay in the chosen language, crop frame and toggle, "On-device" chip) and v0.1.3: backup and restore, e-ink mode, app text only, dock pull, plus the v0.1.2 list (icon, collection import timings, import notification, scan timings, vertical text across columns, "Read app text" in X and Chrome, self-update).
- Module reviews and the answers to their questions are done ([plans/2026-09-30-module-reviews.md](plans/2026-09-30-module-reviews.md)). On the phone: the CSS warnings with a real dictionary.
- On the phone or with the emulator's accessibility service on: crop editor (Frame, Whole screen, two notes in a row, rotation while open), a note right after the popup appears (sentence from the final text), hiding the bubble through a hidden app.
- On the phone: after MagicOS stops the service, the start screen's red "bubble is gone" line and whether its button
  opens Screenlate's own accessibility page or the list; the keep-alive notification and whether it keeps the service.
- Phase 8 (more languages) started 2026-10-09: research, the owner's general answers, experiments with English,
  Chinese, Russian and Korean in `experiment/languages`; continue from the plan's "Handoff" section:
  [plans/2026-10-09-more-languages.md](plans/2026-10-09-more-languages.md), findings in `notes/languages.md`.
- Requests 49-51 (top and bottom dock, popup auto-hide) and 46 (sentence translation, with 52 and 53) are done and reviewed; question D1 is answered and built (request 57). Request 55 (field templates for more note types) is done too. Next: the network audit with offline mode (54, which also takes the rest of 56: logs of the other network features and one shared parser of network errors in `core:common`). Sending text to AI and translator apps from the bubble's hold menu (request 47) stays far backlog.
- Request 48 (accessibility disclosure with consent) and 58 (holding the tile opens the app) are done. Store publishing was only discussed: a store build would drop the updater, the battery permission and the unofficial endpoints (Lens, translators).

## Open items

- ML Kit is slow on the emulator (x86 without acceleration): ~5 s for a full screenshot, 1.6–2.4 s for a focus band; its time follows the amount of text, not the image size (a screen at 2/3 scale took as long). Phone timings unknown until the owner shares logs.
- The emulator's debug app has both Jitendex.org [2026-01-04] and [2026-08-11] from before the revision fix; imports no longer add such copies.

- The debug APK is ~120 MB (unminified dex, bundled dictionaries 48 MB, ML Kit). Release APKs: arm64-v8a 69 MB, armeabi-v7a 65 MB, x86_64 70 MB, universal 93 MB.
- Lookup-to-render latency on the emulator (measured with `popup-eval.mjs`): 30–45 ms for typical words, ~100–180 ms for する (16 long Jitendex entries). The native lookup takes a few ms; the rest is JSON and rendering. Not measured on the phone.
- AnkiDroid's editor on the emulator shows fields as HTML source; the card preview renders them. Dictionary CSS is included per glossary as a scoped `<style>`.
- Default text source is OCR; "Read app text" (formerly "App text first") is experimental (owner, 2026-09-28) until it is tried on the phone.

- Not yet verified on the physical phone.
- Rotation handling is minimal (the bubble re-docks on configuration change).
- Popup placement (requests 15 and 20, 2026-10-01): in portrait above the word (vertical text too), else below the bubble, else full size at the edge covering part of the word; in landscape beside the word down to 80% of its width, else full size at the edge. The earlier narrow popup beside a column is gone.
- Test images in `testdata/ocr/` are local only (third-party content, gitignored).

### 2026-09-30 (security review)

- Security review of the whole project in three passes (lookup page and scripts; archives, files, JNI and backup;
  components, network, updates, logs), each finding re-checked separately. One confirmed issue, fixed: dictionary CSS
  or a dictionary title ending the `<style>` element in glossary note fields (reproduced in jsdom; page tests for the
  escape and for unchanged ordinary CSS). Findings below the report threshold are listed under "Next session".
- Owner's answers: `@font-face`, `javascript:` hrefs and the scoper stay; the remote-file warning is fixed (escaped,
  backslashed and tab-split addresses and a `/*` inside a string no longer hide a server; Chromium confirmed which of
  them load). Changes go through https://github.com/v1p3rrr/screenlate/pull/2.

### 2026-09-30 (review of all changes since v0.1.4)

- Reviewed v0.1.4..HEAD at xhigh, cut short by the weekly limit: the dictionary repository, download cache, Lens protobuf, page scripts and crop editor diffs were only partly read. Fixed: a failed font restore now re-reads the installed list. Open, not fixed (behavior choices or minor): the popup chip and ➕ wait follow the aimed engine, not the shown word's (matters for a kept draft word); a failed final ML Kit pass replaces a shown draft word with the error; `showMessage` leaves a pending lookup running; catalog font re-downloads reuse file names; `EInkSizes.enlarge` overwrites an earlier record; `AppUpdates.update` does nothing during a check; plus the skipped items of the previous review.

### 2026-09-30 (scoper hardening)

- The CSS scoper is now text-aware everywhere, not only in the statement at-rule scan: a `{`, `}` or `;` inside a
  comment, a string, an escape or an unquoted `url(...)` no longer opens or closes a block. Without it a dictionary
  could put `/*{*/` in a selector and have the rest of its stylesheet apply to the whole popup page, while the
  remote-file warning, which reads the raw CSS, saw those rules as commented out.
- Proof kept in the plan's changelog: 0 differences against the old scoper on real dictionary stylesheets and on
  ordinary CSS, 8 of 14 targeted escapes closed with none left, no declarations lost (checked in Chromium).

### 2026-10-01 (bringing the bubble back)

- Owner's request 11 in [plans/2026-09-29-feedback-after-0.1.4.md](plans/2026-09-29-feedback-after-0.1.4.md): when the
  phone stops the service, the bubble is gone until the accessibility switch is turned off and on by hand; the home
  screen should bring it back in one tap. Five decision rows and a changelog line for the owner's answers are in that
  plan. PR #2 (the security fixes) was merged into main first; local `main` was at bc6116b when this work started.
- The limit, established and told to the owner: `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES` needs
  `WRITE_SECURE_SETTINGS` (signature|privileged), so an app can never re-enable its own accessibility service. Only
  the case "service alive, bubble hidden" is fixable in the app; a stopped service can only be pointed at the settings.
- Implemented and committed to main:
  - `OverlayServiceStatus.running` — a `StateFlow` set in `onServiceConnected` and cleared in `onDestroy`. The service
    shares the app's process, so it is an exact "is the service running" signal, and the start screen follows it live.
  - `OverlayServiceStatus.openAccessibilitySettings` tries Screenlate's own page
    (`android.settings.ACCESSIBILITY_DETAILS_SETTINGS` + `Intent.EXTRA_COMPONENT_NAME`). Stock Android guards that page
    with `OPEN_ACCESSIBILITY_DETAILS_SETTINGS` (signature|installer), so on the emulator it throws a
    `SecurityException` (the first version crashed on every accessibility button, found while checking); a refused or
    missing page opens the list of services with the settings app's highlight extras (`:settings:fragment_args_key`),
    which highlight Screenlate's row on the emulator. Every accessibility button on home goes there (owner's decision).
  - Home: inside the "Accessibility service" card, `BubbleControls` shows one of three states
    (`BubbleState.SHOWN|HIDDEN|STOPPED`, `bubbleState()` in `HomeScreen.kt`, pinned by `BubbleStateTest`). STOPPED wins
    over the visibility setting, is coloured as an error, adds a hint, and its button opens the accessibility settings;
    HIDDEN offers "Bring the bubble back", SHOWN offers "Hide the bubble".
  - A "Show the bubble" switch at the top of the bubble settings, backed by the same `bubbleVisible` preference.
  - `BubbleKeepAliveService` (overlay): a silent ongoing notification (channel `bubble_keep_alive`, `IMPORTANCE_MIN`,
    id 2, `FOREGROUND_SERVICE_TYPE_SPECIAL_USE` on API 34+, 2-arg `startForeground` below it since minSdk is 30),
    started and stopped by the accessibility service. It follows the new `overlay_keep_alive` preference (off by
    default, owner's decision; backed up with the bubble section), switched from a Settings → Background work card.
    Turning it on asks for the notification permission the first time and writes the setting only after the answer: a
    notification posted before the grant stays hidden until the service restarts (seen on the emulator). A sticky
    restart stops itself when the accessibility switch has been turned off meanwhile. With notifications off the card
    says so and offers to allow them (owner's answer, 2026-10-01; `rememberNotificationsPermission`, shared with the
    Dictionaries card), and `BubbleKeepAliveService.repost` shows the notification once they are allowed.
  - Strings in all 14 locale files of `app` and `overlay`; `docs/usage.md` and `docs/architecture.md` updated.
  - The `setComponentEnabledSetting` rebind trick was rejected by the owner ("не трогать вообще") and is not used.
- Checked on the emulator (API 37, debug build): all three home states (STOPPED reproduced by holding a UiAutomation
  connection, see `notes/build-environment.md`), live switch between them, both accessibility buttons open the list
  with the row highlighted and no crash, hide/show from home and from the bubble settings switch, keep-alive on (with
  the first-time permission dialog; notification in the shade), off (service gone), following the accessibility
  service through an unbind and rebind, and with notifications declined earlier: the line and button, then the
  notification after allowing through the dialog and through the app's notification settings. `./gradlew assembleDebug testDebugUnitTest :app:lintDebug :overlay:lintDebug`
  green, lint only old warnings.
- Not checked: the phone's own case (MagicOS stopping the service; whether its settings app opens the details page).
- Emulator state: the debug app has the notification permission (granted in this check, flag USER_SET), keep-alive
  off, the bubble shown, the accessibility service enabled for the debug app only.

### 2026-10-01 (settings order, cloud session)

- Owner's request 18 (13 on its branch) in [plans/2026-09-29-feedback-after-0.1.4.md](plans/2026-09-29-feedback-after-0.1.4.md): the
  settings list now goes from function to look to system: Bubble, Lookup, Dictionaries, Anki and audio, Popup,
  Appearance, Background work, Import from Yomitan, Backup and restore, About; no group headings (owner's answers).
- Code: only the entry order and the `SettingsPage` enum in `SettingsScreen.kt`; `docs/usage.md` lists the sections in
  the same order. A parallel session was working on main, so the change stays out of every other file.
- On branch `claude/elegant-allen-xmu3fx` (rebased onto main at f3d5f80), not merged. Not checked on a
  device: the list is plain reordering, the Background work badge moves down with its entry.

### 2026-10-01 (bubble hold menu, cloud session)

- Owner's request 19 (14 on its branch): holding the bubble offers "Open Screenlate" after the copy items, and the menu opens toward the
  side with room (on the phone "Copy all" ran off the right edge). Two decision rows in the feedback plan.
- Cause: overlay windows use `FLAG_LAYOUT_NO_LIMITS`, so their display frame is unbounded and `PopupMenu` (a
  `PopupWindow` attached to the bubble window) never shifts or flips itself onto the screen.
- `overlay/.../ui/BubbleMenu.kt`: the menu in its own `TYPE_ACCESSIBILITY_OVERLAY` window (`OverlayWindows.menuParams`:
  not focusable, `FLAG_WATCH_OUTSIDE_TOUCH`, hardware accelerated for the shadow), styled from the DayNight theme's
  popup menu attributes; closes on `ACTION_OUTSIDE`, an item, `closeScan()` and `detachWindows()`. `MenuPlacement`
  (same file) picks the position; `MenuPlacementTest` (6 cases) passes in a plain JVM harness here.
- `OverlayController.showBubbleMenu` always shows the menu; `openApp()` starts the launch intent with
  `NEW_TASK | RESET_TASK_IF_NEEDED` and docks. String `overlay_menu_open_app` in all 14 locales (`overlay_open_app` is
  taken by "Open Anki settings").
- CI run by hand on the branch passed with both commits (build, unit tests, lint without errors, page tests):
  https://github.com/v1p3rrr/screenlate/actions/runs/36783630992, debug APK in the artifact `screenlate-debug-8914b85`.
- Not checked on a device: the menu's look (background, shadow, text), placement near each edge and corner, a tap
  outside and on the bubble closing it, "Open Screenlate" from another app (a background activity start from the
  accessibility service, as the Anki settings button already does), docking afterwards; MagicOS.
- Checked on the emulator after the cherry-pick onto main (2026-10-01): the settings list in the new order, each entry
  opening its own page; the menu below the bubble, above it at the bottom edge, ending at the bubble's right side on
  the right half; a tap outside closes it; "Open Screenlate" from the system settings brought the app's task to the
  front and docked the bubble. Fixed: the card's shadow was clipped by the root's padding (`clipToPadding`).

### 2026-10-01 (popup placement without shrinking, modal bubble menu)

- Owner's answers to the review questions since 764ae60 (requests 20 and 21 in the feedback plan). `PopupPlacement`
  no longer shrinks the height or goes beside vertical text in portrait: above when the whole popup fits, else below
  the bubble, else whole at the screen's edge on the roomier side, covering part of the word or the bubble. Landscape
  stays beside, shrinking to 80% of the width at most, then covers the same way. `Size` lost `minHeight`,
  `besideHeight`, `narrowMinWidth`; `place` lost `vertical` (and so did `PopupController.show`).
- Bubble menu: above the bubble first. The window is now focusable and touch modal (`menuParams`:
  `FLAG_ALT_FOCUSABLE_IM`, no `NOT_FOCUSABLE`/`NOT_TOUCH_MODAL`), so it gets Back and every touch on the screen; a
  touch outside the card closes it on lift and is consumed; a system gesture cancels the touch, so a back swipe closes
  only the menu. Back is handled both as `KEYCODE_BACK` and through `OnBackInvokedCallback` (API 33+).
- While the menu holds focus no application window is focused, so after Home the foreground check would see nothing;
  `focusedAppPackage` now takes the topmost application window when an accessibility overlay holds focus. Right after
  Home our window still had focus on the emulator, and the menu closed about 0.3 s later through this check.
- Checked on the emulator (API 37, gesture navigation): the menu above the bubble; Back key, back swipe (the Settings
  page under it stayed), Home key and Home swipe close it; a tap on a Settings row closes it without opening the row;
  a tap on the bubble closes it; a tap on the card's padding does not; an item works. Popup above a manga column in
  portrait and beside a line in landscape at full width; Back still ends a text selection in the popup on API 37.
- Review of these changes (`/code-review xhigh --fix`, owner's command), 5 findings, all fixed: the fallback took a
  picture-in-picture window for the app under the menu (now skipped; the choice moved to `ForegroundWindow.pick` with
  `ForegroundWindowTest`); a popup larger than the screen started above or left of it in the edge fallback below or to
  the right (the old clamp was lost; caught by the restored oversize test); centering computed once in `place`; an
  exact menu test at the top edge. Home and Back close the menu on the emulator after the change.
- Second review of these changes (owner's command), 2 findings, fixed: the modal menu stayed open when the screen
  turned off and would sit over the lock screen, taking the first unlock touch; it now closes on screen off
  (checked with sleep and wake on the emulator). `focusedAppPackage` renamed
  `foregroundAppPackage`. The emulator has no lock screen set, so the keyguard itself was not seen.
- Third review (owner's command), 1 finding, fixed: `View.onScreenStateChanged` reports off only for
  `Display.STATE_OFF`, so with an always-on display (doze) the menu stayed; it now listens for `ACTION_SCREEN_OFF`
  while open (registered in `show`, unregistered in `dismiss`). Checked with sleep, wake, reopen and Back.

### 2026-10-01 (review leftovers, bundled dictionary updates)

- Owner's request 22: fix the open findings, minimal CSS checks (the user is responsible for CSS they paste; do not
  risk breaking features), no checksum for bundled archives, but make sure an app update neither reinstalls a deleted
  bundled dictionary nor replaces a version the user imported. Answers are in the feedback plan's decision table.
- Bundled updates: `BundledDictionaries` records the title and revision of every copy it installs
  (`bundled_dictionaries_records`, backfilled from the shipped archive for older installs). A new shipped version
  replaces a copy only when the present copy is the recorded one or the shipped archive itself; any other copy with
  that title is the user's and stays, newer or older (its archive key is still recorded, so it is not asked again).
  A dictionary that is gone is installed again unless it was deleted (declined). Repair of missing files goes through
  `bundled_dictionaries_repair`, so a repaired archive is not taken for the user's copy and declined (this was a bug).
- Q12: a word kept from the on-device draft beside a cloud result shows the on-device chip; ➕ waits for the shown
  word's engine. Q13: the error of a failed whole-image pass stays; `showMessage` cancels the pending lookup.
- Minor fixes: `PopupFonts.fetch` writes new file names and deletes the replaced ones after saving the list; `import`
  reports any failure; `EInkSizes.enlarge` chains a second enlargement onto the first; `AppUpdates.update` waits for a
  running check instead of doing nothing; `LookupPage.evaluate` drops a cancelled callback; the last-dictionary rule
  ignores dictionaries without files in both helpers (callers pass `hasFiles`).
- Checked on the emulator with rebuilt APKs carrying modified Jiten archives: records backfilled; a newer shipped
  archive updated Screenlate's copy; a user's import (newer revision) stayed through an older and then the original
  shipped archive; a bundled dictionary whose folder was deleted was reinstalled with its id, position and switches.
  A folder emptied except the engine's hidden `.hoshidicts_N` marker still counts as having files (not a real case).

### 2026-10-01 (settings resets, icon tooltips)

- Owner's request 23: a reset icon at the top right of Settings with a confirmation, and a short tooltip on a long
  press of every icon-only button. Answers are in the feedback plan's decision table ("Settings reset", "Dictionary
  reset", "Tooltips").
- `SettingsReset` removes DataStore keys by name (`SettingsKeys` maps names to pages). The global reset clears every
  page plus update announcements (switch and announced tag), the e-ink offer, the background tip and the
  notification-permission flag; dictionaries, bundled bookkeeping, migrations and the app language stay. Each settings
  page (Bubble, Lookup, Anki and audio, Popup, Appearance, Background work) has its own reset; About has none. The
  bubble reset shows a hidden bubble again and moves it to the default place. Appearance goes through
  `EInkSizes.restore`; Background stops the keep-alive service. Popup replaces the pending CSS save with the default
  first, and an empty CSS now removes the key; Anki rechecks the setup after its reset (the "note type is gone" card
  stayed before).
- `DictionaryReset` (Dictionaries page): cancels import jobs by tag and waits for running workers to leave their
  body, forgets the bundled installs, deletes everything (`DictionaryRepository.deleteAll`) and queues the bundled
  archives; the page shows a progress line meanwhile and the icon is disabled.
- Tooltips: `TooltipIconButton`/`WithTooltip`/`BackButton` in `ui/components/IconButtons.kt` on back, settings, ⓘ,
  delete, download, reset, the ➕ marker button and the audio source arrows. Not in the popup (owner).
- Checked on the emulator: every page reset, the global reset (only bundled and migration keys left), the
  dictionary reset (four bundled dictionaries in the default order; a running Jitendex download cancelled; no
  temporary files left), tooltips and the Russian texts. The test environment was restored afterwards from a copy
  taken before the tests (settings byte-identical, 20 dictionaries, the user's Jiten copy 26-12-01).

### 2026-10-01 (interrupted imports and resets)

- Owner's requests 24 and 25; answers are in the feedback plan's decision table ("Interrupted dictionary reset",
  "Interrupted import") and changelog.
- `DictionaryReset.phase` (DELETING, then INSTALLING until the queued bundled install finishes,
  `DictionaryImports.awaitFinished`): the Dictionaries page shows `IconButtonProgress` (a spinner with the tooltip
  "Resetting dictionaries…") instead of the reset icon for both phases, and the progress line only while deleting.
- A reset writes `dictionary_reset_pending` into the settings DataStore before it cancels or deletes anything and
  removes it once the bundled install is queued; `ScreenlateApplication` calls `resumeInterrupted()` at start, which
  runs the reset again while the flag is set. The key is bookkeeping: the settings resets keep it (`SettingsKeysTest`).
- Imports: WorkManager already reruns a job the process died in. Leftovers are now removed by the first import job of
  each process (`DictionaryImports.firstOfProcess`) instead of by the bundled install: unregistered directories,
  staging entries older than the process, and downloaded/copied archives older than the process that no unfinished
  job reads (jobs carry the tag `dictionary-import-archive:<file name>`; an unfinished job without it, from an older
  version, falls back to the old six-hour rule). `DictionaryRepository.cleanUp` runs under the registry lock.
  Rules are in `cleanUpLeftovers` (`StorageCleanUpTest`) and `archivesInUse` (`DictionaryImportsTest`).
- Checked on the emulator: the spinner through both phases, its tooltip, the icon back after the install; `kill -9`
  0.3 s after confirming a reset with 20 dictionaries (flag set, all 20 still registered) → after the automatic
  restart only the four bundled dictionaries in their shipped versions, the flag gone, nothing in staging or
  downloads; `kill -9` during a catalog download → the job reran about 25 s later and succeeded, and the partial
  archive of the killed process was removed by the next process's first import. The environment was restored from a
  copy taken before the tests (settings identical, 20 dictionaries, the user's Jiten copy 26-12-01).

### 2026-10-01 (import errors, cancel, retry limits)

- Owner's request 26 and `/code-review xhigh --fix` over 9ed170e..HEAD; answers in the feedback plan's decision
  table ("Interrupted import", "Interrupted dictionary reset", "Import and delete errors", "Cancel an import").
- Cancel per task: `DictionaryImports.cancel` stores the id in `dictionary_imports_cancelled` and cancels the job's
  body, which runs inside `CancellableRuns` (unit tested), not the WorkManager job: cancelling that would cancel every
  job appended after it in the unique queue. The worker returns success with `cancelled`, and `importTasks` hides
  such tasks. Downloads check for the cancel before each read, collection reads in their progress callback, and
  `DictionaryRepository.import` checks before it registers (the engine's own import cannot be stopped). A cancelled
  or given-up job deletes its copied archive and releases a kept URI permission (`discardInput`).
- Retry limits: a job with `runAttemptCount >= 2` (two earlier runs the process died in) ends with `interrupted`,
  shown as a failed task with its own message. The reset stores `dictionary_reset_attempts` (replacing
  `dictionary_reset_pending`, never released); `resumeInterrupted` reruns once, then sets
  `dictionary_reset_gave_up`: a one-time dialog on the start screen (`dictionary_reset_gave_up_told`) and a card on
  Dictionaries until ✕ or a successful reset. A reset that throws shows an error card and is not rerun.
- Delete errors (Dictionaries page and the home "missing dictionary" card) no longer crash the app; the page shows a
  card. Orphan directories are listed under the registry lock and deleted outside it (`orphanDirectories`,
  `importLeftovers`, `StorageCleanUpTest`); `leftoversRemoved` is set only once the cleanup ran.
- Checked on the emulator: Cancel on a queued task (ends without running) and on a running 202 MB download (stops at
  once, the next task starts, no partial archive, the cancelled set empties); `kill -9` twice during a download →
  "Import interrupted 2 times; not started again", the failed card, the queue goes on; `dictionary_reset_attempts=2`
  written into the settings → the start dialog once, "Open dictionaries" opens the page with the card, a reset
  clears it, ✕ clears it. Network throttling (`emu network speed`) did not slow the emulator's downloads. The
  environment was restored from a copy (20 dictionaries, settings identical to the baseline).
- Translations: the six new strings in all 14 languages; German uses "du" (also fixed in the older
  `home_bubble_stopped_hint`), and the device is named with each language's existing word.

### 2026-10-01 (translation audit)

- Owner's request 27. Completeness: every key of the four UI string modules in every locale, format arguments and
  plural categories match (`TranslationsTest`). Then every string of all 13 translations read against English; about 250 strings
  rewritten where they were literal, ambiguous or inconsistent. Conventions and shared terms:
  `notes/translations.md`.
- Bug found and fixed: four ⓘ texts written over several lines in the XML lost their paragraph breaks (aapt2 turns a
  raw line break into a space) in all 14 locales. They use `\n` now, and `TranslationsTest` fails on a raw line break.
- Typical fixes: the bubble's "dock" became the side or edge; "replaces the same ones" for backup dictionaries became
  "replaces its installed version"; text weight and letter thickness got distinct words where they were mixed; scan
  length one name everywhere; sentences without a subject (audio sources, cloud recognition pauses); fr and it
  typographic apostrophes and quotes; pt "app"/"celular"/"Baixar"; Turkish case suffixes after placeholders; ko
  spelling (껐다가); a garbled zh-Hant "檢檢查重複複"; zh-Hant 字典 unified to 詞典. English: the backup's lookup part
  says "kanji of the word", as the setting does.
- Build, unit tests and lint clean (lint's Typos warning on Turkish "ayrı ayrı" is correct Turkish). Checked on the
  emulator in Japanese: the app-text-only ⓘ shows its two paragraphs. App language set back to system.
- `/code-review xhigh --fix` of that commit: the popup's Japanese inflection names (20) and descriptions (70) in
  `dictionary/engine-hoshidicts` existed only in English and Russian, and `TranslationsTest` did not look at that
  module. Translated into the other 12 languages with each language's school terms for the conjugation bases;
  `TranslationsTest` now finds every string file of every module (checked: removing a locale's file fails it).
  Owner's remark: request 27 meant a side check whenever strings are added; a review checks the code first.

### 2026-10-01 (review of the import error handling, logs)

- `/code-review xhigh --fix` of ae3bf5b, 5 findings; owner answers in the plan's rows "Built-in install given up" and
  "Cancel the built-in install".
- The retry limit did not stop a bundled install that kills the app: every start queues it again. The given-up
  bundled job now pauses it (`BundledDictionaries.pauseUntilUpdate`, key `bundled_dictionaries_paused_for` holding the
  package's `lastUpdateTime`, so any update or reinstall ends it); the worker skips paused installs (repairs too).
  The task reports `paused`, and its card says so with "Try again" (`retryBundledInstall`: resume, prune finished
  tasks, queue the install). `BundledDictionaries.reset` clears the pause.
- Fixed: imports a reset cancelled (`WorkInfo.State.CANCELLED`) showed as failed until the running one stopped; they
  are hidden now. A failed remove on the start screen's missing files card said nothing; it shows the error under
  the list. The tasks flow rebuilt on every settings write; the cancelled set is `distinctUntilChanged`. A failed copy
  of a picked file deletes its partial copy. Kept by the owner: Cancel on the bundled task postpones it to the next
  start.
- Request 30, logs: tags `DictionaryImport` (worker: start with run number, done with titles and time, failures,
  cancels, WorkManager stops with the reason on API 31+, each bundled archive, download URL, size and time, file and
  collection sizes), `DictionaryImports` (queued, cancel, cancel all with its time, cleared tasks, copies of picked
  files), `DictionaryRepository` (engine import time, languages, registration with what it replaced, deletes,
  missing files, clean-up counts), `BundledDictionaries` (what is installed and why not, declines, repairs, pause,
  reset), `DictionaryReset` (runs, phases, times), `DictionaryRepair`, `DictionaryUpdates` (HTTP errors, found
  updates). Titles, file sizes and dictionary URLs only; no user text.
- Checked on the emulator: Jiten's files moved aside, the repair queued its reinstall, `kill -9` during it twice →
  "interrupted 2 times", "paused until the app is updated", the jobs queued by the restarts skipped; the card with
  "Try again" reinstalled Jiten in its place. A forced remove failure on the start screen showed its error line. The
  environment was restored: the test Jiten 26-12-01 imported again from `Download/jiten_user.zip`, the settings
  file written back byte for byte, every dictionary directory in place.

### 2026-10-01 (app colors, cloud session)

- Request 31 settled with the owner on a preview artifact ("Фиолетовая тема Screenlate", Material color utilities in
  the session scratchpad): the app uses its own violet scheme instead of the wallpaper's on Android 12+, standard
  contrast, with a pink accent. Row "App colors" in the feedback plan has every value.
- `ui/theme/Color.kt`: generated light and dark schemes (secondary containers deepened by hand); `ui/theme/Accent.kt`:
  `Accent` (fill, onFill, line) in `LocalAccent` and `AccentDefaults` for switches, checkboxes, radio buttons, sliders,
  segmented buttons, progress and the main button. All 32 control call sites in `app` use them; the overlay is not
  touched. `ScreenlateTheme(systemColors)` replaces `dynamicColor`; e-ink gets a black accent.
- New setting `theme_colors` (`AppColors`: SCREENLATE default, SYSTEM: the phone's colors, named so after the owner found "Wallpaper" unclear) in Appearance on Android 12+
  (`AppColorsSection`), reset with Appearance and backed up with the general settings; strings in all 14 languages
  ("Screenlate" untranslatable); `docs/usage.md`.
- Not checked on a device: every screen in light and dark, the Colors switch, e-ink, Android 11 (no Colors card).
  The decision row asks for app screenshots of light and dark for the owner.
- Renamed after the owner's remark: the option is "System" (the phone's colors), not "Wallpaper". CI of e78bc3d:
  https://github.com/v1p3rrr/screenlate/actions/runs/36898128223.

### 2026-10-01 (Wiktionary, updates over an installed version, translations; cloud session)

- Request 35: the catalog's three Wiktionary entries point at Hugging Face (`daxida/wty-release`, URLs with
  `?download=true` exactly as the archives' own `index.json` has them) and the wty-* titles; `CatalogEntry.formerTitles`
  keeps kty-* copies recognized. `DictionaryUpdates` follows an index whose `indexUrl` names another address once
  (`IndexMoves`, tested): the old kty indexes stay online with a frozen revision and point at the new ones. Old app
  versions ignore the new catalog field. Checked by download here: the indexes and archives load (ja-en 16 MB,
  ja-ru 0.7 MB, ja-ja 14 MB, revision 2026.09.20).
- Request 29, static check of v0.1.4 → HEAD: Room schema unchanged (version 1, no destructive fallback); no
  preference key removed or retyped (20 added); no stored enum value renamed or removed; the JSON-stored classes
  changed only by fields with defaults, and Anki/audio decoding already tolerates unknown values; one settings file.
  The one visible change is intended: an update shows the new colors, as `theme_colors` defaults to Screenlate (owner:
  keep it so). `StoredNamesTest` now pins every enum name settings store. Left for the emulator: installing the branch
  over v0.1.4 with changed settings.
- Translations: a script over every module's `values*/` (in the session scratchpad) found no missing or extra
  strings and no English string changed since v0.1.4, 22894ac, 3ce5fb2 or ae3bf5b with an unchanged translation;
  strings equal to English are real words there ("normal", "Popup", "System", "Notifications").

### 2026-10-01 (system bar icons, button labels; cloud session)

- Request 36: `enableEdgeToEdge()` in the activities follows the system's night mode, so a dark theme chosen in
  Appearance kept black status bar icons. `ScreenlateTheme` now calls `enableEdgeToEdge` with
  `SystemBarStyle.auto { dark }` for the app's theme (e-ink counts as light) through `LocalActivity`, in both
  activities; the navigation bar keeps the default scrims.
- Request 37: a label that wraps was left-aligned inside its button. All 42 full-width buttons whose content is one
  `Text` now center it (Home, Background work, Backup, Dictionaries, Search, About, Popup fonts, updates, Yomitan
  import, Anki, audio, OCR test); the Anki pickers (one line with an ellipsis) and dialog buttons are unchanged.
- Not seen on a device: the icons with the theme set against the system's (both ways), and the labels in Russian.

### 2026-10-01 (review of 1c95a1e..HEAD; cloud session)

- `/code-review --fix` over 1c95a1e..HEAD, only findings it was sure of: 3. Fixed: a bundled dictionary deleted while
  queued for repair came back at the next start (`markDeleted` now also drops the repair, `declineDeleted`, tested);
  an update task never showed its ring on the catalog card, since updates are named after the installed dictionary
  (`catalogItems` now matches both titles; the test used one name for everything and could not catch it). Open, for
  the owner's wording: the Appearance and full reset dialogs and the backup's General hint do not mention the new
  Colors setting, which both resets clear and the backup keeps (strings in 14 languages).
- Doubtful, not reported as findings: a race between a dictionary reset and the repair at start; a system stop of an
  import job counted as the app dying.
- CI on the branch (build, every module's unit tests, `:build-logic:convention:test`, lint, page tests): passed on
  5e5b54a (run 36898861756) and edf4697 (run 36900910601, which includes 2f7744b and 0296da1); 0abb074 (run
  36902706961) too. The instrumented tests (`connectedDebugAndroidTest`, emulator in CI) run only on release tags or by
  hand (`instrumented.yml`); passed on this branch (run 36903149349, 1530e0b) and on the tag v0.2.0 (run
  36906907984).

### 2026-10-01 (release v0.2.0; cloud session)

- Owner's command: merge `claude/elegant-allen-xmu3fx` into main and release; version v0.2.0 (owner). Hand-written
  notes in `.github/release-notes/v0.2.0.md` (main changes, fixes in general words). README features updated for
  the important additions: per-dictionary definition copying, copying text with the bubble, own colors and text
  weight, the start screen's help when the phone stops the bubble.
- The instrumented tests of the branch (run 36903149349) passed after the merge, those of the tag too; the owner
  pushed the tag v0.2.0 (the cloud proxy refused tag pushes) and the Release workflow published it (run
  36906908091). The branch's UI was not seen on a device. Check the release on the phone: colors in light and dark, status bar icons, button labels,
  Wiktionary in the catalog.

### 2026-10-01 (after v0.2.0: screen changes, filled buttons; cloud session)

- Request 38: the nav host cross-faded screens for 700 ms. Both screens were half transparent, so the window's light
  background showed through (a white flash in the dark theme) and the old screen stayed visible over the new one;
  `fromResumed` also ignored taps until the fade ended, which felt like a delay. Screens now switch at once
  (`EnterTransition.None`/`ExitTransition.None`, pop too); e-ink already did.
- Request 39: every filled `Button` takes the pink accent (`AccentDefaults.buttonColors()`), 15 more besides the
  home screen's search button (Yomitan import, Backup, Anki, Background work, updates, Dictionaries, home, e-ink offer,
  OCR test). Outlined and text buttons stay violet. Decision row "App colors" updated.
- Not seen on a device.
- Request 40 (the "other screen with a slider" when opening Anki and audio): not the fade. Until AnkiDroid answered
  (`availability == null`), the Anki screen showed only `AudioSettingsSection` (sources, test, volume slider); the
  note settings then appeared above and pushed it down, on every opening since each opening gets a new view model.
  It now shows a spinner until then. Same class, fixed too: `BubbleSettingsViewModel.settings` started from
  `OverlaySettings()` defaults (switches flipping, recognition sections showing then vanishing for app-text-only),
  now null until read; the bubble screen and the keep-alive switch on Background work wait for it. Left: Appearance's
  Colors segment and e-ink switch start from their defaults for a frame (no layout change).
- Release v0.2.1 (owner's command): notes in `.github/release-notes/v0.2.1.md`.

### 2026-10-01 (stable first frames; cloud session)

- Request 41: screens kept changing a moment after opening while they waited for a read or a check. Common cause:
  every view model started from defaults or null and the DataStore answered a frame or more later. Now
  `SettingsModule` provides a `SnapshotDataStore` (the settings as last read, kept from the first read on, writes
  unchanged) and every settings repository has `cachedSettings`/`cachedAppearance`/`cachedThemeMode`/
  `cachedAppColors`/`cachedEInk`/`cachedBackgroundTipSeen` (`DataStore.cached`); the view models of Bubble,
  Lookup, Popup, audio, updates, Appearance colors and e-ink, the background tip, the search page theme, the home
  bubble button and the Settings list's Anki summary start from them. `SettingsSnapshotTest` covers it.
- Outside the settings, last answers kept for the process: `AnkiConnectionCache` (the Anki screen opens from it, or
  the first time from the saved setup laid out as if AnkiDroid answered, and is `pending` until AnkiDroid answers:
  taps blocked at once, dimmed only after 300 ms), `DictionariesStateCache` (the Dictionaries screen; the style and
  file checks, which load the engine, no longer hold the list back), `DictionaryRepository.cachedDictionaries`
  (Settings list counts, About attributions), the launcher apps of the bubble settings, NOTICE, and `PopupTypefaces`
  (font list, preview, the missing-font check; also fixes "To revisit" item 5, the system font read on every slider
  move).
- Left as they are: the start screen's problem cards still appear after their checks on a cold start (they are news,
  and a stale card would be wrong); the first opening of a screen after the process started may still start
  from defaults if the settings were never read yet (the splash screen reads them first, so in practice they are).
- Not seen on a device.
- CI run 36911017154 green on bec507b; main fast-forwarded to it for v0.2.1. The git proxy refused the tag push
  again, so the owner pushes `v0.2.1` on bec507b; the instrumented tests run on that tag.

### 2026-10-01 (audio sources on mobile data; cloud session)

- The owner pushed `v0.2.1` on bec507b.
- Request 42: almost no audio found. Two causes. (1) The owner's Yomitan audio server was a "Custom URL" source, but
  it answers `audioSourceList` JSON; as "Custom URL (JSON)" it works. A Custom URL answering a list now fails its
  test with `AudioError.Kind.SOURCE_LIST` ("returns an audio source list… choose Custom URL (JSON)", 14 locales),
  and `test()` downloads a URL source's clip instead of only building its URL. (2) On mobile data only, the three
  default sources time out (Jisho at OVH, JapanesePod101 behind CloudFront; see `ai/notes/audio-sources.md`).
- `AudioFinder` now: every source asked at once (`find`, `candidates`), the highest with a clip wins and the lower
  ones are cancelled (an OkHttp call is cancelled with its coroutine); each source has a 5 s budget shared by its
  requests (`Call.timeout()`); a new connection per request (`ConnectionPool(0, …)`); found clips (`downloads`) and
  per-word answers (`clipCache`) kept for 1 minute (owner), expired entries pruned. Cancelled requests are not
  counted as source failures.
- Tests: 8 new `AudioFinderTest` cases (timeout skip, priority, cancellation, both caches with a fake clock, one
  connection per request via `exchangeIndex`, the list answer, the URL test download). Run with the 21 other audio
  tests in a JVM harness in the scratchpad (core/anki audio + core/common language sources, stubs for `Log`,
  `Context`, `@ApplicationContext`): all pass; the cancellation and connection tests fail with those fixes removed.
- Not seen on a device; whether a fresh connection gets JapanesePod101 through on mobile data is for the owner to see.
- CI run 36919275787 green on 211d0f9 (branch only; not merged, waits for the owner's release command).

### 2026-10-02 (checks of the cloud work; local session)

- Merged into main: the cloud branch with request 42 (fast-forward to 211d0f9 after a green CI run), later its two
  note commits of request 43. The branch `claude/elegant-allen-xmu3fx` stays on GitHub.
- The open review items are settled (list "To revisit" above): the reset dialogs, the backup's General hint and the
  Appearance row name the colors (14 languages); the Japanese markup moved to `definition-ja.js`; stops by the system
  no longer count as deaths of the app; a bundled update replaces the last imported of two bundled copies.
- Request 29 on the emulator: v0.1.0 with changed settings, updated with a release build of 72f47d0: every setting
  kept, KANJIDIC added, the old Jiten kept as the user's copy.
- Seen on the emulator: the colors in Dark, Light (against the system's night mode) and System on Home, Settings,
  Appearance and Dictionaries; the status bar icons follow the app's theme both ways; Home, Settings, Dictionaries
  and Backup in Russian with wrapped labels centered and pink filled buttons (screenshots sent to the owner). Audio:
  a Custom URL answering a source list shows the "Custom URL (JSON)" hint, a JSON source (mock on port 5077) plays,
  JapanesePod101 and LanguagePod101 find clips on Wi-Fi.
- Wiktionary: handmade archives titled kty-ja-ru and kty-ja-ja with the old index URLs and revision 2025.01.01 show
  their catalog cards as installed; "Check for updates" follows the frozen kty indexes to wty (2026.09.20); the update
  replaces the copy under the same id; during the kty-ja-ja update (13 MB) the Wiktionary (ja–ja) card shows the ring
  with ✕ and "Downloading". The test copies were deleted afterwards (20 dictionaries again).
- Request 44 (found in this check): the catalog's JMdict card offered a download although an old "JMdict" was
  installed (revision JMdict1, no update address, from the owner's Yomitan collection). Owner: replace it. Now
  `CatalogEntry.oldTitles` (JMdict, JMdict (English), Jitendex, KANJIDIC (English); matched whole or with " [")
  recognizes old builds, and any recognized copy that cannot update itself, while no copy of its entry can, is
  outdated (`outdatedCopy`, `outdatedCopies`): its card shows an update icon and a line, "Check for updates" lists it
  ("JMdict1 → JMdict.2026-10-01"), and updating replaces it in place. Every catalog entry with an index was checked:
  their archives carry the address, so catalog downloads are never outdated. Seen on the emulator (card and update
  list; the owner's old JMdict (Russian), revision jmdict4, is listed too); the replacement itself was not run there,
  it takes the update path checked with kty-ja-ru. Old app versions ignore the new catalog field.
- Not checked: e-ink with the new colors, the Anki screen's first frame.
- Grey ➕ during a slow cloud scan (Wi-Fi off, `adb emu network speed gprs`): with the ML Kit draft shown and the
  cloud scan pending, the ➕ is grey and a tap shows "Wait for the final text, until the spinner is gone."; when the
  cloud scan times out (about 15 s) the ➕ turns active and ⚠ appears. A broken Anki setup (a deck or note type
  missing in AnkiDroid) takes priority over this hint, as intended. On the emulator, release and debug builds are both
  installed: Anki choices made in one do not reach the other.
- Request 45: the switch "Show the recognized text above the entries" moved from Bubble to Popup settings, one card
  "Popup elements" with definition copying at the top of the page (owner's choice). The key stays
  `overlay_show_source_text`; the Popup reset and the backup's Popup section take it. Seen on the emulator.
- The branch `claude/elegant-allen-xmu3fx` was deleted on GitHub (fully merged).
- Owner, 2026-10-02: audio on mobile data now works more or less.

### 2026-10-09 (top and bottom dock, popup auto-hide)

- Request 49: "Top and bottom edges" in the Bubble settings (off by default) adds Top and Bottom to the dock side;
  a bubble dropped at those edges docks there (`DockPlacement.edgeAt`), moves along them and is pulled out away from
  them. The top and bottom windows hold only the visible cap, which hangs below the status bar and the top gesture
  strip or stands above the navigation bar and the Home strip, and rises above an open keyboard
  (`TYPE_WINDOWS_CHANGED` plus `currentWindowMetrics`; overlays get no insets dispatch). Turning the switch off moves
  a top or bottom dock to the nearer side. In fullscreen apps the very edge does not work at the top and bottom (the
  system takes the pull), so those docks keep the same line; question D1 in the plan. Details in
  `notes/overlay-system-ui.md`.
- A touch the system cancels (an edge swipe it takes) no longer docks or drops the bubble at the cancel's position:
  a pulled-out bubble goes back to its dock, a moved dock back to its place.
- Requests 50 and 51: an "Auto-hide" card on the Popup page with "After adding to Anki" and "When the aim leaves
  the word" (both off by default).
- Fixed: a popup closed with ✕ (or after ➕) reopened when a later OCR result or band arrived under the unmoved aim.
- Checked on the emulator: top and bottom docks with bars shown and in both fullscreen behaviors, moving along the
  edge, pulling out, the keyboard lift, both auto-hide switches (the note went to the emulator's local AnkiDroid
  collection; the Screenlate Test note type and deck had to be chosen again there), ✕ then a nudge, the Bubble page
  in Spanish with four segments.
- Open for the owner: D1 (fullscreen edge at the top and bottom).

### 2026-10-09 (sentence translation)

- Request 46 is built: module `core:translate` (Bing, Google, Edge in the user's order, the next one after a failure
  or 3 s, shared requests and a 10-minute cache; errors by kind, a separate one for certificate or TLS failures), the
  translate button in the popup header (or the first entry's buttons) with a block under the header and the service
  chip, a "Translation" settings page after Popup (both switches, the services with drag reorder, the target language
  with search and favorites, a test of every enabled service), the switches repeated in Popup elements and the Anki
  settings, `{sentence-translation}` for notes (the popup's translation, or a new one waited for up to 5 s), reset and
  backup sections, 14 locales, docs.
- Requests 52 and 53 (owner, the same day): a copy button at the right of the translation block (sentence and
  translation on two lines), and the Material "translate" SVG instead of 文A as text, the size of the other header
  icons.
- Owner answers: Senren's SentenceTranslation (sentenceEng in older versions) gets `{sentence-translation}` in the
  suggested templates; the test waits 15 s; the button stays hidden on messages and link views; the language notes
  stay in the settings.
- Fixed on the way: a scan result arriving after the translate tap re-rendered the popup and dropped the translation
  (now kept while the popup stays open with the same word and sentence); the language dialog keeps its height and
  scrolls to the top when the search changes.
- Checked on the emulator: the settings page, the test (Google answers; Bing and Edge fail on the emulator's lagging
  clock with the new certificate message), the language dialog with search and a favorite, drag reorder, the
  Popup elements and Anki switches, the popup button, block, copy (pasted into search) and the late cloud result,
  a note with the translation in the local Screenlate Test deck. The emulator's Meaning template is back to
  `{glossary}`, its header switch back on.
- Open for the owner: D1 (fullscreen edge at the top and bottom). A code review of this work follows on the owner's
  command; no release.

### 2026-10-09 (review of the dock and translation work)

- Owner's command `/code-review xhigh --fix` over the changes of 2026-10-08 and 2026-10-09: 11 findings, 10 fixed,
  listed in the plan's section "Code review: dock and translation". The skipped one: unit tests for the overlay's
  `SentenceTranslation` (the overlay module has no Android test setup).
- Request 56, translation part: every translation failure is logged with its kind and a detail without text (an
  unexpected answer's shape, a missing part of Bing's token page, a refused token's status); a certificate not valid
  at the device's date is its own kind, with a text asking to check the date and time, in 14 locales.
- Request 55 built: presets for Kiku, JP Mining Note, Kaishi 1.5k and the Basic Mining Deck (besides Senren and
  Lapis) and more aliases for other note types (`NoteTypePresets`, `FieldTemplate.ALIASES`), with unit tests; not
  checked in the app on the emulator (the settings screen only calls `FieldTemplate.guess`).
- Checked on the emulator: pulling the bubble out of the top and bottom docks without a jump, the settings test's
  date message for Bing and Edge (the emulator's clock lags), the popup translation through Google after Bing's
  timeout. Lint, unit tests and page tests pass. No release.
- D1 answered (request 57) and built: 40% of a docked bubble shows wherever nothing takes a touch at the edge; in
  fullscreen apps the top and bottom docks go to the very edge and show enough for a third of the disc past the
  system's gesture strip (at least 60%), or keep the line when the strip is too wide; a shown bar (also a side
  navigation bar in landscape) keeps the dock past it. Checked on the emulator in portrait; landscape and three-button
  navigation not checked.

### 2026-10-09 (accessibility disclosure, tile)

- Request 48: before the accessibility settings open, a dialog says what the service reads (a screenshot on a tap or
  pull, app text when on, the app in front, the keyboard and bars) and where it goes (cloud recognition unless the
  engines are set to the device, the online translator for the translation button and note translations, audio sources, AnkiDroid).
  "Agree" stores `accessibility_agreed` and opens the settings; later taps open them at once. The flag is cleared by
  the full settings reset only and is not backed up (owner). About → "What the service reads and sends" shows the
  same text with Close. All three home buttons that open the settings go through it. 14 locales; the Russian text says
  "плавающая кнопка" and keeps a dry tone (owner).
- Request 58: `BubbleTileSettingsActivity` answers `QS_TILE_PREFERENCES`, so holding the tile brings the app's task to
  the front instead of the app's page in the phone's settings.
- Checked on the emulator: the dialog, "Not now", "Agree" and the direct open afterwards, About's dialog, and a real
  hold on the tile. Unit tests pass (the reset and backup key lists include the new key).

### 2026-10-09 (code review since 0c23e9f)

- `/code-review xhigh --fix` over 0c23e9f..HEAD, 8 findings, all fixed (list in the plan): the dialog no longer says
  the screenshot goes to the cloud with App text only, and says it stays in memory until the bubble docks again (not
  "while the popup is open"), all 14 locales; the dock no longer redraws the bubble on every window change; the tile and
  the bubble menu open the app through `OverlayIntents.openApp`; stale KDoc; `AccessibilityAgreedTest`.
- Checked on the emulator: the docked bubble keeps its resting transparency, holding the tile opens the app. Unit tests
  pass.
- The three JVM crash logs committed with the accessibility dialog are gone from the public history: the owner ran
  `git filter-branch` over 38856bf..HEAD and force-pushed (the rewrite was blocked for the agent). Commits after
  38856bf got new hashes (the dialog is eb73ca3, the review fixes 3204235); other clones must reset to origin/main.

### 2026-10-09 (release v0.2.2)

- Owner: "можешь релизить"; version v0.2.2 (asked: v0.3.0 or v0.2.2). Notes in `.github/release-notes/v0.2.2.md`
  list the features since v0.2.1 by area; bug fixes are one sentence (owner). Tagged and pushed by the agent; the
  release workflow builds and publishes.

### 2026-10-09 (more languages: research)

- The release's instrumented run (37934423870) passed.
- Owner: list the tasks left and start phase 8. Research written to `notes/languages.md` (Yomitan's language
  descriptors, transforms and form-of entries, Wiktionary dictionaries and sizes, what hoshidicts and the app fix to
  Japanese, ML Kit scripts); the phase's plan `plans/2026-10-09-more-languages.md` holds the general topics the owner
  answers first. No code changed.

### 2026-10-09 (more languages: English and Chinese experiment)

- Owner's questions (is hoshidicts Japanese-only; would the fix be a built-in library in another language) answered
  and recorded as request 8. Experiment in the branch `experiment/languages` (commit 0732dea, local only): Yomitan's
  language code in QuickJS-ng makes the deinflection candidates, hoshidicts answers exact queries, form-of entries are
  followed natively. English and Chinese work in the popup on the emulator with wty dictionaries. Numbers, design and
  findings in `notes/languages.md` ("Experiment"); the plan's "To find out" has the status.
- Owner: also try a language without Yomitan transforms (request 9). Russian done in the same branch (89f9073,
  local only): lookups work through wty ru→en form-of entries in the popup; the form-of rows take 231 of the
  dictionary's 273 MB on disk. Licenses and gloss-language coverage per language are in the notes; the owner
  asked for at least English, preferably Russian glosses (request 10). Korean started (acf21f1). The branch
  `experiment/languages` is pushed. Continue from the plan's "Handoff" section.
- Owner: priority languages by popularity among learners (request 11); the decision table's order of languages
  is revised: en, zh, ko; then es, fr, de, it, pt; then ru, pl, tr, vi; then the rest. Session paused here.

### 2026-10-10 (languages: stage A, English, two reviews; languages/main)

- Built A1 to A14 and English (commits from 928c3b3 to 3519c04 on `languages/main`): language profiles and the active
  language in scans and search, settings per language, the second catalog format and dictionaries per language,
  turning languages on and off from the start screen with the download screen, switching from the bubble's hold
  menu, transcriptions and rule chains next to the word, audio regions, the transcription marker in Anki, the OCR
  recognizer per script and the model store, the wordfreq builder, sentence rules for spaced languages, docs and
  NOTICE. The plan's changelog has the per-step details.
- Checked on the emulator: English turned on from the download screen, lookups with forms and phrases, settings
  kept apart from Japanese, switching from the home screen and the bubble, turning off with and without the files,
  Anki with the hidden default deck. Unit, page, Python, catalog and engine instrumented tests pass.
- Review run 1 (xhigh, fixed in f87d87c): the sort dictionary is now one per language and ignores a disabled or
  missing one; the setup screen's confirm runs once (a second tap or a rotation no longer queues the downloads
  twice) and closes after the notification question; a dictionary without a source language keeps its form-of rows
  in the term banks (Japanese lookups read them there); stacked KDoc merged; a helper moved into its test.
- Review run 2 (xhigh, fixed in 78052bb): deleting a language's files now also cancels updates of its dictionaries
  (they carry the installed title, not the catalog's), from the turn-off dialog and from the Dictionaries page;
  checked on the emulator (queued English downloads, English off with its files: one queued download cancelled,
  nothing came back). Skipped: the block of turned-off languages leaves OCR models out (no downloadable model before
  stage D; recorded there in the plan); navigation callbacks of the first run and "Add a language" run in the view
  model and are lost if the activity is recreated within the ~100 ms check (a second tap recovers).
- Emulator state: Japanese and English on, English active with wty-en-ru and wty-en-ipa, English Anki configured.
  The 2.7 GB copy in the emulator's Download folder was deleted (the same files are in `testdata/dictionaries/`).
  A full `connectedDebugAndroidTest` uninstalls the debug app; run the engine package alone to keep it.

### 2026-10-10 (bubble pull-out glide; owner's first test)

- The owner installed the CI debug build 0.2.2-32cd384 and found no languages: that build is main, which has only the
  plan notes; the language code is on `languages/main`, which CI does not build on push. A manual CI run on
  `languages/main` gives its APK.
- Owner: pulling the bubble out of the dock, the aim follows the finger but the bubble stays at the edge, spinning,
  for about half a second, then flies to the finger (new in v0.2.2). Cause: the window manager's move animation for a
  window that moves and changes size at once; since v0.2.2 the dock's window holds only the visible part. Fixed by
  `setCanPlayMoveAnimation(false)` on every overlay window (API 34+); checked on the emulator with a trace (no
  animation on `android.anim.lf` any more, 405 ms before) and a recording. Details and the Android 11-13 gap in
  `ai/notes/overlay-system-ui.md`. The fix is on main and `languages/main`.
- Owner: was it like this on Android 11-13 before, and fix it at the root, with tests. Before v0.2.2 no version
  glided (the dock window was the whole disc, so a pull-out only moved it). Root fix for every version:
  `BubbleWindowMover` never changes the bubble window's size and position in one update (grow in place, move, shrink;
  the next step is posted after the traversal), and `BubbleView` draws the disc at an explicit place clipped to the
  part that shows. Unit tests (`BubbleWindowMoverTest`) check the rule for every pair of dock and free frames and a
  whole gesture. Checked on a fresh API 30 emulator: the old build glides (420 ms on `android.anim.lf`), the new one
  has no frames there for a pull-out or a drop from one dock into another; pulled out, at the edge, docked left, top
  and bottom look right.
- Owner: can 0.2.2 be re-released as a hotfix? No: a rebuilt 0.2.2 has the same version code (202), and the app's
  update check (`Releases.isNewer`) offers only a higher one, so users who updated would never get it. The fix ships
  as v0.2.3 from main (main = 0.2.2 + the bubble fix), on the owner's command.
- Owner (2026-10-11): release after checking the fix on the phone, as v0.2.3, with notes that name the bubble fix
  (one sentence). A flaky build-logic test (`DownloadCacheTest`: zip entries carried the current time, so two
  "equal" archives differed across a clock tick) failed a CI run; fixed on both branches.
- Owner checked the fix on the phone (languages debug build c45edd8) and asked to release: v0.2.3 is out, all APKs
  and the notes in place. The owner renamed `CLAUDE.md` to `AGENTS.md` (Claude Code reads it when there is no
  `CLAUDE.md`); committed on both branches.
- The AVD `Screenlate_API30` is locked by a qemu process that cannot be killed (PID 70992 this session); a fresh AVD
  `Screenlate_API30_glide` (pixel_4, google_apis x86) replaced it for this check. A reboot of the PC frees the lock.

## Cloud session 2026-10-29

Five backlog tasks, done in a claude.ai cloud session (no Android SDK, no emulator, no `testdata/`) from
`languages/main` `772bbad7`. Branches for the coordinating session to review, build and merge:

- `cloud/backlog-2026-10-29` (tasks 1-4, tip: the commit that adds this section);
- `cloud/rtl-strings-2026-10-29` (task 5, cut from task 4's tip `c028ebed`, tip `e0251129`); it waits for the emulator
  check of the mirrored screens.

Per task:

1. Smaller language bundles: the descriptors of `own-transforms.js` built by calls are wrapped in pure IIFEs, so 16
   bundles lost 21-28 KB each (412 KB in all, sizes in the commit message); `build.mjs` fails when either file of
   the app's own leaves code in a bundle that imports nothing from it. The old and new bundles give the same
   candidates for every quoted text of `glue.test.mjs` (76,160 calls); the inflection generator writes the same files.
2. Converter data: FreeDict definitions over 120 characters follow the translations; it-ru loses "( approfondimento)"
   and the same links "( tassonomia)", "( citazioni)"; OpenRussian drops "gapirish" through `STRAY_WORDS`;
   Vietnamese `Central` alone reads Central Vietnam (`LanguageSupport.formTagNames`, 14 locales). To rebuild: the
   FreeDict conversions the owner keeps and OpenRussian ru-en (ru-de and wty need nothing). wty's tag table gives
   "Central" a Brazilian flag chip on 294 vi-en definitions (question 88).
3. Candidate interface languages: ranked list in `notes/translations.md` ("Candidate interface languages"):
   Indonesian, Thai, Ukrainian first, then Arabic and Persian (strings done), Hindi, Bengali, Uzbek, Urdu, Hebrew.
4. Interface translation check: 579 changes over the 13 translations, one commit per locale, plus the English fix
   (two popup messages pointed to the Bubble settings for Engines and App text only, now on Text recognition; "1
   dictionaries", "1 audio sources"; "auto-play") carried into every locale. Terms per locale in
   `notes/translations.md` ("Shared terms per locale"). Reviewed per locale by subagents against the conventions
   note; every proposal read before it was applied.
5. Right-to-left strings: `values-ar`, `values-fa`, `values-iw` for all 31 string files (2,014 strings and 13
   plurals each); the language settings read a hand-written `res/xml/locales_config.xml` without them
   (`generateLocaleConfig` off, `android:localeConfig` in the manifest), kept in step by `TranslationsTest`
   (`unlisted`). A phone set to one of the three already shows it, so the branch stays unmerged until the check.

Tests run here: `node --test` glue and mutation exceptions 124 pass (1 skipped without `YOMITAN`; 117 of 117 with
it), page tests 146 pass, `python -m pytest -q scripts` 67 pass, catalog generator 11 pass. Without an SDK, Gradle did
not run (no `lintDebug`, no `testDebugUnitTest`): plain JVM tests were compiled with kotlinc 2.2.20 against stub
`android` classes and pass: `TranslationsTest` (both branches), `FormOfTagsTest` 19, the `core:common` language tests
417 of 419 (the Thai and Khmer "without the phone's ICU" cases fail only because the run supplies ICU through a
shim). Not compiled: `HoshidictsEngine.kt` (one changed call). The coordinating session builds and tests locally.

Open for the owner: questions 88-92 of `plans/2026-10-10-languages-implementation.md` (the vi Brazilian-flag chip,
Vietnamese North/South, FreeDict's length rule, Russian «карточка», French «Recherche»), and 93-94 on the
right-to-left branch (Arabic form tags named as other languages' categories, arrows in right-to-left menu paths).

## Cloud session 2026-10-29, group 6

Research only, in a claude.ai cloud session (no SDK, no emulator, no `testdata/`), from `languages/main` `23448dd3` on
`cloud/group-6-research-2026-10-29`, for the coordinating session to review and merge. The group 6 plan
(`plans/2026-10-20-group-6-research.md`) has a new section "Recheck against languages/main", recheck notes on its 26
questions and new deferred questions 27-30; `notes/languages.md` ("Group 6 research", recheck) has the facts a later
session needs; the folded-marks plan's question 1 points to the new numbers. Nothing of the app changed.

- What changed for group 6: the fold settles questions 9 and 11 (Icelandic and Afrikaans without marks) and the bubble
  glyph row question 19 (C, G, Í, A, Т, Б, सं; codes ТТ, БА in Cyrillic); group 4e's Turkic engine, 5a's fallback, 5d's
  import cleanup and `misreadSpellings`, region flags and the font catalog's letter check are built, so 6a-6d need
  less new code. Tatar is in wty since 2026.10.22 (tt-ru 11,817 words; tt-tr is Latin-script, question 29).
- Measured: the fold's extra results (Galician 26.0% of running text typed, Catalan 18.7%, Icelandic 9.6%, Afrikaans
  8.4%, past the provisional threshold; Tatar and Bashkir under it), lookup coverage on today's dictionaries (Catalan
  96.1% of the top 5,000, Galician 74.9% and 93.1% with the Spanish fallback, Icelandic 84.4%, Afrikaans 46.6% and
  71.1% with Dutch), and Tatar and Bashkir with scratch ending tables in the built engine (83.1% and 75.0% of tokens,
  37 and 38 of 40 samples right; three engine limits found).
- Found: wty's Russian-edition Turkic tables tag the genitive "possessive" and lose some cases, in Kyrgyz (built) as
  well (question 30); the fold's tables lack Җ җ (a plain fix with Tatar).
- The owner's answers (2026-10-29, in the plan): 27 with a rule of the owner's own (beside a word's own entry, verb-ending
  results shown, noun-ending results only where the noun can take that ending; the agent's reading is to be
  confirmed at implementation); 29 (a), tt-tr left out of the catalog.
- For the main session, at the owner's word: question 28 (the fold's extra results in ca, gl, is, af) is yours to
  settle, together with question 1 of `plans/2026-10-29-folded-marks-and-flags.md`; question 30 (Russian Wiktionary's
  Turkic form tags in tt-ru, ba-ru and the shipped ky-ru; a report to wty would be an outward-facing step) goes into
  the questions deferred for later, not to be asked soon. Questions 10 and 21 still wait for the emulator run.
- Added at the owner's word: `scripts/yomitan-language/drafts/group-6-turkic.patch` with its README (draft Tatar and
  Bashkir tables and two engine changes for block 6c; not built, the bundles are unchanged) and the measuring tools
  `scripts/yomitan-language/tools/freq_list.py`, `fold_noise.py`, `coverage.mjs` (checked here: they give the
  plan's numbers again).
- For a local session: recognition on the emulator (ML Kit, Tesseract, cloud, Paddle on the research screens), voices,
  the Vedic signs in the fonts, Gboard's Tatar and Bashkir layouts, index growth on real imports, and the audio counts
  (Commons rate-limited the cloud session); the list is in the plan ("For the emulator session").

## Phone verification resumed (2026-11-04, request 85)

- Phone now connects. A sandboxed ADB invocation saw a v39 server conflict; the authorized full-access v41 client
  starts and sees the phone. Use an explicit serial while local emulator attempts exist.
- LanguageLookupTest passes all 53 cases on the phone: new pronouns, suffix consonants, Marathi irregular stems,
  the three forms-only headword filters and Kazakh-only form priority, plus earlier native regressions.
- Two incomplete test fixtures corrected: Hungarian megad cannot remove a prefix to the too-short ad, so use the
  existing valid megtartottam → tartottam → tart pattern; Telugu needs the dictionary's పట్లు → పట్టు form row to
  reproduce the old false reading. No engine/filter change was needed for either fixture.
- JVM checks and dictionary lints pass. Only the isolated engine test package was installed; the owner's app and
  Anki collection are unchanged.

## PaddleOCR device verification completed (2026-11-04)

- The real MNN/Android pipeline revealed geometry differences the axis-aligned host replay could not catch.
  Paragraph text size now uses median character height; vertical spacing uses row centres and text heights rather
  than overlapping axis-aligned crop edges. The size ratio allows the measured crop padding variation.
- Fragment comparison uses the larger fragment's baseline and repeats merging until stable. This joins the dark
  page's short word between two longer pieces without widening the allowed raw gap. New unit cases cover actual
  oriented regions, input-order symmetry, stable repeated combination and tilted/padded paragraph rows.
- Opt-in PaddlePageRegressionTest passes on the phone, through real bitmap processing and MNN: both generated
  Russian light/dark pages have 18 content rows in six paragraphs and exactly the 537 normalized truth characters
  (SHA-256 equality). The final test uses the app's four CPU threads; a two-thread run also passed.
- All 215 OCR JVM tests, lint, test APK and full debug assembly pass. The 44 host controls / 38 unique screenshots
  still give 18 improvements, 26 equal, no loss (1,337 → 495 errors). No temporary debug probes remain.
- The owner's app was not replaced; these were isolated engine and OCR test packages. Main app UI checks, including
  the photo-loading animation and frequency catalog import, stay separate from the completed native regressions.

## Remaining verification inventory (2026-11-04, owner's status question)

Current implementation block has passed its automated checks and real-device native regressions (53 language tests,
full MNN replay of two Russian pages with exact normalized text). Do not treat the old unrun-native lists as current.
The installed owner app is still the earlier minified build; only isolated test APKs were used in this session.

Current UI follow-ups: CAM59 photo-recognition spinner; DIC54 words.hk catalog download/import and five ranks;
DIC51/52 real Tamil/Telugu forms imports and LNG48 Home attention states; remaining LNG47 first-run/disabled-language/
flag-picker views; OCR59 actual popup hit/highlight/sentence smoke check after the completed pipeline replay.
These can run on an emulator. A small representative Uzbek-audio playback smoke is optional after HTTP tests and
live Commons checks, not a blocker requiring another full audio regression.

Physical-only acceptance: camera sharpness/focus/flash/capture delay and repeated-capture memory/drag on hardware;
phone gallery picker/share integration; final-build overlay/keyboard/insets, background service and latency/memory
baselines. Hardware-camera checks need the owner's physical assistance. Existing popup/search delay fixes were
already tested on the phone on 2026-11-03; only a final-build performance smoke remains.

Three separate unfixed defects: first-start English language names under Russian UI; false Home stopped-service
card after quick rebind; empty AnkiDroid browser with a retained deck/task filter. The Anki loop needs an emulator
or isolated test collection and must never use the owner's collection. No faithful failing Android loop is recorded
for the first two yet. The phone is available; emulator launch still exits with 0x40000015, including with
-crash-report-mode never. Most UI checks do not inherently require a phone, but emulator execution is unavailable now.

Further development/release work remains as the 2026-11-02 audit records: stable hosting of converted dictionaries;
private-archive catch-up and duplicate inventory; five waiting Paddle models (publish only on the owner's chosen
date); unbuilt dictionaries including Mueller/OpenRussian morphology; final release/R8/upgrade/backup regression;
test-model coverage for all 62 source languages; per-locale translation review and RTL catalog/font descriptions;
full module review; groups 6/5f, beta/update packaging, network/offline audit, local audio and deferred features.
These are not all phone checks and were not started as part of the current native-verification block.

## UI defects and remaining acceptance resumed (2026-11-04)

Owner request 87: finish the three reported bugs in order, then the remaining UI checks; the phone is connected.
Use a separate verification application and test package, keep an inventory of created artifacts, and remove those
packages/files at the end. Owner app/collection data stays untouched. Start with a stale process-default locale
versus Russian activity resources on a first activity launch. A guarded StartupLocaleTest is being prepared;
it runs only against com.vpr.screenlate.verification. No production locale change applied before reproduction.

- First defect fixed: MainActivity follows its resource configuration after super.onCreate and before UI/view-model
  composition. StartupLocaleTest reproduces the stale English default at onActivityPreCreated, observes the initial
  language name at onActivityPostCreated, and requires Russian resources. It failed with Cantonese before the fix
  and passes with Кантонский afterward on the phone. The earlier pre-launch-only simulation was green because the
  Android framework refreshed the default before onCreate; keep the callback seam. Isolated app/test builds and
  app lint pass. Next: service-state card; phone is locked, unlock question pending for visible UI checks.
- Created phone packages for this task: com.vpr.screenlate.verification and .verification.test, user 0 only. They
  must be uninstalled at the end. Owner packages com.vpr.screenlate and .debug were present before the task and stay.
- ServiceRebindTest exercised 12 quick off/on cycles of the isolated verification service on the phone. Running
  returned after every cycle and the final stopped state was correct. The exact accessibility settings were
  restored in finally and checked. This does not reproduce or close the reported Home card defect; no timing or
  service-lifecycle workaround has been applied. Home composition still needs an unlocked screen.
- RealDictionaryImportTest passed on the phone with the complete public archives: Tamil forms-only import
  1,948 ms / 3,922,331 bytes and Telugu 496 ms / 1,178,576 bytes. மரங்களை → மரம் and ఆలోచిస్తాడు → ఆలోచించు
  return the Russian dictionaries' definitions through listed forms. The full words.hk archive imports all
  34,933 frequency rows and returns each of the five agreed ranks. This closes the native full-archive portion,
  not catalog/download/layout acceptance. The library test package and its staged archives were uninstalled.
- AnkiDroid's installed version is 2.25.3. Its tagged IntentHandler passes allDecks=false; SearchRequest combines
  the query and the retained deck filter with AND, so adding deck:* to the query cannot remove that filter.
  Official parallel A 2.25.3 was installed as com.ichi2.anki.a (absent before this task), for a separate local
  collection only; remove it at cleanup. No collection has been created or accessed yet. Never route an
  unqualified Anki intent or provider request to the owner's installed collection during this investigation.
- The phone remains securely locked. A first-run Compose probe found no rendered hierarchy; this is not a UI
  acceptance pass or evidence of an app regression. StartupUiTest now explicitly requires an unlocked screen
  and waits for asynchronous content. Unlock reminder sent; native checks continued independently.
- Cleanup completed while waiting for unlock: verification app/test, parallel AnkiDroid A and the native library
  test package are absent. Native staged archives were in the test package's own external files. Only the two
  pre-existing Screenlate packages remain. Accessibility settings were restored exactly; no owner app update,
  collection access, force-stop or shared-storage fixture was performed. Resume the two defects and visual UI
  checks on an unlocked phone; temporary verification packages will need reinstalling.

## Private archive and hosting pilot (2026-12-06)

- Refreshed the catalog and OCR archive, added the popup fonts and locally verified PanLex inputs and conversions, and independently checked 1,914 manifest entries. Refreshed the listed source inputs while retaining earlier releases and conversions.
- Recorded Ethernet-bound and VPN-route download and interrupted-resume measurements and mobile/Wi-Fi phone transfer checks (temporary 2026-12-06 pilot reports deleted after Hugging Face publication).

## Archive and transfer follow-up (2026-12-06)

- Confirmed that the Ethernet-bound and Xray routes have different egress addresses and tested full and resumed 212 MB and 111 MB downloads on both routes.
- Added six missing source inputs and reverified all 1,920 archive entries.

## Source recovery and phone hosting checks (2026-12-06)

- Reconstructed ESPDIC, Slovenian, Swedish and MonWN dictionaries from archived inputs; verified their ZIP contents on an independent rebuild and ran 27 converter unit tests.
- Archived PanLex pages before and after the pinned 2024 snapshot state CC0; phone tests passed on mobile and Wi-Fi without VPN and on mobile-VPN after endpoint switch.

- Added an archived Norwegian WikDict source, version 2024.10.30, and verified 1,928 manifest entries.

- A mobile-VPN retry passed full download and resumed SHA-256 checks for both providers after switching VPN endpoints; the earlier Hugging Face interruption remains a one-off observation. GitHub CLI already has write access to the project repository.
