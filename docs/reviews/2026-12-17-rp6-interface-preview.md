# 2026-12-17: RP6 signed interface preview

Installed the approved interface preview in place over the previous signed v0.15.0 (code 25) on Retroid Pocket 6. The installed signed APK SHA-256 matched `6cc62db56906bb2fbe45cc76118f7f958feba4c3998470dbc7b1b049ef03b516`, and the release certificate and 16 KiB alignment verified. No uninstall, data clear, game rebuild, or publication.

## Passed on the RP6

- Vita Native branding/version and the top-right accessible Add / Build, Search, Filter/Sort, and View controls appeared. The view picker listed all six layouts; Compact and Grid were exercised. Filter/Sort exposed catalog, region, and sort controls. A Muramasa search narrowed the library to the ready-to-play title. Continue showed Muramasa and launched the existing native game without rebuilding.
- Touchscreen swipes scrolled the Quick Settings display list. Injected Android controller R1/L1 key events moved between Display and Game. This is not a physical controller input test.
- Saving FPS-only mode applied without prompting to restart. Restart later kept the same game process and the saved choice reappeared on reopening Quick Settings. Restart now launched a fresh Muramasa process which read the saved HUD mode.
- Tap changed FPS-only → Basic → Full; dragging Basic from the edge moved the card without opening the edge menu. F1 cycled the full overlay off and back to FPS only. Full displayed a single 30 FPS number with frame generation off. The active-frame-generation path was not exercised.
- Restored the temporary HUD mode/size/opacity test choices and returned to the Vita Native library without loading or overwriting an in-game save.

## Fix awaiting a fresh device test

The main sidebar showed Capture & diagnostics without cluttering the top level, but selecting it dismissed the old dialog and did not open its replacement. The old dialog's asynchronous dismissal had not cleared its open guard. Local commit `a958601` moves submenu opening into the old dialog's dismissal callback. The separate unsigned fix APK SHA-256 is `0b03f8dffa32d1012cbaf27528db1a33b4e38eca19d7925093e01c44d84a5e07`. Android compilation, packaged manifest, firmware-only inventory, and 16 KiB alignment passed. The fix is not signed or installed yet.

Still open: confirm submenu entry and Back on the RP6, live frame generation, the in-game save load, direct v0.14 to the eventual signed APK, and the live updater.
