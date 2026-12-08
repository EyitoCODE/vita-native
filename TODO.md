# Vita Native — TODO & Handoff Notes

## Completed (2026-12-08)
- [x] **Main Settings → Folders**: Added `DLC folder` (`LibraryFiles.Kind.DLC`) directly under `Game folder` in `LibraryFiles.java` and `LibrarySettings.java`.
- [x] **On-device Build UI & Warnings**: Updated `AndroidBuildActivity.java` with Vita Native styling, numbered steps (Game ZIP, Firmware ZIP, Build), pre-build storage (`>= 2.0 GB`) and battery (`< 20%` unplugged) checks/warnings, confirmation dialog, `ProgressBar`, keep-screen-on, **Cancel build** button, and **View build log** dialog.
- [x] **Title-agnostic On-Device Builder**: Generalized `generate_guest.sh`, `compile_guest.sh`, `package_android_builder.py`, `HostedBuild.java`, `AndroidBuildService.java`, and `LibraryActivity.java` (`hostedSetup` / `hostedBuildFor`) so hosted builds are not hardcoded to `PCSE00240`.
- [x] **Gravity Rush Registration**: Added `PCSF00024` and `PCSA00011` (`Gravity Rush`, `1.00`) to `Game.SUPPORTED` in `Game.java`.

## Next Up (Continue on Windows PC)

### 1. Vita3K-style Official Sony Firmware Prompt & Download Link
- [x] **Build → Firmware ZIP → Download official firmware** opens Sony's official PS Vita system software page using the device locale and Vita3K's URL pattern:
  - `https://www.playstation.com/<locale>/support/hardware/psvita/system-software/` (e.g. `https://www.playstation.com/en-us/support/hardware/psvita/system-software/`).
- [ ] (Optional) Support selecting `PSVUPDAT.PUP` / `PSP2UPDAT.PUP` directly in `AndroidBuildActivity` and extracting/decrypting `libc.suprx.elf`, `libfios2.suprx.elf`, `libgxm_es4.suprx.elf`, and `libgpu_es4.suprx.elf` on-device so users don't have to pre-build `firmware.zip` on a PC.

### 2. Test On-Device Gravity Rush (`PCSF00024`) Build on RP6
- The local nativ-SP checkout has a `PCSF00024` pack. The Android packaging script still stages the Muramasa runtime and metadata, so a Gravity Rush-specific package and a matching dump are needed for the device test.
- [ ] Generate `firmware.zip` from Sony's `PSVUPDAT.PUP` (3.74) using `nativ-SP`:
  ```sh
  python3 pipeline/vitarecomp.py firmware /path/to/PSVUPDAT.PUP
  ```
  and zip `libc.suprx.elf`, `libfios2.suprx.elf`, `libgxm_es4.suprx.elf`, `libgpu_es4.suprx.elf` at the ZIP root.
- [ ] Test **Build on this device** for Gravity Rush (`PCSF00024`) on the Retroid Pocket 6 and inspect `build.log` if anything fails.
- [ ] Ensure `SetupActivity` / `NativActivity` sets `VITANATIVE_GAME_MODULE` to `libvitanative_<titleid>.so` when launching a non-Muramasa hosted title (currently `guest_loader.c` defaults to `libvitanative_muramasa.so` if `VITANATIVE_GAME_MODULE` is unset).

### 3. Wire `DLC folder` & Support Uncompressed Vita3K Folders (`app/` & `addcont/`)
- [ ] Scan registered `LibraryFiles.Kind.DLC` folders so matching add-on ZIPs/folders appear directly in **Game settings → DLC** without needing to browse manually each time.
- [ ] Support using regular/uncompressed folders directly—such as Vita3K's `ux0/app/<TITLE_ID>` and `ux0/addcont/<TITLE_ID>` folders—in both the game/DLC scanners and `AndroidBuildActivity` / `VitaAddons`, so users don't have to zip an extracted folder or `.pkg` they already have set up in Vita3K.

### 4. Show Storage Space for the Selected Build Folder's Drive
- [ ] In `AndroidBuildActivity.java` (and `LibrarySettings.java` / `LibraryActivity.java` space displays), read free storage for the drive/volume of the user's selected **Build folder** (e.g., SD card via `StatFs` / `StorageManager` / SAF tree URI) rather than always showing internal storage (`getFilesDir().getUsableSpace()`).

### 5. Generalize Remaining `PCSE00240` / Muramasa Hardcodes for Multi-Game Support
- [ ] **`VitaDump.java`**: Update the hardcoded `"Muramasa Rebirth US 1.00"` error message and support validating dumps for any title in `Game.SUPPORTED` (not only `PCSE00240` / `data.txt`).
- [ ] **`VitaAddons.java` & `LibraryActivity.java`**: Parameterize `VitaAddons` by `build.titleId` / `build.gameName` instead of `HostedBuild.TITLE` (`PCSE00240`) and `"Muramasa Rebirth US"`.
- [ ] **`HostedSaves.java` & `LibraryPlaytime.java`**: Generalize legacy save import checks (`title.equals("PCSE00240")`) and per-title playtime tracking (`LibraryPlaytime.java` currently maps `getPackageName()` to `PCSE00240`).
- [ ] **`build_debug.py` & `host_muramasa.py`**: Add a direct `--builder` mode so `build_debug.py` can assemble the on-device builder APK from `nativ-SP` + `SDL3` + `split` + `builder` without needing a pre-exported `--muramasa` APK, and generalize the `SetupActivity` / `NativActivity` manifest labels.

### 6. Build Queue & Log Sharing (Peanuts Native Parity)
- [ ] Add a **Share / Export build log** action in `AndroidBuildActivity.java` alongside **View build log** so failed on-device builds are easy to inspect on PC.
- [ ] Support a multi-game **build queue** and optional charging/battery threshold toggle in **Settings → Library → Builds**.

### 7. Windows PC Keystore Note
- [ ] Use the Mac's `build/debug.keystore` (gitignored) for an in-place update. The RP6's installed signing certificate differs from the Windows debug certificate. Use a separate test package when building with the Windows key so the existing install and saves stay intact.
