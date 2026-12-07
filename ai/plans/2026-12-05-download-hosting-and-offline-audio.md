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
| Home audio warning | Include the network audio warning as a separate task in this plan. |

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

### Import compatibility and package format

1. Start with the Local Audio Android export in the [format research](../notes/audio-pack-research.md). Use a small open test fixture that includes multiple sources with the same filename, a missing clip, a reading distinction and both Opus and MP3. Exercise an independently generated real export for compatibility. Keep fixture provenance and attribution. Use test data for AnkiDroid work.
2. Compare a validated, read-only copy of `android.db` with a Screenlate-owned SQLite pack with indexed metadata and per-clip bytes. Measure peak temporary disk use, import time, database size, cold and warm lookup, and playback start. Query metadata before retrieving a bounded chosen clip. Add an offset-based store only if the measurements show a need. Record the selected format and the schema and codec compatibility results.
3. Select one pilot language by comparing openly licensed Commons or Lingua Libre recordings with a representative vocabulary sample. Record distinct words covered, reading matches where applicable, size and attribution. Build a single versioned pack for the chosen format, with stable ID, language, revision, size, hash and a per-recording attribution record. Compare the result against the measured provider limits before publishing.

### Install, play, update and recover

1. Add both inputs to audio management. File import uses the system picker and copies input into app-private persistent storage. Downloads reuse the existing resumable transfer behavior where it fits. Show progress and actionable failures and track how much space is needed to install or replace a pack.
2. Stage each input, validate its type and required data, and then activate the finished version in the pack registry. Leave the current version usable until activation succeeds and any current playback reads finish. On restart, identify uncommitted staging files separately from active installations. A corrupt or missing installed pack should make only that pack unavailable and offer download again or file import, according to its origin.
3. Integrate with `AudioFinder`, `AudioSettings`, `AudioPlayer` and the existing clip menu and AnkiDroid export. Use the configured language and reading rules. Available offline packs act as a local source before network fallback. Present local results in forced offline mode, normal playback and the clip picker. Materialize only the selected clip when the existing player or AnkiDroid needs a file. Keep installed bytes out of the temporary playback cache.
4. Add manual version checks for downloaded packs. Match by stable pack ID and verify the replacement before switching. Mark personal imports as file imports and support explicitly selecting a file to replace one. Preserve the existing installation if the selected replacement is incomplete or invalid.

**Acceptance.** Install a real export from a selected file and an open pack by download. Play each with network access disabled, choose a clip and export it to the emulator's test collection. Move the original picked file after installation and verify playback still works. Check a valid update, cancellation, process death, insufficient storage, bad schema, corrupt clip or package, missing installed file, wrong reading and a term with no local result. Run device checks on API 24 and a current Android environment.

## 5. Dictionary integrity

1. Reuse `DictionaryRepair`, `DictionaryRepository` and `DictionaryStorage` to attach a manual integrity check button to the Installed dictionaries section on the Dictionaries screen (`DictionariesViewModel` / `DictionariesScreen`), alongside inline error status and recovery controls on damaged dictionary cards and the existing Home problem card. Keep registry ID, priority and enabled state intact across reinstallation.
2. Define version-aware required engine files for legacy installs (`index.json`, `.hoshidicts_1..4`, `hash.table`, `bloom.filter`, `blobs.bin`, optional `dict.zstd`/`media.*` for regular dictionaries; `index.json` + valid `form_of.bin` for forms-only dictionaries). Validate existence, readable metadata and structural headers (`FormOfTableFile`, native `HoshidictsNative.verify` when available). Record file sizes and SHA-256 manifest (`integrity.json`) for new installations, and backfill it after a legacy install passes full structural verification. Separate quick load-time / startup checks (file existence + recorded byte lengths + quick structure) from the full manual scan (SHA-256 verification + full structural check + legacy baseline backfill).
3. Report and isolate a broken dictionary in `DictionaryRepository.load` / `usable` while keeping other working dictionaries available. Confirm that installing from the APK, downloading from the catalog or importing a replacement each repairs the appropriate case (keeping the existing working copy until the staged replacement passes integrity checks and loads). For personally imported dictionaries without a catalog entry, preserve the re-import hint + Remove action.

**Acceptance.** Extend the [existing repair coverage](../test-model.md) for a missing directory, one missing file inside a nonempty directory, a truncated file, and a same-size modification with an integrity baseline. Exercise a legacy dictionary and verify that a failed repair retains any working prior copy.

## 6. Home audio warning

1. Confirm the display rule for the [warning from recorded audio requests](../notes/audio-sources.md#home-warning-for-network-audio). Proposed starting rule for review: two consecutive network failures for the same source and language within 10 minutes. A success resets the sequence. A warning expires 10 minutes after the latest failure. Use normal lookup and test traffic as evidence.
2. Keep the current source and language identity in `AudioFinder`. Track the information needed to expire warnings and clear them on recovery. Use an injectable clock for tests. Keep the Home card's source order and audio settings link. A normal response without a recording should follow the existing miss behavior. Preserve the existing exclusions for cancelled and forced-offline requests.
3. Cover a one-off timeout, repeated recent errors, expiration while the process remains alive, a successful real request or test, no recording, a removed source, and a shared source failing in only one language. Verify that opening Home itself creates no audio probe and that the card clears after recovery.

**Acceptance.** The Home card follows the agreed count and time window. A successful retry removes only the warning for the corresponding source and language. Unit tests cover the time boundaries and a device check covers the Settings-to-Home recovery flow.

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
| Home warning rule | Owner choice of failure count and time window | Before coding the new warning threshold |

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
