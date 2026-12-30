# Vita Native development and release plan

> These development notes describe an earlier interface. For the v0.15.29 preview, see the [player guides](guides/README.md).

## Phase 1 implementation awaiting release testing

These changes are in source. The builder, Android runtime and frame generation library must be repackaged together. Existing guest modules keep their old generated code until rebuilt.

| Area | Scope and limits |
| --- | --- |
| Profile-guided optimization | Select Collect, rebuild, play representative scenes, then select Optimize and rebuild. A local 512 KiB table counts function entries. Clang gets hot-function hints and LLD orders sections by frequency. This does not collect branch probabilities. Counts are shared by title across variants. Clear the title cache before retraining after an executable change. |
| ARM64 registers | Straight-line integer assignments can use up to eight locals. The pass stops at branch targets, memory accesses, hooks and calls. Short multiple-register transfers stage values in locals. Clang makes the final physical register assignments. |
| Native libraries | Disjoint memory copies use memcpy, overlapping copies retain memmove and both retain write tracking. Additional float math handlers use native libm when named imports resolve. |
| Snapdragon scheduling | Optional affinity for guest threads starting above normal priority on Qualcomm devices. Requires readable CPU capacities and at least two fast cores in the allowed set. Leave off for system scheduling. |
| GPU readback | Two disjoint downloaded row ranges can be reused while the render target generation is unchanged. Other reads still synchronize. |
| Asynchronous decoding | Large square swizzled RGBA8 uploads split across a helper and the caller. Only the caller reads guest memory. Upload waits for both halves. |
| Texture preconversion | Balanced and Maximum scan standalone GXT v3 files for square power-of-two swizzled RGBA8 base levels from 64 to 1024 pixels. Input bytes must match before reuse. Packed assets and other formats use runtime decoding. |
| ZeroFG scale | 100%, 75% or 50% per dimension for interpolated images. Lower settings add a full-resolution real-frame buffer and an extra GPU transfer. |
| Dynamic resolution | Off by default. Start above 1× and select 30 or 60 FPS. Uses real present intervals, integer scale steps and a five-second cooldown. Manual changes take priority. A game capped below the target can stay at 1×. |
| Vulkan cache | Driver binaries are keyed by title, OS fingerprint and driver identity across app upgrades. Recipe directories retain their version keys. Requires the patched SDL backend. |

### Pending checks on the final release candidate

- Compare stock and patched modules with standard compilation, ThinLTO and both profile modes. Include a missing profile, low storage and trace builds.
- Compare decoded pixels against the reference path and exercise cache misses, concurrent uploads, scene changes and alternating readbacks.
- On the RP6, compare Muramasa frame times and 1% lows with system scheduling and the Snapdragon option. Track sustained clocks, memory, temperature and input latency.
- Compare ZeroFG scales at 2× through 4×, including bypass, resume, HUD detail and rotation. Check real frame resolution separately from generated output.
- Exercise 30 and 60 FPS scaling, manual overrides, restart, driver swaps, cold and warm pipeline caches and cache clearing. Repeat affected checks after any release candidate change.

This plan comes from a static review of the Android app, builder, native graphics integration, tests and release roadmap. Potential bottlenecks need measurement. An unchecked item represents proposed work or pending verification.

Related reading includes [native recompilation](native-recompilation.md) and [shader caching](shader-caching.md).

## Changes awaiting release-candidate verification

- **Frame generation:** Hosted ZeroFG and Lossless Scaling offer Performance and Quality with a 2×, 3× or 4× target. Adaptive pacing is the default. It adjusts output slots for panel capacity and bypasses interpolation near the panel limit or under sustained pressure. It waits for headroom before retrying, reseeds both input slots and suppresses the first interpolated result. Display changes update the timing target. CSV samples identify requested settings, active slots and bypass intervals.
- **GPU transfers:** Partial readbacks can reuse overlapping rows from the same generation. Padded views skip unchanged prefixes. Upload fences are collected periodically while overlap checks remain in place for every allocation.
- **Performance profiles:** Battery saver, Balanced and Performance apply a group of graphics options. All three start with frame generation off. Individual changes can produce a Custom configuration.
- **Graphics settings transfer:** The game overview imports and exports title-specific JSON. Driver paths, profiles, saves, game contents and license information are excluded. The user confirms imports before preferences change.
- **Launch shortcuts:** Installed games offer Android shortcut pinning and a copyable explicit Android intent. Launcher support varies. Integration with individual frontends remains unverified.
- **Storage breakdown:** The Storage tab and hosted game overview can measure game data, installed modules, DLC, saves, backups and shader caches. The library-wide view includes the shared compiler cache. Sizes are logical bytes and exclude standalone installations and exported copies.

## Priority 1 — Performance and stability

1. Investigate remaining Muramasa hitches, GPU synchronization and frame-time spikes.
2. Review ZeroFG Vulkan capabilities, image ownership, barriers and cleanup.
3. Bound frame queues to prevent input latency from accumulating.
4. Improve shader and pipeline caching to reduce first-use stalls.
5. Reduce unnecessary GPU readbacks and texture uploads across more formats.
6. Reduce blocking CPU and GPU waits where dependencies allow.
7. Investigate memory growth across repeated launches and exits.
8. Improve pacing for 30, 60, 90 and 120 Hz displays.
9. Detect sustained slowdowns from frame generation and offer automatic fallback.
10. Recover gracefully from Vulkan device loss and renderer initialization failures.

## Priority 2 — Graphics and frame generation

11. Compare ZeroFG quality and performance options on the final candidate.
12. Check 2×, 3× and 4× generation for both engines, including memory pressure and display changes.
13. Evaluate independent ZeroFG resolution scaling and compare LSFG motion resolution overrides.
14. Adapt frame generation to available GPU time.
15. Improve interpolation around menus, subtitles and HUD elements.
16. Expose artifact reduction settings.
17. Add per-game shader and pipeline cache management.
18. Create graphics driver compatibility profiles.
19. Improve fallback when a custom driver fails.
20. Review existing asynchronous shader compilation and expand coverage safely.

## Priority 3 — Performance overlay

### Hosted overlay controls

Under **Graphics → Performance**, select **Full** to see the vertical panel. **Basic** shows the FPS pair and frame-time bars. Size, corner and background opacity can be set globally or per game. New source changes await release-candidate testing.

The FPS arrow compares game flips with frames posted by the interpolator. With generation off both sides show game FPS. Posted frames can differ from physical panel refreshes. The bars show up to 49 recent game frame intervals. The 1% low uses the slowest 1% of up to 4,096 sampled intervals and needs at least 100 samples.

CPU clock shows the highest readable cluster frequency as a percentage of its maximum. GPU load and frequency depend on device permissions. GPU execution time is unavailable. Temp is battery temperature. Power estimates signed battery flow from voltage and current. Game memory is process PSS and RAM is system usage. The footer identifies the selected driver. A dash indicates missing data.

Use **Export performance CSV** from the game sidebar to save up to 1,800 recent samples collected while the overlay was visible. The file includes game, generated and posted rates, frame time, lows, hitch count and selected engine. The hitch counter counts intervals from 50 through 500 ms, excluding longer pauses.

The existing HUD samples game timing, generated and posted frames, CPU usage, memory and battery temperature. It currently refreshes once per second.

- [ ] Distinguish game FPS, generated frames per second, posted FPS and verified display timing where available.
- [ ] Show the active engine, multiplier, graphics driver and rendering resolution.
- [ ] Add a scrolling frame-time graph, hitch counter, 1% lows and 0.1% lows over a sufficiently long sample window.
- [ ] Show CPU and GPU utilization and clocks where accessible.
- [ ] Show RAM, estimated GPU memory, battery power and thermal throttling where supported.
- [ ] Offer minimal, standard and detailed presets, adjustable position, size and transparency.
- [ ] Export performance recordings.
- [ ] Add a lightweight native call for the latest flip timestamp and sequence. Frame submission currently copies the entire 128-entry timing history.
- [ ] Sample expensive resource counters off the UI thread.

## Priority 4 — Codebase improvements

| Component | Proposed work |
|---|---|
| `LibraryActivity.java` | Split the roughly 141 KB activity into library, settings, navigation and launch components. |
| `LibraryFiles.java` | Separate archive handling, file operations and game discovery. |
| `AndroidBuildService.java` | Improve cancellation, cleanup, interrupted builds and progress reporting. |
| `AndroidBuildActivity.java` | Separate the builder UI from build state. |
| `FrameGeneration.java` | Reduce locking, allocations and queue pressure. |
| `GameHud.java` | Move expensive sampling off the UI thread. |
| `GpuDrivers.java` | Improve metadata, validation and compatibility handling. |
| `HostedSaves.java` | Strengthen backup integrity and interrupted restore recovery. |
| `VitaNativeStorage.java` | Improve SD card reconnection and permission recovery. |
| `GameUpdate.java` | Strengthen recovery from interrupted game updates. |
| `AppUpdates.java` | Review interrupted downloads and cached update recovery. |
| `split_android_runtime.py` and `zero_surface.py` | Reduce sensitivity to exact upstream source strings. |
| `build_lsfg.sh` | Enforce dependency revisions and reproducible builds. |

- [ ] Centralize background jobs and prevent duplicate operations.
- [ ] Reduce filesystem scans and cache metadata and cover artwork.
- [ ] Improve low-memory handling and structured error reporting.
- [ ] Consolidate duplicated file and archive operations.
- [ ] Include all new sources in Git, especially the previously untracked ZeroFG integration.
- [ ] Reproduce the release build without local-only scripts.
- [ ] Align contributor documentation with final-candidate-only testing.

## Priority 5 — Features for a following release

21. Battery saver, balanced, performance and custom profiles.
22. Per-game configuration import and export.
23. Recommended settings by title.
24. ES-DE integration.
25. Daijishō and Beacon integration.
26. Android home-screen shortcuts.
27. Sequential background build queue.
28. Game compatibility database with known issues and recommended settings.
29. Automatic artwork and metadata management.
30. Storage dashboard for builds, saves, caches, DLC and reclaimable space.
31. Local game update discovery.
32. Per-game controller mapping.
33. Configurable rear touchpad mapping.
34. Gyroscope configuration and calibration.
35. Screenshot and gameplay recording shortcuts.

## Priority 6 — Game compatibility

| Game | Investigation |
|---|---|
| Muramasa Rebirth | Hitching, texture uploads and interpolation |
| WipEout 2048 | Timing and speed on PCSD00005 version 1.00 |
| Ridge Racer | Independent performance and compatibility investigation |
| FIFA 15 | Identify the missing commentary codec and audio path |
| Gravity Rush | Review 60 FPS support and graphics compatibility |
| Other titles and regions | Identify shared runtime failures across engines |

## Final release candidate checklist

**Wait for explicit authorization.** Run feature tests together on the final candidate immediately before pushing a GitHub release. Repeat affected checks if the candidate changes. Earlier results cannot establish release readiness.

Use the Android 13 Retroid Pocket 6 as the primary device. Keep Android 11, Android 12 and Mali GPU support marked unverified until covered on compatible hardware. Back up saves before update or recovery scenarios.

### Installation and startup

- [ ] Clean installation and upgrade from the previous public version.
- [ ] Existing settings and games preserved.
- [ ] Offline startup, operation and reports.
- [ ] App update detection, verification and installation.
- [ ] Restart, backgrounding and sleep recovery.

### Storage and building

- [ ] Reuse an existing Vita Native folder and create a new one.
- [ ] Internal storage, external SD card, removal and reconnection.
- [ ] PKG selection, linked packages, metadata and installation.
- [ ] Correct, missing and incorrect licenses.
- [ ] Encrypted and decrypted folders, ZIP and folder imports.
- [ ] Cold and incremental builds, cancellation, insufficient space and interruption recovery.
- [ ] DLC imports with mixed outcomes and game update installation.

### Graphics comparisons

Use the same Muramasa scene, render settings and observation period. Record average FPS, frame times, 1% lows, hitch frequency, generated FPS, input latency, memory use and temperature.

| Driver | Generation off | ZeroFG 2× | Lossless Scaling 2× |
|---|---|---|---|
| System | Pending | Pending | Pending |
| T30 | Pending | Pending | Pending |
| Other identified SD card drivers | Pending | As applicable | As applicable |

- [ ] Compare rendering resolutions and extended thermal stability.
- [ ] Compare both quality modes and all multipliers with fixed and adaptive pacing. Inspect phase order, scene cuts, memory use, input latency and post counts.
- [ ] Compare standard and ThinLTO builds, including incremental rebuilds and a low-memory fallback. Check vector arithmetic, signed zero, NaNs, overlapping registers, watched writes and wrapping addresses.
- [ ] Check texture edges, artifacts, unsupported-device fallback and overlay overhead.

### Gameplay

- [ ] Physical controls, analog sticks, deadzones and triggers.
- [ ] Touchscreen, rear touchpad and controller reconnection.
- [ ] Audio synchronization and crackling.
- [ ] Game speed, timing patches, pause and resume.
- [ ] Repeated launches without restarting Vita Native.
- [ ] Overlay accuracy and impact on frame times.

### Data integrity

- [ ] Save creation, loading, rotating backups, export and restoration.
- [ ] Profile isolation, legacy trophies, missing definitions and unlock persistence.
- [ ] Updates preserve saves and DLC, including after interrupted swaps.
- [ ] Reject mismatched updates and obsolete archives.
- [ ] Build archive import, export and storage migration without data loss.
- [ ] Storage reconnection and competing sessions during updates.

### Release preparation

- [ ] Prepare missing regression coverage and run all host-side tests on the final candidate.
- [ ] Verify production APK signature, version, dependencies, notices and attribution.
- [ ] Review tracked sources, packaging and temporary debugging instrumentation.
- [ ] Review documentation and known limitations.
- [ ] Generate release checksums and changelog.
- [ ] Repeat affected checks if the candidate changes.

## Recommended sequence

Address performance bottlenecks, stabilize both frame generation engines, improve the overlay, resolve storage and compatibility issues, then prepare one release candidate. Wait for testing authorization before the RP6 release pass. Defer large refactors and convenience features unless they address a release blocker.

## Longer-term research

- Vita-focused Turnip driver and game-specific driver configurations.
- Save states and local ad-hoc multiplayer.
- Advanced shader caching and dynamic resolution scaling.
- Additional graphics backends and wider Android hardware coverage.
- Community optimization profiles and automated compatibility reporting.
