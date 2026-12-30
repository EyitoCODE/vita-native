"""Local ARM64 ELF alignment and per-path content comparison for APKs."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import struct
import sys
import zipfile
import zlib

from inventory_apk import APK_LIMIT, MIB, index

PREFIX = "lib/arm64-v8a/"
ZIG = PREFIX + "libvita_zig.so"
PAGE = 16384
HEADER = struct.Struct("<16sHHIQQQIHHHHHH")
PROGRAM = struct.Struct("<IIQQQQQQ")
WINDOW = MIB


def loads(data, size, row):
    if len(data) < HEADER.size:
        raise ValueError("short ELF header")
    ident, kind, machine, version, _, offset, _, _, eh, stride, count, *_ = HEADER.unpack_from(data)
    if ident[:7] != b"\x7fELF\x02\x01\x01" or (machine, version) != (183, 1):
        raise ValueError("expected little-endian ELF64 AArch64")
    row["elf_type"] = {2: "ET_EXEC", 3: "ET_DYN"}.get(kind, f"unknown({kind})")
    if kind != 3 and not (kind == 2 and row["path"] == ZIG):
        raise ValueError(f"unexpected ELF type for {row['role']}")
    if (eh != HEADER.size or stride != PROGRAM.size or offset < eh
            or not 1 <= count <= 1024 or offset + count * stride > len(data)):
        raise ValueError("invalid or unsupported program header table")
    result = []
    for i in range(count):
        typ, _, pos, addr, _, length, memory, align = PROGRAM.unpack_from(data, offset + i * stride)
        if typ != 1:
            continue
        if length > memory or pos + length > size or addr + memory > 1 << 64:
            raise ValueError(f"invalid PT_LOAD range at header {i}")
        ok = align >= PAGE and align & (align - 1) == 0 and (addr - pos) % align == 0
        result.append(dict(header=i, offset=pos, vaddr=addr, align=align, aligned=ok))
    if not result:
        raise ValueError("no PT_LOAD")
    return result


def inspect_member(apk, item):
    if item.compress_type not in (zipfile.ZIP_STORED, zipfile.ZIP_DEFLATED):
        raise ValueError("unsupported library compression")
    with apk.open(item) as stream:
        head = stream.read(WINDOW)
        digest = hashlib.sha256(head)
        size = len(head)
        while chunk := stream.read(MIB):
            digest.update(chunk)
            size += len(chunk)
    if size != item.file_size:
        raise ValueError("short library read")
    role = "bundled_executable" if item.filename == ZIG else "shared_library"
    row = dict(path=item.filename, bytes=size, sha256=digest.hexdigest(), role=role, elf_type=None)
    try:
        row["loads"] = loads(head, size, row)
        row["elf_ok"] = all(segment["aligned"] for segment in row["loads"])
    except ValueError as exc:
        row.update(elf_ok=False, error=str(exc))
    return row


def unique(pairs):
    obj = dict(pairs)
    if len(obj) != len(pairs):
        raise ValueError("duplicate receipt key")
    return obj


def receipt(path):
    with path.open("rb") as stream:
        raw = stream.read(MIB + 1)
    if len(raw) > MIB:
        raise ValueError("oversized receipt")
    obj = json.loads(raw.decode("utf8"), object_pairs_hook=unique)
    if not isinstance(obj, dict) or not obj or len(obj) > 1024:
        raise ValueError("expected a nonempty path-to-SHA256 object")
    for name, digest in obj.items():
        if (not name.startswith(PREFIX) or not name.endswith(".so") or len(name) > 500
                or not isinstance(digest, str) or not re.fullmatch("[0-9a-f]{64}", digest)):
            raise ValueError("invalid receipt entry")
    return obj


def scan(stream, expected=None):
    # Bound central directory allocation before ZipFile reads the index.
    size = stream.seek(0, 2)
    if not 22 <= size <= APK_LIMIT:
        raise ValueError("invalid APK size")
    stream.seek(-22, 2)
    magic, disk, start, local, total, length, offset, comment = struct.unpack(
        "<4s4H2IH", stream.read(22))
    if (magic != b"PK\x05\x06" or disk or start or comment or local != total
            or total == 65535 or length > 8 * MIB or offset + length != size - 22):
        raise ValueError("expected bounded single-disk ZIP without comment or ZIP64")
    stream.seek(max(0, size - 42))
    if stream.read(4) == b"PK\x06\x07":
        raise ValueError("ZIP64 unsupported")
    with zipfile.ZipFile(stream) as apk:
        files = index(apk)
        names = sorted(n for n in files if n.startswith(PREFIX) and n.endswith(".so"))
        if len(names) > 1024:
            raise ValueError("too many libraries")
        rows = [inspect_member(apk, files[n]) for n in names]
    actual = {row["path"]: row["sha256"] for row in rows}
    diff = None
    if expected is not None:
        diff = dict(missing=sorted(expected.keys() - actual.keys()),
                    extra=sorted(actual.keys() - expected.keys()),
                    changed=sorted(n for n in names if n in expected and actual[n] != expected[n]))
    elf_ok = bool(rows) and all(row["elf_ok"] for row in rows)
    by_role = {}
    for role in ("shared_library", "bundled_executable"):
        checks = [row["elf_ok"] for row in rows if row["role"] == role]
        by_role[role] = all(checks) if checks else None
    return dict(elf_16k_by_role=by_role, libraries=rows, count=len(rows), elf_16k_ok=elf_ok, receipt=actual,
                differences=diff, zip_16k="unchecked", signatures="unchecked",
                runtime="unchecked", ok=elf_ok and (diff is None or not any(diff.values())))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--expected", type=Path, help="JSON map of library paths to SHA-256")
    args = parser.parse_args()
    try:
        expected = receipt(args.expected) if args.expected else None
        with args.apk.open("rb") as stream:
            report = scan(stream, expected)
    except (OSError, ValueError, RuntimeError, EOFError, zipfile.BadZipFile,
            struct.error, zlib.error, OverflowError) as exc:
        print(json.dumps({"error": str(exc)}), file=sys.stderr)
        return 2
    print(json.dumps(report, indent=2))
    return 0 if report["ok"] else 1


if __name__ == "__main__":
    sys.exit(main())
