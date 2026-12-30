from pathlib import Path
import os,subprocess,tempfile,unittest

class FetchCopySelectorTest(unittest.TestCase):
 def test_exact_selector(self):
  source=os.environ.get("VN_FETCH_COPY_SOURCE")
  if not source: self.skipTest("set VN_FETCH_COPY_SOURCE to the exact integrated gfx_gpu.c")
  s=Path(source).read_text(encoding="utf8")
  func=s[s.index('static int fetch_blit(void) {'):s.index('static int present_nosync(void)')]
  pre=r'''
  #define _POSIX_C_SOURCE 200809L
  #include <stdint.h>
  #include <stdlib.h>
  #include <stdio.h>
  #include <string.h>
  static uint32_t vk_accuracy_single_vendor,vk_vendor_id;
  static const char *driver,*name;
  #define SDL_PROP_GPU_DEVICE_NAME_STRING "name"
  static void *gpu(void){return (void*)1;}
  static const char *SDL_GetGPUDeviceDriver(void*d){(void)d;return driver;}
  static int SDL_GetGPUDeviceProperties(void*d){(void)d;return 1;}
  static const char *SDL_GetStringProperty(int p,const char *k,const char *def){(void)p;(void)k;(void)def;return name;}
  '''
  post=r'''
  int main(int argc,char **argv){if(argc!=5)return 2;driver=argv[1];name=argv[2];
  vk_accuracy_single_vendor=strtoul(argv[3],NULL,0);vk_vendor_id=strtoul(argv[4],NULL,0);
  int first=fetch_blit();unsetenv("VITANATIVE_FETCH_COPY_ONCE");setenv("RECOMP_GPU_FETCH_BLIT",first?"0":"1",1);if(fetch_blit()!=first)return 3;printf("%d\n",first);return 0;}
  '''
  with tempfile.TemporaryDirectory() as d:
   q=Path(d);(q/'t.c').write_text(pre+func+post)
   for android in (False,True):
    exe=q/'trial'
    cmd=['cc','-std=c11','-Wall','-Wextra','-Werror','-Wno-unused-function',str(q/'t.c'),'-o',str(exe)]
    if android:cmd.insert(1,'-D__ANDROID__')
    subprocess.run(cmd,check=True)
    cases=[
     ({},'vulkan','Adreno (TM) 740','0x5143','0x5143',1),
     ({'VITANATIVE_FETCH_COPY_ONCE':'1'},'vulkan','Adreno (TM) 740','0x5143','0x5143',0 if android else 1),
     ({'VITANATIVE_FETCH_COPY_ONCE':'01'},'vulkan','Adreno (TM) 740','0x5143','0x5143',1),
     ({'VITANATIVE_FETCH_COPY_ONCE':'1'},'vulkan','GeForce RTX','0x10de','0x10de',1),
     ({'VITANATIVE_FETCH_COPY_ONCE':'1'},'vulkan','Adreno (TM) 740','0','0x5143',1),
     ({'VITANATIVE_FETCH_COPY_ONCE':'1'},'vulkan','Adreno (TM) 740','0x5143','0',1),
     ({'VITANATIVE_FETCH_COPY_ONCE':'1','NATIV_CUSTOM_VULKAN':'1'},'vulkan','Adreno (TM) 740','0x5143','0x5143',1),
     ({'VITANATIVE_FETCH_COPY_ONCE':'1','SDL_VULKAN_LIBRARY':'custom'},'vulkan','Adreno (TM) 740','0x5143','0x5143',1),
     ({'VITANATIVE_FETCH_COPY_ONCE':'1','RECOMP_GPU_FETCH_BLIT':'1'},'vulkan','Adreno (TM) 740','0x5143','0x5143',1),
     ({'RECOMP_GPU_FETCH_BLIT':'0'},'vulkan','GeForce RTX','0x10de','0x10de',0),
     ({'VITANATIVE_FETCH_COPY_ONCE':'1'},'metal','Adreno (TM) 740','0x5143','0x5143',0)]
    for env,driver,name,sv,vendor,want in cases:
     clean={k:v for k,v in os.environ.items() if k not in ('VITANATIVE_FETCH_COPY_ONCE','NATIV_CUSTOM_VULKAN','SDL_VULKAN_LIBRARY','RECOMP_GPU_FETCH_BLIT')}
     r=subprocess.run([str(exe),driver,name,sv,vendor],env={**clean,**env},capture_output=True,text=True,check=True)
     assert r.stdout.strip()==str(want),(android,env,r.stdout,r.stderr)
    print("PASS", "Android" if android else "desktop",len(cases),"actual selector cases")

if __name__ == "__main__": unittest.main()
