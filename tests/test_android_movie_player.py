"""Host checks for the Android AvPlayer integration and sandboxed movie path."""
import importlib.util
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest

ANDROID = Path(__file__).resolve().parents[1] / 'tools/android'
spec = importlib.util.spec_from_file_location('vn_movie_player', ANDROID/'movie_player.py')
movie = importlib.util.module_from_spec(spec)
spec.loader.exec_module(movie)

class MovieTests(unittest.TestCase):
    def test_install_hooks_once_and_preserves_non_android_fallback(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            (root/'core').mkdir()
            app = root/'core/apputil.c'
            entries = ',\n'.join('\t{' + entry + '}' for entry in movie.TABLE)
            app.write_text('/* ---- SceAvPlayer (movies: original */\n'
                'static void h_app_state(Cpu *c) {}\n'
                '\t{"sceAvPlayerInit", h_avplayer_init},\n' + entries + '\n')
            hle = root/'core/hle.c'
            hle.write_text('#ifdef __ANDROID__\nextern const HleEntry hle_actuator[] __attribute__((visibility("hidden")));\n#endif\nstatic const HleEntry *const modules[] = {\n#ifdef __ANDROID__\n    hle_actuator,\n#endif\n    hle_apputil,\n};\n')
            build = root/'build.py'
            build.write_text('        ENVDEF.append("-DVITANATIVE_SPLIT_MODULE")\n')
            movie.apply(root)
            result = app.read_text()
            self.assertIn('#else\n/* ---- SceAvPlayer', result)
            self.assertIn('"sceAvPlayerGetVideoData", h_avplayer_video', result)
            self.assertEqual(result.count('"sceAvPlayerSetLooping", h_avplayer_loop'), 1)
            self.assertIn('const HleEntry hle_movie_loop[] __attribute__((visibility("hidden")))', result)
            self.assertLess(result.index('hle_movie_loop[]'), result.index('static void h_app_state'))
            self.assertEqual(hle.read_text().count('hle_movie_loop'),2)
            resolver = hle.read_text()
            self.assertIn('"sceAvPlayerGetVideoData", h_avplayer_frame', result)
            self.assertEqual(build.read_text().count('-lmediandk'), 1)
            self.assertEqual((root/'core/vita_native_movie_player.h').read_bytes(),
                             (ANDROID/'movie_player.h').read_bytes())
            movie.apply(root)
            self.assertEqual(app.read_text(), result)
            self.assertEqual(hle.read_text(), resolver)
            self.assertEqual(build.read_text().count('-lmediandk'), 1)

    @unittest.skipUnless(os.name == 'posix' and shutil.which('cc'), 'needs a POSIX C compiler')
    def test_open_only_regular_game_files(self):
        header = (ANDROID/'movie_player.h').read_text()
        code = header[header.index('static int vn_av_open('):header.index('static void vn_av_format(')]
        unit = """
#include <stdio.h>
#include <fcntl.h>
#include <unistd.h>
#include <string.h>
#include <limits.h>
#include <sys/stat.h>
static const char *root;
static const char *fs_root(void) {return root;}
""" + code + """
int main(int argc,char **argv){
    if(argc!=3)return 2;
    root=argv[1]; off_t size=0;
    int fd=vn_av_open(argv[2],&size);
    if(fd<0)return 1;
    close(fd);
    return size==3?0:3;
}
"""
        with tempfile.TemporaryDirectory() as d:
            root=Path(d)
            private=root/'runtime'
            private.mkdir()
            app=root/'mounted'
            folder=app/'movie'
            folder.mkdir(parents=True)
            (private/'app0').symlink_to(app, target_is_directory=True)
            (folder/'clip.mp4').write_bytes(b'123')
            (root/'outside.mp4').write_bytes(b'123')
            (folder/'link.mp4').symlink_to(root/'outside.mp4')
            (app/'alias').symlink_to(folder, target_is_directory=True)
            (folder/'empty.mp4').touch()
            os.mkfifo(folder/'pipe.mp4')
            src=root/'open.c'
            src.write_text(unit)
            exe=root/'test'
            subprocess.run(['cc','-Wall','-Wextra','-Werror',str(src),'-o',str(exe)],check=True)
            def check(path):
                return subprocess.run([exe,private,path],timeout=2).returncode
            self.assertEqual(check('app0:/movie/clip.mp4'),0)
            for path in ('app0:/../outside.mp4','app0:/movie/../../outside.mp4',
                         'app0:/movie/./clip.mp4','app0://movie/clip.mp4','ux0:/movie/clip.mp4',
                         'app0:/movie/link.mp4','app0:/alias/clip.mp4','app0:/movie',
                         'app0:/movie/pipe.mp4','app0:/movie/empty.mp4','app0:/movie/fake.mp4'):
                with self.subTest(path=path): self.assertEqual(check(path),1)

    @unittest.skipUnless(sys.platform.startswith('linux') and shutil.which('cc') and
                         hasattr(os, 'memfd_create'), 'needs Linux memfd and a C compiler')
    def test_callback_snapshots_close_and_honor_cancellation(self):
        header = (ANDROID/'movie_player.h').read_text()
        funcs = header[header.index('extern GuestFn guest_lookup'):
                       header.index('/* Resolve the trusted app0')]
        harness = r'''
#include <dlfcn.h>
#include <errno.h>
#include <linux/memfd.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <unistd.h>
#define VN_AV_FILE_MAX (64u * 1024u * 1024u)
#define VN_AV_READ_SIZE (64u * 1024u)
typedef struct { uint32_t r[16]; } Cpu;
typedef void (*GuestFn)(Cpu *);
typedef struct { uint32_t user, open, close, read, size; } VnAvFile;
typedef struct { int cancelled; } VnPlayer;
static pthread_mutex_t vn_av_lock = PTHREAD_MUTEX_INITIALIZER;
static VnPlayer player;
static uint8_t memory[4096];
#define G(a) (memory+(a))
#define WR32(a,v) do {uint32_t k=(v); memcpy(G(a),&k,sizeof k);} while(0)
static int mode, calls_open, calls_size, calls_read, calls_close;
static const char sample[]="abcdefg";
static void open_file(Cpu *c) {
    ++calls_open;
    c->r[0]=(c->r[0]!=9 || c->r[1]!=21 || mode==6);
    if(mode==7) player.cancelled=1;
}
static void size_file(Cpu *c) {
    ++calls_size;
    c->r[0]=(mode==3?VN_AV_FILE_MAX+1:7);
    c->r[1]=(mode==5?1:0);
}
static void read_file(Cpu *c) {
    ++calls_read;
    unsigned size=0, pos=c->r[2];
    memcpy(&size,G(c->r[13]),sizeof size);
    if(c->r[0]!=9 || c->r[3] || !size || pos>=7 || size>7-pos) {c->r[0]=0; return;}
    if(mode==1 && calls_read==2) {c->r[0]=0; return;}
    if(mode==2) {player.cancelled=1;}
    if(mode==4) {c->r[0]=size+1; return;}
    if(size>3)size=3;
    memcpy(G(c->r[1]),sample+pos,size);
    c->r[0]=size;
}
static void close_file(Cpu *c) {++calls_close; c->r[0]=(mode==8);}
GuestFn guest_lookup(uint32_t address) {
    switch (address) {
      case 2:return open_file; case 4:return close_file; case 6:return read_file; case 8:return size_file;
      default:return NULL;
    }
}
'''
        main = r'''
int main(void) {
    for (mode=0;mode<=9;mode++) {
        player.cancelled=0;
        calls_open=calls_size=calls_read=calls_close=0;
        Cpu c={{0}}; c.r[13]=4000;
        VnAvFile f={9,3,5,7,9};
        if(mode==9) f.read=77;
        off_t length=-1;
        int fd=vn_av_snapshot(&c,&player,&f,21,100,&length);
        if(mode==0) {
            char out[8]={0};
            if(fd<0 || length!=7 || read(fd,out,7)!=7 || strcmp(out,sample) ||
                calls_open!=1 || calls_size!=1 || calls_read!=3 || calls_close!=1) return 10;
            close(fd);
        } else {
            if(fd>=0) {close(fd); return 20+mode;}
            if(calls_open!=(mode==9?0:1) || calls_close!=(mode==6||mode==9?0:1)) return 30+mode;
            if((mode==2 && calls_read!=1) || (mode==7 && (calls_size||calls_read))) return 50+mode;
        }
    }
    return 0;
}
'''
        with tempfile.TemporaryDirectory() as d:
            src, exe = Path(d)/'snapshot.c', Path(d)/'snapshot'
            src.write_text(harness+funcs+main)
            subprocess.run(['cc','-D_GNU_SOURCE','-Wall','-Wextra','-Werror',str(src),
                            '-ldl','-pthread','-o',str(exe)],check=True)
            subprocess.run([exe],check=True,capture_output=True,timeout=3)


if __name__=='__main__':
    unittest.main()
