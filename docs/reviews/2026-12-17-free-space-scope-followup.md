# Per-game Free Space scope

The game tools already offered a cleanup view but populated it by scanning all games and filtering rows in the UI. Warnings about protected workspaces or unmeasurable items came from the whole catalog. The scan now accepts an exact title ID and scopes both rows and warnings before measuring workspace and graphics trees. It looks for that title under each eligible patch profile but does not measure other titles. The stock generation cache is only listed for its owner. The shared compiler object cache still appears only in app-wide Free Space and is not assigned to an arbitrary game.

This is a preview scope change: individual and bulk confirmation, renderer/title/compiler locks, exact paths and prior-boot proof are unchanged. There is no new kind of removable file. Existing protections for saves, backups, trophies, DLC, firmware, playable builds, and unverified workspaces remain.

PC fixtures cover two titles, an absent title, invalid title input, a correctly scoped protected scratch count, a title-owned generation cache, and all-games cleanup that preserves protected files. Android rendering and physical storage reclamation remain untested.
