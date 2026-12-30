# Release testing handoff

**Version scope** — The [v0.12.0 APK](https://github.com/EyitoCODE/vita-native/releases/tag/v0.12.0) (code 19) is the historical upgrade baseline. The signed v0.15.29 APK (code 122) passed static package, signature and compiler cross-checks. No device or in-place upgrade test was run on build 122. The [recorded device checks](CHANGELOG.md) apply only to local builds 119–121. See the [player upgrade guide](docs/guides/upgrade.md) for backups and older-build review.

**Public source tests** — The source tree now includes the v0.15.29 (code 122) reviewable app, synthetic tests and portable tools. Some earlier packaging instructions and checks are historical; they do not establish a complete production APK or device qualification. The [RP6 signed recovery test](docs/reviews/2026-12-17-rp6-signed-upgrade.md), [isolated Tab S9 smoke test](docs/reviews/2026-12-17-isolated-v015-android-smoke.md) and [archived publication handoff](docs/releases/v0.15.0-handoff.md) belong to that earlier work. Track live updater behavior separately from CI and ADB installs.

For an authorized candidate, fill out the [release handoff and recovery runbook](docs/release-recovery.md) before any signing or publication checks. Do not clear app data, uninstall a production package, or force a downgrade to test recovery.

## Source checks

The **Check Vita Native source** and **Check community patches** GitHub workflows both run on pull requests to, and pushes on, `main`, `develop/v0.15.0`, and `develop/v0.15.0-pr-integration`. Neither workflow filters by changed paths. The catalog workflow only checks static catalog and Android asset consistency. The source workflow runs the Python and Java host suites, including synthetic patch fixtures. It compiles app sources and resources against API 35 and checks source version metadata. It uses synthetic fixtures; no APK, release key, game dump, firmware or device is needed.

Run the same checks with Python 3.11+, JDK 17 on PATH, Android SDK platform 35 and build-tools 35.0.0:

```powershell
python -B tools/host_checks.py --android $env:VN_ANDROID_JAR --build-tools $env:VN_BUILD_TOOLS
```

Linux CI uses a C compiler and a virtual display for the Tk fixtures and rejects skips with `--require-all`. Windows or a machine without a graphical display can report local fixture skips. The updater test is compiled here but run on Android in batch 1. Signing, installation, upgrades and gameplay are separate release gates.

## Controller mapping review

With disposable profile and game settings, create shared assignments manually and confirm they appear in the review. Capture a button already in use, confirm the preview names every affected action, cancel, then repeat and apply. Verify no writes on cancel, only scoped changes on Apply, and an unused button still saves without a conflict dialog. Test reconnect and game input separately; the capability snapshot is not evidence of live touch contacts. See the [controller mapping follow-up](docs/reviews/2026-12-17-controller-mapping-followup.md).

## Library selection extraction

Host fixtures exercise exact-ID ordering, scanned data winning over queued placeholders, conditional ownership checks, and regional labels remaining visible when sibling titles are filtered out. On the final Android pass, verify touch and D-pad focus through filters, catalog refresh, queued-only titles and exact shortcut launch. See the [library selection follow-up](docs/reviews/2026-12-17-library-selection-followup.md).

## Regional library view

On Android, use disposable entries with matching names and different title IDs, including two IDs from the same region. Change the region while using Built/Unbuilt and My games only. Verify clear filters resets region and build state but preserves My games only. Check portrait, landscape, large text, rotate with a region selected, and use an exact external launcher shortcut while another region is selected. Compare save locations for both editions. See the [region filter follow-up](docs/reviews/2026-12-17-region-filter-followup.md).

## Update staging and recovery space

In a disposable Android title, compare update confirmation with game data internal and with data on a removable drive. Check that the known copy-plus-PKG subtotal appears only for internal game data and only when both sizes are known. Recovery files should be labeled as already occupying space, with no promise of post-update rollback. Verify a pending update journal, unreadable files, and unavailable provider sizes produce unknowns rather than zeroes. See the [storage follow-up](docs/reviews/2026-12-17-build-storage-followup.md).

## QA compiler memory in timing reports

On the isolated cold-build QA variant only, enable its existing cold-profile and peak-memory options and run a disposable cold build. Verify the report includes an aggregate RSS peak, complete/total sample count, and time spent sampling. Check a warm/no-work case and a normal build without sampling. Do not compare these numbers to whole-app or linker memory. See the [QA memory follow-up](docs/reviews/2026-12-17-compiler-memory-followup.md).

## Compiler cache miss counts

In a disposable build, compare cold and warm build timing reports. Missing, invalid and unreadable object counts should sum to the number compiled when the cache was available; cached objects should not count as misses. The copied report must omit paths, object names and cache keys. Older toolkits and early failures may not have these counts. See the [compiler cache reporting follow-up](docs/reviews/2026-12-17-compiler-cache-counts-followup.md).

## Verified save ZIP export

On Android, export an existing disposable local backup to a new file using the picker. Verify the app only reports success after reopening it, and restore it into disposable storage to compare save files. Test a read-denied or disconnected provider and a failed write. The app must not claim success, change the local backup/live save, or delete the selected external document if verification fails. See the [save export verification follow-up](docs/reviews/2026-12-17-verified-save-export-followup.md).

## Read-only profile comparison

In two disposable Vita Native profiles set different game volumes, the same render scale with one explicit choice, and different per-game overrides for a title. Compare profiles from Users. Confirm the value and source differences are distinguished and per-game settings do not appear. Verify the active profile, both preference files, and device-wide build preferences remain unchanged. See the [profile comparison follow-up](docs/reviews/2026-12-17-profile-comparison-followup.md).

## Frontend shortcut handoff

Preview a shortcut and export both file types for a disposable installed title. Check the ID filename, profile explanation and unchanged payload. Try warm and cold launch, an unavailable drive, a renamed marker, and a failed first library scan. A failed first scan should explain how to retry without launching later from the stale request; an already-installed title should not wait on catalog discovery. Verify the launcher uses stock Play and the active profile for hosted games. See the [frontend shortcut follow-up](docs/reviews/2026-12-17-frontend-preview-followup.md).

## Per-game Free Space preview

With two disposable titles, create eligible graphics cache for both and keep a current-boot scratch workspace for only one. Check that opening the other game's cleanup does not report the first title's held workspace or show the shared compiler cache. Confirm app-wide Free Space still lists eligible items across games. Exercise per-game delete-all only after checking the title and size; compare hashes for both games' saves, DLC, playable outputs, and the unrelated cache. See the [Free Space scope follow-up](docs/reviews/2026-12-17-free-space-scope-followup.md).

## Build queue wait reasons

On Android, queue a disposable build with charger-only and a start window enabled while unplugged and outside the window. Check that the first queued row, queue summary, and build status explain both conditions. Plug in outside the window and verify only the window remains. Test a window crossing midnight and equal start/end times. A running job should not stop when unplugged or when its window closes. See the [queue schedule follow-up](docs/reviews/2026-12-17-queue-start-window-followup.md).

## Larger library text

Use a small handset or handheld at 130%, 150%, and 200% Android system font size in both orientations. Verify filters, Add / Build, game title, status, and selected game actions wrap without clipping and both actions remain reachable by scrolling. With a controller check filter switching, top and bottom card boundaries, returning from Play through Game settings to the selected card, and selection after rotating. Recheck the normal-size landscape rail. See the [library text follow-up](docs/reviews/2026-12-17-library-large-text-followup.md).

## Community report metadata

On Android, open Community compatibility with a legacy cache and while offline. Old rows should still open their issues and show an unavailable issue date. A failed refresh must leave counts and the last successful fetch intact. After an explicit successful refresh, confirm a search miss still shows the saved total and issue dates are labeled separately from the fetch date. See the [community report follow-up](docs/reviews/2026-12-17-community-report-dates-followup.md).

## Build screen accessibility

On the final QA build, use TalkBack through game-file copy and native compilation. Confirm each new step is announced without repeated announcements of changing bytes, worker counts or elapsed time. Details should remain reachable by swiping. Check Pause, Resume, Cancel, completion and an actionable failure, and confirm controller focus stays put. See the [build accessibility follow-up](docs/reviews/2026-12-17-build-accessibility-followup.md).

## Setup trophy reporting

With a disposable linked Vita3K user, check a first import, then let a previously unresolved set become available and reopen setup. The latest check should count only new work and keep the across-runs totals separate. An unchanged repeat leaves local trophy bytes intact and plays no trophy sound. Verify an unreadable source is not shown as empty, and that a different profile never shows the first profile's totals. See the [trophy reporting follow-up](docs/reviews/2026-12-17-trophy-reporting-followup.md).

## Packaged content inventory

Run the local APK inventory on the exact candidate before signing. For a firmware-only builder, require both the release-content and firmware-only checks. An isolated QA APK with candidate patch assets must fail the release-content check. Inspect remaining dependencies and sources manually; no inventory result verifies the APK signer, license compliance, game compatibility, or device upgrade. See the [release APK inventory follow-up](docs/reviews/2026-12-17-apk-inventory-followup.md).

## Generated runtime source report

Hosted APK assembly writes a sibling runtime-sources JSON file. Check its APK SHA-256 against the actual artifact and compare its reported exporter revision and SDL archive hash to the pinned build inputs. If a rewrite fails, read the named step, file and expected versus actual anchor count before editing the generator. The report records generated Java and schema inputs; it does not attest to the origin of a prebuilt native runtime. See the [runtime template follow-up](docs/reviews/2026-12-17-runtime-template-followup.md).

## Packaged APK manifest

The PC packager reads the generated binary AndroidManifest.xml and stops before signing if the app ID, version, launcher/provider, private gameplay components, or build service do not match the chosen variant. Production unsigned assembly also requires an explicit list of upgrade baseline codes. See the [APK version follow-up](docs/reviews/2026-12-17-version-metadata-followup.md). It also checks that each declared class compiled. The manifest tests cover launcher-only, hosted, builder, and release-shaped configurations, including wrong process and exported-state fixtures. See the [generated manifest review](docs/reviews/2026-12-17-packaged-manifest-followup.md). This is not an Android launch or upgrade test.

## Recovery checks for the development candidate

Use synthetic patch packs and disposable game/save data in a separately authorized QA profile. Compare stock and patched save hashes before and after each case. The production-signed upgrade is a separate check and is parked.

- **Patched Play:** press Home during verification, then return. The canceled verification screen should not remain open. Retry from the title and verify a fresh preparation; after successful dispatch, the game should still receive its one-use ticket.
- **Local patch recovery:** on a disposable profile, open the patch menu with a truncated synthetic pack or stale selection. Cancel must preserve the original state. Confirmed recovery must preserve the damaged file and original selection as private recovery copies, leave other profiles alone, and require a fresh selection and verification before any patched launch. Confirm stock Play is still available.
- **Compiler cache:** keep an untouched completed cache entry beside a damaged test entry. The valid object should be reused, only the invalid object rebuilt, and the build should still report an unrelated real failure without an automatic second link attempt.
- **Local restore preview:** in a disposable hosted title, choose a local backup with one replacement, addition, removal and unchanged file. Check the four counts, then cancel and compare save hashes. Repeat and change either the current save or selected backup before confirming; restore must refuse and leave the live data intact. Confirm an unchanged preview, compare the restored bytes, and open the automatic safety copy to verify that it holds the prior bytes. External ZIP import still uses its separate flow.
- **Automatic-backup status:** in the isolated QA app use disposable saves. On the title's Saves page verify no confirmed backup, a pending request, then a new local timestamp after quitting the game. Check that a manual or linked-folder backup does not change the automatic timestamp, and that another title retains its own status.
- **Interrupted queue:** queue two disposable jobs, then stop only the QA app with one waiting and one active. Reopen the app, inspect recovery in the build queue, and confirm no work restarts by itself. Reopen the explicit setup or patch-selection path; confirm a removed or completed job is not offered as interrupted work.

## Diagnostics and update checks

First use the host fixtures. In a future authorized Android QA pass, check failure and recovery of foreground updates without sending unnecessary requests. Verify the compatibility preview can be canceled and opens the expected share or GitHub draft without posting. In the HUD CSV, confirm undersampled low-FPS cells are blank and schema 2 adds the expected columns after the original fields. With a disposable test title, exercise an artificial active 501 ms stall, an explicit hold and resume, and Home and return. The completed active stall must count; pause/background time must not. On a delayed HUD poll with more than 127 new flips, check the loss counter without inferring timings for missing intervals. Also verify that exporting while held preserves the last continuous guest segment and that resume starts a new one. See the [HUD stall follow-up](docs/reviews/2026-12-17-hud-stalls-followup.md). Guest flips are not display presentation samples.

## Build storage placement and estimates

Use an isolated update-capable Android build to check a first import to internal storage, a first import with a directly linked drive, a rebuild of prepared data, and an update when the installed game lives on a different drive from the selected folder. Confirm the build screen distinguishes internal compiler storage, the actual game-data location, and the temporary update PKG. A disconnected mount or incomplete scan must not look like zero bytes or a successful internal fallback. Confirm that canceling the build prompt does not write to either drive, and compare any displayed copy estimate with the prepared game's logical file sizes. See the [build storage follow-up](docs/reviews/2026-12-17-build-storage-followup.md).

## Patch plan revisions and draft status

In an isolated Android profile with a disposable hosted build and synthetic packs, verify the plan shows both revision fields and the target checksum prefix. Toggle an overlapping patch and a compatible patch to check conflict and unsaved labels. A previously built mix must not be shown as current while the checkboxes describe a different draft. After **Verify and save**, use **Check and play patched** with an exact, missing, stale, and corrupted cached build; only the exact build should launch. Confirm stock Play and saves are unchanged.

## Optional compatibility report context

In an isolated Android app with a prepared hosted game, open a compatibility preview. The basic report must be unchanged until **Include current stock game, runtime, and graphics settings** is checked. Confirm that checking adds only the reviewed technical fields, unchecking removes them, and Cancel does not share anything. Verify the same preview text is passed to the chosen share sheet or GitHub draft without submitting a test report. Check unknown runtime and custom-driver revisions as well as build/launch failures. See the [compatibility context follow-up](docs/reviews/2026-12-17-compatibility-context-followup.md).

## Game update metadata preview

On an isolated update-capable build, select a same-region update, an older or equal update, a different edition, and a package from a streaming document provider. Verify that the prepared title revision comes from local metadata, the selected update remains advisory, and an unreadable candidate is marked unknown. Queue a disposable update, cancel or interrupt it, and confirm the preview does not report staged files as installed. On a successful test update the installed revision should refresh. Verify saves and DLC separately; do not run a production upgrade for this source check.

## Copyable build timings

On a later authorized isolated Android build, use **Review build timings** after a completed cold build, a warm rebuild, and an early build failure. Verify the queue time, reached stages, and primary compiler object/link timings and cache counts when measured. Confirm that declining the dialog leaves the clipboard unchanged, Copy shares only the preview, and the summary disappears when a new build starts or the app process restarts. Do not upload or attach raw logs to test this action. See the [build diagnostics review](docs/reviews/2026-12-17-build-diagnostics-followup.md).

## Per-game settings source labels

In an isolated Android profile, set an output or input setting at profile level. Check a title with no entry and one with an explicit value equal to the profile choice. Change the profile setting and verify that only the inheriting title follows it. In the overridden title, choose **Use profile default**, verify the source label updates, then change the profile again. Also check a fixed-frame-rate title, an unavailable frame-generation engine, and a legacy dimensions pair with one field set for the game. Repeat with controller focus and large text. See the [settings-source review](docs/reviews/2026-12-17-settings-source-followup.md).

## Scoped settings reset and undo

In an isolated Android profile, set both a profile default and a per-game override. Preview and cancel a profile section reset; neither value should change. Then confirm a profile reset and check the game override and shared charging schedule are unchanged. Use the immediate Undo action to restore the cleared profile value. In separate cases reset one title and explicitly reset all game overrides; verify the profile defaults, other profiles, and saves remain untouched. Confirm that a changed setting causes a stale preview or undo to stop rather than overwrite it. The Android dialog and controller flows remain unverified until device QA.

## German build and patch UI

Source checks verify that German and default resource keys, format arguments, and singular/plural forms match. On the next authorized Android QA build, set the app language to German. Check pause, resume, CPU temperature (including decimal formatting and the unavailable state), the patched-launch verifier, and patch-plan repair with one and multiple damaged files. In a small window with large text, verify wrapped buttons, controller focus, and that Cancel leaves the selection intact. See the [localization review follow-up](docs/reviews/2026-12-17-localization-followup.md).

## Library folder status

In an isolated profile, compare a genuinely empty linked folder, a provider still returning results, and an unavailable folder or disconnected drive. With **My games only** and no visible cards, only a completed scan should say there are no linked or installed games. Verify the retry and folder-settings shortcuts with controller focus, and confirm that an already discovered or installed title remains usable when other locations are unavailable. Reconnect and refresh without removing or replacing the original folder link. See the [library folder-status follow-up](docs/reviews/2026-12-17-library-folder-status-followup.md).

## Relink one source folder

In the isolated Android QA app, link two disposable game folders. Rename or move the default folder outside Vita Native, then open **Folders → Manage linked folders**, select its original link, and choose a replacement. Test Cancel at the picker and preview, choosing a folder without access, selecting an existing duplicate, renewing the same folder, and confirming its new location. The original link must stay until the replacement is confirmed and readable, and only its slot should change. Verify persistence after restart and confirm that no game, save, or build bytes moved. See the [folder relink follow-up](docs/reviews/2026-12-17-folder-relink-followup.md).

## Library cover-art rescan model

Run the PC model with JDK 17. It creates and removes synthetic fixtures inside the benchmark build directory, not the game library:

```powershell
New-Item -ItemType Directory -Force build/cover-bench-classes | Out-Null
$j = 'app/src/main/java/dev/vitanative/library'
javac -d build/cover-bench-classes "$j/StreamReads.java" "$j/CatalogIconCache.java" tools/benchmarks/LibraryArtworkBench.java
java -cp build/cover-bench-classes dev.vitanative.library.LibraryArtworkBench build/cover-art-benchmark
```

The [cover-art review follow-up](docs/reviews/2026-12-17-library-artwork-followup.md) distinguishes this model from an Android document provider or a UI performance test.

## Evidence to collect

Record the candidate revision and APK hash, runtime and builder versions, device, OS, driver revision, game region and update, settings, scene, observations and unresolved failures. Keep sensitive logs local. Mark unavailable devices unverified.

## Six release test batches

Use one frozen release candidate for all six batches in the authorized pre-release window. Package the updated builder and regenerate guest modules first. Record the exact source snapshot including local changes. Stop dependent work on a blocker. If the candidate changes, record the new hash and repeat affected batches and their dependent checks before release.

| Batch | Scope | Suggested automation and manual review |
| --- | --- | --- |
| 1. Host and package | Run tests/test_compile_guest.py and the BuildArchiveTest, HostedSavesTest, GameUpdateRecoveryTest, HostedBuildPublicationTest, StorageCopyTest, FirmwareArchiveTest, BuildFeedbackTest, BuildAttemptTest, BuildTimingsTest, GuestGenerationCacheTest, UpdateReleaseTest, VitaDumpTest and SettingsValuesTest Java programs. Check package contents, ABI, signature and alignment. | Wrap existing programs and package checks in a local runner. Stop on failures or missing prerequisites. |
| 2. ARM64 correctness | Cover the item 41 cases below, normal and ThinLTO builds, training, profile reuse and cold versus incremental builds. | Add generated fixtures comparing optimized and reference CPU state, memory and dispatch. Record which fast paths were actually emitted. |
| 3. Storage and builds | Use disposable data for existing and new storage roots, imports, firmware, licenses, regional editions, updates, DLC, queue recovery, backup and restore. | Script fixture setup and file comparisons. Manually exercise Android folder grants, cancellation and disconnected storage. |
| 4. Library and gameplay | Cover frontends, covers, profiles, save isolation, input, audio, gyro, capture and lifecycle. | Automate launch intents and crash collection. Check physical controls, sound, motion and recorded media on the handheld. |
| 5. Graphics and pacing | Repeat a fixed RP6 scene with identical driver and power settings. Start with interpolation off, then each engine. Cover cold and warm shaders, scaling, overlay, driver fallback and sustained load. | Script timing summaries and thermal sampling. Separate real and presented frames. Manually judge hitching, artifacts and responsiveness. |
| 6. Release review | Check clean installation and upgrade with disposable saves, offline restart, recovery and the linked release checklist. | Compare hashes and results, flag missing hardware coverage and review failures. Keep publication separate and explicitly authorized. |

## Build backup compatibility

Newly compiled builds record the selected executable (including an ELF sidecar), game metadata, and the exact linked runtime. Restore rejects a new backup when any differ. Older same-install backups still use their original executable and selected update metadata checks; they cannot establish which runtime or sidecar produced the build. Rebuild to create a backup with the stronger checks.

## Local runner

[release_checks.py](tools/release_checks.py) and [release_arm64.py](tools/release_arm64.py) are the final-release runner. Run the device batches only after explicit authorization; preflight diagnostics do not replace the final run. Use a trusted, signed production APK already installed on a disposable device profile with no personal saves. Pass the non-owner Android user ID with `--user`. For batches 3–6 that user must be in the foreground. The runner does not install, uninstall, clear data, switch Android users or publish. Batches 1 and 2 push temporary test code to the shell scratch directory and remove their own files afterward. Batch 4 launches the selected title; batches 4 and 5 require separate gameplay authorization and `--allow-gameplay`.

Use Python 3.11+, JDK 17 and adb on PATH, recent Android build tools with 16 KiB alignment support, the build's android.jar and Android NDK clang. Set the environment variables below to the APK path, device serial, build-tools version directory, android.jar file and clang executable. Run one batch at a time from the repository. The example uses Muramasa.

~~~powershell
$common = @('--authorized-release', '--apk', $env:VN_APK, '--serial', $env:VN_SERIAL, '--user', $env:VN_QA_USER, '--title', 'PCSE00240')
python tools/release_checks.py 1 @common --build-tools $env:VN_BUILD_TOOLS --android $env:VN_ANDROID_JAR
python tools/release_checks.py 2 @common --clang $env:VN_CLANG
python tools/release_checks.py 3 @common
python tools/release_checks.py 4 @common --allow-gameplay
python tools/release_checks.py 5 @common --allow-gameplay --seconds 30
python tools/release_checks.py 6 @common
~~~

For PC-only diagnostics, use `python tools/release_checks.py 1 --authorized-release --host-only --apk $env:VN_APK --build-tools $env:VN_BUILD_TOOLS --android $env:VN_ANDROID_JAR`. This uses no ADB and puts results in a separate report; exit 2 means Android or another required check was skipped, not a release pass.

For this isolated QA path, use the separately built **Vita Native Test** APK with an explicit `--qa-package dev.vitanative.v015auditqa` in batches 1–5. Confirm the APK identity and digest first, and use the existing disposable QA user. These results are separated from production by package and are not upgrade or release approval; batch 6 refuses QA packages.

Batch 3 generates disposable A/B/C and wrong-title archives. Verify A was preserved after wrong-title rejection, export B, prove that C became active, then restore the app-exported B and check a fresh export for the exact B bytes. Give a different external export path for each step; never use the input fixtures as exports. Batch 5 optionally saves a chronological CSV and SVG per mode with `--save-frame-traces`. These are presented frames from the selected game surface, not guest frame times; unavailable or discontinuous samples fail rather than producing a graph.

For a guest-render baseline, enable the FPS overlay, hold the exact test scene steady, then open the Android game menu, then **Capture & diagnostics → Export guest frame times**. This CSV is a bounded, chronological run of guest flips, not panel presentation or the once-per-second performance summary. Restart the sample after an overlay change, a display/lifecycle interruption, or changing scenes. Keep game revision, runtime, resolution, frame-generation mode, driver, scene, power state and sample window in the report. Do not infer display pacing from missing SurfaceFlinger data.

For **Settings → Library → Space**, verify that Cancel leaves a selected item untouched, deleting one game’s graphics cache preserves the others, and bulk cleanup leaves stock and patched Play, saves, DLC, firmware, and backups intact. Current-boot and unverified compiler workspaces remain protected; do not reboot a QA device just for this test without authorization. Host fixtures cover prior-boot workspace deletion, side-by-side active/legacy folders, and path/symlink boundaries.

Enter pass, fail or skip followed by evidence. Missing evidence counts as skipped. Exit codes are 0 for complete, 1 for stopped and 2 for pending. Failures block later batches. Skips block final review. Repeating a batch archives its JSON and dependent results. A changed APK or Git source snapshot gets a separate run. Keep exports outside the source tree.

- Batch 1 runs the Java suites listed in the runner on the PC and UpdateReleaseTest through Android app_process. Add `--firmware-fixtures <manual.zip> <prepared.zip>` to test a local four-module ZIP and a seven-module ZIP previously prepared by the app. The round trip remains skipped without those fixtures. Keep both ZIPs private; do not commit or publish them. Review signing identity separately.
- Batch 2 compares synthetic calls, countdowns and indirect lookup under normal compilation and ThinLTO. Real guest builds, vectors and profiling still require the item 41 checklist.
- Batch 3 creates two synthetic ZIPs in the printed directory. Transfer them to disposable storage and supply the exported backup's local path when prompted. Import can replace existing saves.
- Batch 5 samples SurfaceFlinger presentations including generated frames. Record real FPS separately. Keep the scene active. Inspect thermal and memory logs if summary values are unavailable.
- Batch 6 verifies installed hashes after manual clean install and upgrade. The operator confirms installation history and save recovery.

Share only summary.md from the printed build/release-checks directory. Counts reflect grouped checks and durations exclude manual prompts. Open the phase JSON and relevant log excerpt only on failure. Keep sensitive device logs local. Measure actual Codex savings on equivalent runs.

## Coverage by source

- [Release process](docs/releasing.md) covers packaging and publication.
- [Final checklist](docs/development-plan.md#final-release-candidate-checklist) covers the combined candidate.
- [Phase 1 checks](docs/development-plan.md#pending-checks-on-the-final-release-candidate) cover ARM64, profiles, shaders, textures, frame generation, scaling and driver caches.
- [Additional coverage](TODO.md) covers imports, updates, backups, profile isolation, controls and game-specific issues.

## Phase 2 checks pending

- Switch games and profiles, flag and restore driver revisions, change firmware or driver metadata, disconnect storage and check system fallback. Confirm suggestions require an explicit choice.
- Compare both interpolation engines during dialogue, scrolling text and scene cuts. Observe CPU cost, bypass frequency and false positives. Check unsupported Vulkan devices.
- Compare FSR input scales and sharpening with dynamic scale. Check unsupported titles, custom ratios, touch mapping, output dimensions, rotation and external screens.
- Check individual metrics in each corner, Basic and Full switching, import, export, reset and global inheritance. Check battery saver, charging and thermal recovery with the overlay hidden. Confirm saved scale survives.

## Phase 3 checks pending

- Launch installed games from all three frontends after a cold start and while the app is open. Include bad IDs, missing titles, development package names, cancelled exports and file providers with opaque URIs.
- Check embedded and custom covers, disconnected storage, versioned ratings and settings, matching and mismatched updates, and multiple queued titles. Confirm changing queue order never cancels the active title.
- Save and restore controller slots across titles and user profiles. Check single and dual rear cursors, gyro stability, movement during calibration and reconnects.
- Exercise capture with and without interpolation, both shortcuts, stopping, pausing, encoder failure, low space and the five-minute limit. Inspect the resulting media and confirm the game remains responsive.
- Exercise low storage, interrupted internal and external moves, an unavailable card, retries and backup mount recovery. Confirm saves and other profiles remain intact.

## Regional releases · item 34

- On the final candidate, compare exact, upstream alternate, catalog-only and unknown editions. Include filtered kits, mismatched hashes, missing modules and duplicate names. Confirm fallback does not activate another release's hooks.
- Check two editions installed together, localized metadata, launcher IDs with and without hyphens, shortcuts and edition switching. Confirm the runtime reports the installed ID and version. Verify updates, patches, DLC, profiles, caches, reports and saves stay separate. Record results per edition.

## Item 41 · pending release checks

- Compare direct leaf calls with and without inlining, including LR reads, stop propagation, overlapping caller writes, hooks, entry counts during training and limits on expansion.
- Compare countdown loops for one, two and many iterations, wrapping arithmetic, counter reads and final NZCV. Check zero-count wrap with a bounded model. Confirm interior branch targets, counter writes and flag consumers prevent specialization.
- Exercise repeated and alternating indirect targets, simultaneous first calls, address zero, Thumb bits, module precedence and unresolved external calls. Check the original paths under tracing and verification. Compare code and static data size as well as timing.

- Compare wide multiplies, signed extension, wrapping accumulation, narrow and full-width rounded shifts, duplicate lanes and signed minima. Exercise direct tail branches, carry consumers, conditional instructions, hooks and unwinding.
- Compare original and compact lookup results for main and module tables, empty pages, missing keys, odd addresses, page edges and ARM flags. Cover both sides of the 65,535-entry offset boundary and dense versus sparse layouts.

- Compare guest state against the reference generator for signed and unsigned boundaries, saturating lanes, overlapping registers, extraction offsets, both shuffle outputs and pairwise ordering. Include live-in values, overwritten chains, branch entries and hook boundaries.
- Inspect the resulting ARM64 for representative hot functions using standard compilation and ThinLTO. Compare rebuilt guest size, CPU time, build memory and frame-time distributions on the same device and scene.

## Known baseline

The user previously confirmed Muramasa controls and sound on the Android 13 RP6 and reported persistent hitching. Those observations predate the current changes. Compare the same scene with frame generation off, ZeroFG and Lossless Scaling. Record real frame times, 1% lows, posted frames, input latency and heat. Preserve saves and confirm before interrupting unsaved gameplay.

Android 11, Android 12 and Mali remain unverified without matching hardware.
