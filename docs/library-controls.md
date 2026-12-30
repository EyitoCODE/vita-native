# Library and controller setup

> These development notes describe an earlier interface. For the v0.15.29 preview, see the [controller and Quick menu guide](guides/playing-and-settings.md).

## External launchers

Open an installed game's settings and select **ES-DE · Daijishō · Beacon**. Copy the component from the installed build so development and release packages stay distinct. The preview shows the title ID and explains that hosted games use whichever Vita Native profile is active when opened. The launcher files contain a title ID or link only. Keep the game installed in Vita Native. If library scanning fails, refresh the library and open the shortcut again.

- **ES-DE** — Export the title ID marker into the frontend's game directory. Include the .psvita extension in the custom system. Point its Android emulator rule at the copied activity component and append the copied command suffix to the emulator variable. Keep the filename equal to the title ID. See [ES-DE intent configuration](https://docs.es-de.org/install/).
- **Daijishō** — Export the .dpt file into the scanned directory and paste the player arguments into a custom player. The vita_game_id tag supplies the title ID. See [Daijishō player templates](https://github.com/TapiocaFox/Daijishou/blob/main/docs/daijishou_player_template.md).
- **Beacon** — Export the .psvita marker and use the copied custom launch command with a platform that accepts this extension. Keep the title ID filename. The command expects file_uri and file_path substitution. This follows a [community custom launch example](https://www.reddit.com/r/EmulationOnAndroid/comments/1ktv2c8/this_is_how_you_set_up_melonds_in_the_beacon/) and still needs device verification.

Launchers that accept links can use `vitanative://play/PCSE00240`. Replace the example ID with the installed title ID.

## Library

- Use **Region** to filter the display alongside Built/Unbuilt and My games only. Known related editions stay separate and show their exact title IDs. Clearing view filters does not change My games only, installs, or saves.

- In a title's **Game settings**, choose **Import cover art**, pick a PNG, JPEG, or WebP (up to 4 MiB), and confirm the preview. The app keeps a local resized copy for that exact title ID. Change it or choose **Remove custom cover** to return to automatic artwork. Different regional editions can have different covers. There is no Vita3K requirement, download, or game rebuild.

- Place a PNG, JPEG or WebP named after the title ID in a linked game folder. Keep it under 4 MiB. The scanner uses this cover before embedded artwork and retains local thumbnails and title metadata. No network scraping is required.
- In game settings, **Local compatibility and recommendations** keeps a personal rating and graphics snapshot by user, title and version. Saving a new snapshot replaces that version's previous one. Community reports remain separate.
- A newer matching update PKG with readable metadata appears under build files for eligible games. Review it before building. The manual picker remains available.
- **Manage build queue** can prioritize, defer or remove waiting titles. The current build continues. The queue is held in memory and does not survive process termination.

## Input and capture

In **Controls → Button mapping**, review shared buttons before saving a captured mapping. The manual picker labels buttons already in use but still lets you share one intentionally. **Review controller mappings** is read-only; Android device capabilities are not live input tests.

Save up to three button layouts per user in Controls. Applying a slot copies its bindings into the current settings scope. Rear cursor speed and axis inversion affect controller sticks. Gyro calibration estimates bias from a quiet interval after motion starts. Keep the controller still for two seconds.

Use the game sidebar or **Ctrl+F9** for a PNG screenshot and **Ctrl+F10** to toggle a silent MP4. Tap the red indicator to stop. Clips target 30 FPS at up to 1280 × 720 and stop on pause or after five minutes. Capture uses the game surface, so separate Android overlays are excluded. Look in the Vita Native subfolders of Pictures and Movies.

Tab S9 QA (Android 16): preview cancellation left the library unchanged; a bad PNG preserved the previous cover. PNG replacement remained visible after a cold restart, and removal restored the automatic-art fallback. The existing in-game save was unchanged.

## Storage

Reconnect the same drive before using **Check and recover game storage**. Recovery can restore missing mounts from existing backups. **Resume interrupted game data move** retries the recorded destination and skips completed mounts. An interrupted file copy starts again for that mount. Folder synchronization and game data relocation are separate operations.
