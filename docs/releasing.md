# Releasing Vita Native

The public release uses the `dev.vitanative.library` application ID. The RP6 dev build uses the existing isolated test ID `dev.vitanative.releaseaudit` and appears as **Vita Native Dev**. Android gives each install its own data directory and document permissions. Use the in-app save ZIP tools to copy a save for a test.

## Develop on the RP6

1. Make feature changes on a branch based on `main`. Run the [host-side tests](../CONTRIBUTING.md#build-and-test-a-change).
2. Build with the [direct Android builder inputs](building.md#build-on-the-handheld) and add `--rp6-dev` to the command. The output is `build/vita-native-rp6-dev.apk`. Use the same local debug signing key for updates to that dev install.
3. Install with `adb install -r build/vita-native-rp6-dev.apk`. Verify fresh setup or an in-place update as applicable. Exercise the feature and a relevant existing flow on the RP6.
4. Open a PR into `main`. Merge the reviewed source after the checks pass. Prepare the release APK separately from the merged commit.

## Prepare the public artifact

1. Review the repository history, branches, and GitHub artifacts before changing visibility. GitHub can expose existing Actions logs, so include those in the review if present. Confirm the Vita Native source license with the owner. [GitHub visibility guidance](https://docs.github.com/en/repositories/managing-your-repositorys-settings-and-features/managing-repository-settings/setting-repository-visibility)
2. Record the exact versions and source locations of bundled components in the [dependency index](third-party.md). Prepare applicable license notices and corresponding source for the shared runtime and packaged tools, including local patches. Review the enclosed Android toolchain files for redistribution. [Project Nativ licensing](https://github.com/TheLostPantheon/nativ#licence)
3. Set the intended release version in both `app/build.gradle` and `app/src/main/AndroidManifest.xml`, using a version code higher than the previous release. Assemble the direct builder toolkit without `--firmware-crypto` for this release path. Pass `--release-unsigned` to `tools/build_debug.py` for an aligned, non-debuggable APK at `build/vita-native-release-unsigned.apk`.
4. Inspect the exact artifact and its nested toolkit archive before signing. Check for bundled games, generated guest modules or images, firmware, license files from game dumps, key material, saves, and local captures. Record the dependency notices with the artifact.
5. Sign with the owner's chosen release key. Keep the keystore and passwords outside the repository. If the release is an update to an existing production install, verify that Android accepts its certificate. [Android app signing](https://developer.android.com/studio/publish/app-signing)

```sh
apksigner sign --ks "$VITA_NATIVE_RELEASE_KEYSTORE" \
  --out build/vita-native-release.apk build/vita-native-release-unsigned.apk
apksigner verify --verbose --print-certs build/vita-native-release.apk
```

6. Test that signed artifact on a clean install and, where supported, an update. Run setup, build from user-provided inputs, launch, and save and reload. Test a representative retail game outside the previously tested US titles before making regional compatibility claims.
7. Draft the GitHub prerelease against the tested commit. Attach the signed APK, its SHA-256 checksum, and applicable notices or source links. Publish after the owner signs off on the license, the artifact, and repository visibility.
