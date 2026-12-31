import assert from 'node:assert/strict';
import { test } from 'node:test';
import { renderPage } from '../../../../../scripts/page-tests/harness.mjs';

const { window } = renderPage();
const anki = window.YomitanAnki;
const plain = value => JSON.parse(JSON.stringify(value));

test('morae join small kana to the previous character', () => {
    assert.deepEqual(plain(anki.morae('きょうしゅう')), ['きょ', 'う', 'しゅ', 'う']);
});

test('downstep positions of high-low patterns', () => {
    assert.deepEqual(plain(anki.downstepPositions('HLL')), [1]);
    assert.deepEqual(plain(anki.downstepPositions('LHHL')), [3]);
    assert.deepEqual(plain(anki.downstepPositions('LHH')), [0]);
    assert.deepEqual(plain(anki.downstepPositions('HHH')), [-1]);
});

test('pitch categories follow the word class', () => {
    assert.equal(anki.pitchCategory('はし', 0, ['n']), 'heiban');
    assert.equal(anki.pitchCategory('はし', 1, ['n']), 'atamadaka');
    assert.equal(anki.pitchCategory('はし', 2, ['n']), 'odaka');
    assert.equal(anki.pitchCategory('たまご', 2, ['n']), 'nakadaka');
    assert.equal(anki.pitchCategory('たべる', 2, ['v1']), 'kifuku');
    assert.equal(anki.pitchCategory('たべる', 0, ['v1']), 'heiban');
    assert.equal(anki.pitchCategory('はし', 'HLL', ['n']), 'atamadaka');
});

test('a suru noun is not treated as a verb', () => {
    assert.equal(anki.isNonNounVerbOrAdjective(['vs', 'n']), false);
    assert.equal(anki.isNonNounVerbOrAdjective(['vs']), true);
    assert.equal(anki.isNonNounVerbOrAdjective(['adj-i']), true);
    assert.equal(anki.isNonNounVerbOrAdjective(['n']), false);
});

test('furigana follows an inflected source text', () => {
    assert.deepEqual(plain(anki.distributeFuriganaInflected('食べる', 'たべる', '食べた')), [['食', 'た'], ['べた', '']]);
    assert.deepEqual(plain(anki.distributeFuriganaInflected('たべる', 'たべる', 'たべた')), [['たべた', '']]);
    assert.deepEqual(plain(anki.distributeFuriganaInflected('食べる', 'たべる', '食べる')), [['食', 'た'], ['べる', '']]);
});

test('pronunciation text has inline styles and no classes or data attributes', () => {
    const html = anki.pronunciation('text', 'はし', 1);
    assert.match(html, /^<span style="display:inline;">/);
    assert.doesNotMatch(html, /class=|data-/);
    assert.match(html, /border-top-style:solid/);
    assert.match(html, />は<\/span>/);
});

test('pronunciation position and graphs', () => {
    assert.match(anki.pronunciation('position', 'はし', 2), /\[<\/span><span[^>]*>2<\/span><span[^>]*>]/);
    const graph = anki.pronunciation('graph', 'はし', 0);
    assert.match(graph, /^<svg/);
    assert.equal((graph.match(/<circle/g) || []).length, 2);
    assert.match(anki.pronunciation('graph-jj', 'きょう', 1), /<text[^>]*>き<\/text><text[^>]*>ょ<\/text>/);
    assert.equal(anki.pronunciation('unknown', 'はし', 0), '');
    assert.equal(anki.pronunciation('text', '', 0), '');
});

test('plain glossaries escape text and mark readings', () => {
    assert.equal(anki.glossaryPlain(['a<b', { type: 'text', text: 'c' }], 'D'), 'a&lt;b<br>c');
    const ruby = { type: 'structured-content', content: { tag: 'ruby', content: ['漢', { tag: 'rt', content: 'かん' }] } };
    assert.equal(anki.glossaryPlain([ruby], 'D'), '漢[かん]');
});

test('glossary markup inlines structured content styles', () => {
    const table = {
        type: 'structured-content',
        content: { tag: 'table', content: [{ tag: 'tr', content: [{ tag: 'td', content: 'x' }] }] },
    };
    const html = anki.glossaryHtml([table], 'D', {});
    assert.match(html, /<td[^>]*style="[^"]*border-style:solid/);
    assert.doesNotMatch(html, /class="gloss-sc/);
});

test('dictionary css is scoped to the glossary', () => {
    assert.match(anki.glossaryCss('.a { color: red }'), /\.yomitan-glossary \.a/);
});

test('one-line dictionary CSS preserves whitespace and CSS escapes', () => {
    const { singleLineCss } = window.YomitanRender;
    const css = [
        '.entry',
        '[title="double  space"]::before { content: "line\\',
        'break \\61\\',
        String.raw`b\62`,
        String.raw`c\A next"; background: url(../x/*asset); }`,
        '/* comment',
        'continues */ .next { color: blue }',
    ].join('\r\n');

    assert.equal(singleLineCss(css), String.raw`.entry [title="double  space"]::before { content: "linebreak \61 b\62 c\A next"; background: url(../x/*asset); } /* comment continues */ .next { color: blue }`);
    const invalid = '.entry { content: "unescaped\nnewline"; }';
    assert.equal(singleLineCss(invalid), invalid);
});

test('one-line dictionary CSS distinguishes unquoted URLs from hash tokens', () => {
    const { singleLineCss } = window.YomitanRender;
    const continuation = '"a\\\nb"';
    const css = String.raw`.entry { background: u\72l(../x/*asset); content: ${continuation}; /* comment */ --hash: #url(foo ${continuation}); --token: <!--url(../x/*asset); content: ${continuation}; }`;
    const expected = String.raw`.entry { background: u\72l(../x/*asset); content: "ab"; /* comment */ --hash: #url(foo "ab"); --token: <!--url(../x/*asset); content: "ab"; }`;
    assert.equal(singleLineCss(css), expected);
});

test('a line break in the dictionary title stays inside the scope selector', () => {
    const title = 'A' + String.fromCharCode(10) + '] {} * { display: none } z' + String.fromCharCode(34, 92);
    const css = window.YomitanRender.dictionaryCss('.a { color: red }', title);
    assert.ok(!css.includes(String.fromCharCode(10)), 'no raw line break');
    const prefix = '.yomitan-glossary [data-dictionary=' + String.fromCharCode(34) + 'A' + String.fromCharCode(92) + 'a ] {} * { display: none } z'
        + String.fromCharCode(92, 34, 92, 92, 34) + '] .a {';
    assert.ok(css.startsWith(prefix), css);
});

test('statement at-rules do not swallow the next rule', () => {
    const css = window.YomitanRender.scopeCss('@charset "utf-8";\n@import url(x.css);\n.a { color: red }', '.p');
    assert.doesNotMatch(css, /@charset|@import/);
    assert.match(css, /\.p \.a \{ color: red \}/);
});

// The check that warns about files from the internet reads the dictionary's own CSS, while the page gets the scoped
// output, so a rule the check sees commented out must stay commented out in that output.
const HIDDEN_FONT = '@font-face { font-family: Q; src: url(https://h.example.com/q.woff) }';
const stillCommented = (scoped, what) => {
    const open = scoped.indexOf('/*');
    const at = scoped.indexOf(HIDDEN_FONT);
    assert.ok(at === -1 || (open !== -1 && open < at && scoped.indexOf('*/', open + 2) > at), what);
};

test('dropping a statement at-rule uncovers no rules inside a comment', () => {
    const hidden = '@x /*;\n' + HIDDEN_FONT + '\n*/\n.a { color: red }';
    stillCommented(window.YomitanRender.scopeCss(hidden, '.p'), 'comment after a semicolon');
    const quoted = window.YomitanRender.scopeCss('@import "a;b.css";\n.a { color: red }', '.p');
    assert.doesNotMatch(quoted, /b\.css/);
    assert.match(quoted, /\.p \.a \{ color: red \}/);
    const unclosed = window.YomitanRender.scopeCss('@charset "utf-8;\n.a { color: red }', '.p');
    assert.equal(unclosed, '\n.p .a { color: red }');
});

test('a carriage return or form feed ends a string of a statement at-rule', () => {
    // A browser ends a string at any line break, so `/*` after one opens a comment and the at-rule never reaches a `;`.
    for (const br of ['\r', '\f']) {
        const hidden = '@x "a' + br + '/*" ;\n' + HIDDEN_FONT + '\n*/';
        stillCommented(window.YomitanRender.scopeCss(hidden, '.p'), JSON.stringify(br));
    }
    const crlf = window.YomitanRender.scopeCss('@charset "utf-8;\r\n.a { color: red }', '.p');
    assert.equal(crlf, '\r\n.p .a { color: red }');
});

test('an unquoted url() of a statement at-rule is one address, not CSS', () => {
    const hidden = '@x url(a") /*;\n' + HIDDEN_FONT + '\n*/';
    stillCommented(window.YomitanRender.scopeCss(hidden, '.p'), 'quote inside an address');
    const semicolon = window.YomitanRender.scopeCss('@import url(a;b.css);\n.a { color: red }', '.p');
    assert.doesNotMatch(semicolon, /b\.css/);
    assert.match(semicolon, /\.p \.a \{ color: red \}/);
    // A name that only ends in "url" is not one, so its `/*` opens a comment, as it does for a browser.
    const named = window.YomitanRender.scopeCss('@x myurl(/*) ;\n.a { color: red }', '.p');
    assert.doesNotMatch(named, /\.p \.a/);
    const string = window.YomitanRender.scopeCss('@import url( "a;b.css" );\n.a { color: red }', '.p');
    assert.doesNotMatch(string, /b\.css/);
    assert.match(string, /\.p \.a \{ color: red \}/);
});

test('a brace inside a comment, a string or an address does not end the rule', () => {
    // A browser reads those three as text, so a `{` or `}` inside one neither opens nor closes a block. Taking one for
    // a brace would leave the rest of the stylesheet unscoped, and a dictionary could style the whole page.
    const hiding = [
        '.a /*{*/ { color: red }',
        '.a[x="{"] { color: red }',
        '.a { content: "}" }',
        '.a { /*}*/ color: red }',
        '.a { background: url(a{b) }',
        '.a { background: url(a}b) }',
        '.a { color: red; /*{*/ }',
        '.a { .n /*{*/ { color: red } }',
        '.a { .n { content: ";}" } color: red }',
        '@media all { .a { content: "}" } }',
    ];
    for (const rule of hiding) {
        const scoped = window.YomitanRender.scopeCss(rule + '\n.b { color: blue }', '.p');
        assert.ok(scoped.includes('.p .b { color: blue }'), rule);
        // `&` at the top level of the page's styles resolves to the document root, so it is an escape of its own.
        assert.ok(!scoped.includes('& .b'), rule);
    }
});

test('keyframe selectors are kept as they are', () => {
    const css = window.YomitanRender.scopeCss('@keyframes spin { from { opacity: 0 } 50% { opacity: 1 } }', '.p');
    assert.match(css, /from \{ opacity: 0 \}/);
    assert.doesNotMatch(css, /\.p from|\.p 50%/);
});

test('rules inside media queries are scoped', () => {
    const css = window.YomitanRender.scopeCss('@media (min-width: 1px) { .a { color: red } }', '.p');
    assert.match(css, /@media \(min-width: 1px\)/);
    assert.match(css, /\.p \.a/);
});

test('kanji outside the basic plane get furigana of their own', () => {
    const segments = window.YomitanRender.furiganaSegments('𠮟る', 'しかる');
    assert.deepEqual(plain(segments), [['𠮟', 'しか'], ['る', '']]);
});

test('structured content keeps only the style properties Yomitan allows', () => {
    const parent = window.document.createElement('div');
    const node = { type: 'structured-content', content: { tag: 'span', style: { color: 'red', position: 'fixed', marginTop: 1 }, content: 'x' } };
    window.YomitanRender.renderGlossary(parent, [node], 'D', {});
    const span = parent.querySelector('.gloss-sc-span');
    assert.equal(span.style.color, 'red');
    assert.equal(span.style.position, '');
    assert.equal(span.style.marginTop, '1em');
});

test('quote entities left in plain text show as quote marks', () => {
    const parent = window.document.createElement('div');
    const text = 'a &quot;b&quot; &apos;c&apos; &amp;';
    const node = { type: 'structured-content', content: { tag: 'span', content: text } };
    window.YomitanRender.renderGlossary(parent, [text, { type: 'text', text }, node], 'D', {});
    const items = [...parent.querySelectorAll('.glossary-item')].map(item => item.textContent);
    assert.deepEqual(items, Array(3).fill('a "b" ' + "'c' &amp;"));
});

test('structured content data attributes are named as yomitan names them', () => {
    const span = data => ({ type: 'structured-content', content: { tag: 'span', data, content: 'x' } });
    const attributes = data => {
        const parent = window.document.createElement('div');
        window.YomitanRender.renderGlossary(parent, [span(data)], 'D', {});
        return Array.from(parent.querySelectorAll('*'))
            .flatMap(node => Array.from(node.attributes).map(attribute => attribute.name))
            .filter(name => name.startsWith('data-sc'));
    };
    assert.deepEqual(attributes({ fooBar: '1' }), ['data-sc-foo-bar']);
    assert.deepEqual(attributes({ Class: '1' }), ['data-sc-class']);
    // Keys in other scripts follow data-sc as written, Korean and Cyrillic as well as CJK.
    assert.deepEqual(attributes({ '日本': '1' }), ['data-sc日本']);
    assert.deepEqual(attributes({ '한국': '1' }), ['data-sc한국']);
    assert.deepEqual(attributes({ 'ключ': '1' }), ['data-scКлюч']);
    assert.deepEqual(attributes({ '1x': '1' }), ['data-sc1x']);
    // A key the dataset cannot take is skipped.
    assert.deepEqual(attributes({ 'foo-bar': '1' }), []);
});

test('glossaryPlain inserts br between structured-content block elements', () => {
    const bkrsLike = {
        type: 'structured-content',
        content: {
            tag: 'div',
            data: { bkrs: 'entry' },
            content: [
                { tag: 'div', data: { bkrs: 'sec' }, content: [{ tag: 'span', data: { bkrs: 'sec-num' }, content: 'I' }, ' прил.'] },
                {
                    tag: 'div',
                    data: { bkrs: 'sense' },
                    content: [
                        { tag: 'span', data: { bkrs: 'num' }, content: '1)' },
                        ' ',
                        { tag: 'span', data: { bkrs: 'pin' }, content: 'hǎo' },
                        ' ',
                        { tag: 'span', data: { content: 'glossary' }, content: 'хороший' },
                    ],
                },
                {
                    tag: 'div',
                    data: { bkrs: 'sub' },
                    content: [{ tag: 'span', data: { bkrs: 'sub-num' }, content: 'а)' }, ' ', { tag: 'span', data: { content: 'glossary' }, content: 'подзначение' }],
                },
                {
                    tag: 'div',
                    data: { bkrs: 'ex' },
                    content: [{ tag: 'span', data: { bkrs: 'ex-zh' }, content: '好朋友' }, ' ', { tag: 'span', data: { bkrs: 'ex-tr' }, content: 'хороший друг' }],
                },
                { tag: 'div', data: { bkrs: 'line' }, content: ['см. ', { tag: 'a', data: { bkrs: 'ref' }, href: '?query=%E5%A5%BD%E5%A5%BD', content: '好好' }] },
            ],
        },
    };
    assert.equal(
        anki.glossaryPlain([bkrsLike], 'BKRS zh-ru'),
        'I прил.<br>1) hǎo хороший<br>а) подзначение<br>好朋友 хороший друг<br>см. 好好',
    );
});

test('glossaryHtml keeps data-sc-bkrs on ref links without gloss-sc-a class', () => {
    const entry = {
        type: 'structured-content',
        content: {
            tag: 'div',
            data: { bkrs: 'entry' },
            content: [{ tag: 'div', data: { bkrs: 'line' }, content: ['см. ', { tag: 'a', data: { bkrs: 'ref' }, href: '?query=a', content: '好好' }] }],
        },
    };
    const html = anki.glossaryHtml([entry], 'BKRS zh-ru', {});
    assert.match(html, /<a[^>]*data-sc-bkrs="ref"[^>]*>好好<\/a>/);
    assert.doesNotMatch(html, /class="gloss-sc-a"/);

    const doc = window.document;
    const root = doc.createElement('div');
    root.className = 'yomitan-glossary';
    root.innerHTML = html;
    assert.ok(root.querySelector('a[data-sc-bkrs="ref"]'));
    assert.match(anki.glossaryCss('a[data-sc-bkrs="ref"] { color: var(--accent, #7c6cc4); }'), /\.yomitan-glossary a\[data-sc-bkrs="ref"\]/);
});
