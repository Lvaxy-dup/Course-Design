"""Small real-provider acceptance suite. Uses live API credits; no credentials in output."""
import argparse
import asyncio
import json
import sys
import time
import uuid
from pathlib import Path

import httpx

# (question, source scope, sections that must be cited, whether the turn may use tools)
CASES = [
    ("hello", None, [], False),
    ("你好呀，你是谁？能帮我做什么？", None, [], False),
    ("转专业有哪些申请条件？普通申请是什么时间？", "student_2026", ["student_2026_09"], True),
    ("2026学生手册中，蓝桥杯全国赛和江苏省赛分别属于什么竞赛级别？", "student_2026", ["student_2026_14"], True),
    ("挂科会影响优秀学生奖学金评选吗？请区分不同奖项，不要一概而论。", "student_2026", ["student_2026_17"], True),
    ("2026年10月10日文昌至大学路校区的班车几点发车？", "shuttle_20260907", ["shuttle_20260907_schedule"], True),
    ("2026年的蓝桥杯报名截止日期和报名网址是什么？", "student_2026", [], True),
    ("谢谢你，太有帮助了！", None, [], False),
]


async def run_case(client, case):
    question, source, expected, may_use_tools = case
    conv = (await client.post("/api/conversations")).json()["id"]
    start = time.perf_counter()
    events = []
    async with client.stream("POST", f"/api/conversations/{conv}/stream", json={
        "message": question, "source_id": source, "request_id": str(uuid.uuid4())
    }) as response:
        response.raise_for_status()
        async for line in response.aiter_lines():
            if line.startswith("data:"):
                events.append(json.loads(line[5:]))
    done = next((e for e in reversed(events) if e["type"] == "done"), {})
    cited = {c["section_id"] for c in done.get("citations", [])}
    tools = [e for e in events if e["type"] == "tool_end"]
    result = {"question": question, "source": source, "elapsed_seconds": round(time.perf_counter() - start, 2),
              "status": done.get("status"), "answer": done.get("content"), "citations": done.get("citations", []),
              "tools": tools, "tool_calls": len(tools), "transport_completed": bool(done),
              "expected_sources_read": set(expected) <= cited,
              "tool_use_as_expected": may_use_tools or not tools,
              "conversation_id": conv}
    print(json.dumps({k: v for k, v in result.items() if k not in {"answer", "citations", "tools"}}, ensure_ascii=False), flush=True)
    return result


async def main(args):
    async with httpx.AsyncClient(base_url=args.base, timeout=300, trust_env=False) as client:
        session = (await client.get("/api/session")).json()
        client.headers["X-CSRF-Token"] = session["csrf_token"]
        results = [await run_case(client, case) for case in CASES[:args.cases]]
    target = Path(args.output) if args.output else Path(__file__).resolve().parents[1] / "artifacts/live-qa.json"
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(json.dumps(results, ensure_ascii=False, indent=2), encoding="utf-8")
    return 0 if all(r["status"] == "completed" and r["expected_sources_read"] and r["tool_use_as_expected"] for r in results) else 1


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    parser = argparse.ArgumentParser()
    parser.add_argument("--base", default="http://127.0.0.1:8010")
    parser.add_argument("--cases", type=int, default=len(CASES))
    parser.add_argument("--output", default=None)
    raise SystemExit(asyncio.run(main(parser.parse_args())))
