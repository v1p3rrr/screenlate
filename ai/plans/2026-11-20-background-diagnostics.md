# Background service diagnostics and performance preservation

## Decision table

| Topic | Decision |
|---|---|
| Scope now | Add diagnostic logs and the owner's November 21 outside-tap disabled-mode experiment; defer resource optimizations, including changes to existing HUD/About polling. |
| Outside-tap experiment | When the existing option is off, do not add its catcher window or register its receiver. Keep the option available. Rebuild overlay window order only when switching the option; retain the WebView and loaded OCR models. |
| Availability | Expanded monitoring only for debuggable Dev builds, including debug-signed minified builds explicitly marked debuggable. |
| Sampling | State events plus one resource sample per minute on a background thread. No alarm, wake lock, network request or sleeping-device wakeup. Coalesce event samples. |
| Privacy | No recognized text, lookup terms, sentence/note contents, app navigation URLs or third-party foreground app identities. Fixed labels, own process metadata and numeric measurements only. |
| UX invariant | Keep OCR models and WebView; preserve OCR quality, dictionary results and warm opening latency. No System.gc(). |
| Persistent operation | The owner rejects reopening the activity every hour as normal use; any exemption/fix must preserve functionality and responsiveness. |
| Later idle work | Only docked, popup closed and no active scan, after at least 10-15 seconds of grace, or on explicit screen-off. Do not disrupt recording, notes or other legitimate work. |
| Audio crash | Separate sentence-audio branch owns reproduction/fix; this task supplies exact crash evidence and a handoff. |
| Workspace | Isolated worktree from main; do not modify the audio session's dirty checkout or merge its feature commits. |

## Current implementation

1. Preserve process name, real/package UID and last-sampled memory semantics in exit records. Select the latest main-process exit for About without discarding isolated exits from the exported history. Do not label every USER_REQUESTED exit a force-stop.
2. Add Dev background monitoring: service connection, keep-alive request/actual foreground lifetime, dock/scan/popup/catcher/WebView transitions, screen on/off and power-policy events. Include monotonic time alongside log wall time.
3. Collect main-process PSS categories, RSS, native allocation, Java heap, CPU deltas, elapsed/awake intervals, thread/descriptor counts and system memory availability. Read power/idle/battery-exemption/background restriction/standby state where supported. Mark unavailable values; do not claim access to private OEM policy or separate renderer metrics.
4. Keep events in the existing persistent bounded journal and include a current snapshot in normal log export. A killed process cannot log its own final callback: the following launch appends historical exit records.
5. Unit-test process attribution and measurement timing/coalescing. Build/lint affected modules. Validate capture/export and release gating on an isolated emulator package; real PowerGenie cleanup remains a physical-device observation, not an emulator result.

## Preliminary optimization proposals, not approved changes

| Candidate | Evidence needed | Preserved behavior / acceptance |
|---|---|---|
| Share HUD/About samples and move existing memory reads off main | Main-thread sampling duration and counts | Same displayed metrics; no added scan or popup delay. |
| Suspend diagnostic UI work at screen-off / accepted safe idle | Idle CPU deltas and actual attached state | Immediate fresh sampling on return; no model/WebView lifecycle change. |
| Gate existing MNN intermediate-buffer trim by accepted safe idle | Actual allocation savings, next-scan timing | Models remain loaded; no loss of OCR quality; do not increase warm latency. |
| Pause a hidden WebView instance without destroying it | Hidden-page CPU and paired resume timing | No global pauseTimers, no frozen Search, no lost DOM/history, no added opening delay. |
| Control heavy result payload work | Candidate count, serialization/render timings and payload sizes | Same ordering, definitions and lookup results; no arbitrary candidate cap. |
| Catcher A/B observation | c834fd65 fresh PIDs 28278 and 7878 never attach a catcher and still receive PowerGenie stops | Clean-start observation complete. Window presence/active handling is not necessary; redesign is not a demonstrated cleanup remedy. |

## Hypotheses and discriminating evidence

1. OEM inactivity/classification differs from overlay interaction: compare actual screen/idle/standby state and recorded bubble use before natural exits.
2. Extra window or active catcher affects OEM classification: compare matched runs with active catcher disabled, then (only if needed) an explicitly approved no-catcher-window build.
3. Resource history influences cleanup: compare interval CPU/memory and actual foreground lifetime. A force-stop description does not expose the proprietary selection threshold.

## Changelog

- 2026-11-20: Owner selected Dev-only expanded logs, state events plus minute samples, and logs-only implementation. All optimizations remain proposals. Existing models, WebView and runtime behavior are binding invariants.

- 2026-11-21: The owner supplied a second log after overnight resets. Two diagnostic-build force-stops follow screen-off by 2.294/2.627 seconds, with stable memory/low CPU and actual keep-alive/exemption present. OEM duration starts near the last app activity pause plus 600-672 ms. Correct stale popup-close telemetry and add activity started/stopped events; all optimizations remain deferred. Full evidence: [OEM follow-up](../notes/oem-background-limits.md#honor-overnight-follow-up-2026-11-21).

- 2026-11-21: Owner requested practical cleanup exclusions and confirmation of onset. Reopening the activity periodically is explicitly not an acceptable operating requirement. Primary-source check found no verified consumer per-app inactive-clean exemption beyond already configured controls; HONOR MDM persistent-app API needs enterprise/vendor authorization. Global component disabling is only an unapproved, device-specific experiment. No device settings changed.

- 2026-11-21: Owner requested a closer code check of the first affected build. The exact installed range is c129a5e7..41155f1d; unconditional attachment of the new outside-tap window is a concrete candidate, not a proven OEM trigger. Audited conditional screen-off closure and editor-scoped crop synchronization. No runtime changes or revised experiment decisions. [Source audit](../notes/oem-background-limits.md#first-affected-build-source-audit-2026-11-21).

- 2026-11-21: Owner authorized an optional-window test build and analysis of alternative implementations. Chose no catcher/receiver when the setting is off, with a window-group rebuild only on mode changes to preserve stacking and retained WebView/models. The logs-only scope now has this explicit exception; resource optimizations stay deferred. Regression goes red with two windows before the fix; three instrumentation cases, including real input/stacking, pass on API 30. Redesign candidates are recorded in OEM notes and remain unimplemented.

- 2026-11-21: Owner supplied the 13:07 journal from logging-only 3a277a89, before the optional-window change. Two additional screen-off-adjacent PowerGenie exits include a 6.878-second process; first process never scanned/opened a popup and survived about 51 minutes after its hidden renderer disappeared. Preserve the distinction from the pending c834fd65 experiment. [Midday evidence](../notes/oem-background-limits.md#midday-follow-up-on-the-previous-diagnostic-build-2026-11-21). No runtime changes.

- 2026-11-21 evening: Owner reports another kill on c834fd65. Confirmed catcher absent for 71 minutes before PowerGenie exit at 14:26:43; last screen-off was 11m30s earlier, so immediate adjacency is not universal. OEM suffix again aligns near activity pause; task-removal action is unknown (owner does not remember). Current 18:10 process starts with the feature OFF and no catcher from startup, so continue the existing observation. No new behavior decision, optimization or build. [Evidence](../notes/oem-background-limits.md#disabled-window-experiment-result-2026-11-21-evening).

- 2026-11-22: Owner requested historical onset/retained Dev APKs and release comparison. Verified adjacent c129a5e7, 75h27m baseline ee0d57cd, closer Nov 15 control 486cf819, and published v1.1.0. Prepared verified local APK copies and bounded schema/signing checks. Lower versionCode on older baselines and separate release package are recorded. No rollback/install, reset, new build or binding experiment decision. [Inventory/evidence](../notes/oem-background-limits.md#historical-apk-baselines-and-release-comparison-2026-11-22).

- 2026-11-24: Owner confirms archived c129a5e7 and audio 3d2835b0 trials. New journal proves two fresh-disabled c834 PowerGenie stops and two audio-build PowerGenie stops, with no new matching recording CRASH. c129 new starts are absent; its reported failure is not mapped to PowerGenie by this export, and a Nov 22 SIGNALED PID remains unassigned. Complete the existing clean-start observation without a new behavior decision; keep system/per-package policy as leading direction and all optimizations deferred. [Evidence](../notes/oem-background-limits.md#fresh-disabled-and-audio-branch-follow-up-2026-11-24).

- 2026-11-28 (Post-v1.2.0 backlog):
  - Isolate `DiagnosticsHud`, `ProcessDiagnostics`, `BackgroundDiagnostics`, and the About diagnostics card into `src/debug/` with no-op `src/release/` stubs (for now, release builds gate the UI in `AboutScreen` and `SettingsIndex` via `BuildConfig.DEBUG` and skip collecting diagnostic flows when unavailable).
  - Improve release notes rendering inside the app (About → Updates).
  - Consolidate all scattered future plans across `ai/plans/` and `ai/notes/` into one backlog document later (not now).

## Audio crash handoff

The owner's log records a main-process CRASH at 2026-11-20 11:22:36.056, PID 27795. The Java exception is
`IllegalArgumentException: Elapsed time must not move backwards`. Full R8 map ID:
`51ac93180a48325512f259a01a522886257ff53ceb5c50c301b1f775e5bb8336`.
The retained `screenlate-dev-c7e9b08e-min.mapping.txt` and `screenlate-dev-377c2125-min.mapping.txt` both match it.
Mapped path: bubble-menu recording-stop action -> OverlayController.stopSentenceRecording -> SentenceRecorder.stop ->
PcmStorageCoordinator.stop -> ScanAudioTimeline.stop -> ContextRetention.advance (line 54).

Investigate an earlier stop timestamp being applied after the writer has advanced retention while shutdown drains
accepted PCM. The monotonic clock itself is not shown to regress. Reproduce with a deterministic producer/writer/stop
ordering test, preserve the accepted prefix and source-time cutoff contract, and fix in the sentence-audio branch.
Do not hide the invariant failure with an unconditional clock clamp or change audio retention rules without evidence.
The force-stop log was supplied separately; this crash has no PowerGenie description. This diagnostics branch does
not contain core:media and does not implement the audio fix.

## Verification checkpoint

- core:common: 615 unit tests, 0 failures/errors, 3 existing skips.
- app: 300 unit tests, 0 failures/errors, 1 existing skip.
- overlay: 330 unit tests, 0 failures/errors.
- Debug lint passes in all three affected modules.
- BackgroundDiagnosticsDeviceTest passes on API 30 in its independent instrumentation package; real process fields
  reach the bounded log and a release-context flag gate refuses startup. No owner app/Anki access or force-stop.
- Physical-device natural-cleanup capture and warm-latency/endurance acceptance remain pending.

## Dev artifact

- Implementation commit: e8124d7b, pushed to origin/main without merging the sentence-audio branch.
- APK: `testdata/local-research/builds/screenlate-dev-e8124d7b-min.apk` in the original checkout.
  Package com.vpr.screenlate.debug, version 1.1.0-background-diagnostics-min (10100), ARM64 only, debuggable.
- SHA-256: `662A7FD1078EC05BAE768BB1AD0A4D9AE447E078BEA2549DA3C0FD857E1D3696`.
- Certificate SHA-256: `3d48893b7563cfa738335edcd9bcd0f148e4d76ef4086511b6eefb2d4e7c3d22`, matching earlier local Dev builds.
- This R8 build emits a partitioned mapping archive, not mapping.txt. Preserve the original
  `screenlate-dev-e8124d7b-min.mapping.prt` (21,260 class partitions plus metadata) for partition-aware retracing.
  Archive SHA-256: `2E324C463F0C57FBEA08A6289396ECD82080383D790C6D5B231828114C3290E2`.
- The app was not installed on the owner's phone. After a natural disappearance, reopen the app and export the
  complete log promptly; the new launch appends the historical main-process exit and any available prior state summary.

## Final verification and cleanup

- The ARM64 Dev APK builds successfully with R8 and the expected Dev signing certificate/debuggable flag.
- Normal release vital lint passes. Five existing real-WebView rendering/bridge/font tests pass on API 30.
  This page-only fixture excludes MNN JNI, which it does not call: the optional 32-bit x86 native build fails with
  incompatible elf_i386 objects in upstream MNN. ARM64 native assembly passed; no MNN source changes were made.
- Independent test packages were uninstalled and the owned read-only, host-silent emulator was shut down.
- Temporary source junctions used for native builds were removed; the source checkout's submodules and audio work
  remain untouched. A future fresh worktree build requires the usual submodule initialization.
- Physical-device cleanup selection, battery impact and warm-latency/endurance measurements remain acceptance work;
  neither the emulator smoke nor added logs establish a fix for the proprietary PowerGenie selector.

## November 21 follow-up artifact and verification

- Code/evidence commit: 3a277a89, pushed to origin/main. Expanded Dev logs now include activity started/stopped/destroyed,
  and ordinary popup hide records the closed state without detaching windows or replacing the WebView.
- 945 affected-module JVM cases pass, with three existing skips; core/common and overlay debug lint pass.
- PopupDiagnosticsTest fails on API 30 before the fix and passes afterward. The test uses window-manager proxies
  with a real retained WebView and distinguishes actual hidden UI from the stale diagnostic bit.
- ARM64 Dev APK: `testdata/local-research/builds/screenlate-dev-3a277a89-min.apk` in this diagnostic worktree,
  version 1.1.0-3a277a89-min (10100), same package and Dev certificate, debuggable.
- APK SHA-256: `11067BC5AC3F0C247776D2962642693CB305A9220C520D712F4A8E0EEC5C778E`.
  The matching original partitioned map is `screenlate-dev-3a277a89-min.mapping.prt` beside it.
- Suggested observation, not an automated workaround: opening then leaving the main activity once partway through
  an otherwise idle interval can test whether the cleanup age restarts there. Log actual stopped timestamps before
  claiming a reset. This changes no OCR/catcher settings and does not justify periodically launching an activity.
- All application resource/lifecycle optimizations remain deferred. The supplied traces support a candidate cleanup
  selector; no change in this update is claimed to prevent the proprietary force-stop.

- Normal release vital lint also passes after the follow-up. The independent test package was uninstalled, the owned
  read-only/silent emulator was shut down, and temporary native-source junctions were removed.
- Matching partition-map SHA-256: `C1B7EE35D1D4243D5684CE566AD571D6CD2F218DF14A51BFB34347C8D4ED071F`.


## Disabled outside-tap experiment artifact (2026-11-21)

- Owner explicitly authorized this behavior experiment in addition to logs. Code: c834fd65, pushed to origin/main.
- ARM64 minified Dev APK: `testdata/local-research/builds/screenlate-dev-c834fd65-outside-tap-min.apk` in this worktree.
  Version 1.1.0-c834fd65-outside-tap-min (10100), com.vpr.screenlate.debug, debuggable, 32,588,514 bytes.
- APK SHA-256: 8A45A7AEF4EE40FB5FB54304E35F6B405118EF7CD10551466899AE350A73FF13.
- Original R8 partition archive: `screenlate-dev-c834fd65-outside-tap-min.mapping.prt` beside the APK.
  SHA-256: 28E4931CA044FF732DCCE04A59E2D8E83D8B96CC350C43757555E81417E70DCB.
- Dev signing certificate remains 3d48893b7563cfa738335edcd9bcd0f148e4d76ef4086511b6eefb2d4e7c3d22.
- 330 overlay + 300 app JVM cases: zero failures/errors, one existing app skip. Overlay debug lint, final instrumented
  test compilation and normal release vital lint pass. Three popup instrumentation cases pass on API 30; the exact
  disabled-window regression first failed with expected=1/actual=2 before the fix. Real input/stacking smoke uses the
  independent test package's application overlays; synthetic screenshot inspected. No OEM-selector result claimed.
- Page-only x86 test fixture again excludes the unused upstream MNN JNI build task (previous elf_i386 issue); ARM64
  application assembly includes native OCR and succeeds. No native source changes.
- The initial packaging invocation hit PowerShell parsing of an unquoted dotted Gradle property; quoting the property
  corrected the command and the final APK build passed. No application fix was needed for this tooling error.
- Owner phone untouched; own independent test package uninstalled, owned read-only/silent emulator shut down, source
  junctions removed. Leave On tap outside OFF and observe ordinary use/overnight; export the full journal after a
  natural reset. Verify hideOnOutsideTap=false/catcherAttached=false for the interval. No periodic Activity launch.
