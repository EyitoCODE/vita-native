# Troubleshoot Vita Native by stage

**Public v0.12.0.** Start with the first thing that failed. A rejected input, a compiler error, and a crash after a successful build need different checks.

## Android won't install the APK

- Check **Android 13 or later** and **ARM64**. A 64-bit-capable chipset alone is not proof the installed Android build can run ARM64 apps. Android 11 and 12 are not supported by this release.
- Download **vita-native-0.12.0.apk** from the [official release assets](https://github.com/EyitoCODE/vita-native/releases/tag/v0.12.0), not the source ZIP, a developer archive, or a mirror. Retry the download if it may have been incomplete.
- For an update, use the official APK over your existing official install. A copy signed with a different key can't be updated in place with the official APK. **Don't uninstall or clear storage to work around this until you have an independent save backup.** [Android app signing](https://developer.android.com/studio/publish/app-signing#considerations)

## Firmware is missing, rejected, or won't download

- In **Firmware setup**, try **Download official firmware** on a working connection. If it won't complete, import Sony's official **3.74 PUP** using the app. A prepared firmware ZIP is a different file type; renaming a PUP or zipping it doesn't make a prepared ZIP.
- If you're importing from Vita3K, confirm the app can read the root containing the firmware, not only the **ux0** game-data directory.
- If you already selected firmware but the checklist does not say it's ready, check the message on the Firmware screen. Don't keep changing game files to troubleshoot a firmware error. See [Prepare firmware](setup-and-firmware.md#4-prepare-firmware-once-on-the-android-device).

## The game doesn't appear, or Build is unavailable

1. Check the Library filter. A ready-only view won't show games that still need building.
2. Reselect the source folder if it moved, the SD card changed, or Android revoked access. The selected game folder should contain **eboot.bin** and **sce_sys/param.sfo** at the correct level, not just a parent directory with several games inside it.
3. For a **wrong title ID** message, pick files for the exact edition the build screen expects. Renaming the folder doesn't change the title ID.
4. For **Vita SELF container**, the app found a Vita executable container but needs a matching decrypted **ARM ELF** in the public builder. Use your own game input with a suitable **eboot.bin** or **eboot.bin.elf**. A game can work in Vita3K while its installed folder still contains a SELF executable. Renaming the file or linking a license directory alone doesn't turn SELF into ELF.
5. For **missing eboot.bin** or **missing metadata**, inspect the chosen folder or archive layout. Don't mix different editions, DLC, update files, or firmware into the base-game input.

Catalog listings are not compatibility guarantees. An unavailable button can also mean the app doesn't include a build route for that title or that the APK doesn't include the on-device builder.

## Compilation is queued, stops halfway, or fails at the final link

- **Waiting:** Check **Settings → Library → Builds** for charging or overnight limits. A queued game isn't necessarily stuck.
- **Out of space:** Free room **internally**, even if your game data is on SD. The startup minimum isn't the total needed. Keep the selected drive connected and let the same build finish without force-closing the app.
- **Repeated failure, especially in compile or link:** Record the last stage and exact error. A native linker crash such as **SIGSEGV** during final link is not the same as an interrupted download, an unavailable installer, or a crash when playing. An issue report alone doesn't establish a general fix. Use **Export build log** if available and review it before sharing. Don't keep rebuilding or changing unrelated settings if the same error returns.

## The game built successfully but crashes or shows a black screen

Treat this as a **launch** issue, not a build error. If your build exposes graphics settings, try once with the default/system driver, native render scale, and optional patches or frame generation disabled. Save a copy of your original settings if you need to restore them. If the same problem returns, note when it happens, such as before the title screen, after an intro, or when loading a save. A build completing successfully doesn't guarantee the game can run on that device.

Do not delete your saved game or clear app data as a first step. See [how to report the issue](report-a-problem.md).
