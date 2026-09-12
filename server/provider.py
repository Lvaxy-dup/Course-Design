from __future__ import annotations

import asyncio
import json
import ssl

import httpx


class ProviderError(Exception):
    pass


RETRY_DELAY = 1.0


class ChatProvider:
    """OpenAI-compatible chat completions with streamed content and tool calls."""

    def __init__(self, settings):
        self.settings = settings
        self.client = httpx.AsyncClient(
            base_url=settings.api_base + "/", headers={"Authorization": "Bearer " + settings.api_key},
            verify=ssl.create_default_context(), trust_env=False,
            timeout=httpx.Timeout(settings.model_timeout, connect=10, pool=10),
            limits=httpx.Limits(max_connections=settings.max_concurrent + 8, max_keepalive_connections=settings.max_concurrent),
        )

    async def close(self):
        await self.client.aclose()

    def payload(self, messages, tools=None):
        body = {"model": self.settings.model, "messages": messages, "stream": True,
                "max_tokens": self.settings.max_output_tokens, "temperature": 0.15}
        if tools:
            body["tools"] = tools
            body["tool_choice"] = "auto"
        return body

    async def chat(self, messages, tools=None):
        """Yield {"type": "delta", "text"} while the model writes, then one {"type": "message", ...}.

        The final message carries the assembled assistant turn (content, optional reasoning_content
        and tool_calls) so the caller can append it verbatim to the conversation. A failed request is
        retried once, but only if nothing has been yielded yet, so the caller never sees duplicated text.
        """
        body = self.payload(messages, tools)
        for attempt in range(2):
            emitted = False
            try:
                async with self.client.stream("POST", "chat/completions", json=body) as response:
                    if response.status_code != 200:
                        if attempt == 0 and (response.status_code == 429 or response.status_code >= 500):
                            await asyncio.sleep(RETRY_DELAY)
                            continue
                        raise ProviderError(f"模型服务暂时不可用（HTTP {response.status_code}），请稍后重试。")
                    async for event in self._read(response):
                        emitted = True
                        yield event
                return
            except (httpx.HTTPError, KeyError, ValueError) as exc:
                if attempt == 0 and not emitted:
                    await asyncio.sleep(RETRY_DELAY)
                    continue
                raise ProviderError("模型连接中断，请稍后重试。") from exc

    async def _read(self, response):
        content, reasoning, calls, usage = "", "", {}, None
        finished = False
        async for line in response.aiter_lines():
            if not line.startswith("data:"):
                continue
            payload = line[5:].strip()
            if payload == "[DONE]":
                finished = True
                break
            if len(payload) > 1_000_000:
                raise ProviderError("模型返回数据异常。")
            data = json.loads(payload)
            usage = data.get("usage") or usage
            choices = data.get("choices") or []
            if not choices:
                continue
            choice = choices[0]
            delta = choice.get("delta") or {}
            text = delta.get("content")
            if text:
                content += text
                yield {"type": "delta", "text": text}
            if delta.get("reasoning_content"):
                reasoning += delta["reasoning_content"]
            for piece in delta.get("tool_calls") or []:
                slot = calls.setdefault(piece.get("index", len(calls)), {"id": "", "type": "function", "function": {"name": "", "arguments": ""}})
                if piece.get("id"):
                    slot["id"] = piece["id"]
                function = piece.get("function") or {}
                if function.get("name"):
                    slot["function"]["name"] += function["name"]
                if function.get("arguments"):
                    slot["function"]["arguments"] += function["arguments"]
            reason = choice.get("finish_reason")
            if reason == "length":
                raise ProviderError("回答达到长度上限，请缩小问题范围后重试。")
            if reason in {"stop", "tool_calls"}:
                finished = True
        if not finished:
            raise ProviderError("模型连接提前中断，请重试。")
        message = {"role": "assistant", "content": content if content or not calls else None}
        if reasoning:
            message["reasoning_content"] = reasoning
        if calls:
            message["tool_calls"] = [calls[index] for index in sorted(calls)]
        yield {"type": "message", "message": message, "usage": usage}
