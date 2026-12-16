import json
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest

from tools import game_patch as patch
from tools.patch_catalog import ROOT, catalog, read_manifests
from tools.patch_stack import compose

CLI = [sys.executable, "-B", str(ROOT / "tools/game_patch.py")]


def fixture():
    data = bytearray(256)
    data[:7] = patch.ELF_MAGIC
    data[18] = 0x28
    return bytes(data)


def edit(original, name, offset, value):
    modified = bytearray(original)
    modified[offset] = value
    return patch.decode_payload(patch.create(name, original, bytes(modified)))


class CatalogTests(unittest.TestCase):
    def test_review_only_is_not_active_and_shares_exact_payload(self):
        rows = read_manifests(ROOT)
        eu = next(r for r in rows if r["title_id"] == "PCSF00024")
        us = next(r for r in rows if r["title_id"] == "PCSA00011")
        self.assertEqual(us["payload"], eu["payload"])
        self.assertEqual("review-only", eu["availability"])
        self.assertEqual("device-limited", us["availability"])
        self.assertEqual(9, eu["feedback_issue"])
        self.assertEqual(us["feedback_issue"], eu["feedback_issue"])
        catalog(ROOT, check=True)

    def test_scaffold_and_validation(self):
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp)
            asset = repo / "app/src/main/assets"
            asset.mkdir(parents=True)
            (asset / "game-patches.json").write_text("[]")
            elf = fixture()
            subprocess.run([*CLI, "init", "--root", tmp, "--game", "fixture", "--id", "offline-demo",
                            "--kind", "offline-cheat", "--contributor", "test-contributor",
                            "--title-id", "TEST00001", "--region", "Test", "--version", "01.00",
                            "--app-version", "01.00", "--source-sha256", patch.digest(elf)],
                           check=True, capture_output=True)
            folder = repo / "patches/games/fixture/offline-demo"
            data = edit(elf, "offline-demo", 100, 1)
            (folder / "variants/offline-demo.json").write_text(json.dumps(data))
            with self.assertRaisesRegex(ValueError, "DRAFT"):
                read_manifests(repo)
            (folder / "TESTING.md").write_text("# Synthetic verification\nVerified exact input and output.\n")
            catalog(repo, check=False)
            catalog(repo, check=True)
            self.assertIn("test-contributor", (repo / "patches/SUPPORT.md").read_text())
            feedback = repo / "patches/feedback.json"
            feedback.write_text(json.dumps({"games/fixture/offline-demo": {"0" * 64: 9}}))
            with self.assertRaisesRegex(ValueError, "known payload revision"):
                read_manifests(repo)
            feedback.unlink()
            manifest = folder / "manifest.json"
            doc = json.loads(manifest.read_text())
            doc["targets"][0]["source_sha256"] = "0" * 64
            manifest.write_text(json.dumps(doc))
            with self.assertRaisesRegex(ValueError, "exact source SHA"):
                read_manifests(repo)
            doc["targets"][0]["source_sha256"] = patch.digest(elf)
            manifest.write_text(json.dumps(doc))
            (folder / "game-dump.elf").write_bytes(elf)
            with self.assertRaisesRegex(ValueError, "only"):
                read_manifests(repo)

    def test_stack_checks_each_patch_and_rejects_overlap(self):
        elf = fixture()
        a, b = edit(elf, "first", 100, 1), edit(elf, "second", 101, 2)
        result = compose(elf, [b, a])
        self.assertEqual(bytes([1, 2]), result[100:102])
        self.assertEqual(bytes([0, 0]), elf[100:102])
        with self.assertRaisesRegex(ValueError, "conflict"):
            compose(elf, [a, edit(elf, "conflicting", 100, 1)])
        with self.assertRaisesRegex(ValueError, "twice"):
            compose(elf, [a, a])
        with self.assertRaisesRegex(ValueError, "Source hash"):
            compose(bytes(result), [a])

    def test_apply_cli_requires_copy_and_never_creates_conflicting_output(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            elf = fixture()
            orig, out = root / "source.elf", root / "result.elf"
            orig.write_bytes(elf)
            first, second = root / "first.json", root / "second.json"
            first.write_text(json.dumps(edit(elf, "first", 100, 1)))
            second.write_text(json.dumps(edit(elf, "second", 100, 2)))
            command = [*CLI, "apply", str(orig), str(out), str(first), str(second)]
            self.assertNotEqual(0, subprocess.run(command, capture_output=True).returncode)
            self.assertFalse(out.exists())
            second.write_text(json.dumps(edit(elf, "second", 101, 2)))
            subprocess.run(command, check=True, capture_output=True)
            self.assertEqual(elf, orig.read_bytes())
            self.assertEqual(bytes([1, 2]), out.read_bytes()[100:102])
            self.assertNotEqual(0, subprocess.run(command, capture_output=True).returncode)


if __name__ == "__main__":
    unittest.main()
