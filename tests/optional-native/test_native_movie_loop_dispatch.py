"""Exact HLE resolver smoke; no game assets or Android device required."""
import os,re,subprocess,tempfile,unittest
from pathlib import Path

class MovieLoopDispatch(unittest.TestCase):
    def test_exact_resolver(self):
        root=os.environ.get("VN_MOVIE_LOOP_SOURCE")
        if not root: self.skipTest("set VN_MOVIE_LOOP_SOURCE to integrated native source")
        p=Path(root);rt=p/'runtime'; app=(rt/'core/apputil.c').read_text(encoding='utf8')
        anchor=re.search(r'const HleEntry hle_movie_loop\[\] __attribute__\(\(visibility\("hidden"\)\)\) = \{.*?\n\};',app,re.S)
        self.assertIsNotNone(anchor); self.assertEqual(app.count('{"sceAvPlayerSetLooping", h_avplayer_loop}'),1)
        # B90 also adds an independent hidden touch dispatch table. Link its
        # exact extracted registry in each mode; mock only handler bodies, as
        # for the movie loop. Earlier receipts have no such table.
        display=(rt/'gfx/display.c').read_text(encoding='utf8')
        hle=(rt/'core/hle.c').read_text(encoding='utf8')
        touch=re.search(r'__attribute__\(\(visibility\("hidden"\)\)\) const HleEntry hle_touch_force\[\] = \{.*?\n\};',display,re.S)
        self.assertEqual(touch is not None,'hle_touch_force,' in hle)
        if touch:
            self.assertEqual(display.count('{"sceTouchEnableTouchForce", h_touch_force_enable}'),1)
            self.assertEqual(display.count('{"sceTouchDisableTouchForce", h_touch_force_disable}'),1)
        tables='hle_kernel hle_display hle_ngs hle_libc hle_io hle_sysmem hle_fios hle_gpu hle_video hle_gesture hle_jpeg hle_camera hle_smart hle_audiodec hle_net hle_np hle_http hle_ssl_local hle_np_offline hle_net_offline hle_trophy hle_modload hle_netinfo'.split()
        prefix='''#include <assert.h>\n#include <stdio.h>\n#include "hle.h"\nint net_online(void){return 0;}\nstatic void ordinary(Cpu*c){c->r[0]=77;}\nconst HleEntry hle_apputil[]={{"sceAvPlayerInit",ordinary},{0,0}};\n'''
        prefix+='\n'.join('const HleEntry '+n+'[]={{0,0}};' for n in tables)
        if touch:
            prefix+='\n#define TEST_TOUCH_FORCE 1\nstatic void h_touch_force_enable(Cpu*c){c->r[0]=125;}\nstatic void h_touch_force_disable(Cpu*c){c->r[0]=126;}\n'+touch.group()+'\n'
        prefix+='''\n#ifdef __ANDROID__\nconst HleEntry hle_actuator[] __attribute__((visibility("hidden")))={{0,0}};\n#if defined(VITANATIVE_SPLIT_MODULE)\nstatic void h_avplayer_loop(Cpu*c){c->r[0]=c->r[1]?123:124;}\n'''+anchor.group()+'''\n#endif\n#endif\n'''
        suffix='''\nint main(void){Cpu c={0};HleFn f=hle_find("sceAvPlayerInit");assert(f);f(&c);assert(c.r[0]==77);f=hle_find("sceAvPlayerSetLooping");\n#if defined(__ANDROID__) && defined(VITANATIVE_SPLIT_MODULE)\nassert(f);c.r[1]=1;f(&c);assert(c.r[0]==123);c.r[1]=0;f(&c);assert(c.r[0]==124);\n#else\nassert(!f);\n#endif\nf=hle_find("sceTouchEnableTouchForce");\n#ifdef TEST_TOUCH_FORCE\nassert(f);f(&c);assert(c.r[0]==125);f=hle_find("sceTouchDisableTouchForce");assert(f);f(&c);assert(c.r[0]==126);\n#else\nassert(!f);assert(!hle_find("sceTouchDisableTouchForce"));\n#endif\nassert(!hle_find("not_a_real_import"));puts("PASS exact HLE hidden dispatch and old resolver path");}\n'''
        with tempfile.TemporaryDirectory() as d:
            d=Path(d);stub=d/'test.c';stub.write_text(prefix+suffix,encoding='utf8')
            for defs in ([],['-D__ANDROID__'],['-D__ANDROID__','-DVITANATIVE_SPLIT_MODULE']):
                exe=d/'test';cmd=['cc','-std=gnu11','-O2','-ffunction-sections','-fdata-sections','-Wl,--gc-sections',*defs,f'-I{rt/"core"}',f'-I{rt/"net"}',f'-I{p/"recompiler"}',str(rt/'core/hle.c'),str(stub),'-o',str(exe)]
                subprocess.run(cmd,check=True);subprocess.run([str(exe)],check=True)

if __name__=='__main__': unittest.main()
