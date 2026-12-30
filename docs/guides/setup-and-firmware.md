# Install and set up Vita Native

**Recommended device · ARM64 running Android 13 or later**

> [!NOTE]
> **v0.15.29 is still in testing.** The setup screens below are from the earlier v0.15.0 preview. If you are installing today, use the [v0.12.0 download](https://github.com/EyitoCODE/vita-native/releases/tag/v0.12.0) and [v0.12.0 guides](https://github.com/EyitoCODE/vita-native/blob/899798ac2f939fac398fe6934668a13e02a48d7e/docs/guides/README.md).

## 1. Install the signed APK

Open the [official GitHub release page](https://github.com/EyitoCODE/vita-native/releases/latest) and check the version. For v0.12.0, choose **vita-native-0.12.0.apk** under **Assets**. Open the APK on your device and confirm the Android installer prompt. The source archives and checksums are separate downloads.

Updating the official app? Install the official APK **over your existing copy**. [Back up your saves](saves-and-storage.md) before any action that might remove app data. If Android says the package is invalid, see the [installation checks](troubleshooting.md#1-android-wont-install-or-update).

If you already use Vita Native, follow the [upgrade guide](upgrade.md) instead of uninstalling the existing app.

## 2. Choose where Vita Native should find your games

- **I use Vita3K / I use Vita3K Plus:** Pick the storage root the emulator actually uses. If the picker shows only the **ux0** folder, you can select it for game discovery, but firmware import may need the parent root. Vita Native reads the linked folder without writing changes to it.
- **Set up folders manually:** Use this if you don't have Vita3K. Choose a folder with your own game files, or select the exact game folder or ZIP later on the build screen.
- **Set up later:** To return, open **Settings → App → Startup → Edit setup**.

![Callout 1 marks the Vita3K and Vita3K Plus choices; callout 2 marks manual folders.](assets/setup-choose-source.svg)

## 3. Pick Vita Native storage

Private internal storage is the simplest starting point. Choose a separate Vita Native folder on your SD card if you want the app to read extracted game data and DLC there. The Vita3K source and Vita Native destination are different locations. See [what goes where](storage.md#what-goes-where).

## 4. Prepare firmware once on the Android device

1. Open **Firmware setup** from the build screen.
2. Choose **Download official firmware**. This fetches Sony's PS Vita **3.74** update and prepares it on the device.
3. If the download doesn't work, select an official PUP you already have, or a **prepared** compatible firmware ZIP. A linked emulator root can also supply the supported firmware files when they're present and readable.
4. Wait until firmware is ready. Vita Native reuses the prepared firmware for later builds.

If an older build asks only for a prepared ZIP, check the installed version before looking for a PC workaround. You can complete firmware setup on the device. Use [official PlayStation firmware](https://www.playstation.com/en-ca/support/hardware/psvita/system-software/) rather than an unknown repackaged bundle.

## 5. Build one game first

Open a supported title and follow [First Build](first-build.md). Seeing a game in the library doesn't mean its native build will work. If setup stops, look up the exact message in [Troubleshooting](troubleshooting.md).

### Android won't let me pick that folder

Choose a specific subfolder that Android's picker allows, not the top of a drive or an app-private directory it blocks. A source folder is for reading your game files; **Vita Native storage** is where Vita Native keeps its own game data. If you chose the wrong folder, use the app's folder settings to replace or remove the link without deleting the underlying files.
