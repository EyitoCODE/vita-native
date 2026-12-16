"""Named, opt-in patch packs for Vita Native's offline build tools."""
from dataclasses import dataclass
import json
from pathlib import Path

from tools import game_patch as patch, patch_bundle as bundle, patch_catalog as catalog, patch_stack

MAX_ENTRIES = 16
MAX_PACKS = 8
MAX_PACK = 4 * 1024 * 1024


@dataclass(frozen=True)
class Entry:
    name: str
    payload: dict
    target: dict

    @property
    def id(self):
        return self.payload["id"]

    @property
    def key(self):
        return tuple(self.target[k] for k in ("title_id", "version", "app_version")) + (
            self.payload["source_sha256"],)


def _entries(name, data):
    catalog.require(catalog.label(name), "Enter a plain-text pack name.")
    catalog.require(catalog.array(data, MAX_ENTRIES), "A pack must contain 1–16 patch entries.")
    result, seen, key = [], set(), None
    for item in data:
        catalog.exact(item, "name patch", "Invalid pack entry")
        catalog.require(catalog.label(item["name"]), "Invalid patch entry name")
        payload, _, target = bundle.decode_bundle(item["patch"])
        entry = Entry(item["name"], payload, target)
        if key is None:
            key = entry.key
        catalog.require(entry.key == key, "All entries in a pack must target the same executable and build.")
        catalog.require(entry.id not in seen, "Patch IDs must be unique inside a pack.")
        seen.add(entry.id)
        result.append(entry)
    return result


def make_pack(name, items):
    catalog.require(1 <= len(items) <= MAX_ENTRIES, "A pack must contain 1–16 patch entries.")
    records = []
    for label, path in items:
        catalog.require(path.suffix.lower() == ".vnpatch", "Pack entries must be .vnpatch files.")
        data = patch.read_bounded(path, bundle.MAX_BUNDLE)
        records.append({"name": label, "patch": json.loads(data.decode("utf-8"), object_pairs_hook=patch.fields)})
    _entries(name, records)
    return (json.dumps({"pack": 1, "name": name, "entries": records}, indent=2,
                       ensure_ascii=False) + "\n").encode("utf-8")


def load_pack(path):
    if path.suffix.lower() == ".vnpatch":
        payload, _, target = bundle.read_patch(path)
        return ("Single patch", [Entry(payload["id"], payload, target)])
    catalog.require(path.suffix.lower() == ".vnpack", "Select a .vnpack or .vnpatch file.")
    raw = patch.read_bounded(path, MAX_PACK)
    data = json.loads(raw.decode("utf-8"), object_pairs_hook=patch.fields)
    catalog.exact(data, "pack name entries", "Invalid patch pack")
    catalog.require(type(data["pack"]) is int and data["pack"] == 1, "Unsupported patch pack version")
    return data["name"], _entries(data["name"], data["entries"])


def selections(paths):
    catalog.require(1 <= len(paths) <= MAX_PACKS, "Load between 1 and 8 patch packs.")
    choices = {}
    for index, path in enumerate(paths, 1):
        source, entries = load_pack(path)
        for entry in entries:
            choices[f"{index}:{entry.id}"] = (source, entry)
    return choices


def apply_selection(original, chosen):
    catalog.require(bool(chosen), "No cheats selected. Use the unmodified original for a stock build.")
    stock = patch.read_elf(original)
    key = chosen[0].key
    catalog.require(all(c.key == key for c in chosen), "Enabled entries must target the same title and exact build.")
    return patch_stack.compose(stock, [c.payload for c in chosen])


def write_selection(original, output, chosen):
    result = apply_selection(original, chosen)
    with output.open("xb") as target:
        target.write(result)
    return patch.digest(result)


def add_commands(commands):
    new = commands.add_parser("pack", help="Package multiple named .vnpatch files as one .vnpack.")
    new.add_argument("--name", required=True)
    new.add_argument("--entry", nargs=2, action="append", required=True, metavar=("NAME", "VNPATCH"))
    new.add_argument("output", type=Path)
    select = commands.add_parser("select", help="List or apply explicitly enabled cheats across packs.")
    select.add_argument("--pack", action="append", type=Path, required=True)
    select.add_argument("--enable", action="append", default=[], metavar="PACK_NUMBER:PATCH_ID")
    select.add_argument("--original", type=Path)
    select.add_argument("--output", type=Path)


def dispatch(args):
    if args.command == "pack":
        catalog.require(args.output.suffix.lower() == ".vnpack", "Choose a new output ending in .vnpack.")
        raw = make_pack(args.name, [(n, Path(p)) for n, p in args.entry])
        with args.output.open("xb") as dest:
            dest.write(raw)
        print("Wrote patch pack only. Nothing was enabled or uploaded.")
    else:
        choices = selections(args.pack)
        if not args.enable and args.original is None and args.output is None:
            for key, (name, entry) in choices.items():
                print(f"{key}  {name} / {entry.name} / {entry.target['title_id']}")
            return
        catalog.require(args.original is not None and args.output is not None,
                        "Provide both --original and --output to apply the selected entries.")
        catalog.require(len(set(args.enable)) == len(args.enable) and all(k in choices for k in args.enable),
                        "Enable only listed entries, once each.")
        checksum = write_selection(args.original, args.output, [choices[k][1] for k in args.enable])
        print("Wrote a new local copy. Output SHA-256:", checksum)
