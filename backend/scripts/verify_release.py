"""Check source integrity, generated artifacts and accidental key exposure.

Does not call any model or spend API quota. Reads SOURCE_ROOT and PROVIDER_CONFIG_FILE
from environment or .env (falling back to parent directory) to compare hashes and scan
deliverables without printing secret values. Writes artifacts/release-integrity.json.
"""
from __future__ import annotations

import hashlib
import json
import os
import sys
from pathlib import Path

from dotenv import dotenv_values

DEFAULT_ROOT = Path(__file__).resolve().parents[1]
ROOT = DEFAULT_ROOT


def main():
    env_values = dotenv_values(ROOT / ".env", interpolate=False)
    use_process_env = ROOT == DEFAULT_ROOT
    source_root = Path(
        (os.environ.get("SOURCE_ROOT") if use_process_env else None)
        or env_values.get("SOURCE_ROOT")
        or ROOT.parent
    )
    provider_file = Path(
        (os.environ.get("PROVIDER_CONFIG_FILE") if use_process_env else None)
        or env_values.get("PROVIDER_CONFIG_FILE")
        or (ROOT / ".runtime" / "provider.env")
    )
    manifest = json.loads((ROOT / "knowledge/build_manifest.json").read_text(encoding="utf-8"))
    changed_sources = [name for name, expected in manifest["sources"].items()
                       if not (source_root / name).is_file()
                       or hashlib.sha256((source_root / name).read_bytes()).hexdigest() != expected]
    changed_artifacts = [name for name, expected in manifest["artifacts"].items()
                         if not (ROOT / "knowledge" / name).is_file()
                         or hashlib.sha256((ROOT / "knowledge" / name).read_bytes()).hexdigest() != expected]
    secrets = [value.encode() for file in [provider_file, ROOT / ".env", ROOT / ".env.docker"] if file.is_file()
               for name, value in dotenv_values(file, interpolate=False).items()
               if value and any(key in name for key in ("KEY", "SECRET", "TOKEN", "PASSWORD")) and len(value) > 16]
    leaks = []
    inspected = 0
    paths = [ROOT / name for name in ("Dockerfile", ".dockerignore", "compose.yaml", ".env.example", "README.md")]
    for folder in ("frontend/src", "frontend/dist", "server", "handbook", "docs", "deploy", "scripts", "tests", "knowledge", "artifacts"):
        paths.extend((ROOT / folder).rglob("*"))
    for path in paths:
        if not path.is_file() or (path.name not in {"Dockerfile", "Caddyfile", ".dockerignore"} and path.suffix not in {
            ".js", ".css", ".html", ".json", ".md", ".txt", ".py", ".ts", ".tsx", ".cjs", ".conf", ".example", ".yaml", ".yml", ".sh"
        }):
            continue
        inspected += 1
        raw = path.read_bytes()
        if any(secret in raw for secret in secrets):
            leaks.append(path.relative_to(ROOT).as_posix())
    report = {"original_sources_unchanged": not changed_sources, "knowledge_artifacts_valid": not changed_artifacts,
              "frontend_and_deliverable_key_scan_passed": not leaks, "scanned_files": inspected,
              "changed_sources": changed_sources, "changed_artifacts": changed_artifacts, "key_exposure_paths": leaks}
    (ROOT / "artifacts").mkdir(exist_ok=True)
    (ROOT / "artifacts/release-integrity.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps(report, ensure_ascii=False))
    return 1 if changed_sources or changed_artifacts or leaks else 0


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    raise SystemExit(main())
