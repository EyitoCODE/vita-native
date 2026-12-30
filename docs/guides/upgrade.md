# Prepare to upgrade Vita Native from v0.12.0 to v0.15.29

> [!NOTE]
> **v0.15.29 is still in testing. There is no public APK yet.** If you are installing today, use the [v0.12.0 download](https://github.com/EyitoCODE/vita-native/releases/tag/v0.12.0) and [v0.12.0 guides](https://github.com/EyitoCODE/vita-native/blob/899798ac2f939fac398fe6934668a13e02a48d7e/docs/guides/README.md).

You can back up your saves now. Wait for the signed release before updating. **Do not uninstall Vita Native or clear its storage.** A [local test](../../CHANGELOG.md) went directly from v0.12.0 to build 119 without intermediate versions. The signed build 122 candidate has no on-device upgrade test result.

## 1. Save, exit, and export

Save inside each game you want to keep, then exit to the library. Open that game's settings and go to **Saves → Back up saves → Export ZIP**. Save the ZIP outside Vita Native's private app storage, open or verify the copy, and keep the backup until you've loaded the save after upgrading.

**Keep the original game files for the same title ID, region and revision.** You may need these files to rebuild an older game. A save ZIP doesn't contain the compiled build, game data, DLC, firmware, settings, folder permissions, or trophies. Note your active profile and linked storage locations separately. If you use an SD card, keep it connected during the upgrade.

## 2. Install over your current copy

Once v0.15.29 is published, check the version on the [official release page](https://github.com/EyitoCODE/vita-native/releases/latest) and download the signed APK under **Assets**. Don't select **Source code**, a debug APK, or a ZIP. Open the APK and accept Android's **update** prompt. Cancel if it appears to be installing a separate copy instead.

## 3. Check the same profile before changing anything

1. Open Vita Native and confirm the version is **0.15.29** and the active profile is the one you used before.
2. Check that your library and linked folders are available. Reconnect the SD card or reselect a moved folder through Android's picker if needed.
3. Check that your saves and settings are present. Updating the app does not automatically rebuild games.

## 4. Review each older build

![Build 121 warning with Update build, Cancel and Play older build](assets/preview-0.15.29/older-build-121.png)

*Local build 121 on a Galaxy Tab S9, reviewing a game built on 120.* The warning applies to that specific compiled game. Eligibility depends on the exact build and runtime, even when two games have the same title and version.

- **Play older build** is optional when offered. An eligible build can still have graphics, audio, stability or save problems. Back up first.
- **Update build** opens the original-file review. Nothing starts until you confirm. You can also return to this option later.
- **If a rebuild is required**, follow the review prompts, select the original matching game files and confirm the title ID, region and revision before queuing the build. A compiled game from v0.12.0 may need this step before it can launch.
- **If you lack a backup or the matching source**, cancel and keep the existing files. An older compiled build may also be unavailable for export.

Keep the previous build and backup until the new build launches and loads your existing save. If a save is missing, check the profile and exact game edition before trying a restore. See [save recovery](saves-and-storage.md) and [troubleshooting](troubleshooting.md#4-a-save-or-trophy-does-not-appear).

## If Android refuses the update

Check free internal space, confirm the download is complete, and check that you picked the official APK. A test or third-party APK with a different signer can't be updated in place by the official APK. Leave the old installation and its data alone. Export the saves from the old app if you can still open it, then [report the installer message](report-a-problem.md). Don't force a downgrade or try to make the installer accept a different signer.
