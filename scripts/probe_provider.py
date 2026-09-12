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
        planning = await provider.client.post("chat/completions", json={
            **provider.payload([{"role": "user", "content": "请调用 list_catalog 查看转专业目录。"}]),
            "tools": [{"type": "function", "function": {"name": spec["name"], "description": spec["description"], "parameters": spec["input_schema"]}}],
        })
        plan_data = planning.json() if planning.status_code == 200 else {}
        msg = (plan_data.get("choices") or [{}])[0].get("message", {})
        print(json.dumps({"plan_status": planning.status_code, "returned_model": plan_data.get("model"),
                          "tool_names": [c.get("function", {}).get("name") for c in msg.get("tool_calls", [])]}, ensure_ascii=False))
        text = ""
        async for piece in provider.stream([{"role": "user", "content": "仅回复 OK"}]):
            text += piece
        print(json.dumps({"stream_ok": True, "response": text[:100]}, ensure_ascii=False))
    finally:
        await provider.close()


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    asyncio.run(main())
