"""Parse OCR HTML tables without dropping merged cells or source rows."""
from __future__ import annotations

import html
import re
from html.parser import HTMLParser


class TextParser(HTMLParser):
    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.parts = []

    def handle_data(self, data):
        self.parts.append(data)

    def handle_starttag(self, tag, attrs):
        if tag == "br":
            self.parts.append("\n")


def visible_text(value: str) -> str:
    parser = TextParser()
    parser.feed(value)
    parser.close()
    return "".join(parser.parts)


def compact(value: str) -> str:
    return re.sub(r"\s+", "", escaped_newlines(value))


def escaped_newlines(value: str) -> str:
    # Do not mistake LaTeX commands such as \neq and \nu for escaped newlines.
    return re.sub(r"\\n(?![A-Za-z])", "\n", value)


class TableParser(HTMLParser):
    """Keep semantic markup; retain cell coordinates alongside an expanded grid."""

    allowed = {"table", "thead", "tbody", "tfoot", "tr", "td", "th", "br", "sup", "sub", "b", "strong", "i", "em", "caption"}

    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.markup = []
        self.rows = []
        self.row = None
        self.cell = None
        self.depth = 0

    def handle_starttag(self, tag, attrs):
        attrs = dict(attrs)
        spans = {}
        if tag == "table":
            self.depth += 1
            if self.depth != 1:
                raise ValueError("Nested tables require manual review")
        if tag == "tr":
            if self.row is not None:
                raise ValueError("Unclosed table row")
            self.row = []
        if tag in {"td", "th"}:
            if self.row is None or self.cell is not None:
                raise ValueError("Invalid table cell nesting")
            for name in ("rowspan", "colspan"):
                value = int(attrs.get(name, "1"))
                if not 1 <= value <= 1000:
                    raise ValueError("Unsupported table span")
                spans[name] = value
            self.cell = {"text": "", **spans}
        if tag in self.allowed:
            extra = "".join(f' {key}="{value}"' for key, value in spans.items() if value != 1)
            self.markup.append(f"<{tag}{extra}>")
        elif tag in {"div", "p"} and self.cell is not None:
            self.markup.append("\n")
            self.cell["text"] += "\n"
        if tag == "br" and self.cell is not None:
            self.cell["text"] += "\n"

    def handle_endtag(self, tag):
        if tag in self.allowed and tag != "br":
            self.markup.append(f"</{tag}>")
        if tag in {"td", "th"}:
            if self.cell is None:
                raise ValueError("Unexpected table cell end")
            self.cell["text"] = self.cell["text"].strip()
            self.row.append(self.cell)
            self.cell = None
        if tag == "tr":
            if self.row is None or self.cell is not None:
                raise ValueError("Invalid table row end")
            self.rows.append(self.row)
            self.row = None
        if tag == "table":
            self.depth -= 1

    def handle_data(self, data):
        data = escaped_newlines(data)
        self.markup.append(html.escape(data, quote=False))
        if self.cell is not None:
            self.cell["text"] += data

    def result(self):
        if self.depth or self.row is not None or self.cell is not None:
            raise ValueError("Unclosed table")
        occupied = {}
        cells = []
        for r, row in enumerate(self.rows):
            c = 0
            for cell in row:
                while (r, c) in occupied:
                    c += 1
                if r + cell["rowspan"] > len(self.rows):
                    raise ValueError("Rowspan extends beyond table")
                cells.append({"row": r, "column": c, **cell})
                for rr in range(r, r + cell["rowspan"]):
                    for cc in range(c, c + cell["colspan"]):
                        if (rr, cc) in occupied:
                            raise ValueError("Overlapping merged cells")
                        occupied[rr, cc] = cell["text"]
                c += cell["colspan"]
        width = max((c + 1 for _, c in occupied), default=0)
        grid = [[occupied.get((r, c), "") for c in range(width)] for r in range(len(self.rows))]
        return {"html": "".join(self.markup), "cells": cells, "rows": grid}


def parse_table(value: str) -> dict:
    parser = TableParser()
    parser.feed(value)
    parser.close()
    result = parser.result()
    if compact(visible_text(value)) != compact(visible_text(result["html"])):
        raise ValueError("Table cleaning changed visible content")
    return result


TABLE = re.compile(r"<table\b[^>]*>.*?</table\s*>", re.S | re.I)


def split_units(text: str):
    """Yield intact tables and paragraphs, with offsets in the supplied text."""
    offset = 0
    for table in TABLE.finditer(text):
        for paragraph in re.finditer(r"\S(?:.*?\S)?(?=\n\s*\n|\Z)", text[offset:table.start()], re.S):
            yield "text", paragraph.group(), offset + paragraph.start(), offset + paragraph.end()
        yield "table", table.group(), table.start(), table.end()
        offset = table.end()
    for paragraph in re.finditer(r"\S(?:.*?\S)?(?=\n\s*\n|\Z)", text[offset:], re.S):
        yield "text", paragraph.group(), offset + paragraph.start(), offset + paragraph.end()
