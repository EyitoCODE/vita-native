# Known limitations

This is a list of boundaries, not a game compatibility list. See the [compatibility evidence table](../compatibility/README.md) for exact test conditions and submitted reports. Don't assume that a title runs on every device because it appears in the catalog or finishes building.

| Area | What to expect |
| --- | --- |
| Android and GPUs | Start with ARM64 Android 13 or newer. Android 11/12 and broad Mali coverage are not verified. Being able to install the APK is not evidence that a device can build or play a title. Start with the system GPU driver. |
| Games and inputs | Only supported titles and exact editions are build candidates. A game that runs in Vita3K is not necessarily a usable native-build input. Don't assume an encrypted SELF, a package copied from an emulator, or a license folder alone will work. Follow the [input checklist](first-build.md). |
| Storage | Compatible game data and DLC can live on SD. Active saves, prepared firmware, compiler work, and the active compiled build use private internal storage. [Storage guide](storage.md). |
| Saves and trophies | Linking isn't continuous sync. Emulator save states are not native saves. Trophy import needs a matching set and the intended source user. [Saves, profiles, and trophies](saves-and-storage.md). |
| Controls and in-game settings | Menu options vary by runtime and launch type. Compatible hosted games have the illustrated native drawer; isolated patched play can show different controls. DualSense touchpad-to-Vita-touch mapping is not supported. |
| FPS, frame generation, and patches | The overlay measures rather than changes speed. No universal FPS unlock exists. Frame generation depends on the build and hardware, and patch support depends on the exact edition and revision. Patched Play uses a separate save path. |
| Online and emulation | Don't assume Vita online services, emulator save states, or arbitrary Vita software are supported. |

If you aren't sure whether you're seeing a limitation or a bug, [pick the stage that failed](troubleshooting.md) and [file a report](report-a-problem.md).
