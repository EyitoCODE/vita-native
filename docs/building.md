# Building Vita Native

This guide covers local builds. For the launcher, device requirements, and first-run steps, see the [README](../README.md#build-and-use-the-app). For the RP6 dev app, production signing, and public release process, see [Releasing Vita Native](releasing.md).

## Prepare firmware for the public APK

Vita Native 0.11 takes four decrypted firmware modules in one ZIP. Sony supplies an encrypted `PSVUPDAT.PUP`. Putting that file inside a ZIP leaves it encrypted.

1. Download PS Vita system software **3.74** from [PlayStation Support](https://www.playstation.com/en-ca/support/hardware/psvita/system-software/) and save it as `PSVUPDAT.PUP`.
2. On a computer with Python 3, use the `decrypt` folder from the matching [nativ-SP source revision](https://github.com/Luufen/nativ-SP/tree/93bf3631a779ec239e2b83d6b92bc3b54a9053b6/decrypt). Place `PSVUPDAT.PUP` in that folder and run the commands below from there.
3. Copy `vita-firmware.zip` to the handheld. In the build screen, select it under **Choose firmware ZIP**.

```sh
python -m pip install pycryptodome==3.23.0
python -m vitadecrypt.pup PSVUPDAT.PUP extracted-firmware
```

Run this as a single command to put the four modules directly at the ZIP root.

```sh
python -m zipfile -c vita-firmware.zip extracted-firmware/vs0/sys/external/libc.suprx.elf extracted-firmware/vs0/sys/external/libfios2.suprx.elf extracted-firmware/os0/us/libgxm_es4.suprx.elf extracted-firmware/os0/us/libgpu_es4.suprx.elf
```

If you already have the four supported decrypted modules, select the files themselves when creating a ZIP so they are directly at its root.

### On-device setup in development builds

Builder toolkits packaged with `--firmware-crypto` can prepare firmware on Android from **Firmware setup** in the setup guide or the build screen. Choose **Download official firmware** to fetch Sony’s 3.74 PUP, or select a PUP or ZIP you already have. Vita Native verifies the firmware and saves a private ZIP shared by all game builds.

Linking the Vita3K or Vita3K Plus storage root can import the matching 3.74 modules from `vs0` and `os0`, or use a recognized firmware ZIP or PUP found beside `ux0`. If the selected folder exposes only `ux0`, use **Firmware setup** to download or import the firmware.

## Build on the handheld

The builder-enabled APK needs a compatible shared Android runtime, local title metadata, and a tool bundle. Assemble it on a computer before building games on Android.

1. Use matching Project Nativ and nativ-SP sources and Android tools. The original prototype used nativ-SP commit `93bf3631a779ec239e2b83d6b92bc3b54a9053b6` and the SDL3 3.4.16 source archive. Run `tools/integrate_runtime.py` on the local exporter and then `tools/split_android_runtime.py` to enable a separately loaded guest. Build the runtime with `TARGET=android-arm64` and `VITANATIVE_SPLIT_DIR` pointing to your output directory. The builder needs `libmain.so`, `libSDL3.so`, and the Vulkan and driver helper libraries from the matching Android toolchain.
2. Use `tools/package_android_builder.py` to assemble the ARM64 Zig toolchain, the Android CPython runner and libraries, Capstone, the selected Project Nativ sources and pack files, and the local Android compiler kit. Run it with `--help` for the required input paths. The toolkit is built from local dependencies.
3. Prepare a title-profile directory with `title.json`, `launch.txt`, `stamp.txt`, and `data.txt`. The JSON specifies `title_id`, `label`, `features`, and an optional `module` basename. Use the matching export's `data.txt` with its data ID and size limit, then add an `eboot_sha256` line containing the SHA-256 digest of the decrypted executable. For a named guest library, set `VITANATIVE_GUEST_NAME` when producing the split runtime so the name matches the profile.
4. Replace the example paths below to build and install the APK.

```sh
python tools/build_debug.py --jdk "/path/to/jdk" --platform "/path/to/android-35" \
  --build-tools "/path/to/build-tools" --builder "/path/to/toolkit" \
  --runtime "/path/to/shared-runtime" --profile "/path/to/title-profile" \
  --exporter "/path/to/nativ-SP" --sdl "/path/to/SDL3-3.4.16.tar.gz"
adb install -r build/vita-native-builder-debug.apk
```

For an isolated RP6 dev install, add `--rp6-dev` and install `build/vita-native-rp6-dev.apk`. For existing installations, Android needs a matching signing key for in-place updates. [Android app signing](https://developer.android.com/studio/publish/app-signing#considerations)

### Inputs and output

- Supply a matching decrypted game ZIP or an extracted game folder, such as Vita3K's `ux0/app/<TITLE_ID>`. When you choose a folder, Vita Native checks its title ID and executable header before enabling the build button. The public builder needs a decrypted ARM ELF named `eboot.bin` or `eboot.bin.elf`. A Vita3K game folder can still contain a Vita SELF container even if its game assets are decrypted. Recompilation depends on the executable and available modules.
- Follow the [firmware preparation steps](#prepare-firmware-for-the-public-apk). The toolkit option `--firmware-crypto` enables official PUP and system module preparation. The separate `--game-license` flag enables local game license support in private builds.
- Keep at least 2 GB of internal space free before starting. Larger builds can need more. The builder keeps generated code, images, and native modules with the title's app-private data.
- To start a queued build only while charging or overnight, use **Settings → Library → Builds**. To diagnose a failure, export the build log from the build screen.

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

### Vita Native storage in development builds

Linking Vita3K or Vita3K Plus grants Vita Native read access to the source. Game data, DLC, and saves are copied when needed. Vita Native writes its changes to its own storage.

During setup, choose a separate location for **Vita Native storage**. To change it later, go to **Settings → Library → Folders → Vita Native storage**. Choose a device folder on internal storage, an SD card, or a supported USB drive, then select **Allow access to play from this folder** and enable Android’s **All files access** for Vita Native. New game data and DLC are installed under **Vita Native/Game data**. The runtime reads them there during gameplay. Keep the drive connected while building or playing.

Use **Move game files and DLC here** to move existing installs. Vita Native verifies each copy before freeing its old internal game files. **Use private internal storage** copies active game data back to the device. Bring the old drive online before switching back or moving to another drive.

Compiled code, generated runtime images, active saves, prepared firmware, and temporary compiler files use internal storage. The selected folder can also keep build and save archives and a firmware copy. If the provider only supports archive storage, extracted game files and DLC stay internal. Use **Sync now** to retry a failed archive copy.

## Manage compiled builds

In builder-enabled APKs starting with version 0.11, exit gameplay and open **Game settings**. The four actions appear under **Build files** on the overview. Select **Build files** for details and the local build status.

- **Export build ZIP** copies the compiled build to a location you choose.
- **Move build to ZIP** saves and verifies a copy at your chosen location, then removes the local compiled files. Import the ZIP before playing again.
- **Import build ZIP** restores a build when its matching game data is present and there is no complete local build. Build ZIPs are tied to the installation that exported them. They work across app updates. Clearing app data or uninstalling removes the key required to restore them.
- **Delete local build** frees the space used by the compiled files after confirmation. You can rebuild the game or import an earlier ZIP.

These operations preserve game data, saves, installed DLC and settings.
