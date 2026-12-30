# Playing, controls, and performance

**v0.15.29 preview** · [Guides for the current v0.12.0 release](https://github.com/EyitoCODE/vita-native/blob/899798ac2f939fac398fe6934668a13e02a48d7e/docs/guides/README.md)

## Start or resume a game

Find a title with search, sorting or filters. Choose from six library layouts. Tap a **Ready** game to play or long-press its cover for game settings. **Continue** opens the last game you played. Save inside the game before exiting so you can load that progress next time.

- **Missing game?** Check the active profile, clear restrictive filters, reconnect the source drive and refresh the library.
- **Older-build warning?** You can choose **Play older build** when the app offers it for that exact build. Choose **Update build** to review a newer build now or later. Some older games require a rebuild before playing. [Back up first and review your options](upgrade.md).

## Use the in-game menus

On compatible builds, open the **Quick menu** with an enabled gesture, controller shortcut or Android Back. If the menu doesn't appear, look for **Quick menu activation methods** under **Controls**. The default controller combination is **Start + Select**. You can change the combination and menu position.

![Build 120 Quick menu showing Resume, Settings, Performance Overlay, Restart Game and Exit Game](assets/preview-0.15.29/quick-menu-120.png)

*Quick menu in US Gravity Rush on a Galaxy Tab S9, local build 120.*

Choose **Settings** for the two-pane Quick Settings menu. Choose a category and adjust the settings for this game. Choose **Save** to keep pending changes or **Discard** to cancel them. Some changes take effect at the next launch. Save your game before restarting.

Pair your controller in Android first. Check that it works in the library, then open **Controls** to review mappings, sticks, touch and shortcuts. Touchpad and motion support depend on what the device and runtime expose.

## Diagnose graphics or speed

Start with the system driver, original resolution and default timing. Adjust one setting at a time and compare the same scene.

- **Resolution** shows the pixel dimensions for each scale. At **2×**, the target is **1920×1088**. Try a lower scale if a demanding scene runs slowly.
- **Performance** offers **Off**, **FPS only**, **Basic** and **Full** for the overlay on compatible builds. When [reporting a problem](report-a-problem.md), say whether you saw low FPS, slow motion, uneven frames or audio crackle.
- If a driver change caused a black screen, return to **Graphics → Driver** and select the system driver. Custom drivers and experimental graphics options depend on the device, title and runtime.

## Stock play and patch play

Try **Play** without patches first. Check the exact title ID and revision in the [patch support table](../../patches/SUPPORT.md). Where **Patched Play** is available, it can use a separate build and save location. Check the launch mode and profile before [restoring a save](saves-and-storage.md).
