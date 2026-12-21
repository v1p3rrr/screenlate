# Functional Edge-Case & Resilience Audit Plan (2026-12-07; refreshed 2026-12-21)

A systematic, code-verified Failure Mode and Effects Analysis (FMEA) and user-journey stress audit across all of Screenlate.

Unlike [2026-12-07-orchestrated-code-review.md](2026-12-07-orchestrated-code-review.md) (which asks *"is the existing implementation buggy, racy, or leaky?"*), this campaign asks:
**"What real-world device failures, OS behaviors, storage/network faults, third-party app states, or chaotic user actions can happen across every feature — how does Screenlate behave right now in code, is the scenario realistic and impactful enough to matter, and what exact guard, recovery flow, or feature is needed?"**

Reference example: installed dictionary directories getting truncated or corrupted on flash storage or during interrupted replacement → diagnosed as a real gap (`ai/notes/dictionary-engine.md`), leading to integrity verification and re-download/repair design (implemented 2026-12-07).

Target branch: `features/ai-integration` (currently at `c21f79c9b`, a strict superset of `origin/main` including offline word audio, dictionary integrity & mirrors, sentence audio + guide + precision editor, bubble aim + on-screen text selection + Anki export updates, redesigned Add menu + alternative note images, and AI integration + external AI/translator apps).

Starts only on the owner's explicit command (via `/swarm`).

## Decisions

Settled with the owner on 2026-12-07 and refreshed on 2026-12-21:

| Topic | Decision |
|---|---|
| Relationship to code review | Separate standalone plan (`ai/plans/2026-12-07-edge-cases-and-resilience-audit.md`, tracked in `ai/backlog.md` §3.3), independent from the technical code review plan. |
| Output & action policy | **Pure analytical audit (read-only; zero production code edits during the audit).** Every candidate edge case is verified against live source code, scored for real-world likelihood and impact, filtered for sanity/realism and duplicates, and paired with a concrete remediation design. Approved items are subsequently added to `ai/backlog.md` and scheduled for implementation. |
| Failure & UX dimensions | **Full 6-dimension matrix:** (1) Storage, corruption & interrupted writes; (2) Network & external services; (3) OS, permissions & third-party apps; (4) User behavior & input chaos; (5) Cross-feature conflicts & contention; (6) Long-lived & boundary states. |
| Orchestration mode | **`/swarm` with token-economical dynamic model/effort routing:** coordinator inspects `swarm(action="models", all=true)`, routes lighter/bounded domains to economical medium/light models and reserves heavy reasoning models only for complex multi-module domains (D2, D3, D5, D10) and the independent opposite-family **Skeptic-Realist** verifier, then hands only surviving P0/P1 gaps to a **Solution Architect** worker. |
| Anti-duplication rule | Always cross-check `ai/backlog.md`, `ai/status.md`, `ai/plans/` (including `2026-12-05-download-hosting-and-offline-audio.md`, `2026-12-15-bubble-aim-anki-export-and-flags.md`, `2026-12-15-seamless-silence-cuts.md`, `2026-12-16-popup-help-and-anki-shortcuts.md`, `2026-12-20-ai-integration.md`), and `ai/notes/` before reporting a gap so already-planned work is marked `ALREADY_PLANNED` and already-shipped protections are verified in live code rather than re-invented. |
| Exclusions | Do not audit 27-locale translation phrasing (backlog §3.2), `tools/audio-probe/`, generated catalogs/bundles line-by-line, or upstream submodule internals (`hoshidicts`, `QuickJS-ng`, `MNN`). Never read `keystore.properties` or touch the owner's AnkiWeb/AnkiDroid collection. Do not re-do internal line-by-line bug reviews of already heavily audited logic (`core:media` sentence audio, `core:ai` HTTP/secret invariants) unless demonstrating an unguarded real-world OS/device/storage/network/user-chaos failure. |

## The 6-Dimension Stress Matrix

Every Domain Explorer systematically tests its user journeys against all 6 dimensions:

1. **Storage, Corruption & Interrupted Writes**
   - Missing, zero-byte, truncated, or byte-corrupted files on disk (dictionaries, `integrity.json`, `form_of.bin`, `headwords.bin`, `ReadingIndex`, offline word audio SQLite DBs / TAR.XZ / Forvo ZIPs, OCR models, saved photos/snapshots, downloaded fonts, PCM ring files, `noBackupFilesDir/ai_secrets.bin`, backups, Room DBs, DataStore).
   - Disk full (`ENOSPC`) mid-import, mid-download, mid-camera capture, mid-backup, mid-audio export, mid-offline-audio import, or mid-Anki media staging.
   - Process death, reboot, or OEM force-stop mid-write, mid-migration, or mid-unzip (atomic rename guarantees, orphan cleanup on next startup).
   - SAF / `ContentResolver` URI revoked or source file deleted/moved after selection (including backup/Yomitan cross-picker redirects and gallery note images).

2. **Network & External Services**
   - Mid-transfer connection drops, stalled sockets, Wi-Fi ↔ cellular switches, airplane mode / forced offline mode toggled mid-flight.
   - Captive portals or proxies returning HTTP 200 HTML/error bodies instead of ZIP/JSON/audio/model/AI payloads.
   - Upstream URLs moved, rate-limited (HTTP 429/503), TLS/certificate failures (especially Android 7–9), mirror fallback anomalies (`ORIGINAL_FIRST` vs `SCREENLATE_FIRST`), or upstream response schema drift (Lens, Bing/Google/Edge translators, OpenAI/Anthropic/local AI servers, Wikimedia Commons, JapanesePod101, GitHub Releases, Hugging Face).
   - Local audio server or local AI server (LM Studio/Ollama) unreachable, wrong IP/port, cleartext/Android 17 `ACCESS_LOCAL_NETWORK` permission denied or revoked.

3. **OS, Permissions & Third-Party Apps**
   - Runtime revocation of Accessibility, Draw-over-apps, MediaProjection, Camera, Notification Listener, Local Network, `RECORD_AUDIO`, or AnkiDroid API permissions *while a flow is active*.
   - AnkiDroid absent, frozen/disabled, older version, locked/uninitialized, target deck or note type deleted/renamed after setup, field names changed in AnkiDroid, slow/hung provider writes (>10 s).
   - External AI apps and external translator apps (`DeepL`, `Papago`, `Yandex Translate`, user-selected apps) uninstalled, disabled, work-profile isolated, crashing on `ACTION_PROCESS_TEXT`/`ACTION_SEND`, or blocking clipboard access in `Copy & open` fallback.
   - Android Keystore failures (`KeyPermanentlyInvalidatedException`, OEM keystore wipe, lock-screen/user-profile changes) affecting `KeystoreAiSecretStore`.
   - Aggressive OEM killers (MagicOS, ColorOS, HyperOS, OneUI), Doze/App Standby, WorkManager throttling/deferral.
   - Android API 24–37 capability differences (WebView version/crash, MediaProjection vs `takeScreenshotOfWindow`, Opus encoder availability, FGS types, Android Photo Picker vs `ACTION_OPEN_DOCUMENT` fallback, Android 17 window-focus clipboard rules, locale picker).

4. **User Behavior & Input Chaos**
   - Rapid double-taps, spamming pull-out/dock/scan/Add-to-Anki/AI/Translate/Retry/Cancel buttons, dismissing popup or pressing Back mid-async-operation, switching bubble language right before scan/Anki save.
   - Screen rotation, split-screen, freeform window, PiP, foldable unfold/fold, font/display-size scaling (200% / 320 dp) mid-scan, mid-popup, mid-text-selection, mid-crop, mid-floating-capture-bar, or mid-audio-editor.
   - Destructive concurrent settings actions: disabling the active language, deleting a dictionary/model/font/offline audio pack/AI profile, or hitting Settings Reset *while* the overlay, popup, AI panel, search, photo viewer, or import worker is active.
   - Hostile or degenerate user inputs: broken/infinite-loop custom CSS, invalid or catastrophic-backtracking regex in `TextReplacements`, malformed Anki field templates, 0-byte/password-protected/corrupt/zip-bomb/non-Yomitan ZIP or TAR.XZ archives, 50MP/corrupt/unsupported images (camera, gallery, clipboard), multi-GB Yomitan collection JSONs, empty/binary/huge text shared via `ACTION_PROCESS_TEXT` or `ACTION_SEND`, huge glossary/prompt inputs to AI endpoints or malformed Markdown in AI answers.

5. **Cross-Feature Conflicts & Contention**
   - Source transitions: Photo viewer ↔ Screen overlay ↔ Search screen ↔ On-screen text selection while bubble is dragged, scanning, or showing popup / AI panel / floating capture bar.
   - Audio & media contention: Sentence recording ↔ Video auto-pause ↔ Word pronunciation playback (online/offline/TTS) ↔ External translator/AI app handoff (`dock(resumeVideo = false)`) ↔ Incoming phone call/alarm/Bluetooth disconnect.
   - Capture & rendering contention: Accessibility app-text ↔ OCR draft/refinement (`noteWait` lock on Add/AI/Translate); E-ink mode ↔ animations/WebView contrast/badges/selection highlights; RTL/vertical scripts ↔ popup layout, ruby, text selection, AI panel Markdown, audio editor, frequency chips.
   - State mutation contention: Backup restore or Yomitan import running while WorkManager downloads/imports (dictionaries, OCR models, offline audio) or overlay lookups/AI calls are active.

6. **Long-Lived & Boundary States**
   - Scaling limits: all 70 languages toggled over time, dozens of dictionaries, multi-GB offline word audio collections, large photo history, repeated audio sessions, cache/temp/staging directory growth over months.
   - Version & migration longevity: upgrading from older app versions, restoring backups created on older schemas/versions (including pre-AI, pre-offline-audio, pre-integrity, and legacy `{clipboard-image}`/`{url}` Anki templates), returning to the app after months (stale caches, expired update notices, removed catalog IDs, stale external app icon caches).

## Audit Waves & 10 Functional Domains

Organized into **2 waves (5 + 5 domains)** so the owner inspects real signal quality at Checkpoint #1 before committing Wave 2 tokens.

### Phase 0 — Preparation & Swarm Model Mapping

1. Confirm target branch (`features/ai-integration`) and inspect `swarm(action="models", all=true)`.
2. Coordinator builds a concise **Known-Guards & Already-Planned Index** directly (no separate worker needed) from `ai/backlog.md`, `ai/status.md`, recent plans (`2026-12-05`..`2026-12-20`), and `docs/architecture.md`, so every explorer skips already-planned or already-settled items and focuses on live unguarded gaps.
3. Present the proposed token-economical `/swarm` model-to-role mapping (with exact model IDs from `models(all=true)`) to the owner in 1 short message, wait for OK, and start Wave 1.

---

### Wave 1 — Core User Journeys & Data Safety (5 domains → Owner Checkpoint #1)

| Domain | Scope (user journeys & owning code) | Key Focus Areas | Recommended Tier |
|---|---|---|---|
| **D1** | **Onboarding, Language Profiles, Settings, Backup & Yomitan Import** (`app/{languages,backup,yomitan,settings,home}`, `core/common/settings`, `overlay/install`) | Interrupted first-run, disabling active/last language, backup export/restore across versions or partial failure, corrupted backup ZIP, wrong-picker format detection & URI redirect reuse, settings reset during active scan/import/AI, Yomitan settings/collection import with huge/malformed files, Home `ProblemsCard` accuracy & stale alerts. | **Light–Medium** |
| **D2** | **Dictionaries, Catalog, Integrity, Mirrors, Imports & Lookup** (`dictionary/api`, `dictionary/engine-hoshidicts`, `app/{dictionaries,lookup}`) | Corrupt/truncated installed dicts or side files (`integrity.json`, `form_of.bin`, `headwords.bin`, `ReadingIndex`, `TranscriptionTags`), `DictionaryIntegrity` check/repair failure modes, `ORIGINAL_FIRST` vs `SCREENLATE_FIRST` mirror fallback & resumable download edge cases, disk full mid-import, WorkManager killed/retried, captive portal on catalog/download, broken dict breaking lookups, 0 enabled dicts, invalid `TextReplacements` regex. | **High** *(complex multi-module)* |
| **D3** | **Live Screen Scanning, Overlay Lifecycle, On-Screen Selection & OCR** (`overlay/{service,OverlayController,ui,capture,popup,source}`, `core/ocr`, `core/ocr-mnn`, `app/{bubble,background,recognition}`) | Accessibility service killed by OEM or revoked mid-scan, WebView/window token errors, rotation/split-screen/PiP/foldables during aim, popup, or **Select text** (`TextSelectionOverlay`), bubble below-finger aim & double-tap cycle edge cases, rapid pull-out/dock spam, OCR model corrupted/deleted mid-use, Lens captive portal/timeout/offline fallback, MNN OOM/native failure, app-text vs OCR refinement (`noteWait`) lock, last-saved Anki note shortcut in `BubbleMenu`, hidden apps edge cases. | **High** *(lifecycle & native risk)* |
| **D4** | **Lookup Page, WebView, Rendering, Fonts, Search & AI Panel UI** (`overlay/web`, `overlay/assets/popup`, `overlay/fonts`, `dictionary/render-yomitan`, `app/search`) | WebView renderer process crash (`onRenderProcessGone`) or outdated/missing WebView, corrupt downloaded font files, hostile/broken user CSS hiding controls, huge/malformed glossary HTML or AI Markdown (`ai-markdown.js`), redesigned `➕` Add menu & `#ai-menu` at 320 dp / 200% font scale / e-ink / RTL, Search session-only language picker edge cases, `ProcessTextActivity` receiving huge/empty/non-text payloads. | **Light–Medium** |
| **D5** | **Anki Export, Alternative Note Images, Word Audio (incl. Offline Packs) & Free/External Translators** (`core/anki`, `overlay/anki`, `overlay/ui/{Crop*,FloatingCaptureBar*}`, `app/{anki,audio,translate}`, `core/translate`, `overlay/translate`) | AnkiDroid uninstalled/frozen/revoked/slow (>10 s confirmation deadline, cross-deck duplicates, colored HTML duplicate queries, deleted deck/model/fields, language switch race); `CropEditor`, `FloatingCaptureBar`, `ImagePickerActivity` (Photo Picker → Files fallback, focus-free launch, clipboard probe, temp-file leaks, OOM on huge gallery/clipboard images); **Offline word audio** (`OfflineAudioImport`, `OfflineAudioDatabase`, `ForvoZipReader` — corrupt TAR.XZ/ZIP/SQLite, disk full, SHA-256 mismatch, local-only mode) & online/local audio server (`ACCESS_LOCAL_NETWORK`, TTS missing); free translator rate limits/captive portals & **external translator apps** (`ExternalTranslatorApps` missing/disabled fallback, mutual exclusion with AI). | **High** *(broadest external IPC surface)* |

---

### Wave 2 — AI, Media, Camera, Platform & Cross-Domain Collisions (5 domains → Final Report)

| Domain | Scope (user journeys & owning code) | Key Focus Areas | Recommended Tier |
|---|---|---|---|
| **D6** | **AI Integration, Keystore Secrets & External AI App Handoff** (`core/ai`, `app/ai`, `overlay/ai`, `core/translate` AI cascade) | *Code logic already had 7 review rounds (2026-12-20..21); focus strictly on OS/device/network/external-app chaos:* Android Keystore wipe/`KeyPermanentlyInvalidatedException`/corrupt `ai_secrets.bin`, local LLM (LM Studio/Ollama) stalls/OOM/Android 17 `ACCESS_LOCAL_NETWORK` revocation, captive portal HTTP 200 HTML, huge glossary/prompt exceeding provider context limits, external AI apps uninstalled/disabled/crashing or rejecting `ACTION_PROCESS_TEXT`/`ACTION_SEND`, background clipboard refusal on `Copy & open`, Anki AI timeout vs popup translation reuse edge cases. | **Light–Medium** *(bounded & recently audited)* |
| **D7** | **Camera, Photo History & Share Target** (`core/photos`, `app/camera`, `ShareImageActivity`, `MainActivity` share flow) | CameraX unavailable/permission revoked/backgrounded mid-capture, 50MP/HEIF/corrupt/0-byte/weird-EXIF shared images, disk full during photo save or tiled OCR, corrupted `PhotoDatabase` or snapshot file, deleting active photo while overlay/note crop reads it, share intent spam or unsupported MIME types, history limit trimming edge cases. | **Light–Medium** |
| **D8** | **Sentence Audio Recording, Guide & Video Auto-Pause (UX/OS Chaos Focus)** (`core/media`, `overlay/media`, `overlay/anki/AudioEditor*`, `overlay/SentenceRecordingControl`, `app/audio/{SentenceRecordingCard,SentenceAudioGuide*}`) | *Code logic was audited 2026-12-06 and 2026-12-15; focus strictly on unguarded user/OS scenarios:* target app blocks `AudioPlaybackCapture` (`allowAudioPlaybackCapture=false`) → does the user understand why silence was recorded?, storage exhaustion during long sessions, notification listener revoked mid-session, rotation/split-screen/200% scale in editor & animated guide, phone call/Bluetooth route change/media player quirks, external translator/AI handoff while video is auto-paused. | **Light–Medium** *(UX/OS focus only)* |
| **D9** | **Updates, Diagnostics, Logs & Android 7–17 Degradation** (`app/update`, `app/logs`, `app/settings/{About*,Tips*,FirstRunIntro*}`, `core/common/diagnostics`, manifests/config) | Malformed/partial GitHub release assets, PackageInstaller failure/low space/signature mismatch/user cancel, log export when log dir is huge or unreadable (and MagicOS/Honor empty logcat), API 24–37 capability degradation (no Opus encoder on API 29, no `takeScreenshotOfWindow` <34, legacy Chromium WebView, missing TTS engine, e-ink static fallbacks). | **Light–Medium** |
| **D10** | **Cross-Domain Contention & Long-Lived State Synthesis** (Reads Wave 1 + Wave 2 digests + key integration seams across `ScreenlateApplication`, `MainActivity`, `OverlayController`, `BackupManager`, `DictionaryImports`, `OfflineAudioImport`) | Specifically hunts *multi-feature collisions* missed by single-domain passes: backup restore vs active dictionary/offline-audio imports or overlay/AI; language disable vs active photo/audio editor/search/Anki write; combined private-storage bloat across dicts + OCR models + multi-GB offline word audio + photos + fonts + PCM; long-term upgrade & schema migration paths. | **High** *(cross-system synthesis)* |

## 3-Stage Per-Wave Swarm Pipeline

Each wave runs through 3 clean roles so raw brainstorming never leaks unverified noise to the owner:

### Stage A — Domain Explorers (parallel, read-only, `workspace="inherit"`)
Each explorer reads the relevant sections of `docs/architecture.md` / `docs/usage.md`, the Phase 0 Known-Guards summary, and the **actual implementation** of its domain, runs the 6-dimension matrix, and outputs **every code-verified Candidate Edge-Case Card that meets real P0/P1 severity** (no arbitrary numeric cap, while omitting obvious low-ROI noise such as `L1 × I1–I2` or speculative claims):

```markdown
- **[CANDIDATE]** `<Domain>-<N>` — `<Short scenario title>`
  - **Dimension:** `Storage | Network | OS/Perms | UserChaos | CrossFeature | Longevity`
  - **Trigger (user or environment):** Exact realistic sequence of events.
  - **Current behavior (code-verified):** What actually happens today, citing `path/to/File.kt:L100-L130`.
  - **User impact:** Silent failure / crash / data loss / stuck state / confusing error / wasted quota.
  - **Preliminary score:** Likelihood (`L1` rare .. `L4` frequent) × Impact (`I1` minor .. `I4` severe).
```

### Stage B — Skeptic-Realist Verifier (1 worker per wave, `workspace="inherit"`, different model family where available)
Reviews **every** candidate card against live code and the Phase 0 Known-Guards/Backlog index:
1. **Verifies the code claim:** Does the code really fail this way, or is there already a guard upstream/downstream? If handled → `ALREADY_HANDLED` (cite the guarding line).
2. **Checks deduplication:** Already in `ai/backlog.md` or `ai/plans/`? → `ALREADY_PLANNED` (cite section).
3. **Applies the Realism / Sanity Gate:** Rejects contrived/impossible/low-ROI edge cases (`UNREALISTIC_NOISE`, e.g., `L1 × I1–I2` or physically implausible scenarios).
4. **Assigns final Priority Tier:**
   - **P0 (Must-Guard):** High likelihood OR severe impact (data corruption/loss, unrecoverable stuck state, crash, silent broken core flow, privacy/secret leak).
   - **P1 (Should-Guard):** Realistic everyday/moderate-frequency failure with confusing UX or annoying recovery, solvable cleanly.
   - **P2 (Nice-to-Have / Watchlist):** Low frequency or mild inconvenience; recorded in a 1-line summary table without heavy design spend.

### Stage C — Solution Architect (1 worker per wave, `workspace="inherit"`)
Takes **only** verified `P0` and `P1` items from Stage B and writes concrete, Screenlate-idiomatic remediation proposals:

```markdown
- **[P0/P1]** `<Domain>-<N>` — `<Scenario title>` (`L? × I?`)
  - **Verified gap:** 2-line factual summary with `file:line`.
  - **Remediation type:** `Guard/Validation | Recovery Flow | UX Feedback | New Feature | Defensive Limit`
  - **Proposed design:** Concrete technical & UX change (state transitions, user message/dialog/card, touched modules, respecting `AGENTS.md` architecture, privacy, GPL, and UI rules).
  - **Effort / Risk:** `S (<1 day) | M (1–2 days) | L (multi-module feature)` + regression risk.
  - **Verification idea:** Exact unit/instrumented/manual test proving the guard works.
  - **Open owner decision (if any):** Clear options if UX/default/policy needs owner sign-off.
```

**Wave Gate:** Coordinator writes the verified results into this plan file and presents a compact Russian digest to the owner (grouped by P0 / P1 / P2 + explicit list of rejected noise/already-handled items for transparency). Only owner-approved items are later promoted to `ai/backlog.md`.

## Token-Economical `/swarm` Model & Effort Routing

At Phase 0 (once `/swarm` is active), the coordinator calls `swarm(action="models", all=true)`, maps each role to exact available models using the tiered cost strategy below, **presents the proposed `role -> model` table to the owner and waits for a quick OK before spawning Wave 1**, and explicitly passes `model` on every `swarm(action="add", ...)` call.

**Cost-control principles (owner, 2026-12-07 & 2026-12-21):**
- **Gemini 4 only (`Hydrogen` / `Neon`); do NOT use `Claude`** (tight quota limits) **and do NOT use `Gemini 4 Carbon`** (excessive quota consumption).
- **Sequential execution (1 active explorer at a time):** run lighter/bounded domains first on `Hydrogen (Medium)`, then heavy multi-module domains separately on `Neon`, closing each worker once it posts its report.
- **Reserve `Neon (High)` strictly for high-leverage spots:** heavy synthesis (D10) and the **Skeptic-Realist** verifier (tiny context: only compact candidate cards + cited lines, highest anti-noise ROI); use `Neon (Medium)` for heavy explorers (D2, D3, D5) and `Hydrogen (High)` for the Solution Architect (only surviving P0/P1).
- **Skip a separate Phase 0 worker:** Coordinator builds the Known-Guards index directly from `ai/backlog.md` and `ai/status.md`.
- **Severity-gated Explorer output (updated 2026-12-21):** no arbitrary numeric cap — report every code-verified realistic scenario of P0/P1 severity, while excluding low-ROI `L1 × I1–I2` noise so Stage B and Stage C stay high-signal.

| Role / Stage | Effort Tier | Model (`swarm` ID) | Why |
|---|---|---|---|
| **Coordinator (main `/swarm` session)** | Current | Coordinator's model | Builds Phase 0 index directly, coordinates sequential queue, writes Russian digests without reading full modules. |
| **Stage A — Bounded/Focused Explorers (D1, D4, D6, D7, D8, D9)** | **Light–Medium** | `gemini-4-hydrogen-medium` (`Gemini Hydrogen (Medium)`) | Narrow module surface or already code-reviewed; minimal quota burn, run first sequentially. |
| **Stage A — Heavy Multi-Module Explorers (D2, D3, D5)** | **Medium–High** | `gemini-4-neon-medium` (`Gemini Neon (Medium)`) | Wide cross-module state machines, JNI/SQLite/WorkManager/AnkiDroid IPC; strong reasoning without `High` burn across 3 large reads. |
| **Stage A — Cross-Domain Synthesis (D10)** | **High** | `gemini-4-neon-high` (`Gemini Neon (High)`) | Global multi-feature collision synthesis across Wave 1 + Wave 2 digests. |
| **Stage B — Skeptic-Realist Verifier** (1 per wave) | **High** *(small context!)* | `gemini-4-neon-high` (`Gemini Neon (High)`) | Reads only compact cards + cited lines; low token cost, maximum rigor against false positives and "security theater". |
| **Stage C — Solution Architect** (1 per wave) | **Medium–High** | `gemini-4-hydrogen-high` (`Gemini Hydrogen (High)`) | Sees only surviving P0/P1 items (typically 5–12 per wave); produces minimal, idiomatic Screenlate fixes cheaply. |

## Progress Tracker

| Wave | Domain | Scope | Status | Candidates | Verified P0 | Verified P1 | P2 Watchlist | Rejected / Already Handled |
|---|---|---|---|---:|---:|---:|---:|---:|
| 0 | P0 | Swarm models + Known-Guards/Backlog index | Done | — | — | — | — | — |
| 1 | D1 | Onboarding, Languages, Settings, Backup & Yomitan | Verified (#13) | 10 | 1 | 3 | 6 | 0 |
| 1 | D2 | Dictionaries, Catalog, Integrity, Mirrors, Imports & Lookup | Verified (#13) | 11 | 1 | 8 | 2 | 0 |
| 1 | D3 | Live Scanning, Overlay Lifecycle, On-Screen Selection & OCR | Verified (#13) | 11 | 1 | 7 | 3 | 0 |
| 1 | D4 | Lookup Page, WebView, Fonts, Search & AI Panel UI | Verified (#13) | 10 | 1 | 4 | 4 | 1 |
| 1 | D5 | Anki Export, Note Images, Word Audio (incl. Offline) & Translators | Verified (#13) | 10 | 1 | 5 | 2 | 2 |
| 1 | G1 | Wave 1 Skeptic Verification + Solution Design + Owner Checkpoint | Done (#13, #15) | 52 | 5 | 27 | 17 | 3 |
| 2 | D6 | AI Integration, Keystore Secrets & External AI Handoff | Verified (#35) | 2 | 1 | 1 | 0 | 0 |
| 2 | D7 | Camera, Photo History & Share Target | Verified (#35) | 2 | 0 | 1 | 1 | 0 |
| 2 | D8 | Sentence Audio, Guide & Video Auto-Pause (UX/OS chaos) | Verified (#35) | 4 | 0 | 3 | 1 | 0 |
| 2 | D9 | Updates, Diagnostics, Logs & Android 7–17 | Verified (#35) | 3 | 0 | 1 | 2 | 0 |
| 2 | D2/D3+ | Uncapped top-up pass for dense Wave 1 domains (D2, D3) | Verified (#35) | 1 | 0 | 1 | 0 | 0 |
| 2 | D10 | Cross-Domain Contention & Long-Lived States | Verified (#35) | 4 | 1 | 3 | 0 | 0 |
| 2 | G2 | Wave 2 Skeptic Verification + Solution Design + Final Owner Review | Done (#35, #37) | 16 | 2 | 10 | 4 | 0 |

## Confirmed Gaps & Proposed Remediations (P0 / P1)

> **Canonical living findings register:** [ai/notes/resilience-audit-findings.md](../notes/resilience-audit-findings.md) (linked from `ai/backlog.md` §3.3 and `AGENTS.md`). Both Wave 1 and Wave 2 findings are maintained there with fix status (`Open` / `Done`).

### Wave 1 — Verified P0 (Must-Guard) — 5 items

- **[P0]** `D1-1` — Backup restore wipes Keystore AI keys and mutates settings/Room before archive completes (`L2 × I4`)
  - **Verified gap:** `BackupManager.restoreFrom()` (`app/.../backup/BackupManager.kt:399,408-414,464-478`) invokes `restoreSettings()` inside `BackupArchive.read()`'s `onHead` callback (calling `aiSecretStore.clearAll()` and overwriting DataStore) before streaming fonts/models/dictionaries, while dictionaries commit incrementally. Any mid-archive `IOException`/`ZipException`/`ENOSPC` leaves AI keys permanently wiped and settings/Room half-restored.
  - **Remediation type:** `Recovery Flow`
  - **Proposed design:** Two-phase `BackupManager.restoreFrom()`: (1) stream fonts, models, and dictionaries into staging dirs only inside `BackupArchive.read()` without touching Room/DataStore/Keystore; (2) only after `BackupArchive.read()` returns cleanly, commit fonts, models, dictionaries + `DICTIONARY_LIST`, and run `restoreSettings()` last. On Phase 1 failure, `finally` deletes staging dirs with zero persistent state touched.
  - **Effort / Risk:** `M (1–2 days)` — Low risk; staging paths already exist, only commit ordering shifts.
  - **Verification idea:** `BackupManagerTest` feeding a truncated `.zip` after `head` + partial dictionary entry asserting `aiSecretStore`, DataStore, and `DictionaryRepository` stay unchanged.

- **[P0]** `D2-2` — ReDoS `TextReplacement` rule permanently wedges 2-thread `regexExecutor` on Android ICU (`L2 × I4`)
  - **Verified gap:** Android's `java.util.regex.Matcher` converts `BoundedCharSequence` via `toString()` (`MappedText.kt:69`) into native ICU, bypassing `MAX_REGEX_STEPS` and ignoring `Thread.isInterrupted()` on `future.cancel(true)` (`LookupVariants.kt:14-22,51-61`). Two timeouts spin both `regexExecutor` threads forever and break all later regex replacements via swallowed `RejectedExecutionException`.
  - **Remediation type:** `Defensive Limit`
  - **Proposed design:** Cap per-rule input length (`MAX_REGEX_INPUT_CHARS = 256`), add a session-scoped bounded circuit-breaker (`ConcurrentHashMap<RuleKey, Boolean>`) that quarantines any `(pattern, ignoreCase)` rule after its first timeout, and replace the 2-thread `SynchronousQueue` pool with a bounded pool (`core=0, max=4, keepAlive=30s`) + per-lookup semaphore (or optional linear-time `re2j` for rules without backrefs/lookarounds).
  - **Effort / Risk:** `S (<1 day)` (circuit-breaker + cap + pool) or `M` (with `re2j`) — Low risk.
  - **Verification idea:** `LookupVariantsTest` submitting `(a+)+$` against `"aaaaaaaaaaaaaaaaaaaaaaaaX"` verifying timeout quarantines only that rule while subsequent valid regex rules finish within 50 ms.
  - **Open owner decision:** Pure-Kotlin circuit-breaker + input cap only, or also add `com.google.re2j:re2j` (BSD-3, `NOTICE` entry) for linear-time matching of standard regexes?

- **[P0]** `D3-1` — Null MNN session input/output tensors trigger native SIGSEGV crash loop on corrupt model (`L2 × I4`)
  - **Verified gap:** `core/ocr-mnn/src/main/cpp/mnn_network.cpp:76-96,130-137` dereferences `getSessionInput()` and `getSessionOutput()` without null checks. A corrupt `.mnn` passing `createSession` SIGSEGVs before `DeviceOcr.read()` (`DeviceOcr.kt:121-129`) can catch and run `OcrModelStore.verify()`, causing an infinite scan crash loop.
  - **Remediation type:** `Guard/Validation`
  - **Proposed design:** In `mnn_network.cpp`, verify both `getSessionInput` and `getSessionOutput` are non-null inside `nativeLoad()` (returning `0` on failure after deleting `Network`), and add null guards on `network`, `interpreter`, `session`, `input`, and `output` in `nativeRun()` and `nativeTrim()`, throwing `IllegalStateException` via `throwJava()` so `DeviceOcr.read()` catches it and runs `OcrModelStore.verify()`.
  - **Effort / Risk:** `S (<1 day)` — Minimal regression risk.
  - **Verification idea:** `core:ocr-mnn` instrumented test loading a truncated/header-corrupt `.mnn` fixture asserting `IllegalStateException` (no SIGSEGV) followed by `OcrModelStore.damaged` detection.

- **[P0]** `D4-2` — Missing or updating System WebView crashes `SearchScreen`, `ProcessTextActivity`, and `AccessibilityService` (`L2 × I4`)
  - **Verified gap:** `LookupPage.createWebView()` (`LookupPage.kt:198,201,414`) calls `WebView(context)` without `try/catch` for `AndroidRuntimeException`/`MissingWebViewPackageException`, crashing `SearchScreen.kt:136` and `PopupController.kt:124` (killing `ScreenlateAccessibilityService`) while Play Store updates WebView or when WebView is disabled.
  - **Remediation type:** `Recovery Flow` + `UX Feedback`
  - **Proposed design:** Wrap `createWebView()` in `try/catch` (rethrowing `CancellationException`), expose `webViewAvailable` and retry `prepare()` on next `show()`/`render()` once the update finishes. In `OverlayController`, show a non-crashing localized fallback via `showMessage()` when unavailable; in `SearchScreen`, show a centered scrollable fallback card instead of `AndroidView`.
  - **Effort / Risk:** `M (1–2 days)` — Moderate touch surface (`LookupPage`, `PopupController`, `OverlayController`, `SearchScreen`), low risk when WebView is healthy.
  - **Verification idea:** Unit/mocked `LookupPage` factory test throwing `AndroidRuntimeException("MissingWebViewPackageException")` asserting clean degradation in `SearchScreen` and `PopupController.show()`.

- **[P0]** `D5-4` — Single >5 s TTS cold-start timeout permanently bricks `AndroidSpeechOutput` for service lifetime (`L2 × I4`)
  - **Verified gap:** `AudioPlayer` (`AudioPlayer.kt:85-86`) wraps `speech.prepare()` in `withTimeoutOrNull(5000)`, while `AndroidSpeechOutput.prepare()` (`AndroidSpeechOutput.kt:37-65`) clears `initialized = null` only when `ready.await()` returns `false`. A `TimeoutCancellationException` leaves `initialized` permanently incomplete, bricking TTS until process restart.
  - **Remediation type:** `Recovery Flow`
  - **Proposed design:** In `AndroidSpeechOutput.prepare()`, catch `CancellationException` around `ready.await()` (with `NonCancellable` cleanup) to reset `initialized = null` when `initialized === ready && !ready.isCompleted`, shut down any partially bound `engine` on `lane`, and ignore stale `OnInitListener` callbacks if `initialized !== started`.
  - **Effort / Risk:** `S (<1 day)` — Low risk; localized to `AndroidSpeechOutput.kt`.
  - **Verification idea:** Unit test in `core:anki` simulating a >5 s TTS init timeout followed by a second `prepare()` succeeding without restarting the service.

### Wave 1 — Verified P1 (Should-Guard) — 27 items

#### Domain D1 — Onboarding, Languages, Settings, Backup & Yomitan (3 items)
- **[P1]** `D1-2` — Process death mid-backup-restore orphans `.restore-*` model dirs and `backup-fonts-*` (`L2 × I3`)
  - **Verified gap:** `OcrModelStore.init` (`OcrModelStore.kt:66-70,103`) only sweeps `.deleted`, leaving `.restore-<uuid>` permanently in `filesDir/ocr-models/`, and `ScreenlateApplication.onCreate` (`L94-108`) never sweeps `cacheDir/backup-fonts-*`.
  - **Remediation type:** `Recovery Flow`
  - **Proposed design:** Sweep `.restore-*` (and unheld `.<id>.new`/`.<id>.old`) in `OcrModelStore.init`, and delete `cacheDir/backup-fonts-*` in `ScreenlateApplication.onCreate` startup cleanup.
  - **Effort / Risk:** `S (<1 day)` — Negligible risk.
  - **Verification idea:** `OcrModelStore` unit test asserting pre-existing `.restore-<uuid>` is removed in `init` while installed model dirs stay intact.

- **[P1]** `D1-3` — `BackupManager.restoreFrom()` races active `DictionaryImports` tasks and unlocked `getAll()` (`L2 × I3`)
  - **Verified gap:** `BackupManager.restoreFrom()` (`BackupManager.kt:399,422,431-442`) neither checks nor cancels active `DictionaryImports` workers and reads `dictionaries.getAll()` outside `DictionaryRepository.mutex` before `applyStates()`, causing priority collisions or overwrites.
  - **Remediation type:** `Guard/Validation`
  - **Proposed design:** Coordinate with `DictionaryImports` (either cancel active tasks & await idle on restore or block Restore while imports are active) and fold `getAll()` + `BackupDictionaries.applyList` + `applyStates()` into one atomic `DictionaryRepository.applyBackupList(...)` inside `DictionaryRepository.mutex`.
  - **Effort / Risk:** `M (1–2 days)` — Low risk.
  - **Verification idea:** Unit test running concurrent `DictionaryRepository.import` and `applyBackupList` verifying serialization and contiguous `0..N-1` priorities.
  - **Open owner decision:** Auto-cancel active dictionary/model downloads on backup restore (with confirmation), or disable the Restore button while downloads run?

- **[P1]** `D1-4` — `LanguageSetupScreen` confirms offline and activates language with doomed downloads (`L3 × I3`)
  - **Verified gap:** `LanguageSetupViewModel.canConfirm` (`L57,62-72,167-176`) ignores `offlineMode` and network status; confirming while offline clears `FIRST_RUN` / activates the language (`LanguageSwitch.kt:78-89`) with immediately failing downloads.
  - **Remediation type:** `Guard/Validation` + `UX Feedback`
  - **Proposed design:** Expose `offlineMode` and `online` in `LanguageSetupState`; when `downloads.isNotEmpty()` and (`offlineMode || !online`), require connectivity (`canConfirm` gated + clear inline hint/dialog explaining offline mode vs no connection), while still allowing offline confirm when `downloads.isEmpty()` (bundled/already installed).
  - **Effort / Risk:** `S (<1 day)` — Low risk.
  - **Verification idea:** `LanguageSetupViewModelTest` verifying `canConfirm == false` when `downloads.isNotEmpty()` and offline, and `true` when `downloads.isEmpty()`.

#### Domain D2 — Dictionaries, Catalog, Integrity, Mirrors, Imports & Lookup (8 items)
- **[P1]** `D2-1` — `DictionariesViewModel.remoteCss()` reloads native engine across all 70 languages on every change (`L4 × I3`)
  - **Verified gap:** `DictionariesViewModel.remoteCss()` (`L284-303,352-362`) iterates `Language.entries.flatMap { lookup.styles(it) }`, causing 70 sequential `engine.load()` calls under `repository.mutex`, thrashing `PerGeneration` caches 70×, and stalling overlay/Search lookups.
  - **Remediation type:** `Defensive Limit`
  - **Proposed design:** Query `lookup.styles(shown)` for the currently viewed `shown` language only (1 load instead of 70), or read dictionary CSS without triggering full engine loads across unrelated languages.
  - **Effort / Risk:** `S (<1 day)` — Low risk.
  - **Verification idea:** `DictionariesViewModelTest` with fake `DictionaryEngine` counting `load()` calls, asserting at most 1 call on screen open instead of 70.

- **[P1]** `D2-3` — `ENOSPC` mid-download triggers mirror fallback, retries 3×, reports "connection lost", and leaks partial file (`L3 × I3`)
  - **Verified gap:** `isFatalDownloadError()` (`DictionaryImportWorker.kt:966-969`) misses `ENOSPC` from `ResumableDownload.kt:138-150`, causing mirror fallback into full disk, 3 retries (`L230-241`), `KEY_CONNECTION_LOST = true`, and retained partial archive.
  - **Remediation type:** `Guard/Validation` + `Recovery Flow`
  - **Proposed design:** Detect `ErrnoException` (`ENOSPC`/`EDQUOT`) or `"No space left on device"` in the cause chain, delete the partial archive + `.state`, and throw existing `NotEnoughSpaceException` immediately (skipping mirror fallback and retries).
  - **Effort / Risk:** `S (<1 day)` — Low risk; reuses existing `NotEnoughSpaceException` handling.
  - **Verification idea:** Unit test with an `OutputStream` throwing `ENOSPC`, asserting `NotEnoughSpaceException` on attempt 1, 0 retries, and partial archive deleted.

- **[P1]** `D2-4` — Unbounded ZIP entry reads in `ArchiveTitles`, `TagBanks`, and `archive_split.cpp` cause OOM / `bad_alloc` (`L2 × I3`)
  - **Verified gap:** `ArchiveTitles.kt:24-27` and `TagBanks.kt:36-38` call unbounded `readBytes()`, and `archive_split.cpp:130-142` allocates `std::string out(entry.uncompressed_size, ' ')` directly from the untrusted ZIP header.
  - **Remediation type:** `Defensive Limit`
  - **Proposed design:** Enforce bounded stream reads (`index.json <= 1 MiB`, `tag_bank_*.json <= 16 MiB`) checking actual decompressed bytes, and cap `entry.uncompressed_size` in `archive_split.cpp` (e.g. `128 MiB` for term/kanji banks, `1 MiB` for `index.json`) before allocating, failing cleanly with `DictionaryImportException`.
  - **Effort / Risk:** `S (<1 day)` — Low risk.
  - **Verification idea:** Unit test with synthetic ZIP claiming `2 GiB` `uncompressed_size` or >1 MiB `index.json`, asserting `DictionaryImportException` instead of OOM/`bad_alloc`.

- **[P1]** `D2-5` — `DictionaryImports.RESUME_KEYS` omits `KEY_ROUTE`, `KEY_EXPECTED_SHA256`, and `KEY_EXPECTED_SIZE` (`L2 × I3`)
  - **Verified gap:** `DictionaryImports.RESUME_KEYS` (`DictionaryImports.kt:743-752`) drops route, SHA-256, and size pinning when resuming a stopped download (`DictionaryImportWorker.kt:257-265`, `DownloadRouting.kt:190-255`).
  - **Remediation type:** `Guard/Validation`
  - **Proposed design:** Add `KEY_ROUTE`, `KEY_EXPECTED_SHA256`, and `KEY_EXPECTED_SIZE` to `RESUME_KEYS` and preserve them through `resumable()` / `resume()`.
  - **Effort / Risk:** `S (<1 day)` — Minimal risk.
  - **Verification idea:** `DictionaryImportsTest` / `DownloadRoutingTest` verifying a resumed `MIRROR` download retains route, SHA-256, and expected size.

- **[P1]** `D2-6` — `repairDictionary()`/`repairAll()` set `lockRoute = true` via `replaces = id`, stranding broken installs (`L3 × I3`)
  - **Verified gap:** `repairDictionary()`/`repairAll()` (`DictionariesViewModel.kt:553-599`) pass `replaces = dictionary.id`, forcing `lockRoute = true` (`DictionaryImportWorker.kt:999`, `DownloadRouting.kt:219-249`), preventing mirror failover for damaged `ORIGINAL` dicts and returning `emptyList()` if a `MIRROR` was later removed.
  - **Remediation type:** `Recovery Flow`
  - **Proposed design:** Pass `KEY_ALLOW_ROUTE_FALLBACK = true` (or `KEY_REPAIR = true`) for catalog-backed repairs so `planRoutesForTask()` sets `lockRoute = false` while preserving `replaces = dictionary.id` (keeping priority, enabled state, and language overrides).
  - **Effort / Risk:** `S (<1 day)` — Low risk.
  - **Verification idea:** `DownloadRoutingTest` with `replaces = 1L`, `existingRoute = MIRROR`, and `hasMirror = false` asserting repair mode returns `[originalRoute]`.

- **[P1]** `D2-8` — Single corrupt dictionary aborts `HoshidictsNative.load()` for the entire language (`L1 × I4`)
  - **Verified gap:** `jni_bridge.cpp:512-516` lacks per-dictionary `try/catch` around `query.add_*_dict()`, so one corrupt dictionary passing `checkQuick` aborts `load()` and `reloadLocked()` (`DictionaryRepository.kt:572-587`) for all healthy dictionaries in that language.
  - **Remediation type:** `Recovery Flow`
  - **Proposed design:** Wrap each `query.add_*_dict(path)` in `jni_bridge.cpp:513-516` in `try/catch (const std::exception&)` (matching `FormOfTable`/`HeadwordList` below), logging without PII and skipping/reporting the failed path so healthy dictionaries load and the broken one can be flagged for repair.
  - **Effort / Risk:** `S (<1 day)` — Low risk; strictly inside `dictionary:engine-hoshidicts`.
  - **Verification idea:** `dictionary:engine-hoshidicts` instrumented test loading 1 valid + 1 corrupted dictionary, asserting lookups still succeed from the valid one.

- **[P1]** `D2-9` — Enabling Forced Offline Mode mid-download leaves active `ResumableDownload` running (`L3 × I3`)
  - **Verified gap:** `OfflineInterceptor` (`L16-23`) and `executeRoute()` (`L475`) only check `offlineMode` at request start; `ResumableDownload.write()` (`L141-149`) never checks offline mode during streaming, and toggling Offline Mode does not cancel active workers.
  - **Remediation type:** `Guard/Validation`
  - **Proposed design:** Cancel active non-bundled download workers (`DictionaryImports` / `OfflineAudioWorker`) when `offlineMode` switches to `true`, and pass `isOffline: () -> Boolean` into `ResumableDownload.write()` to throw `OfflineModeException` within one buffer read (`<=32 KB`).
  - **Effort / Risk:** `S (<1 day)` — Low risk; `asset://` bundled imports stay exempt.
  - **Verification idea:** `ResumableDownloadTest` flipping `isOffline` to `true` after chunk 1 asserting immediate `OfflineModeException`.

- **[P1]** `D2-10` — HTTP 200 captive portal on `ORIGINAL` without `sha256` skips mirror fallback with `"failed to open zip"` (`L3 × I3`)
  - **Verified gap:** Captive-portal HTML on an `ORIGINAL` entry without `sha256` finishes downloading and fails `ArchiveTitles.check()` (`L29-30`) with `DictionaryImportException` (not `IOException`), skipping mirror fallback at `DictionaryImportWorker.kt:464`.
  - **Remediation type:** `Recovery Flow` + `Guard/Validation`
  - **Proposed design:** Reject `text/html` / `application/xhtml+xml` `Content-Type` on archive and remote-index downloads by throwing `IOException` (triggering mirror fallback), and allow mirror fallback on corrupt/non-zip `DictionaryImportException` when `route.kind == ORIGINAL && hasNext`.
  - **Effort / Risk:** `S (<1 day)` — Low risk.
  - **Verification idea:** `MockWebServer` test serving HTTP 200 `text/html` on `ORIGINAL` and a valid zip on `MIRROR`, asserting automatic fallback succeeds.

#### Domain D3 — Live Scanning, Overlay Lifecycle, On-Screen Selection & OCR (7 items)
- **[P1]** `D3-2` — `OcrModelStore.place()` ignores active `holds`, and OCR engines cache sessions without content revision (`L2 × I3`)
  - **Verified gap:** `OcrModelStore.place()` (`L120-138`) renames/deletes model directories ignoring active `holds` (`L144-150`), while `PaddleOcrEngine` (`L117`) and `TesseractOcrEngine` (`L86`) cache sessions by `(directory, version)` only, keeping stale sessions after same-version repair.
  - **Remediation type:** `Guard/Validation`
  - **Proposed design:** Add monotonic `generation: Long` to `InstalledOcrModel` included in `PaddleOcrEngine`/`TesseractOcrEngine` cache keys, and defer old directory deletion in `place()` while `holds[id] > 0` (matching `delete()`'s hold/deferred-cleanup logic).
  - **Effort / Risk:** `M (1–2 days)` — Low risk.
  - **Verification idea:** `OcrModelStoreTest` holding a model across a same-version `install()`/`restore()`, verifying `generation` increments and old files stay alive until `hold.close()`.

- **[P1]** `D3-3` — `LensOcrEngine` accepts empty/HTML/oversized 200 responses and `NetworkStatus` ignores captive portals (`L3 × I3`)
  - **Verified gap:** `LensOcrEngine.recognize()` (`L87-98`) calls unbounded `response.body.bytes()` with no `Content-Type` or empty-body check (silently replacing a valid draft with an empty page on empty 200), while `NetworkStatus` (`L42-48`) ignores `NET_CAPABILITY_VALIDATED`.
  - **Remediation type:** `Guard/Validation` + `Defensive Limit`
  - **Proposed design:** In `LensOcrEngine.recognize()`, reject `text/html` `Content-Type`, enforce a bounded read (`<= 4 MiB`), and reject empty bodies before `LensProtocol.parseResponse()`; check `NET_CAPABILITY_VALIDATED` alongside `NET_CAPABILITY_INTERNET` in `NetworkStatus.checkSystemOnline()`.
  - **Effort / Risk:** `S (<1 day)` — Low risk (verify VPN compatibility with `NET_CAPABILITY_VALIDATED` on Android 11+).
  - **Verification idea:** `LensOcrEngineTest` (`MockWebServer`) returning empty 200, `text/html` 200, and >4 MiB 200, asserting all throw cleanly without emitting an empty `OcrPage`.

- **[P1]** `D3-4` — Failed OCR scan with `SmallTextMode.ALWAYS` fires 3+ wasted Lens band uploads (`L3 × I2`)
  - **Verified gap:** In `OverlayController.scanScreen()` (`L1827-1886,1952-1988`), `.catch` swallows OCR failures and falls through to `SmallTextMode.ALWAYS`, uploading 3+ bands whose results are discarded at `L1979` (`layout == null`).
  - **Remediation type:** `Guard/Validation`
  - **Proposed design:** Guard `L1884` with `!scanFailed && recognized?.page != null && smallText() == SmallTextMode.ALWAYS`, and guard `refineBand()` (`L1953`) with `if (layout == null) return` before `shot.retain()`.
  - **Effort / Risk:** `S (<1 day)` — Minimal risk.
  - **Verification idea:** Controller test where `ocr.recognize()` fails with `SmallTextMode.ALWAYS`, asserting `recognizeRegion()` is called 0 times.

- **[P1]** `D3-5` — `LegacyMediaProjectionCapturer` leaves dead `MediaProjection` cached on `createVirtualDisplay` failure (API 24–29) (`L2 × I3`)
  - **Verified gap:** `LegacyMediaProjectionCapturer.readDisplay()` (`L77-81`) catches `SecurityException`/`IllegalStateException` without calling `MediaProjectionHolder.stop(service)`, so `MediaProjectionHolder.getOrCreate()` (`L42-69`) keeps returning the dead projection forever.
  - **Remediation type:** `Recovery Flow`
  - **Proposed design:** Invalidate/stop the matching projection in `MediaProjectionHolder` on `SecurityException`/`IllegalStateException` (or null `createVirtualDisplay`) before throwing `CaptureException.Failed(-1)` so the next scan cleanly re-prompts consent.
  - **Effort / Risk:** `S (<1 day)` — Low risk.
  - **Verification idea:** Unit test mocking `createVirtualDisplay` throwing `SecurityException`, asserting `MediaProjectionHolder.hasActiveProjection` becomes `false`.

- **[P1]** `D3-6` — `TextSelectionOverlay` Share button leaves focusable overlay on top of system Share Sheet (`L4 × I3`)
  - **Verified gap:** Unlike `copy` (`TextSelectionOverlay.kt:129`), `share` (`L137-139`) calls `onShare` without `dismiss()`, leaving the full-screen focusable overlay covering the Share Sheet.
  - **Remediation type:** `UX Feedback`
  - **Proposed design:** Call `dismiss()` before `onShare(text)` when `text.isNotEmpty()`, matching `copy`.
  - **Effort / Risk:** `S (<1 day)` — Zero regression risk (3-line fix).
  - **Verification idea:** `TextSelectionOverlay` test clicking Share asserting `dismiss()` runs before `onShare`.

- **[P1]** `D3-7` — `pendingSingleTap` is not cancelled on `startDrag` or `hold`, firing rescan mid-drag/menu (`L3 × I2`)
  - **Verified gap:** `pendingSingleTap` (`OverlayController.kt:1303-1314,1355-1370`) is only cancelled on a second tap, so tapping then immediately dragging or holding fires `startScan(flashLines = true)` ~300 ms later.
  - **Remediation type:** `Guard/Validation`
  - **Proposed design:** Call `cancelPendingSingleTap()` at the start of `startDrag()`, `hold`/`showBubbleMenu()`, `detachWindows()`, and `closeScan()` (leaving double-tap detection in `onTap()` intact).
  - **Effort / Risk:** `S (<1 day)` — Low risk.
  - **Verification idea:** Gesture test simulating tap -> immediate drag or hold within 300 ms, asserting `startScan` does not fire.

- **[P1]** `D3-11` — Unguarded `removeView` / `unregisterReceiver` in teardown aborts cleanup of remaining windows (`L2 × I3`)
  - **Verified gap:** `OverlayController.detachWindows()` (`L908-925`), `PopupController.detach()` (`L170-195`), `TextSelectionOverlay.dismiss()` (`L73`), and `BubbleMenu.dismiss()` (`L152`) omit `runCatching`, so an `IllegalArgumentException` aborts remaining view removals, state resets, and `MediaProjectionHolder.stop()`.
  - **Remediation type:** `Recovery Flow`
  - **Proposed design:** Wrap each `removeView` and `unregisterReceiver` call in `runCatching` and use `try/finally` around `attached = false`, `visible = false`, and `MediaProjectionHolder.stop(service)`.
  - **Effort / Risk:** `S (<1 day)` — Minimal risk.
  - **Verification idea:** Unit test with mocked `WindowManager` throwing `IllegalArgumentException` on first `removeView`, asserting remaining views detach and `MediaProjectionHolder.stop` still executes.

#### Domain D4 — Lookup Page, WebView, Rendering, Fonts, Search & AI Panel UI (4 items)
- **[P1]** `D4-1` — Cleared `SearchScreen` leaks taps through `EmptySearch()` into `alpha(0f)` WebView (`L4 × I2`)
  - **Verified gap:** `SearchScreen.kt:228,293-302,346-374` hides `AndroidView(page.container)` only with `Modifier.alpha(0f)`, letting taps on `EmptySearch()` fire `onOpenUrl`, `onCopy`, `onToggleDictionary`, etc.
  - **Remediation type:** `Guard/Validation`
  - **Proposed design:** Set `page.container.visibility = if (showPage) View.VISIBLE else View.GONE` (keeping the WebView pre-warmed without hit-testing), consume pointer input on `EmptySearch()`, and guard `onOpenUrl`/`onCopy`/`onToggleDictionary` with `if (currentPage() == null) return`.
  - **Effort / Risk:** `S (<1 day)` — Minimal risk.
  - **Verification idea:** `SearchScreenTest` clearing query and tapping `EmptySearch()`, asserting 0 `LookupPage.Callbacks` fire.

- **[P1]** `D4-3` — `SearchScreen` stays blank white after `LookupPage.onRenderProcessGone` (`L2 × I3`)
  - **Verified gap:** After `onRenderProcessGone` (`LookupPage.kt:495-526`), `LookupPage` recreates the WebView and calls `callbacks.onClose()` (no-op in `SearchScreen.kt:139`), without re-triggering `SearchScreen`'s `LaunchedEffect` (`L223`).
  - **Remediation type:** `Recovery Flow`
  - **Proposed design:** Add `onRendererRecreated: () -> Unit = {}` on `LookupPage.Callbacks`; increment `rendererEpoch` in `SearchScreen` and include it as a `LaunchedEffect` key so active results re-render automatically once the fresh WebView is ready.
  - **Effort / Risk:** `S (<1 day)` — Low risk; overlay popup `onClose()` stays unchanged.
  - **Verification idea:** Test simulating renderer-gone recovery on `SearchScreen` asserting `page.render(...)` re-runs for the active query.

- **[P1]** `D4-8` — Long-pressing `➕` during `noteWait` wedges `PendingNoteController` and leaks `audioLease` (`L2 × I3`)
  - **Verified gap:** `popup.js:1279-1338,1553-1575` lets long-press `➕` bypass `noteWait`, invoking `onPrepareNote` (`PendingNoteController` awaiting `choice.await()` indefinitely), and tapping Add calls `closeMenu(true)` (skipping `onDismissPreparedNote`) before aborting on `noteWait`, wedging `pendingNote.isActive` and `audioLease` for the scan.
  - **Remediation type:** `Guard/Validation` + `Recovery Flow`
  - **Proposed design:** Guard `openAddMenu`/long-press `➕` with `if (current?.noteWait) { ScreenlateBridge.onNoteWaiting(); return; }`, dismiss any prepared request if `addNote()` aborts on `noteWait`, and add defensive cancellation/timeout on abandoned `choice.await()` in `PendingNoteController`.
  - **Effort / Risk:** `S (<1 day)` — Low risk.
  - **Verification idea:** `scripts/page-tests` case long-pressing `➕` during `noteWait` asserting `onPrepareNote` is not called + `PopupNotesTest` asserting `pendingNote.isActive` resets cleanly.

- **[P1]** `D4-10` — Custom/dictionary CSS loads live `https://` stylesheets and fonts in WebView during Forced Offline Mode (`L2 × I3`)
  - **Verified gap:** `popup.html:6` CSP allows `https:` styles/fonts and `PageClient.shouldInterceptRequest()` (`LookupPage.kt:483-491`) returns `null` for non-host URLs without checking `offlineMode`.
  - **Remediation type:** `Guard/Validation`
  - **Proposed design:** Pass `isOffline: () -> Boolean` into `LookupPage`; in `shouldInterceptRequest()`, return a 403 empty `WebResourceResponse` for `http:`/`https:` requests when `url.host != HOST && isOffline()`.
  - **Effort / Risk:** `S (<1 day)` — Low risk.
  - **Verification idea:** `LookupPage.PageClient` test with `isOffline = { true }` asserting `https://example.com/font.woff2` returns 403 while `appassets.androidplatform.net` loads normally.

#### Domain D5 — Anki Export, Alternative Note Images, Word Audio & Translators (5 items)
- **[P1]** `D5-2` — Transient AnkiDroid empty `fields()`/`decks()` misclassified as permanent `MODEL_MISSING` / `NotConfigured` (`L3 × I3`)
  - **Verified gap:** Unlike `AnkiNotes.check()` (`L205,217`), `status()` (`L172-177`) returns `Broken(MODEL_MISSING)` (cached 5 s) on transient empty `fields()`, and `prepare()`/`writeClaimed()` (`L382,505`) return `NotConfigured` on empty `decks()`.
  - **Remediation type:** `Guard/Validation`
  - **Proposed design:** Match `check()`'s invariant: if `fields()` is empty AND `models()` is empty (or `decks()` is empty), treat it as transient provider non-response (do not cache `Broken(MODEL_MISSING)`, return retryable failure instead of `NotConfigured`).
  - **Effort / Risk:** `S (<1 day)` — Low risk.
  - **Verification idea:** `AnkiNotesTest` returning empty `fields()`+`models()` / `decks()` asserting neither `MODEL_MISSING` nor `NotConfigured` is returned.

- **[P1]** `D5-3` — Corrupt `offline-audio/collections.json` permanently wedges `install()` and `remove()` (`L1 × I4`)
  - **Verified gap:** Unlike `loadForLookup()` (`OfflineAudioCollections.kt:229-236`), `install()` (`L97`) and `remove()` (`L157`) call `load()` without catching `SerializationException`, permanently blocking reinstall/repair until app data is wiped.
  - **Remediation type:** `Recovery Flow`
  - **Proposed design:** In `OfflineAudioCollections.load()`, on `SerializationException` log a warning (no PII), back up or clear corrupt `collections.json`, reset to `emptyList()`, and set `loaded = true` (keeping disk `IOException` propagated).
  - **Effort / Risk:** `S (<1 day)` — Minimal risk.
  - **Verification idea:** Unit test writing invalid bytes to `collections.json` and asserting subsequent `install()` and `remove()` succeed.

- **[P1]** `D5-5` — Unbounded `response.body.string()` in `AudioFinder.fetch()` and `Translator.successBody()` risks OOM (`L2 × I3`)
  - **Verified gap:** `AudioFinder.fetch()` (`AudioFinder.kt:729-732`) and `Translator.successBody()` (`Translator.kt:62-68`) read unbounded HTTP bodies into Strings, risking `OutOfMemoryError` in the overlay process on misconfigured URLs or captive portals.
  - **Remediation type:** `Defensive Limit`
  - **Proposed design:** Use bounded OkHttp `BufferedSource.request(maxBytes + 1)` reads (`<= 1 MiB` + non-HTML check in `AudioFinder.fetch()`, `<= 512 KiB` in `Translator.successBody()`).
  - **Effort / Risk:** `S (<1 day)` — Negligible risk.
  - **Verification idea:** `MockWebServer` tests returning 2 MiB HTTP 200 bodies asserting clean `IOException` / `TranslationException(BAD_ANSWER)`.

- **[P1]** `D5-8` — `CropEditor` keeps `ScreenNoteImage` unscaled (`fit = false`) on rotation/split-screen, pushing handles off-screen (`L3 × I3`)
  - **Verified gap:** `OverlayController.onConfigurationChanged()` (`L739-746`) retains `CropEditor`, but `ScreenNoteImage.fit = false` (`NoteImage.kt:34`) causes `CropPlacement.of()` (`CropPlacement.kt:31`) to keep `scale = 1f`, pushing crop handles off-screen after rotation or split-screen resize.
  - **Remediation type:** `UX Feedback` + `Recovery Flow`
  - **Proposed design:** In `CropEditor.kt:259`, pass `fit = image.fit || image.bounds.width > area.width || image.bounds.height > area.height || image.bounds.right > area.right || image.bounds.bottom > area.bottom` to `CropPlacement.of()` so normal unrotated screenshots stay 1:1 while rotated/split-screen views scale to fit with exact `toSource()` coordinate mapping.
  - **Effort / Risk:** `S (<1 day)` — Low risk.
  - **Verification idea:** `CropPlacementTest` placing a `1080×2400` screenshot inside a `2400×900` rotated `area` asserting `shown` stays inside `area` and `toSource(toScreen(box)) == box`.

- **[P1]** `D5-10` — `PopupNotes` bypasses `SentenceTranslation.ankiField` guard by reading `translationSession` directly (`L3 × I2`)
  - **Verified gap:** `PopupNotes.onPrepareNote()` (`L574-581`) reads `translationSession.getTranslation(sentence)` directly, bypassing `SentenceTranslation.translateForAnki()` (`SentenceTranslation.kt:94-97`) and its `!settings.current().ankiField` check.
  - **Remediation type:** `Guard/Validation`
  - **Proposed design:** Remove the direct `translationSession` shortcut in `PopupNotes.kt:574-580` and always delegate to `translation.translateForAnki(sentence, noteLanguage, translationSession)` (which checks `ankiField` before fast-pathing cached session results with 0 network calls).
  - **Effort / Risk:** `S (<1 day)` — Zero regression risk.
  - **Verification idea:** `PopupNotesTest` with `ankiField = false` and populated `translationSession` asserting `{sentence-translation}` is `""`.

#### Recommended Wave 1 Implementation Batches
1. **Batch 1 — Backup & Startup Hygiene:** `D1-1` (P0), `D1-2`, `D1-3`, `D1-4`.
2. **Batch 2 — Dictionary Engine & Download Resilience:** `D2-2` (P0), `D2-1`, `D2-3`, `D2-4`, `D2-5`, `D2-6`, `D2-8`, `D2-9`, `D2-10`.
3. **Batch 3 — OCR Native & Overlay Capture Hardening:** `D3-1` (P0), `D3-2`, `D3-3`, `D3-4`, `D3-5`, `D3-6`, `D3-7`, `D3-11`.
4. **Batch 4 — WebView & Popup State Safety:** `D4-2` (P0), `D4-1`, `D4-3`, `D4-8`, `D4-10`.
5. **Batch 5 — Audio, Anki & Crop Polish:** `D5-4` (P0), `D5-2`, `D5-3`, `D5-5`, `D5-8`, `D5-10`.

## P2 Watchlist (Low-Frequency / Mild Impact)

### Wave 1 — 17 items
- **`D1-5`** (`L2 × I2`) — `LanguageSetupViewModel.kt:170-175`: `modelChoices.choose()` runs outside `NonCancellable`, so pressing Back during confirmation drops the chosen main OCR model.
- **`D1-6`** (`L2 × I2`) — `YomitanImportViewModel.kt:95-104`: `apply()` runs on `viewModelScope` without `NonCancellable`, so navigating back mid-import cancels later sections silently.
- **`D1-7`** (`L1 × I3`) — `YomitanImportViewModel.kt:131`, `YomitanSettingsImporter.kt:122-127`: No size cap on imported `customPopupCss` (up to 16 MiB) written to shared `settings` DataStore.
- **`D1-8`** (`L1 × I2`) — `SettingsReset.kt:48-70`: `SettingsReset` does not check `BackupManager` busy state and can race with a background backup/restore after leaving `BackupScreen`.
- **`D1-9`** (`L2 × I2`) — `HomeViewModel.kt:328-336,396-397`: `downloading` only clears when *all* `imports.tasks` finish, keeping a failed missing-dictionary re-download hidden from `ProblemsCard` while an unrelated import runs.
- **`D1-10`** (`L1 × I3`) — `BackupManager.kt:286`, `BackupArchive.kt:106-112,175-179,231`: `readHead()`/`read()` call unbounded `zip.readText()` before `FileFormatSniffer`, risking OOM on zip-bombed backup `.zip`.
- **`D2-7`** (`L1 × I3`) — `TranscriptionTags.kt:104-116`, `DictionaryRepository.kt:127-130`: Swallowed non-atomic `transcription_tags.bin` write failure leaves truncated file hashed into `integrity.json` that later fails `verifyFull()`.
- **`D2-11`** (`L1 × I2`) — `ReadingIndex.kt:48-55`, `DictionaryLookup.kt:207`: Corrupt same-size `reading_index.bin` offsets throw inside `readingMatches()` (caught by `SearchViewModel.orElse`, no crash, but drops healthy spelled/reading results).
- **`D3-8`** (`L2 × I2`) — `OverlayController.kt:263,265,726-748`, `PopupController.kt:38`, `BubbleView.kt:27`, `LayerView.kt:23`: Cached `density`/`touchSlop` not refreshed on Display Size / foldable DPI changes until service restart.
- **`D3-9`** (`L2 × I2`) — `TesseractOcrEngine.kt:50-83`: `release()` drops unload if `mutex.tryLock()` fails during an in-flight scan (retaining 15–40 MB native RAM until next model switch or process death).
- **`D3-10`** (`L2 × I2`) — `BubbleTileService.kt:23-50`: Ignores `OverlayServiceStatus.running` when OEM-killed, flips `bubbleVisible` regardless of service state, and reassigns `listening` without cancelling prior job.
- **`D4-4`** (`L2 × I2`) — `ProcessTextActivity.kt:25`, `SearchScreen.kt:266-279`: `EXTRA_PROCESS_TEXT` has no length cap or newline sanitization before feeding single-line `OutlinedTextField` and WebView JS.
- **`D4-5`** (`L1 × I3`) — `render.js:104-149`, `popup.js:374-406,2257`: `renderNode()` recurses without depth cap and `drawResults` lacks `try/catch` (`RangeError` on pathologically nested `structured-content`).
- **`D4-7`** (`L1 × I2`) — `ai-markdown.js:46-71,79-117`: Unmatched `*`/`**` markers rescan to end-of-line (`O(N²)` per line), risking brief stutter on unusually long single-line AI replies.
- **`D4-9`** (`L2 × I2`) — `PopupFonts.kt:119-128,288-291`: User font import succeeds on 12-byte header even when `FontFiles.describe()` returns `null`; corrupt `fonts.json` silently returns `emptyList()` without sweeping orphans.
- **`D5-6`** (`L2 × I2`) — `AudioFinder.kt:678,696-712`: `download()` caches `application/octet-stream` payloads to `cacheDir/audio/` without validating audio magic headers.
- **`D5-9`** (`L4 × I2`) — `ScreenlateApplication.kt:104-106`, `AudioFinder.kt:709-711`, `OfflineAudioCollections.kt:251-252`, `NoteImageSources.kt:218`, `PopupNotes.kt:1156`: `cacheDir/audio/` lacks eviction, `audio/local/` prunes only once per process, and `note-images/` + `anki-media/screenshot_*.webp` lack startup orphan sweeps.

## Already Handled / Already Planned / Rejected Noise Log

### Wave 1 — Rejected (3 items)
- **`D4-6`** (`INTENTIONAL`): Unscoped `<style id="custom-css">` after `popup.css` (`popup.html:13`, `popup.js:2670`) is deliberate Yomitan custom-CSS parity; user can dismiss via dock/outside tap and edit/reset CSS in Settings.
- **`D5-1`** (`INTENTIONAL`): Releasing `writeLock` on 10 s `Unconfirmed` deadline is explicitly designed and unit-tested (`AnkiNotesTest.kt:338-359`, `ai/status.md:43-47`) so a hung AnkiDroid IPC never bricks future manual retries.
- **`D5-7`** (`INTENTIONAL`): Falling back to TTS in Forced Offline Mode without TTS in `sources` is explicitly documented and tested (`AudioFinder.kt:257-258`, `AudioFinderTest.kt:660-669`, `AudioSettings.kt:92-94`).

## Changelog

- 2026-12-07: Initial plan created after owner confirmation of standalone scope, read-only analytical output, full 6-dimension failure/UX matrix, and `/swarm` dynamic model routing with Skeptic-Realist and Solution Architect stages.
- 2026-12-07: Updated model lineup to Gemini 4 (`Hydrogen`/`Neon`, excluding `Carbon`) and GPT 6 (`Terra`/`Luna`/`Sol`), with mandatory owner OK on `models(all=true)` mapping before Wave 1.
- 2026-12-21: Refreshed plan for `features/ai-integration` (`c21f79c9b`): expanded to 10 domains (5 + 5 waves) adding dedicated AI/Keystore/external-handoff domain (D6) and incorporating shipped December features (dictionary integrity & mirrors, offline word audio collections, on-screen text selection, bubble below-finger aim, redesigned Add menu & alternative note images, external translator apps, Anki 10 s write deadline & cross-deck duplicates, sentence audio guide & precision editor); switched model routing to a token-economical tiered strategy (light/medium models for 6 bounded/pre-audited domains, heavy models reserved for D2/D3/D5/D10 + opposite-family Skeptic, direct coordinator Phase 0 index, 8–12 card cap per explorer).
- 2026-12-21 (owner feedback): Switched to Gemini 4 only (excluded Claude due to tight quota limits), sequential 1-worker execution, and replaced the 8–12 numeric candidate cap with a severity gate (no count limit; report all realistic P0/P1-grade gaps, omit `L1 × I1–I2` noise) for Wave 2 and any Wave 1 top-up passes.
- 2026-12-21 (campaign complete): Completed Wave 1 (52 candidates → 5 P0, 27 P1, 17 P2, 3 Rejected) and Wave 2 + D2/D3 top-up (16 candidates → 2 P0, 10 P1, 4 P2, 0 Rejected). Consolidated all 7 P0, 37 P1 (with full Architect designs & 6 implementation batches), 21 P2 Watchlist, and 3 Rejected items into the canonical living register `ai/notes/resilience-audit-findings.md` linked from `ai/backlog.md` §3.3 and `AGENTS.md`.
