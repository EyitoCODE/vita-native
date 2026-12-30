# Contributing to Vita Native

Vita Native is an Android library and build frontend. Project Nativ supplies the recompilation and game runtime. This repository owns the library, file importers, build orchestration, Android packaging, and the integration between the launcher and the runtime.

Start at the [contributor hub](docs/contributing/README.md) for app work, the [one-game patch workflow](docs/contributing/patch-review.md), and [compatibility reports](docs/contributing/compatibility.md).

The public code map covers the v0.15.29 (build 122) app and portable tooling. See the [player guides](docs/guides/README.md) and [GitHub Releases](https://github.com/EyitoCODE/vita-native/releases/latest) for installation. When reporting a difference, include the exact app version, build number and source of the installation. The public tree does not independently reproduce the complete production APK.

## Code map

| Area | Start here |
| --- | --- |
| Launcher | [LibraryActivity.java](app/src/main/java/dev/vitanative/library/LibraryActivity.java) owns first-run setup, catalog filters, game settings, and Play. [Game.java](app/src/main/java/dev/vitanative/library/Game.java) defines a catalog entry and validates title IDs. |
| Storage and discovery | [LibraryFiles.java](app/src/main/java/dev/vitanative/library/LibraryFiles.java) reads Android document trees, game metadata, and installed build metadata. [LibrarySettings.java](app/src/main/java/dev/vitanative/library/LibrarySettings.java) owns folder pickers, library maintenance, scheduling preferences, and playtime screens. |
| Settings | [UserProfiles.java](app/src/main/java/dev/vitanative/library/UserProfiles.java) selects a profile's preference file. [RuntimeSettings.java](app/src/main/java/dev/vitanative/library/RuntimeSettings.java) and [runtime-options.json](app/src/main/assets/runtime-options.json) define and resolve the runtime options. [GpuDrivers.java](app/src/main/java/dev/vitanative/library/GpuDrivers.java) indexes user-selected driver packages. |
| Builds | [AndroidBuildActivity.java](app/src/main/java/dev/vitanative/library/AndroidBuildActivity.java) collects inputs and shows progress. [AndroidBuildService.java](app/src/main/java/dev/vitanative/library/AndroidBuildService.java) queues jobs and runs the tools. [HostedBuild.java](app/src/main/java/dev/vitanative/library/HostedBuild.java) resolves a title's build profile and installed paths. |
| Game content | [VitaDump.java](app/src/main/java/dev/vitanative/library/VitaDump.java) reads decrypted game ZIPs. [VitaAddons.java](app/src/main/java/dev/vitanative/library/VitaAddons.java) validates and installs matching DLC. [HostedSaves.java](app/src/main/java/dev/vitanative/library/HostedSaves.java) handles saves, backups, and imports. |
| Native runtime | [hosted_android.py](tools/hosted_android.py) stages hosted activities and a shared runtime. [integrate_runtime.py](tools/integrate_runtime.py), [enable_nativ_graphics.py](tools/enable_nativ_graphics.py), [transfer_runtime_settings.py](tools/transfer_runtime_settings.py), and [theme_runtime.py](tools/theme_runtime.py) apply the Android integration to a matching Project Nativ exporter. |
| Native tools | [split_android_runtime.py](tools/split_android_runtime.py) prepares a shared runtime and separately loaded guest. [tools/android](tools/android/) contains the guest ABI and loader, executable and firmware preparation, and the Project Nativ generator wrapper. [compile_guest.py](app/src/main/assets/build/compile_guest.py) compiles and links generated code on Android. |
| Packaging | [app/build.gradle](app/build.gradle) builds the plain launcher in Android Studio. [build_debug.py](tools/build_debug.py) assembles the plain launcher or a private hosted build from local inputs. [package_android_builder.py](tools/package_android_builder.py) assembles the device's tool bundle. |
| Legacy Muramasa builds | [tools/legacy](tools/legacy/) contains the original single-title export adapter and [standalone-save migration](tools/legacy/migrate_standalone_save.py). |
| Supporting features | [HostedPlaytime.java](app/src/main/java/dev/vitanative/library/HostedPlaytime.java) records sessions by title. [LibraryPlaytime.java](app/src/main/java/dev/vitanative/library/LibraryPlaytime.java) adds Android activity history for standalone ports. [CompatibilityReport.java](app/src/main/java/dev/vitanative/library/CompatibilityReport.java) opens a draft report for the player to review. |

## How the main flows work

### Setup and discovery

1. The setup guide asks the Android picker for a document tree. In Vita3K mode, the tree grant covers the discovered children of `ux0` such as `app`, `addcont`, and `user`.
2. Library storage persists the read grant and document URIs. Manual folders are separate links. Disconnecting a source removes the link.
3. A background scan reads title IDs from game metadata and merges the results with known title profiles and installed experimental builds. The library redraws on the UI thread.
4. Setup can seed a missing native save from the matching Vita3K user directory. An explicit save import can replace a save after making a local backup.

### Build and launch

```mermaid
flowchart LR
    Library[Library and Play] --> Build[Build activity]
    Build --> Queue[Foreground build service]
    Queue --> Nativ[Project Nativ code generation]
    Nativ --> Zig[Zig compilation and linking]
    Zig --> Files[Installed per-title module and images]
    Library --> Setup[Hosted Android setup]
    Files --> Setup
    Setup --> Game[SDL game process]
```

- The build service runs one title at a time and keeps its queue in process memory. Charging and overnight preferences control when a queued title starts. The compiler can run multiple jobs for that title when memory and CPU capacity allow.
- The service makes a private work directory, validates the selected files, generates C and guest memory images, and checks that the resulting module has the expected companion files before installing them. Tool output updates the build screen and its log.
- Packaged profiles describe an expected game build. Experimental profiles are generated from a discovered title and use their own launch description. Title IDs distinguish regional editions.
- For a hosted game, Play passes effective preferences to the generated Android setup activity. SDL runs in a separate `:game` process. The runtime loads `libmain.so` as the host and checks the guest module ABI before dispatching guest code.
- Standalone packages are a second launch path. Test both launch paths when changing shared launch behavior. To change native overlay code, rebuild the native runtime as well as the APK.

### Storage and settings

Hosted title state lives under `files/games/<TITLE_ID>/`. `fs/app0` is the game data, `fs/addcont0` stores installed DLC, `fs/savedata0` contains the save, and `modules` contains the compiled guest and memory images. Build logs and save backups sit under the same title root. The game, save manager, and DLC importer share a per-title file lock across Android processes.

The active profile stores launcher choices and per-game overrides. Runtime option keys and allowed values must agree between the Android settings UI, launch payload, and native settings loader. A per-title preference inherits the active profile's value when no override exists. Shared device settings, including the build schedule and registered folders, live outside profile preferences.

## Build and test a change

Run feature tests together on the final release candidate immediately before pushing a GitHub release. Wait for testing authorization. If the candidate changes, repeat affected checks. Results from earlier builds do not establish release readiness.

Use JDK 17 and Android SDK Platform 35. You can open the project in Android Studio or run the [local APK builder](README.md#get-started). The plain launcher is enough to try navigation and setup. For hosted gameplay and on-device compilation, follow the [builder setup](docs/building.md#build-on-the-handheld) and use your own local inputs. An isolated application ID lets you install a QA build alongside a regular install.

The host-side tests use synthetic game and save data. Use JDK 17, Python 3, a C compiler and Android SDK 35 with build tools 35.0.0. Set ANDROID_HOME to the SDK directory. The save recovery code depends on hosted build classes, so generate the resource IDs before compiling the tests.

```sh
out=build/contributor-tests
mkdir -p "$out"
android="$ANDROID_HOME/platforms/android-35/android.jar"
aapt="$ANDROID_HOME/build-tools/35.0.0/aapt2"
echo '<manifest package="dev.vitanative.library"><application/></manifest>' > "$out/AndroidManifest.xml"
"$aapt" compile --dir app/src/main/res -o "$out/resources.zip"
"$aapt" link -I "$android" --manifest "$out/AndroidManifest.xml" --java "$out" \
  -o "$out/resources.apk" "$out/resources.zip"
javac -encoding UTF-8 -cp "$android" -sourcepath app/src/main/java -d "$out" \
  "$out/dev/vitanative/library/R.java" tests/*.java
for suite in HostedSavesTest VitaDumpTest BuildArchiveTest; do
  java -cp "$out:$android" "dev.vitanative.library.$suite" || exit 1
done
python3 -B tests/test_compile_guest.py
```

The large-dispatcher test needs a host compiler named `cc`. It is skipped when that command is unavailable.

Use the RP6 or another supported Android device to exercise the normal entry point for your change. For a migration, try an existing install as well as a fresh one. For archive and storage work, check malformed inputs, cancellation, and preservation of the current data when an import fails. For runtime changes, record the tested title ID, version, device, driver, and the behavior you observed.

Keep game data, firmware, keys, saves, private signing files, private APKs, and generated game modules out of Git and issue attachments. Use synthetic test inputs and review logs for local paths and identifiers before sharing.

See [Releasing Vita Native](docs/releasing.md) for the RP6 dev install and the workflow for promoting tested source to a public release.

## Community game patches

See the [patch authoring guide](patches/README.md) and [regional support table](patches/SUPPORT.md). Submit only reviewable patch JSON, a manifest, and test evidence.
