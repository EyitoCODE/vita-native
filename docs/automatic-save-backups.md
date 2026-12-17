# Managing local automatic save backups

Open the hosted game’s **Saves** settings and choose **Review older automatic backups**. The preview lists exact local restore points; nothing is removed until you confirm. After removal, the listed copies are no longer available under **Restore saves** on this device. Export a backup first if you want to keep another copy.

Vita Native no longer silently prunes play-session backups. Cleanup considers only newly created, app-marked automatic play backups that are more than 30 days old; the five newest recognized backups (including ties at the cutoff) stay. Earlier unmarked automatic backups, manual backups, and safety snapshots made before import/restore/delete are excluded. Live saves, standalone saves, exports and copies in a linked Vita Native folder are not removed. This does not delete build caches, game files or DLC.

Close the game before cleaning up. Vita Native rechecks the displayed items under the game's save lock and skips anything changed or no longer eligible. If the backup directory cannot be safely inspected, no backups are removed.
