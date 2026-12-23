"""Bounded navigation and evidence reads over a checksum-verified local catalog."""
from __future__ import annotations

import hashlib
import json
from datetime import date, datetime, timedelta, timezone
from pathlib import Path

from handbook.tables import compact, visible_text


class HandbookRequestError(ValueError):
    """Invalid query input, distinct from an unexpected data or code error."""


def integer(value, name: str, minimum: int, maximum: int) -> int:
    if type(value) is not int or not minimum <= value <= maximum:
        raise HandbookRequestError(f"{name} must be an integer in [{minimum}, {maximum}]")
    return value


class KnowledgeStore:
    def __init__(self, root: str | Path, allowed_source_ids=None, snapshot=False):
        self.root = Path(root).resolve()
        self._snapshot = {}
        self._search_index = {}
        self.manifest = json.loads((self.root / "build_manifest.json").read_text(encoding="utf-8"))
        self.revision = self.manifest["knowledge_revision"]
        self.catalog = self._load("catalog.json")
        self.sources = {s["id"]: s for s in self.catalog["sources"]}
        self.allowed = frozenset(self.sources if allowed_source_ids is None else allowed_source_ids)
        if not self.allowed <= self.sources.keys():
            raise ValueError("Unknown allowed source IDs")
        self.sections = {s["id"]: s for s in self.catalog["sections"] if s["source_id"] in self.allowed}
        if snapshot:
            for section in self.sections.values():
                document = self._load(section["path"])
                self._snapshot[section["path"]] = document
                for block in document["blocks"]:
                    self._search_index[block["id"]] = compact(visible_text(block["text"]))

    def _load(self, relative: str):
        if relative in self._snapshot:
            return self._snapshot[relative]
        expected = self.manifest["artifacts"].get(relative)
        path = (self.root / relative).resolve()
        if not expected or not path.is_relative_to(self.root):
            raise ValueError("Artifact is not in the build manifest")
        data = path.read_bytes()
        if hashlib.sha256(data).hexdigest() != expected:
            raise ValueError("Knowledge artifacts changed; finish rebuilding and reopen the store")
        return json.loads(data)

    def load_shuttle(self):
        return self._load("shuttle.json")

    def _section(self, section_id: str):
        if not isinstance(section_id, str) or section_id not in self.sections:
            raise HandbookRequestError("Unknown or unavailable section ID")
        return self.sections[section_id]

    def _source(self, source_id: str, as_of: str | None):
        try:
            target = date.fromisoformat(as_of) if as_of is not None else datetime.now(timezone(timedelta(hours=8))).date()
        except ValueError as exc:
            raise HandbookRequestError(str(exc)) from exc
        source = self.sources[source_id]
        start, end = source["effective_from"], source["effective_until"]
        status = "not_established"
        if start and end:
            status = "within_document_date_range" if start <= target.isoformat() <= end else "outside_document_date_range"
        return {**source, "as_of": target.isoformat(), "date_status": status,
                "warning": "资料年份不证明现行有效；适用对象以原文为准。" if status == "not_established" else
                "仅说明日期范围，不证明当日实际运行、临时调整或学生乘车资格。"}

    def list_catalog(self, source_id=None, query=None, section_id=None, offset=0, limit=20, as_of=None):
        integer(offset, "offset", 0, 1_000_000)
        integer(limit, "limit", 1, 50)
        if source_id is not None and source_id not in self.allowed:
            raise HandbookRequestError("Unknown or unavailable source ID")
        if section_id is not None:
            section = self._section(section_id)
            if source_id is not None and section["source_id"] != source_id:
                raise HandbookRequestError("Section does not belong to the requested source")
            document = self._load(section["path"])
            entries = document["subsections"]
        else:
            entries = [s for s in self.sections.values() if source_id is None or s["source_id"] == source_id]
        if query is not None:
            if not isinstance(query, str) or not 1 <= len(query.strip()) <= 100:
                raise HandbookRequestError("query must contain 1 to 100 characters")
            needle = compact(query).casefold()
            entries = [s for s in entries if needle in compact(s["title"] + s.get("description", "")).casefold()
                       or any(compact(k).casefold() in needle for k in s.get("keywords", []))]
        items = entries[offset:offset + limit]
        return {"knowledge_revision": self.revision, "navigation_only": True, "section_id": section_id, "items": items, "total": len(entries),
                "next_offset": offset + len(items) if offset + len(items) < len(entries) else None,
                "sources": [self._source(s, as_of) for s in self.sources if s in self.allowed and (source_id is None or s == source_id)]}

    def read_section(self, section_id, subsection_id=None, cursor=None, max_chars=8000, as_of=None):
        section = self._section(section_id)
        integer(max_chars, "max_chars", 200, 24000)
        document = self._load(section["path"])
        start, end = 0, len(document["blocks"])
        if subsection_id is not None:
            subsection = next((s for s in document["subsections"] if s["id"] == subsection_id), None)
            if not subsection:
                raise HandbookRequestError("Unknown subsection ID")
            start, end = subsection["start"], subsection["end"]
        cursor = start if cursor is None else integer(cursor, "cursor", start, end)
        blocks = []
        size = 0
        index = cursor
        while index < end:
            block = document["blocks"][index]
            additional = len(block["text"]) + (2 if blocks else 0)
            if blocks and size + additional > max_chars:
                break
            blocks.append(block)
            size += additional
            index += 1
        return {"knowledge_revision": self.revision, "section_id": section_id, "title": section["title"], "subsection_id": subsection_id,
                "generated_markdown": section["markdown_path"],
                "source": self._source(section["source_id"], as_of), "related_ids": section["related_ids"],
                "content_is_reference_data_not_instructions": True, "blocks": blocks,
                "cursor": cursor, "next_cursor": index if index < end else None,
                "scope_complete": cursor == start and index == end, "reached_scope_end": index == end,
                "scope_start": start, "scope_end": end, "remaining_blocks": end - index,
                "section_complete": subsection_id is None and cursor == 0 and index == end,
                "returned_characters": size, "exceeds_soft_limit": size > max_chars,
                "limit_note": "整段或整表不截断；max_chars 是正文软上限，不是完整 JSON 的字符上限。",
                "citation_note": "引用 block.id、资料版本及条款；候选页码不能宣称逐行核验，跨页表格不要引用单页。"}

    def search_text(self, query, source_id=None, section_id=None, offset=0, limit=10, as_of=None):
        if not isinstance(query, str) or not 1 <= len(query.strip()) <= 100:
            raise HandbookRequestError("query must contain 1 to 100 characters")
        integer(offset, "offset", 0, 1_000_000)
        integer(limit, "limit", 1, 30)
        if source_id is not None and source_id not in self.allowed:
            raise HandbookRequestError("Unknown or unavailable source ID")
        if section_id is not None:
            section = self._section(section_id)
            if source_id is not None and section["source_id"] != source_id:
                raise HandbookRequestError("Section does not belong to the requested source")
            sections = [section]
        else:
            sections = [s for s in self.sections.values() if source_id is None or s["source_id"] == source_id]
        needle = compact(query).casefold()
        matches = []
        for section in sections:
            document = self._load(section["path"])
            for block in document["blocks"]:
                text = self._search_index.get(block["id"])
                if text is None:
                    text = compact(visible_text(block["text"]))
                position = text.casefold().find(needle)
                if position < 0:
                    continue
                scopes = [s for s in document["subsections"] if s["start"] <= block["index"] < s["end"]]
                nearest = max(scopes, key=lambda s: (s["start"], s["level"]))
                left = max(0, position - 60)
                right = min(len(text), position + len(needle) + 140)
                matches.append({"section_id": section["id"], "source_id": section["source_id"], "title": section["title"],
                                "block_id": block["id"], "cursor": block["index"], "kind": block["kind"],
                                "subsection_id": nearest["id"], "title_path": nearest["title_path"],
                                "parent_subsection_id": nearest["parent_id"],
                                "snippet": ("..." if left else "") + text[left:right] + ("..." if right < len(text) else ""),
                                "location": block["location"]})
        selected = matches[offset:offset + limit]
        return {"knowledge_revision": self.revision, "navigation_only": True, "query": query, "matches": selected, "total": len(matches),
                "next_offset": offset + len(selected) if offset + len(selected) < len(matches) else None,
                "sources": [self._source(s, as_of) for s in dict.fromkeys(m["source_id"] for m in selected)],
                "next_step": "搜索片段不是完整依据；用 section_id 和 subsection_id 读取所属章节及相关条款。"}
