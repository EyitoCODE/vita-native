"""Inventory an APK and its builder toolkit locally, without loading any packaged code."""
import argparse
from collections import Counter, defaultdict
import hashlib
import json
from pathlib import Path
import re
import shutil
import stat
import tempfile
import zipfile

MIB = 1024 * 1024
APK_LIMIT = 2 * 1024 * MIB
TOOLKIT_LIMIT = 768 * MIB
ZIP_ENTRY_LIMIT = 100_000
ZIP_TOTAL_LIMIT = 2 * 1024 * MIB
TOOLKIT = "assets/builder.zip"
FIRMWARE_MARKER = "assets/firmware-pup.txt"
GAME_LICENSE_MARKER = "assets/game-license.txt"
TEST_PATCH_MARKER = "assets/test-game-patches.txt"
FIRMWARE_TOOLS = {
    "extract_firmware.sh", "extractor-end.txt", "nativ/decrypt/vitadecrypt/pup.py",
    "nativ/decrypt/vitadecrypt/fat16.py", "nativ/decrypt/vitadecrypt/sce_self.py",
    "nativ/decrypt/vitadecrypt/keys.py", "bindings/Crypto/__init__.py", "pycryptodome-license.txt",
}
OPTIONAL_GAME_TOOLS = {"nativ/decrypt/vitadecrypt/" + name + ".py" for name in ("pkg", "pfs", "rif")}
PAYLOAD_EXTENSIONS = {".pup", ".pkg", ".vpk", ".rif", ".self", ".elf", ".img", ".iso",
                      ".pem", ".key", ".keystore", ".jks", ".p12", ".pfx"}
NESTED_EXTENSIONS = {".zip", ".apk", ".aab", ".tar", ".tgz", ".gz", ".xz", ".7z", ".rar"}


def index(archive):
    entries = archive.infolist()
    if len(entries) > ZIP_ENTRY_LIMIT or sum(item.file_size for item in entries) > ZIP_TOTAL_LIMIT:
        raise ValueError("Archive exceeds inventory size limits.")
    names = set()
    files = {}
    for item in entries:
        name = item.orig_filename.rstrip("/")
        if (not name or item.orig_filename != item.filename or len(name) > 500
                or re.search(r"[\x00-\x1f\x7f\\:]", name)
                or any(part in ("", ".", "..") for part in name.split("/"))):
            raise ValueError("Archive contains an invalid member name.")
        if name in names or item.flag_bits & 1 or stat.S_ISLNK(item.external_attr >> 16):
            raise ValueError("Archive contains a duplicate, encrypted, or linked entry.")
        names.add(name)
        if not item.is_dir():
            files[name] = item
    return files


def sha_stream(stream):
    return hashlib.file_digest(stream, "sha256").hexdigest()


def entry(archive, item):
    with archive.open(item) as source:
        return {"path": item.filename, "bytes": item.file_size, "sha256": sha_stream(source)}


def findings(files, *, toolkit=False):
    hits = Counter()
    for name in files:
        parts = name.lower().split("/")
        leaf = parts[-1]
        if (Path(leaf).suffix in PAYLOAD_EXTENSIONS or leaf in {"work.bin", "eboot.bin", "eboot.bin.elf", "id_rsa"}
                or leaf.startswith("libvitanative_")
                or set(parts[:-1]) & {"savedata", "savedata0", "save-backups", "captures", "nativ-data"}):
            hits["possible-game-firmware-save-or-key-material"] += 1
        if Path(leaf).suffix in NESTED_EXTENSIONS and (toolkit or name != TOOLKIT):
            hits["additional-nested-archive-needs-review"] += 1
    return hits


def toolkit_inventory(apk, item):
    if item.file_size > TOOLKIT_LIMIT:
        raise ValueError("Nested builder toolkit exceeds inventory size limits.")
    with tempfile.SpooledTemporaryFile(max_size=8 * MIB) as temp:
        with apk.open(item) as source:
            shutil.copyfileobj(source, temp, length=MIB)
        temp.seek(0)
        digest = sha_stream(temp)
        temp.seek(0)
        with zipfile.ZipFile(temp) as toolkit:
            files = index(toolkit)
            buckets = defaultdict(lambda: {"entries": 0, "uncompressed_bytes": 0})
            for name, info in files.items():
                top = name.partition("/")[0]
                # Group root scripts/notices together; they are itemized separately below.
                if "/" not in name:
                    top = "(root)"
                stat = buckets[top]
                stat["entries"] += 1
                stat["uncompressed_bytes"] += info.file_size
            notices = [entry(toolkit, item) for name, item in sorted(files.items())
                       if "/" not in name and any(key in name.lower() for key in ("license", "notice"))]
            optional = sorted(OPTIONAL_GAME_TOOLS & files.keys())
            result = {
                "sha256": digest, "bytes": item.file_size, "entries": len(files),
                "roots": dict(buckets), "notices": notices,
                "missing_firmware_tools": sorted(FIRMWARE_TOOLS - files.keys()),
                "optional_game_tools_present": optional,
                "findings": dict(findings(files, toolkit=True)),
            }
    return result


def inspect(apk_path):
    if apk_path.stat().st_size > APK_LIMIT:
        raise ValueError("APK exceeds inventory size limits.")
    with apk_path.open("rb") as raw:
        apk_hash = sha_stream(raw)
        raw.seek(0)
        with zipfile.ZipFile(raw) as apk:
            files = index(apk)
            native = [entry(apk, item) for name, item in sorted(files.items()) if name.startswith("lib/")
                      and name.endswith(".so") and not name.split("/")[-1].startswith("libvitanative_")]
            notices = [entry(apk, item) for name, item in sorted(files.items()) if name.startswith("assets/licenses/")]
            flags = {"firmware": FIRMWARE_MARKER in files, "game_license": GAME_LICENSE_MARKER in files,
                     "test_patches": TEST_PATCH_MARKER in files}
            if flags["firmware"]:
                with apk.open(FIRMWARE_MARKER) as marker:
                    flags["firmware_3_74"] = files[FIRMWARE_MARKER].file_size <= 16 and marker.read(17).strip() == b"3.74"
            return {
                "schema": 1, "apk_sha256": apk_hash, "entries": len(files),
                "apk_uncompressed_bytes": sum(item.file_size for item in files.values()),
                "flags": flags, "native_libraries": native, "notices": notices,
                "toolkit": toolkit_inventory(apk, files[TOOLKIT]) if TOOLKIT in files else None,
                "findings": dict(findings(files)),
            }


def check_policy(report, *, release_content=False, firmware_only=False):
    issues = []
    toolkit = report["toolkit"]
    if release_content:
        if report["flags"]["test_patches"]:
            issues.append("Packaged test-game-patches marker must be absent from release content.")
        if report["findings"] or (toolkit and toolkit["findings"]):
            issues.append("Unexpected archive/member categories need manual review; see inventory findings.")
    if firmware_only:
        if not report["flags"].get("firmware_3_74") or toolkit is None or toolkit["missing_firmware_tools"]:
            issues.append("The firmware-only profile needs the 3.74 marker and the documented toolkit files.")
        if report["flags"]["game_license"] or (toolkit and toolkit["optional_game_tools_present"]):
            issues.append("The firmware-only profile must exclude optional game-license and package tooling.")
    return issues


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--report", type=Path, help="Write a new JSON file instead of printing.")
    parser.add_argument("--release-content", action="store_true", help="Reject QA markers and suspicious member categories.")
    parser.add_argument("--firmware-only", action="store_true", help="Require the firmware-only builder layout.")
    args = parser.parse_args()
    try:
        report = inspect(args.apk)
        issues = check_policy(report, release_content=args.release_content, firmware_only=args.firmware_only)
        report["policy_issues"] = issues
        encoded = json.dumps(report, sort_keys=True, indent=2) + "\n"
        if args.report:
            with args.report.open("x", encoding="utf-8") as output:
                output.write(encoded)
        else:
            print(encoded, end="")
        if issues:
            parser.exit(1, "APK inventory flagged: " + " ".join(issues) + "\n")
    except (OSError, ValueError, RuntimeError, zipfile.BadZipFile, NotImplementedError) as error:
        parser.exit(1, f"APK inventory failed: {error}\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
