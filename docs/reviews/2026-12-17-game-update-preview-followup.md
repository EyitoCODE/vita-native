# December 17 review follow-up: game update revisions

This addresses the version and recovery visibility portions of the [game updates backlog](2026-12-16/vita-015-review.md#engineering-backlog).

- The build screen shows the prepared title's actual application revision from its local metadata, not the library's catalog version. It marks an unavailable revision or pending recovery rather than implying that staged data is already installed. The revision is refreshed when a build ends.
- Where the provider exposes readable metadata, the selected PKG shows its candidate revision and warns about a different title or edition, a non-update category, or an equal or older version. A streaming-only provider may show the revision as unavailable. Preview metadata is advisory; the existing builder still verifies the actual package and base game before application.
- Build confirmation explains why the native module must be rebuilt, why staging uses extra space, and how recovery differs from manual rollback. An interrupted pre-commit installation can recover the earlier revision; a successful update has no rollback button. Saves and DLC stay separate.

PC fixtures cover exact installed metadata, matching and mismatched editions, numeric revision comparison, absent and invalid metadata, and an in-progress update journal. The preview does not run recovery or apply a game update. Android provider behavior, real interruption and exit-to-library refresh remain unverified here. The signed app upgrade is still parked.
