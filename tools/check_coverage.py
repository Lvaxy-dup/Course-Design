"""Check committed evidence or a freshly collected report. No project imports or test execution."""
from pathlib import Path
import json
import sys

ROOT = Path(__file__).resolve().parents[1]


def counts(report):
    py = report["python"]
    web = report["web"]["total"]["lines"]
    rows = {"python": (py["covered_lines"], py["num_statements"]), "web": (web["covered"], web["total"])}
    for name in ("app", "core"):
        covered, missed = report[name]["counters"]["LINE"]
        rows[name] = (covered, covered + missed)
        tests = report[name]["tests"]
        if tests["tests"] <= 0 or any(tests[key] for key in ("failures", "errors", "skipped")):
            raise ValueError(f"{name} JVM tests are incomplete")
    return rows


def check(report):
    rows = counts(report)
    device = report["app"]["device"]
    if not (device["complete"] and device["selection"] == "all" and
            device["passed"] == len(set(device["cases"])) > 0):
        raise ValueError("Full device results required")
    if sum(report["app"]["jvm_only_lines"]) != rows["app"][1]:
        raise ValueError("Android coverage denominators differ")
    if set(rows) != set(report["measured"]):
        raise ValueError("Missing module")
    for name, (hit, total) in rows.items():
        if not 0 <= hit <= total or hit * 2 <= total:
            raise ValueError(f"{name} must exceed 50%: {hit}/{total}")
        if report["measured"][name] != {"covered": hit, "total": total}:
            raise ValueError(f"Inconsistent counts for {name}")
    return rows


if __name__ == "__main__":
    path = Path(sys.argv[1]) if len(sys.argv) > 1 else ROOT / "docs/evidence/coverage.json"
    verified = check(json.loads(path.read_text("utf-8")))
    for name, (hit, total) in verified.items():
        print(f"{name:<8} {hit:5}/{total:<5} {hit/total:7.2%}")
    hit, total = map(sum, zip(*verified.values()))
    print(f"Measured scopes: {hit}/{total} = {hit/total:.2%}. Swift, build tools and resources excluded.")
