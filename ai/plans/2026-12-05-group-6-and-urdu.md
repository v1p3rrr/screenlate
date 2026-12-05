# Group 6 Languages + Urdu Implementation Plan (2026-12-05)

## Resume / Handoff

- **Active branch:** `languages/group-6` (branched from `main` at `086df8d2`)
- **Current status:** Blocks 1–5 and Step 6 (Senior Code Review) complete; branch `languages/group-6` ready for owner acceptance
- **Last verified commit:** `cf0420c0` (`languages/group-6` — updating to Block 5 commit next)
- **Next block:** Step 6 — Senior Code Review (`git diff main...languages/group-6`)
- **Active wakeup timers:** `task-113` (4h10m) — cancel once Senior Code Review & final push complete
- **How to resume in a fresh session (Hydrogen Medium or Orchestrator):**
  1. Check `git -C d:/Documents/ClaudeProjects/Screenlate status -sb` and `git log -n 5 --oneline` on `languages/group-6`.
  2. Ensure `YOMITAN` is cloned at `e7334a96106a6c74e6fa75bd33a5ea1219d92712` (or clone with `--filter=blob:none`).
  3. Continue from the first unchecked block below, running all block tests, committing, and pushing to `origin/languages/group-6` after each block.
  4. Once all 5 blocks are done, perform a senior code review (`git diff main...languages/group-6`) and run the full build/test/lint gates.

---

## Goal & Scope

Implement the final 8 lookup and recognition languages on `languages/group-6`, bringing Screenlate from 62 to **70 source languages**:
- **Block 1 (`6c`):** Tatar (`tt`), Bashkir (`ba`)
- **Block 2 (`6b`):** Icelandic (`is`), Afrikaans (`af`)
- **Block 3 (`6a`):** Catalan (`ca`), Galician (`gl`)
- **Block 4 (`6e`):** Urdu (`ur`)
- **Block 5 (`6d`):** Sanskrit (`sa`)

Group 5f candidates `yi` (Yiddish), `arz` (Egyptian Arabic), and `aii` (Assyrian Neo-Aramaic) are cancelled by owner decision (2026-12-05).

---

## Binding Decision Table

| Topic | Decision |
|---|---|
| Order | `tt + ba` -> `is + af` -> `ca + gl` -> `ur` -> `sa` |
| Measurements | No emulator runs; rely on PC research in `ai/plans/2026-10-20-group-6-research.md` & `ai/notes/languages.md`, plus `coverage.mjs`, `glue.test.mjs`, JVM tests, Android lint, and `assembleDebugAndroidTest`. |
| Urdu (`ur`) | Include `wty-ur-ru` (~1,353 words) as an explicit threshold exception (`recommended = true`) alongside `ur-en`, `ur-de`, `ur-transcription`. Add `Noto Nastaliq Urdu` (SIL OFL 1.1) to `fonts/catalog.json`. Default flag: `pk`. Recommended OCR: `paddle-arabic`. |
| Sanskrit (`sa`) | Reliable longest-dictionary-start lookup + import cleanup (`HeadwordMarks`, footnote digits, middle dots) + safe word-end variants. No mid-word second-word restoration on mid-token taps. |
| Git & Push | Commit and push each finished block to `origin/languages/group-6`. Never modify or push `main`. |
| Code Review | Hand back for senior code review of `git diff main...languages/group-6` once all 5 blocks pass. |

---

## Block Checklist

- [x] **Step 0:** Branch `languages/group-6` from `main`, Yomitan checkout, plan & backlog update, initial push
- [x] **Block 1 (`6c`):** Tatar (`tt`) & Bashkir (`ba`) — `TatarSupport`, `BashkirSupport`, Turkic engine updates + Question 27 filter, `Җ/җ` fold, flags `ru-ta`/`ru-ba`, catalog/Leipzig/Paddle, 27-locale strings, tests
- [x] **Block 2 (`6b`):** Icelandic (`is`) & Afrikaans (`af`) — `IcelandicSupport`, `AfrikaansSupport`, OCR `misreadSpellings` (`Þ`/`Æ`), `'n` word-start, Dutch fallback, flags `is`/`za`, catalog/frequency/OCR, 27-locale strings, tests
- [x] **Block 3 (`6a`):** Catalan (`ca`) & Galician (`gl`) — `CatalanSupport`, `GalicianSupport`, `l·l` connector & variants, Spanish fallback, Galician contractions, flags `es-ct`/`es-ga`, catalog/frequency/OCR, 27-locale strings, tests
- [x] **Block 4 (`6e`):** Urdu (`ur`) — `UrduSupport`, RTL & `۔`/`؟` terminators, `Noto Nastaliq Urdu`, `ur-ru` exception, `paddle-arabic`, flag `pk`, 27-locale strings, tests
- [x] **Block 5 (`6d`):** Sanskrit (`sa`) — `SanskritSupport`, Vedic accents & import cleanup, longest-start sandhi lookup, `Tiro Devanagari Sanskrit` + Mukta/Tiro Hindi, `FlagsTest` 6 India languages, 27-locale strings, docs, full verification gates
- [x] **Step 6:** Senior code review of `git diff main...languages/group-6` & final push

---

## Data Checks & Notes Log

*(Recorded by each block as it runs)*
