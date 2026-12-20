'use strict';

/*
 * Safe minimal Markdown -> DOM renderer for AI replies.
 *
 * Security invariants:
 * - Constructs DOM exclusively via document.createElement and document.createTextNode.
 * - Zero innerHTML, zero links (<a href>), zero images (<img>), zero raw HTML parsing.
 * - Supports paragraphs, unordered (- / *) and ordered (1. ) lists, **bold**, *italic*, and `code`.
 * - Unmatched markers degrade cleanly to plain text.
 * - Strictly ES2018-compatible (Android 7 WebView / Chromium 69 baseline).
 */
const AiMarkdown = (function () {
    const UNORDERED_RE = /^\s*[-*]\s+(.*)$/;
    const ORDERED_RE = /^\s*\d+\.\s+(.*)$/;

    function appendInline(parent, text) {
        let i = 0;
        let plainStart = 0;
        const len = text.length;

        function flushPlain(end) {
            if (end > plainStart) {
                parent.appendChild(document.createTextNode(text.slice(plainStart, end)));
            }
        }

        while (i < len) {
            const ch = text[i];

            // Inline code: `...`
            if (ch === '`') {
                const close = text.indexOf('`', i + 1);
                if (close > i + 1) {
                    flushPlain(i);
                    const code = document.createElement('code');
                    code.appendChild(document.createTextNode(text.slice(i + 1, close)));
                    parent.appendChild(code);
                    i = close + 1;
                    plainStart = i;
                    continue;
                }
            }

            // Bold: **...**
            if (ch === '*' && i + 1 < len && text[i + 1] === '*') {
                const close = findClosingMarker(text, '**', i + 2);
                if (close > i + 2) {
                    flushPlain(i);
                    const strong = document.createElement('strong');
                    appendInline(strong, text.slice(i + 2, close));
                    parent.appendChild(strong);
                    i = close + 2;
                    plainStart = i;
                    continue;
                }
            }

            // Italic: *...* (single asterisk, not opening whitespace)
            if (ch === '*' && (i + 1 < len && text[i + 1] !== '*' && text[i + 1] !== ' ')) {
                const close = findClosingSingleAsterisk(text, i + 1);
                if (close > i + 1) {
                    flushPlain(i);
                    const em = document.createElement('em');
                    appendInline(em, text.slice(i + 1, close));
                    parent.appendChild(em);
                    i = close + 1;
                    plainStart = i;
                    continue;
                }
            }

            i += 1;
        }

        flushPlain(len);
    }

    function findClosingMarker(text, marker, from) {
        let idx = from;
        while (idx < text.length) {
            if (text[idx] === '`') {
                const codeClose = text.indexOf('`', idx + 1);
                if (codeClose > idx) {
                    idx = codeClose + 1;
                    continue;
                }
            }
            if (text.startsWith(marker, idx)) {
                return idx;
            }
            idx += 1;
        }
        return -1;
    }

    function findClosingSingleAsterisk(text, from) {
        let idx = from;
        while (idx < text.length) {
            if (text[idx] === '`') {
                const codeClose = text.indexOf('`', idx + 1);
                if (codeClose > idx) {
                    idx = codeClose + 1;
                    continue;
                }
            }
            if (text[idx] === '*' && text[idx + 1] === '*') {
                idx += 2;
                continue;
            }
            if (text[idx] === '*' && text[idx - 1] !== ' ') {
                return idx;
            }
            idx += 1;
        }
        return -1;
    }

    function render(container, markdown) {
        while (container.firstChild) container.removeChild(container.firstChild);
        if (!markdown) return;

        const normalized = String(markdown).replace(/\r\n?/g, '\n');
        const lines = normalized.split('\n');
        const fragment = document.createDocumentFragment();

        let paragraphLines = [];
        let listEl = null;
        let listTag = null;

        function flushParagraph() {
            if (!paragraphLines.length) return;
            const p = document.createElement('p');
            p.setAttribute('dir', 'auto');
            for (let idx = 0; idx < paragraphLines.length; idx += 1) {
                if (idx > 0) p.appendChild(document.createElement('br'));
                appendInline(p, paragraphLines[idx]);
            }
            fragment.appendChild(p);
            paragraphLines = [];
        }

        function flushList() {
            if (!listEl) return;
            fragment.appendChild(listEl);
            listEl = null;
            listTag = null;
        }

        for (let i = 0; i < lines.length; i += 1) {
            const line = lines[i];
            if (!line.trim()) {
                flushParagraph();
                flushList();
                continue;
            }

            const ulMatch = UNORDERED_RE.exec(line);
            if (ulMatch) {
                flushParagraph();
                if (listTag !== 'ul') {
                    flushList();
                    listEl = document.createElement('ul');
                    listEl.setAttribute('dir', 'auto');
                    listTag = 'ul';
                }
                const li = document.createElement('li');
                li.setAttribute('dir', 'auto');
                appendInline(li, ulMatch[1]);
                listEl.appendChild(li);
                continue;
            }

            const olMatch = ORDERED_RE.exec(line);
            if (olMatch) {
                flushParagraph();
                if (listTag !== 'ol') {
                    flushList();
                    listEl = document.createElement('ol');
                    listEl.setAttribute('dir', 'auto');
                    listTag = 'ol';
                }
                const li = document.createElement('li');
                li.setAttribute('dir', 'auto');
                appendInline(li, olMatch[1]);
                listEl.appendChild(li);
                continue;
            }

            flushList();
            paragraphLines.push(line);
        }

        flushParagraph();
        flushList();
        container.appendChild(fragment);
    }

    function toPlainText(markdown) {
        if (!markdown) return '';
        const sandbox = document.createElement('div');
        render(sandbox, markdown);
        const blocks = [];
        for (let i = 0; i < sandbox.childNodes.length; i += 1) {
            const node = sandbox.childNodes[i];
            if (node.tagName === 'UL' || node.tagName === 'OL') {
                const items = [];
                for (let j = 0; j < node.childNodes.length; j += 1) {
                    const prefix = node.tagName === 'OL' ? (j + 1) + '. ' : '• ';
                    items.push(prefix + (node.childNodes[j].textContent || ''));
                }
                blocks.push(items.join('\n'));
            } else {
                const lines = [];
                let buf = '';
                for (let j = 0; j < node.childNodes.length; j += 1) {
                    const child = node.childNodes[j];
                    if (child.tagName === 'BR') {
                        lines.push(buf);
                        buf = '';
                    } else {
                        buf += child.textContent || '';
                    }
                }
                lines.push(buf);
                blocks.push(lines.join('\n'));
            }
        }
        return blocks.join('\n\n').trim();
    }

    return { render, toPlainText };
})();

if (typeof window !== 'undefined') {
    window.AiMarkdown = AiMarkdown;
}
