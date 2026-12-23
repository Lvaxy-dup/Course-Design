"""Model transport contract without an external provider."""
import json
import unittest
from unittest.mock import patch

import httpx

from server.config import Settings
from server.provider import ChatProvider, ProviderError


def stream(*events):
    return httpx.Response(200, text=": heartbeat\n\n" + "".join(
        "data: " + (event if isinstance(event, str) else json.dumps(event)) + "\n\n"
        for event in events))


def delta(data, reason=None):
    return {"choices": [{"delta": data, "finish_reason": reason}]}


class ProviderStreamTests(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        self.provider = ChatProvider(Settings(api_base="https://example.invalid"))
        await self.provider.close()
        self.queue = []
        self.requests = []

        def handle(request):
            self.requests.append(json.loads(request.content))
            return self.queue.pop(0)

        self.provider.client = httpx.AsyncClient(base_url="https://example.invalid/",
                                                  transport=httpx.MockTransport(handle))
        self.addAsyncCleanup(self.provider.close)
        zero = patch("server.provider.RETRY_DELAY", 0)
        zero.start()
        self.addCleanup(zero.stop)

    async def collect(self, tools=None):
        return [event async for event in self.provider.chat([{"role": "user", "content": "demo"}], tools)]

    async def test_interleaved_fragments(self):
        self.queue.append(stream(
            delta({"tool_calls": [{"index": 1, "id": "b", "function": {"name": "second", "arguments": "{}"}},
                                  {"index": 0, "id": "a", "function": {"name": "get_", "arguments": "{"}}]}),
            delta({"tool_calls": [{"index": 0, "function": {"name": "exams", "arguments": "}"}}]}, "tool_calls"),
            {"choices": [], "usage": {"prompt_tokens": 11}}, "[DONE]"))
        events = await self.collect([{"type": "function"}])
        msg = events[-1]["message"]
        self.assertEqual(self.requests[0]["tool_choice"], "auto")
        self.assertIsNone(msg["content"])
        self.assertEqual([c["id"] for c in msg["tool_calls"]], ["a", "b"])
        self.assertEqual(msg["tool_calls"][0]["function"], {"name": "get_exams", "arguments": "{}"})
        self.assertEqual(events[-1]["usage"]["prompt_tokens"], 11)

    async def test_busy_before_output_can_retry(self):
        self.queue.extend([httpx.Response(429), stream(delta({"content": "ok"}, "stop"))])
        self.assertEqual((await self.collect())[-1]["message"]["content"], "ok")
        self.assertEqual(len(self.requests), 2)
        self.assertNotIn("tools", self.requests[0])

    async def test_partial_answer_is_not_replayed(self):
        self.queue.append(stream(delta({"content": "partial"}), "{"))
        with self.assertRaises(ProviderError):
            await self.collect()
        self.assertEqual(len(self.requests), 1)

    async def test_fail_closed(self):
        for response in [stream(delta({"content": "unfinished"})), stream(delta({}, "length")),
                         httpx.Response(403), stream("x" * 1000001)]:
            with self.subTest(status=response.status_code):
                self.queue.append(response)
                with self.assertRaises(ProviderError):
                    await self.collect()
                self.assertEqual(self.queue, [])
