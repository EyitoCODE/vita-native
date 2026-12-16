"""Independent per-entry patch selection across separate packs."""
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch as mock_patch

from tools import game_patch as patch, patch_bundle as bundle, patch_pack as pack

CLI = [sys.executable, "-B", str(Path(__file__).resolve().parents[1] / "tools/game_patch.py")]


class PackTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        image = bytearray(256)
        image[:7] = patch.ELF_MAGIC
        image[18] = 0x28
        self.base = bytes(image)
        self.original = self.root / "original.elf"
        self.original.write_bytes(self.base)
        self.a = self.make("first", 100, 1)
        self.b = self.make("second", 101, 2)
        self.conflict = self.make("overlap", 100, 3)
        self.first, self.second = self.root / "first.vnpack", self.root / "second.vnpack"
        self.first.write_bytes(pack.make_pack("First Pack", [("Patch A", self.a), ("Not selected", self.conflict)]))
        self.second.write_bytes(pack.make_pack("Second Pack", [("Patch B", self.b)]))

    def make(self, name, offset, byte, title="TEST00001"):
        edited = bytearray(self.base)
        edited[offset] = byte
        raw = patch.create(name, self.base, bytes(edited))
        path = self.root / (name + ".vnpatch")
        path.write_bytes(bundle.make_bundle(raw, bundle.target_info(title, "01.00", "01.00", "Test")))
        return path

    def test_mix_entries_from_two_packs_and_turn_one_off(self):
        choices = pack.selections([self.first, self.second])
        a, b = choices["1:first"][1], choices["2:second"][1]
        self.assertEqual(bytes([1, 2]), pack.apply_selection(self.original, [a, b])[100:102])
        self.assertEqual(bytes([0, 2]), pack.apply_selection(self.original, [b])[100:102])
        self.assertEqual(self.base, self.original.read_bytes())

    def test_reject_conflict_different_region_and_no_selection(self):
        choices = pack.selections([self.first, self.second])
        out = self.root / "blocked.elf"
        with self.assertRaisesRegex(ValueError, "conflict"):
            pack.write_selection(self.original, out, [choices["1:first"][1], choices["1:overlap"][1]])
        self.assertFalse(out.exists())
        other = self.make("other-region", 102, 4, title="TEST00002")
        with self.assertRaisesRegex(ValueError, "same executable and build"):
            pack.make_pack("Mixed regions", [("A", self.a), ("Other", other)])
        other_entry = pack.load_pack(other)[1][0]
        with self.assertRaisesRegex(ValueError, "same title"):
            pack.apply_selection(self.original, [choices["1:first"][1], other_entry])
        with self.assertRaisesRegex(ValueError, "No cheats"):
            pack.apply_selection(self.original, [])

    def test_pack_and_select_cli(self):
        made = self.root / "new.vnpack"
        subprocess.run([*CLI, "pack", "--name", "More cheats", "--entry", "Patch A", self.a, made],
                       check=True, capture_output=True)
        output = self.root / "picked.elf"
        cmd = [*CLI, "select", "--pack", made, "--pack", self.second]
        listing = subprocess.run(cmd, check=True, capture_output=True)
        self.assertIn(b"1:first", listing.stdout)
        subprocess.run([*cmd, "--enable", "2:second", "--original", self.original, "--output", output],
                       check=True, capture_output=True)
        self.assertEqual(bytes([0, 2]), output.read_bytes()[100:102])

    def test_desktop_pack_entries_default_off_and_toggle_independently(self):
        try:
            import tkinter as tk
        except ImportError:
            self.skipTest("Tkinter unavailable")
        try:
            root = tk.Tk()
        except tk.TclError:
            self.skipTest("No graphical desktop available")
        root.withdraw()
        self.addCleanup(root.destroy)
        from tools.patch_picker import Picker
        app = Picker(root)
        app.load([self.first, self.second])
        self.assertEqual(set(), app.enabled)
        for key in ("1:first", "2:second", "1:first"):
            app.tree.selection_set(key)
            app.toggle()
        self.assertEqual({"2:second"}, app.enabled)
        app.original.set(str(self.original))
        dest = self.root / "picker.elf"
        with mock_patch.object(app.dialog, "asksaveasfilename", return_value=str(dest)):
            app.export()
        self.assertEqual(bytes([0, 2]), dest.read_bytes()[100:102])


if __name__ == "__main__":
    unittest.main()
