import json
import tempfile
import unittest
import zipfile
from pathlib import Path

import zaliznyak_yomitan as converter


class ZaliznyakConverterTest(unittest.TestCase):

    def setUp(self):
        self.folder = Path(tempfile.mkdtemp())

    def test_parses_homonyms_secondary_stress_and_aspect_markers(self):
        lines = [
            "1/ба\u0301ба жо 1a (_женщина_)",
            "2-3/ба\u0301ба ж 1a (_кулич; молот_)",
            "бо\u0300й-ба\u0301ба жо 1a",
            "завезти\u0301 св 7b/b⑨, ё ◑завози\u0301ть",
            "а (_без удар._) союз",
        ]
        rows = converter.convert_lines(lines)
        by_word = {}
        for word, kind, payload in rows:
            self.assertEqual(kind, "freq")
            self.assertEqual(payload["value"], 0)
            by_word.setdefault(word, []).append(payload["displayValue"])

        self.assertEqual(by_word["баба"], ["ба\u0301ба · жо 1a", "ба\u0301ба · ж 1a"])
        self.assertEqual(by_word["бой-баба"], ["бо\u0300й-ба\u0301ба · жо 1a"])
        self.assertEqual(by_word["завезти"], ["завезти\u0301 · св 7b/b"])
        self.assertEqual(by_word["а"], ["союз"])

    def test_index_is_occurrence_based_and_zip_is_deterministic(self):
        src_zip = self.folder / "zalizniak.zip"
        with zipfile.ZipFile(src_zip, "w") as z:
            z.writestr("dictionary/А.txt", "за\u0301мок м 1a\nзамо\u0301к м 3*a\n")
        files = converter.convert(src_zip)
        index = files["index.json"]
        self.assertEqual(index["title"], "Zaliznyak (gramdict)")
        self.assertEqual(index["frequencyMode"], "occurrence-based")
        self.assertEqual(index["sourceLanguage"], "ru")
        self.assertIn("CC BY-NC 4.0", index["attribution"])

        a, b = self.folder / "a.zip", self.folder / "b.zip"
        converter.write_zip(files, a)
        converter.write_zip(files, b)
        self.assertEqual(a.read_bytes(), b.read_bytes())

        empty_zip = self.folder / "empty.zip"
        with zipfile.ZipFile(empty_zip, "w") as z:
            z.writestr("README.md", "nothing\n")
        with self.assertRaises(ValueError):
            converter.convert(empty_zip)


if __name__ == "__main__":
    unittest.main()
