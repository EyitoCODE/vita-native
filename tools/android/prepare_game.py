"""Prepare private build inputs with the title's own local license, when needed."""

import argparse
from pathlib import Path
import struct


def prepare(app0, title, license_file):
    from vitadecrypt.rif import licence_bytes, parse_rif
    from vitadecrypt.sce_self import SelfFormatError, decrypt_self

    if (app0 / 'sce_pfs').exists():
        raise ValueError('Choose a folder with decrypted game data. This folder still uses PFS encryption.')
    license_path = license_file if license_file.is_file() else app0 / 'sce_sys/package/work.bin'
    key = None
    if license_path.is_file():
        with license_path.open('rb') as source:
            data = source.read(8193)
        if len(data) > 8192:
            raise ValueError('The selected game license is too large.')
        info = parse_rif(licence_bytes(data))
        if info.title_id != title:
            raise ValueError('The selected license belongs to a different game.')
        key = info.klicensee

    main = app0 / 'eboot.bin'
    paths = [main, *sorted((app0 / 'sce_module').glob('*.suprx'))]
    for path in paths:
        sidecar = path.with_name(path.name + '.elf')
        if sidecar.is_file():
            continue
        with path.open('rb') as source:
            header = source.read(32)
        if header.startswith(b'\x7fELF'):
            if path == main:
                sidecar.hardlink_to(path)
            continue
        if not header.startswith(b'SCE\0'):
            if path == main:
                raise ValueError('The game folder has no recognized Vita executable.')
            continue
        limit = 128 * 1024 * 1024
        if len(header) != 32 or path.stat().st_size > limit or struct.unpack_from('<Q', header, 24)[0] > limit:
            if path == main:
                raise ValueError('The Vita executable header has an invalid size.')
            continue
        try:
            sidecar.write_bytes(decrypt_self(path.read_bytes(), key))
        except SelfFormatError as error:
            if path == main:
                if key is None:
                    raise ValueError('Select this game’s original .rif or work.bin, or supply eboot.bin.elf.') from None
                raise ValueError('The game executable did not match the selected license.') from error
            print(f'{path.name}: this module could not be prepared')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('app0', type=Path)
    parser.add_argument('title')
    parser.add_argument('license_file', type=Path)
    try:
        prepare(**vars(parser.parse_args()))
    except (OSError, ValueError) as error:
        parser.exit(1, f'{error}\n')
