"""Summarize local reports without copying secret values, test payloads or host paths."""
from pathlib import Path
from collections import Counter
import sys
import json
import re
from xml.etree import ElementTree
from importlib.metadata import version
from metrics import ROOT, stats

WORK = ROOT / ".work"


def read(name):
    return json.loads((WORK / name).read_text("utf-8-sig"))


def save(name, obj):
    path = ROOT / name
    path.parent.mkdir(exist_ok=True, parents=True)
    path.write_text(json.dumps(obj, ensure_ascii=False, indent=2, sort_keys=True) + "\n",
                    encoding="utf-8", newline="\n")


def device_suite(label):
    suite = read(f"jacoco/{label}.json")
    log = (WORK / "jacoco" / (label + ".log")).read_text("utf8")
    tests = []
    for status in re.finditer(r"^INSTRUMENTATION_STATUS_CODE: (-?\d+)$", log, re.M):
        if status[1] == "1":
            continue
        if status[1] != "0":
            raise RuntimeError("Device suite contains a failed or skipped case")
        prefix = log[:status.start()]
        owner = re.findall(r"^INSTRUMENTATION_STATUS: class=([\w.]+)$", prefix, re.M)[-1]
        name = re.findall(r"^INSTRUMENTATION_STATUS: test=(\w+)$", prefix, re.M)[-1]
        tests.append(owner + "." + name)
    if not (suite["selection"] == "all" and suite["complete"] and suite["passed"] == len(tests)
            and len(set(tests)) == len(tests) and f"OK ({len(tests)} tests)" in log):
        raise RuntimeError("Only a complete device run can be published")
    return {**suite, "cases": sorted(tests)}


def coverage(label="device"):
    data = read("coverage.json")
    result = {"coverage.py": data["meta"]["version"], "python": data["totals"],
              "modules": {k.replace("\\", "/"): v["summary"] for k, v in data["files"].items()}}
    for module in ("app", "core"):
        runtime = "app-device" if module == "app" else module
        report = ElementTree.parse(WORK / "jacoco" / (runtime + ".xml"))
        counts = Counter()
        task = "testDebugUnitTest" if module == "app" else "jvmTest"
        for f in (ROOT / "mobile" / module / "build/test-results" / task).glob("TEST-*.xml"):
            suite = ElementTree.parse(f).getroot()
            counts.update({k: int(suite.attrib[k]) for k in ("tests", "failures", "errors", "skipped")})
        if counts["tests"] <= 0 or counts["errors"] or counts["failures"] or counts["skipped"]:
            raise RuntimeError(f"JVM suite incomplete: {module}")
        result[module] = {"tests": dict(counts),
                          "counters": {c.get("type"): [int(c.get("covered")), int(c.get("missed"))]
                                       for c in report.findall("counter")}}
        if module == "app":
            result[module]["device"] = device_suite(label)
            baseline = ElementTree.parse(WORK / "jacoco/app.xml")
            jvm = baseline.find("counter[@type='LINE']")
            jvm_only = [int(jvm.get("covered")), int(jvm.get("missed"))]
            merged = result[module]["counters"]["LINE"]
            if sum(jvm_only) != sum(merged) or merged[0] < jvm_only[0]:
                raise RuntimeError("JVM and device reports do not share a denominator")
            result[module]["jvm_only_lines"] = jvm_only
            result[module]["package_lines"] = {
                pkg.get("name"): [int(counter.get("covered")), int(counter.get("missed"))]
                for pkg in report.findall("package")
                if (counter := pkg.find("counter[@type='LINE']")) is not None
            }
            result[module]["demo_classes"] = {
                cls.get("name"): {c.get("type"): [int(c.get("covered")), int(c.get("missed"))]
                                  for c in cls.findall("counter")}
                for cls in report.findall("package/class")
                if cls.get("name").endswith(("/demo/CampusAgent", "/demo/ChatSession"))
            }
    result["counter_order"] = ["covered","missed"]
    result["jacoco"] = "0.8.13"
    web = read(ROOT / "backend/artifacts/web-coverage.json")
    expected = {"src/" + f.relative_to(ROOT / "backend/frontend/src").as_posix()
                for f in (ROOT / "backend/frontend/src").rglob("*")
                if f.suffix in (".ts", ".tsx") and f.name != "types.ts"}
    if set(web["files"]) != expected:
        raise RuntimeError("Check the coverage bundle for missing Web modules")
    result["web"] = web
    lines = {m: result[m]["counters"]["LINE"] for m in ("app", "core")}
    lines["python"] = [data["totals"]["covered_lines"], data["totals"]["missing_lines"]]
    metrics = web["total"]["lines"]
    lines["web"] = [metrics["covered"], metrics["total"] - metrics["covered"]]
    result["measured"] = {k: {"covered": v[0], "total": sum(v)} for k, v in lines.items()}
    result["unmeasured"] = ["Swift and Apple targets", "host utilities and build scripts", "CSS and resources"]
    log = (WORK / "tests.log").read_text("utf-8-sig")
    outcome = re.search(r"^OK(?: \(skipped=(\d+)\))?\s*$", log, flags=re.M)
    if not outcome:
        raise RuntimeError("Expected successful backend run")
    cases = re.findall(r"^test_\w+ \(([\w.]+)\) \.\.\. ([^\n]*)", log, flags=re.M)
    count = int(re.search(r"Ran (\d+) tests", log)[1])
    skipped = [name for name, status in cases if status.startswith("skipped")]
    if len(cases) != count or len(skipped) != int(outcome[1] or 0):
        raise RuntimeError("Backend test counters disagree")
    save("docs/evidence/coverage.json", result)
    save("docs/evidence/backend.json", {"count": count, "passed": count - len(skipped),
        "skipped": skipped, "cases": [name for name, _ in cases]})
    bench = read("eval.json")
    save("docs/evidence/eval.json", {k:v for k,v in bench.items() if k!="metrics_snapshot"})
    save("docs/evidence/browser.json", read(ROOT / "backend/artifacts/browser-test.json"))


def security():
    log = (WORK / "injection.log").read_text("utf-8-sig")
    if not re.search(r"^OK\s*$", log, flags=re.M):
        raise RuntimeError("Check injection test log")
    names = re.findall(r"^test_\w+ \(([^)]+)\) \.\.\.", log, flags=re.M)
    save("security/injection.json", {"count":len(names), "cases":names, "result":"passed"})
    bandit = read("bandit.json")
    save("security/sast.json", {"tool": "bandit " + version("bandit"), "timestamp":bandit["generated_at"],
        "metrics":bandit["metrics"]["_totals"], "errors":bandit["errors"],
        "issues":[{k: str(v).replace("\\","/") for k,v in row.items() if k in {
        "filename","line_number","test_id","issue_severity"}} for row in bandit["results"]]})
    result = {"pip-audit":version("pip-audit")}
    previous = ROOT / "security/sca.json"
    for a,b,phase in [("pip-audit","npm-audit","before"),("pip-after","npm-after","after")]:
        if phase == "before" and not (WORK / (a+".json")).exists():
            if previous.is_file():
                result[phase]=json.loads(previous.read_text("utf8")).get(phase, {})
            continue
        deps=read(a+".json")["dependencies"]
        npm=read(b+".json")
        result[phase] = {"python_packages":len(deps),
            "python_findings":sorted(set((d["name"],d["version"],v["id"],",".join(v["fix_versions"]))
                for d in deps for v in d["vulns"])),
            "npm":npm["metadata"],"npm_findings":{n:{"severity":v["severity"],"range":v["range"],
                "links":[ref["url"] for ref in v["via"] if isinstance(ref,dict)]}
                for n,v in npm["vulnerabilities"].items()}}
    save("security/sca.json", result)
    scan = read("secrets.json")
    findings = scan["results"]
    save("security/secrets.json",{"tool":"detect-secrets " + version("detect-secrets"),
        "files_considered":scan["files_considered"],
        "candidates":sum(map(len,findings.values())),
        "locations":{k.replace("\\","/"):[(item["type"],item["line_number"]) for item in v]
                     for k,v in findings.items()}})


if __name__ == "__main__":
    save("docs/evidence/lines.json", stats())
    if "--security-only" not in sys.argv:
        coverage(sys.argv[sys.argv.index("--run") + 1] if "--run" in sys.argv else "device")
    if "--coverage-only" not in sys.argv:
        security()
