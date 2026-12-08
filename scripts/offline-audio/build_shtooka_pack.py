#!/usr/bin/env python3
"""Build a mobile pronunciation pack from a licensed Shtooka FLAC archive."""
import argparse
import io
import sqlite3
import struct
import tarfile
import unicodedata
from contextlib import closing
from pathlib import Path

import numpy as np
import soundfile as sf

LICENSE = "https://creativecommons.org/licenses/by/2.0/fr/"
COLLECTIONS = {
    "rus-balm-voc": ("ru", "rus", "Streit Gulnara, Streit Eric, Nicolas Vion", (
        "привет", "спасибо", "да", "нет", "вода", "хлеб", "дом", "книга", "кот", "собака",
        "день", "ночь", "читать", "писать", "есть", "пить", "идти", "приходить", "видеть",
        "знать", "большой", "маленький", "здесь", "завтра",
    )),
    "fra-balm-voc": ("fr", "fra", "Nicolas Vion", (
        "bonjour", "merci", "oui", "non", "eau", "pain", "maison", "livre", "chat", "chien",
        "jour", "nuit", "lire", "écrire", "manger", "boire", "aller", "venir", "voir", "savoir",
        "grand", "petit", "ici", "demain",
    )),
}
SOURCE = "https://fsi-languages.yojik.eu/audiocollections/"
CHANGES = "Converted from FLAC to mono Ogg Opus and indexed by recorded text"


def comments(audio):
    stream = io.BytesIO(audio)
    if stream.read(4) != b"fLaC":
        raise ValueError("Invalid FLAC stream")
    while len(header := stream.read(4)) == 4:
        size = int.from_bytes(header[1:], "big")
        metadata = stream.read(size)
        if len(metadata) != size:
            raise ValueError("Truncated FLAC metadata")
        if header[0] & 127 == 4:
            block = io.BytesIO(metadata)

            def integer():
                return struct.unpack("<I", block.read(4))[0]

            def text():
                count = integer()
                value = block.read(count)
                if len(value) != count:
                    raise ValueError("Truncated FLAC comment")
                return value.decode("utf-8").strip()

            text()  # vendor tag
            return dict(text().split("=", 1) for _ in range(integer()))
        if header[0] & 128:
            break
    raise ValueError("FLAC has no comments")


def encode(audio):
    samples, frequency = sf.read(io.BytesIO(audio), dtype="float32", always_2d=True)
    if frequency <= 0 or not len(samples):
        raise ValueError("Empty FLAC")
    samples = samples.mean(axis=1)
    target_frequency = 24000
    if frequency != target_frequency:
        count = round(len(samples) * target_frequency / frequency)
        samples = np.interp(np.arange(count) * frequency / target_frequency, np.arange(len(samples)), samples)
    result = io.BytesIO()
    sf.write(result, samples, target_frequency, format="OGG", subtype="OPUS", compression_level=0.85)
    audio = result.getvalue()
    if not audio.startswith(b"OggS") or len(audio) > 1_048_576:
        raise ValueError("Unsupported Opus clip")
    return audio


def build(archive, output, collection, revision):
    language, tag, authors, _ = COLLECTIONS[collection]
    source_url = f"{SOURCE}fr/audiocollections.fr.html#{collection}"
    recordings = 0
    stage = output.with_suffix(".building.db")
    stage.unlink(missing_ok=True)
    with closing(sqlite3.connect(stage)) as db, db, tarfile.open(archive, "r|xz") as tar:
        db.executescript("""
            CREATE TABLE entries(id INTEGER PRIMARY KEY, expression TEXT NOT NULL, reading TEXT, source TEXT NOT NULL,
                speaker TEXT, display TEXT, file TEXT NOT NULL);
            CREATE TABLE android(id INTEGER PRIMARY KEY, file TEXT NOT NULL, source TEXT NOT NULL, data BLOB NOT NULL);
            CREATE TABLE attribution(file TEXT PRIMARY KEY, author TEXT NOT NULL, title TEXT NOT NULL,
                url TEXT NOT NULL, license TEXT NOT NULL, changes TEXT NOT NULL);
            CREATE TABLE pack(language TEXT NOT NULL, revision INTEGER NOT NULL);
        """)
        db.execute("INSERT INTO pack VALUES (?, ?)", (language, revision))
        for member in tar:
            if not member.isfile() or not member.name.lower().endswith(".flac"):
                continue
            if not 0 < member.size <= 2_000_000:
                raise ValueError(f"Unexpected clip size in {member.name}")
            with tar.extractfile(member) as source:
                raw = source.read()
            metadata = comments(raw)
            term = unicodedata.normalize("NFC", metadata.get("SWAC_TEXT", "").strip())
            if not term or metadata.get("SWAC_LANG") != tag or metadata.get("LICENSE") != "Creative Commons BY":
                raise ValueError(f"Missing term, language or confirmed license in {member.name}")
            recordings += 1
            clip_id = f"{recordings:06}.opus"
            speaker = metadata.get("SWAC_SPEAK_NAME", "").strip()
            db.execute("INSERT INTO android(file, source, data) VALUES (?, 'Shtooka', ?)", (clip_id, encode(raw)))
            for expression in dict.fromkeys((term, term.lower())):
                db.execute(
                    "INSERT INTO entries(expression, source, speaker, file) VALUES (?, 'Shtooka', ?, ?)",
                    (expression, speaker, clip_id),
                )
            db.execute(
                "INSERT INTO attribution VALUES (?, ?, ?, ?, ?, ?)",
                (clip_id, authors, term, source_url, LICENSE, CHANGES),
            )
            if recordings % 1000 == 0:
                print(f"{recordings} recordings", flush=True)
        if not recordings:
            raise ValueError("No compatible recordings")
        db.executescript("""
            CREATE INDEX terms ON entries(expression, reading);
            CREATE UNIQUE INDEX media ON android(file, source);
        """)
    verify_and_publish(stage, output, collection)


def verify_and_publish(stage, output, collection):
    language, _, authors, sample = COLLECTIONS[collection]
    source_url = f"{SOURCE}fr/audiocollections.fr.html#{collection}"
    download_url = f"{SOURCE}archives/{collection}_flac.tar.xz"
    license_url = f"{SOURCE}detailled/{collection}/readme.txt"
    with closing(sqlite3.connect(stage)) as db:
        if db.execute("PRAGMA quick_check").fetchone() != ("ok",):
            raise ValueError("Invalid collection database")
        recordings = db.execute("SELECT COUNT(*) FROM android").fetchone()[0]
        if recordings != db.execute("SELECT COUNT(*) FROM attribution WHERE license = ?", (LICENSE,)).fetchone()[0]:
            raise ValueError("Incomplete recording attribution")
        terms = {term for (term,) in db.execute("SELECT DISTINCT title FROM attribution")}
        lookup = {term.lower() for term in terms}
    stage.replace(output)
    Path(f"{output}.NOTICE.txt").write_text(
        f"Shtooka Project - {collection}\n\nAuthors: {authors}\nSource: {source_url}\n"
        f"Original recordings: {download_url}\nOriginal notice: {license_url}\nLicense: {LICENSE}\n"
        f"Changes: {CHANGES}\nRecordings: {recordings}\n"
        "The pack's attribution table identifies the work and rights for each recording.\n",
        encoding="utf-8",
    )
    covered = sum(word in lookup for word in sample)
    print(f"{recordings} recordings, {len(terms)} distinct terms, {covered}/{len(sample)} sample terms, "
          f"{output.stat().st_size} bytes", flush=True)

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("collection", choices=COLLECTIONS)
    parser.add_argument("archive", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--revision", type=int, default=1)
    args = parser.parse_args()
    if args.revision < 1 or args.output.exists():
        parser.error("Use a positive revision and a new output file")
    build(args.archive, args.output, args.collection, args.revision)


if __name__ == "__main__":
    main()
