import assert from 'node:assert/strict';
import { beforeEach, test } from 'node:test';
import { aiMarkdownPage } from '../../../../scripts/page-tests/harness.mjs';

let page;
let AiMarkdown;
let container;

beforeEach(() => {
    page = aiMarkdownPage();
    AiMarkdown = page.global('AiMarkdown');
    container = page.document.createElement('div');
    page.document.body.append(container);
});

test('escapes raw HTML and blocks XSS tags, attributes, links, and images', () => {
    const malicious = [
        '<script>window.pwned = true</script>',
        '<img src=x onerror="window.pwned=true">',
        '[click](javascript:alert(1)) and ![pic](https://evil.example/a.png)',
        '<b>bold</b> <a href="javascript:alert(1)">link</a>',
    ].join('\n\n');

    AiMarkdown.render(container, malicious);

    assert.equal(page.window.pwned, undefined);
    assert.equal(container.querySelectorAll('script, img, a, b, iframe').length, 0);
    assert.ok(container.textContent.includes('<script>window.pwned = true</script>'));
    assert.ok(container.textContent.includes('<img src=x onerror="window.pwned=true">'));
    assert.ok(container.textContent.includes('[click](javascript:alert(1))'));
});

test('renders paragraphs, bold, italic, and inline code cleanly', () => {
    AiMarkdown.render(container, 'This is **bold**, *italic*, and `code`.\n\nSecond paragraph.');

    const paragraphs = container.querySelectorAll('p');
    assert.equal(paragraphs.length, 2);
    assert.equal(paragraphs[0].getAttribute('dir'), 'auto');
    assert.equal(paragraphs[0].querySelector('strong').textContent, 'bold');
    assert.equal(paragraphs[0].querySelector('em').textContent, 'italic');
    assert.equal(paragraphs[0].querySelector('code').textContent, 'code');
    assert.equal(paragraphs[1].textContent, 'Second paragraph.');
});

test('renders unordered and ordered lists', () => {
    const md = [
        '- **走る** — to run',
        '* *particle* `は` — topic marker',
        '',
        '1. First step',
        '2. Second step',
    ].join('\n');

    AiMarkdown.render(container, md);

    const ulItems = container.querySelectorAll('ul > li');
    assert.equal(ulItems.length, 2);
    assert.equal(ulItems[0].querySelector('strong').textContent, '走る');
    assert.equal(ulItems[1].querySelector('em').textContent, 'particle');
    assert.equal(ulItems[1].querySelector('code').textContent, 'は');

    const olItems = container.querySelectorAll('ol > li');
    assert.equal(olItems.length, 2);
    assert.equal(olItems[0].textContent, 'First step');
    assert.equal(olItems[1].textContent, 'Second step');
});

test('unclosed inline markers degrade cleanly to plain text', () => {
    AiMarkdown.render(container, 'Unclosed **bold and *italic and `code');

    assert.equal(container.querySelectorAll('strong, em, code').length, 0);
    assert.equal(container.textContent, 'Unclosed **bold and *italic and `code');
});

test('handles CJK and RTL text with dir=auto', () => {
    AiMarkdown.render(container, '- **مرحبا** — приветствие\n- **食べる** — to eat');
    const items = container.querySelectorAll('li');
    assert.equal(items.length, 2);
    assert.equal(items[0].getAttribute('dir'), 'auto');
    assert.equal(items[1].getAttribute('dir'), 'auto');
    assert.equal(items[0].querySelector('strong').textContent, 'مرحبا');
});

test('toPlainText strips markdown syntax while preserving readable text', () => {
    const plain = AiMarkdown.toPlainText('- **食べる** (`たべる`): *to eat*\n\n1. First\n2. Second');
    assert.equal(plain, '• 食べる (たべる): to eat\n\n1. First\n2. Second');
});
