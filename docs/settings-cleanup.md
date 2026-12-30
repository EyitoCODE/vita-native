# Settings cleanup

> These development notes describe an earlier interface. For the v0.15.29 preview, see the [settings and controls](guides/playing-and-settings.md).

Launcher audit: Library and storage actions, Game and Audio, Graphics, Controls (navigation, touch, sticks, motion, controller and keyboard/mouse bindings), Display, Profiles, App, Help, Developer, and About. Numeric free-text controls were limited to the 16 schema-backed knobs and the two graphics dimension fields. The in-game runtime already offers sliders for numeric controls; user-facing profile names, search and report notes remain text. Storage, firmware, updates, diagnostics and input-mapping controls are retained.

Keep useful controls available without putting them in everyone's way:
- Graphics > Image: aspect ratio and output-resolution presets (including 1920 × 1080), plus Automatic and per-game inheritance. Render scale remains a separate setting.
- Graphics > Performance: show overlay placement/style only with Basic or Full, and metrics only with Full. Retain stored choices when switching the overlay off. Graphics > Advanced now holds the three build-only tuning controls.
- Game options: show native timing as information when no override is available. Continue showing a picker for compatible rates; the experimental opt-in remains separate.
- Controls and audio: show bounded presets with units instead of typing. Keep the existing controller bindings and quick action for setting both stick dead zones.
- Preserve valid custom values from older app versions and keep the same preference keys and startup serialization.

## Verification
Host picker fixture passed and the launcher Java sources compiled against Android API 35. Device and integrated candidate checks remain open.

## Library layout

Portrait uses an adaptive grid. Landscape keeps the horizontal rail. With a controller, use Up from the first row to reach Add / Build a game and Down from the last row to reach the game actions. Up from the actions returns to the selected game. An empty filter still shows the add button and the shortcut back to its All view. Use the **Full catalog / My games only** button to hide catalog-only entries. The preference is per profile and does not remove files or change the Built and Unbuilt filters.

## Next candidate QA
Run the host picker fixture and, on an approved test profile, use touch and D-pad to choose 1080p, 16:9, and numeric presets. Verify cancel, defaults and inheritance, retain an existing non-preset value, restart and inspect effective settings. Toggle Off/Basic/Full and verify visibility without losing the previous overlay layout. Check one original-timing title and one timing-capable title, and verify native graphics output separately from the saved launcher setting. Verify moving build controls did not change existing preferences when opening a settings page. No new device or profile is needed for this checklist.

### Touch input

With the updated Android runtime, choose **Controls → Game controls → Play with → Touch** in the launcher, or **Controls → Play with → Touch** in Quick Settings. Touch keeps the virtual buttons visible while taps outside those buttons still use the Vita touch panel. **Automatic** follows touch, controller, and keyboard/mouse use, and respects the separate on-screen button preference. The launcher hides the Touch choice when bundled with an older runtime.
