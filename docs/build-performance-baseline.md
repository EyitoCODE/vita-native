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


## Cold and repeat builds with the object-cache fallback

On the Galaxy Tab S9 (Android 16, isolated QA app), all four runs used the
same staged Muramasa Rebirth North America 1.00 inputs, firmware, internal
storage, standard mode, USB power and default worker policy. Cold here means
no cached objects or ready module; the game files were already staged for
both runs in each pair. The first module was moved aside before each repeat;
these are not Ready shortcuts. Start battery temperatures were 25.9/26.2 °C
before the fix and 26.8/27.3 °C after it, all at Android thermal status 0.

| Run | Total | Object phase | Cache hits / objects built | Guest generation |
| --- | ---: | ---: | ---: | ---: |
| Original cold | 318.429 s | 241.780 s | 0 / 30 | 65.655 s |
| Original repeat | 302.696 s | 225.736 s | 0 / 30 | 65.597 s |
| Fallback cold | 317.311 s | 238.167 s | 0 / 30 | 67.657 s |
| Fallback repeat | 83.049 s | 0.586 s | 30 / 0 | 70.964 s |

A tiny QA filesystem probe found the same app could copy a file from its
private data directory to its cache, but Android denied a hard link between
the directories. The original cache directory was empty after both builds.
With the fallback, the cold build populated about 36 MiB in the object cache
and the repeat reused every object. All four published module SHA-256 values
matched. Both fixed builds reported success; no game was launched. Linux
compiler tests passed 9/9, including denied links and a partial-copy failure.

The repeat was roughly 73% shorter than the original repeat in this one
matched-device experiment. This is not a cold-build speedup or a prediction
for other titles/devices. Guest generation now dominates the measured
cached build. Investigate that phase before changing worker limits.


## Host profile of game-code generation

Profiling used the packaged analyzer/recompiler source and the same local
Muramasa North America 1.00 executable and four firmware modules, on Linux
with Capstone 5.0.7. The unprofiled host pass spent 15.635 seconds analyzing
and 17.005 seconds translating and generating files. These are host timings,
not a split of the 70.964 seconds measured on the Tab S9.

Child-process profiles showed that instruction decoding and function
discovery dominate analysis. Translation, Capstone operand decoding, and
register-block passes dominate generation. Image creation was small in the
host profile.

An alternating A/B/B/A trial compared the original code with an LRU at the
existing analyzer entry limit plus a small register-name memo. All 40 C,
header, and image outputs were byte-identical. Total host times were
32.55 and 31.45 seconds before, and 31.27 and 31.62 seconds with the
candidate. Peak RSS rose from about 707 MiB to 757 MiB. Discard the
candidate: roughly 2% mean time improvement is not worth the memory cost.
There is no Android speed or memory claim for this host-only experiment.

Next experiment: reuse verified generated outputs on exact-input repeat
builds. An app-private bounded cache must key on executable and module
contents, firmware, profile and seed inputs, generator/toolkit revision,
and generation options. Wrong version, missing or corrupt artifacts, an
incomplete publish, or insufficient space must fall back to fresh
generation. First demonstrate byte-identical outputs; then remeasure on
Android. Do not change worker or memory limits based on the host profile.


## Host proof of exact-input generation reuse

Two independent Muramasa North America 1.00 generations took 32.844 and
32.394 seconds on the Linux host. All 40 compiler inputs (C, headers and
images) were byte-identical. They occupy 94.2 MiB uncompressed. The
generator's private `.recompile_inputs` stamp was deliberately excluded:
the Android compiler consumes the emitted inputs, not that generator stamp.

A one-entry prototype hashed the executable, the four firmware ELF files,
the pinned tool and pack contents, and the host Python and Capstone inputs.
Publication with a verified manifest took 0.154 seconds. Three restores to
empty directories took 0.119, 0.118 and 0.118 seconds, including input hashes,
copying and output verification. All restored files matched both independent
generations. Wrong keys, changed firmware, same-size output corruption,
missing output, and an unpublished manifest were rejected without leaving
a restored output directory. This proved the host path only. There is no
on-device performance measurement or APK change from this experiment.

Android candidate: scope the first implementation to the built-in stock
Muramasa executable with the expected hash. Exclude updates, variants and
experimental profiles. Compute the builder identity from the actual unpacked
generation inputs (including Python/Capstone) or a verified packaged manifest,
and include the runner and Android build identity. Keep the cache app-private,
single-entry and disposable, with a 128 MiB limit, free-space and cancellation
checks, and a per-file SHA-256 manifest. Validate in an isolated staging
directory before atomically exposing sources to the compiler; fall back to
normal generation on cache or storage failures. Cache before inserting
compiler glue or layout settings, and keep those existing steps on both
paths. Before enabling on Android, compare cold and repeat generation,
module hashes, and fallback on corrupt, missing or low-space cache under
the same QA profile. Do not change compiler scheduling or memory limits.


## v0.14 local cache integration

The app now stages a single optional generation-cache entry for the fixed
stock Muramasa executable in app-private storage. Experimental builds,
variants, upgrades, different executables and external executable paths
do not qualify. The key covers the full packaged builder, the Python
runner, the expected and actual executable, the four extracted firmware
modules, and the Android build fingerprint. The cache never skips toolkit
unpacking, compiler setup, object compilation/linking, or final validation.

Cache contents are capped at 128 MiB, copied in bounded chunks with pause
and cancellation checkpoints, checked against named SHA-256 records, and
published atomically. A miss or failed validation falls back to generation.
The existing numeric timing record adds `guest_generation_cache=1` for a
hit or `=0` for a miss; ineligible and Ready/no-op paths do not report a hit.

The Java host suite passed cache, timing, diagnostic and CPU-temperature
fixtures. The complete Android Java source compiled against the local SDK.
The Java cache also round-tripped the 40 real host-generated Muramasa files
without a byte changing (0.804 s store, 0.147 s restore on the PC). These are
not Android measurements. No APK was built or installed.

Tab S9 QA gate: use an isolated QA app with the expected stock executable
on app-private storage and verify it does not take the Ready/no-op path.
Compare cold, cached-repeat, and corrupt-cache recovery runs with the same
settings and firmware. Require miss, hit, then miss timing records, and the
same published module/image hashes across all three. Check the APK and
timings for cold overhead and pause/cancel behavior before promoting this
change to the public branch.


## Tab S9 generation-cache QA

Used a debug-signed app isolated in QA11 on the USB-powered Galaxy Tab S9
(Android 16) with the same builder ZIP, stock title profile, compiler
script, runtime library, Python runner and Zig as the earlier object-cache
benchmark. Only the existing QA game inputs and prepared firmware were
copied; no saves were copied and no game was started. Starting battery
temperatures were 24.9, 25.1 and 25.2 °C; Android thermal status was nominal.

| Run | Total | Guest generation | Generation cache | Compiler objects |
| --- | ---: | ---: | --- | --- |
| Cold (both caches empty) | 248.751 s | 66.995 s | Miss | 30 compiled |
| Repeat | 8.091 s | 0.373 s | Hit | 30 reused |
| Corrupt generation cache | 74.353 s | 65.890 s | Miss | 30 reused |

The isolated generation cache occupied about 94 MiB. After overwriting one
byte of its header, the build regenerated sources successfully without
discarding valid compiler objects. The compiled module and all five images
matched across the three runs. QA11 was left on its usual library. The
previous repeat was 83.049 seconds with the object cache alone, roughly ten
times longer than this measured repeat. A cold timing improvement is not
attributed to this change: there is only one run per condition, and cold
compiler scheduling varied. No other game or Android device was tested.
On the same isolated app, the generation-cache hit was also tested with a
cold object cache. Pause held the completed-object count at zero for ten
seconds. Resume let eight objects complete; pausing again and cancelling
ended the job as cancelled and published no module. The cache entry remained
intact. Host tests separately checked cancellation during cache I/O.


## Cold-build confirmation

A second cold run on the same APK, with both caches empty, took 300.138 s
versus 248.751 s for the first run. The module and five images matched.
Both runs compiled 30 objects. Generation was nearly unchanged (65.814
versus 66.995 s), while object compilation took 222.572 versus 169.894 s.
Peak workers were two versus three; the battery started at 25.8 versus
24.9 °C, under USB power and nominal Android thermal status.

Nearly all the observed difference is in object compilation, not generator
or link time. These two runs do not establish a worker-count effect: an
earlier controlled-cap run reached only two workers in either arm, and
one two-worker run compiled the same workload in 168.585 s. Keep the memory
safeguards and default policy. Next, log opt-in numeric per-object elapsed
times and slot, budget, and live-memory wait totals without source paths.
Compare those over repeated cold runs before changing scheduling.


## Opt-in cold-compiler measurements

The profiling switch is disabled by default. Only the isolated debuggable
`dev.vitanative.coldqa` package accepts the private `qa-cold-profile` marker
containing exactly one byte, `1`. A host fixture can use
`VITA_QA_COLD_PROFILE=1`. A worker cap is not required or enabled by the
switch. Production scheduling, cache keys, memory checks and link flags
are unchanged.

Collect only `VN_COLD_TIMING`, `VN_COLD_OBJECT`, the existing
`VN_COMPILE_TIMING` and the terminal build timing from the isolated app.
The summary separates slot-cap, reservation-budget and live-memory waits,
including when both memory checks block admission. It also records
final-drain time, occupied slot-milliseconds, and unfilled
slot-milliseconds while work is pending and not paused. These are estimates
from the scheduler's polling intervals, not CPU time. Do not count a
paused run in the cold timing comparison. Up to 128 object rows contain an
anonymous dispatch number, a 64 KiB input-size bucket, estimated memory
reservation and elapsed time observed by the polling loop. The new rows
do not include source paths, title IDs or device identifiers. Raw build
logs remain separate.

On the approved QA device, alternate the marker off/on/on/off with the
same APK, staged stock inputs, standard compile mode, both caches empty,
matching charging/temperature conditions, and the default worker policy.
Verify a real cold build (all objects compiled, no Ready shortcut) and
identical module and image hashes in every successful run. Treat missing
terminal timing or incomplete object rows as incomplete evidence. Separate
time spent near capacity, time blocked by budget or available memory,
and final drain with only a few objects still running. Keep controls
unchanged until repeated measurements identify a consistent cause.

Host checks: all 12 compiler fixtures passed on Linux; 11 passed on Windows
with the host-C-compiler fixture skipped. Profiled and unprofiled synthetic
outputs matched byte for byte. Android Java sources compiled against the
installed SDK. The new trace has not been run on a tablet.


### Tab S9 cold-compiler profiling results

The isolated QA11 cold-profile app ran all four stock Muramasa builds in
off/on/on/off order at default settings. Both caches were empty before
each run; all runs compiled 30 objects, and the module plus five images
matched the previous verified benchmark. USB power and nominal thermal
status held at each start, with battery starts of 26.7–27.3 °C.

| Run | Total | Object phase | Peak workers | Reservation-budget wait |
| --- | ---: | ---: | ---: | ---: |
| A1 (off) | 303.299 s | 225.359 s | 2 | Not measured |
| B1 (on) | 256.443 s | 182.571 s | 3 | 167.003 s |
| B2 (on) | 260.048 s | 183.039 s | 3 | 172.341 s |
| A2 (off) | 275.135 s | 193.621 s | 3 | Not measured |

Both profiled runs had 30 complete object records and no cap or live-memory
waits. The estimated reservation budget, not the worker cap, blocked
admission during roughly 167–172 seconds of scheduler polling while other
jobs were running. That time is not a removable delay. Observed median
object duration was 15.7–16.0 seconds and the longest took 20.6–22.7 seconds.
The profiled runs were not slower here, but realized concurrency varied and
two runs per arm cannot establish measurement overhead. These results do not
show that the reservations are too high. Next, measure actual peak compiler
memory against the per-object estimates while holding the reserve and
scheduler policy fixed.


## QA-only compiler resident-memory sample

The separate debuggable cold-profile app can optionally read its private
`qa-peak-memory` marker set to one ASCII byte, `1`, together with the
existing cold profiler marker. The extra switch does not participate in
admission, process control, scheduling, or memory-limit decisions. Tests
should use the same fixtures and keep worker defaults and reserve unchanged.

The sampler checks the active compiler processes and their own descendants
at most twice a second. Root `VmHWM` is the largest kernel-reported
high-water value observed while sampling that process. Tree RSS sums
resident pages across the apparently readable process tree in one sample;
shared pages can count more than once, and short-lived children or peaks
may escape observation. The same applies to sums across compiler jobs.
This is not exact physical memory or a safe basis on its own for lowering
reservations. Android can restrict procfs access. Missing, denied,
mismatched or truncated observations are marked incomplete, not interpreted
as zero memory. See the [Linux /proc documentation](https://docs.kernel.org/filesystems/proc.html).

Collect `VN_RSS_TIMING` and `VN_RSS_OBJECT` only alongside a successful
cold timing row. They contain numeric samples, coverage and measured
sampling time, not process IDs, source names or paths. Compare sampled
per-job peaks with each reservation only after confirming coverage; inspect
job totals and headroom across several repetitions before proposing
a change.


### Tab S9 memory sampling result

The isolated USB-powered QA run completed cold in 248.869 seconds and
recompiled all 30 objects. The module and all five images matched the
previous build. The sampler took 342 snapshots and spent 139 ms reading
them. It obtained positive root-process high-water readings for 28 jobs,
but could not verify any complete process tree on this Android build. No
whole-tree or aggregate peak is available; zeros in the log for those
fields are missing data, not zero usage.

The median observed root-process peak was about 318 MiB, about 71% of the
corresponding estimates (median per-job ratio). The highest was about
456 MiB against a 485 MiB estimate, or 94%, even before accounting for any
unseen children or missed peaks. The scheduler's reservation check held
additional jobs back during 156.9 seconds of polling while other jobs
were running. That does not justify lowering the reserve or raising worker
limits. A safer performance experiment is to test whether smaller
generated compile units use less peak memory under the existing limits,
then verify binary content and gameplay separately before changing defaults.


## Host-only 16 versus 32 compilation units

A disposable copy of the packaged generator doubled the stock Muramasa
game split from 16 to 32, leaving the firmware-module split alone. The
largest game source unit fell from 5008 to 2525 KiB and its estimated
reservation from about 485 to 340 MiB. The ordered generated function
bodies were byte-identical after removing each part's repeated include;
all 24 other generated files also matched, including the five images.
Generation took 32.48 versus 32.15 seconds on the Linux host.

ARM64 Android-target modules were then built on the Windows host with
local Zig 0.17.1 (not the Android package's Zig 0.15.2), the same headers,
runtime and standard flags, object caching off, and an illustrative
923 MiB reservation budget subject to the real host memory check. A/B/B/A
compiles all reached three workers under the same guard logic.

| Case | Compiled objects | Object phase | Budget-blocked polling | Final drain |
| --- | ---: | ---: | ---: | ---: |
| A1, 16 parts | 30 | 141.597 s | 138.067 s | 3.315 s |
| B1, 32 parts | 46 | 137.352 s | 124.095 s | 12.965 s |
| B2, 32 parts | 46 | 138.147 s | 124.792 s | 13.065 s |
| A2, 16 parts | 30 | 139.774 s | 136.652 s | 2.912 s |

The median object-phase gain was 2.936 seconds (2.1%). Most of the
reduction in budget-blocked polling was offset by a longer final drain.
The ABI, dynamic dependencies and set of 14,209 translated function
symbols matched. Each split reproduced its own binary byte for byte, but
binaries differed across splits and 214 function symbol sizes changed.
This structural check does not verify runtime behavior. Leave the existing
16-part split, scheduling and memory safeguards unchanged: the host gain
is small and does not justify the added code-layout risk. No Android run
or APK change was made.
