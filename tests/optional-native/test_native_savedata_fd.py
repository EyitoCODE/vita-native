from pathlib import Path
import subprocess, tempfile, unittest, os, shutil
ROOT=Path(__file__).resolve().parent
PREFIX=r'''
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <errno.h>
#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>
#include <time.h>
#include <assert.h>
#include <dirent.h>
typedef struct {uint32_t r[4], stack, result;} Cpu;
static uint8_t guest[4096];
static uint32_t rd32(uint32_t a){uint32_t v; memcpy(&v,guest+a,4); return v;}
static uint64_t rd64(uint32_t a){uint64_t v; memcpy(&v,guest+a,8); return v;}
static void wr32(uint32_t a,uint32_t v){memcpy(guest+a,&v,4);}
#define RD32(a) rd32(a)
#define RD64(a) rd64(a)
#define WR32(a,v) wr32(a,v)
#define G(a) (guest+(a))
#define A0 c->r[0]
#define A1 c->r[1]
#define A2 c->r[2]
#define STK(x) (c->stack)
#define RET(v) (c->result=(uint32_t)(v))
static void gwatch_read_open(uint32_t buf,uint32_t size){assert(buf+size<=sizeof guest);}
static int latency_calls;
static void save_io_time(const struct timespec *t){(void)t; ++latency_calls;}
static int fault, calls;
enum {NONE, PARTIAL, FULL, TRUNC, CLOSE, MARKER, ZERO, RENAME, UNLINK, PARTIAL_FAIL, SYNC, MARKER_RENAME};
ssize_t __real_pwrite(int fd,const void*p,size_t n,off_t o);
ssize_t __wrap_pwrite(int fd,const void*p,size_t n,off_t o){
    if(fault==PARTIAL && n<0x34c){ if(calls++==0){errno=EINTR; return -1;} if(n>=2) return __real_pwrite(fd,p,1,o); }
    if(fault==PARTIAL_FAIL && n<0x34c){if(calls++==0)return __real_pwrite(fd,p,1,o); errno=ENOSPC; return -1;}
    if((fault==FULL && n<0x34c)||(fault==MARKER && n==0x34c)){errno=ENOSPC; return -1;}
    if(fault==ZERO && n<0x34c) return 0;
    return __real_pwrite(fd,p,n,o);
}
int __real_ftruncate(int fd,off_t n);
int __wrap_ftruncate(int fd,off_t n){if(fault==TRUNC){errno=ENOSPC;return -1;}return __real_ftruncate(fd,n);}
int __real_close(int fd);
int __wrap_close(int fd){int v=__real_close(fd);if(fault==CLOSE){errno=EIO;return -1;}return v;}
int __real_renameat(int,const char*,int,const char*);
int __wrap_renameat(int a,const char*an,int b,const char*bn){if(fault==RENAME||(fault==MARKER_RENAME&&!strncmp(bn,".slot",5))){errno=EIO;return -1;}return __real_renameat(a,an,b,bn);}
int __real_fsync(int fd);
int __wrap_fsync(int fd){if(fault==SYNC){errno=ENOSPC;return -1;}return __real_fsync(fd);}
int __real_unlinkat(int,const char *,int);
int __wrap_unlinkat(int d,const char *p,int f){if(fault==UNLINK){errno=EACCES;return -1;}return __real_unlinkat(d,p,f);}
'''
SUFFIX=r'''
static void item(uint32_t idx, const char *name, const char *bytes, uint32_t size, uint64_t off,uint32_t mode){
 uint32_t a=128+64*idx, path=3000+128*idx,buf=3600+32*idx;
 strcpy((char*)guest+path,name); if(bytes) memcpy(guest+buf,bytes,size);
 wr32(a,path);wr32(a+4,bytes?buf:0);wr32(a+8,size);memcpy(guest+a+16,&off,8);wr32(a+24,mode);
}
static void content(const char* name,const char* expected,size_t n){
 char file[1024], got[128]; snprintf(file,sizeof file,"%s/savedata0/%s",fs_root(),name);FILE*f=fopen(file,"rb"); assert(f);assert(fread(got,1,sizeof got,f)==n);assert(!memcmp(got,expected,n));fclose(f);
}
static void marker(uint8_t v){uint8_t p[SLOT_PARAM_SIZE];assert(slot_read(7,p));assert(p[0]==v);}
static void save(Cpu*c,int inject,uint32_t want){fault=inject;calls=0;wr32(c->stack,0x12345678);int prior=latency_calls;h_save_data_save(c);fault=0;assert(c->result==want);assert(latency_calls==prior+1);assert(rd32(c->stack)==(want?0x12345678:0));}
static int fd_count(void){DIR*d=opendir("/proc/self/fd");assert(d);int n=0;while(readdir(d))++n;closedir(d);return n;}
static void outside_content(const char *path){char a[8];FILE*f=fopen(path,"rb");assert(f&&fread(a,1,sizeof a,f)==4&&!memcmp(a,"KEEP",4));fclose(f);}
int main(void){
 int initial=fd_count();
 Cpu c={{16,128,2,0},8,0}; wr32(16,7);wr32(20,1024);guest[1024]=0x41;
 item(0,"nest\\data.bin","abc",3,0,1);item(1,"nest/data.bin","def",3,3,1);save(&c,PARTIAL,0);content("nest/data.bin","abcdef",6);marker(0x41);
 guest[1024]=0x42;c.r[2]=1;item(0,"nest/data.bin","ghi",3,0,1);
 save(&c,FULL,0x80100643u);marker(0x41);content("nest/data.bin","abcdef",6);
 save(&c,PARTIAL_FAIL,0x80100643u);marker(0x41);content("nest/data.bin","abcdef",6);
 save(&c,TRUNC,0x80100643u);marker(0x41);content("nest/data.bin","abcdef",6);
 save(&c,CLOSE,0x80100600u);marker(0x41);content("nest/data.bin","abcdef",6);
 save(&c,SYNC,0x80100643u);marker(0x41);content("nest/data.bin","abcdef",6);
 save(&c,ZERO,0x80100600u);marker(0x41);content("nest/data.bin","abcdef",6);
 save(&c,RENAME,0x80100600u);marker(0x41);content("nest/data.bin","abcdef",6);
 save(&c,MARKER,0x80100643u);marker(0x41);
 save(&c,MARKER_RENAME,0x80100600u);marker(0x41);
 save(&c,NONE,0);marker(0x42);content("nest/data.bin","ghi",3);
 char path[1024];struct stat st;snprintf(path,sizeof path,"%s/savedata0/nest/data.bin",fs_root());assert(chmod(path,0640)==0);
 item(0,"nest/data.bin","X",1,1,0);save(&c,NONE,0);content("nest/data.bin","gXi",3);assert(stat(path,&st)==0&&(st.st_mode&0777)==0640);
 item(0,"nest/data.bin","Z",1,((uint64_t)1<<32),1);save(&c,NONE,0);assert(stat(path,&st)==0&&(uint64_t)st.st_size==((uint64_t)1<<32)+1);
 int f=open(path,O_RDONLY);char z;assert(f>=0&&pread(f,&z,1,(off_t)((uint64_t)1<<32))==1&&z=='Z');close(f);
 item(0,"nest/data.bin","ghi",3,0,1);save(&c,NONE,0);content("nest/data.bin","ghi",3);
 item(0,"nest/data.bin/child","x",1,0,1);save(&c,NONE,0x80100600u);marker(0x42);
 item(0,"nest/data.bin","x",1,UINT64_MAX,1);save(&c,NONE,0x80100600u);content("nest/data.bin","ghi",3);
 item(0,"nest/dir",NULL,0,0,2);save(&c,NONE,0);save(&c,NONE,0);
 item(0,"nest/data.bin",NULL,0,0,1);fault=UNLINK;h_save_data_remove(&c);fault=0;assert(c.result==0x80100605u);
 h_save_data_remove(&c); assert(!c.result); h_save_data_remove(&c); assert(!c.result);
 char outside[1024], alias[1024], final[1024];
 snprintf(outside,sizeof outside,"%s/../outside",fs_root());
 FILE*safe=fopen(outside,"wb");assert(safe&&fwrite("KEEP",1,4,safe)==4&&fclose(safe)==0);
 snprintf(alias,sizeof alias,"%s/savedata0/alias",fs_root());assert(symlink("..",alias)==0);
 snprintf(final,sizeof final,"%s/savedata0/final",fs_root());assert(symlink(outside,final)==0);
 item(0,"nest/block","F",1,0,1);save(&c,NONE,0);
 char absent[1024];snprintf(absent,sizeof absent,"%s/savedata0/never-created",fs_root()); item(0,"never-created/../outside","BAD",3,0,1);save(&c,NONE,0x80100600u);assert(access(absent,F_OK)!=0);
 const char*bad[]={"../outside","nest/../../outside","nest\\..\\..\\outside","alias/outside","final","bad:/outside","outside/","nest/block/child","nest/good.bin/."};
 for(unsigned i=0;i<sizeof bad/sizeof *bad;i++){
     item(0,bad[i],"BAD",3,0,1);save(&c,NONE,0x80100600u);
     h_save_data_remove(&c);assert(c.result!=0);outside_content(outside);
 }
 item(0,"alias",NULL,0,0,2);save(&c,NONE,0x80100600u);
 item(0,"/nest//./good.bin","ok",2,0,1);save(&c,NONE,0);content("nest/good.bin","ok",2);
 item(0,"nest/second.bin","new",3,0,1);item(1,"../outside","BAD",3,0,1);
 c.r[2]=2;guest[1024]=0x43;save(&c,NONE,0x80100600u);marker(0x42);content("nest/second.bin","new",3);outside_content(outside);c.r[2]=1;
 /* A maximum-length leaf no longer suffers from appended temp suffix. */
 char longleaf[256];memset(longleaf,'a',255);longleaf[255]=0;int parent=-1;char leaf[1024],dir[1024];assert(save_root(dir,sizeof dir)==0);
 assert(save_locate(dir,longleaf,1,0,&parent,leaf,sizeof leaf)==0);
 assert(save_file_atomic(parent,leaf,"x",1,0,1)==0);assert(SAVE_UNLINK(parent,leaf)==0);save_parent_close(parent);
 assert(fd_count()==initial);
 puts("savedata fault propagation, partial write retry, metadata preservation, remove, confinement and descriptor balance passed");return 0;
}
'''
@unittest.skipUnless('VN_SAVEDATA_SOURCE' in os.environ and shutil.which('cc'), 'requires exact staged runtime source and POSIX C compiler')
class SaveTest(unittest.TestCase):
 def test_fixture(self):
  source=Path(os.environ.get('VN_SAVEDATA_SOURCE',ROOT/'apputil.c')).read_text()
  a=source.index('#define SLOT_PARAM_SIZE'); b=source.index('/* sceAppUtilSaveDataMount',a)
  c=source.index('static void h_save_data_save'); d=source.index('/* ---- the save-data dialog',c)
  with tempfile.TemporaryDirectory() as t:
   p=Path(t);(p/'fs').mkdir();(p/'profile').mkdir();(p/'fs'/'savedata0').symlink_to(p/'profile', target_is_directory=True);(p/'test.c').write_text(PREFIX+source[a:b]+source[c:d]+SUFFIX)
   subprocess.run(['cc','-std=c11','-D_GNU_SOURCE','-Wall','-Wextra','-Werror','-Wno-error=format-truncation',str(p/'test.c'),'-o',str(p/'test')]+['-Wl,--wrap='+x for x in ('pwrite','ftruncate','close','renameat','unlinkat','fsync')],check=True)
   run=subprocess.run([str(p/'test')],env={**os.environ,'RECOMP_FS':str(p/'fs')},capture_output=True,text=True,timeout=5)
   self.assertEqual(run.returncode,0,run.stdout+run.stderr);self.assertIn('passed',run.stdout)
if __name__=='__main__': unittest.main()


