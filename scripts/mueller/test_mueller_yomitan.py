import json
import tarfile
import tempfile
import unittest
import zipfile
from pathlib import Path

import mueller_yomitan as converter


class MuellerConverterTest(unittest.TestCase):

    def setUp(self):
        self.folder = Path(tempfile.mkdtemp())

    def test_restores_russian_stress_while_preserving_all_caps_acronyms(self):
        self.assertEqual(converter.restore_russian_stress("авторУчка в США и ООН"), "автору\u0301чка в США и ООН")
        self.assertEqual(converter.restore_russian_stress("лАвка, подчЁркиванием"), "ла\u0301вка, подчёркиванием")
        self.assertEqual(converter.restore_russian_stress("АкадЕмия, АхиллЕс, АвадОн"), "Акаде\u0301мия, Ахилле\u0301с, Авадо\u0301н")
        self.assertEqual(converter.restore_russian_stress("озЁра и платЁжеспосОбность"), "озёра и платёжеспосо\u0301бность")
        self.assertEqual(converter.restore_russian_stress("с дОбрым Утром, Осень и Озеро"), "с до\u0301брым у\u0301тром, о\u0301сень и о\u0301зеро")
        self.assertEqual(converter.restore_russian_stress("_библ. Авель"), "_библ. А\u0301вель")

    def test_preserves_proper_nouns_in_unaccented_parenthetical_remarks(self):
        self.assertEqual(converter.restore_russian_stress("(в Англии)"), "(в Англии)")
        self.assertEqual(converter.restore_russian_stress("(в Сев. Америке)"), "(в Сев. Америке)")
        self.assertEqual(
            converter.restore_russian_stress("(чума в Европе в 1348 - 49 гг.)"),
            "(чума в Европе в 1348 - 49 гг.)",
        )
        self.assertEqual(
            converter.restore_russian_stress("(Верхнее, Гурон, Мичиган, Эри и Онтарио)"),
            "(Верхнее, Гурон, Мичиган, Эри и Онтарио)",
        )
        self.assertEqual(
            converter.restore_russian_stress("поЕздка в Англию, Южная Америка"),
            "пое\u0301здка в Англию, Южная Америка",
        )
        self.assertEqual(
            converter.restore_russian_stress("(обыкн. Это случАется) и Озеро и Это"),
            "(обыкн. э\u0301то случа\u0301ется) и о\u0301зеро и э\u0301то",
        )

    def test_converts_ipa_and_extracts_pos_tags_and_senses(self):
        sample = [
            " (C) V.K.Mueller preamble",
            "_n.  существительное",
            "букв.  буквально",
            "abandon  [╚хbQnd╚n] 1. _v. 1> покидАть 2> _refl. предавАться 2. _n. _книж. развЯзность",
            "shop  [S█p] 1. _n. лАвка 2. _v. 1> дЕлать покУпки (обыкн. go shop ping)",
        ]
        # `fix-shopping` patch runs during iter_lines; test both raw parse and iter_lines patching.
        terms = converter.convert_lines(sample)
        self.assertEqual(len(terms), 2)
        abandon = terms[0]
        self.assertEqual(abandon[0], "abandon")
        self.assertEqual(abandon[2], "n v")
        self.assertEqual(abandon[3], "n v")
        rendered = json.dumps(abandon[5], ensure_ascii=False)
        self.assertIn("[əˈbændən]", rendered)
        self.assertIn("покида\u0301ть", rendered)
        self.assertIn("книж.", rendered)
        self.assertNotIn("_n.", rendered)

        pitcher = "pitcher  _I [хpItS╚] _n. кувшИн; а> дЕти лЮбят подслУшивать; б> стЕны имЕют Уши"
        pitcher_terms = converter.convert_lines([pitcher])
        pitcher_json = json.dumps(pitcher_terms[0][5], ensure_ascii=False)
        self.assertIn("а) де\u0301ти", pitcher_json)
        self.assertIn("б) сте\u0301ны имЕют у\u0301ши".replace("имЕют", "име\u0301ют"), pitcher_json)
        self.assertNotIn("б>", pitcher_json)

    def test_tar_reader_applies_shopping_patch_and_builds_deterministic_zip(self):
        koi_path = self.folder / "Mueller7accentGPL.koi"
        koi_path.write_text(
            "shop  [S█p] _v. дЕлать покУпки (обыкн. go shop ping)\n",
            encoding="koi8-r",
        )
        tgz = self.folder / "mueller.tar.gz"
        with tarfile.open(tgz, "w:gz") as t:
            t.add(koi_path, arcname="Mueller7accentGPL.koi")

        files = converter.convert(tgz)
        rendered = json.dumps(files["term_bank_1.json"], ensure_ascii=False)
        self.assertIn("go shopping", rendered)
        self.assertIn("[ʃɔp]", rendered)
        self.assertEqual(files["index.json"]["sourceLanguage"], "en")
        self.assertEqual(files["index.json"]["targetLanguage"], "ru")
        self.assertIn("GPL-2.0-or-later", files["index.json"]["attribution"])

        a, b = self.folder / "a.zip", self.folder / "b.zip"
        converter.write_zip(files, a)
        converter.write_zip(files, b)
        self.assertEqual(a.read_bytes(), b.read_bytes())


if __name__ == "__main__":
    unittest.main()
