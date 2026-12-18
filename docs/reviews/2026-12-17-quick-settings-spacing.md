# Native Quick Settings spacing

The Android Project Nativ menu keeps its original colors, tabs, right-side placement, and interaction model. Rows have uniform padding; labels and status notes stay inside their column; wrapped choices get real vertical gaps instead of touching. The Game tab shows one current language button and expands the same native choices only on request.

- Game: precise volume slider and one-tap Mute, 25%, 50%, 75%, and 100%. A saved language change offers Restart now or Restart later through the existing safe restart path.
- Performance: the existing Vita Native HUD can be switched between Off, FPS only, Basic and Full. This uses the validated per-game, per-profile preference and takes effect without restarting. It does not add new game timing options, enable frame generation, or add a second HUD.
- Help: Capture frame is available under Capture & diagnostics rather than taking space in the footer. The desktop menu and restricted hosted settings for isolated patched launches are unchanged.

The native ARM64 and same-signer test APK built successfully. Runtime integration, Quick Settings and HUD host checks passed. On the RP6 Downwell test session, Mute changed the native preference to zero, FPS only displayed the HUD and saved its value, and Restart later kept the same session while Restart now opened a new one. Volume, overlay and language were restored to 100%, Off and Auto. No source or APK was pushed.
