"""Source drift, binary manifest metadata, and upgrade baseline fixtures."""
from pathlib import Path
import sys
from tempfile import TemporaryDirectory
import unittest
import xml.etree.ElementTree as ET

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
from android_version import AndroidVersion, MAX_VERSION_CODE, NS, require_newer, source_version, verify_packaged_version
from build_debug import build


def manifest(code="25", name="0.15.0"):
    return ET.Element("manifest", {NS + "versionCode": code, NS + "versionName": name})


class AndroidVersionTest(unittest.TestCase):
    def test_source_requires_matching_unique_literals(self):
        with TemporaryDirectory() as temp:
            android = Path(temp) / "AndroidManifest.xml"
            gradle = Path(temp) / "build.gradle"
            ET.ElementTree(manifest()).write(android, encoding="utf-8")
            good = "android {\n versionCode 25\n versionName '0.15.0'\n}\n"
            gradle.write_text(good, encoding="utf-8")
            self.assertEqual(source_version(android, gradle), AndroidVersion(25, "0.15.0"))
            for bad in (good.replace("25", "24"), good.replace("0.15.0", "0.14.0"),
                        good + "versionCode 25\n", good.replace("'0.15.0'", "project.version"),
                        good.replace("'0.15.0'", "'" + '0.15.0"')):
                with self.subTest(gradle=bad):
                    gradle.write_text(bad, encoding="utf-8")
                    with self.assertRaises(ValueError):
                        source_version(android, gradle)

    def test_packaged_version_must_match_both_fields(self):
        expected = AndroidVersion(25, "0.15.0")
        verify_packaged_version(manifest(), expected)
        for code, name in (("24", "0.15.0"), ("25", "0.14.0"), ("0", "0.15.0"),
                           (str(MAX_VERSION_CODE + 1), "0.15.0"), ("25", "@string/app_version")):
            with self.subTest(code=code, name=name), self.assertRaises(ValueError):
                verify_packaged_version(manifest(code, name), expected)
        major = manifest()
        major.set(NS + "versionCodeMajor", "1")
        with self.assertRaisesRegex(ValueError, "versionCodeMajor"):
            verify_packaged_version(major, expected)

    def test_baseline_gate_is_higher_than_all_and_requires_evidence(self):
        require_newer(25, [19, 24, 22])
        for baselines in ([], [0], [24, 25], [26, 19], [MAX_VERSION_CODE + 1]):
            with self.subTest(baselines=baselines), self.assertRaises(ValueError):
                require_newer(25, baselines)

    def test_actual_packager_entry_refuses_equal_release_baseline_before_sdk_access(self):
        no_sdk = Path("no-test-sdk")
        root = Path(__file__).resolve().parents[1]
        current = source_version(root / "app/src/main/AndroidManifest.xml", root / "app/build.gradle")
        with self.assertRaisesRegex(ValueError, "highest supplied upgrade baseline"):
            build(no_sdk, no_sdk, no_sdk, release_unsigned=True, previous_version_codes=[current.code])
        with self.assertRaisesRegex(ValueError, "Supply each supported upgrade baseline"):
            build(no_sdk, no_sdk, no_sdk, release_unsigned=True)
