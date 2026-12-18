# v0.15 library presentation

The library home now has a Vita Native logo, installed version, Add / Build, Search, Filter and View. Filter retains catalog scope, regions, build status and sorting. The view and sort are saved for the active Vita Native profile; switching layouts does not reset search or filters.

**Continue** opens the most recently played title that's still ready, through the same launch path as Play. It does not restore an in-game save or reopen a missing build. Ready and build-needed tiles use green and yellow checks with spoken labels; game identities and regional filters are unchanged. Title IDs can still be entered into Search and viewed in game details.

**Recently added** uses the first observation of real local game data, source, build or install, not entry into the public catalog. Pre-existing sources discovered together may tie on upgrade. **Playtime** uses measured hosted playtime tracked in this version, with a single-profile upgrade able to seed up to seven days of prior hosted history. The single-profile view also includes recent measured standalone play when optional Android Usage Access is already enabled. No new permission is requested.

## Device checks before release

- In portrait and landscape/short handheld orientation, open the home screen and confirm title, installed version, top-right actions, and a usable “Add / Build” entry point even in an empty library.
- Search by a game name and exact title ID, combine Full Catalog / My Games with region and built filters, then switch all six layouts. Check TalkBack labels, same-name regional editions, partial grid rows, and touch/D-pad focus through cards and back from Play and Game Settings.
- Confirm four sorts: names A–Z, actual last played, newest local discovery, and time played. Leave and re-enter the app, change profile, and verify layout and search behave independently.
- Launch two ready games and verify Continue placement, correct cover, game identity, and behavior after game storage becomes unavailable. Check launch confirmation still applies. In Covers only, no name is printed, but game and status are announced.
