# Managing local automatic save backups

The hosted game's **Saves** settings show the most recent recognized local automatic backup and whether another is pending. A pending request runs after the game closes and can retry on a later return to the library. The timestamp identifies an app-marked local archive, not a copy in a linked folder or verification of every file in the ZIP. Older unmarked archives can still appear under **Restore saves** even when the status shows no confirmed automatic backup.

Open the hosted game’s **Saves** settings and choose **Review older automatic backups**. The preview lists exact local restore points; nothing is removed until you confirm. After removal, the listed copies are no longer available under **Restore saves** on this device. Use **Export an existing backup** first if you want another copy. Export success requires reading back the selected ZIP and matching it to the local one.

When you select a local backup in **Restore saves**, the app reports how many files would be added, replaced, removed, or left unchanged. Choosing Cancel does not restore anything. After confirmation, the app checks that the current save and backup still match the preview, then makes a safety copy before replacing existing save data. External ZIP import is a separate flow.

Vita Native no longer silently prunes play-session backups. Cleanup considers only newly created, app-marked automatic play backups that are more than 30 days old; the five newest recognized backups (including ties at the cutoff) stay. Earlier unmarked automatic backups, manual backups, and safety snapshots made before import/restore/delete are excluded. Live saves, standalone saves, exports and copies in a linked Vita Native folder are not removed. This does not delete build caches, game files or DLC.

Close the game before cleaning up. Vita Native rechecks the displayed items under the game's save lock and skips anything changed or no longer eligible. If the backup directory cannot be safely inspected, no backups are removed.
