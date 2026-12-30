<p align="center">
  <img src="docs/branding/banner.svg" alt="Vita Native" width="100%">
</p>

<h1 align="center">Vita Native</h1>

<p align="center">Build and play supported PS Vita games natively on Android.</p>

<p align="center">
  <a href="https://github.com/EyitoCODE/vita-native/releases/latest"><img alt="Latest public release" src="https://img.shields.io/github/v/release/EyitoCODE/vita-native?label=latest%20release&amp;style=flat-square&amp;color=2563eb"></a>
  <a href="#get-started"><img alt="Android ARM64" src="https://img.shields.io/badge/Android-ARM64-0f766e?style=flat-square&amp;logo=android&amp;logoColor=white"></a>
  <a href="https://discord.gg/zcxVEgkZR"><img alt="Join the Vita Native Discord" src="https://img.shields.io/badge/Discord-Community-5865f2?style=flat-square&amp;logo=discord&amp;logoColor=white"></a>
  <a href="LICENSE"><img alt="GPL-2.0-or-later license" src="https://img.shields.io/badge/License-GPL--2.0--or--later-475569?style=flat-square"></a>
</p>

<p align="center">
  <a href="#get-started">Get started</a> ·
  <a href="docs/guides/README.md">Player guides</a> ·
  <a href="CHANGELOG.md">Changelog</a> ·
  <a href="#screenshots">Screenshots</a> ·
  <a href="docs/building.md">Build guide</a> ·
  <a href="TODO.md">Roadmap</a> ·
  <a href="CONTRIBUTING.md">Contribute</a>
</p>

Vita Native is an experimental game library and on-device builder. It uses Project Nativ to recompile compatible games from your own decrypted files, and it can launch compatible standalone native ports.

> [!NOTE]
> Vita Native is not a general-purpose Vita emulator. The app does not bundle games or firmware.

**[Play](docs/guides/README.md)** · **[Contribute](docs/contributing/README.md)** · **[Release](docs/releasing.md)** · **[Compatibility evidence](docs/compatibility/README.md)**

## Get started

> [!NOTE]
> **v0.12.0 is the current public APK.** Use the [v0.12.0 download](https://github.com/EyitoCODE/vita-native/releases/tag/v0.12.0) and [v0.12.0 setup and troubleshooting guides](https://github.com/EyitoCODE/vita-native/blob/899798ac2f939fac398fe6934668a13e02a48d7e/docs/guides/README.md) for the released app. Under **Assets**, choose **vita-native-0.12.0.apk**.

**Planning to upgrade?** [Back up your saves](docs/guides/upgrade.md) and keep the original files for each game. You may need to review the files and rebuild some games. Install updates over the existing app without clearing storage.

**[v0.15.29 New Year Update](CHANGELOG.md) is in testing.** There is no public APK for it yet. The source and screenshots here cover the earlier v0.15.0 preview.

**[Download the signed APK](https://github.com/EyitoCODE/vita-native/releases/latest)** from the latest public release. Start with an **ARM64 device running Android 13 or later**. Android 11 and 12 are not part of verified coverage.

1. **Link your folders.** On first launch, choose **Vita3K**, **Vita3K Plus**, or **Set up folders manually**. Vita Native reads the linked emulator folder and can copy saves into its own storage. Your emulator files stay untouched.
2. **Choose Vita Native storage.** Use private internal storage or select your own folder. With Android's optional **All files access**, the app can read extracted game files and DLC directly from an SD card. Compiled code and active saves stay private. See [Vita Native storage](docs/building.md#vita-native-storage).
3. **Prepare firmware once.** In Vita Native, open **Firmware setup** to download and prepare the official PS Vita 3.74 update, import the official PUP, or select a prepared firmware ZIP. A compatible linked folder can also supply the required modules. See [firmware setup](docs/building.md#prepare-firmware-for-the-public-apk).
4. **Choose a game.** Tap **+**, select the matching game folder or supported ZIP, and review **Build on this device**. A yellow check opens the build checklist. A green check means you can tap the cover to play.
5. **Manage settings and saves.** Long-press a cover for game settings and saves. On compatible hosted builds, swipe in from the right for **Quick Settings**. Tap **Save** to keep pending changes.

Vita Native follows Android's language settings by default. Setup, the library, and the build screen have English and German text, with English fallback where a translation is unavailable. Game language and in-game menu language have separate overrides.

Open **Settings → About → Updates** to check GitHub Releases and read the notes for a newer version. Automatic checks are off by default. When enabled, Vita Native checks at most once a day when the library comes to the foreground. Downloading requires a separate choice, and Android asks for approval before installing. Install updates over your existing copy to keep its data. To keep a copy outside the app, use **Game settings → Saves → Back up saves → Export ZIP**.

To change your folders later, use **Settings → App → Startup → Edit setup**. **Restart setup guide** returns to the initial choices.

<details>
<summary>Build Vita Native from source</summary>

- **Android Studio** — Open the repository, use JDK 17 and Android SDK Platform 35, then run the `app` configuration on your device.
- **Command line** — With JDK 17, Android SDK Platform 35, and Android build-tools installed, replace the example paths and run the commands below. Enable USB debugging on the connected device for the install. [Android Debug Bridge](https://developer.android.com/tools/adb#move)

```sh
python tools/build_debug.py --jdk "/path/to/jdk" --platform "/path/to/android-35" --build-tools "/path/to/build-tools"
adb install build/vita-native-debug.apk
```

That build includes the library, setup, and support for compatible standalone ports. To compile games directly on the handheld, assemble the builder-enabled APK using the [on-device build guide](docs/building.md#build-on-the-handheld). It requires a shared native runtime and ARM64 build toolkit.

</details>

## What you can do

- **Library:** Navigate the library by touch or controller. L1 and R1 switch library filters by default.
- **Build queue:** Track the current build stage, elapsed time, and compiler progress. Queue builds and optionally wait for charging or an overnight window.
- **Graphics and controls:** Use profile defaults or per-game overrides for graphics and controls. Compatible builds support GPU driver selection and in-game Quick Settings.
- **Saves and DLC:** Back up, export, and restore hosted saves. Import compatible title-matched ZIPs and install matching decrypted DLC where supported.
- **Build storage:** In builder-enabled APKs, [export, move, import, or delete a compiled build](docs/building.md#manage-compiled-builds) from **Game settings**. In the pictured test layout, those actions are grouped under **Build files**.
- **Compatibility reports:** Use **Report compatibility** from the game settings or build screen. Include the title ID, game version, device, Android version, and the stage or scene where the issue appeared.

## Screenshots

![Vita Native library showing Add, Filter, Search, and other toolbar actions](docs/guides/preview-v0.15/assets/originals/guide-preview-library.png)

![Vita Native Quick Settings Game tab with a Save action visible](docs/guides/preview-v0.15/assets/originals/quick-save-footer-dirty.png)

The screens above are from the v0.15 RP6 test build. See the [illustrated player guides](docs/guides/preview-v0.15/README.md) for steps and callouts.

## Compatibility

Start with an ARM64 device running Android 13 or newer. Android 11/12 and broad Mali coverage aren't verified. A title being listed or completing a build does not guarantee it will play on a specific device. See [known limitations](docs/guides/known-limitations.md) and the [regional patch support table](patches/SUPPORT.md).

## Development reviews

[Engineering reviews and follow-up](docs/reviews/2026-12-16/README.md) cover the v0.15 source. See the [regional patch support table](patches/SUPPORT.md) for exact game versions and verification status.

## Community

- [Join Discord](https://discord.gg/zcxVEgkZR) for setup help, release announcements, and compatibility reports.
- [Report a reproducible bug](https://github.com/EyitoCODE/vita-native/issues/new?template=bug_report.yml) on GitHub.
- [Read the contributing guide](CONTRIBUTING.md) if you want to help with code, docs, or testing.

## Support Vita Native

If you'd like to help fund development and device testing, you can leave an optional one-time tip. [Support Vita Native on Ko-fi](https://ko-fi.com/emmaxepie)

## Credits

Thank you to [EyitoCODE](https://github.com/EyitoCODE), the [Vita Native contributors](https://github.com/EyitoCODE/vita-native/graphs/contributors) and the projects that make Vita Native possible.

- [Project Nativ](https://github.com/TheLostPantheon/nativ)
- [nativ-SP](https://github.com/Luufen/nativ-SP)
- [Peanuts Native](https://github.com/igawa6/peanuts-native)
- [Vita3K](https://github.com/Vita3K/Vita3K)

## License

Vita Native's source code is licensed under [GPL-2.0-or-later](LICENSE). Third-party components retain their own licenses. [Dependency sources](docs/third-party.md)
