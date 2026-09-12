"""Fault injection and multi-worker invariants, without external services."""
from __future__ import annotations

import asyncio
import tempfile
import time
import unittest
import uuid
from pathlib import Path
from unittest.mock import patch

from sqlalchemy import select, update
from sqlalchemy.dialects import postgresql

from server.config import Settings
from server.db import Conversation, Database


class DatabaseLeaseTests(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix="xh-lease-")
        settings = Settings(database_url="sqlite+aiosqlite:///" + (Path(self.temp.name) / "lease.db").as_posix())
        self.worker_a = Database(settings)
        self.worker_b = Database(settings)
        await self.worker_a.initialize()
        self.owner = "lease-test-owner"
        self.conv = (await self.worker_a.create_conversation(self.owner))["id"]

    async def asyncTearDown(self):
        await self.worker_a.close()
        await self.worker_b.close()
        self.temp.cleanup()

    async def test_worker_clock_skew_does_not_expire_active_lease(self):
        request_id = str(uuid.uuid4())
        now = time.time()
        with patch("server.db.time.time", return_value=now - 86400):
            self.assertIsNotNone(await self.worker_a.begin_turn(self.owner, self.conv, request_id, "Question", 60))
        with patch("server.db.time.time", return_value=now + 86400):
            await self.worker_b.recover_expired(self.owner, self.conv)
        row = await self.worker_a.get(self.owner, self.conv)
        self.assertTrue(row["generating"])
        async with self.worker_a.sessions() as session:
            lease = await session.get(Conversation, self.conv)
            self.assertGreater(lease.lease_until, now + 50)
            self.assertLess(lease.lease_until, now + 70)

    async def test_only_one_worker_can_start_the_same_conversation(self):
        ids = [str(uuid.uuid4()), str(uuid.uuid4())]
        results = await asyncio.gather(
            self.worker_a.begin_turn(self.owner, self.conv, ids[0], "First", 60),
            self.worker_b.begin_turn(self.owner, self.conv, ids[1], "Second", 60),
        )
        self.assertEqual(sum(result is not None for result in results), 1)
        messages = (await self.worker_a.messages(self.owner, self.conv))["messages"]
        self.assertEqual(len(messages), 2)

    async def test_stale_finisher_cannot_overwrite_recovered_message_or_unlock_new_turn(self):
        old, new = str(uuid.uuid4()), str(uuid.uuid4())
        await self.worker_a.begin_turn(self.owner, self.conv, old, "Old question", 60)
        async with self.worker_a.sessions.begin() as session:
            await session.execute(update(Conversation).where(Conversation.id == self.conv).values(lease_until=0))
        await self.worker_b.recover_expired(self.owner, self.conv)
        self.assertIsNotNone(await self.worker_b.begin_turn(self.owner, self.conv, new, "New question", 60))
        self.assertFalse(await self.worker_a.finish_turn(self.conv, old, "Late answer", "completed", [], []))
        self.assertTrue((await self.worker_a.get(self.owner, self.conv))["generating"])
        messages = (await self.worker_a.messages(self.owner, self.conv))["messages"]
        old_answer = next(m for m in messages if m["role"] == "assistant" and m["status"] == "failed")
        self.assertNotEqual(old_answer["content"], "Late answer")
        self.assertTrue(await self.worker_b.finish_turn(self.conv, new, "New answer", "completed", [], []))
        self.assertFalse((await self.worker_a.get(self.owner, self.conv))["generating"])

    async def test_expired_lease_cannot_commit_even_before_recovery(self):
        turn = str(uuid.uuid4())
        await self.worker_a.begin_turn(self.owner, self.conv, turn, "Question", 60)
        async with self.worker_a.sessions.begin() as session:
            await session.execute(update(Conversation).where(Conversation.id == self.conv).values(lease_until=0))
        self.assertFalse(await self.worker_a.finish_turn(self.conv, turn, "Expired answer", "completed", [], []))

    async def test_postgresql_lease_expression_uses_database_clock(self):
        with patch.object(self.worker_a.engine.sync_engine, "dialect", postgresql.dialect()):
            statement = select(self.worker_a.epoch()).compile(dialect=postgresql.dialect())
            self.assertIn("clock_timestamp()", str(statement))
