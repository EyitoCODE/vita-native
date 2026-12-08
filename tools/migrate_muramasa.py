"""Copy standalone Muramasa saves and runtime settings into an unused hosted debug build."""

import argparse
from pathlib import Path
import shlex
import subprocess
import tarfile
import tempfile
import uuid


APP = 'dev.vitanative.library'
LEGACY = '/sdcard/Android/data/local.nativ.pcse00240/files'
DESTINATION = 'files/games/PCSE00240'


def migrate(adb, backup):
    def call(*args, **kwargs):
        kwargs.setdefault('check', True)
        return subprocess.run([*adb, *args], **kwargs)

    def hosted(command, **kwargs):
        return call('shell', '-T', shlex.join(('run-as', APP, 'sh', '-c', command)), **kwargs)

    # Require the hosted activity and an unused target before creating a backup or copying anything.
    package = call('shell', 'pm', 'path', APP, capture_output=True, text=True).stdout.strip()
    if not package.startswith('package:') or '\n' in package:
        raise ValueError('Install the single-APK hosted Muramasa debug build first')
    data = call('shell', shlex.join(('unzip', '-p', package.removeprefix('package:'), 'assets/nativ/data.txt')),
                check=False, capture_output=True, text=True)
    if data.returncode != 0 or not data.stdout.startswith('mode apart\n'):
        raise ValueError('Install the hosted Muramasa debug APK first')
    hosted(f'test ! -e {DESTINATION}')
    backup.mkdir(parents=True, exist_ok=False)
    (backup / 'fs').mkdir()
    call('pull', f'{LEGACY}/fs/savedata0', str(backup / 'fs' / 'savedata0'))
    if call('shell', 'test', '-f', f'{LEGACY}/settings.ini', check=False).returncode == 0:
        call('pull', f'{LEGACY}/settings.ini', str(backup / 'settings.ini'))

    stage = f'files/games/.muramasa-{uuid.uuid4().hex}'
    with tempfile.TemporaryFile() as packed:
        with tarfile.open(fileobj=packed, mode='w') as archive:
            for item in sorted(backup.iterdir()):
                archive.add(item, arcname=item.name)
        packed.seek(0)
        hosted(f'mkdir -p files/games && mkdir {stage} && tar -xf - -C {stage} && '
               f'test -d {stage}/fs/savedata0 && test ! -e {DESTINATION} && mv {stage} {DESTINATION}',
               stdin=packed)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--adb', default='adb')
    parser.add_argument('--serial')
    parser.add_argument('--backup', required=True, type=Path, help='New local directory for the original files')
    args = parser.parse_args()
    try:
        migrate([args.adb, *(['-s', args.serial] if args.serial else [])], args.backup)
    except (OSError, subprocess.CalledProcessError, ValueError) as error:
        parser.exit(1, f'Migration stopped: {error}\n')
    print(f'Copied Muramasa saves. Backup: {args.backup.resolve()}')
