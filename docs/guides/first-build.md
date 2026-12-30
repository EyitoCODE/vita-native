# Build and play your first game

**v0.15.29 preview** · [Guides for the current v0.12.0 release](https://github.com/EyitoCODE/vita-native/blob/899798ac2f939fac398fe6934668a13e02a48d7e/docs/guides/README.md)

Complete [first-time setup](setup-and-firmware.md) and keep free **internal** space for the compiler, even when the game data lives on an SD card.

## Choose your game source

Tap **Add game (+)** to open **Add a game**. Use your own legally obtained files and choose the option that matches them.

![Build 120 Add a game menu showing package, archive and folder options](assets/preview-0.15.29/add-game-120.png)

| If you have | Choose |
| --- | --- |
| A compatible base-game PKG and its matching license | **Install Vita PKG**. Select the game first, then supply the matching input when prompted. |
| A supported game archive with readable game files | **Add ZIP or VPK**. Review the game identified inside the archive. |
| A single extracted game with compatible, already-decrypted files | **Add extracted game folder**. Choose the folder for that edition. |
| A collection of games | **Scan a folder for games**. Review the detected titles before building. |

A linked Vita3K folder can help find a game. The builder still needs compatible files for the exact edition. Keep the originals for later rebuilds. Use **Install updates or DLC** only for an existing base game.

### Installing a compatible PKG

Choose **Install Vita PKG** and select a complete local base game. Follow **Package → License → Review** using your own matching inputs. Cancel if the edition or license does not match. Keep personal files and filenames out of public reports.

![Build 120 package picker before any file has been selected, with three review steps](assets/preview-0.15.29/package-120.png)

*Both screens show local build 120 on a Galaxy Tab S9. Updates and DLC use a separate option.*

## Review and queue the build

1. Confirm the **title ID, region and revision**. Check the game files and startup modules in the review. If the edition differs or a required file is missing, cancel and [check your input](troubleshooting.md#3-a-game-is-missing-or-wont-build).
2. Resolve any firmware or space warnings. Start with **Compiler CPU count** set to **1**, the recommended default.
3. Choose **Queue build** or **Confirm and queue** when the review is complete. Keep the drive connected. Open **Build Queue** to follow the game by title, artwork and progress. The Vita Native logo appears when artwork is unavailable.
4. If the job stops, read the failed stage and check the source drive and internal space. Review the interrupted job or retry when offered. Keep existing saves and builds.
5. When the game is **Ready**, choose **Play**. If the build succeeded but the game won't start, [troubleshoot the launch](troubleshooting.md#5-a-built-game-wont-play-or-runs-poorly).

### How many compiler workers should I use?

Choose **1–8 workers** where supported. The available choices depend on your CPU, and the builder may use fewer workers when memory is limited. More workers can shorten compilation but use more RAM and battery, increase heat and cause throttling or build failures. If the device gets hot or a build fails, try one worker. This setting has no effect on in-game CPU clocks.

## What the device checks covered

Local build 120 installed **US Gravity Rush (PCSA00011)** from a matching PKG, built the game, reached a 3D scene and exited normally. After an in-place update, local build 121 launched that same build through **Play older build**. The European edition and other games need separate checks. Build 122 had static and compiler checks only. No device upgrade or gameplay test was run on 122.

See [playing and settings](playing-and-settings.md) or [upgrading an existing build](upgrade.md).
