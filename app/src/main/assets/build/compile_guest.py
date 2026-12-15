"""Compile an Android guest, filling free worker slots as objects finish."""

import argparse
import hashlib
import shutil
import os
from pathlib import Path
import re
import subprocess
import tempfile
import time
import struct

TRAINER = r"""
#include <stdint.h>
#include <stdlib.h>
#include <fcntl.h>
#include <unistd.h>
#include <sys/mman.h>
typedef struct { uint32_t address, count; } Hit;
static Hit *hits;
__attribute__((constructor)) static void start_training(void) {
    const char *path = getenv("VITA_PROFILE");
    if (!path) return;
    int fd = open(path, O_CREAT | O_RDWR | O_CLOEXEC, 0600);
    if (fd < 0) return;
    size_t size = 65536 * sizeof(Hit);
    if (!ftruncate(fd, size)) {
        void *p = mmap(NULL, size, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
        if (p != MAP_FAILED) hits = p;
    }
    close(fd);
}
void vita_hit(uint32_t address) {
    if (!hits || !address) return;
    unsigned start = (address * 2654435761u) >> 16;
    for (unsigned i = 0; i < 8; ++i) {
        Hit *h = hits + ((start+i) & 65535);
        unsigned a = __atomic_load_n(&h->address, __ATOMIC_RELAXED);
        if (!a && __atomic_compare_exchange_n(&h->address, &a, address, 0,
                __ATOMIC_RELAXED, __ATOMIC_RELAXED)) a = address;
        if (a == address) {
            if (__atomic_load_n(&h->count, __ATOMIC_RELAXED) < 0xfffffff0u)
                __atomic_fetch_add(&h->count, 1, __ATOMIC_RELAXED);
            break;
        }
    }
}
"""


MIB = 1024 * 1024
MEMORY_RESERVE = 1536 * MIB
LOOKUP = re.compile(r"GuestFn recomp_lookup(?P<suffix>_[A-Za-z0-9_]+)?\(uint32_t a\) \{\n\tswitch \(a\) \{\n(?P<cases>.*?)"
                    r"\tdefault: return 0;\n\t\}\n\}", re.S)
CASE = re.compile(r"\tcase (0x[0-9a-f]+)u: return (fn_[0-9a-f]+);")
ARM_CASE = re.compile(r"\tcase (0x[0-9a-f]+)u:")


def emit_lookup(source, match, entries, lines, output):
    # The original mode switch precedes the lookup in the generated file.
    # Replace it only if every case corresponds to a real guest entry.
    suffix = match["suffix"] or ""
    before = source[:match.start()]
    signature = f"int recomp_is_arm{suffix}(uint32_t a)"
    start = signature + " {\n\tswitch (a) {\n"
    end = "\t\treturn 1;\n\tdefault: return 0;\n\t}\n}\n"
    pos = before.rfind(start)
    if pos >= 0 and before.endswith(end):
        cases = before[pos+len(start):-len(end)].splitlines()
        if len(cases) >= 256:
            arm = set()
            for line in cases:
                case = ARM_CASE.fullmatch(line)
                if not case:
                    break
                arm.add(int(case[1], 16))
            if len(arm) == len(cases) and arm.issubset(address for address, _ in entries):
                before = before[:pos]
                flags = [0] * ((len(entries)+63)//64)
                for index, (address, _) in enumerate(entries):
                    if address in arm:
                        flags[index//64] |= 1 << (index%64)
                lines.append("static const uint64_t vita_arm[] = {")
                for i in range(0, len(flags), 8):
                    lines.append("    " + ", ".join(f"0x{x:x}ULL" for x in flags[i:i+8]) + ",")
                lines.extend(["};", signature + " {", "    uint32_t i = vita_index(a);",
                              "    return i != 0 && ((vita_arm[(i-1) >> 6] >> ((i-1) & 63)) & 1u);", "}"])
    lines.extend([f"GuestFn recomp_lookup{suffix}(uint32_t a) {{",
                  "    uint32_t i = vita_index(a);",
                  "    return i ? vita_functions[i-1] : 0;", "}"])
    output.write_text(before + "\n".join(lines) + source[match.end():], encoding="utf-8")
    return output


def ranked_lookup(entries, first_page, pages):
    """Use one bit per Thumb halfword and a rank into a dense pointer table."""
    if pages > 65536 or any(address & 1 for address, _ in entries):
        return None
    # One directory slot per 4 KiB page. Sparse address spaces and pages
    # with very few functions are cheaper with the sorted fallback below.
    occupied = len({address >> 12 for address, _ in entries})
    # Cap the extra space spent on constant-time lookup above sorted 16-bit keys.
    rank_bytes = 2 if len(entries) <= 65536 else 4
    directory_bytes = 0 if occupied == pages else pages * (2 if occupied * 32 <= 65535 else 4)
    if occupied * 32 * (8 + rank_bytes) + directory_bytes > len(entries) * 6:
        return None
    directory = [0] * pages
    masks, ranks = [], []
    current = -1
    for index, (address, _) in enumerate(entries):
        page = (address >> 12) - first_page
        if page != current:
            current = page
            directory[page] = len(masks) + 1
            masks.extend([0] * 32)
            ranks.extend([0] * 32)
        slot = directory[page] - 1 + ((address >> 7) & 31)
        if masks[slot] == 0:
            ranks[slot] = index
        masks[slot] |= 1 << ((address >> 1) & 63)
    lines = []
    # Elide the directory load for contiguous page ranges.
    for name, ctype, values in (
            ("directory", "uint16_t" if len(masks) <= 65535 else "uint32_t", directory),
            ("ranks", "uint16_t" if len(entries) <= 65536 else "uint32_t", ranks),
            ("masks", "uint64_t", masks), ("functions", "GuestFn", [fn for _, fn in entries])):
        if name == "directory" and occupied == pages:
            continue
        lines.append(f"static const {ctype} vita_{name}[] = {{")
        for start in range(0, len(values), 12):
            group = values[start:start+12]
            lines.append("    " + ", ".join(f"0x{x:x}ULL" if name == "masks" else str(x) for x in group) + ",")
        lines.append("};")
    lines.extend(["static inline uint32_t vita_index(uint32_t a) {",
                  f"    uint32_t page = (a >> 12) - {first_page}u;",
                  f"    if ((a & 1u) || page >= {pages}u) return 0;",
                  *(["    uint32_t slot = page * 32u + ((a >> 7) & 31u);"] if occupied == pages else [
                      "    uint32_t base = vita_directory[page];",
                      "    if (!base) return 0;",
                      "    uint32_t slot = base - 1 + ((a >> 7) & 31u);"]),
                  "    uint64_t mask = vita_masks[slot], bit = 1ULL << ((a >> 1) & 63u);",
                  "    if (!(mask & bit)) return 0;",
                  "    return 1u + vita_ranks[slot] + __builtin_popcountll(mask & (bit - 1));",
                  "}"])
    return lines


def compact_lookup(original, output):
    # Accept only the known generated switch shape before replacing it with a sorted address lookup.
    source = original.read_text(encoding="utf-8")
    match = LOOKUP.search(source)
    if not match:
        return original
    cases = match["cases"].splitlines()
    if len(cases) < 8192:
        return original
    entries = []
    for case in cases:
        entry = CASE.fullmatch(case)
        if not entry:
            return original
        entries.append((int(entry[1], 16), entry[2]))
    del cases
    entries.sort()
    if any(left[0] == right[0] for left, right in zip(entries, entries[1:])):
        return original
    # Keep address tests exact. A page index narrows the binary search on Vita's
    # normal executable ranges. Sparse ranges still use the same sorted table.
    first_page = entries[0][0] >> 12
    pages = (entries[-1][0] >> 12) - first_page + 1
    ranked = ranked_lookup(entries, first_page, pages)
    if ranked:
        print(f"Prepared ranked dispatch for {len(entries):,} functions", flush=True)
        return emit_lookup(source, match, entries, ranked, output)
    # For widely separated code segments, use larger buckets before falling
    # back to full addresses. Keep pointers out of binary-search cache lines.
    shift = 12
    while pages > min(65536, len(entries)) and shift < 16:
        shift += 1
        first_page = entries[0][0] >> shift
        pages = (entries[-1][0] >> shift) - first_page + 1
    indexed = pages <= min(65536, len(entries))
    mask = (1 << shift) - 1 if indexed else 0xffffffff
    lines = []
    for name, kind, values in (
            ("keys", "uint16_t" if indexed else "uint32_t", (str(a & mask) for a, _ in entries)),
            ("functions", "GuestFn", (fn for _, fn in entries))):
        lines.append(f"static const {kind} vita_{name}[] = {{")
        row = []
        for value in values:
            row.append(value)
            if len(row) == 16:
                lines.append("    " + ", ".join(row) + ",")
                row.clear()
        if row:
            lines.append("    " + ", ".join(row) + ",")
        lines.append("};")
    if indexed:
        offsets = []
        index = 0
        for page in range(first_page, first_page + pages + 1):
            while index < len(entries) and (entries[index][0] >> shift) < page:
                index += 1
            offsets.append(index)
        kind = "uint16_t" if len(entries) <= 65535 else "uint32_t"
        lines.append(f"static const {kind} vita_pages[] = {{")
        lines.extend("    " + ", ".join(map(str, offsets[i:i+16])) + "," for i in range(0, len(offsets), 16))
        lines.append("};")
    lines.append("static inline uint32_t vita_index(uint32_t a) {")
    if indexed:
        lines.extend([f"    uint32_t page = (a >> {shift}) - {first_page}u;",
                      f"    if (page >= {pages}u) return 0;",
                      "    uint32_t lo = vita_pages[page], hi = vita_pages[page + 1];",
                      f"    a &= {mask}u;"])
    else:
        lines.append(f"    uint32_t lo = 0, hi = {len(entries)}u;")
    lines.extend(["    uint32_t end = hi;",
                  "    while (hi - lo > 4u) {",
                  "        uint32_t mid = lo + (hi - lo) / 2;",
                  "        if (vita_keys[mid] < a) lo = mid + 1;",
                  "        else hi = mid;",
                  "    }",
                  "    while (lo < hi && vita_keys[lo] < a) ++lo;",
                  "    return lo < end && vita_keys[lo] == a ? lo + 1u : 0;",
                  "}"])
    print(f"Prepared indexed dispatch for {len(entries):,} functions", flush=True)
    return emit_lookup(source, match, entries, lines, output)


def available_memory():
    try:
        with open("/proc/meminfo", encoding="ascii") as info:
            for line in info:
                if line.startswith("MemAvailable:"):
                    return int(line.split()[1]) * 1024
    except OSError:
        pass
    return 0


class ThermalPause(RuntimeError):
    """A severe thermal state did not clear before the retry timeout."""


class ThermalGate:
    """Translate Android thermal status to new worker slots, not CPU temperature."""

    def __init__(self, path):
        self.path = path
        self.next_check = 0.0
        self.level = 0
        self.cool_since = None

    def limit(self, slots, now):
        if self.path is None:
            return slots
        if now >= self.next_check:
            self.next_check = now + 1.0
            try:
                with self.path.open("rb") as reading:
                    raw = reading.read(2)
            except OSError:
                raw = b""
            if raw in (b"0", b"1", b"2", b"3", b"4", b"5", b"6"):
                status = int(raw)
                observed = min(3, status) if status >= 2 else 0
                if observed >= self.level:
                    self.level = observed
                    self.cool_since = None
                elif status <= 1:
                    if self.cool_since is None:
                        self.cool_since = now
                    elif now - self.cool_since >= 15.0:
                        self.level = 0
                        self.cool_since = None
                else:
                    self.cool_since = None
                    self.level = max(2, self.level)
            else:
                self.cool_since = None  # Missing readings never prove cooling.
        return 0 if self.level >= 3 else min(1, slots) if self.level == 2 else slots


def compile_objects(sources, work, compiler, cpu_count, initial_memory, metrics=None):
    inputs = [(path, max(256 * MIB, 192 * MIB + path.stat().st_size * 60)) for path in sources]
    pending = sorted(inputs, key=lambda item: item[1], reverse=True)
    running = {}
    # Reserve estimated job costs as well as checking current free memory before starting concurrent jobs.
    start_free = available_memory()
    budget = max(0, (start_free or initial_memory) - MEMORY_RESERVE)
    cap = os.environ.get("VITA_QA_WORKER_CAP")
    audit = cap in ("2", "3")
    slots = min(cpu_count, int(cap)) if audit else cpu_count
    thermal_path = os.environ.get("VITA_BUILD_THERMAL_STATUS")
    thermal = ThermalGate(Path(thermal_path) if thermal_path else None)
    cooling_since = None
    last_limit = slots
    min_free = start_free if start_free > 0 else None
    missing = int(not start_free)
    max_reserved = 0
    waits = dict(cap=0, budget=0, live=0, both=0)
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
            blocked = None
            now = time.monotonic() if thermal.path else 0.0
            limit = thermal.limit(slots, now)
            if pending and limit != last_limit:
                message = ("Compiler waiting for device to cool" if limit == 0 else
                           "Compiler using one worker while device is warm" if limit < slots else
                           "Compiler thermal limit cleared")
                print(message, flush=True)
                last_limit = limit
            if pending and limit == 0 and not running:
                if cooling_since is None:
                    cooling_since = now
                if now - cooling_since >= 120.0:
                    raise ThermalPause("Device is still too hot to build. Let it cool, then retry.")
                time.sleep(0.25)
                continue
            cooling_since = None
            while pending and len(running) < limit:
                reserved = sum(job[1] for job in running.values())
                free = available_memory()
                if audit:
                    if free > 0:
                        min_free = free if min_free is None else min(min_free, free)
                    else:
                        missing += 1
                if running:
                    index = next((i for i, (_, cost) in enumerate(pending)
                                  if reserved + cost <= budget and (not free or free >= MEMORY_RESERVE + cost)), None)
                    if index is None:
                        if audit:
                            budget_ok = any(reserved + cost <= budget for _, cost in pending)
                            live_ok = any(not free or free >= MEMORY_RESERVE + cost for _, cost in pending)
                            blocked = "budget" if live_ok else "live" if budget_ok else "both"
                        break
                else:
                    index = 0
                    if free and free < MEMORY_RESERVE:
                        raise RuntimeError("Android is low on available memory. Close other apps and try again.")
                path, cost = pending.pop(index)
                obj = work / (path.stem + ".o")
                process = subprocess.Popen([*compiler, "-c", str(path), "-o", str(obj)])
                running[process] = (path, cost, obj)
                if audit:
                    max_reserved = max(max_reserved, reserved + cost)
            if len(running) > peak:
                peak = len(running)
                print(f"Compiler workers: {peak} / {cpu_count} CPU slots", flush=True)
            if running:
                reason = blocked or ("cap" if pending and limit == slots and len(running) >= slots else None)
                if audit and reason:
                    start_wait = time.monotonic_ns()
                    time.sleep(0.1)
                    waits[reason] += time.monotonic_ns() - start_wait
                else:
                    time.sleep(0.1)
    finally:
        for process in running:
            if process.poll() is None:
                process.kill()
        for process in running:
            process.wait()
    if metrics is not None:
        metrics.update(compiled=len(objects), peak_workers=peak)
        if audit:
            metrics["worker_audit"] = (
                f"cpu_slots={cpu_count} cap={cap} effective={slots} peak={peak} "
                f"min_free_mib={(min_free or 0)//MIB} known_free={int(min_free is not None)} missing={missing} "
                f"budget_mib={budget//MIB} reserved_mib={max_reserved//MIB} "
                + " ".join(f"{key}_wait_ms={waits[key]//1_000_000}" for key in ("cap", "budget", "live", "both"))
            )
    return sorted(objects)


def incremental(sources, work, command, cpu_count, memory, kit, source, metrics=None):
    root = os.environ.get("VITA_OBJECT_CACHE")
    if metrics is not None:
        metrics.update(cache_hits=0, cache_state="off" if not root else "unavailable")
    if not root:
        return compile_objects(sources, work, command, cpu_count, memory, metrics)
    cache = Path(root)
    def digest(path, state):
        with path.open("rb") as data:
            for chunk in iter(lambda: data.read(MIB), b""):
                state.update(chunk)
    try:
        cache.mkdir(parents=True, exist_ok=True)
        common = hashlib.sha256(b"vita-objects-v1")
        marker = kit / ".toolchain-sha256"
        fingerprint = marker.read_bytes() if marker.is_file() else b""
        bases = [source]
        if len(fingerprint) == 64 and all(c in b"0123456789abcdef" for c in fingerprint):
            common.update(b"packaged\0" + fingerprint)
        else:
            digest(Path(command[0]), common)
            bases = [kit / "clang/include", kit / "sysroot/usr/include", source]
        for arg in command[1:]:
            common.update(arg.replace(str(kit), "$KIT").replace(str(source), "$SRC").encode() + b"\0")
        for base in bases:
            for header in sorted(base.rglob("*")):
                if header.is_file() and (base != source or header.suffix in (".h", ".inc", ".hpp")):
                    common.update(str(header.relative_to(base)).encode() + b"\0")
                    digest(header, common)
        pending, hits, keys = [], [], {}
        for path in sources:
            state = common.copy()
            state.update(path.name.encode() + b"\0")
            digest(path, state)
            item = cache / (state.hexdigest() + ".o")
            keys[path.stem] = item
            if item.is_file() and item.stat().st_size:
                obj = work / item.name
                os.link(item, obj)
                hits.append((path.stem, obj))
                os.utime(item, None)
            else:
                pending.append(path)
    except OSError:
        return compile_objects(sources, work, command, cpu_count, memory, metrics)
    if metrics is not None:
        metrics.update(cache_hits=len(hits), cache_state="on")
    print(f"Reusing {len(hits)} of {len(sources)} compiled objects", flush=True)
    built = compile_objects(pending, work, command, cpu_count, memory, metrics)
    try:
        for obj in built:
            if shutil.disk_usage(cache).free < 2 * 1024 * MIB:
                break
            os.link(obj, keys[obj.stem])
        total = 0
        for item in sorted(cache.glob("*.o"), key=lambda p: p.stat().st_mtime_ns, reverse=True):
            total += item.stat().st_size
            if total > 512 * MIB:
                item.unlink()
    except OSError:
        pass  # Cache eviction or a full cache cannot invalidate this compilation.
    return [path for _, path in sorted(hits + [(obj.stem, obj) for obj in built])]


def build(zig, kit, source, runtime, guest, destination, cpu_count, memory, optimization="standard"):
    args = (zig, kit, source, runtime, guest, destination, cpu_count, memory)
    if optimization == "thin":
        # Linking bitcode can have a higher peak than compiling individual parts.
        free = available_memory() or memory
        largest = max((p.stat().st_size for p in source.glob("*.c")), default=0)
        if free >= MEMORY_RESERVE + max(1024*MIB, largest*60):
            try:
                return build_module(*args, thin=True)
            except ThermalPause:
                raise
            except (RuntimeError, subprocess.CalledProcessError) as failure:
                print(f"ThinLTO unavailable ({failure}). Retrying standard compilation.", flush=True)
        else:
            print("ThinLTO skipped for memory pressure. Using standard compilation.", flush=True)
    return build_module(*args, thin=False)


def build_module(zig, kit, source, runtime, guest, destination, cpu_count, memory, *, thin):
    started = time.monotonic_ns()
    target = "aarch64-linux-android29"
    destination.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix=".compile-", dir=destination) as scratch:
        work = Path(scratch)
        dispatcher = compact_lookup(source / "game.c", work / "game.c")
        modules = []
        for path in sorted(source.glob("mod_*.c")):
            if not re.search(r"_part\d+\.c$", path.name) and path.stat().st_size >= 192*1024:
                path = compact_lookup(path, work / path.name)
            modules.append(path)
        sources = [dispatcher, *sorted(source.glob("game_part*.c")), *modules, source / "guest_module.c"]
        command = [str(zig), "clang", "-target", target, "-O2", "-w", "-fPIC", "-ffp-contract=off",
                   "-mno-outline-atomics", "-DRECOMP_GUEST_CODE", "-nostdinc",
                   "-fno-semantic-interposition", "-ffunction-sections", "-fdata-sections"]
        for include in ("clang/include", "sysroot/usr/include/aarch64-linux-android", "sysroot/usr/include"):
            command.extend(["-isystem", str(kit / include)])
        command.extend(["-I", str(source)])
        link_options = []
        if thin:
            # This flag is part of the incremental object's key. Only generated
            # guest code participates. The packaged runtime keeps its public ABI.
            command.append("-flto=thin")
            print("Preparing cross-file ARM64 optimization", flush=True)
        ranks = []
        profile = source / "layout.bin"
        if profile.is_file() and profile.stat().st_size == 524288:
            ranks = sorted(((n, a) for a, n in struct.iter_unpack("<II", profile.read_bytes())
                            if a and n), reverse=True)
            # Only mark the hottest functions. Do not mark unobserved paths cold
            # since a session can miss entire levels. Leave generated input intact
            # for a possible ThinLTO retry.
            hot = {f"{address:08x}".encode() for count, address in ranks[:256] if count >= 32}
            if hot:
                definition = re.compile(rb"(?m)^void fn_([0-9a-f]{8})\(Cpu \*c\) \{")
                def promote(match):
                    if match[1] in hot:
                        return b"__attribute__((hot)) " + match[0]
                    return match[0]
                for index, path in enumerate(sources):
                    if path.name.startswith(("game", "mod_")):
                        raw = path.read_bytes()
                        annotated = definition.sub(promote, raw)
                        if annotated != raw:
                            sources[index] = work / path.name
                            sources[index].write_bytes(annotated)
                        del raw, annotated
        if (source / "train").exists():
            trainer = work / "vita_training.c"
            trainer.write_text(TRAINER)
            sources.append(trainer)
            command.append("-DVITA_TRAIN")
        print(f"Compiling {len(sources)} native files", flush=True)
        objects_started = time.monotonic_ns()
        metrics = {}
        objects = incremental(sources, work, command, cpu_count, memory, kit, source, metrics)
        objects_finished = time.monotonic_ns()
        link_workers = 0
        if thin:
            remaining = available_memory() or memory
            if remaining < MEMORY_RESERVE + 512*MIB:
                raise RuntimeError("insufficient memory for the ThinLTO linker")
            jobs = min(2, max(1, cpu_count), max(1, (remaining-MEMORY_RESERVE)//(1536*MIB)))
            link_workers = jobs
            link_options = ["--lto-O2", f"--thinlto-jobs={jobs}", f"--threads={jobs}"]
            print(f"Optimizing linked ARM64 code with {jobs} backend worker(s)", flush=True)
        if ranks:
            order = work / "hot.txt"
            order.write_text("".join(f"fn_{a:08x}\n" for n, a in ranks))
            link_options.extend(["--symbol-ordering-file=" + str(order),
                                 "--no-warn-symbol-ordering"])
            print(f"Profile-guided layout for {len(ranks)} functions", flush=True)
        print("Linking native module", flush=True)
        api = kit / "sysroot/usr/lib/aarch64-linux-android/29"
        link_started = time.monotonic_ns()
        subprocess.run([zig, "ld.lld", "-shared", "--no-undefined", "-Bsymbolic-functions", "--gc-sections", *link_options,
                        "-z", "max-page-size=16384", "-soname", guest,
                        "--version-script=" + str(source / "guest_module.map"), "-o", work / guest,
                        api / "crtbegin_so.o", *objects, runtime, kit / "clang/builtins.a",
                        api / "libm.so", api / "libdl.so", api / "libc.so", api / "crtend_so.o"], check=True)
        link_finished = time.monotonic_ns()
        # The service only sees a finished library once the linker has returned successfully.
        os.replace(work / guest, destination / guest)
        mode = "thin" if thin else "standard"
        print(f"VN_COMPILE_TIMING v1 mode={mode} input_ms={(objects_started-started)//1_000_000} "
              f"objects_ms={(objects_finished-objects_started)//1_000_000} "
              f"link_setup_ms={(link_started-objects_finished)//1_000_000} "
              f"link_ms={(link_finished-link_started)//1_000_000} "
              f"sources={len(sources)} cache={metrics['cache_state']} hits={metrics['cache_hits']} "
              f"compiled={metrics['compiled']} peak_workers={metrics['peak_workers']} "
              f"link_workers={link_workers}", flush=True)
        if "worker_audit" in metrics:
            print(f"VN_WORKER_TIMING v1 {metrics['worker_audit']}", flush=True)
        print(f"Built {guest}", flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("zig", "kit", "source", "runtime"):
        parser.add_argument(name, type=Path)
    parser.add_argument("guest")
    parser.add_argument("destination", type=Path)
    parser.add_argument("cpu_count", type=int)
    parser.add_argument("memory", type=int)
    parser.add_argument("optimization", nargs="?", choices=("standard", "thin"), default="standard")
    try:
        build(**vars(parser.parse_args()))
    except (OSError, RuntimeError, subprocess.CalledProcessError) as error:
        parser.exit(1, f"{error}\n")
