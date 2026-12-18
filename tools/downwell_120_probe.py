"""Offline Downwell US 1.00 room-step probe. NOT a normal-speed 120 FPS patch."""
import argparse
import hashlib
from pathlib import Path
import struct

STOCK = "dabde2a5b4a8cf46ec5e00f3ce89aed3d29b79c654161cb3ad0679c12f190eee"


def probe(data: bytes) -> bytes:
    if hashlib.sha256(data).hexdigest() != STOCK:
        raise ValueError("Expected the exact stock US 1.00 game.win tested on RP6.")
    u32 = lambda offset: struct.unpack_from("<I", data, offset)[0]
    if data[:4] != b"FORM" or u32(4) != len(data) - 8 or data[570480:570484] != b"ROOM" or u32(570488) != 5:
        raise ValueError("Unexpected GameMaker container or room table.")
    offsets = []
    for index in range(5):
        speed = u32(570492 + 4 * index) + 16
        if not 570512 <= speed <= 592788 - 4 or u32(speed) != 60 or speed in offsets:
            raise ValueError("Unexpected room speed field.")
        offsets.append(speed)
    output = bytearray(data)
    for speed in offsets:
        struct.pack_into("<I", output, speed, 120)
    return bytes(output)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("original", type=Path)
    parser.add_argument("new_file", type=Path, help="New scratch output only; never overwrites a file")
    args = parser.parse_args()
    if args.original.stat().st_size != 38_084_461:
        parser.error("Game data size does not match the tested revision.")
    try:
        output = probe(args.original.read_bytes())
        with args.new_file.open("xb") as file:
            file.write(output)
    except (OSError, ValueError) as error:
        parser.error(str(error))
