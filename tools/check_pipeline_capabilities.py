"""Read-only package marker contract. Static evidence is necessary, not device verification."""
from pathlib import Path
import argparse
import zipfile

MARKERS = {
    "assets/nativ/vulkan-pipeline-cache-v1.txt": (
        b"VITANATIVE_VK_PIPELINE_CACHE_V1",
        "lib/arm64-v8a/libSDL3.so",
        (b"SDL.gpu.device.create.vulkan.pipeline_cache_file", b"NATIVPC1",
         b"checksum mismatch (corrupt)", b"another driver (pipelineCacheUUID)"),
    ),
    "assets/nativ/pipeline-prelaunch-v1.txt": (
        b"VITANATIVE_PIPELINE_PRELAUNCH_V1",
        "lib/arm64-v8a/libmain.so",
        (b"VITANATIVE_PIPELINE_PRELAUNCH_MS", b"VITANATIVE_PIPELINE_PRECOMPILE",
         b"VITANATIVE_SHADER_REPLAY"),
    ),
}

def inspect(path: Path):
    with zipfile.ZipFile(path) as apk:
        names = apk.namelist()
        if len(names) != len(set(names)):
            raise ValueError("Duplicate APK members")
        for marker, (token, library, evidence) in MARKERS.items():
            present = marker in names
            if present and (apk.getinfo(marker).file_size > 128 or apk.read(marker).strip() != token):
                raise ValueError("Invalid capability marker: " + marker)
            native = apk.read(library)
            missing = [word.decode("ascii") for word in evidence if word not in native]
            if present and missing:
                raise ValueError("Marker without required binary evidence: " + marker + "; " + ", ".join(missing))
            print(marker, "present; device verification still required" if present else
                  "absent; feature remains gated", "(static evidence missing: " + ", ".join(missing) + ")" if missing else "")

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    inspect(parser.parse_args().apk)
