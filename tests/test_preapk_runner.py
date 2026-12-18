"""The pre-APK supervisor must not turn blocked child work into a pass."""
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0,str(Path(__file__).resolve().parents[1]/"tools"))
from pre_apk_checks import run


class PreApkRunnerTest(unittest.TestCase):
    def test_captures_the_failing_stage_and_first_error_log(self):
        with tempfile.TemporaryDirectory() as tmp:
            out=Path(tmp)
            with self.assertRaisesRegex(RuntimeError,"synthetic-stage exited 17"):
                run("synthetic-stage",[sys.executable,"-c",
                    "import sys; print('fixture failed', file=sys.stderr); sys.exit(17)"],out,out)
            self.assertIn("fixture failed",(out/"synthetic-stage.log").read_text())

    def test_timeout_is_not_a_pass(self):
        with tempfile.TemporaryDirectory() as tmp:
            out=Path(tmp)
            with self.assertRaisesRegex(RuntimeError,"timed out"):
                run("synthetic-hang",[sys.executable,"-c","import time; time.sleep(2)"],
                    out,out,timeout=0.1)


if __name__=="__main__":
    unittest.main()
