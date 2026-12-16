#!/usr/bin/env python3
"""Author and verify Vita Native format-1 game patches offline."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import sys

MAX_ELF = 128 * 1024 * 1024
MAX_PAYLOAD = 128 * 1024
MAX_EDIT = 64
ELF_MAGIC = b"\x7fELF\x01\x01\x01"


def digest(data):
    return hashlib.sha256(data).hexdigest()


def read_bounded(path, limit):
    if not path.is_file():
        raise ValueError("Input must be a regular local file.")
    with path.open("rb") as source:
        data = source.read(limit + 1)
    if len(data) > limit:
        raise ValueError("Input exceeds the format size limit.")
    return data


def arm_elf(data):
    if len(data) < 52 or not data.startswith(ELF_MAGIC) or data[18:20] != b"\x28\0":
        raise ValueError("Expected a decrypted 32-bit little-endian ARM ELF, not a PKG or SELF.")


def read_elf(path):
    data = read_bounded(path, MAX_ELF)
    arm_elf(data)
    return data


def valid_id(value):
    return isinstance(value, str) and re.fullmatch(r"[a-z0-9.-]{1,60}", value) is not None


def hex_digest(value):
    return isinstance(value, str) and re.fullmatch(r"[a-f0-9]{64}", value) is not None


def edit_bytes(value):
    if not isinstance(value, str) or not re.fullmatch(r"(?:[a-f0-9]{2}){1,64}", value):
        raise ValueError("Edit bytes must be 1-64 lowercase hex bytes.")
    return bytes.fromhex(value)


def fields(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError("Duplicate JSON field.")
        result[key] = value
    return result


def decode_payload(raw):
    if len(raw) > MAX_PAYLOAD:
        raise ValueError("Patch exceeds Vita Native's 128 KiB payload limit.")
    return json.loads(raw.decode("utf-8"), object_pairs_hook=fields)


def verify(payload, original):
    arm_elf(original)
    if (not isinstance(payload, dict) or set(payload) !=
            {"format", "id", "source_sha256", "output_sha256", "edits"}
            or type(payload["format"]) is not int or payload["format"] != 1
            or not valid_id(payload["id"])
            or not hex_digest(payload["source_sha256"])
            or not hex_digest(payload["output_sha256"])):
        raise ValueError("Expected a Vita Native format-1 patch with an ID and two SHA-256 hashes.")
    if digest(original) != payload["source_sha256"]:
        raise ValueError("Source hash does not match this executable. Do not reuse the offsets.")
    edits = payload["edits"]
    if not isinstance(edits, list) or not edits:
        raise ValueError("Patch must contain at least one edit.")
    out = hashlib.sha256()
    source_view = memoryview(original)
    end = 0
    for edit in edits:
        if not isinstance(edit, list) or len(edit) != 3 or type(edit[0]) is not int:
            raise ValueError("Each edit must have one integer offset and two hex strings.")
        offset, wanted, replacement = edit
        before, after = edit_bytes(wanted), edit_bytes(replacement)
        stop = offset + len(before)
        if offset < end or stop > len(original) or len(before) != len(after):
            raise ValueError("Edits must be sorted, non-overlapping, in bounds and the same length.")
        if original[offset:stop] != before:
            raise ValueError(f"Expected original bytes do not match at file offset 0x{offset:x}.")
        out.update(source_view[end:offset])
        out.update(after)
        end = stop
    out.update(source_view[end:])
    if out.hexdigest() != payload["output_sha256"]:
        raise ValueError("Patched output hash does not match.")
    return len(edits)


def compare(payload, original, candidate):
    """Compare known edit sites, without generating a patch or enabling another build."""
    total = verify(payload, original)
    arm_elf(candidate)
    if digest(candidate) == payload["source_sha256"]:
        return {"same_source": True, "matching": total, "different": 0, "out_of_bounds": 0}
    matching = different = out_of_bounds = 0
    for offset, wanted, _ in payload["edits"]:
        before = bytes.fromhex(wanted)
        stop = offset + len(before)
        if stop > len(candidate):
            out_of_bounds += 1
        elif candidate[offset:stop] == before:
            matching += 1
        else:
            different += 1
    return {"same_source": False, "matching": matching, "different": different,
            "out_of_bounds": out_of_bounds}


def differing_offsets(original, modified):
    block = 64 * 1024
    for start in range(0, len(original), block):
        before, after = original[start:start+block], modified[start:start+block]
        if before != after:
            for index, (a, b) in enumerate(zip(before, after)):
                if a != b:
                    yield start + index


def create(patch_id, original, modified):
    if not valid_id(patch_id):
        raise ValueError("ID must be 1-60 characters from a-z, 0-9, dot or hyphen.")
    arm_elf(original)
    arm_elf(modified)
    if len(original) != len(modified):
        raise ValueError("Original and edited ELFs must have the same length.")
    edits = []
    start = end = -1
    payload_size = 0

    def add_first_to_last():
        nonlocal payload_size
        item = [start, original[start:end].hex(), modified[start:end].hex()]
        payload_size += len(json.dumps(item, separators=(",", ":"))) + 1
        if payload_size > MAX_PAYLOAD:
            raise ValueError("Too many changed bytes for a format-1 patch. Start with a smaller edit.")
        edits.append(item)

    for offset in differing_offsets(original, modified):
        if offset != end or offset - start == MAX_EDIT:
            if start >= 0:
                add_first_to_last()
            start = offset
        end = offset + 1
    if start < 0:
        raise ValueError("No differences found.")
    add_first_to_last()
    payload = {"format": 1, "id": patch_id, "source_sha256": digest(original),
               "output_sha256": digest(modified), "edits": edits}
    raw = (json.dumps(payload, separators=(",", ":")) + "\n").encode("utf-8")
    verify(decode_payload(raw), original)
    return raw


def main(argv=None):
    if __package__ in (None, ""):
        sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
    from tools import patch_pack
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    fp = commands.add_parser("fingerprint", help="Print only the local executable SHA-256.")
    fp.add_argument("original", type=Path)
    author = commands.add_parser("create", help="Export a bounded JSON diff of two local ARM ELFs.")
    author.add_argument("--id", required=True)
    author.add_argument("original", type=Path)
    author.add_argument("modified", type=Path)
    author.add_argument("output", type=Path)
    check = commands.add_parser("verify", help="Check a patch without creating a modified executable.")
    check.add_argument("original", type=Path)
    check.add_argument("patch", type=Path)
    cross = commands.add_parser("compare", help="Read-only check of known edit sites against another build.")
    cross.add_argument("original", type=Path)
    cross.add_argument("patch", type=Path)
    cross.add_argument("candidate", type=Path)
    for command in ("lint", "catalog", "init"):
        sub = commands.add_parser(command)
        sub.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[1])
        if command == "catalog":
            sub.add_argument("--check", action="store_true")
        if command == "init":
            for field in ("game", "id", "contributor", "title-id", "region",
                          "version", "app-version", "source-sha256"):
                sub.add_argument("--" + field, required=True)
            sub.add_argument("--kind", required=True, choices=("fps", "fix", "offline-cheat"))
    apply = commands.add_parser("apply", help="Apply selected offline patches to a new local copy.")
    apply.add_argument("original", type=Path)
    apply.add_argument("output", type=Path)
    apply.add_argument("patches", nargs="+", type=Path)
    export = commands.add_parser("export", help="Create a portable .vnpatch file from two local ELFs.")
    export.add_argument("--id", required=True)
    export.add_argument("--region", required=True)
    export.add_argument("original", type=Path)
    export.add_argument("modified", type=Path)
    export.add_argument("output", type=Path)
    download = commands.add_parser("download", help="Get an exact catalog patch as JSON or a .vnpatch bundle.")
    download.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[1])
    download.add_argument("--game", required=True)
    download.add_argument("--id", required=True)
    download.add_argument("--source-sha256")
    download.add_argument("output", type=Path)
    for sub in (export, download):
        for field in ("title-id", "version", "app-version"):
            sub.add_argument("--" + field, required=True)
    info = commands.add_parser("inspect", help="Show target, fingerprints and edit count without game files.")
    info.add_argument("patch", type=Path)
    patch_pack.add_commands(commands)
    args = parser.parse_args(argv)
    try:
        if args.command in ("pack", "select"):
            patch_pack.dispatch(args)
            return
        if args.command in ("export", "download", "inspect", "verify", "compare", "apply"):
            if __package__ in (None, ""):
                sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
            from tools import patch_bundle
        if args.command == "inspect":
            print(json.dumps(patch_bundle.inspect(args.patch), indent=2, ensure_ascii=True))
            return
        if args.command in ("export", "download"):
            suffix = args.output.suffix.lower()
            if args.command == "export":
                if suffix != ".vnpatch":
                    raise ValueError("Choose a new output ending in .vnpatch.")
                target = patch_bundle.target_info(args.title_id, args.version, args.app_version, args.region)
                raw = create(args.id, read_elf(args.original), read_elf(args.modified))
            else:
                if suffix not in (".json", ".vnpatch"):
                    raise ValueError("Choose a new output ending in .json or .vnpatch.")
                raw, target = patch_bundle.get_download(args.root, args.game, args.id, args.title_id,
                                                       args.version, args.app_version, args.source_sha256)
            artifact = raw if suffix == ".json" else patch_bundle.make_bundle(raw, target)
            with args.output.open("xb") as output:
                output.write(artifact)
            print("Wrote patch only. Payload SHA-256:", digest(raw))
            return
        if args.command in ("lint", "catalog", "init", "apply"):
            if __package__ in (None, ""):
                sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
            from tools import patch_catalog, patch_stack
            if args.command == "init":
                folder = patch_catalog.scaffold(args.root, args.game, args.id, args.kind, args.contributor,
                                                args.title_id, args.region, args.version, args.app_version,
                                                args.source_sha256)
                print("Scaffold created at", folder)
            elif args.command == "lint":
                print(f"Validated {len(patch_catalog.read_manifests(args.root))} regional target(s).")
            elif args.command == "catalog":
                patch_catalog.catalog(args.root, check=args.check)
                print("Patch catalog and regional support table " + ("verified." if args.check else "generated."))
            else:
                if len(args.patches) > 32:
                    raise ValueError("Choose at most 32 patches.")
                payloads = [patch_bundle.read_patch(path)[0] for path in args.patches]
                out = patch_stack.compose(read_elf(args.original), payloads)
                with args.output.open("xb") as target:
                    target.write(out)
                print("Wrote a new local copy. Output SHA-256:", digest(out))
            return
        original = read_elf(args.original)
        if args.command == "fingerprint":
            print(digest(original))
        elif args.command == "create":
            raw = create(args.id, original, read_elf(args.modified))
            if args.output.name != args.id + ".json":
                raise ValueError("Choose an output file named <patch-id>.json.")
            with args.output.open("xb") as target:
                target.write(raw)
            print("Created patch. Payload SHA-256:", digest(raw))
        else:
            payload, raw, _ = patch_bundle.read_patch(args.patch)
            if args.command == "verify":
                count = verify(payload, original)
                print(f"Verified {count} edit(s). Payload SHA-256:", digest(raw))
            else:
                result = compare(payload, original, read_elf(args.candidate))
                print(f"Original-byte sites: {result['matching']} match, {result['different']} differ, "
                      f"{result['out_of_bounds']} outside the candidate.")
                if result["same_source"]:
                    print("Exact source SHA-256 match. Catalog and gameplay support still need review.")
                else:
                    print("Different source SHA-256. This patch is not approved for the candidate, "
                          "even if all original-byte sites match.")
    except (OSError, ValueError, RecursionError) as error:
        parser.exit(1, f"Patch tool: {error.strerror if isinstance(error, OSError) else error}\n")


if __name__ == "__main__":
    main()
