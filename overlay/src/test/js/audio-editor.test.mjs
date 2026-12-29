import assert from 'node:assert/strict';
import { beforeEach, test } from 'node:test';
import { popupPage } from '../../../../scripts/page-tests/harness.mjs';

let page;
let AudioEditor;

beforeEach(() => {
    page = popupPage();
    AudioEditor = page.global('AudioEditor');
});

// Gesture assertions use semantic callbacks; the wire-level tests inspect envelopes directly.
function bridge(actions) {
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => {
        const c = JSON.parse(raw);
        const routes = {
            play: () => actions.onAudioPlay?.(c.cursor, c.mode),
            pause: () => actions.onAudioPause?.(),
            seek: () => actions.onAudioSeek?.(c.cursor, c.mode),
            save: () => actions.onAudioAdd?.(JSON.stringify({ selection: c.selection, exclusions: c.exclusions })),
            without: () => actions.onAudioWithout?.(),
            cancel: () => actions.onAudioCancel?.(AudioEditor.state.dirty),
            silence: () => actions.onAudioFindSilence?.(...c.selection, c.request),
            silenceSettings: () => actions.onAudioSilenceSettingsChanged?.(c.minPauseSeconds, c.edgeMarginMillis),
            refresh: () => actions.onAudioRefresh?.(),
            expand: () => actions.onAudioExpand?.(c.expanded),
            collapse: () => actions.onAudioCollapse?.(c.collapsed),
            drag: () => actions.onDragWindow?.(c.dx, c.dy),
            settings: () => actions.onAudioChangeSettings?.(),
        };
        routes[c.action]?.();
    } };
}

const tap = el => {
    if (!el) throw new Error('Cannot tap null element');
    el.dispatchEvent(new page.window.MouseEvent('click', { bubbles: true }));
};

test('a failed operation does not leave its error visible in the next editor', () => {
    AudioEditor.open({ operation: 'failed-old', totalFrames: 480000, selection: [100000, 300000] });
    AudioEditor.receive({ operation: 'failed-old', phase: 'failed', error: 'Old transfer error' });
    assert.equal(page.document.querySelector('.sl-toast').hidden, false);
    AudioEditor.receive({ operation: 'failed-old', closed: true });
    AudioEditor.open({ operation: 'fresh', totalFrames: 480000, selection: [100000, 300000] });
    assert.equal(page.document.querySelector('.sl-toast').hidden, true);
});

test('viewport waveform requests are small and stale detail cannot replace a newer view', async () => {
    const commands = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => commands.push(JSON.parse(raw)) };
    AudioEditor.open({ operation: 'detail', sourceRevision: 2, totalFrames: 4800000,
        selection: [200000, 400000] });
    await new Promise(resolve => page.window.requestAnimationFrame(resolve));
    const first = commands.find(c => c.action === 'waveform');
    assert.ok(first);
    assert.equal(first.selection, undefined);
    assert.equal(first.exclusions, undefined);
    assert.equal(first.sourceRevision, 2);
    assert.ok(first.buckets > 0 && first.buckets <= 512);
    tap(page.document.getElementById('sl-action-zoom-in'));
    await new Promise(resolve => page.window.requestAnimationFrame(resolve));
    const latest = commands.filter(c => c.action === 'waveform').at(-1);
    assert.notEqual(latest.request, first.request);
    AudioEditor.receive({ operation: 'detail', waveform: { request: first.request,
        sourceRevision: 2, range: first.range, peaks: [1, 1] } });
    assert.equal(AudioEditor.state.detailSummary, null);
    AudioEditor.receive({ operation: 'detail', waveform: { request: latest.request,
        sourceRevision: 2, range: latest.range, peaks: [0, 0.75] } });
    assert.deepEqual(Array.from(AudioEditor.state.detailSummary.peaks), [0, 0.75]);
});

test('live status updates neither redraw the waveform nor move the shown source or edits', () => {
    AudioEditor.open({ operation: 'status', sourceRevision: 4, totalFrames: 480000,
        selection: [100000, 300000], cuts: [[150000, 180000]], recording: true });
    const wave = page.document.getElementById('sl-wave');
    const originalBar = wave.firstElementChild;
    const viewport = [AudioEditor.state.view, AudioEditor.state.width];
    AudioEditor.receive({ operation: 'status', status: { newFrames: 96000, remainingMillis: 65000,
        limit: true, recording: false } });
    assert.equal(page.document.getElementById('sl-new').textContent, 'New sound: 0:02');
    assert.equal(page.document.getElementById('sl-remaining').textContent, 'Limit reached');
    assert.equal(page.document.getElementById('sl-record-label').textContent, 'Recording stopped');
    assert.equal(wave.firstElementChild, originalBar);
    assert.deepEqual([AudioEditor.state.view, AudioEditor.state.width], viewport);
    assert.equal(AudioEditor.state.sourceEnd, 480000);
    assert.deepEqual(Array.from(AudioEditor.state.cuts[0]), [150000, 180000]);
    AudioEditor.receive({ operation: 'status', timeline: { sourceRevision: 4, overviewSummary: [0, 0.5] } });
    assert.equal(AudioEditor.state.limit, true);
});

test('each capped Refresh explains exhaustion and stopped capture is not labelled a limit', () => {
    AudioEditor.open({ operation: 'cap', totalFrames: 480000, selection: [100000, 300000] });
    for (let i = 0; i < 2; i++) {
        const toast = page.document.querySelector('.sl-toast');
        toast.hidden = true;
        AudioEditor.receive({ operation: 'cap', refresh: { addedFrames: i === 0 ? 48000 : 0, sealed: true, limit: true } });
        assert.equal(toast.hidden, false);
        assert.match(toast.textContent, /No further audio can be added/);
        if (i === 0) assert.match(toast.textContent, /Added 0:01/);
    }
    AudioEditor.receive({ operation: 'cap', status: { limit: false, reason: 'capture_stopped', recording: false } });
    assert.equal(page.document.getElementById('sl-remaining').textContent, 'Recording stopped');
});

test('opening waits for matching Ready acknowledgement before enabling audio actions', async () => {
    const commands = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => commands.push(JSON.parse(raw)) };
    AudioEditor.open({ operation: 'ready-a', phase: 'opening', sourceRevision: 0,
        totalFrames: 480000, selection: [100000, 300000] });
    const save = page.document.getElementById('sl-action-add');
    assert.equal(save.disabled, true);
    tap(save);
    assert.equal(commands.some(c => c.action === 'save'), false);
    await new Promise(resolve => page.window.requestAnimationFrame(resolve));
    assert.equal(commands.filter(c => c.action === 'ready').length, 1);
    AudioEditor.receive({ operation: 'old', phase: 'editing' });
    assert.equal(save.disabled, true);
    AudioEditor.receive({ operation: 'ready-a', phase: 'editing' });
    assert.equal(save.disabled, false);
});

test('resize redraws the waveform without replacing the draft, viewport or Ready identity', () => {
    const commands = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => commands.push(JSON.parse(raw)) };
    const wave = page.document.getElementById('sl-wave');
    let pixels = 340;
    Object.defineProperty(wave, 'clientWidth', { get: () => pixels });
    AudioEditor.open({ operation: 'rotation', totalFrames: 480000, selection: [100000, 300000], cuts: [[180000, 200000]] });
    AudioEditor.state.width = 200000;
    AudioEditor.state.view = 50000;
    AudioEditor.state.cursor = 120000;
    const before = [AudioEditor.state.a, AudioEditor.state.b, AudioEditor.state.view, AudioEditor.state.width, AudioEditor.state.cursor];
    pixels = 600;
    page.window.dispatchEvent(new page.window.Event('resize'));
    assert.equal(wave.getAttribute('viewBox'), '0 0 600 94');
    assert.deepEqual([AudioEditor.state.a, AudioEditor.state.b, AudioEditor.state.view, AudioEditor.state.width, AudioEditor.state.cursor], before);
    assert.equal(AudioEditor.state.operation, 'rotation');
    assert.equal(commands.some(c => c.action === 'ready'), false);
});

test('identified save keeps the editor open, prevents double submission and permits retry after failure', () => {
    const commands = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: json => commands.push(JSON.parse(json)) };
    AudioEditor.open({ operation: 'a', sourceRevision: 0, totalFrames: 480000, selection: [100000, 300000] });
    const save = page.document.getElementById('sl-action-add');
    tap(save);
    tap(save);
    assert.equal(page.document.getElementById('audio-editor').hidden, false);
    assert.equal(commands.filter(c => c.action === 'save').length, 1);
    const cutsBefore = AudioEditor.state.cuts.length;
    tap(page.document.getElementById('sl-action-cut'));
    assert.equal(AudioEditor.state.cuts.length, cutsBefore);
    AudioEditor.receive({ operation: 'a', phase: 'failed', error: 'Export failed' });
    assert.equal(save.disabled, false);
    assert.equal(save.textContent, 'Retry');
    assert.equal(page.document.querySelector('.sl-toast').textContent, 'Export failed');
    tap(save);
    assert.equal(commands.filter(c => c.action === 'save').length, 2);
    AudioEditor.receive({ operation: 'a', closed: true });
    assert.equal(page.document.getElementById('audio-editor').hidden, true);
});

test('commands include current cuts for playback and delayed native results cannot mutate another editor', () => {
    const commands = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: json => commands.push(JSON.parse(json)) };
    AudioEditor.open({ operation: 'b', sourceRevision: 3, totalFrames: 480000, selection: [100000, 300000] });
    tap(page.document.getElementById('sl-action-cut'));
    tap(page.document.getElementById('sl-action-accept-silence'));
    tap(page.document.getElementById('sl-action-play'));
    const play = commands.find(c => c.action === 'play');
    assert.equal(play.operation, 'b');
    assert.equal(play.sourceRevision, 3);
    assert.ok(play.exclusions.length > 0);
    AudioEditor.receive({ operation: 'a', closed: true, cursor: 123, phase: 'failed' });
    assert.equal(AudioEditor.state.isOpen, true);
    assert.notEqual(AudioEditor.state.cursor, 123);
});

test('a passive timeline update keeps selection, cuts and viewport fixed', () => {
    AudioEditor.open({ operation: 'c', sourceRevision: 0, totalFrames: 480000,
        sourceStart: 10000, sourceEnd: 480000, selection: [100000, 300000], cuts: [[150000, 180000]] });
    const view = AudioEditor.state.view;
    AudioEditor.receive({ operation: 'c', timeline: { sourceRevision: 1, sourceStart: 10000,
        sourceEnd: 600000, totalFrames: 600000 } });
    assert.equal(AudioEditor.state.sourceEnd, 600000);
    assert.equal(AudioEditor.state.sourceRevision, 1);
    assert.equal(AudioEditor.state.b, 300000);
    assert.deepEqual(Array.from(AudioEditor.state.cuts[0]), [150000, 180000]);
    assert.equal(AudioEditor.state.view, view);
    AudioEditor.receive({ operation: 'c', timeline: { sourceRevision: 0, sourceEnd: 480000 } });
    assert.equal(AudioEditor.state.sourceEnd, 600000);
});

test('Refresh reveals the new end from the current view start without changing the edit', () => {
    mockWaveGeometry();
    AudioEditor.open({
        operation: 'show-tail', sampleRate: 1000, totalFrames: 24000, scanFrame: 0,
        selection: [11000, 18500], cuts: [[14000, 17300]],
    });
    tap(page.document.getElementById('sl-action-zoom-in'));
    AudioEditor.updateCursor(12000);
    const viewStart = AudioEditor.state.view;
    const before = AudioEditor.state.width;
    tap(page.document.getElementById('sl-action-refresh'));
    AudioEditor.receive({
        operation: 'show-tail', refresh: { addedFrames: 3000 },
        timeline: { sourceRevision: 1, sourceEnd: 27000 },
    });
    assert.ok(Math.abs(AudioEditor.state.view - viewStart) < 1);
    assert.equal(page.document.getElementById('sl-right-time').textContent, '+0:27');
    assert.ok(AudioEditor.state.width > before);
    assert.equal(AudioEditor.state.a, 11000);
    assert.equal(AudioEditor.state.b, 18500);
    assert.equal(AudioEditor.state.cursor, 12000);
    assert.deepEqual(Array.from(AudioEditor.state.cuts[0]), [14000, 17300]);

    tap(page.document.getElementById('sl-action-zoom-in'));
    const zoomed = { width: AudioEditor.state.width, view: AudioEditor.state.view };
    tap(page.document.getElementById('sl-action-refresh'));
    AudioEditor.receive({
        operation: 'show-tail', refresh: { addedFrames: 0 },
        timeline: { sourceRevision: 1, sourceEnd: 27000 },
    });
    assert.equal(AudioEditor.state.width, zoomed.width);
    assert.equal(AudioEditor.state.view, zoomed.view);
});

test('Refresh arriving during a handle drag reveals the tail only after release', () => {
    mockWaveGeometry();
    AudioEditor.open({
        operation: 'refresh-drag', sampleRate: 1000, totalFrames: 24000,
        selection: [11000, 18500],
    });
    tap(page.document.getElementById('sl-action-zoom-in'));
    const handle = page.document.getElementById('sl-end');
    const width = AudioEditor.state.width;
    dispatchPointer(handle, 'pointerdown', 210);
    AudioEditor.receive({
        operation: 'refresh-drag', refresh: { addedFrames: 3000 },
        timeline: { sourceRevision: 1, sourceEnd: 27000 },
    });
    assert.equal(AudioEditor.state.width, width);
    dispatchPointer(handle, 'pointerup', 210);
    assert.ok(AudioEditor.state.width > width);
    assert.equal(page.document.getElementById('sl-right-time').textContent, '+0:27');
});

test('Refresh pending during overview drag settles when released outside without pointer capture', () => {
    mockWaveGeometry();
    AudioEditor.open({
        operation: 'refresh-overview', sampleRate: 1000, totalFrames: 24000,
        selection: [11000, 18500],
    });
    const doc = page.document;
    tap(doc.getElementById('sl-action-zoom-in'));
    const overview = doc.getElementById('sl-overview');
    overview.getBoundingClientRect = () => ({ left: 0, width: 300 });
    const width = AudioEditor.state.width;
    dispatchPointer(overview, 'pointerdown', 165);
    AudioEditor.receive({
        operation: 'refresh-overview', refresh: { addedFrames: 3000 },
        timeline: { sourceRevision: 1, sourceEnd: 27000 },
    });
    assert.equal(AudioEditor.state.width, width);
    dispatchPointer(doc.body, 'pointerup', 250);
    assert.ok(AudioEditor.state.width > width);
    assert.equal(doc.getElementById('sl-right-time').textContent, '+0:27');
});

test('editor opens with initial range, displays subtitle, and hides dictionary content', () => {
    const content = page.document.getElementById('content');
    const editor = page.document.getElementById('audio-editor');
    const pill = page.document.getElementById('sl-editor-pill');
    const subtitle = page.document.getElementById('sl-editor-subtitle');

    AudioEditor.open({
        sampleRate: 48000,
        totalFrames: 480000,
        scanFrame: 240000,
        selection: [192000, 288000],
        term: '食べる',
        reading: 'たべる',
    });

    assert.equal(content.hidden, true);
    assert.equal(editor.hidden, false);
    assert.equal(pill.hidden, true);
    assert.equal(subtitle.textContent, '食べる · たべる');
    assert.equal(AudioEditor.state.a, 192000);
    assert.equal(AudioEditor.state.b, 288000);
    assert.equal(AudioEditor.state.dirty, false);
});

test('playhead updates cursor, and play/pause invokes bridge callbacks', () => {
    let playCall = null;
    let pauseCalled = false;
    bridge({
        onAudioPlay: (cursor, mode) => { playCall = { cursor, mode }; },
        onAudioPause: () => { pauseCalled = true; },
        onAudioSeek: (cursor, mode) => {},
    });

    AudioEditor.open({
        sampleRate: 48000,
        totalFrames: 480000,
        selection: [100000, 200000],
    });

    const playBtn = page.document.getElementById('sl-action-play');
    tap(playBtn);
    assert.deepEqual(playCall, { cursor: 100000, mode: 'result' });
    assert.equal(AudioEditor.state.playing, true);

    tap(playBtn);
    assert.equal(pauseCalled, true);
    assert.equal(AudioEditor.state.playing, false);

    AudioEditor.updateCursor(150000);
    assert.equal(AudioEditor.state.cursor, 150000);
});

test('mode toggling switches between result and original', () => {
    AudioEditor.open({
        sampleRate: 48000,
        totalFrames: 480000,
        selection: [100000, 200000],
    });

    tap(page.document.getElementById('sl-mode-original'));
    assert.equal(AudioEditor.state.mode, 'original');

    tap(page.document.getElementById('sl-mode-result'));
    assert.equal(AudioEditor.state.mode, 'result');
});

test('cutting creates adjustable draft and apply commits exclusion interval with undo restore', () => {
    AudioEditor.open({
        sampleRate: 48000,
        totalFrames: 480000,
        selection: [100000, 200000],
    });

    assert.equal(AudioEditor.state.cuts.length, 0);
    assert.equal(AudioEditor.state.suggestions.length, 0);
    assert.equal(AudioEditor.state.dirty, false);

    tap(page.document.getElementById('sl-action-cut'));
    assert.equal(AudioEditor.state.suggestions.length, 1);
    assert.equal(AudioEditor.state.cuts.length, 0);
    assert.equal(AudioEditor.state.dirty, false);

    tap(page.document.getElementById('sl-action-accept-silence'));
    assert.equal(AudioEditor.state.suggestions.length, 0);
    assert.equal(AudioEditor.state.cuts.length, 1);
    assert.equal(AudioEditor.state.dirty, true);

    tap(page.document.getElementById('sl-action-undo'));
    assert.equal(AudioEditor.state.cuts.length, 0);
    assert.equal(AudioEditor.state.dirty, false);
});

test('removing cut chip removes that cut and marks dirty', () => {
    AudioEditor.open({
        sampleRate: 48000,
        totalFrames: 480000,
        selection: [100000, 200000],
    });

    tap(page.document.getElementById('sl-action-cut'));
    tap(page.document.getElementById('sl-action-accept-silence'));
    assert.equal(AudioEditor.state.cuts.length, 1);

    const removeBtn = page.document.querySelector('[data-remove-cut="0"]');
    assert.notEqual(removeBtn, null);
    tap(removeBtn);

    assert.equal(AudioEditor.state.cuts.length, 0);
});

test('silence proposals accept and reject', () => {
    let silenceReq = null;
    bridge({
        onAudioFindSilence: (a, b, req) => { silenceReq = { a, b, req }; },
    });

    AudioEditor.open({
        sampleRate: 48000,
        totalFrames: 480000,
        selection: [100000, 200000],
        cuts: [[100000, 105000]],
    });

    tap(page.document.getElementById('sl-action-silence'));
    assert.notEqual(silenceReq, null);
    assert.equal(silenceReq.a, 100000);
    assert.equal(silenceReq.b, 200000);

    // Provide silence proposals
    AudioEditor.setSilenceProposals(silenceReq.req, [[120000, 150000]]);
    const suggestionsBox = page.document.getElementById('sl-suggestions');
    assert.equal(suggestionsBox.hidden, false);
    assert.equal(AudioEditor.state.suggestions.length, 1);

    // Reject proposals
    tap(page.document.getElementById('sl-action-reject-silence'));
    assert.equal(AudioEditor.state.suggestions.length, 0);

    // Run a new search and accept its fresh proposals alongside the manual cut.
    tap(page.document.getElementById('sl-action-silence'));
    AudioEditor.setSilenceProposals(silenceReq.req, [[120000, 150000]]);
    tap(page.document.getElementById('sl-action-accept-silence'));
    assert.equal(AudioEditor.state.suggestions.length, 0);
    assert.equal(AudioEditor.state.cuts.length, 2);
    assert.equal(JSON.stringify(AudioEditor.state.cuts), JSON.stringify([[100000, 105000], [120000, 150000]]));
});

test('a silence result scrolls only to the clipped edge and moves focus only for keyboard search', async () => {
    let request;
    bridge({ onAudioFindSilence: (_, __, id) => { request = id; } });
    AudioEditor.open({ operation: 'reveal-pauses', sampleRate: 1000, totalFrames: 24000, selection: [1000, 18000] });
    const doc = page.document;
    const content = doc.getElementById('sl-editor-content');
    const panel = doc.getElementById('sl-suggestions');
    const silence = doc.getElementById('sl-action-silence');
    assert.equal(panel.parentElement, content);
    // Suggestions drawer sits below the edit toolbar so opening it never shifts the tools row.
    assert.ok(doc.querySelector('.sl-edit-tools').compareDocumentPosition(panel) & page.window.Node.DOCUMENT_POSITION_FOLLOWING);
    Object.defineProperty(content, 'clientHeight', { value: 120 });
    Object.defineProperty(content, 'scrollHeight', { value: 500 });
    content.getBoundingClientRect = () => ({ top: 10, bottom: 130 });

    for (const [top, bottom, proposals, expectedScroll] of [
        [100, 140, [[2000, 3000]], 110],
        [-20, 20, [[2000, 3000]], 70],
        [90, 124, [[2000, 3000]], 100],
        [20, 60, [[2000, 3000]], 100],
        [100, 140, [], 100],
    ]) {
        content.scrollTop = 100;
        panel.getBoundingClientRect = () => ({ top, bottom });
        silence.focus();
        silence.dispatchEvent(new page.window.MouseEvent('click', { bubbles: true, detail: 1 }));
        AudioEditor.setSilenceProposals(request, proposals);
        await new Promise(resolve => page.window.requestAnimationFrame(resolve));
        assert.equal(content.scrollTop, expectedScroll);
        assert.equal(doc.activeElement, silence);
        assert.equal(doc.getElementById('sl-silence-announcement').textContent, proposals.length ? 'Found 1 pauses' : '');
    }

    silence.focus();
    silence.click();
    AudioEditor.setSilenceProposals(request, [[2000, 3000]]);
    await new Promise(resolve => page.window.requestAnimationFrame(resolve));
    assert.equal(doc.activeElement, doc.getElementById('sl-suggestion-label'));
});

test('a manual edit rejects its pending silence response and preserves the cuts', () => {
    const commands = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => commands.push(JSON.parse(raw)) };
    AudioEditor.open({ operation: 'stale-edit', sampleRate: 48000, totalFrames: 480000,
        sourceRevision: 1, selection: [100000, 300000], cuts: [[100000, 105000]] });
    tap(page.document.getElementById('sl-action-silence'));
    const request = commands.find(c => c.action === 'silence').request;

    tap(page.document.getElementById('sl-action-cut'));
    tap(page.document.getElementById('sl-action-accept-silence'));
    const manualCuts = AudioEditor.state.cuts.map(c => c.slice());
    AudioEditor.receive({ operation: 'stale-edit', request, proposals: [[150000, 200000]] });

    assert.equal(AudioEditor.state.suggestions.length, 0);
    assert.equal(JSON.stringify(AudioEditor.state.cuts), JSON.stringify(manualCuts));
});

test('Refresh rejects pending silence proposals from the previous source revision', () => {
    const commands = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => commands.push(JSON.parse(raw)) };
    AudioEditor.open({ operation: 'stale-refresh', sampleRate: 48000, totalFrames: 480000,
        sourceRevision: 1, selection: [100000, 300000], cuts: [[100000, 105000]] });
    tap(page.document.getElementById('sl-action-silence'));
    const request = commands.find(c => c.action === 'silence').request;

    AudioEditor.receive({ operation: 'stale-refresh', timeline: { sourceRevision: 2,
        totalFrames: 960000, sourceStart: 0, sourceEnd: 960000 } });
    AudioEditor.receive({ operation: 'stale-refresh', request, proposals: [[150000, 200000]] });

    assert.equal(AudioEditor.state.suggestions.length, 0);
    assert.equal(JSON.stringify(AudioEditor.state.cuts), JSON.stringify([[100000, 105000]]));
});

test('clean cancel immediately cancels; dirty cancel prompts confirmation', () => {
    let cancelCall = null;
    bridge({
        onAudioCancel: dirty => { cancelCall = dirty; },
    });

    // Clean cancel
    AudioEditor.open({
        sampleRate: 48000,
        totalFrames: 480000,
        selection: [100000, 200000],
    });

    tap(page.document.getElementById('sl-action-cancel'));
    assert.equal(cancelCall, false);
    assert.equal(page.document.getElementById('audio-editor').hidden, false);
    AudioEditor.receive({ operation: null, closed: true });
    assert.equal(page.document.getElementById('audio-editor').hidden, true);
    assert.equal(page.document.getElementById('content').hidden, false);

    // Dirty cancel
    cancelCall = null;
    AudioEditor.open({
        sampleRate: 48000,
        totalFrames: 480000,
        selection: [100000, 200000],
    });
    tap(page.document.getElementById('sl-action-cut')); // Draft then Apply to make dirty
    tap(page.document.getElementById('sl-action-accept-silence'));

    tap(page.document.getElementById('sl-action-cancel'));
    const dialogLayer = page.document.getElementById('sl-dialog-layer');
    assert.equal(dialogLayer.hidden, false);
    assert.equal(cancelCall, null); // Has not cancelled yet

    // Click 'Keep editing' (the first button in dialog actions)
    const dialogButtons = page.document.querySelectorAll('#sl-dialog-actions button');
    assert.equal(dialogButtons.length, 2);
    tap(dialogButtons[0]); // Keep editing
    assert.equal(dialogLayer.hidden, true);
    assert.equal(cancelCall, null);

    // Tap cancel again and choose discard
    tap(page.document.getElementById('sl-action-cancel'));
    const dialogButtons2 = page.document.querySelectorAll('#sl-dialog-actions button');
    tap(dialogButtons2[1]); // Cancel note
    assert.equal(cancelCall, true);
    assert.equal(page.document.getElementById('audio-editor').hidden, false);
});

test('add sends selection and exclusions and awaits native completion', () => {
    let addPayload = null;
    bridge({
        onAudioAdd: json => { addPayload = JSON.parse(json); },
    });

    AudioEditor.open({
        sampleRate: 48000,
        totalFrames: 480000,
        selection: [100000, 300000],
        cuts: [[150000, 180000]],
    });

    tap(page.document.getElementById('sl-action-add'));
    assert.deepEqual(addPayload, {
        selection: [100000, 300000],
        exclusions: [[150000, 180000]],
    });
    assert.equal(page.document.getElementById('audio-editor').hidden, false);
});

test('without action awaits native completion', () => {
    let withoutCalled = false;
    bridge({
        onAudioWithout: () => { withoutCalled = true; },
    });

    AudioEditor.open({
        sampleRate: 48000,
        totalFrames: 480000,
        selection: [100000, 300000],
    });

    tap(page.document.getElementById('sl-action-without'));
    assert.equal(withoutCalled, true);
    assert.equal(page.document.getElementById('audio-editor').hidden, false);
});

test('expand and collapse actions notify bridge and toggle presentation', () => {
    let expandCall = null;
    let collapseCall = null;
    bridge({
        onAudioExpand: exp => { expandCall = exp; },
        onAudioCollapse: col => { collapseCall = col; },
    });

    AudioEditor.open({
        sampleRate: 48000,
        totalFrames: 480000,
        selection: [100000, 300000],
    });

    const editor = page.document.getElementById('audio-editor');
    const pill = page.document.getElementById('sl-editor-pill');

    tap(page.document.getElementById('sl-action-expand'));
    assert.equal(expandCall, true);
    assert.equal(editor.classList.contains('sl-expanded'), true);

    tap(page.document.getElementById('sl-action-collapse'));
    assert.equal(collapseCall, true);
    assert.equal(editor.hidden, true);
    assert.equal(pill.hidden, false);

    tap(pill);
    assert.equal(collapseCall, false);
    assert.equal(editor.hidden, false);
    assert.equal(pill.hidden, true);
});

test('editor applies localized labels to DOM elements', () => {
    AudioEditor.open({
        sampleRate: 48000,
        totalFrames: 480000,
        selection: [100000, 300000],
        labels: {
            audio_editor_title: 'Аудио предложения',
            audio_editor_start: 'Начало',
            audio_editor_end: 'Конец',
            audio_editor_to_card: 'В карточку',
            audio_editor_cut: 'Вырезать',
            audio_editor_find_silence: 'Найти тишину',
            audio_editor_refresh: 'Обновить',
            audio_editor_cancel: 'Отмена',
            audio_editor_without: 'Без аудио',
            audio_editor_add: 'Добавить',
        },
    });

    assert.equal(page.document.getElementById('sl-editor-title').textContent, 'Аудио предложения');
    assert.equal(page.document.getElementById('sl-summary-start').textContent, 'Начало');
    assert.equal(page.document.getElementById('sl-summary-end').textContent, 'Конец');
    assert.equal(page.document.getElementById('sl-summary-to-card').textContent, 'В карточку');
    assert.equal(page.document.getElementById('sl-cut-label').textContent, 'Вырезать');
    assert.equal(page.document.getElementById('sl-silence-label').textContent, 'Найти тишину');
    assert.equal(page.document.getElementById('sl-refresh-label').textContent, 'Обновить');
    assert.equal(page.document.getElementById('sl-action-cancel').textContent, 'Отмена');
    assert.equal(page.document.getElementById('sl-action-without').textContent, 'Без аудио');
    assert.equal(page.document.getElementById('sl-action-add').textContent, 'Добавить');
});

test('add action prevents submission and shows toast when output duration is zero', () => {
    let addCall = null;
    bridge({
        onAudioAdd: json => { addCall = json; },
    });

    AudioEditor.open({
        sampleRate: 48000,
        totalFrames: 480000,
        selection: [100000, 200000],
        cuts: [[100000, 200000]], // Fully cut
        labels: {
            audio_editor_empty_output: 'Выделенный фрагмент пуст.',
        },
    });

    const addBtn = page.document.getElementById('sl-action-add');
    tap(addBtn);

    assert.equal(addCall, null);
    const toast = page.document.querySelector('.sl-toast');
    assert.equal(toast.hidden, false);
    assert.equal(toast.textContent, 'Выделенный фрагмент пуст.');
});

test('dragging editor header dispatches onDragWindow to bridge', () => {
    const dragDeltas = [];
    bridge({
        onDragWindow: (dx, dy) => { dragDeltas.push({ dx, dy }); },
    });

    AudioEditor.open({
        sampleRate: 48000,
        totalFrames: 480000,
        selection: [100000, 200000],
    });

    const head = page.document.getElementById('sl-editor-head');
    assert.ok(head, 'Header element must exist');

    head.dispatchEvent(new page.window.MouseEvent('pointerdown', { bubbles: true, screenX: 100, screenY: 150 }));
    head.dispatchEvent(new page.window.MouseEvent('pointermove', { bubbles: true, screenX: 120, screenY: 180 }));
    head.dispatchEvent(new page.window.MouseEvent('pointermove', { bubbles: true, screenX: 115, screenY: 190 }));
    head.dispatchEvent(new page.window.MouseEvent('pointerup', { bubbles: true, screenX: 115, screenY: 190 }));

    assert.deepEqual(dragDeltas, [
        { dx: 20, dy: 30 },
        { dx: -5, dy: 10 },
    ]);
});


test('silence settings show saved values and preserve a zero edge margin', () => {
    const sent=[]; page.window.ScreenlateBridge={onAudioEditorCommand:raw=>sent.push(JSON.parse(raw))};
    AudioEditor.open({operation:'saved-silence',totalFrames:480000,selection:[100000,300000],minPauseSeconds:2.5,edgeMarginMillis:0});
    tap(page.document.getElementById('sl-action-silence-settings'));
    assert.equal(page.document.getElementById('sl-silence-min').value,'2.5');
    assert.equal(page.document.getElementById('sl-edge-margin').value,'0');
    tap(page.document.querySelector('#sl-dialog-actions .sl-filled'));
    const command=sent.find(c=>c.action==='silenceSettings');
    assert.equal(command.edgeMarginMillis,0);
    tap(page.document.getElementById('sl-action-silence-settings'));
    assert.equal(page.document.getElementById('sl-edge-margin').value,'0');
});

test('localized cut aria-labels apply, labels escape HTML, and zoom buttons sit beside waveform range bar', () => {
    const zoomOut = page.document.getElementById('sl-action-zoom-out');
    assert.ok(zoomOut.closest('.sl-range-bar'));
    assert.equal(zoomOut.closest('#sl-tools'), null);
    assert.ok(page.document.getElementById('sl-action-speed').closest('.sl-controls-row'));

    AudioEditor.open({
        operation: 'i18n-escape',
        totalFrames: 480000,
        selection: [100000, 300000],
        cuts: [[120000, 150000]],
        labels: {
            audio_editor_retained: 'Сохранено: %1$s <img src=x onerror=alert(1)>',
            audio_editor_cut_edge_start: 'Начало выреза',
            audio_editor_cut_edge_end: 'Конец выреза',
            audio_editor_select_cut: 'Править фрагмент %1$d',
            audio_editor_remove_cut: 'Вернуть участок',
            audio_editor_info_body: 'Тест <script>alert(1)</script>',
        },
    });

    const totalWrap = page.document.getElementById('sl-total-wrap');
    assert.equal(totalWrap.querySelector('img'), null);
    assert.ok(totalWrap.textContent.includes('<img src=x onerror=alert(1)>'));

    const selectCutBtn = page.document.querySelector('[data-select-cut="0"]');
    const removeCutBtn = page.document.querySelector('[data-remove-cut="0"]');
    assert.equal(selectCutBtn.getAttribute('aria-label'), 'Править фрагмент 1');
    assert.equal(removeCutBtn.getAttribute('aria-label'), 'Вернуть участок');

    tap(selectCutBtn);
    assert.equal(page.document.querySelector('[data-cut-edge="0"]').getAttribute('aria-label'), 'Начало выреза');
    assert.equal(page.document.querySelector('[data-cut-edge="1"]').getAttribute('aria-label'), 'Конец выреза');

    tap(page.document.getElementById('sl-action-info'));
    assert.equal(page.document.getElementById('sl-dialog-body').querySelector('script'), null);
    assert.equal(page.document.getElementById('sl-dialog-body').textContent, 'Тест <script>alert(1)</script>');
});

test('refresh toast auto-closes after a few seconds and can be dismissed on tap', t => {
    t.mock.timers.enable({ apis: ['setTimeout'] });
    AudioEditor.open({ operation: 'toast-auto', totalFrames: 480000, selection: [100000, 300000] });
    const toast = page.document.querySelector('.sl-toast');

    AudioEditor.receive({ operation: 'toast-auto', refresh: { addedFrames: 48000, sealed: false } });
    assert.equal(toast.hidden, false);
    t.mock.timers.tick(3400);
    assert.equal(toast.hidden, false);
    t.mock.timers.tick(200);
    assert.equal(toast.hidden, true);

    AudioEditor.receive({ operation: 'toast-auto', refresh: { addedFrames: 0, sealed: false } });
    assert.equal(toast.hidden, false);
    tap(toast);
    assert.equal(toast.hidden, true);

    AudioEditor.receive({ operation: 'toast-auto', phase: 'failed', error: 'Export failed' });
    assert.equal(toast.hidden, false);
    t.mock.timers.tick(5000);
    assert.equal(toast.hidden, false);
    tap(toast);
    assert.equal(toast.hidden, true);
});

test('long-pressing an icon button (including disabled undo) shows a tooltip without triggering click', t => {
    t.mock.timers.enable({ apis: ['setTimeout'] });
    let infoOpened = false;
    AudioEditor.open({
        operation: 'tooltip',
        totalFrames: 480000,
        selection: [100000, 300000],
        labels: {
            audio_editor_undo: 'Отменить',
            audio_editor_silence_params: 'Параметры поиска тишины',
        },
    });
    const undoBtn = page.document.getElementById('sl-action-undo');
    const settingsBtn = page.document.getElementById('sl-action-silence-settings');
    const tip = page.document.getElementById('sl-tooltip');
    assert.equal(undoBtn.disabled, false);
    assert.equal(undoBtn.getAttribute('aria-disabled'), 'true');
    assert.equal(settingsBtn.getAttribute('aria-label'), 'Параметры поиска тишины');

    const pointer = (el, type, x = 10, y = 10) => {
        const e = new page.window.Event(type, { bubbles: true });
        Object.assign(e, { clientX: x, clientY: y, pointerId: 1 });
        el.dispatchEvent(e);
    };

    pointer(undoBtn, 'pointerdown', 10, 10);
    t.mock.timers.tick(449);
    assert.equal(tip.hidden, true);
    t.mock.timers.tick(10);
    assert.equal(tip.hidden, false);
    assert.equal(tip.textContent, 'Отменить');
    pointer(undoBtn, 'pointerup', 10, 10);
    t.mock.timers.tick(2300);
    assert.equal(tip.hidden, true);

    // Holding info button does not open info dialog on release click
    const infoBtn = page.document.getElementById('sl-action-info');
    infoBtn.addEventListener('click', () => { infoOpened = true; });
    pointer(infoBtn, 'pointerdown', 10, 10);
    t.mock.timers.tick(460);
    assert.equal(tip.hidden, false);
    pointer(infoBtn, 'pointerup', 10, 10);
    tap(infoBtn);
    assert.equal(infoOpened, false);

    // Moving finger cancels tooltip timer
    pointer(settingsBtn, 'pointerdown', 10, 10);
    pointer(settingsBtn, 'pointermove', 30, 10);
    t.mock.timers.tick(500);
    assert.equal(tip.hidden, true);
});

test('custom draggable scrollbar and both scroll hints track overflow and scroll position', () => {
    AudioEditor.open({ operation: 'scrollbar', totalFrames: 480000, selection: [100000, 300000] });
    const content = page.document.getElementById('sl-editor-content');
    const scrollbar = page.document.getElementById('sl-scrollbar');
    const thumb = page.document.getElementById('sl-scrollbar-thumb');
    const hint = page.document.getElementById('sl-scroll-hint');
    const topHint = page.document.getElementById('sl-scroll-hint-top');

    let scrollTop = 0;
    let scrollHeight = 400;
    Object.defineProperty(content, 'clientHeight', { configurable: true, get: () => 200 });
    Object.defineProperty(content, 'scrollHeight', { configurable: true, get: () => scrollHeight });
    Object.defineProperty(content, 'scrollTop', { configurable: true, get: () => scrollTop, set: v => { scrollTop = v; } });
    Object.defineProperty(scrollbar, 'clientHeight', { configurable: true, get: () => 192 });
    scrollbar.getBoundingClientRect = () => ({ top: 0, height: 192 });
    thumb.getBoundingClientRect = () => ({ top: 0, height: 96 });
    scrollbar.setPointerCapture = () => {};

    page.window.dispatchEvent(new page.window.Event('resize'));
    assert.equal(scrollbar.hidden, false);
    assert.equal(hint.hidden, false);
    assert.equal(topHint.hidden, true);
    assert.equal(thumb.style.height, '96px');

    scrollTop = 50;
    content.dispatchEvent(new page.window.Event('scroll'));
    assert.equal(topHint.hidden, false);
    assert.equal(hint.hidden, false);
    scrollTop = 0;
    content.dispatchEvent(new page.window.Event('scroll'));

    const ptr = (target, type, y) => {
        const e = new page.window.Event(type, { bubbles: true });
        Object.assign(e, { clientX: 5, clientY: y, pointerId: 1 });
        target.dispatchEvent(e);
    };
    ptr(thumb, 'pointerdown', 10);
    ptr(scrollbar, 'pointermove', 106);
    ptr(scrollbar, 'pointerup', 106);
    assert.equal(scrollTop, 200);
    assert.equal(hint.hidden, true);
    assert.equal(topHint.hidden, false);

    scrollHeight = 200;
    page.window.dispatchEvent(new page.window.Event('resize'));
    assert.equal(scrollbar.hidden, true);
    assert.equal(hint.hidden, true);
    assert.equal(topHint.hidden, true);
});

test('waveform viewBox matches trimmed frame height and fit measurement never bumps command sequence', () => {
    const sent = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => sent.push(JSON.parse(raw)) };
    const editor = page.document.getElementById('audio-editor');
    const content = page.document.getElementById('sl-editor-content');
    const head = page.document.getElementById('sl-editor-head');
    const controls = page.document.querySelector('.sl-controls-row');
    const footer = page.document.querySelector('.sl-editor-footer');
    const waveWrap = page.document.querySelector('.sl-wave-wrap');

    head.getBoundingClientRect = () => ({ width: 320, height: 44, top: 0, bottom: 44 });
    controls.getBoundingClientRect = () => ({ width: 320, height: 42, top: 0, bottom: 42 });
    footer.getBoundingClientRect = () => ({ width: 320, height: 44, top: 0, bottom: 44 });
    waveWrap.getBoundingClientRect = () => ({ width: 300, height: 112, top: 50, bottom: 162 });
    for (const child of content.children) {
        if (child !== waveWrap && !child.hidden) {
            child.getBoundingClientRect = () => ({ width: 300, height: 24, top: 10, bottom: 34 });
        }
    }
    const lastVisibleChild = [...content.children].filter(c => !c.hidden).at(-1);
    lastVisibleChild.getBoundingClientRect = () => ({ width: 300, height: 30, top: 310, bottom: 340 });
    waveWrap.getBoundingClientRect = () => ({ width: 300, height: 112, top: 10, bottom: 122 });

    const fakeStyle = () => ({
        display: 'flex',
        paddingLeft: '12px',
        paddingRight: '12px',
        paddingTop: '10px',
        paddingBottom: '12px',
        borderLeftWidth: '1px',
        borderRightWidth: '1px',
        borderTopWidth: '1px',
        borderBottomWidth: '1px',
        marginLeft: '6px',
    });
    const origGetComputedStyle = page.window.getComputedStyle;
    page.window.getComputedStyle = el => ({ ...origGetComputedStyle(el), ...fakeStyle(), display: el.hidden ? 'none' : 'flex' });
    try {
        AudioEditor.open({ operation: 'fit-seq', totalFrames: 480000, selection: [100000, 300000] });
        const wave = page.document.getElementById('sl-wave');
        assert.equal(wave.getAttribute('viewBox'), '0 0 340 94');
        const fit = sent.find(c => c.action === 'fit');
        assert.ok(fit);
        assert.equal(fit.sequence, 0);
        assert.ok(fit.height > 400);

        const fitsBefore = sent.filter(c => c.action === 'fit').length;
        tap(page.document.getElementById('sl-action-play'));
        const play = sent.find(c => c.action === 'play');
        assert.equal(play.sequence, 1);
        // Same layout does not emit duplicate fit and never bumps sequence past play's sequence
        assert.equal(sent.filter(c => c.action === 'fit').length, fitsBefore);
        assert.equal(AudioEditor.state.sequence, 1);

        // Expand defers fit until host resize arrives so stale compact dimensions are never sent
        const seqBeforeExpand = sent.filter(c => c.action === 'fit').length;
        tap(page.document.getElementById('sl-action-expand'));
        assert.equal(sent.filter(c => c.action === 'fit').length, seqBeforeExpand);

        // Host bounds switch classes deterministically by maxHeight, tag fit with generation, and undo stays right-aligned via sl-push
        const undoBtn = page.document.getElementById('sl-action-undo');
        assert.equal(undoBtn.classList.contains('sl-push'), true);
        const origW = page.window.innerWidth;
        const origH = page.window.innerHeight;
        Object.defineProperty(page.window, 'innerWidth', { configurable: true, get: () => 330 });
        Object.defineProperty(page.window, 'innerHeight', { configurable: true, get: () => 440 });
        AudioEditor.setHostBounds(7, 330, 440, false);
        assert.equal(editor.classList.contains('sl-short-window'), true);
        assert.equal(editor.classList.contains('sl-tiny-window'), false);
        const gen7Fits = sent.filter(c => c.action === 'fit' && c.generation === 7);
        assert.equal(gen7Fits.length, 1);

        // Shrinking viewport below 420 does not flip .sl-tiny-window when host maxHeight was 440
        Object.defineProperty(page.window, 'innerHeight', { configurable: true, get: () => 390 });
        page.window.dispatchEvent(new page.window.Event('resize'));
        assert.equal(editor.classList.contains('sl-tiny-window'), false);
        assert.equal(sent.filter(c => c.action === 'fit' && c.generation === 7).length, 1);

        Object.defineProperty(page.window, 'innerWidth', { configurable: true, get: () => origW });
        Object.defineProperty(page.window, 'innerHeight', { configurable: true, get: () => origH });
    } finally {
        page.window.getComputedStyle = origGetComputedStyle;
        editor.getBoundingClientRect = editor.getBoundingClientRect;
    }
});

test('duplicateKeep Change settings sends settings during opening and rtl flag sets dir', () => {
    const sent = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => sent.push(JSON.parse(raw)) };
    AudioEditor.open({
        operation: 'dup-settings',
        phase: 'opening',
        duplicateKeep: true,
        rtl: true,
        totalFrames: 480000,
        selection: [100000, 300000],
    });
    const editor = page.document.getElementById('audio-editor');
    assert.equal(editor.dir, 'rtl');
    const dialogActions = page.document.getElementById('sl-dialog-actions');
    const buttons = dialogActions.querySelectorAll('button');
    assert.equal(buttons.length, 2);
    tap(buttons[0]);
    assert.equal(sent.some(c => c.action === 'settings'), true);
    AudioEditor.close();
});

test('rounded empty frames on Add do not lock editor in exporting and dirty Back uncollapses first', () => {
    const sent = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => sent.push(JSON.parse(raw)) };
    AudioEditor.open({ operation: 'round-empty', totalFrames: 480000, selection: [100000, 200000] });
    AudioEditor.state.a = 100.1;
    AudioEditor.state.b = 200.4;
    AudioEditor.state.cuts = [[100.4, 200.1]];
    tap(page.document.getElementById('sl-action-add'));
    assert.equal(sent.some(c => c.action === 'save'), false);
    assert.equal(AudioEditor.state.phase, 'editing');
    assert.equal(page.document.querySelector('.sl-toast').hidden, false);

    // Dirty Back while collapsed uncollapses before showing discard dialog
    AudioEditor.state.a = 150000;
    AudioEditor.state.b = 200000;
    AudioEditor.state.cuts = [];
    tap(page.document.getElementById('sl-action-collapse'));
    assert.equal(AudioEditor.state.collapsed, true);
    AudioEditor.requestCancel('round-empty');
    assert.equal(AudioEditor.state.collapsed, false);
    assert.equal(page.document.getElementById('sl-dialog-layer').hidden, false);
    AudioEditor.close();
});

test('showTooltip resets left and top before reading offsetWidth', t => {
    t.mock.timers.enable({ apis: ['setTimeout'] });
    AudioEditor.open({
        operation: 'tip-reset',
        totalFrames: 480000,
        selection: [100000, 300000],
        labels: { audio_editor_silence_params: 'Настройки поиска тишины' },
    });
    const editor = page.document.getElementById('audio-editor');
    const tip = page.document.getElementById('sl-tooltip');
    const settingsBtn = page.document.getElementById('sl-action-silence-settings');
    editor.getBoundingClientRect = () => ({ left: 0, top: 0, width: 320, height: 440 });
    settingsBtn.getBoundingClientRect = () => ({ left: 260, top: 200, width: 36, height: 36, bottom: 236 });

    tip.style.left = '280px';
    tip.style.top = '400px';
    Object.defineProperty(tip, 'offsetWidth', {
        configurable: true,
        get: () => (tip.style.left === '0px' ? 180 : 32),
    });
    Object.defineProperty(tip, 'offsetHeight', { configurable: true, get: () => 26 });

    const down = new page.window.Event('pointerdown', { bubbles: true });
    Object.assign(down, { clientX: 270, clientY: 210, pointerId: 1 });
    settingsBtn.dispatchEvent(down);
    t.mock.timers.tick(460);
    assert.equal(tip.hidden, false);
    // Centered on 278 minus 90 = 188, clamped to <= 320 - 180 - 8 = 132px
    assert.equal(tip.style.left, '132px');
    AudioEditor.close();
});

test('speed dropdown lists all options, defaults to 1x, scales duration without dirty prompt, and resets on reopen', () => {
    const sent = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => sent.push(JSON.parse(raw)) };
    // 480000 frames = 10 s at 48 kHz
    AudioEditor.open({
        operation: 'speed-test',
        sampleRate: 48000,
        totalFrames: 960000,
        selection: [0, 480000],
        labels: { audio_editor_speed: 'Скорость воспроизведения' },
    });

    const speedBtn = page.document.getElementById('sl-action-speed');
    const speedLabel = page.document.getElementById('sl-speed-label');
    const lengthLabel = page.document.getElementById('sl-length-label');
    const menu = page.document.getElementById('sl-speed-menu');
    assert.equal(speedLabel.textContent, '1×');
    assert.equal(speedBtn.getAttribute('aria-expanded'), 'false');
    assert.equal(lengthLabel.textContent, '0:10.0');

    tap(speedBtn);
    assert.equal(menu.hidden, false);
    assert.equal(speedBtn.getAttribute('aria-expanded'), 'true');
    const options = Array.from(menu.querySelectorAll('[data-speed]'));
    assert.deepEqual(
        options.map(o => Number(o.dataset.speed)),
        [0.5, 0.75, 1, 1.25, 1.5, 1.75, 2, 2.5],
    );
    assert.equal(options.find(o => Number(o.dataset.speed) === 1).getAttribute('aria-selected'), 'true');

    // Back / requestCancel while menu is open closes only the menu, not the editor
    AudioEditor.requestCancel('speed-test');
    assert.equal(menu.hidden, true);
    assert.equal(speedBtn.getAttribute('aria-expanded'), 'false');
    assert.equal(sent.some(c => c.action === 'cancel'), false);

    // Choose 2x while paused -> sends 'speed', updates length to 0:05, keeps dirty false
    tap(speedBtn);
    tap(menu.querySelector('[data-speed="2"]'));
    assert.equal(menu.hidden, true);
    assert.equal(speedLabel.textContent, '2×');
    assert.equal(lengthLabel.textContent, '0:05.0');
    assert.equal(AudioEditor.state.speed, 2);
    assert.equal(AudioEditor.state.dirty, false);
    assert.equal(sent.at(-1).action, 'speed');
    assert.equal(sent.at(-1).speed, 2);

    // Cancel after only changing speed proceeds directly without discard confirmation
    AudioEditor.requestCancel('speed-test');
    assert.equal(page.document.getElementById('sl-dialog-layer').hidden, true);
    assert.equal(sent.at(-1).action, 'cancel');
    AudioEditor.close();

    // Next editor open resets back to 1x
    AudioEditor.open({ operation: 'speed-test-2', sampleRate: 48000, totalFrames: 960000, selection: [0, 480000] });
    assert.equal(AudioEditor.state.speed, 1);
    assert.equal(page.document.getElementById('sl-speed-label').textContent, '1×');
    assert.equal(page.document.getElementById('sl-length-label').textContent, '0:10.0');
    AudioEditor.close();
});

test('speed change restarts active Result preview, keeps active Original uninterrupted, and disables during export', () => {
    const sent = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => sent.push(JSON.parse(raw)) };
    AudioEditor.open({ operation: 'speed-live', sampleRate: 48000, totalFrames: 960000, selection: [0, 480000] });

    const playBtn = page.document.getElementById('sl-action-play');
    const speedBtn = page.document.getElementById('sl-action-speed');
    const menu = page.document.getElementById('sl-speed-menu');
    const backdrop = page.document.getElementById('sl-speed-backdrop');

    // Start playing Result
    tap(playBtn);
    assert.equal(AudioEditor.state.playing, true);
    tap(speedBtn);
    tap(menu.querySelector('[data-speed="1.5"]'));
    const change = sent.at(-1);
    assert.equal(change.action, 'speed');
    assert.equal(change.restartPreview, true);
    assert.equal(change.speed, 1.5);
    assert.equal(sent.at(-1).mode, 'result');
    AudioEditor.receive({ operation: 'speed-live', previewSequence: change.sequence, cursor: 12000 });
    assert.equal(AudioEditor.state.cursor, 12000);

    // Original keeps playing at unity speed.
    tap(page.document.getElementById('sl-mode-original'));
    tap(speedBtn);
    tap(menu.querySelector('[data-speed="0.75"]'));
    assert.equal(sent.at(-1).action, 'speed');
    assert.equal(sent.at(-1).restartPreview, false);
    assert.equal(sent.at(-1).speed, 0.75);
    assert.equal(sent.at(-1).mode, 'original');
    assert.equal(page.document.getElementById('sl-length-label').textContent, '0:13.3');

    // Clicking backdrop dismisses speed menu without triggering save/cancel
    tap(speedBtn);
    assert.equal(menu.hidden, false);
    tap(backdrop);
    assert.equal(menu.hidden, true);

    // Add carries speed in save and disables speed button while exporting
    tap(page.document.getElementById('sl-action-add'));
    assert.equal(sent.at(-1).action, 'save');
    assert.equal(sent.at(-1).speed, 0.75);
    assert.equal(speedBtn.disabled, true);
    AudioEditor.close();
});

test('speed backdrop absorbs pointerdown and pointerup until click, Escape works anywhere in editor, and failed send rolls back speed', () => {
    const sent = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => sent.push(JSON.parse(raw)) };
    AudioEditor.open({ operation: 'speed-edge', sampleRate: 48000, totalFrames: 960000, selection: [0, 480000] });

    const speedBtn = page.document.getElementById('sl-action-speed');
    const menu = page.document.getElementById('sl-speed-menu');
    const backdrop = page.document.getElementById('sl-speed-backdrop');

    // Touch sequence on backdrop must keep backdrop visible across pointerdown/pointerup so click does not leak through
    tap(speedBtn);
    assert.equal(menu.hidden, false);
    backdrop.dispatchEvent(new page.window.Event('pointerdown', { bubbles: true }));
    backdrop.dispatchEvent(new page.window.Event('pointerup', { bubbles: true }));
    assert.equal(backdrop.hidden, false);
    assert.equal(menu.hidden, false);
    tap(backdrop);
    assert.equal(backdrop.hidden, true);
    assert.equal(menu.hidden, true);

    // Escape closes speed menu even if focus moved to another element inside the editor
    tap(speedBtn);
    assert.equal(menu.hidden, false);
    const playBtn = page.document.getElementById('sl-action-play');
    playBtn.focus();
    playBtn.dispatchEvent(new page.window.KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    assert.equal(menu.hidden, true);

    // Failed send (e.g. packet > 65000 bytes) keeps previous state.speed instead of diverging from native
    tap(speedBtn);
    const bigCuts = Array.from({ length: 4500 }, (_, i) => [i * 100, i * 100 + 20]);
    AudioEditor.state.cuts = bigCuts;
    tap(menu.querySelector('[data-speed="2.5"]'));
    assert.equal(AudioEditor.state.speed, 1);
    assert.equal(page.document.getElementById('sl-speed-label').textContent, '1×');
    AudioEditor.close();
});

test('speed menu supports keyboard navigation, RTL right-edge positioning, and preserves speed across Retry', () => {
    const sent = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => sent.push(JSON.parse(raw)) };
    AudioEditor.open({ operation: 'speed-rtl-retry', sampleRate: 48000, totalFrames: 960000, selection: [0, 480000], rtl: true });

    const editor = page.document.getElementById('audio-editor');
    const speedBtn = page.document.getElementById('sl-action-speed');
    const menu = page.document.getElementById('sl-speed-menu');
    const origEditorRect = editor.getBoundingClientRect;
    const origBtnRect = speedBtn.getBoundingClientRect;
    const origMenuWidth = Object.getOwnPropertyDescriptor(menu, 'offsetWidth');
    const origMenuHeight = Object.getOwnPropertyDescriptor(menu, 'offsetHeight');
    try {
        editor.getBoundingClientRect = () => ({ left: 10, top: 20, right: 330, bottom: 420, width: 320, height: 400 });
        speedBtn.getBoundingClientRect = () => ({ left: 220, top: 260, right: 290, bottom: 296, width: 70, height: 36 });
        Object.defineProperty(menu, 'offsetWidth', { configurable: true, get: () => 96 });
        Object.defineProperty(menu, 'offsetHeight', { configurable: true, get: () => 200 });

        tap(speedBtn);
        // RTL right-aligns menu with btnRect.right - editorRect.left - menuWidth = 290 - 10 - 96 = 184px
        assert.equal(menu.style.left, '184px');

        // ArrowDown/ArrowUp moves focus through options; Enter/click activates focused option
        menu.dispatchEvent(new page.window.KeyboardEvent('keydown', { key: 'ArrowDown', bubbles: true }));
        assert.equal(page.document.activeElement.dataset.speed, '1.25');
        menu.dispatchEvent(new page.window.KeyboardEvent('keydown', { key: 'ArrowUp', bubbles: true }));
        assert.equal(page.document.activeElement.dataset.speed, '1');
        menu.dispatchEvent(new page.window.KeyboardEvent('keydown', { key: 'ArrowDown', bubbles: true }));
        menu.dispatchEvent(new page.window.KeyboardEvent('keydown', { key: 'ArrowDown', bubbles: true }));
        assert.equal(page.document.activeElement.dataset.speed, '1.5');
        tap(page.document.activeElement);
        assert.equal(AudioEditor.state.speed, 1.5);

        // Save -> export failure -> Retry preserves 1.5x speed in retried save packet
        tap(page.document.getElementById('sl-action-add'));
        assert.equal(sent.at(-1).action, 'save');
        assert.equal(sent.at(-1).speed, 1.5);
        AudioEditor.receive({ operation: 'speed-rtl-retry', phase: 'failed', error: 'transfer failed' });
        assert.equal(page.document.getElementById('sl-action-add').textContent, 'Retry');
        assert.equal(speedBtn.disabled, false);
        assert.equal(AudioEditor.state.speed, 1.5);
        tap(page.document.getElementById('sl-action-add'));
        assert.equal(sent.at(-1).action, 'save');
        assert.equal(sent.at(-1).speed, 1.5);
    } finally {
        editor.getBoundingClientRect = origEditorRect;
        speedBtn.getBoundingClientRect = origBtnRect;
        if (origMenuWidth) Object.defineProperty(menu, 'offsetWidth', origMenuWidth);
        else delete menu.offsetWidth;
        if (origMenuHeight) Object.defineProperty(menu, 'offsetHeight', origMenuHeight);
        else delete menu.offsetHeight;
        AudioEditor.close();
    }
});

function mockWaveGeometry(width = 300, height = 112) {
    const wave = page.document.getElementById('sl-wave');
    const waveWrap = page.document.querySelector('.sl-wave-wrap');
    const overview = page.document.getElementById('sl-overview');
    const rect = () => ({ left: 0, top: 0, right: width, bottom: height, width, height });
    wave.getBoundingClientRect = rect;
    waveWrap.getBoundingClientRect = rect;
    overview.getBoundingClientRect = () => ({ left: 0, top: 0, right: width, bottom: 32, width, height: 32 });
    Object.defineProperty(wave, 'clientWidth', { configurable: true, value: width });
    Object.defineProperty(waveWrap, 'clientWidth', { configurable: true, value: width });
    Object.defineProperty(overview, 'clientWidth', { configurable: true, value: width });
    return { wave, waveWrap, overview };
}

function dispatchPointer(el, type, x, id = 1, y = 40) {
    const event = new page.window.Event(type, { bubbles: true, cancelable: true });
    Object.assign(event, { clientX: x, clientY: y, pointerId: id });
    el.dispatchEvent(event);
    return event;
}

function dispatchTouch(el, type, touches) {
    const event = new page.window.Event(type, { bubbles: true, cancelable: true });
    const list = touches.map(t => ({ identifier: t.id, clientX: t.x, clientY: t.y ?? 40 }));
    Object.assign(event, { touches: list, changedTouches: list });
    el.dispatchEvent(event);
    return event;
}

test('trim stays under the pointer when crossing the collapse threshold of a long cut', () => {
    const sent = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => sent.push(JSON.parse(raw)) };
    const { wave } = mockWaveGeometry();
    AudioEditor.open({
        operation: 'stable-trim', sampleRate: 1000, totalFrames: 20000,
        selection: [1000, 19000], cuts: [[2000, 10000]],
    });
    const seam = page.document.querySelector('.sl-cut-seam');
    const x = parseFloat(seam.style.left) + 22;
    const handle = page.document.getElementById('sl-start');
    dispatchPointer(handle, 'pointerdown', parseFloat(handle.style.left) * wave.clientWidth / 100);
    dispatchPointer(handle, 'pointermove', x);
    const a = AudioEditor.state.a;
    assert.ok(a > 8000 && a < 10000);
    dispatchPointer(handle, 'pointermove', x);
    assert.equal(AudioEditor.state.a, a);
    assert.equal(handle.hidden, false);
    assert.equal(sent.filter(command => command.action === 'edit').length, 0);
    dispatchPointer(handle, 'pointerup', x);
    assert.deepEqual(sent.filter(command => command.action === 'edit').map(command => command.selection), [[Math.round(a), 19000]]);
    AudioEditor.close();
});

test('dragging a cut edge across another cut does not expand that seam before release', () => {
    mockWaveGeometry();
    AudioEditor.open({
        operation: 'stable-cut', sampleRate: 1000, totalFrames: 20000,
        selection: [1000, 19000], cuts: [[2000, 5000], [7000, 10000]],
    });
    tap(page.document.querySelector('[data-select-cut="1"]'));
    const edge = page.document.querySelector('[data-cut-edge="0"]');
    const x = parseFloat(page.document.querySelector('.sl-cut-seam').style.left) + 20;
    dispatchPointer(edge, 'pointerdown', parseFloat(edge.style.left) * 3);
    dispatchPointer(edge, 'pointermove', x);
    const moved = AudioEditor.state.cuts[1][0];
    assert.ok(moved > 2000 && moved < 5000);
    dispatchPointer(edge, 'pointermove', x);
    assert.equal(AudioEditor.state.cuts[1][0], moved);
    assert.ok(page.document.querySelector('.sl-cut-seam'));
    dispatchPointer(edge, 'pointerup', x);
    assert.equal(JSON.stringify(AudioEditor.state.cuts), '[[2000,10000]]');
    AudioEditor.close();
});

test('a refinement received during a trim drag still applies when a pinch cancels the drag', () => {
    const { waveWrap } = mockWaveGeometry();
    const sent = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => sent.push(JSON.parse(raw)) };
    AudioEditor.open({ operation: 'cancel-trim', sampleRate: 1000, totalFrames: 20000, selection: [2000, 18000] });
    AudioEditor.receive({ operation: 'cancel-trim', ready: true, token: 1 });
    const handle = page.document.getElementById('sl-start');
    const initialSequence = AudioEditor.state.initialSequence;
    dispatchPointer(handle, 'pointerdown', 30);
    dispatchPointer(handle, 'pointermove', 60);
    assert.ok(AudioEditor.state.a > 3000);
    AudioEditor.receive({ operation: 'cancel-trim', initialSequence, initialSelection: [3000, 18000] });
    assert.ok(AudioEditor.state.a > 3000);
    dispatchTouch(waveWrap, 'touchstart', [{ id: 1, x: 60 }, { id: 2, x: 200 }]);
    assert.equal(AudioEditor.state.a, 3000);
    assert.equal(AudioEditor.state.dirty, false);
    assert.equal(sent.filter(command => command.action === 'edit').length, 0);
    dispatchTouch(waveWrap, 'touchend', []);
    AudioEditor.close();
});

test('a passive append keeps the scale and an existing cut does not discard the draft', () => {
    mockWaveGeometry();
    AudioEditor.open({
        operation: 'refresh-zoom', sampleRate: 1000, totalFrames: 20000,
        selection: [1000, 19000], cuts: [[3000, 13000]],
    });
    const seam = () => page.document.querySelector('.sl-cut-seam');
    const seamLeft = parseFloat(seam().style.left);
    AudioEditor.receive({ operation: 'refresh-zoom', timeline: { sourceRevision: 1, sourceStart: 0, sourceEnd: 30000 } });
    assert.equal(parseFloat(seam().style.left), seamLeft);
    AudioEditor.updateCursor(4000);
    tap(page.document.getElementById('sl-action-cut'));
    const draft = JSON.stringify(AudioEditor.state.suggestions);
    const [start, end] = AudioEditor.state.suggestions[0];
    assert.ok(end <= 3000 || start >= 13000);
    AudioEditor.receive({ operation: 'refresh-zoom', timeline: { sourceRevision: 2, sourceStart: 0, sourceEnd: 34000 } });
    assert.equal(JSON.stringify(AudioEditor.state.suggestions), draft);
    tap(page.document.querySelector('[data-select-cut="0"]'));
    assert.equal(JSON.stringify(AudioEditor.state.suggestions), draft);
    assert.equal(AudioEditor.state.activeSuggestion, -1);
    AudioEditor.close();
});

test('applying a draft entirely inside an existing cut creates no undo entry', () => {
    mockWaveGeometry();
    const sent = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => sent.push(JSON.parse(raw)) };
    AudioEditor.open({
        operation: 'noop-cut', sampleRate: 1000, totalFrames: 20000,
        selection: [1000, 19000], cuts: [[3000, 13000]],
    });
    tap(page.document.getElementById('sl-action-silence'));
    AudioEditor.setSilenceProposals(sent.find(command => command.action === 'silence').request, [[4000, 5000]]);
    tap(page.document.getElementById('sl-action-accept-silence'));
    assert.equal(AudioEditor.state.suggestions.length, 0);
    assert.equal(AudioEditor.state.dirty, false);
    assert.equal(page.document.getElementById('sl-action-undo').getAttribute('aria-disabled'), 'true');
    AudioEditor.close();
});

test('zoom and viewport stay fixed across Cut, Find silence, Apply, and offscreen cut selection only pans', () => {
    const sent = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => sent.push(JSON.parse(raw)) };
    mockWaveGeometry(300, 112);
    AudioEditor.open({ operation: 'zoom-stay', sampleRate: 1000, totalFrames: 20000, selection: [2000, 18000] });
    AudioEditor.receive({ operation: 'zoom-stay', ready: true, token: 1, totalFrames: 20000, sourceStart: 0, sourceEnd: 20000 });

    tap(page.document.getElementById('sl-action-zoom-in'));
    tap(page.document.getElementById('sl-action-zoom-in'));
    const widthBefore = AudioEditor.state.width;
    const viewBefore = AudioEditor.state.view;
    assert.ok(widthBefore < 10000);

    tap(page.document.getElementById('sl-action-cut'));
    assert.equal(AudioEditor.state.width, widthBefore);
    assert.equal(AudioEditor.state.view, viewBefore);
    assert.equal(AudioEditor.state.suggestions.length, 1);
    const [draftStart, draftEnd] = AudioEditor.state.suggestions[0];
    assert.ok(draftStart >= viewBefore && draftEnd <= viewBefore + widthBefore);

    tap(page.document.getElementById('sl-action-reject-silence'));
    assert.equal(AudioEditor.state.suggestions.length, 0);
    assert.equal(AudioEditor.state.width, widthBefore);

    tap(page.document.getElementById('sl-action-silence'));
    const silenceCmd = sent.filter(c => c.action === 'silence').at(-1);
    AudioEditor.setSilenceProposals(silenceCmd.request, [[3000, 4000], [15000, 16000]]);
    assert.equal(AudioEditor.state.width, widthBefore);
    assert.equal(AudioEditor.state.view, viewBefore);

    tap(page.document.getElementById('sl-action-accept-silence'));
    assert.equal(AudioEditor.state.width, widthBefore);
    assert.equal(AudioEditor.state.cuts.length, 2);

    // Selecting an offscreen cut scrolls viewport without changing zoom.
    const secondChip = page.document.querySelector('[data-select-cut="1"]');
    assert.ok(secondChip);
    tap(secondChip);
    assert.equal(AudioEditor.state.width, widthBefore);
    assert.ok(15000 >= AudioEditor.state.view && 16000 <= AudioEditor.state.view + AudioEditor.state.width);

    // Tapping an already visible cut chip keeps view fixed.
    const viewSelectedSecond = AudioEditor.state.view;
    tap(page.document.querySelector('[data-select-cut="1"]'));
    assert.equal(AudioEditor.state.width, widthBefore);
    assert.equal(AudioEditor.state.view, viewSelectedSecond);
});

test('cuts merge across gaps smaller than 0.1s on Apply and drag release while keeping larger and outside cuts separate', () => {
    const sent = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => sent.push(JSON.parse(raw)) };
    mockWaveGeometry(300, 112);
    AudioEditor.open({
        operation: 'merge-gap',
        sampleRate: 1000,
        totalFrames: 20000,
        selection: [1000, 18000],
        cuts: [[2000, 4000], [18050, 19000]],
    });
    AudioEditor.receive({ operation: 'merge-gap', ready: true, token: 1, totalFrames: 20000, sourceStart: 0, sourceEnd: 20000 });

    // Apply suggestion leaving 99ms gap (< 0.1s = 100 frames) merges inside [a, b].
    const plainCuts = () => Array.from(AudioEditor.state.cuts, c => [c[0], c[1]]);
    tap(page.document.getElementById('sl-action-silence'));
    let req = sent.filter(c => c.action === 'silence').at(-1).request;
    AudioEditor.setSilenceProposals(req, [[4099, 6000]]);
    tap(page.document.getElementById('sl-action-accept-silence'));
    assert.deepEqual(plainCuts(), [[2000, 6000], [18050, 19000]]);

    // Undo splits cleanly back to pre-Apply state.
    tap(page.document.getElementById('sl-action-undo'));
    assert.deepEqual(plainCuts(), [[2000, 4000], [18050, 19000]]);

    // Re-apply and add a cut 100ms away (= 0.1s): kept separate.
    tap(page.document.getElementById('sl-action-silence'));
    req = sent.filter(c => c.action === 'silence').at(-1).request;
    AudioEditor.setSilenceProposals(req, [[4099, 6000]]);
    tap(page.document.getElementById('sl-action-accept-silence'));

    tap(page.document.getElementById('sl-action-silence'));
    req = sent.filter(c => c.action === 'silence').at(-1).request;
    AudioEditor.setSilenceProposals(req, [[6100, 8000]]);
    tap(page.document.getElementById('sl-action-accept-silence'));
    assert.deepEqual(plainCuts(), [[2000, 6000], [6100, 8000], [18050, 19000]]);

    // Zoom in and select cut 1 ([6100, 8000]), then drag its start edge slightly left (< 0.1s gap -> merges on release).
    tap(page.document.getElementById('sl-action-zoom-in'));
    tap(page.document.getElementById('sl-action-zoom-in'));
    tap(page.document.getElementById('sl-action-zoom-in'));
    tap(page.document.querySelector('[data-select-cut="1"]'));
    const leftEdge = page.document.querySelector('#sl-cut-handles .sl-cut-edge');
    assert.ok(leftEdge);
    const xStart = parseFloat(leftEdge.style.left) / 100 * 300;
    const xTarget = xStart - 2;
    dispatchPointer(leftEdge, 'pointerdown', xStart, 1);
    dispatchPointer(leftEdge, 'pointermove', xTarget, 1);
    dispatchPointer(leftEdge, 'pointerup', xTarget, 1);
    assert.equal(AudioEditor.state.cuts.length, 2);
    assert.deepEqual(plainCuts(), [[2000, 8000], [18050, 19000]]);
});

test('short cuts at either trim boundary collapse alongside interior cuts', () => {
    mockWaveGeometry();
    AudioEditor.open({
        operation: 'boundary-seams', sampleRate: 1000, totalFrames: 20000,
        selection: [1000, 19000], cuts: [[0, 2500], [4500, 4650], [17500, 20000]],
    });
    const seams = [...page.document.querySelectorAll('.sl-cut-seam')];
    assert.deepEqual(seams.map(seam => seam.dataset.editCut), ['0', '1', '2']);
    assert.ok(parseFloat(seams[1].style.width) < 150 / 20000 * 300);
    AudioEditor.close();
});

test('all exclusions collapse into interactive seams, expand on tap, and map playhead and segments accurately', async () => {
    const sent = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => sent.push(JSON.parse(raw)) };
    const { wave } = mockWaveGeometry(300, 112);
    AudioEditor.open({
        operation: 'seam-ui',
        sampleRate: 1000,
        totalFrames: 20000,
        selection: [1000, 19000],
        cuts: [[4000, 10000], [13000, 15000]],
    });
    AudioEditor.receive({ operation: 'seam-ui', ready: true, token: 1, totalFrames: 20000, sourceStart: 0, sourceEnd: 20000 });
    await new Promise(r => setTimeout(r, 30));

    const getSeams = () => [...page.document.querySelectorAll('#sl-cut-seams .sl-cut-seam')];
    const seams = getSeams();
    assert.deepEqual(seams.map(seam => seam.dataset.editCut), ['0', '1']);
    assert.ok(parseFloat(seams[1].style.width) < parseFloat(seams[0].style.width));

    // Collapsed waveform request includes active sub-segments skipping [4000, 10000].
    const waveCmd = sent.filter(c => c.action === 'waveform').at(-1);
    assert.ok(waveCmd);
    assert.ok(Array.isArray(waveCmd.segments) && waveCmd.segments.length >= 2);
    for (const seg of waveCmd.segments) {
        assert.ok([[4000, 10000], [13000, 15000]].every(([start, end]) => seg[1] <= start || seg[0] >= end));
    }
    AudioEditor.receive({
        operation: 'seam-ui',
        waveform: {
            request: waveCmd.request,
            sourceRevision: 0,
            range: waveCmd.range,
            peaks: [],
            segments: [
                { range: waveCmd.segments[0], peaks: [0.2, 0.9] },
                { range: waveCmd.segments[1], peaks: [0.4, 0.8] },
            ],
        },
    });
    assert.ok(AudioEditor.state.detailSummary !== null);
    assert.ok(Array.isArray(AudioEditor.state.detailSummary.segments) && AudioEditor.state.detailSummary.segments.length === 2);
    assert.ok(wave.querySelectorAll('rect, line, path').length > 0);
    // Overview viewport and right-time reflect compressed active span.
    const overviewVpResult = page.document.querySelector('#sl-overview-viewport');
    assert.ok(overviewVpResult);
    const rightTimeResult = page.document.getElementById('sl-right-time').textContent;
    assert.ok(rightTimeResult.startsWith('+'));

    // Playhead positions accurately to left vs right of seam.
    const playhead = page.document.getElementById('sl-playhead');
    AudioEditor.updateCursor(2500);
    const leftPlayheadPx = Number(playhead.value);
    AudioEditor.updateCursor(11500);
    const rightPlayheadPx = Number(playhead.value);
    const seamLeftPx = parseFloat(seams[0].style.left);
    assert.ok(leftPlayheadPx < seamLeftPx);
    assert.ok(rightPlayheadPx > seamLeftPx + 20);

    // Clicking waveform right of seam seeks into post-seam frame (> 10000).
    dispatchPointer(wave, 'pointerdown', seamLeftPx + 45, 1);
    dispatchPointer(wave, 'pointerup', seamLeftPx + 45, 1);
    assert.ok(AudioEditor.state.cursor > 10000);

    // Switching to Original linearizes and removes seams, switching back restores seam.
    tap(page.document.getElementById('sl-mode-original'));
    assert.equal(AudioEditor.state.mode, 'original');
    assert.equal(page.document.querySelectorAll('#sl-cut-seams .sl-cut-seam').length, 0);
    tap(page.document.getElementById('sl-mode-result'));
    assert.equal(AudioEditor.state.mode, 'result');
    assert.deepEqual(getSeams().map(seam => seam.dataset.editCut), ['0', '1']);

    // A real press and release keep the seam button attached until the click.
    const seamEl = page.document.querySelector('#sl-cut-seams .sl-cut-seam');
    dispatchPointer(seamEl, 'pointerdown', seamLeftPx + 5);
    dispatchPointer(seamEl, 'pointerup', seamLeftPx + 5);
    assert.equal(seamEl.isConnected, true);
    tap(seamEl);
    assert.equal(AudioEditor.state.activeCut, 0);
    assert.equal(page.document.getElementById('sl-suggestions').hidden, false);
    assert.deepEqual(getSeams().map(seam => seam.dataset.editCut), ['1']);

    tap(page.document.getElementById('sl-action-accept-silence'));
    assert.equal(AudioEditor.state.activeCut, -1);
    assert.deepEqual(getSeams().map(seam => seam.dataset.editCut), ['0', '1']);

    // Switching Result <-> Original anchors midpoint/cursor and restores full zoomed-out span without shrinking width.
    AudioEditor.open({
        operation: 'seam-fullspan',
        sampleRate: 1000,
        totalFrames: 20000,
        selection: [1000, 19000],
        cuts: [[3000, 13000]],
    });
    AudioEditor.receive({ operation: 'seam-fullspan', ready: true, token: 1, totalFrames: 20000, sourceStart: 0, sourceEnd: 20000 });
    assert.equal(AudioEditor.state.width, 20000);
    tap(page.document.getElementById('sl-mode-original'));
    assert.equal(AudioEditor.state.width, 20000);
    tap(page.document.getElementById('sl-mode-result'));
    assert.equal(AudioEditor.state.width, 20000);
    // Expanding a seam preserves the previous effective zoom.
    tap(page.document.querySelector('#sl-cut-seams .sl-cut-seam'));
    assert.ok(Math.abs(AudioEditor.state.width - 10000 * 300 / (300 - 26)) < 1);
    assert.equal(AudioEditor.state.activeCut, 0);
});

test('two-finger pinch anchors frame at midpoint, enforces 1s floor, and cancels active handle drag without dirtying', () => {
    const sent = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => sent.push(JSON.parse(raw)) };
    const { waveWrap } = mockWaveGeometry(300, 112);
    AudioEditor.open({ operation: 'pinch-ux', sampleRate: 1000, totalFrames: 20000, selection: [2000, 18000] });
    AudioEditor.receive({ operation: 'pinch-ux', ready: true, token: 1, totalFrames: 20000, sourceStart: 0, sourceEnd: 20000 });

    const viewBefore = AudioEditor.state.view;
    const widthBefore = AudioEditor.state.width;
    const midRatio = 0.5; // 150px / 300px
    const anchorFrame = viewBefore + widthBefore * midRatio;

    // 1) Touch pinch: spread 100..200 -> 50..250 doubles scale -> width halves around midpoint.
    const startEv = dispatchTouch(waveWrap, 'touchstart', [{ id: 1, x: 100 }, { id: 2, x: 200 }]);
    assert.equal(startEv.defaultPrevented, true);
    assert.equal(waveWrap.style.touchAction, 'none');
    const moveEv = dispatchTouch(waveWrap, 'touchmove', [{ id: 1, x: 50 }, { id: 2, x: 250 }]);
    assert.equal(moveEv.defaultPrevented, true);
    assert.ok(Math.abs(AudioEditor.state.width - widthBefore / 2) <= 2);
    const frameAtMidAfter = AudioEditor.state.view + AudioEditor.state.width * midRatio;
    assert.ok(Math.abs(frameAtMidAfter - anchorFrame) <= 2);

    // Spread hugely: clamps at 1s floor (1000 frames).
    dispatchTouch(waveWrap, 'touchmove', [{ id: 1, x: -5000 }, { id: 2, x: 5300 }]);
    assert.equal(AudioEditor.state.width, 1000);
    dispatchTouch(waveWrap, 'touchend', []);
    assert.notEqual(waveWrap.style.touchAction, 'none');

    // Zoom out before boundary-drag + pinch cancellation check so pinch-in/-out can change width.
    tap(page.document.getElementById('sl-action-zoom-out'));
    tap(page.document.getElementById('sl-action-zoom-out'));

    // 2) Active #sl-start boundary drag is cancelled cleanly when a 2nd finger lands.
    const initialA = AudioEditor.state.a;
    const undoBtn = page.document.getElementById('sl-action-undo');
    assert.equal(undoBtn.getAttribute('aria-disabled'), 'true');
    assert.equal(AudioEditor.state.dirty, false);

    const startHandle = page.document.getElementById('sl-start');
    const aPx = (initialA - AudioEditor.state.view) / AudioEditor.state.width * 300;
    dispatchPointer(startHandle, 'pointerdown', aPx, 1);
    const sentBeforeDrag = sent.length;
    dispatchPointer(startHandle, 'pointermove', aPx + 60, 1);
    assert.ok(AudioEditor.state.a > initialA);

    // 2nd finger lands on waveWrap -> drag rolls back immediately without undo or dirty state.
    dispatchPointer(waveWrap, 'pointerdown', 240, 2);
    assert.equal(AudioEditor.state.a, initialA);
    assert.equal(AudioEditor.state.dirty, false);
    assert.equal(undoBtn.getAttribute('aria-disabled'), 'true');
    assert.equal(sent.slice(sentBeforeDrag).some(command => command.action === 'edit'), false);

    // Subsequent pointer pinch changes zoom while #sl-start remains rolled back.
    const widthAtCancel = AudioEditor.state.width;
    dispatchPointer(waveWrap, 'pointermove', aPx + 90, 1);
    dispatchPointer(waveWrap, 'pointermove', 170, 2);
    assert.notEqual(AudioEditor.state.width, widthAtCancel);
    assert.equal(AudioEditor.state.a, initialA);
    dispatchPointer(waveWrap, 'pointerup', aPx + 90, 1);
    dispatchPointer(waveWrap, 'pointerup', 170, 2);

    // 3) Active suggestion draft edge drag is also cancelled cleanly when a 2nd finger touches down.
    tap(page.document.getElementById('sl-action-cut'));
    const draftBefore = [...AudioEditor.state.suggestions[0]];
    const draftLeftEdge = page.document.querySelector('#sl-cut-handles .sl-cut-edge');
    const edgePx = parseFloat(draftLeftEdge.style.left) / 100 * 300;
    dispatchPointer(draftLeftEdge, 'pointerdown', edgePx, 3);
    dispatchPointer(draftLeftEdge, 'pointermove', edgePx - 25, 3);
    assert.notEqual(AudioEditor.state.suggestions[0][0], draftBefore[0]);
    dispatchTouch(waveWrap, 'touchstart', [{ id: 3, x: edgePx - 25 }, { id: 4, x: 250 }]);
    assert.equal(AudioEditor.state.suggestions[0][0], draftBefore[0]);
    dispatchTouch(waveWrap, 'touchend', []);

    // 4) Active #sl-playhead drag during playback rolls back AND sends seek back to cursorBefore on 2nd finger.
    tap(page.document.getElementById('sl-action-reject-silence'));
    AudioEditor.updateCursor(AudioEditor.state.a + 100);
    tap(page.document.getElementById('sl-action-play'));
    assert.equal(AudioEditor.state.playing, true);
    const cursorBefore = AudioEditor.state.cursor;
    const playhead = page.document.getElementById('sl-playhead');
    const curPx = Number(playhead.value);
    const seeksBefore = sent.filter(c => c.action === 'seek').length;
    dispatchPointer(playhead, 'pointerdown', curPx, 5);
    playhead.value = String(curPx + 45);
    playhead.dispatchEvent(new page.window.Event('input', { bubbles: true }));
    assert.ok(AudioEditor.state.cursor > cursorBefore);
    dispatchTouch(waveWrap, 'touchstart', [{ id: 5, x: curPx + 45 }, { id: 6, x: 260 }]);
    assert.equal(AudioEditor.state.cursor, cursorBefore);
    const seekAfterPinch = sent.filter(c => c.action === 'seek').at(-1);
    assert.ok(sent.filter(c => c.action === 'seek').length > seeksBefore + 1);
    assert.equal(seekAfterPinch.cursor, Math.round(cursorBefore));
    dispatchTouch(waveWrap, 'touchend', []);

    // 5) Fingers starting closer than 24px (e.g. 12px apart) do not jump zoom outward on touchmove.
    const widthStable = AudioEditor.state.width;
    dispatchPointer(waveWrap, 'pointerdown', 140, 7);
    dispatchTouch(waveWrap, 'touchstart', [{ id: 7, x: 140 }, { id: 8, x: 152 }]);
    dispatchTouch(waveWrap, 'touchmove', [{ id: 7, x: 140 }, { id: 8, x: 152 }]);
    assert.equal(AudioEditor.state.width, widthStable);
    dispatchTouch(waveWrap, 'touchend', []);

    // 6) Stale touch IDs cleared on touchend keep 1-finger tap-to-seek working cleanly.
    const wave = page.document.getElementById('sl-wave');
    const cursorPreSeek = AudioEditor.state.cursor;
    dispatchPointer(wave, 'pointerdown', 240, 9);
    dispatchPointer(wave, 'pointerup', 240, 9);
    assert.notEqual(AudioEditor.state.cursor, cursorPreSeek);
});

test('fractional left-edge cut drag preserves activeCut, mixed drafts show cut label, and >32 seams fall back safely', async () => {
    const sent = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => sent.push(JSON.parse(raw)) };
    const { wave, waveWrap } = mockWaveGeometry(300, 112);

    // 1) Fractional left-edge drag where Math.round(c[0]) > c[0] keeps activeCut & activeSuggestion selected.
    AudioEditor.open({
        operation: 'frac-cut',
        sampleRate: 1000,
        totalFrames: 20000,
        selection: [1000, 19000],
        cuts: [[5000, 6500]],
    });
    AudioEditor.receive({ operation: 'frac-cut', ready: true, token: 1, totalFrames: 20000, sourceStart: 0, sourceEnd: 20000 });
    tap(page.document.querySelector('[data-select-cut="0"]'));
    const leftEdge = page.document.querySelector('#sl-cut-handles .sl-cut-edge');
    // Force fractional pointer position landing at ~xxxx.7 (Math.round(c[0]) > c[0]).
    dispatchPointer(leftEdge, 'pointerdown', 75, 1);
    dispatchPointer(leftEdge, 'pointermove', 71.2, 1);
    dispatchPointer(leftEdge, 'pointerup', 71.2, 1);
    assert.equal(AudioEditor.state.activeCut, 0);

    // 2) Cut + Dismiss preserves initialSequence; mixing Find silence + Cut shows Cut ranges label.
    const seqBeforeCut = AudioEditor.state.initialSequence;
    tap(page.document.getElementById('sl-action-cut'));
    assert.equal(AudioEditor.state.initialSequence, seqBeforeCut);
    assert.ok(page.document.getElementById('sl-suggestion-label').textContent.includes('Cut ranges'));
    tap(page.document.getElementById('sl-action-reject-silence'));
    assert.equal(AudioEditor.state.initialSequence, seqBeforeCut);

    tap(page.document.getElementById('sl-action-silence'));
    const sReq = sent.filter(c => c.action === 'silence').at(-1).request;
    AudioEditor.setSilenceProposals(sReq, [[2000, 2600]]);
    assert.ok(page.document.getElementById('sl-suggestion-label').textContent.includes('Found'));
    tap(page.document.getElementById('sl-action-cut'));
    assert.ok(page.document.getElementById('sl-suggestion-label').textContent.includes('Cut ranges'));

    // Dragging an off-seam press off waveWrap cancels cleanly on window pointercancel without breaking 1-finger tap-to-seek.
    const cursorBeforeCancel = AudioEditor.state.cursor;
    dispatchPointer(wave, 'pointerdown', 100, 11);
    dispatchPointer(page.window, 'pointercancel', 100, 11);
    dispatchPointer(wave, 'pointerdown', 210, 12);
    dispatchPointer(wave, 'pointerup', 210, 12);
    assert.notEqual(AudioEditor.state.cursor, cursorBeforeCancel);

    // 3) > 32 active segments (> 31 collapsed seams) falls back cleanly to omitting `segments` in waveform command.
    const manyCuts = [];
    for (let i = 0; i < 33; i++) {
        const s = 1000 + i * 3000;
        manyCuts.push([s, s + 2500]);
    }
    sent.length = 0;
    AudioEditor.open({
        operation: 'many-seams',
        sampleRate: 1000,
        totalFrames: 105000,
        selection: [500, 104500],
        cuts: manyCuts,
    });
    AudioEditor.receive({ operation: 'many-seams', ready: true, token: 1, totalFrames: 105000, sourceStart: 0, sourceEnd: 105000 });
    await new Promise(r => setTimeout(r, 30));
    const manyWaveCmd = sent.filter(c => c.action === 'waveform').at(-1);
    assert.ok(manyWaveCmd);
    assert.equal(manyWaveCmd.segments, undefined);
});

test('dragging end handle across arbitrary pixel offsets always replays from start after playback finishes', () => {
    const sent = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => sent.push(JSON.parse(raw)) };
    const sr = 48000;
    AudioEditor.open({
        operation: 'frac-replay',
        sampleRate: sr,
        totalFrames: sr * 20,
        selection: [sr * 4, sr * 12],
    });
    const wave = page.document.getElementById('sl-wave');
    const endHandle = page.document.getElementById('sl-end');
    const playBtn = page.document.getElementById('sl-action-play');
    Object.defineProperty(wave, 'clientWidth', { value: 333, configurable: true });
    wave.getBoundingClientRect = () => ({ left: 0, width: 333, top: 0, height: 94, right: 333, bottom: 94 });
    AudioEditor.state.view = 0;
    AudioEditor.state.width = sr * 10;

    // Drag #sl-end across 40 non-divisible pixel positions, simulating playback completion + replay at each.
    for (let x = 180; x < 220; x++) {
        sent.length = 0;
        const evDown = new page.window.MouseEvent('pointerdown', { bubbles: true, clientX: 250 });
        Object.defineProperty(evDown, 'pointerId', { value: x });
        const evMove = new page.window.MouseEvent('pointermove', { bubbles: true, clientX: x });
        Object.defineProperty(evMove, 'pointerId', { value: x });
        const evUp = new page.window.MouseEvent('pointerup', { bubbles: true, clientX: x });
        Object.defineProperty(evUp, 'pointerId', { value: x });
        endHandle.dispatchEvent(evDown);
        endHandle.dispatchEvent(evMove);
        endHandle.dispatchEvent(evUp);

        assert.equal(Number.isInteger(AudioEditor.state.b), true, `Expected integer state.b at x=${x}, got ${AudioEditor.state.b}`);
        // Simulate playback reaching endExclusive (rounded integer from native) and completing.
        AudioEditor.receive({ operation: 'frac-replay', cursor: AudioEditor.state.b, playing: false });
        // Clicking Play must reset cursor to selection start and emit a playable range (cursor < selection[1]).
        tap(playBtn);
        const playCmd = sent.filter(c => c.action === 'play').at(-1);
        assert.ok(playCmd, `Expected play command at x=${x}`);
        assert.equal(playCmd.cursor, playCmd.selection[0], `Expected replay from start at x=${x}`);
        assert.ok(playCmd.cursor < playCmd.selection[1]);
        // Reset playing state for next iteration
        AudioEditor.receive({ operation: 'frac-replay', playing: false });
    }
    AudioEditor.close();
});

test('play button resets to start when cursor is inside a trailing cut in Result mode and edit clears playing state', () => {
    const sent = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => sent.push(JSON.parse(raw)) };
    AudioEditor.open({
        operation: 'trailing-cut-play',
        sampleRate: 1000,
        totalFrames: 10000,
        selection: [1000, 5000],
        cuts: [[4000, 5000]],
    });
    const playBtn = page.document.getElementById('sl-action-play');
    // Cursor sits inside the trailing cut [4000, 5000)
    AudioEditor.state.cursor = 4200;
    tap(playBtn);
    const playCmd = sent.filter(c => c.action === 'play').at(-1);
    assert.ok(playCmd);
    assert.equal(playCmd.cursor, 1000);
    assert.equal(AudioEditor.state.playing, true);

    // Committing an edit clears playing optimistically so Play button immediately reflects Listen
    const startHandle = page.document.getElementById('sl-start');
    startHandle.dispatchEvent(new page.window.KeyboardEvent('keydown', { key: 'ArrowRight', bubbles: true }));
    assert.equal(AudioEditor.state.playing, false);
    assert.equal(page.document.getElementById('sl-play-label').textContent, 'Listen');
    AudioEditor.close();
});

test('playhead pointerup delivered to window clears activeHandleDrag so auto-preview and pinch keep working', async () => {
    const sent = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => sent.push(JSON.parse(raw)) };
    const sr = 48000;
    AudioEditor.open({
        operation: 'playhead-window-up',
        sampleRate: sr,
        totalFrames: sr * 20,
        selection: [sr * 2, sr * 10],
        fineControlsOpen: true,
    });
    const playhead = page.document.getElementById('sl-playhead');
    const evDown = new page.window.MouseEvent('pointerdown', { bubbles: true, clientX: 50 });
    Object.defineProperty(evDown, 'pointerId', { value: 42 });
    playhead.dispatchEvent(evDown);
    // Finger lifts outside the 22px thumb -> pointerup only hits window
    const evUp = new page.window.MouseEvent('pointerup', { bubbles: true, clientX: 90 });
    Object.defineProperty(evUp, 'pointerId', { value: 42 });
    page.window.dispatchEvent(evUp);

    // Enable auto-preview and nudge start: if activeHandleDrag had leaked, auto-preview would never fire
    tap(page.document.getElementById('sl-action-auto-preview'));
    tap(page.document.getElementById('sl-nudge-start-later'));
    await new Promise(r => setTimeout(r, 280));
    assert.equal(sent.filter(c => c.action === 'play').length, 1);
    AudioEditor.close();
});

test('panning within overscanned detail waveform reuses cached peaks and keeps world-anchored bars stable', async () => {
    const sent = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => sent.push(JSON.parse(raw)) };
    mockWaveGeometry();
    AudioEditor.open({
        operation: 'pan-stable',
        sampleRate: 1000,
        sourceRevision: 1,
        totalFrames: 120000,
        selection: [20000, 60000],
    });
    // Zoom in so viewport is narrower than full source and overscan applies.
    tap(page.document.getElementById('sl-action-zoom-in'));
    tap(page.document.getElementById('sl-action-zoom-in'));
    await new Promise(resolve => page.window.requestAnimationFrame(resolve));
    const req = sent.filter(c => c.action === 'waveform').at(-1);
    assert.ok(req);
    assert.ok(req.range[0] <= AudioEditor.state.view);
    const peaks = Array.from({ length: req.buckets }, (_, i) => (i % 7 === 0 ? 0.9 : 0.1));
    AudioEditor.receive({
        operation: 'pan-stable',
        waveform: { request: req.request, sourceRevision: 1, range: req.range, peaks },
    });
    const requestsBeforePan = sent.filter(c => c.action === 'waveform').length;
    // Small pan inside overscan range should not trigger another native waveform request.
    AudioEditor.state.view += 1000;
    AudioEditor.receive({ operation: 'pan-stable', status: { newFrames: 0 } });
    await new Promise(resolve => page.window.requestAnimationFrame(resolve));
    assert.equal(sent.filter(c => c.action === 'waveform').length, requestsBeforePan);
    AudioEditor.close();
});

test('cursor-only playback updates move only #sl-wave-cursor and #sl-playhead without rebuilding #sl-wave or requesting waveforms', async () => {
    const sent = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => sent.push(JSON.parse(raw)) };
    mockWaveGeometry();
    AudioEditor.open({
        operation: 'cursor-fast',
        sampleRate: 1000,
        sourceRevision: 1,
        totalFrames: 120000,
        selection: [20000, 60000],
        overviewSummary: Array.from({ length: 100 }, () => 0.5),
    });
    tap(page.document.getElementById('sl-action-zoom-in'));
    await new Promise(resolve => page.window.requestAnimationFrame(resolve));
    const wave = page.document.getElementById('sl-wave');
    const firstChildBefore = wave.firstElementChild;
    const cursorLineBefore = wave.querySelector('#sl-wave-cursor');
    const playhead = page.document.getElementById('sl-playhead');
    assert.ok(firstChildBefore);
    assert.ok(cursorLineBefore);
    const x1Before = cursorLineBefore.getAttribute('x1');
    const waveformsBefore = sent.filter(c => c.action === 'waveform').length;

    // Cursor tick inside visible range updates only the cursor line and playhead.
    const visibleFrame = Math.round(AudioEditor.state.view + AudioEditor.state.width * 0.6);
    AudioEditor.receive({ operation: 'cursor-fast', previewSequence: AudioEditor.state.previewSequence, cursor: visibleFrame });
    assert.equal(wave.firstElementChild, firstChildBefore);
    assert.equal(wave.querySelector('#sl-wave-cursor'), cursorLineBefore);
    assert.notEqual(cursorLineBefore.getAttribute('x1'), x1Before);
    assert.equal(cursorLineBefore.getAttribute('x1'), cursorLineBefore.getAttribute('x2'));
    assert.equal(cursorLineBefore.getAttribute('visibility'), null);
    assert.equal(playhead.hidden, false);

    // Out-of-view cursor tick hides both cursor line and playhead without rebuilding #sl-wave.
    AudioEditor.receive({ operation: 'cursor-fast', previewSequence: AudioEditor.state.previewSequence, cursor: 119000 });
    assert.equal(wave.firstElementChild, firstChildBefore);
    assert.equal(wave.querySelector('#sl-wave-cursor'), cursorLineBefore);
    assert.equal(cursorLineBefore.getAttribute('visibility'), 'hidden');
    assert.equal(playhead.hidden, true);
    await new Promise(resolve => page.window.requestAnimationFrame(resolve));
    assert.equal(sent.filter(c => c.action === 'waveform').length, waveformsBefore);
    AudioEditor.close();
});

test('zooming updates only #sl-overview-viewport without rebuilding #sl-overview bars or #sl-cuts DOM', () => {
    mockWaveGeometry();
    AudioEditor.open({
        operation: 'overview-fast',
        sampleRate: 1000,
        sourceRevision: 1,
        totalFrames: 120000,
        selection: [20000, 80000],
        cuts: [[35000, 45000]],
        overviewSummary: Array.from({ length: 100 }, () => 0.4),
    });
    const overview = page.document.getElementById('sl-overview');
    const cuts = page.document.getElementById('sl-cuts');
    const firstOverviewBar = overview.firstElementChild;
    const viewportRect = overview.querySelector('#sl-overview-viewport');
    const firstCutChip = cuts.firstElementChild;
    assert.ok(firstOverviewBar);
    assert.ok(viewportRect);
    assert.ok(firstCutChip);
    const widthBefore = parseFloat(viewportRect.getAttribute('width'));

    tap(page.document.getElementById('sl-action-zoom-in'));
    assert.equal(overview.firstElementChild, firstOverviewBar);
    assert.equal(overview.querySelector('#sl-overview-viewport'), viewportRect);
    assert.ok(parseFloat(viewportRect.getAttribute('width')) < widthBefore);
    assert.equal(cuts.firstElementChild, firstCutChip);
    AudioEditor.close();
});

test('superseded waveform response still applies overview for matching sourceRevision without clobbering detail', async () => {
    const commands = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => commands.push(JSON.parse(raw)) };
    AudioEditor.open({
        operation: 'overview-supersede',
        sourceRevision: 3,
        totalFrames: 4800000,
        selection: [200000, 400000],
    });
    await new Promise(resolve => page.window.requestAnimationFrame(resolve));
    const first = commands.find(c => c.action === 'waveform');
    assert.ok(first);
    // Zoom in so waveformRequest advances before the first response arrives.
    tap(page.document.getElementById('sl-action-zoom-in'));
    await new Promise(resolve => page.window.requestAnimationFrame(resolve));
    const latest = commands.filter(c => c.action === 'waveform').at(-1);
    assert.notEqual(latest.request, first.request);

    // First response arrives with overview; detail must be ignored as stale, but overview must be kept.
    AudioEditor.receive({
        operation: 'overview-supersede',
        waveform: { request: first.request, sourceRevision: 3, range: first.range, peaks: [1, 1], overview: [0.2, 0.8] },
    });
    assert.equal(AudioEditor.state.detailSummary, null);
    assert.deepEqual(Array.from(AudioEditor.state.overviewSummary), [0.2, 0.8]);

    // Second response arrives without overview (same sourceRevision); overview remains populated.
    AudioEditor.receive({
        operation: 'overview-supersede',
        waveform: { request: latest.request, sourceRevision: 3, range: latest.range, peaks: [0.3, 0.6] },
    });
    assert.deepEqual(Array.from(AudioEditor.state.detailSummary.peaks), [0.3, 0.6]);
    assert.deepEqual(Array.from(AudioEditor.state.overviewSummary), [0.2, 0.8]);
    AudioEditor.close();
});

test('syncStatusLineWrap skips redundant layout reads when status text and width are unchanged', () => {
    const line = page.document.querySelector('.sl-status-line');
    const label = page.document.getElementById('sl-record-label');
    const total = page.document.getElementById('sl-total-wrap');
    let lineWidth = 320;
    let totalTop = 10;
    let offsetTopReads = 0;
    Object.defineProperty(line, 'clientWidth', { configurable: true, get: () => lineWidth });
    Object.defineProperty(label, 'offsetHeight', { configurable: true, get: () => 18 });
    Object.defineProperty(label, 'offsetTop', { configurable: true, get: () => 10 });
    Object.defineProperty(total, 'offsetHeight', { configurable: true, get: () => 18 });
    Object.defineProperty(total, 'offsetTop', { configurable: true, get: () => { offsetTopReads++; return totalTop; } });

    AudioEditor.open({
        operation: 'wrap-cache',
        sampleRate: 1000,
        totalFrames: 120000,
        selection: [20000, 80000],
        recording: true,
    });
    assert.equal(offsetTopReads, 1);
    assert.equal(line.classList.contains('sl-status-wrapped'), false);

    // Zooming triggers render() with unchanged status text and width -> zero extra wrap measurements.
    tap(page.document.getElementById('sl-action-zoom-in'));
    tap(page.document.getElementById('sl-action-zoom-out'));
    assert.equal(offsetTopReads, 1);

    // Changing container width invalidates the wrap cache and re-measures once.
    lineWidth = 180;
    totalTop = 32;
    tap(page.document.getElementById('sl-action-zoom-in'));
    assert.equal(offsetTopReads, 2);
    assert.equal(line.classList.contains('sl-status-wrapped'), true);
    AudioEditor.close();
});
