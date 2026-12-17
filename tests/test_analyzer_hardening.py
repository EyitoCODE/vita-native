"""Host checks for the bounded module-table reader in the Android builder."""
import ast
from pathlib import Path
import struct
import tempfile
from types import SimpleNamespace
import unittest
import zipfile

from tools.package_android_builder import harden_analyzer, package


ANALYZER_FIXTURE = "import struct\n\nclass Module:\n" + '''    def tables(self, at):
        """the module info's export (at 0x24) or import (at 0x2c) table entries, as (size, file offset)"""
        seg = self.loads[0]
        top, end = struct.unpack_from("<II", self.b, self.mi + at)
        o, out = seg[1] + top, []
        while o < seg[1] + end:
            size = struct.unpack_from("<H", self.b, o)[0]
            if not size:
                break
            out.append((size, o))
            o += size
        return out
'''


def packaged_tables(source):
    tree = ast.parse(source)
    klass, = [item for item in tree.body if isinstance(item, ast.ClassDef)]
    method, = [item for item in klass.body if isinstance(item, ast.FunctionDef) and item.name == "tables"]
    scope = {"struct": struct}
    exec(compile(ast.Module(body=[method], type_ignores=[]), "<synthetic tables>", "exec"), scope)
    return scope["tables"]


def module(at, size=None):
    data = bytearray(256)
    segment_start = 16
    metadata = 32
    top = 96
    end = top + (size or 0)
    struct.pack_into("<II", data, metadata + at, top, end)
    if size is not None:
        struct.pack_into("<H", data, segment_start + top, size)
    return SimpleNamespace(loads=[(1, segment_start, 0, 0, 224, 224)], mi=metadata, b=bytes(data))


class AnalyzerTablesTest(unittest.TestCase):
    def test_normal_export_and_import_formats(self):
        tables = packaged_tables(harden_analyzer(ANALYZER_FIXTURE))
        self.assertEqual([(0x20, 112)], tables(module(0x24, 0x20), 0x24))
        for size in (0x24, 0x34):
            self.assertEqual([(size, 112)], tables(module(0x2c, size), 0x2c))
        self.assertEqual([], tables(module(0x24), 0x24))

    def test_incomplete_local_buffer_gets_clear_error(self):
        tables = packaged_tables(harden_analyzer(ANALYZER_FIXTURE))
        sample = module(0x24, 0x20)
        sample.b = sample.b[:sample.mi + 0x24]
        with self.assertRaisesRegex(ValueError, "Invalid ELF module table metadata"):
            tables(sample, 0x24)

    def test_packager_writes_checked_analyzer_and_keeps_original(self):
        with tempfile.TemporaryDirectory() as work:
            path = Path(work)
            for name in ("zig/lib", "python/lib", "capstone", "nativ/pipeline",
                         "nativ/recompiler", "nativ/decrypt/vitadecrypt", "packs/PCSE00240", "kit"):
                (path / name).mkdir(parents=True)
            for name in ("zig/zig", "runner", "nativ/decrypt/nidmap.tsv",
                         "nativ/decrypt/vitadecrypt/__init__.py", "nativ/decrypt/vitadecrypt/sfo.py",
                         "packs/PCSE00240/pack.toml"):
                (path / name).touch()
            analyzer = path / "nativ/recompiler/analyze.py"
            analyzer.write_text(ANALYZER_FIXTURE, encoding="utf8")
            inputs = [path / n for n in ("zig", "runner", "python", "capstone", "nativ", "packs", "kit")]
            package(path / "output", *inputs, titles=["PCSE00240"])
            with zipfile.ZipFile(path / "output/builder.zip") as builder:
                tables = packaged_tables(builder.read("nativ/recompiler/analyze.py").decode("utf8"))
                self.assertEqual([(0x20, 112)], tables(module(0x24, 0x20), 0x24))
            self.assertEqual(ANALYZER_FIXTURE, analyzer.read_text(encoding="utf8"))
            analyzer.write_text("# different upstream revision\n", encoding="utf8")
            with self.assertRaisesRegex(ValueError, "Review the pinned analyzer"):
                package(path / "not-built", *inputs, titles=["PCSE00240"])
            self.assertFalse((path / "not-built").exists())


if __name__ == "__main__":
    unittest.main()
