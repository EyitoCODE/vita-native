"""Independent, exact shader-cache identity for prepared Android packages."""
import hashlib
import re

MARKER = "assets/shader-cache-identity.txt"
FORMAT = "vitanative-shader-cache-v2"
FORMAT_SDL = "vitanative-shader-cache-v3"
# Canonical keys use staged paths, not APK version, Java or installer bytes.
# Includes the precise translator and packaged interpreter/toolkit conservatively.
APK_INPUTS = {
    "native/libmain.so": "lib/arm64-v8a/libmain.so",
    "native/libvita_python.so": "lib/arm64-v8a/libvita_python.so",
    "assets/build/precompile_shaders.py": "assets/build/precompile_shaders.py",
    "assets/prepared-builder.zip": "assets/prepared-builder.zip",
}


def apk_inputs(format):
    if format == FORMAT: return APK_INPUTS
    if format == FORMAT_SDL: return {**APK_INPUTS, "native/libSDL3.so": "lib/arm64-v8a/libSDL3.so"}
    raise ValueError("Unknown shader-cache format")


def identity(payload, format=FORMAT):
    inputs = {key: payload.get(member) for key, member in apk_inputs(format).items()}
    if any(not isinstance(value, str) or not re.fullmatch(r"[a-f0-9]{64}", value)
           for value in inputs.values()):
        raise ValueError("Missing or invalid shader cache input digest.")
    canonical = format + "\n" + "".join(f"{k} {v}\n" for k,v in sorted(inputs.items()))
    return {"format": format, "identity": hashlib.sha256(canonical.encode("ascii")).hexdigest(),
            "inputs": inputs}


def stage_marker(stage, payload, format=FORMAT):
    if MARKER in payload or (stage / MARKER).exists():
        raise ValueError("Unexpected pre-existing shader cache marker.")
    result = identity(payload, format)
    for key, member in apk_inputs(format).items():
        with (stage / key).open("rb") as stream:
            digest = hashlib.file_digest(stream, "sha256").hexdigest()
        if digest != payload[member]:
            raise ValueError("Staged shader cache input mismatch.")
    encoded = (result["identity"] + "\n").encode("ascii")
    with (stage / MARKER).open("xb") as stream:
        stream.write(encoded)
    payload[MARKER] = hashlib.sha256(encoded).hexdigest()
    return result


def archive_marker(archive):
    # Historical archives have no marker; they must not be treated as verified.
    names = archive.namelist()
    if MARKER not in names:
        return None
    if names.count(MARKER) != 1 or archive.getinfo(MARKER).file_size != 65:
        raise ValueError("Invalid shader cache marker.")
    payload = {}
    for member in apk_inputs(FORMAT_SDL).values():
        if member=="lib/arm64-v8a/libSDL3.so" and member not in names: continue
        if names.count(member) != 1:
            raise ValueError("Missing or ambiguous shader cache archive input.")
        with archive.open(member) as stream:
            payload[member] = hashlib.file_digest(stream, "sha256").hexdigest()
    record=archive.read(MARKER)
    for format in (FORMAT, FORMAT_SDL):
        if format==FORMAT_SDL and "lib/arm64-v8a/libSDL3.so" not in payload: continue
        result = identity(payload, format)
        if record == (result["identity"] + "\n").encode("ascii"): return result
    raise ValueError("Shader cache identity does not match packaged inputs.")
