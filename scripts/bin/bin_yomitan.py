#!/usr/bin/env python3
"""Converts the Database of Modern Icelandic Inflections (BÍN / DMII) into a Yomitan form-of dictionary.

    python scripts/bin/bin_yomitan.py <DMII-comprensive-21.10.zip> <out.zip> [--lemmas wty-is-en.zip ...]

Reads `Storasnid_beygm.csv` from the DMII comprehensive archive (or a plain `.csv` file), maps inflectional tags to
Yomitan's Wiktionary-compatible `non-lemma` form-of rows (`[form, "", "non-lemma", rules, 0, [[lemma, tags]], 0, ""]`),
and skips rows where `form == lemma`. When `--lemmas` archives or text files are provided, only inflections whose
lemmas appear in those dictionaries are emitted so the archive stays small on-device.
"""

import argparse
import collections
import csv
import io
import json
import re
import sys
import zipfile
from pathlib import Path

REVISION = "DMII-21.10"
TITLE = "BÍN is"
AUTHOR = "Stofnun Árna Magnússonar í íslenskum fræðum"
URL = "https://bin.arnastofnun.is/"
DESCRIPTION = (
    "Icelandic inflectional forms from the Database of Modern Icelandic Inflections (BÍN / DMII-comprehensive 21.10). "
    "Converted to Yomitan form-of JSON format by Screenlate."
)
ATTRIBUTION = (
    "Beygingarlýsing íslensks nútímamáls (BÍN / DMII-comprehensive 21.10), Stofnun Árna Magnússonar í íslenskum fræðum "
    "(https://bin.arnastofnun.is/). Licensed under Creative Commons Attribution-ShareAlike 4.0 International (CC BY-SA 4.0, "
    "https://creativecommons.org/licenses/by-sa/4.0/). Converted to Yomitan form-of JSON format by Screenlate."
)

TERMS_PER_BANK = 25000

WORD_CLASS_RULES = {
    "kk": "n",
    "kvk": "n",
    "hk": "n",
    "so": "v",
    "lo": "adj",
    "ao": "adv",
    "fn": "pron",
    "pfn": "pron",
    "to": "num",
    "rt": "num",
}

CASE_NUMBER_TAGS = {
    "NF": "nominative",
    "ÞF": "accusative",
    "ÞGF": "dative",
    "EF": "genitive",
}

NUMBER_TAGS = {
    "ET": "singular",
    "FT": "plural",
}

PART_TAGS = {
    "KK": ("masculine",),
    "KVK": ("feminine",),
    "HK": ("neuter",),
    "FSB": ("positive", "strong"),
    "FVB": ("positive", "weak"),
    "MST": ("comparative",),
    "ESB": ("superlative", "strong"),
    "EVB": ("superlative", "weak"),
    "FST": ("positive",),
    "EST": ("superlative",),
    "SB": ("strong",),
    "VB": ("weak",),
    "GM": ("active",),
    "MM": ("mediopassive",),
    "NH": ("infinitive",),
    "FH": ("indicative",),
    "VH": ("subjunctive",),
    "BH": ("imperative",),
    "NT": ("present",),
    "ÞT": ("past",),
    "ET": ("singular",),
    "FT": ("plural",),
    "1P": ("first-person",),
    "2P": ("second-person",),
    "3P": ("third-person",),
    "LHNT": ("present", "participle"),
    "LHÞT": ("past", "participle"),
    "SAGNB": ("supine",),
    "OP": ("impersonal",),
    "SP": ("interrogative",),
}

CASE_NUMBER_RE = re.compile(r"^(NF|ÞF|ÞGF|EF)(ET|FT)(gr)?$")
VARIANT_SUFFIX_RE = re.compile(r"[0-9]+$")


def map_tag(tag):
    """Map a DMII grammatical tag string (e.g. `ÞGFETgr2`, `GM-FH-ÞT-3P-ET`) to a tuple of FormOfTags tokens."""
    tags = []
    seen = set()

    def push(token):
        if token and token not in seen:
            seen.add(token)
            tags.append(token)

    for raw_part in tag.split("-"):
        part = VARIANT_SUFFIX_RE.sub("", raw_part)
        case_match = CASE_NUMBER_RE.match(part)
        if case_match:
            push(CASE_NUMBER_TAGS[case_match.group(1)])
            push(NUMBER_TAGS[case_match.group(2)])
            if case_match.group(3):
                push("definite")
            continue
        if part in PART_TAGS:
            for mapped in PART_TAGS[part]:
                push(mapped)
    return tuple(tags)


def load_lemmas(paths):
    """Load target lemma headwords from Yomitan `.zip` term banks or newline-delimited `.txt` files."""
    if not paths:
        return None
    lemmas = set()
    for path in paths:
        p = Path(path)
        if p.suffix.lower() == ".zip":
            with zipfile.ZipFile(p) as archive:
                for name in archive.namelist():
                    if name.startswith("term_bank_") and name.endswith(".json"):
                        for row in json.loads(archive.read(name).decode("utf-8")):
                            if row and isinstance(row[0], str):
                                lemmas.add(row[0])
        else:
            for line in p.read_text(encoding="utf-8").splitlines():
                word = line.strip()
                if word:
                    lemmas.add(word)
    return lemmas


def iter_csv_rows(source_path):
    """Yield parsed rows from a DMII archive containing `Storasnid_beygm.csv` or a plain CSV file."""
    path = Path(source_path)
    if path.suffix.lower() == ".zip":
        with zipfile.ZipFile(path) as archive:
            csv_names = [n for n in archive.namelist() if n.endswith("Storasnid_beygm.csv")]
            if not csv_names:
                raise ValueError(f"{path.name}: Storasnid_beygm.csv not found")
            with archive.open(csv_names[0]) as raw:
                wrapper = io.TextIOWrapper(raw, encoding="utf-8-sig")
                yield from csv.reader(wrapper, delimiter=";")
    else:
        with path.open("r", encoding="utf-8-sig", newline="") as f:
            yield from csv.reader(f, delimiter=";")


def convert_rows(rows, allowed_lemmas=None):
    """Collect deduplicated `(form, rules) -> [(lemma, [tags])]` entries from DMII CSV rows."""
    seen_edges = set()
    grouped = collections.defaultdict(list)
    for row in rows:
        if len(row) < 5:
            continue
        lemma, _bin_id, word_class, form, tag = (c.strip() for c in row[:5])
        if not form or not lemma or form == lemma:
            continue
        if allowed_lemmas is not None and lemma not in allowed_lemmas:
            continue
        rules = WORD_CLASS_RULES.get(word_class, "")
        edge = (form, lemma, rules)
        if edge in seen_edges:
            continue
        seen_edges.add(edge)
        grouped[(form, rules)].append([lemma, list(map_tag(tag))])
    return grouped


def build(grouped):
    """Build deterministic Yomitan dictionary files (`index.json` and `term_bank_*.json`)."""
    index = {
        "title": TITLE,
        "format": 3,
        "revision": REVISION,
        "sequenced": False,
        "author": AUTHOR,
        "url": URL,
        "description": DESCRIPTION,
        "attribution": ATTRIBUTION,
        "sourceLanguage": "is",
    }
    terms = [
        [form, "", "non-lemma", rules, 0, sorted(targets), 0, ""]
        for (form, rules), targets in sorted(grouped.items())
    ]
    files = {"index.json": index}
    for number, start in enumerate(range(0, len(terms), TERMS_PER_BANK), start=1):
        files[f"term_bank_{number}.json"] = terms[start:start + TERMS_PER_BANK]
    return files


def write_zip(files, out):
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
        for name, value in files.items():
            info = zipfile.ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            archive.writestr(info, json.dumps(value, ensure_ascii=False, separators=(",", ":")))


def convert(source_path, lemma_paths=()):
    allowed = load_lemmas(lemma_paths)
    return build(convert_rows(iter_csv_rows(source_path), allowed))


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("source", help="DMII-comprensive-21.10.zip or Storasnid_beygm.csv")
    parser.add_argument("out", help="Yomitan archive to write")
    parser.add_argument("--lemmas", nargs="*", default=(), help="Optional Yomitan zips or txt files listing target lemmas")
    args = parser.parse_args(argv)
    files = convert(args.source, args.lemmas)
    write_zip(files, args.out)
    terms = sum(len(rows) for name, rows in files.items() if name.startswith("term_bank_"))
    print(f"{TITLE} {REVISION}: {terms} inflected forms, {Path(args.out).stat().st_size >> 10} KB")


if __name__ == "__main__":
    sys.exit(main())
