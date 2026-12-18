import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
from repo_checks import anchors, check_patch_pr, docs_links, evidence_table


def sample(**changes):
    data = dict(game="Fixture", title_id="PCSE99999", revision="1.00",
                app="v0.15 QA", environment="Synthetic host fixture", stage="Validation",
                level="host-verified", observation="File check only", source="../review.md")
    return data | changes


class RepoChecksTests(unittest.TestCase):
    def test_table_is_stable_and_evidence_is_attributed(self):
        a, b = sample(), sample(game="Earlier", title_id="PCSE88888", level="submitted")
        rendered = evidence_table({"schema": 1, "entries": [a, b]})
        self.assertEqual(rendered, evidence_table({"schema": 1, "entries": [b, a]}))
        self.assertIn("[host-verified](../review.md)", rendered)
        for case in ([a, a], [sample(revision="Not reported")], [sample(source="https://example.com/a")],
                     [sample(title_id="INVALID")], [sample(observation="bad | cell")]):
            with self.assertRaises(ValueError):
                evidence_table({"schema": 1, "entries": case})

    def test_docs_links_check_anchors_and_refuse_paths_outside_repo(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp).resolve()
            (root / "target.md").write_text("# Local test\n# Local test\n", encoding="utf-8")
            (root / "start.md").write_text(
                "[OK](target.md#local-test-1) [Broken](target.md#absent) "
                "[Outside](../outside.md) [Offline](https://example.com/)\n"
                "~~~md\n[Ignore](no-such-file.md)\n~~~\n", encoding="utf-8")
            total, errors = docs_links(root, [Path("start.md")])
            self.assertEqual(total, 3)
            self.assertEqual(len(errors), 2)
            self.assertIn("missing heading", errors[0])
            self.assertIn("missing local destination", errors[1])
            self.assertEqual(anchors("# A\n~~~\n# Ignored\n~~~\n# A\n"), {"a", "a-1"})

    def test_patch_scope_allows_one_game_and_generated_outputs(self):
        a = "patches/games/one/variants/us.json"
        check_patch_pr([a, "patches/games/one/variants/eu.json", "patches/catalog.json"])
        check_patch_pr(["README.md"])
        for other in ("patches/games/two/manifest.json", "tools/game_patch.py", "app/build.gradle"):
            with self.assertRaises(ValueError):
                check_patch_pr([a, other])


if __name__ == "__main__":
    unittest.main()
