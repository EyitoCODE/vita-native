# Dots handoff for Attack on Titan build and runtime failures

**US 01.00 · PCSE00812 · Vita Native 0.15.0 (25) · Retroid Pocket 6, Android 13**

Start from `6478616` and the two local changes [movie_player.h](../../tools/android/movie_player.h) and [shared_shader_branches.patch](../../tools/android/shared_shader_branches.patch). A clean checkout of the commit alone lacks both fixes. See the [prior investigation](2026-12-17-attack-on-titan-rp6-launch.md) for the original crash.

If using the companion source ZIP, compare its files against a clean worktree at that commit and merge the two files under `tools/android/`. The shader patch targets the native checkout. The ZIP includes no game data, saves, APKs or signing keys.

**Device handoff.** The original signed APK starts with SHA-256 `da68ec769610`. The installed private build is `ad3ad5687309e412f94c66f95a4c09596a1fab23ba2488647a0e831400e1d1f9` with both fixes and normal save handling. The protected run below used additional diagnostics. The clean build was verified by package hash only. All seven entries in the before and after save archives matched byte for byte.

## Diagnose the stage before rebuilding

| Symptom | Evidence and action |
| --- | --- |
| Returns to the library on launch | The old generated module missed a Thumb function at `0x813d6f7a`, called from `0x8140ef2b`. Check [generate_guest.sh](../../tools/android/generate_guest.sh) for the exact US ELF hash gate. Keep the seed restricted to this title and hash. The RP6 module was already rebuilt successfully, including 33 units and its shader pack. Preserve it. |
| Black screen before the logo | Check that the actual split host contains the Android AvPlayer implementation. Repackaging an old `libmain.so` leaves the stubs in place. Look for `VITA_NATIVE_AVPLAYER_V1` and the logo movie in the exported session. |
| Black background at menu or stall on Attack Mode | The game supplies a virtual `dummy.mp4` via SceAvPlayer file callbacks. The old direct-file implementation refused it. The waiting reader never received READY. Apply the callback bridge below. |
| Trost loads with missing actors and roughly 3 seconds per frame | Two vertex shaders fell back to software. Apply the shared-branch patch below and recheck actor visibility, movement and frame times. |

## First task for Dots on a fresh build

Running `python3 -B tools/split_android_runtime.py --help` on the pinned commit fails before argument parsing with `ImportError: cannot import name 'replace' from 'hosted_android'`. The previous RP6 runtime was built from an already prepared tree, so running it does not validate fresh setup.

Commit `e3b6e48` removed the module-level helper. The split runtime, `tools/trophy_chime.py` and `tools/trophy_notification.py` still import it. Restore the compatible helper below in [hosted_android.py](../../tools/hosted_android.py), alongside the newer named `RewriteTrace` API. Keep the latter intact. The previous definition is available with `git show e3b6e48^:tools/hosted_android.py`.

```python
def replace(source, old, new):
    if source.count(old) != 1:
        raise ValueError(f'Unsupported Android exporter source: {old.strip()}')
    return source.replace(old, new)
```

An in-memory check with this helper restored all three imports. The local follow-up below restores the helper and verifies the help command. Check that missing and duplicated anchors fail clearly. Compare any mismatch to the pinned exporter before changing the anchor.

## Rebuild only what changed

Use an isolated copy of the prepared split runtime for nativ-SP `93bf3631a779ec239e2b83d6b92bc3b54a9053b6`. Set `VN` to the Vita Native source containing both local changes and `NATIVE` to the disposable native checkout containing `runtime/`. After normal split setup, apply the following once to a fresh copy.

```bash
python3 "$VN/tools/android/movie_player.py" "$NATIVE/runtime"
git -C "$NATIVE" apply --check "$VN/tools/android/shared_shader_branches.patch"
git -C "$NATIVE" apply "$VN/tools/android/shared_shader_branches.patch"
```

Build the ARM64 split host using the matching Android toolchain and [build instructions](../building.md). Check the output under `VITANATIVE_SPLIT_DIR`. Replace only `lib/arm64-v8a/libmain.so` in the matching private unsigned test package. Verify the other entries, 16 KiB alignment, signing certificate and installed hash. Preserve the signed original. Use an authorized in-place update of `dev.vitanative.library` only. Never uninstall, clear data, replace the existing profile, edit Vita3K files, overwrite saves or publish a test APK.

## What the RP6 actually did

* **Original signed prototype, natural playback.** Acknowledge the autosave notice with Cross. The opening ran for about 87 seconds and reached Press Start. The title can restart the intro when idle. A second uninterrupted opening also finished. Start opened the menu. Down and Up selected Expedition Mode and Attack Mode.
* **Original, separate skip run.** Start during the opening reached the title. Another Start opened the menu. Down and Up worked. The menu lacked background art. Cross on Attack Mode at frame 2415 led to a black screen for over 75 seconds. The controlled run isolated a later failure. Skipping alone did not reproduce the stall.
* **Callback fix only.** The menu artwork returned. Attack Mode reached the information card, then Cross on Next reached Trost District Inner Gate. Actors were missing. Software drawing took about 2.5 seconds out of a 3-second frame.
* **Both fixes, protected save copy, skip route.** The player and NPCs rendered. Forward input moved the player toward the wall. Start opened the in-game pause menu. Sampled intervals were 33–34 ms with zero software draws and no structured-branch failures in the exported session. Mission combat, later cutscenes and saving remain unverified. **Do not mark playable.**

## If a regression appears

1. Export **Capture & diagnostics → Export session logs** before another launch rolls the session. Record the APK hash, build stage, last frame, first error, screen and exact input. Inspect `session.log` separately from previous runs. Exclude unplanned controller input.
2. For an Attack Mode stall, check the 326,499-byte callback source after `PM_OPENING.mp4`. The earlier trace found `CBackReadMgr` waiting at `0x8136ce85` after AddSource at `0x8136cf50`. READY event 2 releases the wait. The bridge calls the guest reader on the calling thread, closes the source and gives Android a bounded in-memory snapshot. Keep direct app0 path checks. Review short reads, close/stop during open, and the 64 MiB callback limit for future movies. Seeking and looping remain incomplete.
3. If actors vanish, look for rejected unconditional branches at instruction 118 targeting 194 and 208 targeting 348. Both vertex shaders had two inner selections sharing the parent's exit. The patch validates the target of every nested merge before closing the chain. Preserve rejection of mismatched targets and loops.
4. Recheck uninterrupted playback and Start skipping as separate launches on the same clean build. For deeper checks use an isolated copy of savedata with no write-back. Never leave a scratch-save diagnostic build installed. Stop before any save or overwrite prompt. Record the first failing stage and whether the fault reproduces across both routes.

## Follow-up: local clean build and callback lifecycle

The pinned exporter now builds from a clean archive, without relying on the
previously prepared checkout. Restored the exact-one-anchor helper used by the
split runtime and trophy imports and corrected the FPS help-text patch context
against nativ-SP 93bf3631. The named RewriteTrace API is unchanged. The full
integration and split setup, the callback bridge, and the shared shader branch
patch then applied and linked successfully.

Callback snapshots now check for cancellation between guest calls. Once a guest
file has opened, the close callback still runs once on failure or cancellation.
A READY callback that stops or closes its player no longer leads to the original
auto-start emitting a stale PLAY event. Linux host tests use synthetic callbacks
to verify short reads, empty/invalid responses, cancellation, the size cap,
successful assembly, and source closure. The earlier direct-path and exact-title
seed checks also passed (11 targeted tests total).

The new ARM64 split libmain.so links Android libmediandk and has 16 KiB ELF segment
alignment. Its SHA-256 is
47d51032d97762889fc38a00dfd08ca6e4ece96178256fa8322f6f79c84a9f04.
No APK was rebuilt or installed. On the RP6, a read-only hash check confirmed
the installed private candidate still matches ad3ad5687309... . The new callback
changes have not been run through the game on hardware. Continue with both
opening routes and an isolated no-writeback gameplay check before claiming full
playability. Nothing was published.
