# Vita Native

![Vita-native](docs/branding/banner.svg)

Vita Native is an experimental PS Vita game library and native build launcher for Android. With the on-device builder, it uses Project Nativ to recompile compatible games from your own decrypted files and run the resulting Android modules locally. It can also launch compatible standalone native ports.

[Technical build guide](docs/building.md) · [Roadmap](TODO.md) · [Contributing](CONTRIBUTING.md) · [Join the Discord](https://discord.gg/zcxVEgkZR)

![Vita Native library with All, Built, and Unbuilt filters and a title ready to play](docs/screenshots/library.png)

*Library shown on a Galaxy Tab S9 using a v0.13.0 test build. The latest public APK may look slightly different.*

## Build and use the app

Download the signed APK from [the latest public release](https://github.com/EyitoCODE/vita-native/releases/latest). You can also build and install a debug APK from source.

- **Android Studio** — Open the repository, use JDK 17 and Android SDK Platform 35, then run the `app` configuration on your device.
- **Command line** — With JDK 17, Android SDK Platform 35, and Android build-tools installed, replace the example paths and run the commands below. Enable USB debugging on the connected device for the install. [Android Debug Bridge](https://developer.android.com/tools/adb#move)

```sh
python tools/build_debug.py --jdk "/path/to/jdk" --platform "/path/to/android-35" --build-tools "/path/to/build-tools"
adb install build/vita-native-debug.apk
```

That build includes the library, setup, and support for compatible standalone ports. To compile games directly on the handheld, assemble the builder-enabled APK using the [on-device build guide](docs/building.md#build-on-the-handheld). It requires a shared native runtime and ARM64 build toolkit. Start with an ARM64 device running Android 13 or later. Android 11 and 12 are not part of verified coverage. The app does not include games or firmware.

## Set up and play

1. **Link your folders.** On first launch, choose **Vita3K**, **Vita3K Plus**, or **Set up folders manually**. Vita Native reads the linked emulator folder and can copy saves into its own storage. Your emulator files stay untouched.
2. **Choose Vita Native storage.** Use private internal storage or select your own folder. With Android's optional **All files access**, the app can read extracted game files and DLC directly from an SD card. Compiled code and active saves stay private. See [Vita Native storage](docs/building.md#vita-native-storage).
3. **Prepare firmware once.** In public v0.12.0, open **Firmware setup** to download and prepare the official PS Vita 3.74 update, import the official PUP, or select a prepared firmware ZIP. A compatible linked folder can also supply the required modules. See [firmware setup](docs/building.md#prepare-firmware-for-the-public-apk).
4. **Choose a game.** Use **Build**, select the matching decrypted game folder or ZIP, then select **Build on this device**. Vita Native checks the title ID and executable header when you choose a folder. Use **Play** when the build is ready.
5. **Manage settings and saves.** Open **Game settings** for graphics, game options, controls, display, saves, and DLC where supported. Press Android Back or swipe in from the left edge during gameplay for **Quick settings**.

Vita Native follows Android's language settings by default. Setup, the library, and the build screen have English and German text, with English fallback where a translation is unavailable. Game language and in-game menu language have separate overrides.

Open **Settings → About → Updates** to check GitHub Releases and read the notes for a newer version. Automatic checks are off by default. When enabled, a successful check waits a day before checking again. After a failed check, reopening the library can retry after 30 minutes. Manual checks are available any time. Downloading requires a separate choice, and Android asks for approval before installing. Install updates over your existing copy to keep its data. To keep a copy outside the app, use **Game settings → Saves → Back up saves → Export ZIP**.

To change your folders later, use **Settings → App → Startup → Edit setup**. **Restart setup guide** returns to the initial choices.

![Game settings grouped into Play & customize and Game data, with sections for controls, graphics, saves, and build files](docs/screenshots/game-settings.png)

*Game Settings on the v0.13.0 test build. The refreshed layout groups play options and game data separately.*

## What you can do

- Navigate the library by touch or controller. L1 and R1 switch library filters by default.
- Track the current build stage, elapsed time, and compiler progress. Queue builds and optionally wait for charging or an overnight window.
- Use profile defaults or per-game overrides for graphics and controls. Compatible builds support GPU driver selection and in-game Quick Settings.
- Back up, export, and restore hosted saves. Import compatible title-matched ZIPs and install matching decrypted DLC where supported.
- In builder-enabled APKs, [export, move, import, or delete a compiled build](docs/building.md#manage-compiled-builds) from **Game settings**. In the pictured test layout, those actions are grouped under **Build files**.
- Use **Report compatibility** from the game settings or build screen. Include the title ID, game version, device, Android version, and the stage or scene where the issue appeared.

## Tested hardware and compatibility

See the [regional game patch support table](patches/SUPPORT.md) for exact game versions, contributors, patch effects, and what was tested.

The library and settings screenshots above show a signed v0.13.0 test build on a Galaxy Tab S9 (Android 16). The gameplay image below comes from earlier testing on a [Retroid Pocket 6](https://www.goretroid.com/products/retroid-pocket-6-handheld) running Android 13. It is an overlay example, not a performance benchmark.

![Muramasa Rebirth gameplay in a snowy forest, with Vita Native’s FPS and frame-time overlay visible in the upper left](docs/screenshots/gameplay-fps.png)

*Muramasa Rebirth (US) during gameplay. Open the in-game sidebar and select **Toggle FPS overlay** to show frame rate and frame times.*

RP6 gameplay testing has included the US builds of Muramasa Rebirth, Gravity Rush, and Super Meat Boy. The library recognizes regional Vita title IDs. Build success, controls, graphics, and gameplay vary by title, region, version, and device.

## Development reviews

[December 16 engineering reviews](docs/reviews/2026-12-16/README.md) collects the 18 v0.15 and older main-branch reviews, along with the follow-up status.

## Community

Join the [Vita Native Discord](https://discord.gg/zcxVEgkZR) for setup help, release announcements, and compatibility reports. Please use [GitHub Issues](https://github.com/EyitoCODE/vita-native/issues) for reproducible bugs.

## Support Vita Native

If you'd like to help fund development and device testing, you can leave an optional one-time tip. [Support Vita Native on Ko-fi](https://ko-fi.com/emmaxepie)

## Credits

- [Project Nativ](https://github.com/TheLostPantheon/nativ)
- [nativ-SP](https://github.com/Luufen/nativ-SP)
- [Peanuts Native](https://github.com/igawa6/peanuts-native)
- [Vita3K](https://github.com/Vita3K/Vita3K)

## License

Vita Native's source code is licensed under [GPL-2.0-or-later](LICENSE). Third-party components retain their own licenses. [Dependency sources](docs/third-party.md)
