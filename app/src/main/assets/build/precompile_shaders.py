"""Run the packaged translator outside both Android UI and game processes."""
import ctypes
import errno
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


def storage_full(error):
    return isinstance(error, OSError) and error.errno in (errno.ENOSPC, getattr(errno, "EDQUOT", 122))


def prepare(runtime, app0, destination, mode, shaders_only=False):
    # Do not load libraries from the game folder or execute guest code.
    if shutil.disk_usage(destination.parent).free < 512 * 1024 * 1024:
        raise OSError(errno.ENOSPC, "Shader workspace reserve unavailable")
    if not shaders_only:
        try:
            prepare_textures(app0, destination.with_name("textures.bin"), mode == "maximum")
        except (OSError, struct.error, MemoryError) as error:
            if storage_full(error):
                raise
            print("Skipping optional texture archive.", flush=True)
    library = ctypes.CDLL(str(runtime))
    translate = library.vita_precompile_spirv
    translate.argtypes = [ctypes.c_char_p, ctypes.c_char_p, ctypes.c_char_p, ctypes.c_int]
    translate.restype = ctypes.c_int
    destination.parent.mkdir(parents=True, exist_ok=True)
    scratch = tempfile.mkdtemp(prefix="shader-index-", dir=destination.parent)
    # A stopped compiler must leave the previous, complete archive readable.
    partial = destination.with_suffix(".partial")
    try:
        maximum = mode == "maximum"
        signal.signal(signal.SIGALRM, signal.SIG_DFL)
        signal.alarm(310 if maximum else 70)
        count = translate(os.fsencode(app0), os.fsencode(scratch), os.fsencode(partial), int(maximum))
        signal.alarm(0)
        if count < 0:
            raise ValueError("Optional shader translation unavailable")
        if count == 0:
            print("No reusable shader modules prepared. Runtime translation remains enabled.", flush=True)
            return
        limit = (128 if maximum else 32) * 1024 * 1024
        size = partial.stat().st_size
        with partial.open("rb") as source:
            raw = source.read(24)
        if len(raw) != 24:
            raise ValueError("Incomplete SPIR-V archive")
        magic, actual, index, reserved, checksum = struct.unpack("<IIIIQ", raw)
        if not (magic == 0x31505356 and count == actual and 0 < count <= 32768
                and reserved == 0 and 24 <= index < size <= limit):
            raise ValueError("Invalid SPIR-V archive")
        os.replace(partial, destination)
        print(f"Prepared {count} portable SPIR-V modules", flush=True)
    finally:
        signal.alarm(0)
        partial.unlink(missing_ok=True)


if __name__ == "__main__":
    if len(sys.argv) not in (5, 6) or sys.argv[4] not in ("balanced", "maximum") or (
            len(sys.argv) == 6 and sys.argv[5] != "--shaders-only"):
        os._exit(2)
    try:
        prepare(*map(Path, sys.argv[1:4]), sys.argv[4], len(sys.argv) == 6)
    except (OSError, AttributeError, ValueError, struct.error, MemoryError) as error:
        if storage_full(error):
            print("ENOSPC: shader workspace full", flush=True)
            os._exit(1)
        print("Optional shader translation unavailable; runtime translation remains enabled.", flush=True)
        os._exit(1)
    # The native worker can outlive an early return. This isolated process
    # has no reason to run library teardown or unload the runtime.
    sys.stdout.flush()
    os._exit(0)
