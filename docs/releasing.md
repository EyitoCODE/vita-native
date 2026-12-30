# Releasing Vita Native

> **Version scope** — The checked-in app, portable tests and tools now reflect v0.15.29 (code 122). The historical v0.15.0 preview (code 25) commands, upgrade gate and firmware-only profile below are retained for reference; do not use them to package v0.15.29. A complete production packaging recipe is not yet available from this checkout alone. The public download remains [v0.12.0](https://github.com/EyitoCODE/vita-native/releases/tag/v0.12.0) (code 19).
>
> The candidate remains unpublished. Confirm its exact source, relink materials, component terms and notices before any distribution decision. Publication requires separate approval. See [test coverage](../TESTING.md) and the [player guides](guides/README.md).

The public release uses the `dev.vitanative.library` application ID. For an explicitly authorized RP6 dev run, use the existing isolated test ID `dev.vitanative.releaseaudit`, which appears as **Vita Native Dev**. Android gives each install its own data directory and document permissions. Use the in-app save ZIP tools to copy a save for a test.

## Develop on the RP6

1. Make feature changes on a branch based on `main`. Run [source checks](../TESTING.md#source-checks) before review. Reserve signed package and device checks for the authorized final release candidate. Test affected features together and repeat affected checks after any candidate changes.
2. Build with the [direct Android builder inputs](building.md#build-on-the-handheld) and add `--rp6-dev` to the command. The output is `build/vita-native-rp6-dev.apk`. Use the same local debug signing key for updates to that dev install.
3. Install with `adb install -r build/vita-native-rp6-dev.apk`. Verify fresh setup or an in-place update as applicable. Exercise the feature and a relevant existing flow on the RP6.
4. Open a PR into `main`. Merge the reviewed source after the checks pass. Prepare the release APK separately from the merged commit.

## Prepare the public artifact

1. Review the repository history, branches, and GitHub artifacts before changing visibility. GitHub can expose existing Actions logs, so include those in the review if present. Confirm the Vita Native source license with the owner. [GitHub visibility guidance](https://docs.github.com/en/repositories/managing-your-repositorys-settings-and-features/managing-repository-settings/setting-repository-visibility)
2. Record the exact versions and source locations of bundled components in the [dependency index](third-party.md). Prepare applicable license notices and corresponding source for the shared runtime and packaged tools, including local patches. Review the enclosed Android toolchain files for redistribution. [Project Nativ licensing](https://github.com/TheLostPantheon/nativ#licence)
3. Set matching versions in both `app/build.gradle` and `app/src/main/AndroidManifest.xml`. Read the Android version code from each exact production APK that this release must upgrade, and pass each code with a separate `--previous-version-code` flag. Unsigned production assembly refuses a missing baseline or a candidate code that is no higher than the highest supplied code. It also checks the version in the generated APK before signing. This does not discover older releases or verify the signer. Build the distribution profile documented for the candidate, then pass `--release-unsigned` to `tools/build_debug.py` to produce the aligned, non-debuggable APK. Use the [v0.15.0 production distribution profile](#0150-production-distribution-profile), not an old candidate or a debug APK.
4. Inspect the exact artifact and its nested toolkit archive before signing. Check for bundled games, generated guest modules or images, firmware, license files from game dumps, key material, saves, and local captures. Record the dependency notices with the artifact. On an authorized firmware-only candidate, run the following offline inventory and save its report under a new filename. Omit the firmware-only flag for other documented distribution profiles. The tool flags suspicious member categories and QA markers, but does not replace manual review or license/source checks.

```sh
python tools/inventory_apk.py build/vita-native-release-unsigned.apk --release-content --firmware-only --report build/release-content-inventory.json
```

5. Sign with the owner's chosen release key. Keep the keystore and passwords outside the repository. If the release is an update to an existing production install, verify that Android accepts its certificate. [Android app signing](https://developer.android.com/studio/publish/app-signing)

```sh
apksigner sign --ks "$VITA_NATIVE_RELEASE_KEYSTORE" \
  --out build/vita-native-release.apk build/vita-native-release-unsigned.apk
apksigner verify --verbose --print-certs build/vita-native-release.apk
```

6. Test the signed APK on a clean install and over the previous release with `adb install -r`. Before updating, record a linked Vita3K folder, a non-default per-game preference, and a built game with a known save. After updating, verify the same folder opens, the preference survives, the existing game launches, and the save reloads. Export a ZIP before and after when comparing save contents. Test a representative retail game outside the previously tested US titles before making regional compatibility claims.
7. Keep candidates private or in an unpublished draft. A matching public prerelease can be offered by the older v0.12.0 updater even if GitHub does not mark it Latest. The v0.15.0 updater skips draft and prerelease entries and requires the GitHub APK asset digest. For a stable release, use a matching tag and signed asset name, and attach the SHA-256 and applicable notices and source files. See the [release handoff and recovery runbook](release-recovery.md) before publishing; get authorization separately.
8. Attach the root [`recompa.json`](../recompa.json) alongside the signed APK on every public release. Validate changes against the [Recompa schema](https://recompa.app/schema/recompa.json). Keep the `recompa` repository topic so the catalog can discover the release. [Recompa publishing guide](https://recompa.app/sdk/)

## 0.15.0 upgrade gate

The production Muramasa profile must retain the installed stock module name `libvitanative_muramasa.so`. An isolated profile with the title-ID-based module name is not interchangeable, even if the game-data stamp matches. Production assembly now rejects that mismatch.

Follow the [release handoff and recovery runbook](release-recovery.md) for evidence to retain, when to stop, and how to recover without removing installed saves.

The upgrade baseline is the published [v0.12.0 APK](https://github.com/EyitoCODE/vita-native/releases/tag/v0.12.0), version code 19. Do not use a v0.13.0 or v0.14.0 development build as a substitute. Freeze the merged source commit and run source and patch-catalog checks before building. Check the production APK's package, release metadata, signer, 16 KiB alignment, SHA-256, bundled inputs, and applicable notices. Test both a clean install and the direct update before publishing. Keep the GitHub release as a draft until sign-off; a public prerelease can be selected by the v0.12.0 updater.

Verify the frozen production APK and its signer against the exact previous APK. Use a genuinely spare device with a disposable save, linked game folder, non-default setting and existing playable build. A second Android profile does not isolate the production APK version. Record the before/after hashes and confirm the existing game launches and loads the disposable save after upgrading. If the release key or spare device is unavailable, leave this gate unverified. Source checks or a separately signed QA APK cannot verify a production update.

## 0.15.0 production distribution profile

**Historical v0.15.0 target** — A single ARM64 builder APK named `vita-native-0.15.0.apk`, package `dev.vitanative.library`, version code 25, with the reviewable firmware-only toolkit. Keep the production runtime/profile compatible with existing stock builds. The production updater baseline is the signed v0.12.0 APK, code 19.

| Surface | Historical v0.15.0 target |
| --- | --- |
| Firmware | Official 3.74 downloader and PUP import, compatible prepared ZIP, and separately verified linked firmware. No bundled PUP or prepared firmware. |
| Base game inputs | Supported extracted game data / ZIP with a usable ARM ELF from the exact game edition. A linked Vita3K root can discover titles; document what the frozen APK accepts rather than promising every installed Vita3K title works. |
| Excluded unless separately reviewed and documented | Optional game-package, PFS and local game-license processing, device-only QA flags, and test artifacts. Don't assume local functionality is distributed. |
| Distribution files | Exact signed APK and SHA-256, `recompa.json`, applicable notices, and corresponding source archives matching the packaged artifact. |

Build the firmware-only toolkit from a fresh output directory, intentionally exclude optional game-license processing, and inventory both the APK and nested toolkit. Keep the exact signed SHA-256, signer SHA-256, source commit, runtime inputs, packaged dependency versions, and device-validation evidence together. Record the supported input choices from a real clean install. The [publication handoff](releases/v0.15.0-handoff.md) lists the final checks and [third-party.md](third-party.md) records dependency sources.

Validate final release metadata with the production tag and the public baseline:

~~~sh
python tools/check_release_metadata.py build/vita-native-0.15.0.apk --tag v0.15.0 --previous-version-code 19
~~~

The [v0.13.0 candidate notes](https://github.com/EyitoCODE/vita-native/blob/899798ac2f939fac398fe6934668a13e02a48d7e/docs/releasing.md#public-0130-rc4-distribution-profile) are retained for history only. The v0.13 and v0.14 development APKs and source archives are not substitutes for v0.15.0 release assets.
