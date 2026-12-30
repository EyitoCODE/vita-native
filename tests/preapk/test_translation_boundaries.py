"""Original synthetic Vita ELF tests for unwind bounds, literal pools and BKPT.
No protected game input is needed. Exercise generated executable C on POSIX.
"""
from pathlib import Path
import hashlib,io,json,resource,signal,struct,subprocess,sys,tempfile,zipfile

BASE=0x81000000
TITLE='PCSI99992'

def fixture(*, bad_terminal=False, unknown=False, large=False):
    header=bytearray(0x100); header[:7]=b'\x7fELF\x01\x01\x01'
    struct.pack_into('<HHI',header,0x10,0xfe00,40,1)
    struct.pack_into('<II',header,0x18,0x180,0x34)
    struct.pack_into('<HHH',header,0x28,0x34,0x20,1)
    body=bytearray(0x50000 if large else 0x340)
    struct.pack_into('<8I',header,0x34,1,len(header),BASE,BASE,len(body),len(body),5,0x10)
    body[0x184:0x184+len(b'pool_fixture')]=b'pool_fixture'
    struct.pack_into('<II',body,0x180+0x24,0x200,0x220)
    struct.pack_into('<II',body,0x180+0x4c,0x280,0x290)
    struct.pack_into('<H',body,0x200,0x20);struct.pack_into('<H',body,0x206,1)
    struct.pack_into('<II',body,0x218,BASE+0x230,BASE+0x234)
    struct.pack_into('<II',body,0x230,0x935cd196,BASE+0x101)
    # Two EHABI PREL31 targets, the final CANTUNWIND entry exactly at moduleinfo.
    struct.pack_into('<IIII',body,0x280,(0x100-0x280)&0x7fffffff,1,(0x180-0x288)&0x7fffffff,0 if bad_terminal else 1)
    # LDR literal, unconditional B over literal and padding, CMP, BEQ to BKPT,
    # normal return. One BKPT encoding in data must never become a debug trap.
    struct.pack_into('<HHIHHHHHH',body,0x100,0x4800,0xe003,0x1234be44,0,0,0x2900,0xd001,0x4770,0xbf00)
    struct.pack_into('<H',body,0x114,0xde00 if unknown else 0xbe00)
    # A plausible prologue plus pointer past the unwind terminal is non-code.
    struct.pack_into('<I',body,0x300,BASE+0x311)
    struct.pack_into('<HH',body,0x310,0xb500,0xbd00)
    return bytes(header+body)

HARNESS=r"""
#include <stdint.h>
#include <stdlib.h>
#include <sys/mman.h>
#include "game.h"
uint8_t *recomp_mem;
uint32_t recomp_watch_lo, recomp_watch_hi;
void recomp_watch_write(uint32_t addr,uint32_t value,int width) {}
void recomp_call_external(Cpu*c,uint32_t a) { exit(90); }
void recomp_unimplemented(Cpu*c,uint32_t a) { exit(91); }
RecompJmp *recomp_setjmp_begin(Cpu*c) { return 0; }
int main(int argc,char **argv){
  recomp_mem=mmap(0,1ull<<32,PROT_READ|PROT_WRITE,MAP_PRIVATE|MAP_ANONYMOUS,-1,0);
  if(recomp_mem==MAP_FAILED)return 2;
  *(uint32_t *)(recomp_mem+0x81000104)=0x1234be44;
  Cpu c={0};c.r[1]=argc==1?1:0;c.r[14]=0x81000341;
  GuestFn f=recomp_lookup(0x81000100);
  if(!f||recomp_lookup(0x81000310))return 3;
  f(&c);
  return c.r[0]==0x1234be44?0:4;
}
"""

def run(args,w,check=True):
    p=subprocess.run([str(x) for x in args],cwd=w,text=True,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=120)
    if check and p.returncode:raise RuntimeError(p.stdout[-2500:])
    return p

def main(apk):
    resource.setrlimit(resource.RLIMIT_CORE,(0,0))
    with tempfile.TemporaryDirectory(prefix='rp6-pool-') as tmp:
        w=Path(tmp);kit=w/'kit'
        with zipfile.ZipFile(apk) as o,zipfile.ZipFile(io.BytesIO(o.read('assets/prepared-builder.zip'))) as z:z.extractall(kit)
        tools=kit/'nativ/recompiler';an=tools/'analyze.py'
        good=w/'good.elf';blob=fixture(large=True);good.write_bytes(blob)
        data=w/'result.json'
        run([sys.executable,'-B',an,good,data],w)
        d=json.loads(data.read_text())
        assert d['code_end']==BASE+0x180 and BASE+0x310 not in d['functions'].values()
        assert d['blocks'][0]['size']==0x50000 # image retains metadata and all data
        invalid=w/'invalid.elf';invalid.write_bytes(fixture(bad_terminal=True))
        run([sys.executable,'-B',an,invalid,data],w)
        assert json.loads(data.read_text())['code_end']==BASE+0x340
        def generate(elf,output):
            return run([sys.executable,'-B',kit/'generate_prepared_guest.py',elf,hashlib.sha256(elf.read_bytes()).hexdigest(),
                        tools,output,'--title',TITLE,'--version','01.00'],w,check=False)
        output=w/'output';result=generate(good,output)
        assert result.returncode==0,result.stdout
        assert 'unsupported=0 parts=3' in result.stdout,result.stdout
        src=output/'recomp'
        generated='\n'.join(p.read_text() for p in src.glob('*.c'))
        assert 'L_81000104:' not in generated and 'L_81000114:' in generated
        assert generated.count('raise(SIGTRAP)')==1
        driver=w/'driver.c';driver.write_text(HARNESS);exe=w/'run'
        run(['cc','-O2','-I',src,*sorted(src.glob('*.c')),driver,'-lm','-o',exe],w)
        assert run([exe],w,False).returncode==0
        assert run([exe,'trap'],w,False).returncode==-signal.SIGTRAP
        bad=w/'bad.elf';bad.write_bytes(fixture(unknown=True));rejected=w/'rejected'
        result=generate(bad,rejected)
        assert result.returncode and not rejected.exists() and 'unsupported=1' in result.stdout and 'mnemonic=udf' in result.stdout,result.stdout
        print('PASS unwind terminal/fallback, intact data, literal pool, explicit SIGTRAP, unknown-op refusal, adaptive splitting')

if __name__=='__main__':main(Path(sys.argv[1]).resolve())
