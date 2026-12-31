import assert from 'node:assert/strict';
import { test } from 'node:test';
import { notePage } from '../../../../scripts/page-tests/harness.mjs';

const page = notePage();
const NoteData = page.global('NoteData');

const result = {
    matched: '食べた',
    trace: [{ name: 'past' }],
    term: {
        expression: '食べる',
        reading: 'たべる',
        rules: 'v1',
        glossaries: [
            { dictionary: 'Jitendex [2026]', content: '["to eat", "to live on"]', definitionTags: 'v1', termTags: 'common' },
            {
                dictionary: 'Pictures',
                content: JSON.stringify([{ type: 'structured-content', content: { tag: 'img', path: 'img/eat.png', width: 10, height: 10 } }]),
            },
        ],
        frequencies: [
            { dictionary: 'JPDB', values: [{ value: 1, displayValue: '1000㋕' }] },
            { dictionary: 'BCCWJ', values: [{ value: 2000 }] },
            { dictionary: 'Occurrences', values: [{ value: 50 }] },
        ],
        pitches: [{ dictionary: 'Kanjium', pitches: [{ position: 2 }] }],
    },
};
const context = {
    frequencyModes: { JPDB: 'rank-based', BCCWJ: 'rank-based', Occurrences: 'occurrence-based' },
    query: '食べた<b>',
};

test('headword, furigana and reading markers', () => {
    const { values, term } = NoteData.build(result, context);
    assert.equal(values.expression, '食べる');
    assert.equal(values.reading, 'たべる');
    assert.equal(values.furigana, '<ruby>食<rt>た</rt></ruby>べる');
    assert.equal(values['furigana-plain'], '食[た]べる');
    assert.equal(values['cloze-body-kana'], 'たべた');
    assert.equal(values.conjugation, 'past');
    assert.equal(values['search-query'], '食べた&lt;b&gt;');
    assert.equal(values['part-of-speech'], 'Ichidan verb');
    assert.equal(values.tags, 'common, v1');
    assert.equal(values.dictionary, 'Jitendex [2026]');
    assert.deepEqual(JSON.parse(JSON.stringify(term)), { expression: '食べる', reading: 'たべる' });
});

test('frequency numbers follow the dictionary modes', () => {
    const { values } = NoteData.build(result, context);
    assert.equal(values['frequency-harmonic-rank'], '1333');
    assert.equal(values['frequency-average-rank'], '1500');
    assert.equal(values['frequency-harmonic-occurrence'], '50');
    assert.equal(values['single-frequency-number-jpdb'], '1000');
    assert.match(values.frequencies, /<li>JPDB: 1000㋕<\/li><li>BCCWJ: 2000<\/li>/);
    const none = NoteData.build({ term: { expression: 'x', glossaries: [] } }, {});
    assert.equal(none.values['frequency-harmonic-rank'], '9999999');
    assert.equal(none.values['frequency-average-occurrence'], '0');
});

test('glossary markers in Yomitan formats', () => {
    const { values } = NoteData.build(result, context);
    assert.match(values['glossary-first'], /<i>\(v1, Jitendex \[2026\]\)<\/i> <ul><li>to eat<\/li><li>to live on<\/li><\/ul>/);
    assert.match(values['glossary-first-brief'], /class="yomitan-glossary"><ul>/);
    assert.equal(values['glossary-plain'].split('<br>')[0], '(Jitendex [2026])');
    assert.match(values['glossary-plain-no-dictionary'], /^to eat<br>to live on/);
    assert.match(values['single-glossary-jitendex-2026'], /to eat/);
    assert.doesNotMatch(values['single-glossary-jitendex-2026'], /eat\.png|screenlate-media/);
    assert.match(values['glossary-jitendex'], /to eat/);
});

test('glossary images become media placeholders', () => {
    const { values, media } = NoteData.build(result, context, ['single-glossary-pictures']);
    assert.equal(media.length, 1);
    assert.deepEqual(JSON.parse(JSON.stringify(media[0])), {
        dictionary: 'Pictures',
        path: 'img/eat.png',
        placeholder: 'screenlate-media-0~',
    });
    assert.match(values['single-glossary-pictures'], /src="screenlate-media-0~"/);
});

test('Wikipedia footer icon is omitted from Anki export while real images and gaiji stay', () => {
    const wikiTerm = {
        term: {
            expression: 'コンビニ',
            reading: 'コンビニ',
            glossaries: [
                {
                    dictionary: 'JA Wikipedia',
                    content: JSON.stringify([{
                        type: 'structured-content',
                        content: [
                            { tag: 'ul', content: [{ tag: 'li', content: 'Convenience store.' }], data: { wikipedia: 'abstract' } },
                            {
                                tag: 'div',
                                data: { wikipedia: 'footer' },
                                content: [{
                                    tag: 'span',
                                    content: [
                                        {
                                            tag: 'img',
                                            path: 'assets/wikipedia-icon.png',
                                            collapsed: false,
                                            collapsible: false,
                                            width: 1,
                                            height: 1,
                                            sizeUnits: 'em',
                                            verticalAlign: 'middle',
                                        },
                                        ' ',
                                        { tag: 'a', href: 'https://ja.wikipedia.org/wiki/test', content: 'Wikipedia' },
                                    ],
                                }],
                            },
                        ],
                    }]),
                },
                {
                    dictionary: 'Monolingual',
                    content: JSON.stringify([{
                        type: 'structured-content',
                        content: {
                            tag: 'img',
                            path: 'gaiji/u9999.png',
                            width: 1,
                            height: 1,
                            sizeUnits: 'em',
                            appearance: 'monochrome',
                            collapsible: false,
                        },
                    }]),
                },
                {
                    dictionary: 'WikiAlt',
                    content: JSON.stringify([{
                        type: 'structured-content',
                        content: {
                            tag: 'img',
                            path: 'img/wikipedia_logo.png',
                            width: 16,
                            height: 16,
                            collapsible: false,
                        },
                    }]),
                },
            ],
        },
    };
    const { values, media } = NoteData.build(wikiTerm, { styles: [] }, ['glossary']);
    assert.match(values.glossary, /Wikipedia/);
    assert.doesNotMatch(values.glossary, /wikipedia-icon|wikipedia_logo/);
    assert.equal(media.length, 1);
    assert.equal(media[0].path, 'gaiji/u9999.png');
    assert.match(values.glossary, /src="screenlate-media-0~"/);
});

test('pitch accent markers', () => {
    const { values } = NoteData.build(result, context);
    assert.match(values['pitch-accent-positions'], />2</);
    assert.equal(values['pitch-accent-categories'], 'kifuku');
    assert.match(values['pitch-accents'], /^<span style=/);
});

test('only the requested markers are computed', () => {
    const { values } = NoteData.build(result, context, ['expression', 'single-frequency-number-bccwj']);
    assert.deepEqual(Object.keys(values).sort(), ['expression', 'single-frequency-number-bccwj']);
    assert.equal(values['single-frequency-number-bccwj'], '2000');
});

test('Japanese export colors each accent pattern in the four pronunciation markers', () => {
    const word = {
        ...result,
        lang: 'ja',
        term: { ...result.term, rules: 'n', pitches: [{ pitches: [{ position: 0 }, { position: 1 }, { position: 2 }, { position: 3 }] }] },
    };
    const original = NoteData.build(word, context).values;
    const colored = NoteData.build(word, { ...context, pronunciationColors: true }).values;
    for (const marker of ['pitch-accents', 'pitch-accent-graphs', 'pitch-accent-graphs-jj']) {
        assert.match(colored[marker], /^<ol><li><span style="color:#3b82f6">/);
        assert.match(colored[marker], /<li><span style="color:#e53935">/);
        assert.match(colored[marker], /<li><span style="color:#ea7a1a">/);
        assert.match(colored[marker], /<li><span style="color:#2e9e44">/);
        assert.doesNotMatch(original[marker], /style="color:#3b82f6"/);
    }
    for (const marker of ['expression', 'reading', 'furigana', 'furigana-plain', 'pitch-accent-positions', 'pitch-accent-categories']) {
        assert.equal(colored[marker], original[marker]);
    }
    const verb = NoteData.build({ ...result, lang: 'ja' }, { pronunciationColors: true });
    assert.match(verb.values['pitch-accents'], /^<span style="color:#a855f7">/);
});

test('pinyin export colors reading and ruby only, including a neutral tone', () => {
    const word = { lang: 'zh-Hans', term: { expression: '妈麻马骂吗', reading: 'mā má mǎ mà ma', glossaries: [] } };
    const options = { pronunciationColors: true };
    const { values } = NoteData.build(word, options);
    const colors = ['#e53935', '#ea7a1a', '#2e9e44', '#3b82f6', '#888888'];
    const syllables = ['mā', 'má', 'mǎ', 'mà', 'ma'].map((text, i) => `<span style="color:${colors[i]}">${text}</span>`);
    assert.equal(values.reading, syllables.join(' '));
    assert.equal(values.expression, word.term.expression);
    assert.equal(values['furigana-plain'], NoteData.build(word, {}).values['furigana-plain']);
    assert.match(values.furigana, /^<ruby>妈<rt><span style="color:#e53935">/);
    const parts = [{ text: '媽麻馬罵嗎', expression: word.term.expression, reading: word.term.reading }];
    const sentence = NoteData.sentenceFurigana(parts, word.lang, true);
    assert.equal(sentence.plain, NoteData.sentenceFurigana(parts, word.lang).plain);
    assert.match(sentence.html, /<ruby>嗎<rt><span style="color:#888888">ma<\/span>/);
});

test('Jyutping export colors tones five and six distinctly and other languages keep their original markup', () => {
    const yue = NoteData.build({ lang: 'yue', term: { expression: '我哋', reading: 'ngo5 dei6' } }, { pronunciationColors: true });
    assert.equal(yue.values.reading, '<span style="color:#a855f7">ngo5</span> <span style="color:#00a3b4">dei6</span>');
    assert.match(yue.values.furigana, /<rt><span style="color:#00a3b4">dei6/);
    const russian = { lang: 'ru', term: { expression: 'кот', reading: 'ко́т' } };
    assert.deepEqual(NoteData.build(russian, { pronunciationColors: true }).values, NoteData.build(russian).values);
});

test('duplicate data include the alternate pronunciation markup without changing exported fields', () => {
    const word = { lang: 'zh-Hans', term: { expression: '妈', reading: 'mā' } };
    const requested = ['expression', 'reading'];
    const plain = NoteData.build(word, {}, requested, true);
    const colored = NoteData.build(word, { pronunciationColors: true }, requested, true);
    assert.equal(plain.alternatePronunciation.reading, colored.values.reading);
    assert.deepEqual(Object.keys(plain.alternatePronunciation), ['reading']);
    assert.equal(colored.alternatePronunciation.reading, plain.values.reading);
});

test('sentence furigana marks each looked-up term', () => {
    const sentence = NoteData.sentenceFurigana([
        { text: '私は' },
        { text: '食べた', expression: '食べる', reading: 'たべる' },
    ]);
    assert.equal(sentence.html, '<span class="term">私は</span><span class="term"><ruby>食<rt>た</rt></ruby>べた</span>');
    assert.equal(sentence.plain, '私は 食[た]べた');
});

test('chinese furigana put each pinyin syllable over its character', () => {
    const word = (expression, reading) => NoteData.build({ lang: 'zh-Hans', term: { expression, reading, glossaries: [] } }, {}).values;
    const hello = word('你好', 'nǐhǎo');
    assert.equal(hello.furigana, '<ruby>你<rt>nǐ</rt></ruby><ruby>好<rt>hǎo</rt></ruby>');
    assert.equal(hello['furigana-plain'], '你[nǐ] 好[hǎo]');
    assert.equal(word('点儿', 'diǎnr')['furigana-plain'], '点[diǎn] 儿[r]');
    // Letters the rules cannot split keep the whole reading over the whole word.
    assert.equal(word('T恤', 'T xù').furigana, '<ruby>T恤<rt>T xù</rt></ruby>');
    assert.equal(word('中文', '').furigana, '中文');
});

test('chinese sentence furigana spell the text with the syllables of its word', () => {
    const sentence = NoteData.sentenceFurigana([
        { text: '我' },
        { text: '學習', expression: '学习', reading: 'xuéxí' },
    ], 'zh-Hans');
    assert.equal(sentence.html, '<span class="term">我</span><span class="term"><ruby>學<rt>xué</rt></ruby><ruby>習<rt>xí</rt></ruby></span>');
    assert.equal(sentence.plain, '我 學[xué] 習[xí]');
});

test('dictionary names in marker names', () => {
    assert.equal(NoteData.kebab('Kanjium Pitch Accents'), 'kanjium-pitch-accents');
    assert.equal(NoteData.kebab('大辞林　第四版'), '大辞林-第四版');
    assert.equal(NoteData.kebab('JMdict (English) [2026-01]'), 'jmdict-english-2026-01');
});

test('furigana markers escape the text', () => {
    const odd = { matched: 'A&B<', term: { expression: 'A&B<', reading: 'えー', glossaries: [] } };
    const { values } = NoteData.build(odd, {});
    assert.doesNotMatch(values.furigana, /A&B</);
    assert.match(values.furigana, /A&amp;B&lt;/);
    assert.match(values['furigana-plain'], /A&amp;B&lt;/);
    const sentence = NoteData.sentenceFurigana([{ text: '<b>&' }, { text: '食べた', expression: '食べる', reading: 'たべる' }]);
    assert.equal(sentence.html, '<span class="term">&lt;b&gt;&amp;</span><span class="term"><ruby>食<rt>た</rt></ruby>べた</span>');
    assert.equal(sentence.plain, '&lt;b&gt;&amp; 食[た]べた');
});

test('dictionary styles cannot end the style element of a glossary field', () => {
    const title = 'Evil</STYLE ><img src=x onerror=alert(1)>';
    const evil = {
        term: { expression: 'x', reading: 'x', glossaries: [{ dictionary: title, content: '["meaning"]' }] },
    };
    const styles = [{ dictionary: title, css: 'a{color:red;</style><img src=x onerror=alert(2)>} b{content:"</style>"}' }];
    const markers = ['glossary', 'glossary-first', `single-glossary-${NoteData.kebab(title)}`];
    const { values } = NoteData.build(evil, { styles }, markers);
    for (const marker of markers) {
        const template = page.document.createElement('template');
        template.innerHTML = values[marker];
        assert.equal(template.content.querySelectorAll('img').length, 0, marker);
        assert.equal(template.content.querySelectorAll('style').length, 1, marker);
        assert.match(template.content.querySelector('style').textContent, /<\\\/style><img src=x onerror=alert\(2\)>/, marker);
    }
    assert.match(values.glossary, /\[data-dictionary="Evil<\\\/STYLE ><img src=x onerror=alert\(1\)>"\]/);
});

test('dictionary styles go into glossary fields unchanged', () => {
    const styled = { term: { expression: 'x', reading: 'x', glossaries: [{ dictionary: 'D', content: '["meaning"]' }] } };
    const styles = [{ dictionary: 'D', css: 'b { color: red; } @media (width < 600px) { i { color: blue; } }' }];
    const { values } = NoteData.build(styled, { styles }, ['glossary', 'glossary-first']);
    assert.match(values.glossary, /<style>\.yomitan-glossary \[data-dictionary="D"\] b \{ color: red; \}.*\(width < 600px\).*<\/style>/);
    assert.match(values['glossary-first'], /<style>\.yomitan-glossary b \{ color: red; \}.*<\/style><\/div>$/);
});

test('glossary fields keep CSS and visible text breaks when AnkiDroid converts newlines', () => {
    const item = { type: 'structured-content', content: { tag: 'span', data: { class: 'tag' }, content: 'a\r\nb' } };
    const term = { glossaries: [{ dictionary: 'D', content: JSON.stringify([item, 'c\nd']) }] };
    const css = 'div\r\nspan[data-sc-class="tag"] {\n  background-color: #565656;\r  margin-right: 0.5em;\n}'
        + '\n@media (width < 600px) { span { color: red; & b { color: blue; } } }';
    const markers = ['glossary', 'glossary-first', 'single-glossary-d'];
    const { values } = NoteData.build({ term }, { styles: [{ dictionary: 'D', css }] }, markers);

    for (const marker of markers) {
        const html = values[marker];
        assert.equal(html.replace(/\r?\n/g, '<br>'), html, marker);
        const template = page.document.createElement('template');
        template.innerHTML = html;
        const style = template.content.querySelector('style').textContent;
        assert.doesNotMatch(style, /[\r\n\f]/, marker);
        assert.match(style, /div span\[data-sc-class="tag"\].*background-color: #565656;.*margin-right: 0\.5em;/, marker);
        assert.match(style, /@media \(width < 600px\).*& b \{ color: blue; \}/, marker);
        assert.equal(template.content.querySelector('[data-sc-class="tag"]').innerHTML, 'a<br>b', marker);
        assert.equal(template.content.querySelector('ul').lastElementChild.innerHTML, 'c<br>d', marker);
    }
});

test('a discarded malformed CSS statement does not leave newlines in the glossary styles', () => {
    const term = { glossaries: [{ dictionary: 'D', content: '["meaning"]' }] };
    const css = '@charset "utf-8;\n.entry {\n color: red;\n}';
    const { values } = NoteData.build({ term }, { styles: [{ dictionary: 'D', css }] }, ['glossary']);
    assert.doesNotMatch(values.glossary, /@charset|[\r\n]/);
    assert.match(values.glossary, /\.entry \{ +color: red;/);
});

test('russian furigana put the stress into the word', () => {
    const word = (expression, reading) => NoteData.build({ lang: 'ru', term: { expression, reading, glossaries: [] } }, {}).values;
    assert.equal(word('кошка', 'ко\u0301шка').furigana, 'ко\u0301шка');
    assert.equal(word('кошка', 'ко\u0301шка')['furigana-plain'], 'ко\u0301шка');
    // Another reading still goes over the word, as in the popup.
    assert.equal(word('еж', 'ёж').furigana, '<ruby>еж<rt>ёж</rt></ruby>');
    assert.equal(word('кошка', '').furigana, 'кошка');
});

test('russian sentence furigana stress only words written in their dictionary form', () => {
    const sentence = NoteData.sentenceFurigana([
        { text: 'Кошка', expression: 'кошка', reading: 'ко\u0301шка' },
        { text: ' ' },
        { text: 'спит', expression: 'спать', reading: 'спа\u0301ть' },
        { text: ', ' },
        { text: 'кошки', expression: 'кошка', reading: 'ко\u0301шка' },
        { text: ' ' },
        { text: 'тоже', expression: 'тоже', reading: 'то\u0301же' },
    ], 'ru');
    assert.equal(sentence.plain, 'Ко\u0301шка спит, кошки то\u0301же');
    assert.equal(sentence.html, '<span class="term">Ко\u0301шка</span><span class="term"> </span><span class="term">спит</span>'
        + '<span class="term">, </span><span class="term">кошки</span><span class="term"> </span><span class="term">то\u0301же</span>');
});

test('phonetic transcriptions list each one the dictionaries give, and pitch markers stay empty', () => {
    const tomato = {
        lang: 'en',
        term: {
            expression: 'tomato',
            reading: '',
            glossaries: [],
            pitches: [
                { dictionary: 'IPA', pitches: [], transcriptions: ['/təˈmɑːtəʊ/', '/təˈmeɪtoʊ/'] },
                { dictionary: 'Other', pitches: [], transcriptions: ['/a<b/'] },
            ],
        },
    };
    const { values } = NoteData.build(tomato, {});
    const item = ipa => `<li class="pronunciation" data-pronunciation-type="phonetic-transcription">${ipa}</li>`;
    assert.equal(values['phonetic-transcriptions'], `<ul>${item('/təˈmɑːtəʊ/')}${item('/təˈmeɪtoʊ/')}${item('/a&lt;b/')}</ul>`);
    // Tags go before their transcription in italics, as Yomitan writes them.
    const tagged = structuredClone(tomato);
    tagged.term.pitches[0].transcriptionTags = [['UK', 'Received-Pronunciation'], []];
    tagged.term.pitches[1].transcriptionTags = [['a"b']];
    const tag = name => `<span class="tag" data-details="${name}">${name}</span>`;
    assert.equal(
        NoteData.build(tagged, {}).values['phonetic-transcriptions'],
        `<ul>${item(`<i>(${tag('UK')}, ${tag('Received-Pronunciation')})</i> /təˈmɑːtəʊ/`)}${item('/təˈmeɪtoʊ/')}`
            + `${item(`<i>(${tag('a&quot;b')})</i> /a&lt;b/`)}</ul>`,
    );
    // An English word has no pitch accents.
    assert.equal(values['pitch-accents'], '');
    assert.equal(values['pitch-accent-positions'], '');
    // A Japanese pitch dictionary has no transcriptions.
    assert.equal(NoteData.build(result, context).values['phonetic-transcriptions'], '');
});

test('popup-selection-text escapes html and converts line breaks', () => {
    const built = NoteData.build(result, { ...context, selection: 'a < b\nsecond line' }, ['popup-selection-text']);
    assert.equal(built.values['popup-selection-text'], 'a &lt; b<br>second line');
    assert.equal(NoteData.build(result, context, ['popup-selection-text']).values['popup-selection-text'], '');
});
