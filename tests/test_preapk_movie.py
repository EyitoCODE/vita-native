"""Run the real C movie bridge with deterministic host media output."""
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest

ROOT=Path(__file__).resolve().parents[1]

@unittest.skipUnless(sys.platform.startswith("linux") and shutil.which("cc") and
                     hasattr(os, "memfd_create"), "needs Linux, memfd and a C compiler")
class MovieSmokeTest(unittest.TestCase):
    def test_movie_bridge_lifecycle(self):
        with tempfile.TemporaryDirectory() as temp:
            directory=Path(temp)
            media=directory/"media"
            media.mkdir()
            for name in ("NdkMediaCodec.h","NdkMediaExtractor.h","NdkMediaFormat.h"):
                (media/name).touch()
            (directory/"app0").mkdir()
            (directory/"app0"/"real.mp4").write_bytes(b"VN01")
            exe=directory/"avplayer"
            subprocess.run(["cc","-std=c11","-D_GNU_SOURCE","-Wall","-Wextra","-Werror",
                            "-Wno-unused-function","-I",str(directory),"-I",str(ROOT/"tools/android"),
                            str(ROOT/"tests/fixtures/preapk_movie.c"),"-ldl","-pthread","-o",str(exe)],
                           check=True,timeout=30)
            run=subprocess.run([exe,directory],capture_output=True,text=True,timeout=4)
            self.assertEqual(run.returncode,0,run.stdout+run.stderr)
            self.assertIn("READY/PLAY/STOP",run.stdout)

if __name__=="__main__":
    unittest.main()
