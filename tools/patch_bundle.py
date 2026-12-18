"""Portable Vita Native patch bundles: metadata plus a bounded format-1 byte diff."""
import base64
import binascii
import json
from pathlib import Path
from urllib.error import URLError
from urllib.request import HTTPRedirectHandler, build_opener

from tools import game_patch as patch
from tools.patch_catalog import exact, label, match, payload_edits, read_manifests, require, slug

MAX_BUNDLE = 192 * 1024
RAW_PATCHES = "https://raw.githubusercontent.com/EyitoCODE/vita-native/"


def target_info(title_id, version, app_version, region):
    require(match(r"[A-Z]{4}[0-9]{5}", title_id)
            and all(match(r"[0-9]{2}\.[0-9]{2}", v) for v in (version, app_version))
            and label(region), "Invalid title ID, region, or SFO versions")
    return {"title_id": title_id, "version": version, "app_version": app_version, "region": region}


def make_bundle(raw, target):
    exact(target, "title_id version app_version region", "Invalid bundle target")
    target_info(**target)
    payload = patch.decode_payload(raw)
    list(payload_edits(payload))
    bundle = {"bundle": 1, "target": target, "payload_sha256": patch.digest(raw),
              "payload_base64": base64.b64encode(raw).decode("ascii")}
    return (json.dumps(bundle, indent=2, ensure_ascii=False) + "\n").encode("utf-8")


def read_patch(path):
    if path.suffix.lower() != ".vnpatch":
        raw = patch.read_bounded(path, patch.MAX_PAYLOAD)
        return patch.decode_payload(raw), raw, None
    packed = patch.read_bounded(path, MAX_BUNDLE)
    data = json.loads(packed.decode("utf-8"), object_pairs_hook=patch.fields)
    return decode_bundle(data)


def decode_bundle(data):
    exact(data, "bundle target payload_sha256 payload_base64", "Invalid Vita Native patch bundle")
    require(type(data["bundle"]) is int and data["bundle"] == 1
            and patch.hex_digest(data["payload_sha256"])
            and isinstance(data["payload_base64"], str), "Unsupported or malformed patch bundle")
    target = data["target"]
    exact(target, "title_id version app_version region", "Invalid bundle target")
    target_info(**target)
    try:
        raw = base64.b64decode(data["payload_base64"], validate=True)
    except (ValueError, binascii.Error) as error:
        raise ValueError("Invalid patch bundle encoding") from error
    require(patch.digest(raw) == data["payload_sha256"], "Bundle payload checksum does not match")
    payload = patch.decode_payload(raw)
    list(payload_edits(payload))
    return payload, raw, target


def inspect(path):
    payload, raw, target = read_patch(path)
    count = len(list(payload_edits(payload)))
    return {"patch_id": payload["id"], "target": target, "edit_count": count,
            "payload_sha256": patch.digest(raw), "source_sha256": payload["source_sha256"],
            "output_sha256": payload["output_sha256"]}


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def fetch_pinned(pin, name):
    require(match(r"[a-f0-9]{40}", pin) and patch.valid_id(name), "Invalid fixed download path")
    url = RAW_PATCHES + pin + "/patches/" + name + ".json"
    try:
        with build_opener(NoRedirect).open(url, timeout=15) as response:
            require(response.status == 200, "GitHub did not return the pinned patch")
            return response.read(patch.MAX_PAYLOAD + 1)
    except URLError as error:
        raise ValueError("Couldn't download the pinned patch from GitHub.") from error


def get_download(root, game, name, title_id, version, app_version, source=None):
    require(slug(game) and slug(name) and match(r"[A-Z]{4}[0-9]{5}", title_id)
            and all(match(r"[0-9]{2}\.[0-9]{2}", v) for v in (version, app_version))
            and (source is None or patch.hex_digest(source)), "Invalid download target")
    folder = f"games/{game}/{name}"
    hits = [r for r in read_manifests(root) if r["folder"] == folder and
            (r["title_id"], r["version"], r["app_version"]) == (title_id, version, app_version)
            and (source is None or r["source_sha256"] == source)]
    require(hits, "No matching patch for that game, title ID and version")
    require(len(hits) == 1, "Multiple executable builds match. Specify --source-sha256.")
    row = hits[0]
    entry = row["payload"]
    if "pinned" in entry:
        raw = fetch_pinned(entry["pinned"], entry["id"])
    else:
        file = root / "patches" / folder / "variants" / (entry["id"] + ".json")
        raw = patch.read_bounded(file, patch.MAX_PAYLOAD)
    require(patch.digest(raw) == entry["payload_sha256"], "Downloaded payload checksum differs from catalog")
    payload = patch.decode_payload(raw)
    list(payload_edits(payload))
    require(payload["id"] == entry["id"] and payload["source_sha256"] == row["source_sha256"],
            "Downloaded payload doesn't match the selected target")
    return raw, target_info(title_id, version, app_version, row["region"])
