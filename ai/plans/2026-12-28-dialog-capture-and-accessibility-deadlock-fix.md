# Hotfix Plan: Dialog Window Capture Offset & Main-Thread Accessibility Deadlock / Drag Lag (`v1.3.1`)

**Date:** 2026-12-28  
**Target release:** `v1.3.1` (hotfix over `v1.3.0`)  
**Scope:** Two code-verified bugs reproduced on Android 17 (API 37, `1260×2772`) in `v1.3.0` / `1.2.0-cbed4c74-min`:
1. **Main-thread 5-second self-deadlock / ANR and bubble-drag IPC storm** in `ScreenlateAccessibilityService`, `OverlayController`, and `ScreenCapturer`.
2. **OCR coordinate shift (~102 px right & down) on floating dialogs (`AlertDialog` / `Dialog`) on Android 14+ (API 34+)** in `ScreenCapturer`.

---

## 1. Bug Descriptions & Evidence

### Bug A: Main-thread `AccessibilityWindowInfo.root` 5-second self-deadlock, ANR, and drag lag

#### Observed symptoms & log evidence
- **Symptom 1 (horrible lag when popup opens, even outside dialogs):** Dragging the bubble becomes severely laggy as soon as the lookup popup appears, and stalls for ~5 seconds when opening the popup or bubble hold menu.
- **Symptom 2 (ANR crash):** `Process 30733 ended ... ANR ... "Input dispatching timed out (5a676dd com.vpr.screenlate.debug is not responding. Waited 5000ms for MotionEvent)."`
- **Four 5,000 ms main-thread freezes in `screenlate-log-20261228-202452.txt` (matching `AccessibilityInteractionClient.TIMEOUT_INTERACTION_MILLIS = 5000 ms`):**
  1. `19:01:06.447 → 19:01:11.606` (**5.16 s**) on a full-screen (`1260×2772`) scan immediately after `popup_opened` + `outside_catcher_changed`.
  2. `19:01:47.333 → 19:01:52.637 → 19:01:53.862` (**ANR**) immediately after `popup_opened` + `outside_catcher_changed`.
  3. `20:24:09.264 → 20:24:14.414` (**5.15 s**) immediately after `popup_opened` + `outside_catcher_changed`.
  4. `20:24:22.492 → 20:24:27.639` (**5,022 ms**) immediately after opening `BubbleMenu` (`VRI[]#12`): `Choreographer: Skipped 301 frames!`, `HWUI: Davey! duration=5022ms` (`IntendedVsync=62806612ms`, `Vsync=62811612ms` — exact 5,000 ms main-thread block).

#### Root causes in code
1. **Self-deadlock in `ScreenlateAccessibilityService.noteWindowsChange()` (`overlay/src/main/java/com/vpr/screenlate/overlay/ScreenlateAccessibilityService.kt:226-235`):**
   - Runs synchronously on the main thread on `AccessibilityEvent.TYPE_WINDOWS_CHANGED` when `WINDOWS_CHANGE_ADDED` is set.
   - Calls `window?.root?.packageName` on the newly added window — including **Screenlate's own overlay windows** (`Popup` WebView, `outsideCatcher`, `BubbleMenu`, `LayerView`).
   - `AccessibilityWindowInfo.getRoot()` executes a synchronous Binder IPC to `system_server`, which dispatches `findAccessibilityNodeInfoByAccessibilityId` back to the target window's `ViewRootImpl` on the target process's main thread. When the target window belongs to Screenlate's own process and the local `AccessibilityCache` misses (always true for newly created/shown windows), the main thread blocks waiting on itself until the 5,000 ms timeout expires.
   - The same self-deadlock hazard exists in `foregroundAppPackage()` (`:172-176`), `visibleAppPackages()` (`:179-201`), and `ScreenCapturer.collectAppWindowSnapshots()` (`overlay/src/main/java/com/vpr/screenlate/overlay/capture/ScreenCapturer.kt:207-224`) whenever they run on the main thread while Screenlate's own window is visible (or when two Screenlate instances, e.g. Release + Dev, mutually query each other's `window.root` on their main threads).
2. **Unconditional synchronous IPC storm on every `TYPE_WINDOWS_CHANGED` in `OverlayController.onWindowsChanged()` (`overlay/src/main/java/com/vpr/screenlate/overlay/OverlayController.kt:1286-1289`):**
   - Introduced in `v1.3.0` (`036dfe87a`; compounded by `isOverlayDescendant()`'s `window.parent` traversal in `0145f1af2`).
   - Calls `videoAutoPause.onVisiblePackagesChanged(currentVisiblePackages(), service.packageName)` on **every** `TYPE_WINDOWS_CHANGED` event, even though `VideoAutoPauseController.onVisiblePackagesChanged()` immediately returns when `ownership == null` (`!videoAutoPause.hasActivePauseOwnership`).
   - Dragging the bubble (`windowManager.updateViewLayout(bubbleView, params)`) and showing/moving the popup emit `TYPE_WINDOWS_CHANGED` (`WINDOWS_CHANGE_BOUNDS`) at up to 60–120 Hz. Every event triggers `service.windows`, up to 8× `window.parent` per window, and synchronous `window.root` on every `TYPE_APPLICATION` window (and **twice** on the primary window!) directly on the main thread.
   - Unconditional `currentVisiblePackages()` calls also exist in `onForegroundApp()` (`OverlayController.kt:813`) and `dock()` (`OverlayController.kt:1335`) even when `!videoAutoPause.hasActivePauseOwnership`.

---

### Bug B: OCR coordinate shift (~102 px) on floating dialogs on Android 14+ (API 34+)

#### Observed symptoms & evidence
- Scanning Screenlate's Flag picker `AlertDialog` (and any Android/Compose `AlertDialog` / floating dialog with shadow `surfaceInsets` on API 34+) causes both cloud (Lens) and on-device OCR highlights and hit-testing to shift right by ~102 px and down by ~106 px.
- Log lines (`19:01:46.561`, `20:24:00.167`): `ScreenCapturer: Captured the window, 1248x1334, in 11 ms` on a `1260×2772` screen.

#### Root cause in code
- `ModernAccessibilityCapturer.capture()` (`overlay/src/main/java/com/vpr/screenlate/overlay/capture/ScreenCapturer.kt:81-98, 117-119`):
  ```kotlin
  val window = findAppWindow(pointX, pointY)
  if (window != null) {
      val bounds = Rect().also(window::getBoundsInScreen)
      return captureWindow(window.id, bounds) // -> CapturedScreen(bitmap, bounds.left, bounds.top)
  }
  ```
- For a floating `AlertDialog`, Android adds transparent `surfaceInsets` (~`32dp` ≈ `102 px` per side) around the dialog card for its drop shadow:
  - `service.takeScreenshotOfWindow(windowId, ...)` captures the full SurfaceFlinger buffer **including** `surfaceInsets` (`1248×1334`, real screen origin `≈ (6, 719)`).
  - `window.getBoundsInScreen(bounds)` returns the visible dialog layout frame **excluding** `surfaceInsets` (`≈ 1044×1130`, screen origin `≈ (108, 821)`).
- `OverlayController` then offsets all OCR boxes by `(captured.left, captured.top) = (108, 821)` instead of `(6, 719)`, shifting every word box diagonally by `(insetLeft, insetTop) ≈ (+102, +106)` px.
- Additionally, capturing only the dialog window excludes dimmed content behind the dialog.

---

## 2. Implementation Plan

### Part 1: Eliminate main-thread `AccessibilityWindowInfo.root` IPC & `onWindowsChanged` storm

#### 1.1. `ScreenlateAccessibilityService.kt`
- **Never call `window.root` on the main thread.**
- Make `foregroundAppPackage()` and `visibleAppPackages()` `suspend` functions (or run their body inside `withContext(Dispatchers.Default)`), OR provide `suspend` providers (`suspend () -> String?`, `suspend () -> List<String>`) to `OverlayController` so every caller executes `windows` + `parent` + `root` off `Dispatchers.Main`.
  - Keep a lightweight main-thread `cachedForegroundPackage` / existing `OverlayController.foregroundPackage` for any synchronous read; refresh it asynchronously via `scope.launch`.
  - Inside `visibleAppPackages()`:
    - Read `window.root?.packageName?.toString()` **at most once per `TYPE_APPLICATION` window** (cache by window ID / `AccessibilityWindowInfo` instance in a local map instead of calling `ForegroundWindow.pick(mapped)?.root` and then calling `it.value.root` again in the loop).
    - Recycle `AccessibilityNodeInfo` / `AccessibilityWindowInfo` on API < 33 if applicable (keep API 33+ no-op behavior).
- **Fix `noteWindowsChange(event)`:**
  - Only handle `WINDOWS_CHANGE_ADDED` and `WINDOWS_CHANGE_REMOVED`.
  - On `WINDOWS_CHANGE_REMOVED`: call `stopDiagnostics.windowRemoved(now, event.windowId)` synchronously (no IPC).
  - On `WINDOWS_CHANGE_ADDED`: launch a coroutine on `scope` (main) that switches to `Dispatchers.Default` to look up the window's `type` and `packageName`:
    - If `window.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY`: avoid calling `window.root` completely if `window.id` is unnecessary or resolve off-main; even better, off-main `window.root` cannot self-deadlock, **and** skipping `.root` for `TYPE_ACCESSIBILITY_OVERLAY` (or checking `event.packageName` / resolving off-main with a short guard) prevents any wasted Binder round-trip on our own overlay windows (`Popup`, `outsideCatcher`, `BubbleMenu`, `LayerView`).
    - Verify `ServiceStopDiagnosticsTest` contract (`added: accessibility overlay window of Screenlate` or `unknown`): if `window.type == TYPE_ACCESSIBILITY_OVERLAY`, calling `window.root` on `Dispatchers.Default` (never Main) is safe against self-deadlock AND preserves the exact diagnostic label; alternatively, pass `packageName` only when resolved off-main. Guard with `runCatching` and apply `stopDiagnostics.windowAdded(now, windowId, type, pkg)` back on Main so `ServiceStopDiagnostics` remains single-threaded.
- **Filter `TYPE_WINDOWS_CHANGED` in `onAccessibilityEvent`:**
  - Read `val changes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) event.windowChanges else 0`.
  - `noteWindowsChange(event)` only acts on `WINDOWS_CHANGE_ADDED` / `WINDOWS_CHANGE_REMOVED`.
  - Pass a `structuralChange: Boolean` (or skip auto-pause refresh) when on API 28+ the event ONLY contains `WINDOWS_CHANGE_BOUNDS` (or `WINDOWS_CHANGE_ACCESSIBILITY_FOCUSED` / `WINDOWS_CHANGE_TITLE`) — bubble dragging emits `WINDOWS_CHANGE_BOUNDS` at 60–120 Hz and cannot change which application packages are visible.
  - Note: still allow `placeDocked()` when `attached && state == State.DOCKED && !touching` on `WINDOWS_CHANGE_ADDED | WINDOWS_CHANGE_REMOVED | WINDOWS_CHANGE_BOUNDS | WINDOWS_CHANGE_PIP | WINDOWS_CHANGE_ACTIVE` (IME / system bar changes can resize or add/remove system windows while docked; while dragging, `state != State.DOCKED` and `touching == true` so `placeDocked()` is already skipped).
- **Update `foregroundCheck` (`TYPE_WINDOW_STATE_CHANGED`):**
  - Replace synchronous `foregroundAppPackage()?.let { controller?.onForegroundApp(it) }` with a coalesced `foregroundCheckJob` (`foregroundCheckJob?.cancel(); foregroundCheckJob = scope.launch { ... }`) that queries `foregroundAppPackage()` on `Dispatchers.Default` and delivers the result to `controller?.onForegroundApp(it)` on Main. Cancel `foregroundCheckJob` in `onDestroy()`.

#### 1.2. `OverlayController.kt`
- Change constructor providers to `suspend`:
  - `private val foregroundPackageProvider: suspend () -> String? = { null }`
  - `private val visiblePackagesProvider: suspend () -> List<String> = { emptyList() }`
- **`start()` (`:605`):** launch initial `foregroundPackage` read on `scope` instead of blocking `start()` on Main (guard against overwriting if `onForegroundApp` already ran).
- **`onWindowsChanged(structuralChange: Boolean = true)` (`:1286`):**
  - **Only** refresh visible packages when `structuralChange && videoAutoPause.hasActivePauseOwnership`!
  - Coalesce via a single `visiblePackagesJob: Job?` (cancel previous or debounce ~50 ms so rapid window transitions don't pile up IPCs), read `currentVisiblePackages()` off-main, then on Main call `if (videoAutoPause.hasActivePauseOwnership) videoAutoPause.onVisiblePackagesChanged(visible, service.packageName)`.
  - Keep `if (attached && state == State.DOCKED && !touching) placeDocked()` unchanged.
- **`onForegroundApp(packageName: String)` (`:813`):**
  - Guard with `if (videoAutoPause.hasActivePauseOwnership)` before launching `visiblePackagesJob` to update `videoAutoPause.onVisiblePackagesChanged(...)` (and synchronously pass `videoAutoPause.onForegroundAppChanged(packageName, service.packageName)` only if needed, or better: let `visiblePackagesJob` pass the full `currentVisiblePackages(packageName)` so a PiP player still visible in another window isn't prematurely dropped!).
- **`pausePlayerAfterPullOut()` (`:834`):**
  - Already called from `suspend` functions (`scanScreen`, `readAppTextOnly`). Make `pausePlayerAfterPullOut()` `suspend`, fetch `currentVisiblePackages()` off-main, verify scan is still open (`state != State.DOCKED`), then call `videoAutoPause.onPullOutPause(...)` on Main.
- **`dock()` (`:1335`):**
  - If `!videoAutoPause.hasActivePauseOwnership`, skip `currentVisiblePackages()` completely!
  - If `videoAutoPause.hasActivePauseOwnership && resumeVideo && settings.videoAutoResume`, launch a short coroutine to fetch `currentVisiblePackages()` off-main and call `videoAutoPause.onDock(visible, autoResumeEnabled = true)` on Main (guarded against a new pull-out happening in the ~1 ms window: if `state != State.DOCKED`, do not resume!).
  - If `videoAutoPause.hasActivePauseOwnership && (!resumeVideo || !settings.videoAutoResume)`, call `videoAutoPause.release()` synchronously (no IPC needed!).
- **Other `currentForegroundPackage()` call sites (`:457` gallery return, `:2708`):** already inside `scope.launch`, so calling `suspend fun currentForegroundPackage()` works cleanly without blocking Main.
- Cancel `visiblePackagesJob` in `stop()`.

#### 1.3. `ScreenCapturer.kt` (`collectAppWindowSnapshots`)
- Move `collectAppWindowSnapshots(service)` inside `withContext(Dispatchers.Default)` (since `ModernAccessibilityCapturer.capture()` is already `suspend`) so `window.root` is never called on the main thread when `multiWindowCapture` is enabled.

---

### Part 2: Fix Android 14+ floating/dialog window capture offset (`ScreenCapturer.kt`)

#### 2.1. Pre-capture detection of floating windows over another app window
- Extract a pure, unit-testable helper in `ScreenCapturer.kt`, e.g.:
  ```kotlin
  internal data class WindowBoundsSnapshot(
      val id: Int,
      val layer: Int,
      val bounds: Rect, // or left/top/right/bottom ints for JVM unit testing without Robolectric
      val isActive: Boolean,
  )
  ```
- When selecting the target `TYPE_APPLICATION` window under `(pointX, pointY)`:
  - Check whether `window` is layered **above** and **overlaps** another visible `TYPE_APPLICATION` window (`other.id != window.id && other.layer < window.layer && intersects(window, other)`).
  - **Why this works cleanly:**
    - **Normal fullscreen app:** no overlapping lower `TYPE_APPLICATION` window → keeps fast `takeScreenshotOfWindow` (no flicker).
    - **Split-screen apps:** side-by-side / top-and-bottom windows do not intersect → keeps fast `takeScreenshotOfWindow` (respects `multiWindowCapture` setting).
    - **PiP over fullscreen app (bubble on fullscreen app):** the fullscreen app is the *bottom* layer (`other.layer > window.layer`, not `<`), so pulling out on the main app still uses fast `takeScreenshotOfWindow` (respects `multiWindowCapture = false`).
    - **`AlertDialog` / `Dialog` / floating modal over `MainActivity` (or PiP when bubble is on PiP):** target window has a higher `layer` and overlaps the app window beneath it → skips `takeScreenshotOfWindow` directly and uses `withoutOverlays { captureDisplay() }` in a **single** screenshot (no 350 ms rate-limit retry, zero coordinate offset, and captures both the dialog and the dimmed background behind it).

#### 2.2. Post-capture size-mismatch safety net
- Even when no lower `TYPE_APPLICATION` window is present (e.g., a floating dialog over wallpaper/launcher, or a standalone freeform window with shadow `surfaceInsets`), after `captureWindow(window.id, bounds)` returns `shot`:
  - Check `if (shot.bitmap.width != bounds.width() || shot.bitmap.height != bounds.height())`:
    - Log a warning (`"Window capture size ${shot.bitmap.width}x${shot.bitmap.height} differs from bounds ${bounds.width()}x${bounds.height()}, falling back to display capture"`).
    - Recycle `shot.bitmap`.
    - Fall back to `withoutOverlays { captureDisplay() }`.
- Note on rate-limit retry: `captureDisplay()` uses `withIntervalRetry`, which waits `INTERVAL_MS` (350 ms) on `ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT`. Confirm `INTERVAL_MS` is sufficient (consider bumping retry wait or allowing 2 retries if needed — verify existing `ScreenCapturerTest`).
- Also check `findAppWindow(pointX, pointY)`: move `service.windows` lookup off-main (`withContext(Dispatchers.Default)`) or keep it lightweight (note `findAppWindow` does NOT call `window.root`, only `window.type`, `getBoundsInScreen`, `layer`, `isActive`). Moving `findAppWindow` + `collectAppWindowSnapshots` into a single `withContext(Dispatchers.Default)` block keeps all `service.windows` IPC off-main.

---

## 3. Edge Cases & Risk Checklist (for implementing & reviewing session)

1. **Bitmap leak on mismatch / cancellation:** If `captureWindow` returns a bitmap whose size mismatches `bounds`, ensure `shot.bitmap.recycle()` runs before falling back to `captureDisplay()` (and also on `CancellationException`).
2. **`dock()` race with immediate re-pull-out:** If the user docks and pulls out again within 1–2 ms while `dock()`'s async `visiblePackagesProvider()` is in flight, `dock()`'s continuation must check `if (state == State.DOCKED)` before calling `videoAutoPause.onDock(...)` (otherwise it could resume the video right after the new pull-out paused it).
3. **`onForegroundApp` ordering:** If `TYPE_WINDOW_STATE_CHANGED` fires rapidly across two apps (A → B), cancelling the previous `foregroundCheckJob` ensures stale A cannot overwrite B.
4. **Hidden apps + startup:** `OverlayController.start()` initializes `foregroundPackage` asynchronously; ensure `onForegroundApp` doesn't race with `start()`'s initial read (only assign in `start()` if `foregroundPackage == null`).
5. **`ServiceStopDiagnostics` thread-safety:** `windowAdded`, `windowRemoved`, `windowStateChanged`, and `report` all run on Main (even though `packageName` resolution runs on `Dispatchers.Default`). If `windowRemoved` arrives before the async `windowAdded` finishes, handle gracefully (e.g., check if already removed or keep bounded map).
6. **`FLAG_SECURE` dialog trade-off:** Fullscreen secure apps still use `takeScreenshotOfWindow` and throw `CaptureException.SecureWindow`. Only a secure floating dialog over another app window would go through `captureDisplay()` (Android blacks out secure surfaces in display captures). Acceptable trade-off.
7. **Emulator/device check:** Verify on API 34+ (or API 30 emulator + physical phone) scanning Screenlate's own Flag `AlertDialog` (both Cloud and On-device OCR) and dragging the bubble with the popup open + opening `BubbleMenu` — confirm 0 offset, 0 `Davey!` 5 s freezes, 0 ANRs.

---

## 4. Tests & Verification

### New / updated unit tests
- **`ScreenCapturerTest.kt`:**
  - Pure geometry test for `hasOverlappingLowerWindow(...)`:
    - Single fullscreen app → `false`.
    - Split-screen non-overlapping windows → `false`.
    - PiP over fullscreen app: target = fullscreen app (lower layer) → `false`; target = PiP (higher layer) → `true`.
    - Floating `AlertDialog` (higher layer) overlapping `MainActivity` (lower layer) → `true`.
  - Pure helper test for `matchesWindowBounds(bitmapWidth, bitmapHeight, boundsWidth, boundsHeight)` → `false` for `1248×1334` vs `1044×1130`, `true` for exact match.
- **`OverlayController` / `VideoAutoPause` / `ScreenlateAccessibilityService` tests:**
  - Verify `onWindowsChanged()` does **not** invoke `visiblePackagesProvider` when `!videoAutoPause.hasActivePauseOwnership`.
  - Verify `dock()` does **not** invoke `visiblePackagesProvider` when `!videoAutoPause.hasActivePauseOwnership`, and does not resume if re-pulled out before async lookup returns.
  - Verify `WINDOWS_CHANGE_BOUNDS`-only events are filtered from triggering auto-pause package scans.
  - Verify `ServiceStopDiagnosticsTest` continues to pass unchanged.

### Verification commands
```bash
export JAVA_HOME="/c/Program Files/Java/jdk-21"
./gradlew :overlay:testDebugUnitTest :app:testDebugUnitTest :overlay:lintDebug :app:lintDebug :app:assembleDebug :app:lintVitalRelease
```
Followed by a 2-round adversarial code review of the diff before tagging `v1.3.1`.
