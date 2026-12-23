"""Prepare server-only Compose settings without invoking Docker or making network calls."""
from __future__ import annotations

import argparse
import getpass
import hashlib
import json
import os
from pathlib import Path
import secrets
import sys

ROOT = Path(__file__).resolve().parents[1]
PUBLIC_SOURCES = ("student_2026", "competitions_2024", "shuttle_20260907")
SECRET_NAMES = ("POSTGRES_PASSWORD", "HANDBOOK_DB_PASSWORD", "REDIS_PASSWORD", "SESSION_SECRET", "ADMIN_TOKEN")


def verify_pdfs(source_root: Path, knowledge: Path = ROOT / "knowledge") -> list[Path]:
    source_root = source_root.resolve(strict=True)
    catalog = json.loads((knowledge / "catalog.json").read_text(encoding="utf-8"))
    manifest = json.loads((knowledge / "build_manifest.json").read_text(encoding="utf-8"))
    sources = {source["id"]: source for source in catalog["sources"]}
    checked = []
    for source_id in PUBLIC_SOURCES:
        relative = sources[source_id]["pdf"]
        path = (source_root / relative).resolve(strict=True)
        if not path.is_relative_to(source_root) or not path.is_file():
            raise ValueError(f"PDF must be a file inside SOURCE_ROOT: {relative}")
        with path.open("rb") as handle:
            if handle.read(4) != b"%PDF":
                raise ValueError(f"Not a PDF: {relative}")
            handle.seek(0)
            actual = hashlib.file_digest(handle, "sha256").hexdigest()
        if actual != manifest["sources"][relative]:
            raise ValueError(f"PDF differs from the published knowledge manifest: {relative}")
        checked.append(path)
    return checked


def env_literal(value: str) -> str:
    if any(char in value for char in ("\n", "\r", "\0", "\\")):
        raise ValueError("Use single-line values and forward slashes in paths")
    return "'" + value.replace("'", "\\'") + "'"


def make_config(source_root: Path, api_key: str) -> str:
    if not api_key.strip() or api_key != api_key.strip():
        raise ValueError("Provide a non-empty API key without surrounding whitespace")
    values = {
        "OPENAI_API_KEY": api_key,
        "OPENAI_BASE_URL": "https://api.deepseek.com",
        "AGENT_MODEL": "deepseek-v4-flash",
        "SOURCE_ROOT": source_root.resolve().as_posix(),
        **{name: secrets.token_hex(32) for name in SECRET_NAMES},
        "WEB_CONCURRENCY": "2", "DB_POOL_SIZE": "10", "MAX_CONCURRENT_GENERATIONS": "32",
        "REQUESTS_PER_MINUTE": "12", "IP_REQUESTS_PER_MINUTE": "300",
        "PROXY_SUBNET": "172.30.84.0/24", "CADDY_INTERNAL_IP": "172.30.84.2",
    }
    return "# Server secrets. Do not commit, print, or regenerate after deployment.\n" + "".join(
        f"{name}={env_literal(value)}\n" for name, value in values.items())


def write_config(output: Path, content: str) -> None:
    # Exclusive creation also rejects an existing symlink; never rotate deployed secrets by accident.
    descriptor = os.open(output, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(descriptor, "w", encoding="utf-8", newline="\n") as handle:
        handle.write(content)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source-root", required=True, type=Path, help="Directory with the three original public PDFs")
    parser.add_argument("--output", type=Path, default=ROOT / ".env.docker")
    parser.add_argument("--check-sources", action="store_true", help="Verify the PDFs without creating a secret file")
    args = parser.parse_args()
    try:
        paths = verify_pdfs(args.source_root)
        if args.check_sources:
            print(f"Verified {len(paths)} public PDFs against the knowledge manifest. Docker was not invoked.")
            return 0
        if args.output.exists() or args.output.is_symlink():
            parser.error("Output already exists; edit it deliberately instead of regenerating database/session secrets")
        key = os.environ.get("OPENAI_API_KEY", "")
        if not key:
            if not sys.stdin.isatty():
                parser.error("Use an interactive terminal for the hidden API-key prompt, or inject OPENAI_API_KEY")
            key = getpass.getpass("Backend API key (hidden): ")
        content = make_config(args.source_root, key)
        write_config(args.output, content)
    except (OSError, ValueError, KeyError) as exc:
        print(f"Configuration failed: {exc}", file=sys.stderr)
        return 1
    print(f"Created {args.output.resolve()}. Secrets were not printed. No containers were started.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
