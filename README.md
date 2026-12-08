# Vita Native

Vita Native is an Android library prototype for supported PS Vita games. The first app opens an existing native Android package for Muramasa Rebirth US (`PCSE00240`, version 1.00), and creates Android and frontend shortcuts. Its private RP6 build has verified physical and touch controls, music, repeated save/load, and a 30 FPS gameplay baseline. Preparing and installing native packages still uses Project Nativ on the PC.

## Build and use the app

Build `app` in Android Studio with JDK 17 and Android SDK Platform 35, or use
`python tools/build_debug.py --jdk <jdk> --platform <sdk-platform> --build-tools <build-tools>`.
The standalone tool writes `build/vita-native-debug.apk`. Install on Android 13 or later alongside your own Project Nativ build of Muramasa. The Play button opens that package's setup screen, where you can start the game.

## First milestone

1. Use the existing Project Nativ PC-assisted ARM64 build. Give each library entry a title ID, build status, and installed target. Keep saves associated with the title.
2. After a successful install, offer **Pin Android shortcut**, **Export .psvita shortcut**, or both. Keep those actions available from the game's detail screen.
3. Test both shortcuts against the same installed native build on the RP6. Confirm that ES-DE groups the file under **PlayStation Vita** and uses the Vita Native launch command. If a build is missing, open its library entry with a clear install or rebuild action.
4. Add a second supported title before expanding to on-device builds.

## Shortcuts

- **Android** uses the launcher’s pinned shortcut API where supported. The shortcut passes a validated title ID to Vita Native, which resolves it against its installed library.
- **ES-DE** exports a plain UTF-8 text file named for the game, such as `Muramasa Rebirth.psvita`, containing `PCSE00240` on one line. The user selects the frontend's `ROMs/psvita` folder with Android's directory picker. ES-DE's default Vita command opens Vita3K. Vita Native needs its own alternate emulator entry to route the same title ID to the native build. Other frontends will be tested separately.

[Android pinned shortcuts](https://developer.android.com/reference/android/content/pm/ShortcutManager.html) · [ES-DE PlayStation Vita setup](https://docs.es-de.org/userguide/)

For ES-DE on Android, add this command to the `psvita` system in your custom
`es_systems.xml`, alongside any existing Vita3K commands. Choose **Vita Native
(Standalone)** as the alternate emulator for Muramasa.

```xml
<command label="Vita Native (Standalone)">%ANDROIDAPP%=dev.vitanative.library/dev.vitanative.library.LibraryActivity %ACTION%=dev.vitanative.library.PLAY %EXTRA_title_id%=%INJECT%=%ROM%</command>
```

The direct Android launch entry point can also be tested with:

```text
adb shell am start -n dev.vitanative.library/.LibraryActivity -a dev.vitanative.library.PLAY --es title_id PCSE00240
```

## Interface

Start with a controller-first, PS4-inspired horizontal library and a separate utility row for settings and storage. Use an original color palette, typography, icons, motion, and layout proportions. Each game tile opens a detail screen with Play, Build, and Shortcuts. The D-pad and touch must work through the same actions, with a visible focus indicator and Back returning to the previous game tile. Keep navigation independent of the theme so other console-inspired themes can be added later.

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
| About | App version, project links, and credits. |

Press and hold a game tile in Library, or select **Game settings** on the entry,
to open that game's settings. A game can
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

Other Settings sections use grouped mini-tabs: Console (Runtime, Game), Graphics (Image, Performance, Driver), Controls (Navigation, Game controls), Screens (Displays, Android), Users (Profiles, Vita3K), App (Startup, Android), Help (Guides, Support), Developer (Diagnostics, Runtime), and About (Overview, Credits).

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
controller Guide button to open the Vita Native sidebar. It offers Resume,
Game settings, FPS overlay, and Exit to library. Game settings opens the existing
native runtime editor for button mapping, touch layout, graphics and audio.
The gameplay continues while the Android sidebar is open.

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
