"""Write the Project Nativ launch arguments for an experimental guest."""

import argparse
from pathlib import Path


def write(nativ, title, destination):
    import sys
    sys.path.insert(0, str(nativ / 'pipeline'))
    from apk import launch_text
    from vitarecomp import Game

    game = Game(title, 'run')
    out = Path(game.OUT)
    images = [f'{game.BASE}.img', *(f'{name}.img' for name in game.ALL)]
    if any(not (out / name).is_file() for name in images) or images[0] != 'game.img':
        raise ValueError('The generated runtime images are incomplete.')
    # The hosted game expands these paths against the installed title's module directory.
    env = [
        ('RECOMP_TITLE', title), ('RECOMP_GAME_VERSION', game.VERSION),
        ('RECOMP_LOG', '0'), ('RECOMP_MODULES', ','.join(f'$FILES/{name}.img' for name in game.MODS)),
    ]
    if game.LMODS:
        env.append(('RECOMP_LOAD_MODULES', ';'.join(f'{game.LPATH[name]}=$FILES/{name}.img' for name in game.LMODS)))
    destination.write_text(launch_text(['$FILES/game.img', game.entry(), '100000000000'], env), encoding='utf-8')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('nativ', type=Path)
    parser.add_argument('title')
    parser.add_argument('destination', type=Path)
    write(**vars(parser.parse_args()))
