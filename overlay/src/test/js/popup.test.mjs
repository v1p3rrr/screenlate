import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { beforeEach, test } from 'node:test';
import { popupPage } from '../../../../scripts/page-tests/harness.mjs';

const labels = {
    close: 'Close',
    copy: 'Copy',
    addNote: 'Add',
    addNoteScreenshot: 'Add with picture',
    addNoteAction: 'Add',
    updateNoteAction: 'Update note',
    addAsNew: 'Add as new',
    attachPicture: 'Picture',
    attachAudio: 'Audio',
    saveAsDefault: 'Save as default',
    openNote: 'Open note',
    openInAnki: 'Open in AnkiDroid',
    openInOtherDeck: 'Open in another deck',
    addNoteOtherDeck: 'Duplicate in another deck',
    openApp: 'Open settings',
    noResults: 'Nothing',
    addAnyway: 'Add anyway',
    addAnywayWithPicture: 'Add anyway, with a picture',
    addAnywayWithAudio: 'Add anyway with audio',
    addAnywayWithPictureAndAudio: 'Add anyway with picture and audio',
    addWithPicture: 'Add with picture',
    addWithoutPicture: 'Add without picture',
    addWithAudio: 'Add with audio',
    addWithPictureAndAudio: 'Add with picture and audio',
    addWithoutAudio: 'Add without audio',
    updateNote: 'Update note',
    updateWithPicture: 'Update with picture',
    updateWithoutPicture: 'Update without picture',
    updateWithAudio: 'Update with audio',
    updateWithPictureAndAudio: 'Update with picture and audio',
    externalGoogleImages: 'Google Images',
    externalJpdb: 'JPDB',
    externalNadeshiko: 'Nadeshiko',
    externalImmersionKit: 'Immersion Kit',
};

function result(expression, reading, text = 'meaning') {
    return {
        matched: expression,
        term: { expression, reading, glossaries: [{ dictionary: 'Dict [1]', content: JSON.stringify([text]) }] },
    };
}

const state = (extra = {}) => ({
    theme: 'dark',
    source: { text: '猫が好き', matched: 1 },
    results: [result('猫', 'ねこ'), result('猫舌', 'ねこじた')],
    labels,
    ...extra,
});

let page;
let Popup;
let content;

beforeEach(() => {
    page = popupPage();
    Popup = page.global('Popup');
    content = page.document.getElementById('content');
});

const press = (button, type) => button.dispatchEvent(new page.window.Event(type, { bubbles: true }));
const tap = button => {
    press(button, 'pointerdown');
    press(button, 'pointerup');
};
const hold = button => {
    const setTimeout = page.window.setTimeout;
    page.window.setTimeout = (callback, delay = 0) => {
        if (delay > 500) return 0;
        callback();
        return 0;
    };
    try {
        tap(button);
    } finally {
        page.window.setTimeout = setTimeout;
    }
};

test('the page reports that it is ready', () => {
    assert.deepEqual(page.calls[0], ['onReady']);
});

test('the writing marker follows the exact word and sentence across redraws and only lasts until the deadline', () => {
    Popup.setActions({ anki: true, audio: false });
    const original = state({ noteLanguage: 'ja', sentence: '猫が好き。' });
    const writing = () => content.querySelectorAll('.action-add[data-note-writing]');
    Popup.render(original);
    Popup.setNoteStates({ 0: 'duplicate_overwrite' });
    Popup.setNoteWrite({ language: 'ja', expression: '猫', reading: 'ねこ', sentence: '猫が好き。' });
    assert.equal(writing().length, 1);
    assert.equal(writing()[0].dataset.icon, 'openUpdate');
    tap(writing()[0]);
    assert.deepEqual(page.calls.at(-1), ['onNoteWaiting']);
    Popup.render(state({ ...original, results: [result('犬', 'いぬ')] }));
    assert.equal(writing().length, 0);
    Popup.render(original);
    assert.equal(writing().length, 1);
    Popup.update({ ...original, sentence: '猫が走った。' });
    assert.equal(writing().length, 0);
    Popup.setNoteStates({ 0: 'duplicate_overwrite' });
    Popup.render({ ...original, noteLanguage: 'ru' }, { continued: true });
    assert.equal(writing().length, 0);
    assert.equal(content.querySelector('.action-add').getAttribute('aria-label'), 'Add');
    Popup.render(original);
    assert.equal(writing().length, 1);
    Popup.setNoteWrite(null);
    Popup.render(original);
    assert.equal(writing().length, 0);
});

test('the card stays hidden until the first render gives it a theme', () => {
    const style = page.document.createElement('style');
    style.textContent = readFileSync(new URL('../../main/assets/popup/popup.css', import.meta.url), 'utf8');
    page.document.head.append(style);
    const card = page.document.getElementById('card');
    Popup.configure({ embedded: true });
    assert.equal(page.window.getComputedStyle(card).visibility, 'hidden');
    Popup.render(state());
    assert.equal(page.window.getComputedStyle(card).visibility, 'visible');
});

test('an installation message opens the queue and its button disappears when results are ready', () => {
    Popup.render(state({ results: [], message: 'Installing', installation: true }));
    const button = content.querySelector('.message-link');
    assert.ok(button);
    button.click();
    assert.deepEqual(lastBridgeCall(), ['onOpenUrl', 'screenlate://installation']);
    Popup.render(state({ results: [], message: 'Installing', installation: false }));
    assert.equal(content.querySelector('.message-link'), null);
    Popup.render(state());
    assert.equal(content.querySelectorAll('article.entry').length, 2);
});

test('a message about a missing on-device model opens the language models', () => {
    Popup.render(state({ results: [], message: 'No model', ocrModels: true, labels: { ocrModels: 'On-device model' } }));
    const button = content.querySelector('.message-link');
    assert.equal(button.textContent, 'On-device model');
    button.click();
    assert.deepEqual(lastBridgeCall(), ['onOpenUrl', 'screenlate://ocr-models']);
});

test('renders the header and one card per result', () => {
    Popup.render(state());
    const root = page.document.documentElement;
    assert.equal(root.dataset.theme, 'dark');
    assert.equal(root.dataset.compact, 'false');
    assert.equal(page.document.querySelector('#source .matched').textContent, '猫');
    assert.equal(page.document.getElementById('source').textContent, '猫が好き');
    assert.equal(content.querySelectorAll('article.entry').length, 2);
    const name = content.querySelector('.dictionary-name');
    assert.equal(name.textContent, 'Dict');
    assert.equal(name.title, 'Dict [1]');
    // The dictionary chip opens the first line of the definition instead of taking a line of its own.
    assert.equal(name.parentElement.className, 'definition-body');
    assert.equal(name.parentElement.firstChild, name);
    assert.match(content.querySelector('.definition-body').textContent, /meaning/);
    assert.equal(content.querySelectorAll('.action-close').length, 0);
});

test('a compound line stands above the entries of its parts and goes with a word of its own', () => {
    Popup.render(state({ compound: 'Compound: Küchentisch + Lampenschirm' }));
    const line = content.querySelector('.compound');
    assert.equal(line.textContent, 'Compound: Küchentisch + Lampenschirm');
    assert.equal(content.firstElementChild, line);
    assert.equal(content.querySelectorAll('article.entry').length, 2);
    Popup.render(state());
    assert.equal(content.querySelector('.compound'), null);
});

test("an entry from the fallback language's dictionaries names that language after the word", () => {
    const czech = { ...result('v', ''), fallbackLanguage: 'cs' };
    Popup.render(state({ results: [czech, result('voda', '')], labels: { ...labels, language_cs: 'Czech' } }));
    const [first, second] = content.querySelectorAll('article.entry');
    const chip = first.querySelector('.entry-head .fallback-language');
    assert.equal(chip.textContent, 'Czech');
    assert.equal(chip.previousElementSibling.className, 'expression');
    assert.equal(second.querySelector('.fallback-language'), null);
});

test('the e-ink theme reaches the page root', () => {
    Popup.render(state({ theme: 'eink' }));
    assert.equal(page.document.documentElement.dataset.theme, 'eink');
});

test('without the header the first entry gets the close button', () => {
    Popup.render(state({ hideSource: true }));
    assert.equal(page.document.documentElement.dataset.compact, 'true');
    const entries = content.querySelectorAll('article.entry');
    assert.ok(entries[0].querySelector('.action-close'));
    assert.equal(entries[1].querySelector('.action-close'), null);
    entries[0].querySelector('.action-close').click();
    assert.deepEqual(lastBridgeCall(), ['onClose']);
});

test('a message keeps the header even when it is hidden', () => {
    Popup.render(state({ hideSource: true, results: [], message: 'No text here' }));
    assert.equal(page.document.documentElement.dataset.compact, 'false');
    assert.equal(content.textContent, 'No text here');
    Popup.render(state({ results: [] }));
    assert.equal(content.textContent, 'Nothing');
});

function noteCalls() {
    const prepared = new Map();
    return page.calls.map(c => {
        if (c[0] === 'onPrepareNote') prepared.set(c[1], c);
        if (c[0] !== 'onCommitPreparedNote') return c;
        const p = prepared.get(c[1]);
        assert.ok(p, 'a commit must reference an earlier preparation');
        const call = ['onAddNote', p[2], p[3], c[2], c[3]];
        if (c[4] !== -1) call.push(c[4] === 1);
        return call;
    }).filter(c => !['onPrepareNote', 'onDismissPreparedNote'].includes(c[0]));
}
const lastBridgeCall = () => noteCalls().at(-1);

test('a tap on the note button sends the note data', () => {
    Popup.setActions({ anki: true, audio: true, ankiProblem: null });
    Popup.render(state());
    assert.equal(content.querySelectorAll('.action-play').length, 2);
    const add = content.querySelector('.action-add');
    tap(add);
    const [name, index, data, withScreenshot, force] = lastBridgeCall();
    assert.equal(name, 'onAddNote');
    assert.equal(index, 0);
    assert.equal(JSON.parse(data).values.expression, '猫');
    assert.equal(withScreenshot, false);
    assert.equal(force, false);
    assert.ok(add.hasAttribute('data-note-preparing'));
});

test('attachment chooser prepares frozen note data before showing choices and commits its token', () => {
    Popup.setActions({ anki: true, audio: false, ankiProblem: null });
    Popup.setNoteConfig({ revision: 'profile-2', sentenceAudioEligible: true, markers: ['expression', 'glossary'] });
    Popup.render(state({ noteSourceId: 'original' }));
    hold(content.querySelector('.action-add'));
    const prepared = page.calls.find(c => c[0] === 'onPrepareNote');
    assert.ok(prepared);
    assert.equal(JSON.parse(prepared[3]).values.expression, '猫');
    assert.equal(prepared[4], 'original');
    assert.equal(prepared[5], 'profile-2');
    assert.equal(page.calls.some(c => c[0] === 'onCommitPreparedNote'), false);
    page.document.querySelector('.menu-item').click();
    assert.equal(page.calls.at(-1)[0], 'onCommitPreparedNote');
    assert.equal(page.calls.at(-1)[1], prepared[1]);
});

test('a new profile configuration closes the old attachment menu before it can save defaults', () => {
    Popup.setActions({ anki: true });
    Popup.setNoteConfig({ revision: 'original', markers: ['screenshot'] });
    Popup.render(state());
    hold(content.querySelector('.action-add'));
    const request = page.calls.find(c => c[0] === 'onPrepareNote')[1];
    const menu = page.document.querySelector('.add-menu');
    menu.querySelector('[data-attachment="picture"]').click();
    const save = menu.querySelector('.add-menu-default');
    assert.equal(save.disabled, false);

    Popup.setNoteConfig({ revision: 'new', markers: ['screenshot'] });
    assert.equal(page.document.querySelector('.add-menu'), null);
    assert.ok(page.calls.some(c => c[0] === 'onDismissPreparedNote' && c[1] === request));
    save.click();
    assert.equal(page.calls.some(c => c[0] === 'onSaveNoteDefaults'), false);
});

test('dismissed attachment menu releases its preparation and cannot commit a late choice', () => {
    Popup.setActions({ anki: true });
    Popup.setNoteConfig({ sentenceAudioEligible: true, markers: ['expression'] });
    Popup.render(state());
    hold(content.querySelector('.action-add'));
    const request = page.calls.find(c => c[0] === 'onPrepareNote')[1];
    const staleChoice = page.document.querySelector('.menu-item');
    page.document.body.dispatchEvent(new page.window.Event('pointerdown', { bubbles: true }));
    assert.deepEqual(page.calls.at(-1), ['onDismissPreparedNote', request]);
    assert.equal(page.document.querySelector('.menu'), null);
    assert.equal(page.calls.some(c => c[0] === 'onCommitPreparedNote'), false);
    staleChoice.click();
    assert.equal(page.calls.filter(c => c[0] === 'onPrepareNote').length, 1);
    assert.equal(page.calls.some(c => c[0] === 'onCommitPreparedNote'), false);
});

test('attachment choice does not rebuild note data after settings change', () => {
    Popup.setActions({ anki: true });
    Popup.setNoteConfig({ sentenceAudioEligible: true, markers: ['expression', 'glossary'] });
    Popup.render(state());
    hold(content.querySelector('.action-add'));
    const prepared = page.calls.find(c => c[0] === 'onPrepareNote');
    Popup.setNoteConfig({ sentenceAudioEligible: false, markers: [] });
    page.document.querySelector('.menu-item').click();
    assert.equal(page.calls.filter(c => c[0] === 'onPrepareNote').length, 1);
    assert.equal(page.calls.at(-1)[1], prepared[1]);
    assert.equal(JSON.parse(prepared[3]).values.expression, '猫');
});

test('a recreated page never reuses an earlier preparation identity', () => {
    Popup.setActions({ anki: true });
    Popup.render(state());
    tap(content.querySelector('.action-add'));
    const first = page.calls.find(c => c[0] === 'onPrepareNote')[1];
    const next = popupPage();
    const popup = next.global('Popup');
    popup.setActions({ anki: true });
    popup.render(state());
    const button = next.document.querySelector('.action-add');
    button.dispatchEvent(new next.window.Event('pointerdown', { bubbles: true }));
    button.dispatchEvent(new next.window.Event('pointerup', { bubbles: true }));
    const second = next.calls.find(c => c[0] === 'onPrepareNote')[1];
    assert.notEqual(first, second);
});

test('while the text is not final the note button is grey and asks for a hint', () => {
    Popup.setActions({ anki: true, audio: false, ankiProblem: null });
    Popup.render(state({ pending: true, noteWait: true }));
    assert.equal(page.document.documentElement.dataset.noteWait, 'true');
    const add = content.querySelector('.action-add');
    tap(add);
    assert.deepEqual(lastBridgeCall(), ['onNoteWaiting']);
    assert.equal(add.dataset.state, undefined);
    Popup.update(state({ pending: false, noteWait: false }));
    assert.equal(page.document.documentElement.dataset.noteWait, 'false');
    tap(add);
    assert.equal(lastBridgeCall()[0], 'onAddNote');
});

test('a pushed view keeps waiting until the first one gets its final text', () => {
    Popup.setActions({ anki: true, audio: false, ankiProblem: null });
    Popup.render(state({ pending: true, noteWait: true }));
    Popup.push(state({ source: { text: '犬', matched: 1 }, results: [result('犬', 'いぬ')], noteWait: true }));
    Popup.update(state({ pending: false, noteWait: false }));
    tap(content.querySelector('.action-add'));
    assert.equal(lastBridgeCall()[0], 'onAddNote');
});

test('cross-deck duplicates mark the add button and open the other deck from the hold menu', () => {
    Popup.setActions({ anki: true, audio: false, ankiProblem: null });
    Popup.setNoteConfig({ markers: ['screenshot'] });
    Popup.render(state());
    Popup.setNoteStates({ 0: 'duplicate_other_deck' });
    const button = content.querySelector('.action-add');
    assert.equal(button.dataset.icon, 'openOtherDeckAdd');
    assert.equal(button.querySelectorAll('path[stroke-dasharray]').length, 1);
    assert.equal(button.querySelectorAll('path').length, 2);
    assert.equal(button.getAttribute('aria-label'), 'Duplicate in another deck');
    tap(button);
    assert.equal(lastBridgeCall()[0], 'onAddNote');
    assert.equal(lastBridgeCall()[1], 0);
    assert.equal(lastBridgeCall()[4], false);
    Popup.setNoteStates({ 0: 'duplicate_other_deck' });
    hold(button);
    const menu = page.document.querySelector('.menu.add-menu');
    assert.equal(menu.querySelector('.add-menu-primary .menu-label').textContent, 'Add');
    const open = [...menu.querySelectorAll('.menu-item')].find(item => item.textContent === 'Open in another deck');
    assert.ok(open);
    open.click();
    assert.deepEqual(lastBridgeCall(), ['onOpenNote', 0]);
});

test('the Add menu shows a scroll cue until its last actions are visible', () => {
    Popup.setActions({ anki: true, audio: false, ankiProblem: null });
    Popup.render(state());
    Popup.setNoteStates({ 0: 'duplicate_other_deck' });
    hold(content.querySelector('.action-add'));
    const scroll = page.document.querySelector('.add-menu-scroll');
    const cue = page.document.querySelector('.add-menu-scroll-cue');
    assert.equal(cue.hidden, true);
    Object.defineProperties(scroll, {
        clientHeight: { value: 120 },
        scrollHeight: { value: 200 },
    });
    scroll.dispatchEvent(new page.window.Event('scroll'));
    assert.equal(cue.hidden, false);
    scroll.scrollTop = 80;
    scroll.dispatchEvent(new page.window.Event('scroll'));
    assert.equal(cue.hidden, true);
});

test('added notes and blocked duplicates can open in AnkiDroid from either tap or hold', () => {
    Popup.setActions({ anki: true, audio: false, ankiProblem: null });
    Popup.render(state());
    Popup.setNoteStates({ 0: 'added', 1: 'open' });
    const buttons = content.querySelectorAll('.action-add');
    for (const [index, button] of buttons.entries()) {
        assert.equal(button.dataset.icon, 'open');
        assert.equal(button.getAttribute('aria-label'), 'Open note');
        tap(button);
        assert.deepEqual(lastBridgeCall(), ['onOpenNote', index]);

        const before = page.calls.length;
        hold(button);
        const items = [...page.document.querySelectorAll('.add-menu .menu-item')];
        assert.deepEqual(items.map(item => item.textContent), ['Open in AnkiDroid', 'Add anyway']);
        assert.ok(items[0].classList.contains('add-menu-primary'));
        const preparation = page.calls.slice(before).find(([method]) => method === 'onPrepareNote');
        items[0].click();
        assert.deepEqual(page.calls.slice(-2), [['onOpenNote', index], ['onDismissPreparedNote', preparation[1]]]);
        assert.equal(page.calls.slice(before).some(([method]) => method === 'onCommitPreparedNote'), false);

        hold(button);
        page.document.querySelectorAll('.add-menu .menu-item')[1].click();
        const commit = page.calls.findLast(([method]) => method === 'onCommitPreparedNote');
        assert.equal(commit[3], true);
    }
});

test('duplicate notes with NEW and OVERWRITE behavior show openAdd and openUpdate icons', () => {
    Popup.setActions({ anki: true, audio: false, ankiProblem: null });
    Popup.setNoteConfig({ markers: ['screenshot'] });
    Popup.render(state());
    Popup.setNoteStates({ 0: 'duplicate_new', 1: 'duplicate_overwrite' });
    const [first, second] = content.querySelectorAll('.action-add');

    // duplicate_new shows openAdd icon
    assert.equal(first.dataset.icon, 'openAdd');
    assert.equal(first.getAttribute('aria-label'), 'Add');
    // Tap adds directly
    tap(first);
    assert.equal(lastBridgeCall()[0], 'onAddNote');
    assert.equal(lastBridgeCall()[1], 0);

    // Reset state after tap to test hold
    Popup.setNoteStates({ 0: 'duplicate_new', 1: 'duplicate_overwrite' });

    // Holding duplicate_new opens Variant C menu with Picture chip, Save as default, Add, and Open in AnkiDroid
    hold(first);
    const menu = page.document.querySelector('.menu.add-menu');
    assert.ok(menu);
    assert.deepEqual(Array.from(menu.querySelectorAll('.add-menu-chip-label'), el => el.textContent), ['Picture']);
    assert.equal(menu.querySelector('.add-menu-default').disabled, true);
    const items = Array.from(menu.querySelectorAll('.menu-label')).map(item => item.textContent);
    assert.deepEqual(items, ['Add', 'Open in AnkiDroid']);
    menu.querySelectorAll('.menu-item')[1].click();
    assert.deepEqual(lastBridgeCall(), ['onOpenNote', 0]);

    // duplicate_overwrite shows openUpdate icon
    assert.equal(second.dataset.icon, 'openUpdate');
    assert.equal(second.getAttribute('aria-label'), 'Update note');
    // Tap updates directly
    tap(second);
    assert.equal(lastBridgeCall()[0], 'onAddNote');
    assert.equal(lastBridgeCall()[1], 1);

    // Reset state after tap to test hold
    Popup.setNoteStates({ 1: 'duplicate_overwrite' });

    // Holding duplicate_overwrite opens Variant C menu with Update note, Add as new, Open in AnkiDroid
    hold(second);
    const updateMenu = page.document.querySelector('.menu.add-menu');
    assert.ok(updateMenu);
    const updateItems = Array.from(updateMenu.querySelectorAll('.menu-label')).map(item => item.textContent);
    assert.deepEqual(updateItems, ['Update note', 'Add as new', 'Open in AnkiDroid']);
    updateMenu.querySelectorAll('.menu-item')[2].click();
    assert.deepEqual(lastBridgeCall(), ['onOpenNote', 1]);
});

test('when screenshotByDefault is true, tap adds with picture and hold opens Variant C menu with one-off toggles and Save as default', () => {
    Popup.setActions({ anki: true, audio: false, ankiProblem: null });
    Popup.setNoteConfig({ revision: 'original', screenshotByDefault: true, markers: ['screenshot'] });
    Popup.render(state());
    const [first, second] = content.querySelectorAll('.action-add');

    assert.equal(first.getAttribute('aria-label'), 'Add with picture');

    // Fresh note: tap adds with picture
    tap(first);
    assert.equal(lastBridgeCall()[0], 'onAddNote');
    assert.equal(lastBridgeCall()[1], 0);
    assert.equal(lastBridgeCall()[3], true); // withScreenshot = true
    assert.equal(lastBridgeCall()[4], false); // force = false

    // Fresh note: hold opens menu (no silent toggle); toggling Picture chip off adds without picture one-off
    Popup.setNoteStates({ 0: null });
    hold(first);
    const freshMenu = page.document.querySelector('.menu.add-menu');
    assert.ok(freshMenu);
    const picChip = freshMenu.querySelector('[data-attachment="picture"]');
    const saveBtn = freshMenu.querySelector('.add-menu-default');
    assert.equal(picChip.getAttribute('aria-pressed'), 'true');
    assert.equal(saveBtn.disabled, true);
    picChip.click();
    assert.equal(picChip.getAttribute('aria-pressed'), 'false');
    assert.equal(saveBtn.disabled, false);
    freshMenu.querySelector('.menu-item').click();
    assert.equal(lastBridgeCall()[0], 'onAddNote');
    assert.equal(lastBridgeCall()[1], 0);
    assert.equal(lastBridgeCall()[3], false); // withScreenshot = false
    assert.equal(lastBridgeCall()[4], false); // force = false

    // Duplicate NEW: tap still adds with picture (default was not changed)
    Popup.setNoteStates({ 0: 'duplicate_new' });
    tap(first);
    assert.equal(lastBridgeCall()[0], 'onAddNote');
    assert.equal(lastBridgeCall()[3], true); // withScreenshot = true

    // Duplicate NEW: hold opens menu, toggle off and save as default
    Popup.setNoteStates({ 0: 'duplicate_new' });
    hold(first);
    const menu = page.document.querySelector('.menu.add-menu');
    assert.ok(menu);
    const dupPicChip = menu.querySelector('[data-attachment="picture"]');
    const dupSave = menu.querySelector('.add-menu-default');
    dupPicChip.click();
    dupSave.click();
    assert.deepEqual(page.calls.find(c => c[0] === 'onSaveNoteDefaults'), ['onSaveNoteDefaults', 0, -1, 'original']);
    assert.equal(dupSave.disabled, true);
    assert.equal(first.getAttribute('aria-label'), 'Add');
    menu.querySelectorAll('.menu-item')[0].click(); // Add
    assert.equal(lastBridgeCall()[0], 'onAddNote');
    assert.equal(lastBridgeCall()[3], false); // withScreenshot = false

    // Duplicate OVERWRITE: hold opens menu with Update note, Add as new, Open in AnkiDroid
    Popup.setNoteStates({ 1: 'duplicate_overwrite' });
    hold(second);
    const updateMenu = page.document.querySelector('.menu.add-menu');
    assert.ok(updateMenu);
    const updateItems = Array.from(updateMenu.querySelectorAll('.menu-label')).map(item => item.textContent);
    assert.deepEqual(updateItems, ['Update note', 'Add as new', 'Open in AnkiDroid']);
    updateMenu.querySelectorAll('.menu-item')[1].click(); // Add as new
    assert.equal(lastBridgeCall()[0], 'onAddNote');
    assert.equal(lastBridgeCall()[3], false);
    assert.equal(lastBridgeCall()[4], true); // force = true

    // Clean up config
    Popup.setNoteConfig({ screenshotByDefault: false });
});

test('a stored screenshot default cannot offer pictures without an active marker', () => {
    Popup.setActions({ anki: true, audio: false, ankiProblem: null });
    Popup.setNoteConfig({ screenshotByDefault: true, markers: ['expression'] });
    Popup.render(state());
    const [add] = content.querySelectorAll('.action-add');
    assert.equal(add.getAttribute('aria-label'), 'Add');
    tap(add);
    assert.equal(lastBridgeCall()[3], false);
    Popup.setNoteStates({ 0: null });
    const callsBeforeHold = page.calls.length;
    hold(add);
    assert.equal(page.document.querySelector('.popup-icon-hint').textContent, 'Add');
    assert.equal(page.calls.slice(callsBeforeHold).some(call => call[0] === 'onAddNote'), false);

    for (const [status, expected, commitIndex] of [
        ['duplicate_new', ['Add', 'Open in AnkiDroid'], 0],
        ['duplicate_overwrite', ['Update note', 'Add as new', 'Open in AnkiDroid'], 0],
        ['added', ['Open in AnkiDroid', 'Add anyway'], 1],
    ]) {
        Popup.setNoteStates({ 0: status });
        hold(add);
        const menu = page.document.querySelector('.menu.add-menu');
        assert.equal(menu.querySelector('.add-menu-chip'), null);
        assert.equal(menu.querySelector('.add-menu-default'), null);
        assert.deepEqual(Array.from(menu.querySelectorAll('.menu-label'), item => item.textContent), expected);
        menu.querySelectorAll('.menu-item')[commitIndex].click();
        assert.equal(lastBridgeCall()[3], false);
    }

    Popup.setNoteConfig({ screenshotByDefault: true, markers: ['screenshot'] });
    Popup.setNoteStates({ 0: null });
    assert.equal(add.getAttribute('aria-label'), 'Add with picture');
    tap(add);
    assert.equal(lastBridgeCall()[3], true);
});

test('holding Add offers missing attachment fields without treating them as toggles', () => {
    Popup.setActions({ anki: true, audio: false, ankiProblem: null });
    Popup.setNoteConfig({ markers: ['expression'], offerPictureFieldSetup: true, offerAudioFieldSetup: true });
    Popup.render(state());
    const add = content.querySelector('.action-add');
    hold(add);
    const menu = page.document.querySelector('.menu.add-menu');
    const chips = [...menu.querySelectorAll('.add-menu-chip')];
    assert.equal(chips.length, 2);
    assert.ok(chips.every(chip => !chip.hasAttribute('aria-pressed')));
    assert.equal(menu.querySelector('.add-menu-default'), null);
    chips[0].click();
    assert.deepEqual(lastBridgeCall(), ['onOpenApp']);
    assert.equal(page.document.querySelector('.menu.add-menu'), null);
});

test('when sentenceAudioEligible is true, hold menu offers picture and audio chips with independent combinations', () => {
    Popup.setActions({ anki: true, audio: false, ankiProblem: null });
    Popup.setNoteConfig({ screenshotByDefault: true, editorByDefault: true, sentenceAudioEligible: true, markers: ['screenshot', 'sentence-audio'] });
    Popup.render(state());
    const [first] = content.querySelectorAll('.action-add');

    for (const [wantPic, wantAudio] of [[false, false], [true, false], [false, true], [true, true]]) {
        Popup.setNoteStates({ 0: null });
        hold(first);
        const menu = page.document.querySelector('.menu.add-menu');
        const picChip = menu.querySelector('[data-attachment="picture"]');
        const audioChip = menu.querySelector('[data-attachment="audio"]');
        assert.ok(picChip && audioChip);
        if (!wantPic) picChip.click();
        if (!wantAudio) audioChip.click();
        assert.equal(menu.querySelector('.add-menu-default').disabled, wantPic && wantAudio);
        menu.querySelector('.menu-item').click();
        assert.deepEqual(lastBridgeCall().slice(3), [wantPic, false, wantAudio]);
    }
});

test('a broken Anki setup shows a grey button with the reason', () => {
    Popup.setActions({ anki: true, audio: false, ankiProblem: 'The note type is gone' });
    Popup.render(state());
    const add = content.querySelector('.action-add');
    assert.ok(add.classList.contains('unavailable'));
    assert.equal(add.getAttribute('aria-label'), 'The note type is gone');
    add.click();
    const box = content.querySelector('.note-problem');
    assert.match(box.textContent, /The note type is gone/);
    box.querySelector('button').click();
    assert.deepEqual(lastBridgeCall(), ['onOpenApp']);
    add.click();
    assert.equal(content.querySelector('.note-problem'), null);
});

test('links push a view and back restores the previous one', () => {
    Popup.render(state());
    const back = page.document.getElementById('back');
    assert.equal(back.hidden, true);
    Popup.push(state({ source: { text: '犬', matched: 1 }, results: [result('犬', 'いぬ')] }));
    assert.equal(back.hidden, false);
    assert.equal(content.querySelectorAll('article.entry').length, 1);
    back.click();
    assert.equal(back.hidden, true);
    assert.equal(content.querySelectorAll('article.entry').length, 2);
    // The note buttons were drawn anew, so the app marks them again.
    assert.deepEqual(lastBridgeCall(), ['onViewRestored']);
});

test('updates redraw only the header when the results are the same', () => {
    Popup.render(state({ pending: true }));
    const first = content.querySelector('article.entry');
    assert.equal(page.document.getElementById('spinner').hidden, false);
    Popup.update(state({ pending: false, engine: 'Lens' }));
    assert.equal(content.querySelector('article.entry'), first);
    assert.equal(page.document.getElementById('spinner').hidden, true);
    assert.equal(page.document.getElementById('engine').getAttribute('aria-label'), 'Lens');
    assert.equal(page.document.getElementById('engine').dataset.engineKind, 'lens');
    Popup.update(state({ results: [result('好き', 'すき')] }));
    assert.notEqual(content.querySelector('article.entry'), first);
});

test('kanji entries list readings and statistics', () => {
    Popup.render({
        theme: 'light',
        kanji: {
            character: '猫',
            entries: [{ dictionary: 'KANJIDIC', onyomi: 'ビョウ', kunyomi: 'ねこ', definitions: ['cat'], stats: { strokes: '11' } }],
        },
        labels: { onyomi: 'On', stat_strokes: 'Strokes' },
    });
    assert.equal(content.querySelector('.kanji-character').textContent, '猫');
    assert.equal(content.querySelector('.kanji-readings').textContent, 'ビョウ');
    assert.equal(content.querySelector('.frequency').textContent, 'Strokes11');
});

test('a character entry shows its tags, and a tap opens a tag note', () => {
    Popup.render({
        theme: 'light',
        kanji: { character: '國', lang: 'ko', entries: [{ dictionary: 'Unihan Hanja', onyomi: '국', tags: '교육용 인명용', definitions: ['nation'] }] },
        labels: {},
    });
    Popup.setTagNotes([{ dictionary: 'Unihan Hanja', notes: { 교육용: 'On the list of basic hanja for education (2007)' } }]);
    const tags = [...content.querySelectorAll('.kanji-tags .tag')];
    assert.deepEqual(tags.map(tag => tag.textContent), ['교육용', '인명용']);
    tags[0].click();
    assert.equal(page.document.getElementById('info-text').textContent, 'On the list of basic hanja for education (2007)');
});

test("a region chip of another language's region shows its label, and a tap opens nothing", () => {
    const glossaries = [{ dictionary: 'Wiktionary vi-en', definitionTags: 'n 🇧🇷🎯 🇺🇸', content: JSON.stringify(['aunt']) }];
    Popup.render(state({ results: [{ matched: 'o', term: { expression: 'o', reading: '', glossaries } }] }));
    Popup.setTagNotes([{
        dictionary: 'Wiktionary vi-en',
        notes: { n: 'noun', '🇺🇸': 'US' },
        labels: { '🇧🇷🎯': 'Central Vietnam' },
    }]);
    const tags = [...content.querySelectorAll('.definition .tag')];
    assert.deepEqual(tags.map(tag => tag.textContent), ['n', 'Central Vietnam', '🇺🇸']);
    assert.deepEqual(tags.map(tag => tag.classList.contains('described')), [true, false, true]);
    tags[2].click();
    assert.equal(page.document.getElementById('info-text').textContent, 'US');
});

test('a region tag inside a definition takes the same label and loses its title', () => {
    const sense = (flag, title) => ({ tag: 'span', title, data: { content: 'tag', category: 'variety' }, content: flag });
    const glossary = {
        type: 'structured-content',
        content: [{ tag: 'div', data: { content: 'tags' }, content: [sense('🇧🇷🎯', 'Central'), sense('🇺🇸', 'US')] }, 'paddy'],
    };
    const glossaries = [{ dictionary: 'Wiktionary vi-en', content: JSON.stringify([glossary]) }];
    Popup.render(state({ results: [{ matched: 'lúa', term: { expression: 'lúa', reading: '', glossaries } }] }));
    Popup.setTagNotes([{ dictionary: 'Wiktionary vi-en', notes: {}, labels: { '🇧🇷🎯': 'Central Vietnam' } }]);
    const tags = [...content.querySelectorAll('.definition-body [data-sc-content="tag"]')];
    assert.deepEqual(tags.map(tag => tag.textContent), ['Central Vietnam', '🇺🇸']);
    assert.deepEqual(tags.map(tag => tag.title), ['', 'US']);
    tags[0].click();
    assert.equal(page.document.getElementById('info').hidden, true);

    // Labels known before the lookup apply as the definition renders.
    Popup.render(state({ results: [{ matched: 'lúa', term: { expression: 'lúa', reading: '', glossaries } }] }));
    assert.equal(content.querySelector('.definition-body [data-sc-content="tag"]').textContent, 'Central Vietnam');
});

test('chinese headwords get a syllable above each character, marked with its tone', () => {
    Popup.render(state({
        source: { text: '图书馆', matched: 3, lang: 'zh-Hans' },
        results: [{ ...result('图书馆', 'túshūguǎn'), lang: 'zh-Hans' }],
    }));
    const expression = content.querySelector('.expression');
    assert.deepEqual([...expression.querySelectorAll('ruby')].map(ruby => ruby.textContent), ['图tú', '书shū', '馆guǎn']);
    assert.deepEqual([...expression.querySelectorAll('rt .syllable')].map(span => span.dataset.tone), ['2', '1', '3']);
    expression.querySelectorAll('.kanji-char')[1].dispatchEvent(new page.window.MouseEvent('click', { bubbles: true }));
    assert.deepEqual(lastBridgeCall(), ['onKanji', '书']);
});

test('cantonese headwords get a jyutping syllable above each character, marked with its tone', () => {
    Popup.render(state({
        source: { text: '我哋', matched: 2, lang: 'yue-HK' },
        results: [{ ...result('我哋', 'ngo5 dei6'), lang: 'yue-HK' }],
    }));
    const expression = content.querySelector('.expression');
    assert.equal(content.querySelector('.entry').lang, 'yue-HK');
    assert.deepEqual([...expression.querySelectorAll('ruby')].map(ruby => ruby.textContent), ['我ngo5', '哋dei6']);
    assert.deepEqual([...expression.querySelectorAll('rt .syllable')].map(span => span.dataset.tone), ['5', '6']);
});

test("russian headwords show the stressed form in the word's place", () => {
    Popup.setAppearance({ lang: 'ru' });
    Popup.render(state({ source: { text: 'кошки', matched: 5 }, results: [result('кошка', 'ко́шка')] }));
    const expression = content.querySelector('.expression');
    assert.equal(expression.textContent, 'ко́шка');
    assert.equal(expression.querySelector('ruby'), null);
});

test('a right-to-left language runs its text, headwords and readings that way and its glossary blocks by their letters', () => {
    Popup.setAppearance({ lang: 'ar' });
    const glossary = [{
        type: 'structured-content',
        content: [
            { tag: 'div', content: 'book' },
            { tag: 'div', data: { content: 'example-sentence-a' }, content: 'هذا كتاب جديد.' },
        ],
    }];
    Popup.render(state({
        source: { text: 'الكتاب جديد', matched: 6 },
        results: [{ matched: 'الكتاب', term: { expression: 'كتاب', reading: 'كِتَاب', glossaries: [{ dictionary: 'Dict', content: JSON.stringify(glossary) }] } }],
        rightToLeft: true,
    }));
    assert.equal(page.document.getElementById('source').dir, 'rtl');
    const expression = content.querySelector('.expression');
    assert.equal(expression.dir, 'rtl');
    assert.equal(expression.textContent, 'كِتَاب');
    const body = content.querySelector('.definition-body');
    assert.equal(body.dir, 'auto');
    const blocks = [...body.querySelectorAll('.gloss-sc-div')];
    assert.equal(blocks.length, 2);
    assert.ok(blocks.every(block => block.dir === 'auto'));
    // The dictionary chip, placed into the first block, has a direction of its own, so its name does not set the block's.
    assert.equal(blocks[0].querySelector('.dictionary-name').dir, 'auto');
    // A left-to-right language leaves every direction to the page.
    Popup.setAppearance({ lang: 'ja' });
    Popup.render(state());
    assert.equal(page.document.getElementById('source').getAttribute('dir'), null);
    assert.equal(content.querySelector('.expression').getAttribute('dir'), null);
    assert.equal(content.querySelector('[dir]'), null);
});

test('a persian latin reading follows the word in its own direction and is left out of a copied selection', () => {
    Popup.setAppearance({ lang: 'fa' });
    Popup.render(state({
        source: { text: 'مجازی است', matched: 5 },
        results: [result('مجازی', 'majâzi'), result('است', '')],
        rightToLeft: true,
    }));
    const [first, second] = content.querySelectorAll('.entry-head');
    const expression = first.querySelector('.expression');
    assert.equal(expression.textContent, 'مجازی');
    assert.equal(expression.dir, 'rtl');
    assert.equal(expression.querySelector('ruby'), null);
    const reading = first.querySelector('.reading-after');
    assert.equal(reading.textContent, 'majâzi');
    assert.equal(reading.dir, 'ltr');
    assert.equal(reading.previousElementSibling, expression);
    // Without a reading nothing follows the word.
    assert.equal(second.querySelector('.reading-after'), null);
    const css = readFileSync(new URL('../../main/assets/popup/popup.css', import.meta.url), 'utf8');
    assert.match(css, /\.copying \.reading-after \{\s*display: none;/);
    // Arabic draws its vowelled reading in the word's place, with nothing after it.
    Popup.setAppearance({ lang: 'ar' });
    Popup.render(state({ source: { text: 'كتاب', matched: 4 }, results: [result('كتاب', 'كِتَاب')], rightToLeft: true }));
    assert.equal(content.querySelector('.reading-after'), null);
});

test('chinese character readings are marked with their tones', () => {
    Popup.render({
        theme: 'light',
        source: { text: '行', matched: 1, lang: 'zh-Hans' },
        kanji: { character: '行', lang: 'zh-Hans', entries: [{ dictionary: 'Hanzi', onyomi: 'xíng háng', definitions: ['walk'] }] },
        labels,
    });
    const readings = content.querySelector('.kanji-readings');
    assert.equal(readings.textContent, 'xíng、háng');
    assert.deepEqual([...readings.querySelectorAll('.syllable')].map(span => span.dataset.tone), ['2', '2']);
});

test('a script tag gives the source, its entries and a character view their glyph forms', () => {
    Popup.render(state({
        source: { text: '電腦', matched: 2, lang: 'zh-Hant' },
        results: [{ ...result('電腦', 'diànnǎo'), lang: 'zh-Hant' }, result('電', 'diàn')],
    }));
    const source = page.document.getElementById('source');
    assert.equal(source.lang, 'zh-Hant');
    const entries = content.querySelectorAll('article.entry');
    assert.equal(entries[0].lang, 'zh-Hant');
    assert.equal(entries[1].hasAttribute('lang'), false);

    Popup.render(state());
    assert.equal(source.hasAttribute('lang'), false);

    Popup.render({
        theme: 'light',
        source: { text: '骨', matched: 1, lang: 'zh-Hans' },
        kanji: { character: '骨', lang: 'zh-Hans', entries: [{ dictionary: 'Hanzi', onyomi: 'gǔ', definitions: ['bone'] }] },
        labels,
    });
    assert.equal(content.querySelector('.kanji-character').closest('[lang]').lang, 'zh-Hans');
});

test('appearance sets the language, fonts and custom css', () => {
    Popup.setAppearance({
        lang: 'ja',
        fontFaces: '@font-face { font-family: "Screenlate Sans"; src: local("x"); }',
        fontFamily: '"Screenlate Sans", sans-serif',
        fontSize: 18,
        customCss: '.tag { color: red }',
    });
    const root = page.document.documentElement;
    assert.equal(root.lang, 'ja');
    assert.equal(root.style.getPropertyValue('--font-family'), '"Screenlate Sans", sans-serif');
    assert.equal(root.style.getPropertyValue('--font-size-no-units'), '18');
    assert.match(page.document.getElementById('font-faces').textContent, /Screenlate Sans/);
    assert.equal(page.document.getElementById('custom-css').textContent, '.tag { color: red }');
    const styles = [...page.document.head.querySelectorAll('style')].map(style => style.id);
    assert.ok(styles.indexOf('custom-css') > styles.indexOf('dictionary-styles'));
});

test('the chosen font is loaded for the sample text', () => {
    const loads = [];
    page.window.document.fonts = { load: (font, text) => { loads.push([font, text]); return Promise.resolve([]); } };
    Popup.setAppearance({ fontFamily: '"Screenlate Chosen", sans-serif', preload: 'Screenlate Chosen', preloadText: 'あ漢' });
    assert.deepEqual(loads, [['1em "Screenlate Chosen"', 'あ漢']]);
});

const heavier = (extra = {}) => ({
    lang: 'ja',
    fontFamily: '"Screenlate Sans", sans-serif',
    textWeight: 600,
    textStroke: 0.02,
    textScope: 'script',
    scriptPattern: '[\\u{3000}-\\u{30FF}\\u{4E00}-\\u{9FFF}]',
    ...extra,
});

/** Lets the page's mutation observer run. */
const settle = () => new Promise(resolve => setTimeout(resolve, 0));

const runs = node => [...node.querySelectorAll('.script-run')].map(span => span.textContent);

test('heavier text wraps runs of the script as they arrive', async () => {
    Popup.setAppearance(heavier());
    Popup.render(state({ results: [result('猫', 'ねこ', 'cat 猫舌 dog')] }));
    await settle();
    const root = page.document.documentElement;
    assert.equal(root.dataset.heavier, 'script');
    assert.equal(root.style.getPropertyValue('--text-weight'), '600');
    assert.equal(root.style.getPropertyValue('--bold-weight'), '600');
    assert.equal(root.style.getPropertyValue('--text-stroke'), '0.02');
    const body = content.querySelector('.definition-body');
    assert.deepEqual(runs(body), ['猫舌']);
    assert.equal(body.textContent.trim().endsWith('cat 猫舌 dog'), true);
    assert.ok(body.querySelector('.script-run').classList.contains('heavier'));
    assert.deepEqual(runs(page.document.getElementById('source')), ['猫', 'が好き']);

    // Text drawn later is marked too, and a kanji in the word still opens its entry.
    Popup.push(state({ source: { text: '犬', matched: 1 }, results: [result('犬', 'いぬ')] }));
    await settle();
    assert.deepEqual(runs(page.document.getElementById('source')), ['犬']);
    content.querySelector('.kanji-char .script-run').dispatchEvent(new page.window.MouseEvent('click', { bubbles: true }));
    assert.deepEqual(lastBridgeCall(), ['onKanji', '犬']);
});

test('heavier text leaves fields, graphs and bold text as they are', async () => {
    Popup.setAppearance(heavier());
    Popup.render(state());
    await settle();
    const extra = page.document.createElement('div');
    extra.innerHTML = '<textarea>猫</textarea><svg><text>猫</text></svg><b style="font-weight: 700">太字</b>';
    content.append(extra);
    await settle();
    assert.deepEqual(runs(extra), ['太字']);
    // The bold word is already heavier than the chosen weight: only the outline applies.
    assert.equal(extra.querySelector('.script-run').classList.contains('heavier'), false);
    assert.equal(extra.querySelector('textarea').value, '猫');
});

test('heavier text reads a shared parent weight once per mutation pass', async () => {
    Popup.setAppearance(heavier());
    Popup.render(state());
    await settle();
    const parent = page.document.createElement('span');
    parent.style.fontWeight = '700';
    parent.append('猫', '犬');
    const computed = page.window.getComputedStyle;
    let reads = 0;
    page.window.getComputedStyle = node => {
        if (node === parent) reads++;
        return computed.call(page.window, node);
    };
    try {
        content.append(parent);
        await settle();
        assert.deepEqual(runs(parent), ['猫', '犬']);
        assert.equal(parent.querySelectorAll('.heavier').length, 0);
        assert.equal(reads, 1);
    } finally {
        page.window.getComputedStyle = computed;
    }
});

test('heavier text is looked at again when the custom css changes', async () => {
    Popup.setAppearance(heavier());
    Popup.render(state({ results: [result('猫', 'ねこ', 'cat 猫舌 dog')] }));
    await settle();
    const heavy = () => content.querySelector('.definition-body .script-run').classList.contains('heavier');
    assert.equal(heavy(), true);
    Popup.setAppearance(heavier({ customCss: '.definition-body { font-weight: 700 }' }));
    await settle();
    assert.equal(heavy(), false);
});

test('heavier text for all text or none drops the marks', async () => {
    Popup.setAppearance(heavier());
    Popup.render(state({ results: [result('猫', 'ねこ', 'cat 猫舌 dog')] }));
    await settle();
    const body = content.querySelector('.definition-body');
    const text = body.textContent;

    Popup.setAppearance(heavier({ textScope: 'all', textWeight: 700 }));
    const root = page.document.documentElement;
    assert.equal(root.dataset.heavier, 'all');
    assert.equal(root.style.getPropertyValue('--bold-weight'), '700');
    assert.equal(page.document.querySelectorAll('.script-run').length, 0);
    assert.equal(body.textContent, text);

    Popup.setAppearance(heavier({ textWeight: 400, textStroke: 0 }));
    assert.equal(root.dataset.heavier, '');
    Popup.render(state());
    await settle();
    assert.equal(page.document.querySelectorAll('.script-run').length, 0);
});

test('the definition copy button shows when copying is on and copies its dictionary', () => {
    const entry = result('猫', 'ねこ', 'cat');
    entry.term.glossaries.push({ dictionary: 'Other', content: JSON.stringify(['kitty']) });
    Popup.render(state({ results: [entry] }));
    const buttons = content.querySelectorAll('.copy-definition');
    assert.equal(buttons.length, 2);
    assert.equal(buttons[0].previousElementSibling.className, 'dictionary-name');
    buttons[0].click();
    assert.equal(page.calls.filter(call => call[0] === 'onCopyDefinition').length, 0);
    Popup.setAppearance({ definitionCopy: 'meanings' });
    assert.equal(page.document.documentElement.dataset.definitionCopy, 'meanings');
    buttons[1].click();
    assert.deepEqual(lastBridgeCall(), ['onCopyDefinition', 'kitty', '']);
    Popup.setAppearance({ definitionCopy: 'all' });
    buttons[0].click();
    assert.deepEqual(lastBridgeCall(), ['onCopyDefinition', 'cat', 'cat']);
});

test('the page language picks the markup rules of the copied meanings', () => {
    const entry = result('猫', 'ねこ', 'cat');
    entry.term.glossaries[0].content = JSON.stringify(['ねこ【猫】\n〘n〙 cat']);
    Popup.render(state({ results: [entry] }));
    const button = content.querySelector('.copy-definition');
    Popup.setAppearance({ lang: 'ja', definitionCopy: 'meanings' });
    button.click();
    assert.equal(lastBridgeCall()[1], 'cat');
    Popup.setAppearance({ lang: '', definitionCopy: 'meanings' });
    button.click();
    assert.equal(lastBridgeCall()[1], 'ねこ【猫】; 〘n〙 cat');
});

test('dictionary styles are scoped to their dictionary', () => {
    Popup.setStyles([{ dictionary: 'Dict [1]', css: '.x { color: blue }' }]);
    assert.match(page.document.getElementById('dictionary-styles').textContent, /Dict \[1\]/);
});

test('note data for the duplicate check', () => {
    Popup.render(state());
    const values = JSON.parse(JSON.stringify(Popup.allNoteData(['expression', 'reading'])));
    assert.deepEqual(values, [{ expression: '猫', reading: 'ねこ' }, { expression: '猫舌', reading: 'ねこじた' }]);
    assert.deepEqual(JSON.parse(JSON.stringify(Popup.terms())), [['猫', 'ねこ'], ['猫舌', 'ねこじた']]);
});

function detailed() {
    return {
        matched: '食べた',
        deinflected: '食べる',
        trace: [
            { name: '-た', label: '', description: 'Past tense.' },
            { name: 'n-slang', label: '', description: '' },
        ],
        term: {
            expression: '食べる',
            reading: 'たべる',
            frequencies: [
                { dictionary: 'Jiten', values: [{ value: 500, displayValue: '' }] },
                { dictionary: 'JPDB [2]', values: [{ value: 700, displayValue: '700㋕' }] },
            ],
            pitches: [
                { dictionary: 'Kanjium', pitches: [{ position: 2 }] },
                { dictionary: 'NHK', pitches: [{ position: 2 }, { position: 0 }] },
            ],
            glossaries: [{ dictionary: 'Dict [1]', content: JSON.stringify(['to eat']) }],
        },
    };
}

test('details sit in one row: inflection, the first frequency and distinct accents', () => {
    Popup.render(state({ results: [detailed()], labels: { ...labels, pitchDictionaries: 'Pitch from' } }));
    const head = content.querySelector('.entry-head');
    const row = head.querySelector('.entry-info');
    assert.ok(row);
    assert.equal(row.querySelectorAll('.frequency').length, 1);
    assert.equal(row.querySelector('.frequency').textContent, 'J500');
    assert.equal(row.querySelectorAll('.pitch-item').length, 2);
    assert.equal(row.querySelector('.pitch-dictionary'), null);

    row.querySelector('.frequency-more').click();
    assert.deepEqual([...row.querySelectorAll('.frequency')].map(chip => chip.textContent), ['Jiten500', 'JPDB700㋕']);
    assert.equal(row.querySelector('.frequency-more').textContent, '−');
});

const chips = row => [...row.querySelectorAll('.frequency')].map(chip => chip.textContent);

function frequent(frequencies) {
    const result = detailed();
    result.term.frequencies = frequencies;
    result.term.pitches = [];
    return result;
}

test('one frequency value shows, the most frequent; "+N" counts the hidden values and "−" hides them again', () => {
    Popup.render(state({
        results: [frequent([
            { dictionary: 'Jiten', values: [{ value: 1066, displayValue: '1066㋕' }, { value: 39, displayValue: '39' }] },
            { dictionary: 'JPDB', values: [{ value: 120, displayValue: '120' }, { value: 4000, displayValue: '4000㋕' }] },
        ])],
    }));
    const row = content.querySelector('.entry-info');
    assert.deepEqual(chips(row), ['J39']);
    const more = row.querySelector('.frequency-more');
    assert.equal(more.textContent, '+3');

    more.click();
    assert.deepEqual(chips(row), ['Jiten39, 1066㋕', 'JPDB120, 4000㋕']);
    const less = row.querySelector('.frequency-more');
    assert.equal(less.textContent, '−');
    assert.equal(row.lastElementChild.lastElementChild, less);

    less.click();
    assert.deepEqual(chips(row), ['J39']);
    assert.equal(row.querySelector('.frequency-more').textContent, '+3');
});

test('a long dictionary name shows its first letter until the chip is tapped; "+N" shows the first one whole', () => {
    Popup.render(state({
        results: [frequent([
            { dictionary: 'BCCWJ', values: [{ value: 39, displayValue: '' }] },
            { dictionary: 'wordfreq zh [2026]', values: [{ value: 120, displayValue: '' }] },
            { dictionary: 'NieR', values: [{ value: 5, displayValue: '' }] },
            { dictionary: '国語辞典', values: [{ value: 7, displayValue: '' }] },
            { dictionary: '頻度', values: [{ value: 8, displayValue: '' }] },
        ])],
    }));
    const row = content.querySelector('.entry-info');
    assert.deepEqual(chips(row), ['B39']);
    const first = row.querySelector('.frequency');
    assert.equal(first.getAttribute('aria-label'), 'BCCWJ 39');
    first.click();
    assert.deepEqual(chips(row), ['BCCWJ39']);
    first.click();
    assert.deepEqual(chips(row), ['B39']);

    row.querySelector('.frequency-more').click();
    assert.deepEqual(chips(row), ['BCCWJ39', 'W120', 'NieR5', '国7', '頻度8']);
    const expanded = [...row.querySelectorAll('.frequency')];
    expanded[1].click();
    assert.deepEqual(chips(row), ['BCCWJ39', 'wordfreq zh120', 'NieR5', '国7', '頻度8']);
    assert.equal(expanded[2].tagName, 'SPAN');

    Popup.render(state({ results: [frequent([{ dictionary: 'BCCWJ', values: [{ value: 39, displayValue: '' }] }])] }));
    assert.deepEqual(chips(content.querySelector('.entry-info')), ['B39']);
});

test('the first letter of a long dictionary name follows the case rules of the page language', () => {
    const initial = lang => {
        Popup.setAppearance({ lang });
        Popup.render(state({ results: [frequent([{ dictionary: 'ingilizce sıklık', values: [{ value: 3, displayValue: '' }] }])] }));
        return chips(content.querySelector('.entry-info'))[0];
    };
    assert.equal(initial('tr'), 'İ3');
    assert.equal(initial('en'), 'I3');
    assert.equal(initial(''), 'I3');
    Popup.setAppearance({ lang: 'ja' });
});

test('a kana value alone in its dictionary needs no "+N"', () => {
    Popup.render(state({ results: [frequent([{ dictionary: 'Jiten', values: [{ value: 10, displayValue: '10㋕' }] }])] }));
    const row = content.querySelector('.entry-info');
    assert.deepEqual(chips(row), ['J10㋕']);
    assert.equal(row.querySelector('.frequency-more'), null);
});

test('a dictionary counting occurrences shows its highest value first; values without a number go last', () => {
    Popup.setFrequencyConfig({ Counts: 'occurrence-based' }, '');
    Popup.render(state({
        results: [frequent([
            { dictionary: 'Counts', values: [{ value: 3, displayValue: '' }, { value: 0, displayValue: '★' }, { value: 90, displayValue: '' }] },
        ])],
    }));
    const row = content.querySelector('.entry-info');
    assert.deepEqual(chips(row), ['C90']);
    row.querySelector('.frequency-more').click();
    assert.deepEqual(chips(row), ['Counts90, 3, ★']);
});

function accented(positions) {
    const result = detailed();
    result.term.frequencies = [];
    result.term.pitches = [{ dictionary: 'Kanjium', pitches: positions.map(position => ({ position })) }];
    return result;
}

test('two accents both show; three or more show the first, "+N" the rest and "−" hides them again', () => {
    Popup.render(state({ results: [accented([0, 2])] }));
    let row = content.querySelector('.entry-info');
    assert.equal(row.querySelectorAll('.pitch-item').length, 2);
    assert.equal(row.querySelector('.pitch-more'), null);

    Popup.render(state({ results: [accented([0, 2, 3, 1])] }));
    row = content.querySelector('.entry-info');
    const positions = () => [...row.querySelectorAll('.pitch-position')].map(item => item.textContent);
    assert.deepEqual(positions(), ['[0]']);
    const more = row.querySelector('.pitch-more');
    assert.equal(more.textContent, '+3');

    more.click();
    assert.equal(positions().length, 4);
    assert.equal(positions()[0], '[0]');
    const less = row.querySelector('.pitch-more');
    assert.equal(less.textContent, '−');

    less.click();
    assert.deepEqual(positions(), ['[0]']);
    assert.equal(row.querySelector('.pitch-more').textContent, '+3');
});

const categories = () => [...content.querySelectorAll('.pitch-item')].map(item => item.dataset.pitchCategory);

test('the word takes the type of its first accent in dictionary order, and each accent its own', () => {
    Popup.render(state({ results: [detailed()] }));
    // The colors are off until the appearance turns them on; the types are there either way.
    assert.notEqual(page.document.documentElement.dataset.pronunciationColors, 'true');
    // 食べる without word classes counts as a noun: [2] of three morae is nakadaka.
    assert.equal(content.querySelector('.expression').dataset.pitchCategory, 'nakadaka');
    assert.deepEqual(categories(), ['nakadaka', 'heiban']);

    Popup.setAppearance({ pronunciationColors: true });
    assert.equal(page.document.documentElement.dataset.pronunciationColors, 'true');
    const verb = detailed();
    verb.term.rules = 'v1';
    verb.term.pitches = [
        { dictionary: 'wty-ja-ipa', pitches: [], transcriptions: ['[ta̠be̞ɾɯ̟]'] },
        { dictionary: 'NHK', pitches: [{ position: 0 }, { position: 2 }] },
    ];
    Popup.render(state({ results: [verb] }));
    assert.equal(content.querySelector('.expression').dataset.pitchCategory, 'heiban');
    assert.deepEqual(categories(), ['heiban', 'kifuku']);
});

test('a noun is atamadaka, nakadaka or odaka by where its downstep falls, and a pattern counts like a number', () => {
    const noun = (reading, pitches) => {
        const entry = result('語', reading);
        entry.term.pitches = [{ dictionary: 'NHK', pitches }];
        return entry;
    };
    Popup.render(state({
        results: [
            noun('はし', [{ position: 1 }, { position: 2 }]),
            noun('しょくじ', [{ position: 0 }, { pattern: 'LHL' }]),
        ],
    }));
    const entries = [...content.querySelectorAll('article.entry')];
    const of = entry => [...entry.querySelectorAll('.pitch-item')].map(item => item.dataset.pitchCategory);
    assert.equal(entries[0].querySelector('.expression').dataset.pitchCategory, 'atamadaka');
    assert.deepEqual(of(entries[0]), ['atamadaka', 'odaka']);
    // しょくじ is three morae; LHL falls after the second.
    assert.equal(entries[1].querySelector('.expression').dataset.pitchCategory, 'heiban');
    assert.deepEqual(of(entries[1]), ['heiban', 'nakadaka']);
});

test('a word without pitch accents has no type', () => {
    Popup.setAppearance({ pronunciationColors: true });
    Popup.render(state());
    assert.equal(content.querySelector('.expression').dataset.pitchCategory, undefined);
    assert.equal(content.querySelector('.pitch-item'), null);
});

test('the first rule chain shows, "+N" reveals the others and "−" hides them again', () => {
    const result = detailed();
    result.otherTraces = [[{ name: 'past', label: '', description: '' }], [], [{ name: 'past participle', label: '', description: '' }]];
    Popup.render(state({ results: [result] }));
    const row = content.querySelector('.entry-info');
    const chains = () => [...row.querySelectorAll('.inflection')].map(chain => chain.textContent);
    assert.deepEqual(chains(), ['-た«n-slang']);
    // An empty chain is not counted.
    const more = row.querySelector('.inflection-more');
    assert.equal(more.textContent, '+2');

    more.click();
    assert.deepEqual(chains(), ['-た«n-slang', 'past', 'past participle']);
    row.querySelector('.inflection-more').click();
    assert.deepEqual(chains(), ['-た«n-slang']);

    Popup.render(state({ results: [detailed()] }));
    assert.equal(content.querySelector('.inflection-more'), null);
});

test('distinct transcriptions show like accents and open their dictionaries in the panel', () => {
    const result = detailed();
    result.term.frequencies = [];
    result.term.pitches = [
        { dictionary: 'wty-en-ipa', pitches: [], transcriptions: ['/ˈwɔːtə/', '/ˈwɔtɚ/'] },
        { dictionary: 'Other IPA', pitches: [], transcriptions: ['/ˈwɔtɚ/'] },
    ];
    Popup.render(state({ results: [result], labels: { ...labels, transcriptionDictionaries: 'Transcription from' } }));
    const row = content.querySelector('.entry-info');
    const shown = () => [...row.querySelectorAll('.transcription')].map(chip => chip.textContent);
    assert.deepEqual(shown(), ['/ˈwɔːtə/', '/ˈwɔtɚ/']);
    assert.equal(row.querySelector('.pitch-item'), null);

    row.querySelectorAll('.transcription')[1].click();
    assert.equal(page.document.getElementById('info-title').textContent, 'Transcription from');
    assert.equal(page.document.getElementById('info-text').textContent, 'wty-en-ipa\nOther IPA');

    result.term.pitches = [{ dictionary: 'wty-en-ipa', transcriptions: ['/a/', '/b/', '/c/'] }];
    Popup.render(state({ results: [result] }));
    const again = content.querySelector('.entry-info');
    assert.deepEqual([...again.querySelectorAll('.transcription')].map(chip => chip.textContent), ['/a/']);
    assert.equal(again.querySelector('.pitch-more').textContent, '+2');
});

test('phonetic transcriptions keep their font when the page uses another script font', () => {
    const style = page.document.createElement('style');
    style.textContent = readFileSync(new URL('../../main/assets/popup/popup.css', import.meta.url), 'utf8');
    page.document.head.append(style);
    Popup.setAppearance({ lang: 'ja', fontFamily: '"Script font", sans-serif' });
    const entry = result('壊す', 'こわす');
    const ipa = '[ko̞β̞a̠sɨ]';
    entry.term.pitches = [{ dictionary: 'IPA', transcriptions: [ipa] }];

    Popup.render(state({ results: [entry] }));

    const transcription = content.querySelector('.transcription');
    assert.equal(transcription.textContent, ipa);
    assert.match(page.window.getComputedStyle(transcription).fontFamily, /Screenlate Phonetic/);
    assert.equal(page.document.documentElement.style.getPropertyValue('--font-family'), '"Script font", sans-serif');
});

const ENGLISH_REGIONS = [{ id: 'us', codes: ['us'] }, { id: 'uk', codes: ['uk', 'gb'] }, { id: 'other', codes: [] }];

function transcribed(transcriptions, transcriptionRegions) {
    const result = detailed();
    result.term.frequencies = [];
    result.term.pitches = [{ dictionary: 'wty-en-ipa', transcriptions, transcriptionRegions }];
    return result;
}

const transcriptionTexts = row => [...row.querySelectorAll('.transcription')].map(chip => chip.textContent);

test('transcriptions show their regions and follow the order of the audio regions, those without one last', () => {
    Popup.setNoteConfig({ markers: null, frequencyModes: {}, regions: ENGLISH_REGIONS });
    Popup.render(state({
        results: [transcribed(['/none/', '/au/', '/uk/', '/us-uk/', '/us/'], [[], ['au'], ['gb'], ['gb', 'us'], ['us']])],
    }));
    const row = content.querySelector('.entry-info');
    assert.deepEqual(transcriptionTexts(row), ['USUK/us-uk/']);

    row.querySelector('.pitch-more').click();
    assert.deepEqual(transcriptionTexts(row), ['USUK/us-uk/', 'US/us/', 'UK/uk/', 'AU/au/', '/none/']);
    assert.deepEqual([...row.querySelectorAll('.transcription-region')].map(span => span.textContent).slice(0, 2), ['US', 'UK']);
});

test('the user order of the audio regions comes first', () => {
    Popup.setNoteConfig({ markers: null, frequencyModes: {}, regions: [ENGLISH_REGIONS[1], ENGLISH_REGIONS[0], ENGLISH_REGIONS[2]] });
    Popup.render(state({ results: [transcribed(['/us/', '/uk/'], [['us'], ['gb']])] }));

    assert.deepEqual(transcriptionTexts(content.querySelector('.entry-info')), ['UK/uk/', 'US/us/']);
});

test('without audio regions the codes label the transcriptions in the dictionary order', () => {
    Popup.setNoteConfig({ markers: null, frequencyModes: {} });
    Popup.render(state({ results: [transcribed(['/ca/', '/none/'], [['ca'], []])] }));

    assert.deepEqual(transcriptionTexts(content.querySelector('.entry-info')), ['CA/ca/', '/none/']);

    // One without a region first stays first: Arabic's standard form before the Egyptian one.
    Popup.render(state({ results: [transcribed(['/ki.taːb/', '[keˈtæːb]'], [[], ['eg']])] }));
    const row = content.querySelector('.entry-info');
    row.querySelector('.pitch-more')?.click();
    assert.deepEqual(transcriptionTexts(row), ['/ki.taːb/', 'EG[keˈtæːb]']);
});

test('a long list of transcriptions opens five, then all of them', () => {
    const many = Array.from({ length: 8 }, (_, i) => `/t${i}/`);
    Popup.render(state({ results: [transcribed(many)], labels: { ...labels, showAll: 'Show all' } }));
    const row = content.querySelector('.entry-info');
    assert.deepEqual(transcriptionTexts(row), ['/t0/']);
    assert.equal(row.querySelector('.pitch-more').textContent, '+7');

    row.querySelector('.pitch-more').click();
    assert.deepEqual(transcriptionTexts(row), many.slice(0, 5));
    const toggles = [...row.querySelectorAll('.pitch-more')];
    assert.deepEqual(toggles.map(button => button.textContent), ['Show all', '−']);

    toggles[0].click();
    assert.deepEqual(transcriptionTexts(row), many);
    assert.deepEqual([...row.querySelectorAll('.pitch-more')].map(button => button.textContent), ['−']);

    row.querySelector('.pitch-more').click();
    assert.deepEqual(transcriptionTexts(row), ['/t0/']);
});

test('five transcriptions or fewer need no "Show all"', () => {
    Popup.render(state({ results: [transcribed(['/a/', '/b/', '/c/', '/d/', '/e/'])], labels: { ...labels, showAll: 'Show all' } }));
    const row = content.querySelector('.entry-info');

    row.querySelector('.pitch-more').click();
    assert.equal(transcriptionTexts(row).length, 5);
    assert.deepEqual([...row.querySelectorAll('.pitch-more')].map(button => button.textContent), ['−']);
});

test('an inflection step or an accent opens the info panel', () => {
    Popup.render(state({ results: [detailed()], labels: { ...labels, pitchDictionaries: 'Pitch from' } }));
    const info = page.document.getElementById('info');
    assert.equal(info.hidden, true);
    const steps = content.querySelectorAll('.inflection-step');
    assert.equal(steps.length, 2);
    assert.ok(content.querySelector('.inflection-icon svg'));
    // A rule without a description is plain text.
    assert.equal(steps[1].tagName, 'SPAN');
    steps[0].click();
    assert.equal(info.hidden, false);
    assert.equal(page.document.getElementById('info-title').textContent, '-た');
    assert.equal(page.document.getElementById('info-text').textContent, 'Past tense.');

    content.querySelector('.pitch-item').click();
    assert.equal(page.document.getElementById('info-title').textContent, 'Pitch from');
    assert.equal(page.document.getElementById('info-text').textContent, 'Kanjium\nNHK');

    page.document.getElementById('info-close').click();
    assert.equal(info.hidden, true);
});

test('a label replaces the rule name and a new view closes the panel', () => {
    const result = detailed();
    result.trace = [{ name: 'passive', label: 'страдательная', description: 'Описание.' }];
    Popup.render(state({ results: [result] }));
    const step = content.querySelector('.inflection-step');
    assert.equal(step.textContent, 'страдательная');
    step.click();
    assert.equal(page.document.getElementById('info').hidden, false);
    Popup.render(state());
    assert.equal(page.document.getElementById('info').hidden, true);
});

test('the dictionary chip goes after a list marker and before tags, never inside a tag', () => {
    const list = {
        type: 'structured-content',
        content: { tag: 'ul', content: [{ tag: 'li', content: [{ tag: 'span', content: 'aux' }, ' will not'] }] },
    };
    const glossary = (dictionary, content, definitionTags = '') =>
        ({ matched: 'a', term: { expression: 'a', reading: 'a', glossaries: [{ dictionary, definitionTags, content: JSON.stringify(content) }] } });
    Popup.render(state({ results: [glossary('List', [list]), glossary('Tagged', ['one'], 'n')] }));
    const [listed, tagged] = content.querySelectorAll('.dictionary-name');
    // Inside the first list item, so the item's marker stays in front of it.
    assert.equal(listed.closest('li').textContent, 'Listaux will not');
    // The copy button moves with the chip.
    assert.equal(listed.nextElementSibling.className, 'copy-definition');
    assert.equal(listed.nextElementSibling.nextElementSibling.textContent, 'aux');
    // Definition tags already start a line of text: the chip goes in front of them.
    assert.equal(tagged.nextElementSibling.nextElementSibling.className, 'tags');
});

test('dictionary chips in many definitions are placed without alternating style reads and DOM writes', () => {
    const mutations = new page.window.MutationObserver(() => {});
    mutations.observe(content, { childList: true, subtree: true });
    const computed = page.window.getComputedStyle;
    let read = false;
    let invalidatedReads = 0;
    page.window.getComputedStyle = node => {
        if (node.isConnected && node.closest('.definition')) {
            if (mutations.takeRecords().length && read) invalidatedReads++;
            read = true;
        }
        return computed.call(page.window, node);
    };
    try {
        Popup.render(state({ results: Array.from({ length: 12 }, (_, i) => result(`word${i}`, '', 'meaning')) }));
        assert.equal(content.querySelectorAll('.definition-body > .dictionary-name').length, 12);
        assert.equal(invalidatedReads, 0);
    } finally {
        mutations.disconnect();
        page.window.getComputedStyle = computed;
    }
});

test('a new lookup resets scrolling before replacing the laid-out entries', () => {
    Popup.render(state());
    content.scrollTop = 300;
    const mutations = new page.window.MutationObserver(() => {});
    mutations.observe(content, { childList: true, subtree: true });
    const scroll = Object.getOwnPropertyDescriptor(page.window.Element.prototype, 'scrollTop');
    let writesAfterReplacement = 0;
    Object.defineProperty(content, 'scrollTop', {
        configurable: true,
        get() { return scroll.get.call(this); },
        set(value) {
            if (mutations.takeRecords().length) writesAfterReplacement++;
            scroll.set.call(this, value);
        },
    });
    try {
        Popup.render(state({ results: [result('犬', 'いぬ')] }));
        assert.equal(content.scrollTop, 0);
        assert.equal(writesAfterReplacement, 0);
    } finally {
        mutations.disconnect();
        delete content.scrollTop;
    }
});

test('a cloud recognition failure shows ⚠, which opens its reason in the panel', () => {
    const failed = { ocrError: 'Cloud recognition did not answer.', labels: { ...labels, ocrError: 'Cloud recognition' } };
    Popup.render(state());
    const warning = page.document.getElementById('ocr-error');
    assert.equal(warning.hidden, true);

    Popup.update(state(failed));
    assert.equal(warning.hidden, false);
    warning.click();
    assert.equal(page.document.getElementById('info').hidden, false);
    assert.equal(page.document.getElementById('info-title').textContent, 'Cloud recognition');
    assert.equal(page.document.getElementById('info-text').textContent, 'Cloud recognition did not answer.');
});

test('without the header ⚠ sits before the close button of the first entry', () => {
    const failed = { hideSource: true, ocrError: 'Offline.', labels: { ...labels, ocrError: 'Cloud recognition' } };
    Popup.render(state({ hideSource: true }));
    assert.equal(content.querySelector('.ocr-warning'), null);

    // The final result may only update the header: the entry still gets its ⚠.
    Popup.update(state(failed));
    const actions = content.querySelector('article.entry .entry-actions');
    assert.ok(actions.firstChild.classList.contains('ocr-warning'));
    assert.ok(actions.firstChild.nextSibling.classList.contains('action-close'));
    actions.firstChild.click();
    assert.equal(page.document.getElementById('info-text').textContent, 'Offline.');

    Popup.update(state({ hideSource: true }));
    assert.equal(content.querySelector('.ocr-warning'), null);
});

test('a tag with a description opens it in the panel, one without stays plain', () => {
    const glossary = (dictionary, content, definitionTags) =>
        ({ matched: 'a', term: { expression: 'a', reading: 'a', glossaries: [{ dictionary, definitionTags, content: JSON.stringify(content) }] } });
    Popup.render(state({ results: [glossary('JMdict', ['one'], 'n vs')] }));
    Popup.setTagNotes([{ dictionary: 'JMdict', notes: { n: 'noun (common) (futsuumeishi)' } }]);
    const [noun, suru] = content.querySelectorAll('.tag');
    assert.ok(noun.classList.contains('described'));
    assert.equal(suru.classList.contains('described'), false);

    suru.click();
    assert.equal(page.document.getElementById('info').hidden, true);
    noun.click();
    assert.equal(page.document.getElementById('info').hidden, false);
    assert.equal(page.document.getElementById('info-title').textContent, 'n');
    assert.equal(page.document.getElementById('info-text').textContent, 'noun (common) (futsuumeishi)');
});

test('a structured-content label with a title opens the title in the panel', () => {
    const content_ = {
        type: 'structured-content',
        content: [
            { tag: 'span', title: 'noun (common) (futsuumeishi)', content: 'noun' },
            { tag: 'span', title: 'same', content: 'same' },
            ' library',
        ],
    };
    Popup.render(state({ results: [{ matched: 'a', term: { expression: 'a', reading: 'a', glossaries: [{ dictionary: 'Jitendex', content: JSON.stringify([content_]) }] } }] }));
    const [label, plain] = content.querySelectorAll('.definition-body .gloss-sc-span[title]');
    plain.click();
    assert.equal(page.document.getElementById('info').hidden, true);
    label.click();
    assert.equal(page.document.getElementById('info-title').textContent, 'noun');
    assert.equal(page.document.getElementById('info-text').textContent, 'noun (common) (futsuumeishi)');
    // The dictionary chip's title is its full name, not a description.
    page.document.getElementById('info').hidden = true;
    content.querySelector('.dictionary-name').click();
    assert.equal(page.document.getElementById('info').hidden, true);
});

test('a selection in the entries offers Copy, which sends the text without furigana', () => {
    const ruby = {
        type: 'structured-content',
        content: [{ tag: 'ruby', content: ['猫', { tag: 'rt', content: 'ねこ' }] }, ' is a cat'],
    };
    Popup.render(state({ results: [{ matched: '猫', term: { expression: '猫', reading: 'ねこ', glossaries: [{ dictionary: 'Dict', content: JSON.stringify([ruby]) }] } }] }));
    const copy = page.document.querySelector('.selection-copy');
    assert.equal(copy.hidden, true);
    // jsdom has no layout: provide geometry and run each queued paint explicitly.
    let measures = 0;
    page.window.Range.prototype.getBoundingClientRect = () => {
        measures++;
        return { top: 100, bottom: 120, left: 10, right: 60 };
    };
    content.getBoundingClientRect = () => ({ top: 40, bottom: 400, left: 0, right: 300 });
    const frames = [];
    page.window.requestAnimationFrame = callback => frames.push(callback);

    const range = page.document.createRange();
    range.selectNodeContents(content.querySelector('.definition-body'));
    const selection = page.window.getSelection();
    selection.removeAllRanges();
    selection.addRange(range);
    page.document.dispatchEvent(new page.window.Event('selectionchange'));
    content.dispatchEvent(new page.window.Event('scroll'));
    content.dispatchEvent(new page.window.Event('scroll'));
    assert.equal(copy.hidden, true);
    assert.equal(frames.length, 1);
    frames.shift()();
    assert.equal(measures, 1);
    assert.equal(copy.hidden, false);

    copy.click();
    const [name, text] = lastBridgeCall();
    assert.equal(name, 'onCopy');
    assert.match(text, /is a cat/);
    assert.equal(copy.hidden, true);
    assert.equal(page.window.getSelection().rangeCount, 0);

    selection.addRange(range);
    content.dispatchEvent(new page.window.Event('scroll'));
    selection.removeAllRanges();
    assert.equal(frames.length, 1);
    frames.shift()();
    assert.equal(measures, 1);
    assert.equal(copy.hidden, true);
});

test('selection Copy stays inside the scroll pane, keeps space for a handle, and hides offscreen', () => {
    Popup.render(state());
    const copy = page.document.querySelector('.selection-copy');
    Object.defineProperties(copy, { offsetWidth: { value: 80 }, offsetHeight: { value: 32 } });
    content.getBoundingClientRect = () => ({ top: 64, bottom: 296, left: 20, right: 300 });
    let rect;
    page.window.Range.prototype.getBoundingClientRect = () => rect;
    const frames = [];
    page.window.requestAnimationFrame = callback => frames.push(callback);
    const range = page.document.createRange();
    range.selectNodeContents(content.querySelector('.definition-body'));
    page.window.getSelection().addRange(range);
    const scrollToSelection = (top, bottom) => {
        rect = { top, bottom, left: 90, right: 120 };
        content.dispatchEvent(new page.window.Event('scroll'));
        frames.shift()();
    };

    scrollToSelection(180, 214);
    assert.equal(copy.style.top, '140px');
    scrollToSelection(30, 100);
    assert.equal(copy.style.top, '132px');
    scrollToSelection(30, 275);
    assert.equal(copy.style.top, '68px');
    scrollToSelection(82, 330);
    assert.equal(copy.style.top, '260px');
    scrollToSelection(21, 64);
    assert.equal(copy.hidden, true);
    scrollToSelection(296, 340);
    assert.equal(copy.hidden, true);
});

test('inside the app the system toolbar copies, so no Copy button appears', async () => {
    Popup.configure({ embedded: true });
    Popup.render(state());
    const range = page.document.createRange();
    range.selectNodeContents(content.querySelector('.definition-body'));
    page.window.getSelection().addRange(range);
    page.document.dispatchEvent(new page.window.Event('selectionchange'));
    await new Promise(resolve => page.window.requestAnimationFrame(resolve));
    assert.equal(page.document.querySelector('.selection-copy').hidden, true);
});

test('selection copy tracks moves between entries and AI panel, skips redundant writes, and clears on panel/view close', () => {
    Popup.setAiScenarios([{ id: 'explain', title: 'Explain' }]);
    Popup.render(state({
        source: { text: '猫', matched: 1 },
        sentence: '猫がいる。',
        results: [{ matched: '猫', term: { expression: '猫', reading: 'ねこ', glossaries: [{ dictionary: 'Dict', content: '["cat"]' }] } }],
    }));
    const copy = page.document.querySelector('.selection-copy');
    const frames = new Map();
    let nextId = 1;
    let cancelled = 0;
    page.window.requestAnimationFrame = callback => {
        const id = nextId++;
        frames.set(id, callback);
        return id;
    };
    page.window.cancelAnimationFrame = id => {
        if (frames.delete(id)) cancelled++;
    };
    let rect = { top: 100, bottom: 120, left: 10, right: 60 };
    page.window.Range.prototype.getBoundingClientRect = () => rect;
    content.getBoundingClientRect = () => ({ top: 40, bottom: 180, left: 0, right: 300 });
    page.document.getElementById('ai-panel-body').getBoundingClientRect =
        () => ({ top: 180, bottom: 400, left: 0, right: 300 });

    // Open AI panel so we can select across main entries and AI panel.
    page.document.getElementById('ai-action').click();
    tap(page.document.querySelector('.ai-menu-row'));
    const aiReq = page.calls.findLast(([name]) => name === 'onAiRun')[1];
    Popup.showAiResult(aiReq, 'AI explanation text.', false, false);

    // Track style.top writes to verify unchanged geometry skips DOM style mutation.
    let topWrites = 0;
    const styleProto = Object.getPrototypeOf(copy.style);
    const origTop = Object.getOwnPropertyDescriptor(styleProto, 'top');
    Object.defineProperty(copy.style, 'top', {
        configurable: true,
        get() { return origTop.get.call(this); },
        set(v) { topWrites++; origTop.set.call(this, v); },
    });

    const selection = page.window.getSelection();
    const entryRange = page.document.createRange();
    entryRange.selectNodeContents(content.querySelector('.definition-body'));
    selection.removeAllRanges();
    selection.addRange(entryRange);
    page.document.dispatchEvent(new page.window.Event('selectionchange'));
    for (const [id, cb] of Array.from(frames)) { frames.delete(id); cb(); }
    assert.equal(copy.hidden, false);
    assert.equal(topWrites, 1);

    // Scroll with unchanged rect: no redundant style.top write.
    content.dispatchEvent(new page.window.Event('scroll'));
    for (const [id, cb] of Array.from(frames)) { frames.delete(id); cb(); }
    assert.equal(topWrites, 1);

    // Move selection into AI panel with a new rect.
    rect = { top: 200, bottom: 220, left: 20, right: 100 };
    const aiRange = page.document.createRange();
    aiRange.selectNodeContents(page.document.getElementById('ai-panel-content'));
    selection.removeAllRanges();
    selection.addRange(aiRange);
    page.document.dispatchEvent(new page.window.Event('selectionchange'));
    for (const [id, cb] of Array.from(frames)) { frames.delete(id); cb(); }
    assert.equal(copy.hidden, false);
    assert.equal(topWrites, 2);

    // Queue a frame, then close AI panel: queued rAF must be cancelled and button hidden.
    page.document.getElementById('ai-panel-body').dispatchEvent(new page.window.Event('scroll'));
    assert.equal(frames.size, 1);
    Popup.closeAiPanel();
    assert.equal(frames.size, 0);
    assert.equal(cancelled, 1);
    assert.equal(copy.hidden, true);

    // Queue a frame on main entries, then replace view via render(): queued rAF cancelled and button hidden.
    selection.removeAllRanges();
    selection.addRange(entryRange);
    page.document.dispatchEvent(new page.window.Event('selectionchange'));
    assert.equal(frames.size, 1);
    Popup.render(state({
        source: { text: '犬', matched: 1 },
        results: [{ matched: '犬', term: { expression: '犬', reading: 'いぬ', glossaries: [{ dictionary: 'Dict', content: '["dog"]' }] } }],
    }));
    assert.equal(frames.size, 0);
    assert.equal(cancelled, 2);
    assert.equal(copy.hidden, true);
});

function holdAudio(index = 0) {
    const button = content.querySelector(`.action-play[data-index="${index}"]`);
    const setTimeout = page.window.setTimeout;
    page.window.setTimeout = callback => {
        callback();
        return 0;
    };
    try {
        tap(button);
    } finally {
        page.window.setTimeout = setTimeout;
    }
    const [method, view, request] = lastBridgeCall();
    assert.equal(method, 'onAudioMenu');
    return { view, request };
}

test('holding and releasing audio only opens the menu, even if no sources have a recording', () => {
    Popup.setActions({ anki: false, audio: true, ankiProblem: null });
    Popup.render(state({ labels: { ...labels, audioNone: 'No audio found' } }));
    const before = page.calls.length;
    const { request } = holdAudio();
    Popup.showAudioMenu(request, [], true);
    Popup.showAudioMenu(request, [], false);
    const [, item] = page.document.querySelectorAll('.menu .menu-item');
    assert.equal(item.textContent, 'No audio found');
    assert.equal(item.disabled, true);
    item.click();
    assert.deepEqual(page.calls.slice(before).map(([method]) => method), ['onAudioMenu']);
});

test('holding audio shows a brief failure reason in the empty disabled row when provided', () => {
    Popup.setActions({ anki: false, audio: true, ankiProblem: null });
    Popup.render(state({ labels: { ...labels, audioNone: 'No audio found.' } }));
    const before = page.calls.length;
    const { request } = holdAudio();
    Popup.showAudioMenu(request, [], true);
    Popup.showAudioMenu(request, [{ label: 'No audio found (timeout).', empty: true }], false);
    const [, item] = page.document.querySelectorAll('.menu .menu-item');
    assert.equal(item.textContent, 'No audio found (timeout).');
    assert.equal(item.disabled, true);
    item.click();
    assert.deepEqual(page.calls.slice(before).map(([method]) => method), ['onAudioMenu']);
});

test('a short audio tap requests playback without opening the source list', () => {
    Popup.setActions({ anki: false, audio: true, ankiProblem: null });
    Popup.render(state());
    const before = page.calls.length;
    tap(content.querySelector('.action-play'));
    assert.deepEqual(page.calls.slice(before), [['onPlayAudio', 0, '猫', 'ねこ']]);
    assert.equal(page.document.querySelector('.menu'), null);
});

test('the first speaker menu item plays the same pronunciation as a tap', () => {
    Popup.setActions({ audio: true });
    Popup.render(state({ labels: { ...labels, listen: 'Listen' } }));
    const { request } = holdAudio(1);
    Popup.showAudioMenu(request, [], true);
    const item = page.document.querySelector('.menu .menu-item');
    assert.equal(item.textContent, 'Listen');
    item.click();
    assert.deepEqual(lastBridgeCall(), ['onPlayAudio', 1, '猫舌', 'ねこじた']);
    Popup.showAudioMenu(request, [{ id: 'a', label: 'Clip' }], false);
    assert.equal(page.document.querySelector('.menu'), null);
});

test('audio clips do not reopen a menu that was closed while they loaded', () => {
    Popup.setActions({ anki: false, audio: true, ankiProblem: null });
    Popup.render(state());
    const { request } = holdAudio();
    Popup.showAudioMenu(request, [], true);
    assert.ok(page.document.querySelector('.menu'));
    press(page.document.body, 'pointerdown');
    assert.equal(page.document.querySelector('.menu'), null);
    Popup.showAudioMenu(request, [{ id: 'a', label: 'Clip' }], false);
    assert.equal(page.document.querySelector('.menu'), null);
});

test('audio clips fill the menu waiting for them, and a new view closes it', () => {
    Popup.setActions({ anki: false, audio: true, ankiProblem: null });
    Popup.render(state());
    const { request } = holdAudio(1);
    Popup.showAudioMenu(request, [], true);
    Popup.showAudioMenu(request, [{ id: 'a', label: 'Clip' }], false);
    const [, item] = page.document.querySelectorAll('.menu .menu-item');
    assert.equal(item.textContent, 'Clip');
    item.click();
    assert.deepEqual(lastBridgeCall(), ['onPlayClip', request, 'a']);
    Popup.showAudioMenu(holdAudio(1).request, [], true);
    Popup.update(state({ results: [result('犬', 'いぬ')] }));
    assert.equal(page.document.querySelector('.menu'), null);
});

test('a cached audio list opens directly and only answers the latest hold', () => {
    Popup.setActions({ anki: false, audio: true, ankiProblem: null });
    Popup.render(state());
    const first = holdAudio();
    Popup.showAudioMenu(first.request, [], true);
    press(page.document.body, 'pointerdown');
    press(page.document.body, 'pointerup');
    const second = holdAudio();
    assert.equal(second.view, first.view);
    Popup.showAudioMenu(first.request, [{ id: 'old', label: 'Old' }], false);
    assert.equal(page.document.querySelector('.menu'), null);
    Popup.showAudioMenu(second.request, [{ id: 'a', label: 'Clip' }], false);
    const [, item] = page.document.querySelectorAll('.menu .menu-item');
    assert.equal(item.textContent, 'Clip');
    item.click();
    assert.deepEqual(lastBridgeCall(), ['onPlayClip', second.request, 'a']);
});

test('audio keeps the same word through a redraw and starts over after moving or reopening', () => {
    Popup.setActions({ anki: false, audio: true, ankiProblem: null });
    const cat = state({ source: { text: '猫が好き', matched: 1, position: '0:0' } });
    Popup.render(cat);
    const first = holdAudio();
    Popup.update({ ...cat, theme: 'light' });
    Popup.render({ ...cat, source: { ...cat.source, text: '猫が大好き' } }, { continued: true });
    assert.equal(holdAudio().view, first.view);

    const otherCat = { ...cat, source: { ...cat.source, position: '0:4' } };
    Popup.render(otherCat, { continued: true });
    assert.notEqual(holdAudio().view, first.view);
    Popup.render(cat, { continued: true });
    const returned = holdAudio();
    assert.notEqual(returned.view, first.view);

    Popup.render(cat, { continued: false });
    assert.notEqual(holdAudio().view, returned.view);
});

test('following a dictionary link and going back each start a new audio view', () => {
    Popup.setActions({ anki: false, audio: true, ankiProblem: null });
    Popup.render(state());
    const first = holdAudio();
    Popup.push(state({ results: [result('犬', 'いぬ')] }));
    const linked = holdAudio();
    page.document.getElementById('back').click();
    const returned = holdAudio();
    assert.equal(new Set([first.view, linked.view, returned.view]).size, 3);
});

test('changing the entry buttons keeps the note states', () => {
    Popup.setActions({ anki: true, audio: false, ankiProblem: null });
    Popup.render(state());
    Popup.setNoteStates({ 1: 'added' });
    Popup.setActions({ anki: true, audio: true, ankiProblem: null });
    assert.equal(content.querySelectorAll('.action-play').length, 2);
    const [first, second] = content.querySelectorAll('.action-add');
    assert.equal(first.dataset.state, undefined);
    assert.equal(second.dataset.state, 'added');
});

test('an update while a link view is on top changes the first view and only the status of the top one', () => {
    Popup.render(state({ pending: true }));
    Popup.push(state({ source: { text: '犬', matched: 1 }, results: [result('犬', 'いぬ')] }));
    Popup.update(state({ theme: 'light', pending: false, engine: 'Lens', results: [result('好き', 'すき')] }));
    assert.equal(content.querySelectorAll('article.entry').length, 1);
    assert.match(content.textContent, /犬/);
    assert.equal(page.document.documentElement.dataset.theme, 'light');
    assert.equal(page.document.getElementById('spinner').hidden, true);
    assert.equal(page.document.getElementById('engine').getAttribute('aria-label'), 'Lens');
    assert.equal(page.document.getElementById('engine').dataset.engineKind, 'lens');
    page.document.getElementById('back').click();
    assert.equal(content.querySelectorAll('article.entry').length, 1);
    assert.match(content.textContent, /好すき/);
});

test('going back to a link view under the top one keeps the status of the last update', () => {
    Popup.render(state({ pending: true, noteWait: true }));
    Popup.push(state({ pending: true, noteWait: true, source: { text: '犬', matched: 1 }, results: [result('犬', 'いぬ')] }));
    Popup.push(state({ pending: true, noteWait: true, source: { text: '猿', matched: 1 }, results: [result('猿', 'さる')] }));
    Popup.update(state({ theme: 'light', pending: false, noteWait: false }));
    page.document.getElementById('back').click();
    assert.match(content.textContent, /犬/);
    assert.equal(page.document.documentElement.dataset.theme, 'light');
    assert.equal(page.document.documentElement.dataset.noteWait, 'false');
    assert.equal(page.document.getElementById('spinner').hidden, true);
});

const translateLabels = {
    ...labels,
    translate: 'Translate the sentence',
    hideTranslation: 'Hide translation',
    translating: 'Translating…',
};

test('the translation button stays hidden until the app turns it on', () => {
    Popup.render(state({ labels: translateLabels }));
    const button = page.document.getElementById('translate');
    assert.equal(button.hidden, true);
    Popup.setTranslation({ enabled: true });
    assert.equal(button.hidden, false);
    assert.equal(button.title, 'Translate the sentence');
    Popup.render(state({ labels: translateLabels, results: [], message: 'No text here' }));
    assert.equal(button.hidden, true);
});

test('a tap asks for the translation, the answer fills the block and a second tap hides it', () => {
    Popup.setTranslation({ enabled: true });
    Popup.render(state({ labels: translateLabels }));
    const button = page.document.getElementById('translate');
    const box = page.document.getElementById('translation');
    assert.equal(box.hidden, true);

    button.click();
    assert.deepEqual(lastBridgeCall(), ['onTranslate', 1]);
    assert.equal(box.hidden, false);
    assert.equal(box.dataset.state, 'loading');
    assert.match(box.textContent, /Translating…/);
    assert.equal(button.getAttribute('aria-pressed'), 'true');

    Popup.showTranslation(1, { text: 'I like cats', service: 'Bing' });
    assert.equal(box.dataset.state, 'done');
    const serviceBtn = box.querySelector('.translation-service');
    assert.ok(serviceBtn && serviceBtn.querySelector('svg'));
    assert.equal(serviceBtn.getAttribute('aria-label'), 'Bing');
    serviceBtn.click();
    assert.equal(page.document.querySelector('.popup-icon-hint').textContent, 'Bing');
    serviceBtn.click();
    assert.equal(page.document.querySelector('.popup-icon-hint'), null);
    assert.match(box.textContent, /I like cats/);

    button.click();
    assert.equal(box.hidden, true);
    assert.equal(button.getAttribute('aria-pressed'), 'false');
    assert.equal(page.calls.filter(call => call[0] === 'onTranslate').length, 1);
});

function holdTranslate(button = page.document.getElementById('translate')) {
    const setTimeout = page.window.setTimeout;
    page.window.setTimeout = callback => {
        callback();
        return 0;
    };
    try {
        tap(button);
    } finally {
        page.window.setTimeout = setTimeout;
    }
    const [method, request] = page.calls.at(-1);
    assert.equal(method, 'onTranslationMenu');
    return { request };
}

test('holding the translation button requests menu and selecting a service triggers translation', () => {
    Popup.setTranslation({ enabled: true });
    Popup.render(state({ labels: translateLabels }));
    const box = page.document.getElementById('translation');
    const { request } = holdTranslate();
    Popup.showTranslationMenu(request, [
        { id: 'auto', label: 'Auto (cascade)' },
        { id: 'bing', label: 'Bing' },
        { id: 'google', label: 'Google' },
    ]);
    const items = page.document.querySelectorAll('.menu .menu-item');
    assert.equal(items.length, 4);
    assert.equal(items[0].textContent, 'Translate the sentence');
    assert.equal(items[2].textContent, 'Bing');

    // Click Bing
    items[2].click();
    assert.equal(page.document.querySelector('.menu'), null);
    const [method, newRequest, serviceId] = page.calls.at(-1);
    assert.equal(method, 'onSelectTranslationService');
    assert.equal(serviceId, 'bing');
    assert.equal(box.hidden, false);
    assert.equal(box.dataset.state, 'loading');

    // Result arrives for new request
    Popup.showTranslation(newRequest, { text: 'I like cats', service: 'Bing' });
    assert.equal(box.dataset.state, 'done');
    assert.equal(box.querySelector('.translation-service').getAttribute('aria-label'), 'Bing');
});

test('the first translation menu item follows the tap path in compact and expanded popups', () => {
    Popup.setTranslation({ enabled: true });
    for (const hideSource of [false, true]) {
        Popup.render(state({ hideSource, labels: translateLabels }));
        const button = page.document.querySelector(hideSource ? '.action-translate' : '#translate');
        const box = page.document.getElementById('translation');
        const openMenu = () => {
            const { request } = holdTranslate(button);
            Popup.showTranslationMenu(request, []);
            return page.document.querySelector('.menu .menu-item');
        };
        const translate = openMenu();
        assert.equal(translate.textContent, 'Translate the sentence');
        translate.click();
        const [method, request] = lastBridgeCall();
        assert.equal(method, 'onTranslate');

        const hide = openMenu();
        assert.equal(hide.textContent, 'Hide translation');
        hide.click();
        assert.deepEqual(lastBridgeCall(), ['onCancelTranslation']);
        Popup.showTranslation(request, { text: 'I like cats', service: 'Bing' });
        assert.equal(box.hidden, true);

        openMenu().click();
        const shownRequest = lastBridgeCall()[1];
        Popup.showTranslation(shownRequest, { text: 'I like cats', service: 'Bing' });
        assert.equal(box.hidden, false);
        openMenu().click();
        assert.equal(box.hidden, true);
    }
});

test('the copy button copies the sentence and the translation on two lines', () => {
    Popup.setTranslation({ enabled: true });
    Popup.render(state({ labels: { ...translateLabels, copyTranslation: 'Copy sentence and translation' } }));
    const box = page.document.getElementById('translation');
    page.document.getElementById('translate').click();
    assert.equal(box.querySelector('.action-copy-translation'), null);

    Popup.showTranslation(1, { text: 'I like cats', service: 'Bing', sentence: '猫が好き' });
    const copy = box.querySelector('.translation-tools .action-copy-translation');
    assert.equal(copy.getAttribute('aria-label'), 'Copy sentence and translation');
    copy.click();
    assert.deepEqual(lastBridgeCall(), ['onCopy', '猫が好き\nI like cats']);
});

test('without a sentence the copy button copies the translation alone', () => {
    Popup.setTranslation({ enabled: true });
    Popup.render(state({ labels: translateLabels }));
    page.document.getElementById('translate').click();
    Popup.showTranslation(1, { text: 'I like cats', service: 'Bing' });
    page.document.querySelector('.action-copy-translation').click();
    assert.deepEqual(lastBridgeCall(), ['onCopy', 'I like cats']);
});

test('an error shows in the block; an answer to an older request is dropped', () => {
    Popup.setTranslation({ enabled: true });
    Popup.render(state({ labels: translateLabels }));
    const button = page.document.getElementById('translate');
    const box = page.document.getElementById('translation');
    button.click();
    button.click();
    button.click();
    assert.deepEqual(lastBridgeCall(), ['onTranslate', 2]);
    Popup.showTranslation(1, { text: 'old' });
    assert.equal(box.dataset.state, 'loading');
    Popup.showTranslation(2, { error: 'No connection.' });
    assert.equal(box.dataset.state, 'error');
    assert.equal(box.textContent, 'No connection.');
});

test('a new word drops the translation; refined text around the same word keeps it', () => {
    Popup.setTranslation({ enabled: true });
    Popup.render(state({ labels: translateLabels }));
    const box = page.document.getElementById('translation');
    page.document.getElementById('translate').click();
    Popup.showTranslation(1, { text: 'I like cats', service: 'Bing' });

    Popup.update(state({ labels: translateLabels, source: { text: '猫が好きです', matched: 1 } }));
    assert.equal(box.hidden, false);
    Popup.update(state({ labels: translateLabels, results: [result('犬', 'いぬ')] }));
    assert.equal(box.hidden, true);

    page.document.getElementById('translate').click();
    Popup.render(state({ labels: translateLabels }));
    assert.equal(box.hidden, true);
    Popup.showTranslation(2, { text: 'late' });
    assert.equal(box.hidden, true);
});

test('a new scan result with the same word and sentence keeps the translation while the popup stays open', () => {
    const sentence = '猫が好きです。';
    Popup.setTranslation({ enabled: true });
    Popup.render(state({ labels: translateLabels, sentence }));
    const box = page.document.getElementById('translation');
    page.document.getElementById('translate').click();
    Popup.showTranslation(1, { text: 'I like cats', service: 'Bing', sentence });

    Popup.render(state({ labels: translateLabels, sentence, engine: 'Lens' }), { continued: true });
    assert.equal(box.hidden, false);
    assert.match(box.textContent, /I like cats/);

    Popup.render(state({ labels: translateLabels, sentence: '猫がいます。' }), { continued: true });
    assert.equal(box.hidden, true);
});

test('a continued render with the same word preserves scroll position only when refined', () => {
    Popup.render(state({ results: [result('猫', 'ねこ'), result('猫背', 'ねこぜ')] }));
    page.document.getElementById('content').scrollTop = 120;

    // Moving aim to another instance of the same word (refined = false) resets scroll to 0.
    Popup.render(state({ results: [result('猫', 'ねこ'), result('猫背', 'ねこぜ')] }), { continued: true, refined: false });
    assert.equal(page.document.getElementById('content').scrollTop, 0);

    // Refined scan of the same word (e.g. draft promotion, refined = true) preserves scroll.
    page.document.getElementById('content').scrollTop = 120;
    Popup.render(state({ results: [result('猫', 'ねこ'), result('猫背', 'ねこぜ')], engine: 'Lens' }), { continued: true, refined: true });
    assert.equal(page.document.getElementById('content').scrollTop, 120);

    Popup.render(state({ results: [result('犬', 'いぬ')] }), { continued: true, refined: true });
    assert.equal(page.document.getElementById('content').scrollTop, 0);
});

test('a continued render with the same word preserves a pushed link view only when refined', () => {
    Popup.render(state({ results: [result('猫', 'ねこ')] }));
    Popup.push(state({ kanji: { character: '猫', entries: [] } }));
    assert.match(page.document.getElementById('content').textContent, /猫/);

    // Draft promotion (refined = true) keeps the pushed link view.
    Popup.render(state({ results: [result('猫', 'ねこ')], engine: 'Lens', pending: false }), { continued: true, refined: true });
    assert.match(page.document.getElementById('content').textContent, /猫/);

    page.document.getElementById('back').click();
    assert.match(page.document.getElementById('content').textContent, /ねこ/);
});

test('a popup opened again starts without the translation, also for the same sentence', () => {
    const sentence = '猫が好きです。';
    Popup.setTranslation({ enabled: true });
    Popup.render(state({ labels: translateLabels, sentence }));
    const box = page.document.getElementById('translation');
    page.document.getElementById('translate').click();
    Popup.showTranslation(1, { text: 'I like cats', service: 'Bing', sentence });

    Popup.render(state({ labels: translateLabels, sentence }));
    assert.equal(box.hidden, true);
});

test('status updates keep the translation block as built, with its copy button', () => {
    const sentence = '猫が好きです。';
    Popup.setTranslation({ enabled: true });
    Popup.render(state({ labels: translateLabels, sentence }));
    page.document.getElementById('translate').click();
    Popup.showTranslation(1, { text: 'I like cats', service: 'Bing', sentence });
    const copy = page.document.querySelector('.action-copy-translation');

    Popup.update(state({ labels: translateLabels, sentence, pending: true }));
    Popup.render(state({ labels: translateLabels, sentence, engine: 'Lens' }), { continued: true });
    assert.equal(page.document.querySelector('.action-copy-translation'), copy);
});

test('another kanji in the same sentence drops the translation', () => {
    const sentence = '猫と犬。';
    const kanji = character => state({ labels: translateLabels, sentence, results: [], kanji: { character, entries: [] } });
    Popup.setTranslation({ enabled: true });
    Popup.render(kanji('猫'));
    const box = page.document.getElementById('translation');
    page.document.getElementById('translate').click();
    Popup.showTranslation(1, { text: 'Cats and dogs.', service: 'Bing', sentence });

    Popup.render(kanji('猫'), { continued: true });
    assert.equal(box.hidden, false);
    Popup.render(kanji('犬'), { continued: true });
    assert.equal(box.hidden, true);
});

test('a pushed view hides the translation until back returns to the first view', () => {
    Popup.setTranslation({ enabled: true });
    Popup.render(state({ labels: translateLabels }));
    const button = page.document.getElementById('translate');
    const box = page.document.getElementById('translation');
    button.click();
    Popup.showTranslation(1, { text: 'I like cats', service: 'Google' });
    Popup.push(state({ labels: translateLabels, results: [result('好き', 'すき')] }));
    assert.equal(box.hidden, true);
    assert.equal(button.hidden, true);
    page.document.getElementById('back').click();
    assert.equal(box.hidden, false);
    assert.match(box.textContent, /I like cats/);
});

test('without the header the translation button sits first in the first entry, before ⚠ and ✕', () => {
    const failed = { hideSource: true, ocrError: 'Offline.', labels: { ...translateLabels, ocrError: 'Cloud recognition' } };
    Popup.render(state({ hideSource: true, labels: translateLabels }));
    Popup.setTranslation({ enabled: true });
    assert.equal(page.document.getElementById('translate').hidden, true);
    Popup.update(state(failed));
    const actions = content.querySelector('article.entry .entry-actions');
    const classes = [...actions.children].slice(0, 3).map(button => button.className);
    assert.deepEqual(classes, ['icon-button action-translate', 'icon-button action-ocr-warning ocr-warning', 'icon-button action-close']);
    assert.equal(content.querySelectorAll('.action-translate').length, 1);

    actions.firstChild.click();
    assert.deepEqual(lastBridgeCall(), ['onTranslate', 1]);
    assert.equal(page.document.getElementById('translation').hidden, false);
    assert.equal(actions.firstChild.getAttribute('aria-pressed'), 'true');

    Popup.setTranslation({ enabled: false });
    assert.equal(content.querySelector('.action-translate'), null);
    assert.equal(page.document.getElementById('translation').hidden, true);
});

test('replaceChildren polyfill replaces all children with new nodes or text', () => {
    const parent = page.document.createElement('div');
    const old1 = page.document.createElement('span');
    const old2 = page.document.createElement('span');
    parent.append(old1, old2);
    assert.equal(parent.childNodes.length, 2);

    const newChild = page.document.createElement('b');
    newChild.textContent = 'text';
    parent.replaceChildren(newChild, 'literal');
    assert.equal(parent.childNodes.length, 2);
    assert.equal(parent.firstChild.textContent, 'text');
    assert.equal(parent.lastChild.textContent, 'literal');

    parent.replaceChildren();
    assert.equal(parent.childNodes.length, 0);
});

test('dynamic theme colors are injected via setAppearance and adapt to theme modes', () => {
    Popup.render(state({ theme: 'light' }));
    const root = page.document.documentElement;

    Popup.setAppearance({
        accentLight: '#0284c7',
        accentDark: '#7dd3fc',
        matchedBgLight: 'rgba(2, 132, 199, 0.18)',
        matchedBgDark: 'rgba(125, 211, 252, 0.18)',
        borderLight: 'rgba(2, 132, 199, 0.55)',
        borderDark: 'rgba(125, 211, 252, 0.55)',
        chipBgLight: '#e0f2fe',
        chipBgDark: '#0c4a6e',
        dictionaryBgLight: '#bae6fd',
        dictionaryFgLight: '#0369a1',
        dictionaryBgDark: '#075985',
        dictionaryFgDark: '#e0f2fe',
    });

    assert.equal(root.style.getPropertyValue('--accent'), '#0284c7');
    assert.equal(root.style.getPropertyValue('--matched-bg'), 'rgba(2, 132, 199, 0.18)');
    assert.equal(root.style.getPropertyValue('--border'), 'rgba(2, 132, 199, 0.55)');
    assert.equal(root.style.getPropertyValue('--chip-bg'), '#e0f2fe');
    assert.equal(root.style.getPropertyValue('--dictionary-bg'), '#bae6fd');
    assert.equal(root.style.getPropertyValue('--dictionary-fg'), '#0369a1');

    // In dark theme, accent switches to high-contrast tone and chip-bg switches to dark container
    Popup.update(state({ theme: 'dark' }));
    assert.equal(root.style.getPropertyValue('--accent'), '#7dd3fc');
    assert.equal(root.style.getPropertyValue('--matched-bg'), 'rgba(125, 211, 252, 0.18)');
    assert.equal(root.style.getPropertyValue('--border'), 'rgba(125, 211, 252, 0.55)');
    assert.equal(root.style.getPropertyValue('--chip-bg'), '#0c4a6e');
    assert.equal(root.style.getPropertyValue('--dictionary-bg'), '#075985');
    assert.equal(root.style.getPropertyValue('--dictionary-fg'), '#e0f2fe');

    // In eink theme, custom styles are removed so eink CSS takes full precedence
    Popup.update(state({ theme: 'eink' }));
    assert.equal(root.style.getPropertyValue('--accent'), '');
    assert.equal(root.style.getPropertyValue('--matched-bg'), '');
    assert.equal(root.style.getPropertyValue('--chip-bg'), '');
    assert.equal(root.style.getPropertyValue('--border'), '');
    assert.equal(root.style.getPropertyValue('--dictionary-bg'), '');
    assert.equal(root.style.getPropertyValue('--dictionary-fg'), '');
});

test('a single external link is placed on the left of entry-actions and opens browser', () => {
    Popup.setActions({ anki: true, audio: true });
    Popup.setAppearance({
        externalLinks: {
            googleImages: true,
            jpdb: false,
            nadeshiko: false,
            immersionKit: false,
            googleDomain: 'www.google.co.jp',
        },
    });
    Popup.render(state());
    const firstEntry = content.querySelector('.entry');
    const actions = firstEntry.querySelector('.entry-actions');
    const extBtn = actions.querySelector('.action-external');
    assert.ok(extBtn);
    assert.equal(extBtn, actions.firstElementChild);
    assert.equal(extBtn.nextElementSibling, actions.querySelector('.action-copy'));
    assert.equal(extBtn.dataset.external, 'google-images');
    assert.equal(extBtn.getAttribute('aria-label'), 'Google Images');
    assert.equal(firstEntry.querySelector('.entry-external-links'), null);

    extBtn.click();
    const lastCall = lastBridgeCall();
    assert.equal(lastCall[0], 'onOpenUrl');
    assert.equal(lastCall[1], 'https://www.google.co.jp/search?q=%E7%8C%AB&tbm=isch');
});

test('multiple external links are placed inside entry-info and trigger URLs', () => {
    Popup.setAppearance({
        externalLinks: {
            googleImages: true,
            jpdb: true,
            nadeshiko: true,
            immersionKit: true,
            googleDomain: 'www.google.co.jp',
        },
    });
    Popup.render(state());
    const firstEntry = content.querySelector('.entry');
    const extRow = firstEntry.querySelector('.entry-external-links');
    assert.ok(extRow);
    assert.equal(extRow.parentElement.classList.contains('entry-info'), true);
    const buttons = extRow.querySelectorAll('.action-external');
    assert.equal(buttons.length, 4);
    assert.equal(buttons[0].dataset.external, 'google-images');
    assert.equal(buttons[0].getAttribute('aria-label'), 'Google Images');
    assert.equal(buttons[1].dataset.external, 'jpdb');
    assert.equal(buttons[1].getAttribute('aria-label'), 'JPDB');
    assert.equal(buttons[2].dataset.external, 'nadeshiko');
    assert.equal(buttons[2].getAttribute('aria-label'), 'Nadeshiko');
    assert.equal(buttons[3].dataset.external, 'immersion-kit');
    assert.equal(buttons[3].getAttribute('aria-label'), 'Immersion Kit');

    // Click JPDB
    buttons[1].click();
    assert.deepEqual(lastBridgeCall(), ['onOpenUrl', 'https://jpdb.io/search?q=%E7%8C%AB']);

    // Click Nadeshiko
    buttons[2].click();
    assert.deepEqual(lastBridgeCall(), ['onOpenUrl', 'https://nadeshiko.co/search/sentence?query=%E7%8C%AB']);

    // Click Immersion Kit
    buttons[3].click();
    assert.deepEqual(lastBridgeCall(), ['onOpenUrl', 'https://www.immersionkit.com/dictionary?keyword=%E7%8C%AB']);
});

test('non-japanese entries only show Google Images with regional domain', () => {
    Popup.setAppearance({
        externalLinks: {
            googleImages: true,
            jpdb: true,
            nadeshiko: true,
            immersionKit: true,
            googleDomain: 'www.google.ru',
        },
    });
    Popup.render(state({
        lang: 'ru',
        results: [{
            term: { expression: 'кот', reading: 'кот', glossaries: [] },
            lang: 'ru',
        }],
    }));
    const firstEntry = content.querySelector('.entry');
    // Since only Google Images applies to Russian, it's 1 link -> inline in entry-actions
    assert.equal(firstEntry.querySelector('.entry-external-links'), null);
    const extBtn = firstEntry.querySelector('.entry-actions .action-external');
    assert.ok(extBtn);
    assert.equal(extBtn.dataset.external, 'google-images');

    extBtn.click();
    assert.deepEqual(lastBridgeCall(), ['onOpenUrl', 'https://www.google.ru/search?q=%D0%BA%D0%BE%D1%82&tbm=isch']);
});

test('fallback language entry in japanese lookup excludes japanese-specific links', () => {
    Popup.setAppearance({
        externalLinks: {
            googleImages: true,
            jpdb: true,
            nadeshiko: true,
            immersionKit: true,
            googleDomain: 'www.google.co.jp',
            hasJapaneseLinks: true,
        },
    });
    Popup.render(state({
        results: [{
            term: { expression: 'cat', reading: '', glossaries: [] },
            fallbackLanguage: 'en',
        }],
    }));
    const firstEntry = content.querySelector('.entry');
    assert.equal(firstEntry.querySelector('.entry-external-links'), null);
    const extBtn = firstEntry.querySelector('.entry-actions .action-external');
    assert.ok(extBtn);
    assert.equal(extBtn.dataset.external, 'google-images');
});

test('tapping a dictionary chip collapses and expands all sections of that dictionary and persists', () => {
    const first = result('猫', 'ねこ', 'cat');
    first.term.glossaries.push({ dictionary: 'Other', content: JSON.stringify(['kitty']) });
    const second = result('猫舌', 'ねこじた', 'cat tongue');
    Popup.render(state({ results: [first, second] }));

    const sections = () => Array.from(content.querySelectorAll('section.dictionary[data-dictionary="Dict [1]"]'));
    assert.equal(sections().length, 2);
    assert.equal(sections()[0].classList.contains('collapsed'), false);

    sections()[0].querySelector('.dictionary-name').click();
    assert.equal(sections()[0].classList.contains('collapsed'), true);
    assert.equal(sections()[1].classList.contains('collapsed'), true);
    assert.equal(sections()[0].querySelector('.dictionary-name').parentElement, sections()[0]);
    assert.deepEqual(lastBridgeCall(), ['onToggleDictionary', 'Dict [1]', true]);

    // Tapping again expands and moves the dictionary name back into the first definition.
    sections()[0].querySelector('.dictionary-name').click();
    assert.equal(sections()[0].classList.contains('collapsed'), false);
    assert.equal(sections()[1].classList.contains('collapsed'), false);
    assert.equal(sections()[0].querySelector('.dictionary-name').parentElement.className, 'definition-body');
    assert.deepEqual(lastBridgeCall(), ['onToggleDictionary', 'Dict [1]', false]);

    // setAppearance syncs collapsed dictionaries from persisted settings.
    Popup.setAppearance({ collapsedDictionaries: ['Other'] });
    const otherSection = content.querySelector('section.dictionary[data-dictionary="Other"]');
    assert.equal(otherSection.classList.contains('collapsed'), true);
    assert.equal(sections()[0].classList.contains('collapsed'), false);
});

test('harmonic and average frequency sort modes display the aggregate chip first and expand all dictionaries', () => {
    const entry = result('猫', 'ねこ', 'cat');
    entry.term.frequencies = [
        { dictionary: 'JPDB', values: [{ value: 100, displayValue: '100' }] },
        { dictionary: 'BCCWJ', values: [{ value: 300, displayValue: '300' }] },
        { dictionary: 'OccDict', values: [{ value: 5000, displayValue: '5000' }] },
    ];
    const modes = { JPDB: 'rank-based', BCCWJ: 'rank-based', OccDict: 'occurrence-based' };
    Popup.setFrequencyConfig(modes, 'harmonic');
    Popup.render(state({
        results: [entry],
        labels: { ...labels, freqHarmonic: 'Harm', freqAverage: 'Avg' },
    }));
    const chips = () => Array.from(content.querySelectorAll('.entry-info .frequency'));
    assert.equal(chips().length, 1);
    assert.equal(chips()[0].textContent, 'Harm150');
    const more = content.querySelector('.frequency-more');
    assert.equal(more.textContent, '+3');
    more.click();
    assert.equal(chips().length, 4);
    assert.equal(chips()[0].textContent, 'Harm150');

    // Switching to average updates live.
    content.scrollTop = 73;
    Popup.setFrequencyConfig(modes, 'average');
    assert.equal(chips()[0].textContent, 'Avg200');
    assert.equal(content.scrollTop, 73);
    Popup.setFrequencyConfig({ ...modes, BCCWJ: 'occurrence-based' }, 'average');
    assert.equal(chips()[0].textContent, 'Avg100');
    assert.equal(content.scrollTop, 73);
});

test('alternative expressions from merged variants render next to the headword', () => {
    const entry = result('見る', 'みる', 'to see');
    entry.term.alternativeExpressions = ['観る', '視る'];
    Popup.render(state({ results: [entry] }));
    const alt = content.querySelector('.entry-head .alt-expressions');
    assert.ok(alt);
    assert.equal(alt.textContent, '観る・視る');
});

test('note button states are preserved across continued refined renders of the same terms', () => {
    Popup.setActions({ anki: true, audio: false });
    Popup.render(state());
    Popup.setNoteStates({ 0: 'duplicate_overwrite', 1: 'open' });
    // Source text changes slightly on refinement, but terms stay identical.
    Popup.render(state({ source: { text: '猫が好きだ', matched: 1 } }), { continued: true, refined: true });
    const buttons = content.querySelectorAll('.action-add');
    assert.equal(buttons[0].dataset.state, 'duplicate_overwrite');
    assert.equal(buttons[1].dataset.state, 'open');
});

test('popup-selection-text is captured on pointerdown before tapping Anki add', () => {
    Popup.setActions({ anki: true, audio: false });
    Popup.setNoteConfig({ markers: ['expression', 'popup-selection-text'], frequencyModes: {}, regions: [], screenshotByDefault: false });
    Popup.render(state());
    const body = content.querySelector('.definition-body');
    const range = page.document.createRange();
    range.selectNodeContents(body);
    const selection = page.window.getSelection();
    selection.removeAllRanges();
    selection.addRange(range);

    const add = content.querySelector('.action-add');
    press(add, 'pointerdown');
    // Simulate WebView clearing selection between pointerdown and pointerup.
    selection.removeAllRanges();
    press(add, 'pointerup');

    const call = noteCalls().find(c => c[0] === 'onAddNote');
    assert.ok(call);
    const payload = JSON.parse(call[2]);
    assert.match(payload.values['popup-selection-text'], /meaning/);
});

test('collapsed dictionary hides its copy button even when definition copying is enabled', () => {
    const style = page.document.createElement('style');
    style.textContent = readFileSync(new URL('../../main/assets/popup/popup.css', import.meta.url), 'utf8');
    page.document.head.append(style);
    Popup.setAppearance({ definitionCopy: 'all' });
    Popup.render(state());
    const section = content.querySelector('section.dictionary');
    const copy = section.querySelector('.copy-definition');
    assert.equal(page.window.getComputedStyle(copy).display, 'inline-flex');
    section.querySelector('.dictionary-name').click();
    assert.equal(section.classList.contains('collapsed'), true);
    assert.equal(page.window.getComputedStyle(copy).display, 'none');
});

test('pushed view note states do not leak onto root view on non-refined render', () => {
    Popup.setActions({ anki: true, audio: false });
    Popup.render(state());
    Popup.push(state({ results: [result('犬', 'いぬ')] }));
    Popup.setNoteStates({ 0: 'open' });
    // Non-refined continued render replaces history with root terms; must not copy pushed view's "open" state.
    Popup.render(state(), { continued: true, refined: false });
    const button = content.querySelector('.action-add');
    assert.equal(button.dataset.state, undefined);
});

test('alternative expressions use language-appropriate separators', () => {
    const zh = result('頭髮', 'tóufa', 'hair');
    zh.lang = 'zh-Hant';
    zh.term.alternativeExpressions = ['头发', '頭髪'];
    Popup.render(state({ results: [zh] }));
    assert.equal(content.querySelector('.alt-expressions').textContent, '头发、頭髪');

    const ko = result('사랑', '사랑', 'love');
    ko.lang = 'ko';
    ko.term.alternativeExpressions = ['사랑하다'];
    Popup.render(state({ results: [ko] }));
    assert.equal(content.querySelector('.alt-expressions').textContent, '사랑하다');
    ko.term.alternativeExpressions = ['A', 'B'];
    Popup.render(state({ results: [ko] }));
    assert.equal(content.querySelector('.alt-expressions').textContent, 'A · B');
});

test('reading-less entry does not show aggregate frequency chip', () => {
    Popup.setFrequencyConfig({ Freq: 'rank-based' }, 'harmonic');
    const withReading = result('感心', 'かんしん');
    withReading.term.frequencies = [{ dictionary: 'Freq', values: [{ value: 996, displayValue: '996' }] }];
    Popup.render(state({ results: [withReading] }));
    assert.notEqual(content.querySelector('.frequency-aggregate'), null);

    const withoutReading = result('感心', '感心');
    withoutReading.term.frequencies = [{ dictionary: 'Freq', values: [{ value: 996, displayValue: '996' }] }];
    Popup.render(state({ results: [withoutReading] }));
    assert.equal(content.querySelector('.frequency-aggregate'), null);

    const emptyReading = result('感心', '');
    emptyReading.term.frequencies = [{ dictionary: 'Freq', values: [{ value: 996, displayValue: '996' }] }];
    Popup.render(state({ results: [emptyReading] }));
    assert.equal(content.querySelector('.frequency-aggregate'), null);

    const emptyReadingNonCjk = result('test', '');
    emptyReadingNonCjk.term.frequencies = [{ dictionary: 'Freq', values: [{ value: 5, displayValue: '5' }] }];
    Popup.render(state({ results: [emptyReadingNonCjk] }));
    assert.equal(content.querySelector('.frequency-aggregate'), null);

    const kanaOnly = result('みる', 'みる');
    kanaOnly.term.frequencies = [{ dictionary: 'Freq', values: [{ value: 10, displayValue: '10' }] }];
    Popup.render(state({ results: [kanaOnly] }));
    assert.notEqual(content.querySelector('.frequency-aggregate'), null);

    const nonCjk = result('test', 'test');
    nonCjk.term.frequencies = [{ dictionary: 'Freq', values: [{ value: 5, displayValue: '5' }] }];
    Popup.render(state({ results: [nonCjk] }));
    assert.notEqual(content.querySelector('.frequency-aggregate'), null);
});

test('extractTapQuery extracts words for CJK and non-CJK text', () => {
    assert.equal(Popup.extractTapQuery('', 0), '');
    assert.equal(Popup.extractTapQuery('hello', -1), '');
    assert.equal(Popup.extractTapQuery('hello', 10), '');

    // Punctuation and whitespace return empty
    assert.equal(Popup.extractTapQuery('こんにちは。世界！', 5), ''); // 。
    assert.equal(Popup.extractTapQuery('hello world', 5), ''); // space

    // English word extraction finds word boundaries
    const eng = 'The quick brown fox';
    assert.equal(Popup.extractTapQuery(eng, 4), 'quick');
    assert.equal(Popup.extractTapQuery(eng, 6), 'quick');
    assert.equal(Popup.extractTapQuery(eng, 8), 'quick');

    // CJK scan starts at tap offset and stops at punctuation
    const ja = '立派ですぐれた行いなどを見て、深く感じ';
    // Tap on '立' (offset 0)
    assert.equal(Popup.extractTapQuery(ja, 0), '立派ですぐれた行いなどを見て');
    // Tap on '行' (offset 7)
    assert.equal(Popup.extractTapQuery(ja, 7), '行いなどを見て');

    // CJK scan length capped at 16 characters
    const longJa = 'あいうえおかきくけこさしすせそたちつてとなにぬねの'; // 25 kana
    assert.equal(Popup.extractTapQuery(longJa, 0), 'あいうえおかきくけこさしすせそた');
    assert.equal(Popup.extractTapQuery(longJa, 0).length, 16);
});

test('header sentence copy button sits after translate, copies full sentence, and hides when unavailable', () => {
    const translateBtn = page.document.getElementById('translate');
    const copyBtn = page.document.getElementById('copy-sentence');
    const engine = page.document.getElementById('engine');
    assert.ok(copyBtn);
    assert.equal(translateBtn.nextElementSibling, copyBtn);
    assert.equal(copyBtn.nextElementSibling, engine);

    // Visible with a non-empty sentence even when sentence translation is off.
    Popup.setTranslation({ enabled: false });
    Popup.render(state({
        source: { text: '猫が好きだ', matched: 1 },
        sentence: '実は昔から猫が好きだ。',
        labels: { ...labels, copySentence: 'Copy sentence' },
    }));
    assert.equal(translateBtn.hidden, true);
    assert.equal(copyBtn.hidden, false);
    assert.equal(copyBtn.getAttribute('aria-label'), 'Copy sentence');
    assert.equal(copyBtn.title, 'Copy sentence');

    copyBtn.click();
    assert.deepEqual(page.calls.at(-1), ['onCopy', '実は昔から猫が好きだ。']);

    // Stays visible beside translate when enabled, and update() carries the refined sentence.
    Popup.setTranslation({ enabled: true });
    assert.equal(translateBtn.hidden, false);
    assert.equal(copyBtn.hidden, false);
    Popup.update(state({
        source: { text: '猫が好きだ', matched: 1 },
        sentence: '実は昔から白い猫が好きだ。',
        labels: { ...labels, copySentence: 'Copy sentence' },
    }));
    copyBtn.click();
    assert.deepEqual(page.calls.at(-1), ['onCopy', '実は昔から白い猫が好きだ。']);

    // Hidden on pushed views and restored on Back.
    Popup.push(state({ results: [result('好き', 'すき')], sentence: '別の文' }));
    assert.equal(copyBtn.hidden, true);
    page.document.getElementById('back').click();
    assert.equal(copyBtn.hidden, false);

    // Hidden in compact mode (header off), when sentence is blank, or on a message view.
    Popup.render(state({ hideSource: true, sentence: '実は昔から猫が好きだ。' }));
    assert.equal(copyBtn.hidden, true);
    Popup.render(state({ sentence: '   ' }));
    assert.equal(copyBtn.hidden, true);
    Popup.render(state({ results: [], message: 'No text found', sentence: '実は昔から猫が好きだ。' }));
    assert.equal(copyBtn.hidden, true);
});

test('a tap on translate followed by a delayed click event triggers translation once instead of toggling it off', async () => {
    Popup.setTranslation({ enabled: true });
    Popup.render(state({ sentence: '猫が好きだ' }));
    const translateBtn = page.document.getElementById('translate');
    tap(translateBtn);
    await new Promise(resolve => setTimeout(resolve, 25));
    translateBtn.click();
    assert.equal(page.calls.filter(([name]) => name === 'onTranslate').length, 1);
    assert.equal(translateBtn.getAttribute('aria-pressed'), 'true');
});

test('long-pressing add during noteWait calls onNoteWaiting without preparing a note', () => {
    Popup.setActions({ anki: true, audio: false, ankiProblem: null });
    Popup.setNoteConfig({ markers: ['screenshot'], screenshotByDefault: true });
    Popup.render(state({ pending: true, noteWait: true }));
    page.calls.length = 0;

    const add = content.querySelector('.action-add');
    hold(add);

    assert.equal(page.calls.some(([name]) => name === 'onPrepareNote'), false);
    assert.equal(page.calls.some(([name]) => name === 'onNoteWaiting'), true);
    assert.equal(page.document.querySelector('.menu.add-menu'), null);
});

test('committing an open add menu after noteWait turns on dismisses the prepared note', () => {
    Popup.setActions({ anki: true, audio: false, ankiProblem: null });
    Popup.setNoteConfig({ markers: ['screenshot'], screenshotByDefault: true });
    Popup.render(state({ pending: false, noteWait: false }));
    page.calls.length = 0;

    const add = content.querySelector('.action-add');
    hold(add);

    const prepared = page.calls.find(([name]) => name === 'onPrepareNote');
    assert.ok(prepared);
    const requestId = prepared[1];
    const primary = page.document.querySelector('.add-menu-primary');
    assert.ok(primary);

    Popup.update(state({ pending: true, noteWait: true }));
    primary.click();

    assert.deepEqual(
        page.calls.filter(([name]) => name === 'onDismissPreparedNote' || name === 'onNoteWaiting' || name === 'onCommitPreparedNote'),
        [
            ['onDismissPreparedNote', requestId],
            ['onNoteWaiting'],
        ],
    );
});

test('duplicate_checking and duplicate_error update aria-label, open status menu on hold, and clear when resolved', () => {
    Popup.setActions({ anki: true, audio: false });
    Popup.setNoteConfig({ markers: ['expression'], offerPictureFieldSetup: false, offerAudioFieldSetup: false });
    Popup.render(state({
        labels: {
            ...labels,
            addNote: 'Add note',
            duplicateChecking: 'Checking duplicate…',
            duplicateCheckFailed: 'Duplicate status unavailable',
        },
    }));

    const add = content.querySelector('.action-add');
    Popup.setNoteStates({ 0: 'duplicate_checking' });
    assert.equal(add.getAttribute('aria-label'), 'Checking duplicate…');

    hold(add);
    const status = page.document.querySelector('.add-menu-status');
    assert.ok(status);
    assert.equal(status.textContent, 'Checking duplicate…');

    Popup.setNoteStates({ 0: 'duplicate_error' });
    assert.equal(add.getAttribute('aria-label'), 'Duplicate status unavailable');
    assert.equal(page.document.querySelector('.add-menu-status').textContent, 'Duplicate status unavailable');

    Popup.setNoteStates({ 0: '' });
    assert.equal(page.document.querySelector('.add-menu-status'), null);
});

test('an open Add menu switches to overwrite actions and keeps the selected attachments', () => {
    Popup.setActions({ anki: true, audio: false });
    Popup.setNoteConfig({ markers: ['expression'], sentenceAudioEligible: true });
    Popup.render(state({ labels: { ...labels, duplicateChecking: 'Checking duplicate…' } }));
    hold(content.querySelector('.action-add'));
    const menu = page.document.querySelector('.add-menu');
    const request = menu.dataset.noteRequest;
    const oldAdd = menu.querySelector('.add-menu-primary');
    const audio = menu.querySelector('[data-attachment="audio"]');
    audio.click();

    Popup.setNoteStates({ 0: 'duplicate_checking' });
    assert.equal(menu.querySelector('.add-menu-status').textContent, 'Checking duplicate…');
    assert.equal(menu.querySelector('.add-menu-primary').disabled, true);
    oldAdd.click();
    assert.ok(!page.calls.some(([name]) => name === 'onCommitPreparedNote'));

    Popup.setNoteStates({ 0: 'duplicate_overwrite' });
    assert.equal(menu.querySelector('.add-menu-status'), null);
    assert.deepEqual([...menu.querySelectorAll('.menu-item')].map(button => button.textContent),
        ['Update note', 'Add as new', 'Open in AnkiDroid']);
    assert.equal(audio.getAttribute('aria-pressed'), 'true');
    assert.equal(menu.dataset.noteRequest, request);
    [...menu.querySelectorAll('.menu-item')].find(button => button.textContent === 'Add as new').click();
    assert.deepEqual(page.calls.at(-1), ['onCommitPreparedNote', request, false, true, 1]);
});

test('duplicate status updates with keepPreparing do not strip data-note-preparing from an active tap', () => {
    Popup.setActions({ anki: true, audio: false });
    Popup.setNoteConfig({ markers: ['expression'] });
    Popup.render(state());
    const add = content.querySelector('.action-add');

    tap(add);
    assert.equal(add.hasAttribute('data-note-preparing'), true);
    const request = add.dataset.noteRequest;

    Popup.setNoteStates({ 0: 'duplicate_checking' }, true);
    assert.equal(add.hasAttribute('data-note-preparing'), true);
    Popup.setNoteStates({ 0: 'open' }, true);
    assert.equal(add.hasAttribute('data-note-preparing'), true);

    // Tapping again while preparing is still blocked even after duplicate state became 'open'.
    const before = page.calls.length;
    tap(add);
    assert.equal(page.calls.length, before);

    Popup.cancelNotePreparation(request);
    assert.equal(add.hasAttribute('data-note-preparing'), false);
});

test('source header opens sentence editor when editable, shows modified badge, and guards pending/compact/pushed/embedded', () => {
    const sourceEl = page.document.getElementById('source');
    Popup.render(state({
        source: { text: '猫が好きだ', matched: 1 },
        sentence: '実は昔から猫が好きだ。',
        sentenceEditable: true,
        sentenceModified: false,
        noteSourceId: 'src-42',
        labels: { ...labels, editSentence: 'Edit sentence', editSentenceModified: 'Edit sentence (edited)' },
    }));
    assert.equal(sourceEl.getAttribute('role'), 'button');
    assert.equal(sourceEl.tabIndex, 0);
    assert.equal(sourceEl.dataset.editable, 'true');
    assert.equal(sourceEl.dataset.modified, 'false');
    assert.equal(sourceEl.getAttribute('aria-label'), 'Edit sentence');
    assert.equal(sourceEl.querySelector('.source-edit-badge'), null);

    page.calls.length = 0;
    sourceEl.click();
    assert.deepEqual(page.calls.at(-1), ['onEditSentence', 'src-42']);

    // Modified state displays ✎ badge and updated accessible label.
    Popup.update(state({
        source: { text: '猫が好きだ', matched: 1 },
        sentence: '前から実は昔から猫が好きだ。',
        sentenceEditable: true,
        sentenceModified: true,
        sentenceRevision: 1,
        noteSourceId: 'src-43',
        labels: { ...labels, editSentence: 'Edit sentence', editSentenceModified: 'Edit sentence (edited)' },
    }));
    assert.equal(sourceEl.dataset.modified, 'true');
    assert.equal(sourceEl.getAttribute('aria-label'), 'Edit sentence (edited)');
    assert.ok(sourceEl.querySelector('.source-edit-badge'));

    // Disabled while pending (draft OCR refining).
    page.calls.length = 0;
    Popup.update(state({
        source: { text: '猫が好きだ', matched: 1 },
        sentence: '前から実は昔から猫が好きだ。',
        sentenceEditable: true,
        pending: true,
        noteSourceId: 'src-43',
    }));
    assert.equal(sourceEl.dataset.editable, undefined);
    sourceEl.click();
    assert.equal(page.calls.some(([name]) => name === 'onEditSentence'), false);

    // Disabled on pushed views and in compact mode.
    Popup.render(state({ sentenceEditable: true, sentence: '文', noteSourceId: 'src-44' }));
    Popup.push(state({ results: [result('好き', 'すき')], sentenceEditable: true, sentence: '文', noteSourceId: 'src-44' }));
    assert.equal(sourceEl.dataset.editable, undefined);

    Popup.render(state({ hideSource: true, sentenceEditable: true, sentence: '文', noteSourceId: 'src-45' }));
    assert.equal(sourceEl.dataset.editable, undefined);

    // Disabled when embedded (in-app SearchScreen).
    Popup.configure({ embedded: true });
    Popup.render(state({ sentenceEditable: true, sentence: '文', noteSourceId: 'src-46' }));
    assert.equal(sourceEl.dataset.editable, undefined);
    Popup.configure({ embedded: false });
});

test('editing sentence hides visible translation and marks completed AI panel stale with Regenerate', () => {
    Popup.setTranslation({ enabled: true });
    Popup.setAiScenarios([{ id: 'word_ctx', title: 'Word in context' }]);
    Popup.render(state({
        source: { text: '猫が好きだ', matched: 1 },
        sentence: '猫が好きだ。',
        sentenceEditable: true,
        noteSourceId: 'src-50',
        labels: { ...labels, aiSentenceChanged: 'Sentence changed', aiRegenerate: 'Regenerate', copySentence: 'Copy sentence' },
    }));

    // Open translation and deliver a result; committing edited sentence hides translation.
    tap(page.document.getElementById('translate'));
    const trReq = page.calls.findLast(([name]) => name === 'onTranslate')[1];
    Popup.showTranslation(trReq, { text: 'I like cats.', service: 'Bing', sentence: '猫が好きだ。' });
    assert.equal(page.document.getElementById('translation').hidden, false);
    Popup.update(state({
        source: { text: '猫が好きだ', matched: 1 },
        sentence: '前から猫が好きだ。',
        sentenceEditable: true,
        sentenceModified: true,
        sentenceRevision: 1,
        noteSourceId: 'src-50b',
        labels: { ...labels, aiSentenceChanged: 'Sentence changed', aiRegenerate: 'Regenerate', copySentence: 'Copy sentence' },
    }));
    assert.equal(page.document.getElementById('translation').hidden, true);

    // Open AI scenario and deliver a result.
    page.document.getElementById('ai-action').click();
    tap(page.document.querySelector('.ai-menu-row'));
    const aiReq = page.calls.findLast(([name]) => name === 'onAiRun')[1];
    Popup.showAiResult(aiReq, 'Explanation for original sentence.', false, false);
    assert.equal(page.document.getElementById('ai-panel').hidden, false);
    assert.equal(page.document.getElementById('ai-panel-stale').hidden, true);

    // Commit edited sentence via Popup.update -> AI panel stays open with stale banner + Regenerate.
    page.calls.length = 0;
    Popup.update(state({
        source: { text: '猫が好きだ', matched: 1 },
        sentence: '昔から猫が好きだ。',
        sentenceEditable: true,
        sentenceModified: true,
        sentenceRevision: 2,
        noteSourceId: 'src-51',
        labels: { ...labels, aiSentenceChanged: 'Sentence changed', aiRegenerate: 'Regenerate', copySentence: 'Copy sentence' },
    }));
    assert.equal(page.document.getElementById('translation').hidden, true);
    assert.equal(page.document.getElementById('ai-panel').hidden, false);
    assert.equal(page.document.getElementById('ai-panel-stale').hidden, false);
    assert.equal(page.document.getElementById('ai-panel-stale-text').textContent, 'Sentence changed');
    assert.equal(page.document.getElementById('ai-panel-stale-refresh').hidden, false);

    // Copy sentence copies the edited sentence.
    page.document.getElementById('copy-sentence').click();
    assert.deepEqual(page.calls.at(-1), ['onCopy', '昔から猫が好きだ。']);

    // Tapping Regenerate in stale banner re-runs scenario with forceRefresh=true and clears stale banner on reply.
    page.document.getElementById('ai-panel-stale-refresh').click();
    const regenCall = page.calls.findLast(([name]) => name === 'onAiRun');
    assert.equal(regenCall[2], 'word_ctx');
    assert.equal(regenCall[3], true);
    Popup.showAiResult(regenCall[1], 'Updated explanation.', false, false);
    assert.equal(page.document.getElementById('ai-panel-stale').hidden, true);

    // If scenario disappears from aiScenarios (e.g. lost sentence context), Regenerate button hides.
    Popup.update(state({
        source: { text: '猫が好きだ', matched: 1 },
        sentence: '猫',
        sentenceEditable: true,
        sentenceModified: true,
        sentenceRevision: 3,
        noteSourceId: 'src-52',
        labels: { ...labels, aiSentenceChanged: 'Sentence changed', aiRegenerate: 'Regenerate' },
    }));
    Popup.setAiScenarios([]);
    assert.equal(page.document.getElementById('ai-panel-stale-refresh').hidden, true);
    assert.equal(page.document.getElementById('ai-panel-regenerate').hidden, true);
});

test('sentence editor: subsequent Popup.update keeps stale AI panel, revert clears stale banner, and non-text AI closes', () => {
    const base = {
        source: { text: '猫が好きだ', matched: 1 },
        sentence: '猫が好きだ。',
        sentenceEditable: true,
        sentenceModified: false,
        sentenceRevision: 0,
        noteSourceId: 'src-60',
        labels: { ...labels, aiSentenceChanged: 'Sentence changed', aiRegenerate: 'Regenerate' },
    };
    Popup.setAiScenarios([{ id: 'explain', title: 'Explain' }]);
    Popup.render(state(base));

    // Completed AI panel stays open across sentence edit AND subsequent theme/status Popup.update calls.
    page.document.getElementById('ai-action').click();
    tap(page.document.querySelector('.ai-menu-row'));
    const req1 = page.calls.findLast(([name]) => name === 'onAiRun')[1];
    Popup.showAiResult(req1, 'Initial explanation', false, false);

    const edited = { ...base, sentence: '白い猫が好きだ。', sentenceModified: true, sentenceRevision: 1, noteSourceId: 'src-61' };
    Popup.update(state(edited));
    assert.equal(page.document.getElementById('ai-panel').hidden, false);
    assert.equal(page.document.getElementById('ai-panel-stale').hidden, false);

    // Subsequent Popup.update with same edited sentence (e.g. theme flip) must NOT close the stale AI panel.
    Popup.update(state({ ...edited, theme: 'dark' }));
    assert.equal(page.document.getElementById('ai-panel').hidden, false);
    assert.equal(page.document.getElementById('ai-panel-stale').hidden, false);

    // Reverting sentence back to original clears the stale banner.
    Popup.update(state({ ...base, theme: 'dark', sentenceRevision: 2, noteSourceId: 'src-62' }));
    assert.equal(page.document.getElementById('ai-panel').hidden, false);
    assert.equal(page.document.getElementById('ai-panel-stale').hidden, true);

    // Regenerating in-flight cancels spinner and marks existing answer stale on sentence change.
    const cancelsBefore = page.calls.filter(([name]) => name === 'onAiCancel').length;
    page.document.getElementById('ai-panel-regenerate').click();
    assert.equal(page.document.getElementById('ai-panel-loading').hidden, false);
    Popup.update(state({ ...edited, theme: 'dark', sentenceRevision: 3, noteSourceId: 'src-63' }));
    assert.ok(page.calls.filter(([name]) => name === 'onAiCancel').length > cancelsBefore);
    assert.equal(page.document.getElementById('ai-panel').hidden, false);
    assert.equal(page.document.getElementById('ai-panel-loading').hidden, true);
    assert.equal(page.document.getElementById('ai-panel-stale').hidden, false);

    // Cancelling or failing regeneration while showing a stale answer keeps the stale banner visible.
    page.document.getElementById('ai-panel-stale-refresh').click();
    assert.equal(page.document.getElementById('ai-panel-loading').hidden, false);
    page.document.getElementById('ai-panel-cancel').click();
    assert.equal(page.document.getElementById('ai-panel-loading').hidden, true);
    assert.equal(page.document.getElementById('ai-panel-stale').hidden, false);

    page.document.getElementById('ai-panel-stale-refresh').click();
    const failRegenReq = page.calls.findLast(([name]) => name === 'onAiRun')[1];
    Popup.showAiError(failRegenReq, 'Temporary error');
    assert.equal(page.document.getElementById('ai-panel-loading').hidden, true);
    assert.equal(page.document.getElementById('ai-panel-stale').hidden, false);

    // Loading without prior text closes on sentence change.
    page.document.getElementById('ai-panel-close').click();
    page.document.getElementById('ai-action').click();
    tap(page.document.querySelector('.ai-menu-row'));
    assert.equal(page.document.getElementById('ai-panel').hidden, false);
    Popup.update(state({ ...base, theme: 'dark', sentenceRevision: 4, noteSourceId: 'src-64' }));
    assert.equal(page.document.getElementById('ai-panel').hidden, true);

    // Error-only AI panel closes on sentence change.
    page.document.getElementById('ai-action').click();
    tap(page.document.querySelector('.ai-menu-row'));
    const errReq = page.calls.findLast(([name]) => name === 'onAiRun')[1];
    Popup.showAiError(errReq, 'Network error');
    assert.equal(page.document.getElementById('ai-panel').hidden, false);
    Popup.update(state({ ...edited, theme: 'dark', sentenceRevision: 5, noteSourceId: 'src-65' }));
    assert.equal(page.document.getElementById('ai-panel').hidden, true);
});

test('sentence editor: selection guard, keyboard activation, focus restoration, and root kanji card', () => {
    // Root kanji card enables #source editing.
    Popup.render(state({
        source: { text: '猫', matched: 1 },
        results: [],
        kanji: { character: '猫', entries: [{ dictionary: 'KANJIDIC', definitions: ['cat'] }] },
        sentence: '猫が好きだ。',
        sentenceEditable: true,
        sentenceModified: false,
        noteSourceId: 'src-kanji',
    }));
    const source = page.document.getElementById('source');
    assert.equal(source.dataset.editable, 'true');

    // Non-empty text selection suppresses opening the sentence editor.
    const editCountBefore = page.calls.filter(([name]) => name === 'onEditSentence').length;
    const origGetSelection = page.window.getSelection;
    page.window.getSelection = () => ({ toString: () => '猫' });
    source.click();
    assert.equal(page.calls.filter(([name]) => name === 'onEditSentence').length, editCountBefore);
    page.window.getSelection = origGetSelection;

    // Keyboard Enter and Space activate sentence editing.
    source.dispatchEvent(new page.window.KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true }));
    source.dispatchEvent(new page.window.KeyboardEvent('keydown', { key: ' ', bubbles: true, cancelable: true }));
    const editCalls = page.calls.filter(([name]) => name === 'onEditSentence').slice(editCountBefore);
    assert.deepEqual(editCalls, [['onEditSentence', 'src-kanji'], ['onEditSentence', 'src-kanji']]);

    // focusSourceHeader restores keyboard focus to #source when editable.
    Popup.focusSourceHeader();
    assert.equal(page.document.activeElement, source);
});

test('heavier text scriptObserver ignores mutations inside #audio-editor, #sl-editor-pill, and #sl-dialog-layer', async () => {
    Popup.setAppearance({
        textWeight: 600,
        textStroke: 0,
        textScope: 'script',
        scriptPattern: '[A-Za-z]',
    });
    Popup.render(state({ source: { text: 'hello world', matched: 5 }, results: [result('hello', '', 'greeting')] }));
    await settle();
    assert.ok(content.querySelectorAll('.script-run').length > 0);
    assert.ok(page.document.getElementById('source').querySelectorAll('.script-run').length > 0);

    const editor = page.document.getElementById('audio-editor');
    const pill = page.document.getElementById('sl-editor-pill');
    const dialogLayer = page.document.getElementById('sl-dialog-layer');
    const AudioEditor = page.global('AudioEditor');
    AudioEditor.open({
        operation: 'latin-script',
        totalFrames: 480000,
        selection: [100000, 300000],
        term: 'hello',
        reading: 'world',
    });
    page.document.getElementById('sl-dialog-title').textContent = 'Dialog Title';
    page.document.getElementById('sl-pill-title').textContent = 'Sentence audio';
    await settle();

    assert.equal(editor.querySelectorAll('.script-run').length, 0);
    assert.equal(pill.querySelectorAll('.script-run').length, 0);
    assert.equal(dialogLayer.querySelectorAll('.script-run').length, 0);
    AudioEditor.close();
});

test('setAppearance skips rewriting unchanged fontFaces, customCss, and font preload on collapsedDictionaries changes', () => {
    const fontFacesEl = page.document.getElementById('font-faces');
    const customCssEl = page.document.getElementById('custom-css');
    let fontFacesWrites = 0;
    let customCssWrites = 0;
    const origFontFacesDesc = Object.getOwnPropertyDescriptor(page.window.Node.prototype, 'textContent');
    Object.defineProperty(fontFacesEl, 'textContent', {
        configurable: true,
        get() { return origFontFacesDesc.get.call(this); },
        set(v) { fontFacesWrites++; origFontFacesDesc.set.call(this, v); },
    });
    Object.defineProperty(customCssEl, 'textContent', {
        configurable: true,
        get() { return origFontFacesDesc.get.call(this); },
        set(v) { customCssWrites++; origFontFacesDesc.set.call(this, v); },
    });
    let preloadCalls = 0;
    Object.defineProperty(page.document, 'fonts', {
        configurable: true,
        value: {
            load: () => {
                preloadCalls++;
                return Promise.resolve([]);
            },
        },
    });

    const baseAppearance = {
        fontFaces: '@font-face { font-family: "TestFont"; src: local("TestFont"); }',
        customCss: '.tag { color: blue; }',
        preload: 'TestFont',
        preloadText: '猫',
        collapsedDictionaries: [],
    };
    Popup.render(state());
    Popup.setAppearance(baseAppearance);
    assert.equal(fontFacesWrites, 1);
    assert.equal(customCssWrites, 1);
    assert.equal(preloadCalls, 1);

    // Toggling collapsedDictionaries with identical CSS/fonts must not rewrite style nodes or reload fonts.
    Popup.setAppearance({ ...baseAppearance, collapsedDictionaries: ['Dict [1]'] });
    assert.equal(fontFacesWrites, 1);
    assert.equal(customCssWrites, 1);
    assert.equal(preloadCalls, 1);

    // Updating customCss rewrites only #custom-css.
    Popup.setAppearance({ ...baseAppearance, customCss: '.tag { color: green; }' });
    assert.equal(fontFacesWrites, 1);
    assert.equal(customCssWrites, 2);
    assert.equal(preloadCalls, 1);

    // Updating fontFaces rewrites #font-faces and re-triggers font preload.
    Popup.setAppearance({ ...baseAppearance, fontFaces: '@font-face { font-family: "TestFont"; src: local("Alt"); }', customCss: '.tag { color: green; }' });
    assert.equal(fontFacesWrites, 2);
    assert.equal(customCssWrites, 2);
    assert.equal(preloadCalls, 2);
});

test('Naminori target: duplicate_naminori_exists allows non-blocking tap, shows hold actions, setup label, and inflection metadata', () => {
    const css = readFileSync(new URL('../../main/assets/popup/popup.css', import.meta.url), 'utf8');
    assert.match(css, /@keyframes dup-dots/);
    assert.match(css, /:root\[data-theme="eink"\] \.action-add\[data-state="duplicate_checking"\]/);

    Popup.setActions({ anki: true, audio: false });
    Popup.setNoteConfig({
        markers: ['expression', 'reading'],
        offerPictureFieldSetup: true,
        offerAudioFieldSetup: true,
        targetKind: 'naminori',
        naminoriOpenMode: 'app',
        naminoriDeckName: 'Anime',
    });
    const inflectedResult = {
        matched: '食べた',
        trace: [{ name: 'past' }],
        term: {
            expression: '食べる',
            reading: 'たべる',
            glossaries: [{ dictionary: 'Dict [1]', content: JSON.stringify(['to eat']) }],
        },
    };
    Popup.render(state({
        noteLanguage: 'ja',
        sentence: '猫が魚を食べた。',
        results: [inflectedResult],
        labels: {
            ...labels,
            addExample: 'Add example',
            openInNaminori: 'Open in Naminori',
            openOnNaminoriWeb: 'Open on naminori.fun',
            enableInNaminori: 'Enable in Naminori',
        },
    }));

    const add = content.querySelector('.action-add');
    Popup.setNoteStates({ 0: 'duplicate_naminori_exists' });
    assert.equal(add.dataset.icon, 'openAdd');
    assert.equal(add.getAttribute('aria-label'), 'Add example');

    // Single tap must NOT open Naminori — it submits a new example immediately.
    page.calls.length = 0;
    tap(add);
    assert.equal(page.calls.some(([name]) => name === 'onOpenNote'), false);
    const preparedCall = page.calls.find(([name]) => name === 'onPrepareNote');
    assert.ok(preparedCall);
    const preparedPayload = JSON.parse(preparedCall[3]);
    assert.equal(preparedPayload.matchedText, '食べた');
    assert.equal(preparedPayload.hasDeinflectionTrace, true);
    assert.equal(page.calls.some(([name]) => name === 'onCommitPreparedNote'), true);

    // Clear preparing flag, hold button to verify Naminori setup chip & hold menu omits open-card action.
    Popup.setNoteStates({ 0: 'duplicate_naminori_exists' });
    hold(add);
    const setupText = [...page.document.querySelectorAll('.add-menu-setup .add-menu-chip-label')].map(el => el.textContent);
    assert.equal(setupText.some(t => t.includes('Enable in Naminori')), true);
    const actionLabels = [...page.document.querySelectorAll('.add-menu-actions .menu-label')].map(el => el.textContent);
    assert.deepEqual(actionLabels, ['Add example']);

    // Dismiss open menu cleanly via outside pointerdown/pointerup before testing other modes.
    press(page.document.body, 'pointerdown');
    press(page.document.body, 'pointerup');

    Popup.setNoteConfig({
        markers: ['expression', 'reading'],
        offerPictureFieldSetup: false,
        offerAudioFieldSetup: false,
        targetKind: 'naminori',
        naminoriOpenMode: 'web',
    });
    Popup.setNoteStates({ 0: 'duplicate_naminori_exists' });
    hold(add);
    assert.deepEqual(
        [...page.document.querySelectorAll('.add-menu-actions .menu-label')].map(el => el.textContent),
        ['Add example'],
    );
    press(page.document.body, 'pointerdown');
    press(page.document.body, 'pointerup');

    Popup.setNoteConfig({
        markers: ['expression', 'reading'],
        offerPictureFieldSetup: false,
        offerAudioFieldSetup: false,
        targetKind: 'naminori',
        naminoriOpenMode: 'none',
    });
    Popup.setNoteStates({ 0: 'duplicate_naminori_exists' });
    hold(add);
    assert.deepEqual(
        [...page.document.querySelectorAll('.add-menu-actions .menu-label')].map(el => el.textContent),
        ['Add example'],
    );
});
