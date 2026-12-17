"""Check a stable Vita Native artifact before it is staged for release."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys

from android_version import RELEASE_VERSION, require_newer


ROOT = Path(__file__).resolve().parents[1]
PRODUCTION_ID = "dev.vitanative.library"


def digest(path):
    checksum = hashlib.sha256()
    with path.open("rb") as apk:
        for chunk in iter(lambda: apk.read(1024 * 1024), b""):
            checksum.update(chunk)
    return checksum.hexdigest()


def check(args):
    if not args.tag.startswith("v") or not RELEASE_VERSION.fullmatch(args.tag[1:]):
        raise ValueError("Use a stable three-part tag, for example v0.13.0.")
    version = args.tag[1:]
    expected_name = f"vita-native-{version}.apk"
    if args.apk.name != expected_name:
        raise ValueError(f"Expected the exact asset name {expected_name}.")
    pattern = json.loads(args.catalog.read_text(encoding="utf-8"))["asset_pattern"]
    if not re.fullmatch(pattern, expected_name):
        raise ValueError("The Recompa asset pattern does not accept this APK.")

    result = subprocess.run(
        [str(args.aapt2), "dump", "badging", str(args.apk)],
        check=True, capture_output=True, text=True, encoding="utf-8", errors="replace",
    )
    package = next((line for line in result.stdout.splitlines() if line.startswith("package:")), "")
    fields = dict(re.findall(r"([A-Za-z][A-Za-z0-9]*)='([^']*)'", package))
    if fields.get("name") != PRODUCTION_ID:
        raise ValueError(f"Expected application ID {PRODUCTION_ID}.")
    if fields.get("versionName") != version:
        raise ValueError(f"APK versionName must be {version}; do not rename an older APK.")
    code = int(fields["versionCode"])
    require_newer(code, args.previous_version_code)

    actual = digest(args.apk)
    if args.sha256 and actual != args.sha256.lower():
        raise ValueError("The artifact does not match the pinned SHA-256.")
    return version, code, actual


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--tag", required=True)
    parser.add_argument("--previous-version-code", type=int, action="append", required=True)
    parser.add_argument("--aapt2", default="aapt2", help="Path to aapt2 or its command name.")
    parser.add_argument("--catalog", type=Path, default=ROOT / "recompa.json")
    parser.add_argument("--sha256", help="Optional exact checksum from the frozen candidate record.")
    args = parser.parse_args()
    try:
        version, code, checksum = check(args)
    except (OSError, ValueError, KeyError, TypeError, re.error, subprocess.CalledProcessError) as exc:
        print(f"Release metadata check failed: {exc}", file=sys.stderr)
        return 1
    print(f"Release metadata OK: {PRODUCTION_ID} {version} (versionCode {code})")
    print(f"SHA-256: {checksum}")
    print("Local artifact only; verify signature, GitHub feed, and device upgrade separately.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
