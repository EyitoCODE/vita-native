# On-device build timing baseline

Use the separate v0.14 measurement build. Do not optimize until the baseline isolates a repeated hotspot. Do not use a personal profile or change its app state; wait for explicit device testing authorization. Use the same owned Muramasa region/version and input route in a disposable Tab S9 QA environment, no live saves, with firmware already prepared. Keep artifact, Android user/device/OS, storage, starting temperature/charging, worker limits, LTO, shader/pacing/variant and game settings constant. Let the device cool back to the same range.

1. Run three **true cold builds**, each starting with no Ready module, no pre-copied game and empty app object cache. Use independent disposable starting snapshots or an isolated instrumentation package; never wipe a user install just to collect data. Record success/failure and whether optional variants ran. Do not use a Play/Ready shortcut as a timed run.
2. In a separate experiment, preserve cache or existing game copy on an isolated QA starting state but make sure a true compile is required; label reuse clearly and do not fold those numbers into cold-build statistics.
3. Collect only the `VitaBuildTiming` log tag for the QA build attempt; a normal logcat filter is `VitaBuildTiming:I *:S`. Keep historical raw build logs private. One end-of-attempt line reports queue delay separately from active build time and names reached stages. Compiler lines appear in execution order (stock first, then completed optional variants). The outer stock compile/link interval includes compiler-setup overhead and failed ThinLTO work if retried; inner lines only represent successful compiler invocations. `link_workers=0` means no explicit ThinLTO backend worker count, not zero linker threads. Shaders, variants, and other clock buckets are separate; do not add nested compiler timings to the outer total. Firmware stage here means reading/verifying/extracting the prepared ZIP for the build, not downloading it.
4. Compare each phase using all three raw numeric rows, median and min/max. Queue time should not be counted in elapsed build time; named stages plus `other_ms` should equal `build_ms`. Compare cold versus reuse separately and include cache hits, compiled objects, peak workers, and measured link mode. If a run lacks a final line (for example, process kill), mark the run incomplete rather than assigning zero.

## Galaxy Tab S9 baseline, December 13, 2026

Galaxy Tab S9 SM-X710, Android 16, isolated debug app dev.vitanative.perfqa. The Android runtime and toolkit payloads matched the frozen v0.13.0 candidate; only the timing QA build was installed for these runs. Used the same local Muramasa Rebirth North America 1.00 (PCSE00240) game ZIP, prepared firmware ZIP, internal storage and default standard build mode for all runs. Each run started with empty timing-app build storage and no ready module. The tablet was USB powered, starting at 25.9–26.9 °C battery temperature and reporting thermal status 0 at start and subsequent sample. No gameplay was launched.

| Run | Total | Object compile | Guest generation | Link | Peak workers |
| --- | ---: | ---: | ---: | ---: | ---: |
| 1 | 308.665 s | 232.431 s | 65.787 s | 0.209 s | 2 |
| 2 | 247.275 s | 169.092 s | 65.778 s | 0.112 s | 3 |
| 3 | 313.671 s | 234.322 s | 68.247 s | 0.208 s | 2 |
| Median | 308.665 s | 232.431 s | 65.787 s | 0.208 s | 2 |

Every run succeeded, compiled 30 objects with zero cache hits, and recorded zero queue delay. No optional variants ran. Object compilation accounted for 68–75% of the total; linking took under a quarter second. The fastest run reached three workers under the same dynamic policy, but worker count was not independently controlled and may reflect available memory or other conditions.

Next experiment: measure memory headroom, estimated worker reservations and time spent waiting for a worker slot. Compare bounded two-worker and three-worker runs on the Tab S9 before changing the memory guard or worker default. Keep warm-cache experiments separate. No claim about other games, devices, or frame pacing.

## Controlled worker comparison (QA only)

- Preserve both admission checks in compile_guest.py: the fixed reservation budget and live available-memory check. Keep the 1536 MiB reserve, job-size estimates, largest-first ordering, cancellation/cleanup behavior and Linux memory-reading fallbacks unchanged. Do not force three workers. Add only a QA-only upper bound, 2 or 3, no greater than the CPU slots already reported by Android. An absent/invalid QA setting leaves the current policy unchanged. Do not expose a release setting or change a default.
- Add one aggregate, numeric-only scheduler row per actual stock compiler invocation. Record Android CPU slots, requested and effective cap, observed peak, minimum positive MemAvailable in MiB (and count missing samples separately), maximum estimated reservation, initial budget and time with pending work waiting on capacity, fixed budget, live memory or both. Count each monotonic wait interval once; do not add wait time to compile time. Sample only at existing scheduler decisions, with no extra polling/changes to job admission. Track failures/incomplete rows separately. Extend AndroidBuildService's timing-only allowlist for the new exact record prefix; do not output filenames, hashes or raw compiler logs.
- After explicit test approval, use the same isolated QA package and fixtures at USB power, thermal status 0, and start battery temperatures within 1 C. Alternate limits 2, 3, 3, 2, 2, 3 to balance drift. Start each with empty app build state, zero cache hits and exactly 30 compiled objects, and record the observed peak separately: a cap-3 run admitting only two workers is useful scheduler evidence, not a three-worker result. Stop for a compiler failure, low-memory abort, process kill or loss of comparable power/temperature. Do not touch owner data, existing builds, or the RP6.
- Compare per-cap median and range for end-to-end and object-compile time, plus paired deltas and minimum headroom. Treat a changed default as a separate decision: require at least three successful runs per arm, increased realized concurrency, a repeatable end-to-end gain (at least 10% median against the cap-2 arm), and no new low-memory or thermal problems. A Tab S9 result does not justify raising defaults across devices. Warm-cache and gameplay tests are separate experiments.

The isolated timing package reads a single ASCII character (2 or 3, no newline) from its private files/qa-worker-cap fixture. Set it after resetting the timing app and before starting each build; leave the production package untouched. The fixture is accepted only by the debuggable dev.vitanative.perfqa package. Collect VN_WORKER_TIMING alongside the final build timing and successful compiler row; an absent row does not mean zero wait. Wait counters attribute the existing scheduler sleep intervals with work pending, not total job idle time. known_free=0 means no positive memory sample, not zero available memory. No default change.

### December 14 comparison attempt (partial)

Five host checks passed; one unrelated C test skipped because cc was unavailable. Timing APK package dev.vitanative.perfqa, SHA-256 353b16c776ccb408a08857c23ae2ee22d2a4b76df107c9b893b1e59dcee0ba77. Verified all 11 native/toolkit/marker payloads matched the frozen release APK. Same Tab S9 QA profile and cold Muramasa fixture procedure as baseline.

| Requested cap | Realized peak | Build | Object compile | Initial reservation budget | Min free | Battery start / end |
| ---: | ---: | ---: | ---: | ---: | ---: | --- |
| 2 | 2 | 247.205 s | 168.585 s | 916 MiB | 2147 MiB | 24.2 / 24.6 C |
| 3 | 2 | 320.123 s | 236.951 s | 659 MiB | 1794 MiB | 24.7 / 25.3 C |

Both runs succeeded (30 objects, zero hits, USB and thermal status 0). In the cap-3 run, the fixed reservation budget blocked pending work for 219.656 s; the live gate was not separately limiting in the recorded waits. The run never admitted a third worker. Run 3 did not start: during the nine-minute cooldown the device did not return to the predeclared matching range. The tablet returned to its owner profile. This pair is not evidence for a worker-count speedup or slowdown; leave the default and memory safeguards unchanged. A new session can establish a repeatable temperature equilibrium while plugged in before the first measured attempt, then follow the alternating six-run protocol.


### Manual build pause and CPU display (v0.14)

The build screen shows the highest genuine CPU reading Android reports. If the API is restricted, the app reads only explicitly CPU-labeled, world-readable kernel zones, off the UI thread, or shows unavailable. It never substitutes battery or skin temperature. Pause is cooperative: active compiler jobs finish before new jobs wait, other work pauses before the next safe build step, and final publication cannot be paused halfway through. Resume continues the same active attempt; Cancel remains available. This is not a persisted pause across app restarts. The experimental automatic compiler thermal throttle and its debug override are no longer included. Android's own protections are unchanged.

### December 14 Tab S9 manual controls and CPU display

On SM-X710 Android 16, the isolated QA build with SHA-256 D6DF8D55D1CC203868597C529624018E9129A1CA10C64A07668BF9961C2F1DE9 passed two manual control cases. Cancel from a paused early build returned a cancelled result and published no module. During a fresh Muramasa build, Pause stopped at two completed objects. The count remained at two for 10 seconds, then Resume continued the same job and all 30 objects compiled successfully. No gameplay was launched.

That APK correctly showed CPU temperature unavailable when the Android hardware-properties API withheld data. The updated QA APK (SHA-256 D75F31EF4F6E0EC8EF79071FA5FD02BD7D64C7EC8B6A665DD42B9F49654225CA) uses readable, CPU-labeled kernel zones as a fallback. On this tablet the display showed 44.6 C against nearby sensor peaks 43.8/45.3 C, and 42.6 C against 42.6/43.0 C. These are asynchronous spot checks, not measurement accuracy claims. No privilege changes or sensor overrides. The owner profile was restored. This newer APK was checked for CPU display, not put through a separate full build.
