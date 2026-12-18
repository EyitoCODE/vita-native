#!/usr/bin/env python3
"""Run the pre-APK gates on Linux/WSL. Never packages or installs anything."""
import argparse
import hashlib
import json
import re
import os
from pathlib import Path
import shlex
import shutil
import signal
import subprocess
import sys
import tempfile
import time

ROOT = Path(__file__).resolve().parents[1]
PIN = "93bf3631a779ec239e2b83d6b92bc3b54a9053b6"
SUITES = (
    "test_split_runtime_compat.py", "test_runtime_rewrite_trace.py",
    "test_attack_on_titan_seed.py", "test_android_movie_player.py",
    "test_preapk_movie.py", "test_preapk_runner.py", "test_compile_guest.py",
    "test_gpu_fallback_gate.py",
)

_PINNED_IMPORTS = {"capstone": "capstone", "pycryptodome": "Crypto.Cipher.AES"}


def python_dependency_probe(requirements):
    """Use the exporter's exact runtime pins, never install from the runner."""
    expected = {}
    for line in requirements.read_text(encoding="utf-8").splitlines():
        pin = re.fullmatch(r"([a-z]+)==([0-9]+(?:\.[0-9]+)+)", line.strip())
        if pin and pin[1] in _PINNED_IMPORTS:
            if pin[1] in expected:
                raise ValueError(f"Duplicate runtime pin in pinned exporter: {pin[1]}")
            expected[pin[1]] = pin[2]
    if expected.keys() != _PINNED_IMPORTS.keys():
        raise ValueError("Could not read the pinned exporter's runtime requirements.")
    script = """from importlib import import_module, metadata
import sys
name, want, module = sys.argv[1:]
try:
    actual = metadata.version(name)
except metadata.PackageNotFoundError:
    sys.exit(f"{name}=={want} is missing")
if actual != want:
    sys.exit(f"{name} {actual} does not match the exporter pin {want}")
import_module(module)
print(f"{name}=={actual}")
"""
    return [sys.executable, "-B", "-c", script], expected


def run(name, args, cwd, out, *, env=None, timeout=60):
    log = out / f"{name}.log"
    with log.open("wb") as file:
        file.write((shlex.join(map(str,args))+"\n").encode())
        file.flush()
        with subprocess.Popen(args,cwd=cwd,env=env,stdout=file,stderr=subprocess.STDOUT,
                              start_new_session=os.name=="posix") as process:
            try:
                code=process.wait(timeout=timeout)
            except subprocess.TimeoutExpired as exc:
                try:
                    if os.name=="posix":
                        os.killpg(process.pid,signal.SIGKILL)
                    else:
                        process.kill()
                except ProcessLookupError:
                    pass
                process.wait()
                raise RuntimeError(f"{name} timed out after {timeout}s: {log}") from exc
    if code:
        lines=log.read_text(errors="replace").splitlines()[-30:]
        raise RuntimeError(f"{name} exited {code}: {log}\n"+"\n".join(lines))

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--exporter",type=Path,required=True,
                        help="Local nativ-SP Git checkout containing the pinned revision; no network used")
    parser.add_argument("--toolchain",type=Path,
                        help="Matching Android toolchain; enables clean ARM64 host link and ELF gates")
    parser.add_argument("--require-native",action="store_true",
                        help="Fail rather than omit the Android native link")
    parser.add_argument("--out",type=Path,required=True,help="New local directory for evidence and logs")
    args=parser.parse_args()
    if os.name != "posix":
        parser.error("Run with Linux or WSL")
    if args.require_native and not args.toolchain:
        parser.error("--require-native needs --toolchain")
    for dependency in ("git","tar","cc"):
        if not shutil.which(dependency):
            parser.error(f"Required executable not found: {dependency}")
    exporter=args.exporter.resolve(strict=True)
    toolchain=args.toolchain.resolve(strict=True) if args.toolchain else None
    out=args.out.resolve()
    if out.exists():
        parser.error("--out must not exist")
    out.mkdir(parents=True)
    report={"exporter_revision":PIN,"status":"failed","stages":[]}
    started=time.monotonic()
    def step(name, command, cwd=ROOT, *, env=None, timeout=60):
        record={"name":name,"status":"failed"}
        report["stages"].append(record)
        print(name,flush=True)
        run(name,command,cwd,out,env=env,timeout=timeout)
        record["status"]="passed"
    try:
        with tempfile.TemporaryDirectory(prefix="vita-preapk-") as temporary:
            tmp=Path(temporary)
            native=tmp/"native"
            native.mkdir()
            archive=tmp/"exporter.tar"
            step("archive-pinned-exporter",["git","-C",str(exporter),"archive",
                 "--format=tar","--output",str(archive),PIN])
            step("extract-pinned-exporter",["tar","-xf",str(archive),"-C",str(native)])
            env=os.environ.copy()
            env["VN_PREAPK_EXPORTER"]=str(native)
            env["VN_PREAPK_TOOLCHAIN"]=str(toolchain) if toolchain else ""
            env["PYTHONNOUSERSITE"]="1"
            env["VN_PREAPK_SPIRV_VAL"]=""
            if toolchain:
                shader_validator=toolchain/"ndk/shader-tools/linux-x86_64/spirv-val"
                if shader_validator.is_file():
                    env["VN_PREAPK_SPIRV_VAL"]=str(shader_validator)
            if not env["VN_PREAPK_SPIRV_VAL"]:
                env["VN_PREAPK_SPIRV_VAL"]=shutil.which("spirv-val") or ""
            report["stages"].append({"name":"find-spirv-validator","status":"failed"})
            validator = env["VN_PREAPK_SPIRV_VAL"]
            if not validator:
                raise RuntimeError("Install spirv-val on PATH or specify a toolchain that provides it; "
                                   "the source-only gate also validates translated SPIR-V.")
            report["stages"][-1]["status"] = "passed"
            step("version-spirv-validator", [validator,"--version"], env=env)
            report["stages"].append({"name":"read-exporter-python-pins","status":"failed"})
            probe, expected = python_dependency_probe(native/"requirements.txt")
            report["stages"][-1]["status"] = "passed"
            for dependency, version in expected.items():
                try:
                    step(f"python-{dependency}", [*probe, dependency, version, _PINNED_IMPORTS[dependency]], env=env)
                except RuntimeError as exc:
                    raise RuntimeError(f"{exc}\nInstall the pinned exporter's requirements.txt into a "
                                       "virtual environment and rerun with that Python.") from exc
            # Exercise the actual integration entry points, not a prepatched checkout.
            step("rewrite-native-source",[sys.executable,"-B","tools/integrate_runtime.py",str(native)])
            step("prepare-split-runtime",[sys.executable,"-B","tools/split_android_runtime.py",str(native)])
            step("enable-movie-bridge",[sys.executable,"-B","tools/android/movie_player.py",str(native/"runtime")])
            patch=ROOT/"tools/android/shared_shader_branches.patch"
            step("verify-shader-patch",["git","apply","--check",str(patch)],native)
            step("apply-shader-patch",["git","apply",str(patch)],native)
            strict_unittest=(
                "import sys, unittest; suite=unittest.defaultTestLoader.discover(sys.argv[1], sys.argv[2]);"
                " result=unittest.TextTestRunner(verbosity=2).run(suite);"
                " sys.exit(not result.wasSuccessful() or not result.testsRun or bool(result.skipped))"
            )
            for suite in SUITES:
                name=suite.removeprefix("test_").removesuffix(".py")
                step(f"host-{name}",[sys.executable,"-B","-c",strict_unittest,"tests",suite],env=env,timeout=180)
            for fixture in ("shader","indirect_guest"):
                step(f"pinned-{fixture}",[sys.executable,"-B","-c",strict_unittest,
                     "tests/preapk",f"test_{fixture}.py"],env=env,timeout=180)
            if toolchain:
                (tmp/"game.c").touch()
                (tmp/"game.h").touch()
                env.update(TARGET="android-arm64", ATIV_ANDROID_TOOLCHAIN=str(toolchain),
                           VITANATIVE_SPLIT_DIR=str(tmp/"split"))
                step("link-android-arm64",[sys.executable,"-B",str(native/"runtime/build.py"),
                     str(tmp/"game"),str(tmp/"libmain.so")],tmp,env=env,timeout=900)
                binary=tmp/"split/libmain.so"
                elf=toolchain/"ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-readelf"
                step("inspect-elf",[str(elf),"-h","-d","-l",str(binary)])
                identity={"name":"verify-native-runtime","status":"failed"}
                report["stages"].append(identity)
                data=binary.read_bytes()
                info=(out/"inspect-elf.log").read_text()
                loads=[row.split()[-1] for row in info.splitlines() if row.lstrip().startswith("LOAD ")]
                if ("AArch64" not in info or not loads or any(int(x,16)<16384 for x in loads)
                    or "libmediandk.so" not in info or b"VITA_NATIVE_AVPLAYER_V1" not in data):
                    raise RuntimeError("ARM64 media linkage, movie bridge, or 16 KiB ELF check failed")
                report["runtime_sha256"]=hashlib.sha256(data).hexdigest()
                identity["status"]="passed"
            else:
                report["stages"].append({"name":"link-android-arm64","status":"not_requested"})
        report["status"]="passed"
    except (OSError, RuntimeError, ValueError) as exc:
        print(str(exc),file=sys.stderr)
        return 1
    finally:
        report["elapsed_seconds"]=round(time.monotonic()-started,3)
        (out/"summary.json").write_text(json.dumps(report,indent=2)+"\n",encoding="utf-8")
    print(f"Pre-APK checks passed. Evidence: {out}")
    return 0

if __name__ == "__main__":
    raise SystemExit(main())
