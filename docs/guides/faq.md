# Vita Native FAQ

The [v0.12.0 player guides](https://github.com/EyitoCODE/vita-native/blob/899798ac2f939fac398fe6934668a13e02a48d7e/docs/guides/README.md) cover the current public APK. The answers below cover the **unreleased v0.15.29 candidate**. Menu names may differ in older builds.

For errors, start with [Troubleshooting](troubleshooting.md). See [Known limitations](known-limitations.md) for device and game coverage.

## Getting started

**Is Vita Native an emulator, and do I need a PC?** Vita Native recompiles supported PS Vita games for Android. You can prepare firmware and build games on the device. Bring your own compatible game files and follow [setup and firmware](setup-and-firmware.md).

**Will Android 11/12, Mali, or my ARM64 phone work?** Start with ARM64 Android 13 or later and the system GPU driver. The candidate's installation minimum is Android 11. Coverage for Android 11/12 and Mali GPUs is limited.

**Why can't I choose the root of a drive or Download in the picker?** Android limits access to some folders. Choose a dedicated subfolder you can open. You can use private internal storage without granting **All files access**.

## Library, firmware, and builds

**Can I link my Vita3K folder and play everything immediately?** Linking a Vita3K or Vita3K Plus folder lets you review eligible, already readable game files. Each game still needs a supported edition and a compatible executable. Check the title ID, region and revision before building.

**Can I install a PKG?** The v0.15.29 preview includes a [local base-game PKG review](first-build.md#installing-a-compatible-pkg). Use the matching license for that edition. The US Gravity Rush check (PCSA00011) does not verify the European edition or other packages.

**Why is the game missing or why do I see a letter instead of art?** Clear the library filters and check access to the source folder. A game can still be present if its artwork is missing. The build queue uses the Vita Native logo when artwork is unavailable.

**Do I need to download firmware for every game?** Prepare supported firmware once and wait for verification. Vita Native reuses it. See [firmware setup](setup-and-firmware.md#4-prepare-firmware-once-on-the-android-device).

**Can I queue several builds or leave the device while it works?** Use **Build All** where available to review eligible games. Check the [Build Queue](first-build.md#review-and-queue-the-build) for progress or a waiting job. Keep storage connected and avoid force-stopping the app.

**How many compiler workers should I use?** Start with **1**, the default. You can select 1–8 workers. The builder may use fewer depending on CPU and available memory. Higher counts can increase heat and battery use, slow the device through throttling or cause a build to fail. This setting affects compilation only.

**Can everything live on SD?** Supported game data and DLC can use external storage. Leave internal space for compilation and active builds. See [storage and cleanup](storage.md).

## Playing and changing settings

**What does Continue do?** It launches the last ready game. Load your progress inside the game. If a warning appears, [review your build options](upgrade.md). Long-press a game for [settings and controls](playing-and-settings.md).

**How do I open the Quick menu?** Try **Start + Select** on a controller or Android Back if enabled. Review **Controls → Quick menu activation methods** if your gesture or shortcut does nothing. [See the menu and controls](playing-and-settings.md#use-the-in-game-menus).

**Why don't I see Save?** In versions with a **Save** button, make a change first. Check whether the change applies to this game or all games. Some settings take effect after a restart.

**Does the FPS counter speed up the game?** No. The overlay measures frame rate. Check actual game speed and audio with the default settings.

**A custom driver made it worse. What should I change?** If your build offers driver selection, return to the system driver. Try native render scale and default settings, then change one option at a time.

## Saves, updates, and reports

**Will a folder link sync my Vita3K saves and trophies?** Imports copy eligible data into the selected profile. Later changes do not sync automatically. Use in-game saves for migration. Emulator save states are incompatible.

**Why does my patched launch look like it lost progress?** Where **Patched Play** is available, check which variant and profile you launched. Stock and patched saves can be separate. Verify both before restoring anything.

**Do I have to uninstall or rebuild after updating?** [Back up your saves](upgrade.md) and keep the original game files. Once the update is published, install it over your current copy. The app won't rebuild games automatically. An eligible game may offer **Play older build** after a warning. Other games require a reviewed rebuild from the matching source.

**Which logs should I send?** Include the stage, the exact message and a short redacted excerpt if needed. Never share games, firmware, keys, licenses or saves. See [the bug report guide](report-a-problem.md).
