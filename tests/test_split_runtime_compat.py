"""Regression checks for entry points that still use the legacy anchor helper."""
from pathlib import Path
import subprocess
import sys
import unittest

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'tools'))

from hosted_android import replace
import trophy_chime
import trophy_notification


class RuntimeSplitCompatibility(unittest.TestCase):
    def test_helper_requires_one_anchor(self):
        self.assertEqual(replace('prefix target suffix','target','new'), 'prefix new suffix')
        for text in ('missing', 'target, target'):
            with self.subTest(text=text):
                with self.assertRaisesRegex(ValueError, 'Unsupported Android exporter source: target'):
                    replace(text,'target','new')

    def test_split_runtime_cli_and_trophy_helpers_load(self):
        self.assertTrue(callable(trophy_chime.install_trophy_chime))
        self.assertTrue(callable(trophy_notification.install_trophy_notification))
        result=subprocess.run([sys.executable,'-B',str(ROOT/'tools/split_android_runtime.py'),'--help'],
                              cwd=ROOT, check=True, capture_output=True, text=True)
        self.assertIn('checkout',result.stdout)


if __name__ == '__main__':
    unittest.main()
