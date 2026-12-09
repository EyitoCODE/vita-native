"""Cross-compile the PyCryptodome modules used by Project Nativ's PUP reader."""

import argparse
from pathlib import Path
import shutil
import subprocess


def build(source, compiler, output):
    package = output / 'Crypto'
    package.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(source / 'lib/Crypto/__init__.py', package / '__init__.py')
    shutil.copyfile(source / 'LICENSE.rst', output / 'pycryptodome-license.txt')
    for name in ('Cipher', 'Random', 'Util'):
        shutil.copytree(source / 'lib/Crypto' / name, package / name, dirs_exist_ok=True)
    # Build just the native modules referenced by the optional firmware tooling.
    modules = {
        'Cipher/_raw_aes': 'AES.c', 'Cipher/_raw_ecb': 'raw_ecb.c',
        'Cipher/_raw_cbc': 'raw_cbc.c', 'Cipher/_raw_ctr': 'raw_ctr.c',
        'Util/_cpuid_c': 'cpuid.c', 'Util/_strxor': 'strxor.c',
    }
    for name, implementation in modules.items():
        subprocess.run([str(compiler), '-O2', '-fPIC', '-shared', '-DHAVE_STDINT_H',
                        '-DHAVE_POSIX_MEMALIGN', '-Wl,-z,max-page-size=16384',
                        '-I', str(source / 'src'), str(source / 'src' / implementation),
                        '-o', str(package / f'{name}.abi3.so')], check=True)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('source', 'compiler', 'output'):
        parser.add_argument(name, type=Path)
    build(**vars(parser.parse_args()))
