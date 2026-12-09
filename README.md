# Vita Native

Vita Native is an Android library prototype for supported PS Vita games. Muramasa Rebirth US (`PCSE00240`, version 1.00) can open through a standalone Project Nativ package or a private hosted build of Vita Native. Android and frontend shortcuts use the same title ID for both. The standalone RP6 build has verified physical and touch controls, music, repeated save/load, and a 30 FPS gameplay baseline.

## Build and use the app

On first launch, choose **Vita3K**, **Vita3K Plus**, or manual setup. For either
emulator, select its Android-accessible storage folder or its `ux0` folder.
Vita Native links the games and DLC and can use a matching base-game license
when building a title. If the selected folder contains a 3.74 PUP named
`PSVUPDAT.PUP` or `PSVUPDAT-3.74.PUP`, it is preselected in PUP-enabled builds.
Setup copies title-matched Vita3K saves into empty Vita Native save locations,
including games you have yet to build. If the folder contains multiple Vita3K
users, setup asks which user's saves to copy. For a manual replacement, open
**Saves** in the built game's settings and choose a save from the linked folder
or a ZIP containing the game's title-ID folder. Vita Native backs up the current
save before replacing it.

Manual setup lets you register game, DLC, build, and frontend folders
individually. Use **Settings → App → Startup → Edit setup** to change your
choices or disconnect the emulator folder. **Restart setup guide** opens the
initial choices again. Linked source files stay in their original folders.

Build `app` in Android Studio with JDK 17 and Android SDK Platform 35, or use
`python tools/build_debug.py --jdk <jdk> --platform <sdk-platform> --build-tools <build-tools>`.
The standalone tool writes `build/vita-native-debug.apk`. Install on Android 13 or later alongside your own Project Nativ build of Muramasa. The Play button opens that package's setup screen, where you can start the game.

### Private hosted Muramasa build

The hosted build installs under `dev.vitanative.library` with the same local launcher signing key. Play, Android pinned shortcuts and ES-DE resolve `PCSE00240` to the hosted build. If the legacy package is still installed, **Builds → Open standalone build** opens the legacy copy and its saves.

Prepare a private US 1.00 export with `tools/integrate_runtime.py` and Project Nativ's `export-apk PCSE00240 … --abi arm64 --data apart`. Use the matching nativ-SP source and SDL3 3.4.16 source archive from its Android toolchain. The prototype was developed against nativ-SP `93bf3631a779ec239e2b83d6b92bc3b54a9053b6`.

```text
python tools/build_debug.py --jdk <jdk> --platform <sdk-platform> --build-tools <build-tools> --muramasa <private-export.apk> --exporter <nativ-SP-source> --sdl <SDL3-3.4.16.tar.gz>
adb install -r build/vita-native-muramasa-debug.apk
```

On first launch, **Choose game ZIP** accepts the matching Project Nativ data ZIP or
a ZIP of the complete decrypted US 1.00 dump. The ZIP may contain the game files
at its root or in one `app0` directory. Vita Native checks the file layout and
`eboot.bin` against the packaged build before installing the data. This Android
step prepares the data for the private APK's existing compiled runtime.

### On-device build development

[Soul Sacrifice Delta](https://github.com/vita-recomps/ss-delta/blob/main/docs/decisions.md#d27--android-the-apk-builds-the-game-on-the-device-python-capstone-and-zig-ride-in-it-accepted-2026-11-20)
packages its ARM64 build tools and loads the resulting modules from app-private
storage. [J-Stars Victory VS+](https://github.com/PotatoRecomp/JSTARSVICTORYVSPLUS-PSVITA-ANDROID)
documents an Android dump importer that merges the base game and update.
[Gravity Rush](https://github.com/h5nlol/GRportStaticRecomp#building) documents a
desktop recompilation and Android APK build, followed by a game import on Android.

#### Split Muramasa developer build

Run `python tools/split_nativ.py <nativ-SP-source>` on the same local checkout
used for the private export. Run Project Nativ's `build PCSE00240` with
`TARGET=android-arm64` and `VITANATIVE_SPLIT_DIR=<output-directory>` using the
same pack, game and firmware inputs as the export. This produces a runtime
`libmain.so` and a separately loadable `libvitanative_muramasa.so`. Add
`--muramasa-split <output-directory>` to the private APK build command above.

The development tools under `tools/android` can run Project Nativ analysis and
generation with Android CPython, Capstone and the checkout's `decrypt/nidmap.tsv`,
then compile the generated C
with ARM64 Zig and Android NDK headers. Keep the validated module and its five
generated memory images together under `files/games/PCSE00240/modules/` in the
split APK's private storage. The loader uses the complete set when present.
The hosted game continues to use its existing
save and settings directories. Game and firmware inputs and generated outputs
stay in the local build workspace.

#### Build on the handheld

For a local developer APK, use `tools/package_android_builder.py` to assemble
ARM64 Zig, the Android CPython launcher and libraries, Capstone, the Android
NDK headers and linker stubs, and the matching Project Nativ source and pack.
Supply that directory as `--muramasa-builder` alongside `--muramasa-split`.
This APK ships the runtime and build tools. Its game module and memory images
are built from the player's files on Android.

The build screen and background notification show the current step out of eight,
from firmware preparation through installation. The screen also shows bytes
copied, native files compiled, and elapsed time. Compilation fills available
CPU slots as files finish, with RAM reserved for Android. Large game dispatchers
use an indexed address table to avoid optimizing a single switch with thousands
of cases.

For a direct builder APK, run `tools/build_debug.py` with `--builder <toolkit>`,
`--runtime <arm64-library-directory>`, `--profile <title-profile-directory>`,
`--exporter <nativ-SP-checkout>`, and `--sdl <matching SDL source archive>`.
The runtime directory contains the split `libmain.so`, SDL3 and the Android
driver libraries. The profile contains `title.json` with `title_id`, `label`,
`features` and an optional `module` basename, along with the matching
`launch.txt`, `stamp.txt`, and `data.txt`. Use the Project Nativ export's
`data.txt` with its data ID and size limit, and add `eboot_sha256` followed by
the SHA-256 digest of the decrypted executable. For a second title, set
`VITANATIVE_GUEST_NAME` when producing its split runtime so the native module
and APK profile agree. A builder APK packages a shared native host and keeps
each locally compiled guest module in its own title directory.

In Library, select **Build** for a title with a packaged profile. Choose the
matching decrypted game ZIP or its extracted Vita3K `app/<TITLE_ID>` folder.
The dump needs the decrypted executable as `eboot.bin.elf` or `eboot.bin`.
Choose a ZIP containing the supported decrypted
firmware files `libc.suprx.elf`, `libfios2.suprx.elf`, `libgxm_es4.suprx.elf`
and `libgpu_es4.suprx.elf` at its root. With a PUP-enabled toolkit, you can also
select the full official Sony 3.74 `PSVUPDAT.PUP`. Build that toolkit by running
`tools/android/build_firmware_crypto.py <PyCryptodome-source> <Android-arm64-compiler> <output>`
and passing `--firmware-crypto <output>` to `tools/package_android_builder.py`.
Tap **Build on this device**. Keep at
least 2 GB of internal storage free. **Play** and **Game settings** become
available once the game files, module, and memory images are installed.

**Settings → Library → Builds** controls whether queued builds wait for charger
power or the overnight window. The build screen can export its log. The storage
screen shows the selected build folder's volume and the separate internal space
used by the compiler. For a test install alongside the existing app, set
`--application-id` to a different package. Android labels this install
**Vita Native Test**. To update an existing package in
place, pass its original signing key with `--keystore`.

**Game settings → DLC** can import a matching decrypted ZIP or an extracted
add-on folder containing `sce_sys/param.sfo`. Set **DLC folder** in Settings
to discover matching add-ons in an existing Vita3K `addcont` tree. The runtime
reads installed add-ons on the next start. Quit the game before importing or
removing an add-on.

#### Experimental builds and compatibility

An APK with the on-device toolkit offers **Build** for Vita retail titles
discovered in a registered game folder. The build screen preselects the
discovered source folder. Project Nativ generates a profile for that copy from
its executable and available modules. The resulting module and launch data
live in Vita Native’s private storage under the title ID.

Use a decrypted game folder or ZIP, and supply the game’s matching local
`.rif` or `work.bin` if the executable is still inside an encrypted SELF
container. For a Vita3K setup, look in `ux0/license/<TITLE_ID>` for the license
whose content ID matches the base game. The APK needs the firmware crypto
toolkit to read these licenses. For experimental games, the full 3.74 PUP can
also supply additional system modules such as the video and font libraries.
Availability of modules and runtime functions varies by title.

**Built** shows local builds. **Fully playable** is the maintainer-reviewed
list. Use **Report compatibility** from Game settings or the build screen to
share the title ID, version, device and test result through Android. Testers
with repository access can also open a GitHub issue draft. Include how far
you played and which features you tried. Maintainers
can add an exact title ID and version to `FULLY_PLAYABLE` in `Game.java` after
verification.

For rendering and gameplay reports, open the in-game sidebar and select
**Export session logs** to save the current and previous session logs as a ZIP.
Include the affected scene, render scale, and a screenshot or short recording
when sharing the report.

For an existing standalone save, exit gameplay, install the hosted APK, and run the copy before first Play. Pick a new local backup directory under `build/` or another private location. The tool copies `fs/savedata0` and `settings.ini` when present, keeps the original on the RP6, and refuses to overwrite an existing hosted title directory. Keep the standalone package until you have loaded the copied save. This copies Project Nativ saves. PS Vita and Vita3K save compatibility still require validation.

```text
python tools/migrate_muramasa.py --backup build/muramasa-rp6-backup
```

### Transfer a hosted save

Quit Muramasa and open **Game settings → Saves → Back up saves → Export ZIP**. Save the ZIP in a folder you can copy to the other device, then open **Game settings → Saves → Import saves** there. Import also accepts a compatible Project Nativ Muramasa save ZIP with the contents of `savedata0`, including hidden files such as `.slot0`. Restore, import, and delete back up the current save to the local **Restore saves** list first.

**Settings → Saves** shows the location for each title. Hosted saves are in Vita Native's private storage, so use Export ZIP from the Saves tab to move them between devices.

Open Muramasa and use the system document picker to choose the matching Project Nativ data ZIP. The hosted setup checks the export's data ID, imports `app0`, and keeps runtime state under `files/games/PCSE00240`. Keep the existing Vita Native installation and signing key to retain launcher profiles, settings and GPU driver links through the update.

The builder packages the export's ARM64 `.so` files and launch images at build time. SDL and Project Nativ run in Vita Native's `:game` process so exiting gameplay tears down the native and Vulkan process state. The build reuses the runtime's setup, driver import, option validation and in-game sidebar. It stages the exporter sources and carries forward the export's license notices. Keep the compiled APK and game data private.

The standard export links the title and runtime into `libmain.so` and uses fixed SDL/JNI names. The split developer build separates Muramasa's generated code. A second hosted title needs its own validated compatibility profile, title-scoped data/assets and an explicit native entry point or library naming strategy. The library's discovered PKGs and game folders are inventory. They do not establish compatibility. Use the physical PS Vita as a reference for save/load, input, audio, frame pacing and rendering on the same region and game version.

## Compatibility milestones

1. Verify hosted Muramasa's first setup, save migration, sidebar, controller, drivers and both shortcut types on the RP6. Confirm that ES-DE groups the file under **PlayStation Vita** and uses the Vita Native launch command.
2. Compare the same game version on an original PS Vita and the RP6.
3. Apply the module format to a second validated title. Muramasa US 1.00 was built and launched on the RP6 using an extracted game folder and Sony's official 3.74 update.

## Shortcuts

Open **Game settings → Shortcuts → Create shortcut** for the selected game.

- **Android** uses the launcher’s pinned shortcut API where supported. The shortcut passes a validated title ID to Vita Native, which resolves it against its installed library.
- **ES-DE** exports a plain UTF-8 text file named for the game, such as `Muramasa Rebirth.psvita`, containing `PCSE00240` on one line. The user selects the frontend's `ROMs/psvita` folder with Android's directory picker. ES-DE's default Vita command opens Vita3K. Vita Native needs its own alternate emulator entry to route the same title ID to the native build. Other frontends will be tested separately.

[Android pinned shortcuts](https://developer.android.com/reference/android/content/pm/ShortcutManager.html) · [ES-DE PlayStation Vita setup](https://docs.es-de.org/userguide/)

For ES-DE on Android, add this command to the `psvita` system in your custom
`es_systems.xml`, alongside any existing Vita3K commands. Choose **Vita Native**
as the alternate emulator for Muramasa. An existing **Vita Native (Standalone)**
entry with the same command also opens the hosted build when present.

```xml
<command label="Vita Native">%ANDROIDAPP%=dev.vitanative.library/dev.vitanative.library.LibraryActivity %ACTION%=dev.vitanative.library.PLAY %EXTRA_title_id%=%INJECT%=%ROM%</command>
```

The direct Android launch entry point can also be tested with:

```text
adb shell am start -n dev.vitanative.library/.LibraryActivity -a dev.vitanative.library.PLAY --es title_id PCSE00240
```

## Interface

The controller-first library uses a horizontal game row. Select a game, then use **Play** or **Game settings** at the bottom right. The D-pad and touch use the same actions, and Back from game settings returns to the Library.

The main tabs are **Library**, **Builds**, **Storage**, and **Settings**.
The top toolbar shows the current tab beside Back, including the current
Settings section. Use touch or the D-pad to navigate. L1 and R1 switch main
tabs by default.
Storage shows free internal space and links to Android's storage controls.
Builds shows installation status and links to the PC build instructions.

| Settings tab | What it controls |
| --- | --- |
| Library | Game/build/frontend folders, rescans, build preferences, storage tools, and recent playtime. |
| Console | Information about where to set in-game audio. Per-game settings can also open native setup. |
| Graphics | Render scale, anti-aliasing, sharpening, and the FPS overlay. |
| Controls | L1/R1 navigation in Vita Native. Per-game settings can open native setup. |
| Screens | Android's default display or a secondary display when Android permits the native build to start there. The setting routes the launch and does not split gameplay across two screens. |
| Users | Create and switch local launcher profiles, or create a profile linked to a Vita3K user directory. |
| App | Startup page and a link to Android's app settings. |
| Help | Build instructions, shortcut instructions, and GitHub issues. |
| Developer | Copy device, app version, and installed build diagnostics. |
| About | App version, credits, and planned features. |

Press and hold a game tile in Library, or select **Game settings** on the entry,
to open a game overview with Play, Graphics, Game options, Controls, Display, and
Shortcuts. Back returns from a category to the overview. A game can
override shortcut type, export folder, launch confirmation, graphics, and display selection,
or inherit the active profile's defaults. The Default profile keeps settings
from earlier Vita Native versions.

To link Vita3K, choose **Settings → Users → Import Vita3K user** and pick the user
directory that contains `savedata`, for example `ux0/user/00`. If Android's
folder picker hides that location, use a copy in shared storage. The profile
keeps read access to that directory. The installed native build manages its
own saves, audio, and in-game controls.

### Library storage and playtime

**Settings → Library → Folders** registers directories on internal storage or
an SD card through Android's folder picker. Rescan finds Vita game folders
containing `sce_sys/param.sfo`, Vita PKG headers, and APK files in build folders.
Pick **Rescan a game** to filter sources by title ID. The frontend folder is the
default starting point for shortcut exports unless an existing preference
overrides it.

**Builds** saves charging and overnight preferences. Building still happens on
the PC and is not scheduled by these settings. **Space** links PKGs or extracted
folders in place. A compatible native APK is still required to play. Duplicate
cleanup compares complete files and asks which copy to remove. Moving a PKG
or APK verifies the destination before removing the source.

**Playtime** uses Android Usage Access if you enable it. It shows native game
sessions from available recent history, up to seven days.

### Native graphics integration

For a compatible nativ-SP checkout, run
`python tools/enable_nativ_graphics.py <nativ-source-directory>` before exporting
the game APK. Install the exported APK alongside Vita Native. For an in-place
update use the same package name, export signing key, and game data as before.

Vita Native sends the active profile's graphics choices on Play, including
Android and frontend shortcuts. Compatible builds apply them at game startup.
**Native build default** uses the installed game's settings for that option.
Older APKs still launch and keep their existing settings.

[Sony's PS4 home screen guide](https://manuals.playstation.net/document/en/ps4/basic/screens.html)
informed the separation of the library and utility row. Peanuts Native's
library and grouped Settings screens on the RP6 informed how Vita Native
organizes shortcuts, storage, and project information. Its distinction between
default and per-game settings informed Vita Native's override behavior. The
Muramasa launcher informed the game settings entry point and Android file picker.

## Credits

- [Project Nativ](https://github.com/TheLostPantheon/nativ) and [nativ-SP](https://github.com/Luufen/nativ-SP) provide the Vita recompilation and Android export foundation.
- [Peanuts Native](https://github.com/igawa6/peanuts-native) inspired the library, build workflow, and [shortcut design](https://github.com/igawa6/peanuts-native/blob/main/peanuts/docs/LAUNCHERS.md).
- [Vita3K](https://github.com/Vita3K/Vita3K) is the compatibility reference.

Document reused source and its applicable license and notices before incorporating it. User game files, firmware, keys, saves, and generated game builds stay local.

Other Settings sections use grouped mini-tabs: Console (Runtime, Game), Graphics (Image, Performance, Driver), Controls (Navigation, Game controls), Screens (Displays, Android), Users (Profiles, Vita3K), App (Startup, Android), Help (Guides, Support), Developer (Diagnostics, Runtime), and About (Overview, Credits, Future updates).

### Integrated game controls

Run `python tools/integrate_runtime.py <nativ-source-directory>` before exporting
the native APK to enable driver selection, touch controls and the game sidebar.
This includes the graphics integration. Exported packages need the same signing
key and package ID for an in-place update.

Import one or several ZIPs under **Graphics → Driver**, then use **Select GPU driver**
to switch between the named packages or the system driver. Imports are stored as
links with persistent access. Keep the original ZIPs in their selected folders.
The RP6 picker starts in the SD card Download folder. Vita Native grants the game read
access on launch. The native build validates and installs it with nativ-SP's
DriverStore and AdrenoTools integration. An unavailable or incompatible custom
driver uses the system driver with a message. Driver selection and touch controls
support global defaults and per-game overrides.

Under **Controls → Game controls**, select automatic, always-visible, or hidden
touch controls. Changes apply on the next start. Compatible games open directly
from Vita Native's Play action, including frontend shortcuts.

In a game, swipe in from the left edge, press Android Back, or press the
controller Guide button to open the session menu. It offers Resume, Quick settings,
the FPS overlay, frame capture, and Exit to library. Swipe in from the right edge
or hold Guide to open Quick settings directly. Gameplay pauses while Quick settings
is open. The panel has Display, Game, Controls, Performance, and Help tabs with
the native runtime's live options. L1 and R1 switch tabs with a controller.
Re-export the native game with the updated integration script to get the docked
Quick settings layout. Older compiled modules can still open their native editor.

On Android, F12 and **Capture frame** request one raw graphics frame. The
runtime limits the guest-memory shadow, process memory growth, capture time,
GPU synchronization calls, and file size. If a limit is reached, the reason
appears in the session log and the temporary file is removed. A completed
capture is saved as a `.vfc` file in the hosted game's private directory.
Rebuild the native host after running `tools/integrate_runtime.py` to pick up
these limits.

The launcher, prompts, sidebar, and native settings editor share the Vita Native
teal palette. The runtime integration script applies the theme when preparing an
exporter. Android's file picker follows the device's system theme.

### Runtime settings in the app

The runtime options are available as profile defaults and per-game overrides.
Console groups game timing, game language, audio and title-specific options.
Graphics groups image quality, performance, drivers and advanced rendering.
Controls includes input mode, touch visibility and size, stick sensitivity and
dead zones, gyro, controller mapping, keyboard mapping and mouse settings.
Screens includes picture fit, widescreen and HUD placement. Android games start
fullscreen automatically.
The in-game menu language is under Help.

Changes take effect on the next launch through Vita Native. The native build
reads validated startup overrides without rewriting its settings file.
Unmodified settings use the standard values displayed in Vita Native. A per-game
option can also follow the active profile's global default.

The app marks the actual standard choice with **(default)**, such as
**On (default)** or **1× (default)**. Each Settings section has
a **Reset** mini-tab. From global settings, section reset clears that section's
defaults and per-game overrides for the active profile. Reset all settings
clears the active profile's defaults and all its per-game overrides. Library
reset and a global full reset also restore the shared build scheduling preferences.
From game settings, reset applies only to that game's overrides.
Both actions ask for confirmation. Profiles, source folder registrations,
imported driver entries and game files are managed separately from these resets.

Library metadata refreshes when returning to the app and reports inaccessible
locations. Duplicate game sources share one tile, with extracted metadata and
artwork preferred over a PKG filename. Missing artwork uses a placeholder.
Cleanup and moves accept PKGs or APKs outside save directories, with confirmation
and content verification before source removal. If a selected driver ZIP is
unavailable, Play offers the system driver for that launch.

The export advertises title-specific capabilities and allowed frame rates.
Vita Native filters those per-game choices accordingly. Hardware-dependent
options such as gyro and camera require the corresponding device support.
Live actions such as recentering motion, taking a screenshot and current-frame
performance statistics are available in the in-game editor.

The shared option definitions are in
`app/src/main/assets/runtime-options.json`. The runtime integration script
also installs `tools/transfer_runtime_settings.py`, which connects them to the
native settings loader. Older native builds need re-exporting for these options.
