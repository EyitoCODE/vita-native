# Back up, import, and transfer saves

**Vita Native v0.15.0**

## Back up before making changes

1. Save inside the game, then exit gameplay.
2. Open **Game settings → Saves → Back up saves → Export ZIP**.
3. Save the ZIP outside Vita Native's private app storage. Check that it is present and readable before changing phones, reinstalling, or clearing app data. Keep a second copy if this is your only save.

## Move a save to another device

Open the same game edition in Vita Native on the destination, choose the intended profile, and go to **Game settings → Saves → Import saves**. Select the ZIP you exported. If the destination already has a save you want, export that first too. A compiled-build ZIP isn't a save ZIP.

## Bring over a Vita3K save

Link the storage root for the Vita3K or Vita3K Plus instance you used. If prompted, choose the source user who owns the saves, then review what will be copied. Linking isn't continuous two-way save sync. Keep the original emulator data and check the imported save in the game before deleting anything.

If a save doesn't appear, check the profile, title ID/edition, and selected emulator user before retrying. Use in-game saves and save ZIPs; an emulator save state isn't the same format.

See [Internal storage and SD cards](storage.md) and [Save transfers and diagnostics](../building.md#save-transfers-and-diagnostics).

## Why isn't a save in this game?

Check the active Vita Native profile, the exact game edition, and whether you opened stock or Patched Play. Patched Play keeps a separate save path. Linking a Vita3K source does not continuously synchronize either save. When importing or restoring, read the preview first and back up any existing destination progress separately.

## What about trophies and automatic backups?

The Achievements view shows local trophy progress. When importing a matching Vita3K trophy set, select the user who earned those trophies and review what was imported. Trophy data isn't included in a save ZIP.

Recent automatic local save backups may help recover progress, but do not replace a verified export outside the app. When cleaning up older automatic backups, review the list and keep any copy you might need. [Automatic backup details](../automatic-save-backups.md).
