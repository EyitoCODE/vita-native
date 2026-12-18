"""Synthetic checks for the private staged-game preparation boundary."""
from pathlib import Path
from tempfile import TemporaryDirectory
from types import ModuleType, SimpleNamespace
import importlib.util
import shutil
import sys
import unittest
from unittest.mock import Mock, patch

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("prepare_game", ROOT / "tools/android/prepare_game.py")
prepare_game = importlib.util.module_from_spec(spec)
spec.loader.exec_module(prepare_game)

TITLE = "PCSE00873"
CONTENT = "UP0000-PCSE00873_00-SYNTHETICVITA001"


class PrivateGamePreparationTest(unittest.TestCase):
    def fake_modules(self, *, title=TITLE, license_content=CONTENT):
        modules = {name: ModuleType(name) for name in [
            "vitadecrypt", "vitadecrypt.sfo", "vitadecrypt.rif", "vitadecrypt.sce_self"]}
        modules["vitadecrypt.sfo"].read_sfo_file = Mock(return_value={
            "TITLE_ID": title, "CONTENT_ID": CONTENT, "CATEGORY": "gd"})
        modules["vitadecrypt.rif"].licence_bytes = Mock(side_effect=lambda value: value)
        modules["vitadecrypt.rif"].parse_rif = Mock(return_value=SimpleNamespace(
            title_id=TITLE, content_id=license_content, klicensee=object()))
        modules["vitadecrypt.sce_self"].SelfFormatError = type("SelfFormatError", (ValueError,), {})
        modules["vitadecrypt.sce_self"].decrypt_self = Mock(return_value=b"\x7fELFsynthetic")
        return modules

    def fixture(self, folder):
        root = Path(folder)
        source = root / "vita3k" / "ux0" / "app" / TITLE
        (source / "sce_sys").mkdir(parents=True)
        (source / "sce_sys" / "param.sfo").write_bytes(b"synthetic metadata")
        header = b"SCE\x00" + b"\x00" * 28
        (source / "eboot.bin").write_bytes(header)
        source_license = root / "vita3k" / "ux0" / "license" / TITLE / (CONTENT + ".rif")
        source_license.parent.mkdir(parents=True)
        source_license.write_bytes(b"synthetic license; no secrets")
        work = root / "work"
        work.mkdir()
        stage = work / "app0"
        shutil.copytree(source, stage)
        stage_license = work / "game-license"
        shutil.copyfile(source_license, stage_license)
        return source, source_license, stage, stage_license, header

    def test_matching_licensed_self_is_written_only_to_stage(self):
        with TemporaryDirectory() as folder:
            source, source_license, stage, license, header = self.fixture(folder)
            mods = self.fake_modules()
            with patch.dict(sys.modules, mods):
                prepare_game.prepare(stage, TITLE, license)
            decoder = mods["vitadecrypt.sce_self"].decrypt_self
            decoder.assert_called_once_with(header, mods["vitadecrypt.rif"].parse_rif.return_value.klicensee)
            self.assertEqual((stage / "eboot.bin.elf").read_bytes(), b"\x7fELFsynthetic")
            self.assertFalse(license.exists())
            self.assertFalse((source / "eboot.bin.elf").exists())
            self.assertEqual((source / "eboot.bin").read_bytes(), header)
            self.assertEqual(source_license.read_bytes(), b"synthetic license; no secrets")

    def test_nested_executable_gets_a_sidecar_at_the_original_relative_path(self):
        with TemporaryDirectory() as folder:
            source, _, stage, license, header = self.fixture(folder)
            relative = Path("games/PlayStationExtension.suprx")
            for base in (source, stage):
                (base / relative.parent).mkdir()
                (base / relative).write_bytes(header)
                (base / relative.parent / "texture.bin").write_bytes(b"not a module")
            mods = self.fake_modules()
            with patch.dict(sys.modules, mods):
                prepare_game.prepare(stage, TITLE, license)
            self.assertEqual(mods["vitadecrypt.sce_self"].decrypt_self.call_count, 2)
            sidecar = relative.with_name(relative.name + ".elf")
            self.assertEqual((stage / sidecar).read_bytes(), mods["vitadecrypt.sce_self"].decrypt_self.return_value)
            self.assertFalse((source / sidecar).exists())
            self.assertFalse((stage / relative.parent / "texture.bin.elf").exists())

    def test_changed_source_title_rejected_before_opening_license(self):
        with TemporaryDirectory() as folder:
            _, _, stage, license, _ = self.fixture(folder)
            mods = self.fake_modules(title="PCSE00001")
            with patch.dict(sys.modules, mods):
                with self.assertRaisesRegex(ValueError, "different title"):
                    prepare_game.prepare(stage, TITLE, license)
            mods["vitadecrypt.rif"].licence_bytes.assert_not_called()
            mods["vitadecrypt.sce_self"].decrypt_self.assert_not_called()
            self.assertFalse((stage / "eboot.bin.elf").exists())

    def test_wrong_edition_is_not_forwarded_to_decoder(self):
        with TemporaryDirectory() as folder:
            _, _, stage, license, _ = self.fixture(folder)
            mods = self.fake_modules(license_content="wrong-edition")
            with patch.dict(sys.modules, mods):
                with self.assertRaisesRegex(ValueError, "this edition"):
                    prepare_game.prepare(stage, TITLE, license)
            mods["vitadecrypt.sce_self"].decrypt_self.assert_not_called()
            self.assertFalse((stage / "eboot.bin.elf").exists())


if __name__ == "__main__":
    unittest.main()
