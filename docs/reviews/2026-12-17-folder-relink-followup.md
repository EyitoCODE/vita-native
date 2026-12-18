# December 17 review follow-up: replace a linked source folder

This addresses the reconnection portion of the [v0.15 storage backlog](2026-12-16/vita-015-review.md#engineering-backlog). In **Folders → Manage linked folders**, open a manually registered Game, DLC, or Standalone APK link and choose its replacement using the Android folder picker. The preview identifies the original and replacement. A readable empty directory is allowed; an unfinished or failed provider listing is not treated as a verified replacement.

After explicit confirmation, the app rechecks the selected directory and original link order, takes the offered durable read grant, and replaces only that registration. Replacing the first link preserves the default slot; choosing the same tree can simply renew access. Duplicate or stale replacements are refused. This is not a relocation of installed game data or migration of linked Vita3K storage. The app does not revoke the previous grant automatically, as it can still be used by another source or import.

Android may invalidate a previously persisted grant if its document moves or is deleted. See [Android shared-storage access](https://developer.android.com/training/data-storage/shared/documents-files#persist-permissions). The new workflow requires Android to grant access again; it does not guess a destination from its name.

PC fixtures verified the in-place link order, default slot, same-tree renewal plan, duplicate rejection, and stale confirmation checks. The real Android picker, moved-folder access, and persistence after restart are not yet verified for this change.
