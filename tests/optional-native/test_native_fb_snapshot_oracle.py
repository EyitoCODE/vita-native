from pathlib import Path
import os,subprocess,tempfile,unittest

class ExactFramebufferDiagnosticTest(unittest.TestCase):
 def test_exact_source(self):
  if not os.environ.get("VN_FB_DIAG_SOURCE"): self.skipTest("set VN_FB_DIAG_SOURCE to the exact staged native source")
  r=Path(os.environ['VN_FB_DIAG_SOURCE']);source=(r/'runtime/gfx/gfx_gpu.c').read_text()
  a=source.index('typedef struct { int64_t x,y,w,h; } FbsRect;');b=source.index('static struct { uint32_t frames,copies',a)
  program=r'''
  #include <stdint.h>
  #include <stdio.h>
  #include <assert.h>
  #include <string.h>
  '''+source[a:b]+r'''
  static uint32_t rng=0x7ac451e3u;
  static uint32_t rnd(void){rng^=rng<<13;rng^=rng>>17;rng^=rng<<5;return rng;}
  static FbsRect rr(void){int x=rnd()%8,y=rnd()%8;return(FbsRect){x,y,1+rnd()%(8-x),1+rnd()%(8-y)};}
  static int hit(FbsRect r,int x,int y){return x>=r.x&&y>=r.y&&x<r.x+r.w&&y<r.y+r.h;}
  static void cp(uint32_t *dst,const uint32_t *src,FbsRect r){for(int y=0;y<8;y++)for(int x=0;x<8;x++)if(hit(r,x,y))dst[y*8+x]=src[y*8+x];}
  static void wr(uint32_t *dst,FbsRect r,uint32_t seed){for(int y=0;y<8;y++)for(int x=0;x<8;x++)if(hit(r,x,y))dst[y*8+x]=seed^(uint32_t)(y*8+x);}
  int main(void){
   FbsRect full={0,0,8,8},a={0,0,4,8},b={4,0,4,8},sub={0,0,2,8},bad={INT64_MAX,0,2,1};uint8_t yes[]={1},no[]={0};
   assert(fbs_pair(full,full,full,&full,yes,1,0)==FBS_BLOCK);
   assert(fbs_pair(full,sub,full,&full,no,1,0)==FBS_SKIP);
   assert(fbs_pair(a,b,a,&a,yes,1,0)==FBS_HOIST);
   assert(fbs_pair(a,b,full,&a,no,1,0)==FBS_BLOCK);
   assert(fbs_pair(a,b,a,&a,yes,1,1)==FBS_BLOCK);
   assert(fbs_pair(a,b,a,&bad,yes,1,0)==FBS_BLOCK);
   assert(fbs_pair(bad,b,a,&a,yes,1,0)==FBS_BLOCK);
   assert(fbs_pair(a,b,a,&a,yes,0,0)==FBS_BLOCK);
   assert(fbs_pair(a,b,a,&a,yes,257,0)==FBS_BLOCK);
   unsigned skip=0,hoist=0,block=0;
   for(int t=0;t<200000;t++){
     FbsRect x=rr(),y=rr(),read=rr(),w[4];unsigned n=1+rnd()%4;uint8_t mask[4];int extra=rnd()%2;
     for(unsigned j=0;j<n;j++){w[j]=rr();mask[j]=rnd()%2;}
     int mode=fbs_pair(x,y,read,w,mask,n,extra);
     if(mode==FBS_BLOCK){block++;continue;}
     uint32_t live[64],orig[64],cand[64];for(int i=0;i<64;i++){live[i]=rnd();orig[i]=cand[i]=rnd();}
     /* Both histories start by copying A. Hoist B's exact copy before the first reader, or skip later B. */
     cp(orig,live,x);cp(cand,live,x);if(mode==FBS_HOIST)cp(cand,live,y);
     for(int j=0;j<8;j++)for(int i=0;i<8;i++)if(hit(read,i,j))assert(orig[j*8+i]==cand[j*8+i]);
     /* An extra reader can read any pixel before B; skip remains safe. */
     if(extra)assert(!memcmp(orig,cand,sizeof orig));
     for(unsigned j=0;j<n;j++)if(mask[j])wr(live,w[j],rnd());
     cp(orig,live,y);assert(!memcmp(orig,cand,sizeof orig));
     if(mode==FBS_SKIP)skip++;else hoist++;
   }
   assert(skip&&hoist&&block);printf("200000 histories: exact skip %u; exact hoist %u; blocked %u; all allowed histories retain identical first-read and final snapshot bytes\n",skip,hoist,block);return 0;
  }
  '''
  with tempfile.TemporaryDirectory() as t:
   p=Path(t);(p/'oracle.c').write_text(program);subprocess.run(['cc','-std=c11','-O2','-Wall','-Wextra','-Werror',str(p/'oracle.c'),'-o',str(p/'oracle')],check=True);subprocess.run([str(p/'oracle')],check=True)
  

if __name__ == "__main__": unittest.main()
