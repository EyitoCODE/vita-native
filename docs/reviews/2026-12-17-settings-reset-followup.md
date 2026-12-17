# December 17 review follow-up: settings reset preview and undo

This completes the reset-preview portion of the [v0.15 settings backlog](2026-12-16/vita-015-review.md#engineering-backlog). The Settings reset screen now previews the affected scope, saved-value count, and option names before changing anything.

- Resetting profile defaults (one section or all categories) does not remove per-game overrides. Games without an override pick up the resulting defaults.
- A game reset removes only that title's overrides. Resetting overrides across all games in the active profile is a separate explicit action that keeps the profile defaults.
- All three actions leave other profiles, saved games, and shared build scheduling and notification preferences alone. Shared preferences can still be adjusted directly in Builds settings.
- Confirmation rechecks the exact previewed settings and active profile. Undo is offered immediately after a reset while that dialog remains open. It restores only the cleared values and refuses to overwrite newer edits. It does not persist a separate copy of settings.

PC fixtures cover section and profile isolation, one-game versus all-game scope, unchanged unrelated settings, stale previews, undo conflicts, and an immutable copy of saved set values. No Android settings, cloud records, saves, or release artifacts were changed by these tests. Android dialog layout and controller focus still need device QA.
