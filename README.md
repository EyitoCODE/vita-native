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

Vita Native uses [Project Nativ](https://github.com/TheLostPantheon/nativ) to recompile supported PS Vita games on your Android device. Add your own compatible files, build once and launch from the library. The app can also open compatible standalone native ports.

> [!NOTE]
> Compatibility depends on the game, edition and device. Bring your own legally obtained games, firmware and any required licenses.

**[Play](docs/guides/README.md)** · **[Contribute](docs/contributing/README.md)** · **[Release](docs/releasing.md)** · **[Compatibility evidence](docs/compatibility/README.md)**

## Get started

**[Download the signed APK](https://github.com/EyitoCODE/vita-native/releases/latest)** · [Player guides](docs/guides/README.md) · [Changelog](CHANGELOG.md)

These instructions describe **v0.15.29 — New Year Update**. Check that GitHub Releases lists the version you want; if you have v0.12.0, use its [historical player guides](https://github.com/EyitoCODE/vita-native/blob/899798ac2f939fac398fe6934668a13e02a48d7e/docs/guides/README.md). Start with an ARM64 Android device running Android 13 or later.

1. Under **Assets**, choose the signed APK for the version shown (for v0.15.29, `vita-native-0.15.29.apk`). Open it on Android and confirm installation.
2. Choose private storage or link a supported game folder. Open **Firmware setup** to prepare the official PS Vita 3.74 update if the game needs it.
3. Tap **Add game** and review a compatible local PKG, archive or extracted folder. Confirm the matching title ID, region and revision, then queue a build. Keep the original files.

> [!IMPORTANT]
> **Updating an existing installation?** Export each game's saves to a ZIP outside the app before updating. Install over your existing copy. Uninstalling or clearing storage can erase private data. [Upgrade guide](docs/guides/upgrade.md).

### New Year Update — v0.15.29

The [player guides](docs/guides/README.md) cover v0.15.29. The public source checkout includes the reviewable app, tests and portable tools for build 122; it does not independently reproduce the complete production APK. The [changelog](CHANGELOG.md) distinguishes the actual checks on each build.

<details>
<summary>Build the public development version from source</summary>

- **Android Studio** — Open the repository, use JDK 17 and Android SDK Platform 35, then run the `app` configuration on your device.
- **Command line** — With JDK 17, Android SDK Platform 35, and Android build-tools installed, replace the example paths and run the commands below. Enable USB debugging on the connected device for the install. [Android Debug Bridge](https://developer.android.com/tools/adb#move)

```sh
python tools/build_debug.py --jdk "/path/to/jdk" --platform "/path/to/android-35" --build-tools "/path/to/build-tools"
adb install build/vita-native-debug.apk
```

That plain-launcher development build includes the library, setup and support for compatible standalone ports. It does not assemble the full production builder; see the [build guide](docs/building.md#build-on-the-handheld) for historical tooling and the additional matching inputs required.

</details>

## What you can do

Vita Native v0.15.29 includes these features.

- **Find and resume a game.** Search by name or title ID, filter by region, switch between six layouts or pick up the last ready game with **Continue**.
- **[Build on Android](docs/guides/first-build.md).** Review a supported folder, ZIP, VPK or compatible local PKG and its matching inputs. Follow the title, artwork and progress in **Build Queue**. Start with one compiler worker. Higher counts can use more memory, increase heat and cause failed builds.
- **[Adjust a game](docs/guides/playing-and-settings.md).** Open the Quick menu for controls, per-game settings and the performance overlay. Resolution labels show dimensions, such as 1920×1088 at 2×.
- **[Protect your saves](docs/guides/saves-and-storage.md).** Review imports and back up each profile. If an older game needs a rebuild, use the same title ID, region and revision. The app offers **Play older build** only for eligible builds after a warning.

## Screenshots

These cropped Galaxy Tab S9 screenshots show the interface on local builds 120 and 121. Build 121 shows the library toolbar and **Continue**. Build 120 shows how to choose a source and open the in-game menu. They are not screenshots of build 122.

![Build 121 library toolbar with Add game, search, layout controls and Continue](docs/guides/assets/preview-0.15.29/library-121.png)

| [Add a game · build 120](docs/guides/first-build.md) | [Quick menu · build 120](docs/guides/playing-and-settings.md) |
| --- | --- |
| ![Choose a local package, archive, extracted folder or other source](docs/guides/assets/preview-0.15.29/add-game-120.png) | ![Resume, adjust settings, view performance, restart or exit](docs/guides/assets/preview-0.15.29/quick-menu-120.png) |

See [firmware setup](docs/guides/setup-and-firmware.md), the [PKG review](docs/guides/first-build.md) and the [older-build warning](docs/guides/upgrade.md) for more screens.

## Compatibility

**Android 13+ on ARM64 is recommended.** The installation minimum for v0.15.29 is Android 11 (API 30). Android 11/12 and broad Mali GPU support remain unverified.

| Device check | What worked |
| --- | --- |
| Muramasa Rebirth (PCSE00240) | An in-place update from public v0.12.0 to local build 119, a reviewed rebuild and loading an existing save. |
| Gravity Rush (US, PCSA00011) | Local build 120 installed a matching PKG, compiled the game, reached a 3D scene and exited normally. Build 121 launched the same eligible build after the older-build warning. |

The European Gravity Rush edition, other games and full playthroughs need separate evidence. Signed **build 122** passed static package and compiler checks. No device upgrade or gameplay test was run on 122.

[Compatibility evidence](docs/compatibility/README.md) · [Known limitations](docs/guides/known-limitations.md) · [Regional patch support](patches/SUPPORT.md) · [Troubleshooting](docs/guides/troubleshooting.md) · [FAQ](docs/guides/faq.md)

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
