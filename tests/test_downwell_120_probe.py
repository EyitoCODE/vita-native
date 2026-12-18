import sys, unittest
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
from downwell_120_probe import probe

class Downwell120ProbeTest(unittest.TestCase):
    def test_refuses_any_unmatched_revision(self):
        for invalid in (b"", b"FORM", b"FORM" + bytes(256)):
            with self.subTest(length=len(invalid)), self.assertRaisesRegex(ValueError, "exact stock"):
                probe(invalid)
