# Master Backlog: Future Plans, Features, Verifications, and Infrastructure

This document is the consolidated master backlog for Screenlate. It gathers all planned but uncompleted features, enhancements, device verifications, code reviews, hosting requirements, Google Play compliance tasks, and future language research across all historical plans (`ai/plans/`) and technical notes (`ai/notes/`).

---

## Current Status & Context (2026-12-29)

- **Production / `main` baseline (pre-`v1.3.0`):** Released `v1.2.0` (`62` source languages), followed on `main` by:
  - **Group 6 + Urdu languages** (now **70 source languages** across **27 interface locales**), Japanese alternative deinflection chains under `+N`, first-run overview, `Tips & gestures` guide, popular-first language pickers with search, diagnostics isolation to `src/debug/`, and structured Compose Markdown release notes.
  - **Dictionary hosting & catalog expansion:** published conversions, mirrors, download source routing, integrity verification, catalog-driven updates, BKRS (`zh–ru`), Mueller 7 (`en–ru`), OpenRussian (`ru–en`, `ru–de`), Vietnamese dictionaries, and `125` total new catalog entries (dictionaries, frequency lists, OCR models).
  - **Sentence audio recording & editor:** Android 10+ playback audio capture, waveform editor with trim/cuts/fine-tune/silence suggestions, pitch-preserving speed control, RMS loudness normalization, animated Audio Guide, and scroll cues.
  - **Video auto-pause:** `MediaSession`-based auto-pause on dock pull-out with PiP/multi-window capture support (removed `AudioFocus` pause mode).
  - **Offline word audio collections:** import of `.tar.xz`/`.tar.gz`/`.tar.bz2`/`.tar`/`.zip`/`.db` packs with native multithreaded `liblzma 5.8.5` (JNI), unified offline+online source ordering and per-sub-source toggles, SHA-256 duplicate protection, and 2 pinned downloadable packs (`shtooka-ru`, `shtooka-fr`).
  - **AI integration & external handoff:** `:core:ai` module, Keystore secrets, presets, custom prompts, popup Markdown panel, translation cascade & Anki reuse, external AI app handoff, and external translators (`DeepL`, `Papago`, `Yandex Translate`).
  - **In-popup sentence editor:** translucent `SentenceEditorActivity` with Material 3 `Boundaries | Text` tabs, syncing to translation, AI, Anki export/duplicate checks, and copy.
  - **Bubble, Anki & UX:** `BELOW_FINGER` aim position + double-tap cycle, on-screen interactive text selection, colored Anki pitch/tone export, cross-deck duplicate handling, redesigned Anki add menu with alternative/deferred note images, last saved note shortcut, tap actions in hold menus, subdivision flag localization, post-update release notes card + About button, backup format 2 with per-section language masks, Forced Offline Mode HTTP/system-speech enforcement, and Language moved right after Theme in Appearance settings.
  - **Audits completed:** 6-batch FMEA resilience audit (all 44 P0/P1 findings fixed) and performance audit fixes merged on `main`.
- **Release status:** Released `v1.3.0` (tag pushed `2026-12-28`); preparing `v1.3.1` (release notes drafted at `.github/release-notes/v1.3.1.md`).
- **Physical device acceptance:** Owner already verified camera lookup, DeepSeek AI cloud flow, Android 17 `ACCESS_LOCAL_NETWORK` system prompt and UI fix, sentence audio recording, animated Sentence Audio Guide, popup sentence editor, in-app release notes Markdown, Naminori card creation with image and audio on phone, and video auto-pause on physical hardware; remaining physical checks include offline audio sorting (`AUD52`–`AUD54`), Group 6 cases (`GRP6-1`..`GRP6-5`), and legacy API 24 hardware.

---

## Backlog Maintenance Rules

- **Adding new items:** When new feature ideas, enhancements, or research proposals are confirmed by the owner/user (i.e. they explicitly confirm wanting them implemented), add them to the appropriate category in this backlog document.
- **Updating / completing items:** When a feature, enhancement, verification, or task from this backlog is implemented or completed, update its status, mark it as completed, or remove it from the active backlog list, reflecting the progress in `ai/status.md`.

---

## 1. Features & Functional Improvements (Доработки)

### 1.1. Major Features

#### 1.1.1. AI Integration & External App Handoff
* **Primary authority:** [2026-12-20-ai-integration.md](plans/2026-12-20-ai-integration.md), [2026-09-29-feedback-after-0.1.4.md (Request 47)](plans/2026-09-29-feedback-after-0.1.4.md#L248-L270), [status.md](status.md#L2134).
* **API-backed AI integration *(Implemented & merged on `main`, 2026-12-20)*:**
  - Dedicated `:core:ai` module with OpenAI-compatible and Anthropic-compatible wire adapters, cloud/local presets, Android Keystore AES-256-GCM secret storage (excluded from backups/logs/WebView), single-pass prompt renderer, zero-retry/redirect-safe HTTP gateway with in-flight deduplication and RAM-only cache, Settings → AI & scenario editor, opt-in AI sentence translation cascade & Anki reuse, and popup AI menu/bottom panel with safe DOM Markdown rendering across all 27 interface locales.
  - The [live local API 30 smoke test](test-model.md#2026-12-21-live-ai-smoke-test-with-lm-studio) passed on December 21 for both keyless LM Studio protocols and the requested popup actions.
  - Physical acceptance *(Verified 2026-12-29)*: cloud DeepSeek call and Android 17 `ACCESS_LOCAL_NETWORK` system prompt flow + UI adjustment verified on the owner's phone.
* **External app handoff, share sheet, and prompt copy *(Implemented & merged on `main`, 2026-12-21)*:**
  - User-selected installed Android apps via `<queries>` (`ACTION_PROCESS_TEXT` / `ACTION_SEND` `text/plain` + all launcher apps with copy-and-open fallback), configurable per-app delivery mode (`Auto`, `Process text`, `Share`, `Copy & open`), system share sheet, and clipboard prompt copy as global default or per-scenario targets (`AiTargetRef`, `AiExternalHandoff`, `AiExternalAppPicker`), real app icons in Settings and the popup AI menu, long-press-to-copy-prompt in the popup AI menu, compact OCR source icon badges with tap tooltips, refinement wait lock on AI/translate buttons, and updated Tips & gestures guide with AI and OCR source icon legends across all 27 locales.

#### 1.1.2. Offline Word Audio Collections / Packs on Device
* **Primary authority:** [2026-10-10-languages-implementation.md (Request 52)](plans/2026-10-10-languages-implementation.md#L474), [hosting-files.md](notes/hosting-files.md#L70-L76), [status.md](status.md#L2912).
* **Concept:** Complete offline word pronunciation without requiring network requests or robotic system Text-to-Speech (TTS).
* **Implementation (2026-12-08, merged on `main`):** Direct TAR/ZIP/DB imports (`.tar.xz`, `.tar.gz`, `.tar.bz2`, `.tar`, `.zip`, `.db`) with native multithreaded `liblzma 5.8.5` (JNI), per-language source ordering and local-only mode, and two pinned downloadable collections (`shtooka-ru`, `shtooka-fr`). Additional published languages depend on licensing and coverage. [Plan](plans/2026-12-05-download-hosting-and-offline-audio.md#4-offline-word-audio)
* **Follow-up (2026-12-25, merged on `main`):** Implemented and verified (JVM, lint, `lintVitalRelease`, review rounds, API 30 `OfflineAudioSortingDeviceTest`, native `liblzma`, single-dialog errors, permille notifications; physical phone check `AUD52`–`AUD54` pending) — unified offline+online ordering with per-sub-source toggles, duplicate archive import protection (SHA-256 content dedup + same-name replace/add-separately prompt), and clean Variant 1 popup labels (`Offline audio` for 1 pack, `Offline audio · <cleanName>` for 2+ packs). [Plan](plans/2026-12-25-offline-audio-sorting-and-labels.md)
* **Architecture:**
  - Enable downloading and importing offline pronunciation packs (Wiktionary Commons / Lingua Libre recordings, several gigabytes per language pack).
  - Import a user-selected file by copying it to app-private storage. The installed collection has no dependency on a shared folder.
  - Integrate with `AudioFinder` and `AudioSettings` as a high-priority local audio provider before network sources or fallback TTS.
  - Implement and verify both download and file import. Offer a manual update check for downloaded packs and a visible marker for collections imported from a file. Establish which upstream collections publish a usable release or checksum before offering online updates for a file import.
  - Review the Home warning for network sources under the [download hosting and offline audio plan](plans/2026-12-05-download-hosting-and-offline-audio.md#home-audio-warning) *(Completed 2026-12-07 on `codex/download-hosting-archive`)*.

#### 1.1.3. Multi-Profile Flashcards (Multiple Anki Formats + Naminori Integration)
* **Primary authority:** [2026-12-28-flashcard-profiles-and-naminori.md](plans/2026-12-28-flashcard-profiles-and-naminori.md), [2026-11-18-yomitan-features.md](plans/2026-11-18-yomitan-features.md#L14), [2026-09-26-initial-plan.md](plans/2026-09-26-initial-plan.md#L230).
* **Concept:** Generalize per-language Anki settings into **Flashcards (Anki)** profiles (AI-profiles style: inline for 0–1 profile, list + dedicated full-screen editor for 2+ profiles) with cross-language prefill/template copying, multi-format Yomitan import, quick active-profile switching in `BubbleMenu` (and Search), per-profile broken warnings on Home, and an optional **Naminori** profile for Japanese (`ja`) using the public Naminori REST API (Keystore token, deck picker, media toggles, editable prefilled plain-text fields, batched duplicate status with `...` animation, non-blocking example adding, and Forced Offline Mode handling).
* **Status:** Implemented, verified, and merged on `main` (Phases 1–6, 5-round `/review-loop`, post-rebase review on `main`, API 30 emulator tests & screenshots, live Naminori API smoke test, and ARM64 Dev APK complete). Physical phone verification of adding a Naminori card with image and audio passed (`2026-12-29`); popup card-open action was removed in favor of **Open Naminori** in the bubble menu because Naminori exposes no card deep link.

#### 1.1.4. Audio Normalization & Gain for Sentence Clips *(Implemented & merged on `main`, 2026-11-30)*
* **Primary authority:** [video-audio-mining-context.md](notes/video-audio-mining-context.md#L46-L78), [2026-11-19-sentence-audio-recording.md](plans/2026-11-19-sentence-audio-recording.md#L394).
* **Status:** Active-speech RMS loudness normalization (`AudioNormalizer`, -16 dBFS target, +18 dB boost cap, soft limiter at -1 dBFS ceiling) implemented for both `Result` preview and Opus export, controlled by `sentence_audio_normalize` (**ON by default**) in **Audio → Recording sentences**. Remaining acceptance is physical audibility/loudness verification on device.

#### 1.1.5. Animated Sentence Audio Guide and Anki Field Setup

* **Plan:** [Sentence audio guide and Anki field setup](plans/2026-12-08-sentence-audio-guide.md).
* **Status:** Implemented and merged on `main` (refreshed 2026-12-26 for the redesigned audio editor). Verified on the owner's phone (`2026-12-29`). Device case tracking remains in REC67–REC70 in the [test model](test-model.md#rec-sentence-audio-recording).

#### 1.1.6. Editable Sentence Scope in the Popup

* **Plan:** [Editable sentence scope in the popup](plans/2026-12-24-popup-sentence-editor.md).
* **Status:** Implemented, redesigned (`SentenceEditorActivity` Material 3 host), and merged on `main` (`7e91a73a4`; API 30 `SentenceEditorDeviceTest` passed, physical phone polish applied). Two-phase modal editor (`Boundaries | Text` tabs) flowing to Anki export/duplicate checks, AI scenarios, popup translation, and sentence copy. Verified on the owner's phone (`2026-12-29`).

---

### 1.2. Minor & Quality-of-Life Refinements

#### 1.2.1. Japanese Deinflection Rule Chains under "+N" in Popup *(Implemented 2026-12-05 on `main`)*
* **Primary authority:** [2026-10-15-main-fixes-and-backups.md](plans/2026-10-15-main-fixes-and-backups.md#L22), [2026-12-05-backlog-1-2.md](plans/2026-12-05-backlog-1-2.md).
* **Status:** Implemented in `japanese_lookup.hpp`/`japanese_lookup.cpp` (`dictionary:engine-hoshidicts`, outside the `hoshidicts` submodule) and `HoshidictsEngine.lookupNative`: collects all unique deinflection chains per `(expression, reading)` at the winning `(matched, preprocessor_steps)` filtered by POS `rules`, sorted shortest first (`trace` + `otherTraces`), while keeping `form_of` single-chain. Verified on `Screenlate_API24` (`HoshidictsEngineTest`, `LookupPipelineTest`, `JapaneseInflectionsLocaleTest`).

#### 1.2.2. Compound Word Splitting for Additional Languages (Dutch, Swedish) *(Implemented on `main`)*
* **Primary authority:** [2026-10-10-languages-implementation.md](plans/2026-10-10-languages-implementation.md#L389), [2026-12-05-backlog-1-2.md](plans/2026-12-05-backlog-1-2.md).
* **Status:** Already implemented and covered in `main` (`DutchSupport.compoundLinks = ["s", "en", "e"]`, `SwedishSupport.compoundLinks = ["s", "e", "u", "o", "a"]`, `CompoundsTest`, `LanguageRulesIsolationTest`).

#### 1.2.3. Diagnostics Isolation (`src/debug/` vs `src/release/`) *(Implemented 2026-12-05 on `main`)*
* **Primary authority:** [2026-11-20-background-diagnostics.md](plans/2026-11-20-background-diagnostics.md#L64), [2026-12-05-backlog-1-2.md](plans/2026-12-05-backlog-1-2.md).
* **Status:** Moved `BackgroundDiagnostics`, `BackgroundDiagnosticState`, `ProcessDiagnostics`, `DiagnosticsHud`, `AboutDiagnosticsCard`, `AboutDiagnosticsSupport`, and the About HUD search index entry into `src/debug/` with no-op `src/release/` stubs (`core:common`, `overlay`, `app`), plus `-Pscreenlate.diagnostics` (`allowReleaseDiagnosticsFromProperty()`) for opt-in Dev release builds. Verified via pure release JAR inspection, `:app:lintVitalRelease`, and `BackgroundDiagnosticsDeviceTest` on `Screenlate_API24`.

#### 1.2.4. In-App Release Notes Markdown Rendering *(Implemented 2026-12-05 on `main`)*
* **Primary authority:** [2026-11-20-background-diagnostics.md](plans/2026-11-20-background-diagnostics.md#L65), [2026-12-05-backlog-1-2.md](plans/2026-12-05-backlog-1-2.md).
* **Status:** Implemented in `ReleaseNotesMarkdown` and `ReleaseNotesView` (`app`) using a dependency-free Compose parser/renderer supporting headings, collapsible category sections (expanded by default), nested lists, inline formatting, safe HTTP(S) links, blockquotes, fenced code blocks, dividers, and light/dark/e-ink themes (`ReleaseNotesMarkdownTest`). Verified on the owner's phone (`2026-12-29`).

#### 1.2.5. Open Last Saved Anki Note from Bubble Long-Press Menu
* **Origin:** User suggestion (2026-12-07).
* **Concept:** Add an option in the bubble's long-press menu (`BubbleMenu` in `OverlayController`) to quickly open the most recently added or updated AnkiDroid note, even after the scan popup has been closed.
* **Status:** Implemented and merged on `main`. The shortcut remembers the last successful creation or update across launches. A confirmed missing note clears it. [Plan](plans/2026-12-16-popup-help-and-anki-shortcuts.md).

#### 1.2.6. Colored Pinyin / Jyutping Tones and Japanese Pitch Accents in Anki Export
* **Origin:** User suggestion (2026-12-07); confirmed and scoped (2026-12-15).
* **Plan:** [Colored HTML export](plans/2026-12-15-bubble-aim-anki-export-and-flags.md#phase-4-colored-html-export-for-japanese-pitch-accent--chinesecantonese-tones-d4d6).
* **Status:** Implemented and merged on `main`. Duplicate checks cover both colored and uncolored first fields.
* **Concept:** Per-language toggle in Anki settings (off by default, shown for Japanese, Chinese, and Cantonese) exporting balanced inline `style="color:#..."` HTML legible on both light and dark Anki card themes: Japanese pitch markers (`{pitch-accents}`, `{pitch-accent-graphs}`, `{pitch-accent-graphs-jj}`, `{pitch-accent-positions}`) colored by pitch category, and Chinese/Cantonese `{reading}`, `{furigana}`, `{sentence-furigana}` colored per syllable by tone, while keeping `{expression}`, `{pitch-accent-categories}`, and `*-plain` uncolored.

#### 1.2.7. Bubble Below-Finger Aim Position & Configurable Double-Tap Cycle
* **Origin:** Owner request (2026-12-15).
* **Plan:** [Bubble aim positions](plans/2026-12-15-bubble-aim-anki-export-and-flags.md#phase-2-bubble-below-finger-aim-position--double-tap-cycle-d1d3).
* **Status:** Implemented and merged on `main`. Coverage is tracked in BUB6 and BUB25.
* **Concept:** Add symmetric `BELOW_FINGER` aim position below the bubble for reading text near the bottom screen edge without covering it, with a 3-segment `Aim point` selector (`Above | Center | Below`) and a 3-chip double-tap cycle selector (min 2 checked; defaults to `Above` + `Center`).

#### 1.2.8. Cross-Deck Duplicate Indicator & Add-to-Current-Deck Handling in Anki
* **Origin:** Owner request (2026-12-15).
* **Plan:** [Cross-deck duplicate handling](plans/2026-12-15-bubble-aim-anki-export-and-flags.md#phase-3-cross-deck-anki-duplicate-handling--dashed-book-indicator-d7d9).
* **Status:** Implemented and merged on `main`. The add path is covered by a local AnkiDroid round trip.
* **Concept:** Apply "Current deck only" (default ON) under `DuplicateScope.COLLECTION` to both `PREVENT` and `OVERWRITE`: when duplicates exist only in another deck, show a distinct dashed-book `+` icon on a faded green pill in the popup (long-press offers "Add note" + "Open in another deck") while tapping adds a new note to the target deck without blocking, updating, or moving the note in the other deck.

#### 1.2.9. Subdivision Flag Region Localization (`ES-CT` and 5 Sibling Codes)
* **Origin:** Owner bug report (2026-12-15).
* **Plan:** [Subdivision flag names](plans/2026-12-15-bubble-aim-anki-export-and-flags.md#phase-1-subdivision-flag-region-localization-d10).
* **Status:** Implemented and merged on `main`. The English and Russian Catalan dialogs passed on the API 30 emulator (LNG50).
* **Concept:** Localize all 6 ISO 3166-2 subdivision flag names (`es-ct`, `es-ga`, `gb-wls`, `gb-sct`, `ru-ta`, `ru-ba`) across all 27 interface locales instead of falling back to raw uppercase region codes in the Flag picker and TalkBack labels.

#### 1.2.10. On-Screen Interactive Text Selection Mode (Google Lens-Style)
* **Origin:** Owner / user request (2026-12-15).
* **Plan:** [On-screen text selection](plans/2026-12-15-bubble-aim-anki-export-and-flags.md#phase-5-on-screen-interactive-text-selection-mode-d11d14).
* **Status:** Implemented and merged on `main`. RTL, vertical selection and e-ink were checked on the API 30 emulator. BUB27 tracks the remaining lifecycle cases.
* **Concept:** Replace "Copy all recognized text" in the floating bubble's long-press menu with "Select text" (keeping "Copy this paragraph" as a 1-tap shortcut), opening a full-screen interactive selection overlay over the current scan (live screen or camera photo): highlights all recognized lines, supports tap-word or drag-to-select + draggable character-level start/end teardrop handles across lines and paragraphs (LTR, RTL, vertical Japanese), with a floating toolbar (`Copy`, `Select all`, `Share`, `Close`) that returns to the floating bubble after copying.

#### 1.2.11. Post-Update Release Notes Card & About Button *(Implemented 2026-12-28 on `main`)*
* **Origin:** Owner request (2026-12-27).
* **Status:** Implemented in `UpdateSettings`, `AppUpdates`, `UpdateViewModel`, and `UpdateCards` with 27-locale strings and unit tests. Shows an "Updated to X.Y.Z" Home card (dismissible) and a "What’s new in X.Y.Z" button in About → Updates strictly for releases installed via the in-app updater (never on fresh installs; stale notes clear on manual upgrades).

---

## 2. Verification, Device Testing & Acceptance (Проверки и тестирование)

### 2.1. Sentence Audio & Video Auto-Pause Physical Testing *(Initial phone check done 2026-12-28)*
* **Primary authority:** [sentence-audio-handoff.md](notes/sentence-audio-handoff.md#L41-L47), [status.md](status.md#L27).
* **Status:** Core sentence audio recording and video auto-pause verified on the owner's phone. Remaining optional edge-matrix checks:
  1. **Extended hardware matrix:** 3.5mm wired headphones, USB-C DACs, Bluetooth headsets (A2DP / SCO), and Desktop Anki / AnkiMobile Opus/Ogg playback.
  2. **Edge interruptions & endurance:** Incoming cellular calls, alarms, external TTS self-exclusion, and multi-hour thermal/battery endurance.

### 2.2. Camera Hardware Acceptance *(Verified on owner's phone)*
* **Primary authority:** [status.md](status.md#L671-L674), [2026-10-25-camera-lookup.md](plans/2026-10-25-camera-lookup.md#L315-L317).
* **Status:** Verified on the owner's phone (capture, recognition, and gallery flows).

### 2.3. Full 70-Language Test Model Execution & Regression
* **Primary authority:** [test-model.md](test-model.md), [status.md](status.md#L616-L619).
* **Open checks:**
  1. Execute remaining unrun device test cases across all 70 language profiles (`test-model.md`, including Group 6 + Urdu `GRP6-1`..`GRP6-5` added 2026-12-05).
  2. Legacy Android 7.0 (API 24) physical hardware smoke test (verifying TLS backports, legacy `MediaProjection`, and older WebView rendering).
  3. Pre-release database migration round-trips and full settings backup/restore verification on device (`:app:lintVitalRelease` and R8 ARM64 Dev packaging already pass on `7ef9395c`).

### 2.4. Aggressive OEM Background Limit Observation
* **Primary authority:** [oem-background-limits.md](notes/oem-background-limits.md), [2026-11-20-background-diagnostics.md](plans/2026-11-20-background-diagnostics.md).
* **Open checks:**
  1. Long-term observation on aggressive OEM firmware (HONOR MagicOS 9 / PowerGenie, ColorOS, HyperOS, OneUI).
  2. Efficacy of the persistent keep-alive foreground notification and battery optimization exemptions.
  3. Recovery flows when the accessibility service is killed by the system (banner notification to re-enable).

---

## 3. Code Reviews & Quality Audits (Код-ревью)

### 3.1. Comprehensive Repo-Wide Code Review (Post-FMEA Orchestrated Waves)
* **Primary authority:** [2026-12-21-orchestrated-code-review.md](plans/2026-12-21-orchestrated-code-review.md), [module-map.md](notes/module-map.md) (supersedes [2026-12-07-orchestrated-code-review.md](plans/2026-12-07-orchestrated-code-review.md) and [2026-10-15-full-code-review.md](plans/2026-10-15-full-code-review.md)).
* **Prerequisite:** Run after implementing the 6 consolidated FMEA batches in [resilience-audit-findings.md](notes/resilience-audit-findings.md).
* **Scope:** Risk-prioritized 2-wave sequential code review (11 units across the entire `features/ai-integration` codebase — 8 Full-Depth units covering untouched/happy-path core logic, C++/JNI, 70-language rules, cross-module `SettingsKeys`/privacy/R8/`NOTICE` contracts, plus 3 Light Regression & Seam Sweep units on `Gemini Helium (Medium)` / `GPT 6 Luna (Medium)` for heavily audited December subsystems: AI/external handoff, sentence audio/auto-pause, and Anki `➕`/note images/offline word audio). 27-locale translation quality remains deferred to §3.2. Functional areas covered:
  1. Build, CI and release
  2. Common (`core:common`)
  3. Language support (`core:common:language`)
  4. OCR and on-device models (`core:ocr`, `core:ocr-mnn`)
  5. Dictionary engine and Yomitan JS (`dictionary:engine-hoshidicts`)
  6. Lookup (`dictionary:api`)
  7. Dictionary registry, integrity, imports and Dictionaries screen (`dictionary:api`, `app`)
  8. Dictionary catalog, mirrors, updates and built dictionaries (`dictionary:api`, `app`)
  9. Languages: profiles, setup and switching (`core:common`, `app`, `overlay`)
  10. Lookup page and rendering (`overlay:web`, `render-yomitan`)
  11. Anki export and alternative note images (`core:anki`, `overlay:anki`)
  12. Audio including offline word audio packs (`core:anki:audio`, `app:audio`)
  13. Sentence translation and external translators (`core:translate`, `overlay:translate`)
  14. Overlay runtime and on-screen text selection (`overlay`)
  15. Appearance and fonts (`overlay:fonts`, `app:settings`)
  16. App shell, home, search and localization (`app`)
  17. Settings reset, backup and Yomitan import (`app:backup`, `app:yomitan`)
  18. Updates, About and logs (`app:update`, `app:logs`)
  19. Camera photos (`core:photos`, `app:camera`)
  20. Sentence audio & media capture (`core:media`, `overlay:audio`)
  21. AI integration and external AI handoff (`core:ai`, `app:ai`, `overlay:ai`)
* **Status:** All six FMEA remediation batches are now merged on `main`; this full code review is ready to run on the owner's command.

### 3.2. Independent Native-Speaker Translation Review per Locale
* **Primary authority:** [2026-10-10-languages-implementation.md](plans/2026-10-10-languages-implementation.md#L497), [status.md](status.md#L2911).
* **Scope:**
  - Independent review across all 27 interface locales by native speakers/dedicated agents to ensure natural phrasing, accurate grammatical case endings, consistent terminology, and elimination of literal translations.
  - Localization of catalog entries and font descriptions for RTL languages (Arabic, Persian, Hebrew), which currently default to English descriptions.

### 3.3. Functional Edge-Case & Resilience Audit (FMEA)
* **Primary authority:** [2026-12-07-edge-cases-and-resilience-audit.md](plans/2026-12-07-edge-cases-and-resilience-audit.md).
* **Findings register:** [resilience-audit-findings.md](notes/resilience-audit-findings.md) — dedicated living tracker of all code-verified P0/P1/P2 gaps, remediation designs, implementation batches, and fix status.
* **Scope:** Code-verified, read-only `/swarm` audit across 10 functional user-journey domains (2 waves of 5, refreshed 2026-12-21 for `features/ai-integration`) stress-tested against 6 failure & UX chaos dimensions (storage/corruption/interrupted writes, network/external services, OS/permissions/third-party apps, user chaos/malformed inputs, cross-feature contention, and long-lived states). Every candidate is verified against live code and deduplicated against `ai/backlog.md` by an independent Skeptic-Realist worker; surviving P0/P1 gaps receive concrete remediation designs from a Solution Architect.
* **Status:** All six remediation batches and the consolidated review passed the full verification gate on 2026-12-21. The original audit confirmed 7 P0, 37 P1, and 21 P2 findings across all 10 domains. The [findings register](notes/resilience-audit-findings.md) tracks the remaining P2 watchlist and the review corrections.

### 3.4. Performance audit measurements

* **Record:** [Performance audit verification](notes/performance-audit-2026-12-24.md#code-verification-on-main-at-6329d3f89).
* The [follow-up audit](plans/2026-12-29-performance-and-concurrency-follow-up-audit.md) tracks the three implemented Medium items and three selected Low items. The remaining Low items are deferred. Device timing and Android WebView verification remain open.
* **Open checks:** Compare frame timing and cold start on matched APKs with and without debuggable builds. Measure the Languages screen and installation subscriptions, WebView and native lookup on large dictionaries, and waveform and crop memory. Check AnkiDroid's supported card lookup contract before changing duplicate discovery across decks.

---

## 4. Hosting, Dictionary Distribution & Infrastructure (Хостинг словарей и моделей)

### 4.1. Public Hosting Infrastructure Setup
* **Primary authority:** [hosting-files.md](notes/hosting-files.md), [2026-10-10-languages-implementation.md](plans/2026-10-10-languages-implementation.md#L456-L461).
* **First & second release + Download source routing *(Completed 2026-12-06 / 2026-12-07, `codex/download-hosting-archive`)*:**
  - Published all 28 approved dictionary conversions and 15 non-GitHub/HF upstream mirrors (`jiten-global` + 14 Leipzig corpora) to Hugging Face (`vprlol/screenlate-dictionaries`, commit `805082d9119299426351936e5dd6960214110044`) with sidecar licenses/notices and GPL Corresponding Source packages (`freedict-sl-en`, `freedict-af-en`, `mueller`).
  - Integrated all 28 entries, `mandatory["is"] = ["MAIN", "FORMS"]`, and 15 mirror configs into `dictionaries-v2.json`. Added `DownloadSourcePreference` (`ORIGINAL_FIRST` default with mirror fallback, `SCREENLATE_FIRST` strict mirror route), `ResumableDownload` source-identity tracking, safe revision comparison, redirect host checks, and the Download source toggle on `DictionariesScreen`.
  - **Periodic catalog availability check *(Implemented 2026-12-07)*:** `scripts/catalog/check-links.mjs` (`node scripts/catalog/check-links.mjs`, optional `--verify-sha256`, tested by `check-links.test.mjs`) checks HTTP reachability across all external endpoints in `dictionaries-v2.json` and `fonts/catalog.json`, scheduled monthly via `.github/workflows/catalog-links.yml`.
  - **Dictionary integrity & recovery *(Implemented 2026-12-07)*:** Per-dictionary size/SHA-256 manifest (`integrity.json`), version-aware structural verification (backfilling baselines for passing legacy installs), quick startup/load isolation, retention of working copies on failed repair, manual **Check integrity** UI and per-card repair actions on `DictionariesScreen`. [Plan](plans/2026-12-05-download-hosting-and-offline-audio.md)
  - **Home audio warning & brief popup lookup failure reason *(Implemented 2026-12-07)*:** `AudioFinder` now activates Home audio warnings after 2 consecutive transient/network failures within 10 minutes (or 1st attempt for `NOT_A_LIST`, `SOURCE_LIST`, and non-429 client `4xx` list errors), expires warnings after 10 quiet minutes, fixes premature reset in `firstClip()`, and reports a brief localized failure reason in the popup's "No audio found" Toast and long-press audio menu row when every queried source errors. [Plan](plans/2026-12-05-download-hosting-and-offline-audio.md#6-home-audio-warning)
* **Remaining optional future work:**
  - Backup mirror of GitHub/HF-hosted catalog archives if upstream deletion risk warrants additional redundancy.
  - Offline word pronunciation packs (Stage 4 of the active plan; Wiktionary Commons / Lingua Libre).

### 4.2. Private Dictionary Archive Catch-up & Cleanup
* **Primary authority:** [dictionary-archive.md](notes/dictionary-archive.md), [2026-10-10-languages-implementation.md](plans/2026-10-10-languages-implementation.md#L468, L571).
* **Tasks:**
  - Start with the archive refresh. Use the private archive's `mirror/mirror.mjs` with the current catalog ref, reconcile the stale `future/` inventory, and fetch missing catalog files, indexes and OCR models. The [coverage audit](notes/dictionary-archive.md#coverage-audit-2026-12-05) records the verified baseline.
  - Compare hashes and prune duplicate copies in `future/` that are already duplicated by active catalog releases.

---

## 5. Google Play Publishing & Store Compliance (Публикация в Google Play)

### 5.1. Google Play Store Compliant Build Variant
* **Primary authority:** [store-publishing.md](notes/store-publishing.md), [status.md](status.md#L2135).
* **Requirements for a compliant Play Store build:**
  1. **Self-updater removal:** Remove in-app GitHub update checker and installer (`REQUEST_INSTALL_PACKAGES`, `UPDATE_PACKAGES_WITHOUT_USER_ACTION`, `UpdateReceiver`). Updates must flow exclusively through Google Play In-App Updates or the Store.
  2. **Battery optimization permission:** Remove direct prompt for `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`. Direct users to standard system battery settings instead.
  3. **Accessibility declaration:** Formal Google Play Accessibility Service declaration and policy compliance video showing overlay usage and text acquisition.
  4. **Foreground service declarations:** Register required Android 14+ FGS declarations: `specialUse` (bubble keep-alive) and `mediaProjection` (sentence audio & legacy screenshot capture).
  5. **Data safety & Privacy Policy:** Public privacy policy URL detailing that screenshot crops are sent to cloud recognition (Google Lens) and sentences to translation endpoints.
  6. **Unofficial API mitigation:**
     - Replace or disable reverse-engineered Google Lens protobuf API (risk of Device & Network Abuse policy violation). Use pure on-device OCR (ML Kit / Paddle / Tesseract) as default for Play Store build.
     - Replace keyless scraping translator endpoints (Bing/Google gtx/Edge) with user-supplied API keys (DeepL / Google Cloud Translation) or on-device translation.
  7. **License compliance:** Exclude non-commercial licensed dictionaries (CC BY-NC-SA, e.g. words.hk, Monier-Williams) from the default catalog in the Play Store build.

### 5.2. Dedicated Beta Flavor & Update Feed
* **Primary authority:** [status.md](status.md#L349, L626).
* **Objective:**
  - Add a distinct `beta` product flavor in `app/build.gradle.kts` with `applicationIdSuffix = ".beta"`.
  - Independent update feed in `AppUpdates.kt` pointing to prerelease tags, allowing beta testers to install side-by-side with stable releases without signature or database collisions.

---

## 6. Future Languages & Upstream Tracking (Новые языки)

### 6.1. Group 6 Languages Implementation *(Completed 2026-12-05, merged into `main` at `83a0ec8a`)*
* **Primary authority:** [2026-10-20-group-6-research.md](plans/2026-10-20-group-6-research.md), [2026-12-05-group-6-and-urdu.md](plans/2026-12-05-group-6-and-urdu.md), [status.md](status.md#L3-L10).
* **Status:** All 7 languages (**Catalan `ca`**, **Galician `gl`**, **Icelandic `is`**, **Afrikaans `af`**, **Tatar `tt`**, **Bashkir `ba`**, **Sanskrit `sa`**) are implemented with Yomitan bundles, language support classes, `TurkicEntryFilter`, flags, catalog/frequency/OCR entries, 27-locale strings, and unit/JS/lint gates. Remaining follow-ups move to §4.1 (hosting converted dictionaries: `WikDict ca -> ru`, `FreeDict af -> en`, `BÍN is`, `PanLex tt`/`ba`, `Monier-Williams sa -> en`) and §2.3 (physical/emulator test cases `GRP6-1`..`GRP6-5`).

### 6.2. Group 5f Languages *(Resolved 2026-12-05)*
* **Primary authority:** [2026-12-05-group-6-and-urdu.md](plans/2026-12-05-group-6-and-urdu.md#L27), [status.md](status.md#L8).
* **Status:**
  - **Urdu (`ur`):** **Implemented and merged into `main` (`83a0ec8a`)** alongside Group 6 (`UrduSupport`, RTL terminators, `Noto Nastaliq Urdu`, `paddle-arabic`, `wty-ur-ru` exception).
  - **Yiddish (`yi`), Egyptian Arabic (`arz`), Assyrian Neo-Aramaic (`aii`):** **Cancelled** by owner decision (`2026-12-05`). No further source languages (or extra interface locales beyond the 27) are planned.

### 6.3. Upstream Wiktextract Issue #1734 Tracking *(Resolved 2026-12-29)*
* **Primary authority:** [status.md](status.md), [2026-10-20-group-6-research.md](plans/2026-10-20-group-6-research.md#L1611).
* **Status:** Closed upstream and verified in `daxida/wty-release` (`2026.12.13`). `tatuylonen/wiktextract#1734` closed on `2026-12-07` via merged PR `#1756` (our `#1757` was closed as a duplicate); sub-issue `#1758` (Khakas/Altai/Shor `<td>` header cells, languages not in Screenlate) closed on `2026-12-15` via merged PR `#1795`. Spot-checked `wty-tt-ru`, `wty-ba-ru`, and `wty-ky-ru` (`2026.12.13`): genitive/locative/dative/ablative tags are now correct (`китапның` → `genitive singular`, `китаплардан` → `ablative plural`, `китапта` → `locative singular`, `китепке` → `dative singular`, `китептен` → `ablative singular`). No local tag-renaming fallback or catalog change is needed (`resolveLatest: true` is already enabled).
