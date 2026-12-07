import json
import tempfile
import unittest
import zipfile
from pathlib import Path

import bin_yomitan as converter


class BinConverterTest(unittest.TestCase):

    def setUp(self):
        self.folder = Path(tempfile.mkdtemp())

    def test_map_tag_translates_cases_numbers_article_and_verb_features(self):
        self.assertEqual(converter.map_tag("ÞGFETgr2"), ("dative", "singular", "definite"))
        self.assertEqual(converter.map_tag("GM-FH-ÞT-3P-ET"), ("active", "indicative", "past", "third-person", "singular"))
        self.assertEqual(converter.map_tag("LHÞT-SB-KVK-EFFT3"), ("past", "participle", "strong", "feminine", "genitive", "plural"))
        self.assertEqual(converter.map_tag("FSB-KK-NFET"), ("positive", "strong", "masculine", "nominative", "singular"))

    def test_convert_deduplicates_form_lemma_rules_skips_identity_and_filters_by_lemmas(self):
        csv_path = self.folder / "Storasnid_beygm.csv"
        csv_path.write_text(
            "\n".join([
                "hönd;1;kvk;hönd;NFET;1;;",
                "hönd;1;kvk;handar;EFET;1;;",
                "hönd;1;kvk;handar;EFET2;1;;",
                "brjála;2;so;brjálaðist;MM-FH-ÞT-2P-ET;1;;",
                "sjaldgæfur;3;lo;sjaldgæfar;FSB-KVK-NFFT;1;;",
            ]) + "\n",
            encoding="utf-8",
        )
        lemma_zip = self.folder / "wty-is-en.zip"
        with zipfile.ZipFile(lemma_zip, "w") as z:
            z.writestr("term_bank_1.json", json.dumps([["hönd", "", "n", "", 0, ["hand"], 0, ""], ["brjála", "", "v", "", 0, ["drive mad"], 0, ""]]))

        files = converter.convert(csv_path, [lemma_zip])
        rows = {row[0]: row for row in files["term_bank_1.json"]}
        self.assertNotIn("hönd", rows)
        self.assertNotIn("sjaldgæfar", rows)
        self.assertEqual(rows["handar"][2:4], ["non-lemma", "n"])
        self.assertEqual(rows["handar"][5], [["hönd", ["genitive", "singular"]]])
        self.assertEqual(rows["brjálaðist"][2:4], ["non-lemma", "v"])
        self.assertEqual(rows["brjálaðist"][5], [["brjála", ["mediopassive", "indicative", "past", "second-person", "singular"]]])

    def test_zip_archive_is_deterministic_and_valid(self):
        zip_in = self.folder / "dmii.zip"
        with zipfile.ZipFile(zip_in, "w") as z:
            z.writestr("DMII-comprensive-21.10/Storasnid_beygm.csv", "\ufeffskjöldur;5712;kk;skildi;ÞFFT;1;;\n")
        files = converter.convert(zip_in)
        a, b = self.folder / "a.zip", self.folder / "b.zip"
        converter.write_zip(files, a)
        converter.write_zip(files, b)
        self.assertEqual(a.read_bytes(), b.read_bytes())
        with zipfile.ZipFile(a) as archive:
            index = json.loads(archive.read("index.json"))
            self.assertEqual(index["title"], "BÍN is")
            self.assertEqual(index["sourceLanguage"], "is")
            self.assertIn("CC BY-SA 4.0", index["attribution"])


if __name__ == "__main__":
    unittest.main()
