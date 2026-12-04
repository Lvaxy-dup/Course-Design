"""Expose the existing handbook tools with the server's per-turn restrictions."""
from functools import partial

from handbook.tools import HandbookTools, TOOL_DEFINITIONS
from server.tools.registry import ToolContext, ToolRegistry, ToolSpec

DEFAULT_READ_CHARS = 6000
MAX_READ_CHARS = 12000
LABELS = {"list_catalog": "查看目录", "read_section": "阅读原文", "search_text": "查找关键词"}


def _call(name: str, context: ToolContext, /, **arguments) -> dict:
    if name == "read_section":
        if context.source_id and context.store.sections.get(arguments["section_id"], {}).get("source_id") != context.source_id:
            return {"error": "out_of_scope", "message": "当前选择的资料范围不包含该制度。"}
        arguments["max_chars"] = min(arguments.get("max_chars", DEFAULT_READ_CHARS), MAX_READ_CHARS)
    elif context.source_id:
        arguments["source_id"] = context.source_id
    result = HandbookTools(context.store).call(name, arguments)
    if result.get("error") == "invalid_request":
        return {"error": "invalid_request", "message": "请检查资料、章节、关键词、日期或分页参数是否有效。"}
    return result


def register_handbook_tools(registry: ToolRegistry) -> None:
    for definition in TOOL_DEFINITIONS:
        name = definition["name"]
        registry.register(ToolSpec(**definition, label=LABELS[name], handler=partial(_call, name)))
