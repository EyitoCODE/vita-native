# Internal storage, SD cards, and moving game data

**Vita Native v0.15.0**

## What goes where

| Location | What it holds |
| --- | --- |
| Linked Vita3K or manually chosen source | The original input files. Vita Native reads from this source and leaves it alone. |
| Vita Native game-data folder | Extracted game assets and DLC. With direct playback enabled, this data can live on a compatible SD card or other supported drive. |
| Private internal app storage | Compiled code, generated runtime images, active saves, prepared firmware, and temporary compiler files. |
| Backup or archive folder | Copies such as exported saves and compiled-build ZIPs. Storing a ZIP on a drive isn't the same as playing from it. |

![Storage map: source is read-only; game data can use enabled SD storage; builds, active saves, and compiler work remain internal.](assets/storage-map.svg)

## Play from an SD card

1. Open **Settings → Library → Folders → Vita Native storage**.
2. Choose a dedicated folder on your SD card, not the Vita3K source folder.
3. For direct playback, select **Allow access to play from this folder** and enable Android's **All files access** for Vita Native. This permission is optional if you keep playable game data internal. If the drive or provider only supports archives, playable data stays internal.
4. For existing installs, use **Move game files and DLC here**. Keep both locations available until Vita Native verifies the copy. To switch back, reconnect the old drive first, then use **Use private internal storage**.

## If the drive goes missing

Reconnect the same drive and check that Android can read it. If you moved or renamed a source folder, open Vita Native's folder settings and select its new location through Android's picker. Don't delete the old copy or rebuild just to try to fix a missing permission.

## What can I safely free?

- **Need room for a build?** Free **internal** space first. Space on an SD card doesn't count toward the compiler's internal-space requirement. The initial check isn't an estimate of the total space the build will need.
- **Delete only disposable files?** Open **Settings → Library → Space**, or a game's **Temporary files and caches** action for just that title. Review the listed items and confirmation before removing one or all. Deleted cache entries may need to be generated again, so a later build can take longer. Normal cleanup doesn't remove your playable build, saves, backups, DLC, or prepared firmware.
- **Need room back after a build?** **Export build ZIP** copies the compiled build without removing it. **Move build to ZIP** verifies a copy before removing the local compiled files; import the ZIP before playing again. Build ZIPs are tied to the same app installation and aren't a substitute for a save backup.
- **Deleting a local build isn't deleting your save.** It means you'll need to rebuild or restore the compiled files. Avoid **Clear storage** or uninstalling as a cleanup shortcut. Export saves to a folder outside the app first.

See [compiled build management](../building.md#manage-compiled-builds), [storage details](../building.md#vita-native-storage), or [Save backups and transfers](saves-and-storage.md).
