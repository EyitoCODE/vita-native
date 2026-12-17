"""Run source-only checks without an APK, a device, or release credentials."""
import argparse
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET

from release_checks import APP, JAVA_PKG, HOST_TESTS, ROOT, compile_java_tests


def command(*args):
    subprocess.run(args, cwd=ROOT, check=True, timeout=180)


def check_identity():
    android = "{http://schemas.android.com/apk/res/android}"
    manifest = ET.parse(APP / "AndroidManifest.xml").getroot()
    gradle = (ROOT / "app/build.gradle").read_text(encoding="utf8")
    for key, pattern in (
        ("versionCode", r"^\s*versionCode\s+(\d+)\s*$"),
        ("versionName", r"""^\s*versionName\s+['"]([^'"]+)['"]\s*$"""),
    ):
        values = re.findall(pattern, gradle, re.M)
        if values != [manifest.get(android + key)]:
            raise ValueError(f"{key} differs between Gradle and AndroidManifest.xml")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--android", required=True, type=Path)
    parser.add_argument("--build-tools", required=True, type=Path)
    parser.add_argument("--require-all", action="store_true", help="Fail if any Python fixture skips")
    args = parser.parse_args()
    android = args.android.resolve()
    aapt = args.build_tools.resolve() / ("aapt2.exe" if os.name == "nt" else "aapt2")
    if not android.is_file() or not aapt.is_file():
        parser.error("Provide installed Android SDK platform android.jar and build-tools with aapt2.")
    result = subprocess.run(
        [sys.executable, "-B", "-m", "unittest", "discover", "-s", "tests", "-p", "test_*.py", "-v"],
        cwd=ROOT, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
        encoding="utf8", errors="replace", timeout=180,
    )
    print(result.stdout, end="", flush=True)
    count = re.search(r"^Ran ([1-9]\d*) tests?\b", result.stdout, re.M)
    if result.returncode or not count or (args.require_all and re.search(r"\bskipped=\d+", result.stdout)):
        raise ValueError("Python suite failed, ran no cases, or skipped a required case")
    check_identity()
    print("PASS Source version metadata", flush=True)
    with tempfile.TemporaryDirectory(prefix="vitanative-host-") as temp:
        classes = compile_java_tests(Path(temp), android, aapt, command, all_app=True)
        for name in HOST_TESTS:
            command("java", "-ea", "-cp", os.pathsep.join(map(str, (classes, android))), JAVA_PKG + "." + name)
            print("PASS " + name, flush=True)
    print(f"Source checks passed: {len(HOST_TESTS)} host Java suites; Python counts above. No release credit.")


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, subprocess.SubprocessError) as exc:
        sys.exit(f"Host checks failed: {exc}")
