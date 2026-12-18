# Troubleshoot Vita Native by stage

These steps describe the v0.15.0 test build. For the current public APK, see the [v0.12.0 troubleshooting guide](https://github.com/EyitoCODE/vita-native/blob/899798ac2f939fac398fe6934668a13e02a48d7e/docs/guides/troubleshooting.md).

Pick the first thing that failed. A firmware error, a compiler crash, and a black screen after a successful build need different checks.

| What you see | Start here |
| --- | --- |
| Android says the APK can't install or update | [Install and update](#1-android-wont-install-or-update) |
| Firmware is missing or rejected | [Firmware](#2-firmware-is-missing-or-rejected) |
| A title is missing, input is rejected, or the compiler fails | [Library and build](#3-a-game-is-missing-or-wont-build) |
| A save or trophy seems missing | [Saves and trophies](#4-a-save-or-trophy-does-not-appear) |
| A built title crashes, has a black screen, or feels slow | [Play and performance](#5-a-built-game-wont-play-or-runs-poorly) |

## 1. Android won't install or update

Use the signed **vita-native-0.15.0.apk** from [official GitHub Releases](https://github.com/EyitoCODE/vita-native/releases/latest), not the source archive. Check ARM64, Android version and free internal space. If you downloaded an APK from elsewhere or used a dev build, a signer mismatch can block an in-place update. Don't uninstall or clear storage as a workaround. See [safe direct upgrade](upgrade.md).

## 2. Firmware is missing or rejected

In **Firmware setup**, try the official downloader on a working connection where available. If it fails, use a [supported firmware input](setup-and-firmware.md#4-prepare-firmware-once-on-the-android-device). Renaming an official PUP to ZIP doesn't turn it into a prepared firmware archive. If using a linked emulator root for firmware, make sure you're not choosing only its game-data directory. Check the visible firmware error before changing game files.

## 3. A game is missing or won't build

- **Missing game or folder access:** check filters and reconnect the same drive. If the folder moved, reselect it via Android's picker. Don't delete the old copy or rebuild to fix a missing permission.
- **Wrong title, missing metadata, or missing executable:** pick the exact base-game edition, not its parent directory, DLC, or update. In an extracted folder, check that the executable and **sce_sys/param.sfo** are at the expected levels.
- **SELF / ARM ELF error:** the app found a Vita executable container the selected builder cannot use as supplied. Use compatible files for your own exact game edition and the format named in the checklist. Renaming the file or adding a standalone license folder does not convert the executable.
- **Waiting or paused:** open Navigation → **Build Queue**. Check whether the job is paused, waiting for charger power, outside the start window, or queued behind another title.
- **Out of space or stuck at the same percentage:** check internal storage, even with an SD card. A stage can stay at one percentage while active. Check the current stage and recent progress before restarting. An interrupted build is not proof Android ran out of memory.
- **Compile or final-link error:** record the failed stage, exact message and last progress. **Copy error summary**, where offered, is a good first report. A final-link **SIGSEGV** is a build failure, not a startup crash. Don't keep changing unrelated settings or rebuilding indefinitely.

## 4. A save or trophy does not appear

Check the active profile, exact edition, and whether you launched stock or a separate patched build. For Vita3K imports, confirm the source user and matching trophy set. An emulator save state isn't an in-game save. Back up any surviving data and review the restore preview before replacing anything. [Saves and trophies](saves-and-storage.md).

## 5. A built game won't play or runs poorly

First distinguish an install/build failure from a crash **after** a successful build. For a black screen or missing graphics, try once with the system driver, default or native render scale, and optional patches and frame generation off. Note whether the game can reach its title screen and whether sound or input is still working. For slow motion, uneven frames, or crackling audio, note what changed, how long it took, and whether the overlay shows a frame-rate drop. A larger FPS number doesn't prove the game runs at the right speed.

If the issue persists, [report it with the exact stage and steps](report-a-problem.md). Keep your saves and original game data.
