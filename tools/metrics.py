"""Count Git-tracked project source, excluding snapshots, third-party code and generated resources."""
from collections import Counter, defaultdict
import json
from pathlib import Path
import re
import subprocess

ROOT = Path(__file__).resolve().parents[1]
SUFFIXES = {".py", ".kt", ".java", ".swift", ".ts", ".tsx", ".css", ".html", ".cjs", ".sh", ".ps1", ".gradle"}


def stats():
    rows = defaultdict(Counter)
    files = subprocess.check_output(["git", "ls-files", "-z"], cwd=ROOT).decode().split("\0")
    for name in files:
        path = ROOT / name
        if path.suffix not in SUFFIXES or not path.is_file():
            continue
        if "/generated/" in name or "/third_party/" in name or name.endswith("LucideIconGeometry.kt"):
            continue
        if "/knowledge/" in name or "/resources/" in name:
            continue
        if name.startswith(("tools/", "mobile/tools/", "backend/scripts/", "backend/deploy/")):
            module = "tools"
        else:
            module = "/".join(name.split("/")[:2])
        if name.startswith("mobile/") and name.count("/") == 1:
            module = "tools"
        is_test = re.search(r"/(?:tests|test|androidTest|jvmTest|commonTest|iosTest|UITests)/", name)
        key = "test" if is_test else "source"
        if name.endswith(("browser_test.cjs", "load_test.py", "eval_suite.py", "live_qa.py")):
            key = "test"
        lines = path.read_text("utf-8-sig").splitlines()
        for label in (module, "total"):
            rows[label][key] += len(lines)
            rows[label]["files"] += 1
            rows[label]["nonblank"] += sum(bool(line.strip()) for line in lines)
    return dict(rows)


if __name__ == "__main__":
    print(json.dumps(stats(), indent=2, sort_keys=True))
