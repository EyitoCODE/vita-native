"""Synthetic APK and toolkit inventories; no APK code or external files are executed."""
import hashlib
import io
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
import inventory_apk as audit


def archive(items):
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w") as zipped:
        for key, data in items.items():
            zipped.writestr(key, data)
    return out.getvalue()


class InventoryApkTest(unittest.TestCase):
    def test_prepared_inventory_and_marker_contract(self):
        files = {name: b"fixture" for name in audit.PREPARED_FILES}
        entries = {audit.PREPARED: archive(files), "assets/prepared-only.txt": b"1\r\n",
                   "assets/prepared-compatibility.txt": b"a" * 64 + b"\n"}
        self.assertEqual(audit.check_policy(self.inspect(entries), release_content=True), [])
        for key, bad in [(audit.TOOLKIT, archive(files)), ("assets/prepared-only.txt", b"0"),
                         ("assets/prepared-compatibility.txt", b"no"),
                         ("assets/prepared-compatibility.txt", b"a" * 64),
                         ("assets/prepared-only.txt", b" 1")]:
            with self.assertRaises(ValueError):
                self.inspect({**entries, key: bad})
        files.pop("guest_module.c")
        files["python/lib/_testbuffer.so"] = b"fixture"
        report = self.inspect({**entries, audit.PREPARED: archive(files)})
        self.assertEqual(len(audit.check_policy(report, release_content=True)), 2)

    def inspect(self, entries):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "fixture.apk"
            path.write_bytes(archive(entries))
            return audit.inspect(path)

    def test_firmware_only_inventory_and_hashes(self):
        toolkit = {name: b"synthetic" for name in audit.FIRMWARE_TOOLS}
        toolkit["pycryptodome-license.txt"] = b"notice"
        toolkit["kit/build-helper.c"] = b"compiler"
        nested = archive(toolkit)
        entries = {audit.FIRMWARE_MARKER: b"3.74", audit.TOOLKIT: nested,
                   "lib/arm64-v8a/libSDL3.so": b"runtime",
                   "assets/licenses/components.txt": b"notices"}
        report = self.inspect(entries)
        self.assertEqual(report["apk_sha256"], hashlib.sha256(archive(entries)).hexdigest())
        self.assertEqual(report["toolkit"]["sha256"], hashlib.sha256(nested).hexdigest())
        self.assertEqual(report["toolkit"]["roots"]["kit"], {"entries": 1, "uncompressed_bytes": 8})
        self.assertEqual(report["native_libraries"][0]["sha256"], hashlib.sha256(b"runtime").hexdigest())
        self.assertEqual(report["toolkit"]["notices"][0]["path"], "pycryptodome-license.txt")
        self.assertEqual(audit.check_policy(report, release_content=True, firmware_only=True), [])

    def test_release_content_flags_qa_markers_and_payload_signals(self):
        report = self.inspect({audit.TEST_PATCH_MARKER: b"1",
                               "assets/example/PSVUPDAT.PUP": b"fixture",
                               audit.TOOLKIT: archive({"scratch/work.bin": b"fixture", "private.zip": b"fixture"})})
        self.assertEqual(sum(report["findings"].values()), 1)
        self.assertEqual(sum(report["toolkit"]["findings"].values()), 2)
        issues = audit.check_policy(report, release_content=True)
        self.assertEqual(len(issues), 2)
        self.assertNotIn("work.bin", str(report))
        self.assertNotIn("PSVUPDAT", str(report))

    def test_firmware_only_profile_rejects_missing_or_optional_tools(self):
        report = self.inspect({audit.FIRMWARE_MARKER: b"3.74", audit.GAME_LICENSE_MARKER: b"1",
                               audit.TOOLKIT: archive({"nativ/decrypt/vitadecrypt/pkg.py": b"fixture"})})
        issues = audit.check_policy(report, firmware_only=True)
        self.assertEqual(len(issues), 2)
        self.assertIn("extract_firmware.sh", report["toolkit"]["missing_firmware_tools"])

    def test_invalid_archive_layout_and_limits(self):
        for path in ("../escape", "assets//odd", r"assets\\odd"):
            with self.subTest(path=path), self.assertRaisesRegex(ValueError, "invalid member"):
                self.inspect({path: b"fixture"})
        with patch.object(audit, "TOOLKIT_LIMIT", 1):
            with self.assertRaisesRegex(ValueError, "Nested builder toolkit"):
                self.inspect({audit.TOOLKIT: archive({"a": b"fixture"})})
        with self.assertRaisesRegex(ValueError, "duplicate"):
            self.inspect({"assets/a": b"file", "assets/a/": b""})

    def test_review_markers_are_read_only(self):
        files = {name: b"synthetic" for name in audit.PREPARED_FILES}
        prepared = {audit.PREPARED: archive(files), "assets/prepared-only.txt": b"1\n",
                    "assets/prepared-compatibility.txt": b"a" * 64 + b"\n"}
        for marker in sorted(audit.REVIEW_REQUIRED_MARKERS):
            with self.subTest(marker=marker):
                report = self.inspect({**prepared, marker: b"synthetic capability"})
                self.assertIn(marker, report["review_required_markers"])
                self.assertTrue(audit.check_policy(report))
                self.assertTrue(audit.check_policy(report, release_content=True))
                with self.assertRaises(ValueError):
                    self.inspect({**prepared, marker.upper(): b"synthetic capability"})
        for companion in (audit.PKG_INSTALLER, audit.FIRMWARE_EXTRACTOR):
            with self.subTest(companion=companion):
                report = self.inspect({**prepared, companion: archive({"fixture.txt": b"synthetic"})})
                self.assertTrue(audit.check_policy(report))
                self.assertTrue(audit.check_policy(report, release_content=True))
