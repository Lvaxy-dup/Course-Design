"""Run the course instrumentation suite on an explicitly selected test emulator."""
import argparse
import json
from pathlib import Path
import re
import subprocess
import sys
import uuid

ROOT = Path(__file__).resolve().parents[1]
PKG = "me.lovexh.xhagent.course.debug"
APK = ROOT / "mobile/app/build/outputs/apk"
OUT = ROOT / ".work/jacoco"


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", required=True)
    parser.add_argument("--classes", help="Comma-separated simple names for local diagnostics only")
    parser.add_argument("--label", default="device")
    parser.add_argument("--reuse-app", action="store_true")
    args = parser.parse_args()
    if not re.fullmatch(r"emulator-\d+", args.serial) or not re.fullmatch(r"[a-z0-9_-]+", args.label):
        parser.error("Specify a dedicated Android emulator and a simple run label")
    OUT.mkdir(exist_ok=True, parents=True)

    def adb(*cmd):
        return subprocess.check_output([args.adb, "-s", args.serial, *cmd], timeout=900)

    if adb("shell", "getprop", "ro.kernel.qemu").strip() != b"1":
        parser.error("Only test emulators are supported")
    if not args.reuse_app:
        print(adb("install", "-r", str(APK / "debug/app-debug.apk")).decode(), flush=True)
    print(adb("install", "-r", str(APK / "androidTest/debug/app-debug-androidTest.apk")).decode(), flush=True)
    options = []
    if args.classes:
        classes = args.classes.split(",")
        if not all(re.fullmatch(r"\w+(#\w+)?", cls) for cls in classes):
            parser.error("invalid test class")
        options = ["-e", "class", ",".join("com.dshaness.coursetable." + cls for cls in classes)]
    filename = "campus-" + uuid.uuid4().hex + ".ec"
    log = adb("shell", "am", "instrument", "-w", "-r", *options, "-e", "coverage", "true",
              "-e", "coverageFile", "/data/user/0/" + PKG + "/files/" + filename,
              PKG + ".test/androidx.test.runner.AndroidJUnitRunner").decode("utf-8", errors="replace")
    (OUT / (args.label + ".log")).write_text(log, "utf-8")
    passed = re.findall(r"^INSTRUMENTATION_STATUS_CODE: 0\s*$", log, re.M)
    result = {"passed": len(passed), "complete": f"OK ({len(passed)} tests)" in log,
              "selection": args.classes or "all",
              "api": adb("shell", "getprop", "ro.build.version.sdk").strip().decode()}
    (OUT / (args.label + ".json")).write_text(json.dumps(result), "utf-8")
    print(result)
    data = adb("exec-out", "run-as", PKG, "cat", "files/" + filename)
    if not data.startswith(b"\x01\xc0\xc0"):
        sys.exit("No JaCoCo execution data. Inspect .work/jacoco/" + args.label + ".log")
    (OUT / (args.label + ".ec")).write_bytes(data)
    if not passed or not result["complete"]:
        sys.exit("Test failure. See local instrumentation log.")


if __name__ == "__main__":
    main()
