"""Wizard export and button-flow tests using synthetic executable bytes."""
import json
from pathlib import Path
import tempfile
import time
import unittest
from unittest.mock import patch as mock_patch

from tools import game_patch as patch, patch_bundle, patch_catalog, patch_wizard as wizard


class WizardTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.folder = Path(tmp.name)
        self.original, self.edited = self.folder / "original.elf", self.folder / "edited.elf"
        image = bytearray(260)
        image[:7] = patch.ELF_MAGIC
        image[18] = 0x28
        self.original.write_bytes(image)
        image[100:103] = bytes([1, 2, 3])
        self.edited.write_bytes(image)
        self.details = wizard.Details("Fixture Game", "fixture-game", "Timing test", "timing-r1",
                                     "Changes the fixture timing", "fps", "example-author",
                                     "Test Region", "TEST00001", "01.01", "01.00")

    def test_preview_and_export_share_only_generated_patch_material(self):
        preview = wizard.create_preview(self.details, self.original, self.edited)
        self.assertIn("1 edit ranges, 3 changed bytes", preview.text())
        self.assertIn("00000064", preview.text())
        self.assertNotIn(str(self.folder), preview.text())
        original_bytes, edited_bytes = self.original.read_bytes(), self.edited.read_bytes()
        out = wizard.export_preview(preview, self.folder)
        files = {p.relative_to(out).as_posix() for p in out.rglob("*") if p.is_file()}
        patch_dir = "patches/games/fixture-game/timing-r1/"
        self.assertEqual({"timing-r1.vnpatch", "PULL_REQUEST.md", patch_dir + "manifest.json",
                          patch_dir + "TESTING.md", patch_dir + "variants/timing-r1.json"}, files)
        payload, raw, target = patch_bundle.read_patch(out / "timing-r1.vnpatch")
        self.assertEqual(1, patch.verify(payload, original_bytes))
        self.assertEqual(self.details.target(), target)
        self.assertEqual(raw, (out / patch_dir / "variants/timing-r1.json").read_bytes())
        self.assertEqual(original_bytes, self.original.read_bytes())
        self.assertEqual(edited_bytes, self.edited.read_bytes())
        self.assertIn("Gameplay not tested", (out / "PULL_REQUEST.md").read_text())
        self.assertNotIn(str(self.folder), (out / "PULL_REQUEST.md").read_text())
        with self.assertRaises(FileExistsError):
            wizard.export_preview(preview, self.folder)

    def test_export_is_lintable_after_finishing_evidence(self):
        out = wizard.export_preview(wizard.create_preview(self.details, self.original, self.edited), self.folder)
        asset = out / "app/src/main/assets"
        asset.mkdir(parents=True)
        (asset / "game-patches.json").write_text("[]")
        report = out / self.details.catalog_folder / "TESTING.md"
        with self.assertRaisesRegex(ValueError, "DRAFT"):
            patch_catalog.read_manifests(out)
        report.write_text("# Evidence\nVerified on a synthetic fixture, gameplay not tested.\n")
        rows = patch_catalog.read_manifests(out)
        self.assertEqual("review-only", rows[0]["availability"])
        self.assertEqual("patch-verified", rows[0]["evidence"])

    def test_invalid_id_no_diff_and_resized_copy_are_rejected(self):
        from dataclasses import replace
        with self.assertRaisesRegex(ValueError, "hyphenated"):
            wizard.create_preview(replace(self.details, patch_id="../escape"), self.original, self.edited)
        with self.assertRaisesRegex(ValueError, "No differences"):
            wizard.create_preview(self.details, self.original, self.original)
        self.edited.write_bytes(self.edited.read_bytes() + b"\0")
        with self.assertRaisesRegex(ValueError, "same length"):
            wizard.create_preview(self.details, self.original, self.edited)

    def test_desktop_buttons_preview_invalidate_and_export(self):
        try:
            import tkinter as tk
            root = tk.Tk()
        except (ImportError, RuntimeError) as error:
            self.skipTest(f"Tkinter unavailable: {error}")
        except Exception as error:
            if error.__class__.__name__ == "TclError":
                self.skipTest("No graphical desktop available")
            raise
        root.withdraw()
        app = wizard.Wizard(root)
        self.addCleanup(app.close)
        for key, value in vars(self.details).items():
            app.fields[key].set(value)
        app.fields["original"].set(str(self.original))
        app.fields["edited"].set(str(self.edited))

        def complete_preview():
            app.check_button.invoke()
            deadline = time.monotonic() + 5
            while app.pending is not None and time.monotonic() < deadline:
                root.update()
                time.sleep(0.02)
            self.assertIsNotNone(app.preview)
            self.assertEqual("normal", str(app.export_button.cget("state")))

        complete_preview()
        self.assertIn("00000064", app.output.get("1.0", "end"))
        app.fields["description"].set("Revised fixture description")
        self.assertIsNone(app.preview)
        self.assertEqual("disabled", str(app.export_button.cget("state")))
        complete_preview()
        with mock_patch.object(app.dialog, "askdirectory", return_value=str(self.folder)), \
             mock_patch.object(app.messagebox, "showinfo") as success:
            app.export_button.invoke()
            success.assert_called_once()
        manifest = self.folder / "fixture-game-timing-r1-submission" / self.details.catalog_folder / "manifest.json"
        self.assertEqual("Revised fixture description", json.loads(manifest.read_text())["description"])


if __name__ == "__main__":
    unittest.main()
