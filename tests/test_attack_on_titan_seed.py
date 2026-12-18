"""Check that an Attack on Titan discovery seed is gated to one exact image."""
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
TITLE = "PCSE00812"
IMAGE = "47c23cff2d2f9f53ce920ff62467b99f4eb91eab64402597041f7b25a55215b8"


class AttackOnTitanSeedTest(unittest.TestCase):
    def setUp(self):
        source = (ROOT / "tools/android/generate_guest.sh").read_text(encoding="utf-8")
        start = source.index('if [ "$title" = "PCSE00812" ]')
        self.block = source[start:source.index('echo "Analyzing $title"', start)]

    def test_title_hash_and_experimental_gates_are_required(self):
        self.assertIn('&& [ -n "$app0" ]', self.block)
        self.assertIn('sha256sum < "$eboot"', self.block)
        self.assertEqual(re.findall(r'\b[a-f0-9]{64}\b', self.block), [IMAGE])
        self.assertIn("'0x813d6f7a thumb'", self.block)

    @unittest.skipUnless(shutil.which("sh"), "requires a POSIX shell")
    def test_exact_match_is_the_only_case_that_writes_a_seed(self):
        for title, digest, experimental, writes in [
            (TITLE, IMAGE, "set", True),
            (TITLE, "0" * 64, "set", False),
            ("PCSB00859", IMAGE, "set", False),
            (TITLE, IMAGE, "", False),
        ]:
            with self.subTest(title=title, digest=digest, experimental=experimental), tempfile.TemporaryDirectory() as td:
                path = Path(td)
                (path / "eboot").write_bytes(b"fixture")
                env = {"PATH": "/usr/bin:/bin"}
                shim = 'sha256sum() { cat >/dev/null; printf "%s  -\\n" "$digest"; }\n'
                command = 'set -eu; title=$1; digest=$2; app0=$3; game=$4; eboot=$5\n' + shim + self.block
                subprocess.run(["sh", "-c", command, "", title, digest, experimental, td, str(path / "eboot")],
                               check=True, capture_output=True, env=env)
                seed = path / "analysis/seeds.txt"
                self.assertEqual(seed.exists(), writes)
                if writes:
                    self.assertEqual(seed.read_text(encoding="utf-8"), "0x813d6f7a thumb\n")
