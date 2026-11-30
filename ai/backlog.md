# Master Backlog: Future Plans, Features, Verifications, and Infrastructure

This document is the consolidated master backlog for Screenlate. It gathers all planned but uncompleted features, enhancements, device verifications, code reviews, hosting requirements, Google Play compliance tasks, and future language research across all historical plans (`ai/plans/`) and technical notes (`ai/notes/`).

---

## Current Status & Context (2026-11-30)

- **Production baseline:** Screenlate v1.2.0 released (multilingual lookup across 62 source languages, 27 interface locales, camera lookup, custom color palettes, forced offline mode, Senren scene switching & append, external link actions, settings search, and diagnostics).
- **Active development branch (`exp/video-auto-pause` / `codex/sentence-audio-recording`):**
  - **Sentence audio recording:** Internal playback audio capture (API 29+ `AudioPlaybackCaptureConfiguration`), PCM ring buffer, in-popup waveform editor with trim/cuts, conservative silence detection, and `{sentence-audio}` Anki export are implemented and through initial unit/legacy/R8 gates.
  - **Video auto-pause:** Experimental video auto-pause on dock pull-out via `MediaSession` matching visible foreground apps, multi-window/PiP capture, and auto-resume logic are implemented and undergoing testing.
- **Physical device acceptance:** Live physical phone testing of sentence recording acoustics and video auto-pause remains in progress.

---

## Backlog Maintenance Rules

- **Adding new items:** When new feature ideas, enhancements, or research proposals are confirmed by the owner/user (i.e. they explicitly confirm wanting them implemented), add them to the appropriate category in this backlog document.
- **Updating / completing items:** When a feature, enhancement, verification, or task from this backlog is implemented or completed, update its status, mark it as completed, or remove it from the active backlog list, reflecting the progress in `ai/status.md`.

---

## 1. Features & Functional Improvements (Доработки)

### 1.1. Major Features

#### 1.1.1. Sending Text to AI and Third-Party Apps from Bubble Menu
* **Primary authority:** [2026-09-29-feedback-after-0.1.4.md (Request 47)](plans/2026-09-29-feedback-after-0.1.4.md#L248-L270), [status.md](status.md#L2134).
* **Concept:** In the bubble's long-press menu (alongside "Copy this paragraph", "Copy all recognized text", and quick language flags), add a "Send to..." menu item to dispatch recognized text to AI assistants (ChatGPT, Claude, Gemini, Copilot) or external translator apps.
* **Architecture:**
  - Query installed handlers via `PackageManager.queryIntentActivities(Intent(ACTION_PROCESS_TEXT).setType("text/plain"), 0)` so the overlay menu shows the native app labels and icons without triggering the system text toolbar.
  - Launch with `EXTRA_PROCESS_TEXT`, `EXTRA_PROCESS_TEXT_READONLY = true`, and `FLAG_ACTIVITY_NEW_TASK`.
  - Fall back to standard `ACTION_SEND` (system share chooser) for apps without `ACTION_PROCESS_TEXT`.
  - Configurable prompt templates in App Settings using markers (e.g. `{sentence}`, `{word}`, `{paragraph}`, `{reading}`) to pass formatted prompts directly into AI chats.

#### 1.1.2. Offline Word Audio Collections / Packs on Device
* **Primary authority:** [2026-10-10-languages-implementation.md (Request 52)](plans/2026-10-10-languages-implementation.md#L474), [hosting-files.md](notes/hosting-files.md#L70-L76), [status.md](status.md#L2912).
* **Concept:** Complete offline word pronunciation without requiring network requests or robotic system Text-to-Speech (TTS).
* **Architecture:**
  - Enable downloading and importing offline pronunciation packs (Wiktionary Commons / Lingua Libre recordings, several gigabytes per language pack).
  - Support importing user-supplied local audio folders/archives (e.g. Yomitan/Anki audio collections) stored on external/shared storage.
  - Integrate with `AudioFinder` and `AudioSettings` as a high-priority local audio provider before network sources or fallback TTS.

#### 1.1.3. Multiple Anki Card Formats (Note Types)
* **Primary authority:** [2026-11-18-yomitan-features.md](plans/2026-11-18-yomitan-features.md#L14), [2026-09-26-initial-plan.md](plans/2026-09-26-initial-plan.md#L230).
* **Concept:** Yomitan parity feature allowing users to maintain multiple card formats (e.g. "Vocabulary", "Sentence Card", "Audio Card", "Kanji") simultaneously, switching between them on the fly or selecting per-deck templates without reconfiguring global field mappings.
* **Status:** Deferred in initial Anki rework to keep mobile UI uncluttered; currently one active model is configured with remembered field mappings per note type.

#### 1.1.4. Audio Normalization & Gain for Sentence Clips *(Implemented 2026-11-30 on `exp/video-auto-pause`)*
* **Primary authority:** [video-audio-mining-context.md](notes/video-audio-mining-context.md#L46-L78), [2026-11-19-sentence-audio-recording.md](plans/2026-11-19-sentence-audio-recording.md#L394).
* **Status:** Active-speech RMS loudness normalization (`AudioNormalizer`, -16 dBFS target, +18 dB boost cap, soft limiter at -1 dBFS ceiling) implemented for both `Result` preview and Opus export, controlled by `sentence_audio_normalize` (**ON by default**) in **Audio → Recording sentences**. Remaining acceptance is physical audibility/loudness verification on device.

---

### 1.2. Minor & Quality-of-Life Refinements

#### 1.2.1. Japanese Deinflection Rule Chains under "+N" in Popup
* **Primary authority:** [2026-10-15-main-fixes-and-backups.md](plans/2026-10-15-main-fixes-and-backups.md#L22).
* **Concept:** In Yomitan, clicking the "+N" chip exposes alternative deinflection rule chains. For languages using Yomitan's JS bundle, rule chains are collected. In the C++ `hoshidicts` Japanese engine, collecting dropped intermediate chains was deferred to far backlog.

#### 1.2.2. Compound Word Splitting for Additional Languages (Dutch, Swedish)
* **Primary authority:** [2026-10-10-languages-implementation.md](plans/2026-10-10-languages-implementation.md#L389).
* **Concept:** German compound word splitting (`Haustürschlüssel` -> `Haus`, `Tür`, `Schlüssel`) is implemented. Extend the same decomposition logic to Dutch (`stadsbestuurder`) and Swedish when a compound headword is missing from installed dictionaries.

#### 1.2.3. Diagnostics Isolation (`src/debug/` vs `src/release/`)
* **Primary authority:** [2026-11-20-background-diagnostics.md](plans/2026-11-20-background-diagnostics.md#L64).
* **Concept:** Move `DiagnosticsHud`, `ProcessDiagnostics`, `BackgroundDiagnostics`, and the About diagnostics card completely into `src/debug/` source sets with no-op stubs in `src/release/` so release binaries contain zero dead diagnostic monitoring code.

#### 1.2.4. In-App Release Notes Markdown Rendering
* **Primary authority:** [2026-11-20-background-diagnostics.md](plans/2026-11-20-background-diagnostics.md#L65).
* **Concept:** Enhance the in-app release notes viewer (`About -> Updates`) with rich Compose markdown rendering, categorized collapsible sections, and visual assets rather than plain text rendering.

---

## 2. Verification, Device Testing & Acceptance (Проверки и тестирование)

### 2.1. Sentence Audio & Video Auto-Pause Physical Testing (Current Branch)
* **Primary authority:** [sentence-audio-handoff.md](notes/sentence-audio-handoff.md#L41-L47), [status.md](status.md#L27).
* **Open checks:**
  1. **Acoustic & hardware audibility:** Physical sound verification across speaker, 3.5mm wired headphones, USB-C DACs, and Bluetooth headsets (A2DP / SCO); verify zero-volume/mute behavior and absence of audio ducking artifacts.
  2. **Interruption matrix:** Incoming cellular calls, alarms, notifications, screen-off, device lock/unlock during active capture and editor operation; verify clean pause and resume without PCM drift or clock regression.
  3. **External TTS self-exclusion:** Confirm external system TTS speech during pronunciation does not feed back into the sentence capture ring buffer.
  4. **Desktop Anki compatibility:** Confirm exported Opus/Ogg clips import cleanly and play back seamlessly in desktop Anki (Linux/Windows/macOS) and AnkiMobile.
  5. **Video auto-pause physical matrix:** Test automatic pause on dock pull-out across real media players (YouTube, MX Player, VLC, browser players, MPV) and gaming apps; verify `MediaSession` transport controls, resume behavior when leaving dock, and multi-window/PiP handling.
  6. **Thermal & battery endurance:** Extended multi-hour playback recording on hardware to measure battery drain, CPU load, and native memory stability under prolonged capture.

### 2.2. Camera Hardware Acceptance
* **Primary authority:** [status.md](status.md#L671-L674), [2026-10-25-camera-lookup.md](plans/2026-10-25-camera-lookup.md#L315-L317).
* **Open checks:**
  1. **Optical performance:** Autofocus tracking, macro sharpness on dense kanji/diacritics, low-light flash behavior, camera shutter latency.
  2. **Memory on 50MP+ sensors:** Repeated camera captures on modern high-resolution device sensors; verify heap and bitmap recycling without `OutOfMemoryError`.
  3. **Gallery integration:** Android Photo Picker (`ACTION_PICK_IMAGES`) and system "Share image to Screenlate" verification on physical hardware.

### 2.3. Full 62-Language Test Model Execution & Regression
* **Primary authority:** [test-model.md](test-model.md), [status.md](status.md#L616-L619).
* **Open checks:**
  1. Execute remaining unrun test cases across all 62 language profiles (`test-model.md`).
  2. Legacy Android 7.0 (API 24) physical hardware smoke test (verifying TLS backports, legacy `MediaProjection`, and older WebView rendering).
  3. Full pre-release regression: R8 minification verification (`:app:lintVitalRelease`), database migration round-trips, and full settings backup/restore verification.

### 2.4. Aggressive OEM Background Limit Observation
* **Primary authority:** [oem-background-limits.md](notes/oem-background-limits.md), [2026-11-20-background-diagnostics.md](plans/2026-11-20-background-diagnostics.md).
* **Open checks:**
  1. Long-term observation on aggressive OEM firmware (HONOR MagicOS 9 / PowerGenie, ColorOS, HyperOS, OneUI).
  2. Efficacy of the persistent keep-alive foreground notification and battery optimization exemptions.
  3. Recovery flows when the accessibility service is killed by the system (banner notification to re-enable).

---

## 3. Code Reviews & Quality Audits (Код-ревью)

### 3.1. Comprehensive 18-Module Code Review
* **Primary authority:** [module-map.md](notes/module-map.md), [2026-10-15-full-code-review.md](plans/2026-10-15-full-code-review.md).
* **Scope:** Systematic, bottom-up code review covering the entire repository across all functional modules (plus newly added `core:photos` and `core:media`), following callers, callees, and non-Gradle integration paths (JS bridge, Room, DataStore, WorkManager, JNI, assets, network):
  1. Build, CI and release
  2. Common (`core:common`)
  3. Language support (`core:common:language`)
  4. OCR and on-device models (`core:ocr`)
  5. Dictionary engine and Yomitan JS (`dictionary:engine-hoshidicts`)
  6. Lookup (`dictionary:api`)
  7. Dictionary registry, imports and Dictionaries screen (`dictionary:api`, `app`)
  8. Dictionary catalog, updates and built dictionaries (`dictionary:api`, `app`)
  9. Languages: profiles, setup and switching (`core:common`, `app`, `overlay`)
  10. Lookup page and rendering (`overlay:web`, `render-yomitan`)
  11. Anki export (`core:anki`, `overlay:anki`)
  12. Audio (`core:anki:audio`, `app:audio`)
  13. Sentence translation (`core:translate`, `overlay:translate`)
  14. Overlay runtime (`overlay`)
  15. Appearance and fonts (`overlay:fonts`, `app:settings`)
  16. App shell, home, search and localization (`app`)
  17. Settings reset, backup and Yomitan import (`app:backup`, `app:yomitan`)
  18. Updates, About and logs (`app:update`, `app:logs`)
  19. Camera photos (`core:photos`, `app:camera`)
  20. Sentence audio & media capture (`core:media`, `overlay:audio`)
* **Status:** Scheduled on owner's command.

### 3.2. Independent Native-Speaker Translation Review per Locale
* **Primary authority:** [2026-10-10-languages-implementation.md](plans/2026-10-10-languages-implementation.md#L497), [status.md](status.md#L2911).
* **Scope:**
  - Independent review across all 27 interface locales by native speakers/dedicated agents to ensure natural phrasing, accurate grammatical case endings, consistent terminology, and elimination of literal translations.
  - Localization of catalog entries and font descriptions for RTL languages (Arabic, Persian, Hebrew), which currently default to English descriptions.

---

## 4. Hosting, Dictionary Distribution & Infrastructure (Хостинг словарей и моделей)

### 4.1. Public Hosting Infrastructure Setup
* **Primary authority:** [hosting-files.md](notes/hosting-files.md), [2026-10-10-languages-implementation.md](plans/2026-10-10-languages-implementation.md#L456-L461).
* **Objective:** Establish public, permanent hosting (e.g. GitHub Releases on a dedicated repository, Cloudflare R2, or Hugging Face) for dictionaries and assets that cannot be downloaded directly from upstream authors:
  - **Converted dictionaries:**
    - FreeDict into Russian (`de`, `fr`, `it`, `es`, `pl`, `en` -> `ru`);
    - WikDict into Russian (`sv`, `no`, `da`, `ca` -> `ru`);
    - OpenRussian (`ru -> en`, `ru -> de`);
    - OpenRussian Zaliznyak meta dictionary;
    - Mueller 7 (`en -> ru`);
    - ESPDIC (`eo -> en`);
    - FreeDict Slovenian (`sl -> en`);
    - PanLex pairs (`kk`, `ky`, `tt`, `ba` -> `ru`, `en`);
    - MonWN Mongolian (`mn -> en`);
    - FreeDict Afrikaans (`af -> en`);
    - BÍN Icelandic inflections;
    - Monier-Williams Sanskrit (`sa -> en`).
  - **Mirrors:**
    - Jiten Global frequency dictionary (reliable mirror to avoid mobile carrier timeouts).
    - Backup mirror of upstream catalog archives in case of upstream deletion.
  - **OCR models:**
    - PaddleOCR MNN models (detector v5/v6, Latin, Cyrillic, Greek, Korean, Devanagari, Thai, Arabic, Tamil, Telugu). Currently on GitHub release `ocr-models-1`.
  - **Audio:**
    - Offline word pronunciation packs (Wiktionary Commons / Lingua Libre).

### 4.2. Private Dictionary Archive Catch-up & Cleanup
* **Primary authority:** [dictionary-archive.md](notes/dictionary-archive.md), [2026-10-10-languages-implementation.md](plans/2026-10-10-languages-implementation.md#L468, L571).
* **Tasks:**
  - Run the private archive refresh script (`scripts/archive/` or inside `testdata/dictionary-archive/`) to fetch missing catalog archives.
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

### 6.1. Group 6 Languages Implementation
* **Primary authority:** [2026-10-20-group-6-research.md](plans/2026-10-20-group-6-research.md), [status.md](status.md#L620, L2850).
* **Scope:** 7 researched languages ready for implementation:
  - **Catalan (`ca`):** Wiktionary + WikDict, folding rules, Latin OCR.
  - **Galician (`gl`):** Wiktionary + Freeling/Leipzig, folding rules, Latin OCR.
  - **Icelandic (`is`):** Wiktionary + BÍN inflections, special characters (`ð`, `þ`, `æ`), Latin OCR.
  - **Afrikaans (`af`):** Wiktionary + FreeDict, Latin OCR.
  - **Tatar (`tt`):** Wiktionary (`wty tt-ru`/`tt-en`), draft Cyrillic rule tables (`group-6-turkic.patch`), Cyrillic OCR.
  - **Bashkir (`ba`):** Wiktionary, draft rule tables (`group-6-turkic.patch`), Cyrillic OCR.
  - **Sanskrit (`sa`):** Monier-Williams dictionary, Devanagari script, Latin transliteration, sandhi splitting rules.

### 6.2. Group 5f Languages
* **Primary authority:** [2026-10-10-languages-implementation.md](plans/2026-10-10-languages-implementation.md#L1403), [status.md](status.md#L621).
* **Scope:** 4 planned candidate languages:
  - **Yiddish (`yi`):** Hebrew script, Wiktionary.
  - **Egyptian Arabic (`arz`):** Arabic script.
  - **Assyrian Neo-Aramaic (`aii`):** Syriac script.
  - **Urdu (`ur`):** Arabic Nastaliq script, candidate dictionaries.

### 6.3. Upstream Wiktextract Issue #1734 Tracking
* **Primary authority:** [status.md](status.md#L298, L627), [2026-10-20-group-6-research.md](plans/2026-10-20-group-6-research.md#L1611).
* **Scope:** Upstream bug in `wiktextract` (#1734) causing mislabeled Turkic cases (Kyrgyz, Kazakh). If upstream does not fix in time, implement the prepared local tag-renaming fallback.
