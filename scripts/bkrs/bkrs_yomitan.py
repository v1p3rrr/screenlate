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
import json
import re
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
    cleaned = re.sub(r"(?:^|\s)_+(?=\s|$)", " ", cleaned)
    cleaned = re.sub(r"\s+([,;])", r"\1", cleaned)
    cleaned = re.sub(r"\s{2,}", " ", cleaned).strip(" \t\r\n,;")
    if not cleaned or UNDERSCORE_ONLY_RE.fullmatch(cleaned):
        return ""
    return cleaned


def clean_glossary_text(text):
    """Strip leftover DSL/BBCode tags while preserving plain-text Russian brackets such as `[см. ...]`."""
    cleaned = DSL_NEWLINE_TAG_RE.sub("\n", text)
    cleaned = DSL_INLINE_TAG_RE.sub("", cleaned)
    cleaned = "\n".join(line.rstrip() for line in cleaned.splitlines())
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


def read_yomitan_rows(zip_path):
    """Yield `(revision, term_rows)` from an upstream Yomitan archive sorted by `term_bank_<n>.json` index."""
    with zipfile.ZipFile(zip_path) as archive:
        index = json.loads(archive.read("index.json").decode("utf-8"))
        banks = sorted(
            (name for name in archive.namelist() if re.fullmatch(r"term_bank_\d+\.json", name)),
            key=lambda name: int(name[len("term_bank_"):-len(".json")]),
        )
        rows = []
        for bank in banks:
            rows.extend(json.loads(archive.read(bank).decode("utf-8")))
        return index.get("revision", ""), rows


def convert_archives(simplified_path, traditional_path=None, revision=None):
    """Merge Simplified and optional Traditional Yomitan archives into cleaned, deduplicated Yomitan files."""
    raw_rev, simpl_rows = read_yomitan_rows(simplified_path)
    all_rows = list(simpl_rows)
    if traditional_path:
        _, trad_rows = read_yomitan_rows(traditional_path)
        all_rows.extend(trad_rows)

    seen = set()
    terms = []
    seq = 1
    for row in all_rows:
        if len(row) < 6:
            continue
        expr = (row[0] or "").strip()
        if not expr:
            continue
        pin = clean_reading(row[1] or "")
        dtags = row[2] or ""
        rules = row[3] or ""
        score = row[4] or 0
        glossary = clean_glossary(row[5])
        if not glossary:
            continue
        ttags = row[7] if len(row) > 7 and row[7] else ""

        key = (expr, pin, json.dumps(glossary, ensure_ascii=False, separators=(",", ":")))
        if key in seen:
            continue
        seen.add(key)
        terms.append([expr, pin, dtags, rules, score, glossary, seq, ttags])
        seq += 1

    final_revision = revision or derive_revision(raw_rev)
    return build(terms, final_revision)


def build(terms, revision):
    index = {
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
    files = collections.OrderedDict({"index.json": index})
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


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("simplified", help="Path to BKRS-Simpl_yomichan.zip")
    parser.add_argument("out", help="Output Yomitan archive path (e.g. bkrs-zh-ru.zip)")
    parser.add_argument("--traditional", help="Optional path to BKRS-Trad-Addon_yomichan.zip")
    parser.add_argument("--revision", help="Override index revision")
    args = parser.parse_args(argv)
    files = convert_archives(args.simplified, args.traditional, args.revision)
    write_zip(files, args.out)
    terms = sum(len(rows) for name, rows in files.items() if name.startswith("term_bank_"))
    print(f"{TITLE} {files['index.json']['revision']}: {terms} entries, {Path(args.out).stat().st_size} B")


if __name__ == "__main__":
    import sys
    sys.exit(main())
