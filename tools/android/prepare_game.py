"""Prepare game inputs on the device using the title's own local license."""

import argparse
import os
from pathlib import Path
import struct
import shutil
import tempfile


def checked_path(root, name):
    if not name or '\\' in name or '\x00' in name or any(
            part in ('', '.', '..') for part in name.split('/')):
        raise ValueError('Invalid game file path.')
    dest = root / name
    if not dest.resolve().is_relative_to(root.resolve()):
        raise ValueError('Game file outside the staging folder.')
    return dest


def unpack(app0, title, archive, limit, kind_expected='app'):
    # Upstream extract_pkg reads the entire package into RAM. Reuse the
    # upstream format reader but keep the Android working set bounded.
    from vitadecrypt import pkg
    size = archive.stat().st_size
    with archive.open('rb') as source:
        def read(offset, length):
            if offset < 0 or length > 4 * 1024**2 or offset + length > size:
                raise ValueError('Invalid package offsets.')
            source.seek(offset)
            data = source.read(length)
            if len(data) != length:
                raise ValueError('Incomplete package.')
            return data

        info, (key, iv, base, table, count) = pkg._head(read, size)
        if info.kind != kind_expected or info.title_id != title:
            raise ValueError(f'Choose the matching {kind_expected} package for {title}.')
        if count > 500000:
            raise ValueError('Too many files in the package.')

        def decode(offset, length):
            skip = offset % 16
            return pkg._ctr_decrypt(key, iv, offset // 16,
                                    read(base + offset - skip, length + skip))[skip:]

        def entries():
            # Decode a bounded page before seeking away to individual files.
            record = pkg._ENTRY
            for first in range(0, count, 2048):
                length = min(2048, count - first) * record.size
                yield from record.iter_unpack(decode(table + first * record.size, length))

        for start, length, offset, remaining, kind, _ in entries():
            if length > 4096:
                raise ValueError('Invalid package file name.')
            name = decode(start, length).decode('utf-8').rstrip('/')
            dest = checked_path(app0, name)
            if (kind & 255) in pkg.ENTRY_TYPE_DIR:
                dest.mkdir(parents=True, exist_ok=True)
                continue
            limit -= remaining
            if limit < 0 or base + offset + remaining > size:
                raise ValueError('Package exceeds available space or is incomplete.')
            dest.parent.mkdir(parents=True, exist_ok=True)
            with dest.open('xb') as output:
                while remaining:
                    chunk = min(1024**2, remaining)
                    output.write(decode(offset, chunk))
                    offset += chunk
                    remaining -= chunk
    from vitadecrypt.sfo import read_sfo_file
    if read_sfo_file(str(app0 / 'sce_sys/param.sfo')).get('TITLE_ID') != title:
        raise ValueError('Package metadata does not match the selected game.')


def prepare_pfs(app0, key):
    from vitadecrypt import pfs
    if key is None:
        raise ValueError('Select the matching base-game .rif or work.bin to open PFS data.')
    # Only operate on the disposable game stage. Keep temporary output
    # inside it so Android also cleans it up on cancellation.
    try:
        _, files, dirs = pfs.parse_files_db((app0 / 'sce_pfs/files.db').read_bytes(), key)
        with tempfile.TemporaryDirectory(dir=app0) as temp:
            output = Path(temp)
            for entry in files + dirs:
                checked_path(output, entry.path)
                checked_path(app0, entry.path)
                if entry.path.split('/')[0] in ('sce_pfs', output.name):
                    raise ValueError('Reserved PFS path.')
            if sum(entry.size for entry in files) > shutil.disk_usage(app0).free:
                raise OSError('Free more space for the decrypted game copy.')
            pfs.decrypt_pfs_tree(str(app0), key, temp)
            for entry in dirs:
                (app0 / entry.path).mkdir(parents=True, exist_ok=True)
            for entry in files:
                dest = app0 / entry.path
                dest.parent.mkdir(parents=True, exist_ok=True)
                (output / entry.path).replace(dest)
        shutil.rmtree(app0 / 'sce_pfs')
    except (ValueError, struct.error, KeyError) as exc:
        raise ValueError('Cannot open PFS data. Check the base-game license and game files.') from exc


def overlay_update(app0, title, archive, base, key):
    from vitadecrypt.sfo import read_sfo_file
    def version(sfo):
        parts = str(sfo.get('APP_VER', '')).split('.')
        if len(parts) != 2 or not all(part.isdigit() for part in parts):
            raise ValueError('Missing game version. Choose a complete base game and update.')
        return tuple(map(int, parts))

    with tempfile.TemporaryDirectory(dir=app0, prefix='.patch-') as temp:
        stage = Path(temp)
        unpack(stage, title, archive, min(8 * 1024**3, shutil.disk_usage(stage).free), 'patch')
        if (stage / 'sce_pfs').exists():
            prepare_pfs(stage, key)
        patch = read_sfo_file(str(stage / 'sce_sys/param.sfo'))
        if (patch.get('CATEGORY') != 'gp' or patch.get('TITLE_ID') != title
                or not base.get('CONTENT_ID') or patch.get('CONTENT_ID') != base['CONTENT_ID']):
            raise ValueError('Update does not match this base game and region.')
        if version(patch) <= version(base):
            raise ValueError('Choose a newer update package.')
        for item in stage.rglob('*'):
            if not item.is_file():
                continue
            rel = item.relative_to(stage)
            if rel.parts[0].casefold() == stage.name.casefold():
                raise ValueError('Invalid update destination.')
            if rel.parts[:2] == ('sce_sys', 'package') or item.name == 'work.bin' or item.suffix == '.rif':
                continue
            dest = checked_path(app0, rel.as_posix())
            dest.parent.mkdir(parents=True, exist_ok=True)
            if dest.suffix in ('.bin', '.self', '.suprx'):
                dest.with_name(dest.name + '.elf').unlink(missing_ok=True)
            item.replace(dest)
        print('Applied game update ' + patch['APP_VER'])


def game_executables(app0):
    """Collect supported module extensions without leaving the private copied tree."""
    main = app0 / 'eboot.bin'
    paths = [main]
    scanned = 0

    def fail(error):
        raise error

    for folder, dirs, files in os.walk(app0, followlinks=False, onerror=fail):
        directory = Path(folder)
        scanned += len(dirs) + len(files)
        if scanned > 200000:
            raise ValueError('The game contains too many files to verify its executable modules.')
        dirs[:] = sorted(name for name in dirs if not (directory / name).is_symlink())
        for name in sorted(files):
            path = directory / name
            if path != main and path.suffix.lower() in ('.suprx', '.self') and not path.is_symlink():
                if len(paths) >= 512:
                    raise ValueError('The game contains too many executable modules.')
                paths.append(path)
    return paths


def prepare(app0, title, license_file, addon=False, update=None):
    from vitadecrypt.rif import licence_bytes, parse_rif
    from vitadecrypt.sce_self import SelfFormatError, decrypt_self

    from vitadecrypt.sfo import read_sfo_file
    metadata = read_sfo_file(str(app0 / 'sce_sys/param.sfo'))
    if metadata.get('TITLE_ID') != title:
        raise ValueError('The copied game files belong to a different title.')
    content = metadata.get('CONTENT_ID')
    if addon and (metadata.get('CATEGORY') != 'ac' or not content):
        raise ValueError('Missing add-on identity.')
    candidates = [license_file, app0 / 'sce_sys/package/work.bin', app0 / 'work.bin']
    if isinstance(content, str) and content and '/' not in content and '\\' not in content:
        candidates.extend([app0 / (content + '.rif'), app0 / 'sce_sys/package' / (content + '.rif')])
    license_path = next((path for path in candidates if path.is_file()), license_file)
    key = None
    if license_path.is_file():
        with license_path.open('rb') as source:
            data = source.read(8193)
        if len(data) > 8192:
            raise ValueError('The selected game license is too large.')
        try:
            info = parse_rif(licence_bytes(data))
        except (ValueError, struct.error):
            raise ValueError('Choose a valid base-game .rif or work.bin.') from None
        if info.title_id != title:
            raise ValueError('The selected license belongs to a different game.')
        if content and content != info.content_id:
            raise ValueError('Select the matching add-on license.' if addon else
                             'Select the base-game license for this edition, not a DLC license.')
        key = info.klicensee

    if (app0 / 'sce_pfs').exists():
        prepare_pfs(app0, key)
    if update:
        overlay_update(app0, title, update, metadata, key)
    # Never retain local license inputs in the installed game copy.
    for candidate in candidates:
        candidate.unlink(missing_ok=True)

    if addon:
        return
    main = app0 / 'eboot.bin'
    for path in game_executables(app0):
        sidecar = path.with_name(path.name + '.elf')
        if path.is_symlink() or sidecar.is_symlink():
            raise ValueError('The copied game contains an unsafe executable path.')
        if sidecar.is_file():
            continue
        with path.open('rb') as source:
            header = source.read(32)
        if header.startswith(b'\x7fELF'):
            if path != main:
                shutil.copyfile(path, sidecar)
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
    parser.add_argument('package_limit', type=int, nargs='?')
    parser.add_argument('--addon', action='store_true')
    parser.add_argument('--update', type=Path)
    args = parser.parse_args()
    try:
        if args.package_limit is not None:
            unpack(args.app0, args.title, args.license_file, args.package_limit)
        else:
            prepare(args.app0, args.title, args.license_file, args.addon, args.update)
    except (OSError, ValueError, struct.error) as error:
        parser.exit(1, f'{error}\n')
