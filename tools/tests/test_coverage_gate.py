import json
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from check_coverage import check, ROOT


class GateTests(unittest.TestCase):
    def setUp(self):
        self.report = json.loads((ROOT / "docs/evidence/coverage.json").read_text("utf-8"))

    def test_published_report(self):
        self.assertEqual(set(check(self.report)), {"app", "core", "web", "python"})

    def test_high_average_does_not_hide_one_weak_module(self):
        self.report["web"]["total"]["lines"].update(covered=50, total=100)
        self.report["measured"]["web"].update(covered=50, total=100)
        with self.assertRaisesRegex(ValueError, "must exceed"):
            check(self.report)

    def test_reject_partial_device_suite(self):
        self.report["app"]["device"]["selection"] = "ChatFlowTest"
        with self.assertRaisesRegex(ValueError, "device"):
            check(self.report)

    def test_reject_denominator_changes(self):
        self.report["app"]["jvm_only_lines"][1] += 1
        with self.assertRaisesRegex(ValueError, "denominators"):
            check(self.report)
