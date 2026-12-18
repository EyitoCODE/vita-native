"""Optional offline patch composition; never mutates the input executable."""
from tools import game_patch as patch
from tools.patch_catalog import payload_edits


def compose(original, payloads):
    if not 1 <= len(payloads) <= 32:
        raise ValueError("Choose between 1 and 32 patches.")
    pending = []
    ids = set()
    for payload in payloads:
        patch.verify(payload, original)
        name = payload["id"]
        if name in ids:
            raise ValueError(f"Patch {name} was selected twice.")
        ids.add(name)
        pending.extend((start, end, after, name) for start, end, after in payload_edits(payload))
    pending.sort(key=lambda item: item[0])
    for a, b in zip(pending, pending[1:]):
        if a[1] > b[0]:
            raise ValueError(f"Patch conflict: {a[3]} and {b[3]} overlap at 0x{b[0]:x}.")
    result = bytearray(original)
    for start, end, after, _ in pending:
        result[start:end] = after
    patch.arm_elf(result)
    return result
