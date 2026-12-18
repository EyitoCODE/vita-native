# Frequently asked questions

**Public v0.12.0 unless a question explicitly says preview.**

## Do I need a PC?

Not for ordinary v0.12.0 firmware setup or on-device builds with the official builder APK. Download the signed APK, prepare firmware under **Firmware setup**, and provide your own compatible game files. A PC only comes into play for separate tasks such as building the app itself from source or some ways of preparing your own game input. See [first-time setup](setup-and-firmware.md), the [release notes](https://github.com/EyitoCODE/vita-native/releases/tag/v0.12.0), and the [original PC requirement answer](https://github.com/EyitoCODE/vita-native/issues/6).

## Is Vita Native another Vita3K?

No. Vita Native can build or launch supported native Android ports. Vita3K is an emulator. Vita Native can read from a linked Vita3K or Vita3K Plus folder, but it doesn't simply launch every title installed there. A source folder is read-only to Vita Native and is not a replacement for the correct executable format or a working build.

## Does it work on Mali, Adreno, or any ARM64 device?

The public APK targets ARM64 Android 13 or later. That is an install requirement, not a promise that every GPU, driver, game, edition, or update works. Use the system driver for the first test. Report your actual device, GPU or chipset, and Android version when asking about a problem. Don't install an unrelated custom driver just because it has helped a different device.

## Can I keep everything on an SD card?

No. Direct SD playback is for compatible extracted game assets and DLC with the relevant storage access. Compiled code, active saves, prepared firmware, and compiler work still need private internal storage. See [storage and SD cards](storage.md).

## Will linking Vita3K erase or sync my saves?

Linking doesn't erase the emulator's files. Vita Native can copy supported saves into its own profile, but don't assume every save, emulator snapshot, or later change is synchronized. Use [Back up, import, and transfer saves](saves-and-storage.md) before changing app versions or devices.

## Does the FPS counter speed up the game?

No. The FPS overlay reports a measurement. It is not a frame-rate patch. Game timing and available FPS options depend on the exact build; a faster screen refresh doesn't by itself unlock a higher game FPS. If a build offers frame generation, generated display frames aren't the same as frames produced by the game.

## Why don't I see Build All or the new Save button?

The illustrated **v0.15 preview** guides document a different interface. They don't mean the feature is already in the current public APK. Open [the appropriate guide index](README.md) for your version.
