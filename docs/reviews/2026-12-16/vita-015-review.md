# Vita Native · develop/v0.15.0

> Historical snapshot. See the [December 17 recovery follow-up](../2026-12-17-recovery-followup.md) for which findings have been addressed and what still needs verification.

[Reviewed commit 8b44967](https://github.com/EyitoCODE/vita-native/tree/8b4496703603c7ae9796827a8004be7cf0586dcb) · 16 December 2026

**Recommendation — resolve save round trips, patch recovery and release coverage before adding more runtime options.** The worst failure is a restore silently skipping the safety copy. The highest-value performance experiment is avoiding repeated library artwork work. Neither requires changing ARM64 semantics.

## Scope and architecture

The inventory covers all 252 tracked paths, including 33 test files. The source scan covers Java, Python, shell, C, headers and patch files. I manually traced selected paths across the Android app, on-device builder, generated runtime glue and release tooling. This is a static review with selective deep dives. It does not certify every line, generated upstream source, device behavior, compatibility or speed. No builds, tests, ADB, game launches or release operations. The inventory's literal counts are navigation aids and include comments and templates.

| Area | What to preserve | Where to concentrate review |
|---|---|---|
| Library | Background catalog discovery, focus restoration, per-game choices | Scan invalidation, lifecycle and repeat bitmap work |
| Builds | One active worker, pause checkpoints, generation and object caches | Recovery after interruption, memory budget and cache provenance |
| Saves and updates | Session locks, staged replacement, CRC checks, recovery folders | Same limits before and after conversion, explicit commit outcomes |
| Patches | Separate process, single-use handoff, exact selection and artifact checks | Cancellation and repair without weakening verification |
| Graphics | Portable shader validation, runtime fallback, separate guest and output counters | Missing samples, driver-specific measurements and frame pacing |
| Release | Metadata checks, APK verification, synthetic fixtures | Suite discovery, generated manifest and upstream drift |

## Findings in priority order

### 1 · High impact, uncommon edge case — restore can skip its safety copy
[HostedSaves L247](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/app/src/main/java/dev/vitanative/library/HostedSaves.java#L247) · [HostedSaves L316](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/app/src/main/java/dev/vitanative/library/HostedSaves.java#L316)

An incomplete save-tree scan could be mistaken for an empty save, allowing replacement to proceed without a safety copy. Automatic backup could also treat the incomplete scan as an empty result.

Check overflow before classifying emptiness. Represent absent, empty, backed up and failed distinctly. Abort replacement on incomplete traversal. Require unchanged original bytes and a visible error when a save tree exceeds the scan limit.

### 2 · High — an accepted import can become impossible to back up
[HostedSaves L331](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/app/src/main/java/dev/vitanative/library/HostedSaves.java#L331) · [HostedSaves L368](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/app/src/main/java/dev/vitanative/library/HostedSaves.java#L368) · [HostedSaves L252](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/app/src/main/java/dev/vitanative/library/HostedSaves.java#L252)

ZIP entry count and filesystem descendant count differ because extraction may create implicit parent directories. An import that exceeds the filesystem tree limit can break later backup or guarded replacement.

Apply a single tree validator to the final staged directory after any slot conversion and before install. Account for implicit parents too. Keep byte limits independent. Verify accepted imports can immediately export and restore. Test both sides of the filesystem tree limit.

### 3 · High release risk — four Java suites fall outside the runner
[release_checks.py L23](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/tools/release_checks.py#L23) · [release_checks.py L193](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/tools/release_checks.py#L193) · [release_checks.py L232](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/tools/release_checks.py#L232)

AchievementChimePcmTest, CpuTemperatureTest, PatchPlansTest and Vita3kTrophyImportTest have main methods but are absent from TESTS. The runner compiles the listed suites and executes HOST_TESTS separately from the Android update suite. Python discovery does not cover those Java entry points.

Classify each suite as host, device or fixture-dependent. Preserve assertions with -ea. Fail release preflight for unclassified files, duplicate names or missing results. Report skips separately. Expect 24 Java suites accounted for at this revision, plus nine Python test files. Confirm the nested restart case in PatchPlansTest can find the same classpath.

### 4 · Medium — patch verification can strand the user
[PatchPlayActivity L47](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/app/src/main/java/dev/vitanative/library/PatchPlayActivity.java#L47) · [PatchPlayActivity L69](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/app/src/main/java/dev/vitanative/library/PatchPlayActivity.java#L69) · [PatchPlayActivity L103](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/app/src/main/java/dev/vitanative/library/PatchPlayActivity.java#L103)

Backgrounding during verification sets stopped permanently and interrupts the worker. Cancellation only restores interrupt status. Late dispatch closes the route and returns. No resume path restarts verification or finishes the screen. Returning to the same instance can leave the preparation message indefinitely.

On cancellation finish the dispatcher and return to the selection screen, or offer explicit retry with a new worker generation. Never reuse a ticket. Verify Home and return during hashing, after preparation, and immediately after dispatch. Require one route owner and immediate reacquisition after cancellation.

### 5 · Medium — a damaged pack can block its own removal
[PatchPlanStore L34](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/app/src/main/java/dev/vitanative/library/PatchPlanStore.java#L34) · [PatchPlanStore L93](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/app/src/main/java/dev/vitanative/library/PatchPlanStore.java#L93) · [LibraryActivity L1507](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/app/src/main/java/dev/vitanative/library/LibraryActivity.java#L1507)

load validates every pack and selection before the dialog opens. remove starts by calling load. A truncated pack, changed digest or stale selected key can block both operations. Keep launch strict. Add a separate repair view listing local file IDs and validation errors. Quarantine the chosen file, retain the original selection for recovery, and revalidate remaining selections. Never auto-launch a reduced mix. Verify a healthy sibling survives repair and another profile is untouched.

### 6 · Medium — a bad object cache entry can cause recurring build failures
[compile_guest.py L526](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/app/src/main/assets/build/compile_guest.py#L526) · [compile_guest.py L680](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/app/src/main/assets/build/compile_guest.py#L680) · [AndroidBuildService L1014](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/app/src/main/java/dev/vitanative/library/AndroidBuildService.java#L1014)

The key hashes inputs. A nonempty existing object counts as a hit if it can be linked or copied. Touching its timestamp keeps it recent. The linker has no local cold retry here. Atomic publication protects partial writes but cannot detect subsequent corruption.

Record output size and digest at publication, or validate suspect objects after a link failure. Retry once without hits only when evidence implicates cached inputs. Preserve the first diagnostic and exclude cancellation, low memory and disk exhaustion. Verify truncation, wrong nonempty bytes, warm success and genuine compiler errors.

### 7 · Medium — performance exports hide severe stalls
[GameHud L174](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/app/src/main/java/dev/vitanative/library/GameHud.java#L174) · [GameHud L209](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/app/src/main/java/dev/vitanative/library/GameHud.java#L209) · [frame_stats.h L19](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/tools/android/frame_stats.h#L19)

A 600 ms interval is discarded before incrementing hitches_50ms. Native trace counts it if enabled. Exactly 50 ms counts in Java but misses the native strict comparison. A delayed poll can also lose intervals beyond the 128-slot ring. Percentile lows export zero when under-sampled, even though the UI can show an unavailable value.

Separate active stalls from lifecycle gaps, standardize thresholds, count overwritten intervals, and export blank lows until sample counts qualify. Include elapsed time relative to session start and a schema version. Verify 49, 50, 501 and 1,000 ms intervals, suspension, and a ring overrun. Keep posted frames distinct from panel refreshes.

### 8 · Medium — queued builds are transient
[AndroidBuildService L226](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/app/src/main/java/dev/vitanative/library/AndroidBuildService.java#L226) · [AndroidBuildService L278](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/app/src/main/java/dev/vitanative/library/AndroidBuildService.java#L278) · [AndroidBuildService L390](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/app/src/main/java/dev/vitanative/library/AndroidBuildService.java#L390)

A charging or overnight job can wait on a 30-second callback. The queue is in memory and service starts return START_NOT_STICKY. Process loss can discard pending work. Document this immediately. Persist minimal job descriptors and show interrupted jobs on relaunch. Revalidate access, profile, free space, title identity and patch selection before resuming. Never persist raw licenses or blindly replay an update swap. Replace polling with a scheduled boundary and charging events where feasible.

### 9 · Medium — repeated library work scales with collection size
[LibraryActivity L298](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/app/src/main/java/dev/vitanative/library/LibraryActivity.java#L298) · [LibraryFiles L533](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/app/src/main/java/dev/vitanative/library/LibraryFiles.java#L533) · [LibraryFiles L593](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/app/src/main/java/dev/vitanative/library/LibraryFiles.java#L593)

Resume schedules a games-directory pass and the normal library path refreshes the catalog. Artwork reconciliation decodes images and hashes bitmap pixels before deciding whether to write. The cache saves writes without eliminating all reads and allocations. This is a cost hypothesis, not measured jank.

Index by root, document identity, source revision and cover override. Use bounded revalidation when providers omit reliable versions. Paint cached titles first, decode visible covers on demand, and retain focus by title ID. Compare cold and warm resume at 10, 100 and 500 entries with one removable root disconnected. Record provider calls, decoded pixels, Java heap, first usable grid and selected title.

### 10 · Medium — failed update checks consume a full day
[AppUpdates L35](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/app/src/main/java/dev/vitanative/library/AppUpdates.java#L35) · [AppUpdates L101](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/app/src/main/java/dev/vitanative/library/AppUpdates.java#L101)

last_check advances before reading the feed. An offline foreground check delays the next automatic attempt up to 24 hours. Manual checks remain available. Track last attempt and last success independently. Back off transient errors and honor opt-out, rate limits and clock rollback. Retain existing APK size, digest and package verification.

### 11 · Low — incomplete German coverage and inline English
[PatchPlayActivity L36](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/app/src/main/java/dev/vitanative/library/PatchPlayActivity.java#L36) · [LibraryActivity L1549](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/app/src/main/java/dev/vitanative/library/LibraryActivity.java#L1549)

The default strings file has 203 named entries and German has 198. Missing keys are build_pause, build_resume, build_pause_failed, build_cpu_temperature and build_cpu_unavailable. Also extract inline patch, status and error strings. Compare format argument types and plural forms during release review. Check controller focus and long translations on small screens.

### 12 · Release housekeeping — version and workflow drift
[build.gradle L12](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/app/build.gradle#L12) · [patch-catalog.yml L3](https://github.com/EyitoCODE/vita-native/blob/8b4496703603c7ae9796827a8004be7cf0586dcb/.github/workflows/patch-catalog.yml#L3)

Gradle and the source manifest still say 0.14.0 / 24. This can be deliberate during development. Resolve the final version from one source and verify the packaged APK against every upgrade baseline. The patch workflow filters PRs by a limited set of files and includes a push trigger specific to this branch. Java patch changes and hosted activity generation alone can miss PR validation. Separate static catalog checks from feature execution to respect the release-only test policy. Keep feature checks together on the final candidate.

## Engineering backlog

Each row is a proposed change or extension, not a claim that the whole capability is absent. Start with measurements and preserve defaults until the candidate demonstrates a benefit.

| Priority | Area | Concrete next changes | Acceptance signal |
|---|---|---|---|
| P1 | Saves | Show last successful backup, pending reason and destination. Preview restore differences. [Manual backup exports use readback verification before transfer](../2026-12-17-verified-save-export-followup.md). | Backup can be restored to a disposable profile with identical file hashes. |
| P1 | Storage | [Storage estimates and recovery space](../2026-12-17-build-storage-followup.md) distinguish known overlapping temporary bytes, retained old files, and unknown final sizes. [Exact folder relink](../2026-12-17-folder-relink-followup.md) preserves order. | No silent switch to an empty root or duplicate install. |
| P1 | Updates | Show installed and candidate version, rebuild reason, recovery state and rollback availability. | A restart at every swap boundary converges to one usable version. |
| P1 | Patch UX | Show exact revision, conflicts, changed selection and why a build is stale. Offer stock launch explicitly. | A stale mix cannot be mistaken for the selected build. |
| P1 | Build diagnostics | Stage durations, [aggregate cache miss reasons](../2026-12-17-compiler-cache-counts-followup.md) and anonymized error codes are available when measured. The [timing report can include aggregate memory from existing opt-in QA sampling](../2026-12-17-compiler-memory-followup.md). | A report explains slow generation versus compilation versus linking without source paths. |
| P1 | Settings | Show effective value and source for each override. Preview reset changes, allow undo, and [compare common profile defaults](../2026-12-17-profile-comparison-followup.md) without switching profiles. | Changing a global option leaves explicit overrides intact. |
| P1 | Runtime templates | Give each rewrite a named anchor, expected match count and pinned upstream revision. Produce a generated diff summary. | An upstream edit fails packaging at the responsible transformation. |
| P1 | Runtime integration | Compare generated activities, processes, services, permissions and intent extras against an explicit contract. | Dispatcher and patched game share the private process and stock remains separate. |
| P1 | App structure | [Library catalog selection has a tested independent helper](../2026-12-17-library-selection-followup.md). Keep navigation and lifecycle ownership in the activity for this release; defer a wider activity and service split. | One lifecycle owner per task and no lost focus or duplicate navigation. |
| P1 | Diagnostics | Replace silent fallback on important reads with typed unavailable, empty, stale and corrupt outcomes. Keep optional cache failures quiet. | Users can distinguish missing media from an empty library. |
| P2 | Compilation | Trace invalidation fan-out from shared headers. Evaluate per-unit dependency manifests and stable source partitioning. | One changed unit rebuilds only its dependency closure with equivalent output behavior. |
| P2 | Scheduling | The [queue explains charger and time-window waits](../2026-12-17-queue-start-window-followup.md). Worker cost calibration remains open. Automatic thermal throttling is not a current design goal. | Lower build median without higher peak memory or more terminations. |
| P2 | Caches | [Per-title Free Space previews](../2026-12-17-free-space-scope-followup.md) show eligible temporary and graphics files and the one supported title-owned generation cache. Compiler objects remain shared, not attributed to individual titles. | Clearing one cache never removes saves, DLC or active build inputs. |
| P2 | ARM64 | Add differential fixtures for flags, shifts, sign extension, NaNs, lane order, unaligned loads and indirect branches. Keep per-pass fallback. | Optimized and baseline guest state agree at selected boundaries. |
| P2 | Dispatch | Profile lookup misses, hot indirect targets, code size and instruction-cache pressure before expanding inline fast paths. | Guest CPU time improves without regressions in code size or correctness beyond agreed budgets. |
| P2 | Shaders | Report miss reasons for source, cube mask, register values and checksum. Rank warmup by measured first-use stalls. | Lower cold p99 without excessive startup or archive growth. |
| P2 | Vulkan | Key driver pipeline data by device, driver, UUID and runtime revision. Save atomically and retire stale data by budget. | Driver switching causes clean fallback and no stale pipeline reuse. |
| P2 | Textures | Track decoded bytes, padded allocations, copy volume and peak residency. Reuse bounded staging buffers. | Reduced transient allocation with correct edges, mip levels and colors. |
| P2 | Frame generation | Show why generation disengages. Offer per-title caps, low-latency preference and menu suppression. | Compare off, ZeroFG and LSFG at fixed refresh with real FPS, latency and thermals. |
| P2 | HUD | Add a frame-time plot with stall markers, sensor freshness and a recording mode independent of visible UI. | Overlay overhead is measured against recording-only and disabled. |
| P2 | Audio | Count underruns, buffer depth and clock drift. Offer conservative per-title latency adjustment and preview chime volume. | Long sessions preserve sync through pause and output changes. |
| P2 | Controllers | [Mapping conflict hints and capture previews](../2026-12-17-controller-mapping-followup.md) plus a read-only Android capability snapshot. Live calibration and reconnect verification remain open. | USB and Bluetooth reconnect preserve player slot and selected touch surface. |
| P2 | Trophies | Manual exact-set preview already shows new and existing unlocks. Setup reports latest checkpointed imports, totals and unresolved sets separately. See the [PC follow-up](../2026-12-17-trophy-reporting-followup.md). | Host coverage added; Android setup retry and no replay of notifications still need a device check for this change. |
| P2 | Library | The [library has a region filter and separate exact-edition labels](../2026-12-17-region-filter-followup.md). Other collections remain optional. | Grouping never merges saves or hides an installed revision. |
| P2 | Frontends | [Exact-title shortcut previews and failed-scan handling](../2026-12-17-frontend-preview-followup.md) are implemented and PC checked. | Cold and warm launches resolve the same profile and title once. |
| P2 | Accessibility | The [build screen separates stage announcements from progress details](../2026-12-17-build-accessibility-followup.md). The [library stacks and wraps at larger system text sizes](../2026-12-17-library-large-text-followup.md). Adjustable HUD scale and contrast, reduced motion, focus restoration and further custom-view labels remain open. | Setup, build, recovery and launch work without touch. |
| P2 | Compatibility | Attach game revision, runtime build, GPU driver and effective options to opt-in reports. The [community browser shows issue dates and cached report counts](../2026-12-17-community-report-dates-followup.md). Playtest dates and performance sample counts are not captured. | Reports from incompatible configurations remain distinguishable. |
| P2 | Distribution | Dependency inventory and artifact digests are covered separately. The [release handoff and recovery runbook](../../release-recovery.md) records pre-publication checks and save-preserving roll-forward procedures. | A clean environment can identify every packaged component and its revision. |
| P3 | Portability | Export a versioned settings-only profile with import preview. Exclude device paths, driver binaries and credentials. | Unsupported options fall back visibly on a second device. |
| P3 | Save sync | Begin with user-selected folder snapshots and conflict copies. Require a closed session and explicit conflict resolution. | Divergent saves survive without last-writer-wins loss. |
| P3 | Research | Scope save states around CPU, threads, GPU resources, audio and service handles. Investigate local multiplayer separately. | Demonstrate deterministic restore or two-peer timing on a narrow fixture before a public promise. |

## Suggested delivery order

1. **Data integrity** — unify save validation, handle incomplete traversal and add patch repair. Keep stock play available.
2. **Release confidence** — classify all suites, capture generated integration contracts and fix patch cancellation. Resolve version metadata at packaging.
3. **Observability** — correct stall accounting, label unavailable metrics, instrument scan work and record cache failure reasons.
4. **Performance** — choose the biggest measured cost per device. Change one variable at a time within the final candidate using controlled settings. Avoid universal driver recommendations from one device.
5. **Product breadth** — add profile transparency, controller diagnostics and recovery UX before experimental runtime features.

## Final-candidate verification plan

Run all affected feature checks together only immediately before an authorized release push. Repeat affected checks if the candidate changes. Record commit, APK digest, device, OS, driver, power mode, refresh rate, game revision, cache state and settings. Mark unsupported or unavailable configurations unverified.

- Exercise fresh install and upgrade, offline startup, lost storage grants, removable media reconnect, low space and interrupted swaps. Compare save and DLC manifests before and after.
- Cover queued and active cancellation, overnight windows, cold and incremental builds, damaged objects, pause during compile and service loss.
- Verify patch import, revision mismatch, conflicting selection, damaged pack repair, ticket expiry, backgrounding and independent stock launch.
- Cover two profiles, repeated trophy import, custom sound failure, disconnected controllers, touch surface switching, external launch and German navigation.
- For the same scene compare original rendering and each supported generation mode with fixed display settings. Capture guest p50/p95/p99 frame time, active stalls over 500 ms, posted and generated rates, input latency, thermal trend and power. Separate cold shader work from sustained play. Report sample counts and missing data.
- Keep Android 11, Android 12, Android 13 and GPU families separate. Do not extrapolate one device result. Publish only with explicit permission.
