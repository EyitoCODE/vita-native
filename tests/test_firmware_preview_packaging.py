"""Build-time regression for the local official firmware preview (no firmware bytes)."""
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
from build_debug import FIRMWARE_PREVIEW_ID, check_firmware_preview

ENTRIES = ["extract_firmware.sh", "nativ/decrypt/vitadecrypt/pup.py",
           "nativ/decrypt/vitadecrypt/fat16.py", "nativ/decrypt/vitadecrypt/sce_self.py",
           "nativ/decrypt/vitadecrypt/keys.py", "bindings/Crypto/__init__.py",
           "pycryptodome-license.txt", "extractor-end.txt"]


class FirmwarePreviewTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.builder = Path(temp.name)
        (self.builder / "firmware-pup.txt").write_text("3.74", encoding="ascii")

    def write(self, entries):
        with zipfile.ZipFile(self.builder / "builder.zip", "w") as archive:
            for entry in entries:
                archive.writestr(entry, b"fake fixture")

    def test_firmware_only_entries_before_boundary(self):
        self.write(ENTRIES)
        check_firmware_preview(self.builder, FIRMWARE_PREVIEW_ID, False)

    def test_marker_does_not_replace_actual_extractor(self):
        self.write(ENTRIES[1:] + ENTRIES[:1])
        with self.assertRaisesRegex(ValueError, "lacks"):
            check_firmware_preview(self.builder, FIRMWARE_PREVIEW_ID, False)

    def test_no_implicit_game_tools(self):
        self.write(ENTRIES + ["nativ/decrypt/vitadecrypt/pfs.py"])
        with self.assertRaisesRegex(ValueError, "optional game-license tooling"):
            check_firmware_preview(self.builder, FIRMWARE_PREVIEW_ID, False)
        self.write(ENTRIES)
        (self.builder / "game-license.txt").touch()
        with self.assertRaisesRegex(ValueError, "must not enable"):
            check_firmware_preview(self.builder, FIRMWARE_PREVIEW_ID, False)

    def test_never_use_preview_guard_to_assemble_production(self):
        with self.assertRaisesRegex(ValueError, "isolated"):
            check_firmware_preview(self.builder, "dev.vitanative.library", True)


if __name__ == "__main__":
    unittest.main()
