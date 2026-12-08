#!/usr/bin/env python3
"""Measure Commons coverage and build an attributed offline word-audio collection."""
import argparse
import concurrent.futures
import hashlib
import html
import json
import re
import sqlite3
import subprocess
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

API = "https://commons.wikimedia.org/w/api.php"
USER_AGENT = "Screenlate/1.2 offline-audio (https://github.com/v1p3rrr/screenlate)"
VOCABULARY = {
    "fr": ("fra", (
        "bonjour", "merci", "oui", "non", "eau", "pain", "maison", "livre",
        "chat", "chien", "jour", "nuit", "lire", "écrire", "manger", "boire",
        "aller", "venir", "voir", "savoir", "grand", "petit", "ici", "demain",
    )),
    "ja": ("jpn", (
        "こんにちは", "ありがとう", "はい", "いいえ", "水", "パン", "家", "本",
        "猫", "犬", "昼", "夜", "読む", "書く", "食べる", "飲む",
        "行く", "来る", "見る", "知る", "大きい", "小さい", "ここ", "明日",
    )),
}
LICENSES = {
    "https://creativecommons.org/licenses/by/4.0/",
    "https://creativecommons.org/licenses/by-sa/4.0/",
    "https://creativecommons.org/publicdomain/zero/1.0/",
}


def request(url, limit=2_000_000):
    for attempt in range(5):
        try:
            request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
            with urllib.request.urlopen(request, timeout=30) as reply:
                data = reply.read(limit + 1)
            if len(data) > limit:
                raise ValueError(f"Oversized response from {urllib.parse.urlsplit(url).hostname}")
            return data
        except (urllib.error.URLError, TimeoutError) as error:
            status = getattr(error, "code", 0)
            if attempt == 4 or status and status not in {429, 500, 502, 503, 504}:
                raise
            headers = getattr(error, "headers", None)
            delay = headers.get("Retry-After", "") if headers else ""
            time.sleep(int(delay) if delay.isdigit() else 2 ** attempt)


def candidates(category, word):
    query = urllib.parse.urlencode({
        "action": "query", "format": "json", "formatversion": "2",
        "generator": "search", "gsrnamespace": "6", "gsrlimit": "10",
        "gsrsearch": f'intitle:"{word}.wav" incategory:"Lingua Libre pronunciation-{category}"',
        "prop": "imageinfo", "iiprop": "url|extmetadata|size",
        "iiextmetadatafilter": "Artist|LicenseShortName|LicenseUrl",
    })
    result = json.loads(request(f"{API}?{query}"))
    if "error" in result:
        raise RuntimeError(result["error"]["code"])
    suffix = f"-{word}.wav"
    recordings = []
    for page in result.get("query", {}).get("pages", []):
        if not page["title"].endswith(suffix):
            continue
        info = page["imageinfo"][0]
        license_url, author = rights(info)
        if license_url and author and info["size"] <= 1_048_576:
            recordings.append((page["title"], info, author))
    return word, sorted(recordings, key=lambda row: row[0])


def rights(info):
    metadata = info["extmetadata"]
    license_url = metadata.get("LicenseUrl", {}).get("value", "").replace("http:", "https:").rstrip("/") + "/"
    author = html.unescape(re.sub(r"<[^>]*>", " ", metadata.get("Artist", {}).get("value", "")))
    return (license_url if license_url in LICENSES else None), " ".join(author.split())


def category_recordings(category):
    pagination = {}
    while True:
        params = {
            "action": "query", "format": "json", "formatversion": "2",
            "generator": "categorymembers", "gcmtype": "file", "gcmlimit": "50",
            "gcmtitle": f"Category:Lingua_Libre_pronunciation-{category}",
            "prop": "imageinfo|revisions", "iiprop": "url|sha1|extmetadata|size",
            "iiextmetadatafilter": "Artist|LicenseUrl", "rvprop": "content", "rvslots": "main",
            **pagination,
        }
        page = json.loads(request(f"{API}?{urllib.parse.urlencode(params)}", 4_000_000))
        if "error" in page:
            raise RuntimeError(page["error"]["code"])
        for record in page.get("query", {}).get("pages", []):
            if not record["title"].lower().endswith(".wav") or "revisions" not in record:
                continue
            info = record["imageinfo"][0]
            text = record["revisions"][0]["slots"]["main"]["content"]
            language = re.search(r"^\|\s*languageId\s*=\s*(Q\d+)", text, re.M | re.I)
            word = re.search(r"^\|\s*transcription\s*=\s*(.+)", text, re.M | re.I)
            license_url, author = rights(info)
            if category == "jpn" and language and language[1] != "Q5287":
                continue
            if not word:
                # Earlier uploads use the speaker and word in a standardized filename.
                filename = re.fullmatch(r"File:LL-Q\d+ \(" + category + r"\)-[^-]+-(.+)\.wav", record["title"], re.I)
                if not filename:
                    continue
                word = filename
            term = html.unescape(word[1].strip())
            if not (license_url and author and term and len(term) <= 100 and info["size"] <= 1_048_576):
                continue
            yield term, record["title"], info, author
        pagination = page.get("continue")
        if not pagination:
            return


def build(output, language, revision, matches, cache):
    cache.mkdir(parents=True, exist_ok=True)
    with sqlite3.connect(output) as db:
        db.executescript("""
            CREATE TABLE entries(id INTEGER PRIMARY KEY, expression TEXT NOT NULL, reading TEXT, source TEXT NOT NULL,
                speaker TEXT, display TEXT, file TEXT NOT NULL);
            CREATE INDEX terms ON entries(expression, reading);
            CREATE TABLE android(id INTEGER PRIMARY KEY, file TEXT NOT NULL, source TEXT NOT NULL, data BLOB NOT NULL);
            CREATE UNIQUE INDEX media ON android(file, source);
            CREATE TABLE attribution(file TEXT PRIMARY KEY, author TEXT NOT NULL, title TEXT NOT NULL,
                url TEXT NOT NULL, license TEXT NOT NULL, changes TEXT NOT NULL);
            CREATE TABLE pack(language TEXT NOT NULL, revision INTEGER NOT NULL);
        """)
        db.execute("INSERT INTO pack VALUES (?, ?)", (language, revision))
        notices = []
        def encode(row):
            word, title, info, author = row
            sha = info.get("sha1")
            if not isinstance(sha, str) or re.fullmatch(r"[a-f0-9]{40}", sha) is None:
                raise RuntimeError(f"No valid source checksum for {title}")
            encoded = cache / f"{sha}.opus"
            if encoded.is_file():
                opus = encoded.read_bytes()
                if len(opus) > 64 and opus.startswith(b"OggS"):
                    return word, title, info, author, opus
            raw = request(info["url"])
            if len(raw) != info["size"] or hashlib.sha1(raw).hexdigest() != sha:
                raise RuntimeError(f"Source bytes changed for {title}")
            opus = subprocess.run(
                ["ffmpeg", "-v", "error", "-f", "wav", "-i", "pipe:0", "-map_metadata", "-1",
                 "-ac", "1", "-c:a", "libopus", "-b:a", "24k", "-f", "opus", "pipe:1"],
                input=raw, stdout=subprocess.PIPE, check=True,
            ).stdout
            if len(opus) <= 64 or not opus.startswith(b"OggS"):
                raise RuntimeError(f"Invalid Opus conversion for {title}")
            temporary = encoded.with_suffix(f".{threading.get_ident()}.tmp")
            temporary.write_bytes(opus)
            temporary.replace(encoded)
            return word, title, info, author, opus

        with concurrent.futures.ThreadPoolExecutor(max_workers=5) as pool:
            for word, title, info, author, opus in pool.map(encode, matches):
                name = f"{len(notices) + 1:04d}.opus"
                notice = (name, author, title, info["descriptionurl"], rights(info)[0], "Encoded as mono Ogg Opus at 24 kbps")
                db.execute("INSERT INTO android(file, source, data) VALUES (?, 'Lingua Libre', ?)", (name, opus))
                db.execute(
                    "INSERT INTO entries(expression, source, speaker, file) VALUES (?, 'Lingua Libre', ?, ?)",
                    (word, author, name),
                )
                db.execute("INSERT OR IGNORE INTO attribution VALUES (?, ?, ?, ?, ?, ?)", notice)
                notices.append(notice)
                if len(notices) % 500 == 0:
                    print(f"{len(notices)} / {len(matches)} recordings processed", flush=True)
        if not notices:
            raise RuntimeError("No licensed recordings matched")
    Path(str(output) + ".NOTICE.txt").write_text(
        "Lingua Libre recordings from Wikimedia Commons\n\n" + "\n\n".join(
            f"{title}\nCreator: {author}\nSource: {url}\nLicense: {license_url}\nChanges: {changes}"
            for _, author, title, url, license_url, changes in notices
        ) + "\n", encoding="utf-8",
    )


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--language", choices=VOCABULARY)
    parser.add_argument("--revision", type=int, default=1)
    parser.add_argument("--output", type=Path)
    parser.add_argument("--full-metadata", type=Path, help="Cache exact records, or reuse a previous cache")
    args = parser.parse_args()
    if args.full_metadata:
        if not args.language:
            parser.error("--full-metadata requires --language")
        if args.full_metadata.exists():
            records = json.loads(args.full_metadata.read_bytes())
        else:
            records = list(category_recordings(VOCABULARY[args.language][0]))
            args.full_metadata.write_text(json.dumps(records, ensure_ascii=False), encoding="utf-8")
        terms = {row[0] for row in records}
        words = VOCABULARY[args.language][1]
        print(f"{args.language}: {len(terms)} distinct terms, {len(records)} licensed recordings, "
              f"{sum(word in terms for word in words)}/{len(words)} common terms", flush=True)
    else:
        records = []
        for language, (category, words) in VOCABULARY.items():
            with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
                matches = list(pool.map(lambda word: candidates(category, word), words))
            if language == args.language:
                records = [(word, *rows[0]) for word, rows in matches if rows]
            print(f"{language}: {sum(bool(rows) for _, rows in matches)}/{len(words)} terms, "
                  f"{sum(len(rows) for _, rows in matches)} eligible recordings", flush=True)
    if args.output:
        if not args.language or not args.full_metadata or args.revision < 1:
            parser.error("Building a distributable pack requires a language, a complete catalog and a positive revision")
        if args.output.exists():
            parser.error("--output must be a new file")
        stage = args.output.with_suffix(".building.db")
        stage.unlink(missing_ok=True)
        build(stage, args.language, args.revision, records, args.output.parent / "opus-cache")
        stage.replace(args.output)
        Path(str(stage) + ".NOTICE.txt").replace(Path(str(args.output) + ".NOTICE.txt"))



if __name__ == "__main__":
    main()
