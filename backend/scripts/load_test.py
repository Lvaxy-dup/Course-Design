"""Real localhost HTTP load with a fake model. No Docker, API credits or user DB."""
from __future__ import annotations

import asyncio
import json
import socket
import statistics
import sys
import tempfile
import time
import uuid
from pathlib import Path

import httpx
import uvicorn

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
from server.app import create_app
from server.config import Settings
from tests.fake_provider import FakeProvider


def summary(times):
    ordered = sorted(times)
    return {"count": len(times), "p50_ms": round(statistics.median(times) * 1000, 2),
            "p95_ms": round(ordered[min(len(times)-1, int(len(times)*.95))] * 1000, 2), "max_ms": round(max(times)*1000, 2)}


async def wait_idle(app, timeout=8):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if not app.state.streams and not app.state.limits.slots:
            return
        await asyncio.sleep(.05)
    raise AssertionError("Generation resources were not released")


async def benchmark(base, app):
    async with httpx.AsyncClient(base_url=base, timeout=90, trust_env=False, limits=httpx.Limits(max_connections=150)) as client:
        csrf = (await client.get("/api/session")).json()["csrf_token"]
        client.headers["X-CSRF-Token"] = csrf
        gate = asyncio.Semaphore(100)
        times = []
        async def read(i):
            async with gate:
                begin = time.perf_counter()
                path = "/api/knowledge/catalog" if i % 2 else "/api/knowledge/sections/student_2026_09"
                response = await client.get(path)
                response.raise_for_status()
                times.append(time.perf_counter()-begin)
        begin = time.perf_counter()
        await asyncio.gather(*(read(i) for i in range(500)))
        elapsed = time.perf_counter()-begin
        report = {"read_http": {**summary(times), "concurrency":100, "elapsed_seconds":round(elapsed,2), "requests_per_second":round(500/elapsed,2)}}
        print(json.dumps(report, ensure_ascii=False), flush=True)

        # Provision in distinct sessions to avoid conflating creation limits with admission tests.
        visitors = []
        for _ in range(64):
            visitor = httpx.AsyncClient(base_url=base, timeout=90, trust_env=False,
                                        limits=httpx.Limits(max_keepalive_connections=0))
            token = (await visitor.get("/api/session")).json()["csrf_token"]
            visitor.headers["X-CSRF-Token"] = token
            response = await visitor.post("/api/conversations")
            response.raise_for_status()
            visitors.append((visitor, response.json()["id"]))
        durations = []
        barrier = asyncio.Event()
        app.state.agent.provider.gate = barrier
        begin = time.perf_counter()
        async def generate(visitor, conversation):
            started = time.perf_counter()
            response = await visitor.post(f"/api/conversations/{conversation}/stream", json={"message":"转专业条件", "request_id":str(uuid.uuid4())})
            if response.status_code == 503:
                return "backpressure"
            response.raise_for_status()
            frames = [json.loads(line[6:]) for line in response.text.splitlines() if line.startswith("data: ")]
            if not frames or frames[-1]["type"] != "done" or frames[-1]["status"] != "completed":
                raise AssertionError("Missing or unsuccessful terminal frame")
            saved = (await visitor.get(f"/api/conversations/{conversation}")).json()
            if len(saved["messages"]) != 2 or saved["generating"]:
                raise AssertionError("Turn did not persist as one message pair")
            durations.append(time.perf_counter()-started)
            return "completed"
        tasks = [asyncio.create_task(generate(*visitor)) for visitor in visitors]
        try:
            deadline = time.monotonic() + 30
            while app.state.total_turns + sum(task.done() for task in tasks) < 64:
                if time.monotonic() > deadline:
                    raise AssertionError("Not all admission decisions arrived within 30 seconds")
                await asyncio.sleep(.02)
            peak = app.state.streams
            if peak != 32 or len(app.state.limits.slots) != 32:
                raise AssertionError(f"Unexpected active generation count: {peak}")
        finally:
            barrier.set()
            app.state.agent.provider.gate = None
        results = await asyncio.gather(*tasks)
        await wait_idle(app)
        report["generation_http"] = {**summary(durations), "concurrent_requests":64, "admission_limit":32,
                                      "completed":results.count("completed"), "backpressure_503":results.count("backpressure"), "verified_peak_inflight":peak,
                                      "unexpected_errors":0, "elapsed_seconds":round(time.perf_counter()-begin,2), "upstream":"fake model with per-step delay"}
        if results.count("completed") != 32 or results.count("backpressure") != 32:
            raise AssertionError("Unexpected admission distribution")
        print(json.dumps({"generation_http":report["generation_http"]}, ensure_ascii=False), flush=True)
        for visitor, _ in visitors:
            await visitor.aclose()

        conv = (await client.post("/api/conversations")).json()["id"]
        # Explicit stop while a model request is still pending.
        async def consume():
            return await client.post(f"/api/conversations/{conv}/stream", json={"message":"停止测试", "request_id":str(uuid.uuid4())})
        task = asyncio.create_task(consume())
        while not app.state.streams:
            await asyncio.sleep(.02)
        stop_begin = time.perf_counter()
        response = await client.post(f"/api/conversations/{conv}/stop")
        response.raise_for_status()
        stopped = await task
        frames = [json.loads(line[6:]) for line in stopped.text.splitlines() if line.startswith("data: ")]
        if not frames or frames[-1]["status"] != "cancelled":
            raise AssertionError("Stop did not cancel the turn")
        await wait_idle(app)
        report["stop"] = {"released":True, "latency_seconds":round(time.perf_counter()-stop_begin,2)}

        conv = (await client.post("/api/conversations")).json()["id"]
        async with client.stream("POST", f"/api/conversations/{conv}/stream", json={"message":"断线测试", "request_id":str(uuid.uuid4())}) as response:
            async for line in response.aiter_lines():
                if line.startswith("data:"):
                    break
        await wait_idle(app)
        data = (await client.get(f"/api/conversations/{conv}")).json()
        if data["generating"] or data["messages"][-1]["status"] != "cancelled":
            raise AssertionError("Disconnect did not persist cancellation")
        report["disconnect"] = {"persisted_cancelled":True, "slots_released":True}
        report["scope"] = "单机 localhost HTTP + SQLite；模拟模型。不代表真实模型配额、多节点 PostgreSQL/Redis 或公网吞吐。"
        return report


async def main():
    with tempfile.TemporaryDirectory(prefix="xh-load-") as temp:
        settings = Settings(environment="test", session_secret="load-test-"*8, database_url="sqlite+aiosqlite:///"+(Path(temp)/"load.db").as_posix(),
                            requests_per_minute=10000, ip_requests_per_minute=10000, max_concurrent=32)
        app = create_app(settings, FakeProvider(delay=.16))
        sock = socket.socket()
        sock.bind(("127.0.0.1", 0))
        port = sock.getsockname()[1]
        server = uvicorn.Server(uvicorn.Config(app, host="127.0.0.1", port=port, log_level="error", access_log=False, timeout_keep_alive=60))
        task = asyncio.create_task(server.serve(sockets=[sock]))
        try:
            while not server.started:
                if task.done(): await task
                await asyncio.sleep(.05)
            report = await benchmark(f"http://127.0.0.1:{port}", app)
            output = ROOT / "artifacts/load-test.json"
            output.parent.mkdir(exist_ok=True)
            output.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
            print(json.dumps(report, ensure_ascii=False), flush=True)
        finally:
            server.should_exit = True
            await task
            sock.close()


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    asyncio.run(main())
