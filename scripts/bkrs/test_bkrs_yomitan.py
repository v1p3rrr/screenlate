import json
import tempfile
import unittest
import zipfile
from pathlib import Path

import bkrs_yomitan as converter


def write_input_zip(path: Path, revision: str, rows: list):
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("index.json", json.dumps({"title": "大БКРС", "format": 3, "revision": revision}))
        z.writestr("term_bank_1.json", json.dumps(rows, ensure_ascii=False))


class BkrsConverterTest(unittest.TestCase):

    def setUp(self):
        self.folder = Path(tempfile.mkdtemp())

    def test_derive_revision_extracts_date(self):
        self.assertEqual(converter.derive_revision("dabkrs_261201.gz"), "2026-12-01-dabkrs_261201")
        self.assertEqual(converter.derive_revision("custom-rev"), "custom-rev")

    def test_clean_reading_strips_dsl_tags_underscores_and_dangling_commas(self):
        self.assertEqual(converter.clean_reading("luòzhā,"), "luòzhā")
        self.assertEqual(converter.clean_reading("_ _"), "")
        self.assertEqual(converter.clean_reading("_"), "")
        self.assertEqual(
            converter.clean_reading("shàn, dàn, [c][i]в[/i] [i]сочет. также[/c] [c][/i][/c]chán, tǎn"),
            "shàn, dàn, в сочет. также chán, tǎn",
        )
        self.assertEqual(converter.clean_reading("hǎo, hào"), "hǎo, hào")

    def test_clean_glossary_removes_stray_dsl_tags_without_touching_russian_brackets(self):
        cleaned = converter.clean_glossary([
            "груз с души свалился[m5]чувствовать себя свободно [c darkblue][см. тж. 宽心][/c]",
        ])
        self.assertEqual(
            cleaned,
            ["груз с души свалился\nчувствовать себя свободно [см. тж. 宽心]"],
        )

    def test_convert_archives_merges_simpl_and_trad_and_deduplicates_exact_rows(self):
        simpl = self.folder / "simpl.zip"
        trad = self.folder / "trad.zip"
        out = self.folder / "out.zip"
        write_input_zip(simpl, "dabkrs_261201.gz", [
            ["图书馆", "túshūguǎn", "", "", 0, ["библиотека"], 1, ""],
            ["甲氧沙林", "_ _", "", "", 0, ["метоксален"], 2, ""],
        ])
        write_input_zip(trad, "dabkrs_261201.gz", [
            ["圖書館", "túshūguǎn", "", "", 0, ["библиотека"], 1, ""],
            # Exact duplicate of Simplified row should be skipped.
            ["图书馆", "túshūguǎn", "", "", 0, ["библиотека"], 2, ""],
        ])
        converter.main([str(simpl), str(out), "--traditional", str(trad)])
        with zipfile.ZipFile(out) as z:
            idx = json.loads(z.read("index.json").decode("utf-8"))
            self.assertEqual(idx["title"], "BKRS zh-ru")
            self.assertEqual(idx["revision"], "2026-12-01-dabkrs_261201")
            self.assertEqual(idx["sourceLanguage"], "zh")
            self.assertEqual(idx["targetLanguage"], "ru")
            self.assertIn("Oshanin", idx["attribution"])
            rows = json.loads(z.read("term_bank_1.json").decode("utf-8"))
            self.assertEqual([r[0] for r in rows], ["图书馆", "甲氧沙林", "圖書館"])
            self.assertEqual(rows[1][1], "")
            self.assertEqual([r[6] for r in rows], [1, 2, 3])


if __name__ == "__main__":
    unittest.main()
