# Vita Native FAQ

For symptoms and messages, start with [Troubleshooting](troubleshooting.md). For hardware and feature boundaries, see [Known limitations](known-limitations.md).

## Getting started

**Is Vita Native an emulator, and do I need a PC?** It's a native builder and launcher for supported PS Vita games. A PC isn't required for normal on-device firmware preparation and building with the builder APK. You still need your own compatible game files. See [setup and firmware](setup-and-firmware.md).

**Will Android 11/12, Mali, or my ARM64 phone work?** Start with an ARM64 device running Android 13 or later. Installation alone doesn't establish GPU, driver, or game compatibility. Android 11/12 and broad Mali coverage aren't verified. Begin with the system GPU driver.

**Why can't I choose the root of a drive or Download in the picker?** Android limits what some pickers can grant. Choose a dedicated, accessible subfolder instead; don't use an app-private directory as a workaround. **All files access** is optional for compatible direct SD playback, not required for a normal internal setup.

## Library, firmware, and builds

**Can I link my Vita3K folder and play everything immediately?** No. Linking can discover games and matching data; native building still needs a supported exact title and usable executable. An encrypted SELF or license folder by itself isn't a promise that this release can build it.

**Why is the game missing or why do I see a letter instead of art?** Check the library filters and source folder access first. A missing cover isn't the same as missing game data. For compatible titles you can choose custom art in game settings.

**Do I need to download firmware for every game?** No. Prepare supported firmware once, then reuse it. An official PUP and a prepared firmware ZIP are different formats. See [setup](setup-and-firmware.md#4-prepare-firmware-once-on-the-android-device).

**Can I queue several builds or leave the device while it works?** Open Navigation → **Build All** to review and queue available unbuilt games. The queue runs one at a time and may wait for charging or a start window. Do not force-stop the app or disconnect storage while it builds. See [Build Queue](preview-v0.15/build-queue.md).

**Can everything live on SD?** No. With the appropriate access, supported extracted game data and DLC can be external. The compiler and active builds still need internal space. See [storage and cleanup](storage.md).

## Playing and changing settings

**What do green and yellow checks mean?** Green is ready to launch; yellow opens the build checklist. Long-press for settings; don't long-press just to launch. [Library and controls](playing-and-settings.md).

**Why don't I see Save?** In the compatible native drawer, it appears at bottom-left after a pending edit. Saving can prompt you to restart now or later. Not all runtime or patch launch types use the same panel.

**Does the FPS counter speed up the game?** No. The overlay reports measurements. The original game's timing, supported patches, display refresh, and generated frames are different things. Start with stock settings for a comparison.

**A custom driver made it worse. What should I change?** Return to the system driver and normal render scale, and retry once with optional patches and frame generation off. Avoid changing several other options before checking the result.

## Saves, updates, and reports

**Will a folder link sync my Vita3K saves and trophies?** No. Supported imports copy or merge eligible data into the chosen Vita Native profile. They aren't live sync. Emulator save states and native save files aren't interchangeable.

**Why does my patched launch look like it lost progress?** Stock Play and Patched Play have separate saves. Check which variant and profile you launched before restoring anything.

**Do I have to uninstall or rebuild after updating?** Don't uninstall to upgrade. [Back up and install over v0.12.0](upgrade.md), then try an existing build and save. If play fails, check the exact error and source access before deciding to rebuild.

**Which logs should I send?** Send a stage, the exact message, and a short redacted excerpt if needed. Never send games, firmware, keys, licenses, or saves. See [the bug report guide](report-a-problem.md).
