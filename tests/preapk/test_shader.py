"""Headless USSE shader translation check against a prepared pre-APK exporter.

Set VN_PREAPK_EXPORTER to the pinned nativ-SP checkout prepared by the pre-APK
runner (including shared_shader_branches.patch). This builds only the genuine
translator with a tiny synthetic decoded program; neither commercial shader
bytes nor an APK, Android emulator, or GPU are required.
"""
import os
from pathlib import Path
import shutil
import struct
import subprocess
import tempfile
import unittest


EXPORTER = os.environ.get('VN_PREAPK_EXPORTER')
FIXTURE = Path(__file__).resolve().parents[1] / 'fixtures' / 'preapk_shared_exit.c'
SPIRV_VAL = os.environ.get('VN_PREAPK_SPIRV_VAL') or shutil.which('spirv-val')


@unittest.skipUnless(EXPORTER, 'needs the prepared nativ-SP tree (VN_PREAPK_EXPORTER)')
class SharedShaderExit(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        native = Path(EXPORTER).resolve()
        gfx = native / 'runtime/gfx'
        source = gfx / 'usse_spirv.c'
        if not source.is_file():
            raise RuntimeError(f'prepared translator was not found: {source}')
        cc = shutil.which('cc')
        if not cc:
            raise RuntimeError('pre-APK shader check requires a host C compiler (cc)')
        workspace = tempfile.TemporaryDirectory(prefix='vn-preapk-shader-')
        cls.addClassCleanup(workspace.cleanup)
        cls.directory = Path(workspace.name)
        cls.runner = cls.directory / 'shader-translation'
        subprocess.run([cc, '-std=gnu11', f'-I{gfx}', f'-I{native / "runtime/core"}',
                        f'-I{native / "recompiler"}', str(FIXTURE), str(source),
                        '-lm', '-o', str(cls.runner)], check=True, timeout=120)

    def translate(self, fixture, expectation, output):
        subprocess.run([str(self.runner), fixture, expectation, str(output)], check=True, timeout=10)

    def test_shared_exit_translates_to_three_structured_selections(self):
        output = self.directory / 'shared.spv'
        self.translate('shared', 'accept', output)
        raw = output.read_bytes()
        self.assertEqual(len(raw) % 4, 0)
        words = struct.unpack(f'<{len(raw) // 4}I', raw)
        self.assertEqual(words[0], 0x07230203)
        at = 5
        merges = []
        while at < len(words):
            length, opcode = words[at] >> 16, words[at] & 0xffff
            self.assertGreater(length, 0)
            self.assertLessEqual(at + length, len(words))
            if opcode == 247:  # OpSelectionMerge
                self.assertEqual(length, 3)
                merges.append(words[at + 1])
            at += length
        self.assertEqual(len(set(merges)), 3)
        self.assertEqual(len(merges), 3)

    def test_different_exit_is_rejected_without_a_module(self):
        output = self.directory / 'rejected.spv'
        self.translate('mismatch', 'reject', output)
        self.assertFalse(output.exists())

    @unittest.skipUnless(SPIRV_VAL, 'optional independent spirv-val not available')
    def test_shared_exit_passes_vulkan_spirv_validation(self):
        output = self.directory / 'validate.spv'
        self.translate('shared', 'accept', output)
        subprocess.run([SPIRV_VAL, '--target-env', 'vulkan1.1', str(output)], check=True, timeout=15)


if __name__ == '__main__':
    unittest.main()
