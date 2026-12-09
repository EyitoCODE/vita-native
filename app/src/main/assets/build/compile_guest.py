"""Compile an Android guest, filling free worker slots as objects finish."""

import argparse
import os
from pathlib import Path
import re
import subprocess
import tempfile
import time


MIB = 1024 * 1024
MEMORY_RESERVE = 1536 * MIB
LOOKUP = re.compile(r"GuestFn recomp_lookup\(uint32_t a\) \{\n\tswitch \(a\) \{\n(.*?)"
                    r"\tdefault: return 0;\n\t\}\n\}", re.S)
CASE = re.compile(r"\tcase (0x[0-9a-f]+)u: return (fn_[0-9a-f]+);")


def compact_lookup(original, output):
    # Accept only the known generated switch shape before replacing it with a sorted address lookup.
    source = original.read_text(encoding="utf-8")
    match = LOOKUP.search(source)
    if not match:
        return original
    cases = match[1].splitlines()
    if len(cases) < 8192:
        return original
    entries = []
    for case in cases:
        entry = CASE.fullmatch(case)
        if not entry:
            return original
        entries.append((int(entry[1], 16), entry[2]))
    entries.sort()
    if any(left[0] == right[0] for left, right in zip(entries, entries[1:])):
        return original
    # Keep address tests exact. A page index narrows the binary search on Vita's
    # normal executable ranges. Sparse ranges still use the same sorted table.
    first_page = entries[0][0] >> 12
    pages = (entries[-1][0] >> 12) - first_page + 1
    indexed = pages <= 65536
    lines = ["static const struct { uint32_t address; GuestFn function; } vita_lookup[] = {"]
    lines.extend(f"    {{0x{address:x}u, {function}}}," for address, function in entries)
    lines.append("};")
    if indexed:
        offsets = []
        index = 0
        for page in range(first_page, first_page + pages + 1):
            while index < len(entries) and (entries[index][0] >> 12) < page:
                index += 1
            offsets.append(index)
        lines.append("static const uint32_t vita_pages[] = {")
        lines.extend("    " + ", ".join(map(str, offsets[i:i+16])) + "," for i in range(0, len(offsets), 16))
        lines.append("};")
    lines.append("GuestFn recomp_lookup(uint32_t a) {")
    if indexed:
        lines.extend([f"    uint32_t page = (a >> 12) - {first_page}u;",
                      f"    if (page >= {pages}u) return 0;",
                      "    uint32_t lo = vita_pages[page], hi = vita_pages[page + 1];"])
    else:
        lines.append(f"    uint32_t lo = 0, hi = {len(entries)}u;")
    lines.extend(["    while (lo < hi) {",
                  "        uint32_t mid = lo + (hi - lo) / 2;",
                  "        if (vita_lookup[mid].address == a) return vita_lookup[mid].function;",
                  "        if (vita_lookup[mid].address < a) lo = mid + 1;",
                  "        else hi = mid;",
                  "    }",
                  "    return 0;",
                  "}"])
    output.write_text(source[:match.start()] + "\n".join(lines) + source[match.end():], encoding="utf-8")
    print(f"Prepared indexed dispatch for {len(entries):,} game functions", flush=True)
    return output


def available_memory():
    try:
        with open("/proc/meminfo", encoding="ascii") as info:
            for line in info:
                if line.startswith("MemAvailable:"):
                    return int(line.split()[1]) * 1024
    except OSError:
        pass
    return 0


def compile_objects(sources, work, compiler, cpu_count, initial_memory):
    inputs = [(path, max(256 * MIB, 192 * MIB + path.stat().st_size * 60)) for path in sources]
    pending = sorted(inputs, key=lambda item: item[1], reverse=True)
    running = {}
    # Reserve estimated job costs as well as checking current free memory before starting concurrent jobs.
    budget = max(0, (available_memory() or initial_memory) - MEMORY_RESERVE)
    peak = 0
    objects = []
    try:
        while pending or running:
            for process, (path, _, obj) in list(running.items()):
                exit_code = process.poll()
                if exit_code is None:
                    continue
                if exit_code:
                    raise RuntimeError(f"Could not compile {path.name} (exit {exit_code}). See the compiler output above.")
                del running[process]
                objects.append(obj)
                print(f"Compiled {path.name}", flush=True)
            while pending and len(running) < cpu_count:
                reserved = sum(job[1] for job in running.values())
                free = available_memory()
                if running:
                    index = next((i for i, (_, cost) in enumerate(pending)
                                  if reserved + cost <= budget and (not free or free >= MEMORY_RESERVE + cost)), None)
                    if index is None:
                        break
                else:
                    index = 0
                    if free and free < MEMORY_RESERVE:
                        raise RuntimeError("Android is low on available memory. Close other apps and try again.")
                path, cost = pending.pop(index)
                obj = work / (path.stem + ".o")
                process = subprocess.Popen([*compiler, "-c", str(path), "-o", str(obj)])
                running[process] = (path, cost, obj)
            if len(running) > peak:
                peak = len(running)
                print(f"Compiler workers: {peak} / {cpu_count} CPU slots", flush=True)
            if running:
                time.sleep(0.1)
    finally:
        for process in running:
            if process.poll() is None:
                process.kill()
        for process in running:
            process.wait()
    return sorted(objects)


def build(zig, kit, source, runtime, guest, destination, cpu_count, memory):
    target = "aarch64-linux-android29"
    destination.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix=".compile-", dir=destination) as scratch:
        work = Path(scratch)
        dispatcher = compact_lookup(source / "game.c", work / "game.c")
        sources = [dispatcher, *source.glob("game_part*.c"), *source.glob("mod_*.c"), source / "guest_module.c"]
        command = [str(zig), "clang", "-target", target, "-O2", "-w", "-fPIC", "-ffp-contract=off",
                   "-mno-outline-atomics", "-DRECOMP_GUEST_CODE", "-nostdinc"]
        for include in ("clang/include", "sysroot/usr/include/aarch64-linux-android", "sysroot/usr/include"):
            command.extend(["-isystem", str(kit / include)])
        command.extend(["-I", str(source)])
        print(f"Compiling {len(sources)} native files", flush=True)
        objects = compile_objects(sources, work, command, cpu_count, memory)
        print("Linking native module", flush=True)
        api = kit / "sysroot/usr/lib/aarch64-linux-android/29"
        subprocess.run([zig, "ld.lld", "-shared", "--no-undefined", "-Bsymbolic-functions",
                        "-z", "max-page-size=16384", "-soname", guest,
                        "--version-script=" + str(source / "guest_module.map"), "-o", work / guest,
                        api / "crtbegin_so.o", *objects, runtime, kit / "clang/builtins.a",
                        api / "libm.so", api / "libdl.so", api / "libc.so", api / "crtend_so.o"], check=True)
        # The service only sees a finished library once the linker has returned successfully.
        os.replace(work / guest, destination / guest)
        print(f"Built {guest}", flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("zig", "kit", "source", "runtime"):
        parser.add_argument(name, type=Path)
    parser.add_argument("guest")
    parser.add_argument("destination", type=Path)
    parser.add_argument("cpu_count", type=int)
    parser.add_argument("memory", type=int)
    try:
        build(**vars(parser.parse_args()))
    except (OSError, RuntimeError, subprocess.CalledProcessError) as error:
        parser.exit(1, f"{error}\n")
