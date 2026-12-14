"""Select a bundled pack only for an exact executable match with available modules."""
import hashlib
import json
from pathlib import Path
import re
import shutil
import sys


def select(nativ, bundled, output, title, game):
    sys.path.insert(0, str(nativ / 'pipeline'))
    import packconf

    if not re.fullmatch(r'PCS[A-I][0-9]{5}', title):
        raise ValueError("Invalid release ID")
    catalog = Path(__file__).with_name("regional-editions.json")
    family = set()
    if catalog.is_file():
        for ids in json.loads(catalog.read_text(encoding="utf-8")).values():
            if title in ids:
                family.update(ids)
                break
    hashes = {}
    candidates = []
    for path in sorted(bundled.glob('*/pack.toml')):
        settings, versions, _ = packconf.read(path)
        owner = path.parent.name
        rank = 0 if owner == title else 1 if title in settings.get('OTHER_TITLES', '').split() else 2
        if rank == 2 and owner not in family:
            continue
        candidates.append((rank, path, versions))
    for rank, path, versions in sorted(candidates):
        for version, spec in versions.items():
            config = packconf.load(path, version)
            if config.get('BASE') != 'game' or config.get('LOAD_MODULES'):
                continue
            elf = config['ELF']
            # Newly associated editions must match the main executable itself.
            # Secondary ELF identity alone cannot establish launcher compatibility.
            if rank == 2 and elf != 'eboot.bin.elf':
                continue
            if not re.fullmatch(r'[a-zA-Z0-9_.-]+[.]elf', elf):
                continue
            main = game / 'elf' / elf
            if not main.is_file():
                continue
            if elf not in hashes:
                digest = hashlib.sha256()
                with main.open('rb') as source:
                    for chunk in iter(lambda: source.read(1024 * 1024), b''):
                        digest.update(chunk)
                hashes[elf] = digest.hexdigest()
            if hashes[elf] != spec['sha256']:
                continue
            modules = config.get('MODULES', '').split()
            if not modules or any(not (game / 'elf' / (name + '.suprx.elf')).is_file() for name in modules):
                continue
            folder = output / path.parent.name
            folder.mkdir(parents=True, exist_ok=True)
            if rank == 2:
                # pack_for looks up OTHER_TITLES in the staged pack. Preserve
                # the installed identity, version tables and original pack name.
                data = path.read_text(encoding='utf-8')
                if re.search(r'(?m)^\s*OTHER_TITLES\s*=', data):
                    data, changed = re.subn(r'(?m)^([ \t]*OTHER_TITLES\s*=\s*["\x27])',
                                            lambda m: m[1] + title + ' ', data, count=1)
                    if not changed:
                        continue
                else:
                    data = f'OTHER_TITLES = "{title}"\n' + data
                (folder / 'pack.toml').write_text(data, encoding='utf-8')
                (game / 'regional-profile').write_text(path.parent.name, encoding='ascii')
            else:
                shutil.copyfile(path, folder / 'pack.toml')
            (game / 'version').write_text(version + '\n', encoding='utf-8')
            (game / 'matched-profile').write_text(path.parent.name, encoding='ascii')
            print(f'Using bundled profile {path.parent.name} {version} for {title}')
            return
    if candidates:
        print(f'No compatible executable and module match for {title}. Using generic generation.')


if __name__ == '__main__':
    _, nativ, bundled, output, title, game = sys.argv
    select(Path(nativ), Path(bundled), Path(output), title, Path(game))
