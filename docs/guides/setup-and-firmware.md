# Install and set up Vita Native

> [!NOTE]
> **v0.15.29 is in testing.** For an installation today, use the [v0.12.0 download](https://github.com/EyitoCODE/vita-native/releases/tag/v0.12.0) and [v0.12.0 guides](https://github.com/EyitoCODE/vita-native/blob/899798ac2f939fac398fe6934668a13e02a48d7e/docs/guides/README.md). The steps below preview the upcoming setup.

Start with an **ARM64 device running Android 13 or later**. The installation minimum is Android 11 (API 30). Compatibility on Android 11 and 12 remains unverified. Keep internal storage free for the compiler and active saves.

## 1. Install the signed APK

Check the version on the [official GitHub release page](https://github.com/EyitoCODE/vita-native/releases/latest). Under **Assets**, choose the signed APK for that release. For v0.12.0, the file is **vita-native-0.12.0.apk**. Open the APK on your device and confirm the Android installer prompt.

Already have Vita Native? [Export your saves](saves-and-storage.md) and follow the [upgrade guide](upgrade.md). Install over the existing copy without clearing storage. If Android refuses the update, see [installation checks](troubleshooting.md#1-android-wont-install-or-update).

## 2. Choose where Vita Native should find your games

- **Quick Setup** goes straight to storage. Use this route if you want to add a single game later.
- **Advanced Setup** lets you choose folders, review optional imports and set up a profile. Choose **Set up folders manually** or link **Vita3K** or **Vita3K Plus**. When linking, select the storage root the emulator uses. Review the source user, titles and data categories before importing.

Vita Native reads linked emulator folders without changing them. A title can appear in the library even when its files are unsuitable for a build. You can revisit these choices under **Settings → App → Startup → Edit setup**.

## 3. Pick Vita Native storage

Start with **private internal storage** to avoid extra storage permissions. For supported game data and DLC on an SD card, choose a dedicated Vita Native folder separate from the source. See [what goes where](storage.md#what-goes-where).

## 4. Prepare firmware once on the Android device

1. Open **Firmware setup** when the build asks for firmware.
2. Choose **Download official firmware** for Sony's PS Vita **3.74** update. If you already have an official PUP, use the file picker. You can also review a compatible prepared firmware ZIP.
3. Wait for verification and preparation to finish. If verification fails, check the selected input against the [official PlayStation firmware](https://www.playstation.com/en-ca/support/hardware/psvita/system-software/) and see [firmware troubleshooting](troubleshooting.md#2-firmware-is-missing-or-rejected).

![Advanced Setup with private internal storage and PS Vita 3.74 marked Verified](assets/preview-0.15.29/setup-120.png)

*Galaxy Tab S9, local build 120. Firmware has already passed verification here.*

## 5. Build one game first

Tap **Add game (+)** and follow [Build and play your first game](first-build.md). Keep the original game files for future rebuilds.

### Android won't let me pick that folder

Choose a specific subfolder the Android picker allows. If you linked the wrong folder, replace the link in folder settings. Leave the original files in place.
