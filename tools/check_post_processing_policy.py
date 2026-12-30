"""Read-only Decision 114 source/APK policy check, not a runtime/device test.

Only reviewed graphics schema keys may be offered. A future approved
graphics option updates both Java policy and this contract. Built-in
shaders, and separately approved guest translation/frame generation,
are not user-imported post effects.
"""
import argparse
import json
from pathlib import Path
import re
import zipfile

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "app/src/main"
GRAPHICS = {
    "present_mode": "RECOMP_PRESENT_MODE",
    "frames_in_flight": "RECOMP_FRAMES_IN_FLIGHT",
    "anisotropy": "RECOMP_ANISO",
    "texture_lod_bias": "VITANATIVE_TEXTURE_LOD_QUARTERS",
    "shadow_filter": "RECOMP_SHADOW_FILTER",
    "full_res_world": "RECOMP_TARGET_SCALE",
    "ssao": "RECOMP_SSAO_ON",
    "ssao_strength": "",
    "fsr": "",
    "perf_log": "",
    "sharpen": "RECOMP_SHARPEN",
}
LOOSE_SHADER_EXTS = {".frag", ".vert", ".fx", ".spv", ".glsl", ".hlsl", ".slang"}

def check_schema(raw, *, launcher):
    obj = json.loads(raw)
    graphics = {}
    for option in obj["options"]:
        if option.get("section") != "GRAPHICS":
            continue
        key = option["key"]
        if key in graphics or key not in GRAPHICS:
            raise ValueError("Unreviewed/duplicate graphics schema key: " + key)
        if option.get("environment", "") != GRAPHICS[key]:
            raise ValueError("Unreviewed graphics environment binding: " + key)
        required = "ssao" if key in ("ssao", "ssao_strength") else "fsr" if key == "fsr" else None
        if required is not None and option.get("requires") != required:
            raise ValueError("Removed required title capability: " + key)
        graphics[key] = option
    sharp = graphics.get("sharpen", {})
    if (sharp.get("min"), sharp.get("max"), sharp.get("step")) != (0, 1, 0.01):
        raise ValueError("Approved scalar sharpening control is missing or changed")
    if launcher and sharp.get("default") != 0:
        raise ValueError("Launcher sharpening must default to off")

def check_loose_shaders(names):
    unexpected = [n for n in names if Path(n).suffix.lower() in LOOSE_SHADER_EXTS]
    if unexpected:
        raise ValueError("Unreviewed loose shader assets: " + ", ".join(unexpected[:5]))

def inspect_source():
    check_schema((SOURCE / "assets/runtime-options.json").read_bytes(), launcher=True)
    policy = (SOURCE / "java/dev/vitanative/library/PostProcessingPolicy.java").read_text(encoding="utf-8")
    declared = dict(re.findall(r'Map\.entry\("([^"]+)", "([^"]*)"\)', policy))
    if declared != GRAPHICS:
        raise ValueError("Java graphics schema policy differs from reviewed source contract")
    for path in ["java/dev/vitanative/library/RuntimeSettings.java", "java/org/projectnativ/app/NativActivity.java"]:
        if "PostProcessingPolicy.approvedOption(option)" not in (SOURCE / path).read_text(encoding="utf-8"):
            raise ValueError("Missing graphics policy gate: " + path)
    check_loose_shaders(str(path.relative_to(SOURCE)) for path in (SOURCE / "assets").rglob("*") if path.is_file())
    bridge = (SOURCE / "java/com/lsfg/android/session/NativeBridge.java").read_text(encoding="utf-8")
    if "private static native int initContext(" not in bridge or "public static int initLosslessInterpolation(" not in bridge:
        raise ValueError("Lossless Scaling must expose the interpolation-only wrapper")
    for path in (SOURCE / "java").rglob("*.java"):
        if "NativeBridge.initContext(" in path.read_text(encoding="utf-8"):
            raise ValueError("Direct unrestricted interpolation ABI caller: " + str(path.relative_to(SOURCE)))
    print("Reviewed post-processing source policy OK")

def inspect_apk(path):
    with zipfile.ZipFile(path) as apk:
        names = apk.namelist()
        if len(names) != len(set(names)):
            raise ValueError("Duplicate APK entries")
        check_schema(apk.read("assets/runtime-options.json"), launcher=True)
        if "assets/nativ/runtime-options.json" in names:
            check_schema(apk.read("assets/nativ/runtime-options.json"), launcher=False)
        check_loose_shaders(n for n in names if n.startswith("assets/"))
    print("Packaged graphics schema/loose shader policy OK; device verification still required")

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path)
    args = parser.parse_args()
    inspect_source()
    if args.apk:
        inspect_apk(args.apk)
