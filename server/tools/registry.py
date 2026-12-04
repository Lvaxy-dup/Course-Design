"""Tool descriptions and execution for untrusted model arguments."""
from __future__ import annotations

import asyncio
import math
import re
from collections.abc import Callable, Collection
from dataclasses import dataclass
from datetime import date
from inspect import iscoroutinefunction
from typing import Any, Literal

from handbook.store import KnowledgeStore


class ToolRequestError(ValueError):
    """A tool can safely explain this parameter error to the model."""


@dataclass(frozen=True)
class ToolContext:
    store: KnowledgeStore
    source_id: str | None = None


@dataclass(frozen=True)
class ToolSpec:
    name: str
    description: str
    input_schema: dict
    label: str
    location: Literal["server", "client"] = "server"
    requires_confirmation: bool = False
    timeout: float = 10.0
    # Handlers receive the trusted context, then the validated model arguments as keywords.
    handler: Callable[..., Any] | None = None


JSON_TYPES = {
    "string": (str,),
    "integer": (int,),
    "number": (int, float),
    "boolean": (bool,),
    "array": (list,),
    "object": (dict,),
}


def _without_optional_nulls(value: Any, schema: dict) -> Any:
    if isinstance(value, dict) and schema.get("type") == "object":
        properties = schema.get("properties", {})
        required = schema.get("required", ())
        return {
            name: _without_optional_nulls(item, properties.get(name, {}))
            for name, item in value.items()
            if item is not None or name in required or name not in properties
        }
    if isinstance(value, list) and "items" in schema:
        return [_without_optional_nulls(item, schema["items"]) for item in value]
    return value


def _validate(value: Any, schema: dict, field: str) -> str | None:
    kind = schema.get("type")
    if kind is not None and type(value) not in JSON_TYPES[kind]:
        return f"{field} 必须是 {kind} 类型。"
    if type(value) is float and not math.isfinite(value):
        return f"{field} 必须是有限数值。"
    if "enum" in schema and value not in schema["enum"]:
        return f"{field} 必须是工具定义中的可选值之一。"
    if kind in ("integer", "number"):
        if "minimum" in schema and value < schema["minimum"]:
            return f"{field} 不能小于 {schema['minimum']}。"
        if "maximum" in schema and value > schema["maximum"]:
            return f"{field} 不能大于 {schema['maximum']}。"
    if kind == "string":
        if "minLength" in schema and len(value) < schema["minLength"]:
            return f"{field} 至少需要 {schema['minLength']} 个字符。"
        if "maxLength" in schema and len(value) > schema["maxLength"]:
            return f"{field} 最多允许 {schema['maxLength']} 个字符。"
        if "pattern" in schema and re.search(schema["pattern"], value) is None:
            return f"{field} 的格式与工具定义不符。"
        if schema.get("format") == "date":
            try:
                if date.fromisoformat(value).isoformat() == value:
                    return None
            except ValueError:
                pass
            return f"{field} 必须是有效的 YYYY-MM-DD 日期。"
    if kind == "object":
        properties = schema.get("properties", {})
        for name in schema.get("required", ()):
            if value.get(name) is None:
                return f"{field} 缺少必填字段 {name}。"
        if schema.get("additionalProperties") is False and value.keys() - properties.keys():
            return f"{field} 包含工具定义之外的字段。"
        for name, property_schema in properties.items():
            if name in value and (error := _validate(value[name], property_schema, name)):
                return error
    if kind == "array" and "items" in schema:
        for index, item in enumerate(value):
            if error := _validate(item, schema["items"], f"{field}[{index}]"):
                return error
    return None


class ToolRegistry:
    def __init__(self):
        self._specs: dict[str, ToolSpec] = {}

    def register(self, spec: ToolSpec) -> None:
        if re.fullmatch(r"[a-z][a-z_]*", spec.name) is None:
            raise ValueError("工具名必须以小写英文字母开头，只能包含小写英文字母和下划线。")
        if spec.name in self._specs:
            raise ValueError(f"工具已注册：{spec.name}")
        if spec.input_schema.get("type") != "object" or spec.input_schema.get("additionalProperties") is not False:
            raise ValueError("工具参数必须是禁止额外字段的对象。")
        self._specs[spec.name] = spec

    def get(self, name: str) -> ToolSpec | None:
        return self._specs.get(name)

    def openai_specs(self, client_tools: Collection[str] | None = None) -> list[dict]:
        return [
            {"type": "function", "function": {
                "name": spec.name, "description": spec.description, "parameters": spec.input_schema,
            }}
            for spec in self._specs.values()
            if spec.location == "server"
            or (spec.location == "client" and client_tools is not None and spec.name in client_tools)
        ]

    @staticmethod
    def validate_arguments(spec: ToolSpec, arguments: Any) -> str | None:
        _, error = ToolRegistry.prepare_arguments(spec, arguments)
        return error

    @staticmethod
    def prepare_arguments(spec: ToolSpec, arguments: Any) -> tuple[dict, str | None]:
        if not isinstance(arguments, dict):
            return {}, "工具参数必须是对象。"
        clean = _without_optional_nulls(arguments, spec.input_schema)
        return clean, _validate(clean, spec.input_schema, "工具参数")

    async def execute(self, name: str, arguments: Any, context: ToolContext) -> dict:
        spec = self.get(name)
        if spec is None or spec.location != "server" or spec.handler is None:
            return {"error": "unknown_tool", "message": "当前无法调用这个工具。"}
        arguments, error = self.prepare_arguments(spec, arguments)
        if error:
            return {"error": "invalid_arguments", "message": error}
        try:
            operation = (spec.handler(context, **arguments) if iscoroutinefunction(spec.handler)
                         else asyncio.to_thread(spec.handler, context, **arguments))
            return await asyncio.wait_for(operation, timeout=spec.timeout)
        except TimeoutError:
            return {"error": "tool_timeout", "message": "工具执行超时，请稍后重试。"}
        except ToolRequestError as exc:
            return {"error": "invalid_request", "message": str(exc)}
