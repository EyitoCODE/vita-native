# Importing Vita3K trophy progress

In a Vita3K-linked local profile, open **Settings → Achievements**, select the installed game, and select **Import Vita3K trophies**. If the title has several trophy sets, select one. Review new unlocks, duplicates, earlier verified dates and unlocks without a usable date before confirming. Cancel writes nothing. Import does not play a trophy chime.

The linked folder is the user directory, such as `ux0/user/00`. Only the exact `trophy/data/<set>/TROPUSR.DAT` is opened, read-only. A loose DAT has no embedded title or set identifier, so it is not an accepted source. Matching requires the set path, installed trophy IDs, grades and hidden flags. Unknown, encrypted, wrong-size or mismatched data is rejected. The app does not try to decrypt or repair it.

Each confirmation merges one set atomically into the active linked profile, preserving every previous unlock. The game must be closed so import can take the same title lock. No PSN sync, external upload, game/save migration, or changes to the linked source. Re-importing the same data is a no-op. Re-review is required if progress or source data changed after preview.

The known little-endian 1,648-byte format was independently checked against these source writers:
- [Vita3K](https://github.com/Vita3K/Vita3K/blob/master/vita3k/np/src/trophy/context.cpp), source blob `c6de5cb95c3af719bdc9ed288716e3808b2243a3`.
- [Vita3K Android](https://github.com/Vita3K/Vita3K-Android/blob/android/vita3k/np/src/trophy/context.cpp), source blob `6ece7f46b1d3edaecf4d0cdf5b2d8e007ad1f858`.
- [Vita3K Plus](https://github.com/nckstwrt/Vita3K-Plus/blob/master/vita3k/np/src/trophy/context.cpp), source blob `5531b5ee464ae43f2327f424029122dd2e40762c`. Compatible files are supported, not independently unverified Plus builds or forks.

Those writers persist Unix seconds. The Vita Native runtime stores SceRtcTick microseconds since year 1. A valid, provably earlier date wins; imports with an unknown date retain an unknown timestamp. Existing dates with unrecognized units or ranges are not rewritten.
