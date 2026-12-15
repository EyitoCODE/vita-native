"""Write the Project Nativ launch arguments for an experimental guest."""

import argparse
import re
from pathlib import Path


def write(nativ, title, destination):
    import sys
    sys.path.insert(0, str(nativ / 'pipeline'))
    from apk import launch_text
    from vitarecomp import Game

    game = Game(title, 'run')
    release_version = game.VERSION
    if (Path(game.W) / 'regional-profile').is_file():
        # Pack version selects code-generation settings. The runtime must see
        # the installed edition's own update version, even for identical code.
        sys.path.insert(0, str(nativ / 'decrypt'))
        from vitadecrypt.sfo import read_sfo_file
        metadata = read_sfo_file(str(Path(game.W) / 'app0/sce_sys/param.sfo'))
        if metadata.get('TITLE_ID') != title:
            raise ValueError('Regional profile does not match installed title ID')
        installed = str(metadata.get('APP_VER', ''))
        if re.fullmatch(r'[0-9]{1,4}\.[0-9]{1,2}', installed):
            release_version = installed
    out = Path(game.OUT)
    images = [f'{game.BASE}.img', *(f'{name}.img' for name in game.ALL)]
    if any(not (out / name).is_file() for name in images) or images[0] != 'game.img':
        raise ValueError('The generated runtime images are incomplete.')
    # The hosted game expands these paths against the installed title's module directory.
    env = [
        ('RECOMP_TITLE', title), ('RECOMP_GAME_VERSION', release_version),
        ('RECOMP_LOG', '0'), ('RECOMP_MODULES', ','.join(f'$FILES/{name}.img' for name in game.MODS)),
    ]
    if (Path(game.W) / 'matched-profile').is_file():
        options = dict(pair.split('=', 1) for pair in game.c.get('RUN_ENV', '').split() if '=' in pair)
        for name in ('RECOMP_SRGB', 'RECOMP_MOVIE_30', 'RECOMP_NGS_REVERB', 'RECOMP_PRESENT_MODE',
                     'RECOMP_VBLANK_MULTI_SWAP', 'RECOMP_ASPECT_HOOK', 'RECOMP_HUD_DRAWS',
                     'RECOMP_GAME_OPTIONS', 'RECOMP_GPU_SPRITE_NEAREST', 'RECOMP_FETCH_BBOX_MAX'):
            if name in options:
                env.append((name, options[name]))
        # New launch profiles can prove the exact non-regional edition passed the online version check.
        # This marker is for UI visibility only; it does not enable online or alter the runtime's defaults.
        online_versions = (game.c.get('ONLINE_VERSIONS') or '').split()
        if (not (Path(game.W) / 'regional-profile').exists()
                and 'online' in options.get('RECOMP_GAME_OPTIONS', '').split(',')
                and not options.get('RECOMP_ONLINE_NEEDS') and 'RECOMP_ONLINE' not in options
                and (not online_versions or game.VERSION in online_versions)):
            env.append(('VITA_NATIVE_ONLINE_VERSION_CHECKED', '1'))
        # A timing hook and an explicit pack rate are both required. Never
        # offer rates flagged as accelerated or treat these as device results.
        if (not (Path(game.W) / 'regional-profile').exists() and
                ':frame_dt' in game.c.get('IHOOKS', '') and
                '60' in options.get('RECOMP_FRAME_RATES', '').split(',') and
                '60' not in options.get('RECOMP_FRAME_RATES_FAST', '').split(',') and
                title not in ('PCSA00011', 'PCSF00024')):
            env.extend([('RECOMP_FRAME_RATES', '30,60'), ('VITA_NATIVE_TRIAL_60', '1')])
    if game.LMODS:
        env.append(('RECOMP_LOAD_MODULES', ';'.join(f'{game.LPATH[name]}=$FILES/{name}.img' for name in game.LMODS)))
    destination.write_text(launch_text(['$FILES/game.img', game.entry(), '100000000000'], env), encoding='utf-8')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('nativ', type=Path)
    parser.add_argument('title')
    parser.add_argument('destination', type=Path)
    write(**vars(parser.parse_args()))
