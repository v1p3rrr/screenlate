import json
import tempfile
import unittest
import zipfile
from pathlib import Path

import monier_williams_yomitan as converter


SAMPLE = """<L>2<pc>1,1<k1>akAra<k2>a—kAra<e>3
<s>a—kAra</s> ¦ <lex>m.</lex> the letter or sound <s>a</s>.<info lex="m"/>
<LEND>
<L>71<pc>1,2<k1>aMSumatI<k2>aMSu—ma/tI<e>3B
<s>aMSu—ma/tI</s> ¦ <lex>f.</lex> <ab>N.</ab> of a river (<s1>Yamunā</s1>?), <ls>RV. viii, 96, 13</ls><info lex="f"/>
<LEND>
<L>1979.1<pc>9,3<k1>ajamI|a<k2>aja—mI|a<e>3
<s>aja—mI|a</s> ¦ <lex>m.</lex> Vedic variant.<info lex="m"/>
<LEND>
<L>21<pc>1,1<k1>aMSakalpanA<k2>aMSa—kalpanA<e>3
<s>aMSa—kalpanA</s>, <lex>f.</lex> ¦ allotment of a portion.
<LEND>
<L>22<pc>1,1<k1>aMSaprakalpanA<k2>aMSa—prakalpanA<e>3
{{Lbody=21}}
<LEND>
<L>9001<pc>5,1<k1>iLA<k2>iLA<e>1
<s>iLA</s> ¦ <lex>f.</lex> sacred speech.<info lex="f"/>
<LEND>
<L>9002<pc>5,2<k1>aMsaDrI<k2>aMsa—DrI/<e>3
<s>aMsa—DrI/</s> ¦ <lex>f.</lex> cooking vessel <chg type="chg" n="1" src="mw"><old><ls>AV.</ls></old><new>applied to the Vedi, <ls>AV.</ls></new></chg> <chg type="del" n="1" src="mw"><old><bot>Deleted Plant</bot></old></chg><br/>second line.<info lex="f"/>
<LEND>
"""


class MonierWilliamsConverterTest(unittest.TestCase):

    def setUp(self):
        self.folder = Path(tempfile.mkdtemp())

    def test_slp1_transliteration_to_devanagari_and_iast(self):
        self.assertEqual(converter.slp1_to_devanagari("saMskfta"), "संस्कृत")
        self.assertEqual(converter.slp1_to_devanagari("aMSumatI"), "अंशुमती")
        self.assertEqual(converter.slp1_to_devanagari("ajamI|a"), "अजमीळ")
        self.assertEqual(converter.slp1_to_devanagari("pragfhya"), "प्रगृह्य")
        self.assertEqual(converter.slp1_to_iast("ajamI|a"), "ajamīḻa")
        self.assertEqual(converter.slp1_to_devanagari("iLA"), "इळा")
        self.assertEqual(converter.slp1_to_iast("iLA"), "iḻā")
        self.assertEqual(converter.slp1_to_iast("kxp"), "kḷp")

    def test_resolves_lbody_cleans_markup_and_builds_deterministic_zip(self):
        src = self.folder / "mw.txt"
        src.write_text(SAMPLE, encoding="utf-8")
        files = converter.convert(src)
        rows = {row[0]: row for row in files["term_bank_1.json"]}

        self.assertIn("अकार", rows)
        self.assertEqual(rows["अकार"][2:4], ["masc", "n"])
        self.assertIn("अंशकल्पना", rows)
        self.assertIn("अंशप्रकल्पना", rows)
        self.assertEqual(
            json.dumps(rows["अंशप्रकल्पना"][5], ensure_ascii=False),
            json.dumps(rows["अंशकल्पना"][5], ensure_ascii=False).replace("aṃśakalpanā", "aṃśaprakalpanā"),
        )
        self.assertIn("अजमीळ", rows)
        self.assertIn("इळा", rows)
        self.assertEqual(rows["इळा"][5][0]["content"][0]["content"], "iḻā")
        amsadhri_json = json.dumps(rows["अंसध्री"][5], ensure_ascii=False)
        self.assertIn("applied to the Vedi", amsadhri_json)
        self.assertNotIn("Deleted Plant", amsadhri_json)
        self.assertNotIn("</chg>", amsadhri_json)
        self.assertNotIn("<br", amsadhri_json)
        self.assertIn("vessel applied", amsadhri_json)
        self.assertNotIn("<lex>", json.dumps(rows["अंशुमती"][5], ensure_ascii=False))
        self.assertIn("Yamunā", json.dumps(rows["अंशुमती"][5], ensure_ascii=False))

        self.assertEqual((files["index.json"]["sourceLanguage"], files["index.json"]["targetLanguage"]), ("sa", "en"))
        self.assertIn("CC BY-NC-SA 3.0", files["index.json"]["attribution"])

        a, b = self.folder / "a.zip", self.folder / "b.zip"
        converter.write_zip(files, a)
        converter.write_zip(files, b)
        self.assertEqual(a.read_bytes(), b.read_bytes())


if __name__ == "__main__":
    unittest.main()
