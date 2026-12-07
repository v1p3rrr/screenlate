#!/usr/bin/env python3
"""Packages the curated Chinese-Russian BKRS dictionary (Simpl + Trad-Addon) for Screenlate.

    python scripts/bkrs/bkrs_yomitan.py <BKRS-Simpl_yomichan.zip> <out.zip> [--traditional <BKRS-Trad-Addon_yomichan.zip>]

Combines the curated Simplified archive and optional Traditional addon converted from bkrs.info via etsune/bkrs2yomi,
cleans unparsed DSL formatting tags and underscore placeholders from readings and definitions, deduplicates exact
overlaps, and writes a deterministic Yomitan v3 archive with author, sourceLanguage/targetLanguage, and non-commercial
attribution metadata.
"""

import argparse
import collections
import hashlib
import json
import re
import urllib.parse
import zipfile
from pathlib import Path

TITLE = "BKRS zh-ru"
AUTHOR = "I. M. Oshanin, bkrs.info contributors"
URL = "https://bkrs.info/"
DESCRIPTION = (
    "Big Chinese–Russian Dictionary (BKRS): curated entries in Simplified and Traditional characters with pinyin, "
    "Russian definitions, and usage examples."
)
ATTRIBUTION = (
    "Big Chinese–Russian Dictionary (Большой китайско-русский словарь / 大БКРС), originally edited by "
    "I. M. Oshanin (1983–1984) and expanded by bkrs.info contributors (https://bkrs.info/). Distributed for "
    "non-commercial educational use; no open license stated. Yomitan conversion via etsune/bkrs2yomi and Screenlate."
)

TERMS_PER_BANK = 10000
REVISION_DATE_RE = re.compile(r"(\d{2})(\d{2})(\d{2})")
DSL_NEWLINE_TAG_RE = re.compile(r"\[/?m\d*\]")
DSL_INLINE_TAG_RE = re.compile(r"\[(?:c(?:\s+[^\]\s]+)?|/(?:c|p|ref|b|i|ex|e|\*|u|sub|sup|trn|lang)|p|ref|b|i|ex|e|\*|u|sub|sup|trn|lang(?:\s+[^\]]+)?)\]")
UNDERSCORE_ONLY_RE = re.compile(r"^[_\s,;]+$")

CJK_CHAR = r"\u3400-\u4dbf\u4e00-\u9fff\uf900-\ufaff\u3007\U00020000-\U000323AF"
CJK_CHAR_RE = re.compile(rf"[{CJK_CHAR}]")
CYRILLIC_CHAR_RE = re.compile(r"[\u0400-\u04FF]")
ROMAN_SECTION_RE = re.compile(r"^(I{1,3}|IV|VI{0,3}|IX|XI{0,3})(?:\s+(.*))?$")
SENSE_PAREN_RE = re.compile(r"^(\d{1,2}\))\s+(.+)$")
SENSE_DOT_RE = re.compile(r"^(\d{1,2}\.)\s+(.+)$")
SUBSENSE_ALPHA_RE = re.compile(r"^([а-яё])\)\s+(.+)$")
DASH_SEP_RE = re.compile(r"^-{5,}\s*(.*)$")
PURE_REF_LINE_RE = re.compile(r"^[\[(]?(?:см\.|вм\.|ср\.)\s", re.IGNORECASE)
PINYIN_TONE_RE = re.compile(r"[āáǎàēéěèīíǐìōóǒòūúǔùǖǘǚǜĀÁǍÀĒÉĚÈĪÍǏÌŌÓǑÒŪÚǓÙǕǗǙǛ]")
PINYIN_SYLLABLE_RE = re.compile(
    r"^(?:(?:zh|ch|sh|[bpmfdtnlgkhjqxrzcsyw])?"
    r"(?:iang|iong|uang|ueng|ang|eng|ing|ong|ian|iao|uai|uan|üan|ai|ao|an|ei|en|er|ia|ie|in|iu|ou|ua|uo|ui|un|üe|ue|ün|a|o|e|i|u|ü|ê)"
    r"|hng|hm|ng|m|n)r?$"
)
PINYIN_WORD_CLASS = r"A-Za-zāáǎàēéěèīíǐìōóǒòūúǔùǖǘǚǜüĀÁǍÀĒÉĚÈĪÍǏÌŌÓǑÒŪÚǓÙǕǗǙǛÜêÊ"
PINYIN_TOKEN_RE = rf"-?[{PINYIN_WORD_CLASS}]+(?:['’][{PINYIN_WORD_CLASS}]+)*[*'’]?"
PINYIN_PREFIX_RE = re.compile(rf"^({PINYIN_TOKEN_RE}(?:\s*,\s*{PINYIN_TOKEN_RE})*)(?:\s+(.+))?$")
REF_LINK_RE = re.compile(
    rf"((?:см\.\s*(?:тж\.|также)?|вм\.|ср\.)\s*)([{CJK_CHAR}]+(?:\s*[,;、]\s*[{CJK_CHAR}]+)*)",
    re.IGNORECASE,
)
CJK_WORD_RE = re.compile(rf"[{CJK_CHAR}]+")
EX_START_RE = re.compile(rf"^[“「『《（(~～…]*[{CJK_CHAR}]")
RU_START = rf"(?:[А-ЯЁа-яё]|(?:[«„\"—]|\[|\(\s*)\s*[А-ЯЁа-яё]|\d+[.,]?\s+[А-ЯЁа-яё])"
EX_SPACE_RE = re.compile(
    rf"^([^\u0400-\u04FF]*?[{CJK_CHAR}][^\u0400-\u04FF]*?(?<![—\s]))(?:\s+({RU_START}.*)|\s*(—\s+[А-ЯЁа-яё].*))$"
)
EX_PAREN_CYR_RE = re.compile(
    rf"^([^\u0400-\u04FF(){CJK_CHAR}]*[{CJK_CHAR}][^\u0400-\u04FF()]*"
    rf"(?:\([^)]+\)[^\u0400-\u04FF(){CJK_CHAR}]*[{CJK_CHAR}][^\u0400-\u04FF()]*)+)"
    rf"(?:\s+({RU_START}.*)|\s*(\(\s*[А-ЯЁа-яё][^)]*\).*))$"
)
EX_NO_SPACE_RE = re.compile(
    rf"^([^\u0400-\u04FF]*?[{CJK_CHAR}][^\u0400-\u04FF]*?[？！。…“”」』》~～）\)])\s*((?:—\s*|\(\s*)?[А-ЯЁа-яё«„\"\[].*)$"
)
EX_TRAILING_REMARK_RE = re.compile(
    rf"^([^\u0400-\u04FF{CJK_CHAR}]*[{CJK_CHAR}][^\u0400-\u04FF]*?)\s*(\(\s*[А-ЯЁа-яё][^)]*\)(?:\s+.*)?)$"
)

BKRS_STYLES_CSS = """
[data-sc-bkrs="sec"] {
  font-weight: var(--bold-weight, 600);
  margin: 0.45em 0 0.2em 0;
  padding-top: 0.35em;
  border-top: 1px solid var(--divider, rgba(128, 128, 128, 0.24));
}
[data-sc-bkrs="sec"]:first-child {
  margin-top: 0;
  padding-top: 0;
  border-top: none;
}
[data-sc-bkrs="sec-num"] {
  color: var(--accent, #7c6cc4);
}
[data-sc-bkrs="sense"] {
  margin: 0.22em 0 0.12em 0;
}
[data-sc-bkrs="num"] {
  font-weight: var(--bold-weight, 600);
  color: var(--accent, #7c6cc4);
}
[data-sc-bkrs="sub"] {
  margin: 0.14em 0 0.1em 0.7em;
}
[data-sc-bkrs="sub-num"] {
  font-weight: var(--bold-weight, 600);
  color: inherit;
  opacity: 0.75;
}
[data-sc-bkrs="pin"] {
  font-style: italic;
  font-weight: normal;
  font-size: 0.9em;
  color: inherit;
  opacity: 0.75;
  background: var(--background-color-dark1, rgba(128, 128, 128, 0.14));
  border-radius: 0.25em;
  padding: 0 0.3em;
}
[data-sc-bkrs="ex"] {
  margin: 0.14em 0 0.14em 0.3em;
  padding-left: 0.55em;
  border-left: 2px solid var(--divider, rgba(128, 128, 128, 0.32));
}
[data-sc-bkrs="ex-zh"] {
  font-weight: var(--bold-weight, 600);
}
[data-sc-bkrs="ex-tr"] {
  color: inherit;
  opacity: 0.75;
  font-size: 0.94em;
}
[data-sc-bkrs="sep"] {
  margin-top: 0.45em;
  padding-top: 0.35em;
  border-top: 1px solid var(--divider, rgba(128, 128, 128, 0.28));
}
[data-sc-bkrs="hr"] {
  margin: 0.4em 0;
  border-top: 1px solid var(--divider, rgba(128, 128, 128, 0.28));
}
[data-sc-bkrs="line"] {
  margin: 0.12em 0;
}
a[data-sc-bkrs="ref"] {
  color: var(--accent, #7c6cc4);
  text-decoration: none;
  border-bottom: 1px dotted currentColor;
}
""".strip() + "\n"


def derive_revision(raw_revision):
    """Turn upstream `dabkrs_261201.gz` into `2026-12-01-dabkrs_261201`, falling back to cleaned raw string."""
    stem = (raw_revision or "").strip().removesuffix(".gz")
    match = REVISION_DATE_RE.search(stem)
    if match:
        yy, mm, dd = match.groups()
        return f"20{yy}-{mm}-{dd}-{stem}"
    return stem or "unknown"


def clean_reading(reading):
    """Strip unparsed DSL tags, underscore placeholders, and dangling separators from a pinyin reading."""
    if not reading:
        return ""
    cleaned = DSL_NEWLINE_TAG_RE.sub(" ", reading)
    cleaned = DSL_INLINE_TAG_RE.sub("", cleaned)
    cleaned = re.sub(r"(?:(?<=^)|(?<=[\s,;]))_+(?=$|[\s,;])", "", cleaned)
    cleaned = re.sub(r"[,;](?:\s*[,;])+", lambda m: m.group(0)[0], cleaned)
    cleaned = re.sub(r"\s+([,;])", r"\1", cleaned)
    cleaned = re.sub(r"\s{2,}", " ", cleaned).strip(" \t\r\n,;")
    if not cleaned or UNDERSCORE_ONLY_RE.fullmatch(cleaned):
        return ""
    return cleaned


def clean_glossary_text(text):
    """Strip leftover DSL/BBCode tags while preserving plain-text Russian brackets such as `[см. ...]`."""
    cleaned = DSL_NEWLINE_TAG_RE.sub("\n", text)
    cleaned = DSL_INLINE_TAG_RE.sub("", cleaned)
    cleaned = "\n".join(line.strip() for line in cleaned.splitlines())
    cleaned = re.sub(r"\n{3,}", "\n\n", cleaned)
    return cleaned.strip()


def clean_glossary(glossary):
    result = []
    for item in glossary or ():
        if isinstance(item, str):
            text = clean_glossary_text(item)
            if text:
                result.append(text)
        else:
            result.append(item)
    return result


def split_leading_pinyin(text):
    """Split optional leading pinyin (tone-marked or validated lowercase syllables) from a BKRS sense or header."""
    m = PINYIN_PREFIX_RE.match(text)
    if not m:
        return None, text
    pin, rest = m.group(1), (m.group(2) or "").strip()
    has_tone = bool(PINYIN_TONE_RE.search(pin))
    if not has_tone:
        if any(ch.isupper() for ch in pin):
            return None, text
        tokens = [tok.strip().lstrip("-").rstrip("*'’") for tok in pin.split(",")]
        if not tokens or any(not tok or not all(PINYIN_SYLLABLE_RE.fullmatch(part) for part in re.split(r"['’]", tok)) for tok in tokens):
            return None, text
        if rest and (not CYRILLIC_CHAR_RE.search(rest) or re.match(r"^[A-Za-z]", rest)):
            return None, text
    return pin, rest


def render_text_with_refs(text):
    """Turn `см. <CJK>` / `вм. <CJK>` / `ср. <CJK>` cross-references (including lists) into lookup links."""
    matches = list(REF_LINK_RE.finditer(text))
    if not matches:
        return text
    parts = []
    pos = 0
    for m in matches:
        if m.start() > pos:
            parts.append(text[pos:m.start()])
        parts.append(m.group(1))
        word_list = m.group(2)
        list_pos = 0
        for wm in CJK_WORD_RE.finditer(word_list):
            if wm.start() > list_pos:
                parts.append(word_list[list_pos:wm.start()])
            word = wm.group(0)
            href = f"?query={urllib.parse.quote(word, safe='')}"
            parts.append({"tag": "a", "data": {"bkrs": "ref"}, "href": href, "content": word})
            list_pos = wm.end()
        if list_pos < len(word_list):
            parts.append(word_list[list_pos:])
        pos = m.end()
    if pos < len(text):
        parts.append(text[pos:])
    return parts if len(parts) > 1 else parts[0]


def glossary_span(text):
    """Wrap sense definition text as `content: glossary` so Meaning Copy skips examples and section headers."""
    return {"tag": "span", "data": {"content": "glossary"}, "content": render_text_with_refs(text)}


def split_example_line(line):
    """Split a Chinese example line into `(chinese_phrase, russian_translation)` or return `None`."""
    if not EX_START_RE.match(line) or not CYRILLIC_CHAR_RE.search(line):
        return None
    for rx in (EX_SPACE_RE, EX_PAREN_CYR_RE, EX_NO_SPACE_RE, EX_TRAILING_REMARK_RE):
        m = rx.match(line)
        if m:
            zh = m.group(1).strip()
            ru = next((g for g in m.groups()[1:] if g is not None), "").strip()
            if zh and ru and CJK_CHAR_RE.search(zh) and CYRILLIC_CHAR_RE.search(ru):
                return zh, ru
    return None


def _match_roman_section(line):
    m = ROMAN_SECTION_RE.match(line)
    if not m:
        return None
    roman, rest = m.group(1), (m.group(2) or "").strip()
    if not rest:
        return roman, None, ""
    pin, desc = split_leading_pinyin(rest)
    if pin is None and not CYRILLIC_CHAR_RE.search(rest):
        return None
    return roman, pin, desc if pin is not None else rest


def _has_valid_roman_sections(lines):
    candidates = [_match_roman_section(ln) for ln in lines]
    i_headers = [c for c in candidates if c and c[0] == "I"]
    if not i_headers:
        return False
    has_ii = any(c and c[0] == "II" for c in candidates)
    if has_ii:
        return True
    # Without `II`, only treat `I` as a section header when it is bare, has pinyin, or is a short label (`I сущ.`).
    return any(
        not desc or pin is not None or "." in desc or len(desc.split()) == 1
        for _, pin, desc in i_headers
    )


def parse_roman_section(line):
    """Parse section headers like `I сущ.`, `II liǎo`, `III suō* мод. частица` inside multi-line entries."""
    parsed = _match_roman_section(line)
    if parsed is None:
        return None
    roman, pin, desc = parsed
    parts = [{"tag": "span", "data": {"bkrs": "sec-num"}, "content": roman}]
    if pin is not None:
        parts.extend([" ", {"tag": "span", "data": {"bkrs": "pin"}, "content": pin}])
    if desc:
        parts.extend([" ", render_text_with_refs(desc)])
    return {"tag": "div", "data": {"bkrs": "sec"}, "content": parts}


def _block_has_glossary(block):
    content = block.get("content")
    if isinstance(content, dict):
        return (content.get("data") or {}).get("content") == "glossary"
    if isinstance(content, list):
        return any(isinstance(item, dict) and (item.get("data") or {}).get("content") == "glossary" for item in content)
    return False


def format_glossary_text(text):
    """Format multi-line or structured BKRS text into Yomitan structured content, keeping plain 1-liners compact."""
    lines = [ln.strip() for ln in text.splitlines() if ln.strip()]
    if not lines:
        return text
    has_ref = bool(REF_LINK_RE.search(text))
    has_dash = len(lines) == 1 and bool(DASH_SEP_RE.match(lines[0]))
    if len(lines) == 1 and not has_ref and not has_dash:
        return lines[0]

    multiline = len(lines) > 1
    allow_roman = multiline and _has_valid_roman_sections(lines)
    allow_sub = multiline and any(re.match(r"^а\)\s", ln) for ln in lines)
    allow_dot_num = multiline and any(re.match(r"^2\.\s", ln) for ln in lines)
    blocks = []
    pure_ref_indices = []

    for line in lines:
        dash_m = DASH_SEP_RE.match(line)
        if dash_m:
            rest = dash_m.group(1).strip()
            if rest:
                blocks.append({"tag": "div", "data": {"bkrs": "sep"}, "content": glossary_span(rest)})
            elif blocks:
                blocks.append({"tag": "div", "data": {"bkrs": "hr"}})
            continue

        if allow_roman:
            sec = parse_roman_section(line)
            if sec is not None:
                blocks.append(sec)
                continue

        sense_m = SENSE_PAREN_RE.match(line) or (SENSE_DOT_RE.match(line) if allow_dot_num else None)
        if sense_m and (multiline or has_ref):
            num, body = sense_m.group(1), sense_m.group(2).strip()
            parts = [{"tag": "span", "data": {"bkrs": "num"}, "content": num}]
            pin, rest = split_leading_pinyin(body)
            if pin and rest:
                parts.extend([" ", {"tag": "span", "data": {"bkrs": "pin"}, "content": pin}, " ", glossary_span(rest)])
            else:
                parts.extend([" ", glossary_span(body)])
            blocks.append({"tag": "div", "data": {"bkrs": "sense"}, "content": parts})
            continue

        if allow_sub:
            sub_m = SUBSENSE_ALPHA_RE.match(line)
            if sub_m:
                letter, body = sub_m.group(1) + ")", sub_m.group(2).strip()
                blocks.append({
                    "tag": "div",
                    "data": {"bkrs": "sub"},
                    "content": [{"tag": "span", "data": {"bkrs": "sub-num"}, "content": letter}, " ", glossary_span(body)],
                })
                continue

        ex = split_example_line(line)
        if ex is not None:
            zh, ru = ex
            blocks.append({
                "tag": "div",
                "data": {"bkrs": "ex"},
                "content": [
                    {"tag": "span", "data": {"bkrs": "ex-zh"}, "content": zh},
                    " ",
                    {"tag": "span", "data": {"bkrs": "ex-tr"}, "content": render_text_with_refs(ru)},
                ],
            })
            continue

        if PURE_REF_LINE_RE.match(line):
            pure_ref_indices.append(len(blocks))
        blocks.append({"tag": "div", "data": {"bkrs": "line"}, "content": glossary_span(line), "_raw": line})

    if pure_ref_indices:
        has_other_meaning = any(
            idx not in pure_ref_indices and _block_has_glossary(block)
            for idx, block in enumerate(blocks)
        )
        for idx in pure_ref_indices:
            raw = blocks[idx].pop("_raw")
            if has_other_meaning:
                blocks[idx]["content"] = render_text_with_refs(raw)
    for block in blocks:
        block.pop("_raw", None)

    if not blocks:
        return lines[0]

    return {"type": "structured-content", "content": {"tag": "div", "data": {"bkrs": "entry"}, "content": blocks}}


def format_glossary(cleaned_glossary):
    return [
        format_glossary_text(item) if isinstance(item, str) else item
        for item in cleaned_glossary
    ]


def read_yomitan_revision(zip_path):
    """Read `revision` from `index.json` of an upstream Yomitan archive."""
    with zipfile.ZipFile(zip_path) as archive:
        index = json.loads(archive.read("index.json").decode("utf-8"))
        return index.get("revision", "")


def iter_yomitan_rows(zip_path):
    """Stream term rows bank-by-bank from an upstream Yomitan archive without retaining all banks in RAM."""
    with zipfile.ZipFile(zip_path) as archive:
        banks = sorted(
            (name for name in archive.namelist() if re.fullmatch(r"term_bank_\d+\.json", name)),
            key=lambda name: int(name[len("term_bank_"):-len(".json")]),
        )
        for bank in banks:
            rows = json.loads(archive.read(bank).decode("utf-8"))
            for row in rows:
                yield row


def read_yomitan_rows(zip_path):
    """Load `(revision, term_rows)` from an upstream Yomitan archive."""
    return read_yomitan_revision(zip_path), list(iter_yomitan_rows(zip_path))


def _iter_converted_rows(simplified_path, traditional_path=None):
    seen = set()
    seq = 1
    paths = [simplified_path] + ([traditional_path] if traditional_path else [])
    for path in paths:
        for row in iter_yomitan_rows(path):
            if len(row) < 6:
                continue
            expr = (row[0] or "").strip()
            if not expr:
                continue
            pin = clean_reading(row[1] or "")
            dtags = row[2] or ""
            rules = row[3] or ""
            score = row[4] or 0
            cleaned_glossary = clean_glossary(row[5])
            if not cleaned_glossary:
                continue
            ttags = row[7] if len(row) > 7 and row[7] else ""

            key_json = json.dumps([expr, pin, cleaned_glossary], ensure_ascii=False, separators=(",", ":"))
            digest = hashlib.blake2b(key_json.encode("utf-8"), digest_size=16).digest()
            if digest in seen:
                continue
            seen.add(digest)
            yield [expr, pin, dtags, rules, score, format_glossary(cleaned_glossary), seq, ttags]
            seq += 1


def make_index(revision):
    return {
        "title": TITLE,
        "format": 3,
        "revision": revision,
        "sequenced": True,
        "author": AUTHOR,
        "url": URL,
        "description": DESCRIPTION,
        "attribution": ATTRIBUTION,
        "sourceLanguage": "zh",
        "targetLanguage": "ru",
    }


def _zip_info(name):
    info = zipfile.ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
    info.create_system = 3
    info.external_attr = 0o644 << 16
    info.compress_type = zipfile.ZIP_DEFLATED
    return info


def convert_archives(simplified_path, traditional_path=None, revision=None):
    """Merge Simplified and optional Traditional Yomitan archives into cleaned, deduplicated Yomitan files."""
    final_revision = revision or derive_revision(read_yomitan_revision(simplified_path))
    terms = list(_iter_converted_rows(simplified_path, traditional_path))
    return build(terms, final_revision)


def build(terms, revision):
    files = collections.OrderedDict({"index.json": make_index(revision), "styles.css": BKRS_STYLES_CSS})
    for number, start in enumerate(range(0, len(terms), TERMS_PER_BANK), start=1):
        files[f"term_bank_{number}.json"] = terms[start:start + TERMS_PER_BANK]
    return files


def write_zip(files, out):
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
        for name, value in files.items():
            data = value if isinstance(value, str) else json.dumps(value, ensure_ascii=False, separators=(",", ":"))
            archive.writestr(_zip_info(name), data)


def write_converted_zip(simplified_path, out, traditional_path=None, revision=None):
    """Stream converted and deduplicated BKRS entries bank-by-bank straight into `out`."""
    final_revision = revision or derive_revision(read_yomitan_revision(simplified_path))
    total = 0
    chunk = []
    bank_number = 1
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
        archive.writestr(_zip_info("index.json"), json.dumps(make_index(final_revision), ensure_ascii=False, separators=(",", ":")))
        archive.writestr(_zip_info("styles.css"), BKRS_STYLES_CSS)
        for row in _iter_converted_rows(simplified_path, traditional_path):
            chunk.append(row)
            total += 1
            if len(chunk) >= TERMS_PER_BANK:
                archive.writestr(_zip_info(f"term_bank_{bank_number}.json"), json.dumps(chunk, ensure_ascii=False, separators=(",", ":")))
                chunk.clear()
                bank_number += 1
        if chunk:
            archive.writestr(_zip_info(f"term_bank_{bank_number}.json"), json.dumps(chunk, ensure_ascii=False, separators=(",", ":")))
    return final_revision, total


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("simplified", help="Path to BKRS-Simpl_yomichan.zip")
    parser.add_argument("out", help="Output Yomitan archive path (e.g. bkrs-zh-ru.zip)")
    parser.add_argument("--traditional", help="Optional path to BKRS-Trad-Addon_yomichan.zip")
    parser.add_argument("--revision", help="Override index revision")
    args = parser.parse_args(argv)
    final_revision, terms = write_converted_zip(args.simplified, args.out, args.traditional, args.revision)
    print(f"{TITLE} {final_revision}: {terms} entries, {Path(args.out).stat().st_size} B")


if __name__ == "__main__":
    import sys
    sys.exit(main())
