# Vita Native TODO

## Android build and library

- [x] Offer Sony's official firmware download from the build screen.
- [x] Prepare a four-module firmware ZIP from the full official 3.74 update. Keep the firmware and generated ZIP in the local build workspace.
- [x] Support the full official 3.74 PUP in developer APKs with the firmware extraction toolkit. Retain the decrypted firmware ZIP option.
- [x] Accept a decrypted game folder, including Vita3K's `app/<TITLE_ID>` layout. Discover matching DLC ZIPs and extracted folders from the registered DLC folder.
- [x] Report free space on the selected build folder's volume and show internal compilation space separately.
- [x] Scope DLC, save import, hosted playtime, and native module selection to each title. Package a title profile and split runtime directly with `build_debug.py --builder`.
- [x] Export build logs. Queue builds by title and apply charger and overnight preferences in the background service.
- [x] Provide a separate Android package ID for test installs and a signing key option for in-place updates.
- [x] Generate experimental build profiles from registered Vita3K game folders. Accept matching local licenses for encrypted executables.
- [x] Provide compatibility report drafts and a maintainer-reviewed Fully playable filter.
- [x] Guide first-time setup through a shared Vita3K or Vita3K Plus storage folder, with individual folder setup and controls to edit or restart the guide. Verified game discovery and a byte-for-byte Muramasa save import from the linked SD card in an isolated RP6 install.
- [x] Import title-folder save ZIPs and seed saves from a linked Vita3K folder during setup. Verified the Super Meat Boy ZIP and its backup on the RP6. Setup copied 12 saves, including an unbuilt title, and preserved three existing saves.
- [x] Show eight numbered build stages, elapsed time, copied bytes, compiled files, and the active build log. Use a RAM-aware compiler queue and an indexed dispatcher for large games. Verified Super Meat Boy (PCSE00769) built all 30 native files with up to eight RP6 workers and installed its experimental guest module.

## Compatibility and device testing

- [x] Build and launch Muramasa Rebirth US 1.00 (`PCSE00240`) on the RP6 from an extracted game folder and Sony's official 3.74 update. Verify Back opens the hosted sidebar.
- [x] Verify the RP6 shows the selected build folder's free space and that a queued build can wait for the overnight window and be cancelled.
- [x] Verify that hosted playtime is recorded per title and that a matching extracted DLC folder can be discovered and installed on the RP6.
- [x] Import a real Muramasa DLC folder and verify a copied Vita3K save imports intact on the RP6.
- [ ] Validate Gravity Rush (`PCSA00011` and `PCSF00024`) through gameplay on the RP6. The US copy is available in the registered Vita3K folder.
- [x] Reload the US Gravity Rush Episode 1 checkpoint on the RP6 and verify that opening dialogue and the 3D scene render with the Qualcomm system driver at 30 fps.
- [x] Compare the reference port's duplicate-viewport fix with Project Nativ. The existing sample-space mapping passes the 360×204 viewport to 720×408 attachment case. The checked RP6 captures include ordinary passes and downscaled 4× passes. [Reference port rendering notes](https://github.com/notquite28/gravity-rush-recomp/blob/588c01e/PROGRESS.md#what-changed)
- [ ] Capture the reported graphical artifact at the affected scene. Compare the system driver and Turnip at the same render scale and frame rate.
- [x] Compare the Episode 1 right-stick tutorial on the RP6 at 1× and the game's stock 30 fps. Verified both the Qualcomm system driver and Mesa Turnip 27.0.0-R2 in the runtime logs. Neither screenshot showed a duplicate viewport or a transient green artifact. The reported artifact still needs an affected frame.
- [x] Check live Episode 1 at 1× on the RP6. Verified the Qualcomm driver, gravity-shift input, Xbox controller events, autosave loading, stereo output, and sidebar pause/resume.
- [x] Bound Android raw frame capture after the Episode 1 low-memory kill. Verified completed single-frame captures at startup and in Episode 1 on the RP6 with the same game process still running. A native fixture verified that memory and GPU synchronization limits discard the temporary file and allow a subsequent capture.
- [ ] Check Episode 1 frame pacing under matched workloads. The game clock stayed near 30 fps. One Android presentation sample had intervals up to about 67 ms.
- [x] Queue Rayman Legends while Gravity Rush is compiling on the RP6 and cancel the queued job independently.
- [ ] Build and play through a Rayman Legends test with its experimental profile. The RP6 generated the profile and source, compiled the dispatcher and eight game parts, and was cancelled before it installed a module.
- [ ] Compare saves, input, graphics, and audio for matching game regions and versions with the reference PS Vita.
- [ ] Use the original Mac signing key for an in-place RP6 update. The installed build and the Windows debug APK use different signing certificates.

## Future updates

- [ ] Add a trophy viewer to profiles and let players compare trophies with other profiles. Long-term feature.
