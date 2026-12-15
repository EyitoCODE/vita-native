"""Regression tests for the offline community patch tool."""
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

from tools import game_patch as patch


def fake_elf():
    image = bytearray(65_600)
    image[:7] = patch.ELF_MAGIC
    image[18] = 0x28
    return bytes(image)


class GamePatchTests(unittest.TestCase):
    def setUp(self):
        self.original = fake_elf()
        edited = bytearray(self.original)
        edited[65_505:65_575] = b"\xa5" * 70
        edited[100] = 2
        self.modified = bytes(edited)
        self.raw = patch.create("synthetic-60", self.original, self.modified)

    def test_round_trip_and_deterministic_output(self):
        payload = patch.decode_payload(self.raw)
        self.assertEqual(3, patch.verify(payload, self.original))
        self.assertEqual(patch.digest(self.modified), payload["output_sha256"])
        self.assertEqual(64, len(bytes.fromhex(payload["edits"][1][1])))
        self.assertEqual(self.raw, patch.create("synthetic-60", self.original, self.modified))

    def test_compare_marks_matching_sites_on_different_build_as_unapproved(self):
        payload = patch.decode_payload(self.raw)
        candidate = bytearray(self.original)
        candidate[500] = 1
        self.assertEqual(
            {"same_source": False, "matching": 3, "different": 0, "out_of_bounds": 0},
            patch.compare(payload, self.original, bytes(candidate)),
        )
        self.assertTrue(patch.compare(payload, self.original, self.original)["same_source"])

    def test_compare_distinguishes_different_and_missing_sites(self):
        candidate = bytearray(self.original[:65_550])
        candidate[100] = 1
        self.assertEqual(
            {"same_source": False, "matching": 0, "different": 1, "out_of_bounds": 2},
            patch.compare(patch.decode_payload(self.raw), self.original, bytes(candidate)),
        )

    def test_rejects_another_build(self):
        altered = bytearray(self.original)
        altered[500] = 1
        with self.assertRaisesRegex(ValueError, "Source hash"):
            patch.verify(patch.decode_payload(self.raw), bytes(altered))

    def test_rejects_incorrect_original_or_output(self):
        payload = patch.decode_payload(self.raw)
        payload["edits"][0][1] = "ff"
        with self.assertRaisesRegex(ValueError, "Expected original"):
            patch.verify(payload, self.original)
        payload = patch.decode_payload(self.raw)
        payload["output_sha256"] = "0" * 64
        with self.assertRaisesRegex(ValueError, "output hash"):
            patch.verify(payload, self.original)

    def test_rejects_overlap_bounds_and_boolean_offset(self):
        for bad in ([100, "00", "03"], [-1, "00", "03"], [65_600, "00", "03"], [True, "00", "03"]):
            with self.subTest(bad=bad):
                payload = patch.decode_payload(self.raw)
                payload["edits"].insert(1, bad)
                with self.assertRaises(ValueError):
                    patch.verify(payload, self.original)

    def test_rejects_non_elf_identity_and_size_change(self):
        for edited in (self.original, self.modified + b"\0", b"SCE\0", b"\x7fPKG"):
            with self.subTest(size=len(edited)):
                with self.assertRaises(ValueError):
                    patch.create("synthetic-60", self.original, edited)

    def test_rejects_oversized_and_duplicate_payload(self):
        with self.assertRaisesRegex(ValueError, "128 KiB"):
            patch.decode_payload(b" " * (patch.MAX_PAYLOAD + 1))
        with self.assertRaisesRegex(ValueError, "Duplicate"):
            patch.decode_payload(b'{"id":"one","id":"two"}')
        with self.assertRaisesRegex(ValueError, "changed bytes"):
            patch.create("synthetic-60", self.original, self.original[:52] + b"\xff" * (len(self.original) - 52))

    def test_cli_never_overwrites_input_or_existing_output(self):
        root = Path(__file__).resolve().parents[1]
        with tempfile.TemporaryDirectory() as work:
            original = Path(work) / "original.elf"
            modified = Path(work) / "modified.elf"
            output = Path(work) / "synthetic-60.json"
            original.write_bytes(self.original)
            modified.write_bytes(self.modified)
            cli = [sys.executable, "-B", str(root / "tools/game_patch.py")]
            command = [*cli, "create", "--id", "synthetic-60", original, modified, output]
            subprocess.run(command, check=True, capture_output=True)
            subprocess.run([*cli, "verify", original, output], check=True, capture_output=True)
            report = subprocess.run([*cli, "compare", original, output, modified],
                                    check=True, capture_output=True, text=True)
            self.assertIn("not approved", report.stdout)
            expected = json.loads(output.read_bytes())
            self.assertNotEqual(0, subprocess.run(command, capture_output=True).returncode)
            self.assertEqual(expected, json.loads(output.read_bytes()))
            self.assertEqual(self.original, original.read_bytes())
            self.assertEqual(self.modified, modified.read_bytes())


if __name__ == "__main__":
    unittest.main()
