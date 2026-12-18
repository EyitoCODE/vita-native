"""The pre-APK supervisor must not turn blocked child work into a pass."""
import os
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0,str(Path(__file__).resolve().parents[1]/"tools"))
from pre_apk_checks import python_dependency_probe, run


class PreApkRunnerTest(unittest.TestCase):
    def test_captures_the_failing_stage_and_first_error_log(self):
        with tempfile.TemporaryDirectory() as tmp:
            out=Path(tmp)
            with self.assertRaisesRegex(RuntimeError,"synthetic-stage exited 17"):
                run("synthetic-stage",[sys.executable,"-c",
                    "import sys; print('fixture failed', file=sys.stderr); sys.exit(17)"],out,out)
            self.assertIn("fixture failed",(out/"synthetic-stage.log").read_text())

    def test_reads_exact_exporter_pins_without_running_requirements(self):
        with tempfile.TemporaryDirectory() as tmp:
            requirements=Path(tmp)/"requirements.txt"
            requirements.write_text("# dependencies\ncapstone==5.0.9\npycryptodome==3.24.0\n",
                                    encoding="utf-8")
            _, pins=python_dependency_probe(requirements)
            self.assertEqual(pins, {"capstone":"5.0.9", "pycryptodome":"3.24.0"})
            with requirements.open("a",encoding="utf-8") as file:
                file.write("capstone==5.0.0\n")
            with self.assertRaisesRegex(ValueError,"Duplicate runtime pin"):
                python_dependency_probe(requirements)
            requirements.write_text("capstone>=5.0.9\n",encoding="utf-8")
            with self.assertRaisesRegex(ValueError,"pinned exporter's runtime requirements"):
                python_dependency_probe(requirements)

    def test_wrong_dependency_version_stops_before_import(self):
        with tempfile.TemporaryDirectory() as tmp:
            out=Path(tmp)
            requirements=out/"requirements.txt"
            requirements.write_text("capstone==5.0.9\npycryptodome==3.24.0\n",encoding="utf-8")
            probe, _=python_dependency_probe(requirements)
            installed=out/"capstone-4.9.0.dist-info"
            installed.mkdir()
            (installed/"METADATA").write_text("Name: capstone\nVersion: 4.9.0\n",encoding="utf-8")
            env=dict(os.environ, PYTHONPATH=str(out))
            with self.assertRaisesRegex(RuntimeError,"capstone 4.9.0 does not match the exporter pin 5.0.9"):
                run("wrong-pin",[*probe,"capstone","5.0.9","not_an_importable_module"],out,out,env=env)

    def test_timeout_is_not_a_pass(self):
        with tempfile.TemporaryDirectory() as tmp:
            out=Path(tmp)
            with self.assertRaisesRegex(RuntimeError,"timed out"):
                run("synthetic-hang",[sys.executable,"-c","import time; time.sleep(2)"],
                    out,out,timeout=0.1)


if __name__=="__main__":
    unittest.main()
