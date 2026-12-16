"""Tests for patch-only portable handoffs and catalog downloads."""
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch as mock_patch

from tools import game_patch as patch
from tools import patch_bundle as bundle
from tools.patch_catalog import ROOT

CLI = [sys.executable, "-B", str(ROOT / "tools/game_patch.py")]


class BundleTests(unittest.TestCase):
    def setUp(self):
        original = bytearray(260)
        original[:7] = patch.ELF_MAGIC
        original[18] = 0x28
        self.original = bytes(original)
        original[100] = 1
        self.edited = bytes(original)
        self.raw = patch.create("demo-fix", self.original, self.edited)
        self.target = bundle.target_info("TEST00001", "01.00", "01.00", "Test region")

    def test_export_verify_inspect_apply_and_no_overwrite(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            original, edited, portable, result = [root / n for n in ("original.elf", "edited.elf", "x.vnpatch", "out.elf")]
            original.write_bytes(self.original)
            edited.write_bytes(self.edited)
            cmd = [*CLI, "export", "--id", "demo-fix", "--title-id", "TEST00001",
                   "--version", "01.00", "--app-version", "01.00", "--region", "Test region",
                   original, edited, portable]
            subprocess.run(cmd, check=True, capture_output=True)
            data = json.loads(portable.read_bytes())
            self.assertEqual({"bundle", "target", "payload_sha256", "payload_base64"}, set(data))
            payload, raw, target = bundle.read_patch(portable)
            self.assertEqual(self.raw, raw)
            self.assertEqual(self.target, target)
            self.assertEqual("demo-fix", payload["id"])
            info = subprocess.run([*CLI, "inspect", portable], check=True, capture_output=True)
            self.assertEqual(self.target, json.loads(info.stdout)["target"])
            subprocess.run([*CLI, "verify", original, portable], check=True, capture_output=True)
            subprocess.run([*CLI, "apply", original, result, portable], check=True, capture_output=True)
            self.assertEqual(self.edited, result.read_bytes())
            self.assertEqual(self.original, original.read_bytes())
            self.assertNotEqual(0, subprocess.run(cmd, capture_output=True).returncode)

    def test_corrupt_bundle_rejected(self):
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "x.vnpatch"
            envelope = json.loads(bundle.make_bundle(self.raw, self.target))
            envelope["payload_sha256"] = "0" * 64
            path.write_text(json.dumps(envelope))
            with self.assertRaisesRegex(ValueError, "checksum"):
                bundle.read_patch(path)

    def test_download_requires_exact_match_and_rejects_bad_bytes(self):
        with mock_patch("tools.patch_bundle.fetch_pinned", return_value=b"tampered") as download:
            with self.assertRaisesRegex(ValueError, "No matching"):
                bundle.get_download(ROOT, "gravity-rush", "fps-60", "PCSF00024", "09.99", "01.00")
            download.assert_not_called()
            with self.assertRaisesRegex(ValueError, "checksum"):
                bundle.get_download(ROOT, "gravity-rush", "fps-60", "PCSF00024", "01.00", "01.00")
            download.assert_called_once()

    def test_catalog_local_download_and_payload_checks(self):
        entry = {"id": "demo-fix", "source_sha256": patch.digest(self.original),
                 "payload_sha256": patch.digest(self.raw)}
        row = {**self.target, "source_sha256": entry["source_sha256"], "payload": entry,
               "folder": "games/demo/fix"}
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            path = root / "patches/games/demo/fix/variants/demo-fix.json"
            path.parent.mkdir(parents=True)
            path.write_bytes(self.raw)
            with mock_patch("tools.patch_bundle.read_manifests", return_value=[row]):
                self.assertEqual((self.raw, self.target),
                                 bundle.get_download(root, "demo", "fix", "TEST00001", "01.00", "01.00"))
                path.write_bytes(b"corrupt")
                with self.assertRaisesRegex(ValueError, "checksum"):
                    bundle.get_download(root, "demo", "fix", "TEST00001", "01.00", "01.00")


if __name__ == "__main__":
    unittest.main()
