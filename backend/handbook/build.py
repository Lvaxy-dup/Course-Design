"""Deterministic, loss-checked preparation of the supplied school documents."""
from __future__ import annotations

import bisect
import hashlib
import json
import re
from collections import Counter
from datetime import date
from pathlib import Path

from handbook.tables import TABLE, compact, parse_table, split_units, visible_text

PIPELINE_VERSION = 1
HANDBOOKS = (("student_2026", "2026学生版", 24), ("teacher_2026", "2026教师版", 26))
NAVIGATION = (
    ("学籍管理规定", "学业管理", ["注册", "挂科", "补考", "缓考", "休学", "复学", "退学", "毕业"], ["学士学位", "重修", "奖学金", "学业预警"]),
    ("学士学位", "学业管理", ["学位证", "学位授予", "毕业", "绩点"], ["学籍管理规定", "课程考核"]),
    ("转专业", "学业管理", ["转专业", "换专业", "专业调整"], ["学籍管理规定", "学籍异动"]),
    ("重修", "学业管理", ["重修", "挂科", "补考", "重修申请"], ["学籍管理规定", "课程考核", "收费"]),
    ("课程考核", "学业管理", ["考试", "成绩", "缓考", "监考", "作弊"], ["学籍管理规定", "违纪处分"]),
    ("学业预警", "学业管理", ["学业预警", "挂科", "帮扶", "家长通知"], ["学籍管理规定"]),
    ("选送生", "学业管理", ["选送生", "赴矿大学习", "选送条件"], ["学籍管理规定", "奖学金"]),
    ("科技竞赛", "竞赛", ["竞赛", "比赛", "竞赛等级", "蓝桥杯", "数学建模", "竞赛奖励"], ["综合素质", "奖学金"]),
    ("综合素质", "评奖与测评", ["综测", "综合测评", "加分", "学生干部", "志愿服务"], ["科技竞赛", "奖学金"]),
    ("奖学金", "评奖与测评", ["奖学金", "国奖", "励志奖学金", "挂科", "评奖"], ["综合素质", "学籍管理规定", "违纪处分"]),
    ("解除学生", "纪律与申诉", ["解除处分", "处分期限", "撤销处分"], ["违纪处分", "申诉"]),
    ("违纪处分", "纪律与申诉", ["处分", "作弊", "违纪", "警告", "留校察看"], ["解除学生", "申诉"]),
    ("申诉", "纪律与申诉", ["申诉", "申诉期限", "复查", "处分异议"], ["违纪处分", "解除学生"]),
    ("学籍异动", "学业管理", ["成绩认定", "课程认定", "学籍异动"], ["转专业", "学籍管理规定"]),
    ("收费", "校园生活", ["学费", "收费", "退费", "住宿费"], ["学籍管理规定", "重修"]),
    ("学生证", "校园生活", ["学生证", "补办", "遗失"], []),
    ("宿舍", "校园生活", ["宿舍", "住宿", "水电", "用电", "寝室"], ["违纪处分", "收费"]),
    ("教材", "教师教学", ["教材", "教材选用"], []),
    ("教学事故", "教师教学", ["教学事故", "教学责任"], ["课程考核"]),
)


def digest(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def dumps(value) -> str:
    return json.dumps(value, ensure_ascii=False, indent=2) + "\n"


def stripped(value: str) -> str:
    return re.sub(r"\s+", "", value)


def parse_toc(pages: list, expected: int) -> list[dict]:
    content = "\n".join(
        block["block_content"] for page in pages[2:4]
        for block in page["prunedResult"]["parsing_res_list"] if block["block_label"] == "content"
    )
    entries = []
    for match in re.finditer(r"^(\d+)\s+(.+?)(?=^\d+\s+|\Z)", content, re.M | re.S):
        tail = re.fullmatch(r"(.+?)[.．…\s]*(\d+)\s*", match[2], re.S)
        if not tail:
            raise ValueError(f"Unrecognized TOC entry: {match[0]}")
        entries.append({"number": int(match[1]), "title": re.sub(r"\s+", "", tail[1]), "printed_start": int(tail[2])})
    if [entry["number"] for entry in entries] != list(range(1, expected + 1)):
        raise ValueError("TOC entries are incomplete or out of order")
    starts = [entry["printed_start"] for entry in entries]
    if starts != sorted(set(starts)):
        raise ValueError("TOC page numbers are not strictly increasing")
    return entries


def page_numbers(pages: list) -> tuple[list, int]:
    numbers = []
    offsets = []
    for index, page in enumerate(pages):
        labels = [b["block_content"].strip() for b in page["prunedResult"]["parsing_res_list"] if b["block_label"] == "number"]
        number = labels[0] if len(labels) == 1 else None
        numbers.append(number)
        if number and number.isdecimal():
            offsets.append(index + 1 - int(number))
    if not offsets or len(set(offsets)) != 1:
        raise ValueError("Inconsistent PDF / printed page offsets; manual mapping required")
    return numbers, offsets[0]


def navigation(title: str) -> dict:
    for key, category, keywords, related in NAVIGATION:
        if key in title:
            return {"category": category, "keywords": keywords, "related_title_terms": related}
    category = "学校简介" if "简介" in title else "上级规定与其他资料"
    return {"category": category, "keywords": [title], "related_title_terms": []}


def outline(blocks: list[dict]) -> list[dict]:
    """Chapter ranges include their child sections, articles, tables and notes."""
    starts = [{"start": 0, "title": "正文开头", "level": 0, "kind": "introduction"}]
    chapter_open = False
    article_open = False
    numerals = "一二三四五六七八九十百零〇两\\d"
    for i, block in enumerate(blocks):
        if block["kind"] != "text":
            continue
        text = re.sub(r"^#{1,6}\s*", "", block["text"]).strip()
        level = None
        label = text
        kind = None
        if len(text) <= 100 and re.match(rf"^第[{numerals}]+章", text):
            level, kind, chapter_open, article_open = 1, "chapter", True, False
        elif len(text) <= 100 and re.match(r"^附件\s*[一二三四五六七八九十\d]+", text):
            level, kind, chapter_open, article_open = 1, "appendix", False, False
        elif len(text) <= 100 and re.match(rf"^第[{numerals}]+节", text):
            level, kind, article_open = 2, "section", False
        elif article := re.match(rf"^(第[{numerals}]+条)\s*(.*)", text, re.S):
            level, kind, article_open = 3, "article", True
            label = article[1] + (" " + article[2] if len(article[2]) <= 30 else "")
        elif len(text) <= 40 and not re.search(r"[。；\n]", text) and re.match(r"^[一二三四五六七八九十]+、", text):
            level, kind = (4 if article_open else 2 if chapter_open else 1), "heading"
        if level is not None:
            item = {"start": i, "title": label, "level": level, "kind": kind}
            if i == 0:
                starts[0] = item
            else:
                starts.append(item)
    result = []
    stack = []
    for n, item in enumerate(starts):
        item = dict(item, id=f"c{n + 1:03d}")
        later = starts[n + 1:]
        item["end"] = next((x["start"] for x in later if item["kind"] == "introduction" or x["level"] <= item["level"]), len(blocks))
        while stack and (stack[-1]["level"] >= item["level"] or stack[-1]["kind"] == "introduction"):
            stack.pop()
        item["parent_id"] = stack[-1]["id"] if stack else None
        item["title_path"] = [x["title"] for x in stack] + [item["title"]]
        stack.append(item)
        result.append(item)
    return result


class Builder:
    def __init__(self, source_root: Path):
        self.root = source_root.resolve()
        self.artifacts = {}
        self.sources = []
        self.documents = []
        self.tables = []
        self.competitions = []
        self.shuttle = []
        self.warnings = []
        self.checks = []
        self.inputs = {}

    def read(self, relative: str) -> str:
        path = self.root / relative
        raw = path.read_bytes()
        self.inputs[relative] = digest(raw)
        return raw.decode("utf-8-sig")

    def source(self, source_id: str, title: str, edition: str, md: str, pdf: str, **extra) -> dict:
        pdf_path = self.root / pdf
        if not pdf_path.is_file():
            raise ValueError(f"Original PDF not found: {pdf}")
        self.inputs[pdf] = digest(pdf_path.read_bytes())
        source = {"id": source_id, "title": title, "edition": edition,
                  "markdown": md, "pdf": pdf, "effective_from": None, "effective_until": None,
                  "current_policy_status": "not_established", "applicability": None, **extra}
        self.sources.append(source)
        return source

    def units(self, raw: str, headers: set[str], location: dict) -> list[dict]:
        count = len(TABLE.findall(raw))
        if len(re.findall(r"<table\b", raw, re.I)) != count or len(re.findall(r"</table\s*>", raw, re.I)) != count:
            raise ValueError("Unbalanced table markup requires review")
        units = []
        removed = []
        for kind, text, _, _ in split_units(raw):
            if kind == "text" and stripped(visible_text(text)) in headers:
                removed.append(text)
                continue
            table = parse_table(text) if kind == "table" else None
            cleaned = table["html"] if table else text
            units.append({"kind": kind, "text": cleaned, "location": dict(location), "_table": table})
        before = compact(visible_text(raw))
        # Subtract only exact header paragraphs, in their original order.
        for header in removed:
            before = before.replace(compact(visible_text(header)), "", 1)
        after = compact(visible_text("\n\n".join(u["text"] for u in units)))
        if before != after:
            raise ValueError(f"Content conservation failed: {location}")
        return units

    def add_document(self, doc_id: str, source: dict, title: str, units: list, toc_number=None):
        if not units:
            raise ValueError(f"Empty document: {doc_id}")
        doc = {"id": doc_id, "source_id": source["id"], "title": title, "toc_number": toc_number,
               "edition": source["edition"], "audience_hint": source.get("audience_hint"),
               "applicability": None, **navigation(title), "related_ids": [], "subsections": [], "blocks": units}
        line = 1
        for index, unit in enumerate(units):
            unit["id"] = f"{doc_id}:b{index + 1:04d}"
            unit["index"] = index
            unit["generated_lines"] = [line, line + unit["text"].count("\n")]
            line += unit["text"].count("\n") + 2
            parsed = unit.pop("_table")
            if parsed:
                unit["table_id"] = unit["id"] + ":table"
                self.tables.append({"id": unit["table_id"], "section_id": doc_id, "source_id": source["id"],
                                    "block_id": unit["id"], "location": unit["location"], **parsed})
        doc["subsections"] = outline(units)
        headings = [x["title"] for x in doc["subsections"] if x["kind"] in {"chapter", "section", "heading", "appendix"}]
        doc["description"] = ("导航关键词：" + "、".join(doc["keywords"]) + "。")
        if headings:
            doc["description"] += "部分目录：" + "；".join(headings[:4]) + "。"
        doc["description_is_navigation_only"] = True
        doc["path"] = f"documents/{source['id']}/{doc_id}.json"
        doc["markdown_path"] = f"documents/{source['id']}/{doc_id}.md"
        self.documents.append(doc)

    def handbook(self, source_id: str, name: str, expected: int):
        base = f"Date/{name}.pdf_by_PaddleOCR-VL-1.6"
        md = self.read(base + ".md")
        pages = json.loads(self.read(base + ".json"))
        joined = "\n\n".join(p["markdown"]["text"] for p in pages)
        if stripped(md) != stripped(joined):
            raise ValueError(f"Markdown / JSON content mismatch: {name}")
        source = self.source(source_id, name + "手册", "2026", base + ".md", f"学生手册类数据/{name}.pdf",
                             audience_hint="student" if source_id.startswith("student") else "teacher",
                             ocr_json=base + ".json", pdf_pages=len(pages))
        toc = parse_toc(pages, expected)
        numbers, offset = page_numbers(pages)
        for entry in toc:
            start = entry["printed_start"] + offset - 1
            if not 4 <= start < len(pages):
                raise ValueError("TOC starts outside document body")
            first = stripped(re.sub(r"#{1,6}", "", pages[start]["markdown"]["text"][:1000]))
            if entry["title"] not in first:
                raise ValueError(f"TOC title not found at expected page: {entry}")
            entry["start"] = start
        headers = {stripped(b["block_content"]) for page in pages for b in page["prunedResult"]["parsing_res_list"] if b["block_label"] in {"header", "footer"}}
        md_positions = [i for i, ch in enumerate(md) if not ch.isspace()]
        md_newlines = [i for i, ch in enumerate(md) if ch == "\n"]
        consumed = 0
        by_page = []
        for i, page in enumerate(pages):
            raw = page["markdown"]["text"]
            size = len(stripped(raw))
            lines = ([bisect.bisect_left(md_newlines, md_positions[consumed]) + 1,
                      bisect.bisect_left(md_newlines, md_positions[consumed + size - 1]) + 1] if size else None)
            consumed += size
            printed = numbers[i]
            location = {"ocr_pdf_page": i + 1, "printed_page_label": printed,
                        "pdf_pages_candidate": [i + 1, i + 1], "printed_pages_candidate": [printed, printed],
                        "page_mapping_status": "ocr_label_not_visually_verified", "source_markdown_lines": lines}
            if printed is None and i >= offset:
                location["printed_pages_candidate"] = [str(i + 1 - offset)] * 2
                location["page_mapping_status"] = "inferred_from_neighbor_page_labels"
                self.warnings.append({"type": "missing_page_label", "source_id": source_id, "pdf_page": i + 1,
                                      "action": "Preserved source text; do not infer an exact citation from trailing digits."})
            by_page.append(self.units(raw, headers, location))
        merged = 0
        for i, page in enumerate(pages):
            empty = [b for b in page["prunedResult"]["parsing_res_list"] if b["block_label"] == "table" and not b["block_content"].strip()]
            if not empty:
                continue
            previous = next((u for u in reversed(by_page[i - 1]) if u["kind"] == "table"), None) if i else None
            if len(empty) != 1 or previous is None:
                raise ValueError(f"Unresolved empty table at {source_id} PDF page {i + 1}")
            previous["location"]["pdf_pages_candidate"][1] = i + 1
            previous["location"]["printed_pages_candidate"][1] = numbers[i]
            previous["location"]["page_mapping_status"] = "cross_page_merge_candidate_not_row_verified"
            merged += 1
            self.warnings.append({"type": "merged_table_continuation", "source_id": source_id,
                                  "pdf_pages_candidate": [i, i + 1], "printed_pages_candidate": [numbers[i - 1], numbers[i]],
                                  "action": "Continuation is stored in the preceding table. Exact row pages need PDF verification."})
        self.artifacts[f"sources/{source_id}-toc.md"] = "\n\n".join(p["markdown"]["text"] for p in pages[2:4]) + "\n"
        self.add_document(source_id + "_00", source, "办学理念与前言", by_page[0] + by_page[1], 0)
        covered = []
        for n, entry in enumerate(toc):
            end = toc[n + 1]["start"] if n + 1 < len(toc) else len(pages)
            indices = list(range(entry["start"], end))
            covered.extend(indices)
            units = [unit for i in indices for unit in by_page[i]]
            self.add_document(f"{source_id}_{entry['number']:02d}", source, entry["title"], units, entry["number"])
        if covered != list(range(4, len(pages))):
            raise ValueError("Body pages were omitted or duplicated during TOC splitting")
        tables = [t for t in self.tables if t["source_id"] == source_id]
        if len(tables) != len(TABLE.findall(md)):
            raise ValueError("Table count changed during preparation")
        self.checks.append({"source_id": source_id, "markdown_json_equal_ignoring_whitespace": True,
                            "body_page_coverage_exact": True, "visible_content_preserved": True,
                            "toc_sections": len(toc), "pdf_pages": len(pages), "tables": len(tables),
                            "merged_continuations": merged})

    def standalone(self):
        md_path = "Date/科技竞赛目录（2024）.md"
        md = self.read(md_path)
        source = self.source("competitions_2024", "竞赛项目分类分级汇总表（2024版）", "2024", md_path, "科技竞赛目录（2024）.pdf")
        loc = {"ocr_pdf_page": None, "printed_page_label": None, "pdf_pages_candidate": None,
               "printed_pages_candidate": None, "page_mapping_status": "not_mapped", "source_markdown_lines": [1, md.count("\n") + 1]}
        self.add_document("competitions_2024_catalog", source, source["title"], self.units(md, set(), loc))
        self.documents[-1].update(category="竞赛", keywords=["竞赛", "比赛", "竞赛等级", "主办单位", "蓝桥杯"],
                                  description="2024 版比赛名称、主办单位和分级目录；需与其他来源分开核对，不含本届报名通知。")
        md_path = "Date/徐海新学期班车运行表.md"
        md = self.read(md_path)
        period = re.search(r"FROM ([A-Z]+) (\d+), (\d{4}) TO ([A-Z]+) (\d+), (\d{4})", md)
        if not period:
            raise ValueError("Shuttle validity period could not be parsed")
        months = "JANUARY FEBRUARY MARCH APRIL MAY JUNE JULY AUGUST SEPTEMBER OCTOBER NOVEMBER DECEMBER".split()
        start = date(int(period[3]), months.index(period[1]) + 1, int(period[2])).isoformat()
        end = date(int(period[6]), months.index(period[4]) + 1, int(period[5])).isoformat()
        if start > end:
            raise ValueError("Invalid shuttle validity period")
        if (start, end) != ("2026-09-07", "2026-10-07"):
            raise ValueError("Shuttle source dates changed; configure a new version ID before building")
        source = self.source("shuttle_20260907", "徐海学院新学期班车运行表", "2026-09-07至2026-10-07", md_path,
                             "徐海新学期班车运行表.pdf", effective_from=start, effective_until=end,
                             current_policy_status="date_bounded_document", rider_eligibility=None)
        loc = {**loc, "pdf_pages_candidate": [1, 1], "page_mapping_status": "single_page_source",
               "source_markdown_lines": [1, md.count("\n") + 1]}
        self.add_document("shuttle_20260907_schedule", source, source["title"], self.units(md, set(), loc))
        self.documents[-1].update(category="校园交通", keywords=["班车", "校车", "文昌", "大学路", "发车时间"],
                                  description="按工作日、周末及节假日区分班次；需核对方向和适用日期。")

    def extract_records(self):
        for table in self.tables:
            if table["source_id"] == "shuttle_20260907":
                self.extract_shuttle(table)
                continue
            rows = table["rows"]
            if not rows or not any("竞赛名称" in compact("".join(r)) and "竞赛级别" in compact("".join(r)) for r in rows):
                continue
            for row_index, row in enumerate(rows):
                if "竞赛名称" in compact("".join(row)) and "竞赛级别" in compact("".join(row)):
                    continue
                if len(row) != 4 or not row[0].strip().isdecimal():
                    raise ValueError(f"Unrecognized competition data row: {table['id']} row {row_index}")
                self.competitions.append({"id": f"{table['source_id']}:competition:{row[0].strip()}",
                                          "source_id": table["source_id"], "section_id": table["section_id"],
                                          "table_id": table["id"], "row_index": row_index, "number": int(row[0]),
                                          "name": re.sub(r"\s+", " ", row[1]).strip(),
                                          "organizer": re.sub(r"\s+", " ", row[2]).strip(), "level": compact(row[3]),
                                          "location": table["location"]})
        for source_id in sorted({r["source_id"] for r in self.competitions}):
            records = [r for r in self.competitions if r["source_id"] == source_id]
            numbers = [r["number"] for r in records]
            if sorted(numbers) != list(range(1, max(numbers) + 1)):
                raise ValueError(f"Competition numbering missing / duplicated: {source_id}")
            counts = Counter(compact(r["name"]) for r in records)
            for name, count in counts.items():
                if count > 1:
                    self.warnings.append({"type": "same_name_competitions", "source_id": source_id, "name": name,
                                          "records": [r["id"] for r in records if compact(r["name"]) == name],
                                          "action": "Keep separate records; do not merge by name or infer competition stage."})
            self.checks.append({"source_id": source_id, "competition_records": len(records), "competition_numbers_contiguous": True})

    def extract_shuttle(self, table):
        day_type = None
        campuses = None
        for r, row in enumerate(table["rows"]):
            if "周一" in row[0]:
                day_type, campuses = "weekday", row[1:3]
                continue
            if "周末" in row[0]:
                day_type, campuses = "weekend_or_holiday", row[1:3]
                continue
            time = re.match(r"(\d{1,2}):(\d{2})(.*)", row[0])
            if not time:
                if row[0] == "发车时间":
                    continue
                raise ValueError(f"Unrecognized shuttle data row: {r}")
            if not day_type or len(campuses or []) != 2:
                raise ValueError("Shuttle table is missing day / campus headers")
            hour, minute = int(time[1]), int(time[2])
            if hour > 23 or minute > 59:
                raise ValueError("Invalid departure time")
            if "双向" in time[3]:
                origins, basis = [0, 1], "explicit_bidirectional"
            elif "单" in time[3]:
                named = [i for i, campus in enumerate(campuses) if campus in time[3]]
                origins = named or [i for i in range(2) if row[i + 1].strip()]
                if len(origins) != 1:
                    raise ValueError("Ambiguous single-direction shuttle row")
                basis = "explicit_origin" if named else "inferred_from_nonempty_campus_column"
            else:
                raise ValueError("Unrecognized shuttle direction")
            for i in origins:
                count = re.fullmatch(r"(\d+)\s*台?", row[i + 1].strip())
                if not count:
                    raise ValueError("Unrecognized vehicle count")
                self.shuttle.append({"id": f"shuttle_20260907:r{r}:d{i}", "source_id": "shuttle_20260907",
                                     "section_id": table["section_id"], "table_id": table["id"], "row_index": r,
                                     "day_type": day_type, "departure_time": f"{hour:02d}:{minute:02d}",
                                     "origin": campuses[i], "destination": campuses[1 - i], "vehicles": int(count[1]),
                                     "direction_basis": basis, "destination_basis": "two_campus_point_to_point_route",
                                     "effective_from": "2026-09-07", "effective_until": "2026-10-07"})

    def prepare(self):
        for args in HANDBOOKS:
            self.handbook(*args)
        self.standalone()
        self.extract_records()
        for doc in self.documents:
            doc["related_ids"] = [other["id"] for other in self.documents if other["source_id"] == doc["source_id"]
                                  and other["id"] != doc["id"] and any(t in other["title"] for t in doc["related_title_terms"])]
            del doc["related_title_terms"]
            doc["characters"] = sum(len(b["text"]) for b in doc["blocks"])
            doc["block_count"] = len(doc["blocks"])
            doc["table_count"] = sum(b["kind"] == "table" for b in doc["blocks"])
            self.artifacts[doc["path"]] = dumps(doc)
            self.artifacts[doc["markdown_path"]] = "\n\n".join(b["text"] for b in doc["blocks"]) + "\n"
        self.artifacts["catalog.json"] = dumps({"schema_version": 1, "sources": self.sources,
                                               "sections": [{k: v for k, v in doc.items() if k not in {"blocks", "subsections"}} for doc in self.documents]})
        self.artifacts["tables.json"] = dumps(self.tables)
        self.artifacts["competitions.json"] = dumps(self.competitions)
        self.artifacts["shuttle.json"] = dumps(self.shuttle)
        self.artifacts["audit.json"] = dumps({"pipeline_version": PIPELINE_VERSION, "checks": self.checks,
                                             "warnings": self.warnings, "full_pdf_accuracy_verified": False,
                                             "counts": {"sources": len(self.sources), "sections": len(self.documents),
                                                        "tables": len(self.tables), "competitions": len(self.competitions),
                                                        "shuttle_departures": len(self.shuttle)}})
        catalog_lines = ["# 学生手册资料目录", "", "简介仅用于导航；回答须读取正文。年份不等于已确认现行有效。", ""]
        for source in self.sources:
            catalog_lines.extend([f"## {source['title']}", ""])
            for doc in self.documents:
                if doc["source_id"] == source["id"]:
                    catalog_lines.extend([f"- [{doc['title']}]({doc['markdown_path']}) (`{doc['id']}`)", f"  {doc['description']}"])
            catalog_lines.append("")
        self.artifacts["catalog.md"] = "\n".join(catalog_lines)
        merged_count = sum(w["type"] == "merged_table_continuation" for w in self.warnings)
        self.artifacts["audit.md"] = ("# 数据整理校验\n\n" +
            f"资料来源 {len(self.sources)}；独立文档 {len(self.documents)}；HTML 表格 {len(self.tables)}；竞赛记录 {len(self.competitions)}；方向化班车记录 {len(self.shuttle)}。\n\n" +
            "- 两版 MD 与 JSON 正文忽略空白后相同。\n- 目录边界与正文标题逐一匹配；正文页无遗漏、无重复。\n- 清洗前后可见文字一致，表格合并单元格保留。\n" +
            f"- {merged_count} 处空表格块是续表合并候选，不按漏表修复。\n" +
            "- 页码是 OCR 或推断定位，尚未逐条对照 PDF 验证。\n- 页码缺失或正文末尾疑似页码仅标记，未自动删除数字。\n- 2024 / 2026 竞赛清单保留独立版本；同名比赛不去重。\n- 班车适用日期为 2026-09-07 至 2026-10-07；未确认乘车资格。\n- 这份报告证明转换过程的完整性，不代表原 OCR 已逐字验收或政策现行有效。\n\n详细记录见 audit.json。\n")
        return self

    def write(self, output: Path):
        output = output.resolve()
        input_paths = [(self.root / name).resolve() for name in self.inputs]
        if any(path.is_relative_to(output) or (path.parent != self.root and output.is_relative_to(path.parent)) for path in input_paths):
            raise ValueError("Output must be separate from source directories")
        for name, expected in self.inputs.items():
            if digest((self.root / name).read_bytes()) != expected:
                raise ValueError(f"Source changed during preparation: {name}")
        old_path = output / "build_manifest.json"
        old = json.loads(old_path.read_text(encoding="utf-8")) if old_path.exists() else {}
        for name in self.artifacts:
            target = (output / name).resolve()
            if not target.is_relative_to(output):
                raise ValueError("Output path escapes output directory")
            if target.exists() and digest(target.read_bytes()) != old.get("artifacts", {}).get(name):
                raise ValueError(f"Refusing to overwrite an untracked / edited output: {name}")
        manifest = {"pipeline_version": PIPELINE_VERSION, "sources": self.inputs,
                    "artifacts": {name: digest(text.encode("utf-8")) for name, text in self.artifacts.items()}}
        manifest["knowledge_revision"] = digest(dumps(manifest["artifacts"]).encode("utf-8"))
        output.mkdir(parents=True, exist_ok=True)
        # Validate all artifacts first; publish manifest last. Readers verify checksums.
        for name, text in self.artifacts.items():
            target = output / name
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text(text, encoding="utf-8", newline="\n")
        old_path.write_text(dumps(manifest), encoding="utf-8", newline="\n")
        return json.loads(self.artifacts["audit.json"])
