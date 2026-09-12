from __future__ import annotations

import asyncio
import json
import ssl

import httpx


class ProviderError(Exception):
    pass


class ChatProvider:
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

    def payload(self, messages, stream=False):
        return {"model": self.settings.model, "messages": messages, "stream": stream,
                "max_tokens": self.settings.max_output_tokens, "temperature": 0.15}

    async def plan(self, messages, tools):
        body = {**self.payload(messages), "tools": tools, "tool_choice": "auto", "max_tokens": 1800}
        try:
            response = await self.client.post("chat/completions", json=body)
            if response.status_code != 200:
                raise ProviderError(f"模型服务暂时不可用（HTTP {response.status_code}），请稍后重试。")
            data = response.json()
            return data["choices"][0]["message"]
        except (httpx.HTTPError, KeyError, ValueError) as exc:
            raise ProviderError("模型连接超时或返回格式异常，请稍后重试。") from exc

    async def stream(self, messages):
        body = self.payload(messages, True)
        try:
            async with self.client.stream("POST", "chat/completions", json=body) as response:
                if response.status_code != 200:
                    raise ProviderError(f"模型服务暂时不可用（HTTP {response.status_code}），请稍后重试。")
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
                    choices = data.get("choices", [])
                    if choices:
                        choice = choices[0]
                        content = choice.get("delta", {}).get("content")
                        if content:
                            yield content
                        if choice.get("finish_reason") == "length":
                            raise ProviderError("回答达到长度上限，请缩小问题范围后重试。")
                        if choice.get("finish_reason") == "stop":
                            finished = True
                if not finished:
                    raise ProviderError("模型连接提前中断，请重试。")
        except (httpx.HTTPError, KeyError, ValueError) as exc:
            raise ProviderError("模型连接中断，请稍后重试。") from exc
