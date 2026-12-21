# Orchestrated Full-Repository Code Review Plan (2026-12-07)

Supersedes [2026-10-15-full-code-review.md](2026-10-15-full-code-review.md) for the current unified codebase (70 source languages, 27 interface locales, `core:ocr-mnn`, `core:photos`, `core:media`, video auto-pause, Tips/FirstRun, ReleaseNotesMarkdown, and `src/debug/` vs `src/release/` diagnostics isolation).

Designed specifically to be executed by a **dedicated orchestrator session** that delegates read-only code inspection to focused subagents, verifies findings adversarially before surfacing them, and batches fixes + verification per wave to maximize bug-finding quality while controlling token spend and owner review burden.

Starts only on the owner's explicit command.

## Decisions

Settled with the owner on 2026-12-07:

| Topic | Decision |
|---|---|
| Target branch & snapshot | Unified current codebase (`codex/sentence-audio-recording`, or `main` once merged). No `main` vs `languages/main` dual-branch porting. |
| Recently reviewed deltas | Branches that already passed independent two-axis reviews (`codex/sentence-audio-recording` + `exp/video-auto-pause` on 2026-12-06; `languages/group-6` on 2026-12-05) are **not** re-audited line-by-line internally; review their **integration boundaries and seams** into the rest of the codebase only. |
| Order & granularity | **Risk-prioritized waves with grouped small modules** — 14 review units across 3 waves (replacing 20 separate runs). Mandatory owner checkpoint after Wave 1 (and after each wave) to assess signal-to-noise before continuing. |
| Execution model (token & correctness optimal) | **Wave-gated hybrid workflow:** (1) Parallel read-only review workers audit each unit in a wave → (2) Independent skeptical verifier validates every finding against live code and drops false alarms → (3) Concise wave summary presented to the owner for approval & design decisions → (4) Fixer applies approved fixes + regression tests in one wave batch → (5) Single full verification gate (Gradle + page tests + targeted emulator checks) and wave commits/push. |
| Severity bar | **Critical, High, and actionable Medium** only: real bugs, concurrency/lifecycle races, resource/native memory leaks, contract mismatches across non-Gradle seams, privacy/redaction violations, GPL-3.0 boundary leaks, and broken invariants. No stylistic nitpicks or speculative refactoring. |
| 27 interface locales | **Excluded** from this review (deferred to backlog §3.2). Rely on `TranslationsTest` for structural checks; only flag an obvious technical defect (broken format specifier, missing key, wrong escaping) if encountered directly while reading code. |
| Generated & third-party files | Never review line-by-line: `assets/yomitan-language/*.js`, catalog/font/word-count JSONs, Room schema JSONs, `package-lock.json`, `gradlew*`, and upstream submodules (`hoshidicts`, `QuickJS-ng`, `MNN`). Inspect only our bindings, generators, glue, and tests. |
| Excluded dev tools | Skip `tools/audio-probe/` (development-only standalone probe excluded from app dependencies). Never read `keystore.properties` values. Never touch the owner's real AnkiDroid / AnkiWeb collection. |
| Persistent state | Every unit status, verified finding, false alarm, owner decision, and fix commit is written directly into this plan file so the campaign can pause/resume across sessions with zero re-reading. |

## Codebase Baseline (measured 2026-12-07)

- **Meaningful hand-written code (prod + scripts + tests):** ~132,400 SLOC (~80,100 prod + ~52,300 tests across ~1,060 files).
- **Android XML (27 locales, drawables, manifests):** ~71,600 SLOC (excluded from line-by-line review except manifests, `network_security_config.xml`, `anki_media_paths.xml`, `log_paths.xml`, `data_extraction_rules.xml`, accessibility config, and code-referenced keys).
- **Hand-written configs (`.yml`, `.toml`, `.properties`, `CMakeLists.txt`, `.pro`, `.conf`):** ~670 SLOC.
- **Excluded generated/data assets:** ~32,600 SLOC (catalog JSONs, bundles, locks, Room schemas, Gradle wrapper).

## Orchestration Architecture

### Why this workflow saves tokens without sacrificing depth

1. **Orchestrator stays lean:** The main session never reads whole modules into its own context. It owns only the plan, file manifests, worker prompts, verified findings, owner Q&A, and commit checkpoints.
2. **Sharded read-only workers:** Units above ~5,500 prod SLOC are split into 2 parallel read-only subagents along natural architectural seams, keeping each worker's context focused and avoiding lossy compaction.
3. **Adversarial verification before owner review:** Every raw finding passes through a dedicated skeptical verifier (reading only the cited `file:line` and immediate callers/callees). Historically this removes 30–50% false positives before wasting owner attention or fixer tokens.
4. **Batched fixes and builds per wave:** Running full `./gradlew assembleDebug testDebugUnitTest lintDebug assembleDebugAndroidTest :build-logic:convention:test :app:lintVitalRelease`, page tests, and emulator suites **once per wave** (3–4 times total instead of 14–20) eliminates redundant build overhead and prevents cross-module fix thrashing.

### Universal Review Checklist (given to every worker)

Every worker inspects its assigned files **plus** the listed non-Gradle integration seams (WebView JS bridge, DataStore keys, Room entities/migrations, side files, WorkManager tags/cancellation, Intents, JNI, assets, network) against:

1. **Correctness & edge cases:** nullability, state machine transitions, process death, config/orientation changes, empty/corrupt inputs, partial failure recovery.
2. **Concurrency & lifecycle:** coroutine scope ownership, cancellation propagation (`CancellationException` never swallowed), mutexes/locks, Main vs IO/Default threading (`docs/architecture.md`), listener/receiver/window leaks.
3. **Resource & native safety:** `Bitmap` recycling, `Closeable`/FD/TempFile cleanup, WebView teardown, JNI UTF-8/byte-array/native-pointer lifetimes, mmap safety.
4. **Cross-module & non-Gradle contracts:** DataStore key consistency (`SettingsKeys`, per-language `<key>_<code>`, reset & backup coverage), JSON payloads (`PageState` / `ScreenlateBridge` / engine), Room migrations, WorkManager tag parsing, R8/ProGuard keep rules for reflection/JNI/`@JavascriptInterface`.
5. **Privacy & security:** `Redaction` enforced on every log path (never log recognized text, looked-up words, note contents, sentences, translations, or URLs carrying terms); WebView CSP & HTML escaping; intent validation.
6. **Architecture & licensing boundaries:** GPL-3.0 code isolated strictly inside `dictionary:engine-hoshidicts` and `dictionary:render-yomitan`; `core.common.Language` parameterized (no hard-coded Japanese outside Japanese-specific classes); `src/debug/` vs `src/release/` diagnostics isolation.
7. **Test gaps & doc drift:** Missing regression coverage for high-risk logic; material divergence from `docs/architecture.md`, `docs/usage.md`, or `docs/development.md`.

### Structured Finding Schema (mandatory for workers)

Workers must emit **only** findings with concrete evidence in this compact schema (no prose padding, no style nitpicks):

```markdown
- **[SEV]** `<Unit>-<N>` — `<Short title>`
  - **Location:** `path/to/File.kt:L120-L145` (and seam `path/to/Caller.kt:L55`)
  - **Category:** `Bug | Race/Lifecycle | Leak/Native | Contract | Privacy/Security | GPL/Arch | TestGap`
  - **Failure scenario:** Concrete step-by-step trigger and observable user/data impact.
  - **Verification hint:** Exact line/invariant for the skeptical verifier to check.
  - **Fix direction:** Minimal safe fix (or mark `NEEDS_OWNER_DECISION` with options if behavior/UI/default changes).
```

## Phase 0 — Preparation & Map Refresh

Run once before Wave 1:

1. Verify current branch (`git rev-parse --abbrev-ref HEAD`), clean working tree (`git status -s`), and confirm target branch with the owner if `codex/sentence-audio-recording` has not yet been merged to `main`.
2. Run a single baseline health check (or confirm from latest `ai/status.md` if HEAD matches the verified commit):
   - Host Gradle + unit tests + lint + convention tests + page tests.
3. Refresh [ai/notes/module-map.md](../notes/module-map.md) so the architectural reference matches the current repo:
   - Add `core:ocr-mnn`, `overlay/media` (video auto-pause + notification listener), multi-window capture, `japanese_lookup.cpp`, `TipsScreen`/`FirstRunIntroScreen`/`TipAnimations`, `ReleaseNotesMarkdown`, `LanguageOrder`, and `src/debug/` vs `src/release/` diagnostics isolation.
   - Update 14 locales → 27 locales and 70 source languages; remove obsolete `main` vs `languages/main` dual-branch instructions.
4. Generate exact file lists per unit (`U1`–`U14`) so no tracked code file is accidentally skipped or double-reviewed.

## Review Waves & Units (14 Units)

### Wave 1 — Critical Core & Highest-Risk Seams (5 units → Owner Checkpoint #1)

Highest blast radius: window lifecycles, JNI/native memory, Room/WorkManager state, WebView XSS/IPC, and settings/backup corruption.

| Unit | Maps to `module-map` | Scope (paths) | Est. SLOC (prod / test) | Sharding | Primary Seam Risks |
|---|---|---|---:|---|---|
| **U1** | 14 (Overlay runtime & capture) | `overlay/{ScreenlateAccessibilityService,OverlayController,OcrStatus,CopyMenuText,ForegroundWindow,BubbleTile*,BubbleKeepAliveService,OverlayIntents,OverlayServiceStatus}`, `overlay/{ui,capture,source,popup,settings}/*`, `app/{bubble,background}/*`, overlay manifest/service XML | ~6.3k / ~3.9k | **2 workers:** (a) `OverlayController + ui + popup`; (b) `service + capture + source + settings + app/{bubble,background}` | Window z-order & focus flags, coroutine cancellation, bitmap recycling, `ScreenReads` generation races, multi-window/PiP capture, OEM background behavior. |
| **U2** | 5 (Engine, JNI & QuickJS glue) | `dictionary/engine-hoshidicts` (Kotlin + `cpp/{jni_bridge,form_of,japanese_lookup,CMakeLists.txt,language/*}`), `scripts/yomitan-language/{build.mjs,glue.js,generate-inflections.mjs,own-processors.js,own-transforms.js,mutation-exceptions.mjs,shims/*}`. *Skip generated `assets/yomitan-language/*.js`, upstream submodules, and Group 6 transform internals (seams only).* | ~8.7k / ~5.9k | **2 workers:** (a) Kotlin + C++ JNI/`japanese_lookup`/mmap; (b) `scripts/yomitan-language` glue/processors/transforms | JNI memory/UTF-8 leaks, `form_of.bin`/`headwords.bin` mmap bounds, session mutex & threading, GPL-3.0 boundary, QuickJS context lifecycle. |
| **U3** | 6 & 7 (Lookup, Registry & Imports) | `dictionary/api/{DictionaryLookup,LookupVariants,YomitanSorter,FrequencySort,PerGeneration,ShownResults,Transcriptions,FormOfTags,model/*,settings/*,registry/*,imports/*,languages/*}` (excl. `catalog/*`, `Wordfreq*`, `MsgPack*`, `DictionaryUpdates`), `app/{dictionaries,lookup}/*` | ~8.0k / ~4.7k | **2 workers:** (a) Lookup pipeline + Sorter + ReadingIndex/Tags + LookupSettings; (b) Room registry + WorkManager imports + Dictionaries UI | Room migrations, WorkManager tag/cancel/retry races, resumable download staging, `withLookup` generation locking, partial-dir repair, `YomitanBackup` zip safety. |
| **U4** | 10 (Lookup page, WebView bridge & Render) | `overlay/web/*`, `overlay/assets/popup/*` *(skip `audio-editor.*` internals; check host IPC seams only)*, `dictionary/render-yomitan/assets/yomitan-render/*`, `overlay/src/test/js/*`, `dictionary/render-yomitan/src/test/js/*`, `scripts/page-tests/*`, `scripts/popup-eval.mjs` | ~5.6k / ~2.9k | **2 workers:** (a) `LookupPage`/`PageState` + `render-yomitan`; (b) `overlay/assets/popup/*` + page tests | `@JavascriptInterface` threading & R8 keep rules, `PageState` JSON contract, CSP & HTML escaping/XSS, `whenDrawn` sync, GPL boundary. |
| **U5** | 2 & 17 (Common, Settings, Backup, Reset & Yomitan Import) | `core/common` (excl. `language/*` and `Language.kt`), `app/{backup,yomitan}/*`, `app/settings/{SettingsReset*,SettingsKeys*}`, `overlay/fonts/FontBackup` | ~4.7k / ~2.4k | **1 worker** | `SnapshotDataStore` corruption/caching, `SettingsKeys` completeness across all repos & per-language keys, `Redaction` coverage, backup forward/backward compatibility, `src/debug/` vs `src/release/` diagnostics isolation. |

**Wave 1 Gate:** Skeptical Verifier deduplicates & validates all U1–U5 findings → Present compact Wave 1 table + owner decisions → Owner approves fixes & confirms proceeding to Wave 2 → Fixer batch + unit/page/lint tests + targeted emulator checks (overlay/popup/dictionaries) → Commit & push.

---

### Wave 2 — Feature Subsystems & Recent-Branch Seams (5 units → Owner Checkpoint #2)

| Unit | Maps to `module-map` | Scope (paths) | Est. SLOC (prod / test) | Sharding | Primary Seam Risks |
|---|---|---|---:|---|---|
| **U6** | 4 (OCR, On-device models & MNN) | `core/ocr/*`, `core/ocr-mnn/*`, `dictionary/api/imports/ModelInstaller`, `app/{recognition/*,languages/OcrModels*,debug/{OcrTest*,ImageViewer*}}`, `scripts/ocr-models/*` | ~4.7k / ~3.4k | **1–2 workers** (`core/ocr` + `core/ocr-mnn` JNI vs model installer/UI/scripts) | MNN JNI native lifecycle & thread safety, `CompositeOcr` draft→final race & `FocusBand`, Lens protobuf/prewarm, `PhotoTiles`/`PhotoAssembly` provenance, model install/delete races. |
| **U7** | 11 (Anki export & Crop) | `core/anki/*` (excl. `audio/*`), `overlay/anki/*` (note/crop parts), `overlay/ui/Crop*`, `app/anki/*`, `anki_media_paths.xml` | ~4.0k / ~3.4k | **1 worker** | AnkiDroid ContentProvider permissions & failure recovery, duplicate detection vs field overwrite rules, `FileProvider` temp cleanup, `{sentence-translation}`/`{sentence-audio}` staging. |
| **U8** | 19 (Camera & Photos) | `core/photos/*`, `app/camera/*`, `ShareImageActivity` / `MainActivity` share handling | ~4.6k / ~4.6k | **1 worker** | CameraX lifecycle & uncancellable capture callback, Room v1→v3 migrations, no-backup atomic progress files, EXIF/viewport math, `LookupSources` overlay transitions. |
| **U9** | 12 & 13 (Word Audio & Sentence Translation) | `core/anki/audio/*`, `app/audio/*` (word audio + local network permission), `network_security_config.xml`, `core/translate/*`, `overlay/translate/*`, `app/translate/*`, `scripts/translation/*` | ~4.1k / ~3.7k | **1 worker** | Network stalls/timeouts, Android 17 local-network/cleartext checks, `AudioPlayer`/TTS focus, `SentenceTranslator` cascade/cache & strict log privacy. |
| **U10** | 20 + Auto-pause (**SEAMS ONLY**) | Integration boundaries of `core/media/*`, `overlay/media/*`, `overlay/anki/AudioEditor*`, `overlay/SentenceRecordingControl`, `app/audio/SentenceRecordingCard` into `ScreenlateApplication`, `OverlayController`, `PopupController`, `PopupNotes`, `core:anki`, `BackupFormat`, `SettingsReset`, `SettingsIndex`. *(Internal logic already audited 2026-12-06; skip `tools/audio-probe`.)* | ~1.5k seam focus (of ~7.2k) | **1 worker** | `onTrimMemory`/cold-startup orphan cleanup, `dismissPopup`/`dock(resumeVideo = false)`, `{sentence-audio}` handoff, `RecordingSettings` backup/reset exclusion, notification listener lifecycle. |

**Wave 2 Gate:** Skeptical Verifier validates U6–U10 findings → Owner approval → Fixer batch + unit/page/lint tests + targeted emulator checks (camera/Anki/audio seams) → Commit & push.

---

### Wave 3 — Language Rules, Catalog/Scripts, UI Shell & Release Infra (4 units → Final Checkpoint)

| Unit | Maps to `module-map` | Scope (paths) | Est. SLOC (prod / test) | Sharding | Primary Seam Risks |
|---|---|---|---:|---|---|
| **U11** | 3 (Language support — 70 languages) | `core/common/{Language.kt,language/*}`, `scripts/chinese-scripts/*`. *(Group 6 languages reviewed 2026-12-05: focus on shared base classes, cross-language invariants, and "no hard-coded Japanese" callers.)* | ~4.6k / ~5.8k | **1–2 workers** (base framework + CJK/RTL/script rules vs remaining language classes) | `LanguageSupport` contract violations, `SpacedLanguageSupport`/`SegmentedLanguageSupport`/`HeadwordMarks` edge cases, `MappedText` offset bugs, hard-coded Japanese leaks in callers. |
| **U12** | 8 & 9 (Catalog, Build Scripts & Languages UI) | `dictionary/api/{catalog/*,registry/DictionaryUpdates*,imports/{WordfreqDictionary*,MsgPackReader*}}`, `app/languages/*`, `overlay/{install/LanguageInstallation*,ui/Flags*}`, `scripts/{catalog,frequency,hanja,flags,freedict,monwn,openrussian,panlex}/*` | ~5.7k / ~3.4k | **2 workers:** (a) App Languages UI + `LanguageInstallation` + `DictionaryCatalog`/`Wordfreq`; (b) Offline build/catalog Python & MJS scripts | Catalog v1/v2 parsing & fallback compatibility, language disable cleanup (dictionaries + OCR models), first-run settle, script determinism & error handling. |
| **U13** | 15 & 16 (Appearance, Fonts & App Shell) | `overlay/fonts/*`, `overlay/settings/PopupAppearanceRepository`, `app/{MainActivity,MainViewModel,ScreenlateApplication,navigation/*,home/*,search/*,ui/*,settings/{Appearance*,AppColors*,Popup*,EInk*,LanguageOptions*,SettingsScreen*,SettingsIndex*,ProblemReport*,Tips*,TipAnimations*,FirstRunIntro*}}`. *(27-locale translation quality excluded; rely on `TranslationsTest`.)* | ~7.9k / ~2.0k | **2 workers:** (a) Fonts, CSS injection & Appearance; (b) App shell, Navigation, Home, Search, Tips & UI rules | WebView font serving & CSS sanitization, e-ink mode contrast/static fallbacks, NavHost back stacks, home problem card staleness, scroll/wrap/ⓘ UI rules. |
| **U14** | 1 & 18 (Build, CI, Release, Updates, About & Logs) | `build-logic/*`, `*.gradle.kts`, `gradle/*`, `.github/*`, `app/{update/*,logs/*,settings/{About*,License*}}`, `app/src/main/keepRules/*`, `compose-stability.conf`, `NOTICE`, `LICENSE`, helper scripts in `scripts/`. *(Never read `keystore.properties`.)* | ~3.3k / ~0.4k | **1 worker** | R8 keep rules & release vital lint, `-Pscreenlate.diagnostics` release isolation, PackageInstaller/updater asset expectations, `LogExport` redaction, `NOTICE` completeness, CI reproducibility. |

**Wave 3 Gate & Closure:** Skeptical Verifier validates U11–U14 → Owner approval → Final fixer batch → Full verification gate (Gradle debug + unit + lint + androidTest assembly + convention + `:app:lintVitalRelease` + page tests + E-regression emulator pass on touched UI/overlay paths) → Update `ai/status.md`, `ai/backlog.md` §3.1, and `ai/test-model.md` → Commit & push.

## Model & Effort Routing Matrix (Gemini 4 / Claude 5 / GPT 6)

Assign models by cognitive bottleneck rather than using maximum effort everywhere.
**Model lineup notes (owner, 2026-12-07):**
- **Gemini 4:** `Hydrogen` (light/medium) and `Neon` (heavy reasoning/wide context). **Do NOT use `Gemini 4 Carbon`** (excluded due to excessive quota consumption).
- **GPT 6:** `Terra` / `Luna` / `Sol` (match tier and effort from `swarm(action="models", all=true)` and confirm with the owner before Wave 1).
- **Claude 5:** match exact available variants (`Haiku` / `Sonnet` / `Opus` or equivalents returned by `models(all=true)`).

| Stage / Role | Effort | Recommended Model(s) | Why |
|---|---|---|---|
| **Orchestrator (main session)** | Medium–High | `Gemini 4 Neon (Medium–High)` or `Gemini 4 Hydrogen (High)` / `Claude 5 Sonnet (Medium–High)` / `GPT 6 Terra or Luna (Medium)` | Tracks plan state, shards tasks, synthesizes wave reports; never ingests raw modules into main context. |
| **Phase 0 (inventory & `module-map.md` refresh)** | Low–Medium | `Gemini 4 Hydrogen (Low–Medium)` / `Claude 5 Haiku or Sonnet (Low)` / lighter `GPT 6 (Luna/Terra, Low)` | Structural file mapping and doc sync; heavy reasoning is wasted here. |
| **Wave 1 & complex Wave 2 review workers (U1, U2, U3, U4, U5, U6, U8)** | **High** *(avoid `Carbon` and overly quota-heavy tiers unless owner approves)* | **Cross-family pairing ideal:** `GPT 6 (Terra/Sol, High)` for concurrency/C++/JNI/Room/WorkManager state machines; `Claude 5 Opus (High)` for multi-module invariants & WebView/JS seams; `Gemini 4 Neon (High)` for wide full-module + caller context sweeps. | Highest defect density lives in async lifecycles, native memory, and non-Gradle seams; mixing families catches blind spots without burning `Carbon`. |
| **Wave 2 medium & Wave 3 review workers (U7, U9, U10, U11, U12, U13, U14)** | Medium *(High for U11 base language invariants)* | `Gemini 4 Hydrogen (Medium–High)` or `Gemini 4 Neon (Medium)` / `Claude 5 Sonnet (Medium)` / `GPT 6 (Luna/Terra, Medium)` | Broad coverage of UI, scripts, catalog, and build configs without burning top-tier reasoning budget. |
| **Adversarial Skeptic / Verifier (per wave)** | **High** (tiny context!) | **Opposite family from finder** where possible: `GPT 6 (Terra/Sol, High)` or `Claude 5 Opus/Sonnet (High)` or `Gemini 4 Neon (High)` | Reads only cited `file:line` + immediate callers (very cheap per finding), kills 30–50% false positives before owner review. |
| **Fixer (approved wave fixes + regression tests)** | Medium → High *(High for U1/U2/U3/U8 fixes)* | `Claude 5 Sonnet (Medium–High)` / `GPT 6 (Terra/Sol, Medium–High)` / `Gemini 4 Neon (Medium–High)` | Minimal, idiomatic Kotlin/C++/JS diffs + crisp unit/page tests. |
| **Build, Test & Emulator Runner** | Low–Medium | `Gemini 4 Hydrogen (Low–Medium)` / `Claude 5 Haiku/Sonnet (Low)` / lighter `GPT 6 (Luna/Terra, Low–Medium)` | Mechanical command execution and log parsing; escalate to `Neon (High)` only on unexpected test failures. |

### Dynamic `/swarm` Execution Mode (Recommended)

Because standard `invoke_subagent` and `run_workflow` only accept coarse tier aliases (`inherit`, `flash_lite`, `flash`, `pro`), launch this plan inside an explicit **`/swarm`** session whenever you want per-task model and effort pinning:

1. **Discover exact available models & get quick owner OK:** At the start of Phase 0, the coordinator calls `swarm(action="models", all=true)` and maps each role above to exact model names returned by the account (**strictly excluding `Gemini 4 Carbon`**). Present the concrete `role -> model` table to the owner and wait for a quick OK before spawning Wave 1 workers.
2. **Explicitly pin models per task:** Pass `model="<exact model>"` on every `swarm(action="add", ...)` call (do not leave all workers on the coordinator's default model). Use `workspace="inherit"` for read-only reviewers, verifiers, and runners; for parallel fixers touching disjoint modules within a wave, use `workspace="share"` (or a single sequential fixer in `workspace="inherit"` when fixes touch shared seams) and land edits before calling `kill`.
3. **Manage quota and lifecycle cleanly:** Finished review/verifier workers stay `waiting` (zero tokens) or are retired via `swarm(action="kill", ...)` once the wave closes. If a worker or coordinator hits quota/capacity, switch it in place via `swarm(action="model", ...)` rather than killing and restarting its conversation.

## Progress Tracker

| Wave | Unit | Scope | Status | Raw Findings | Verified (Crit/High/Med) | False Alarms | Owner Decisions | Fix Commit(s) |
|---|---|---|---|---:|---:|---:|---:|---|
| 0 | P0 | Baseline + `module-map.md` refresh + file manifest | Pending | — | — | — | — | |
| 1 | U1 | Overlay runtime & Capture | Pending | | | | | |
| 1 | U2 | Dictionary engine, JNI & QuickJS glue | Pending | | | | | |
| 1 | U3 | Lookup, Registry & Imports | Pending | | | | | |
| 1 | U4 | Lookup page, WebView bridge & Render | Pending | | | | | |
| 1 | U5 | Common, Settings, Backup, Reset & Yomitan Import | Pending | | | | | |
| 1 | G1 | Wave 1 Verification, Owner Checkpoint & Fix Batch | Pending | | | | | |
| 2 | U6 | OCR, On-device models & MNN | Pending | | | | | |
| 2 | U7 | Anki export & Crop | Pending | | | | | |
| 2 | U8 | Camera & Photos | Pending | | | | | |
| 2 | U9 | Word Audio & Sentence Translation | Pending | | | | | |
| 2 | U10 | Sentence Audio & Auto-Pause (seams only) | Pending | | | | | |
| 2 | G2 | Wave 2 Verification, Owner Checkpoint & Fix Batch | Pending | | | | | |
| 3 | U11 | Language support (70 languages) | Pending | | | | | |
| 3 | U12 | Catalog, Build Scripts & Languages UI | Pending | | | | | |
| 3 | U13 | Appearance, Fonts & App Shell | Pending | | | | | |
| 3 | U14 | Build, CI, Release, Updates, About & Logs | Pending | | | | | |
| 3 | G3 | Wave 3 Verification, Final Fix Batch & E-Regression | Pending | | | | | |

## Verified Findings Log

*(Populated per wave by the orchestrator after adversarial verification. Keep raw unverified drafts out of this section.)*

## False Alarms Log

*(One line per rejected candidate so later sessions do not re-report the same non-issue.)*

## Owner Decisions Log

*(Questions raised per wave with options and settled answers.)*

## Changelog

- 2026-12-07: Initial orchestrated plan written after owner confirmation of branch/delta policy, risk-prioritized wave structure, wave-gated hybrid fix workflow, severity bar, and exclusion of 27-locale translation quality review (deferred to backlog §3.2).
- 2026-12-07: Added dynamic `/swarm` execution mode section for per-task model and effort pinning.
- 2026-12-07: Updated model lineup to Gemini 4 (`Hydrogen`/`Neon`, excluding `Carbon`) and GPT 6 (`Terra`/`Luna`/`Sol`), with mandatory owner OK on `models(all=true)` mapping before Wave 1.
