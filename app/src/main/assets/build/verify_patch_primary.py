"""Check the pinned generator selected the staged eboot, not a secondary executable."""
import os
from pathlib import Path
import sys


def main(nativ, generation, title):
    os.environ["ATIV_DUMP"] = str(generation / "library")
    os.environ["ATIV_PACKS"] = str(generation / "experimental-packs")
    sys.path.insert(0, str(nativ / "pipeline"))
    from vitarecomp import Game

    if Game(title, "analyze").ELF != "eboot.bin.elf":
        raise SystemExit("The generated profile selects another primary executable. This patch mix is not supported.")
    print("Verified patched eboot as the generator primary executable.")


if __name__ == "__main__":
    main(Path(sys.argv[1]), Path(sys.argv[2]), sys.argv[3])
