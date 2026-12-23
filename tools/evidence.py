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


def coverage():
    data = read("coverage.json")
    result = {"coverage.py": data["meta"]["version"], "python": data["totals"],
              "modules": {k.replace("\\", "/"): v["summary"] for k, v in data["files"].items()}}
    for module in ("app", "core"):
        report = ElementTree.parse(WORK / "jacoco" / (module + ".xml"))
        counts = Counter()
        for f in (ROOT / "mobile" / module / "build/test-results").glob("*/TEST-*.xml"):
            suite = ElementTree.parse(f).getroot()
            counts.update({k: int(suite.attrib[k]) for k in ("tests", "failures", "errors", "skipped")})
        result[module] = {"tests": dict(counts),
                          "counters": {c.get("type"): [int(c.get("covered")), int(c.get("missed"))]
                                       for c in report.findall("counter")}}
        if module == "app":
            result[module]["demo_classes"] = {
                cls.get("name"): {c.get("type"): [int(c.get("covered")), int(c.get("missed"))]
                                  for c in cls.findall("counter")}
                for cls in report.findall("package/class")
                if cls.get("name").endswith(("/demo/CampusAgent", "/demo/ChatSession"))
            }
    result["counter_order"] = ["covered","missed"]
    result["jacoco"] = "0.8.13"
    save("docs/evidence/coverage.json", result)
    for source, target in [("tests", "backend")]:
        log = (WORK / (source + ".log")).read_text("utf-8-sig")
        if not re.search(r"^OK\s*$", log, flags=re.M):
            raise RuntimeError("Expected full test results with OCR fixtures")
        cases = re.findall(r"^(test_\w+) \(([^)]+)\) \.\.\.", log, flags=re.M)
        count = int(re.search(r"Ran (\d+) tests", log)[1])
        assert len(cases)==count
        save(("security/" if source=="injection" else "docs/evidence/")+target+".json",
             {"result":"passed", "count":count, "cases":[case[1] for case in cases]})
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
    findings = read("secrets.json")["results"]
    save("security/secrets.json",{"tool":"detect-secrets " + version("detect-secrets"),
        "candidates":sum(map(len,findings.values())),
        "locations":{k.replace("\\","/"):[(item["type"],item["line_number"]) for item in v]
                     for k,v in findings.items()}})


if __name__ == "__main__":
    save("docs/evidence/lines.json", stats())
    if "--security-only" not in sys.argv:
        coverage()
    security()
