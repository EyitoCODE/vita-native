# Back up, import, and transfer saves

**v0.15.29 preview** · [Guides for the current v0.12.0 release](https://github.com/EyitoCODE/vita-native/blob/899798ac2f939fac398fe6934668a13e02a48d7e/docs/guides/README.md)

## Back up before making changes

1. Save inside the game, then exit to the library. Check that you're using the intended profile.
2. Long-press the game's cover. Open **Saves → Back up saves** to make a local copy, then choose **Export ZIP**.
3. Choose a folder outside Vita Native's private storage. Verify that you can open the ZIP. Keep a second copy of important saves and repeat for each game and profile.

[Before upgrading](upgrade.md), keep your original game files too. The save ZIP contains progress, while a build ZIP contains compiled game files. Some earlier games allow save backup and export even when importing and restoring must wait for a compatible rebuild. Standalone games may manage their own saves.

## Move a save to another device

Open the same game edition on the destination device and choose the intended profile. Back up any progress already there. Open **Game settings → Saves → Import saves** and select the matching ZIP or supported save folder.

Check the title ID, destination profile and any conflicts in the preview. Confirm only when you understand which files will change. If unsure, cancel and keep both copies. Launch the game and load the save before retiring the original device.

## Bring over a Vita3K save

Link the Vita3K or Vita3K Plus storage root through [Advanced Setup](setup-and-firmware.md). Open **Settings → Users** or **Edit setup**. Select the emulator user who owns the saves and review the data categories before importing.

This copies supported in-game saves into Vita Native. Later changes stay separate. Emulator save states cannot be imported. Keep the original emulator data and check the imported save in the game.

See [internal storage and SD cards](storage.md) and [save transfers and diagnostics](../building.md#save-transfers-and-diagnostics).

## Why isn't a save in this game?

Check the active profile, title ID, region and launch mode before restoring anything. **Patched Play** can keep separate saves. For a Vita3K import, confirm the selected emulator user. If the game still can't find the save, keep your export and see [save troubleshooting](troubleshooting.md#4-a-save-or-trophy-does-not-appear).

## What about trophies and automatic backups?

Trophies are separate from save ZIPs. For a matching trophy set, select the Vita3K user who earned the trophies and review the import. Check the exact game edition if similar titles appear.

With **Automatic backups** enabled, Vita Native checks for changed saves when you return to the library. These local backups can help recover progress. Keep a verified export outside the app in case the device or installation is lost. See [automatic backup details](../automatic-save-backups.md).
