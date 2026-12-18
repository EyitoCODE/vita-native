# December 17 review follow-up: storage placement and estimates

This addresses the build storage visibility portion of the [storage backlog](2026-12-16/vita-015-review.md#engineering-backlog). The build checklist now distinguishes the internal compiler workspace and native output from the game-data location. The existing 2 GiB minimum remains a start check, not a promise that a build will fit. The existing registered-folder capacity line remains separate.

- A first build stages game data on the selected direct-file destination when supported, otherwise on internal storage. The unpacked size is not inferred from a compressed or streaming source.
- A rebuild reuses the existing game data. An update stages a copy alongside the installed game, even if the currently selected folder is on a different drive. If a bounded, no-follow scan succeeds, the preview shows the logical sizes of the existing files to be copied. The selected update PKG's provider-reported length is shown separately as temporary internal space when available.
- The readout can show a linked volume's name and free space at the time of the check. An unavailable location is called out separately. The final updated game size, filesystem allocation overhead, and extra compiler bytes remain unknown. No totals are fabricated and no new blocking threshold, relocation, cleanup, or recovery behavior was introduced.

PC fixtures cover the three work modes, a complete size calculation, an incomplete scan, a missing path, and no-follow handling where symlinks are available. Android storage providers, real removable-drive behavior, and update staging remain unverified by this pass.

## Update overlap and retained recovery files

Confirmation now describes the two known overlapping temporary inputs: the staged base copy and the update PKG. It adds them only when both sizes are available and both are in app-internal storage. On linked storage, the two locations remain separate; capacity readings must not be added together. The native staging size, unpacked update growth, and final allocation are still unknown. Existing game data and old native files are labeled as already occupying their respective storage locations. They are moved for interrupted-update recovery, not copied to a post-update rollback archive. Old native module sizes use a bounded no-follow scan, and a pending update journal makes recovery estimates unavailable. These are advisory logical sizes, not a new preflight gate.

PC cases cover same-location overlap, unknown and overflowing lengths, linked and disconnected locations, and missing or unreadable module layouts. Android installation and removable-storage readings remain untested in this pass.
