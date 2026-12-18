# Releasing Vita Native

The public release uses the `dev.vitanative.library` application ID. For an explicitly authorized RP6 dev run, use the existing isolated test ID `dev.vitanative.releaseaudit` and appears as **Vita Native Dev**. Android gives each install its own data directory and document permissions. Use the in-app save ZIP tools to copy a save for a test.

## Develop on the RP6

1. Make feature changes on a branch based on `main`. Run [source checks](../TESTING.md#source-checks) before review. Reserve signed package and device checks for the authorized final release candidate. Test affected features together and repeat affected checks after any candidate changes.
2. Build with the [direct Android builder inputs](building.md#build-on-the-handheld) and add `--rp6-dev` to the command. The output is `build/vita-native-rp6-dev.apk`. Use the same local debug signing key for updates to that dev install.
3. Install with `adb install -r build/vita-native-rp6-dev.apk`. Verify fresh setup or an in-place update as applicable. Exercise the feature and a relevant existing flow on the RP6.
4. Open a PR into `main`. Merge the reviewed source after the checks pass. Prepare the release APK separately from the merged commit.

## Prepare the public artifact

1. Review the repository history, branches, and GitHub artifacts before changing visibility. GitHub can expose existing Actions logs, so include those in the review if present. Confirm the Vita Native source license with the owner. [GitHub visibility guidance](https://docs.github.com/en/repositories/managing-your-repositorys-settings-and-features/managing-repository-settings/setting-repository-visibility)
2. Record the exact versions and source locations of bundled components in the [dependency index](third-party.md). Prepare applicable license notices and corresponding source for the shared runtime and packaged tools, including local patches. Review the enclosed Android toolchain files for redistribution. [Project Nativ licensing](https://github.com/TheLostPantheon/nativ#licence)
3. Set matching versions in both `app/build.gradle` and `app/src/main/AndroidManifest.xml`. Read the Android version code from each exact production APK that this release must upgrade, and pass each code with a separate `--previous-version-code` flag. Unsigned production assembly refuses a missing baseline or a candidate code that is no higher than the highest supplied code. It also checks the version in the generated APK before signing. This does not discover older releases or verify the signer. Build the distribution profile documented for the candidate, then pass `--release-unsigned` to `tools/build_debug.py` to produce the aligned, non-debuggable APK. The public 0.13.0 RC4 profile is specified below; do not substitute the optional local builder profiles.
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

## Public 0.13.0 RC4 distribution profile

RC4 enables official firmware download and preparation. Use the reviewed firmware-only toolkit: pass `--firmware-crypto` and explicitly pass `--no-game-license` in a fresh toolkit directory. Verify the firmware marker and absence of optional PKG/PFS/license handlers before signing. The app downloads the official 3.74 PUP and checks its pinned size and SHA-256 before extraction. Prepared ZIP and linked firmware remain supported. RC3 is the archived ZIP-only fallback and has a different APK checksum. Do not reuse a toolkit built with the older full-input flags.

The proposed public asset set is the exact signed `vita-native-0.13.0.apk` and its SHA-256 file, `runtime-source-0.13.0.tar.gz`, `capstone-5.0.9-source.tar.gz`, `pycryptodome-3.23.0.tar.gz`, `included-notices.zip`, and the reviewed `recompa.json`. Do not upload staging folders, test APKs, logs, generated signatures, firmware, games or saves. Verify the exact asset set, corresponding source, and redistribution scope for the additional firmware component inputs before attaching it to a draft. The separate firmware QA preview validated the download-to-gameplay path; do not report that as a device test of the signed RC4 APK. Retargeting the draft, pushing or tagging source, attaching assets, and publishing are separate steps; none is implied by a local review.

## 0.13.0 stabilization gate

Freeze the exact source snapshot, native runtime, builder toolkit, and signed APK hash. Keep the public 0.12.0 and private 0.2-r2 baselines distinct. Existing smoke checks are useful diagnostics, not a pass for a different artifact. Do not stage an asset from an unreviewed working tree.

Before staging the stable release, verify the production package, version, filename, and catalog pattern locally. An APK renamed from 0.2 does not pass. Supply the frozen checksum when it is recorded:

```sh
python tools/check_release_metadata.py build/vita-native-0.13.0.apk --tag v0.13.0 --previous-version-code 19 --previous-version-code 20
```

Also verify the release signer and alignment, and review the nested archive and distribution notices. Use a separate device for the exact 0.12.0 upgrade. A second Android user isolates app data, not versions of the same APK. Check fresh setup and folder-picker cancellation, durable access to an empty test folder, settings navigation, offline startup, and a cold start after upgrading. Compare one recorded non-default preference and existing folder access before and after. Before publication, test 0.12.0 update selection against fixture metadata for the exact signed asset, and verify the installed baseline, version code and signer separately. The unmodified 0.12.0 updater reads the public GitHub feed; a private draft, a fixture result, and an ADB install do not verify the live updater. Run the live smoke test only after separately authorized publication, on a spare device still running the public 0.12.0 APK. On disposable data, cancel the Android install prompt once, then retry and verify the installed APK hash, linked folder, preference, existing build and save. Do not publish a test tag just to exercise the updater.

Run the final [release checks](../TESTING.md) on the frozen signed APK in the authorized pre-release window. If a check fails, fix it and rerun affected checks; if it was not run, say so. Do not claim older Android, Mali, regional compatibility, improved pacing, or save preservation from app-only checks. Do not present an app-only candidate as a stable gameplay release while required runtime checks are deferred.
