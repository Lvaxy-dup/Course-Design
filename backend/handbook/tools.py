"""Model-independent tool definitions; the caller owns authorization and execution."""
from __future__ import annotations

from handbook.store import HandbookRequestError, KnowledgeStore

STRING = {"type": "string"}
AS_OF = {"type": "string", "description": "问题针对的日期 YYYY-MM-DD；不填按中国标准时间今天判断资料日期范围。"}


TOOL_DEFINITIONS = [
    {"name": "list_catalog", "description": "查看手册目录。先按主题选制度；传 section_id 查看制度内部章节。简介只用于导航。",
     "input_schema": {"type": "object", "additionalProperties": False, "properties": {
         "source_id": STRING, "query": STRING, "section_id": STRING, "as_of": AS_OF,
         "offset": {"type": "integer", "minimum": 0}, "limit": {"type": "integer", "minimum": 1, "maximum": 50}}}},
    {"name": "read_section", "description": "按目录 ID 读取政策原文。保留完整表格；有 next_cursor 时须续读。引用读取结果中的来源和块 ID。",
     "input_schema": {"type": "object", "required": ["section_id"], "additionalProperties": False, "properties": {
         "section_id": STRING, "subsection_id": STRING, "cursor": {"type": "integer", "minimum": 0},
         "max_chars": {"type": "integer", "minimum": 200, "maximum": 24000}, "as_of": AS_OF}}},
    {"name": "search_text", "description": "用原文关键词辅助定位条款或比赛，不使用向量检索；搜索片段须通过 read_section 阅读完整上下文。",
     "input_schema": {"type": "object", "required": ["query"], "additionalProperties": False, "properties": {
         "query": STRING, "source_id": STRING, "section_id": STRING, "as_of": AS_OF,
         "offset": {"type": "integer", "minimum": 0}, "limit": {"type": "integer", "minimum": 1, "maximum": 30}}}},
]


class HandbookTools:
    def __init__(self, store: KnowledgeStore):
        self.store = store
        self.handlers = {tool["name"]: getattr(store, tool["name"]) for tool in TOOL_DEFINITIONS}

    def call(self, name: str, arguments: dict):
        if not isinstance(name, str) or name not in self.handlers:
            return {"error": "unknown_tool", "message": "只能调用已定义的只读手册工具。"}
        if not isinstance(arguments, dict):
            return {"error": "invalid_arguments", "message": "工具参数必须是对象。"}
        try:
            return self.handlers[name](**arguments)
        except (HandbookRequestError, TypeError) as exc:
            return {"error": "invalid_request", "message": str(exc)}
        except OSError:
            return {"error": "knowledge_unavailable", "message": "知识文件缺失或构建未完成，请检查数据构建结果。"}
