import hashlib
import json
import tempfile
import unittest
import urllib.parse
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
            self.assertIn("[data-sc-bkrs=\"ex\"]", z.read("styles.css").decode("utf-8"))
            rows = json.loads(z.read("term_bank_1.json").decode("utf-8"))
            self.assertEqual([r[0] for r in rows], ["图书馆", "甲氧沙林", "圖書館"])
            self.assertEqual(rows[1][1], "")
            self.assertEqual([r[6] for r in rows], [1, 2, 3])

    def test_format_glossary_text_keeps_plain_oneliner_and_structures_rich_entries(self):
        self.assertEqual(converter.format_glossary_text("библиотека"), "библиотека")

        entry = converter.format_glossary_text(
            "I прил. /наречие\n"
            "1) hǎo хороший; приятный\n"
            "好朋友 хороший друг\n"
            "а) подзначение\n"
            "-----доп. статья\n"
            "см. также 好好"
        )
        self.assertEqual(entry["type"], "structured-content")
        blocks = entry["content"]["content"]
        self.assertEqual(blocks[0]["data"], {"bkrs": "sec"})
        self.assertEqual(blocks[1]["data"], {"bkrs": "sense"})
        self.assertEqual(blocks[1]["content"][2], {"tag": "span", "data": {"bkrs": "pin"}, "content": "hǎo"})
        self.assertEqual(blocks[1]["content"][4]["data"], {"content": "glossary"})
        self.assertEqual(blocks[2]["data"], {"bkrs": "ex"})
        self.assertEqual(blocks[2]["content"][0]["content"], "好朋友")
        self.assertEqual(blocks[2]["content"][2]["content"], "хороший друг")
        self.assertEqual(blocks[3]["data"], {"bkrs": "sub"})
        self.assertEqual(blocks[4]["data"], {"bkrs": "sep"})
        self.assertEqual(blocks[5]["data"], {"bkrs": "line"})
        self.assertIn({"tag": "a", "data": {"bkrs": "ref"}, "href": f"?query={urllib.parse.quote('好好', safe='')}", "content": "好好"}, blocks[5]["content"])

    def test_split_example_handles_no_space_and_parenthetical_cyrillic_inside_cjk(self):
        self.assertEqual(
            converter.split_example_line("只有那么一点儿，够用吗？так мало... хватит?"),
            ("只有那么一点儿，够用吗？", "так мало... хватит?"),
        )
        self.assertEqual(
            converter.split_example_line("三豕(вм. 己亥)涉河 три свиньи переправились через Хуанхэ"),
            ("三豕(вм. 己亥)涉河", "три свиньи переправились через Хуанхэ"),
        )
        self.assertEqual(converter.split_example_line('说 "好" сказать «хорошо»'), ('说 "好"', "сказать «хорошо»"))
        self.assertEqual(converter.split_example_line("甲 — 乙 А и Б"), ("甲 — 乙", "А и Б"))
        self.assertEqual(
            converter.split_example_line("好朋友(букв. хороший друг) близкий друг"),
            ("好朋友", "(букв. хороший друг) близкий друг"),
        )
        self.assertEqual(
            converter.split_example_line("三豕(вм. 己亥)涉河(уст.) перевод"),
            ("三豕(вм. 己亥)涉河", "(уст.) перевод"),
        )
        self.assertEqual(
            converter.split_example_line("只有那么一点儿？(разг.) так мало?"),
            ("只有那么一点儿？", "(разг.) так мало?"),
        )
        self.assertEqual(converter.split_example_line("去吧！— иди же!"), ("去吧！", "— иди же!"))
        self.assertEqual(converter.split_example_line("“好好” «хорошо-хорошо»"), ("“好好”", "«хорошо-хорошо»"))
        self.assertEqual(converter.split_example_line("～一下 сделать разок"), ("～一下", "сделать разок"))
        self.assertEqual(converter.split_example_line("〇 год нулевой"), ("〇", "год нулевой"))
        self.assertIsNone(converter.split_example_line("库克群岛"))
        # Many parenthetical groups without a Russian translation must finish linearly (no catastrophic backtracking).
        self.assertIsNone(converter.split_example_line("汉" + "(a)汉" * 30 + " end"))
        self.assertEqual(
            converter.split_example_line("三豕(вм. 己亥)涉(уст.)河 перевод"),
            ("三豕(вм. 己亥)涉(уст.)河", "перевод"),
        )

    def test_split_leading_pinyin_rejects_non_pinyin_and_accepts_neutral_hyphens_and_tones(self):
        for sample in (
            "html язык разметки",
            "x неизвестная величина",
            "a, b, c буквы",
            "de facto фактически",
            "vs",
            "Kawasaki бренд",
            "München Мюнхен",
            "über над",
        ):
            self.assertEqual(converter.split_leading_pinyin(sample), (None, sample), msg=sample)

        self.assertEqual(converter.split_leading_pinyin("-de частица"), ("-de", "частица"))
        self.assertEqual(converter.split_leading_pinyin("-ba, -ma частицы"), ("-ba, -ma", "частицы"))
        self.assertEqual(converter.split_leading_pinyin("de, di, dei частицы"), ("de, di, dei", "частицы"))
        self.assertEqual(converter.split_leading_pinyin("lü зелёный"), ("lü", "зелёный"))
        self.assertEqual(converter.split_leading_pinyin("nü женщина"), ("nü", "женщина"))
        self.assertEqual(converter.split_leading_pinyin("Běijīng Пекин"), ("Běijīng", "Пекин"))
        self.assertEqual(converter.split_leading_pinyin("píng'ān спокойный"), ("píng'ān", "спокойный"))
        self.assertEqual(converter.split_leading_pinyin("hǎo хороший"), ("hǎo", "хороший"))

    def test_format_glossary_text_handles_indented_sub_false_roman_oneliner_and_refs(self):
        indented_sub = converter.format_glossary_text("1) значение\n  а) подзначение")
        self.assertEqual([b["data"] for b in indented_sub["content"]["content"]], [{"bkrs": "sense"}, {"bkrs": "sub"}])

        indented_dot = converter.format_glossary_text("1. первое\n  2. второе")
        self.assertEqual([b["data"] for b in indented_dot["content"]["content"]], [{"bkrs": "sense"}, {"bkrs": "sense"}])

        false_roman = converter.format_glossary_text("1) первое\nX съезд КПК")
        self.assertEqual(false_roman["content"]["content"][1]["data"], {"bkrs": "line"})

        false_roman_i = converter.format_glossary_text("I мировая война\n1) событие")
        self.assertEqual(false_roman_i["content"]["content"][0]["data"], {"bkrs": "line"})

        self.assertEqual(converter.format_glossary_text("北京 Пекин"), "北京 Пекин")

        leading_hr = converter.format_glossary_text("-----\n1) смысл")
        self.assertEqual([b["data"] for b in leading_hr["content"]["content"]], [{"bkrs": "sense"}])

        ref_only = converter.format_glossary_text("См. 好好")
        self.assertEqual(ref_only["content"]["content"][0]["content"]["data"], {"content": "glossary"})

    def test_clean_reading_and_refs_and_styles_css_and_determinism(self):
        self.assertEqual(converter.clean_reading("_, túshūguǎn"), "túshūguǎn")
        self.assertEqual(converter.clean_reading("shàn, _, chán"), "shàn, chán")
        self.assertEqual(converter.clean_reading("_, _"), "")

        refs = converter.render_text_with_refs("См. 好好 и см. тж. 宽心, 放心")
        self.assertEqual(refs, [
            "См. ",
            {"tag": "a", "data": {"bkrs": "ref"}, "href": f"?query={urllib.parse.quote('好好', safe='')}", "content": "好好"},
            " и ",
            "см. тж. ",
            {"tag": "a", "data": {"bkrs": "ref"}, "href": f"?query={urllib.parse.quote('宽心', safe='')}", "content": "宽心"},
            ", ",
            {"tag": "a", "data": {"bkrs": "ref"}, "href": f"?query={urllib.parse.quote('放心', safe='')}", "content": "放心"},
        ])

        self.assertIn('a[data-sc-bkrs="ref"]', converter.BKRS_STYLES_CSS)
        self.assertNotIn(".gloss-sc-a", converter.BKRS_STYLES_CSS)
        self.assertNotIn("</style", converter.BKRS_STYLES_CSS.lower())
        self.assertNotIn("#666666", converter.BKRS_STYLES_CSS)

        simpl = self.folder / "det_simpl.zip"
        out1 = self.folder / "det_out1.zip"
        out2 = self.folder / "det_out2.zip"
        write_input_zip(simpl, "dabkrs_261201.gz", [
            ["好", "hǎo", "", "", 0, ["  I сущ.\n1) hǎo хорошо\n"], 1, ""],
            ["好", "hǎo", "", "", 0, ["I сущ.\n  1) hǎo хорошо"], 2, ""],
        ])
        converter.main([str(simpl), str(out1)])
        converter.main([str(simpl), str(out2)])
        self.assertEqual(
            hashlib.sha256(out1.read_bytes()).digest(),
            hashlib.sha256(out2.read_bytes()).digest(),
        )
        with zipfile.ZipFile(out1) as z:
            self.assertEqual(len(json.loads(z.read("term_bank_1.json").decode("utf-8"))), 1)


if __name__ == "__main__":
    unittest.main()
