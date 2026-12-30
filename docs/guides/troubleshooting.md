# Troubleshoot Vita Native by stage

For the current public APK, use the [v0.12.0 troubleshooting guide](https://github.com/EyitoCODE/vita-native/blob/899798ac2f939fac398fe6934668a13e02a48d7e/docs/guides/troubleshooting.md). The steps below cover the **unreleased v0.15.29 candidate**. Some options vary by version.

Start with the first step that failed.

| What you see | Start here |
| --- | --- |
| Android says the APK can't install or update | [Install and update](#1-android-wont-install-or-update) |
| Firmware is missing or rejected | [Firmware](#2-firmware-is-missing-or-rejected) |
| A title is missing, input is rejected, or the compiler fails | [Library and build](#3-a-game-is-missing-or-wont-build) |
| A save or trophy seems missing | [Saves and trophies](#4-a-save-or-trophy-does-not-appear) |
| An older-build warning appears, a title crashes or play feels slow | [Play and performance](#5-a-built-game-wont-play-or-runs-poorly) |

## 1. Android won't install or update

Check the version and select the signed APK under **Assets** in the [official GitHub release](https://github.com/EyitoCODE/vita-native/releases/latest). Check ARM64 support, Android version and free internal space. A different signer can block an in-place update. Keep your current installation and data intact. Don't uninstall or clear storage. See the [upgrade guide](upgrade.md).

## 2. Firmware is missing or rejected

In **Firmware setup**, try the official download on a working connection. If it fails, select a [supported firmware input](setup-and-firmware.md#4-prepare-firmware-once-on-the-android-device) and check the verification result. Renaming a PUP to ZIP won't create a prepared archive. If using a linked emulator folder, check that it includes the firmware files. Record the error before changing any game files.

## 3. A game is missing or won't build

- **Missing game or folder access** — Clear filters and reconnect the same drive. If a folder moved, reselect it through Android's picker. Keep the original copy.
- **Wrong title or missing files** — Select the base game for the exact title ID, region and revision. Check that you didn't select DLC or an update. For an extracted folder, check the executable and **sce_sys/param.sfo**. For a compatible local PKG, review the matching inputs before confirming.
- **SELF or ARM ELF error** — The builder couldn't use the supplied executable. Check the format in the [input checklist](first-build.md). Renaming the file or adding a license folder won't convert it.
- **Waiting or paused** — Open **Build Queue**. Check for another active job, a pause, charging requirements or a scheduled start.
- **Out of space or little progress** — Check internal storage even if the game is on SD. A stage may stay at one percentage while work continues. Check recent progress and any recovery options before restarting.
- **Heat or repeated interruptions** — Let the device cool. If you selected several compiler workers, try **1** on the next build. An interruption alone doesn't establish that memory ran out.
- **Compile or final-link error** — Record the stage, message and last progress. Use **Copy error summary** where available. Report a final-link **SIGSEGV** under the link stage. Avoid repeated retries without a change.

## 4. A save or trophy does not appear

Check the active profile, exact edition and whether you launched stock or patched play. For Vita3K imports, confirm the source user and matching trophy set. Use an in-game save. Back up surviving data and review the restore preview before replacing anything. See [saves and trophies](saves-and-storage.md).

## 5. A built game won't play or runs poorly

**Older-build warning after an update** — Choose **Play older build** only when offered for that exact build. You can choose **Update build** later. If a rebuild is required, review the matching game files first. Cancel if you lack a backup or matching source. [Keep the previous build](upgrade.md) until you can load your save.

**Black screen or crash after a successful build** — Try the system driver, native render scale and default settings where available. Disable optional patches and frame generation if enabled. Note whether the title screen appears and whether sound or input works.

**Slow motion, uneven frames or crackling audio** — Record what changed, how long it took and whether the overlay showed a frame-rate drop. Compiler worker settings affect building only.

If the issue persists, [report it with the exact stage and steps](report-a-problem.md). Keep your saves and original game data.
