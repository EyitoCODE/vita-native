# Building Vita Native

> **Source version** — The public tree tracks the reviewable v0.15.29 candidate (code 122). The launcher and portable source paths are provided for development; the historical firmware-only packaging example below cannot reproduce the production candidate. Its matching PKG/firmware companion sources and packaging inputs are not all available in this checkout; private qualification receipts and activation inputs are deliberately omitted. See the [player guides](guides/README.md) for the current v0.12.0 download and candidate setup information.

This guide covers local builds. For the launcher, device requirements, and first-run steps, see the [README](../README.md#get-started). For the RP6 dev app, production signing, and public release process, see [Releasing Vita Native](releasing.md).

## Prepare firmware for the public APK

In a firmware-enabled production APK, choose **Firmware setup** then **Download official firmware**. Vita Native verifies and prepares Sony's PS Vita 3.74 system update on Android, saving one firmware ZIP for later builds. You can also import an official PUP or a prepared ZIP, or link a folder with matching modules.

### Manual ZIP preparation

Vita Native also accepts a ZIP with the four required decrypted firmware modules at its root. A ZIP previously prepared by Vita Native can be imported again if it contains the required matching modules. The app checks that the modules match recognized 3.74 files.

1. Download PS Vita system software **3.74** from [PlayStation Support](https://www.playstation.com/en-ca/support/hardware/psvita/system-software/) and save it as `PSVUPDAT.PUP`.
2. On a computer with Python 3, use the `decrypt` folder from the matching [nativ-SP source revision](https://github.com/Luufen/nativ-SP/tree/93bf3631a779ec239e2b83d6b92bc3b54a9053b6/decrypt). Place `PSVUPDAT.PUP` in that folder and run the commands below from there.
3. Copy `vita-firmware.zip` to the handheld and select it in **Firmware setup**.

```sh
python -m pip install pycryptodome==3.23.0
python -m vitadecrypt.pup PSVUPDAT.PUP extracted-firmware
```

Run this as a single command to put the four modules directly at the ZIP root.

```sh
python -m zipfile -c vita-firmware.zip extracted-firmware/vs0/sys/external/libc.suprx.elf extracted-firmware/vs0/sys/external/libfios2.suprx.elf extracted-firmware/os0/us/libgxm_es4.suprx.elf extracted-firmware/os0/us/libgpu_es4.suprx.elf
```

If you already have the four supported decrypted modules, select the files themselves when creating a ZIP so they are directly at its root.

## Before packaging

Run the [pre-APK checks](pre-apk-checks.md) on Linux or WSL to catch native setup, indirect-call, shader and movie regressions before assembling an app.

## Build on the handheld

The builder-enabled APK needs a compatible shared Android runtime, local title metadata, and a tool bundle. Assemble it on a computer before building games on Android.

1. Use matching Project Nativ and nativ-SP sources and Android tools. The original prototype used nativ-SP commit `93bf3631a779ec239e2b83d6b92bc3b54a9053b6` and the SDL3 3.4.16 source archive. Run `tools/integrate_runtime.py` on the local exporter and then `tools/split_android_runtime.py` to enable a separately loaded guest. Build the runtime with `TARGET=android-arm64` and `VITANATIVE_SPLIT_DIR` pointing to your output directory. The builder needs `libmain.so`, `libSDL3.so`, and the Vulkan and driver helper libraries from the matching Android toolchain.
2. Use `tools/package_android_builder.py` to assemble the ARM64 Zig toolchain, the Android CPython runner and libraries, Capstone, the selected Project Nativ sources and pack files, and the local Android compiler kit. Run it with `--help` for the required input paths. For the historical v0.15.0 firmware-only profile, use a fresh toolkit directory with the reviewed firmware preparation inputs and without optional game-license tooling. See the [v0.15.0 packaging profile](releasing.md#0150-production-distribution-profile) for the artifact checks. The local optional input modes below are not public release promises.
3. Prepare a title-profile directory with `title.json`, `launch.txt`, `stamp.txt`, and `data.txt`. The JSON specifies `title_id`, `label`, `features`, and an optional `module` basename. Use the matching export's `data.txt` with its data ID and size limit, then add an `eboot_sha256` line containing the SHA-256 digest of the decrypted executable. For a named guest library, set `VITANATIVE_GUEST_NAME` when producing the split runtime so the name matches the profile.
4. Replace the example paths below to build and install the APK.

```sh
python tools/build_debug.py --jdk "/path/to/jdk" --platform "/path/to/android-35" \
  --build-tools "/path/to/build-tools" --builder "/path/to/toolkit" \
  --runtime "/path/to/shared-runtime" --profile "/path/to/title-profile" \
  --exporter "/path/to/nativ-SP" --sdl "/path/to/SDL3-3.4.16.tar.gz"
adb install -r build/vita-native-builder-debug.apk
```

Hosted assembly also writes a local `*.runtime-sources.json` beside the APK. It records the exporter Git revision when available, the SDL archive hash, input/output source hashes, named rewrite checks, and the finished APK digest. A mismatch in an Android rewrite reports its file and expected match count. The report does not prove the origin of the prebuilt native libraries; keep their separate provenance.

For an isolated RP6 dev install, add `--rp6-dev` and install `build/vita-native-rp6-dev.apk`. For existing installations, Android needs a matching signing key for in-place updates. [Android app signing](https://developer.android.com/studio/publish/app-signing#considerations)

### Inputs and output

From the Library, use **Add / Build a game** and select a decrypted game folder or ZIP. Confirm the detected title and choose **Continue to build**. This opens firmware and build setup without starting compilation or replacing a ready build. The build checklist shows game input, firmware, build folder access, and the 2.0 GB internal space minimum. A source that can only stream is checked during import before the compiler starts. If a cloud provider cannot open a ZIP for inspection, copy it to your device and select the local file.

- For the ordinary public workflow, choose your own matching base-game extracted folder or supported ZIP, with compatible game data and an ARM ELF executable named eboot.bin or eboot.bin.elf. The source folder or ZIP is not an update or DLC package.
- Firmware preparation is independent of game inputs. Follow the [firmware setup](#prepare-firmware-for-the-public-apk). Linking an emulator root can discover games, but a linked title is not proof every executable or package there can be built.
- Leave internal compiler space even if game data is on SD. The preflight minimum is not an estimate for the whole build. See [player storage and cleanup](guides/storage.md).

### Optional local builders

Developer builds can be configured with optional game-package, PFS, and game-license processing. These are not part of the proposed public firmware-only scope. Don't use a local debug or experimental builder as the evidence for public inputs. See [Releasing Vita Native](releasing.md#0150-production-distribution-profile).


## Regional profiles

The [edition catalog](../app/src/main/assets/regional-editions.json) groups related title IDs for discovery. It does not certify compatibility or install missing games. Filtered kits include available family packs and upstream alternate declarations. The experimental builder prefers the exact title, then upstream aliases, then catalog siblings. A catalog sibling requires a matching main executable SHA-256 and the pack's required modules. Dynamic module profiles remain excluded. A mismatch falls back to generic generation. New family matches do not unlock experimental timing patches.

The library retains separate title IDs, versions, builds, saves, settings and reports. Repackage the builder and app together when changing the catalog. Release references include [Muramasa](https://gamefaqs.gamespot.com/vita/684034-muramasa-rebirth/data), [its European edition](https://platprices.com/ps-vita-store/muramasa-rebirth-pcsb00404/), [Gravity Rush](https://gamefaqs.gamespot.com/vita/620274-gravity-rush/data), [Asian Gravity Rush](https://renascene.com/psv/info/card/989), [WipEout](https://www.serialstation.com/games/0c4e28a6-b623-46c0-bf6f-bd7065f1fb9d), [Ridge Racer](https://www.serialstation.com/games/2876d8a9-45d4-41a3-81e0-bae4c70d0525) and [FIFA 15](https://serialstation.com/games/61550601-7821-453b-934e-22f0aebe8449). The Uncharted pair comes from the upstream PCSA00029 profile.
- Reapply `tools/split_android_runtime.py` and rebuild the ARM64 runtime to include the AAC framing and PCM conversion changes. They depend on the FFmpeg raw decoder in the Android toolchain. Repackaging an existing shared library alone cannot update its audio decoder.
- The launcher switches the private trophy folder under the game session lock. Existing progress moves to the default profile on first launch. Runtimes that already write NTR1 data to `fs/trophy` can use profile separation without a native rebuild. The launcher reads trophy totals from the game's TRP when available. Newer runtimes can supply set sizes directly.
- Use a newly packaged builder with game license support for update PKGs. An installed game is copied beside its current data on the same volume. The builder stages updated files and modules before switching them under the session lock. If interrupted, the next session restores the old installation or finishes cleanup after commit. Reconnect removable storage before recovery. Saves and add-ons stay outside the swap. A successful update does not keep the prior version for downgrades.
- The Android compiler reuses unchanged objects in the app cache. Keys include the compiler, compile flags, headers and generated source. Linking still runs for every build. The cache retains up to 512 MiB after pruning. Clearing the Android app cache removes these objects without touching saves.
- To start a queued build only while charging or overnight, use **Settings → Library → Builds**. To diagnose a failure, export the build log from the build screen.

## Build failure diagnostics

The build screen reports the failed step, a next action, and the tool's numeric exit code when it has one. A cancelled build is not treated as an error. If the app process disappears mid-build, the next visit can report the last recorded step. It names memory pressure only when Android explicitly attributes a matching app-process exit to low memory. An isolated tool exit or generic kill does not establish that cause.

Use **Copy error summary** to preview and then copy the stage, reason, and next step. The summary does not contain title IDs, file paths, device identifiers, or raw tool output. **Build log** and the existing export remain separate; review the raw log locally before sharing it.

### Diagnostic QA

On the Tab S9, an isolated synthetic generator printed a progress line and exited 137. The build screen showed step 5 and exit code 137 without claiming low memory or copying the progress line. Explicit cancel produced a cancellation, not an error. Forcing only the isolated QA app to stop during step 5 and reopening it showed an interruption with unknown cause; after the scroll fix the restored message was visible without a swipe. Host fixtures checked report privacy, terminal outcomes, and matching exit markers. These are synthetic diagnostic checks, not new cold or repeat build benchmarks.

## Optional built-in frame generation

Use a Linux host with Git, CMake, Ninja, Python 3 and the Android NDK. Set `ANDROID_NDK_ROOT` and run these commands from the project root. Use your assembled ARM64 runtime folder as the last argument.

```sh
git clone https://github.com/FrankBarretta/LSFG-Android.git build/lsfg-reference
git -C build/lsfg-reference checkout da867e918d65289ceb38f75e354b197dc08ffd29
git -C build/lsfg-reference submodule update --init
git -C build/lsfg-reference/lsfg-vk-android -c submodule.thirdparty/dxbc.url=https://github.com/GameNative/dxbc.git submodule update --init --recursive thirdparty/dxbc thirdparty/volk thirdparty/pe-parse
git clone https://github.com/hy300leosquizz-ctrl/ZeroFG.git build/zero-ref
git -C build/zero-ref checkout 2d15f6e935aae056fabb57a8fde196475fb92a77
bash tools/build_lsfg.sh build/lsfg-reference /path/to/shared-runtime
```

Rebuild the shared runtime and renderer before packaging the APK. The renderer reads the hosted SDL surface directly. In **Settings → Graphics → Performance**, choose **Off** (the default), **Lossless Scaling** or **ZeroFG**. Restart the game after changing global or per-game settings.

Lossless Scaling requires importing your own Steam **Lossless.dll**. Only converted shaders remain in app-private storage. ZeroFG uses the shipped shaders in the pinned source above with the compatibility backend. It requires Vulkan 1.3, synchronization2 and extended storage image formats. Both engines add GPU work and can introduce latency or artifacts. Game simulation speed stays unchanged.

| Setting | Behavior |
|---|---|
| Performance (default) | ZeroFG ReallyZero or LSFG 3.1P with 50% motion resolution |
| Quality | ZeroFG Zero or LSFG 3.1 with 100% motion resolution |
| Motion resolution | Override LSFG flow scale independently at 25%, 50%, 75% or 100% |
| Output multiplier | 2× (default), 3× or 4× including the real frame |
| Adaptive (default) | Adjust the number of intermediate frames presented to panel capacity and bypass under sustained pressure |
| Fixed | Request every phase regardless of available display refreshes |
| Scene change detection | Optional CPU sampling of compatible buffers to suppress interpolation across large changes |

ZeroFG records the required phases in order and waits for the entire pair before reusing inputs. LSFG allocates a fixed context for the requested multiplier. Adaptive presentation can omit outputs from that context while the engine still computes them. Higher multipliers increase memory requirements. Unsupported initialization falls back to original frames.

### ARM64 build optimization

Repackage the Android builder toolkit to pick up the recompiler and vector helper changes. Rebuild the affected game modules after installing the updated builder. Standard compilation remains the default. **Whole module · ThinLTO** enables cross-file optimization of the generated game module and its compiled firmware components. The separately built Android runtime is outside that optimization boundary. The builder limits linker parallelism and falls back to standard compilation on insufficient memory or a reported compiler or linker failure. A process killed by Android may still require a new build.

## Game frame rate

Under **Graphics → Performance**, choose Off, FPS only, Basic (with a frame-time graph), or Full (with selected metrics). In game, use Quick Settings to set the same display, tap the overlay to change detail, or drag it away from game controls. **Game** measures Vita framebuffer submissions. **FG** counts extra generated frames and **Posted** counts output submissions to Android. Neither measures physical panel scanout. Full mode shows the recent frame times, their average and 99th percentile, CPU time for the game process as a percentage of all available cores, proportional memory use (PSS) and battery temperature when available. The line marks 33.3 ms. Rebuild the split runtime with the frame stats hook before packaging the new HUD.

In a hosted build with the FPS-aware runtime, open **Game settings → Game options → Game** before launching. **Game’s own FPS** is the default and preserves the original game timing. A numeric choice requires a verified rate for the game and device plus a compatible refresh mode on the selected display. Rates flagged as speeding up gameplay stay hidden.

The app matches verified rates to the installed title, game version, and Android device model. To qualify another build, test actual gameplay at each rate and check that animation, physics, and audio keep their original timing. Add the result to `app/src/main/assets/verified-frame-rates.properties`, or declare `RECOMP_FRAME_RATES` and the tested `RECOMP_FRAME_RATE_DEVICES` (Android model names separated by `|`) in the build’s `launch.txt`. The **Full** FPS overlay under **Graphics → Performance** shows actual frame times during play.

For games that need executable timing changes, `game-patches.json` lists the supported title ID, SFO versions, executable digest, and GitHub revision. Vita Native downloads the matching payload during the build, checks its digest and original bytes, and compiles a separate variant from the staged copy. The stock build can finish if the patch is unavailable. Once a variant is installed, switching between its FPS setting and the stock game works offline.

Use `--test-game-patches` with an isolated builder APK to test a candidate. Compare the same gameplay at stock and patched rates on real hardware before listing a device as verified. Keep the patch revision and both timing captures with the test results.

## Standalone native ports

Install a compatible Project Nativ Android export alongside the plain Vita Native launcher. Play uses the title ID to find the native port. Launch capabilities, including per-game graphics settings, depend on the export.

Run `tools/integrate_runtime.py` on a compatible exporter before assembling a new export if you need the Vita Native settings bridge, custom driver selection, touch controls, or game sidebar. Rebuild the native runtime when changing the in-game overlay. Older exports can expose a different set of options.

## Legacy hosted Muramasa development

The legacy private workflow accepts a matching integrated Muramasa Rebirth US 1.00 export made with Project Nativ's `export-apk PCSE00240` command and the `--abi arm64 --data apart` options.

```sh
python tools/build_debug.py --jdk "/path/to/jdk" --platform "/path/to/android-35" \
  --build-tools "/path/to/build-tools" --muramasa "/path/to/private-export.apk" \
  --exporter "/path/to/nativ-SP" --sdl "/path/to/SDL3-3.4.16.tar.gz"
adb install -r build/vita-native-muramasa-debug.apk
```

Add `--muramasa-split` for the corresponding split runtime directory and `--muramasa-builder` if supplying a toolkit for that legacy build. The [standalone save migration](../tools/legacy/migrate_standalone_save.py) applies to the original standalone US package and an unused hosted debug install. Exit gameplay and choose a new private backup directory before running it.

```sh
python tools/legacy/migrate_standalone_save.py --backup build/muramasa-rp6-backup
```

## Save transfers and diagnostics

For a hosted save, exit gameplay and open **Game settings → Saves**. Use **Back up saves → Export ZIP** on the source device, then **Import saves** on the destination. Save replacement makes a local backup. Keep saves and backups outside the public repository.

A compatible game's session menu can export the current and previous logs via **Export session logs**. Review any log for local paths and identifiers before posting. Raw frame captures contain game data and stay local.

### Vita Native storage

Open the existing **Vita Native** or **Vita Native (1)** directory in the Android picker and select **Reuse folder**. For a separate destination, choose a parent and select **Create subfolder**. Sync writes local archives over matching names. Restore any older saves you need before syncing.

Linking Vita3K or Vita3K Plus grants Vita Native read access to the source. Choose the storage folder containing `ux0` (such as a Vita folder on an SD card), then open a supported title and choose Build. The app can reuse the linked game folder without selecting its files again. Choose **Link without user data** if you only want games, DLC, and matching licenses. Vita Native copies game data when needed and writes its changes to its own storage.

Vita3K can run games whose executable is still encrypted inside a SELF container. A separately configured local build with game-license support can look up the matching base-game license in the linked library and prepare the executable in Vita Native's staged copy. Firmware-only builds cannot decrypt those executables. Neither path edits the original Vita3K folder or guarantees every title can be recompiled and played.

When a linked game (or a manually selected extracted game folder) contains the uncompressed, already-decrypted SELF wrapper used by older Vita3K installs, Vita Native can extract its existing ARM ELF into a private build workspace. It adds the verified ELF to Vita Native's own staged copy and never rewrites the source folder or the original eboot. This is a format conversion, not decryption. Encrypted executables, PFS-protected data, and unsupported wrapper layouts still need a compatible input or a separately configured development builder. A game that runs in Vita3K is not necessarily supported by Vita Native.

During setup, choose a separate location for **Vita Native storage**. To change it later, go to **Settings → Library → Folders → Vita Native storage**. Choose a device folder on internal storage, an SD card, or a supported USB drive, then select **Allow access to play from this folder** and enable Android’s **All files access** for Vita Native. New game data and DLC are installed under **Vita Native/Game data**. The runtime reads them there during gameplay. Keep the drive connected while building or playing.

Use **Move game files and DLC here** to move existing installs. Vita Native verifies each copy before freeing its old internal game files. **Use private internal storage** copies active game data back to the device. Bring the old drive online before switching back or moving to another drive.

Compiled code, generated runtime images, active saves, prepared firmware, and temporary compiler files use internal storage. The selected folder can also keep build and save archives and a firmware copy. If the provider only supports archive storage, extracted game files and DLC stay internal. Use **Sync now** to retry a failed archive copy.

## Manage compiled builds

In builder-enabled APKs starting with version 0.11, exit gameplay and open **Game settings**. Open **Game settings → Game data → Build files** for build status, updates, and the export, move, import and delete actions.

- **Export build ZIP** copies the compiled build to a location you choose.
- **Move build to ZIP** saves and verifies a copy at your chosen location, then removes the local compiled files. Import the ZIP before playing again.
- **Import build ZIP** restores a build when its matching game data is present and there is no complete local build. Build ZIPs are tied to the installation that exported them. They work across app updates. Clearing app data or uninstalling removes the key required to restore them.
- **Delete local build** frees the space used by the compiled files after confirmation. You can rebuild the game or import an earlier ZIP.

These operations preserve game data, saves, installed DLC and settings.
