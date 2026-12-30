# Build and launch your first game

**Vita Native v0.15.0 · Android**

> **Archived walkthrough.** These controls and screenshots belong to the earlier v0.15.0 test build on a Retroid Pocket 6. For the v0.15.29 preview, see [Choose a game source](../first-build.md).

Before you start, make sure you have the Vita Native build with on-device building, your own files for a supported title, and enough internal storage for the compiler plus space for your game data. Check the [current-release guides](../README.md) if you need to set up or update your app.

## 1. Tap + in the library

Open Vita Native and tap **+** at the top right. If the game is already in your library with a **yellow check**, tap its cover to go straight to Build setup. This does not start compiling.

![The plus icon circled in the Vita Native library toolbar, with an arrow pointing toward it.](assets/first-01-add.svg)

## 2. Choose your game files

Choose **Choose game folder** for an extracted game folder, or **Choose game ZIP** for a supported archive. Select the matching files in Android's picker, then tap **Continue to build** when Vita Native identifies the title. Confirm that it is the edition you intended.

![Callout around the Choose game folder and Choose game ZIP options.](assets/first-02-source.svg)

## 3. Read the Build checklist

The checklist shows whether Vita Native can read the game files and build folder, whether firmware is ready, and how much internal space is available. Tap its blue shortcut to jump to the next step. In this example, **Ready to start** means you can tap **Go to build status**. Other builds may still need input.

![Build checklist example showing Ready to start, Game files, Firmware: Ready and Build folder: Available.](assets/first-03-checklist.svg)

If firmware is missing, use **Download official firmware** when available, or select supported firmware files you already have. A prepared copy can be reused for later builds. Keep an SD card or linked drive connected.

![The Download official firmware button and Build on this device button are marked separately.](assets/first-04-actions.svg)

## 4. Start the build

Tap **Build on this device**, check the title, storage, and power details, then tap **Start build**. The compiler needs at least **2 GiB of internal space to start**; that is not the total required for the build. Keep the device charged, leave the game storage connected, and don't force-close the app while compiling.

![Build confirmation with Start build highlighted at the bottom right.](assets/first-05-confirm.svg)

The build can take several minutes. Follow progress on the build screen or in [Build Queue](build-queue.md). If it fails, open the failed title's build screen and read the error before trying again.

## 5. Play from the library

After a successful build, go back to the library and **tap the game cover with the green check**. **Continue** is a shortcut for the last played game; it isn't required to open a newly built one. Long-press a cover to open its settings instead.

![Two separate examples in the library: a a green check means the title is ready; a yellow check means it needs a build.](assets/first-06-play.svg)

The build setup screenshots and the ready-to-play tile use different example titles. They show what each screen looks like, not evidence that either game completed a build during this guide capture.
