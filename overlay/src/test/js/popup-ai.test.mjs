import assert from 'node:assert/strict';
import { beforeEach, test } from 'node:test';
import { popupPage } from '../../../../scripts/page-tests/harness.mjs';

const labels = {
    close: 'Close',
    copy: 'Copy',
    copyTranslation: 'Copy translation',
    translate: 'Translate',
    translating: 'Translating…',
    ai: 'AI',
    aiRegenerate: 'Regenerate',
    aiLoading: 'Generating…',
    aiCancel: 'Cancel',
    aiCancelNote: 'Stopping here only cancels locally; the provider may still charge for tokens already generated.',
    aiTruncated: 'Output was truncated at max token limit',
    aiExpand: 'Expand',
    aiCollapse: 'Collapse',
};

function makeState(extra = {}) {
    return {
        theme: 'light',
        source: { text: '猫が好き', matched: 1 },
        sentence: '猫が好き。',
        results: [
            {
                matched: '猫',
                term: {
                    expression: '猫',
                    reading: 'ねこ',
                    glossaries: [{ dictionary: 'Dict', content: JSON.stringify(['cat']) }],
                },
            },
        ],
        labels,
        ...extra,
    };
}

let page;
let Popup;
let doc;

beforeEach(() => {
    page = popupPage();
    Popup = page.global('Popup');
    doc = page.document;
});

test('AI button stays hidden when scenario list is empty and shows when scenarios exist', () => {
    Popup.render(makeState());
    const btn = doc.getElementById('ai-action');
    assert.equal(btn.hidden, true);

    Popup.setAiScenarios([{ id: 's1', title: 'Word in context' }]);
    assert.equal(btn.hidden, false);

    Popup.setAiScenarios([]);
    assert.equal(btn.hidden, true);
});

test('AI menu renders wrapped titles and scroll container, and picking a scenario runs it', () => {
    Popup.render(makeState());
    const longTitle = 'A very long custom scenario title that must wrap cleanly across multiple lines without clipping';
    Popup.setAiScenarios([
        { id: 's1', title: longTitle },
        { id: 's2', title: 'Sentence breakdown' },
    ]);

    doc.getElementById('ai-action').click();
    const menu = doc.querySelector('.menu.ai-menu');
    assert.ok(menu);
    assert.ok(menu.querySelector('.add-menu-scroll'));
    assert.ok(menu.querySelector('.add-menu-scroll-cue'));
    const items = menu.querySelectorAll('.menu-item');
    assert.equal(items.length, 2);
    assert.equal(items[0].querySelector('.menu-label').textContent, longTitle);

    items[0].click();
    assert.equal(doc.querySelector('.menu.ai-menu'), null);

    const runCall = page.calls.find(c => c[0] === 'onAiRun');
    assert.deepEqual(runCall, ['onAiRun', 1, 's1', false]);
    assert.equal(doc.getElementById('ai-panel').hidden, false);
    assert.equal(doc.getElementById('ai-panel-loading').hidden, false);
});

test('loading cancel notifies host and closes panel when no prior text exists', () => {
    Popup.render(makeState());
    Popup.setAiScenarios([{ id: 's1', title: 'Word in context' }]);

    doc.getElementById('ai-action').click();
    doc.querySelector('.ai-menu .menu-item').click();
    assert.equal(doc.getElementById('ai-panel').hidden, false);

    doc.getElementById('ai-panel-cancel').click();
    const cancelCall = page.calls.find(c => c[0] === 'onAiCancel');
    assert.deepEqual(cancelCall, ['onAiCancel', 1]);
    assert.equal(doc.getElementById('ai-panel').hidden, true);

    // Stale result arriving after cancel must be ignored.
    Popup.showAiResult(1, 'Late reply', false, false);
    assert.equal(doc.getElementById('ai-panel').hidden, true);
});

test('regenerate keeps previous reply visible while loading and recovers cleanly on error', () => {
    Popup.render(makeState());
    Popup.setAiScenarios([{ id: 's1', title: 'Word in context' }]);

    doc.getElementById('ai-action').click();
    doc.querySelector('.ai-menu .menu-item').click();
    Popup.showAiResult(1, '**猫** means *cat*.', true, false);

    assert.equal(doc.getElementById('ai-panel-loading').hidden, true);
    assert.equal(doc.getElementById('ai-panel-truncated').hidden, false);
    assert.equal(doc.querySelector('#ai-panel-content strong').textContent, '猫');

    // Copy strips markdown
    doc.getElementById('ai-panel-copy').click();
    assert.deepEqual(page.calls[page.calls.length - 1], ['onCopy', '猫 means cat.']);

    // Regenerate
    doc.getElementById('ai-panel-regenerate').click();
    const regenCall = page.calls.filter(c => c[0] === 'onAiRun')[1];
    assert.deepEqual(regenCall, ['onAiRun', 2, 's1', true]);
    assert.equal(doc.getElementById('ai-panel-body').classList.contains('regenerating'), true);
    assert.equal(doc.getElementById('ai-panel-content').hidden, false);

    // Error during regenerate preserves old reply and displays error
    Popup.showAiError(2, 'Request timed out');
    assert.equal(doc.getElementById('ai-panel-body').classList.contains('regenerating'), false);
    assert.equal(doc.getElementById('ai-panel-error').hidden, false);
    assert.equal(doc.getElementById('ai-panel-error').textContent, 'Request timed out');
    assert.equal(doc.getElementById('ai-panel-content').hidden, false);
});

test('expand and collapse preserves dictionary content scrollTop', () => {
    Popup.render(makeState());
    Popup.setAiScenarios([{ id: 's1', title: 'Word in context' }]);
    const content = doc.getElementById('content');
    const card = doc.getElementById('card');
    content.scrollTop = 180;

    doc.getElementById('ai-action').click();
    doc.querySelector('.ai-menu .menu-item').click();
    Popup.showAiResult(1, 'Answer text', false, false);

    doc.getElementById('ai-panel-expand').click();
    assert.equal(card.classList.contains('ai-panel-expanded'), true);
    assert.equal(doc.getElementById('ai-panel-expand').getAttribute('aria-label'), 'Collapse');

    // Simulate layout clearing scroll while hidden
    content.scrollTop = 0;

    doc.getElementById('ai-panel-expand').click();
    assert.equal(card.classList.contains('ai-panel-expanded'), false);
    assert.equal(content.scrollTop, 180);
});

test('stale requestId and changed word context responses are discarded', () => {
    Popup.render(makeState());
    Popup.setAiScenarios([{ id: 's1', title: 'Word in context' }]);

    doc.getElementById('ai-action').click();
    doc.querySelector('.ai-menu .menu-item').click();

    // OCR moves to a different word/sentence -> panel closes & cancels
    Popup.render(makeState({ source: { text: '犬が好き', matched: 1 }, sentence: '犬が好き。' }), { continued: true });
    assert.equal(doc.getElementById('ai-panel').hidden, true);

    // Late response for request 1 is discarded
    Popup.showAiResult(1, 'Stale cat explanation', false, false);
    assert.equal(doc.getElementById('ai-panel').hidden, true);
});

test('e-ink theme keeps panel crisp and translation AI result shows regenerate and truncation notice', () => {
    Popup.setTranslation({ enabled: true });
    Popup.render(makeState({ theme: 'eink' }));
    assert.equal(doc.documentElement.dataset.theme, 'eink');

    const translateBtn = doc.getElementById('translate');
    translateBtn.click();
    const req = page.calls.find(c => c[0] === 'onTranslate')[1];

    Popup.showTranslation(req, {
        text: 'I like cats.',
        service: 'AI (GPT-4o mini)',
        sentence: '猫が好き。',
        isAi: true,
        truncated: true,
    });

    const regenBtn = doc.querySelector('.action-regenerate-translation');
    assert.ok(regenBtn);
    const trunc = doc.querySelector('#translation .ai-truncated');
    assert.ok(trunc);
    assert.equal(trunc.textContent, labels.aiTruncated);

    regenBtn.click();
    const regenCall = page.calls.find(c => c[0] === 'onRegenerateTranslation');
    assert.ok(regenCall);
});

test('second tap on AI button closes menu, empty-sentence OCR refinement preserves panel, and header update preserves DOM', () => {
    Popup.render(makeState({ sentence: '' }));
    Popup.setAiScenarios([{ id: 's1', title: 'Word helper' }]);
    const btn = doc.getElementById('ai-action');

    // Open menu
    btn.dispatchEvent(new page.window.Event('pointerdown', { bubbles: true }));
    btn.click();
    assert.ok(doc.querySelector('.menu.ai-menu'));

    // Second tap (pointerdown + click) closes menu instead of reopening it
    btn.dispatchEvent(new page.window.Event('pointerdown', { bubbles: true }));
    btn.click();
    assert.equal(doc.querySelector('.menu.ai-menu'), null);

    // Open panel on empty-sentence lookup and receive reply
    btn.click();
    doc.querySelector('.ai-menu .menu-item').click();
    Popup.showAiResult(1, 'Single-word **reply**', false, false);
    const strongBefore = doc.querySelector('#ai-panel-content strong');
    assert.ok(strongBefore);

    // OCR draft -> final refinement with empty sentence keeps panel open and preserves DOM node
    Popup.render(makeState({ sentence: '', pending: false }), { continued: true, refined: true });
    assert.equal(doc.getElementById('ai-panel').hidden, false);
    assert.strictEqual(doc.querySelector('#ai-panel-content strong'), strongBefore);

    // Toggling off loading translation emits onCancelTranslation
    Popup.setTranslation({ enabled: true });
    const translateBtn = doc.getElementById('translate');
    translateBtn.click();
    translateBtn.click();
    assert.ok(page.calls.some(c => c[0] === 'onCancelTranslation'));
});

test('compact mode lifts first-entry actions into top row only when crowded (> 4 buttons)', () => {
    Popup.setActions({ anki: true, audio: true });
    Popup.setTranslation({ enabled: false });
    Popup.setAiScenarios([]);
    Popup.render(makeState({ hideSource: true }));

    const head = doc.querySelector('.entry .entry-head');
    const actions = doc.querySelector('.entry .entry-actions');
    assert.ok(head && actions);
    assert.equal(actions.children.length, 4); // close, copy, play, add
    assert.equal(head.classList.contains('compact-crowded'), false);

    // Enabling AI adds a 5th button -> marks head as compact-crowded
    Popup.setAiScenarios([{ id: 's1', title: 'Word in context' }]);
    assert.equal(actions.children.length, 5);
    assert.equal(head.classList.contains('compact-crowded'), true);

    // Disabling AI drops back to 4 buttons -> removes compact-crowded
    Popup.setAiScenarios([]);
    assert.equal(actions.children.length, 4);
    assert.equal(head.classList.contains('compact-crowded'), false);
});

test('OCR engine badge renders compact SVG icon per kind and toggles detailed hint on tap', () => {
    const engineBtn = doc.getElementById('engine');
    Popup.render(makeState({ engine: 'On-device draft', engineKind: 'draft', pending: true }));
    assert.equal(engineBtn.hidden, false);
    assert.equal(engineBtn.dataset.engineKind, 'draft');
    assert.ok(engineBtn.querySelector('svg'));
    assert.equal(doc.getElementById('spinner').hidden, false);

    // Tapping badge shows detailed tooltip hint; second tap dismisses it
    engineBtn.click();
    const hint = doc.querySelector('.popup-icon-hint');
    assert.ok(hint);
    assert.equal(hint.textContent, 'On-device draft');
    engineBtn.click();
    assert.equal(doc.querySelector('.popup-icon-hint'), null);

    // Updating to Lens swaps icon kind and hides spinner
    Popup.update(makeState({ engine: 'Recognized with Lens', engineKind: 'lens', pending: false }));
    assert.equal(engineBtn.dataset.engineKind, 'lens');
    assert.equal(doc.getElementById('spinner').hidden, true);
    engineBtn.click();
    assert.equal(doc.querySelector('.popup-icon-hint').textContent, 'Recognized with Lens');

    // App text uses app_text icon kind
    Popup.render(makeState({ engine: 'Read from app text', engineKind: 'app_text', pending: false }));
    assert.equal(engineBtn.dataset.engineKind, 'app_text');
    assert.ok(engineBtn.querySelector('svg'));
});

test('AI and translate buttons are disabled while OCR refinement (noteWait) is active', () => {
    Popup.setTranslation({ enabled: true });
    Popup.setAiScenarios([{ id: 's1', title: 'Word in context' }]);
    Popup.render(makeState({ pending: true, noteWait: true, engine: 'On-device draft', engineKind: 'draft' }));

    const aiBtn = doc.getElementById('ai-action');
    const trBtn = doc.getElementById('translate');
    assert.equal(aiBtn.getAttribute('aria-disabled'), 'true');
    assert.equal(trBtn.getAttribute('aria-disabled'), 'true');

    aiBtn.click();
    assert.equal(doc.querySelector('.menu.ai-menu'), null);
    assert.deepEqual(page.calls.at(-1), ['onNoteWaiting']);

    trBtn.click();
    assert.equal(page.calls.some(c => c[0] === 'onTranslate'), false);
    assert.deepEqual(page.calls.at(-1), ['onNoteWaiting']);

    // Once final OCR arrives, both buttons become active again
    Popup.update(makeState({ pending: false, noteWait: false, engine: 'Recognized with Lens', engineKind: 'lens' }));
    assert.equal(aiBtn.getAttribute('aria-disabled'), 'false');
    assert.equal(trBtn.getAttribute('aria-disabled'), 'false');

    aiBtn.click();
    assert.ok(doc.querySelector('.menu.ai-menu'));
    trBtn.click();
    assert.ok(page.calls.some(c => c[0] === 'onTranslate'));
});

test('AI menu renders external app icon badge, dispatches handoff without opening panel, and copies prompt on hold', async () => {
    const pngDataUri = 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=';
    Popup.render(makeState());
    Popup.setAiScenarios([
        { id: 's_api', title: 'Word in context' },
        { id: 's_app', title: 'Sentence breakdown', targetKind: 'app', targetLabel: 'Assistant', iconDataUri: pngDataUri },
        { id: 's_copy', title: 'Copy scenario', targetKind: 'copy' },
    ]);

    const aiBtn = doc.getElementById('ai-action');
    aiBtn.click();
    const rows = Array.from(doc.querySelectorAll('.ai-menu .menu-item'));
    assert.equal(rows.length, 3);
    assert.equal(rows[0].querySelector('.ai-menu-target'), null);
    const appImg = rows[1].querySelector('.ai-menu-app-icon');
    assert.ok(appImg);
    assert.equal(appImg.getAttribute('src'), pngDataUri);
    assert.equal(rows[1].querySelector('.menu-detail').textContent, 'Assistant');
    assert.ok(rows[2].querySelector('.ai-menu-target svg'));

    // Tapping an external target dispatches onAiRun WITHOUT opening the bottom AI panel
    rows[1].click();
    assert.equal(doc.getElementById('ai-panel').hidden, true);
    const runCall = page.calls.find(c => c[0] === 'onAiRun' && c[2] === 's_app');
    assert.ok(runCall);

    // Holding any scenario (even API) emits onAiCopyPrompt without firing onAiRun and keeps the AI menu open
    aiBtn.click();
    const apiRow = doc.querySelector('.ai-menu .menu-item[data-scenario-id="s_api"]');
    apiRow.dispatchEvent(new page.window.Event('pointerdown', { bubbles: true }));
    await new Promise(resolve => setTimeout(resolve, 460));
    apiRow.dispatchEvent(new page.window.Event('pointerup', { bubbles: true }));
    assert.ok(page.calls.some(c => c[0] === 'onAiCopyPrompt' && c[1] === 's_api'));
    assert.equal(page.calls.some(c => c[0] === 'onAiRun' && c[2] === 's_api'), false);
    assert.ok(doc.querySelector('.menu.ai-menu'));
});

test('translation menu renders external translator app icon, launches without loading state, and clearTranslation clears pending tap', async () => {
    const pngDataUri = 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=';
    Popup.setTranslation({ enabled: true });
    Popup.render(makeState());

    const translateBtn = doc.getElementById('translate');
    // Hold translate button to request the translation service menu
    translateBtn.dispatchEvent(new page.window.Event('pointerdown', { bubbles: true }));
    await new Promise(resolve => setTimeout(resolve, 460));
    translateBtn.dispatchEvent(new page.window.Event('pointerup', { bubbles: true }));
    const menuCall = page.calls.find(c => c[0] === 'onTranslationMenu');
    assert.ok(menuCall);
    const menuReq = menuCall[1];

    // Open translation service menu with a built-in service and an external translator app
    Popup.showTranslationMenu(menuReq, [
        { id: 'BING', label: 'Bing', active: true },
        { id: 'ext:com.deepl.mobiletranslator', label: 'DeepL', external: true, iconDataUri: pngDataUri },
    ]);
    const rows = Array.from(doc.querySelectorAll('.menu .menu-item'));
    assert.equal(rows.length, 3);
    const extRow = rows[2];
    assert.equal(extRow.classList.contains('ai-menu-row'), true);
    const icon = extRow.querySelector('.ai-menu-app-icon');
    assert.ok(icon);
    assert.equal(icon.getAttribute('src'), pngDataUri);
    assert.ok(extRow.querySelector('.ai-menu-target svg'));

    // Picking an external translator app emits onSelectTranslationService(0, id) and does NOT enter loading state
    extRow.click();
    assert.deepEqual(page.calls.at(-1), ['onSelectTranslationService', 0, 'ext:com.deepl.mobiletranslator']);
    assert.equal(doc.getElementById('translation').hidden, true);
    assert.equal(translateBtn.getAttribute('aria-pressed'), 'false');

    // Single tap enters loading state; clearTranslation(req) clears it cleanly when handed off externally
    translateBtn.dispatchEvent(new page.window.Event('pointerdown', { bubbles: true }));
    translateBtn.dispatchEvent(new page.window.Event('pointerup', { bubbles: true }));
    const req = page.calls.find(c => c[0] === 'onTranslate')[1];
    assert.equal(doc.getElementById('translation').hidden, false);
    assert.equal(translateBtn.getAttribute('aria-pressed'), 'true');

    // Stale clearTranslation is ignored
    Popup.clearTranslation(req + 99);
    assert.equal(doc.getElementById('translation').hidden, false);

    // Matching clearTranslation clears loading UI without firing onCancelTranslation
    const cancelsBefore = page.calls.filter(c => c[0] === 'onCancelTranslation').length;
    Popup.clearTranslation(req);
    assert.equal(doc.getElementById('translation').hidden, true);
    assert.equal(translateBtn.getAttribute('aria-pressed'), 'false');
    assert.equal(page.calls.filter(c => c[0] === 'onCancelTranslation').length, cancelsBefore);
});

test('AI panel and sentence translation are mutually exclusive and cancel in-flight requests', () => {
    Popup.setTranslation({ enabled: true });
    Popup.setAiScenarios([{ id: 's1', title: 'Word in context' }]);
    Popup.render(makeState());

    // Start translation (loading), then run AI -> translation closes and cancels
    const trBtn = doc.getElementById('translate');
    trBtn.click();
    assert.equal(doc.getElementById('translation').hidden, false);

    doc.getElementById('ai-action').click();
    doc.querySelector('.ai-menu .menu-item').click();
    assert.equal(doc.getElementById('translation').hidden, true);
    assert.equal(trBtn.getAttribute('aria-pressed'), 'false');
    assert.ok(page.calls.some(c => c[0] === 'onCancelTranslation'));
    assert.equal(doc.getElementById('ai-panel').hidden, false);

    // While AI is loading, tap translate -> AI panel closes and cancels
    page.calls.length = 0;
    trBtn.click();
    assert.equal(doc.getElementById('ai-panel').hidden, true);
    assert.ok(page.calls.some(c => c[0] === 'onAiCancel'));
    assert.equal(doc.getElementById('translation').hidden, false);

    // Deliver AI translation -> info icon button shows localized model hint on tap
    const trReq = page.calls.find(c => c[0] === 'onTranslate')[1];
    Popup.showTranslation(trReq, { text: 'I like cats.', service: 'Model: gemma-3n', sentence: '猫が好き。', isAi: true });
    const infoBtn = doc.querySelector('#translation .translation-service');
    assert.ok(infoBtn && infoBtn.querySelector('svg'));
    assert.equal(infoBtn.getAttribute('aria-label'), 'Model: gemma-3n');
    infoBtn.click();
    assert.equal(doc.querySelector('.popup-icon-hint').textContent, 'Model: gemma-3n');

    // Tapping on the icon hint itself dismisses it and swallows the click
    const hint = doc.querySelector('.popup-icon-hint');
    let leakedClick = false;
    doc.getElementById('content').addEventListener('click', () => { leakedClick = true; });
    hint.dispatchEvent(new page.window.Event('pointerdown', { bubbles: true, cancelable: true }));
    assert.equal(doc.querySelector('.popup-icon-hint'), null);
    assert.ok(doc.querySelector('.menu-touch-shield'));
    doc.querySelector('.menu-touch-shield').dispatchEvent(new page.window.Event('pointerup', { bubbles: true, cancelable: true }));
    assert.equal(doc.querySelector('.menu-touch-shield'), null);
    doc.getElementById('content').dispatchEvent(new page.window.MouseEvent('click', { bubbles: true, cancelable: true, detail: 1 }));
    assert.equal(leakedClick, false);

    // Tapping an onTapOrHold button (Add) to dismiss an open AI menu does NOT trigger its tap action (implicit touch capture)
    Popup.setActions({ anki: true, audio: false });
    Popup.setNoteConfig({ markers: ['expression'] });
    Popup.render(makeState());
    page.calls.length = 0;
    doc.getElementById('ai-action').click();
    assert.ok(doc.querySelector('.menu.ai-menu'));
    const addBtn = doc.querySelector('.action-add');
    addBtn.dispatchEvent(new page.window.Event('pointerdown', { bubbles: true, cancelable: true }));
    assert.equal(doc.querySelector('.menu.ai-menu'), null);
    addBtn.dispatchEvent(new page.window.Event('pointerup', { bubbles: true, cancelable: true }));
    assert.equal(page.calls.some(c => c[0] === 'onPrepareNote' || c[0] === 'onCommitPreparedNote'), false);

    // A genuinely new tap right after dismissing the menu works immediately (swallowMenuUntil cleared on next pointerdown)
    let clickedAfter = false;
    const copyBtn = doc.getElementById('copy-sentence');
    copyBtn.addEventListener('click', () => { clickedAfter = true; }, { once: true });
    copyBtn.dispatchEvent(new page.window.Event('pointerdown', { bubbles: true, cancelable: true }));
    copyBtn.dispatchEvent(new page.window.Event('pointerup', { bubbles: true, cancelable: true }));
    copyBtn.dispatchEvent(new page.window.MouseEvent('click', { bubbles: true, cancelable: true, detail: 1 }));
    assert.equal(clickedAfter, true);

    // Tapping an AI menu row on touch swallows the delayed synthetic click on elements underneath
    page.calls.length = 0;
    doc.getElementById('ai-action').click();
    const row = doc.querySelector('.ai-menu .menu-item');
    assert.ok(row);
    row.dispatchEvent(new page.window.Event('pointerdown', { bubbles: true, cancelable: true }));
    row.dispatchEvent(new page.window.Event('pointerup', { bubbles: true, cancelable: true }));
    assert.equal(doc.querySelector('.menu.ai-menu'), null);
    assert.ok(page.calls.some(c => c[0] === 'onAiRun'));
    addBtn.dispatchEvent(new page.window.MouseEvent('click', { bubbles: true, cancelable: true, detail: 1 }));
    assert.equal(page.calls.some(c => c[0] === 'onPrepareNote' || c[0] === 'onCommitPreparedNote'), false);
});
