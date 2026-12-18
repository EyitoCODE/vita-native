# Vita Native repo review

> Historical snapshot. See the [December 17 recovery follow-up](../2026-12-17-recovery-followup.md) for which findings have been addressed and what still needs verification.


Dec 16, 2026

Vita Native is an 8,300-line Java Android app with Python build tooling that compiles PS Vita games on the device and runs them natively. Its storage, save and update code is carefully hardened; the biggest gaps are operational: no CI, no Gradle wrapper, a build service that never announces when a long build finishes, and one 2,467-line activity that holds most of the UI.

## Fix first

These ten changes give the most benefit for the least work. Each is explained in the sections below.

1. **Add CI.** `.github/` holds only `FUNDING.yml`, and the tests run by hand. A workflow that builds the launcher, runs the four Java tests and `test_compile_guest.py`, and runs shellcheck would catch most regressions. (Small)
2. **Commit the Gradle wrapper.** No `gradlew` or `gradle/wrapper` is tracked, so every contributor needs a matching Gradle for Android Gradle Plugin 8.9.2. (Small)
3. **Notify when a build finishes or fails.** `AndroidBuildService` posts only progress and waiting notifications (three `notify` calls). A build that runs for hours ends silently. (Small)
4. **Declare and request `POST_NOTIFICATIONS`.** The minimum SDK is 33, and the permission appears nowhere in the app or in the builder manifest patch (`tools/hosted_android.py:346`). (Small)
5. **Persist the build queue.** The queue and results live in static memory and the service is `START_NOT_STICKY`, so a killed process loses every queued build. (Medium)
6. **Cap save backups.** `HostedSaves` takes a snapshot before every restore, import and delete (up to 256 MB each) and I found no code that ever deletes old ones. (Small)
7. **Make `compile_guest.py` survive transient failures.** A brief memory dip or a low-memory-killer SIGKILL aborts the build and discards every compiled object. (Medium)
8. **Add progress and resume to the large downloads.** The 133 MB firmware file and the update APK (capped at 1 GB) have no progress bar and no resume. (Medium)
9. **Raise `targetSdk` from 34 to 35 or 36.** It trails `compileSdk` 35, and the move needs edge-to-edge, predictive-back and foreground-service-timeout work first. (Medium)
10. **Start splitting `LibraryActivity`.** It is 2,467 lines, builds 54 views in code and handles 28 request codes in one `onActivityResult`. Extract one tab at a time. (Large, incremental)

## Android platform and build service

The build service is the part users wait on longest, and it tells them least. Most fixes here are small.

| Finding | Where | Suggested fix |
| --- | --- | --- |
| No completion or failure notification | `AndroidBuildService.java` (`notify` at lines 136, 151, 225) | Post a final notification with Play and View log actions; on failure include the last meaningful log line. |
| `POST_NOTIFICATIONS` is never declared or requested | `tools/hosted_android.py:346` adds only the foreground-service and wake-lock permissions | Declare it, request it when the first build is queued, and explain why. |
| Queue and results are static in-process state | `AndroidBuildService.java` | Persist the queue as a small JSON file and restore it in `onCreate`; keep compiled objects so a retry resumes. |
| The overnight window is waited out inside the foreground service, which polls every 30 seconds | `AndroidBuildService.java` | Schedule the start with WorkManager constraints (charging, battery not low) and start the service only when the window opens. |
| The wake lock is acquired for a fixed 45 minutes | `AndroidBuildService.java` | Renew it per stage or size it from the estimated build time. |
| The notification has no progress bar, no Cancel action and uses the system download icon | `AndroidBuildService.java` | Add `setProgress`, a Cancel action and a branded small icon. |
| `dataSync` foreground services get a limit of about six hours per day once `targetSdk` is 35 or higher, and there is no `onTimeout` handler | `AndroidBuildService.java`, manifest patch | Implement `onTimeout`, stop cleanly and resume the queue on the next start. |
| `targetSdk` 34 trails `compileSdk` 35 | `app/build.gradle`, `AndroidManifest.xml` | At 35, the bar colors set in `LibraryActivity.onCreate` stop applying under enforced edge-to-edge, and the manifest opts out of predictive back (`enableOnBackInvokedCallback="false"`). Handle both, then bump. |
| Version and SDK levels live in two files | `app/build.gradle` and `AndroidManifest.xml` (`versionCode`, `versionName`, `uses-sdk`) | Keep one source of truth, and add a CI check that fails when they differ. |
| Service text is English literals (stage names, queue messages) although the app ships German | `AndroidBuildService.java` | Move the strings to `strings.xml`. |
| An invalid or missing title ID silently becomes `PCSE00240` (Muramasa Rebirth) | `HostedBuild.java` constructor | Throw instead, so a bad request cannot build the wrong game. |

## Build pipeline and tooling

The on-device compile is the most failure-prone path, and its error handling is thin. The patch scripts that adapt the exporter are brittle in a different way: they fail late and far from the cause.

| Finding | Where | Suggested fix |
| --- | --- | --- |
| `cpu_count <= 0` spins at 100% CPU forever, because the sleep only runs when a job is running | `compile_guest.py:105-125` | Clamp to at least 1, or validate the argument. |
| A brief low-memory moment with no job running raises an error, even at 90% progress, and discards every object | `compile_guest.py:113-116` | Wait and re-poll for about 30 seconds before failing. |
| Any non-zero exit fails the build, including a SIGKILL from the low-memory killer | `compile_guest.py:100-101` | Requeue a signal-killed job once and run it alone. |
| A link failure shows the whole command line as the user-facing error | `compile_guest.py:171-172` with `AndroidBuildService.java:515` | Catch `CalledProcessError` and print a short message such as `Linking failed (exit N)`. |
| No timeout on clang or lld, and none in the Java `run()` | `compile_guest.py:119,151` | Add a per-job watchdog that kills the job and names the file. |
| Progress is counted by matching lines that start with ` Compiled  ` on a stream that also carries compiler stderr | `compile_guest.py`, `AndroidBuildService.java:479` | Print `Compiled 12/340 name.c` and parse the numbers, which also enables an ETA. |
| The memory cost model (192 MiB + 60 bytes per source byte) is a guess from one `MemAvailable` snapshot | `compile_guest.py:87-91` | Record peak memory of finished jobs and adjust the multiplier. |
| `compact_lookup` falls back silently to the huge switch when upstream codegen changes | `compile_guest.py:23-36` | Print one line giving the reason. |
| Unchecked `str.replace` calls leave half-patched output when an anchor is missing | `theme_runtime.py:165-168`, `transfer_runtime_settings.py:113-141` | Use one shared checked-replace helper; today there are at least six copies of the idea. |
| `java.rstrip()[:-1]` assumes the last character is `}` | `hosted_android.py:261`, `integrate_runtime.py:304` | Assert it before cutting. |
| `read_text()` and `write_text()` without an encoding, while one string contains an ellipsis character; this breaks on Windows hosts, which `build_debug.py` supports | `integrate_runtime.py:262-278,307`, `theme_runtime.py`, `transfer_runtime_settings.py` | Pass `encoding="utf-8"` everywhere. |
| Nothing checks that the exporter checkout is the pinned nativ-SP commit; the hash appears only in docs | `hosted_android.py` | Verify the revision first and fail with a clear message. |
| `builder.zip` is unpacked fresh on every build and ships all of `python/lib` and `zig-lib` | `package_android_builder.py:27-31`, `AndroidBuildService.java:283,526-540` | Drop `test`, `idlelib`, `tkinter` and `ensurepip`, prune `zig-lib`, and cache the unpacked tools by hash. |
| `builder.zip` is written in place, so a failed run leaves a truncated zip next to the old capability markers | `package_android_builder.py:18-63` | Write to a temp file, then `os.replace`. |
| Zip entries carry host timestamps, so builds are not bit-reproducible | `build_debug.py:117-128`, `package_android_builder.py:18-28` | Use `ZipInfo` with a fixed `date_time`. |
| javac and D8 receive every file as a separate argument, which can pass the 32,767-character Windows limit | `build_debug.py:113-116` | Use an `@argfile`. |
| `aapt2 link -A` may deflate `builder.zip` a second time | `build_debug.py:111` | Pass `-0 zip` (confirm with `unzip -v`). |
| The guest ABI check is a single integer on a four-pointer table with no size or build ID | `guest_module.h:6-15`, `guest_loader.c:18` | Add a struct size and a runtime build ID, and log found versus expected. |
| The fallback library name `libvitanative_muramasa.so` is repeated in several files | `guest_module.h:7`, `split_android_runtime.py:43,56`, `muramasa_export.py:14` | Define it once. |
| `check=True` makes the friendly error unreachable when the package is missing | `tools/legacy/migrate_standalone_save.py:26` | Pass `check=False` on the `pm path` call. |
| `set -u` with a bare `$PYTHONPATH`, and `ln -s` without `-n` or `-f` | `extract_firmware.sh:9`, `prepare_game.sh:7`, `generate_guest.sh:37` | Use `${PYTHONPATH:+$PYTHONPATH:}` and `ln -sfn`. |
| An existing `*.elf` sidecar is trusted with no magic check, and `hardlink_to` has no copy fallback | `prepare_game.py:30,36` | Validate the ELF magic and fall back to copying. |
| With `RECOMP_CAPTURE_EXIT` set, a failed capture does not exit | `bounded_frame_capture.patch` (line 69) | Use `_exit(error ? 1 : 0)`. |
| No recipe in the repo builds `libvita_python.so` from `python_main.c` | `docs/third-party.md:15` | Add the build script, or say where the binary comes from. |

## Storage, saves and data

The write paths are careful (atomic moves, fsync, path validation). What is missing is housekeeping: nothing limits how much they accumulate.

| Finding | Where | Suggested fix |
| --- | --- | --- |
| Save snapshots (before restore, import and delete, plus manual backups) are never pruned; each can be up to 256 MB, and they are mirrored to the chosen external folder | `HostedSaves.java`, `VitaNativeStorage.java` | Keep the last N automatic snapshots plus any the user pins, and show total backup size in the Storage tab. |
| Mirroring backups appears to look up each name in the destination separately, which is quadratic in the number of backups | `VitaNativeStorage.java` (`copySaveBackups`) | List the destination once into a set. |
| A sync holds the title’s save lock while copying multi-gigabyte builds, so tapping Play meanwhile reports a busy save; the copy is then read back in full to verify | `VitaNativeStorage.java` | Show progress with a Cancel button, hash while writing, and verify by size plus the existing HMAC. |
| Relocating game data reads the source twice and the copy once (copy, then byte-compare both files) | `GameDataStorage.copyVerified` | Hash during the copy and re-read only the destination. This halves source reads on slow SD cards. |
| If the SD card disappears, the app detects dangling mounts but only shows a text message | `GameDataStorage.requireAvailable` | Offer a one-tap move back to internal storage. |
| Hosted playtime keeps only a 7-day window, and a session is lost if the process dies before `pause()` runs | `HostedPlaytime.java` | Checkpoint every minute; store lifetime total and last-played time. |
| The backup timestamp formatter captures the time zone when the class loads | `HostedSaves.java` | Resolve the zone at format time. (Nit) |

## Updates, firmware and GPU drivers

Verification is strong here (pinned hashes, signer checks, strict URL matching). The weak spot is the download experience: large files, no progress, no resume.

| Finding | Where | Suggested fix |
| --- | --- | --- |
| The update download shows a waiting dialog rather than progress, cannot resume, and has a deadline of about 15 minutes; the APK may be up to 1 GB | `AppUpdates.java`, `UpdateRelease.MAX_APK_BYTES` | Use `DownloadManager`, or ranged requests with a progress bar and a notification. |
| The APK appears to be handed to the system installer through an intent | `AppUpdates.java`, `UpdateApkProvider.java` | Use `PackageInstaller` sessions for status callbacks and progress; on Android 12+ they allow `setRequireUserAction(USER_ACTION_NOT_REQUIRED)` for updates. |
| The signer check compares only the current signing certificates | `AppUpdates.java` | Also accept the certificate history so a future key rotation does not block updates. |
| `UpdateRelease.newest()` skips drafts but not prereleases, so stable users are offered alpha, beta and rc builds; release notes appear as raw Markdown | `UpdateRelease.java` | Add a stable or pre-release channel setting (default stable), honor GitHub’s `prerelease` flag and render basic Markdown. |
| The release feed is fetched without conditional requests | `AppUpdates.java` | Send `If-None-Match` with the stored ETag, which also stays well inside GitHub’s unauthenticated rate limit. |
| Firmware comes from one hard-coded Sony URL over cleartext HTTP (safe, because the SHA-256 is pinned, but a single point of failure) with no progress, no resume and no retry; the read timeout is 30 seconds, extraction is capped at 3 minutes and 550 MB of free space is required | `FirmwareStore.java`, `network_security.xml` | Hash while downloading, add progress, resume and retry, and scale the extraction timeout with device speed. |
| `GpuDrivers` can add and list drivers but not remove them; entries for deleted ZIPs stay in the picker | `GpuDrivers.java` | Add Remove, and prune entries whose URI no longer opens. |
| Driver validation checks the ZIP, metadata, ARM64 ELF header and minimum API, but not whether the driver suits the device’s GPU | `GpuDrivers.inspect` | Warn when an Adreno-targeted driver is selected on another GPU, and show the SHA-256 revision in the picker. |

## Performance

I read the code but did not profile it, so these are ordered by how much repeated work they appear to cause.

| Finding | Where | Suggested fix |
| --- | --- | --- |
| `onResume` triggers a full library rescan through Storage Access Framework queries, and each catalog pass appears to re-read `param.sfo` and the icon for every game | `LibraryActivity.onResume`, `LibraryFiles.catalog` | Cache metadata and thumbnails by document ID and last-modified time; show the cached grid at once and refresh in the background. |
| Duplicate detection appears to read large same-size files in full | `LibraryFiles.fingerprint` | Compare size, then the first and last MiB, and hash the whole file only if those match. |
| After each scan the whole page is rebuilt and focus is restored by hand | `LibraryActivity.refreshLibrary` | Diff the entries and update only the tiles that changed. |
| The `HostedBuild` constructor does a `PackageManager` lookup and asset reads on every instance, and instances are created in loops | `HostedBuild.java`, `VitaNativeStorage.java` | Cache the capability flags in a static holder. |
| `RuntimeSettings` parses the 84-option JSON schema on every construction | `RuntimeSettings.java` | Parse once and share the result. |
| Build tools are unpacked again for every build | `AndroidBuildService.java:283,526-540` | Cache the unpacked tools by hash (also listed under Build pipeline). |
| Relocation and backup sync read source files more than once | `GameDataStorage`, `VitaNativeStorage` | See Storage, saves and data. |

## Code structure

The smaller classes are tidy and well documented. The structural debt is concentrated in one activity and in rules copied between files.

| Finding | Where | Suggested fix |
| --- | --- | --- |
| `LibraryActivity` is 2,467 lines of the app’s 8,308 and resolves 28 request codes in one `onActivityResult` | `LibraryActivity.java` | Split into per-tab classes (Library, Builds, Storage, Settings) and wrap each file-picker flow in a helper. Consider `ComponentActivity` and the Activity Result API; that is one small AndroidX dependency, and the app has none today. |
| Every screen is built in code (54 view constructions in `LibraryActivity` alone) and `res/` has no `layout` folder | `LibraryActivity.java`, `LibrarySettings.java`, `AndroidBuildActivity.java` | Move static screens to XML layouts, or at least extract a shared view-builder. |
| About 20 keys are saved and restored by hand, and `Tab.valueOf` and `Section.valueOf` throw if a stored name no longer exists | `LibraryActivity.onCreate`, lines 154-161 | Parse with a fallback to the default, so a renamed enum value cannot crash startup after an update. |
| The title-ID pattern `PCS[A-I][0-9]{5}` is written out 10 times in 7 files | `Game`, `HostedBuild`, `HostedSaves`, `HostedPlaytime`, `LibraryFiles`, `AndroidBuildService`, `tools/hosted_android.py` | Add one `TitleId.isValid()` helper. |
| Supported titles are hard-coded and `FULLY_PLAYABLE` is an empty map | `Game.java` | Move to a JSON compatibility list in assets, later fetchable without an app release. |
| One app, two build systems: Gradle for the plain launcher, `tools/build_debug.py` for hosted and builder APKs | `app/build.gradle`, `tools/build_debug.py` | Share version and SDK numbers, and have CI build both. |
| Nine raw `new Thread` calls plus three single-thread executors, none tied to the activity lifecycle or cancellable | `LibraryActivity`, `AndroidBuildActivity`, `AppUpdates`, `AndroidBuildService` | One shared executor with cancellation tied to the lifecycle. |
| 24 catch blocks are empty or only name the exception `ignored`; most are harmless, a few hide failures | various | Log at debug level so field reports have a trail. |
| The GitHub project URL is written in three classes | `LibraryActivity.PROJECT`, `CompatibilityReport`, `UpdateRelease.DOWNLOAD_ROOT` | Define it once. |

## UX, accessibility and localization

The app already supports controller navigation (D-pad, L1 and R1 to change filter). Language and screen-reader support lag behind.

| Finding | Suggested fix |
| --- | --- |
| The app ships English and German (163 strings each), but about 50 UI strings are literals in Java: dialog titles, buttons and messages in `LibraryActivity`, `RuntimeSettings`, `CompatibilityReport` and `AndroidBuildService` | Move them to `strings.xml`, add plurals, and run Lint’s hard-coded-text and missing-translation checks in CI. |
| Only three accessibility calls (`setContentDescription` or `importantForAccessibility`) exist in the Java sources, and every view is created in code | Do a TalkBack pass: labels on icon-only controls, touch targets of at least 48 dp, sensible focus order, and a contrast check of the muted text color on the dark background. |
| The controller handling I found is in the library view (\`LibraryActivity\` D-pad and L1 or R1); I did not check dialogs and settings lists for it | Extend D-pad and face-button handling to dialogs and settings, with a visible focus ring. |
| Update release notes appear as raw Markdown | Render headings, lists and links. |
| The build screen gives no time estimate | Record stage durations per device and show “typically 40 minutes on this device” before and during the build. |
| The compatibility report carries only the device model and Android version | Add app version, GPU and driver, RAM, build duration, graphics settings and an optional log excerpt. |
| 84 runtime options are shown as long lists | Add settings search and named presets (see New features). |

## Security and privacy

The core protections are good: `allowBackup` is off, cleartext traffic is limited to one hash-pinned host, update downloads must match an exact URL, size and signer, and archive extraction validates paths. The gaps are mostly about supply chain and transparency.

| Finding | Suggested fix |
| --- | --- |
| Four broad permissions: `MANAGE_EXTERNAL_STORAGE`, `PACKAGE_USAGE_STATS`, `REQUEST_INSTALL_PACKAGES`, `INTERNET`. Usage access appears to serve only playtime for standalone ports (`LibraryPlaytime`), while hosted games record their own time | Explain each permission in the README and in-app, request lazily, and drop usage access if standalone ports are no longer supported. |
| `add_activities` defaults to `debuggable=True` | Default to false and require an explicit debug flag. |
| Third-party archives are pinned by tag or not at all, with no checksums: SDL, Capstone, PyCryptodome, the NDK, Zig and CPython (only nativ-SP, libadrenotools and liblinkernsbypass have commit pins) | Add a SHA-256 column to `docs/third-party.md` and a `tools/verify_sources.py` that checks downloads against it. |
| The licensing notes claim GPL-2.0-or-later but do not say whether the bundled FFmpeg is an LGPL or GPL build, and there is no per-component license column | Add both. |
| Custom GPU drivers run as native code inside the game process, and only the ELF header and metadata are checked | Show the SHA-256 and a first-use warning; optionally ship an allowlist of known driver hashes. |
| The update digest comes from the same GitHub response as the download link, so it catches corrupt downloads; the signer comparison is what stops a swapped APK | Keep both, and add release attestations plus published checksums. |
| Exported build ZIPs are authenticated with a per-installation HMAC key, so they import only on the same installation, and uninstalling or clearing data removes the key | Say so in the export dialog so exports are not mistaken for portable backups. |
| No `SECURITY.md` or vulnerability reporting route | Add `SECURITY.md` and turn on GitHub private vulnerability reporting. |

## Testing and CI

There is no automated testing: five hand-run test files cover the archive, saves, update and dump parsers and part of the compiler script.

| Finding | Suggested fix |
| --- | --- |
| No CI exists (`.github/` holds only `FUNDING.yml`) | Add a workflow that builds the launcher, runs Lint and all tests, and runs shellcheck. Add Dependabot for GitHub Actions and the Android Gradle Plugin. |
| The four Java tests (`BuildArchiveTest`, `HostedSavesTest`, `UpdateReleaseTest`, `VitaDumpTest`) live in `tests/`, outside Gradle, and run through `main()` | Convert to JUnit 5 under `app/src/test` so `./gradlew test` and IDEs run them. |
| `test_compile_guest.py` has three tests; untested are the sparse binary-search branch (over 65,536 pages), the fallbacks, the compile-failure path, the low-memory error, `cpu_count=0` and the link command | Add cases with a patched `subprocess`. |
| No tests for `tools/*.py` (`stage_builder` validation, `package_android_builder` zip contents and markers, the replace helpers) or the shell scripts | Add them; shellcheck covers the scripts cheaply. |
| `runtime-options.json` is consistent today (84 options, no duplicate keys, no dangling `choices`, every default inside its values) but nothing enforces it, and CONTRIBUTING requires the Android UI, launch payload and native loader to agree | Add a schema test, plus a cross-check against the native loader’s keys. |
| The stateful code has the least coverage: build queue order, cancel, retry, the overnight window, and storage relocation with its recovery paths | Add Robolectric or instrumentation tests, and fault-injection tests for interrupted moves in `GameDataStorage.install`. |
| Parsers for untrusted input (`param.sfo`, PKG headers, driver ZIPs, build ZIPs) | Extend `VitaDumpTest` with malformed and truncated input, and fuzz the SFO parser. |
| Releases are manual (`docs/releasing.md`) | Add a workflow that builds, signs from repository secrets and uploads `vita-native-<version>.apk` with its SHA-256 to a draft release, in the shape `UpdateRelease` accepts. |

## Docs and repo hygiene

The docs are detailed and mostly accurate; the problems are a few broken or contradictory statements and missing project files.

| Finding | Suggested fix |
| --- | --- |
| `docs/building.md:3` and `CONTRIBUTING.md:57` link to `README.md#build-and-use-the-app`, but the README has no such heading (its headings are Get started, What you can do, Screenshots, Tested hardware and compatibility, Community, Support, Credits, License) | Point the links at **Get started** or add the heading. |
| README line 31 says Android 13 or later and that Android 11 and 12 “are not part of verified coverage”, but `minSdk` is 33, so those versions cannot install the app at all | Reword to state Android 13 as the minimum. |
| The README describes the v0.12.0 app, while its library and settings screenshots come from a v0.13.0 test build and `main` is at 0.12.0 | Caption screenshots with the version, or refresh them at release time. |
| No `SECURITY.md`, `CHANGELOG.md`, issue or pull request templates, `CODEOWNERS` or `.editorconfig` | Add them; templates can ask for device, Android version, driver and build log, which are the details the compatibility flow needs. |
| `TODO.md` is a four-line roadmap with no status | Turn each item into a milestone or issue, and link them from the README. |
| There is no architecture overview; how the launcher, build service, guest module and the `:game` process fit together is spread across code comments | Add a one-page diagram and a “where files live” table (saves, builds, tools, game data). |

## New features

The roadmap in `TODO.md` already lists broader game support, graphics compatibility, profile trophies and game shortcuts. The ideas below are additional, except shortcuts, which are repeated because they have a concrete implementation path.

| Feature | Why it helps | Scope |
| --- | --- | --- |
| Resumable builds: keep compiled objects and checkpoint per stage | Long builds survive process kills and low-memory aborts | Medium |
| Home-screen shortcuts per game, using the game’s icon with `ShortcutManager` | Already on the roadmap; launches straight into a title | Medium |
| Library search, sort (name, last played, size) and favorites | The library offers only All, Built and Unbuilt filters | Small |
| Lifetime playtime and last-played time | `HostedPlaytime` keeps only seven days | Small |
| Automatic save snapshots on game exit, with rotation and a restore list | Pairs with the retention cap on backups | Medium |
| Data-driven compatibility list with per-version status badges, fed by the report flow | Replaces the empty `FULLY_PLAYABLE` map | Medium |
| Diagnostics bundle (device info, settings, build log, redacted paths), plus the reason the game process last ended from `ApplicationExitInfo` | Diagnostics are copied as plain text today; crash versus low-memory kill is the first question in any bug report | Small to medium |
| In-app viewer and share action for the `perf_log` output, with a frame-time graph | Makes compatibility reports comparable | Medium |
| Shader or pipeline cache management (size per game, clear, pre-warm), if the runtime keeps such a cache | Stutter and storage questions | Medium |
| Settings presets (battery saver, balanced, quality), JSON export and import, and settings search | 84 runtime options with per-game overrides is a lot to navigate | Medium |
| Touch-control layout editor: move, resize, opacity | `touch_controls` and `osb_size` are single options today | Large |
| Storage dashboard: per-game breakdown of app files, DLC, saves, compiled build and backups, with one-tap cleanup | Builds and backups are the biggest space users | Medium |
| Pre-build feasibility check from device RAM, CPU count and game size, with a time and memory estimate | Uses memory data the compiler script already reads; avoids multi-hour failures | Small |
| Android TV launch and a gamepad-first layout | Large-screen play without touch | Medium |
| Receive game folders from a PC over the local network | Avoids slow USB and Storage Access Framework copies | Large |

## Scope and method

This review covers the `main` branch of [EyitoCODE/vita-native](https://github.com/EyitoCODE/vita-native), cloned shallowly on 2026-12-15: 88 tracked files and about 8,300 lines of Java. It is a code read, not a run. I had no Android device or SDK here, so nothing was built or profiled, and timing and memory statements come from reading the code.

- **Read directly:** README, CONTRIBUTING, TODO, `docs/building.md`, `docs/releasing.md`, the manifest, `app/build.gradle`, `tools/build_debug.py`, and these classes: `AndroidBuildService`, `HostedSaves`, `AppUpdates`, `UpdateRelease`, `FirmwareStore`, `FirmwareArchive`, `LibraryFiles`, `HostedBuild`, `VitaNativeStorage`, `VitaDump`, `VitaAddons`, `GameDataStorage`, `RuntimeSettings`, `GpuDrivers`, `HostedBuildArchive`, `VitaExecutable`, `Game`, `HostedPlaytime`, `CompatibilityReport`. `runtime-options.json` was analyzed with a script.
- **Read in part:** `LibraryActivity` (lines 40-280 and 2255-2340, plus targeted searches). `LibrarySettings`, `AndroidBuildActivity`, `LibraryPlaytime` and the smaller helper classes were inspected only through searches.
- **Read by a second reviewer:** `tools/*.py`, `tools/android/*`, `compile_guest.py`, `tests/` and `docs/third-party.md`. I re-checked these claims against the source myself: the `cpu_count` busy loop, the low-memory abort, `rstrip()[:-1]`, the missing text encodings and the `check=True` error path. The rest of that reviewer’s findings were not re-run.
- **Re-checked here:** no Gradle wrapper, CI, Lint or ProGuard configuration is tracked; the build settings; the test file list; the notification calls; the absence of `POST_NOTIFICATIONS`; the repeated title-ID pattern; the README heading anchors.
- **Out of scope:** the native runtime and recompiler are not in this repository.

Rows marked “appears” are inferences from reading the code and are worth a quick confirmation before acting on them.
