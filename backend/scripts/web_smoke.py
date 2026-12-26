"""Run the Web regression on the compiled frontend, in an isolated local API."""
import os
from pathlib import Path
import secrets
import socket
import subprocess
import tempfile
import threading
import time

import uvicorn
from fastapi.staticfiles import StaticFiles

from server.app import create_app
from server.config import ROOT, Settings
from tests.fake_provider import FakeProvider
from scripts.demo_snapshot import build


def main():
    with tempfile.TemporaryDirectory() as tmp, socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        origin = f"http://127.0.0.1:{sock.getsockname()[1]}"
        fixture = Path(tmp) / "knowledge"
        build(fixture)
        settings = Settings(environment="test", session_secret=secrets.token_hex(32), knowledge_path=fixture,
                            source_root=Path(tmp), origins=(origin,),
                            database_url=f"sqlite+aiosqlite:///{Path(tmp).as_posix()}/smoke.db")
        app = create_app(settings, FakeProvider(direct=True))
        bundle = "artifacts/coverage-web" if os.environ.get("CAMPUS_WEB_COVERAGE") == "1" else "frontend/dist"
        app.mount("/", StaticFiles(directory=ROOT / bundle, html=True))
        service = uvicorn.Server(uvicorn.Config(app, log_level="error"))
        thread = threading.Thread(target=service.run, kwargs={"sockets": [sock]}, daemon=True)
        thread.start()
        try:
            deadline = time.monotonic() + 15
            while not service.started:
                if not thread.is_alive() or time.monotonic() > deadline:
                    raise RuntimeError("Local smoke server failed to start")
                time.sleep(0.05)
            subprocess.run(["node", "scripts/browser_test.cjs", "--snapshot-only"],
                           cwd=ROOT, env={**os.environ, "FRONTEND_URL": origin}, check=True, timeout=160)
        finally:
            service.should_exit = True
            thread.join(timeout=10)


if __name__ == "__main__":
    main()
