"""Synthetic evidence for the controlled-scene regression gate."""
from pathlib import Path
import json
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools"))
from check_gpu_fallback import check, log_lines, MAX_LINE


def stats(frame, gpu=8, software=0, skip=0):
    return (f"    gpu stats: frame {frame}: {gpu} draws on the GPU (64 indices), "
            f"{software} on the software path this frame, {skip} skipped (building), "
            "0 readbacks, tables 1 shaders 1 pipelines1")


class RenderGateTest(unittest.TestCase):
    def test_filters_window_and_counts_gpu_work(self):
        result=check([stats(1,software=2), stats(2), stats(3)], min_frames=2, start=2, end=3)
        self.assertEqual((result["status"],result["gpu_frames"],result["software_draws"]), ("pass",2,0))

    def test_exact_window_rejects_missing_prefix_middle_and_suffix(self):
        options = dict(min_frames=1, start=2, end=4, require_complete_window=True)
        self.assertEqual(check([stats(1), stats(2), stats(3), stats(4), stats(5)],
                               **options)["status"], "pass")
        for frames in ((3, 4), (2, 4), (2, 3), ()):
            with self.subTest(frames=frames):
                self.assertEqual(check([stats(f) for f in frames], **options)["status"], "fail")
        with self.assertRaisesRegex(ValueError, "explicit end"):
            check([], min_frames=1, require_complete_window=True)

    def test_fails_on_fallback_and_async_missing_draws(self):
        result=check([stats(5), stats(6,software=3,skip=1)], min_frames=2)
        self.assertEqual(result["status"],"fail")
        self.assertEqual((result["software_draws"],result["skipped_draws"]), (3,1))
        self.assertEqual(len(result["issues"]),2)

    def test_zero_and_missing_counters_do_not_pass(self):
        for lines in ([stats(1,gpu=0)], ["nothing captured"], ["gpu stats: frame 1: changed format"]):
            self.assertEqual(check(lines,min_frames=1)["status"],"fail")

    def test_duplicate_or_reset_counters_do_not_pass(self):
        for second in (2, 1):
            self.assertEqual(check([stats(2),stats(second)],min_frames=1)["status"],"fail")

    def test_translation_rejection_before_window_fails(self):
        text="vertex shader: branch at instruction 118 (unconditional, offset 76) outside the structured forms translated"
        self.assertEqual(check([text,stats(100)],min_frames=1,start=100)["structured_branch_errors"],1)
        self.assertEqual(check([text,stats(100)],min_frames=1,start=100)["status"],"fail")

    def test_log_is_bounded_and_cli_is_nonzero_on_regression(self):
        with tempfile.TemporaryDirectory() as tmp:
            log=Path(tmp)/"session.log"
            log.write_text(stats(1,software=1)+"\n")
            run=subprocess.run([sys.executable,str(ROOT/"tools/check_gpu_fallback.py"),str(log),
                                "--min-frames","1"], capture_output=True,text=True,timeout=5)
            self.assertEqual(run.returncode,1)
            self.assertEqual(json.loads(run.stdout)["software_draws"],1)
            log.write_bytes(b"x"*(MAX_LINE+1))
            with self.assertRaises(ValueError):
                list(log_lines(log))
