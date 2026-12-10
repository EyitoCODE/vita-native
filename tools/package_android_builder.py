"""Package local ARM64 tools for the Android on-device developer APK."""

import argparse
from pathlib import Path
import shutil
import zipfile


def package(output, zig, runner, python, capstone, nativ, packs, kit, titles=None, firmware_crypto=None,
            game_license=False):
    """Package tool inputs and write APK markers for the capabilities they provide."""
    if game_license and not firmware_crypto:
        raise ValueError('--game-license requires --firmware-crypto')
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
        pack_files = [packs / title / 'pack.toml' for title in titles] if titles else sorted(packs.glob('*/pack.toml'))
        if not pack_files:
            raise FileNotFoundError(f'No pack.toml files found under {packs}')
        for pack_file in pack_files:
            title_id = pack_file.parent.name
            copy(pack_file, f'packs/{title_id}/pack.toml')
        copy(kit, 'kit')
        for name in ('generate_guest.sh', 'guest_module.c', 'guest_module.h', 'guest_module.map',
                     'experimental_launch.py', 'prepare_game.py', 'prepare_game.sh'):
            copy(android / name, name)
        for name in ('__init__.py', 'sfo.py'):
            copy(nativ / 'decrypt/vitadecrypt' / name, 'nativ/decrypt/vitadecrypt/' + name)
        if firmware_crypto:
            copy(firmware_crypto / 'Crypto', 'bindings/Crypto')
            copy(firmware_crypto / 'pycryptodome-license.txt', 'pycryptodome-license.txt')
            for name in ('pup.py', 'fat16.py', 'keys.py', 'sce_self.py'):
                copy(nativ / 'decrypt/vitadecrypt' / name, 'nativ/decrypt/vitadecrypt/' + name)
            copy(android / 'extract_firmware.sh', 'extract_firmware.sh')
        if game_license:
            copy(nativ / 'decrypt/vitadecrypt/rif.py', 'nativ/decrypt/vitadecrypt/rif.py')
    marker = output / 'firmware-pup.txt'
    (output / 'game-license.txt').unlink(missing_ok=True)
    if firmware_crypto:
        marker.write_text('3.74\n', encoding='ascii')
    elif marker.exists():
        marker.unlink()
    if game_license:
        (output / 'game-license.txt').write_text('1\n', encoding='ascii')
    (output / 'experimental-builder.txt').write_text('1\n', encoding='ascii')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('output', 'zig', 'runner', 'python', 'capstone', 'nativ', 'packs', 'kit'):
        parser.add_argument(name, type=Path)
    parser.add_argument('--titles', nargs='+', help='Optional list of title IDs whose pack.toml should be bundled')
    parser.add_argument('--firmware-crypto', type=Path, help='Android PyCryptodome subset for official PUP preparation')
    parser.add_argument('--game-license', action='store_true', help='Include game license support for private development')
    package(**vars(parser.parse_args()))
