# Vita Native

![Vita-native](docs/branding/banner.svg)

Vita Native is an experimental PS Vita game library and native build launcher for Android. With the on-device builder, it uses Project Nativ to recompile compatible games from your own decrypted files and run the resulting Android modules locally. It can also launch compatible standalone native ports.

[Technical build guide](docs/building.md) · [Roadmap](TODO.md) · [Contributing](CONTRIBUTING.md)

![Vita Native library on the Retroid Pocket 6, showing All, Built, and Unbuilt filters](docs/screenshots/library.png)

## Build and use the app

Download the signed APK from [Vita Native 0.11](https://github.com/EyitoCODE/vita-native/releases/tag/v0.11.0). You can also build and install a debug APK from source.

- **Android Studio** — Open the repository, use JDK 17 and Android SDK Platform 35, then run the `app` configuration on your device.
- **Command line** — With JDK 17, Android SDK Platform 35, and Android build-tools installed, replace the example paths and run the commands below. Enable USB debugging on the connected device for the install. [Android Debug Bridge](https://developer.android.com/tools/adb#move)

```sh
python tools/build_debug.py --jdk "/path/to/jdk" --platform "/path/to/android-35" --build-tools "/path/to/build-tools"
adb install build/vita-native-debug.apk
```

That build includes the library, setup, and support for compatible standalone ports. To compile games directly on the handheld, assemble the builder-enabled APK using the [on-device build guide](docs/building.md#build-on-the-handheld). It requires a shared native runtime and ARM64 build toolkit. The app runs on ARM64 Android 13 or later. Bring your own game files and firmware inputs for on-device builds.

## Set up and play

1. **Link your folders.** On first launch, choose **Vita3K**, **Vita3K Plus**, or **Set up folders manually**. For Vita3K, select its storage folder or `ux0` from Android's folder picker. Setup can discover games and DLC and copy linked saves into empty save locations. If Android hides the emulator's folder, select its storage location in shared storage or on an SD card.
2. **Choose a game.** Use **All**, **Built**, or **Unbuilt** to find it. Select **Play** for a ready native build. In a builder-enabled APK, choose **Build**, select the matching decrypted game folder or ZIP and a [prepared firmware ZIP](docs/building.md#prepare-firmware-for-the-public-apk), then select **Build on this device**.
3. **Manage settings and saves.** Open **Game settings** for graphics, game options, controls, display, saves, and DLC where supported. In a compatible native build, press Android Back or swipe in from the left edge for the game sidebar and **Quick settings**.

**Already have decrypted firmware?** If your Vita3K or Vita3K Plus storage already contains the four supported decrypted files, select `libc.suprx.elf`, `libfios2.suprx.elf`, `libgxm_es4.suprx.elf`, and `libgpu_es4.suprx.elf` together and compress them into `vita-firmware.zip`. Put the files directly at the root of the ZIP. In Vita Native, tap **Choose firmware ZIP**. You can reuse the ZIP for future builds.

If you only have `.suprx` files or `PSVUPDAT.PUP`, follow the [firmware preparation guide](docs/building.md#prepare-firmware-for-the-public-apk). Renaming a file to `.elf` leaves its contents unchanged.

Vita Native follows Android's language settings by default. Setup, the library, and the build screen have English and German text, with English fallback where a translation is unavailable. Game language and in-game menu language have separate overrides.

Open **Settings → About → Updates** to check GitHub Releases and read the notes for a newer version. Automatic checks are off by default. When enabled, Vita Native checks at most once a day when the library comes to the foreground. Downloading requires a separate choice, and Android asks for approval before installing. Install updates over your existing copy to keep its data. To keep a copy outside the app, use **Game settings → Saves → Back up saves → Export ZIP**.

To change your folders later, use **Settings → App → Startup → Edit setup**. **Restart setup guide** returns to the initial choices.

| Setup guide | Per-game settings |
| --- | --- |
| ![Vita3K, Vita3K Plus, and manual folder options](docs/screenshots/setup.png) | ![Game settings with Export, Move, Import, and Delete build actions on the RP6](docs/screenshots/game-settings.png) |

## What you can do

- Navigate the library by touch or controller. L1 and R1 switch library filters by default.
- Track each of the eight build stages and see elapsed time and compiler progress. Queue builds and optionally wait for charging or an overnight window.
- Use profile defaults or per-game overrides for graphics and controls. Compatible builds support GPU driver selection and in-game Quick Settings.
- Back up, export, and restore hosted saves. Import compatible title-matched ZIPs and install matching decrypted DLC where supported.
- In builder-enabled APKs, [export, move, import or delete a compiled build](docs/building.md#manage-compiled-builds) directly on the **Game settings** overview.
- Use **Report compatibility** from the game settings or build screen. Include the title ID, game version, device, Android version, and the stage or scene where the issue appeared.

## Tested hardware and compatibility

These screenshots were captured using signed release APKs on a **Retroid Pocket 6** with Android 13, a Snapdragon 8 Gen 2, Adreno 740 graphics, 12 GB RAM, and a 1920 × 1080 display. The per-game settings screenshot shows version 0.11. [Retroid Pocket 6 specifications](https://www.goretroid.com/products/retroid-pocket-6-handheld)

![Muramasa Rebirth gameplay in a snowy forest, with Vita Native’s FPS and frame-time overlay visible in the upper left](docs/screenshots/gameplay-fps.png)

*Muramasa Rebirth (US) during gameplay. Open the in-game sidebar and select **Toggle FPS overlay** to show frame rate and frame times.*

RP6 gameplay testing has included the US builds of Muramasa Rebirth, Gravity Rush, and Super Meat Boy. The library recognizes regional Vita title IDs. Build success, controls, graphics, and gameplay vary by title, region, version, and device.

## Support Vita Native

If you'd like to help fund development and device testing, you can leave an optional one-time tip. [Support Vita Native on Ko-fi](https://ko-fi.com/emmaxepie)

## Credits

- [Project Nativ](https://github.com/TheLostPantheon/nativ)
- [nativ-SP](https://github.com/Luufen/nativ-SP)
- [Peanuts Native](https://github.com/igawa6/peanuts-native)
- [Vita3K](https://github.com/Vita3K/Vita3K)

## License

Vita Native's source code is licensed under [GPL-2.0-or-later](LICENSE). Third-party components retain their own licenses. [Dependency sources](docs/third-party.md)
