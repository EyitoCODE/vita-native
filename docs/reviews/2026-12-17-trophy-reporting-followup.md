# Vita3K setup trophy reporting

The manual Achievements import already previews new unlocks, existing unlocks, and eligible date changes for one verified set. This change is limited to background setup reporting. Setup now separates the latest check's new imports and already-unlocked entries from saved totals across runs. Sets already checkpointed are skipped, not counted again. It distinguishes sets waiting for a match or access from sets that could not be imported when tried. Legacy summaries remain labeled as totals.

Only the displayed summary changes. No changes to source access, exact set checks, unlock/date merging, the active profile guard, checkpoint ordering, or notifications. Counts describe completed checkpoints, not a full recount of Vita Native trophies. After an interruption between a trophy write and its checkpoint, the next check can correctly see the saved unlock as already present; the summary is not a historical audit log.

PC fixtures cover a first pass, a retry with mixed results, no new work, an empty source after prior work, a fresh save-only source, and legacy text. Device verification is deferred: check real Android permission loss, distinct profiles, setup retries, and no trophy sound on import.
