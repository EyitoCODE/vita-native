"""Run the packaged translator outside both Android UI and game processes."""
import ctypes
import os
from pathlib import Path
import shutil
import signal
import sys
import tempfile
import struct
import time


def prepare_textures(app0, destination, maximum):
    """Bounded GXT v3 pass. Retain input bytes for exact runtime matching."""
    deadline = time.monotonic() + (30 if maximum else 8)
    limit = (64 if maximum else 16) << 20
    partial = destination.with_suffix(".tmp")
    count = 0
    with partial.open("wb") as out:
        for directory, _, names in os.walk(app0):
            if time.monotonic() >= deadline or count >= 512:
                break
            for name in names:
                if time.monotonic() >= deadline or count >= 512:
                    break
                if not name.lower().endswith(".gxt"):
                    continue
                path = Path(directory, name)
                if path.is_symlink() or not path.is_file():
                    continue
                with path.open("rb") as stream:
                    header = stream.read(20)
                    if len(header) != 20:
                        continue
                    magic, version, total, start, size = struct.unpack("<4sIIII", header)
                    if magic != b"GXT\0" or version != 0x10000003 or not 1 <= total <= 4096:
                        continue
                    for index in range(total):
                        if time.monotonic() >= deadline or count >= 512:
                            break
                        stream.seek(32 + index * 32)
                        record = stream.read(32)
                        if len(record) != 32:
                            break
                        offset, length, _, _, layout, fmt, w, h, _ = struct.unpack("<6IHHI", record)
                        n = w * h * 4
                        if (layout or fmt != 0x0c000000 or w != h or not 64 <= w <= 1024
                                or w & (w-1) or length < n or out.tell() + 8 + 2*n > limit):
                            continue
                        if offset < start:
                            offset += start
                        if offset + n > start + size:
                            continue
                        stream.seek(offset)
                        raw = stream.read(n)
                        if len(raw) != n:
                            continue
                        # Morton y occupies even bits. Slice through 32-bit pixels.
                        pixels = memoryview(raw).cast("I")
                        spread = [sum(((v >> b) & 1) << (2*b) for b in range(10)) for v in range(w)]
                        out.write(struct.pack("<II", w, n))
                        out.write(raw)
                        for y in spread:
                            out.write(struct.pack(f"<{w}I", *(pixels[y | (x << 1)] for x in spread)))
                        count += 1
    if count:
        os.replace(partial, destination)
        print(f"Prepared {count} swizzled textures", flush=True)
    else:
        partial.unlink(missing_ok=True)


def prepare(runtime, app0, destination, mode):
    # Do not load libraries from the game folder or execute guest code.
    if shutil.disk_usage(destination.parent).free < 512 * 1024 * 1024:
        print("Shader cache skipped: low storage")
        return
    try:
        prepare_textures(app0, destination.with_name("textures.bin"), mode == "maximum")
    except (OSError, struct.error, MemoryError) as error:
        print(f"Skipping texture archive: {error}", flush=True)
    library = ctypes.CDLL(str(runtime))
    translate = library.vita_precompile_spirv
    translate.argtypes = [ctypes.c_char_p, ctypes.c_char_p, ctypes.c_char_p, ctypes.c_int]
    translate.restype = ctypes.c_int
    destination.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="shader-index-") as scratch:
        # A stopped compiler must leave the previous, complete archive readable.
        partial = destination.with_suffix(".partial")
        try:
            maximum = mode == "maximum"
            signal.alarm(310 if maximum else 70)
            count = translate(os.fsencode(app0), os.fsencode(scratch), os.fsencode(partial), int(maximum))
            signal.alarm(0)
            if count <= 0:
                print("No reusable shader modules prepared. Runtime translation remains enabled.")
                return
            os.replace(partial, destination)
            print(f"Prepared {count} portable SPIR-V modules")
        finally:
            signal.alarm(0)
            partial.unlink(missing_ok=True)


if __name__ == "__main__":
    prepare(*map(Path, sys.argv[1:4]), sys.argv[4])
