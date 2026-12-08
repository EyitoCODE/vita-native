"""Package local ARM64 tools for the Android Muramasa developer APK."""

import argparse
from pathlib import Path
import shutil
import zipfile


def package(output, zig, runner, python, capstone, nativ, packs, kit):
    output.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(zig / 'zig', output / 'libvita_zig.so')
    shutil.copyfile(runner, output / 'libvita_python.so')
    android = Path(__file__).with_name('android')
    with zipfile.ZipFile(output / 'builder.zip', 'w', zipfile.ZIP_DEFLATED, compresslevel=3) as archive:
        def copy(source, target):
            if source.is_file():
                archive.write(source, target)
                return
            if not source.is_dir():
                raise FileNotFoundError(source)
            for item in sorted(source.rglob('*')):
                relative = item.relative_to(source)
                if item.is_file() and '__pycache__' not in relative.parts and item.suffix not in ('.pyc', '.pyo'):
                    archive.write(item, target + '/' + relative.as_posix())

        copy(zig / 'lib', 'zig-lib')
        copy(python / 'lib', 'python/lib')
        copy(capstone, 'bindings/capstone')
        for name in ('pipeline', 'recompiler', 'decrypt/nidmap.tsv'):
            copy(nativ / name, 'nativ/' + name)
        copy(packs / 'PCSE00240/pack.toml', 'packs/PCSE00240/pack.toml')
        copy(kit, 'kit')
        for name in ('generate_guest.sh', 'compile_guest.sh', 'guest_module.c', 'guest_module.h', 'guest_module.map'):
            copy(android / name, name)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('output', 'zig', 'runner', 'python', 'capstone', 'nativ', 'packs', 'kit'):
        parser.add_argument(name, type=Path)
    package(**vars(parser.parse_args()))
