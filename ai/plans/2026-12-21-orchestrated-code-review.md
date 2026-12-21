# Orchestrated Code Review Plan — Post-FMEA Refresh (2026-12-21)

Supersedes [2026-12-07-orchestrated-code-review.md](2026-12-07-orchestrated-code-review.md) and [2026-10-15-full-code-review.md](2026-10-15-full-code-review.md) for the current `features/ai-integration` codebase (70 source languages, 27 interface locales, `core:ocr-mnn`, `core:photos`, `core:media`, `core:ai`, offline word audio collections, dictionary integrity & mirrors, on-screen text selection, redesigned `➕` Add menu & alternative note images, external AI/translator app handoff, and video auto-pause).

**Prerequisite assumption:** The 6 consolidated remediation batches from the 2026-12-21 FMEA audit ([resilience-audit-findings.md](../notes/resilience-audit-findings.md): 7 P0 + 37 P1) are implemented and merged before starting this campaign (Phase 0 checks their completion status so reviewers do not re-report already-tracked FMEA gaps).

Starts only on the owner's explicit command.

## Decisions

Settled with the owner on 2026-12-07 and refreshed on 2026-12-21:

| Topic | Decision |
|---|---|
| Target branch & prerequisite | Current `features/ai-integration` (or `main` once merged), **after** landing the 6 FMEA fix batches in `ai/notes/resilience-audit-findings.md`. |
| Depth split (Full vs. Light Regression Sweep) | **Two tiers of coverage so quota goes where risk actually lives:** (1) **Full-Depth Units (`U1`–`U8`)** for untouched/older core code, happy-path logic not tested by FMEA (C++/JNI, QuickJS glue, 70-language rules, sorter/lookup, cross-module `SettingsKeys`/privacy/backup contracts, R8/CI/`NOTICE`, core overlay/WebView/camera); (2) **Light Regression & Seam Sweep Units (`U9`–`U11`)** on lightweight models for December's heavily audited subsystems (AI + external handoff after 7 review rounds, sentence audio + auto-pause after 2 full audits, redesigned Anki `➕`/crop/gallery/offline audio) — checking integration seams and catching regressions from later edits without redundant line-by-line re-audits. |
| Order & concurrency | **2 waves (11 units total), sequential execution (1–2 active workers at a time)** to avoid rate-limit/burst spikes. Mandatory owner checkpoint after Wave 1 before starting Wave 2. |
| Execution model | **Wave-gated hybrid workflow:** (1) Sequential/paired read-only review workers audit each unit → (2) Independent **Adversarial Skeptic / Verifier** validates every finding against live code and drops false alarms → (3) Concise Russian wave summary presented to the owner for approval & decisions → (4) Fixer applies approved fixes + regression tests in one wave batch → (5) Single full verification gate (Gradle + page tests + `:app:lintVitalRelease` + targeted emulator checks) and wave commit. |
| Severity bar & no numeric cap | **Severity-gated (no arbitrary count cap):** report every verified **Critical, High, and actionable Medium** defect (real bugs, happy-path logic errors, concurrency/lifecycle races, resource/native memory leaks, contract mismatches across non-Gradle seams, privacy/redaction violations, GPL-3.0 boundary leaks, broken invariants). Omit style nitpicks, speculative refactors, and already-tracked open FMEA items. |
| Model lineup | **Default: Gemini** — `Gemini Helium` (direct upgraded successor to `Hydrogen`: faster, ~40% fewer output tokens, stronger bug-finding at the same tier) for light/medium units, runners, and straightforward fixes; **`Gemini 4 Neon` (max)** for deep units and Skeptic verification. **Do NOT use `Gemini 4 Carbon`** (excessive quota burn). **Alternative for ChatGPT/Codex agent environments: GPT 6** (`Luna` / `Terra` / `Sol` with matched efforts). |
| 27 interface locales | **Excluded** from phrasing review (deferred to backlog §3.2). Rely on `TranslationsTest` for structural parity; only flag broken format specifiers, missing keys, or bad escaping if spotted directly in code. |
| Generated & third-party files | Never review line-by-line: `assets/yomitan-language/*.js`, catalog/font/word-count JSONs, Room schema JSONs, `package-lock.json`, `gradlew*`, and upstream submodules (`hoshidicts`, `QuickJS-ng`, `MNN`). Inspect only our bindings, generators, glue, and tests. |
| Excluded dev tools & safety | Skip `tools/audio-probe/`. Never read `keystore.properties` values. Never touch the owner's real AnkiDroid / AnkiWeb collection. |
| Persistent state | Every unit status, verified finding, false alarm, owner decision, and fix commit is recorded directly in this plan file so the campaign can pause/resume across quota resets or sessions with zero re-reading. |

## Universal Review Checklist (given to every worker)

Every worker inspects its assigned files **plus** the listed non-Gradle integration seams (WebView JS bridge, DataStore keys, Room entities/migrations, side files, WorkManager tags/cancellation, Intents, JNI, assets, network) against:

1. **Happy-path correctness & logic bugs:** subtle algorithmic errors, off-by-one/offset mapping (`MappedText`), sorting/grouping invariants (`YomitanSorter`), nullability, state machine transitions, config/orientation changes, post-FMEA regressions.
2. **Concurrency & lifecycle:** coroutine scope ownership, `CancellationException` propagation (never swallowed), mutexes/locks, Main vs IO/Default threading (`docs/architecture.md`), listener/receiver/window leaks.
3. **Resource & native safety:** `Bitmap` recycling, `Closeable`/FD/TempFile cleanup, WebView teardown, JNI UTF-8/byte-array/native-pointer lifetimes, `mmap` bounds.
4. **Cross-module & non-Gradle contracts:** DataStore key completeness (`SettingsKeys` reset & backup coverage for all 70 languages and all December features including AI, external translators, offline audio, bubble aim), JSON payloads (`PageState` / `ScreenlateBridge` / engine), Room migrations, WorkManager tag parsing, R8/ProGuard keep rules for reflection/JNI/`@JavascriptInterface`.
5. **Privacy & security:** `Redaction` enforced on every log path (never log recognized text, looked-up words, note contents, sentences, translations, prompts, AI replies, API keys, or URLs carrying terms); WebView CSP & HTML escaping; intent/URI validation.
6. **Architecture & licensing boundaries:** GPL-3.0 code isolated strictly inside `dictionary:engine-hoshidicts` and `dictionary:render-yomitan`; `core.common.Language` parameterized (no hard-coded Japanese outside Japanese-specific classes); `src/debug/` vs `src/release/` diagnostics isolation; `NOTICE` completeness.
7. **Test gaps & doc drift:** missing regression tests for high-risk logic; material divergence from `docs/architecture.md`, `docs/usage.md`, or `docs/development.md`.

### Structured Finding Schema (mandatory for workers)

Workers emit **only** code-verified findings in this compact schema (no prose padding, no style nitpicks):

```markdown
- **[SEV]** `<Unit>-<N>` — `<Short title>`
  - **Location:** `path/to/File.kt:L120-L145` (and seam `path/to/Caller.kt:L55`)
  - **Category:** `Bug | Race/Lifecycle | Leak/Native | Contract | Privacy/Security | GPL/Arch | Regression | TestGap`
  - **Failure scenario:** Concrete step-by-step trigger and observable user/data impact.
  - **Verification hint:** Exact line/invariant for the skeptical verifier to check.
  - **Fix direction:** Minimal safe fix (or mark `NEEDS_OWNER_DECISION` with options if behavior/UI/default changes).
```

## Phase 0 — Preparation & Prerequisite Check

Run once before Wave 1:

1. Confirm target branch (`git rev-parse --abbrev-ref HEAD`), clean working tree, and verify status of the 6 FMEA batches in [resilience-audit-findings.md](../notes/resilience-audit-findings.md) (record any still-`Open` FMEA IDs in a short exclusion note so workers don't duplicate them).
2. Confirm latest passing baseline from `ai/status.md` (or run Gradle + page tests once if HEAD moved past the last verified commit).
3. Refresh [ai/notes/module-map.md](../notes/module-map.md) if not yet updated for `core:ai`, offline word audio, `DictionaryIntegrity`, `TextSelection*`, `FloatingCaptureBar`, `ImagePickerActivity`, `ExternalTranslatorApps`, 70 languages, and 27 locales.
4. Build exact file manifests for `U1`–`U11` and confirm the concrete `role -> model` table with the owner before starting Wave 1.

## Review Waves & Units (11 Units across 2 Waves)

### Wave 1 — Highest-Value Full-Depth Blind Spots & Release Contracts (5 Full-Depth Units → Owner Checkpoint #1)

Covers the highest-leverage code that was **not** deeply reviewed in December and **not** fully covered by FMEA (happy-path native/language logic, cross-module settings/privacy contracts, and release/R8/licensing invariants):

| Unit | Depth | Scope (paths) | Primary Review Focus | Default Model (Gemini / GPT 6) |
|---|---|---|---|---|
| **U1** | **Full Depth** | `dictionary/engine-hoshidicts` (Kotlin + `cpp/{jni_bridge,form_of,japanese_lookup,CMakeLists.txt,language/*}`), `scripts/yomitan-language/{build.mjs,glue.js,generate-inflections.mjs,own-processors.js,own-transforms.js,mutation-exceptions.mjs,shims/*}` *(skip generated `assets/yomitan-language/*.js`, upstream submodules, and Group 6 transform internals — seams only)* | JNI memory/UTF-8 leaks, `japanese_lookup.cpp` & `form_of.cpp` logic, `form_of.bin`/`headwords.bin` mmap safety, session mutex, QuickJS context lifecycle, GPL-3.0 boundary. | `Gemini 4 Neon (High)` / `GPT 6 Sol (High)` |
| **U2** | **Full Depth** | `dictionary/api` (`DictionaryLookup`, `LookupVariants`, `YomitanSorter`, `FrequencySort`, `PerGeneration`, `ShownResults`, `Transcriptions`, `FormOfTags`, `model/*`, `settings/*`, `registry/*` incl. `DictionaryIntegrity`, `imports/*` incl. `DownloadRouting`, `languages/*`), `app/{dictionaries,lookup}/*` | Happy-path sorting/grouping (`YomitanSorter`, `FrequencySort`, variant merging), Room migrations, WorkManager tag/cancel/retry races, integrity backfill/repair contracts, `withLookup` generation locking. | `Gemini 4 Neon (Medium–High)` / `GPT 6 Terra (High)` |
| **U3** | **Full Depth** | `core/common/{Language.kt,language/*}`, `scripts/chinese-scripts/*` *(Group 6 languages reviewed Dec 5: focus on shared base classes, cross-language invariants, and callers)* | `LanguageSupport` contract violations, `SpacedLanguageSupport`/`SegmentedLanguageSupport`/`HeadwordMarks` logic, `MappedText` offset bugs, hard-coded Japanese leaks in callers across all modules. | `Gemini 4 Neon (Medium–High)` / `GPT 6 Terra (High)` |
| **U4** | **Full Depth** | `core/common` (excl. `language/*` and `Language.kt`), `app/{backup,yomitan}/*`, `app/settings/{SettingsReset*,SettingsKeys*}`, `overlay/fonts/FontBackup` + repo-wide `Redaction` / log-privacy grep | `SettingsKeys` completeness for all new December keys (AI, external translators, offline audio, bubble aim, fine audio controls), `BackupFormat` forward/backward compatibility, `SnapshotDataStore` coherence, strict `Redaction` privacy check across every module's logs. | `Gemini 4 Neon (Medium)` / `GPT 6 Terra (Medium)` |
| **U5** | **Full Depth** | `build-logic/*`, `*.gradle.kts`, `gradle/*`, `.github/*`, `app/src/main/keepRules/*`, `compose-stability.conf`, `NOTICE`, `LICENSE`, `app/{update/*,logs/*,settings/{About*,License*}}`, `scripts/` helpers *(never read `keystore.properties`)* | R8 keep rules (`@JavascriptInterface`, JNI, reflection, serialization), `:app:lintVitalRelease`, `src/debug/` vs `src/release/` diagnostics isolation, `NOTICE` completeness for all bundled/third-party additions, PackageInstaller/update contracts, CI reproducibility. | `Gemini Helium (High)` / `GPT 6 Terra (Medium)` |

**Wave 1 Gate:** Adversarial Skeptic (`Neon High` / `Sol High`) validates all `U1`–`U5` findings → Present concise Russian table + any owner decisions → Fixer batch + unit/page/lint tests + `:app:lintVitalRelease` → Wave 1 commit.

---

### Wave 2 — Remaining Core (Full Depth) + Light Regression Sweeps of December-Audited Subsystems (6 Units → Final Checkpoint)

Separates untouched core areas (`U6`–`U8`, full depth) from recently audited December subsystems (`U9`–`U11`, fast lightweight regression & seam sweep):

| Unit | Depth | Scope (paths) | Primary Review Focus | Default Model (Gemini / GPT 6) |
|---|---|---|---|---|
| **U6** | **Full Depth** | `overlay/{ScreenlateAccessibilityService,OverlayController,OcrStatus,CopyMenuText,ForegroundWindow,BubbleTile*,BubbleKeepAliveService,OverlayIntents,OverlayServiceStatus,ui/*,capture/*,source/*,popup/*,settings/*}` *(skip `Crop*`/`FloatingCaptureBar*` in U9)*, `core/ocr/*`, `core/ocr-mnn/*`, `dictionary/api/imports/ModelInstaller`, `app/{bubble,background,recognition,languages/OcrModels*}`, `scripts/ocr-models/*` | Window z-order & focus flags, coroutine cancellation, bitmap recycling, `ScreenReads` generation races, `CompositeOcr`/`FocusBand`/`SymbolLag`/`PhotoTiles` logic, MNN JNI lifecycle, regression check of `TextSelection*` and `BELOW_FINGER` aim seams. | `Gemini 4 Neon (Medium)` / `GPT 6 Terra (Medium–High)` |
| **U7** | **Full Depth** | `overlay/{web/*,fonts/*,settings/PopupAppearanceRepository,assets/popup/*}` *(skip `audio-editor.*` & `ai-markdown.js` internals — seams only)*, `dictionary/render-yomitan/assets/yomitan-render/*`, `scripts/page-tests/*`, `app/{MainActivity,MainViewModel,ScreenlateApplication,navigation/*,home/*,search/*,ui/*,settings/{Appearance*,AppColors*,Popup*,EInk*,LanguageOptions*,SettingsScreen*,SettingsIndex*,ProblemReport*,Tips*,TipAnimations*,FirstRunIntro*}}` | `@JavascriptInterface` threading & R8 keep rules, `PageState` JSON contract, CSP & HTML escaping/XSS, `whenDrawn` sync, GPL boundary (`render-yomitan`), font serving & CSS sanitization, e-ink fallbacks, NavHost back stacks, scroll/wrap/ⓘ UI rules. | `Gemini Helium (High)` / `GPT 6 Terra (Medium)` |
| **U8** | **Full Depth** | `core/photos/*`, `app/{camera/*,languages/*}`, `overlay/{install/*,ui/Flags*}`, `dictionary/api/{catalog/*,registry/DictionaryUpdates*,imports/{WordfreqDictionary*,MsgPackReader*}}`, `scripts/{catalog,frequency,hanja,flags,freedict,monwn,openrussian,panlex}/*` | CameraX lifecycle & uncancellable capture callback, `PhotoDatabase` Room v1→v3, EXIF/viewport math, `ShareImageActivity` intent validation, catalog v1/v2 parsing, `LanguageSwitch`/`LanguageFiles` cleanup, script determinism. | `Gemini Helium (High)` / `GPT 6 Terra (Medium)` |
| **U9** | **Light Regression & Seam Sweep** *(audited Dec 14–21)* | `core/anki/*`, `overlay/{anki/* (excl. AudioEditor*),ui/{Crop*,FloatingCaptureBar*},translate/*}`, `core/translate/*`, `app/{anki/*,audio/* (word/offline audio),translate/*}`, `anki_media_paths.xml`, `network_security_config.xml` | Fast sanity pass for post-FMEA regressions & integration seams: AnkiDroid IPC/duplicate/colored-HTML contracts, `PendingNoteController`/`FloatingCaptureBar`/`ImagePickerActivity` cleanup, offline word audio DB/worker seams, external translator mutual exclusion & `dock(resumeVideo = false)`. | `Gemini Helium (Medium)` / `GPT 6 Luna (Medium)` |
| **U10** | **Light Regression & Seam Sweep** *(7 review rounds Dec 20–21)* | `core/ai/*`, `app/ai/*`, `overlay/ai/*`, `overlay/assets/popup/ai-markdown.js` (seam check) | Fast sanity pass for post-FMEA regressions & seams only: zero-retry/redirect/LAN/offline invariants, `KeystoreAiSecretStore` fail-closed handling, zero API-key/screen-text leaks in logs/WebView/backups, `BackupSection.AI` / `SettingsSection.AI` consistency, external AI handoff seams. | `Gemini Helium (Medium)` / `GPT 6 Luna (Medium)` |
| **U11** | **Light Regression & Seam Sweep** *(audited Dec 6 & Dec 15)* | `core/media/*`, `overlay/media/*`, `overlay/anki/AudioEditor*`, `overlay/SentenceRecordingControl`, `overlay/assets/popup/audio-editor.*`, `app/audio/{SentenceRecordingCard,SentenceAudioGuide*,VideoAutoPauseCard}` | Fast sanity pass for post-FMEA regressions & seams only: `onTrimMemory`/cold-startup orphan cleanup, `PlaybackCoordinator` ownership, `{sentence-audio}` staging handoff, `RecordingSettings` backup/reset coverage, notification listener lifecycle, and FMEA UX fix seams. | `Gemini Helium (Medium)` / `GPT 6 Luna (Medium)` |

**Wave 2 Gate & Closure:** Adversarial Skeptic (`Neon High` / `Sol High`) validates `U6`–`U11` → Owner approval → Final fixer batch → Full verification gate (`./gradlew assembleDebug testDebugUnitTest lintDebug assembleDebugAndroidTest :build-logic:convention:test :app:lintVitalRelease` + `npm --prefix scripts/page-tests test` + targeted emulator checks on touched UI/overlay paths) → Update `ai/status.md`, `ai/backlog.md` §3.1, and `ai/test-model.md` → Commit & push.

## Model & Effort Routing Matrix (Default: Gemini / Alternative: GPT 6)

Assign models by cognitive bottleneck rather than running maximum effort everywhere.

**Model lineup rules (owner, 2026-12-21):**
- **Default — Gemini (Antigravity):**
  - **`Gemini Helium` (`Medium` / `High`)**: direct upgraded successor to `Hydrogen` (same tier, up to 2× faster, ~40% fewer output tokens, stronger repository bug-finding). Default workhorse for light regression sweeps (`U9`–`U11`), bounded full-depth units (`U5`, `U7`, `U8`), Phase 0 prep, build/test execution, and straightforward fixes.
  - **`Gemini 4 Neon` (`Medium` / `High`)**: maximum tier used in this campaign — reserved for deep native/concurrency/language-rule/contract units (`U1`–`U4`, `U6`) and the **Adversarial Skeptic / Verifier**.
  - **Do NOT use `Gemini 4 Carbon`** (excluded due to excessive quota consumption).
- **Alternative — GPT 6 (when running in a ChatGPT / Codex agent environment):**
  - **`GPT 6 Luna` (`Low` / `Medium`)** ↔ maps to `Gemini Helium (Low / Medium)` for light regression sweeps, Phase 0, and test runners.
  - **`GPT 6 Terra` (`Medium` / `High`)** ↔ maps to `Gemini Helium (High)` / `Gemini 4 Neon (Medium–High)` for medium/deep review units and fixers.
  - **`GPT 6 Sol` (`High`)** ↔ maps to `Gemini 4 Neon (High)` for the deepest native/JNI unit (`U1`) and the Adversarial Skeptic / Verifier.
- **No Claude models** (excluded due to tight quota limits).

| Stage / Role | Effort | Default: Gemini (Antigravity) | Alternative: GPT 6 (ChatGPT/Codex) | Why |
|---|---|---|---|---|
| **Coordinator / Orchestrator** | Medium | `Gemini 4 Neon (Medium)` or `Gemini Helium (High)` | `GPT 6 Terra (Medium)` | Manages plan state, sequential queue, and concise Russian digests without ingesting full modules. |
| **Phase 0 (inventory & `module-map.md` refresh)** | Low–Medium | `Gemini Helium (Low–Medium)` | `GPT 6 Luna (Low–Medium)` | Mechanical file mapping and doc sync. |
| **Deepest Native / Concurrency Unit (`U1`)** | **High** | `Gemini 4 Neon (High)` | `GPT 6 Sol (High)` | C++ JNI memory lifetimes, QuickJS glue, `mmap`, GPL boundary. |
| **Deep Core Units (`U2`, `U3`, `U4`, `U6`)** | **Medium–High** | `Gemini 4 Neon (Medium–High)` | `GPT 6 Terra (Medium–High)` | Multi-module lookup/Room/WorkManager state, 70-language invariants, `SettingsKeys`/privacy, overlay/OCR lifecycles. |
| **Bounded Full-Depth Units (`U5`, `U7`, `U8`)** | **High (light tier)** | `Gemini Helium (High)` | `GPT 6 Terra (Medium)` | Broad UI, WebView, camera, catalog, scripts, and Gradle/R8 review with strong bug-finding and low quota burn. |
| **Light Regression & Seam Sweeps (`U9`, `U10`, `U11`)** | **Medium (light tier)** | `Gemini Helium (Medium)` | `GPT 6 Luna (Medium)` | Fast safety-net pass on recently audited December subsystems; catches regressions cheaply. |
| **Adversarial Skeptic / Verifier (1 per wave)** | **High** *(tiny context!)* | `Gemini 4 Neon (High)` | `GPT 6 Sol (High)` | Reads only cited `file:line` + immediate callers; kills 30–50% false alarms before owner review or fix spend. |
| **Fixer (approved wave fixes + regression tests)** | Medium → High | `Gemini 4 Neon (Medium)` *(or `Gemini Helium (High)` for simple batches)* | `GPT 6 Terra (Medium–High)` | Minimal, idiomatic Kotlin/C++/JS diffs + crisp regression tests in 1 clean session or sequential worker. |
| **Build, Test & Emulator Runner** | Low–Medium | `Gemini Helium (Low–Medium)` | `GPT 6 Luna (Low–Medium)` | Mechanical Gradle/page-test/emulator execution and log parsing. |

### Execution Cadence (Quota-Safe)

1. **Sequential `/swarm` (1 worker at a time, or max 2 on disjoint light units):** avoids burst/RPM limits and lets the owner monitor quota after every unit; kill each read-only worker once it posts its report.
2. **Quota reset safety:** all verified findings and unit states live in this plan file (and on the board), so hitting a 5-hour quota window pauses cleanly and resumes at the exact next unit after reset.
3. **Implementation efficiency:** prefer executing each wave's approved fixes in a single clean fixer pass (or sequential single-repo worker) rather than parallel `workspace="share"` Gradle builds on Windows.

## Progress Tracker

| Wave | Unit | Depth | Scope | Status | Raw Findings | Verified (Crit/High/Med) | False Alarms | Owner Decisions | Fix Commit(s) |
|---|---|---|---|---|---:|---:|---:|---:|---|
| 0 | P0 | Prep | FMEA check + baseline + `module-map.md` refresh + file manifest | Pending | — | — | — | — | |
| 1 | U1 | Full | Dictionary engine, JNI, C++ & QuickJS glue | Pending | | | | | |
| 1 | U2 | Full | Lookup pipeline, Sorter, Registry, Integrity, Mirrors & Imports | Pending | | | | | |
| 1 | U3 | Full | 70-language rules & support framework | Pending | | | | | |
| 1 | U4 | Full | Common, SettingsKeys, Backup, Reset, Yomitan & Privacy/Redaction | Pending | | | | | |
| 1 | U5 | Full | Build, CI, Release, R8, Updates, Logs & `NOTICE` | Pending | | | | | |
| 1 | G1 | Gate | Wave 1 Skeptic Verification, Owner Checkpoint & Fix Batch | Pending | | | | | |
| 2 | U6 | Full | Overlay runtime, Capture, OCR, MNN & On-device models | Pending | | | | | |
| 2 | U7 | Full | Lookup page, WebView bridge, Render, Fonts, Appearance & App shell | Pending | | | | | |
| 2 | U8 | Full | Camera, Photos, Share target, Catalog, Scripts & Languages UI | Pending | | | | | |
| 2 | U9 | Light | Anki export, `➕` menu, Note images, Word/Offline audio & Translators *(regression/seams)* | Pending | | | | | |
| 2 | U10 | Light | AI integration, Keystore & External AI handoff *(regression/seams)* | Pending | | | | | |
| 2 | U11 | Light | Sentence audio, Guide & Video auto-pause *(regression/seams)* | Pending | | | | | |
| 2 | G2 | Gate | Wave 2 Skeptic Verification, Final Fix Batch & Full Verification Gate | Pending | | | | | |

## Verified Findings Log

*(Populated per wave after adversarial verification. Keep raw unverified drafts out of this section.)*

## False Alarms Log

*(One line per rejected candidate so later sessions do not re-report the same non-issue.)*

## Owner Decisions Log

*(Questions raised per wave with options and settled answers.)*

## Changelog

- 2026-12-22: Follow-up on the Dev build. Reproduce the intermittent return from camera history, review similar navigation paths, and fix confirmed issues. Review English settings and guide copy against the implementation, then update confirmed corrections across all locales. Verify, publish the branch commit, and build a minified Dev APK.

- 2026-12-21: Created refreshed post-FMEA code review plan superseding `2026-12-07-orchestrated-code-review.md`: updated for `features/ai-integration` (AI integration, external AI/translator handoff, offline word audio, dictionary integrity & mirrors, on-screen text selection, redesigned `➕` menu & alternative note images), assumed all 6 FMEA fix batches in `ai/notes/resilience-audit-findings.md` land first, split into 8 Full-Depth units + 3 Light Regression & Seam Sweep units across 2 sequential quota-safe waves, removed Claude and Gemini Carbon, adopted `Gemini Helium` (replacing `Hydrogen`) + `Gemini 4 Neon` as default with `GPT 6` (`Luna`/`Terra`/`Sol`) alternative for ChatGPT/Codex environments.
