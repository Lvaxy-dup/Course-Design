"""Scan tracked files one by one with offline defaults. Persist only rule and line number."""
import json
import os
from pathlib import Path
import subprocess
import sys

from detect_secrets.core.secrets_collection import SecretsCollection
from detect_secrets.settings import default_settings


def main():
    # detect-secrets uses the interpreter's text encoding for some source files.
    # Refuse a partial scan on Windows when Chinese comments cannot be decoded.
    if not sys.flags.utf8_mode:
        raise SystemExit("Run python -X utf8 tools/scan_secrets.py or use tools/audit.ps1")
    root = Path(__file__).resolve().parents[1]
    os.chdir(root)
    tracked = subprocess.check_output(["git", "ls-files", "-z"]).decode().rstrip("\0").split("\0")
    collection = SecretsCollection()
    count = 0
    with default_settings() as settings:
        if any("verif" in name for name in settings.filters):
            raise RuntimeError("Offline scan required")
        for name in sorted(tracked):
            path = Path(name)
            if path.suffix.lower() in {".pdf", ".png", ".jar", ".otf"}:
                continue
            if path.is_symlink() or not path.is_file():
                raise ValueError(f"Unexpected tracked path: {name}")
            path.read_text(encoding="utf-8-sig")
            collection.scan_file(name)
            count += 1
    results = {}
    for filename, finding in collection:
        results.setdefault(Path(filename).as_posix(), []).append({
            "type": finding.type, "line_number": finding.line_number,
        })
    for group in results.values():
        group.sort(key=lambda item: (item["line_number"], item["type"]))
    target = root / ".work/secrets.json"
    target.parent.mkdir(exist_ok=True)
    target.write_text(json.dumps({"files_considered": count, "results": results},
                                 ensure_ascii=False, sort_keys=True), encoding="utf-8")
    print(f"Considered {count} tracked paths. Review {sum(map(len, results.values()))} candidates.")


if __name__ == "__main__":
    main()
