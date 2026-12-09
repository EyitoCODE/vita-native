"""Enable a separate Android guest module in a local nativ-SP checkout."""

import argparse
from pathlib import Path
import shutil

from hosted_android import replace


def integrate(checkout):
    """Move generated guest objects into a separate module linked against libmain.so."""
    root = checkout / 'runtime'
    build = root / 'build.py'
    main = root / 'core' / 'main.c'
    sources = root / 'platform' / 'android' / 'vitanative'
    build_text = build.read_text(encoding='utf-8')
    main_text = main.read_text(encoding='utf-8')
    if 'VITANATIVE_SPLIT_DIR' not in build_text:
        build_text = replace(build_text, '    ENVDEF = [f\'-DRECOMP_BUILTIN_ENV=',
                             '''    split_dir = ENV.get("VITANATIVE_SPLIT_DIR")
    if split_dir and ANDROID != "arm64-v8a":
        die("VITANATIVE_SPLIT_DIR requires TARGET=android-arm64")
    split_sources = os.path.join(RT, "platform", "android", "vitanative")
    ENVDEF = [f'-DRECOMP_BUILTIN_ENV=''')
        build_text = replace(build_text, '    lists = EXTRA + SPIRV_CROSS + AVCODEC + CURL',
                             '''    if split_dir:
        host.append(os.path.join(split_sources, "guest_loader.c"))
        ENVDEF.append("-DVITANATIVE_SPLIT_MODULE")
    lists = EXTRA + SPIRV_CROSS + AVCODEC + CURL''')
        build_text = replace(build_text, '    # (Linux links libm/pthread explicitly;',
                             '''    if split_dir:
        directory = os.path.abspath(split_dir)
        os.makedirs(directory, exist_ok=True)
        OUT = os.path.join(directory, "libmain.so")
        guest_objs = [os.path.join(OBJ, os.path.splitext(os.path.basename(s))[0] + ".o") for s in header]
        objs = [obj for obj in objs if obj not in guest_objs]
        LIBS.append("-Wl,-soname,libmain.so")
    # (Linux links libm/pthread explicitly;''')
        build_text = replace(build_text, '    def beside(src):', '''    if split_dir:
        guest_abi = os.path.join(directory, "guest_module.o")
        subprocess.run([CC, "-c", *FLAGS, os.path.join(split_sources, "guest_module.c"),
                        "-o", guest_abi], check=True)
        guest_name = "libvitanative_muramasa.so"
        module = os.path.join(directory, guest_name)
        temporary = module + ".new"
        subprocess.run([CC, "-shared", "-Wl,--no-undefined", "-Wl,-Bsymbolic-functions",
                        "-Wl,-z,max-page-size=16384", "-Wl,-soname," + guest_name,
                        "-Wl,--version-script=" + os.path.join(split_sources, "guest_module.map"),
                        guest_abi, *guest_objs, OUT, "-lm", "-o", temporary], check=True)
        os.replace(temporary, module)
        say(f"built {module}")
    def beside(src):''')
    if 'VITANATIVE_GUEST_NAME' not in build_text:
        build_text = replace(build_text, '        guest_name = "libvitanative_muramasa.so"',
                             '''        import re
        guest_name = ENV.get("VITANATIVE_GUEST_NAME", "libvitanative_muramasa.so")
        if not re.fullmatch(r"libvitanative_[a-z0-9_]+[.]so", guest_name):
            die("VITANATIVE_GUEST_NAME must be a title-specific libvitanative_*.so basename")''')
    if 'VITANATIVE_SPLIT_MODULE' not in main_text:
        main_text = replace(main_text, 'int main(int argc, char **argv) {',
                            '''#ifdef VITANATIVE_SPLIT_MODULE
int vitanative_load_guest(void);
#endif
int main(int argc, char **argv) {''')
        main_text = replace(main_text, '\tbuiltin_env();',
                            '''#ifdef VITANATIVE_SPLIT_MODULE
    if (!vitanative_load_guest()) return 1;
#endif
\tbuiltin_env();''')
    sources.mkdir(parents=True, exist_ok=True)
    for name in ('guest_module.h', 'guest_module.c', 'guest_module.map', 'guest_loader.c'):
        shutil.copyfile(Path(__file__).with_name('android') / name, sources / name)
    build.write_text(build_text, encoding='utf-8')
    main.write_text(main_text, encoding='utf-8')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('checkout', type=Path)
    integrate(parser.parse_args().checkout)
