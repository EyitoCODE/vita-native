# Playing, controls, and performance

## Start or resume a game

Tap a cover with a **green check** to launch it. A **yellow check** opens the build checklist without starting the compiler. Long-press the cover for that game's settings. **Continue** launches the last played title; it isn't an emulator save state and doesn't replace saving in the game.

Use the Library search, filters, and view selector to find a game. If a game disappears, reconnect the drive and check app filters and folder access before trying to rebuild.

## Use the in-game menus

On compatible hosted games, swipe in from the left for the game menu and from the right for **Quick Settings**. Use [the illustrated Quick Settings guide](preview-v0.15/quick-settings.md) for **Save** and restart prompts. Save your game first if you're about to restart or quit. An isolated patched launch can expose a different settings panel.

Use the game’s **Controls** settings for input mapping, or select **Touch** where available. When a controller doesn't work, first check whether Android sees it and whether it works in the library. Device support for a controller button does not imply its touchpad maps to Vita touch.

## Diagnose graphics or speed

Start with the system driver and the game's normal rendering settings. Change one option at a time. If a custom driver made the picture worse, switch back to the system driver before retrying; don't assume drivers made for another GPU apply to yours.

In compatible **Quick Settings → Performance**, pick **Off**, **FPS only**, **Basic**, or **Full** and tap **Save**. The overlay does not speed up the game. When reporting performance, distinguish low FPS, slow game motion, uneven frame delivery, and audio crackle. Say whether frame generation or a patch was enabled.

## Stock play and patch play

Start with stock **Play** to establish a baseline. A patch can depend on the exact title ID, edition, version, and matching executable. Review what it does in the [patch support table](../../patches/SUPPORT.md). When you use Patched Play, the patched build and saves are separate from stock. Check that you're opening the intended variant before attempting to restore a missing save.
