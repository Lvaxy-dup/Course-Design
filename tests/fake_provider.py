"""Deterministic provider for transport tests; never used by the real app factory."""
import asyncio
import json


class FakeProvider:
    """Mimics ChatProvider.chat(): streams deltas, then one assembled message.

    Default script: list the catalog, read the transfer policy, then answer with a valid marker.
    Flags switch the script to the edge cases the agent must handle.
    """

    def __init__(self, delay=0, invalid_citation=False, error=False, direct=False, omit_markers=False, empty=False,
                 preface=False, *, tool_call=None, tool_answer="已收到工具结果。", tool_rounds=None):
        self.delay, self.invalid_citation, self.error = delay, invalid_citation, error
        self.direct, self.omit_markers, self.empty, self.preface = direct, omit_markers, empty, preface
        self.calls = 0
        self.gate = None
        self.last_tools = None
        self.tool_call, self.tool_answer = tool_call, tool_answer
        self.last_tool_result = None
        self.tool_rounds = tool_rounds
        self.last_messages = None

    async def close(self):
        pass

    async def chat(self, messages, tools=None):
        from server.provider import ProviderError
        self.calls += 1
        self.last_tools = tools
        self.last_messages = list(messages)
        if self.gate is not None:
            await self.gate.wait()
        await asyncio.sleep(self.delay)
        if self.error:
            raise ProviderError("测试模型暂时不可用。")
        results = [m for m in messages if m["role"] == "tool"]
        if self.empty:
            yield {"type": "message", "message": {"role": "assistant", "content": ""}, "usage": None}
            return
        if self.direct or not tools:
            async for event in self._say("你好呀，我是徐海学生手册助手，想问学籍、奖学金还是班车都可以。"):
                yield event
            return
        if self.tool_rounds is not None:
            round_index = sum(bool(message.get("tool_calls")) for message in messages if message["role"] == "assistant")
            if round_index < len(self.tool_rounds):
                calls = [{"id": f"call_{round_index}_{index}", "type": "function",
                          "function": {"name": name, "arguments": json.dumps(arguments)}}
                         for index, (name, arguments) in enumerate(self.tool_rounds[round_index])]
                yield {"type": "message", "message": {"role": "assistant", "content": None, "tool_calls": calls}}
            else:
                parsed = [json.loads(message["content"]) for message in results]
                self.last_tool_result = parsed[-1]
                answer = self.tool_answer(parsed) if callable(self.tool_answer) else self.tool_answer
                async for event in self._say(answer):
                    yield event
            return
        if self.tool_call is not None:
            if results:
                self.last_tool_result = json.loads(results[-1]["content"])
                async for event in self._say(self.tool_answer):
                    yield event
                return
            name, arguments = self.tool_call
        elif not results:
            name, arguments = "list_catalog", {"query": "转专业"}
        elif not any("citation_id" in m["content"] for m in results):
            name, arguments = "read_section", {"section_id": "student_2026_09"}
        else:
            marker = "[[S999]]" if self.invalid_citation else "" if self.omit_markers else "[[S1]]"
            async for event in self._say("根据学生手册，转专业申请需要核对申请条件与办理程序。" + marker):
                yield event
            return
        call = {"id": f"call_{len(results)}", "type": "function", "function": {"name": name, "arguments": json.dumps(arguments)}}
        content = None
        if self.preface:
            content = "我先去读一下原文。"
            yield {"type": "delta", "text": content}
        yield {"type": "message", "message": {"role": "assistant", "content": content, "tool_calls": [call]}, "usage": {"prompt_tokens": 10, "completion_tokens": 5}}

    async def _say(self, text):
        for i in range(0, len(text), 4):
            await asyncio.sleep(self.delay)
            yield {"type": "delta", "text": text[i:i + 4]}
        yield {"type": "message", "message": {"role": "assistant", "content": text}, "usage": {"prompt_tokens": 10, "completion_tokens": 5}}
