from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

from handbook.build import Builder
from handbook.store import KnowledgeStore
from handbook.tools import HandbookTools, TOOL_DEFINITIONS


def main():
    parser = argparse.ArgumentParser(description="Prepare and navigate the local student handbook")
    parser.add_argument("--knowledge", type=Path, default=Path(__file__).resolve().parents[1] / "knowledge")
    sub = parser.add_subparsers(dest="command", required=True)
    build = sub.add_parser("build")
    build.add_argument("--source-root", type=Path, default=Path(__file__).resolve().parents[2])
    sub.add_parser("tools")
    call = sub.add_parser("call")
    call.add_argument("name", choices=[s["name"] for s in TOOL_DEFINITIONS])
    call.add_argument("arguments", nargs="?", default="{}", help="JSON object")
    args = parser.parse_args()
    try:
        if args.command == "build":
            result = Builder(args.source_root).prepare().write(args.knowledge)
        elif args.command == "tools":
            result = TOOL_DEFINITIONS
        else:
            result = HandbookTools(KnowledgeStore(args.knowledge)).call(args.name, json.loads(args.arguments))
        print(json.dumps(result, ensure_ascii=False, indent=2))
        return 1 if isinstance(result, dict) and "error" in result else 0
    except (ValueError, OSError) as exc:
        print(json.dumps({"error": str(exc)}, ensure_ascii=False), file=sys.stderr)
        return 1


if __name__ == "__main__":
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
        sys.stderr.reconfigure(encoding="utf-8")
    raise SystemExit(main())
