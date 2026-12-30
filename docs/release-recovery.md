# Release handoff and recovery

Use this runbook only for separately authorized work. The [v0.12.0 APK](https://github.com/EyitoCODE/vita-native/releases/tag/v0.12.0) (code 19) is the historical upgrade baseline. The signed v0.15.29 APK (code 122) passed static and compiler checks; its device and in-place upgrade paths are untested. Keep live updater evidence separate from installation checks.

See the [player upgrade guide](guides/upgrade.md) for backup and rebuild decisions and [TESTING.md](../TESTING.md) for the scope of the checks. The packaging instructions in [Releasing Vita Native](releasing.md) describe the earlier v0.15.0 public source preview.

## Freeze one candidate

Record the following in a private release note. Mark missing evidence **not verified** rather than filling it in from a different APK or QA build.

| Record | What to capture |
| --- | --- |
| Source | Exact commit and clean tree, build profile, pinned runtime and toolchain revisions, SDL/toolkit hashes, and generated runtime-source report |
| Upgrade baselines | Exact installed/distributed production APKs you intend to support: version name/code, package ID, APK SHA-256, signer certificate SHA-256 |
| Candidate asset | Exact signed APK filename, version name/code, production package ID, APK SHA-256, signer certificate SHA-256 and alignment result |
| Contents | Inventory of APK and nested toolkit, component and source notices, corresponding sources, and intended public asset list, including Recompa metadata |
| Results | PC source checks, clean install, signed in-place upgrade, save and build hashes, live or fixture feed checks clearly distinguished, and outstanding Android cases |
| Authorization | Separate decisions on signing, pushing/tagging, staging assets, publishing, and any later incident action |

Freeze and compare the *signed* artifact bytes after signing; the unsigned hash is not the release asset hash. The runtime-source report records the digest of the artifact produced at its packaging step. Preserve that exact input/provenance record alongside the separate signed digest rather than editing the report to fit the signed file. Use the production metadata checker with the exact candidate filename and tag, the post-signing digest, and every supported installed baseline code. Verify the candidate and baseline certificates using `apksigner verify --verbose --print-certs`. See [Android app signing](https://developer.android.com/studio/publish/app-signing) and [Android versioning](https://developer.android.com/studio/publish/versioning).

Stop before publication if the package/version/signer or asset digest disagrees; if notice/source coverage or private-content exclusion is unresolved; or if a save, linked folder, setting, existing build or required launch fails to survive the exact upgrade. Keep signed baselines and the candidate private with their checksums. Use a genuinely spare device and disposable records: a different Android user does not isolate the version of a package installed on that device.

## Before an upgrade

- Close the game and finish any pending storage or title-update recovery.
- Export and verify a ZIP for each save that is needed for the test or migration. Restore a disposable ZIP on a separate test target and compare the extracted save files. A verified export confirms the copy, not a successful restore of every save.
- Keep the verified copy outside the app's private storage. Record linked game and DLC locations, an existing native build, firmware setup and non-default settings separately. A save ZIP does not carry app settings, Android folder grants, trophies, firmware, game files, DLC or native modules.
- Never use an owner's sole save or device as the test source. If the signed candidate or spare device is unavailable, keep the gate open.

## If a release is faulty

| Situation | First action | Recovery path |
| --- | --- | --- |
| Candidate is private or an unpublished draft | Stop there. Keep the known-good published release untouched. | Fix the source, freeze a new candidate and repeat affected checks. Do not publish a placeholder to test the feed. |
| Faulty release is public, not yet installed on a device | Preserve the bad artifact's digest and failure evidence. Warn affected users not to install once that communication is approved. | With separate approval, check the public feed and exact download availability before and after any containment action. The repository's release mutability affects what can be changed. Do not overwrite a published APK in place or reuse its tag as a silent fix. |
| Faulty build is already installed | Do not uninstall, clear data, or force a downgrade. Keep the app's data and any verified save exports. | Prefer a same-package, release-signed fixed build with a higher stable version *and* a higher Android version code than every affected installed build. Reverting source may help, but prove that the repair can open any data the broken release changed. Rehearse exact known-good → faulty → fixed on disposable data before advising an in-place repair. |

A GitHub release change stops no already installed APK. Setting another release as **Latest** is not a reliable way to hide the bad release from Vita Native's list-based updater. Source inspection shows that the v0.12.0 updater skips drafts but can select a newer matching public prerelease; the v0.15.0 updater also filters out prereleases. Check the exact older updater feed for any supported baseline rather than relying on the current app's behavior. See [GitHub's release list API](https://docs.github.com/en/rest/releases/releases#list-releases) and [GitHub release mutability guidance](https://docs.github.com/en/repositories/releasing-projects-on-github/managing-releases-in-a-repository).

The game's interrupted-update recovery is separate from Android APK recovery. It does not offer a way to revert a successfully installed app release or title update.
