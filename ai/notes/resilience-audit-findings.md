# Edge-Case & Resilience Audit Findings (FMEA)

Live register of verified failure-mode and resilience findings from [2026-12-07-edge-cases-and-resilience-audit.md](../plans/2026-12-07-edge-cases-and-resilience-audit.md), audited against `features/ai-integration` (`c21f79c9b`, 2026-12-21).

Every `P0`, `P1`, and `P2` entry below has been verified against live source code and unit tests by an independent Skeptic-Realist pass; every `P0` and `P1` entry includes a concrete remediation design from the Solution Architect pass.

## Summary & Status

| Wave | Scope | Status | P0 (Must-Guard) | P1 (Should-Guard) | P2 (Watchlist) | Rejected (Intentional / Handled) |
|---|---|---|---:|---:|---:|---:|
| **Wave 1** | Core daily journeys (`D1`–`D5`) | Audited (2026-12-21) | 5 | 27 | 17 | 3 |
| **Wave 2** | AI, Camera, Sentence Audio UX/OS, Platform/Updates, D2/D3 Top-Up & Cross-Domain (`D6`–`D10`, `D2/D3+`) | Audited (2026-12-21) | 2 | 10 | 4 | 0 |
| **Total** | **All 10 domains + D2/D3 top-up (68 candidates)** | **Complete (ready for batched fixes)** | **7** | **37** | **21** | **3** |

---

## Consolidated review against `c21f79c9b`

- Backup and settings: full restores validate ZIP completion at entry boundaries before applying settings. Restore holds the import lane during its commit, and startup cleanup shares the backup operation mutex. Backup exports hold the exact selected OCR revisions.
- Imports and lookup: a fresh HTTP response opens its output before publishing a new validator. Forced Offline Mode prevents new requests. Tag sidecars are replaced atomically. Concurrent lookups serialize matching attempts for the same regex and keep the worker permit until the matcher actually exits.
- OCR and overlay: the model store publishes immutable generations, keeps superseded files while a reader holds them, and recovers interrupted legacy swaps. MNN checks tensor maps before selecting a tensor. Accessibility reading bounds Binder requests and has a caller deadline independent of the blocking call. Gallery return reconciles the lookup source, and failed renderer recovery exposes the WebView retry action.
- Audio and updates: TTS is published only after initialization and listener registration succeed. Bounded response reads preserve charset and BOM handling. Anki's transient empty deck list remains retryable. Offline audio deletion waits for the worker and startup cleanup preserves active downloads. Self-update recovery distinguishes submitted sessions, rejects stale callbacks, and restores pending confirmation after process loss.
- Review also checked the new resource keys across all 27 locales, redacted the changed download and native logging paths, and verified the GPL module boundary.

## Wave 1 — Confirmed P0 (Must-Guard) — 5 items

| ID | Area | Issue | Score | Effort | Status |
|---|---|---|---|---|---|
| `D1-1` | Backup | Non-atomic restore wipes AI Keystore keys & mutates settings/Room before archive finishes | `L2 × I4` | M | Done |
| `D2-2` | Lookup | ReDoS `TextReplacement` rule permanently wedges 2-thread `regexExecutor` on Android ICU | `L2 × I4` | S/M | Done |
| `D3-1` | OCR (MNN) | Null MNN session input/output tensors trigger native SIGSEGV crash loop on corrupt model | `L2 × I4` | S | Done |
| `D4-2` | WebView | Missing or updating System WebView crashes `SearchScreen`, `ProcessTextActivity`, and `AccessibilityService` | `L2 × I4` | M | Done |
| `D5-4` | Word Audio | Single >5 s TTS cold-start timeout permanently bricks `AndroidSpeechOutput` for service lifetime | `L2 × I4` | S | Done |

### P0 Remediation Designs

- **[P0]** `D1-1` — Backup restore wipes Keystore AI keys and mutates settings/Room before archive completes (`L2 × I4`)
  - **Verified gap:** `BackupManager.restoreFrom()` (`app/src/main/java/com/vpr/screenlate/backup/BackupManager.kt:399,408-414,464-478`) invokes `restoreSettings()` inside `BackupArchive.read()`'s `onHead` callback (calling `aiSecretStore.clearAll()` and overwriting DataStore) before streaming fonts/models/dictionaries, while dictionaries commit incrementally. Any mid-archive `IOException`/`ZipException`/`ENOSPC` leaves AI keys permanently wiped and settings/Room half-restored.
  - **Remediation type:** `Recovery Flow`
  - **Proposed design:** Two-phase `BackupManager.restoreFrom()`: (1) stream fonts, models, and dictionaries into staging dirs only inside `BackupArchive.read()` without touching Room/DataStore/Keystore; (2) only after `BackupArchive.read()` returns cleanly, commit fonts, models, dictionaries + `DICTIONARY_LIST`, and run `restoreSettings()` last. On Phase 1 failure, `finally` deletes staging dirs with zero persistent state touched.
  - **Effort / Risk:** `M (1–2 days)` — Low risk; staging paths already exist, only commit ordering shifts.
  - **Verification:** `BackupManagerTest` feeding a truncated `.zip` after `head` + partial dictionary entry asserting `aiSecretStore`, DataStore, and `DictionaryRepository` stay unchanged.

- **[P0]** `D2-2` — ReDoS `TextReplacement` rule permanently wedges 2-thread `regexExecutor` on Android ICU (`L2 × I4`)
  - **Verified gap:** Android's `java.util.regex.Matcher` converts `BoundedCharSequence` via `toString()` (`MappedText.kt:69`) into native ICU, bypassing `MAX_REGEX_STEPS` and ignoring `Thread.isInterrupted()` on `future.cancel(true)` (`LookupVariants.kt:14-22,51-61`). Two timeouts spin both `regexExecutor` threads forever and break all later regex replacements via swallowed `RejectedExecutionException`.
  - **Remediation type:** `Defensive Limit`
  - **Proposed design:** Cap per-rule input length (`MAX_REGEX_INPUT_CHARS = 256`), add a session-scoped bounded circuit-breaker (`ConcurrentHashMap<RuleKey, Boolean>`) quarantining any `(pattern, ignoreCase)` rule after its first timeout, and replace the 2-thread `SynchronousQueue` pool with a bounded pool (`core=0, max=4, keepAlive=30s`) + per-lookup semaphore (or optionally `com.google.re2j:re2j` for linear-time matching of rules without backrefs/lookarounds).
  - **Effort / Risk:** `S (<1 day)` (circuit-breaker + cap + pool) or `M` (with `re2j`) — Low risk.
  - **Verification:** `LookupVariantsTest` submitting `(a+)+$` against `"aaaaaaaaaaaaaaaaaaaaaaaaX"` verifying timeout quarantines only that rule while subsequent valid regex rules finish within 50 ms.
  - **Decision (settled 2026-12-21):** Pure-Kotlin circuit-breaker + input cap (`256` chars) + bounded pool/semaphore (no `re2j` dependency).

- **[P0]** `D3-1` — Null MNN session input/output tensors trigger native SIGSEGV crash loop on corrupt model (`L2 × I4`)
  - **Verified gap:** `core/ocr-mnn/src/main/cpp/mnn_network.cpp:76-96,130-137` dereferences `getSessionInput()` and `getSessionOutput()` without null checks. A corrupt `.mnn` passing `createSession` SIGSEGVs before `DeviceOcr.read()` (`DeviceOcr.kt:121-129`) can catch and run `OcrModelStore.verify()`, causing an infinite scan crash loop.
  - **Remediation type:** `Guard/Validation`
  - **Proposed design:** Verify both `getSessionInput` and `getSessionOutput` are non-null inside `nativeLoad()` (returning `0` on failure after deleting `Network`), and add null guards on `network`, `interpreter`, `session`, `input`, and `output` in `nativeRun()` and `nativeTrim()`, throwing `IllegalStateException` via `throwJava()` so `DeviceOcr.read()` catches it and runs `OcrModelStore.verify()`.
  - **Effort / Risk:** `S (<1 day)` — Minimal regression risk.
  - **Verification:** `core:ocr-mnn` instrumented test loading a truncated/header-corrupt `.mnn` fixture asserting `IllegalStateException` (no SIGSEGV) followed by `OcrModelStore.damaged` detection.

- **[P0]** `D4-2` — Missing or updating System WebView crashes `SearchScreen`, `ProcessTextActivity`, and `AccessibilityService` (`L2 × I4`)
  - **Verified gap:** `LookupPage.createWebView()` (`overlay/src/main/java/com/vpr/screenlate/overlay/web/LookupPage.kt:198,201,414`) calls `WebView(context)` without `try/catch` for `AndroidRuntimeException`/`MissingWebViewPackageException`, crashing `SearchScreen.kt:136` and `PopupController.kt:124` (killing `ScreenlateAccessibilityService`) while Play Store updates WebView or when WebView is disabled.
  - **Remediation type:** `Recovery Flow` + `UX Feedback`
  - **Proposed design:** Wrap `createWebView()` in `try/catch` (rethrowing `CancellationException`), expose `webViewAvailable` and retry `prepare()` on next `show()`/`render()` once the update finishes. In `OverlayController`, show a non-crashing localized fallback via `showMessage()` when unavailable; in `SearchScreen`, show a centered scrollable fallback card instead of `AndroidView`.
  - **Effort / Risk:** `M (1–2 days)` — Moderate touch surface (`LookupPage`, `PopupController`, `OverlayController`, `SearchScreen`), low risk when WebView is healthy.
  - **Verification:** Mocked `LookupPage` factory test throwing `AndroidRuntimeException("MissingWebViewPackageException")` asserting clean degradation in `SearchScreen` and `PopupController.show()`.

- **[P0]** `D5-4` — Single >5 s TTS cold-start timeout permanently bricks `AndroidSpeechOutput` for service lifetime (`L2 × I4`)
  - **Verified gap:** `AudioPlayer` (`core/anki/src/main/java/com/vpr/screenlate/core/anki/audio/AudioPlayer.kt:85-86`) wraps `speech.prepare()` in `withTimeoutOrNull(5000)`, while `AndroidSpeechOutput.prepare()` (`AndroidSpeechOutput.kt:37-65`) clears `initialized = null` only when `ready.await()` returns `false`. A `TimeoutCancellationException` leaves `initialized` permanently incomplete, bricking TTS until process restart.
  - **Remediation type:** `Recovery Flow`
  - **Proposed design:** In `AndroidSpeechOutput.prepare()`, catch `CancellationException` around `ready.await()` (with `NonCancellable` cleanup) to reset `initialized = null` when `initialized === ready && !ready.isCompleted`, shut down any partially bound `engine` on `lane`, and ignore stale `OnInitListener` callbacks if `initialized !== started`.
  - **Effort / Risk:** `S (<1 day)` — Low risk; localized to `AndroidSpeechOutput.kt`.
  - **Verification:** Unit test in `core:anki` simulating a >5 s TTS init timeout followed by a second `prepare()` succeeding without restarting the service.

---

## Wave 1 — Confirmed P1 (Should-Guard) — 27 items

### Domain D1 — Onboarding, Languages, Settings, Backup & Yomitan (3 items)

- **[P1]** `D1-2` — Process death mid-backup-restore orphans `.restore-*` model dirs and `backup-fonts-*` (`L2 × I3`) · **Status:** Done
  - **Verified gap:** `OcrModelStore.init` (`OcrModelStore.kt:66-70,103`) only sweeps `.deleted`, leaving `.restore-<uuid>` permanently in `filesDir/ocr-models/`, and `ScreenlateApplication.onCreate` (`L94-108`) never sweeps `cacheDir/backup-fonts-*`.
  - **Remediation:** Sweep `.restore-*` (and unheld `.<id>.new`/`.<id>.old`) in `OcrModelStore.init`, and delete `cacheDir/backup-fonts-*` in `ScreenlateApplication.onCreate` startup cleanup. (`S`)
  - **Verification:** `OcrModelStore` unit test asserting pre-existing `.restore-<uuid>` is removed in `init` while installed model dirs stay intact.

- **[P1]** `D1-3` — `BackupManager.restoreFrom()` races active `DictionaryImports` tasks and unlocked `getAll()` (`L2 × I3`) · **Status:** Done
  - **Verified gap:** `BackupManager.restoreFrom()` (`BackupManager.kt:399,422,431-442`) neither checks nor cancels active `DictionaryImports` workers and reads `dictionaries.getAll()` outside `DictionaryRepository.mutex` before `applyStates()`, causing priority collisions or overwrites.
  - **Remediation:** Coordinate with `DictionaryImports` (cancel active tasks & await idle on restore, or block Restore while imports run) and fold `getAll()` + `BackupDictionaries.applyList` + `applyStates()` into one atomic `DictionaryRepository.applyBackupList(...)` inside `DictionaryRepository.mutex`. (`M`)
  - **Verification:** Unit test running concurrent `DictionaryRepository.import` and `applyBackupList` verifying serialization and contiguous `0..N-1` priorities.
  - **Decision (settled 2026-12-21):** Show a confirmation dialog ("Cancel active downloads and restore backup?") when restoring dictionaries/models while imports are running, and auto-cancel & await idle on confirmation.

- **[P1]** `D1-4` — `LanguageSetupScreen` confirms offline and activates language with doomed downloads (`L3 × I3`) · **Status:** Done
  - **Verified gap:** `LanguageSetupViewModel.canConfirm` (`L57,62-72,167-176`) ignores `offlineMode` and network status; confirming while offline clears `FIRST_RUN` / activates the language (`LanguageSwitch.kt:78-89`) with immediately failing downloads.
  - **Remediation:** Expose `offlineMode` and `online` in `LanguageSetupState`; gate `canConfirm` when `downloads.isNotEmpty()` and (`offlineMode || !online`) with a clear inline hint/dialog, while still allowing offline confirm when `downloads.isEmpty()`. (`S`)
  - **Verification:** `LanguageSetupViewModelTest` verifying `canConfirm == false` when `downloads.isNotEmpty()` and offline, and `true` when `downloads.isEmpty()`.

### Domain D2 — Dictionaries, Catalog, Integrity, Mirrors, Imports & Lookup (8 items)

- **[P1]** `D2-1` — `DictionariesViewModel.remoteCss()` reloads native engine across all 70 languages on every change (`L4 × I3`) · **Status:** Done
  - **Verified gap:** `DictionariesViewModel.remoteCss()` (`L284-303,352-362`) iterates `Language.entries.flatMap { lookup.styles(it) }`, causing 70 sequential `engine.load()` calls under `repository.mutex`, thrashing `PerGeneration` caches 70×, and stalling overlay/Search lookups.
  - **Remediation:** Query `lookup.styles(shown)` for the currently viewed `shown` language only (1 load instead of 70), or read dictionary CSS directly without triggering full engine loads across unrelated languages. (`S`)
  - **Verification:** `DictionariesViewModelTest` with fake `DictionaryEngine` counting `load()` calls, asserting at most 1 call on screen open instead of 70.

- **[P1]** `D2-3` — `ENOSPC` mid-download triggers mirror fallback, retries 3×, reports "connection lost", and leaks partial file (`L3 × I3`) · **Status:** Done
  - **Verified gap:** `isFatalDownloadError()` (`DictionaryImportWorker.kt:966-969`) misses `ENOSPC` from `ResumableDownload.kt:138-150`, causing mirror fallback into full disk, 3 retries (`L230-241`), `KEY_CONNECTION_LOST = true`, and retained partial archive.
  - **Remediation:** Detect `ErrnoException` (`ENOSPC`/`EDQUOT`) or `"No space left on device"` in the cause chain, delete partial archive + `.state`, and throw existing `NotEnoughSpaceException` immediately. (`S`)
  - **Verification:** Unit test with an `OutputStream` throwing `ENOSPC`, asserting `NotEnoughSpaceException` on attempt 1, 0 retries, and partial archive deleted.

- **[P1]** `D2-4` — Unbounded ZIP entry reads in `ArchiveTitles`, `TagBanks`, and `archive_split.cpp` cause OOM / `bad_alloc` (`L2 × I3`) · **Status:** Done
  - **Verified gap:** `ArchiveTitles.kt:24-27` and `TagBanks.kt:36-38` call unbounded `readBytes()`, and `archive_split.cpp:130-142` allocates `std::string out(entry.uncompressed_size, ' ')` directly from the untrusted ZIP header.
  - **Remediation:** Enforce bounded stream reads (`index.json <= 1 MiB`, `tag_bank_*.json <= 16 MiB`) checking actual decompressed bytes, and cap `entry.uncompressed_size` in `archive_split.cpp` (`<= 128 MiB` for term/kanji banks, `<= 1 MiB` for `index.json`) before allocating, failing cleanly with `DictionaryImportException`. (`S`)
  - **Verification:** Unit test with synthetic ZIP claiming `2 GiB` `uncompressed_size` or >1 MiB `index.json`, asserting `DictionaryImportException` instead of OOM/`bad_alloc`.

- **[P1]** `D2-5` — `DictionaryImports.RESUME_KEYS` omits `KEY_ROUTE`, `KEY_EXPECTED_SHA256`, and `KEY_EXPECTED_SIZE` (`L2 × I3`) · **Status:** Done
  - **Verified gap:** `DictionaryImports.RESUME_KEYS` (`DictionaryImports.kt:743-752`) drops route, SHA-256, and size pinning when resuming a stopped download (`DictionaryImportWorker.kt:257-265`, `DownloadRouting.kt:190-255`).
  - **Remediation:** Add `KEY_ROUTE`, `KEY_EXPECTED_SHA256`, and `KEY_EXPECTED_SIZE` to `RESUME_KEYS` and preserve them through `resumable()` / `resume()`. (`S`)
  - **Verification:** `DictionaryImportsTest` / `DownloadRoutingTest` verifying a resumed `MIRROR` download retains route, SHA-256, and expected size.

- **[P1]** `D2-6` — `repairDictionary()`/`repairAll()` set `lockRoute = true` via `replaces = id`, stranding broken installs (`L3 × I3`) · **Status:** Done
  - **Verified gap:** `repairDictionary()`/`repairAll()` (`DictionariesViewModel.kt:553-599`) pass `replaces = dictionary.id`, forcing `lockRoute = true` (`DictionaryImportWorker.kt:999`, `DownloadRouting.kt:219-249`), preventing mirror failover for damaged `ORIGINAL` dicts and returning `emptyList()` if a `MIRROR` was later removed.
  - **Remediation:** Pass `KEY_ALLOW_ROUTE_FALLBACK = true` (or `KEY_REPAIR = true`) for catalog-backed repairs so `planRoutesForTask()` sets `lockRoute = false` while preserving `replaces = dictionary.id` (keeping priority, enabled state, and language overrides). (`S`)
  - **Verification:** `DownloadRoutingTest` with `replaces = 1L`, `existingRoute = MIRROR`, and `hasMirror = false` asserting repair mode returns `[originalRoute]`.

- **[P1]** `D2-8` — Single corrupt dictionary aborts `HoshidictsNative.load()` for the entire language (`L1 × I4`) · **Status:** Done
  - **Verified gap:** `jni_bridge.cpp:512-516` lacks per-dictionary `try/catch` around `query.add_*_dict()`, so one corrupt dictionary passing `checkQuick` aborts `load()` and `reloadLocked()` (`DictionaryRepository.kt:572-587`) for all healthy dictionaries in that language.
  - **Remediation:** Wrap each `query.add_*_dict(path)` in `jni_bridge.cpp:513-516` in `try/catch (const std::exception&)` (matching `FormOfTable`/`HeadwordList` below), logging without PII and skipping/reporting the failed path so healthy dictionaries load. (`S`)
  - **Verification:** `dictionary:engine-hoshidicts` instrumented test loading 1 valid + 1 corrupted dictionary, asserting lookups still succeed from the valid one.

- **[P1]** `D2-9` — Enabling Forced Offline Mode mid-download leaves active `ResumableDownload` running (`L3 × I3`) · **Status:** Done
  - **Verified gap:** `OfflineInterceptor` (`L16-23`) and `executeRoute()` (`L475`) only check `offlineMode` at request start; `ResumableDownload.write()` (`L141-149`) never checks offline mode during streaming, and toggling Offline Mode does not cancel active workers.
  - **Remediation:** Cancel active non-bundled download workers (`DictionaryImports` / `OfflineAudioWorker`) when `offlineMode` switches to `true`, and pass `isOffline: () -> Boolean` into `ResumableDownload.write()` to throw `OfflineModeException` within one buffer read (`<=32 KB`). (`S`)
  - **Verification:** `ResumableDownloadTest` flipping `isOffline` to `true` after chunk 1 asserting immediate `OfflineModeException`.

- **[P1]** `D2-10` — HTTP 200 captive portal on `ORIGINAL` without `sha256` skips mirror fallback with `"failed to open zip"` (`L3 × I3`) · **Status:** Done
  - **Verified gap:** Captive-portal HTML on an `ORIGINAL` entry without `sha256` finishes downloading and fails `ArchiveTitles.check()` (`L29-30`) with `DictionaryImportException` (not `IOException`), skipping mirror fallback at `DictionaryImportWorker.kt:464`.
  - **Remediation:** Reject `text/html` / `application/xhtml+xml` `Content-Type` on archive and remote-index downloads by throwing `IOException` (triggering mirror fallback), and allow mirror fallback on corrupt/non-zip `DictionaryImportException` when `route.kind == ORIGINAL && hasNext`. (`S`)
  - **Verification:** `MockWebServer` test serving HTTP 200 `text/html` on `ORIGINAL` and a valid zip on `MIRROR`, asserting automatic fallback succeeds.

### Domain D3 — Live Scanning, Overlay Lifecycle, On-Screen Selection & OCR (7 items)

- **[P1]** `D3-2` — `OcrModelStore.place()` ignores active `holds`, and OCR engines cache sessions without content revision (`L2 × I3`) · **Status:** Done
  - **Verified gap:** `OcrModelStore.place()` (`L120-138`) renames/deletes model directories ignoring active `holds` (`L144-150`), while `PaddleOcrEngine` (`L117`) and `TesseractOcrEngine` (`L86`) cache sessions by `(directory, version)` only, keeping stale sessions after same-version repair.
  - **Remediation:** Add monotonic `generation: Long` to `InstalledOcrModel` included in `PaddleOcrEngine`/`TesseractOcrEngine` cache keys, and defer old directory deletion in `place()` while `holds[id] > 0`. (`M`)
  - **Verification:** `OcrModelStoreTest` holding a model across a same-version `install()`/`restore()`, verifying `generation` increments and old files stay alive until `hold.close()`.

- **[P1]** `D3-3` — `LensOcrEngine` accepts empty/HTML/oversized 200 responses and `NetworkStatus` ignores captive portals (`L3 × I3`) · **Status:** Done
  - **Verified gap:** `LensOcrEngine.recognize()` (`L87-98`) calls unbounded `response.body.bytes()` with no `Content-Type` or empty-body check (silently replacing a valid draft with an empty page on empty 200), while `NetworkStatus` (`L42-48`) ignores `NET_CAPABILITY_VALIDATED`.
  - **Remediation:** Reject `text/html` `Content-Type`, enforce a bounded read (`<= 4 MiB`), and reject empty bodies before `LensProtocol.parseResponse()`; check `NET_CAPABILITY_VALIDATED` alongside `NET_CAPABILITY_INTERNET` in `NetworkStatus.checkSystemOnline()`. (`S`)
  - **Verification:** `LensOcrEngineTest` (`MockWebServer`) returning empty 200, `text/html` 200, and >4 MiB 200, asserting all throw cleanly without emitting an empty `OcrPage`.

- **[P1]** `D3-4` — Failed OCR scan with `SmallTextMode.ALWAYS` fires 3+ wasted Lens band uploads (`L3 × I2`) · **Status:** Done
  - **Verified gap:** In `OverlayController.scanScreen()` (`L1827-1886,1952-1988`), `.catch` swallows OCR failures and falls through to `SmallTextMode.ALWAYS`, uploading 3+ bands whose results are discarded at `L1979` (`layout == null`).
  - **Remediation:** Guard `L1884` with `!scanFailed && recognized?.page != null && smallText() == SmallTextMode.ALWAYS`, and guard `refineBand()` (`L1953`) with `if (layout == null) return` before `shot.retain()`. (`S`)
  - **Verification:** Controller test where `ocr.recognize()` fails with `SmallTextMode.ALWAYS`, asserting `recognizeRegion()` is called 0 times.

- **[P1]** `D3-5` — `LegacyMediaProjectionCapturer` leaves dead `MediaProjection` cached on `createVirtualDisplay` failure (API 24–29) (`L2 × I3`) · **Status:** Done
  - **Verified gap:** `LegacyMediaProjectionCapturer.readDisplay()` (`L77-81`) catches `SecurityException`/`IllegalStateException` without calling `MediaProjectionHolder.stop(service)`, so `MediaProjectionHolder.getOrCreate()` (`L42-69`) keeps returning the dead projection forever.
  - **Remediation:** Invalidate/stop the matching projection in `MediaProjectionHolder` on `SecurityException`/`IllegalStateException` (or null `createVirtualDisplay`) before throwing `CaptureException.Failed(-1)`. (`S`)
  - **Verification:** Unit test mocking `createVirtualDisplay` throwing `SecurityException`, asserting `MediaProjectionHolder.hasActiveProjection` becomes `false`.

- **[P1]** `D3-6` — `TextSelectionOverlay` Share button leaves focusable overlay on top of system Share Sheet (`L4 × I3`) · **Status:** Done
  - **Verified gap:** Unlike `copy` (`TextSelectionOverlay.kt:129`), `share` (`L137-139`) calls `onShare` without `dismiss()`, leaving the full-screen focusable overlay covering the Share Sheet.
  - **Remediation:** Call `dismiss()` before `onShare(text)` when `text.isNotEmpty()`, matching `copy`. (`S`)
  - **Verification:** `TextSelectionOverlay` test clicking Share asserting `dismiss()` runs before `onShare`.

- **[P1]** `D3-7` — `pendingSingleTap` is not cancelled on `startDrag` or `hold`, firing rescan mid-drag/menu (`L3 × I2`) · **Status:** Done
  - **Verified gap:** `pendingSingleTap` (`OverlayController.kt:1303-1314,1355-1370`) is only cancelled on a second tap, so tapping then immediately dragging or holding fires `startScan(flashLines = true)` ~300 ms later.
  - **Remediation:** Call `cancelPendingSingleTap()` at the start of `startDrag()`, `hold`/`showBubbleMenu()`, `detachWindows()`, and `closeScan()`. (`S`)
  - **Verification:** Gesture test simulating tap -> immediate drag or hold within 300 ms, asserting `startScan` does not fire.

- **[P1]** `D3-11` — Unguarded `removeView` / `unregisterReceiver` in teardown aborts cleanup of remaining windows (`L2 × I3`) · **Status:** Done
  - **Verified gap:** `OverlayController.detachWindows()` (`L908-925`), `PopupController.detach()` (`L170-195`), `TextSelectionOverlay.dismiss()` (`L73`), and `BubbleMenu.dismiss()` (`L152`) omit `runCatching`, so an `IllegalArgumentException` aborts remaining view removals, state resets, and `MediaProjectionHolder.stop()`.
  - **Remediation:** Wrap each `removeView` and `unregisterReceiver` call in `runCatching` and use `try/finally` around `attached = false`, `visible = false`, and `MediaProjectionHolder.stop(service)`. (`S`)
  - **Verification:** Unit test with mocked `WindowManager` throwing `IllegalArgumentException` on first `removeView`, asserting remaining views detach and `MediaProjectionHolder.stop` still executes.

### Domain D4 — Lookup Page, WebView, Rendering, Fonts, Search & AI Panel UI (4 items)

- **[P1]** `D4-1` — Cleared `SearchScreen` leaks taps through `EmptySearch()` into `alpha(0f)` WebView (`L4 × I2`) · **Status:** Done
  - **Verified gap:** `SearchScreen.kt:228,293-302,346-374` hides `AndroidView(page.container)` only with `Modifier.alpha(0f)`, letting taps on `EmptySearch()` fire `onOpenUrl`, `onCopy`, `onToggleDictionary`, etc.
  - **Remediation:** Set `page.container.visibility = if (showPage) View.VISIBLE else View.GONE`, consume pointer input on `EmptySearch()`, and guard `onOpenUrl`/`onCopy`/`onToggleDictionary` with `if (currentPage() == null) return`. (`S`)
  - **Verification:** `SearchScreenTest` clearing query and tapping `EmptySearch()`, asserting 0 `LookupPage.Callbacks` fire.

- **[P1]** `D4-3` — `SearchScreen` stays blank white after `LookupPage.onRenderProcessGone` (`L2 × I3`) · **Status:** Done
  - **Verified gap:** After `onRenderProcessGone` (`LookupPage.kt:495-526`), `LookupPage` recreates the WebView and calls `callbacks.onClose()` (no-op in `SearchScreen.kt:139`), without re-triggering `SearchScreen`'s `LaunchedEffect` (`L223`).
  - **Remediation:** Add `onRendererRecreated: () -> Unit = {}` on `LookupPage.Callbacks`; increment `rendererEpoch` in `SearchScreen` and include it as a `LaunchedEffect` key so active results re-render automatically once the fresh WebView is ready. (`S`)
  - **Verification:** Test simulating renderer-gone recovery on `SearchScreen` asserting `page.render(...)` re-runs for the active query.

- **[P1]** `D4-8` — Long-pressing `➕` during `noteWait` wedges `PendingNoteController` and leaks `audioLease` (`L2 × I3`) · **Status:** Done
  - **Verified gap:** `popup.js:1279-1338,1553-1575` lets long-press `➕` bypass `noteWait`, invoking `onPrepareNote` (`PendingNoteController` awaiting `choice.await()` indefinitely), and tapping Add calls `closeMenu(true)` (skipping `onDismissPreparedNote`) before aborting on `noteWait`, wedging `pendingNote.isActive` and `audioLease` for the scan.
  - **Remediation:** Guard `openAddMenu`/long-press `➕` with `if (current?.noteWait) { ScreenlateBridge.onNoteWaiting(); return; }`, dismiss any prepared request if `addNote()` aborts on `noteWait`, and add defensive cancellation/timeout on abandoned `choice.await()` in `PendingNoteController`. (`S`)
  - **Verification:** `scripts/page-tests` case long-pressing `➕` during `noteWait` asserting `onPrepareNote` is not called + `PopupNotesTest` asserting `pendingNote.isActive` resets cleanly.

- **[P1]** `D4-10` — Custom/dictionary CSS loads live `https://` stylesheets and fonts in WebView during Forced Offline Mode (`L2 × I3`) · **Status:** Done
  - **Verified gap:** `popup.html:6` CSP allows `https:` styles/fonts and `PageClient.shouldInterceptRequest()` (`LookupPage.kt:483-491`) returns `null` for non-host URLs without checking `offlineMode`.
  - **Remediation:** Pass `isOffline: () -> Boolean` into `LookupPage`; in `shouldInterceptRequest()`, return a 403 empty `WebResourceResponse` for `http:`/`https:` requests when `url.host != HOST && isOffline()`. (`S`)
  - **Verification:** `LookupPage.PageClient` test with `isOffline = { true }` asserting `https://example.com/font.woff2` returns 403 while `appassets.androidplatform.net` loads normally.

### Domain D5 — Anki Export, Alternative Note Images, Word Audio & Translators (5 items)

- **[P1]** `D5-2` — Transient AnkiDroid empty `fields()`/`decks()` misclassified as permanent `MODEL_MISSING` / `NotConfigured` (`L3 × I3`) · **Status:** Done
  - **Verified gap:** Unlike `AnkiNotes.check()` (`L205,217`), `status()` (`L172-177`) returns `Broken(MODEL_MISSING)` (cached 5 s) on transient empty `fields()`, and `prepare()`/`writeClaimed()` (`L382,505`) return `NotConfigured` on empty `decks()`.
  - **Remediation:** Match `check()`'s invariant: if `fields()` is empty AND `models()` is empty (or `decks()` is empty), treat it as transient provider non-response (do not cache `Broken(MODEL_MISSING)`, return retryable failure instead of `NotConfigured`). (`S`)
  - **Verification:** `AnkiNotesTest` returning empty `fields()`+`models()` / `decks()` asserting neither `MODEL_MISSING` nor `NotConfigured` is returned.

- **[P1]** `D5-3` — Corrupt `offline-audio/collections.json` permanently wedges `install()` and `remove()` (`L1 × I4`) · **Status:** Done
  - **Verified gap:** Unlike `loadForLookup()` (`OfflineAudioCollections.kt:229-236`), `install()` (`L97`) and `remove()` (`L157`) call `load()` without catching `SerializationException`, permanently blocking reinstall/repair until app data is wiped.
  - **Remediation:** In `OfflineAudioCollections.load()`, on `SerializationException` log a warning (no PII), back up or clear corrupt `collections.json`, reset to `emptyList()`, and set `loaded = true` (keeping disk `IOException` propagated). (`S`)
  - **Verification:** Unit test writing invalid bytes to `collections.json` and asserting subsequent `install()` and `remove()` succeed.

- **[P1]** `D5-5` — Unbounded `response.body.string()` in `AudioFinder.fetch()` and `Translator.successBody()` risks OOM (`L2 × I3`) · **Status:** Done
  - **Verified gap:** `AudioFinder.fetch()` (`AudioFinder.kt:729-732`) and `Translator.successBody()` (`Translator.kt:62-68`) read unbounded HTTP bodies into Strings, risking `OutOfMemoryError` in the overlay process on misconfigured URLs or captive portals.
  - **Remediation:** Use bounded OkHttp `BufferedSource.request(maxBytes + 1)` reads (`<= 1 MiB` + non-HTML check in `AudioFinder.fetch()`, `<= 512 KiB` in `Translator.successBody()`). (`S`)
  - **Verification:** `MockWebServer` tests returning 2 MiB HTTP 200 bodies asserting clean `IOException` / `TranslationException(BAD_ANSWER)`.

- **[P1]** `D5-8` — `CropEditor` keeps `ScreenNoteImage` unscaled (`fit = false`) on rotation/split-screen, pushing handles off-screen (`L3 × I3`) · **Status:** Done
  - **Verified gap:** `OverlayController.onConfigurationChanged()` (`L739-746`) retains `CropEditor`, but `ScreenNoteImage.fit = false` (`NoteImage.kt:34`) causes `CropPlacement.of()` (`CropPlacement.kt:31`) to keep `scale = 1f`, pushing crop handles off-screen after rotation or split-screen resize.
  - **Remediation:** In `CropEditor.kt:259`, pass `fit = image.fit || image.bounds.width > area.width || image.bounds.height > area.height || image.bounds.right > area.right || image.bounds.bottom > area.bottom` to `CropPlacement.of()` so normal unrotated screenshots stay 1:1 while rotated/split-screen views scale to fit with exact `toSource()` mapping. (`S`)
  - **Verification:** `CropPlacementTest` placing a `1080×2400` screenshot inside a `2400×900` rotated `area` asserting `shown` stays inside `area` and `toSource(toScreen(box)) == box`.

- **[P1]** `D5-10` — `PopupNotes` bypasses `SentenceTranslation.ankiField` guard by reading `translationSession` directly (`L3 × I2`) · **Status:** Done
  - **Verified gap:** `PopupNotes.onPrepareNote()` (`L574-581`) reads `translationSession.getTranslation(sentence)` directly, bypassing `SentenceTranslation.translateForAnki()` (`SentenceTranslation.kt:94-97`) and its `!settings.current().ankiField` check.
  - **Remediation:** Remove the direct `translationSession` shortcut in `PopupNotes.kt:574-580` and always delegate to `translation.translateForAnki(sentence, noteLanguage, translationSession)` (which checks `ankiField` before fast-pathing cached session results with 0 network calls). (`S`)
  - **Verification:** `PopupNotesTest` with `ankiField = false` and populated `translationSession` asserting `{sentence-translation}` is `""`.

### Recommended Wave 1 Implementation Batches

1. **Batch 1 — Backup & Startup Hygiene:** `D1-1` (P0), `D1-2`, `D1-3`, `D1-4`.
2. **Batch 2 — Dictionary Engine & Download Resilience:** `D2-2` (P0), `D2-1`, `D2-3`, `D2-4`, `D2-5`, `D2-6`, `D2-8`, `D2-9`, `D2-10`.
3. **Batch 3 — OCR Native & Overlay Capture Hardening:** `D3-1` (P0), `D3-2`, `D3-3`, `D3-4`, `D3-5`, `D3-6`, `D3-7`, `D3-11`.
4. **Batch 4 — WebView & Popup State Safety:** `D4-2` (P0), `D4-1`, `D4-3`, `D4-8`, `D4-10`.
5. **Batch 5 — Audio, Anki & Crop Polish:** `D5-4` (P0), `D5-2`, `D5-3`, `D5-5`, `D5-8`, `D5-10`.

---

## Wave 1 — P2 Watchlist (Low-Frequency / Mild Impact) — 17 items

- **`D1-5`** (`L2 × I2`, Done) — `LanguageSetupViewModel.kt:170-175`: `modelChoices.choose()` runs outside `NonCancellable`, so pressing Back during confirmation drops the chosen main OCR model.
- **`D1-6`** (`L2 × I2`, Done) — `YomitanImportViewModel.kt:95-104`: `apply()` runs on `viewModelScope` without `NonCancellable`, so navigating back mid-import cancels later sections silently.
- **`D1-7`** (`L1 × I3`, Done) — `YomitanImportViewModel.kt:131`, `YomitanSettingsImporter.kt:122-127`: No size cap on imported `customPopupCss` (up to 16 MiB) written to shared `settings` DataStore.
- **`D1-8`** (`L1 × I2`, Done) — `SettingsReset.kt:48-70`: `SettingsReset` does not check `BackupManager` busy state and can race with a background backup/restore after leaving `BackupScreen`.
- **`D1-9`** (`L2 × I2`, Done) — `HomeViewModel.kt:328-336,396-397`: `downloading` only clears when *all* `imports.tasks` finish, keeping a failed missing-dictionary re-download hidden from `ProblemsCard` while an unrelated import runs.
- **`D1-10`** (`L1 × I3`, Done) — `BackupManager.kt:286`, `BackupArchive.kt:106-112,175-179,231`: `readHead()`/`read()` call unbounded `zip.readText()` before `FileFormatSniffer`, risking OOM on zip-bombed backup `.zip`.
- **`D2-7`** (`L1 × I3`, Done) — `TranscriptionTags.kt:104-116`, `DictionaryRepository.kt:127-130`: Swallowed non-atomic `transcription_tags.bin` write failure leaves truncated file hashed into `integrity.json` that later fails `verifyFull()`.
- **`D2-11`** (`L1 × I2`, Done) — `ReadingIndex.kt:48-55`, `DictionaryLookup.kt:207`: Corrupt same-size `reading_index.bin` offsets throw inside `readingMatches()` (caught by `SearchViewModel.orElse`, no crash, but drops healthy spelled/reading results).
- **`D3-8`** (`L2 × I2`, Open) — `OverlayController.kt:263,265,726-748`, `PopupController.kt:38`, `BubbleView.kt:27`, `LayerView.kt:23`: Cached `density`/`touchSlop` not refreshed on Display Size / foldable DPI changes until service restart.
- **`D3-9`** (`L2 × I2`, Open) — `TesseractOcrEngine.kt:50-83`: `release()` drops unload if `mutex.tryLock()` fails during an in-flight scan (retaining 15–40 MB native RAM until next model switch or process death).
- **`D3-10`** (`L2 × I2`, Open) — `BubbleTileService.kt:23-50`: Ignores `OverlayServiceStatus.running` when OEM-killed, flips `bubbleVisible` regardless of service state, and reassigns `listening` without cancelling prior job.
- **`D4-4`** (`L2 × I2`, Open) — `ProcessTextActivity.kt:25`, `SearchScreen.kt:266-279`: `EXTRA_PROCESS_TEXT` has no length cap or newline sanitization before feeding single-line `OutlinedTextField` and WebView JS.
- **`D4-5`** (`L1 × I3`, Open) — `render.js:104-149`, `popup.js:374-406,2257`: `renderNode()` recurses without depth cap and `drawResults` lacks `try/catch` (`RangeError` on pathologically nested `structured-content`).
- **`D4-7`** (`L1 × I2`, Open) — `ai-markdown.js:46-71,79-117`: Unmatched `*`/`**` markers rescan to end-of-line (`O(N²)` per line), risking brief stutter on unusually long single-line AI replies.
- **`D4-9`** (`L2 × I2`, Open) — `PopupFonts.kt:119-128,288-291`: User font import succeeds on 12-byte header even when `FontFiles.describe()` returns `null`; corrupt `fonts.json` silently returns `emptyList()` without sweeping orphans.
- **`D5-6`** (`L2 × I2`, Open) — `AudioFinder.kt:678,696-712`: `download()` caches `application/octet-stream` payloads to `cacheDir/audio/` without validating audio magic headers.
- **`D5-9`** (`L4 × I2`, Open) — `ScreenlateApplication.kt:104-106`, `AudioFinder.kt:709-711`, `OfflineAudioCollections.kt:251-252`, `NoteImageSources.kt:218`, `PopupNotes.kt:1156`: `cacheDir/audio/` lacks eviction, `audio/local/` prunes only once per process, and `note-images/` + `anki-media/screenshot_*.webp` lack startup orphan sweeps.

---

## Wave 1 — Rejected / Intentional Log (3 items)

- **`D4-6`** (`INTENTIONAL`): Unscoped `<style id="custom-css">` after `popup.css` (`popup.html:13`, `popup.js:2670`) is deliberate Yomitan custom-CSS parity; user can dismiss via dock/outside tap and edit/reset CSS in Settings.
- **`D5-1`** (`INTENTIONAL`): Releasing `writeLock` on 10 s `Unconfirmed` deadline is explicitly designed and unit-tested (`AnkiNotesTest.kt:338-359`, `ai/status.md:43-47`) so a hung AnkiDroid IPC never bricks future manual retries.
- **`D5-7`** (`INTENTIONAL`): Falling back to TTS in Forced Offline Mode without TTS in `sources` is explicitly documented and tested (`AudioFinder.kt:257-258`, `AudioFinderTest.kt:660-669`, `AudioSettings.kt:92-94`).

---

## Wave 2 — Confirmed P0 (Must-Guard) — 2 items

| ID | Area | Issue | Score | Effort | Status |
|---|---|---|---|---|---|
| `D6-1` | AI / Keystore | `KeystoreAiSecretStore` misses `ProviderException` (Keystore2/TEE HAL failure), crashing Settings → AI & AccessibilityService | `L2 × I4` | S | Done |
| `D10-3` | Offline Audio | `OfflineAudioWorker` permanently leaks multi-GB `.partial` archives in non-evictable `noBackupFilesDir/audio-downloads/` | `L3 × I4` | S | Done |

### Wave 2 P0 Remediation Designs

- **[P0]** `D6-1` — Keystore `ProviderException` crash loop in AI settings and overlay (`L2 × I4`) · **Status:** Done
  - **Verified gap:** `KeystoreAiSecretStore.ensureLoaded()` and `persistLocked()` (`core/ai/src/main/java/com/vpr/screenlate/core/ai/AiSecretStore.kt:150-158,201-207`) catch `GeneralSecurityException`/`IOException` but miss `java.security.ProviderException` (`RuntimeException` from Android Keystore2/TEE HAL failures). Eager callers `AiSettingsViewModel.init` (`AiSettingsViewModel.kt:74-92`) and `AiService.execute()` (`AiService.kt:127`) crash unrecoverably.
  - **Remediation type:** `Guard/Validation` + `Recovery Flow`
  - **Proposed design:** Catch `ProviderException` alongside `GeneralSecurityException` and `IOException` across `ensureLoaded()`, `persistLocked()`, `getExistingKey()`, and `getOrCreateKey()`. Fail closed in `ensureLoaded()` via `failClosed(e)` (redacted log, cleared `cache`, `corrupted = true`) and return `PersistOutcome.CRYPTO_ERROR` in `persistLocked()` so `setKey()`/`removeKey()` roll back `cache`, set `corrupted = true`, and surface the existing inline corruption banner in `AiSettingsScreen`.
  - **Effort / Risk:** `S (<1 day)` — Minimal risk; isolated to `KeystoreAiSecretStore` and `AiSettingsViewModel`.
  - **Verification:** `core:ai` unit test with a fault-injected Keystore wrapper throwing `ProviderException` on load/encrypt asserting `getKey() == null`, `isCorrupted() == true`, and `setKey()` does not throw.

- **[P0]** `D10-3` — Permanent non-evictable `.partial` leak in `noBackupFilesDir/audio-downloads/` (`L3 × I4`) · **Status:** Done
  - **Verified gap:** `OfflineAudioWorker.download()` (`app/src/main/java/com/vpr/screenlate/audio/OfflineAudioWorker.kt:88-109,138-160,239-245`) leaves multi-GB `.partial`/`.state` files in non-evictable `noBackupFilesDir/audio-downloads/` on `ENOSPC`/`EDQUOT`, `OfflineModeException`, exhausted retries (`FAILED`), or catalog pack-ID changes, with no startup sweep (`ScreenlateApplication.kt:103-107`) and no dismiss UI (`OfflineAudioCard.kt:161-176`).
  - **Remediation type:** `Recovery Flow` + `UX Feedback`
  - **Proposed design:** (1) Delete `downloadPackId` `.partial`/`.state` on every terminal failure in `OfflineAudioWorker.doWork()` (any error not returning `Result.retry()`); (2) prune partials for `FAILED` jobs in `OfflineAudioWork.grantObserver`; (3) call `OfflineAudioWorker.cleanupOrphanedDownloads(context, activePackIds)` from `ScreenlateApplication.onCreate()` deleting `.partial`/`.state` with no live non-finished job; (4) add a `"Dismiss"` button on terminal `FAILED` errors in `OfflineAudioCard.kt` pruning finished work and deleting leftover partials.
  - **Effort / Risk:** `S (<1 day)` — Low risk; preserves active/retryable resumes.
  - **Verification:** `app` unit tests simulating `ENOSPC`, `OfflineModeException`, exhausted retries, and startup sweep with one orphan + one live `.partial`.

---

## Wave 2 — Confirmed P1 (Should-Guard) — 10 items

### Domain D3 Top-Up — Accessibility Text (1 item)

- **[P1]** `D3-12` — Unbounded synchronous Binder IPCs in `AccessibilityText.read()` hang rescans (`L3 × I3`) · **Status:** Done
  - **Verified gap:** `AccessibilityText.read()` (`overlay/src/main/java/com/vpr/screenlate/overlay/capture/AccessibilityText.kt:34-52,64-81,92-102`) traverses `TYPE_APPLICATION` windows up to depth 64 with no node cap, wall-clock budget, or cancellation check while executing synchronous `refreshWithExtraData()` Binder IPCs, and `OverlayController.readAppText()` (`L2009-2017`) / `ScreenReads.readAppText()` (`L51-54`) have no timeout.
  - **Remediation:** Add `isActive: () -> Boolean` to `AccessibilityText.read()` enforcing `MAX_READ_MS = 1500L`, `MAX_VISITED_NODES = 1500`, and `MAX_TEXT_NODES = 200` inside `collect()` and before each `refreshWithExtraData()`. Wrap `OverlayController.readAppText()` with `withTimeoutOrNull(2000L)` cancelling an `AtomicBoolean` on timeout/cancellation. Log only counts/timings (never text). (`S`)
  - **Verification:** `overlay` unit test with a synthetic >1500-node tree and mid-read cancellation flip asserting bounded termination.

### Domain D6 — AI Integration & External Handoff (1 item)

- **[P1]** `D6-2` — Untracked `onAiRun()` preamble breaks immediate Cancel and out-of-order scenario switches (`L2 × I3`) · **Status:** Done
  - **Verified gap:** `OverlayController.onAiRun()` (`OverlayController.kt:2874-2961,3013-3023`) suspends on `aiServices.settings.current()` and `translation.settings.current()` before setting `aiPanelRequestId` and `aiPanelJob`, ignoring immediate `onAiCancel` and letting rapid scenario switches cancel newer requests or stall `#ai-panel` in `"Generating…"`.
  - **Remediation:** Synchronously call `cancelAiPanelJob()`, set `aiPanelRequestId = requestId`, and assign the single outer `scope.launch` to `aiPanelJob` at entry of `onAiRun()`; check `isActive && aiPanelRequestId == requestId` after every suspension and before UI/dispatch calls. (`S`)
  - **Verification:** `OverlayController` unit test delaying `settings.current()` and invoking `onAiCancel(1)` or `onAiRun(2, ...)` mid-suspension, asserting `req=1` never dispatches or clobbers `req=2`.

### Domain D7 — Camera, Photo History & Share Target (1 item)

- **[P1]** `D7-1` — `camera_new_photo` discards unsaved photo without `UnsavedPhotoDialog` (`L3 × I3`) · **Status:** Done
  - **Verified gap:** `CameraScreen.kt:183` invokes `viewModel::newPhoto` and `capture()` → `adopt()` → `PhotoStore.replaceCurrent()` (`PhotoStore.kt:168`) without checking `closingAsks(photo)` (unlike `closePhoto` and `startImport`), silently deleting an unsaved photo and its OCR recognition.
  - **Remediation:** Reuse `UnsavedPhotoDialog` on `camera_new_photo` when `closingAsks(photo)` is `true` (`Delete` → `closePhoto()`, `Save` → `newPhoto(saveCurrent = true)` entering live camera only if save succeeds, `Dismiss` → stay), plus a defensive `closingAsks` check in `CameraViewModel.capture()`. (`S`)
  - **Verification:** `CameraViewModelTest` / Compose UI test tapping `camera_new_photo` on an unsaved photo asserting `UnsavedPhotoDialog` appears and `Save` persists to history before entering live camera.

### Domain D8 — Sentence Audio Recording & Video Auto-Pause UX/OS (3 items)

- **[P1]** `D8-1` — Silent failure when `PcmStorageCoordinator` transitions to `FAILED` mid-recording (`L3 × I3`) · **Status:** Done
  - **Verified gap:** When `PcmStorageCoordinator` fails (`STORAGE_QUOTA_EXCEEDED`, `STORAGE_IO_ERROR`, `SOURCE_READ_FAILED`, `QUEUE_OVERFLOW` at `PcmStorageCoordinator.kt:218-294`), `OverlayController.kt:590-600` silently disables recording and stops `MediaProjectionHolder` with no Toast or notification.
  - **Remediation:** Track last notified `SentenceRecordingState.Failed` instance in `OverlayController.kt:590-600` and show a localized `Toast` mapped per `PcmCoordinatorFailure` reason once per transition (updating all 27 locales). (`S`)
  - **Verification:** Unit test mapping every `PcmCoordinatorFailure` enum value to a distinct string resource + `OverlayController` state-collection test asserting single Toast per `Failed` transition.

- **[P1]** `D8-2` — DRM / `allowAudioPlaybackCapture="false"` yields silent recording with no source-blocking hint (`L3 × I2`) · **Status:** Done
  - **Verified gap:** Blocked/DRM playback produces all-zero PCM via `AudioRecordSource` (`L69-101`); Screenlate checks neither editor waveform nor export for exact digital silence, showing only `"Recorded audio is very quiet."` after export (`AudioEditorController.kt:771-773`).
  - **Remediation:** Distinguish exact digital silence (`maxAmplitude == 0f`) in `PcmAudioEncoder` / `AudioExporter.ExportResult` and on `AudioEditorController` initial waveform scan; surface a dedicated localized hint (*"No audio captured — this app may block playback recording."*) immediately on editor open and on export. (`S`)
  - **Verification:** `core:media` unit test encoding all-zero PCM asserting `isDigitalSilence == true` + `AudioEditorController` test asserting blocked-capture warning.

- **[P1]** `D8-3` — Permanent `RECORD_AUDIO` denial fails silently on Start recording (`L2 × I3`) · **Status:** Done
  - **Verified gap:** On permanent `RECORD_AUDIO` denial (Android 11+), `MediaProjectionConsentActivity.kt:80-89` completes `consent` with `null` (indistinguishable from user cancel), so `OverlayController.kt:958-961` and `SentenceRecordingCard.kt:73-77` fail silently with no App Settings path.
  - **Remediation:** Add `CaptureException.AudioPermissionBlocked` emitted when denied with `!shouldShowRequestPermissionRationale(RECORD_AUDIO)`; in `OverlayController` show a Toast + notification opening `ACTION_APPLICATION_DETAILS_SETTINGS`; in `SentenceRecordingCard` show an inline hint + `"Open App Settings"` button (matching `CameraScreen.kt:285-288`). (`S`)
  - **Verification:** Unit test on `CaptureConsent` / `MediaProjectionConsentActivity` when rationale is `false` + `SentenceRecordingCard` UI test verifying the App Settings button.

### Domain D9 — Updates, Diagnostics, Logs & Android 7–17 (1 item)

- **[P1]** `D9-2` — Process death before `STATUS_PENDING_USER_ACTION` strands downloaded update (`L2 × I3`) · **Status:** Done
  - **Verified gap:** If the process dies before `UpdateReceiver` receives `STATUS_PENDING_USER_ACTION` (`AppUpdates.kt:166-184`, `UpdateReceiver.kt:13-20`), `state` resets to `Idle`, `release` is `null`, storing `UpdateState.Installing(release, prompt)` is skipped, and background `confirm(prompt)` is blocked by BAL restrictions.
  - **Remediation:** Persist `PendingUpdate(release, sessionId)` in `UpdateSettingsRepository` before `session.commit()` (clearing on `STATUS_SUCCESS`, terminal failure, version advance, or vanished `packageInstaller` session); restore `UpdateState.Installing` on init and fall back to `pending.release` in `onInstallStatus()`, posting a notification for `prompt` alongside `confirm(prompt)` so About always shows `"Confirm install"`. (`M`)
  - **Verification:** `AppUpdatesTest` calling `onInstallStatus(STATUS_PENDING_USER_ACTION, promptIntent)` on a fresh `AppUpdates` instance with persisted `PendingUpdate` asserting `UpdateState.Installing(release, promptIntent)`.

### Domain D10 — Cross-Domain Contention & Long-Lived States (3 items)

- **[P1]** `D10-1` — Turning off a language with "Delete files" leaks offline audio packs and wedges the global queue (`L3 × I3`) · **Status:** Done
  - **Verified gap:** `LanguageFiles` (`app/src/main/java/com/vpr/screenlate/languages/LanguageFiles.kt:140-147,174-244`) ignores `OfflineAudioCollections` and `OfflineAudioWork`, stranding multi-GB SQLite packs invisible in `AudioSettingsScreen` (`ShownLanguage` filters to `turnedOn`) and leaving an un-cancellable active `OfflineAudioWorker` blocking every other language (`OfflineAudioWork.kt:116,143`).
  - **Remediation:** Inject `OfflineAudioCollections` and `OfflineAudioWork` into `LanguageFiles` (`isEmpty`, `size`, `delete` cancelling active job + removing packs, `leftovers` surfacing packs for off languages); in `OfflineAudioCard.kt:133-160`, show a Cancel hint/button when `busy && currentForLanguage == null` so any active queue job stays cancellable. (`M`)
  - **Verification:** `LanguageFilesTest` turning off a language with an installed offline-audio pack and active `OfflineAudioWork` job asserting cancellation, pack deletion, and `isEmpty == true`.

- **[P1]** `D10-2` — `OverlayController.onLookupSource()` drops transitions during deferred capture / `retainsContext` and never replays (`L3 × I3`) · **Status:** Done
  - **Verified gap:** `OverlayController.onLookupSource()` (`L2026-2028`) returns early while `deferredCaptureActive || popupNotes.retainsContext`, and `setDeferredCaptureActive(false)` (`L339-352`), `restoreLookupAfterGallery()` (`L362-370`), and `onPreparationRetired` (`L475`) never replay `lookupSources.source.value`, stranding a `FLOATING` bubble on stale `LookupSource.Photo` (breaking subsequent `➕` with `"Photo source changed"`).
  - **Remediation:** Extract `reconcileLookupSource()` in `OverlayController` comparing `scanSource` against `lookupSources.source.value` when `!deferredCaptureActive && !popupNotes.retainsContext`, and call it at the end of `setDeferredCaptureActive(false)`, `restoreLookupAfterGallery()`, and `onPreparationRetired`. (`S`)
  - **Verification:** `OverlayController` unit test simulating `LookupSource.Photo -> Screen` while `deferredCaptureActive`/`retainsContext` is `true`, then clearing the flag and asserting `scanSource` reconciles and docks.

- **[P1]** `D10-4` — Restoring Slovak/Galician/Afrikaans silently enables Czech/Spanish/Dutch and overwrites their settings (`L2 × I3`) · **Status:** Done
  - **Verified gap:** `BackupChoice.chosenLanguages()` (`BackupChoice.kt:70-74`) appends `lookupDictionaryCodes` (`cs`/`es`/`nl`), and `BackupManager` (`L207,350`) feeds that entire set into `chosen: Set<Language>` for profiles/settings (`BackupFormat.kt:275`, `BackupLanguages.kt:29-31`), activating and overwriting unchecked `Czech`/`Spanish`/`Dutch`.
  - **Remediation:** Keep `BackupChoice.chosenLanguages(listed)` for dictionary/model visibility and add `BackupChoice.selectedLanguages(listed)` (without `lookupDictionaryCodes`) for `BackupManager` settings/profiles/`BackupLanguages`/`manifest.languages`, expanding `resourceCodes` with `lookupDictionaryCodes` strictly for dictionary and model filtering. (`S`)
  - **Verification:** `BackupManagerTest` backing up `sk` + `cs` and restoring with only `sk` checked, asserting `Language.CZECH` stays off and its settings stay untouched while `cs` fallback dictionaries remain selectable.

---

## Wave 2 — P2 Watchlist (Low-Frequency / Mild Impact) — 4 items

- **`D7-2`** (`L1 × I3`, Open) — `PhotoViewer.kt:64,88-94,107-113`, `PhotoViewport.kt:54-55`, `PhotoDrawing.kt:16-34`: `detectTransformGestures` forwards unguarded `zoom` into `require(zoom > 0f)` and `decodeDetail()` does not catch `IllegalArgumentException` from an empty edge-rounded `Rect`.
- **`D8-4`** (`L2 × I2`, Open) — `VideoAutoPauseController.kt:145-148`, `OverlayController.kt:769-775`: `pausePlayerAfterPullOut()` discards `PauseOutcome.NO_PERMISSION`, silently disabling auto-pause until the user opens Audio/Popup settings.
- **`D9-1`** (`L2 × I2`, Open) — `AboutScreen.kt:158-167`: Share logs silently swallows `viewModel.logShareIntent()` failures and invokes `startActivity(createChooser(...))` outside `runCatching` (`ActivityNotFoundException` on restricted profiles/stripped ROMs).
- **`D9-3`** (`L2 × I2`, Open) — `AppUpdates.kt:151-161,193-222,267-279`: `cacheDir/updates/update.apk` (35–100 MB) is not deleted after `PackageInstaller` session commit/failure, and `download()` omits a `copied == total` check so truncated streams report `BAD_APK` instead of `NETWORK`.

---

## Unified Implementation Roadmap (Wave 1 + Wave 2 — 6 Batches)

Designed for sequential execution in 1–2 clean implementation sessions (marking each ID `Done` above once tests pass), followed by one consolidated adversarial code review over the full diff:

1. **Batch 1 — Backup, Languages & Storage Hygiene (`7 items`: 2 P0 + 5 P1):** `D1-1` (P0), `D10-3` (P0), `D1-2`, `D1-3`, `D1-4`, `D10-1`, `D10-4`.
2. **Batch 2 — Dictionary Engine, Lookup & Download Resilience (`9 items`: 1 P0 + 8 P1):** `D2-2` (P0), `D2-1`, `D2-3`, `D2-4`, `D2-5`, `D2-6`, `D2-8`, `D2-9`, `D2-10`.
3. **Batch 3 — OCR Native, Accessibility Text & Overlay Capture (`10 items`: 1 P0 + 9 P1):** `D3-1` (P0), `D3-2`, `D3-3`, `D3-4`, `D3-5`, `D3-6`, `D3-7`, `D3-11`, `D3-12`, `D10-2`.
4. **Batch 4 — WebView, Search, Popup & AI Resilience (`7 items`: 2 P0 + 5 P1):** `D4-2` (P0), `D6-1` (P0), `D4-1`, `D4-3`, `D4-8`, `D4-10`, `D6-2`.
5. **Batch 5 — Anki, Word Audio, Crop & Sentence Audio UX (`9 items`: 1 P0 + 8 P1):** `D5-4` (P0), `D5-2`, `D5-3`, `D5-5`, `D5-8`, `D5-10`, `D8-1`, `D8-2`, `D8-3`.
6. **Batch 6 — App UI Flows: Camera & Self-Update (`2 items`: 2 P1):** `D7-1`, `D9-2`.

### Settled Decisions Before Implementation (0 open questions remaining)
1. **`D2-2` (ReDoS `TextReplacement`):** **Settled (2026-12-21)** — pure-Kotlin circuit-breaker + input cap (`256` chars) + bounded pool/semaphore, no extra `re2j` dependency.
2. **`D1-3` (Backup Restore vs active downloads):** **Settled (2026-12-21)** — show confirmation dialog asking to cancel active dictionary/model downloads and restore backup; on confirmation, auto-cancel active imports and await idle before restoring.
