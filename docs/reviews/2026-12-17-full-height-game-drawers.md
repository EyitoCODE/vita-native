# Full-height in-game drawers

The left Quick Menu keeps its existing actions and controller navigation, but now fills the usable height. Its action list scrolls independently of the header. Quick Settings is a full-height right drawer, with a sliding entrance/exit, adaptive width, a scrollable tab strip and settings body, and pinned Close and Save actions. Both windows keep their controls inside Android system insets and display cutouts without resizing the guest image.

## Verification

- Isolated RP6 test app at 1920×1080. The left menu reached both display edges vertically. Quick Settings occupied x=730–1920 and y=0–1080. It opened both from Quick Menu and from a right-edge swipe.
- Finger-scrolled expanded Display settings. The overlay opacity row became readable while the footer and tabs stayed in place.
- Saved an immediate overlay change and a restart-required overlay-size change. Confirmed the saved values and both restart actions. Restart later preserved the game session; Restart now launched a new activity. Restored the original Off/Medium settings.
- Android API 35 compile and packaging, 16 KiB alignment and same QA signing identity, QuickSettingValues host test, and four runtime-rewrite checks passed. The regular app hash was unchanged. Other form factors were not tested on hardware.
