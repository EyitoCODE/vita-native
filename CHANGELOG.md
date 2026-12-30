# Changelog

## 0.15.29 — New Year Update (unreleased)

[v0.12.0](https://github.com/EyitoCODE/vita-native/releases/tag/v0.12.0) remains the public download. The signed v0.15.29 candidate (build 122) is still under review. The public tree now includes the reviewable v0.15.29 (build 122) source update; production APK reproduction still requires additional matching inputs. See the [illustrated player guides](docs/guides/README.md).

- Choose from six library layouts, find games with search and filters, and return to the last game from the compact Continue card.
- Adjust per-game settings in the two-pane Quick Settings menu. Resolution labels now show the pixel dimensions, such as 1920×1088 at 2×.
- Use **Add game** to review compatible local PKGs with matching inputs, archives or extracted folders. A linked Vita3K or Vita3K Plus folder can help find games. Each edition still needs compatible files.
- Choose Quick Setup or Advanced Setup, verify the official firmware when needed and review save imports before confirming.
- Review game files and startup modules before building. The queue shows the game title, artwork when available and progress. Interrupted builds have recovery options.
- Select **1–8 compiler workers**. The default is **1**. The builder can lower the count based on your CPU and available memory. More workers can increase heat and battery use, cause throttling, or make a build fail.
- [Back up saves before upgrading](docs/guides/upgrade.md). The app update does not rebuild games automatically. Some older builds require a reviewed rebuild. Eligible builds can still launch after a warning.

### What was tested on a physical device

- **Local build 119** — We updated directly from v0.12.0, reviewed and rebuilt Muramasa Rebirth (PCSE00240), then loaded an existing save.
- **Local build 120** — We installed US Gravity Rush (PCSA00011) from a compatible PKG, built the game, reached a 3D scene and exited normally.
- **Local build 121** — After updating in place from 120, we chose **Play older build** at the warning, launched the same Gravity Rush build and exited normally.

These checks covered the listed steps on a Galaxy Tab S9. They do not establish compatibility for the European edition of Gravity Rush, other titles or full playthroughs. Large game builds at high worker counts have no on-device speed or thermal results.

### Build 122 verification

The signed candidate passed static package, signature and compiler cross-checks. There was no on-device upgrade or gameplay test on build 122. The physical observations above belong to builds 119–121. [See the evidence by game and build](docs/compatibility/README.md).

## 0.15.0 (unreleased)

> This historical section describes an earlier development version. For current controls and layouts, use the [v0.15.29 preview guides](docs/guides/README.md).

Changes since the [public v0.12.0 release](https://github.com/EyitoCODE/vita-native/releases/tag/v0.12.0). v0.13.0 and v0.14.0 were development milestones and were not published as separate releases. The [v0.12.0 APK](https://github.com/EyitoCODE/vita-native/releases/tag/v0.12.0) is still the public download. See the [upgrade guide](docs/guides/upgrade.md) for the planned update.

Highlights: a redesigned library, Build All and live queue, Quick Settings with Save, safer storage and save tools, trophies, and exact-edition patch support.

### Library, controls, and setup

- Redesigned the library with search, sorting, five view modes, and Continue for the last played game. Tap a ready game to launch it, or long-press for its settings. The plus button opens Add / Build, the book opens player guides, and the navigation menu contains Build All and Build Queue.
- Added custom covers and gameplay pause/resume in compatible builds. Exiting to the library removes the game's separate card from Android Recents.
- Refreshed in-game Quick Settings with a full-height side panel, touch scrolling, responsive rows, and a **Save** button for pending changes. Settings that need a restart offer **Restart now** or **Restart later**. The performance overlay has Off, FPS only, Basic, and Full modes in compatible builds. Frame generation and FPS changes depend on title and runtime support.
- Replaced many typed numeric settings with selectable values and clearer per-game overrides.

- The library can filter titles by region without changing their identities. Related editions show region and title ID separately from the game name.
- Frontend shortcuts preview the exact title and explain that they use the profile active at launch. A shortcut no longer waits indefinitely when the initial library scan fails.
- At larger Android text sizes, the library stacks its filters, cards, and game actions in a scrollable column with wrapping labels.
- A game’s temporary-file review scans only that title’s files and omits the shared compiler cache. The all-games Free Space review still includes shared items.
- The library distinguishes an empty view from folders that are unavailable or still loading, and offers a refresh without removing any links.
- A manually linked folder can be replaced in place through the Android picker without moving its files or changing the priority of other folders.

- Added a persistent **Add / Build a game** entry, including for an empty library, with checks for game files and build readiness before compiling. Checks can use game ZIPs picked through Android document providers, even when the provider only streams the file.
- Added an adaptive portrait library grid with D-pad focus navigation, plus the optional per-profile **My games only** catalog filter.
- Manual save backup exports are read back and checked against the original ZIP. Existing local backups can be exported again without creating a new snapshot.
- **Compare profile defaults** shows common audio, graphics, and input settings and their sources without switching profiles or changing preferences.
- Game settings now label app defaults, inherited profile settings, and explicit game overrides. Resets preview which values will be cleared and provide an immediate undo. Resetting profile defaults no longer clears game overrides or shared build preferences.
- Controller button capture previews conflicts before changing any bindings. Manual choices show shared buttons, and a read-only review shows what Android advertises.
- Updated in-game Android styling and added an explicit **Touch** mode in compatible runtimes. A debug-only DualSense test can check what Android reports; the touchpad is not mapped to Vita touch.

- Added a compact launcher menu for Library, Builds and Storage, with clearer toolbar icons and visible focus. My Games keeps eligible queued or prepared titles visible and offers a shortcut to relink unavailable folders.

- Reduced repeat work for embedded library covers with single-source reads and bounded reuse of unchanged thumbnails. Custom covers and the existing fallbacks are unchanged.

### Game patches

- The patch plan shows stock and target revisions, conflicts and unsaved changes. **Check and play patched** makes the separate cached-build check explicit.

- Added a [regional patch catalog](patches/SUPPORT.md) with exact game-build targets, contributors, and evidence levels. The offline desktop wizard and CLI can author, verify, export, and independently select patches from multiple packs.
- Added an [Android patch-plan preview](docs/android-patch-plan-preview.md) for eligible hosted builds. Preview and verify the selected mix before compiling or launching it. Patched builds and saves stay separate from stock **Play**. Catalog entries are not automatically enabled; compatibility still depends on the exact game version and device.

- Hardened the Android-packaged analyzer so it rejects invalid module table boundaries instead of reading past them.

- Interrupted patch verification returns to the library. The patch menu can back up a broken local plan and clear its selection without changing saves or starting a game.

### Achievements and Vita3K

- Added a local Achievements view with trophy art, counts by grade, and explicit reveal for hidden details. Earned trophies get grade-colored toasts and a built-in, muted, or custom per-profile WAV chime.
- Setup trophy results separate newly imported and already-unlocked trophies from cumulative totals, and call out sets that still could not be imported.
- Added [Vita3K trophy import](docs/vita3k-trophy-import.md) during setup and from Achievements for matching sets. Setup previews what is linked, copied, or merged. Imports leave emulator files untouched, retain existing unlocks, and no longer wait for trophies when the selected user has only saves.

### Builds, saves, and storage

- Added build pause/resume, leaving active compiler work to finish before pausing. Added reusable stock-generation results and clearer compiler diagnostics. The CPU temperature display shows **Unavailable** when the device does not expose a CPU reading; it does not use battery temperature as a substitute.

- **Build All** reviews available unbuilt games and queues them one at a time. The library's **Build Queue** opens after confirmation and shows live progress, waiting jobs, and recent results. Already-built games, updates, and patches are not included in the batch.

- Build confirmation distinguishes internal compiler space from game-data storage and reports known update staging sizes without treating them as the total requirement.

- The build screen identifies the prepared game revision and previews update metadata when readable. It explains the native rebuild and the difference between interrupted-update recovery and rollback after success.

- Added clearer build-stage errors and [opt-in background alerts](docs/build-result-alerts.md) for completed or failed builds. Retrying an interrupted patched launch can reclaim incomplete game-data staging.
- Hardened save import and restore so an incomplete scan or a backup tree that exceeds safe limits cannot replace live saves.
- Added **Settings → Library → Space** cleanup for individual or all listed temporary files and rebuildable caches, with warnings before deletion. It keeps playable builds, current saves, backups, DLC, firmware, and unverified or active compiler workspaces out of cleanup.
- Hosted game Saves settings show the last confirmed local automatic backup and whether a new one is pending. Restoring a local backup now previews which files would change and refuses to continue if the save or backup changes after review.
- Added a separate [review and confirmation for older local automatic backups](docs/automatic-save-backups.md). It replaces silent pruning and keeps the newest five recognized backups, recent copies, manual backups, and external copies.

- Update confirmation separates known temporary staging space from already occupied recovery files, without counting them twice or promising a final size.
- In the isolated opt-in QA build, timing reports can include sampled compiler memory and explain incomplete coverage. Standard builds don’t sample memory.
- Build timing reports distinguish missing compiler cache entries from failed validation and unreadable entries when measured.
- Waiting builds show whether charger power, the configured start window, or both are holding them back.
- A corrupt or unreadable compiler cache entry is rebuilt individually. The build queue can show interrupted jobs without automatically resuming or reusing old inputs.

### Diagnostics and updates

- The build screen announces step changes without putting changing worker counts or copied bytes in the live status. Detailed progress is still readable.
- The community browser separates search matches from saved report totals, and shows issue dates separately from the last fetch time.
- Compatibility reports can opt in to current stock game and runtime details, saved graphics settings, and short fingerprints instead of raw logs or paths.

- Added a preview and copy action for build-stage timings and cache counts, without including raw logs, file paths, or game and device identifiers.

- Added German text for build pause and CPU temperature, plus patched launch and local patch-plan repair messages.

- Failed automatic update checks can retry after 30 minutes on the next foreground visit. A successful check keeps the daily interval.
- Compatibility previews distinguish app and game versions and let you identify build or launch failures.
- The performance HUD retains completed long guest-frame stalls without counting pauses as hitches. Its summary CSV reports overwritten intervals and leaves unmeasured frame times and lows blank.

### Verification

- Added an offline APK and toolkit inventory with component checksums, license notices, and a release-content check for QA markers and unexpected packaged files.

- Hosted APK assembly names failed Android source rewrites and saves a local source report with the APK checksum.

- APK assembly checks the packaged version, manifest, and compiled components, including separate private processes for stock and patched play. Unsigned production builds require a code higher than every supplied upgrade baseline.

- Added source CI for app compilation and host regression tests, aligned source and patch-catalog triggers across the release and integration branches, expanded the release runner's isolated QA coverage, and added opt-in guest frame-time export separate from Android display presentation timing.
- Source checks and Android device verification are tracked separately in [TESTING.md](TESTING.md).

### Contributor credits

- [**stiben7**](https://github.com/stiben7): Back, Library and Settings icon artwork and compact launcher navigation from [#7](https://github.com/EyitoCODE/vita-native/pull/7); the cleaner local-games view proposed in [#8](https://github.com/EyitoCODE/vita-native/pull/8).
- [**MrMemeKnight**](https://github.com/MrMemeKnight): Android analyzer table-bound checks from [#12](https://github.com/EyitoCODE/vita-native/pull/12) and catalog-visibility regression cases from [#13](https://github.com/EyitoCODE/vita-native/pull/13).

See the [integration review](docs/reviews/2026-12-17-pr-integration.md) for what was adapted and what was left out.
