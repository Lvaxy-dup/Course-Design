"""Deterministic provider for transport tests; never used by the real app factory."""
import asyncio
import json


class FakeProvider:
    def __init__(self, delay=0, invalid_citation=False, error=False):
        self.delay, self.invalid_citation, self.error = delay, invalid_citation, error
        self.calls = 0
        self.gate = None

    async def close(self):
        pass

    async def plan(self, messages, tools):
        self.calls += 1
        if self.gate is not None:
            await self.gate.wait()
        await asyncio.sleep(self.delay)
        results = [m for m in messages if m["role"] == "tool"]
        if not results:
            name, arguments = "list_catalog", {"query": "转专业"}
        elif not any("citation_id" in m["content"] for m in results):
            name, arguments = "read_section", {"section_id": "student_2026_09"}
        else:
            return {"role": "assistant", "content": "查阅完成。"}
        return {"role": "assistant", "content": None, "tool_calls": [{"id": f"call_{len(results)}", "type": "function", "function": {"name": name, "arguments": json.dumps(arguments)}}]}

    async def stream(self, messages):
        from server.provider import ProviderError
        if self.error:
            raise ProviderError("测试模型暂时不可用。")
        text = "根据学生手册，转专业申请需要核对申请条件与办理程序。" + ("[[S999]]" if self.invalid_citation else "[[S1]]")
        for i in range(0, len(text), 4):
            await asyncio.sleep(self.delay)
            yield text[i:i+4]
