"""Host checks for the Android AvPlayer integration and sandboxed movie path."""
import importlib.util
import os
from pathlib import Path
import shutil
import subprocess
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
            build = root/'build.py'
            build.write_text('        ENVDEF.append("-DVITANATIVE_SPLIT_MODULE")\n')
            movie.apply(root)
            result = app.read_text()
            self.assertIn('#else\n/* ---- SceAvPlayer', result)
            self.assertIn('"sceAvPlayerGetVideoData", h_avplayer_video', result)
            self.assertIn('"sceAvPlayerGetVideoData", h_avplayer_frame', result)
            self.assertEqual(build.read_text().count('-lmediandk'), 1)
            self.assertEqual((root/'core/vita_native_movie_player.h').read_bytes(),
                             (ANDROID/'movie_player.h').read_bytes())
            movie.apply(root)
            self.assertEqual(app.read_text(), result)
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

if __name__=='__main__':
    unittest.main()
