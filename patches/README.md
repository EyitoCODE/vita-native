# Vita Native game patches

[See game patch support by region](SUPPORT.md). The public table and machine-readable catalog are generated from the reviewed manifests. They do not automatically enable new patches in Android.

Patch files describe same-length byte edits for a matching decrypted executable. Vita Native downloads the payload from a pinned GitHub commit and verifies its SHA-256 before use. Each record uses a file offset, expected bytes, and replacement bytes. The payload also identifies the source and expected output digests.

## Gravity Rush US 60 FPS

The pinned patch payload, which is not included in this source-review snapshot, contains the 227 verified stage 1 and 2 timing edits generated from [notquite28/gravity-rush-recomp at 588c01e](https://github.com/notquite28/gravity-rush-recomp/tree/588c01e), based on [h5nlol/GRportStaticRecomp](https://github.com/h5nlol/GRportStaticRecomp). The patch is distributed under GPL-2.0-or-later. The upstream verifier and timing tables document the derivation and original-byte checks.

The supported input is PCSA00011 with SFO `VERSION=01.01` and `APP_VER=01.00`, plus the exact decrypted executable digest in the patch. The tested build used the game's own decrypted libc and libfios2 and the optional media and font libraries from Vita firmware. The catalog checks those inputs before generating the variant.

On the Retroid Pocket 6 at 1× Vulkan, 50 matching frames in the apple-fall scene measured 1.013 patched seconds per stock second. From the same Episode 1 save, 16 steady walking matches across an identical input measured 0.533 seconds in both modes. The patched walk clip had a median of 59.2 FPS, with intermittent longer frames. The current catalog enables the optional variant on this device.

## Author a patch for review

Read the [one-game patch PR workflow](../docs/contributing/patch-review.md) before submitting. It explains what goes in the PR and how to label test evidence.

**Prefer a window instead of commands?** From the repository root, start the offline patch wizard with:

```sh
python tools/patch_wizard.py
```

Use Python 3.11+ with Tkinter. Pick the original and already-edited ARM ELF, enter the exact game build, then choose **Preview** and **Export**. The preview shows expected and replacement bytes, the edit count and the hashes. The wizard doesn't discover patch locations or change either input.

Export creates a new folder containing a portable `.vnpatch`, a draft GitHub report, and a repository-ready `patches/games/…` folder with the manifest, JSON edits, and draft test evidence. Send only the bundle to testers. For a PR, copy the generated game patch folder into the checkout, finish `TESTING.md`, and regenerate the catalog. Nothing is submitted automatically. The wizard checks the local files, not gameplay.

### Command-line authoring

`tools/game_patch.py` runs offline with Python 3.11+. It creates the same format-1 JSON the Android builder already understands. It never changes your input files or generates a full patched executable.

1. Use the exact decrypted ARM ELF your local build selected (`eboot.bin` or its `.elf` sidecar). Make a separate local copy and make a small, same-length edit for an offline enhancement. A PKG, SELF, or archive is not an input to this tool.
2. Export and verify the patch:

   ```sh
   python tools/game_patch.py create --id example-60-r1 original.elf edited.elf example-60-r1.json
   python tools/game_patch.py verify original.elf example-60-r1.json
   python tools/game_patch.py compare original.elf example-60-r1.json other-edition.elf
   ```

   `fingerprint original.elf` prints the executable SHA-256. `verify` checks the exact input, expected original bytes, and reconstructed output hash without writing an ELF. For another region or update, run verification on that edition's selected ELF. If the hash differs, `compare` can count exact original-byte matches at the existing file offsets. This is a porting lead, not approval: even if every offset matches, review the relevant code for the new build and export a separate payload. Passing verification does not establish gameplay compatibility or catalog support for another title ID.

3. Open a pull request proposing the patch. Include the minimal edit JSON you have permission to share, your derivation or source attribution, title ID, SFO `VERSION` and `APP_VER`, and any specific module requirements. Include stock vs. patched results for the same scene and settings: real game FPS (not generated frames), gameplay speed, physics/animation, audio, and save/load. Name the Android model, Android version, and driver tested. Do not attach game executables, dumps, firmware, DLC, licenses, saves, or local paths.

Report the highest evidence level reached, separately for each game build and device:

| Level | What it establishes |
| --- | --- |
| **Patch verified** | Exact input, original bytes and expected output verified locally. No gameplay claim. |
| **Boots** | The patched variant reaches the title or main menu. Still not gameplay verification. |
| **Gameplay verified** | Stock and patch compared in a named playable scene; report game speed, frame pacing, audio, and a disposable save/reload. |

The documented Gravity Rush US apple-fall and Episode 1 walking comparisons above are examples of timing evidence. They are not evidence for the EU executable.

Maintainers review the edits, confirm the declared build and device targets, and pin approved payloads in the catalog. A generated file is not automatically installed; do not edit the catalog to mark a device verified without testing. The workflow is for offline game enhancements, not multiplayer cheats or arbitrary runtime memory-write scripts.

## Submit a game, region, FPS patch, fix, or offline cheat

On the development branch, create a folder under `patches/games/<game>/<patch>/`. Use one manifest per patch with one target per exact region/build; two targets may point to the same variant only if their source SHA-256 matches. A different build needs its own independently verified payload.

```sh
python tools/game_patch.py init --game example-game --id fps-60 --kind fps --contributor your-handle --title-id PCSA00001 --region "North America" --version 01.00 --app-version 01.00 --source-sha256 YOUR_EXECUTABLE_SHA256
python tools/game_patch.py create --id fps-60 original.elf edited.elf patches/games/example-game/fps-60/variants/fps-60.json
python tools/game_patch.py verify original.elf patches/games/example-game/fps-60/variants/fps-60.json
python tools/game_patch.py lint
python tools/game_patch.py catalog
```

Replace the draft description and `TESTING.md` with your own report before linting. Open a source-only PR that includes the manifest, variant JSON, test report, and regenerated support table/catalog. Keep new submissions `review-only`. CI validates the structure and tests the tooling on synthetic fixtures; it cannot verify gameplay or your private game files.

To try one or more explicitly selected patches on a **new local build-input copy**:

```sh
python tools/game_patch.py apply original.elf staged-example.elf first.json second.json
```

Each patch must match the original, not a previously modified executable. The CLI verifies each patch independently, fails before writing on overlapping edits, and refuses to overwrite any existing file. Never put the patched ELF in your PR. Offline single-player enhancements only. No scripts, online cheats, or live memory writes. Android still uses its separate, device-gated FPS catalog; new community submissions aren't automatic in-app downloads or toggles.

## Community review and ratings

1. **Review the submission.** The contributor opens a PR with a minimal diff, exact region and executable/version identifiers, attribution, and a test report. CI checks format and fixtures. A maintainer reviews the changes, provenance, and claims; they do not have to download the game. A reviewed patch can be listed as **Review only**, with no automatic in-app installation and no claim that it works.
2. **Collect tests from players who already own the game.** Open a feedback issue for the patch revision using the [copyable thread template](FEEDBACK-TEMPLATE.md) and add the issue number in `patches/feedback.json` under its patch folder and exact payload SHA-256. The generated [support table](SUPPORT.md) links players to the right thread. An independent report can be cited as a community test for the reported setup only. Don't mark **Gameplay verified** unless the report covers the matched playable comparison, audio, and save/reload. If reports disagree, retain the conflicting evidence and note the environment.
3. **Keep stars separate.** A rating is optional and is not a compatibility verdict. Each account gets one rating for a patch revision; edit the original comment if it changes. If a maintainer summarizes ratings, show the vote count alongside the average, don't infer stars from reactions, and never carry ratings or test status forward to a different payload. Ratings are submitted as comments, not collected inside the app.

## Download, export, and test a patch

Use **Get patch JSON** in the [support table](SUPPORT.md), then GitHub's **Download raw file** button. This downloads the byte-diff JSON only. A review-only download is for local testing, not a claim that Android supports it.

The CLI can fetch the same exact target into a portable bundle (or write plain JSON if the output ends in `.json`):

```sh
python tools/game_patch.py download --game gravity-rush --id fps-60 --title-id PCSF00024 --version 01.00 --app-version 01.00 gravity-eu.vnpatch
```

Authors can make a portable patch directly from an original and edited copy. This verifies the diff and adds the exact game build labels. For a catalog PR, still submit the plain JSON generated by `create`, the manifest and evidence.

```sh
python tools/game_patch.py export --id my-fix --region Europe --title-id PCSF00024 --version 01.00 --app-version 01.00 original.elf edited.elf my-fix.vnpatch
python tools/game_patch.py inspect my-fix.vnpatch
python tools/game_patch.py verify original.elf my-fix.vnpatch
python tools/game_patch.py apply original.elf staged.elf my-fix.vnpatch
```

A `.vnpatch` contains target labels, a checksum, and only the same bounded JSON edit payload; there is no full executable, save, firmware, or script. Inspect requires no game files and does not establish compatibility. Verify and Apply check the original executable and the expected output hash. Apply writes a separate file and never overwrites your original. This is a desktop testing and contribution workflow, not an Android import format.

## Pick individual cheats from several packs

Start the desktop picker with `python tools/patch_picker.py`. Choose the **unmodified** executable, then use **Add patch files** to load one or more `.vnpack` or `.vnpatch` files. Each named row starts off. Select any row and use **Toggle selected** (or double-click or press Space). **Export build-input copy** applies only the enabled rows. Export a fresh copy after changing any selection. Unticked cheats are not included, even if they are in the same file as an enabled cheat.

```sh
python tools/game_patch.py pack --name "Practice Set" --entry "Extra countdown time" timer.vnpatch --entry "Practice movement" movement.vnpatch practice.vnpack
python tools/game_patch.py select --pack practice.vnpack --pack accessibility.vnpack
python tools/game_patch.py select --pack practice.vnpack --pack accessibility.vnpack --enable 1:extra-countdown --enable 2:clearer-hud --original original.elf --output staged.elf
```

The numbers in the printed list identify the order of the input files; use the printed IDs in your own command. Every enabled entry must match the exact same game build and original file. If enabled entries overlap, the tool names the conflict and writes nothing. Disable one and try again. The result is a desktop build input only. The current Android app does not load `.vnpack` files or toggle these edits in a running game.
