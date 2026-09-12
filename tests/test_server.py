from __future__ import annotations

import asyncio
import json
import tempfile
import time
import unittest
import uuid
from dataclasses import replace
from pathlib import Path
from unittest.mock import AsyncMock, patch

from fastapi.testclient import TestClient
from redis.exceptions import ConnectionError as RedisConnectionError
from sqlalchemy.exc import SQLAlchemyError
from sqlalchemy.dialects import postgresql
from sqlalchemy.schema import CreateTable

from server.app import create_app
from server.config import ROOT, Settings
from server.db import Base
from server.limits import Limits
from server.security import csrf_token, issue_session, session_owner
from tests.fake_provider import FakeProvider


def events(response):
    return [json.loads(line[6:]) for line in response.text.splitlines() if line.startswith("data: ")]


class ServerTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix="xh-api-tests-")
        self.settings = Settings(environment="test", session_secret="unit-test-secret-" * 4,
            database_url="sqlite+aiosqlite:///" + (Path(self.temp.name) / "app.db").as_posix(),
            requests_per_minute=100, ip_requests_per_minute=200)
        self.provider = FakeProvider()
        self.app = create_app(self.settings, self.provider)
        self.client = TestClient(self.app)
        self.client.__enter__()
        self.csrf = self.client.get("/api/session").json()["csrf_token"]
        self.headers = {"X-CSRF-Token": self.csrf, "Origin": "http://127.0.0.1:5173"}

    def tearDown(self):
        self.client.__exit__(None, None, None)
        self.temp.cleanup()

    def conversation(self):
        response = self.client.post("/api/conversations", headers=self.headers)
        self.assertEqual(response.status_code, 201)
        return response.json()["id"]

    def ask(self, conv_id, request_id=None, **extra):
        return self.client.post(f"/api/conversations/{conv_id}/stream", headers=self.headers,
            json={"message": "转专业有什么条件？", "request_id": request_id or str(uuid.uuid4()), **extra})

    def test_cookie_and_health_no_secrets(self):
        fresh = TestClient(self.app)
        response = fresh.get("/api/session")
        cookie = response.headers["set-cookie"]
        self.assertIn("HttpOnly", cookie)
        self.assertIn("SameSite=lax", cookie)
        health = self.client.get("/api/health").json()
        self.assertTrue(health["model_configured"])
        self.assertNotIn("api_key", health)
        self.assertNotIn(self.settings.session_secret, self.client.get("/api/health").text)

    def test_readiness_and_metrics_access(self):
        self.assertEqual(self.client.get("/api/ready").json()["status"], "ready")
        self.assertEqual(self.client.get("/api/metrics").status_code, 403)

    def test_small_talk_is_answered_by_the_model_without_tools(self):
        self.provider.direct = True
        frames = events(self.ask(self.conversation(), message="你好！"))
        self.assertEqual(frames[-1]["status"], "completed")
        self.assertEqual(self.provider.calls, 1)
        self.assertFalse(any(f["type"] in {"tool_start", "tool_end", "citation"} for f in frames))
        self.assertEqual(frames[-1]["citations"], [])
        self.assertIn("手册助手", frames[-1]["content"])

    def test_system_prompt_inlines_only_readable_catalog(self):
        agent = self.app.state.agent
        catalog = agent.catalog()
        self.assertIn("student_2026_09", catalog)
        self.assertIn("转专业", catalog)
        self.assertNotIn("teacher_2026", catalog)
        prompt = agent.system()
        self.assertIn(catalog, prompt)
        self.assertNotIn("teacher_2026_", prompt)
        self.assertNotIn("---\nname:", prompt)
        scoped = agent.catalog("shuttle_20260907")
        self.assertIn("shuttle_20260907_schedule", scoped)
        self.assertNotIn("student_2026_09", scoped)

    def test_missing_markers_keep_the_sources_actually_read(self):
        self.provider.omit_markers = True
        result = events(self.ask(self.conversation()))[-1]
        self.assertEqual(result["status"], "completed")
        self.assertEqual([c["section_id"] for c in result["citations"]], ["student_2026_09"])

    def test_prose_before_tool_calls_becomes_status_not_answer(self):
        self.provider.preface = True
        frames = events(self.ask(self.conversation()))
        self.assertIn("我先去读一下原文。", [f["message"] for f in frames if f["type"] == "status"])
        self.assertTrue(frames[-1]["content"].startswith("根据学生手册"))
        self.assertNotIn("我先去读", frames[-1]["content"])

    def test_empty_model_reply_is_a_failed_turn(self):
        self.provider.empty = True
        result = events(self.ask(self.conversation()))[-1]
        self.assertEqual(result["status"], "failed")
        self.assertEqual(self.provider.calls, 2)

    def test_round_budget_forces_a_final_answer_without_tools(self):
        app = create_app(replace(self.settings, max_rounds=1), self.provider)
        with TestClient(app) as client:
            csrf = client.get("/api/session").json()["csrf_token"]
            headers = {"X-CSRF-Token": csrf, "Origin": "http://127.0.0.1:5173"}
            conv_id = client.post("/api/conversations", headers=headers).json()["id"]
            response = client.post(f"/api/conversations/{conv_id}/stream", headers=headers,
                                   json={"message": "转专业有什么条件？", "request_id": str(uuid.uuid4())})
        result = events(response)[-1]
        self.assertEqual(result["status"], "completed")
        self.assertIsNone(self.provider.last_tools)
        self.assertEqual(self.provider.calls, 2)

    def test_csrf_and_origin_required(self):
        self.assertEqual(self.client.post("/api/conversations").status_code, 403)
        self.assertEqual(self.client.post("/api/conversations", headers={**self.headers, "Origin": "https://evil.example"}).status_code, 403)
        self.assertEqual(self.client.post("/api/conversations", headers={**self.headers, "X-CSRF-Token": "forged"}).status_code, 403)

    def test_session_isolation_and_forged_cookie(self):
        conv_id = self.conversation()
        other = TestClient(self.app)
        token = other.get("/api/session").json()["csrf_token"]
        self.assertEqual(other.get(f"/api/conversations/{conv_id}").status_code, 404)
        self.assertEqual(other.get("/api/conversations").json()["conversations"], [])
        self.assertEqual(other.delete(f"/api/conversations/{conv_id}", headers={"X-CSRF-Token": token}).status_code, 409)
        self.assertEqual(other.post(f"/api/conversations/{conv_id}/stop", headers={"X-CSRF-Token": token}).status_code, 404)
        other.cookies.clear()
        other.cookies.set("xh_handbook_session", "forged")
        self.assertEqual(other.get("/api/conversations").status_code, 401)

    def test_stream_persistence_citations_and_feedback(self):
        conv_id = self.conversation()
        response = self.ask(conv_id)
        self.assertEqual(response.status_code, 200)
        self.assertIn("text/event-stream", response.headers["content-type"])
        frames = events(response)
        self.assertEqual(frames[0]["type"], "meta")
        self.assertEqual(frames[-1]["type"], "done")
        self.assertEqual(frames[-1]["status"], "completed")
        self.assertTrue(any(f["type"] == "delta" for f in frames))
        self.assertTrue(any(f["type"] == "tool_end" and f["name"] == "read_section" for f in frames))
        citation = frames[-1]["citations"][0]
        self.assertEqual(citation["section_id"], "student_2026_09")
        stored = self.client.get(f"/api/conversations/{conv_id}").json()
        self.assertFalse(stored["generating"])
        self.assertEqual(len(stored["messages"]), 2)
        message = stored["messages"][-1]
        self.assertEqual(message["content"], frames[-1]["content"])
        self.assertEqual(self.client.post(f"/api/messages/{message['id']}/feedback", headers=self.headers, json={"value": 1}).status_code, 200)
        self.assertEqual(self.client.get(f"/api/conversations/{conv_id}").json()["messages"][-1]["feedback"], 1)
        self.assertEqual(self.app.state.streams, 0)
        self.assertEqual(len(self.app.state.limits.slots), 0)

    def test_duplicate_request_does_not_bill_twice(self):
        conv_id, request_id = self.conversation(), str(uuid.uuid4())
        self.assertEqual(self.ask(conv_id, request_id).status_code, 200)
        previous = self.provider.calls
        self.assertEqual(self.ask(conv_id, request_id).status_code, 409)
        self.assertEqual(previous, self.provider.calls)
        self.assertEqual(len(self.client.get(f"/api/conversations/{conv_id}").json()["messages"]), 2)

    def test_unknown_citation_marker_is_dropped_but_real_sources_are_kept(self):
        self.provider.invalid_citation = True
        result = events(self.ask(self.conversation()))[-1]
        self.assertEqual(result["status"], "completed")
        self.assertNotIn("S999", result["content"])
        self.assertEqual([c["section_id"] for c in result["citations"]], ["student_2026_09"])

    def test_provider_failure_persisted_and_slot_released(self):
        self.provider.error = True
        result = events(self.ask(self.conversation()))[-1]
        self.assertEqual(result["status"], "failed")
        self.assertEqual(len(self.app.state.limits.slots), 0)

    def test_save_failure_is_not_reported_as_a_saved_answer(self):
        conv_id = self.conversation()
        with patch.object(self.app.state.db, "finish_turn", new=AsyncMock(side_effect=RuntimeError("private-db-error"))):
            response = self.ask(conv_id)
        result = events(response)[-1]
        self.assertEqual(result["type"], "done")
        self.assertEqual(result["status"], "failed")
        self.assertFalse(result["saved"])
        self.assertNotIn("private-db-error", response.text)
        self.assertEqual(self.app.state.streams, 0)
        self.assertEqual(self.app.state.local_tasks, {})
        self.assertEqual(len(self.app.state.limits.slots), 0)

    def test_release_failure_does_not_leak_local_generation_state(self):
        with patch.object(self.app.state.limits, "release", new=AsyncMock(side_effect=RuntimeError("private-redis-error"))):
            response = self.ask(self.conversation())
        result = events(response)[-1]
        self.assertEqual(result["status"], "completed")
        self.assertTrue(result["saved"])
        self.assertNotIn("private-redis-error", response.text)
        self.assertEqual(self.app.state.streams, 0)
        self.assertEqual(self.app.state.local_tasks, {})
        self.assertEqual(self.app.state.cleanup_failures, 1)

    def test_save_timeout_has_bounded_cleanup(self):
        async def stalled(*args, **kwargs):
            await asyncio.sleep(60)
        with patch("server.app.FINALIZE_TIMEOUT", .02), patch.object(self.app.state.db, "finish_turn", new=stalled):
            result = events(self.ask(self.conversation()))[-1]
        self.assertFalse(result["saved"])
        self.assertEqual(result["status"], "failed")
        self.assertEqual(self.app.state.streams, 0)
        self.assertEqual(self.app.state.local_tasks, {})

    def test_release_timeout_does_not_invalidate_persisted_answer(self):
        async def stalled(*args, **kwargs):
            await asyncio.sleep(60)
        with patch("server.app.RELEASE_TIMEOUT", .02), patch.object(self.app.state.limits, "release", new=stalled):
            result = events(self.ask(self.conversation()))[-1]
        self.assertTrue(result["saved"])
        self.assertEqual(result["status"], "completed")
        self.assertEqual(self.app.state.streams, 0)
        self.assertEqual(self.app.state.local_tasks, {})

    def test_limit_store_unavailable_fails_closed_before_model_request(self):
        conv_id = self.conversation()
        with patch.object(self.app.state.limits, "rate", new=AsyncMock(side_effect=RedisConnectionError("private-redis-url"))):
            response = self.ask(conv_id)
        self.assertEqual(response.status_code, 503)
        self.assertNotIn("private-redis-url", response.text)
        self.assertEqual(self.provider.calls, 0)

    def test_begin_turn_database_failure_releases_admission(self):
        conv_id = self.conversation()
        with patch.object(self.app.state.db, "begin_turn", new=AsyncMock(side_effect=SQLAlchemyError("private-db-url"))):
            response = self.ask(conv_id)
        self.assertEqual(response.status_code, 503)
        self.assertNotIn("private-db-url", response.text)
        self.assertEqual(self.provider.calls, 0)
        self.assertEqual(len(self.app.state.limits.slots), 0)

    def test_status_probe_failure_stops_stream_with_a_terminal_event(self):
        self.provider.delay = .05
        with patch("server.app.STATUS_POLL_INTERVAL", .01), patch.object(self.app.state.db, "cancelled", new=AsyncMock(side_effect=SQLAlchemyError("private-status-error"))):
            response = self.ask(self.conversation())
        result = events(response)[-1]
        self.assertEqual(result["type"], "done")
        self.assertEqual(result["status"], "failed")
        self.assertNotIn("private-status-error", response.text)
        self.assertEqual(self.app.state.local_tasks, {})
        self.assertEqual(len(self.app.state.limits.slots), 0)

    def test_status_probe_timeout_is_bounded(self):
        self.provider.delay = .1
        async def stalled(*args, **kwargs):
            await asyncio.sleep(60)
        with patch("server.app.STATUS_POLL_INTERVAL", .01), patch("server.app.STATUS_QUERY_TIMEOUT", .02), patch.object(self.app.state.db, "cancelled", new=stalled):
            result = events(self.ask(self.conversation()))[-1]
        self.assertEqual(result["status"], "failed")
        self.assertEqual(self.app.state.streams, 0)

    def test_catalog_access_and_table_response(self):
        result = self.client.get("/api/knowledge/catalog").json()
        self.assertEqual(len(result["items"]), 27)
        self.assertNotIn("teacher_2026", {s["id"] for s in result["sources"]})
        self.assertEqual(self.client.get("/api/knowledge/sections/teacher_2026_17").status_code, 404)
        result = self.client.get("/api/knowledge/sections/shuttle_20260907_schedule").json()
        table = next(b for b in result["blocks"] if b["kind"] == "table")
        self.assertIn("cells", table["table"])
        self.assertEqual(self.client.get("/api/sources/teacher_2026/pdf").status_code, 404)
        self.assertEqual(self.ask(self.conversation(), source_id="teacher_2026").status_code, 403)

    def test_rename_delete_and_validation(self):
        conv_id = self.conversation()
        self.assertEqual(self.client.patch(f"/api/conversations/{conv_id}", headers=self.headers, json={"title": "我的奖学金问题"}).status_code, 200)
        self.assertEqual(self.client.get(f"/api/conversations/{conv_id}").json()["title"], "我的奖学金问题")
        self.assertEqual(self.client.patch(f"/api/conversations/{conv_id}", headers=self.headers, json={"title": " "}).status_code, 422)
        self.assertEqual(self.ask(conv_id, message=" ").status_code, 422)
        self.assertEqual(self.ask(conv_id, message="字" * 4001).status_code, 422)
        self.assertEqual(self.client.delete(f"/api/conversations/{conv_id}", headers=self.headers).status_code, 200)
        self.assertEqual(self.client.get(f"/api/conversations/{conv_id}").status_code, 404)

    def test_global_backpressure(self):
        self.app.state.limits.slots = {str(i): time.time() + 300 for i in range(self.settings.max_concurrent)}
        response = self.ask(self.conversation())
        self.assertEqual(response.status_code, 503)
        self.assertEqual(response.headers["retry-after"], "5")
        self.assertEqual(self.provider.calls, 0)

    def test_payload_size(self):
        response = self.client.post("/api/conversations", headers={**self.headers, "Content-Type": "application/json"}, content="x" * 70000)
        self.assertEqual(response.status_code, 413)

    def test_chunked_payload_size(self):
        response = self.client.post("/api/conversations", headers={**self.headers, "Content-Type": "application/json"},
                                    content=iter([b"x" * 10000 for _ in range(8)]))
        self.assertEqual(response.status_code, 413)

    def test_old_citation_cannot_silently_read_new_revision(self):
        self.assertEqual(self.client.get("/api/knowledge/sections/student_2026_09?revision=old-build").status_code, 409)
        revision = self.app.state.store.revision
        self.assertEqual(self.client.get(f"/api/knowledge/sections/student_2026_09?revision={revision}").status_code, 200)


class InfrastructureTests(unittest.TestCase):
    def test_shared_limits_do_not_use_application_wall_clock(self):
        async def run():
            limits = Limits(Settings())
            limits.redis = AsyncMock()
            limits.redis.eval.return_value = 1
            with patch("server.limits.time.time", side_effect=AssertionError("worker clocks must not control shared limits")):
                self.assertTrue(await limits.rate("worker-user", 4))
                token = await limits.acquire()
                self.assertIsNotNone(token)
                await limits.release(token)
            self.assertEqual(limits.redis.eval.await_count, 2)
        asyncio.run(run())

    def test_signed_session_expiry_and_tampering(self):
        secret = "secret" * 8
        owner, cookie = issue_session(secret)
        self.assertEqual(session_owner(cookie, secret, 30), owner)
        self.assertIsNone(session_owner(cookie + "x", secret, 30))
        self.assertIsNone(session_owner(cookie, secret, -1))
        self.assertNotEqual(csrf_token(owner, secret), csrf_token("another", secret))

    def test_production_requires_shared_infrastructure(self):
        settings = Settings(environment="production", session_secret="x" * 64)
        with self.assertRaises(ValueError): settings.validate()
        replace(settings, database_url="postgresql+asyncpg://user:pass@db/app", redis_url="redis://redis:6379", cookie_secure=True,
                origins=("https://school.example",), api_key="test-only").validate()

    def test_invalid_environment_and_budgets_fail_before_startup(self):
        settings = Settings(session_secret="test" * 16)
        for fields in ({"environment": "prod"}, {"turn_timeout": 0}, {"model_timeout": -1},
                       {"db_pool_size": 0}, {"max_context_chars": 0}, {"max_rounds": True}):
            with self.subTest(fields=fields), self.assertRaises(ValueError):
                replace(settings, **fields).validate()

    def test_postgresql_schema_compiles(self):
        for table in Base.metadata.sorted_tables:
            sql = str(CreateTable(table).compile(dialect=postgresql.dialect()))
            self.assertIn("CREATE TABLE", sql)

    def test_rate_and_concurrency_admission(self):
        async def run():
            limits = Limits(Settings(max_concurrent=4))
            self.assertEqual(await limits.rate("user", 1), True)
            self.assertEqual(await limits.rate("user", 1), False)
            self.assertEqual(await limits.rate("other", 1), True)
            tokens = await asyncio.gather(*(limits.acquire() for _ in range(20)))
            self.assertEqual(sum(t is not None for t in tokens), 4)
            await limits.release(next(t for t in tokens if t))
            self.assertIsNotNone(await limits.acquire())
        asyncio.run(run())
