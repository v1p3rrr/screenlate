# Plan: seamless silence cuts and phase-aligned splice crossfading (2026-12-15)

Status: implemented and verified (2026-12-15) on `codex/sentence-audio-recording`.
Related: [sentence audio recording plan](2026-11-19-sentence-audio-recording.md), [sentence audio engineering notes](../notes/sentence-audio-engineering.md).

## 1. Problem

When a user pauses a video mid-word, adds a word to open the audio editor, resumes playback in the background, taps **Refresh**, and cuts out the silence between the two halves of the utterance, an audible interruption remains in the middle of the word.

Root causes confirmed in code:

1. **Fixed `150 ms` padding on each edge (`300 ms` total silence):** `SilenceDetector.findSilenceCuts` shrinks every detected silence interval by `edgePaddingMillis` (`150 ms` default) on both sides. While appropriate for natural speech pauses with ambient audio, `300 ms` inside a paused word exceeds an entire syllable.
2. **Coarse `50 ms` RMS window quantization (`0–96 ms` residual silence even at `0 ms` margin):** `SilenceDetector` classifies non-overlapping `50 ms` windows. Just `2 ms` of loud speech (`RMS = 0.15`) inside a `50 ms` window yields window `RMS = 0.030 > 0.015`, keeping up to `48 ms` of trailing/leading zeros un-cut on each side.
3. **Hard sample-by-sample butt-splicing:** `AudioPreviewPlayer` (looping over `edit.kept`) and `AudioEditInputStream` (export) concatenate kept segments directly with zero overlap or phase alignment. Cutting close to speech introduces clicks/pops and leaves Android `AudioFlinger` / player pause fade-out (`10–30 ms`) + resume fade-in (`10–30 ms`) as an audible V-shaped loudness dip.

External limit (honest boundary): if a video player itself drops or re-buffers audio frames on pause/resume, missing consonants cannot be reconstructed; however, dead silence, volume dips, and splice clicks are eliminated.

## 2. Binding Decisions (Confirmed 2026-12-15)

| Topic | Decision |
|---|---|
| Digital silence margin | Automatically use **`0 ms` edge padding** for digital silence (video pause, interior `RMS <= 0.0005`, ≈ −66 dBFS). Preserve the user's configured `edgePaddingMillis` (default `150 ms`) for natural pauses with ambient/background audio. |
| Fine boundary precision | Refine detected pause edges using **`5 ms` windows with `2 ms` hop** (`±2 ms` boundary precision) via bounded edge-only slice reads, keeping the `296 KiB` analysis RAM budget intact. |
| Splice crossfading | Apply **phase-aligned raised-cosine overlap-add crossfading** (`16 ms` crossfade + up to `10 ms` 1-sample NCC phase search, covering a full pitch period down to `100 Hz`) at every internal cut seam, identically in **both** `Result` preview and Opus export. |
| `Original` preview & leading quiet | `Original` preview remains raw unmodified PCM. `detectLeadingQuiet` keeps its `150 ms` leading margin (with fine-edge onset precision). |
| UI & locales | No new settings, editor controls, or locale strings required. |

## 3. Technical Design

### 3.1. `SilenceDetector` — Two-Stage Boundary Refinement & Digital-Pause Classification

Files:
- `core/media/src/main/java/com/vpr/screenlate/core/media/SilenceDetector.kt`
- `core/media/src/main/java/com/vpr/screenlate/core/media/SentenceRecorder.kt`

Design:
1. **Stage 1 (Coarse pass, unchanged `296 KiB` RAM bound):**
   - Compute `50 ms` window RMS array and `separationThreshold(windows)` exactly as today (all abstention rules unchanged: `MIN_SOUND_RMS = 0.015f`, `MIN_CONTRAST_RATIO = 3.0f`, `QUIET_THRESHOLD_RATIO = 2.0f`).
   - Collect coarse runs of windows `< threshold` whose coarse duration is `>= maxOf(0L, minSilenceFrames - 2L * windowFrames)` so a pause slightly above `minSilenceMillis` is not dropped due to coarse boundary quantization.
2. **Digital-silence classification per coarse run `[startWin, endWin)`:**
   - Inspect interior coarse windows (`startWin + 1 until endWin - 1` when run length ≥ 3, otherwise `startWin until endWin`).
   - Classify as **digital silence** if at least 90% of interior windows have `rms <= DIGITAL_SILENCE_RMS` (`0.0005f`, ≈ −66 dBFS) and the median interior window is `<= DIGITAL_SILENCE_RMS`.
   - Use `effectivePadding = if (isDigitalSilence) 0L else paddingFrames`.
3. **Stage 2 (Fine edge refinement, `5 ms` window / `2 ms` hop):**
   - Accept an optional bounded slice reader `readSlice: ((AudioRange) -> ByteArray?)? = null` in `findSilenceCuts` (and `detectLeadingQuiet`).
   - In `SentenceRecorder.findSilence` / `initialSelection`, supply `readSlice` backed by `snapshot(sliceRange, contextId)` reading only the `±windowFrames` (`100 ms` = `9.6 KiB` at 48 kHz) neighborhood around each candidate boundary.
   - Left boundary refinement around `coarseStart`: read `[max(0, coarseStart - W), min(range.frames, coarseStart + W))`, scan `5 ms` windows advancing by `2 ms` hop, and set `refinedStart` to the end of the last fine window `>= threshold` (or `coarseStart` if slice unavailable).
   - Right boundary refinement around `coarseEnd`: read `[max(0, coarseEnd - W), min(range.frames, coarseEnd + W))`, scan `5 ms` windows advancing by `2 ms` hop, and set `refinedEnd` to the start of the first fine window `>= threshold`.
   - After refinement, enforce exact `refinedEnd - refinedStart >= minSilenceFrames`, then apply `cutStart = refinedStart + effectivePadding` and `cutEnd = refinedEnd - effectivePadding`, emitting `AudioRange(range.start + cutStart, range.start + cutEnd)` if `cutEnd > cutStart`.
   - When `readSlice` is null (e.g. non-seekable `InputStream` fallback), keep coarse boundaries gracefully while still applying digital-silence classification.

### 3.2. `AudioSplicePlan` — Deterministic Seam Geometry & Playhead Mapping

New file:
- `core/media/src/main/java/com/vpr/screenlate/core/media/AudioSplicePlan.kt`

Design:
- Immutable plan built from `(edit: AudioEdit, sampleRate: Int)` via `AudioSplicePlan.resolve(edit, sampleRate, readSlice)` (and `AudioSplicePlan.none(edit)` for raw un-spliced mode):
  - Target parameters at `sampleRate`:
    - `targetFadeFrames = sampleRate * 16L / 1000L` (`768` frames at 48 kHz = `16 ms`)
    - `targetMaxShiftFrames = sampleRate * 10L / 1000L` (`480` frames at 48 kHz = `10 ms`, full pitch period down to `100 Hz`)
    - `minSeamFrames = maxOf(16L, sampleRate * 4L / 1000L)` (`192` frames at 48 kHz = `4 ms`)
  - Per-segment budget clamping (prevents seam collision on short kept fragments):
    - Each kept segment `k` grants at most `kept[k].frames / 2` to its left seam (`k > 0`) and at most `kept[k].frames / 2` to its right seam (`k < kept.lastIndex`).
    - For seam `i` between `kept[i]` and `kept[i + 1]`:
      - `availA = kept[i].frames / 2`, `availB = kept[i + 1].frames / 2`
      - `fade = minOf(targetFadeFrames, availA, availB)`
      - If `fade < minSeamFrames`: `Seam(fadeFrames = 0, shiftFrames = 0)` (lossless butt-splice; preserves tiny synthetic unit-test fixtures).
      - Else: `maxShift = minOf(targetMaxShiftFrames, availB - fade)`.
      - `shiftFrames` (`0..maxShift`) is chosen once via 2-stage coarse/fine normalized cross-correlation (NCC) on `tailA` (`fade` frames) vs `headB` (`fade + maxShift` frames), or `0` if either edge is below `QUIET_PHASE_FLOOR` (`0.005f`).
  - Exact deterministic `outputFrames = edit.outputFrames - seams.sumOf { it.fadeFrames + it.shiftFrames }`.
  - Exact monotonic `sourceFrame(splicedOffset: Long): Long` mapping output playhead positions back to source frames across every seam.

### 3.3. `AudioEditInputStream` — Streaming Phase-Aligned Raised-Cosine Crossfader

File:
- `core/media/src/main/java/com/vpr/screenlate/core/media/AudioEditInputStream.kt`

Design:
- Add constructor overload taking `splicePlan: AudioSplicePlan = AudioSplicePlan.none(edit)` (existing 2-arg callers stay 100% unchanged and byte-exact).
- Maintain exact byte/frame accounting, single-byte read support, strict `EOFException` on truncated kept/excluded data, and bounded working memory (`~3.5 KiB` per seam):
  - For kept segment `i`:
    - Stream verbatim body bytes directly from `rawStream` up to the right-seam tail (`fadeFrames` frames at end of `kept[i]`).
    - At the seam between `kept[i]` and `kept[i + 1]`:
      1. Read `tailA` (`fadeFrames` frames) from end of `kept[i]`.
      2. Skip exclusion `[kept[i].endExclusive, kept[i + 1].start)` plus `shiftFrames` frames at the start of `kept[i + 1]` in `rawStream` (strict EOF check).
      3. Read `headB` (`fadeFrames` frames) from `kept[i + 1]` starting at `shiftFrames`.
      4. Blend `tailA[j]` and `headB[j]` using a raised-cosine (Hann) window:
         `wOut(j) = 0.5 * (1 + cos(π * (j + 0.5) / fadeFrames))`, `wIn(j) = 1.0 - wOut(j)`.
      5. Emit the `fadeFrames` blended frames, then continue streaming the remainder of `kept[i + 1]` verbatim.
  - **NCC phase search (`s in 0..maxShift`) inside `AudioSplicePlan.resolve`:**
    - Compute RMS of `tailA` and `headB[0 until fade]`; if either is `< QUIET_PHASE_FLOOR` (`0.005f`), pick `s = 0` immediately (no phase search needed on quiet boundaries).
    - Otherwise run 2-stage coarse (lag step 4, sample stride 4) → fine (`±4` lags, stride 1) normalized cross-correlation:
      `ncc(s) = sum(a[j] * b[s + j]) / sqrt(sum(a[j]^2) * sum(b[s + j]^2))`
    - Normalized cross-correlation is invariant to fade-out/fade-in amplitude ramps and maximizes constructive in-phase addition.
    - Performance: `~20,000` ops per seam (< `0.05 ms` CPU, `~4 KiB` transient buffer), executed once per cut before streaming.

### 3.4. Unified Pipeline for `AudioPreviewPlayer`, `AudioNormalizer`, and `AudioExporter`

Files:
- `core/media/src/main/java/com/vpr/screenlate/core/media/AudioExporter.kt`
- `core/media/src/main/java/com/vpr/screenlate/core/media/SentenceRecorder.kt`
- `core/media/src/main/java/com/vpr/screenlate/core/media/AudioPreviewPlayer.kt`

Changes:
1. **`AudioExporter.exportOpus`:** accept `outputFrames: Long = edit.outputFrames` (defaults to `edit.outputFrames` so existing callers/tests compile unchanged) and pass `outputFrames` to `AudioExportWorkspace` and `PcmAudioEncoder.encode`.
2. **`SentenceRecorder.export`:**
   - Resolve `splicePlan = AudioSplicePlan.resolve(edit, effectiveSampleRate) { slice -> readSnapshotBytes(slice, contextId) }` (using the already-acquired `snapshot` or sub-snapshot).
   - Pass `AudioEditInputStream(it, edit, splicePlan)` and `splicePlan.outputFrames` to both `AudioNormalizer.analyze` and `AudioExporter.exportOpus`.
3. **`AudioPreviewPlayer`:**
   - In `RESULT` mode:
     - Resolve `fullSplicePlan` for `edit` once at the start of `playRun` (using `snapshotProvider`).
     - Compute `normalizeGain` by streaming `AudioEditInputStream` with `fullSplicePlan` (exact same gain as export).
     - Build `subEdit` for playback starting at `run.start` and resolve `playSplicePlan` (or slice `fullSplicePlan` starting from `run.start` so seeking right near a seam matches full playback cleanly!).
     - Stream a single snapshot of `AudioRange(run.start, edit.selection.endExclusive)` through `AudioEditInputStream(stream, subEdit, playSplicePlan)` into `SonicTimeStretcher` / `AudioNormalizer` / `AudioSink`.
     - Map `playedFrames -> sourceFrame` using `playSplicePlan.sourceFrame(...)`.
   - In `ORIGINAL` mode: completely unchanged (raw continuous PCM).

## 4. Verification Plan

1. **Unit tests (`core:media`):**
   - `SilenceDetectorTest`:
     - Digital-zero pause (video pause) gets `0 ms` padding with `±2 ms` precision, even when sound ends/resumes mid-50 ms window (`2 ms` into window).
     - Pause slightly above `minSilenceMillis` (`1520 ms`) split across 50 ms window boundaries is still detected.
     - Ambient/non-zero background pause still preserves configured `edgePaddingMillis` (`150 ms`) with `±2 ms` edge precision.
     - Digital pause with `20 ms` fade-out and `20 ms` fade-in ramps trims cleanly to the fade ramps without clipping quiet speech.
     - Existing abstention tests (uniform noise, low contrast 2.2:1, uniformly quiet, 30-min budget, cancellation) continue to pass.
   - `AudioSplicePlanTest` & `AudioEditInputStreamTest`:
     - Anti-phase sine waves (`+sin` before cut, `-sin` after cut) are aligned in-phase by NCC so the blended seam maintains full amplitude with no cancellation dip and no step-click.
     - Simulated `AudioFlinger` `20 ms` fade-out + `20 ms` fade-in across a cut blends to smooth, near-constant amplitude without a zero dip.
     - Short kept segments safely clamp or disable seams without overlap/collision; single-byte reads and strict `EOFException` checks still hold.
     - `sourceFrame` mapping stays monotonic and within `selection` across multiple seams.
   - `AudioPreviewPlayerTest` & `SentenceRecorderTest`:
     - Exact byte-for-byte parity between `AudioPreviewPlayer` (`RESULT` mode) and `AudioEditInputStream` (export), both with and without normalization and at `1×` / `1.5×` speed.
     - Existing small-fixture tests stay green.
2. **Host verification gates:**
   - `./gradlew assembleDebug testDebugUnitTest lintDebug assembleDebugAndroidTest :build-logic:convention:test :app:lintVitalRelease`
   - `npm --prefix scripts/page-tests test`
3. **Device/emulator verification:**
   - Run `AudioExporterDeviceTest` on Android 11 emulator (`Screenlate_API30_x86` / `Screenlate_API30_glide`, `-no-audio`), including a new decoded Opus test verifying spliced multi-cut duration and seamless waveform continuity.
4. **Documentation updates:**
   - Add changelog entry to `ai/plans/2026-11-19-sentence-audio-recording.md` recording the approved digital-pause `0 ms` margin and phase-aligned crossfade splice decisions.
   - Update `docs/architecture.md` and `ai/status.md`.
