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
    tap(page.document.getElementById('sl-action-play'));
    const play = commands.find(c => c.action === 'play');
    assert.equal(play.operation, 'b');
    assert.equal(play.sourceRevision, 3);
    assert.ok(play.exclusions.length > 0);
    AudioEditor.receive({ operation: 'a', closed: true, cursor: 123, phase: 'failed' });
    assert.equal(AudioEditor.state.isOpen, true);
    assert.notEqual(AudioEditor.state.cursor, 123);
});

test('refresh appends available source while keeping selection, cuts and viewport fixed', () => {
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

test('cutting creates new exclusion interval and undo restores previous state', () => {
    AudioEditor.open({
        sampleRate: 48000,
        totalFrames: 480000,
        selection: [100000, 200000],
    });

    assert.equal(AudioEditor.state.cuts.length, 0);
    assert.equal(AudioEditor.state.dirty, false);

    tap(page.document.getElementById('sl-action-cut'));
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

test('a manual edit rejects its pending silence response and preserves the cuts', () => {
    const commands = [];
    page.window.ScreenlateBridge = { onAudioEditorCommand: raw => commands.push(JSON.parse(raw)) };
    AudioEditor.open({ operation: 'stale-edit', sampleRate: 48000, totalFrames: 480000,
        sourceRevision: 1, selection: [100000, 300000], cuts: [[100000, 105000]] });
    tap(page.document.getElementById('sl-action-silence'));
    const request = commands.find(c => c.action === 'silence').request;

    tap(page.document.getElementById('sl-action-cut'));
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
    tap(page.document.getElementById('sl-action-cut')); // Make dirty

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

test('localized cut aria-labels apply, labels escape HTML, and zoom buttons sit in controls row', () => {
    const zoomOut = page.document.getElementById('sl-action-zoom-out');
    assert.ok(zoomOut.closest('.sl-controls-row'));
    assert.equal(zoomOut.closest('#sl-tools'), null);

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

test('custom draggable scrollbar and scroll hint track overflow and scroll position', () => {
    AudioEditor.open({ operation: 'scrollbar', totalFrames: 480000, selection: [100000, 300000] });
    const content = page.document.getElementById('sl-editor-content');
    const scrollbar = page.document.getElementById('sl-scrollbar');
    const thumb = page.document.getElementById('sl-scrollbar-thumb');
    const hint = page.document.getElementById('sl-scroll-hint');

    let scrollTop = 0;
    Object.defineProperty(content, 'clientHeight', { configurable: true, get: () => 200 });
    Object.defineProperty(content, 'scrollHeight', { configurable: true, get: () => 400 });
    Object.defineProperty(content, 'scrollTop', { configurable: true, get: () => scrollTop, set: v => { scrollTop = v; } });
    Object.defineProperty(scrollbar, 'clientHeight', { configurable: true, get: () => 192 });
    scrollbar.getBoundingClientRect = () => ({ top: 0, height: 192 });
    thumb.getBoundingClientRect = () => ({ top: 0, height: 96 });
    scrollbar.setPointerCapture = () => {};

    page.window.dispatchEvent(new page.window.Event('resize'));
    assert.equal(scrollbar.hidden, false);
    assert.equal(hint.hidden, false);
    assert.equal(thumb.style.height, '96px');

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
    const lastChild = [...content.children].at(-1);
    lastChild.getBoundingClientRect = () => ({ width: 300, height: 30, top: 310, bottom: 340 });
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

        // Host bounds switch classes deterministically by maxHeight, tag fit with generation, and undo sits left-aligned without sl-push
        const undoBtn = page.document.getElementById('sl-action-undo');
        assert.equal(undoBtn.classList.contains('sl-push'), false);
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
    assert.equal(lengthLabel.textContent, '0:10');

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
    assert.equal(lengthLabel.textContent, '0:05');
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
    assert.equal(page.document.getElementById('sl-length-label').textContent, '0:10');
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
    assert.equal(sent.at(-1).action, 'seek');
    assert.equal(sent.at(-1).speed, 1.5);
    assert.equal(sent.at(-1).mode, 'result');

    // Switch to Original while playing -> selecting 0.75 sends 'speed' (not 'seek'), keeping Original at 1x
    tap(page.document.getElementById('sl-mode-original'));
    tap(speedBtn);
    tap(menu.querySelector('[data-speed="0.75"]'));
    assert.equal(sent.at(-1).action, 'speed');
    assert.equal(sent.at(-1).speed, 0.75);
    assert.equal(sent.at(-1).mode, 'original');
    assert.equal(page.document.getElementById('sl-length-label').textContent, '0:13');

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
