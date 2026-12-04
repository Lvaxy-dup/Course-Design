from __future__ import annotations

import hashlib
import json
import tempfile
import unittest
from datetime import datetime
from pathlib import Path
from threading import Event
from unittest.mock import Mock, patch

from handbook.store import KnowledgeStore
from server.tools import ToolContext, ToolRegistry, ToolSpec, default_registry
from server.tools.registry import ToolRequestError

SHUTTLE_SOURCE = "shuttle_20260907"
SCHEMA = {
    "type": "object", "additionalProperties": False, "required": ["limit"],
    "properties": {
        "limit": {"type": "integer", "minimum": 1, "maximum": 20},
        "ratio": {"type": "number", "minimum": 0, "maximum": 1},
        "tag": {"type": "string", "minLength": 1, "maxLength": 3},
        "day": {"type": "string", "enum": ["weekday", "weekend"]},
        "active": {"type": "boolean"},
        "items": {"type": "array", "items": {"type": "string"}},
        "filters": {"type": "object", "additionalProperties": False, "properties": {"name": {"type": "string"}}},
    },
}


class ToolRegistryTests(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        self.registry = ToolRegistry()
        self.context = ToolContext(Mock(spec=KnowledgeStore))
        self.handler = Mock(return_value={"count": 2})
        self.spec = ToolSpec("test_lookup", "查找测试内容", SCHEMA, "测试", handler=self.handler)
        self.registry.register(self.spec)

    async def test_registration_and_client_allowlist(self):
        client = ToolSpec("client_lookup", "手机查询", SCHEMA, "手机", location="client", handler=self.handler)
        self.registry.register(client)
        self.assertIs(self.registry.get("test_lookup"), self.spec)
        self.assertIsNone(self.registry.get("missing"))
        with self.assertRaises(ValueError):
            self.registry.register(self.spec)
        with self.assertRaises(ValueError):
            self.registry.register(ToolSpec("", "", SCHEMA, "测试"))

        for allowlist, expected in ((None, [self.spec.name]), ([], [self.spec.name]),
                                    (["missing", client.name], [self.spec.name, client.name])):
            with self.subTest(allowlist=allowlist):
                specs = self.registry.openai_specs(allowlist)
                self.assertEqual([item["function"]["name"] for item in specs], expected)
                self.assertEqual(specs[0], {"type": "function", "function": {
                    "name": self.spec.name, "description": self.spec.description, "parameters": SCHEMA,
                }})
        for name in (client.name, "missing"):
            self.assertEqual((await self.registry.execute(name, {"limit": 2}, self.context))["error"], "unknown_tool")
        self.handler.assert_not_called()

    async def test_validate_arguments_before_execution(self):
        valid = {"limit": 2, "ratio": 0.5, "tag": "abc", "day": "weekday", "active": False,
                 "items": ["测试"], "filters": {"name": "测试"}}
        self.assertIsNone(self.registry.validate_arguments(self.spec, valid))
        invalid = [
            [], None, {}, {"limit": None}, {**valid, "extra": 1}, {"limit": "2"}, {"limit": 2.0},
            {"limit": True}, {"limit": False}, {"limit": 0}, {"limit": 21},
            {**valid, "ratio": True}, {**valid, "ratio": -0.1}, {**valid, "ratio": float("nan")},
            {**valid, "tag": ""}, {**valid, "tag": "long"}, {**valid, "day": "holiday"},
            {**valid, "active": 1}, {**valid, "items": {}}, {**valid, "items": [0]},
            {**valid, "filters": []}, {**valid, "filters": {"extra": True}},
        ]
        for arguments in invalid:
            with self.subTest(arguments=arguments):
                result = await self.registry.execute(self.spec.name, arguments, self.context)
                self.assertEqual(result["error"], "invalid_arguments")
                self.assertTrue(result["message"])
        self.handler.assert_not_called()
        self.assertEqual(await self.registry.execute(self.spec.name, valid, self.context), {"count": 2})
        self.handler.assert_called_once_with(self.context, **valid)

    async def test_optional_nulls_are_removed_without_mutating_model_arguments(self):
        schema = {**SCHEMA, "properties": {**SCHEMA["properties"], "items": {
            "type": "array", "items": SCHEMA["properties"]["filters"],
        }}}
        spec = ToolSpec("lookup_optional", "测试空参数", schema, "测试", handler=self.handler)
        self.registry.register(spec)
        arguments = {"limit": 2, "tag": None, "active": False, "filters": {"name": None}, "items": [{"name": None}]}
        self.assertIsNone(self.registry.validate_arguments(spec, arguments))
        await self.registry.execute(spec.name, arguments, self.context)
        self.handler.assert_called_once_with(self.context, limit=2, active=False, filters={}, items=[{}])
        self.assertEqual(arguments["filters"], {"name": None})
        self.assertIn("tag", arguments)
        self.assertIsNotNone(self.registry.validate_arguments(spec, {"limit": None}))
        self.assertIsNotNone(self.registry.validate_arguments(spec, {"limit": 1, "unknown": None}))

    async def test_all_client_specs_are_opt_in_and_confirmations_are_declared(self):
        registry = default_registry()
        expected = {
            "get_my_courses", "get_next_course", "get_exams", "get_grades", "get_academic_ranking",
            "get_charging_status", "find_free_rooms", "get_teaching_evaluations", "query_course_selection",
            "get_social_availability", "adjust_course_schedule", "set_course_reminder",
        }
        confirmations = {"adjust_course_schedule", "set_course_reminder"}
        public = {"list_catalog", "read_section", "search_text", "next_shuttle"}
        names = lambda allowed=None: {item["function"]["name"] for item in registry.openai_specs(allowed)}
        self.assertEqual(names(), public)
        self.assertEqual(names(["get_my_courses"]), public | {"get_my_courses"})
        self.assertEqual(names(expected), public | expected)
        for name in expected:
            spec = registry.get(name)
            self.assertEqual(spec.location, "client")
            self.assertIsNone(spec.handler)
            self.assertFalse(spec.input_schema["additionalProperties"])
            self.assertEqual(spec.requires_confirmation, name in confirmations)
            if name in confirmations:
                self.assertEqual(spec.timeout, 120.0)
        adjustment = registry.get("adjust_course_schedule")
        self.assertEqual(adjustment.input_schema["required"], ["action", "week", "course_name"])
        self.assertIsNone(registry.validate_arguments(adjustment, {"action": "cancel", "week": 1, "course_name": "示例课"}))
        self.assertIsNotNone(registry.validate_arguments(adjustment, {"action": "cancel", "week": 1, "course_name": None}))
        courses = registry.get("get_my_courses")
        for invalid in ({"date": "2026-02-30"}, {"date": "20261204"}, {"week": True}, {"weekday": 8}, {"course_query": "课" * 61}):
            with self.subTest(invalid=invalid):
                self.assertIsNotNone(registry.validate_arguments(courses, invalid))
        self.assertIsNone(registry.validate_arguments(courses, {"date": "2026-12-04", "week": 15}))
        self.assertIsNotNone(registry.validate_arguments(registry.get("get_next_course"), {"as_of_time": "24:00"}))

    async def test_sync_tool_timeout_returns_an_error(self):
        release = Event()

        def slow_handler(context, **arguments):
            release.wait()
            return {"finished": True}

        self.registry.register(ToolSpec("slow_lookup", "", SCHEMA, "测试", timeout=0.02, handler=slow_handler))
        try:
            error = await self.registry.execute("slow_lookup", {"limit": 1}, self.context)
            self.assertEqual(error, {"error": "tool_timeout", "message": "工具执行超时，请稍后重试。"})
        finally:
            release.set()

    async def test_only_known_business_errors_are_returned_to_model(self):
        self.handler.side_effect = ToolRequestError("参数超出可查询范围。")
        self.assertEqual(await self.registry.execute(self.spec.name, {"limit": 1}, self.context),
                         {"error": "invalid_request", "message": "参数超出可查询范围。"})
        self.handler.side_effect = ValueError("internal secret detail")
        with self.assertRaises(ValueError):
            await self.registry.execute(self.spec.name, {"limit": 1}, self.context)

    async def test_handbook_adapter_bounds_reads_and_enforces_scope(self):
        registry = default_registry()
        store = self.context.store
        store.sections = {"public_section": {"source_id": "student"}, "other_section": {"source_id": "other"}}
        store.read_section.return_value = {"blocks": []}
        store.list_catalog.return_value = {"items": []}
        store.search_text.return_value = {"matches": []}
        context = ToolContext(store, source_id="student")
        await registry.execute("read_section", {"section_id": "public_section", "max_chars": 24000}, context)
        store.read_section.assert_called_once_with(section_id="public_section", max_chars=12000)
        for name in ("list_catalog", "search_text"):
            await registry.execute(name, {"source_id": "other", "query": "测试"}, context)
            getattr(store, name).assert_called_once_with(source_id="student", query="测试")
        blocked = await registry.execute("read_section", {"section_id": "other_section"}, context)
        self.assertEqual(blocked["error"], "out_of_scope")
        self.assertEqual(store.read_section.call_count, 1)


class ShuttleTests(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        root = Path(directory.name)
        source = {"id": SHUTTLE_SOURCE, "effective_from": "2026-09-07", "effective_until": "2026-10-07"}

        def row(time, origin, destination, day_type="weekday"):
            return {"source_id": SHUTTLE_SOURCE, "departure_time": time, "day_type": day_type,
                    "origin": origin, "destination": destination, "vehicles": 2,
                    "effective_from": source["effective_from"], "effective_until": source["effective_until"]}

        artifacts = {}
        for name, data in {
            "catalog.json": {"sources": [source], "sections": []},
            "shuttle.json": [
                row("16:20", "文昌", "大学路"),
                row("09:30", "大学路", "文昌", "weekend_or_holiday"),
                row("08:30", "文昌", "大学路"),
                row("12:00", "文昌", "大学路", "weekend_or_holiday"),
                row("14:00", "大学路", "文昌"),
            ],
        }.items():
            encoded = json.dumps(data).encode()
            (root / name).write_bytes(encoded)
            artifacts[name] = hashlib.sha256(encoded).hexdigest()
        (root / "build_manifest.json").write_text(json.dumps({"knowledge_revision": "test", "artifacts": artifacts}),
                                                 encoding="utf-8")
        self.store = KnowledgeStore(root, allowed_source_ids=[SHUTTLE_SOURCE])
        self.registry = default_registry()

    async def lookup(self, **arguments):
        return await self.registry.execute("next_shuttle", arguments, ToolContext(self.store))

    async def test_direction_alias_sort_limit_and_summary(self):
        result = await self.lookup(origin="文昌校区", as_of="2026-09-08", after_time="08:30", limit=1)
        self.assertEqual(result["title"], "文昌 → 大学路 班车时刻")
        self.assertEqual(result["date_status"], "in_range")
        self.assertEqual(result["day_type"], "weekday")
        self.assertEqual(result["total_upcoming"], 2)
        self.assertEqual((result["first_departure"], result["last_departure"]), ("08:30", "16:20"))
        self.assertEqual(result["departures"], [{"departure_time": "08:30", "origin": "文昌",
                                                "destination": "大学路", "vehicles": 2, "day_type": "weekday"}])
        late = await self.lookup(origin="大学路校区", as_of="2026-09-08", after_time="23:59")
        self.assertEqual(late["total_upcoming"], 0)
        self.assertEqual(late["departures"], [])
        self.assertEqual(late["last_departure"], "14:00")

    async def test_automatic_weekend_both_directions_and_explicit_override(self):
        result = await self.lookup(as_of="2026-09-12")
        self.assertEqual(result["after_time"], "00:00")
        self.assertEqual(result["day_type"], "weekend")
        self.assertEqual([row["origin"] for row in result["departures"]], ["大学路", "文昌"])
        self.assertEqual([row["day_type"] for row in result["departures"]], ["weekend", "weekend"])
        self.assertIn("按查询日期推算", result["day_type_note"])
        self.assertIn("调休以学校通知为准", result["day_type_note"])
        override = await self.lookup(as_of="2026-09-12", day_type="weekday")
        self.assertEqual([row["departure_time"] for row in override["departures"]], ["08:30", "14:00", "16:20"])

    async def test_today_uses_china_time_for_date_and_after_time(self):
        with patch("server.tools.shuttle.datetime", wraps=datetime) as clock:
            clock.now.side_effect = lambda tz: datetime(2026, 9, 8, 14, 0, tzinfo=tz)
            result = await self.lookup()
            zone = clock.now.call_args.args[0]
        self.assertEqual(zone.utcoffset(None).total_seconds(), 8 * 3600)
        self.assertEqual((result["as_of"], result["after_time"]), ("2026-09-08", "14:00"))
        self.assertEqual([row["departure_time"] for row in result["departures"]], ["14:00", "16:20"])

    async def test_shuttle_accepts_nulls_as_omitted_parameters(self):
        result = await self.lookup(as_of="2026-09-12", origin=None, day_type=None, after_time=None, limit=None)
        self.assertEqual(result, await self.lookup(as_of="2026-09-12"))

    async def test_dates_respect_inclusive_validity_and_warn_when_outside(self):
        for query_date, status in (("2026-09-06", "not_yet_effective"), ("2026-09-07", "in_range"),
                                   ("2026-10-07", "in_range"), ("2026-10-08", "expired")):
            with self.subTest(query_date=query_date):
                result = await self.lookup(as_of=query_date)
                self.assertEqual(result["date_status"], status)
                self.assertEqual((result["effective_from"], result["effective_until"]), ("2026-09-07", "2026-10-07"))
                self.assertTrue(result["departures"])
                if status == "in_range":
                    self.assertNotIn("warning", result)
                else:
                    for text in ("2026-09-07", "2026-10-07", "历史参考", "学校最新通知"):
                        self.assertIn(text, result["warning"])
                    if status == "expired":
                        self.assertIn("过期", result["warning"])

    async def test_scope_blocks_file_read(self):
        blocked_store = KnowledgeStore(self.store.root, allowed_source_ids=[])
        for context in (ToolContext(self.store, "student_2026"), ToolContext(blocked_store)):
            with patch.object(context.store, "load_shuttle") as load:
                result = await self.registry.execute("next_shuttle", {}, context)
            self.assertEqual(result, {"error": "out_of_scope", "message": "当前选择的资料范围不包含班车运行表。"})
            load.assert_not_called()

    async def test_invalid_parameters_and_unavailable_data(self):
        for arguments in ({"origin": "东门"}, {"after_time": "24:00"}, {"after_time": "8:30"},
                          {"as_of": "2026-02-30"}, {"as_of": "20260908"}):
            with self.subTest(arguments=arguments):
                self.assertEqual((await self.lookup(**arguments))["error"], "invalid_request")
        for arguments in ({"day_type": "holiday"}, {"limit": 21}, {"limit": True}):
            self.assertEqual((await self.lookup(**arguments))["error"], "invalid_arguments")
        for error in (FileNotFoundError, None):
            with patch.object(self.store, "load_shuttle", return_value=[], side_effect=error):
                self.assertEqual((await self.lookup())["error"], "knowledge_unavailable")


class EvalSuiteSchemaTests(unittest.TestCase):
    def test_eval_cases_cover_all_categories_and_validate_against_schemas(self):
        from scripts.eval_suite import ALL_CLIENT_TOOLS, EVAL_CASES, SYNTHETIC_PHONE_RESULTS, main as eval_main
        from server.app import ClientToolResultItem

        registry = default_registry()
        self.assertGreaterEqual(len(EVAL_CASES), 50)
        self.assertEqual(len({case.id for case in EVAL_CASES}), len(EVAL_CASES))
        covered_tools: set[str] = set()
        for case in EVAL_CASES:
            for round_calls in case.planned_rounds:
                for name, arguments in round_calls:
                    spec = registry.get(name)
                    self.assertIsNotNone(spec, f"Unknown tool {name} in {case.id}")
                    _, error = registry.prepare_arguments(spec, arguments)
                    self.assertIsNone(error, f"Invalid arguments in {case.id} for {name}: {error}")
                    covered_tools.add(name)
        for client_tool in ALL_CLIENT_TOOLS:
            self.assertIn(client_tool, covered_tools)
            validated = ClientToolResultItem(call_id="call-1", result=SYNTHETIC_PHONE_RESULTS[client_tool])
            self.assertEqual(validated.call_id, "call-1")
        self.assertEqual(eval_main(["--live", "--base", "https://chat.lovexh.me"]), 2)
