from __future__ import annotations

import json
import os
import tempfile
import unittest
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from unittest.mock import patch

from dotenv import dotenv_values

from handbook import __main__ as handbook_cli
from handbook.build import Builder, digest, outline, parse_toc
from handbook.store import KnowledgeStore
from handbook.tables import compact, parse_table, split_units
from handbook.tools import HandbookTools, TOOL_DEFINITIONS

# 原始资料（Date/、PDF）不在仓库里。和后端一样先看环境变量、再看 .env 的 SOURCE_ROOT，都没有才用仓库的上一级目录。
_ROOT = Path(__file__).resolve().parents[1]
SOURCE_ROOT = Path(os.environ.get("SOURCE_ROOT") or dotenv_values(_ROOT / ".env").get("SOURCE_ROOT") or _ROOT.parent)


class TableTests(unittest.TestCase):
    def test_rowspan_colspan_and_entities(self):
        raw = '<table style="bad"><tr><td rowspan="2">物理</td><td colspan="2">成绩</td></tr><tr><td>&lt;60</td><td>0</td></tr></table>'
        table = parse_table(raw)
        self.assertEqual(table["rows"], [["物理", "成绩", "成绩"], ["物理", "<60", "0"]])
        self.assertNotIn("style", table["html"])
        self.assertIn('rowspan="2"', table["html"])
        self.assertEqual(table["cells"][0]["row"], 0)
        self.assertEqual(table["cells"][0]["rowspan"], 2)

    def test_latex_is_not_a_newline_escape(self):
        value = r"<table><tr><td>一级\n乙等</td><td>$x \neq y$</td></tr></table>"
        parsed = parse_table(value)
        self.assertEqual(parsed["rows"][0][0], "一级\n乙等")
        self.assertEqual(parsed["rows"][0][1], r"$x \neq y$")

    def test_invalid_span_is_rejected(self):
        for value in ("0", "-1", "1001", "bad"):
            with self.subTest(value=value), self.assertRaises(ValueError):
                parse_table(f'<table><tr><td rowspan="{value}">X</td></tr></table>')

    def test_nested_tables_rejected(self):
        with self.assertRaises(ValueError):
            parse_table("<table><tr><td><table></table></td></tr></table>")

    def test_table_and_paragraphs_are_atomic(self):
        text = "# 标题\n\n第一条 原文。\n\n<table><tr><td>甲\n\n乙</td></tr></table>\n\n备注：不适用于其他情形。"
        units = list(split_units(text))
        self.assertEqual([u[0] for u in units], ["text", "text", "table", "text"])
        self.assertIn("甲\n\n乙", units[2][1])
        for _, body, start, end in units:
            self.assertEqual(body, text[start:end])

    def test_unbalanced_markup_rejected_before_any_write(self):
        with self.assertRaises(ValueError):
            Builder(SOURCE_ROOT).units("<table><tr><td>政策</td></tr>", set(), {})

    def test_cleaning_keeps_formula_and_numeric_text(self):
        value = "# 第一条\n\n不得超过 1.8；例外如下。\n\n$$ 成绩 = \\sum 学分 $$\n\n课程学习类：数学建模、102"
        units = Builder(SOURCE_ROOT).units(value, set(), {})
        self.assertEqual(compact("".join(u["text"] for u in units)), compact(value))

    def test_nested_outline_does_not_cut_chapter_at_first_child(self):
        values = ["# 某规定", "第一章 总则", "第一条 申请条件", "一、基本条件", "条件原文。", "二、例外情况", "例外原文。", "第二条 材料", "第二章 其他", "第三条 说明"]
        result = outline([{"kind": "text", "text": text} for text in values])
        chapter = next(x for x in result if x["title"] == "第一章 总则")
        article = next(x for x in result if x["title"] == "第一条 申请条件")
        exception = next(x for x in result if x["title"] == "二、例外情况")
        self.assertEqual((chapter["start"], chapter["end"]), (1, 8))
        self.assertEqual((article["start"], article["end"]), (2, 7))
        self.assertEqual(exception["parent_id"], article["id"])
        self.assertEqual(exception["title_path"], ["第一章 总则", "第一条 申请条件", "二、例外情况"])


class HandbookCliTests(unittest.TestCase):
    def test_build_source_root_precedence(self):
        with tempfile.TemporaryDirectory() as temp, patch.object(handbook_cli, "ROOT", Path(temp)):
            root = Path(temp)
            (root / ".env").write_text("SOURCE_ROOT=dotenv-source\n", encoding="utf-8")
            for env, extra, expected in (
                ({"SOURCE_ROOT": "env-source"}, ["--source-root", "explicit-source"], Path("explicit-source")),
                ({"SOURCE_ROOT": "env-source"}, [], Path("env-source")),
                ({}, [], Path("dotenv-source")),
            ):
                with self.subTest(expected=expected), patch.dict(os.environ, env, clear=True), patch.object(
                    handbook_cli, "Builder"
                ) as builder, patch("sys.argv", ["handbook", "build", *extra]), redirect_stdout(StringIO()):
                    builder.return_value.prepare.return_value.write.return_value = {}
                    self.assertEqual(handbook_cli.main(), 0)
                    builder.assert_called_once_with(expected)
            (root / ".env").unlink()
            with patch.dict(os.environ, {}, clear=True):
                self.assertEqual(handbook_cli.default_source_root(), root.parent)


@unittest.skipUnless((SOURCE_ROOT / "Date").is_dir(), "Full OCR/PDF sources require SOURCE_ROOT")
class PreparedDataTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp = tempfile.TemporaryDirectory(prefix="handbook-tests-")
        cls.output = Path(cls.temp.name) / "knowledge"
        cls.builder = Builder(SOURCE_ROOT).prepare()
        cls.audit = cls.builder.write(cls.output)
        cls.store = KnowledgeStore(cls.output)

    @classmethod
    def tearDownClass(cls):
        cls.temp.cleanup()

    def test_counts_and_toc_boundaries(self):
        self.assertEqual(self.audit["counts"], {"sources": 4, "sections": 54, "tables": 99, "competitions": 456, "shuttle_departures": 38})
        self.assertEqual(self.store.sections["student_2026_09"]["title"], "中国矿业大学徐海学院转专业实施办法")
        self.assertEqual(self.store.sections["teacher_2026_17"]["title"], "中国矿业大学徐海学院国家奖学金、国家励志奖学金实施办法")
        self.assertFalse(self.audit["full_pdf_accuracy_verified"])

    def test_deterministic_rebuild(self):
        before = (self.output / "build_manifest.json").read_bytes()
        Builder(SOURCE_ROOT).prepare().write(self.output)
        self.assertEqual(before, (self.output / "build_manifest.json").read_bytes())

    def test_originals_unchanged(self):
        for name, expected in self.builder.inputs.items():
            with self.subTest(source=name):
                self.assertEqual(digest((SOURCE_ROOT / name).read_bytes()), expected)

    def test_md_json_disagreement_fails(self):
        builder = Builder(SOURCE_ROOT)
        original_read = builder.read

        def changed(name):
            value = original_read(name)
            return value + "\n未经核实的变更" if name.endswith(".md") else value

        with patch.object(builder, "read", side_effect=changed), self.assertRaisesRegex(ValueError, "mismatch"):
            builder.handbook("student_2026", "2026学生版", 24)

    def test_toc_wrapped_title_and_reordered_numbers(self):
        pages = [{}, {}, {"prunedResult": {"parsing_res_list": [{"block_label": "content", "block_content": "1 奖学金\n实施办法151\n2 其他办法 ..... 156"}]}}, {"prunedResult": {"parsing_res_list": []}}]
        toc = parse_toc(pages, 2)
        self.assertEqual(toc[0], {"number": 1, "title": "奖学金实施办法", "printed_start": 151})
        with self.assertRaises(ValueError):
            parse_toc(pages, 3)

    def test_merge_continuations_not_lost_or_double_counted(self):
        merged = [t for t in self.builder.tables if "cross_page" in t["location"]["page_mapping_status"]]
        self.assertEqual(len(merged), 8)
        score_table = next(t for t in merged if t["source_id"] == "student_2026" and t["location"]["pdf_pages_candidate"] == [57, 58])
        self.assertIn(["D(1.0)", "60~65", "及格（1.0）", "60", "", ""], score_table["rows"])
        self.assertIn("F(0)", [r[0] for r in score_table["rows"]])
        contest = next(r for r in self.builder.competitions if r["id"] == "teacher_2026:competition:29")
        self.assertEqual(contest["location"]["printed_pages_candidate"], ["110", "111"])

    def test_competition_versions_and_duplicate_names_retained(self):
        rows = self.builder.competitions
        records = [r for r in rows if r["source_id"] == "competitions_2024" and r["name"] == "全球校园人工智能算法精英大赛"]
        self.assertEqual({r["level"] for r in records}, {"一级乙等", "二级"})
        self.assertEqual(len({r["id"] for r in rows}), len(rows))
        self.assertEqual(sum(r["source_id"] == "student_2026" for r in rows), 160)

    def test_shuttle_directions_and_counts(self):
        early = [r for r in self.builder.shuttle if r["departure_time"] == "08:45"]
        late = [r for r in self.builder.shuttle if r["departure_time"] == "21:00"]
        self.assertEqual(len(early), 1)
        self.assertEqual((early[0]["origin"], early[0]["destination"], early[0]["vehicles"]), ("文昌", "大学路", 1))
        self.assertEqual((late[0]["origin"], late[0]["day_type"]), ("文昌", "weekend_or_holiday"))
        self.assertEqual(late[0]["direction_basis"], "inferred_from_nonempty_campus_column")
        self.assertEqual(sum(r["day_type"] == "weekday" for r in self.builder.shuttle), 21)

    def test_changed_shuttle_period_cannot_reuse_old_version_id(self):
        builder = Builder(SOURCE_ROOT)
        original_read = builder.read

        def changed(name):
            value = original_read(name)
            return value.replace("OCTOBER 7, 2026", "OCTOBER 8, 2026") if "班车" in name else value

        with patch.object(builder, "read", side_effect=changed), self.assertRaisesRegex(ValueError, "new version ID"):
            builder.standalone()

    def test_bad_shuttle_row_is_not_silently_skipped(self):
        table = {"rows": [["周一 - 周五", "文昌", "大学路"], ["O7:1O双向发车", "1", "1"]]}
        with self.assertRaisesRegex(ValueError, "shuttle data row"):
            Builder(SOURCE_ROOT).extract_shuttle(table)

    def test_shuttle_date_boundaries_and_unknown_handbook_validity(self):
        for day, expected in (("2026-09-06", "outside_document_date_range"), ("2026-09-07", "within_document_date_range"), ("2026-10-07", "within_document_date_range"), ("2026-10-08", "outside_document_date_range")):
            result = self.store.read_section("shuttle_20260907_schedule", as_of=day)
            self.assertEqual(result["source"]["date_status"], expected)
        self.assertEqual(self.store.read_section("student_2026_09")["source"]["date_status"], "not_established")

    def test_catalog_navigation_and_pagination(self):
        first = self.store.list_catalog(limit=10)
        second = self.store.list_catalog(offset=first["next_offset"], limit=10)
        self.assertFalse({s["id"] for s in first["items"]} & {s["id"] for s in second["items"]})
        result = self.store.list_catalog(source_id="student_2026", query="挂科会影响奖学金吗")
        ids = {s["id"] for s in result["items"]}
        self.assertTrue({"student_2026_07", "student_2026_16", "student_2026_17"} <= ids)
        self.assertTrue(result["navigation_only"])

    def test_read_cursor_reconstructs_every_block(self):
        for section_id in ("student_2026_07", "student_2026_14", "teacher_2026_15"):
            expected = self.store._load(self.store.sections[section_id]["path"])["blocks"]
            blocks, cursor = [], None
            for _ in range(1000):
                result = self.store.read_section(section_id, cursor=cursor, max_chars=400)
                blocks.extend(result["blocks"])
                next_cursor = result["next_cursor"]
                if next_cursor is None:
                    break
                self.assertGreater(next_cursor, cursor or 0)
                cursor = next_cursor
            else:
                self.fail("Reader did not terminate")
            self.assertEqual(blocks, expected)

    def test_large_table_is_not_truncated(self):
        document = self.store._load(self.store.sections["student_2026_14"]["path"])
        table = next(b for b in document["blocks"] if b["kind"] == "table" and len(b["text"]) > 400)
        result = self.store.read_section("student_2026_14", cursor=table["index"], max_chars=200)
        self.assertEqual(result["blocks"][0], table)
        self.assertTrue(result["exceeds_soft_limit"])
        self.assertTrue(result["blocks"][0]["text"].endswith("</table>"))

    def test_subsection_selection_and_resume(self):
        outline = self.store.list_catalog(section_id="student_2026_09")["items"]
        item = next(s for s in outline if "申请条件" in s["title"])
        result = self.store.read_section("student_2026_09", subsection_id=item["id"], max_chars=200)
        self.assertEqual(result["cursor"], item["start"])
        self.assertEqual(result["scope_end"], item["end"])
        self.assertFalse(result["section_complete"])
        with self.assertRaises(ValueError):
            self.store.read_section("student_2026_09", subsection_id=item["id"], cursor=0)

    def test_keyword_search_provides_readable_locations(self):
        result = self.store.search_text("蓝桥杯", source_id="student_2026")
        self.assertGreater(result["total"], 0)
        match = result["matches"][0]
        read = self.store.read_section(match["section_id"], cursor=match["cursor"], max_chars=200)
        self.assertEqual(read["blocks"][0]["id"], match["block_id"])
        self.assertTrue(result["navigation_only"])
        self.assertEqual(result["knowledge_revision"], read["knowledge_revision"])

    def test_regex_is_not_executed(self):
        self.assertEqual(self.store.search_text("(?s).*" )["total"], 0)

    def test_search_rejects_section_from_another_source(self):
        with self.assertRaisesRegex(ValueError, "Section does not belong to the requested source"):
            self.store.search_text("奖学金", source_id="competitions_2024", section_id="student_2026_09")

    def test_tool_call_does_not_treat_internal_key_error_as_missing_file(self):
        with patch.object(self.store, "list_catalog", side_effect=KeyError("missing internal field")):
            with self.assertRaises(KeyError):
                HandbookTools(self.store).call("list_catalog", {})
        with patch.object(self.store, "list_catalog", side_effect=FileNotFoundError):
            self.assertEqual(HandbookTools(self.store).call("list_catalog", {})["error"], "knowledge_unavailable")

    def test_allowlist_applies_to_all_tools_and_metadata(self):
        store = KnowledgeStore(self.output, allowed_source_ids=["student_2026"])
        catalog = store.list_catalog(limit=50)
        self.assertEqual({x["id"] for x in catalog["sources"]}, {"student_2026"})
        self.assertEqual({x["source_id"] for x in store.search_text("奖学金")["matches"]}, {"student_2026"})
        with self.assertRaises(ValueError):
            store.read_section("teacher_2026_17")
        with self.assertRaises(ValueError):
            store.list_catalog(source_id="teacher_2026")
        self.assertEqual(KnowledgeStore(self.output, allowed_source_ids=[]).list_catalog()["total"], 0)

    def test_invalid_arguments_and_path_traversal(self):
        tools = HandbookTools(self.store)
        for name, args in (("read_section", {"section_id": "../../Date/secret"}),
                           ("read_section", {"section_id": "student_2026_09", "max_chars": 0}),
                           ("read_section", {"section_id": "student_2026_09", "cursor": True}),
                           ("read_section", {"section_id": "student_2026_09", "cursor": 100000}),
                           ("search_text", {"query": " "}), ("search_text", {"query": "奖学金", "limit": 10000}),
                           ("list_catalog", {"offset": -1}), ("list_catalog", {"as_of": "not-a-date"}),
                           ("list_catalog", {"allowed_source_ids": ["teacher_2026"]})):
            with self.subTest(name=name, args=args):
                self.assertIn("error", tools.call(name, args))
        self.assertIn("error", tools.call("__getattribute__", {}))

    def test_checksum_detects_modified_output(self):
        with tempfile.TemporaryDirectory(prefix="handbook-edited-") as temp:
            output = Path(temp) / "knowledge"
            self.builder.write(output)
            path = output / self.store.sections["student_2026_09"]["path"]
            path.write_text("{}", encoding="utf-8")
            with self.assertRaises(ValueError):
                KnowledgeStore(output).read_section("student_2026_09")
            with self.assertRaisesRegex(ValueError, "Refusing to overwrite"):
                self.builder.write(output)
            self.assertEqual(path.read_text(), "{}")

    def test_no_output_over_source_or_untracked_file(self):
        for path in (SOURCE_ROOT, SOURCE_ROOT / "Date", SOURCE_ROOT / "学生手册类数据"):
            with self.assertRaises(ValueError):
                self.builder.write(path)
        with tempfile.TemporaryDirectory(prefix="handbook-untracked-") as temp:
            path = Path(temp) / "catalog.json"
            path.write_text("user content", encoding="utf-8")
            with self.assertRaises(ValueError):
                self.builder.write(Path(temp))
            self.assertEqual(path.read_text(), "user content")

    def test_generated_markdown_line_references(self):
        for doc in self.builder.documents:
            lines = self.builder.artifacts[doc["markdown_path"]].splitlines()
            for block in doc["blocks"]:
                start, end = block["generated_lines"]
                self.assertEqual("\n".join(lines[start - 1:end]), block["text"])

    def test_tool_definitions_match_dispatcher(self):
        tools = HandbookTools(self.store)
        self.assertEqual(set(tools.handlers), {d["name"] for d in TOOL_DEFINITIONS})
        self.assertTrue(all(d["input_schema"]["additionalProperties"] is False for d in TOOL_DEFINITIONS))


if __name__ == "__main__":
    unittest.main()
