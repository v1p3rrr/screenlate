/*
 * Yomitan-compatible rendering of dictionary content.
 *
 * Derived from Hoshi Reader's popup.js (Copyright (c) 2026 Manhhao), which ports code from
 * Yomitan (Copyright (c) 2023-2025 Yomitan Authors) and Yomichan (Copyright (c) 2021-2022 Yomichan Authors).
 * Modified for Screenlate.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * Public API (window.YomitanRender):
 *   renderGlossary(parent, content, dictionary, options)  structured content, text and images
 *   dictionaryCss(css, dictionary)                         a dictionary's styles.css scoped to its glossaries
 *   furigana(parent, expression, reading, kanjiClass)      ruby markup for a term
 *   furiganaSegments(expression, reading)                  [[text, reading], ...]
 *   pitchElement(reading, position, nasal, devoice)        mora-level pitch accent markup
 *   pitchCategory(reading, position, rules)                heiban / atamadaka / nakadaka / odaka / kifuku
 *   downsteps(position)                                    downstep positions of a numeric or HL pattern
 *   scopeCss(css, prefix)                                  prefixes every selector of a stylesheet
 *   undakuten(character)                                   が → か, for nasal pitch markup
 *
 * options: { mediaUrl(dictionary, path) -> url, onLookup(query, primaryReading), onExternalLink(url),
 *            exporting: true for Anki markup (plain images, no popup styles) }
 */
'use strict';

window.YomitanRender = (() => {
    // CJK ideographs as Yomitan counts them, with the supplementary planes (𠮟 and other extension kanji).
    const KANJI_RANGE = '一-鿿㐀-䶿豈-﫿々\u{20000}-\u{323AF}';
    const KANJI_PATTERN = new RegExp(`[${KANJI_RANGE}]`, 'u');
    const KANJI_SEGMENT_PATTERN = new RegExp(`[${KANJI_RANGE}]+|[^${KANJI_RANGE}]+`, 'gu');
    const SMALL_KANA = new Set('ぁぃぅぇぉゃゅょゎァィゥェォャュョヮ');
    const ALLOWED_TAGS = new Set([
        'br', 'ruby', 'rt', 'rp', 'table', 'thead', 'tbody', 'tfoot', 'tr', 'td', 'th',
        'div', 'span', 'ol', 'ul', 'li', 'details', 'summary', 'a', 'img',
    ]);
    /** Style properties structured content may set (Yomitan's list); others, such as position, are ignored. */
    const STYLE_PROPERTIES = new Set([
        'fontStyle', 'fontWeight', 'fontSize', 'color', 'background', 'backgroundColor',
        'textDecorationLine', 'textDecorationStyle', 'textDecorationColor',
        'borderColor', 'borderStyle', 'borderRadius', 'borderWidth', 'clipPath', 'verticalAlign', 'textAlign',
        'textEmphasis', 'textShadow', 'margin', 'marginTop', 'marginLeft', 'marginRight', 'marginBottom',
        'padding', 'paddingTop', 'paddingLeft', 'paddingRight', 'paddingBottom',
        'wordBreak', 'whiteSpace', 'cursor', 'listStyleType',
    ]);
    const EM_STYLE_PROPERTIES = new Set([
        'marginTop', 'marginLeft', 'marginRight', 'marginBottom',
        'paddingTop', 'paddingLeft', 'paddingRight', 'paddingBottom',
    ]);

    // region Structured content

    function renderGlossary(parent, content, dictionary, options) {
        const items = Array.isArray(content) ? content : [content];
        if (items.length > 1) {
            const list = document.createElement('ul');
            list.className = 'glossary-list';
            for (const item of items) {
                const li = document.createElement('li');
                li.className = 'glossary-item';
                renderDefinition(li, item, dictionary, options);
                list.appendChild(li);
            }
            parent.appendChild(list);
        } else if (items.length === 1) {
            renderDefinition(parent, items[0], dictionary, options);
        }
    }

    function renderDefinition(parent, item, dictionary, options) {
        if (typeof item === 'string') {
            appendText(parent, item);
        } else if (item && typeof item === 'object') {
            switch (item.type) {
                case 'text':
                    appendText(parent, item.text || '');
                    break;
                case 'structured-content': {
                    const container = document.createElement('span');
                    container.className = 'structured-content';
                    renderNode(container, item.content, dictionary, options);
                    parent.appendChild(container);
                    break;
                }
                case 'image': {
                    const image = createImage(item, dictionary, options);
                    if (image) parent.appendChild(image);
                    break;
                }
                default:
                    break;
            }
        }
    }

    /** Quote entities some packagings leave in plain text (KRDICT); Yomitan shows them as typed. */
    const QUOTE_ENTITIES = /&(quot|apos);/g;

    function appendText(parent, text) {
        const lines = String(text).replace(QUOTE_ENTITIES, (_, name) => (name === 'quot' ? '"' : "'")).split(/\r?\n/);
        lines.forEach((line, index) => {
            if (index > 0) parent.appendChild(document.createElement('br'));
            if (line) parent.appendChild(document.createTextNode(line));
        });
    }

    function renderNode(parent, node, dictionary, options) {
        if (node === null || node === undefined) return;
        if (typeof node === 'string') {
            appendText(parent, node);
            return;
        }
        if (Array.isArray(node)) {
            for (const child of node) renderNode(parent, child, dictionary, options);
            return;
        }
        if (typeof node !== 'object') return;

        const tag = ALLOWED_TAGS.has(node.tag) ? node.tag : 'span';
        if (tag === 'img') {
            const image = createImage(node, dictionary, options);
            if (image) parent.appendChild(image);
            return;
        }
        if (tag === 'br') {
            parent.appendChild(document.createElement('br'));
            return;
        }

        const element = document.createElement(tag);
        element.classList.add(`gloss-sc-${tag}`);
        if (typeof node.lang === 'string') element.lang = node.lang;
        if (typeof node.title === 'string') element.title = node.title;
        if (node.data && typeof node.data === 'object') setData(element, node.data);
        if (node.style && typeof node.style === 'object') setStyle(element, node.style);
        if ((tag === 'td' || tag === 'th')) {
            if (node.colSpan) element.colSpan = node.colSpan;
            if (node.rowSpan) element.rowSpan = node.rowSpan;
        }
        if (tag === 'details' && node.open) element.open = true;
        if (tag === 'a') setupLink(element, node.href, options);

        const childOptions = options.exporting && node.data && node.data.wikipedia === 'footer'
            ? Object.assign({}, options, { inWikipediaFooter: true })
            : options;
        renderNode(element, node.content, dictionary, childOptions);

        if (tag === 'table') {
            const container = document.createElement('div');
            container.className = 'gloss-sc-table-container';
            container.appendChild(element);
            parent.appendChild(container);
        } else {
            parent.appendChild(element);
        }
    }

    /**
     * Yomitan's naming through the dataset: the key with its first letter in capitals after "sc", so a key starting
     * with a Latin letter gets data-sc- and kebab case (fooBar: data-sc-foo-bar) and any other key follows data-sc
     * as written (data-sc日本, data-sc한국, data-scКлюч).
     */
    function setData(element, data) {
        for (const [key, value] of Object.entries(data)) {
            const name = key.length > 0 ? `sc${key[0].toUpperCase()}${key.substring(1)}` : 'sc';
            try {
                element.dataset[name] = String(value);
            } catch (e) {
                // Not a valid attribute name (foo-bar); Yomitan skips it as well.
            }
        }
    }

    function setStyle(element, style) {
        for (const [property, value] of Object.entries(style)) {
            if (!STYLE_PROPERTIES.has(property)) continue;
            if (EM_STYLE_PROPERTIES.has(property) && typeof value === 'number') {
                element.style[property] = `${value}em`;
            } else if (Array.isArray(value)) {
                element.style[property] = value.join(' ');
            } else if (property === 'margin' || property === 'padding') {
                element.style[property] = typeof value === 'number' ? `${value}em` : value;
            } else {
                element.style[property] = value;
            }
        }
    }

    function setupLink(element, href, options) {
        if (typeof href !== 'string') return;
        element.setAttribute('href', href);
        const external = /^https?:\/\//i.test(href);
        element.dataset.external = String(external);
        element.addEventListener('click', event => {
            event.preventDefault();
            event.stopPropagation();
            if (external) {
                if (options.onExternalLink) options.onExternalLink(href);
                return;
            }
            const queryStart = href.indexOf('?');
            if (queryStart < 0) return;
            const params = new URLSearchParams(href.slice(queryStart + 1));
            const query = params.get('query');
            if (query && options.onLookup) options.onLookup(query, params.get('primary_reading'));
        });
    }

    // endregion

    // region Images

    function createImage(data, dictionary, options) {
        const {
            path,
            width = 100,
            height = 100,
            preferredWidth,
            preferredHeight,
            title,
            alt,
            pixelated,
            imageRendering,
            appearance,
            background,
            verticalAlign,
            border,
            borderRadius,
            sizeUnits,
        } = data;

        const hasPreferredWidth = typeof preferredWidth === 'number';
        const hasPreferredHeight = typeof preferredHeight === 'number';
        const hasDimensions = hasPreferredWidth || hasPreferredHeight
            || typeof data.width === 'number' || typeof data.height === 'number';
        const invAspectRatio = hasPreferredWidth && hasPreferredHeight ? preferredHeight / preferredWidth : height / width;
        const usedWidth = hasPreferredWidth
            ? preferredWidth
            : (hasPreferredHeight ? preferredHeight / invAspectRatio : width);

        if (options.exporting) return createExportImage(data, dictionary, options, usedWidth, sizeUnits);

        const link = document.createElement('span');
        link.className = 'gloss-image-link';
        link.dataset.hasAspectRatio = 'true';
        link.dataset.imageRendering = typeof imageRendering === 'string' ? imageRendering : (pixelated ? 'pixelated' : 'auto');
        link.dataset.appearance = typeof appearance === 'string' ? appearance : 'auto';
        link.dataset.background = typeof background === 'boolean' ? String(background) : 'true';
        if (typeof verticalAlign === 'string') link.dataset.verticalAlign = verticalAlign;
        if (typeof sizeUnits === 'string') link.dataset.sizeUnits = sizeUnits;

        const container = document.createElement('span');
        container.className = 'gloss-image-container';
        container.style.width = `${usedWidth}em`;
        if (typeof border === 'string') container.style.border = border;
        if (typeof borderRadius === 'string') container.style.borderRadius = borderRadius;
        if (typeof title === 'string') container.title = title;
        link.appendChild(container);

        const sizer = document.createElement('span');
        sizer.className = 'gloss-image-sizer';
        sizer.style.paddingTop = `${invAspectRatio * 100}%`;
        container.appendChild(sizer);

        const url = options.mediaUrl ? options.mediaUrl(dictionary, path) : '';
        const maskLayer = document.createElement('span');
        maskLayer.className = 'gloss-image-background';
        if (link.dataset.appearance === 'monochrome') maskLayer.style.setProperty('--image', `url("${url}")`);
        container.appendChild(maskLayer);

        const image = document.createElement('img');
        image.className = 'gloss-image';
        image.alt = (data.data && data.data.alt) || alt || title || '';
        image.loading = 'lazy';
        image.decoding = 'async';
        if (!hasDimensions) {
            // Without dimensions the natural size decides, limited to the popup width.
            image.addEventListener('load', () => {
                const imageWidth = Math.min(image.naturalWidth, window.innerWidth - 32);
                container.style.width = `${imageWidth}px`;
                sizer.style.paddingTop = `${(image.naturalHeight / image.naturalWidth) * 100}%`;
            }, { once: true });
        }
        image.src = url;
        container.appendChild(image);
        return link;
    }

    /**
     * Inline Wikipedia footer icons (e.g. wikipedia-yomitan's 1em PNG logo next to the "Wikipedia" link) are UI chrome,
     * not content images; exporting them as <img> makes Anki templates like Senren pull them into the picture carousel.
     */
    function isDecorativeWikipediaIcon(data, options, usedWidth, sizeUnits) {
        const smallInline = (sizeUnits === 'em' && usedWidth <= 2) || (sizeUnits !== 'em' && usedWidth <= 32);
        if (!smallInline) return false;
        if (options.inWikipediaFooter) return true;
        return data.collapsible === false && /wikipedia[-_]?icon|wikipedia[-_]?logo/i.test(String(data.path || ''));
    }

    /** Plain markup for Anki cards, which do not have the popup's stylesheet. */
    function createExportImage(data, dictionary, options, usedWidth, sizeUnits) {
        if (isDecorativeWikipediaIcon(data, options, usedWidth, sizeUnits)) return null;
        const image = document.createElement('img');
        image.src = options.mediaUrl ? options.mediaUrl(dictionary, data.path) : '';
        image.alt = (data.data && data.data.alt) || data.alt || data.title || '';
        const unit = sizeUnits === 'em' ? 'em' : 'px';
        image.style.width = `${usedWidth}${unit}`;
        image.style.maxWidth = '100%';
        image.style.height = 'auto';
        image.style.verticalAlign = typeof data.verticalAlign === 'string' ? data.verticalAlign : 'middle';
        if (typeof data.border === 'string') image.style.border = data.border;
        if (typeof data.borderRadius === 'string') image.style.borderRadius = data.borderRadius;
        return image;
    }

    // endregion

    // region Dictionary CSS

    /** Prefixes every selector of a dictionary's styles.css so it only applies inside its own glossaries. */
    function dictionaryCss(css, dictionary) {
        if (!css) return '';
        return scopeCss(css, `.yomitan-glossary [data-dictionary="${cssString(dictionary)}"]`);
    }

    /**
     * `text` for inside a double-quoted CSS string. A line break would end the string and let the rest of a dictionary
     * title become rules of the whole page, so control characters are written as hex escapes.
     */
    function cssString(text) {
        return text
            .replace(/[\\"]/g, '\\$&')
            .replace(/[\u0000-\u001f\u007f]/g, c => `\\${c.charCodeAt(0).toString(16)} `);
    }

    function scopeCss(css, prefix) {
        const parts = [];
        let i = 0;
        while (i < css.length) {
            while (i < css.length && /\s/.test(css[i])) parts.push(css[i++]);
            if (css.startsWith('/*', i)) {
                const end = css.indexOf('*/', i + 2);
                if (end === -1) break;
                i = end + 2;
                continue;
            }
            // Statement at-rules (@charset, @import, @namespace) are dropped: inside the page's combined styles they
            // are invalid anyway, and taken as a block start they would swallow the next rule unscoped.
            const statementEnd = css[i] === '@' ? atStatementEnd(css, i) : -1;
            if (statementEnd !== -1) {
                i = statementEnd + 1;
                continue;
            }
            const bracePos = nextOutsideText(css, i, '{');
            if (bracePos === -1) break;
            const selectorPart = css.slice(i, bracePos);
            const atRule = selectorPart.trim().startsWith('@');
            const atName = atRule ? selectorPart.trim().toLowerCase() : '';
            // Keyframe selectors (from, to, 50%) are not element selectors.
            const keyframes = atName.startsWith('@keyframes') || /^@-[a-z]+-keyframes/.test(atName);
            const selectors = atRule ? selectorPart : selectorPart.split(',').map(selector => {
                const trimmed = selector.trim();
                if (!trimmed) return '';
                return trimmed.startsWith('&') ? trimmed : `${prefix} ${trimmed}`;
            }).join(', ');
            parts.push(selectors, ' {');
            const blockStart = bracePos + 1;
            i = blockEnd(css, blockStart);
            const block = css.slice(blockStart, i - 1);
            if (block.includes('{') && !keyframes) {
                const { properties, nested } = splitNestedBlock(block);
                parts.push(properties);
                if (nested) parts.push(scopeCss(nested, atRule ? prefix : '&'));
            } else {
                parts.push(block);
            }
            parts.push('}');
        }
        return parts.join('');
    }

    const LINE_BREAK = /[\n\r\f]/;
    const CSS_SPACE = /[ \t\n\r\f]/;
    const NAME_CHAR = /[A-Za-z0-9_\u0080-\uffff-]/;
    const CSS_ESCAPE = /\\(?:([0-9a-f]{1,6})(?:\r\n|[ \t\r\n\f])?|(\r\n|[\s\S]|$))/iy;
    const CSS_NAME = /(?:[a-z0-9_\0\u0080-\uffff-]|\\(?:[0-9a-f]{1,6}(?:\r\n|[ \t\r\n\f])?|[^\r\n\f]))+/iy;
    const UNTERMINATED_HEX_ESCAPE = /^\\[0-9a-f]{1,6}$/i;

    function isUrlName(name) {
        if (!name.includes('\\')) return name.toLowerCase() === 'url';
        let i = 0;
        for (const letter of 'url') {
            let character = name.charAt(i++);
            if (character === '\\') {
                CSS_ESCAPE.lastIndex = i - 1;
                const [, hex, other] = CSS_ESCAPE.exec(name);
                character = hex ? String.fromCodePoint(Math.min(parseInt(hex, 16), 0x10ffff)) : other;
                i = CSS_ESCAPE.lastIndex;
            }
            if (character.toLowerCase() !== letter) return false;
        }
        return i === name.length;
    }

    /** AnkiDroid's note editor can turn physical newlines inside a field's style element into HTML breaks. */
    function singleLineCss(css) {
        if (!LINE_BREAK.test(css)) return css;

        const parts = [];
        let start = 0;
        let quote = '';
        let urlEnd = 0;
        let needsEscapeTerminator = false;
        for (let i = 0; i < css.length;) {
            const c = css[i];
            if (!quote && i >= urlEnd) {
                if (css.startsWith('<!--', i)) {
                    i += 4;
                    continue;
                }
                if (css.startsWith('-->', i)) {
                    i += 3;
                    continue;
                }
                if (css.startsWith('/*', i)) {
                    i = textTokenEnd(css, i);
                    continue;
                }
                // A hash or at-keyword consumes its name even when followed by an opening parenthesis.
                const namedToken = c === '#' || c === '@';
                CSS_NAME.lastIndex = namedToken ? i + 1 : i;
                const match = CSS_NAME.exec(css);
                if (match) {
                    i = CSS_NAME.lastIndex;
                    if (!namedToken && css[i] === '(' && isUrlName(match[0])) urlEnd = unquotedUrlEnd(css, i + 1);
                    continue;
                }
            }
            if (c === '\\') {
                CSS_ESCAPE.lastIndex = i;
                const escape = CSS_ESCAPE.exec(css)[0];
                if (LINE_BREAK.test(escape.charAt(1))) {
                    // This is a continuation only in a quoted string. Keep malformed CSS as supplied.
                    if (!quote) return css;
                    parts.push(css.slice(start, i));
                    if (needsEscapeTerminator) parts.push(' ');
                    start = i + escape.length;
                    needsEscapeTerminator = false;
                } else {
                    needsEscapeTerminator = Boolean(quote) && UNTERMINATED_HEX_ESCAPE.test(escape);
                }
                i += escape.length;
                continue;
            }
            needsEscapeTerminator = false;
            if (quote) {
                if (c === quote) quote = '';
                else if (LINE_BREAK.test(c)) return css;
            } else if (i >= urlEnd && (c === '"' || c === "'")) {
                quote = c;
            }
            i++;
        }
        parts.push(css.slice(start));
        return parts.join('').replace(/\r\n|[\n\r\f]/g, ' ');
    }

    /**
     * The index of the `;` that ends the statement at-rule at `start`, or -1 when a block or the end comes first.
     * Comments, strings, escapes and unquoted `url(...)` addresses are skipped, so dropping the rule never uncovers
     * rules inside a comment.
     */
    function atStatementEnd(css, start) {
        let i = start;
        while (i < css.length) {
            const c = css[i];
            if (c === '"' || c === "'") {
                const stringEnd = rawStringEnd(css, i);
                if (stringEnd >= css.length || css[stringEnd] !== c) {
                    // A string left open ends at the line break; its `;` still ends the rule, as it always did, so a
                    // broken `@charset "utf-8;` does not take the next rule with it.
                    for (let j = i + 1; j < stringEnd; j++) {
                        if (css[j] === ';') return j;
                        if (css[j] === '{') return -1;
                    }
                }
            }
            const end = textTokenEnd(css, i);
            if (end > i) {
                i = end;
                continue;
            }
            if (c === ';') return i;
            if (c === '{') return -1;
            i++;
        }
        return -1;
    }

    /** The index after the escape at `start` (a `\`); one before a CRLF covers both characters. */
    function escapeEnd(css, start) {
        return start + (css.startsWith('\r\n', start + 1) ? 3 : 2);
    }

    /**
     * The index of the quote that closes the string opened at `start`, or of the line break that cuts it short (CR and
     * form feed end a string as a line feed does), or the end of the CSS.
     */
    function rawStringEnd(css, start) {
        const quote = css[start];
        let i = start + 1;
        while (i < css.length && css[i] !== quote && !LINE_BREAK.test(css[i])) {
            i = css[i] === '\\' ? escapeEnd(css, i) : i + 1;
        }
        return Math.min(i, css.length);
    }

    /**
     * The index after the unquoted `url(...)` address at `start`, or -1 when no such token starts there: a browser
     * reads comment markers, quotes and `;` inside such an address as part of it, not as CSS.
     */
    function urlTokenEnd(css, start) {
        if (!/^url\(/i.test(css.slice(start, start + 4)) || NAME_CHAR.test(css[start - 1] || '')) return -1;
        return unquotedUrlEnd(css, start + 4);
    }

    function unquotedUrlEnd(css, start) {
        let i = start;
        while (i < css.length && CSS_SPACE.test(css[i])) i++;
        if (i < css.length && (css[i] === '"' || css[i] === "'")) return -1;
        while (i < css.length && css[i] !== ')') i = css[i] === '\\' ? escapeEnd(css, i) : i + 1;
        return Math.min(i + 1, css.length);
    }

    /**
     * The index after the comment, string, escape or unquoted `url(...)` address at `i`, or -1 when none starts there.
     * A browser reads all four as text, so a `{`, `}` or `;` inside one neither opens nor closes anything.
     */
    function textTokenEnd(css, i) {
        const c = css[i];
        if (c === '\\') return escapeEnd(css, i);
        if (c === '"' || c === "'") {
            const end = rawStringEnd(css, i);
            return end < css.length && css[end] === c ? end + 1 : end;
        }
        if (css.startsWith('/*', i)) {
            const end = css.indexOf('*/', i + 2);
            return end === -1 ? css.length : end + 2;
        }
        if (c === 'u' || c === 'U') return urlTokenEnd(css, i);
        return -1;
    }

    /** The index of the next `target` outside text, at or after `from`; -1 when there is none. */
    function nextOutsideText(css, from, target) {
        let i = from;
        while (i < css.length) {
            const end = textTokenEnd(css, i);
            if (end > i) {
                i = end;
                continue;
            }
            if (css[i] === target) return i;
            i++;
        }
        return -1;
    }

    /** The index after the `}` that closes the block opened before `from`, or the end of the CSS. */
    function blockEnd(css, from) {
        let i = from;
        let depth = 1;
        while (i < css.length && depth > 0) {
            const end = textTokenEnd(css, i);
            if (end > i) {
                i = end;
                continue;
            }
            if (css[i] === '{') depth++;
            else if (css[i] === '}') depth--;
            i++;
        }
        return i;
    }

    function splitNestedBlock(block) {
        let pos = 0;
        let properties = '';
        let nested = '';
        while (pos < block.length) {
            while (pos < block.length && /\s/.test(block[pos])) pos++;
            if (pos >= block.length) break;
            const nextSemi = nextOutsideText(block, pos, ';');
            const nextBrace = nextOutsideText(block, pos, '{');
            if (nextBrace !== -1 && (nextSemi === -1 || nextBrace < nextSemi)) {
                const end = blockEnd(block, nextBrace + 1);
                nested += block.slice(pos, end);
                pos = end;
            } else if (nextSemi !== -1) {
                properties += block.slice(pos, nextSemi + 1);
                pos = nextSemi + 1;
            } else {
                properties += block.slice(pos);
                break;
            }
        }
        return { properties, nested };
    }

    // endregion

    // region Furigana (Yomitan ext/js/language/ja/japanese.js)

    function toHiragana(text) {
        return text.replace(/[ァ-ヶ]/g, ch => String.fromCharCode(ch.charCodeAt(0) - 0x60));
    }

    function segment(text, reading) {
        return { text, reading };
    }

    function kanaSegments(text, reading) {
        const segments = [];
        let start = 0;
        let state = reading[0] === text[0];
        for (let i = 1; i < text.length; ++i) {
            const newState = reading[i] === text[i];
            if (state === newState) continue;
            segments.push(segment(text.substring(start, i), state ? '' : reading.substring(start, i)));
            state = newState;
            start = i;
        }
        segments.push(segment(text.substring(start), state ? '' : reading.substring(start)));
        return segments;
    }

    function segmentize(reading, readingNormalized, groups, groupsStart) {
        const groupCount = groups.length - groupsStart;
        if (groupCount <= 0) return reading.length === 0 ? [] : null;

        const group = groups[groupsStart];
        const { isKana, text } = group;
        if (isKana) {
            if (group.textNormalized !== null && readingNormalized.startsWith(group.textNormalized)) {
                const segments = segmentize(
                    reading.substring(text.length),
                    readingNormalized.substring(text.length),
                    groups,
                    groupsStart + 1,
                );
                if (segments !== null) {
                    if (reading.startsWith(text)) {
                        segments.unshift(segment(text, ''));
                    } else {
                        segments.unshift(...kanaSegments(text, reading));
                    }
                    return segments;
                }
            }
            return null;
        }

        let result = null;
        for (let i = reading.length; i >= text.length; --i) {
            const segments = segmentize(reading.substring(i), readingNormalized.substring(i), groups, groupsStart + 1);
            if (segments !== null) {
                // More than one way to split the tail: ambiguous.
                if (result !== null) return null;
                segments.unshift(segment(text, reading.substring(0, i)));
                result = segments;
            }
            // The last non-kana group can only be split one way.
            if (groupCount === 1) break;
        }
        return result;
    }

    function furiganaSegments(expression, reading) {
        if (!reading || reading === expression) return [[expression, '']];
        const groups = (expression.match(KANJI_SEGMENT_PATTERN) || []).map(text => {
            const isKana = !KANJI_PATTERN.test(text);
            return { isKana, text, textNormalized: isKana ? toHiragana(text) : null };
        });
        const segments = segmentize(reading, toHiragana(reading), groups, 0);
        return segments !== null ? segments.map(s => [s.text, s.reading]) : [[expression, reading]];
    }

    /** @param kanjiClass when set, every kanji is wrapped in a span with this class (to make it tappable). */
    function furigana(parent, expression, reading, kanjiClass = null) {
        const appendText = (target, text) => {
            if (!kanjiClass) {
                target.appendChild(document.createTextNode(text));
                return;
            }
            for (const character of text) {
                if (KANJI_PATTERN.test(character)) {
                    const span = document.createElement('span');
                    span.className = kanjiClass;
                    span.textContent = character;
                    target.appendChild(span);
                } else {
                    target.appendChild(document.createTextNode(character));
                }
            }
        };
        for (const [text, ruby] of furiganaSegments(expression, reading)) {
            if (ruby) {
                const element = document.createElement('ruby');
                appendText(element, text);
                const rt = document.createElement('rt');
                rt.textContent = ruby;
                element.appendChild(rt);
                parent.appendChild(element);
            } else {
                appendText(parent, text);
            }
        }
    }

    // endregion

    // region Pitch accent (Yomitan ext/js/display/pronunciation-generator.js)

    const DIACRITICS = (() => {
        const kana = 'うゔ-かが-きぎ-くぐ-けげ-こご-さざ-しじ-すず-せぜ-そぞ-ただ-ちぢ-つづ-てで-とど-はばぱひびぴふぶぷへべぺほぼぽ'
            + 'ワヷ-ヰヸ-ウヴ-ヱヹ-ヲヺ-カガ-キギ-クグ-ケゲ-コゴ-サザ-シジ-スズ-セゼ-ソゾ-タダ-チヂ-ツヅ-テデ-トド-ハバパヒビピフブプヘベペホボポ';
        const mapping = new Map();
        for (let i = 0; i < kana.length; i += 3) {
            mapping.set(kana[i + 1], kana[i]);
            if (kana[i + 2] !== '-') mapping.set(kana[i + 2], kana[i]);
        }
        return mapping;
    })();

    function morae(text) {
        const result = [];
        for (const c of text) {
            if (SMALL_KANA.has(c) && result.length > 0) {
                result[result.length - 1] += c;
            } else {
                result.push(c);
            }
        }
        return result;
    }

    function isMoraHigh(index, position) {
        if (typeof position === 'string') return position[index] === 'H';
        switch (position) {
            case 0: return index > 0;
            case 1: return index < 1;
            default: return index > 0 && index < position;
        }
    }

    function downsteps(position) {
        if (typeof position !== 'string') return [position];
        const result = [];
        for (let i = 1; i < position.length; i++) {
            if (position[i - 1] === 'H' && position[i] === 'L') result.push(i);
        }
        if (!result.length) result.push(position.startsWith('L') ? 0 : -1);
        return result;
    }

    /** The same rule as Yomitan's isNonNounVerbOrAdjective: a suru verb that is also a noun counts as a noun. */
    function isVerbOrAdjective(rules) {
        const classes = (rules || '').split(' ');
        const suru = classes.includes('vs');
        const verbOrAdjective = suru || classes.some(rule => ['v1', 'v5', 'vk', 'vz', 'adj-i'].includes(rule));
        return verbOrAdjective && !(suru && classes.includes('n'));
    }

    function pitchCategory(reading, position, rules) {
        const downstep = downsteps(position)[0];
        if (downstep === 0) return 'heiban';
        if (isVerbOrAdjective(rules)) return downstep > 0 ? 'kifuku' : null;
        if (downstep === 1) return 'atamadaka';
        if (downstep > 1) return downstep >= morae(reading).length ? 'odaka' : 'nakadaka';
        return null;
    }

    function pitchElement(reading, position, nasal = [], devoice = []) {
        const moraList = morae(reading);
        const nasalSet = new Set(nasal);
        const devoiceSet = new Set(devoice);
        const container = document.createElement('span');
        container.className = 'pronunciation-text';
        moraList.forEach((mora, i) => {
            const span = document.createElement('span');
            span.className = 'pronunciation-mora';
            span.dataset.pitch = isMoraHigh(i, position) ? 'high' : 'low';
            span.dataset.pitchNext = isMoraHigh(i + 1, position) ? 'high' : 'low';
            if (nasalSet.has(i + 1)) {
                span.dataset.nasal = 'true';
                const group = document.createElement('span');
                group.className = 'pronunciation-character-group';
                const base = document.createElement('span');
                base.textContent = DIACRITICS.get(mora[0]) || mora[0];
                const diacritic = document.createElement('span');
                diacritic.className = 'pronunciation-nasal-diacritic';
                diacritic.textContent = '゚';
                const indicator = document.createElement('span');
                indicator.className = 'pronunciation-nasal-indicator';
                group.append(base, diacritic, indicator);
                span.appendChild(group);
                if (mora.length > 1) span.appendChild(document.createTextNode(mora.slice(1)));
            } else {
                span.appendChild(document.createTextNode(mora));
            }
            if (devoiceSet.has(i + 1)) {
                span.dataset.devoice = 'true';
                const indicator = document.createElement('span');
                indicator.className = 'pronunciation-devoice-indicator';
                span.appendChild(indicator);
            }
            const line = document.createElement('span');
            line.className = 'pronunciation-mora-line';
            span.appendChild(line);
            container.appendChild(span);
        });
        return container;
    }

    // endregion

    /** The base character of a voiced kana (が → か), or null. */
    function undakuten(character) {
        return DIACRITICS.get(character) || null;
    }

    return {
        renderGlossary,
        dictionaryCss,
        singleLineCss,
        scopeCss,
        undakuten,
        furigana,
        furiganaSegments,
        pitchElement,
        pitchCategory,
        downsteps,
        morae,
    };
})();
