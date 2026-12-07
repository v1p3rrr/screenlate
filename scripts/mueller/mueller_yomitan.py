#!/usr/bin/env python3
"""Converts V. K. Mueller's English-Russian dictionary (7th ed., GPLv2+) into a Yomitan archive.

    python scripts/mueller/mueller_yomitan.py <mueller_2002.02.27.orig.tar.gz> <out.zip>

Reads `Mueller7accentGPL.koi` (KOI8-R), applies Debian's `fix-shopping` correction, converts Mueller's bracketed
transcription characters to Unicode IPA, turns internal uppercase Russian vowels into combining stress marks (`\\u0301`)
when the word is not an all-caps acronym, maps part-of-speech markers (`_n.`, `_v.`, `_a.`, `_adv.`, ...) to Yomitan
tags and deinflection rules, and formats each entry as Yomitan structured content.
"""

import argparse
import collections
import json
import re
import tarfile
import zipfile
from pathlib import Path

REVISION = "2002-02-27"
TITLE = "Mueller 7 en-ru"
AUTHOR = "V. K. Mueller, S. Starostin, E. S. Cymbalyuk"
URL = "https://tracker.debian.org/pkg/mueller"
DESCRIPTION = (
    "English-Russian Dictionary by V. K. Mueller (7th edition, electronic edition with Russian stress and IPA). "
    "Converted to Yomitan JSON format by Screenlate."
)
ATTRIBUTION = (
    "V. K. Mueller English-Russian Dictionary, 7th Edition; electronic version by S. Starostin (1996) and "
    "E. S. Cymbalyuk (1999); fixes from Debian package mueller (GPL-2.0+). Licensed under the GNU General Public "
    "License version 2 or any later version (GPL-2.0-or-later, https://www.gnu.org/licenses/old-licenses/gpl-2.0.html), "
    "WITHOUT ANY WARRANTY. Converted to Yomitan JSON format by Screenlate. Corresponding source archive and converter "
    "script are provided alongside this dictionary."
)

TERMS_PER_BANK = 10000

#: Maps Mueller's KOI8-R / ASCII transcription codes inside `[...]` to Unicode IPA.
IPA_LETTERS = {
    "A": "ɑ",
    "D": "ð",
    "E": "ɛ",
    "I": "ɪ",
    "N": "ŋ",
    "Q": "æ",
    "S": "ʃ",
    "T": "θ",
    "Z": "ʒ",
    "e": "e",
    "u": "ʊ",
    "█": "ɔ",
    "╚": "ə",
    "ц": "ʌ",
    "г": "ˌ",
    "х": "ˈ",
    "Ы": "ː",
}

POS_MAP = {
    "_n.": ("n", "n"),
    "_v.": ("v", "v"),
    "_a.": ("adj", "adj"),
    "_adv.": ("adv", "adv"),
    "_prep.": ("prep", ""),
    "_cj.": ("conj", ""),
    "_conj.": ("conj", ""),
    "_pron.": ("pron", ""),
    "_interj.": ("intj", ""),
    "_num.": ("num", ""),
}

TAGS = [
    ("n", "partOfSpeech", -1, "существительное", 0),
    ("v", "partOfSpeech", -1, "глагол", 0),
    ("adj", "partOfSpeech", -1, "прилагательное", 0),
    ("adv", "partOfSpeech", -1, "наречие", 0),
    ("prep", "partOfSpeech", -1, "предлог", 0),
    ("conj", "partOfSpeech", -1, "союз", 0),
    ("pron", "partOfSpeech", -1, "местоимение", 0),
    ("intj", "partOfSpeech", -1, "междометие", 0),
    ("num", "partOfSpeech", -1, "числительное", 0),
]

STRESS = "\u0301"
STRESSED_ACUTE_VOWELS = "АЕИОУЫЭЮЯ"
STRESSED_VOWELS = "АЕЁИОУЫЭЮЯ"
CYRILLIC_WORD_RE = re.compile(r"[А-ЯЁа-яё-]+")
CYRILLIC_LOWER_RE = re.compile(r"[а-яё]")
PROPER_NOUN_PREFIX_RE = re.compile(r"(?:_библ\.|_миф\.|_ист\.|_геогр\.)\s*$")
PAREN_SPAN_RE = re.compile(r"\([^()]*\)")
PROPER_NOUN_WORD_RE = re.compile(
    r"^(?:(?:Англи|Америк|Африк|Австрали|Австри|Ази|Европ|Ирланд|Итали|Испани|Оксфорд|Ольстер)[а-яё]*"
    r"|Инди(?:я|и|ю|ей|ям?|ями|ях|й[а-яё]*)"
    r"|Уэльс[а-яё]*|Эри|Онтарио)$"
)
PROPER_ADJ_SOUTH_RE = re.compile(r"^Южн[а-яё]+$")
FOLLOWED_BY_CAP_RE = re.compile(r"^\s+[А-ЯЁ]")
TRANSCRIPTION_RE = re.compile(r"\[([^\]]*)\]")
UNDERSCORE_LABEL_RE = re.compile(r"_([A-Za-zа-яёА-ЯЁ-]+(?:\.|:))")
ROMAN_SECTION_RE = re.compile(r"(?:(?<=^)|(?<=\s))_([IVX]+)\b")
SUBSENSE_RE = re.compile(r"(?:(?<=^)|(?<=\s))(\d{1,2}>|[а-я]>)(?=\s)")


def transcription_to_ipa(text):
    return "".join(IPA_LETTERS.get(ch, ch) for ch in text)


def restore_russian_stress(text):
    """Turn Mueller's internal uppercase Russian vowels into lowercase + combining acute accent (`\\u0301`)."""
    unaccented_spans = []
    for span in PAREN_SPAN_RE.finditer(text):
        words = [w for w in CYRILLIC_WORD_RE.findall(span.group(0)) if CYRILLIC_LOWER_RE.search(w)]
        if words and not any(idx > 0 and ch.isupper() for w in words for idx, ch in enumerate(w)):
            unaccented_spans.append((span.start(), span.end()))

    def in_unaccented_paren(pos):
        return any(start <= pos < end for start, end in unaccented_spans)

    def replace_word(match):
        word = match.group(0)
        if not CYRILLIC_LOWER_RE.search(word):
            return word
        has_later_upper = any(idx > 0 and ch.isupper() for idx, ch in enumerate(word))
        keep_prefix_cap = bool(PROPER_NOUN_PREFIX_RE.search(text[:match.start()]))
        keep_unaccented_cap = (not has_later_upper) and (
            in_unaccented_paren(match.start())
            or bool(PROPER_NOUN_WORD_RE.match(word))
            or (bool(PROPER_ADJ_SOUTH_RE.match(word)) and bool(FOLLOWED_BY_CAP_RE.match(text[match.end():])))
        )
        out = []
        for idx, ch in enumerate(word):
            if ch == "Ё":
                out.append(ch if (idx == 0 and (has_later_upper or keep_prefix_cap or keep_unaccented_cap)) else "ё")
            elif ch in STRESSED_ACUTE_VOWELS:
                if idx == 0 and (has_later_upper or keep_unaccented_cap):
                    out.append(ch)
                elif idx == 0 and not keep_prefix_cap:
                    out.append(ch.lower())
                    out.append(STRESS)
                else:
                    out.append(ch if idx == 0 else ch.lower())
                    out.append(STRESS)
            else:
                out.append(ch)
        return "".join(out)

    return CYRILLIC_WORD_RE.sub(replace_word, text)


def convert_article_text(article):
    """Convert transcription blocks, Russian stress marks, and Mueller label underscores cleanly."""
    parts = []
    pos = 0
    for m in TRANSCRIPTION_RE.finditer(article):
        if m.start() > pos:
            parts.append(restore_russian_stress(article[pos:m.start()]))
        parts.append("[" + transcription_to_ipa(m.group(1)) + "]")
        pos = m.end()
    if pos < len(article):
        parts.append(restore_russian_stress(article[pos:]))
    converted = "".join(parts)
    # Remove underscore on functional/domain labels (_n. -> n., _разг. -> разг.)
    converted = UNDERSCORE_LABEL_RE.sub(r"\1", converted)
    converted = ROMAN_SECTION_RE.sub(r"\1.", converted)
    return " ".join(converted.split())


def extract_pos_tags(raw_article):
    tags = []
    rules = []
    for raw_tag, (tag, rule) in POS_MAP.items():
        if re.search(rf"(?:^|\s){re.escape(raw_tag)}(?:\s|$)", raw_article):
            if tag not in tags:
                tags.append(tag)
            if rule and rule not in rules:
                rules.append(rule)
    return " ".join(tags), " ".join(rules)


def format_structured_entry(text):
    """Build structured content separating leading [IPA] pronunciation and numbered senses."""
    ipa = None
    body = text
    m = TRANSCRIPTION_RE.match(text)
    if m and not text[m.end():m.end() + 1].isalpha():
        ipa = m.group(0)
        body = text[m.end():].strip()

    content = []
    if ipa:
        content.append({"tag": "div", "data": {"content": "pronunciation"}, "content": ipa})

    # Split major sections like `1. n. ... 2. v. ...` when multiple numbered sections exist.
    sections = re.split(r"(?:(?<=^)|(?<=\s))(?=\d{1,2}\.\s)", body)
    sections = [s.strip() for s in sections if s.strip()]
    if len(sections) <= 1:
        subparts = [p.strip() for p in re.split(r"(?:(?<=^)|(?<=\s))(?=\d{1,2}>\s)", body) if p.strip()]
        if len(subparts) > 1:
            content.append({
                "tag": "ul",
                "data": {"content": "glossary"},
                "content": [
                    {"tag": "li", "content": SUBSENSE_RE.sub(lambda s: s.group(1)[:-1] + ")", part)}
                    for part in subparts
                ],
            })
        else:
            content.append({"tag": "div", "content": SUBSENSE_RE.sub(lambda s: s.group(1)[:-1] + ")", body)})
    else:
        content.append({
            "tag": "ul",
            "data": {"content": "glossary"},
            "content": [{"tag": "li", "content": SUBSENSE_RE.sub(lambda s: s.group(1)[:-1] + ")", sec)} for sec in sections],
        })
    return [{"type": "structured-content", "content": content}]


def is_dictionary_line(line):
    if "  " not in line:
        return False
    word = line.split("  ", 1)[0]
    if not word or word.startswith((" ", "_")) or not word.isascii():
        return False
    return any(ch.isalpha() for ch in word)


def iter_lines(source_path):
    p = Path(source_path)
    if p.suffix.lower() in (".gz", ".tgz", ".tar"):
        with tarfile.open(p, "r:*") as t:
            member = next((m for m in t.getmembers() if m.name.endswith("Mueller7accentGPL.koi")), None)
            if member is None:
                raise ValueError(f"{p.name}: Mueller7accentGPL.koi not found")
            stream = t.extractfile(member)
            if stream is None:
                raise ValueError(f"{p.name}: cannot read {member.name}")
            raw = stream.read().decode("koi8-r", "replace")
    else:
        raw = p.read_text(encoding="koi8-r", errors="replace")
    # Apply Debian fix-shopping.patch (`go shop ping` -> `go shopping`).
    raw = raw.replace("(обыкн. go shop ping)", "(обыкн. go shopping)")
    return raw.splitlines()


def convert_lines(lines):
    by_word = collections.OrderedDict()
    for line in lines:
        if not is_dictionary_line(line):
            continue
        headword, raw_article = line.split("  ", 1)
        headword = headword.strip()
        raw_article = raw_article.strip()
        if not headword or not raw_article:
            continue
        tags, rules = extract_pos_tags(raw_article)
        rendered = format_structured_entry(convert_article_text(raw_article))
        by_word.setdefault(headword, []).append((tags, rules, rendered))

    terms = []
    seq = 1
    for headword, defs in by_word.items():
        for tags, rules, glossary in defs:
            terms.append([headword, "", tags, rules, 0, glossary, seq, ""])
        seq += 1
    return terms


def build(terms):
    styles = (
        '[data-content="pronunciation"] { font-size: 0.9em; opacity: 0.72; margin-bottom: 0.25em; }\n'
        '[data-content="glossary"] { margin: 0.15em 0; padding-left: 1.2em; }\n'
    )
    index = {
        "title": TITLE,
        "format": 3,
        "revision": REVISION,
        "sequenced": True,
        "author": AUTHOR,
        "url": URL,
        "description": DESCRIPTION,
        "attribution": ATTRIBUTION,
        "sourceLanguage": "en",
        "targetLanguage": "ru",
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
    return build(convert_lines(iter_lines(source_path)))


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("source", help="mueller_2002.02.27.orig.tar.gz or Mueller7accentGPL.koi")
    parser.add_argument("out", help="Yomitan archive to write")
    args = parser.parse_args(argv)
    files = convert(args.source)
    write_zip(files, args.out)
    terms = sum(len(rows) for name, rows in files.items() if name.startswith("term_bank_"))
    print(f"{TITLE} {REVISION}: {terms} entries, {Path(args.out).stat().st_size >> 10} KB")


if __name__ == "__main__":
    import sys
    sys.exit(main())
