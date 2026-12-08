# Download hosting and offline word audio

Keep a verified private copy of the files Screenlate depends on, publish approved assets on a shared public host, and let users install and maintain offline pronunciation collections.

## Binding decision table

| Topic | Decision |
|---|---|
| Work order | Start with the private archive refresh. |
| First public release | Publish approved Screenlate conversions and priority mirrors such as Jiten, subject to the source's redistribution terms. Add broader coverage as individual files are verified. |
| Hosting | Use shared public hosting and prefer a free option. Verify actual downloads from Russia as well as an outside network. Regional storage is deferred. Explain any registration and account steps to the owner once a provider is chosen. |
| Download source preference | Put the choice above downloads. Default to the original with Screenlate as fallback. In the other mode, use Screenlate for mirrored files and the original for files with no mirror. *(Confirmed 2026-12-07 for the 14 Leipzig corpora + `jiten-global` mirrors.)* |
| Offline audio installation | Implement and verify both download from Screenlate and import from a user-selected file. Copy the file to app-private persistent storage. The installed collection has no dependency on the chosen file or a shared folder. |
| Audio updates | Offer a manual update check for downloaded packs. Mark collections imported from a file and support replacement by importing a newer file. Revisit personal online update discovery if a supported collection provides a usable version manifest. |
| Dictionary integrity | Provide a dedicated manual integrity check for installed dictionaries in the Installed dictionaries section on the Dictionaries screen, with inline error status and repair action on damaged cards. Keep the existing Home problem card and recovery routes (bundled from APK, catalog download again, personal file imports show the re-import hint + Remove). When an existing legacy install passes full structural verification, record its file sizes and SHA-256 baseline for future checks. |
| Periodic catalog link check | Add `scripts/catalog/check-links.mjs` (fast URL reachability by default across `dictionaries-v2.json` and `fonts/catalog.json`, optional `--verify-sha256`) and a monthly GitHub Actions workflow (`workflow_dispatch` + monthly cron) that fails on broken URLs. |
| Home audio warning | Warn per `(source, language)` after **2 consecutive transient/network failures within 10 minutes** (auto-expiring **10 minutes** after the latest failure), while showing configuration/format errors (`NOT_A_LIST`, `SOURCE_LIST`, client HTTP `4xx` except `429`) on the **1st failure** (also expiring after 10 minutes). Normal lookups and manual Settings `test()` share the same sequence; any success resets the sequence and removes the warning immediately. |

## Work order and dependencies

| Stage | Deliverable | Dependency |
|---|---|---|
| 1. Private archive | Refreshed archive, verified coverage report and hash-matched cleanup candidates | Start here |
| 2. Hosting pilot | End-to-end transfer results, provider choice and first publication list | The archive provides candidates and integrity baselines. Existing public URLs can be measured during the refresh. |
| 3. App download routing | Source preference, safe fallback and update routing | Can use test endpoints before provider selection. Real-host acceptance follows the pilot. |
| 4. Offline audio | Verified file import and one installable, updatable catalog pack | File import can proceed independently of hosting. Publish the pack after the host and redistribution terms are confirmed. |
| 5. Dictionary integrity | Manual check with recovery actions | Uses existing repair entry points. Finish by verifying recovery with the source preference. |
| 6. Home audio warning | Warning based on recent failures and cleared after recovery | Independent of the archive and host. Confirm the display rule before implementation. |

## 1. Private archive

1. Record the current local `main` commit, manifest counts and available storage. Use the [coverage audit](../notes/dictionary-archive.md#coverage-audit-2026-12-05) as the baseline. Keep the refresh script and its output archive in the existing ignored location.
2. Compare the active catalog, update indexes, OCR files and frequency inputs with all three manifests. Reconcile `future/` against active catalog IDs and the catalog generator's current rules. Reuse an existing file only when the expected hash or an equally reliable upstream identity agrees. Inventory popup font downloads and reconcile the separately archived converter inputs and outputs against the [hosting inventory](../notes/hosting-files.md).
3. Use the result of `node <archive>/mirror/mirror.mjs --repo <checkout> --ref <main-commit> --sets catalog,models,sources --list` to review scope and size before a write run. Verify the script's current URL resolvers and preservation behavior first. Add any additional inventory source that is needed for coverage. Record a candidate with limited upstream integrity evidence as such.
4. Fetch missing and changed objects to temporary paths. Resume only against the same object identity. Validate the size and published checksum where available, open archives and parse indexes, and record a local SHA-256. Replace an existing copy only after validation. If the source disappears or fails, retain the previous verified copy and record why. Publish the refreshed manifests after the files they describe are available.
5. Report results by asset class, with counts and bytes for reused, new, updated, retained, unavailable and unverifiable files. Re-run the comparison against the same commit to confirm reported gaps. Present `future/` duplicates with both paths and their verified hashes before any removal.

**Acceptance.** Each in-scope catalog path has a verified local copy or an explicit reason it is missing. A simulated failed refresh preserves a previously valid file. No archive contents enter Git or the publication list automatically.

## 2. Hosting pilot and publication

1. Follow the [provider research](../notes/hosting-provider-research.md) for GitHub Releases and a Hugging Face public dataset. Use existing Paddle and WTY URLs for the first run. Include the catalog and update indexes and, when available, at least one approved pilot object in each relevant size class. Measure full downloads on Russian mobile data and Wi-Fi and on a network outside Russia.
2. Record the redirect hostnames, status, time to first byte, bytes received, total time and final hash. Interrupt a download and test resume against the real final endpoint using `Range`, a validator and `If-Range`. Verify that a changed object causes a restart. Assess free quota, size limits and the effort to maintain releases. Prefer a different failure domain for a mirror of an upstream already on GitHub or Hugging Face.
3. Present the provider choice with the transfer results and the exact first file list from [the hosting inventory](../notes/hosting-files.md). Verify redistribution permission, attribution and any source offer per item. Confirm the publication list with the owner. If a new account is needed, give the owner the required registration steps, any billing prerequisites and device or account actions. If neither candidate passes, bring the findings back before selecting a different provider or a paid service.
4. Publish archives at versioned URLs and re-download them anonymously for size and SHA-256 verification. Publish their indexes once their referenced objects work. Keep enough prior metadata to verify and recover the last known working release. Record which catalog ID, version, upstream URL, mirror URL, hash and license go with each object. Update the inventory after publication.

**Acceptance.** The chosen route delivers full, hash-matching assets from the required networks and supports resumable requests for the tested artifacts. The provider evidence names the actual download hosts. The first public list contains only approved assets and their required notices.

## 3. App download routing

1. Extend the existing catalog metadata in `dictionary:api` with optional mirror addresses and the mirrored revision and integrity data. Keep catalog ID and original URLs stable. Exercise parse compatibility with the current catalog and bundled and cached catalog paths.
2. Persist the download source preference in the existing settings layer and place it above the catalog downloads. Use one routing decision for the archive and its index. Pass the selected route through `DictionaryCatalog`, `DictionaryImports`, `DictionaryImportWorker` and `DictionaryUpdates`. Cover language setup, catalog installs, manual updates and repair downloads. Preserve an installed dictionary's update metadata for future checks.
3. In the default mode, use the original on success and the mirror on eligible source failures. In the alternative mode, stay on the Screenlate route for a mirrored entry, including index links and known delivery redirects. For an entry without a mirror, use the original. Store source identity with partial downloads. Restart on a source change unless verified byte identity allows a safe resume. Preserve queue deduplication, user cancellation and the offline behavior.
4. Match metadata and payload to the same revision. A valid mirror of an earlier revision can serve a fresh installation. If the same mirror cannot provide a requested current update, keep the installed copy. Define the behavior for opaque upstream revision strings before comparing them. Verify hash and length before activating a hosted update. Reject an index or redirect that would violate the selected route.

| Scenario | Expected result |
|---|---|
| Default mode, original works | Original index and file are used |
| Default mode, original is unreachable or archive is missing, matching mirror works | Installation succeeds from the mirror |
| Alternative mode, item has a mirror | Screenlate supplies the index and file |
| Alternative mode, item has no mirror | Original supplies the index and file |
| Alternative mode, mirror is unavailable | The task reports the mirror failure and can be retried |
| A resumed file or mirror hash disagrees with the target | A fresh verified transfer is required before installation |
| Mirror has an earlier release than the installed one | The installed copy continues to work |

**Acceptance.** Automated coverage exercises the routing table and failures at both index and file requests. Emulator verification covers the Downloads setting, a queued or resumed download and at least one update or repair with the setting applied. Measure the live catalog path as well as payload delivery.

## 4. Offline word audio

### Confirmed scope for this implementation

| Topic | Decision |
|---|---|
| Input files | Import the original Japanese Local Audio TAR.XZ directly. Support language-specific Forvo ZIPs and Android exports for the language selected in Audio settings. |
| Source order | The first installed collection adds a reorderable source at the top. Keep the alternative source recordings available in the clip menu. |
| Local-only switch | Store it per language. Use the installed collections first, with system speech as fallback. Restore the configured order when the switch is off. |
| Placement | Put collection management below the source list. Offer the upstream download instructions for the full Japanese archive and the per-language Forvo ZIPs. |
| Catalog | Host substantial collections with verified redistribution rights on Hugging Face. Offer install and manual update in the language's Audio settings. A fuller compatible external collection can have an upstream guide. |

### Import compatibility and package format

1. Start with the Local Audio Android export in the [format research](../notes/audio-pack-research.md). Use a small open test fixture that includes multiple sources with the same filename, a missing clip, a reading distinction and both Opus and MP3. Exercise an independently generated real export for compatibility. Keep fixture provenance and attribution. Use test data for AnkiDroid work.
2. Compare a validated, read-only copy of `android.db` with a Screenlate-owned SQLite pack with indexed metadata and per-clip bytes. Measure peak temporary disk use, import time, database size, cold and warm lookup, and playback start. Query metadata before retrieving a bounded chosen clip. Add an offset-based store only if the measurements show a need. Record the selected format and the schema and codec compatibility results.
3. Select one pilot language by comparing openly licensed Commons or Lingua Libre recordings with a representative vocabulary sample. Record distinct words covered, reading matches where applicable, size and attribution. Build a single versioned pack for the chosen format, with stable ID, language, revision, size, hash and a per-recording attribution record. Compare the result against the measured provider limits before publishing.

### Install, play, update and recover

1. Add both inputs to audio management. File import uses the system picker and copies input into app-private persistent storage. Downloads reuse the existing resumable transfer behavior where it fits. Show progress and actionable failures and track how much space is needed to install or replace a pack.
2. Stage each input, validate its type and required data, and then activate the finished version in the pack registry. Leave the current version usable until activation succeeds and any current playback reads finish. On restart, identify uncommitted staging files separately from active installations. A corrupt or missing installed pack should make only that pack unavailable and offer download again or file import, according to its origin.
3. Integrate with `AudioFinder`, `AudioSettings`, `AudioPlayer` and the existing clip menu and AnkiDroid export. Use the configured language and reading rules. Installed collections act as a single reorderable source. The first install adds it above the existing sources. Explicit order applies after the user moves it. Present local results in forced offline mode, normal playback and the clip picker. Materialize only the selected clip when the existing player or AnkiDroid needs a file. Keep installed bytes out of the temporary playback cache.
4. Add manual version checks for downloaded packs. Match by stable pack ID and verify the replacement before switching. Mark personal imports as file imports and support explicitly selecting a file to replace one. Preserve the existing installation if the selected replacement is incomplete or invalid.

**Acceptance.** Install a real export from a selected file and an open pack by download. Play each with network access disabled, choose a clip and export it to the emulator's test collection. Move the original picked file after installation and verify playback still works. Check a valid update, cancellation, process death, insufficient storage, bad schema, corrupt clip or package, missing installed file, wrong reading and a term with no local result. Run device checks on API 24 and a current Android environment.

## 5. Dictionary integrity

1. Reuse `DictionaryRepair`, `DictionaryRepository` and `DictionaryStorage` to attach a manual integrity check button to the Installed dictionaries section on the Dictionaries screen (`DictionariesViewModel` / `DictionariesScreen`), alongside inline error status and recovery controls on damaged dictionary cards and the existing Home problem card. Keep registry ID, priority and enabled state intact across reinstallation.
2. Define version-aware required engine files for legacy installs (`index.json`, `.hoshidicts_1..4`, `hash.table`, `bloom.filter`, `blobs.bin`, optional `dict.zstd`/`media.*` for regular dictionaries; `index.json` + valid `form_of.bin` for forms-only dictionaries). Validate existence, readable metadata and structural headers (`FormOfTableFile`, native `HoshidictsNative.verify` when available). Record file sizes and SHA-256 manifest (`integrity.json`) for new installations, and backfill it after a legacy install passes full structural verification. Separate quick load-time / startup checks (file existence + recorded byte lengths + quick structure) from the full manual scan (SHA-256 verification + full structural check + legacy baseline backfill).
3. Report and isolate a broken dictionary in `DictionaryRepository.load` / `usable` while keeping other working dictionaries available. Confirm that installing from the APK, downloading from the catalog or importing a replacement each repairs the appropriate case (keeping the existing working copy until the staged replacement passes integrity checks and loads). For personally imported dictionaries without a catalog entry, preserve the re-import hint + Remove action.

**Acceptance.** Extend the [existing repair coverage](../test-model.md) for a missing directory, one missing file inside a nonempty directory, a truncated file, and a same-size modification with an integrity baseline. Exercise a legacy dictionary and verify that a failed repair retains any working prior copy.

## 6. Home audio warning

1. **Confirmed display, classification and expiry rules (`AudioFinder`):**
   - Keep tracking per `(AudioSource, Language)` in process memory using the injected `clock` (`System::currentTimeMillis` in production). Reset/drop expired state on every read (`recentFailures()`), update (`note()`), or success, without spawning background timers or network probes when opening Home.
   - **Immediate configuration/format errors (threshold = 1):** `NotAudioListException` (`NOT_A_LIST`), `SourceListException` (`SOURCE_LIST`), and client HTTP `4xx` responses on page/index/manifest fetches (`HttpStatusException` with `400..499` excluding `429`), as they indicate a wrong URL or wrong source type rather than a transient network glitch.
   - **Transient/network/server failures (threshold = 2 consecutive within 10 minutes):** `TIMEOUT`, `REFUSED` (`ConnectException`, including stopped loopback servers even in Forced Offline Mode), `SECURE_CONNECTION`, `HttpStatusException` (`>= 500` or `429`), `CommonsErrorException` (`cirrussearch-regex-too-busy-error`), and `OTHER`.
   - **Unchanged exclusions (neither failure nor reset):** `CancellationException` (including higher-priority `rank == 0` cancelling lower sources in `find()`), `UnknownHostException` (offline device / DNS unreachable), `OfflineModeException`, and normal "no recording for this word" answers (`404`/non-audio clip in `download()`, empty HTML/JSON/Commons candidate list).
   - **Expiry & window boundaries:**
     - Window accumulation for threshold-2 errors starts at `firstFailureAt`. If a second transient error arrives with `now - firstFailureAt <= 10 min`, the warning activates (`warningUntil = now + 10 min`); subsequent consecutive failures extend `warningUntil = now + 10 min`. If `now - firstFailureAt > 10 min`, the old single error expires and the new failure starts a fresh sequence (`count = 1`, no warning yet).
     - Both threshold-1 and threshold-2 active warnings expire once `now >= latestFailureAt + 10 min` (`recentFailures()` prunes expired records lazily so stale entries never linger in memory or reappear after editing a source URL back).
2. **Fix premature failure-clearing and cover every request path (`AudioFinder` + `HomeViewModel`):**
   - Move failure reset in `firstClip()` so `(source, language)` resets only when `attempt { ... }` completes normally **after** fetching candidates and finishing clip download checks (fixing the current premature reset between `candidatesOf` and `downloadChecked` where a `CUSTOM_JSON`/`WIKTIONARY` list succeeds but the clip download fails).
   - Route normal lookup paths (`find`, `candidates`, `download`) and manual Settings checks (`test`) through the same state machine (since `WIKTIONARY` wraps multiple internal `commonsFiles` `async` requests in one `attempt`, one word lookup still counts as one attempt, not N). Wait safely on concurrent updates using thread-safe `ConcurrentHashMap.compute`.
   - Keep `clipCache` skip-on-failure rule (`!failed || best?.rank == 0`), Home's source priority order (`currentFailures`), `several`-language card grouping, `LocalNetworkAllowButton`, `"Audio settings"` navigation, and explicit `"Dismiss"` (`clearFailures()`). Removing or editing a source in Settings continues to drop its stale warning on Home immediately via `currentFailures` + `LifecycleResumeEffect` `refresh()`.
3. **Unit & device verification:**
   - Extend `AudioFinderTest` and `CurrentFailuresTest` (with fake `clock`) covering: (a) 1st transient timeout does not trigger `recentFailures()`, (b) 2 consecutive transient timeouts within 10 min activate the warning and 3rd extends expiry, (c) gap `> 10 min` between transient failures starts a new 1-count sequence without warning, (d) intervening success (or empty "no recording" 200/404 clip response) resets a 1-failure sequence so the next error stays silent, (e) 1st `NOT_A_LIST`/`SOURCE_LIST`/HTTP `404` on JSON list warns immediately, (f) active warning expires cleanly after 10 min while process stays alive, (g) `rank == 0` cancellation of lower sources, `UnknownHostException`, and `OfflineModeException` leave sequences untouched, (h) shared source failing only in one language affects only that language's card, and (i) mixed `find`/`candidates`/`download`/`test` traffic.
   - Update `ai/test-model.md` (`AUD2` / `AUD18` / new case if needed) and verify Settings-to-Home recovery on the emulator (confirming opening Home makes zero audio HTTP requests).

4. **Brief failure reason in "No audio found" message (owner remark 2026-12-07):**
   - When an audio lookup/download produces no clip and **all** queried sources failed with an error (or Forced Offline blocked remote sources with no cached/local/TTS clip), include a brief parenthesized reason (1–3 words or status code, e.g. `No audio found (timeout).`, `No audio found (HTTP 503).`, `No audio found (no network).`, `No audio found (offline).`, `No audio found (refused).`, `No audio found (SSL).`, `No audio found (bad format).`) from the **first failed source in priority order**. If at least one source answered normally with "no recording for this word", keep plain `No audio found.`.
   - Show the brief reason in **both** the popup Toast on clip playback / download failure and the empty disabled row in the long-press audio menu.

**Acceptance.** Transient network timeouts/refusals warn on Home only after 2 consecutive failures within 10 minutes, misconfiguration/client errors warn at once, warnings clear immediately on any real or test recovery and expire after 10 minutes without restarting the app, opening Home triggers no probes, and unit + emulator tests cover every boundary.

## Verification and release bookkeeping

- Add the new device cases to [the test model](../test-model.md), extending the coverage for download and repair and for network audio warnings (`DIC11`, `AUD2`, `AUD18`).
- For each application milestone, run the focused unit tests and device checks. Before delivery run the repository's build, unit, lint, instrumentation-build, convention and page-script gates, plus release vital lint. Record device and network observations separately from synthetic fixtures.
- **Periodic catalog link check:** Add `scripts/catalog/check-links.mjs` (separate from offline CI unit tests) to verify that all external URLs across `dictionaries-v2.json` (`downloadUrl`, `mirrorUrl`, `indexUrl`, `mirrorIndexUrl`) and `overlay/src/main/assets/fonts/catalog.json` (`files[].url`) remain reachable (fast `HEAD` / 1-byte `GET` by default, optional `--verify-sha256`), plus a monthly scheduled + `workflow_dispatch` workflow in `.github/workflows/`.
- Update usage and architecture docs when behavior ships, the hosting inventory when assets are built or published, and the backlog and status after each verified milestone. Review the working tree before creating a milestone commit. Keep the existing sentence recording work out of these changes.

## Decisions at the relevant stage

| Decision | Evidence or input | When needed |
|---|---|---|
| First provider and publication list | Complete transfers, resume, free limits and redistribution evidence | After the hosting pilot and before publishing real assets |
| Internal audio format and first open audio language | Real export compatibility, device measurements, coverage and licensed size | Before freezing the package format and building the first public audio pack |
| Home warning rule | Confirmed 2026-12-07: 2 consecutive transient/network failures within 10 min, 10 min auto-expiry, 1st-attempt warning for config/format errors | Locked |

## Changelog

- 2026-12-05. Recorded the owner's decisions after the archive, hosting, audio format and dictionary repair research.
- 2026-12-05. Added the Home audio warning as a separate implementation task.
- 2026-12-06. Expanded all stages with dependencies, implementation steps, fault cases and acceptance criteria.
- 2026-12-06. Recorded the archive refresh, font and PanLex inventory, hash-matched duplicate report and initial Ethernet-bound hosting tests; the remaining source and network checks are open.
- 2026-12-06. Compared Ethernet and Xray egress with owner permission, measured larger transfers on both routes, added private source inputs and recorded outstanding network and redistribution checks.
- 2026-12-06. Published the first 16 approved dictionary conversions to Hugging Face (`vprlol/screenlate-dictionaries`, `25fc84e8a93726a7077e4f34ce51f91d84c590be`), integrated all 16 into `dictionaries-v2.json` with SHA-256 verification on pinned downloads, deferred the source-preference toggle until mirrored third-party entries exist, and verified real HF downloads and lookups (`MonWN mn-en`, `OpenRussian ru-en`) on API 30. Owner note (pending decision): keep research notes uncommitted, and decide whether to run a senior-model code review on this milestone first or finish the remaining deferred dictionary conversions/catalog work before a combined review.

- 2026-12-06. Recovered four private conversions, documented the historical PanLex CC0 evidence, and recorded owner phone measurements; mobile-VPN interruption diagnostics and remaining provider checks are open.
- 2026-12-06. Recorded the owner's successful mobile-VPN retry on both providers after changing VPN endpoints; GitHub CLI already has repository write access.
- 2026-12-07. Completed Stage 3 (`ORIGINAL_FIRST` vs `SCREENLATE_FIRST`), Batch 2 conversions, 15 upstream mirrors, Pass 1 & Pass 2 code-review fixes (including Mueller proper-noun rebuild at HF `9a686447`). Locked the owner's Stage 5 and monthly catalog link check choices: manual check button in the Installed dictionaries section with inline broken status/repair, keep re-import hint + Remove for personal imports, backfill SHA-256 baseline when a legacy install passes structural verification, and add a monthly GitHub Actions schedule + `scripts/catalog/check-links.mjs`.
- 2026-12-07. Confirmed Stage 6 rules and expanded its edge-case plan: 2 consecutive transient/network failures within 10 min with 10 min expiry, immediate warning on config/format/client-HTTP errors, unified lookup+test tracking, and fixing premature reset before clip download in `firstClip()`.
- 2026-12-07. Implemented and verified Stage 6 (`AudioFinder` failure threshold/window/expiry + `firstClip()` reset fix) and brief parenthesized popup "No audio found" error reasons across Toast and long-press menu (all 27 locales, JVM/JS tests, and API 30 emulator verification).

- 2026-12-08. The owner supplied the original Japanese Local Audio TAR.XZ for direct import. Screenlate will convert the archive on device, retain compatibility with the Android SQLite export, and show collection management below the source list. Installed audio is a reorderable source. Multiple recordings and their original source labels remain available in the clip menu. The owner requested repeated standards and specification reviews with reproducible findings fixed before each follow-up round.

- 2026-12-08. The owner confirmed that the first installed offline source goes at the top and can be reordered. A per-language switch limits word audio to installed collections with system speech as fallback. Link to the upstream instructions containing the original archive's torrent. Keep the personal archive out of Screenlate's downloads. The owner is deciding whether the separately licensed public pilot belongs in this branch.

- 2026-12-08. The owner confirmed two distribution paths: the upstream instructions for the full Local Audio archive and an additional, automatically installed Hugging Face pack containing recordings whose redistribution licenses are confirmed. The first public pack verifies catalog installation, offline use and version checks. It is an independent dataset.

- 2026-12-08. Publish a first hosted collection only if a broadly useful licensed dataset can be assembled. A tiny coverage sample is test material. Keep the upstream link scoped to Japanese and investigate available pronunciation archives for other languages.

- 2026-12-08. The owner confirmed a per-language audio catalog for complete and useful redistributable collections hosted on Hugging Face. Offer an upstream download guide when it has a fuller compatible archive. A collection fully mirrored by Screenlate needs no duplicate download guide.

- 2026-12-08. First standards and specification reviews confirmed a document permission cleanup race, an API 24 notification crash, a missing popup audio action after restart, stale network selections in local-only mode, an unhandled registry removal error, misleading fallback messages, and revision mismatches in catalog repair and attribution. Added fixes and regression coverage before the follow-up review.

- 2026-12-08. The second standards and specification reviews confirmed closure of the previous findings. Follow-up fixes bound recursive TAR metadata, validate that an audio sample can be read before replacing a pack, and await the persisted Forced Offline Mode preference before catalog and download requests. Storage exhaustion in the copy path now reports a disk space error. The full Japanese archive passed on API 30 without network.

- 2026-12-08. The owner additionally confirmed direct import of the upstream per-language Forvo ZIPs and a link to their download instructions. ZIPs keep the language selected in Audio settings and are handled as private file imports.

- 2026-12-08. Third-round reviews confirmed the earlier fixes and identified decomposed filename compatibility, ZIP central-directory memory, and per-record JSON allocation risks. Words now match canonical Unicode forms, ZIP entries stream after validating the end records, and array indexes bound each decoded record. Instrumentation covers a decomposed Korean ZIP64 filename, a truncated replacement, recursive TAR metadata, and an unplayable replacement BLOB. All 27 UI locales carry the new strings.
- 2026-12-08. The fourth review found that streamed ZIP validation depended on local entry sizes and only checked the first central record. Read all central entries with bounded memory, use their lengths and CRCs for extraction, and cover ZIP64 and data descriptors. Enable NIO desugaring so TAR parsing runs on API 24.
