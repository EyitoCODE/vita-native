# Importing Vita3K trophy progress

In a Vita3K-linked local profile, open **Settings → Achievements**, select the installed game, and select **Import Vita3K trophies**. If the title has several trophy sets, select one. Review new unlocks, duplicates, earlier verified dates and unlocks without a usable date before confirming. Cancel writes nothing. Import does not play a trophy chime.

The linked folder is the user directory, such as `ux0/user/00`. Only the exact `trophy/data/<set>/TROPUSR.DAT` is opened, read-only. A loose DAT has no embedded title or set identifier, so it is not an accepted source. Matching requires the set path, installed trophy IDs, grades and hidden flags. Unknown, encrypted, wrong-size or mismatched data is rejected. The app does not try to decrypt or repair it.

Each confirmation merges one set atomically into the active linked profile, preserving every previous unlock. The game must be closed so import can take the same title lock. No PSN sync, external upload, game/save migration, or changes to the linked source. Re-importing the same data is a no-op. Re-review is required if progress or source data changed after preview.

The known little-endian 1,648-byte format was independently checked against these source writers:
- [Vita3K](https://github.com/Vita3K/Vita3K/blob/master/vita3k/np/src/trophy/context.cpp), source blob `c6de5cb95c3af719bdc9ed288716e3808b2243a3`.
- [Vita3K Android](https://github.com/Vita3K/Vita3K-Android/blob/android/vita3k/np/src/trophy/context.cpp), source blob `6ece7f46b1d3edaecf4d0cdf5b2d8e007ad1f858`.
- [Vita3K Plus](https://github.com/nckstwrt/Vita3K-Plus/blob/master/vita3k/np/src/trophy/context.cpp), source blob `5531b5ee464ae43f2327f424029122dd2e40762c`. Compatible files are supported, not independently unverified Plus builds or forks.

Those writers persist Unix seconds. The Vita Native runtime stores SceRtcTick microseconds since year 1. A valid, provably earlier date wins; imports with an unknown date retain an unknown timestamp. Existing dates with unrecognized units or ranges are not rewritten.
## Automatic import during first-time setup

Choose **Vita3K** or **Vita3K Plus** and review the folder before linking. The review distinguishes games/DLC/licenses linked for later, missing saves copied from the selected emulator user, compatible firmware prepared only if needed, and trophies merged into the active local profile. It does not copy games, DLC, emulator settings, caches, or online account data; it never writes to the selected folder. If there are several emulator users, choose one for both saves and trophies or link without user data.

Trophies run in the background without per-set prompts. A set needs uniquely matching title metadata and trophy definitions. A verified installed local title is preferred; a unique linked game can supply its bounded SFO and TRP metadata even before the first build. Only the private trophy progress and title lock folders are created. A game with imported unlocks but no local definition may display unlocked IDs with partial information until installed. Missing or ambiguous sets stay pending; opening/refreshing the library retries them. Ambiguous or unreadable local definitions are never guessed. A completed set is checkpointed independently; if the app stops just after writing it, rechecking it is a no-op and may count those unlocks as already present. Pending work remains tied to the chosen source user and the active profile at setup. Switching profiles pauses that job; disconnecting the source discards the queue but does not delete imports already applied.

The setup review and Settings → Library → Playtime → **Setup trophy import** show new imports and already-unlocked trophies from the latest check, plus separate totals across setup runs. A set already handled by setup is not counted again on a retry. Sets that are waiting for a local match or access are shown separately from sets that could not be imported. Manual individual-set import remains available to linked profiles.
