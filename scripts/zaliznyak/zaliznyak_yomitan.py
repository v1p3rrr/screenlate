#!/usr/bin/env python3
"""Converts gramdict/zalizniak-2010 into a Yomitan non-rank grammar/stress frequency badge dictionary.

    python scripts/zaliznyak/zaliznyak_yomitan.py <zalizniak-2010.zip> <out.zip>

Each line in the repository's `dictionary/**/*.txt` files gives a stressed headword (primary `\u0301`, secondary
`\u0300`), optional homonym index prefix (`1/`, `2-3/`), part-of-speech / gender / aspect label, and Zaliznyak inflection
code (e.g. `жо 1a`, `св 7b/b`). The converter strips homonym prefixes and combining accents for the lookup key and
emits `occurrence-based` `freq` metadata badges showing the stressed spelling and grammatical index (`"ба́ба · жо 1a"`),
deduplicated and capped per plain word so aggregate frequency sorts leave them out.
"""

import argparse
import collections
import json
import re
import sys
import zipfile
from pathlib import Path

SOURCE_REVISION = "c39322cb50ae"
REVISION = f"2010-{SOURCE_REVISION}"
TITLE = "Zaliznyak (gramdict)"
AUTHOR = "А. А. Зализняк (gramdict.ru)"
URL = "https://github.com/gramdict/zalizniak-2010"
DESCRIPTION = (
    "Russian stress marks, part-of-speech labels and Zaliznyak inflectional indices from A. A. Zaliznyak's Grammatical "
    "Dictionary (2010 edition, via gramdict.ru)."
)
ATTRIBUTION = (
    "Грамматический словарь русского языка, А. А. Зализняк (6-е изд., 2010), предоставлено правообладателем "
    "А. А. Зализняк для gramdict.ru (https://github.com/gramdict/zalizniak-2010). Licensed under Creative Commons "
    "Attribution-NonCommercial 4.0 International (CC BY-NC 4.0, https://creativecommons.org/licenses/by-nc/4.0/). "
    "Converted to Yomitan frequency badge format by Screenlate."
)

BANK_SIZE = 20000
MAX_BADGES_PER_WORD = 3
STRESS_RE = re.compile("[\u0301\u0300]")
PREFIX_RE = re.compile(r"^\d+(?:-\d+)?/")
LINE_RE = re.compile(r"^(\S+)\s+(.+)$")
PARENS_COMMENT_RE = re.compile(r"\([^)]*\)")
ITALIC_MARK_RE = re.compile(r"_([^_]*)_")
BRACKET_VARIANT_RE = re.compile(r"\[[^\]]*\]")
ASPECT_PAIR_RE = re.compile(r"\s*◑.*$")
SYMBOL_NOISE_RE = re.compile(r"[△✕⑨⑩①②③④⑤⑥⑦⑧⁺\*]")
TRAIL_MARK_RE = re.compile(r"[:,;]+$")


def strip_stress(word):
    return STRESS_RE.sub("", word)


def clean_grammar(rest):
    """Extract a concise Zaliznyak grammatical label (e.g. `жо 1a`, `св 7b/b`) from the entry body."""
    text = ASPECT_PAIR_RE.sub("", rest)
    text = PARENS_COMMENT_RE.sub("", text)
    text = BRACKET_VARIANT_RE.sub("", text)
    text = ITALIC_MARK_RE.sub("", text)
    text = SYMBOL_NOISE_RE.sub("", text)
    # Stop before semicolon clauses or free prose notes after commas when a grammar code already appeared.
    text = text.split(";")[0].split(":")[0]
    tokens = []
    for token in text.replace(",", " , ").split():
        if token == "," and len(tokens) >= 2:
            break
        if token == ",":
            continue
        if token in {"безл.", "устар.", "прост.", "разг.", "книжн.", "обл.", "бран."}:
            continue
        cleaned = TRAIL_MARK_RE.sub("", token).strip()
        if cleaned:
            tokens.append(cleaned)
        if len(tokens) >= 4:
            break
    label = " ".join(tokens).strip()
    return label[:36].strip()


def parse_line(line):
    """Parse one line into `(plain_headword, badge)` or None if unusable."""
    stripped = line.strip()
    if not stripped:
        return None
    stripped = PREFIX_RE.sub("", stripped, count=1)
    m = LINE_RE.match(stripped)
    if not m:
        return None
    raw_word, rest = m.group(1), m.group(2)
    stressed = SYMBOL_NOISE_RE.sub("", raw_word).rstrip(",;:")
    plain = strip_stress(stressed)
    if not plain or not any(ch.isalpha() for ch in plain):
        return None
    grammar = clean_grammar(rest)
    badge = f"{stressed} · {grammar}" if stressed != plain and grammar else (grammar or stressed)
    return plain, badge


def iter_source_lines(source_path):
    path = Path(source_path)
    if path.suffix.lower() == ".zip":
        with zipfile.ZipFile(path) as archive:
            names = sorted(
                n for n in archive.namelist()
                if (n.startswith("dictionary/") or "/dictionary/" in n) and n.endswith(".txt")
            )
            for name in names:
                for line in archive.read(name).decode("utf-8").splitlines():
                    yield line
    elif path.is_dir():
        for txt in sorted(path.rglob("*.txt")):
            for line in txt.read_text(encoding="utf-8").splitlines():
                yield line
    else:
        for line in path.read_text(encoding="utf-8").splitlines():
            yield line


def convert_lines(lines):
    by_word = collections.defaultdict(list)
    for line in lines:
        parsed = parse_line(line)
        if not parsed:
            continue
        word, badge = parsed
        badges = by_word[word]
        if badge not in badges and len(badges) < MAX_BADGES_PER_WORD:
            badges.append(badge)
    rows = []
    for word in sorted(by_word):
        for badge in by_word[word]:
            rows.append([word, "freq", {"value": 0, "displayValue": badge}])
    return rows


def build(rows):
    index = {
        "title": TITLE,
        "format": 3,
        "revision": REVISION,
        "sequenced": False,
        "frequencyMode": "occurrence-based",
        "author": AUTHOR,
        "url": URL,
        "description": DESCRIPTION,
        "attribution": ATTRIBUTION,
        "sourceLanguage": "ru",
    }
    files = {"index.json": index}
    for number, start in enumerate(range(0, len(rows), BANK_SIZE), start=1):
        files[f"term_meta_bank_{number}.json"] = rows[start:start + BANK_SIZE]
    return files


def write_zip(files, out):
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
        for name, value in files.items():
            info = zipfile.ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            archive.writestr(info, json.dumps(value, ensure_ascii=False, separators=(",", ":")))


def convert(source_path):
    rows = convert_lines(iter_source_lines(source_path))
    if not rows:
        raise ValueError(f"No entries parsed from {source_path}")
    return build(rows)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("source", help="zalizniak-2010 zip archive, directory, or txt file")
    parser.add_argument("out", help="Yomitan archive to write")
    args = parser.parse_args(argv)
    files = convert(args.source)
    write_zip(files, args.out)
    count = sum(len(rows) for name, rows in files.items() if name.startswith("term_meta_bank_"))
    print(f"{TITLE} {REVISION}: {count} entries, {Path(args.out).stat().st_size >> 10} KB")


if __name__ == "__main__":
    sys.exit(main())
