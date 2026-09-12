"""Run an explicitly requested, small provider check without printing credentials."""
import asyncio
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from server.config import Settings
from server.provider import ChatProvider


async def main():
    settings = Settings.load()
    provider = ChatProvider(settings)
    try:
        response = await provider.client.get("models")
        models = response.json().get("data", []) if response.status_code == 200 else []
        print(json.dumps({"configured": bool(settings.api_key), "model": settings.model, "models_status": response.status_code,
                          "configured_model_listed": any(m.get("id") == settings.model for m in models),
                          "listed_models": [m.get("id") for m in models]}, ensure_ascii=False))
        from handbook.tools import TOOL_DEFINITIONS
        spec = TOOL_DEFINITIONS[0]
        tools = [{"type": "function", "function": {"name": spec["name"], "description": spec["description"], "parameters": spec["input_schema"]}}]
        planned = None
        async for event in provider.chat([{"role": "user", "content": "请调用 list_catalog 查看转专业目录。"}], tools):
            if event["type"] == "message":
                planned = event
        print(json.dumps({"tool_names": [c["function"]["name"] for c in planned["message"].get("tool_calls", [])],
                          "usage": planned.get("usage")}, ensure_ascii=False))
        text = ""
        async for event in provider.chat([{"role": "user", "content": "仅回复 OK"}]):
            if event["type"] == "delta":
                text += event["text"]
        print(json.dumps({"stream_ok": True, "response": text[:100]}, ensure_ascii=False))
    finally:
        await provider.close()


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    asyncio.run(main())
