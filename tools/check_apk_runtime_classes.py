"""Check that each required runtime component is defined in the APK's DEX files."""
import argparse
from pathlib import Path
import re
import struct
from zipfile import ZipFile

REQUIRED = frozenset({
    "Lorg/projectnativ/app/SetupActivity;",
    "Lorg/projectnativ/app/NativActivity;",
    "Lorg/projectnativ/app/PatchedNativActivity;",
    "Lorg/libsdl/app/SDLActivity;",
})


def classes(data):
    if len(data) < 112 or not re.match(rb"dex\n[0-9]{3}\0", data):
        raise ValueError("Invalid DEX header")
    def table(header, size):
        n, offset = struct.unpack_from("<II", data, header)
        if offset + n * size > len(data) or (n and offset < 112):
            raise ValueError("DEX table outside file")
        return n, offset
    ns, strings = table(56, 4)
    nt, types = table(64, 4)
    nc, defs = table(96, 32)
    for i in range(nc):
        ti, = struct.unpack_from("<I", data, defs+i*32)
        if ti >= nt:
            raise ValueError("Invalid class type reference")
        si, = struct.unpack_from("<I", data, types+ti*4)
        if si >= ns:
            raise ValueError("Invalid class string reference")
        off, = struct.unpack_from("<I", data, strings+si*4)
        for _ in range(5):
            if off >= len(data):
                raise ValueError("Truncated class descriptor")
            v = data[off]
            off += 1
            if not v & 128:
                break
        else:
            raise ValueError("Invalid descriptor length prefix")
        end = data.find(b"\0", off)
        if end < 0:
            raise ValueError("Unterminated class descriptor")
        yield data[off:end].decode("ascii", errors="replace")


def check(path):
    found = set()
    with ZipFile(path) as apk:
        names = [n for n in apk.namelist() if re.fullmatch(r"classes(?:[2-9]|[1-9][0-9]+)?\.dex", n)]
        if "classes.dex" not in names or len(names) != len(set(names)):
            raise ValueError("Missing or duplicate primary DEX")
        for n in names:
            if apk.getinfo(n).file_size > 64 * 1024 * 1024:
                raise ValueError("DEX exceeds the check's size limit")
            for name in classes(apk.read(n)):
                if name in REQUIRED and name in found:
                    raise ValueError(f"Duplicate runtime class: {name}")
                found.add(name)
    return sorted(REQUIRED - found)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    args = parser.parse_args()
    missing = check(args.apk)
    if missing:
        parser.exit(1, "Missing runtime class definitions: " + ", ".join(missing) + "\n")
    print("APK contains all four required launcher/SDL class definitions.")

