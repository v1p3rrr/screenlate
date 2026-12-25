# Offline Audio Sorting, Duplicate Import Protection, and Popup Labels

**Date:** 2026-12-25  
**Branch:** `features/offline-audio-sorting` (branched off `main` `af23d0d36`)

---

## Decision Table (Binding)

| ID | Topic | Settled Decision |
|---|---|---|
| D1 | Unified mixed audio source sorting | Replace the separate 2-level pack/sub-source sorting inside `OfflineAudioCard` with **one unified "Audio sources" list** (`AudioSettings.sources`) that mixes every installed offline `(collectionId, subSource)` entry freely with online sources (`JapanesePod101`, `Jisho`, `Wiktionary`, `URL`, `CUSTOM_JSON`, `TTS`). Do **not** add sub-source sorting inside `URL` / `CUSTOM_JSON`. |
| D2 | Sorting precedence | Exact reading match (`rank = 0`) still beats reading-less fallback (`rank = 1`); within the same `rank`, clips follow the exact unified order in `AudioSettings.sources`. Consecutive leading offline entries are queried locally before starting any online requests. |
| D3 | Unified source storage, enable/disable & UI | Extend `AudioSource` with backward-compatible fields `collectionId: String = ""`, `subSource: String = ""`, `enabled: Boolean = true`. Legacy single `AudioSource(OFFLINE_COLLECTION)` expands in-place in `AudioSettingsRepository.withCollections()` into per-`(collectionId, subSource)` entries (honoring any previously saved `offlineSubSources`). In the unified list: visually separate every row (`HorizontalDivider` + vertical padding); offline entries show `N. <SubSource>` + subtitle `Offline audio` (1 pack) or `Offline audio · <cleanPackName>` (2+ packs); trailing action slot holds a compact **enable/disable toggle icon button** (`ic_visibility` / `ic_visibility_off`) in the exact same column as online sources' delete (`ic_delete`) button. When **Offline collections only** is ON, online sources (excluding offline entries & TTS) appear dimmed/greyed out with a short note while keeping `↑`/`↓` and edit/delete usable. |
| D4 | Duplicate archive import protection | Store `sourceSha256: String? = null` and `sourceSize: Long? = null` on `OfflineAudioCollection`. (a) **Exact duplicate content (`sourceSha256` match against a usable installed pack for the same language):** reject without creating a duplicate copy and show a clear localized error. Pre-check SHA-256 before decompressing whenever `size` matches an existing usable pack's `sourceSize`; otherwise compute SHA-256 in the single streaming pass via `DigestInputStream` and verify atomically inside `OfflineAudioCollections.install()`. If the matching-hash pack is broken/missing (`!usable`), auto-replace it instead of rejecting. (b) **Same filename, different content (`replaces == null`):** validate archive magic header first so invalid files fail immediately instead of asking Replace/Add separately; if valid, prompt with *"Collection already installed"* → **Replace** / **Add separately** / **Cancel** (disambiguating `"android.db (2)"` when adding separately). |
| D5 | Popup label for offline audio packs (Variant 1) | When a language has **1** installed offline pack, show `Offline audio` / `Офлайн-аудио` (prefixed with `"N. "` when multiple audio sources are configured). When a language has **2+** installed offline packs, show `"Offline audio · <cleanName>"` where archive/database extensions (`.tar.xz`, `.tar.gz`, `.tar.bz2`, `.tar.zst`, `.tgz`, `.txz`, `.tbz2`, `.tar`, `.zip`, `.db`, `.sqlite`, `.sqlite3`) are stripped case-insensitively while preserving catalog names and `(2)` disambiguation suffixes. Settings `OfflineAudioCard` continues showing the full filename. |
| D6 | Cache invalidation & privacy | `AudioSettings.sources` already enters `AudioFinder.ClipKey` and `PopupNotes.onAudioMenu` cache key; reordering, toggling, adding, or removing any offline `(collectionId, subSource)` immediately invalidates both caches. Never log filenames, clip names, or looked-up words. |
| D7 | Universal archive containers & layout detection | Decouple archive container from internal content layout in `OfflineAudioImport` with zero new dependencies: support `.tar.xz`, `.tar.gz`/`.tgz`, `.tar.bz2`/`.tbz2`, `.tar`, `.zip`, and `.db`/`.sqlite`. Auto-detect Japanese Local Audio layout (`nhk16_files/`, `jpod_files/`, `shinmeikai8_files/`, `forvo_files/`, `jmdict_forms.json`) vs Forvo `<speaker>/<word>.<ext>` layout in **both** TAR-based containers and ZIP. Reject non-audio ZIPs (APKs with `AndroidManifest.xml`, Yomitan dictionaries with `index.json` + `term_bank_*.json`/`kanji_bank_*.json`, Screenlate backups with `manifest.json`). Update format hints and help dialogs across all 27 locales. |
| D8 | Import performance & storage cleanup | Speed up archive conversion: skip redundant full-DB `PRAGMA quick_check(1)` for archives built locally by `LocalAudioArchive` (keep full `quick_check(1)` for external/downloaded `.db`, always verify schema + `MediaExtractor` clip playability); configure staging SQLite with `PRAGMA page_size = 16384`, `PRAGMA temp_store = MEMORY`, `PRAGMA cache_size = -32768`, `PRAGMA locking_mode = EXCLUSIVE`; use a compiled `SQLiteStatement` for `media_info` in `ajtIndex`; read TAR entries directly into exact-sized `ByteArray`; buffer decompressed stream (`256 KiB`) and pipeline TAR reading ↔ SQLite clip inserts with a bounded queue (`<= 32` items / `<= 4 MiB`); reuse a single `Inflater(true)` in `ForvoZipReader`. Storage cleanup: on pack remove/replace, immediately delete materialized `${generation}-*` files in `cacheDir/audio/local/` and any SQLite `-journal`/`-wal`/`-shm` sidecars; also clean `-wal`/`-shm`/`.partial.zip` in `install()` `finally`. |
| D9 | Unified offline audio import errors & visible AlertDialog | Unify all offline audio error variants (`queueError`, `workerError`, `removeFailed`) into one consistent error state/mapper (`OfflineAudioError`) with clean localized copy. Show a prominent **`AlertDialog`** whenever an import/replace/download/remove fails so errors (such as tapping *Import replacement* at the top of the card and picking an invalid image) are immediately visible regardless of scroll position; also show a compact dismissible error banner at the **top** of `OfflineAudioCard` if the dialog is dismissed or reopened. Never silently drop an enqueue when `!readyToQueue()` or permission fails; pre-check magic bytes before filename conflict prompt. |
| D10 | Determinate, throttled foreground progress notifications | Sync foreground notification progress bars with in-app percentages in both `OfflineAudioWorker` and `DictionaryImportWorker`. Update via `NotificationManager.notify()` after initial `setForeground()` with strict throttling (stage change OR `percent` changed by >= 1% AND >= 500 ms elapsed; <= 2 updates/sec, <= 100 updates per job), zero extra coroutines/timers, zero Activity references, guarded by `areNotificationsEnabled()` and `SecurityException` catch. Use `.setProgress(100, percent, false)` + percentage/byte text when total is known, and `.setProgress(0, 0, true)` only during indeterminate stages (validation, registration, unknown total). |
| D11 | Third-party attribution notices | Explicitly state from first glance that dictionaries, on-device OCR models, and offline audio packs are **third-party** works created and maintained by their respective authors under their own licenses (not authored by Screenlate): in `AboutScreen`, `DictionariesScreen` catalog header, `OcrModelsSettings` info/dialog, `OfflineAudioCard` / help dialog, `README.md`, and `docs/usage.md` (all 27 locales updated). |

### Changelog
- **2026-12-25 (follow-up):** Updated `D1`–`D6` to unified mixed offline+online audio source sorting with per-sub-source enable/disable toggle and visual row separation; added `D7`–`D11` for universal archive containers, import speed optimizations + storage cleanup, unified error dialog, determinate throttled progress notifications, and third-party notices.

---

## Architecture & File Map

### 1. Core Audio Data & Ordering (`:core:anki`)
- `OfflineAudioOrdering.kt` (new pure helper):
  - `DEFAULT_SUB_SOURCES`, `defaultSubSourcePriority(source)`, `subSourcePriority(source, savedOrder)`, `orderedSubSources(installedSources, savedOrder)`, `subSourceLabel(source)`, `cleanCollectionName(name)`, `offlinePopupSourceLabel(collectionName, packCount, defaultLabel)`, `disambiguateCollectionName(baseName, existingNames)`.
- `OfflineAudioDatabase.kt`:
  - Add `distinctSources(): List<String>` (`SELECT DISTINCT substr(source, 1, 120) FROM entries WHERE source IS NOT NULL AND source != ''`), sorted with `OfflineAudioOrdering.defaultSubSourcePriority`.
  - Add top-level `internal fun readOfflineAudioSources(file: File): List<String>`.
- `OfflineAudioCollections.kt`:
  - Extend `OfflineAudioCollection` with backward-compatible defaults: `val sources: List<String> = emptyList()`, `val sourceSha256: String? = null`, `val sourceSize: Long? = null`.
  - Add `class DuplicateOfflineAudioException : IOException("Offline audio collection is already imported")`.
  - Update `install(...)` to accept `sourceSha256: String? = null`, `sourceSize: Long? = null`, populate `sources` via injectable `readSources`, reject `replaces == null` when a usable pack for `language` already has the same `sourceSha256` (or auto-replace if that matching-hash pack is broken/missing), and disambiguate duplicate display names when adding separately.
  - Add `suspend fun move(id: String, delta: Int)` to reorder packs within the same `language` atomically.
  - Add `fun hasDuplicateSource(language: Language, sha256: String): Boolean` and `fun hasMatchingSourceSize(language: Language, size: Long): Boolean` for fast pre-extraction duplicate detection in `OfflineAudioWorker`.
  - Add `fun availableCount(language: Language): Int` for Variant 1 popup labeling.
  - Update `matches(index, source, term, reading, language, preferredSubSources: List<String> = emptyList())` to sort by `(match.rank, packIndex, OfflineAudioOrdering.subSourcePriority(match.source, preferredSubSources))`.
  - Lazily backfill `sources` once for already-installed packs where `sources.isEmpty()` and the database is usable.
- `AudioSettings.kt`:
  - Add `val offlineSubSources: List<String> = emptyList()` to `AudioSettings`.
- `AudioFinder.kt`:
  - Include `offlineSubSources` in `ClipKey`, pass `profile.offlineSubSources` to `offlineCollections.matches(...)`, and expose `fun offlineCollectionCount(language: Language): Int`.

### 2. Settings UI & Import Worker (`:app`)
- `OfflineAudioWork.kt`:
  - Add `suspend fun move(id: String, delta: Int)` delegating to `collections.move(id, delta)`.
  - Add `suspend fun readDisplayName(uri: Uri): String?` for instant pre-import filename check.
- `OfflineAudioWorker.kt`:
  - Add `const val DUPLICATE = "duplicate"`.
  - In `importFile(uri, language)`:
    - If `replaces == null`, `size != null`, and `collections.hasMatchingSourceSize(language, size)` → stream-hash `uri` first; if `collections.hasDuplicateSource(language, sha256)` → throw `DuplicateOfflineAudioException()` immediately before decompression!
    - Stream through `DigestInputStream(input, MessageDigest.getInstance("SHA-256"))` during `OfflineAudioImport.write(...)` so SHA-256 is computed in one pass and passed to `collections.install(..., sourceSha256, sourceSize)`.
    - Catch `DuplicateOfflineAudioException` → `failure(DUPLICATE, downloadPackId)`.
- `AudioSettingsViewModel.kt`:
  - Add `moveOfflineCollection(id: String, delta: Int)`, `moveOfflineSubSource(index: Int, delta: Int)`, `resetOfflineSubSources()`, and `resolveImportConflict(uri: Uri, language: Language)` (checks filename match against installed manual collections).
- `OfflineAudioCard.kt`:
  - When `languagePacks.size > 1`, show `↑` / `↓` buttons on each pack row (disabled when `busy`).
  - When distinct installed sub-sources for `language` have `size >= 2`, show **"Source order inside collections"** with numbered rows, `↑` / `↓`, and **Reset** (enabled only when customized).
  - Map `OfflineAudioWorker.DUPLICATE` to `R.string.audio_pack_duplicate`.
  - On `OpenDocument` result for "Import collection" (`replaces == null`), check for filename conflict → show **Replace / Add separately / Cancel** `AlertDialog` if matched, else enqueue directly.

### 3. Popup Audio Menu (`:overlay`)
- `PopupNotes.kt`:
  - Include `settings?.offlineSubSources` in `onAudioMenu` cache key.
  - Update `sourceLabel(candidate, sourceCount, offlinePackCount)` to use `OfflineAudioOrdering.offlinePopupSourceLabel(candidate.offline.collectionName, offlinePackCount, context.getString(R.string.overlay_audio_offline))`.

### 4. Localization (All 27 Locales) & Docs
- `:app` (`values*/offline_audio.xml`, all 27 locales):
  - `audio_pack_duplicate`
  - `audio_pack_conflict_title`
  - `audio_pack_conflict_message` (`%1$s`)
  - `audio_pack_conflict_replace`
  - `audio_pack_conflict_add_separate`
  - `audio_pack_sub_sources_title`
  - `audio_pack_sub_sources_hint`
- `:overlay` (`values*/strings.xml`, all 27 locales):
  - `overlay_audio_offline` ("Offline audio" / "Офлайн-аудио")
- Update `docs/usage.md`, `ai/test-model.md`, `ai/backlog.md`, `ai/status.md`.

---

## Verification Plan
1. Unit tests (`:core:anki`, `:overlay`, `:app`):
   - `OfflineAudioOrderingTest`: default priority, custom order, unknown sub-sources, name cleaning (`.tar.xz`, `.zip`, `.db`, `(2)` suffix, catalog names), Variant 1 labels (1 pack vs 2+ packs), name disambiguation.
   - `OfflineAudioCollectionsTest`: pack reordering (`move`), multi-language isolation on `move`, `matches()` ordering by `(rank, packIndex, subSourcePriority)`, `DuplicateOfflineAudioException` on matching `sourceSha256`, auto-replace broken pack with matching `sourceSha256`, same-name different-content disambiguation (`(2)`), backward-compatible JSON without `sources`/`sourceSha256`/`sourceSize`.
   - `AudioFinderTest` / `AudioSettingsTest`: `ClipKey` invalidation on `offlineSubSources` and pack-order changes, `AudioSettings` serialization/defaults & `SharedAudioSettings` preservation.
   - `TranslationsTest`: all 27 locales XML + placeholders + completeness.
2. Android instrumented test on API 30 (`Screenlate_API30_x86`):
   - Real SQLite `OfflineAudioDatabase.distinctSources()`, `OfflineAudioCollections.install` + `move` + `matches` + duplicate SHA-256 rejection + broken-pack auto-repair + lazy `sources` backfill on pre-existing DB!
3. Iterative adversarial code review rounds until **0 CRITICAL, 0 HIGH**.
4. Full Gradle verification gate (`assembleDebug testDebugUnitTest lintDebug assembleDebugAndroidTest :build-logic:convention:test :app:lintVitalRelease`) + JS tests (`npm --prefix scripts/page-tests test`).
5. Minified ARM64 Dev APK (`com.vpr.screenlate.debug`, R8, diagnostics, signature v2, `zipalign`, `check-dex-method-sizes.py`, SHA-256 + R8 mapping).
6. Push `features/offline-audio-sorting` to `origin`.
