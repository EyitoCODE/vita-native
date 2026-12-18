# December 17 review follow-up: local save restore preview

This addresses the restore-difference portion of the [Saves backlog](2026-12-16/vita-015-review.md#engineering-backlog). **Restore saves** previews counts of added, replaced, removed and unchanged files for the selected local backup. The preview uses existing ZIP validation and slot conversion, staging on private storage while it checks exact file contents. It keeps filenames and hashes out of the dialog and does not change live saves, write a safety backup or run recovery merely to show a preview.

A confirmed action acquires the title lock again, rechecks the live and incoming trees, and refuses a stale preview. An approved restore uses the same safety snapshot and staged replacement as before. Bad or unreadable backups fail before live changes. The read-only preview can run even if there is no live save folder yet. External ZIP imports and linked copies are unchanged.

PC fixtures use synthetic saves to cover all four categories, cancellation, a live save changed without changing its size or modification time, a changed ZIP, a corrupt ZIP, a running title, an absent live folder, and byte-for-byte verification of the safety copy. Preview staging takes bounded temporary storage. This work does not verify Android dialog layout or real on-device restore behavior. No device, user saves, or signed upgrade were touched.
