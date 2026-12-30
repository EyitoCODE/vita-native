# Internal storage, SD cards, and moving game data

**v0.15.29 preview** · [Guides for the current v0.12.0 release](https://github.com/EyitoCODE/vita-native/blob/899798ac2f939fac398fe6934668a13e02a48d7e/docs/guides/README.md)

## What goes where

| Location | What it holds |
| --- | --- |
| Linked Vita3K, Vita3K Plus or manual source folder | Original input files. A folder link gives Vita Native read access. Keep the source for rebuilds. |
| Vita Native game-data folder | Extracted game assets and DLC. Supported games can read these directly from a compatible SD card or drive. |
| Private internal app storage | Compiled code, active saves, prepared firmware and compiler workspace. |
| Backup or archive folder | Exported save ZIPs and eligible build archives. Import a build archive before playing. |

## Play from an SD card

1. Open **Settings → Library → Folders → Vita Native storage**.
2. Choose a dedicated folder on your SD card. Keep it separate from the Vita3K source folder.
3. For direct playback, select **Allow access to play from this folder**. Android's **All files access** permission extends beyond the selected folder. If you prefer to skip that permission, use private internal storage. Some providers support archives only.
4. For existing installs, choose **Move game files and DLC here** when offered. Leave both locations connected until the copy is verified. To switch back, reconnect the drive first, then choose **Use private internal storage**.

## If the drive goes missing

Reconnect the same drive and confirm Android can read it. Check **Settings → Advanced → Diagnostics → Storage diagnostics** for connection and permission problems. If you moved a source folder, use **Settings → Library → Folders → Manage linked folders** to select its new location. Keep the old files while you check access.

## What can I safely free?

- **Before compiling**, check free internal space. Even with game data on an SD card, compilation needs room on the device. A rebuild may also need room for the previous build.
- **To clear caches**, open **Settings → Library → Space → Review temporary files and caches**. For one title, look for **Temporary files and caches** in game settings. Review each selection. Regenerating caches can make the next build take longer.
- **To archive an eligible build**, open **Build files**. **Export build ZIP** leaves the local build in place. Where available, **Move build to ZIP** removes local compiled files after verifying the archive. Some older builds cannot be exported. Keep the original files and any retained build until a replacement loads your save.

[Export saves separately](saves-and-storage.md). A compiled-build archive is tied to the app installation. Do not uninstall Vita Native or clear app storage to free space.

See [compiled build management](../building.md#manage-compiled-builds) and [storage details](../building.md#vita-native-storage).
