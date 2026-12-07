#!/usr/bin/env python3
"""Converts Cologne Sanskrit Lexicon's Monier-Williams (`mw.txt`) into a Yomitan dictionary.

    python scripts/monier_williams/monier_williams_yomitan.py <mw.txt> <out.zip>

Transliterates SLP1 `<k1>` headwords to Devanagari (matching `SanskritSupport` lookup keys), resolves `{{Lbody=...}}`
entry aliases, converts inline SLP1 (`<s>...</s>`) snippets inside definitions to readable IAST, cleans XML markup
(`<s>`, `<s1>`, `<lex>`, `<ab>`, `<ls>`, `<hom>`, `<info .../>`, `{{old->new||...}}`), and emits Yomitan structured-content
entries licensed under CC BY-NC-SA 3.0.
"""

import argparse
import collections
import html
import json
import re
import sys
import zipfile
from pathlib import Path

SOURCE_REVISION = "3286b9e3e6ee"
REVISION = f"2014-06-30-{SOURCE_REVISION}"
TITLE = "Monier-Williams sa-en"
AUTHOR = "Monier Monier-Williams, The Sanskrit Library, Thomas Malten (Cologne)"
URL = "https://github.com/sanskrit-lexicon/csl-orig"
DESCRIPTION = (
    "Monier-Williams Sanskrit-English Dictionary (1899; digital edition by Köln Universität and The Sanskrit Library). "
    "Converted to Yomitan JSON format by Screenlate."
)
ATTRIBUTION = (
    "Monier-Williams' Sanskrit-English Dictionary (1899), Copyright © 2014 The Sanskrit Library and Thomas Malten "
    "(https://www.sanskrit-lexicon.uni-koeln.de/scans/MWScan/2014/web/index.php, via "
    "https://github.com/sanskrit-lexicon/csl-orig). Licensed under Creative Commons Attribution-NonCommercial-ShareAlike "
    "3.0 Unported (CC BY-NC-SA 3.0, https://creativecommons.org/licenses/by-nc-sa/3.0/). Converted to Yomitan JSON format "
    "by Screenlate."
)

TERMS_PER_BANK = 10000

DEVANAGARI_VOWELS = {
    "a": ("अ", ""),
    "A": ("आ", "ा"),
    "i": ("इ", "ि"),
    "I": ("ई", "ी"),
    "u": ("उ", "ु"),
    "U": ("ऊ", "ू"),
    "f": ("ऋ", "ृ"),
    "F": ("ॠ", "ॄ"),
    "x": ("ऌ", "ॢ"),
    "X": ("ॡ", "ॣ"),
    "e": ("ए", "े"),
    "E": ("ऐ", "ै"),
    "o": ("ओ", "ो"),
    "O": ("औ", "ौ"),
}

DEVANAGARI_CONSONANTS = {
    "k": "क", "K": "ख", "g": "ग", "G": "घ", "N": "ङ",
    "c": "च", "C": "छ", "j": "ज", "J": "झ", "Y": "ञ",
    "w": "ट", "W": "ठ", "q": "ड", "Q": "ढ", "R": "ण",
    "t": "त", "T": "थ", "d": "द", "D": "ध", "n": "न",
    "p": "प", "P": "फ", "b": "ब", "B": "भ", "m": "म",
    "y": "य", "r": "र", "l": "ल", "v": "व",
    "S": "श", "z": "ष", "s": "स", "h": "ह", "|": "ळ", "L": "ळ",
}

DEVANAGARI_SIGNS = {
    "M": "ं",
    "H": "ः",
    "~": "ँ",
    "'": "ऽ",
}

IAST_MAP = {
    "a": "a", "A": "ā", "i": "i", "I": "ī", "u": "u", "U": "ū",
    "f": "ṛ", "F": "ṝ", "x": "ḷ", "X": "ḹ", "e": "e", "E": "ai",
    "o": "o", "O": "au", "M": "ṃ", "H": "ḥ", "~": "m̐",
    "k": "k", "K": "kh", "g": "g", "G": "gh", "N": "ṅ",
    "c": "c", "C": "ch", "j": "j", "J": "jh", "Y": "ñ",
    "w": "ṭ", "W": "ṭh", "q": "ḍ", "Q": "ḍh", "R": "ṇ",
    "t": "t", "T": "th", "d": "d", "D": "dh", "n": "n",
    "p": "p", "P": "ph", "b": "b", "B": "bh", "m": "m",
    "y": "y", "r": "r", "l": "l", "v": "v",
    "S": "ś", "z": "ṣ", "s": "s", "h": "h", "|": "ḻ", "L": "ḻ",
}

LEX_TAGS = {
    "m.": ("masc", "n"),
    "m": ("masc", "n"),
    "f.": ("fem", "n"),
    "f": ("fem", "n"),
    "n.": ("neut", "n"),
    "mfn.": ("adj", "adj"),
    "ind.": ("ind", "adv"),
}

TAGS = [
    ("masc", "gender", -1, "masculine", 0),
    ("fem", "gender", -1, "feminine", 0),
    ("neut", "gender", -1, "neuter", 0),
    ("adj", "partOfSpeech", -1, "adjective", 0),
    ("ind", "partOfSpeech", -1, "indeclinable", 0),
    ("n", "partOfSpeech", -1, "noun", 0),
]

VIRAMA = "\u094d"
ACCENT_NOISE_RE = re.compile(r"[/^\\]")
HEADER_L_RE = re.compile(r"<L>([^<]+)")
HEADER_K1_RE = re.compile(r"<k1>([^<]+)")
LBODY_RE = re.compile(r"\{\{Lbody=([^}]+)\}\}")
CORRECTION_RE = re.compile(r"\{\{([^}]*?)->([^|}]*?)\|\|[^}]*\}\}")
INFO_RE = re.compile(r"<(?:info|pb|listinfo)\b[^>]*?/?>")
CHG_RE = re.compile(r"<chg\b[^>]*>(.*?)</chg>", re.S)
NEW_RE = re.compile(r"<new>(.*?)</new>", re.S)
BR_RE = re.compile(r"<br\s*/?>", re.IGNORECASE)
INLINE_S_RE = re.compile(r"<s>(.*?)</s>", re.S)
LEX_RE = re.compile(r"<lex(?:\s+[^>]*)?>(.*?)</lex>")
HOM_RE = re.compile(r"<hom>(.*?)</hom>")
TAG_STRIP_RE = re.compile(r"</?(?:ab|ls|s1|div|bot|lang|etym|ns|pcol|gk|bio|i|arab|old|new|is)\b[^>]*>")
ANY_TAG_RE = re.compile(r"</?[A-Za-z][A-Za-z0-9_-]*(?:\s+[^>]*)?/?>")


def slp1_to_devanagari(slp1):
    """Transliterate SLP1 text cleanly to Unicode Devanagari (stripping Vedic accent markers)."""
    text = ACCENT_NOISE_RE.sub("", slp1)
    out = []
    i = 0
    n = len(text)
    while i < n:
        ch = text[i]
        if ch in DEVANAGARI_CONSONANTS:
            out.append(DEVANAGARI_CONSONANTS[ch])
            if i + 1 < n and text[i + 1] in DEVANAGARI_VOWELS:
                out.append(DEVANAGARI_VOWELS[text[i + 1]][1])
                i += 2
                continue
            out.append(VIRAMA)
        elif ch in DEVANAGARI_VOWELS:
            out.append(DEVANAGARI_VOWELS[ch][0])
        elif ch in DEVANAGARI_SIGNS:
            out.append(DEVANAGARI_SIGNS[ch])
        else:
            out.append(ch)
        i += 1
    return "".join(out)


def slp1_to_iast(slp1):
    text = ACCENT_NOISE_RE.sub("", slp1).replace("<srs/>", "’").replace("—", "-")
    return "".join(IAST_MAP.get(ch, ch) for ch in text)


def parse_raw_entries(lines):
    """Yield `(l_id, k1, raw_body)` from `mw.txt` lines."""
    entries = []
    l_id = None
    k1 = None
    buf = []
    for raw in lines:
        line = raw.rstrip("\r\n")
        if line.startswith("<L>"):
            lm = HEADER_L_RE.search(line)
            km = HEADER_K1_RE.search(line)
            l_id = lm.group(1) if lm else ""
            k1 = km.group(1) if km else ""
            buf = []
        elif line == "<LEND>":
            if l_id is not None and k1:
                entries.append((l_id, k1, " ".join(buf).strip()))
            l_id = None
            k1 = None
            buf = []
        elif l_id is not None and line.strip():
            buf.append(line.strip())
    return entries


def resolve_bodies(entries):
    by_l = {l_id: body for l_id, _k1, body in entries}
    resolved = []
    for l_id, k1, body in entries:
        seen = {l_id}
        current = body
        while True:
            m = LBODY_RE.fullmatch(current.strip())
            if not m:
                break
            ref = m.group(1)
            if ref in seen:
                current = None
                break
            target = by_l.get(ref)
            if not target:
                current = None
                break
            seen.add(ref)
            current = target
        if current:
            resolved.append((k1, current))
    return resolved


def extract_lex(body):
    tags = []
    rules = []
    for m in LEX_RE.finditer(body):
        raw_lex = TAG_STRIP_RE.sub("", m.group(1)).strip().lower()
        if raw_lex in LEX_TAGS:
            tag, rule = LEX_TAGS[raw_lex]
            if tag not in tags:
                tags.append(tag)
            if rule and rule not in rules:
                rules.append(rule)
    return " ".join(tags), " ".join(rules)


def _replace_chg(match):
    inner = match.group(1)
    new_m = NEW_RE.search(inner)
    return new_m.group(1) if new_m else ""


def clean_body_text(body):
    text = CORRECTION_RE.sub(lambda m: m.group(2), body)
    text = CHG_RE.sub(_replace_chg, text)
    text = INFO_RE.sub("", text)
    text = BR_RE.sub(" ", text)
    text = text.replace("<srs/>", "’")
    text = INLINE_S_RE.sub(lambda m: slp1_to_iast(m.group(1)), text)
    text = HOM_RE.sub(lambda m: f"{m.group(1).strip()} ", text)
    text = LEX_RE.sub(lambda m: f"({TAG_STRIP_RE.sub('', m.group(1)).strip()})", text)
    text = TAG_STRIP_RE.sub("", text)
    text = ANY_TAG_RE.sub("", text)
    if "¦" in text:
        head_part, def_part = text.split("¦", 1)
        head_part = head_part.strip()
        def_part = def_part.strip()
        text = f"{head_part} — {def_part}" if head_part and def_part else (def_part or head_part)
    text = html.unescape(text)
    return " ".join(text.split())


def format_entry(k1, cleaned_text):
    iast = slp1_to_iast(k1)
    content = [{"tag": "div", "data": {"content": "iast"}, "content": iast}]
    content.append({"tag": "div", "content": cleaned_text})
    return [{"type": "structured-content", "content": content}]


def convert_lines(lines):
    resolved = resolve_bodies(parse_raw_entries(lines))
    grouped = collections.OrderedDict()
    for k1, body in resolved:
        headword = slp1_to_devanagari(k1)
        if not headword:
            continue
        tags, rules = extract_lex(body)
        cleaned = clean_body_text(body)
        if not cleaned:
            continue
        grouped.setdefault(headword, []).append((k1, tags, rules, cleaned))

    terms = []
    seq = 1
    for headword, items in grouped.items():
        for k1, tags, rules, cleaned in items:
            terms.append([headword, "", tags, rules, 0, format_entry(k1, cleaned), seq, ""])
        seq += 1
    return terms


def build(terms):
    styles = '[data-content="iast"] { font-size: 0.9em; opacity: 0.72; font-style: italic; margin-bottom: 0.2em; }\n'
    index = {
        "title": TITLE,
        "format": 3,
        "revision": REVISION,
        "sequenced": True,
        "author": AUTHOR,
        "url": URL,
        "description": DESCRIPTION,
        "attribution": ATTRIBUTION,
        "sourceLanguage": "sa",
        "targetLanguage": "en",
    }
    files = {"index.json": index, "tag_bank_1.json": TAGS, "styles.css": styles}
    for number, start in enumerate(range(0, len(terms), TERMS_PER_BANK), start=1):
        files[f"term_bank_{number}.json"] = terms[start:start + TERMS_PER_BANK]
    return files


def write_zip(files, out):
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
        for name, value in files.items():
            info = zipfile.ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            data = value if isinstance(value, str) else json.dumps(value, ensure_ascii=False, separators=(",", ":"))
            archive.writestr(info, data)


def convert(source_path):
    with Path(source_path).open("r", encoding="utf-8") as f:
        return build(convert_lines(f))


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("source", help="Path to Cologne csl-orig mw.txt")
    parser.add_argument("out", help="Yomitan archive to write")
    args = parser.parse_args(argv)
    files = convert(args.source)
    write_zip(files, args.out)
    terms = sum(len(rows) for name, rows in files.items() if name.startswith("term_bank_"))
    print(f"{TITLE} {REVISION}: {terms} entries, {Path(args.out).stat().st_size >> 10} KB")


if __name__ == "__main__":
    sys.exit(main())
