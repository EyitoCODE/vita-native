"""Pre-APK regression for a Thumb leaf reached through runtime-only BLX r3.

Generate a tiny Vita ELF (not game data), run the pinned analyzer and emitter, and
execute their generated C on a POSIX host. The harness handles the generated code's
missing-target callback; it does not link the Android runtime or claim device coverage.
Set VN_PREAPK_EXPORTER to the pinned exporter and use a Python with Capstone installed.
"""
import importlib.util
import json
import os
from pathlib import Path
import shutil
import struct
import subprocess
import sys
import tempfile
import unittest


BASE = 0x81000000
ENTRY = BASE + 0x100
LEAF = BASE + 0x140
RETURN_PC = ENTRY + 5  # instruction after BLX, with Thumb bit
COMPILER = shutil.which("cc")
NATIVE = os.environ.get("VN_PREAPK_EXPORTER")


def fixture_elf(base=BASE):
    """One executable PT_LOAD, module_start export, and a non-exported Thumb leaf."""
    header = bytearray(0x100)
    header[:7] = b"\x7fELF\x01\x01\x01"
    struct.pack_into("<HHI", header, 0x10, 0xFE00, 40, 1)
    struct.pack_into("<II", header, 0x18, 0, 0x34)
    struct.pack_into("<HHH", header, 0x28, 0x34, 0x20, 1)
    body = bytearray(0x180)
    struct.pack_into("<8I", header, 0x34, 1, len(header), base, base,
                     len(body), len(body), 5, 0x10)
    body[4:4 + len(b"preapk_fixture")] = b"preapk_fixture"
    struct.pack_into("<II", body, 0x24, 0x80, 0xA0)
    struct.pack_into("<H", body, 0x80, 0x20)
    struct.pack_into("<H", body, 0x86, 1)
    struct.pack_into("<II", body, 0x98, base + 0xB0, base + 0xB4)
    struct.pack_into("<II", body, 0xB0, 0x935CD196, (base + 0x100) | 1)
    # mov r4,lr; blx r3; mov lr,r4; bx lr. The leaf's address is supplied only at run time.
    struct.pack_into("<4H", body, 0x100, 0x4674, 0x4798, 0x46A6, 0x4770)
    # movs r0, #42; bx lr. No prologue, direct branch, or embedded pointer targets it.
    struct.pack_into("<2H", body, 0x140, 0x202A, 0x4770)
    return header + body


HARNESS = r"""
#include <stdint.h>
#include <stdio.h>
#include "guest.h"
uint8_t *recomp_mem;
uint32_t recomp_watch_lo, recomp_watch_hi;
static uint32_t missed, call_lr;
void recomp_watch_write(uint32_t addr, uint32_t value, int width) {
    (void)addr; (void)value; (void)width;
}
void recomp_call_external(Cpu *c, uint32_t addr) {
    missed = addr;
    call_lr = c->r[14];
    c->stop = 1;
}
void recomp_unimplemented(Cpu *c, uint32_t addr) {
    fprintf(stderr, "unexpected unimplemented instruction %08x\n", addr);
    c->stop = 2;
}
RecompJmp *recomp_setjmp_begin(Cpu *c) { (void)c; return 0; }
int main(void) {
    Cpu c = {0};
    c.r[0] = 7;
    c.r[3] = 0x81000141;
    c.r[14] = 0x81000301;
    GuestFn entry = recomp_lookup(0x81000100);
    if (!entry) return 3;
    entry(&c);
    if (c.stop == 1) {
        fprintf(stderr, "call to 0x%x: neither recompiled code nor an import (lr 0x%x)\n",
                missed, call_lr);
        return 2;
    }
    if (c.stop) return 4;
    printf("leaf returned %u, lr 0x%x\n", c.r[0], c.r[14]);
    return 0;
}
"""


class IndirectThumbSmoke(unittest.TestCase):
    def run_checked(self, cmd, work):
        result = subprocess.run(cmd, cwd=work, text=True, capture_output=True, timeout=45)
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        return result

    def build_guest(self, native, work, seed):
        elf = work / "guest.elf"
        elf.write_bytes(fixture_elf())
        analysis = work / "guest.data.json"
        recompiler = native / "recompiler"
        analyze = [sys.executable, "-B", str(recompiler / "analyze.py"), str(elf), str(analysis)]
        if seed:
            seeds = work / "seeds.txt"
            seeds.write_text(f"{LEAF:#x} thumb\n", encoding="ascii")
            analyze += ["--seeds", str(seeds)]
        self.run_checked(analyze, work)
        self.run_checked([sys.executable, "-B", str(recompiler / "recomp.py"),
                          str(analysis), str(work / "guest.c"), "--split", "1"], work)
        data = json.loads(analysis.read_text(encoding="utf-8"))
        self.assertEqual(data["functions"]["module_start"], ENTRY)
        bodies = {b[2] for b in data["bodies"]}
        if seed:
            self.assertIn(LEAF, bodies)
            self.assertNotIn(LEAF, data["arm"])
        # Do not require the unseeded failure forever. If a newer analyzer discovers
        # this leaf on its own, preserve the negative control with an uncovered address.
        harness = HARNESS
        target = LEAF
        if not seed and LEAF in bodies:
            target = BASE + 0x190
            self.assertNotIn(target, bodies)
            harness = harness.replace("0x81000141", f"{target | 1:#x}")
        (work / "driver.c").write_text(harness, encoding="ascii")
        exe = work / "smoke"
        self.run_checked([COMPILER, "-O2", "-I", str(recompiler),
                          *map(str, sorted(work.glob("*.c"))), "-lm", "-o", str(exe)], work)
        return subprocess.run([str(exe)], cwd=work, text=True, capture_output=True,
                              timeout=5), target

    def test_actual_blx_and_thumb_seed(self):
        self.assertTrue(NATIVE, "Set VN_PREAPK_EXPORTER to the prepared pinned exporter")
        self.assertTrue(os.name == "posix" and COMPILER, "A POSIX C compiler is required")
        native = Path(NATIVE).resolve()
        self.assertIsNotNone(importlib.util.find_spec("capstone"),
                             "Use a Python with Capstone (the exporter requirement)")
        with tempfile.TemporaryDirectory(prefix="vn-indirect-") as tmp:
            for seed, stage in ((False, "missing"), (True, "seeded")):
                with self.subTest(stage=stage):
                    work = Path(tmp) / stage
                    work.mkdir()
                    proc, target = self.build_guest(native, work, seed)
                    if not seed:
                        self.assertEqual(proc.returncode, 2, proc.stdout + proc.stderr)
                        self.assertEqual(proc.stderr, f"call to {target | 1:#x}: neither recompiled "
                                         f"code nor an import (lr {RETURN_PC:#x})\n")
                    else:
                        self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
                        self.assertEqual(proc.stdout, "leaf returned 42, lr 0x81000301\n")
                        self.assertEqual(proc.stderr, "")


if __name__ == "__main__":
    unittest.main()
