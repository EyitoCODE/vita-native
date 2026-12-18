"""Validate offline community patch submissions and generate the public catalog."""
import json
from pathlib import Path
import re

from tools import game_patch as patch

ROOT = Path(__file__).resolve().parents[1]
LEVELS = {"patch-verified": "Patch verified", "boots": "Boots",
          "gameplay-verified": "Gameplay verified"}
KINDS = {"fps", "fix", "offline-cheat"}


def require(ok, message):
    if not ok:
        raise ValueError(message)


def match(pattern, value):
    return isinstance(value, str) and re.fullmatch(pattern, value) is not None


def slug(value):
    return match(r"[a-z0-9]+(?:-[a-z0-9]+)*", value) and len(value) <= 60


def label(value):
    return isinstance(value, str) and 0 < len(value) <= 240 and all(
        c.isprintable() and c not in "|<>`[]!&" for c in value
    )


def load(path):
    require(not path.is_symlink(), f"{path.name}: no symlinks")
    return patch.decode_payload(patch.read_bounded(path, patch.MAX_PAYLOAD))


def exact(record, keys, context):
    require(isinstance(record, dict) and set(record) == set(keys.split()), context)


def array(value, limit=128):
    return isinstance(value, list) and 0 < len(value) <= limit


def payload_edits(payload):
    exact(payload, "format id source_sha256 output_sha256 edits", "Invalid format-1 payload")
    require(type(payload["format"]) is int and payload["format"] == 1
            and patch.valid_id(payload["id"]) and patch.hex_digest(payload["source_sha256"])
            and patch.hex_digest(payload["output_sha256"]) and array(payload["edits"], 65536),
            "Invalid format-1 payload")
    end = 0
    for edit in payload["edits"]:
        require(isinstance(edit, list) and len(edit) == 3 and type(edit[0]) is int, "Invalid edit")
        start, before, after = edit[0], patch.edit_bytes(edit[1]), patch.edit_bytes(edit[2])
        require(start >= end and start + len(before) <= patch.MAX_ELF
                and len(before) == len(after) and before != after,
                "Edits overlap, are unsorted, or have invalid size")
        end = start + len(before)
        yield start, end, after


def load_variant(folder, name):
    require(patch.valid_id(name) and name[0].isalnum() and name[-1].isalnum()
            and ".." not in name, "Invalid variant name")
    path = folder / "variants" / (name + ".json")
    value = load(path)
    if isinstance(value, dict) and "pinned" in value:
        exact(value, "pinned id source_sha256 payload_sha256", "Invalid pinned variant")
        require(name == value["id"] and patch.hex_digest(value["source_sha256"])
                and patch.hex_digest(value["payload_sha256"])
                and match(r"[a-f0-9]{40}", value["pinned"]), "Invalid pin")
        # Only the pre-existing, reviewed app payload may use a remote pin.
        require(name == "gravity-rush-us-01.01-60-r1"
                and value["pinned"] == "a5c71f9fbc7a2ad8c573f4c34379b864805d645a"
                and value["source_sha256"] == "e73b0aaa69ac389c2c51811e2d447812b38bc36d3e406f388f6fcb636aada325"
                and value["payload_sha256"] == "5d95646329373173bfa94f86464a5d09a938763d00c613a06a90dd396b635a10",
                "New submissions must include their local JSON payload")
        return value
    list(payload_edits(value))
    require(name == value["id"], "Variant filename must match its payload ID")
    return {"id": name, "source_sha256": value["source_sha256"],
            "payload_sha256": patch.digest(path.read_bytes())}


def read_manifests(root):
    rows = []
    assets = set()
    app_catalog = load(root / "app/src/main/assets/game-patches.json")
    games = root / "patches/games"
    require(games.is_dir() and not games.is_symlink(), "Missing or invalid games directory")
    manifests = []
    for game in games.iterdir():
        require(game.is_dir() and not game.is_symlink() and slug(game.name), "Unexpected entry in games")
        for folder in game.iterdir():
            require(folder.is_dir() and not folder.is_symlink() and slug(folder.name), "Unexpected entry in game folder")
            manifests.append(folder / "manifest.json")
    for file in sorted(manifests):
        folder = file.parent
        require(not any(part.is_symlink() for part in (folder, folder.parent, folder / "variants")),
                "Patch folders must not be symlinks")
        require(slug(folder.name) and slug(folder.parent.name), "Invalid patch folder slug")
        item = load(file)
        exact(item, "schema game name description kind contributors experimental targets", "Invalid manifest fields")
        require(type(item["schema"]) is int and item["schema"] == 1 and
                all(label(item[k]) for k in ("game", "name", "description")) and
                isinstance(item["kind"], str) and item["kind"] in KINDS and
                type(item["experimental"]) is bool and
                (item["kind"] != "offline-cheat" or item["experimental"]), "Invalid patch metadata")
        require(array(item["contributors"], 12) and all(match(
                r"[A-Za-z0-9](?:[A-Za-z0-9-]{0,37}[A-Za-z0-9])?", c) for c in item["contributors"]),
                "Contributor must be a GitHub username")
        require(array(item["targets"]), "Missing or excessive targets")
        report = folder / "TESTING.md"
        require(report.is_file() and not report.is_symlink()
                and 0 < report.stat().st_size <= patch.MAX_PAYLOAD, "Missing or invalid TESTING.md")
        require("DRAFT:" not in report.read_text(encoding="utf-8"), "TESTING.md is still marked DRAFT")
        seen, variants = set(), {}
        for t in item["targets"]:
            exact(t, "region title_id version app_version variant source_sha256 evidence availability",
                  "Invalid target fields")
            require(label(t["region"]) and match(r"[A-Z]{4}[0-9]{5}", t["title_id"])
                    and match(r"[0-9]{2}\.[0-9]{2}", t["version"])
                    and match(r"[0-9]{2}\.[0-9]{2}", t["app_version"])
                    and patch.hex_digest(t["source_sha256"])
                    and isinstance(t["evidence"], str) and t["evidence"] in LEVELS
                    and t["availability"] in ("review-only", "device-limited"), "Invalid target")
            key = tuple(t[k] for k in ("title_id", "version", "app_version", "source_sha256"))
            require(key not in seen, "Duplicate exact target within a patch")
            seen.add(key)
            name = t["variant"]
            if isinstance(name, str) and name not in variants:
                variants[name] = load_variant(folder, name)
            require(isinstance(name, str) and variants[name]["source_sha256"] == t["source_sha256"],
                    "Variant and target must match the exact source SHA-256")
            v = variants[name]
            if t["availability"] == "device-limited":
                active = [a for a in app_catalog if
                          (a["title"], a["version"], a["app_version"], a["source_sha256"]) == key
                          and (a["id"], a["payload_sha256"], a["commit"]) ==
                          (name, v["payload_sha256"], v.get("pinned")) and a["verified_devices"]]
                require(len(active) == 1, "Device-limited entry is not in the verified Android catalog")
                assets.add((key, name))
            rows.append({**{k: item[k] for k in ("game", "name", "kind", "description",
                         "contributors", "experimental")}, **t, "payload": v,
                         "folder": folder.relative_to(root / "patches").as_posix()})
        require({p.name for p in (folder / "variants").iterdir()} ==
                {v + ".json" for v in variants}, "Unused or unexpected files in variants directory")
        require({p.name for p in folder.iterdir()} == {"manifest.json", "variants", "TESTING.md"},
                "Patch submissions must contain only the manifest, evidence and JSON variants")
    for a in app_catalog:
        require(((a["title"], a["version"], a["app_version"], a["source_sha256"]), a["id"]) in assets,
                "An Android patch entry is missing from the support table")
    feedback_path = root / "patches/feedback.json"
    if feedback_path.exists():
        feedback = load(feedback_path)
        require(isinstance(feedback, dict), "Feedback index must map folders and payload hashes to issue numbers")
        known = {(r["folder"], r["payload"]["payload_sha256"]) for r in rows}
        for folder, versions in feedback.items():
            require(isinstance(versions, dict) and versions, "Feedback links must identify a payload revision")
            for revision, number in versions.items():
                require((folder, revision) in known and type(number) is int and 0 < number <= 2**31 - 1,
                        "Feedback links must point to a known payload revision and a valid issue number")
        for r in rows:
            number = feedback.get(r["folder"], {}).get(r["payload"]["payload_sha256"])
            if number is not None:
                r["feedback_issue"] = number
    return sorted(rows, key=lambda r: tuple(r[k].casefold() for k in
                  ("game", "name", "region", "title_id", "version", "app_version", "source_sha256")))


def markdown(rows):
    lines = ["# Game patch support", "", "<!-- Generated by tools/game_patch.py catalog. -->", "",
             "Patch support is for the exact region and build shown, not every copy of a game.",
             "Experimental patches are optional. Stock settings remain the recommended starting point.", "",
             "| Game | Region / title ID | Version / app version | Patch and effect | Contributor | Evidence | Availability | Patch file | Feedback |",
             "| --- | --- | --- | --- | --- | --- | --- | --- | --- |"]
    for r in rows:
        people = ", ".join(f"[@{c}](https://github.com/{c})" for c in r["contributors"])
        status = "Review only; not selectable in the app" if r["availability"] == "review-only" else "Select devices only"
        tag = " (experimental)" if r["experimental"] else ""
        number = r.get("feedback_issue")
        feedback = (f"[Rate or report](https://github.com/EyitoCODE/vita-native/issues/{number})"
                    if number is not None else "No thread yet")
        payload = r["payload"]
        if "pinned" in payload:
            source = ("https://github.com/EyitoCODE/vita-native/blob/"
                      + payload["pinned"] + "/patches/" + payload["id"] + ".json")
        else:
            source = r["folder"] + "/variants/" + payload["id"] + ".json"
        file_link = f"[Get patch JSON]({source})"
        lines.append(f"| {r['game']} | {r['region']} / `{r['title_id']}` | {r['version']} / {r['app_version']} | "
                     f"{r['name']}{tag}: {r['description']} | {people} | "
                     f"[{LEVELS[r['evidence']]}]({r['folder']}/TESTING.md) | {status} | {file_link} | {feedback} |")
    lines += ["", "**Patch verified** checks bytes, **Boots** reaches the menu, and **Gameplay verified**",
              "requires a matched playable comparison plus audio and save/reload checks. See each",
              "evidence link for partial results and device limits.", "", "[How to contribute a patch](README.md)", ""]
    return "\n".join(lines)


def catalog(root, check):
    rows = read_manifests(root)
    outputs = {"catalog.json": json.dumps({"schema": 1, "targets": rows}, indent=2, ensure_ascii=False) + "\n",
               "SUPPORT.md": markdown(rows)}
    for name, content in outputs.items():
        path = root / "patches" / name
        if check:
            require(path.is_file() and path.read_text(encoding="utf-8") == content,
                    f"{name} is stale. Run python tools/game_patch.py catalog.")
        else:
            require(not path.is_symlink(), "Generated file must not be a symlink")
            path.write_text(content, encoding="utf-8", newline="\n")


def scaffold(root, game, name, kind, contributor, title_id, region, version, app_version, source):
    require(slug(game) and slug(name), "Use lowercase hyphenated game and patch slugs")
    require(label(region) and match(r"[A-Z]{4}[0-9]{5}", title_id) and all(
            match(r"[0-9]{2}\.[0-9]{2}", v) for v in (version, app_version))
            and match(r"[A-Za-z0-9](?:[A-Za-z0-9-]{0,37}[A-Za-z0-9])?", contributor)
            and patch.hex_digest(source), "Invalid title ID, region, versions, contributor, or hash")
    folder = root / "patches/games" / game / name
    require(not any(p.is_symlink() for p in (root / "patches", root / "patches/games", folder.parent)),
            "Patch folders must not be symlinks")
    folder.mkdir(parents=True, exist_ok=False)
    (folder / "variants").mkdir()
    item = {"schema": 1, "game": game.replace("-", " ").title(),
            "name": name.replace("-", " ").title(), "description": "Replace with a short description.",
            "kind": kind, "contributors": [contributor], "experimental": True,
            "targets": [{"region": region, "title_id": title_id, "version": version,
                         "app_version": app_version, "variant": name, "source_sha256": source,
                         "evidence": "patch-verified", "availability": "review-only"}]}
    (folder / "manifest.json").write_text(json.dumps(item, indent=2) + "\n", encoding="utf-8")
    (folder / "TESTING.md").write_text("# Test evidence\n\nDRAFT: run verify, document the results and replace this draft before submitting.\n",
                                       encoding="utf-8")
    return folder
