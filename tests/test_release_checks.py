import csv
from argparse import Namespace
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))

import release_checks


class ReleaseChecksTest(unittest.TestCase):
    def test_java_suite_inventory_fails_on_new_unclassified_suite_or_stale_entry(self):
        with tempfile.TemporaryDirectory() as tmp:
            tests = Path(tmp)
            (tests / "QueueRecoveryTest.java").touch()
            (tests / "FixtureHelper.java").touch()
            release_checks.verify_java_suite_inventory(tests, ("QueueRecoveryTest",))
            with self.assertRaisesRegex(ValueError, "unclassified: QueueRecoveryTest"):
                release_checks.verify_java_suite_inventory(tests, ())
            with self.assertRaisesRegex(ValueError, "missing files: OldTest"):
                release_checks.verify_java_suite_inventory(tests, ("QueueRecoveryTest", "OldTest"))
            with self.assertRaisesRegex(ValueError, "Duplicate Java test"):
                release_checks.verify_java_suite_inventory(tests, ("QueueRecoveryTest", "QueueRecoveryTest"))

    def test_device_batch_initializes_with_separate_qa_evidence_directory(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            artifact = root / "test.apk"
            artifact.write_bytes(b"signed-test-artifact")
            args = Namespace(apk=artifact, host_only=False, serial="test", user=11, title="PCSE99995",
                             phase=3, build_tools=None, adb="adb", qa_package="dev.vitanative.auditqa")
            with patch.object(release_checks, "ROOT", root), patch.object(
                    release_checks, "snapshot", return_value=("revision", "sources")):
                qa = release_checks.Batch(args, root)
                args.qa_package = None
                production = release_checks.Batch(args, root)
            self.assertEqual(qa.package, "dev.vitanative.auditqa")
            self.assertNotEqual(qa.out, production.out)

    def test_qapackage_cannot_target_regular_apk_or_production_upgrade(self):
        runner = Path(release_checks.__file__)
        for phase, package in [(1, "dev.vitanative.library"), (6, "dev.vitanative.auditqa")]:
            with self.subTest(phase=phase, package=package):
                result = subprocess.run([sys.executable, "-B", str(runner), str(phase),
                                         "--authorized-release", "--apk", "unused.apk",
                                         "--qa-package", package, "--serial", "unused", "--user", "11"],
                                        capture_output=True, text=True)
                self.assertEqual(result.returncode, 2)
                self.assertIn("--qa-package requires an isolated", result.stderr)

    def test_actual_save_export_readback_distinguishes_seed_and_restore(self):
        title = "PCSE99995"
        with tempfile.TemporaryDirectory() as tmp:
            export = Path(tmp) / "restored.zip"
            with zipfile.ZipFile(export, "w") as archive:
                archive.writestr("vita-native-title.txt", title)
                archive.writestr("savedata0/fixture.dat", b"backup B")
            release_checks.verify_save_export(export, title, b"backup B")
            with self.assertRaisesRegex(ValueError, "Save bytes mismatch"):
                release_checks.verify_save_export(export, title, b"latest C")
            with self.assertRaisesRegex(ValueError, "Title mismatch"):
                release_checks.verify_save_export(export, "PCSE99994", b"backup B")

    def test_surface_layers_pick_buffer_not_container_or_background(self):
        name = "SurfaceView[dev.vitanative.auditqa/Main]@0"
        output = "\n".join([
            f"RequestedLayerState{{abc {name}#12 parentId=11 z=-2}}",
            f"RequestedLayerState{{abc {name}(BLAST)#13 parentId=12}}",
            f"RequestedLayerState{{Background for abc {name}#14 parentId=12}}",
            "SurfaceView[dev.vitanative.auditqa.other/Main]@0(BLAST)#15",
        ])
        self.assertEqual(release_checks.presentation_layers(output, "dev.vitanative.auditqa"),
                         [name + "(BLAST)#13"])
        self.assertEqual(release_checks.presentation_layers(name, "dev.vitanative.auditqa"), [name])
        with self.assertRaisesRegex(ValueError, "Missing"):
            release_checks.presentation_sample(set(), "8333333")

    def test_presentation_overlap_and_ordered_trace_keep_stall(self):
        old, _ = release_checks.presentation_sample(set(), "period\n0 10000000 0\n0 20000000 0")
        new, added = release_checks.presentation_sample(
            old, "0 20000000 0\n0 90000000 0\n0 100000000 0\n0 9223372036854775807 0")
        self.assertEqual(added, {90000000, 100000000})
        with self.assertRaisesRegex(ValueError, "discontinuous"):
            release_checks.presentation_sample(new, "0 200000000 0")
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "trace"
            release_checks.save_presented_frames(path, [(0.01, 10), (0.08, 70), (0.09, 10)])
            with path.with_suffix(".csv").open() as handle:
                records = list(csv.DictReader(handle))
            self.assertEqual([float(row["presented_frame_time_ms"]) for row in records], [10, 70, 10])
            self.assertEqual([float(row["elapsed_seconds"]) for row in records], [0.01, 0.08, 0.09])
            self.assertIn("Presented frame time", path.with_suffix(".svg").read_text())


if __name__ == "__main__":
    unittest.main()
