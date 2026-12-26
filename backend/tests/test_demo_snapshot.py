import json
import tempfile
import unittest
from pathlib import Path

from handbook.store import KnowledgeStore
from scripts.demo_snapshot import TITLES, build


class DemoSnapshotTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.target = Path(temp.name) / "knowledge"

    def test_never_overwrite_an_existing_snapshot(self):
        self.target.mkdir()
        marker = self.target / "existing"
        marker.write_text("keep", encoding="utf-8")
        with self.assertRaises(FileExistsError):
            build(self.target)
        self.assertEqual(list(self.target.iterdir()), [marker])
        self.assertEqual(marker.read_text(encoding="utf-8"), "keep")

    def test_demo_is_repeatable_labelled_and_searchable(self):
        other = self.target.with_name("second")
        build(self.target)
        build(other)
        store = KnowledgeStore(self.target, list(TITLES), snapshot=True)
        self.assertEqual(store.revision, KnowledgeStore(other).revision)
        self.assertTrue(store.manifest["synthetic"])
        self.assertTrue(all("虚构" in row["title"] for row in store.sources.values()))
        self.assertNotIn("teacher_2026", store.sources)
        for section in store.sections.values():
            hit = store.search_text(section["keywords"][0], source_id=section["source_id"])
            self.assertIn(section["id"], {row["section_id"] for row in hit["matches"]})
        self.assertTrue(any(r["departure_time"] == "21:00" for r in store.load_shuttle()))

    def test_modified_document_cannot_be_loaded(self):
        build(self.target)
        catalog = json.loads((self.target / "catalog.json").read_text(encoding="utf-8"))
        path = self.target / catalog["sections"][0]["path"]
        path.write_text("{}", encoding="utf-8")
        with self.assertRaises(ValueError):
            KnowledgeStore(self.target, snapshot=True)
