# v0.15 library presentation

The [v0.15.29 library](guides/README.md) puts **Add game**, search, filters, layouts, the queue and settings in the library toolbar. Depending on the screen width, **Add game** may appear as a plus sign. Search by name or title ID and check the region when two editions share a title. Switch between six layouts without losing your filter.

![Library toolbar and Continue card on local build 121](guides/assets/preview-0.15.29/library-121.png)

**Continue** opens the last ready game through the usual launch checks. Load your progress inside the game. If the game is missing, reconnect its storage and check the profile and filters. An [older-build warning](guides/upgrade.md#4-review-each-older-build) can appear before launch.

## Earlier v0.15.0 source notes

The following behavior and development checklist refer to the public v0.15.0 source tree.

**Recently added** uses the first observation of real local game data, source, build or install, not entry into the public catalog. Pre-existing sources discovered together may tie on upgrade. **Playtime** uses measured hosted playtime tracked in this version, with a single-profile upgrade able to seed up to seven days of prior hosted history. The single-profile view also includes recent measured standalone play when optional Android Usage Access is already enabled. No new permission is requested.

## Device checks before release

These are proposed checks for the earlier interface.

- In portrait and landscape/short handheld orientation, open the home screen and confirm title, installed version, top-right actions, and a usable “Add / Build” entry point even in an empty library.
- Search by a game name and exact title ID, combine Full Catalog / My Games with region and built filters, then switch all six layouts. Check TalkBack labels, same-name regional editions, partial grid rows, and touch/D-pad focus through cards and back from Play and Game Settings.
- Confirm four sorts: names A–Z, actual last played, newest local discovery, and time played. Leave and re-enter the app, change profile, and verify layout and search behave independently.
- Launch two ready games and verify Continue placement, correct cover, game identity, and behavior after game storage becomes unavailable. Check launch confirmation still applies. In Covers only, no name is printed, but game and status are announced.
