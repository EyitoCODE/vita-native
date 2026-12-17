# December 17 review follow-up: patch plan revisions and draft status

This addresses patch-plan clarity in the [v0.15 engineering backlog](2026-12-16/vita-015-review.md#engineering-backlog). The dialog shows the prepared stock title and both revision fields when available. Imported entries show their declared target and a prefix of the source SHA-256; the prefix is for identification, not validation.

The current checkbox selection gets its own count and status. The existing pure selection checks surface conflicting targets or overlapping entries before the user saves. If the draft changes, the status from the previously saved build is hidden. Unknown stock metadata stays unknown. A revision match is not a claim that the executable or cached build matches.

**Verify and save** still checks the executable. **Check and play patched** still uses the independent launch verifier, which rejects a missing, stale, or damaged artifact without falling back to stock. The screen now explains those separate checks and points back to stock Play. No patch format, build gate, launch route, profile isolation, or save code changed.

PC fixtures cover reading the stock revision fields, a wrong title, matching and mismatched revisions, missing metadata, unsaved edits, and a conflicting mix. No real game, patch build, or Android UI was tested in this pass.
