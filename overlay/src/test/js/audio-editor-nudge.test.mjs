import assert from 'node:assert/strict';
import { beforeEach, test } from 'node:test';
import { popupPage } from '../../../../scripts/page-tests/harness.mjs';

let page;
let AudioEditor;

beforeEach(() => {
    page = popupPage();
    AudioEditor = page.global('AudioEditor');
});

const tap = el => {
    if (!el) throw new Error('Cannot tap null element');
    el.dispatchEvent(new page.window.MouseEvent('click', { bubbles: true }));
};

function pointerEvent(type, props = {}) {
    const EventCtor = page.window.PointerEvent || page.window.MouseEvent;
    const ev = new EventCtor(type, { bubbles: true, cancelable: true, button: 0, ...props });
    if (props.pointerId !== undefined && ev.pointerId !== props.pointerId) {
        Object.defineProperty(ev, 'pointerId', { value: props.pointerId });
    }
    return ev;
}

const wait = ms => new Promise(resolve => setTimeout(resolve, ms));

test('fine controls panel toggles, persists via sequence-neutral nudgeSettings, and restores on open without dirty', () => {
    const sent = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => sent.push(JSON.parse(raw)) };
    AudioEditor.open({
        operation: 'fine-persist',
        sampleRate: 48000,
        totalFrames: 480000,
        selection: [48000, 240000],
        fineControlsOpen: false,
        nudgeStepMillis: 100,
    });

    const toggle = page.document.getElementById('sl-action-fine-tune');
    const panel = page.document.getElementById('sl-nudge-panel');
    const stepValue = page.document.getElementById('sl-step-value');
    const autoBtn = page.document.getElementById('sl-action-auto-preview');

    assert.equal(panel.hidden, true);
    assert.equal(toggle.getAttribute('aria-expanded'), 'false');
    assert.equal(stepValue.textContent, '0.1 s');
    assert.equal(autoBtn.getAttribute('aria-pressed'), 'false');

    const seqBefore = AudioEditor.state.sequence;
    tap(toggle);
    assert.equal(panel.hidden, false);
    assert.equal(toggle.getAttribute('aria-expanded'), 'true');
    assert.equal(AudioEditor.state.dirty, false);
    assert.equal(AudioEditor.state.sequence, seqBefore);
    const openCmd = sent.find(c => c.action === 'nudgeSettings');
    assert.ok(openCmd);
    assert.equal(openCmd.fineControlsOpen, true);

    // Step changes persist via nudgeSettings and switch time formatting to 2 decimals when < 100 ms
    tap(page.document.getElementById('sl-step-dec'));
    assert.equal(AudioEditor.state.nudgeStepMillis, 50);
    assert.equal(stepValue.textContent, '0.05 s');
    assert.equal(page.document.getElementById('sl-length-label').textContent, '0:04.00');
    assert.equal(AudioEditor.state.dirty, false);
    assert.equal(AudioEditor.state.sequence, seqBefore);
    assert.equal(sent.at(-1).action, 'nudgeSettings');
    assert.equal(sent.at(-1).nudgeStepMillis, 50);

    // Enable auto-preview -> never persisted, resets to false on next open
    tap(autoBtn);
    assert.equal(AudioEditor.state.autoPreview, true);
    assert.equal(autoBtn.getAttribute('aria-pressed'), 'true');
    assert.equal(AudioEditor.state.dirty, false);

    AudioEditor.close();
    AudioEditor.open({
        operation: 'fine-persist-2',
        sampleRate: 48000,
        totalFrames: 480000,
        selection: [48000, 240000],
        fineControlsOpen: true,
        nudgeStepMillis: 50,
    });
    assert.equal(panel.hidden, false);
    assert.equal(AudioEditor.state.nudgeStepMillis, 50);
    assert.equal(AudioEditor.state.autoPreview, false);
    assert.equal(autoBtn.getAttribute('aria-pressed'), 'false');
    AudioEditor.close();
});

test('step presets respect bounds and sub-second formatting avoids 0:60.0 rollover', () => {
    const sent = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => sent.push(JSON.parse(raw)) };
    const sr = 48000;
    // 59.96 s selection -> rounds to 1:00.0 at 1 decimal, 0:59.96 at 2 decimals
    const endFrame = Math.round(59.96 * sr);
    AudioEditor.open({
        operation: 'rollover',
        sampleRate: sr,
        totalFrames: sr * 70,
        selection: [0, endFrame],
        fineControlsOpen: true,
        nudgeStepMillis: 100,
    });

    assert.equal(page.document.getElementById('sl-length-label').textContent, '1:00.0');

    const dec = page.document.getElementById('sl-step-dec');
    const inc = page.document.getElementById('sl-step-inc');
    tap(dec); // 50 ms
    assert.equal(AudioEditor.state.nudgeStepMillis, 50);
    assert.equal(page.document.getElementById('sl-length-label').textContent, '0:59.96');
    tap(dec); // 20 ms
    assert.equal(AudioEditor.state.nudgeStepMillis, 20);
    assert.equal(dec.disabled, true);
    assert.equal(inc.disabled, false);

    // Step up to 1000 ms (1 s)
    for (const expected of [50, 100, 200, 500, 1000]) {
        tap(inc);
        assert.equal(AudioEditor.state.nudgeStepMillis, expected);
    }
    assert.equal(page.document.getElementById('sl-step-value').textContent, '1 s');
    assert.equal(inc.disabled, true);
    assert.equal(dec.disabled, false);
    AudioEditor.close();
});

test('clip boundary nudge taps clamp, push one Undo per tap, and hold-to-repeat pushes one Undo for entire hold', async () => {
    const sent = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => sent.push(JSON.parse(raw)) };
    const sr = 48000;
    AudioEditor.open({
        operation: 'nudge-hold',
        sampleRate: sr,
        totalFrames: sr * 20,
        selection: [sr * 5, sr * 10],
        fineControlsOpen: true,
        nudgeStepMillis: 100,
    });

    const startEarlier = page.document.getElementById('sl-nudge-start-earlier');
    const endLater = page.document.getElementById('sl-nudge-end-later');
    const undoBtn = page.document.getElementById('sl-action-undo');

    // Single tap moves start earlier by 0.1 s (4800 frames)
    tap(startEarlier);
    assert.equal(AudioEditor.state.a, sr * 5 - 4800);
    assert.equal(AudioEditor.state.dirty, true);
    assert.equal(sent.at(-1).action, 'edit');

    // Undo restores exact start
    tap(undoBtn);
    assert.equal(AudioEditor.state.a, sr * 5);

    // Continuous hold on endLater for ~650 ms triggers initial step + multiple repeats, committing 1 Undo entry on release
    const editCountBefore = sent.filter(c => c.action === 'edit').length;
    endLater.dispatchEvent(pointerEvent('pointerdown', { pointerId: 7 }));
    await wait(650);
    endLater.dispatchEvent(pointerEvent('pointerup', { pointerId: 7 }));

    const movedFrames = AudioEditor.state.b - sr * 10;
    assert.ok(movedFrames >= 4800 * 2, `Expected multiple steps during hold, moved ${movedFrames} frames`);
    assert.equal(sent.filter(c => c.action === 'edit').length, editCountBefore + 1);

    // One Undo reverts the whole hold gesture back to sr * 10
    tap(undoBtn);
    assert.equal(AudioEditor.state.b, sr * 10);
    AudioEditor.close();
});

test('nudging past the visible zoomed edge auto-pans viewport while preserving zoom width', () => {
    const sr = 48000;
    AudioEditor.open({
        operation: 'autopan',
        sampleRate: sr,
        totalFrames: sr * 30,
        selection: [sr * 10, sr * 12],
        fineControlsOpen: true,
        nudgeStepMillis: 500,
    });

    // Zoom in so visible window is [10 s, 12.1 s] (width = 2.1 s)
    AudioEditor.state.width = Math.round(sr * 2.1);
    AudioEditor.state.view = sr * 10;
    const widthBefore = AudioEditor.state.width;

    // Nudge End later by 0.5 s -> crosses right 8% margin and pans view right while preserving width
    tap(page.document.getElementById('sl-nudge-end-later'));
    assert.equal(AudioEditor.state.b, Math.round(sr * 12.5));
    assert.ok(AudioEditor.state.view > sr * 10, `Expected view to pan right, got ${AudioEditor.state.view}`);
    assert.equal(AudioEditor.state.width, widthBefore);
    AudioEditor.close();
});

test('target switcher lists Clip, applied cuts, and drafts, switches cleanly, and Back closes menu only', () => {
    const sent = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => sent.push(JSON.parse(raw)) };
    const sr = 48000;
    AudioEditor.open({
        operation: 'targets',
        sampleRate: sr,
        totalFrames: sr * 20,
        selection: [sr * 2, sr * 16],
        cuts: [[sr * 5, sr * 7]],
        fineControlsOpen: true,
        nudgeStepMillis: 100,
    });

    const panel = page.document.getElementById('sl-nudge-panel');
    const targetBtn = page.document.getElementById('sl-nudge-target');
    const targetLabel = page.document.getElementById('sl-nudge-target-label');
    const menu = page.document.getElementById('sl-target-menu');

    assert.equal(targetBtn.hidden, false);
    assert.equal(targetLabel.textContent, 'Clip');
    assert.equal(panel.classList.contains('sl-nudge-cut-target'), false);

    // Open menu -> lists Clip and Cut 1
    tap(targetBtn);
    assert.equal(menu.hidden, false);
    const options = Array.from(menu.querySelectorAll('[data-target-kind]'));
    assert.deepEqual(options.map(o => o.textContent.trim()), ['Clip', 'Cut 1']);

    // Back closes target menu without cancelling editor
    AudioEditor.requestCancel('targets');
    assert.equal(menu.hidden, true);
    assert.equal(sent.some(c => c.action === 'cancel'), false);

    // Select Cut 1 from dropdown -> red target theme and nudges Cut 1 start
    tap(targetBtn);
    tap(menu.querySelector('[data-target-kind="cut"][data-target-index="0"]'));
    assert.equal(AudioEditor.state.activeCut, 0);
    assert.equal(targetLabel.textContent, 'Cut 1');
    assert.equal(panel.classList.contains('sl-nudge-cut-target'), true);

    tap(page.document.getElementById('sl-nudge-start-earlier'));
    assert.equal(AudioEditor.state.cuts[0][0], sr * 5 - 4800);

    // Create a draft cut -> auto-follows Draft 1; selecting Clip hides draft handles while keeping drafts
    tap(page.document.getElementById('sl-action-cut'));
    assert.equal(AudioEditor.state.suggestions.length, 1);
    assert.equal(AudioEditor.state.activeSuggestion, 0);
    assert.equal(targetLabel.textContent, 'Draft 1');

    const draftBefore = AudioEditor.state.suggestions[0].slice();
    tap(page.document.getElementById('sl-nudge-end-later'));
    assert.ok(AudioEditor.state.suggestions[0][1] > draftBefore[1]);

    tap(targetBtn);
    tap(menu.querySelector('[data-target-kind="clip"]'));
    assert.equal(AudioEditor.state.activeSuggestion, -1);
    assert.equal(AudioEditor.state.activeCut, -1);
    assert.equal(AudioEditor.state.suggestions.length, 1);
    assert.equal(targetLabel.textContent, 'Clip');
    assert.equal(panel.classList.contains('sl-nudge-cut-target'), false);
    AudioEditor.close();
});

test('autofocus zoom frames Clip or active Cut to ~80% of viewport (~12.5% target padding each side), handles collapsed seams and 1s floor without marking dirty', () => {
    const sr = 48000;
    AudioEditor.open({
        operation: 'autofocus',
        sampleRate: sr,
        totalFrames: sr * 60,
        selection: [sr * 20, sr * 24], // 4 s clip inside 60 s source
        fineControlsOpen: true,
    });

    const wave = page.document.getElementById('sl-wave');
    Object.defineProperty(wave, 'clientWidth', { value: 400, configurable: true });

    // Start fully zoomed out (60 s)
    AudioEditor.state.width = sr * 60;
    AudioEditor.state.view = 0;

    const fitBtn = page.document.getElementById('sl-action-fit-selection');
    tap(fitBtn);
    // 4 s should fill 80% of viewport -> width = 4 / 0.8 = 5 s, centered at 22 s -> view = 19.5 s
    assert.ok(Math.abs(AudioEditor.state.width - sr * 5) < sr * 0.05, `Expected ~5s width, got ${AudioEditor.state.width / sr}s`);
    assert.ok(Math.abs(AudioEditor.state.view - sr * 19.5) < sr * 0.05, `Expected ~19.5s view, got ${AudioEditor.state.view / sr}s`);
    assert.equal(AudioEditor.state.dirty, false);

    // Also works from deeply zoomed-in (1 s)
    AudioEditor.state.width = sr * 1;
    AudioEditor.state.view = sr * 21;
    tap(fitBtn);
    assert.ok(Math.abs(AudioEditor.state.width - sr * 5) < sr * 0.05);
    assert.ok(Math.abs(AudioEditor.state.view - sr * 19.5) < sr * 0.05);

    // With a large internal collapsed cut (10 s cut inside 14 s clip => 4 s kept + 26px seam):
    // autofocus fits the visual clip span to ~80% of 400px (320px), not raw 14 s!
    AudioEditor.close();
    AudioEditor.open({
        operation: 'autofocus-seam',
        sampleRate: sr,
        totalFrames: sr * 60,
        selection: [sr * 10, sr * 24],
        cuts: [[sr * 12, sr * 22]],
        fineControlsOpen: true,
    });
    Object.defineProperty(page.document.getElementById('sl-wave'), 'clientWidth', { value: 400, configurable: true });
    tap(page.document.getElementById('sl-action-fit-selection'));
    // Effective kept frames = 4 s, seam takes 26px out of 320px -> 4 s takes 294px -> effWidth = 4s * 400 / 294 ~= 5.44 s
    assert.ok(AudioEditor.state.width < sr * 7, `Expected seam-aware width < 7s, got ${AudioEditor.state.width / sr}s`);
    assert.equal(AudioEditor.state.dirty, false);

    // Selecting Cut 1 focuses on the 10 s cut (~12.5 s width)
    tap(page.document.getElementById('sl-nudge-target'));
    tap(page.document.getElementById('sl-target-menu').querySelector('[data-target-kind="cut"][data-target-index="0"]'));
    tap(page.document.getElementById('sl-action-fit-selection'));
    assert.ok(Math.abs(AudioEditor.state.width - sr * 12.5) < sr * 0.1, `Expected ~12.5s width for 10s cut, got ${AudioEditor.state.width / sr}s`);

    // Very short clip (< 0.8 s) clamps to 1 s min-zoom floor cleanly
    AudioEditor.close();
    AudioEditor.open({
        operation: 'autofocus-short',
        sampleRate: sr,
        totalFrames: sr * 20,
        selection: [sr * 5, Math.round(sr * 5.4)],
    });
    Object.defineProperty(page.document.getElementById('sl-wave'), 'clientWidth', { value: 400, configurable: true });
    tap(page.document.getElementById('sl-action-fit-selection'));
    assert.equal(AudioEditor.state.width, sr);
    assert.ok(AudioEditor.state.view >= 0);
    AudioEditor.close();
});

test('contextual auto-preview skips cuts in Result mode, debounces rapid taps, uses transient previewExclusions for drafts, and runs linear windows in Original mode', async () => {
    const sent = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => sent.push(JSON.parse(raw)) };
    const sr = 48000;
    // Clip [2s, 14s] with internal cut [4s, 6s] -> kept: [2s, 4s] (2s) + [6s, 14s] (8s)
    AudioEditor.open({
        operation: 'auto-preview-result',
        sampleRate: sr,
        totalFrames: sr * 20,
        selection: [sr * 2, sr * 14],
        cuts: [[sr * 4, sr * 6]],
        fineControlsOpen: true,
        nudgeStepMillis: 100,
    });

    // Enable Auto
    tap(page.document.getElementById('sl-action-auto-preview'));
    assert.equal(AudioEditor.state.autoPreview, true);

    // Rapid double tap on Start later -> only 1 debounced play after 220 ms
    tap(page.document.getElementById('sl-nudge-start-later')); // 2.1 s
    await wait(80);
    tap(page.document.getElementById('sl-nudge-start-later')); // 2.2 s
    assert.equal(sent.filter(c => c.action === 'play').length, 0);
    await wait(280);
    const startPlays = sent.filter(c => c.action === 'play');
    assert.equal(startPlays.length, 1);
    // Start moved to 2.2 s: [2.2s, 4.0s] = 1.8 s kept + [6.0s, 7.2s] = 1.2 s kept => 3.0 s effective!
    assert.equal(startPlays[0].cursor, Math.round(sr * 2.2));
    assert.equal(startPlays[0].previewEnd, Math.round(sr * 7.2));
    assert.equal(startPlays[0].previewExclusions, undefined);

    // Clip End moved when a cut sits near the end:
    // Reopen with cut [11s, 13s] inside [2s, 14s] -> kept [2s, 11s] (9s) + [13s, 14s] (1s)
    AudioEditor.close();
    sent.length = 0;
    AudioEditor.open({
        operation: 'auto-preview-end',
        sampleRate: sr,
        totalFrames: sr * 20,
        selection: [sr * 2, sr * 14],
        cuts: [[sr * 11, sr * 13]],
        fineControlsOpen: true,
        nudgeStepMillis: 100,
    });
    tap(page.document.getElementById('sl-action-auto-preview'));
    tap(page.document.getElementById('sl-nudge-end-earlier')); // end = 13.9 s -> [13.0, 13.9] = 0.9 s + [10.4, 11.0] = 0.6 s => 1.5 s!
    await wait(280);
    const endPlay = sent.filter(c => c.action === 'play').at(-1);
    assert.ok(endPlay);
    assert.equal(endPlay.cursor, Math.round(sr * 10.4));
    assert.equal(endPlay.previewEnd, Math.round(sr * 13.9));

    // Applied Cut edge nudged -> 1.0 s before splice + 1.0 s after splice (clamped to selection)
    tap(page.document.getElementById('sl-nudge-target'));
    tap(page.document.getElementById('sl-target-menu').querySelector('[data-target-kind="cut"][data-target-index="0"]'));
    tap(page.document.getElementById('sl-nudge-start-earlier')); // cut becomes [10.9 s, 13.0 s]
    await wait(280);
    const cutPlay = sent.filter(c => c.action === 'play').at(-1);
    assert.equal(cutPlay.cursor, Math.round(sr * 9.9));
    assert.equal(cutPlay.previewEnd, Math.round(sr * 13.9)); // clamped at selection end 13.9 s (0.9 s available after 13.0 s)

    // Draft Cut nudged -> sends transient previewExclusions WITHOUT mutating committed exclusions
    tap(page.document.getElementById('sl-action-silence'));
    const silenceReq = sent.filter(c => c.action === 'silence').at(-1).request;
    AudioEditor.setSilenceProposals(silenceReq, [[sr * 5, sr * 7]]);
    tap(page.document.getElementById('sl-nudge-start-later')); // draft becomes [5.1 s, 7.0 s]
    await wait(280);
    const draftPlay = sent.filter(c => c.action === 'play').at(-1);
    assert.equal(draftPlay.cursor, Math.round(sr * 4.1));
    assert.equal(draftPlay.previewEnd, Math.round(sr * 8.0));
    assert.deepEqual(draftPlay.exclusions, [[Math.round(sr * 10.9), sr * 13]]);
    assert.deepEqual(draftPlay.previewExclusions, [[Math.round(sr * 5.1), sr * 7], [Math.round(sr * 10.9), sr * 13]]);

    // Original mode -> linear windows around cut edge [-1.0 s, +0.5 s]
    tap(page.document.getElementById('sl-mode-original'));
    tap(page.document.getElementById('sl-nudge-target'));
    tap(page.document.getElementById('sl-target-menu').querySelector('[data-target-kind="cut"][data-target-index="0"]'));
    tap(page.document.getElementById('sl-nudge-start-earlier')); // cut start = 10.8 s
    await wait(280);
    const origPlay = sent.filter(c => c.action === 'play').at(-1);
    assert.equal(origPlay.mode, 'original');
    assert.equal(origPlay.cursor, Math.round(sr * 9.8));
    assert.equal(origPlay.previewEnd, Math.round(sr * 11.3));
    assert.equal(origPlay.previewExclusions, undefined);
    AudioEditor.close();
});

test('auto-preview plays the whole selection at five real seconds, and Original ignores the speed setting', async () => {
    const sent = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => sent.push(JSON.parse(raw)) };
    const sr = 48000;
    AudioEditor.open({
        operation: 'auto-preview-short', sampleRate: sr, totalFrames: sr * 20,
        selection: [sr * 2, sr * 12.1], fineControlsOpen: true, nudgeStepMillis: 100,
    });
    AudioEditor.state.speed = 2;
    tap(page.document.getElementById('sl-action-auto-preview'));
    tap(page.document.getElementById('sl-nudge-end-earlier'));
    await wait(280);
    const result = sent.filter(c => c.action === 'play').at(-1);
    assert.equal(result.cursor, sr * 2);
    assert.equal(result.previewEnd, sr * 12);
    tap(page.document.getElementById('sl-mode-original'));
    tap(page.document.getElementById('sl-nudge-end-earlier'));
    await wait(280);
    const original = sent.filter(c => c.action === 'play').at(-1);
    assert.equal(original.mode, 'original');
    assert.equal(original.cursor, sr * 10.4);
    assert.equal(original.previewEnd, sr * 11.9);
    AudioEditor.close();
});

test('manual boundary handle drag triggers auto-preview after pointerup + debounce only when Auto is ON and handle moved', async () => {
    const sent = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => sent.push(JSON.parse(raw)) };
    const sr = 48000;
    AudioEditor.open({
        operation: 'drag-auto',
        sampleRate: sr,
        totalFrames: sr * 20,
        selection: [sr * 2, sr * 10],
        fineControlsOpen: true,
    });

    const wave = page.document.getElementById('sl-wave');
    Object.defineProperty(wave, 'clientWidth', { value: 400, configurable: true });
    wave.getBoundingClientRect = () => ({ left: 0, width: 400, top: 0, height: 94, right: 400, bottom: 94 });
    AudioEditor.state.view = 0;
    AudioEditor.state.width = sr * 20;

    tap(page.document.getElementById('sl-action-auto-preview'));
    const startHandle = page.document.getElementById('sl-start');

    // Drag start handle from 2 s (40px) to 4 s (80px): must NOT auto-play while finger is still down
    startHandle.dispatchEvent(pointerEvent('pointerdown', { pointerId: 11, clientX: 40 }));
    startHandle.dispatchEvent(pointerEvent('pointermove', { pointerId: 11, clientX: 80 }));
    await wait(300);
    assert.equal(sent.filter(c => c.action === 'play').length, 0);

    // Release finger -> auto-plays after 220 ms debounce
    startHandle.dispatchEvent(pointerEvent('pointerup', { pointerId: 11, clientX: 80 }));
    await wait(280);
    const plays = sent.filter(c => c.action === 'play');
    assert.equal(plays.length, 1);
    assert.equal(plays[0].cursor, sr * 4);
    assert.equal(plays[0].previewEnd, sr * 7);

    // Tapping without moving must NOT trigger auto-preview
    startHandle.dispatchEvent(pointerEvent('pointerdown', { pointerId: 12, clientX: 80 }));
    startHandle.dispatchEvent(pointerEvent('pointerup', { pointerId: 12, clientX: 80 }));
    await wait(280);
    assert.equal(sent.filter(c => c.action === 'play').length, 1);
    AudioEditor.close();
});

test('interrupted nudge hold commits Undo and edit, and out-of-selection cuts are excluded from target menu', async () => {
    const sent = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => sent.push(JSON.parse(raw)) };
    const sr = 48000;
    AudioEditor.open({
        operation: 'hold-interrupt',
        sampleRate: sr,
        totalFrames: sr * 20,
        selection: [sr * 4, sr * 12],
        cuts: [[sr * 1, sr * 2], [sr * 3, sr * 6]], // cut 0 wholly outside, cut 1 partially outside left
        fineControlsOpen: true,
        nudgeStepMillis: 100,
    });

    // Target menu excludes cut 0 (wholly outside selection) and lists only Clip and Cut 2
    const targetBtn = page.document.getElementById('sl-nudge-target');
    const menu = page.document.getElementById('sl-target-menu');
    tap(targetBtn);
    const options = Array.from(menu.querySelectorAll('[data-target-kind]'));
    assert.deepEqual(options.map(o => `${o.dataset.targetKind}:${o.dataset.targetIndex}`), ['clip:-1', 'cut:1']);

    // Selecting partially out-of-selection Cut 2 and nudging Start earlier does not jump forward into selection
    tap(options[1]);
    const cut1Before = AudioEditor.state.cuts[1][0];
    tap(page.document.getElementById('sl-nudge-start-earlier'));
    assert.equal(AudioEditor.state.cuts[1][0], cut1Before);
    // Nudging Start later moves cleanly inside selection from state.a
    tap(page.document.getElementById('sl-nudge-start-later'));
    assert.equal(AudioEditor.state.cuts[1][0], sr * 4 + 4800);

    // Select Clip and start a nudge hold, then interrupt via Add (save) without pointerup
    tap(targetBtn);
    tap(menu.querySelector('[data-target-kind="clip"]'));
    const bBeforeHold = AudioEditor.state.b;
    const endLater = page.document.getElementById('sl-nudge-end-later');
    endLater.dispatchEvent(pointerEvent('pointerdown', { pointerId: 91 }));
    assert.equal(AudioEditor.state.b, bBeforeHold + 4800);
    // Interrupt via window blur -> commits Undo snapshot and edit without needing button pointerup
    page.window.dispatchEvent(new page.window.Event('blur'));
    assert.equal(sent.at(-1).action, 'edit');
    assert.equal(sent.at(-1).selection[1], bBeforeHold + 4800);

    // Undo reverts the interrupted hold cleanly
    tap(page.document.getElementById('sl-action-undo'));
    assert.equal(AudioEditor.state.b, bBeforeHold);

    // Pointer cancel on nudge button does not eat subsequent keyboard click
    endLater.dispatchEvent(pointerEvent('pointerdown', { pointerId: 92 }));
    endLater.dispatchEvent(pointerEvent('pointercancel', { pointerId: 92 }));
    const afterCancel = AudioEditor.state.b;
    tap(endLater);
    assert.equal(AudioEditor.state.b, afterCancel + 4800);

    // relativePreciseTime never formats negative zero (-0:00.0)
    AudioEditor.close();
    AudioEditor.open({
        operation: 'neg-zero',
        sampleRate: 1000,
        scanFrame: 5000,
        totalFrames: 10000,
        selection: [4980, 7000], // -0.02 s rounds to 0.0 at 1 decimal
        fineControlsOpen: true,
        nudgeStepMillis: 100,
    });
    assert.equal(page.document.getElementById('sl-start-label').textContent, '+0:00.0');
    AudioEditor.close();
});

test('stale silence proposals arriving during clip nudge hold are dropped and RTL dir applies to pill and dialog layer', () => {
    const sent = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => sent.push(JSON.parse(raw)) };
    const sr = 48000;
    AudioEditor.open({
        operation: 'silence-hold-rtl',
        rtl: true,
        sampleRate: sr,
        totalFrames: sr * 20,
        selection: [sr * 4, sr * 12],
        fineControlsOpen: true,
        nudgeStepMillis: 100,
    });

    assert.equal(page.document.getElementById('audio-editor').dir, 'rtl');
    assert.equal(page.document.getElementById('sl-editor-pill').dir, 'rtl');
    assert.equal(page.document.getElementById('sl-dialog-layer').dir, 'rtl');

    // Start silence search, then begin a clip nudge hold before proposals arrive
    tap(page.document.getElementById('sl-action-silence'));
    const silenceReq = sent.filter(c => c.action === 'silence').at(-1).request;
    const startLater = page.document.getElementById('sl-nudge-start-later');
    startLater.dispatchEvent(pointerEvent('pointerdown', { pointerId: 77 }));
    // Proposals from the old clip bounds arrive mid-hold -> finishing hold invalidates silence, so stale proposals must NOT install
    AudioEditor.setSilenceProposals(silenceReq, [[sr * 5, sr * 7]]);
    assert.equal(AudioEditor.state.suggestions.length, 0);

    AudioEditor.close();
    assert.equal(page.document.getElementById('sl-editor-pill').hasAttribute('dir'), false);
    assert.equal(page.document.getElementById('sl-dialog-layer').hasAttribute('dir'), false);
});
