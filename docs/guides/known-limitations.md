# Known limitations

These limitations apply to **v0.15.29**. See the [compatibility evidence table](../compatibility/README.md) for test conditions and player reports. Earlier versions have separate [historical guides](https://github.com/EyitoCODE/vita-native/blob/899798ac2f939fac398fe6934668a13e02a48d7e/docs/guides/README.md).

The [local device checks](../../CHANGELOG.md) covered a direct upgrade from v0.12.0 to build 119, a reviewed rebuild of Muramasa Rebirth (PCSE00240) and loading an existing save. Build 120 installed US Gravity Rush (PCSA00011) from a compatible PKG, built it and reached a 3D scene. After an in-place update to 121, the same game build launched through **Play older build** and exited normally.

These checks do not cover the European edition, other titles or full playthroughs. Build 122 has no device or upgrade test results.

| Area | What to expect |
| --- | --- |
| Android and GPUs | Start with ARM64 Android 13 or newer and the system GPU driver. The installation minimum is Android 11 (API 30). Android 11/12 and broad Mali compatibility remain unverified. |
| Games and inputs | Check the title ID, region and revision. Linked Vita3K folders can expose eligible files for review. A library entry alone cannot establish whether the game will build or launch. Follow the [input checklist](first-build.md). |
| Upgrades | Some older compiled games require a reviewed rebuild. [Back up your saves](upgrade.md) and keep the original matching game files. |
| Compiler workers | Start with one worker. CPU and available memory can limit the selected count. Thermal behavior and speed at high worker counts remain untested on large games on a physical device. |
| Storage | Compatible game data and DLC can live on SD. Allow internal space for saves, prepared firmware, compilation and active builds. See the [storage guide](storage.md). |
| Saves and trophies | Imports do not sync continuously. Use in-game saves. Trophy import needs a matching set and the intended source user. See [saves, profiles and trophies](saves-and-storage.md). |
| Controls and in-game settings | Options vary by runtime, controller and launch type. Check the controls available in your game before relying on a particular mapping. |
| FPS, frame generation, and patches | The overlay measures frame rate. There is no universal FPS unlock. Custom drivers, fractional rendering and frame generation may be unavailable. Patches depend on the exact edition and revision. Patched Play can use a separate save path. |
| Online and emulation | Vita online services, emulator save states and arbitrary Vita software are outside verified coverage. |

If something fails, [pick the stage that failed](troubleshooting.md) and [file a report](report-a-problem.md).
