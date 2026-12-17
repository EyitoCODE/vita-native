# Read-only profile defaults comparison

Users can compare the active Vita Native profile against another existing profile without switching either profile or migrating settings. The view compares default render scale, presentation, texture filtering, volume, audio sync, input mode, and both stick dead zones. It distinguishes different values from matching values with different origins, such as the app default versus an explicit profile choice.

This compares selected profile defaults, not per-game overrides or settings proven to be in use during gameplay. It reads only the listed settings from the two preference stores, does not display linked folders or driver paths, and does not edit settings, launch a game, import data, or change shared build preferences.

Host checks distinguish matched values, changed values, explicit sources, unreadable values, and legacy render scale indices. Android dialog focus and app behavior against separate disposable profiles remain unverified.
