"""Regression tests for the Android-packaged Project Nativ analyzer hardening."""

import ast
import struct
import unittest
from types import SimpleNamespace

from tools.package_android_builder import harden_analyzer


ANALYZER_FIXTURE = '''INSN_CACHE_MAX = 131072   # Analyser.insn's memo bound (~0.55 GB)


class Module:
    def tables(self, at):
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


def patched_tables():
    source = harden_analyzer(ANALYZER_FIXTURE)
    tree = ast.parse(source)
    module_class = next(node for node in tree.body if isinstance(node, ast.ClassDef) and node.name == "Module")
    method = next(node for node in module_class.body if isinstance(node, ast.FunctionDef) and node.name == "tables")
    namespace = {"struct": struct}
    exec(compile(ast.Module(body=[method], type_ignores=[]), "<patched-analyzer>", "exec"), namespace)
    return namespace["tables"]


class AnalyzerHardeningTest(unittest.TestCase):
    def test_cache_limit_is_reduced(self):
        source = harden_analyzer(ANALYZER_FIXTURE)
        self.assertIn("INSN_CACHE_MAX = 32768", source)
        self.assertNotIn("INSN_CACHE_MAX = 131072", source)

    def test_valid_module_table_is_read(self):
        data = bytearray(0x200)
        struct.pack_into("<II", data, 0x20 + 0x24, 0x80, 0xA4)
        struct.pack_into("<H", data, 0x40 + 0x80, 0x24)
        module = SimpleNamespace(name="fixture", loads=[(1, 0x40, 0, 0, 0x100, 0x100)],
                                 mi=0x20, b=bytes(data))
        self.assertEqual(patched_tables()(module, 0x24), [(0x24, 0xC0)])

    def test_out_of_bounds_table_fails_with_context(self):
        data = bytearray(0x200)
        struct.pack_into("<II", data, 0x20 + 0x24, 0x90000000, 0x90000010)
        module = SimpleNamespace(name="bad-module", loads=[(1, 0x40, 0, 0, 0x100, 0x100)],
                                 mi=0x20, b=bytes(data))
        with self.assertRaisesRegex(ValueError, "bad-module: invalid module table range"):
            patched_tables()(module, 0x24)


if __name__ == "__main__":
    unittest.main()
