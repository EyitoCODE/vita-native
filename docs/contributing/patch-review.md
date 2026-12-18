# Review one game's patches at a time

1. Use the [offline patch wizard or CLI](../../patches/README.md#author-a-patch-for-review) for one game. Keep every affected region and revision under that game's existing slug; don't mix two games in one pull request. Use a separate PR for shared runtime, tooling, or UI changes.
2. Start with the [patch PR checklist](../../.github/PULL_REQUEST_TEMPLATE/patch.md). For each target, list exact title ID, region, game revision and source hash, intended effect, contributor credits, and who tested it. Put per-game evidence in the patch's `TESTING.md`. Submit only the manifest and patch data, not your original or patched game executable.
3. Regenerate the existing patch-derived files: run `python tools/game_patch.py lint` and `python tools/game_patch.py catalog`. Include only the target's files and generated updates to `patches/catalog.json`, `patches/SUPPORT.md`, and `app/src/main/assets/game-patches.json`.
4. CI checks one-game scope and catalog consistency. A maintainer reviews credit, exact input identity, evidence, and whether that revision should stay review-only. CI does not enable patches or claim a game plays.

## How to describe evidence

| Level | Meaning |
| --- | --- |
| **Submitted** | A report or requested patch. No independent result is implied. |
| **Host-verified** | An exact-match check or synthetic fixture ran off-device. Name the check; don't claim Android gameplay. |
| **Device-tested** | Record the device, Android version, Vita Native build, exact title/revision, patch state, and what was observed. Name untested phases. This can be contributor evidence; it is not automatically maintainer verification. |

These review labels do not replace the patch manifest's existing evidence and availability fields. If a different build or region is untested, leave it review-only. Never populate a release entry from a report alone.
