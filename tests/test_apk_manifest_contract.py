"""Exercise the generated manifest contract with disposable in-memory mutations."""
from pathlib import Path
import sys
import unittest
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools"))
from apk_manifest_contract import APP, GAME, NS, parse_xmltree, verify
from hosted_android import add_activities


class ApkManifestContractTest(unittest.TestCase):
    def fixture(self, *, package="dev.vitanative.fixture", hosted=True, builder=True, debug=True):
        root = ET.parse(ROOT / "app/src/main/AndroidManifest.xml").getroot()
        root.set("package", package)
        app = root.find("application")
        for provider in app.findall("provider"):
            provider.set(NS + "authorities", provider.get(NS + "authorities").replace("${applicationId}", package))
        if hosted:
            add_activities(root, "builder", title="PCSE00240", label="Fixture",
                           builder=builder, debuggable=debug)
        for node in app:
            name = node.get(NS + "name", "")
            if name.startswith("."):
                node.set(NS + "name", APP + name[1:])
        return root

    def verified(self, root, *, package="dev.vitanative.fixture", hosted=True, builder=True, debug=True):
        return verify(root, package=package, hosted_title="PCSE00240" if hosted else None,
                      builder=builder, debuggable=debug)

    def component(self, root, name):
        return next(node for node in root.find("application") if node.get(NS + "name") == name)

    def test_builder_legacy_and_plain_variants(self):
        self.assertEqual(len(self.verified(self.fixture())), 10)
        base = APP[:-1]
        release = self.fixture(package=base, debug=False)
        self.assertEqual(len(self.verified(release, package=base, debug=False)), 10)
        legacy = self.fixture(builder=False)
        self.assertEqual(len(self.verified(legacy, builder=False)), 6)
        plain = self.fixture(builder=False, hosted=False)
        self.assertEqual(len(self.verified(plain, hosted=False, builder=False, debug=False)), 3)

    def test_wrong_process_missing_component_and_exposed_activity_fail(self):
        for name, prop, value, error in [
            (APP + "PatchPlayActivity", "process", ":game", "expected process"),
            (GAME + "PatchedNativActivity", "exported", "true", "exported=false"),
            (GAME + "NativActivity", "process", ":patchgame", "expected process"),
            (APP + "UpdateApkProvider", "authorities", "dev.vitanative.library.updates", "update-provider"),
            (APP + "QuickSettingsProvider", "authorities", "dev.vitanative.library.quick-settings", "quick-settings-provider"),
            (APP + "QuickSettingsProvider", "grantUriPermissions", "true", "quick-settings-provider"),
            (APP + "QuickSettingsProvider", "exported", "true", "exported=false"),
            (APP + "GameRestartActivity", "exported", "true", "exported=false"),
            (APP + "GameRestartActivity", "excludeFromRecents", "false", "out of Recents"),
            (APP + "AndroidBuildService", "foregroundServiceType", "mediaPlayback", "dataSync"),
        ]:
            with self.subTest(name=name, attribute=prop):
                root = self.fixture()
                self.component(root, name).set(NS + prop, value)
                with self.assertRaisesRegex(ValueError, error):
                    self.verified(root)
        root = self.fixture()
        root.find("application").remove(self.component(root, GAME + "PatchedNativActivity"))
        with self.assertRaisesRegex(ValueError, "missing .*PatchedNativActivity"):
            self.verified(root)

    def test_wrong_identity_debug_and_permission_fail(self):
        with self.assertRaisesRegex(ValueError, "application ID"):
            self.verified(self.fixture(), package="dev.vitanative.other")
        with self.assertRaisesRegex(ValueError, "debuggable"):
            self.verified(self.fixture(), debug=False)
        root = self.fixture()
        root.remove(next(node for node in root.findall("uses-permission")
                         if node.get(NS + "name") == "android.permission.FOREGROUND_SERVICE_DATA_SYNC"))
        with self.assertRaisesRegex(ValueError, "permission set"):
            self.verified(root)

    def test_binary_manifest_dump_parsing(self):
        dump = """N: android=http://schemas.android.com/apk/res/android (line=1)
  E: manifest (line=1)
    A: package="dev.vitanative.fixture" (Raw: "dev.vitanative.fixture")
      E: application (line=2)
        A: http://schemas.android.com/apk/res/android:debuggable(0x0101000f)=true
          E: service (line=4)
            A: http://schemas.android.com/apk/res/android:foregroundServiceType(0x01010599)=0x00000001
      E: uses-permission (line=6)
        A: http://schemas.android.com/apk/res/android:name(0x01010003)="android.permission.WAKE_LOCK" (Raw: "android.permission.WAKE_LOCK")
"""
        root = parse_xmltree(dump)
        self.assertEqual(root.get("package"), "dev.vitanative.fixture")
        self.assertEqual(root.find("application").get(NS + "debuggable"), "true")
        self.assertEqual(root.find("application/service").get(NS + "foregroundServiceType"), "0x00000001")
        self.assertIsNotNone(root.find("uses-permission"))
