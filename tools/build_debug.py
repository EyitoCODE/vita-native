"""Build Vita Native APKs using Android SDK tools and JDK 17."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import xml.etree.ElementTree as ET
import zipfile

import android_version
import apk_manifest_contract
import hosted_android


ROOT = Path(__file__).resolve().parents[1]
BUILD = ROOT / "build"
APP = ROOT / "app" / "src" / "main"
ANDROID_NS = "http://schemas.android.com/apk/res/android"
PRODUCTION_ID = "dev.vitanative.library"
RP6_DEV_ID = "dev.vitanative.releaseaudit"
FIRMWARE_PREVIEW_ID = "dev.vitanative.firmwareqa"


def run(*arguments):
    subprocess.run([str(argument) for argument in arguments], check=True, cwd=ROOT)


def publish_apk(staged, output, runtime_audit):
    if runtime_audit is None:
        staged.replace(output)
        return output
    with staged.open("rb") as apk:
        runtime_audit["apk_sha256"] = hashlib.file_digest(apk, "sha256").hexdigest()
    report = staged.with_suffix(".runtime-sources.json")
    report.write_text(json.dumps(runtime_audit, sort_keys=True, indent=2) + "\n", encoding="utf-8")
    staged.replace(output)
    report.replace(output.with_suffix(".runtime-sources.json"))
    return output


def normalize_asset_names(apk):
    # Windows AAPT2 can use backslashes inside nested asset paths. ZipFile
    # rewrites only the directory during append. Keep both copies identical.
    with apk.open("r+b") as raw, zipfile.ZipFile(raw) as archive:
        seen = set()
        for entry in archive.infolist():
            name = entry.orig_filename.replace("\\", "/")
            if name in seen or name.startswith("/") or ".." in name.split("/"):
                raise ValueError(f"Invalid or duplicate APK member: {name}")
            seen.add(name)
            if name == entry.orig_filename:
                continue
            if entry.filename != name:
                raise ValueError(f"Unsupported APK path: {entry.orig_filename}")
            # The local file name follows the fixed 30-byte ZIP header.
            raw.seek(entry.header_offset + 30)
            original = entry.orig_filename.encode("utf-8" if entry.flag_bits & 0x800 else "cp437")
            if raw.read(len(original)) != original:
                raise ValueError(f"Inconsistent AAPT2 entry: {name}")
            raw.seek(entry.header_offset + 30)
            raw.write(original.replace(b"\\", b"/"))


def check_firmware_preview(builder, application_id, release_unsigned):
    if application_id != FIRMWARE_PREVIEW_ID or release_unsigned or builder is None:
        raise ValueError("Firmware preview requires the isolated dev.vitanative.firmwareqa application ID")
    marker = builder / "firmware-pup.txt"
    if not marker.is_file() or marker.read_text(encoding="ascii").strip() != "3.74":
        raise ValueError("Firmware preview needs explicitly packaged 3.74 extraction support")
    if (builder / "game-license.txt").exists():
        raise ValueError("Firmware preview must not enable the optional game-license path")
    with zipfile.ZipFile(builder / "builder.zip") as archive:
        names = archive.namelist()
        boundary = "extractor-end.txt"
        if len(names) != len(set(names)) or boundary not in names:
            raise ValueError("Firmware preview toolkit has an invalid extractor boundary")
        required = {"extract_firmware.sh", "nativ/decrypt/vitadecrypt/pup.py",
                    "nativ/decrypt/vitadecrypt/fat16.py", "nativ/decrypt/vitadecrypt/sce_self.py",
                    "nativ/decrypt/vitadecrypt/keys.py", "bindings/Crypto/__init__.py",
                    "pycryptodome-license.txt"}
        if not required.issubset(names[:names.index(boundary)]):
            raise ValueError("Firmware preview toolkit lacks required extraction inputs")
        if any(f"nativ/decrypt/vitadecrypt/{name}.py" in names for name in ("pkg", "pfs", "rif")):
            raise ValueError("Firmware preview toolkit contains optional game-license tooling")


def build(jdk, platform, tools, muramasa=None, exporter=None, sdl=None, split=None, builder=None,
          profile=None, application_id=PRODUCTION_ID, keystore=None, *, rp6_dev=False, release_unsigned=False,
          test_game_patches=False, firmware_preview=False, previous_version_codes=()):
    # Runtime Java is checked in, while its separately verified native/toolkit inputs
    # are not supplied by this source checkout. Never relabel a source-only APK as release.
    if release_unsigned:
        raise ValueError("Production APK assembly is not provided by this public source checkout; use a separately reviewed release recipe.")
    if any((muramasa, exporter, sdl, split, builder, profile, firmware_preview, test_game_patches)):
        raise ValueError("Legacy hosted packaging is unavailable with checked-in runtime Java; use the plain launcher-only debug build, or a separately reviewed matching runtime recipe.")
    version = android_version.source_version(APP / "AndroidManifest.xml", ROOT / "app/build.gradle")
    if release_unsigned:
        android_version.require_newer(version.code, previous_version_codes)
    elif previous_version_codes:
        raise ValueError("Upgrade baselines are only used with --release-unsigned.")
    if rp6_dev:
        if application_id != PRODUCTION_ID or release_unsigned:
            raise ValueError("The RP6 dev variant has a dedicated application ID")
        application_id = RP6_DEV_ID
    if firmware_preview or application_id == FIRMWARE_PREVIEW_ID:
        check_firmware_preview(builder, application_id, release_unsigned)
    if test_game_patches and (application_id == PRODUCTION_ID or release_unsigned or not builder):
        raise ValueError("Candidate game patches require an isolated builder APK")
    if release_unsigned:
        if application_id != PRODUCTION_ID or muramasa is not None or keystore is not None:
            raise ValueError("Use the production ID and sign the release APK separately. Legacy game exports are local builds.")
    suffix = ".exe" if os.name == "nt" else ""
    java = jdk / "bin" / ("java" + suffix)
    javac = jdk / "bin" / ("javac" + suffix)
    keytool = jdk / "bin" / ("keytool" + suffix)
    aapt = tools / ("aapt2" + suffix)
    zipalign = tools / ("zipalign" + suffix)
    d8 = tools / "lib" / "d8.jar"
    signer = tools / "lib" / "apksigner.jar"
    android = platform / "android.jar"
    for required in (java, javac, keytool, aapt, zipalign, d8, signer, android):
        if not required.is_file():
            raise FileNotFoundError(required)

    BUILD.mkdir(exist_ok=True)
    key = keystore or BUILD / "debug.keystore"
    if not release_unsigned:
        if keystore and not key.is_file():
            raise FileNotFoundError(key)
        if not key.exists():
            run(keytool, "-genkeypair", "-keystore", key, "-storepass", "android",
                "-keypass", "android", "-alias", "androiddebugkey", "-dname", "CN=Android Debug",
                "-keyalg", "RSA", "-keysize", "2048", "-validity", "10000")

    with tempfile.TemporaryDirectory(prefix="apk-", dir=BUILD) as staging:
        tmp = Path(staging)
        classes = tmp / "classes"
        dex = tmp / "dex"
        classes.mkdir()
        dex.mkdir()
        ET.register_namespace("android", ANDROID_NS)
        manifest = ET.parse(APP / "AndroidManifest.xml")
        manifest.getroot().set("package", application_id)
        authority = f"{{{ANDROID_NS}}}authorities"
        for provider in manifest.findall("./application/provider"):
            provider.set(authority, provider.attrib[authority].replace("${applicationId}", application_id))
        sources = sorted((APP / "java").rglob("*.java"))
        assets = tmp / "app-assets"
        native = None
        title = None
        runtime_audit = None
        # The plain launcher uses only app resources. Hosted builds add generated activities and native assets.
        if muramasa or profile:
            if profile:
                assets, native, features, title, label, module = hosted_android.stage_builder(
                    tmp, split, builder, profile, release_unsigned=release_unsigned)
            else:
                from legacy import muramasa_export

                assets, native, features = muramasa_export.stage_export(muramasa, aapt, tmp, split, builder)
                title, label, module = muramasa_export.TITLE, muramasa_export.LABEL, muramasa_export.GUEST_LIB
            runtime_audit = {}
            hosted_sources, schema = hosted_android.stage_java(exporter, sdl, tmp, split=split is not None,
                                                              title=title, module=module, audit=runtime_audit)
            sources.extend(hosted_sources)
            shutil.copyfile(schema, assets / "nativ/runtime-options.json")
            hosted_android.add_activities(manifest.getroot(), features, title=title, label=label,
                                          builder=builder is not None, debuggable=not release_unsigned)
        # Host-side Python tests can leave bytecode containing local source paths.
        shutil.copytree(APP / "assets", assets, dirs_exist_ok=True,
                        ignore=shutil.ignore_patterns("__pycache__", "*.pyc", "*.pyo"))
        if test_game_patches:
            (assets / "test-game-patches.txt").write_text("1\n", encoding="ascii")
        # Test installs isolate Android app data while retaining the compiled Java class names.
        if application_id != PRODUCTION_ID:
            ns = f"{{{ANDROID_NS}}}"
            application = manifest.find("application")
            application.set(ns + "label", "Vita Native Dev" if rp6_dev else "Vita Native Test")
            for component in application:
                name = component.attrib.get(ns + "name", "")
                if name.startswith("."):
                    component.set(ns + "name", "dev.vitanative.library" + name)
        min_sdk = manifest.find("uses-sdk").attrib[f"{{{ANDROID_NS}}}minSdkVersion"]
        manifest_path = tmp / "AndroidManifest.xml"
        manifest.write(manifest_path, encoding="utf-8", xml_declaration=True)
        unsigned = tmp / "unsigned.apk"
        compiled = tmp / "resources.zip"
        run(aapt, "compile", "--dir", APP / "res", "-o", compiled)
        generated = tmp / "generated"
        generated.mkdir()
        run(aapt, "link", "-I", android, "--manifest", manifest_path, "-A", assets,
            "--java", generated, "--custom-package", PRODUCTION_ID, "-o", unsigned, compiled)
        packaged_manifest = apk_manifest_contract.read_apk_manifest(aapt, unsigned)
        android_version.verify_packaged_version(packaged_manifest, version)
        registered = apk_manifest_contract.verify(
            packaged_manifest, package=application_id, hosted_title=title,
            builder=bool((muramasa or profile) and builder is not None),
            debuggable=not release_unsigned and title is not None,
        )
        # The source tree now includes the runtime Java once. Use an argument file,
        # otherwise Windows CreateProcess can fail on the complete source list.
        javac_args = tmp / "javac-sources.txt"
        javac_args.write_text("".join(f'"{path.as_posix()}"\n' for path in (*sources, *sorted(generated.rglob("*.java")))), encoding="utf8")
        run(javac, "--release", "17", "-encoding", "UTF-8", "-cp", android,
            "-d", classes, "@" + str(javac_args))
        for component in sorted(registered):
            if not (classes / (component.replace(".", "/") + ".class")).is_file():
                raise ValueError(f"Packaged manifest component did not compile: {component}")
        # Pass a single archive so Windows' CreateProcess length limit cannot truncate a large build.
        class_archive = tmp / "classes.jar"
        with zipfile.ZipFile(class_archive, "w", compression=zipfile.ZIP_DEFLATED) as archive:
            for item in sorted(classes.rglob("*.class")):
                archive.write(item, item.relative_to(classes).as_posix())
        run(java, "-cp", d8, "com.android.tools.r8.D8", "--lib", android,
            "--min-api", min_sdk, "--output", dex, class_archive)
        normalize_asset_names(unsigned)
        with zipfile.ZipFile(unsigned, "a") as archive:
            for item in sorted(dex.glob("classes*.dex")):
                archive.write(item, item.name, compress_type=zipfile.ZIP_DEFLATED)
            if native:
                for item in sorted(native.glob("*.so")):
                    archive.write(item, f"lib/arm64-v8a/{item.name}", compress_type=zipfile.ZIP_STORED)
        with zipfile.ZipFile(unsigned) as check:
            # Opening each member checks the local name against the directory.
            for entry in check.infolist():
                with check.open(entry):
                    pass
        aligned = tmp / "aligned.apk"
        run(zipalign, "-P", "16", "4", unsigned, aligned)
        if release_unsigned:
            output = BUILD / "vita-native-release-unsigned.apk"
            return publish_apk(aligned, output, runtime_audit)
        signed = tmp / "launcher.apk"
        run(java, "-jar", signer, "sign", "--ks", key, "--ks-pass", "pass:android",
            "--key-pass", "pass:android", "--out", signed, aligned)
        run(java, "-jar", signer, "verify", signed)
        output_name = ("vita-native-rp6-dev.apk" if rp6_dev else
                       "vita-native-builder-debug.apk" if profile else
                       "vita-native-muramasa-debug.apk" if muramasa else "vita-native-debug.apk")
        output = BUILD / output_name
        return publish_apk(signed, output, runtime_audit)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jdk", type=Path, required=True)
    parser.add_argument("--platform", type=Path, required=True)
    parser.add_argument("--build-tools", type=Path, required=True)
    parser.add_argument("--muramasa", type=Path, help="Private integrated Project Nativ APK export")
    parser.add_argument("--exporter", type=Path, help="Matching nativ-SP source checkout")
    parser.add_argument("--sdl", type=Path, help="SDL3-3.4.16 source archive used for the export")
    parser.add_argument("--muramasa-split", type=Path, help="Local split runtime and guest libraries for this export")
    parser.add_argument("--muramasa-builder", type=Path, help="Local ARM64 tools package for on-device builds")
    parser.add_argument("--builder", type=Path, help="ARM64 tools package for direct assembly without a game APK")
    parser.add_argument("--profile", type=Path, help="Hosted title metadata directory for --builder")
    parser.add_argument("--runtime", type=Path, help="ARM64 split runtime and driver libraries for --builder")
    parser.add_argument("--application-id", help="Use a separate package for device tests")
    parser.add_argument("--test-game-patches", action="store_true", help="Allow candidate patches in an isolated builder APK")
    parser.add_argument('--firmware-preview', action='store_true', help='Check firmware-only inputs for the isolated QA APK')
    variant = parser.add_mutually_exclusive_group()
    variant.add_argument("--rp6-dev", action="store_true", help="Update the isolated RP6 dev package")
    variant.add_argument("--release-unsigned", action="store_true", help="Build an aligned production APK for separate signing")
    parser.add_argument("--keystore", type=Path, help="Existing Android debug keystore for an in-place update")
    parser.add_argument("--previous-version-code", type=int, action="append", default=[],
                        help="Known production upgrade baseline; repeat for each supported APK")
    args = parser.parse_args()
    if args.release_unsigned and not args.previous_version_code:
        parser.error("--release-unsigned requires --previous-version-code for every supported production baseline")
    if args.previous_version_code and not args.release_unsigned:
        parser.error("--previous-version-code requires --release-unsigned")
    if args.application_id and (args.rp6_dev or args.release_unsigned):
        parser.error("--application-id is only available for custom debug installs")
    if args.release_unsigned and (args.keystore or args.muramasa):
        parser.error("--release-unsigned uses separate signing and does not accept a legacy game export")
    if args.builder:
        if any((args.muramasa, args.muramasa_split, args.muramasa_builder)) or not all(
                (args.profile, args.runtime, args.exporter, args.sdl)):
            parser.error("--builder requires --profile, --runtime, --exporter and --sdl")
    elif args.profile or args.runtime:
        parser.error("--profile and --runtime require --builder")
    elif any((args.muramasa, args.exporter, args.sdl)) and not all((args.muramasa, args.exporter, args.sdl)):
        parser.error("--muramasa, --exporter and --sdl must be provided together")
    if args.muramasa_split and not args.muramasa:
        parser.error("--muramasa-split requires a matching --muramasa export")
    if args.muramasa_builder and not args.muramasa_split:
        parser.error("--muramasa-builder requires --muramasa-split")
    inputs = (args.muramasa, args.exporter, args.sdl)
    print(build(args.jdk.resolve(), args.platform.resolve(), args.build_tools.resolve(),
                *(path.resolve() if path else None for path in inputs),
                split=(args.runtime or args.muramasa_split).resolve() if args.runtime or args.muramasa_split else None,
                builder=(args.builder or args.muramasa_builder).resolve() if args.builder or args.muramasa_builder else None,
                profile=args.profile.resolve() if args.profile else None, application_id=args.application_id or PRODUCTION_ID,
                keystore=args.keystore.resolve() if args.keystore else None,
                rp6_dev=args.rp6_dev, release_unsigned=args.release_unsigned, test_game_patches=args.test_game_patches,
                firmware_preview=args.firmware_preview, previous_version_codes=args.previous_version_code))
