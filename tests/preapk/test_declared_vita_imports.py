"""Synthetic, original ARM fixture with two Vita import stubs and one variable.
Tests exact generated dispatch, mapped image metadata and recovered ARM64 link.
No game, license, firmware or Android runtime is executed by this host test.
"""
from pathlib import Path
import hashlib
import io
import os
import runpy
import re
import struct
import subprocess
import sys
import tempfile
import zipfile

ROOT=Path(__file__).resolve().parents[2]
BASE=0x81000000
TITLE="PCSI99993"

def fixture():
    old=runpy.run_path(str(ROOT/"tests/preapk/test_indirect_guest.py"))["fixture_elf"]()
    header=bytearray(old[:0x100]);body=bytearray(old[0x100:]);body.extend(bytes(0x340-len(body)))
    struct.pack_into("<II",header,0x34+16,len(body),len(body))
    struct.pack_into("<II",body,0x2c,0x180,0x1e8)
    # Main Thumb entry reads a pointer and calls a declared ARM import.
    struct.pack_into("<5H",body,0x100,0x4674,0x4b03,0x4798,0x46a6,0x4770)
    struct.pack_into("<I",body,0x110,BASE+0x160)
    # Genuine declared import stubs, including duplicate NID on two addresses.
    for off in (0x160,0x168):
        struct.pack_into("<II",body,off,0xe3e00000,0xe12fff1e)
    # Function import SceLibKernel:sceKernelGetProcessTimeLow.
    struct.pack_into("<H",body,0x180,0x34)
    struct.pack_into("<HH",body,0x186,2,0)
    struct.pack_into("<I",body,0x180+0x14,BASE+0x210)
    struct.pack_into("<IIII",body,0x180+0x1c,BASE+0x230,BASE+0x238,0,0)
    body[0x210:0x210+len(b"SceLibKernel\0")]=b"SceLibKernel\0"
    struct.pack_into("<II",body,0x230,0xE9F973B1,0xE9F973B1)
    struct.pack_into("<II",body,0x238,BASE+0x160,BASE+0x168)
    # Variable import SceLibc:_FInf, referenced from an ABS32 word.
    v=0x1b4
    struct.pack_into("<H",body,v,0x34)
    struct.pack_into("<HH",body,v+6,0,1)
    struct.pack_into("<I",body,v+0x14,BASE+0x220)
    struct.pack_into("<IIII",body,v+0x1c,0,0,BASE+0x240,BASE+0x244)
    body[0x220:0x220+len(b"SceLibc\0")]=b"SceLibc\0"
    struct.pack_into("<I",body,0x240,0x8A0F308C)
    struct.pack_into("<I",body,0x244,BASE+0x248)
    struct.pack_into("<III",body,0x248,1<<7,2<<8,0x130)
    return bytes(header+body)

def run(cmd,work,env=None):
    p=subprocess.run([str(x) for x in cmd],cwd=work,env=env,text=True,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=240)
    print(p.stdout[-1600:], flush=True)
    p.check_returncode()
    return p.stdout

HARNESS=r"""
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <sys/mman.h>
#include "game.h"
uint8_t *recomp_mem;
uint32_t recomp_watch_lo, recomp_watch_hi;
static int calls;
void recomp_watch_write(uint32_t addr, uint32_t value, int width) {}
void recomp_call_external(Cpu *c, uint32_t addr) {
    const char *name = recomp_import_name(addr);
    if (!name || strcmp(name, "sceKernelGetProcessTimeLow")) { c->stop = 1; return; }
    ++calls; c->r[0] = 42;
}
void recomp_unimplemented(Cpu *c, uint32_t addr) { c->stop=2; }
RecompJmp *recomp_setjmp_begin(Cpu *c) { return 0; }
int main(void) {
    recomp_mem=mmap(0, 1ull<<32, PROT_READ|PROT_WRITE, MAP_PRIVATE|MAP_ANONYMOUS,-1,0);
    if (recomp_mem==MAP_FAILED) return 10;
    *(uint32_t *)(recomp_mem+0x81000110u)=0x81000160u;
    const char *a=recomp_import_name(0x81000160u),*b=recomp_import_name(0x81000169u);
    if (!a||!b||strcmp(a,"sceKernelGetProcessTimeLow")||strcmp(a,b)) return 11;
    Cpu c={0}; c.r[14]=0x81000301u;
    GuestFn f=recomp_lookup(0x81000100u); if(!f) return 12;
    f(&c);
    if(c.stop||calls!=1||c.r[0]!=42) return 13;
    puts("PASS generated Thumb call dispatched exact named Vita import, duplicate alias resolved");
    return 0;
}
"""

def test(apk,zig,fixture_out):
    blob=fixture()
    if fixture_out: Path(fixture_out).write_bytes(blob)
    digest=hashlib.sha256(blob).hexdigest()
    with tempfile.TemporaryDirectory(prefix="rp6-declared-import-") as tmp:
        w=Path(tmp);toolkit=w/"kit"
        with zipfile.ZipFile(apk) as o,zipfile.ZipFile(io.BytesIO(o.read("assets/prepared-builder.zip"))) as kit:
            kit.extractall(toolkit)
            for n in ("assets/build/compile_guest.py","assets/build/build_prepared_guest.py","lib/arm64-v8a/libmain.so"):
                (w/Path(n).name).write_bytes(o.read(n))
        elf=w/"import.elf";elf.write_bytes(blob)
        out=w/"generated"
        run([sys.executable,"-B",toolkit/"generate_prepared_guest.py",elf,digest,toolkit/"nativ/recompiler",out,"--title",TITLE,"--version","01.00"],w)
        src=out/"recomp"
        generated=(src/"game.c").read_text()
        assert 'return "sceKernelGetProcessTimeLow"' in generated
        assert "case 0x81000160u" in generated and "case 0x81000168u" in generated
        image=(src/"game.img").read_bytes()
        assert b"VARS"+struct.pack("<II",1,0xfff00000)+b"_FInf" in image
        assert struct.pack("<I",0xfff00000) in image
        driver=w/"driver.c";driver.write_text(HARNESS)
        exe=w/"fixture-host"
        run(["cc","-O2","-I",src,*sorted(src.glob("*.c")),driver,"-lm","-o",exe],w)
        run([exe],w)
        env={**os.environ,"ZIG_LIB_DIR":str(toolkit/"zig-lib"),"ZIG_GLOBAL_CACHE_DIR":str(w/"global"),"ZIG_LOCAL_CACHE_DIR":str(w/"local")}
        env.pop("PYTHONPATH",None)
        compiled=w/"compiled"
        run([sys.executable,"-B","-u",w/"compile_guest.py","--prepared",elf,digest,toolkit,zig,w/"libmain.so",compiled,"--title",TITLE,"--version","01.00"],w,env)
        guest=compiled/"modules"/f"libvitanative_{TITLE.lower()}.so"
        info=subprocess.check_output(["readelf","-h","-d","--dyn-syms","-W",guest],text=True)
        assert "AArch64" in info and "libmain.so" in info and re.search(r"GLOBAL\s+DEFAULT\s+\d+\s+vitanative_guest_v1",info)
        assert b"sceKernelGetProcessTimeLow" in guest.read_bytes()
        print("PASS exact recovered runtime cross-link, variable image record and named import ABI",flush=True)

if __name__=="__main__":
    test(Path(sys.argv[1]).resolve(),Path(sys.argv[2]).resolve(),sys.argv[3] if len(sys.argv)>3 else None)
