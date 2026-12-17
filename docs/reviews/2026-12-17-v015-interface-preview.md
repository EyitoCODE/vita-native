# 2026-12-17: v0.15 library and Quick Settings preview

## Changes

- The home screen shows Vita Native branding and the installed version. Its top-right actions open Add / Build, Filter (catalog and region), Search, and View. Continue shows the last playable game's artwork and uses the normal Play route.
- The library has six persistent layouts and four sort orders. Game art is larger, with the title underneath and accessible green/yellow readiness checks. Region and title IDs are still used for filtering and searches, but not printed beneath each tile. See [library presentation checks](../library-presentation.md).
- The hosted Quick Settings panel scrolls by touch and keeps Display, Game, Controls, Performance, and Help available by touch or controller. Explicit Save keeps changes in the active profile. Restart-dependent changes offer Restart now or Restart later. The restart handoff waits for the old game process to exit; patched restarts reverify the exact mix. Patched sessions expose HUD changes without changing their verified launch settings.
- The FPS-only, Basic, and Full overlay modes use one display. Tap the card to change detail; drag it to move it. The arrow is shown only when frame generation is measured. The less-used captures and exports live under Capture & diagnostics.

## PC verification

- Built the unsigned production-shaped APK from code commit `2f49fb5`, package `dev.vitanative.library`, version 0.15.0 code 25. The packaged manifest, archive CRCs, and 16 KiB alignment passed.
- Firmware-only content check passed. All 13 native/toolkit and stock-title compatibility entries compared byte for byte against the prior signed RP6 candidate, including Muramasa's production module name. The prior signed APK was not overwritten or reused as evidence for this UI.
- Final unsigned APK SHA-256: `341a86c7f3f354a894aea80377b5df6e5bb29ede09e637bfff07e03fdcf60f01`.
- Source checks: 37 Java suites passed, 73 Python tests passed and 3 Windows-environment cases skipped.

## Device verification still needed

- On the existing RP6 test workflow: check all six views and focus paths, Continue, touch scrolling and controller Quick Settings navigation, tap/drag and off/on behavior of the overlay, and that gestures outside it still reach the game.
- Check that Save sticks on relaunch, Restart later keeps play going, Restart now starts a fresh session after a warning, and measured frame generation is the only case with an FPS arrow. Confirm keyboard/Android gamepad shortcuts and check for any raw-HID or native menu path that still exposes the old runtime display.
- The new preview has not been signed, installed, pushed, or published. This does not clear the existing release or save-test gates.
