"""Stage a private Muramasa US 1.00 export for the original hosted build path."""

from pathlib import PurePosixPath
import re
import shutil
import subprocess
import zipfile

from hosted_android import BUILDER_MARKERS, LIBS


TITLE = "PCSE00240"
LABEL = "Muramasa Rebirth"
GUEST_LIB = "libvitanative_muramasa.so"


def stage_export(export, aapt, staging, split=None, builder=None):
    manifest = subprocess.check_output([str(aapt), 'dump', 'xmltree', str(export), '--file',
                                        'AndroidManifest.xml'], text=True, encoding='utf-8')
    for marker in ('package="local.nativ.pcse00240"', 'versionName(0x0101021c)="1.00"',
                   'dev.vitanative.graphics.v1', 'dev.vitanative.runtime.v2', 'dev.vitanative.settings.v3'):
        if marker not in manifest:
            raise ValueError(f'Expected an integrated Muramasa US 1.00 export ({marker})')
    match = re.search(r'="dev\.vitanative\.features"[^\n]*\n[^\n]*:value\([^\n]*?="([\w,]+)"', manifest)
    if not match:
        raise ValueError('The Muramasa export has no runtime capability metadata')

    assets = staging / 'host-assets'
    native = staging / 'arm64'
    native.mkdir()
    with zipfile.ZipFile(export) as archive:
        data = archive.read('assets/nativ/data.txt').decode('utf-8')
        required = ('data.txt', 'stamp.txt', 'launch.txt', 'game.img')
        if not data.startswith('mode apart\n') or any('assets/nativ/' + name not in archive.namelist()
                                                       for name in required):
            raise ValueError('Export Muramasa with --abi arm64 --data apart')
        for item in archive.infolist():
            path = PurePosixPath(item.filename)
            if len(path.parts) == 3 and path.parts[:2] in (('assets', 'nativ'), ('assets', 'licenses')):
                if not item.is_dir() and re.fullmatch(r'[\w.-]+', path.name) and path.name not in (
                        '.', '..', 'runtime-options.json'):
                    if builder and path.parts[1] == 'nativ' and path.suffix == '.img':
                        continue
                    target = assets / path.parts[1] / path.name
                    target.parent.mkdir(parents=True, exist_ok=True)
                    with archive.open(item) as source, target.open('wb') as output:
                        shutil.copyfileobj(source, output)
        for name in LIBS:
            if split and name == 'libmain.so':
                continue
            with archive.open(f'lib/arm64-v8a/{name}') as source, (native / name).open('wb') as output:
                shutil.copyfileobj(source, output)
    if split:
        for name in ('libmain.so',) if builder else ('libmain.so', GUEST_LIB):
            shutil.copyfile(split / name, native / name)
    if builder:
        for name in ('libvita_python.so', 'libvita_zig.so'):
            shutil.copyfile(builder / name, native / name)
        shutil.copyfile(builder / 'builder.zip', assets / 'builder.zip')
        for name in BUILDER_MARKERS:
            if (builder / name).is_file():
                shutil.copyfile(builder / name, assets / name)
    return assets, native, match.group(1)
