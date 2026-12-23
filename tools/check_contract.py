"""Compare declared phone tools, writes and permissions without booting either app."""
import ast
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "mobile/integration/core/src/commonMain/kotlin/com/dshaness/coursetable/assistant"


def check():
    calls = ast.parse((ROOT / "backend/server/tools/client.py").read_text(encoding="utf8"))
    declarations = [node for node in ast.walk(calls) if isinstance(node, ast.Call)
                    and isinstance(node.func, ast.Name) and node.func.id == "_client"]
    tools = {ast.literal_eval(call.args[0]) for call in declarations}
    writes = {ast.literal_eval(call.args[0]) for call in declarations if any(
        item.arg == "confirmation" and ast.literal_eval(item.value) for item in call.keywords)}
    permissions = (SOURCE / "AssistantPermissions.kt").read_text(encoding="utf8")
    block = permissions.split("fun enabledToolNames()", 1)[1].split("\n}", 1)[0]
    offered = set(re.findall(r'"([a-z_]+)"', block))
    if not tools or len(declarations) != len(tools) or offered != tools:
        raise SystemExit(f"phone/server mismatch: {sorted(tools ^ offered)}; check duplicate definitions")
    if writes != {"adjust_course_schedule", "set_course_reminder"}:
        raise SystemExit(f"review action confirmation policy: {sorted(writes)}")
    print(f"matched phone tool names: {len(tools)}, confirmed operations: {sorted(writes)}")


if __name__ == "__main__":
    check()
