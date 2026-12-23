import hashlib
import json
import unittest
from handbook.build import dumps
from handbook.store import KnowledgeStore
from server.config import ROOT, Settings


class SnapshotTests(unittest.TestCase):
    def test_public_artifacts_and_revision(self):
        folder = ROOT / "knowledge"
        manifest = json.loads((folder / "build_manifest.json").read_text(encoding="utf-8"))
        hashes = manifest["artifacts"]
        self.assertEqual(hashlib.sha256(dumps(hashes).encode()).hexdigest(), manifest["knowledge_revision"])
        for relative, digest in hashes.items():
            self.assertEqual(hashlib.sha256((folder / relative).read_bytes()).hexdigest(), digest, relative)
        store = KnowledgeStore(folder, snapshot=True)
        self.assertEqual(store.allowed, set(Settings().sources))
        with self.assertRaises(ValueError):
            store.read_section("teacher_2026_09")

    def test_public_search_round_trip(self):
        store = KnowledgeStore(ROOT / "knowledge", snapshot=True)
        hit = store.search_text("蓝桥杯", source_id="student_2026")["matches"][0]
        read = store.read_section(hit["section_id"], cursor=hit["cursor"], max_chars=200)
        self.assertEqual(read["blocks"][0]["id"], hit["block_id"])
        self.assertEqual(read["knowledge_revision"], store.revision)
