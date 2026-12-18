# Upgrade Vita Native from v0.12.0 to v0.15.0

> [!NOTE]
> **v0.15.0 is not yet released.** If you are installing today, use the [v0.12.0 download](https://github.com/EyitoCODE/vita-native/releases/tag/v0.12.0) and [v0.12.0 guides](https://github.com/EyitoCODE/vita-native/blob/899798ac2f939fac398fe6934668a13e02a48d7e/docs/guides/README.md).

Once the official v0.15.0 APK is available, update your official v0.12.0 installation in place. You don't need a v0.13.0 or v0.14.0 APK. Don't uninstall the old app or clear its storage to make an upgrade work.

![Four steps: save and export, install over v0.12.0, reopen the same profile, then check an existing save.](assets/upgrade-flow.svg)

## 1. Save, exit, and export

Save inside each game you want to keep, then exit to the library. Open that game's settings and go to **Saves → Back up saves → Export ZIP**. Save the ZIP outside Vita Native's private app storage, open or verify the copy, and keep the backup until you've loaded the save after upgrading.

A save ZIP doesn't contain the compiled build, game data, DLC, firmware, settings, folder permissions, or trophies. Note your active profile and linked storage locations separately. If you use an SD card, keep it connected during the upgrade.

## 2. Install over your current copy

When v0.15.0 is listed, download **vita-native-0.15.0.apk** from the [official release page](https://github.com/EyitoCODE/vita-native/releases/latest). Check the release heading and APK filename. Don't select **Source code**, a debug APK, or a ZIP. Open the APK and accept Android's **update** prompt. Cancel if it appears to be installing a separate copy instead.

## 3. Check the same profile before changing anything

1. Open Vita Native and confirm the version is **0.15.0** and the active profile is the one you used before.
2. Check that your library and linked folders are available. Reconnect the SD card or reselect a moved folder through Android's picker if needed.
3. Open one existing build and load its in-game save. Also check a setting you changed on the old version.
4. Keep your export if a save is missing. Check the profile and exact game edition before trying any restore. See [save recovery](saves-and-storage.md) and [troubleshooting](troubleshooting.md#4-a-save-or-trophy-does-not-appear).

## If Android refuses the update

Check free internal space, confirm the download is complete, and check that you picked the official APK. A test or third-party APK with a different signer can't be updated in place by the official APK. Leave the old installation and its data alone. Export the saves from the old app if you can still open it, then [report the installer message](report-a-problem.md). Don't force a downgrade or try to make the installer accept a different signer.
