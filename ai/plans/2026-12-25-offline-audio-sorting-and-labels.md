# Offline Audio Sorting, Duplicate Import Protection, and Popup Labels

**Date:** 2026-12-25  
**Branch:** `features/offline-audio-sorting` (branched off `main` `af23d0d36`)

---

## Decision Table (Binding)

| ID | Topic | Settled Decision |
|---|---|---|
| D1 | Scope of sub-source sorting | Sort **both** installed offline audio packs (when 2+ exist for a language) **and** internal sub-sources inside offline packs (`nhk16`, `shinmeikai8`, `forvo`, `jpod`, `jpod_alternate`, and any custom `entries.source` values discovered in installed SQLite packs). Do **not** add sub-source sorting inside `URL` / `CUSTOM_JSON` sources. |
| D2 | Sorting precedence inside `OFFLINE_COLLECTION` | Sort matched offline clips by `(rank, packIndex, subSourcePriority)`: exact reading match (`rank = 0`) always beats reading-less fallback (`rank = 1`), then user's installed pack order (`collections` order for that language), then user's sub-source order (`AudioSettings.offlineSubSources`, defaulting to `nhk16 → shinmeikai8 → forvo → jpod → jpod_alternate → alphabetical`). |
| D3 | Sub-source order storage & UI | Store per-language `offlineSubSources: List<String> = emptyList()` in `AudioSettings` (automatically covered by `BackupSection.AUDIO` and `SettingsSection.AUDIO` reset) and cache each pack's distinct `sources: List<String> = emptyList()` in `OfflineAudioCollection` (populated at install and lazily backfilled once for pre-existing packs). Show `↑`/`↓` on installed pack rows in `OfflineAudioCard` when `languagePacks.size > 1`, and show the internal sub-source `↑`/`↓` section (plus Reset to default when customized) inside `OfflineAudioCard` when installed packs for the language have `>= 2` distinct sub-sources. |
| D4 | Duplicate archive import protection | Store `sourceSha256: String? = null` and `sourceSize: Long? = null` on `OfflineAudioCollection`. (a) **Exact duplicate content (`sourceSha256` match against a usable installed pack for the same language when `replaces == null`):** reject without creating a duplicate copy and show a clear localized error (*"This audio collection is already imported."*). Pre-check SHA-256 before decompressing whenever `size` matches an existing usable pack's `sourceSize`, avoiding wasted multi-minute TAR.XZ extraction; otherwise compute SHA-256 in the single streaming pass via `DigestInputStream` and verify atomically inside `OfflineAudioCollections.install()`. If the matching-hash pack is broken/missing (`!usable`), auto-replace it instead of rejecting. (b) **Same filename, different content (`replaces == null`):** prompt immediately after picking the file with *"Collection already installed"* → **Replace** / **Add separately** / **Cancel**. If user picks **Add separately** with distinct content, disambiguate the stored name (`"android.db (2)"`). |
| D5 | Popup label for offline audio packs (Variant 1) | When a language has **1** installed offline pack, show the clean localized default source label in the popup audio menu (`Offline audio` / `Офлайн-аудио`, prefixed with `"N. "` when multiple audio sources are configured). When a language has **2+** installed offline packs, show `"Offline audio · <cleanName>"` where archive/database extensions (`.tar.xz`, `.tar.gz`, `.tar.bz2`, `.tar.zst`, `.tgz`, `.txz`, `.zip`, `.db`, `.sqlite`, `.sqlite3`) are stripped case-insensitively while preserving catalog names and `(2)` disambiguation suffixes. Settings continues showing the full filename in `OfflineAudioCard`. |
| D6 | Cache invalidation & privacy | Include `offlineSubSources` in `AudioFinder.ClipKey` and `PopupNotes.onAudioMenu` cache key; pack reordering already mutates `collectionVersions(language)` (`generation` order), invalidating both caches immediately. Never log filenames, clip names, or looked-up words. |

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
