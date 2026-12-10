"""Build Vita Native APKs using Android SDK tools and JDK 17."""

import argparse
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import xml.etree.ElementTree as ET
import zipfile

import hosted_android


ROOT = Path(__file__).resolve().parents[1]
BUILD = ROOT / "build"
APP = ROOT / "app" / "src" / "main"
ANDROID_NS = "http://schemas.android.com/apk/res/android"
PRODUCTION_ID = "dev.vitanative.library"
RP6_DEV_ID = "dev.vitanative.releaseaudit"


def run(*arguments):
    subprocess.run([str(argument) for argument in arguments], check=True, cwd=ROOT)


def build(jdk, platform, tools, muramasa=None, exporter=None, sdl=None, split=None, builder=None,
          profile=None, application_id=PRODUCTION_ID, keystore=None, *, rp6_dev=False, release_unsigned=False):
    if rp6_dev:
        if application_id != PRODUCTION_ID or release_unsigned:
            raise ValueError("The RP6 dev variant has a dedicated application ID")
        application_id = RP6_DEV_ID
    if release_unsigned:
        if application_id != PRODUCTION_ID or muramasa is not None or keystore is not None:
            raise ValueError("Use the production ID and sign the release APK separately. Legacy game exports are local builds.")
        if builder and any((builder / name).exists() for name in ("firmware-pup.txt", "game-license.txt")):
            raise ValueError("Use a toolkit built without the optional firmware and license extraction support")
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
        # The plain launcher uses only app resources. Hosted builds add generated activities and native assets.
        if muramasa or profile:
            if profile:
                assets, native, features, title, label, module = hosted_android.stage_builder(tmp, split, builder, profile)
            else:
                from legacy import muramasa_export

                assets, native, features = muramasa_export.stage_export(muramasa, aapt, tmp, split, builder)
                title, label, module = muramasa_export.TITLE, muramasa_export.LABEL, muramasa_export.GUEST_LIB
            hosted_sources, schema = hosted_android.stage_java(exporter, sdl, tmp, split=split is not None,
                                                              title=title, module=module)
            sources.extend(hosted_sources)
            shutil.copyfile(schema, assets / "nativ/runtime-options.json")
            hosted_android.add_activities(manifest.getroot(), features, title=title, label=label,
                                          builder=builder is not None, debuggable=not release_unsigned)
        # Host-side Python tests can leave bytecode containing local source paths.
        shutil.copytree(APP / "assets", assets, dirs_exist_ok=True,
                        ignore=shutil.ignore_patterns("__pycache__", "*.pyc", "*.pyo"))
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
        run(javac, "--release", "17", "-encoding", "UTF-8", "-cp", android,
            "-d", classes, *sources, *sorted(generated.rglob("*.java")))
        run(java, "-cp", d8, "com.android.tools.r8.D8", "--lib", android,
            "--min-api", min_sdk, "--output", dex, *sorted(classes.rglob("*.class")))
        with zipfile.ZipFile(unsigned, "a") as archive:
            for item in sorted(dex.glob("classes*.dex")):
                archive.write(item, item.name, compress_type=zipfile.ZIP_DEFLATED)
            if native:
                for item in sorted(native.glob("*.so")):
                    archive.write(item, f"lib/arm64-v8a/{item.name}", compress_type=zipfile.ZIP_STORED)
        aligned = tmp / "aligned.apk"
        run(zipalign, "-P", "16", "4", unsigned, aligned)
        if release_unsigned:
            output = BUILD / "vita-native-release-unsigned.apk"
            aligned.replace(output)
            return output
        signed = tmp / "launcher.apk"
        run(java, "-jar", signer, "sign", "--ks", key, "--ks-pass", "pass:android",
            "--key-pass", "pass:android", "--out", signed, aligned)
        run(java, "-jar", signer, "verify", signed)
        output_name = ("vita-native-rp6-dev.apk" if rp6_dev else
                       "vita-native-builder-debug.apk" if profile else
                       "vita-native-muramasa-debug.apk" if muramasa else "vita-native-debug.apk")
        output = BUILD / output_name
        signed.replace(output)
        return output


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
    variant = parser.add_mutually_exclusive_group()
    variant.add_argument("--rp6-dev", action="store_true", help="Update the isolated RP6 dev package")
    variant.add_argument("--release-unsigned", action="store_true", help="Build an aligned production APK for separate signing")
    parser.add_argument("--keystore", type=Path, help="Existing Android debug keystore for an in-place update")
    args = parser.parse_args()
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
                rp6_dev=args.rp6_dev, release_unsigned=args.release_unsigned))
