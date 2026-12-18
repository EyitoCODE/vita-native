# v0.15 library icon rescan: PC follow-up

This follows finding 9 in the [December 16 baseline review](2026-12-16/vita-015-review.md). It isolates embedded game icons, not the entire library scan. The [host benchmark](../../tools/benchmarks/LibraryArtworkBench.java) generates synthetic 128 × 128 PNGs, performs a first scan, then repeats the same scan three times. It models the old two-open bounds-and-pixels path and uses the new cache code with desktop Java's ImageIO decoder. The timer excludes fixture generation and disk cover-cache PNG writes.

| Unchanged titles | File opens per rescan, old → new | Pixel decodes, old → new | Median PC model time, old → new |
| ---: | ---: | ---: | ---: |
| 10 | 20 → 10 | 10 → 0 | 12 → 6 ms |
| 100 | 200 → 100 | 100 → 0 | 98 → 43 ms |
| 500 | 1,000 → 500 | 500 → 372 | 345 → 307 ms |

Those are local file opens, not measured Android storage-provider calls. Timing can vary: the first 10-cover pass took longer in the new model, and the cold scan still decodes every icon. The Android bitmap decoder, provider latency, total library time and UI responsiveness were not measured.

## What changed

For ordinary embedded icons, one bounded source read supplies both the dimensions and pixels. A per-activity cache can reuse the decoded bitmap only after a fresh read matches its encoded content. This does not trust file names, timestamps, or unchanged file sizes. It retains at most 8 MiB and 256 icons, keeps earlier fitting entries from being displaced during an oversized rescan, and drops entries not found in the completed scan. Empty, inaccessible, or failed decodes do not become hits. Large legacy icons keep the streaming path; custom covers, explicit sidecar art, on-disk fallback, game discovery, and the existing pixel hashes are unchanged.

The next device pass should compare first and repeated library opens with real Android document providers, verify that same-size edits display the new art and that a disconnected provider keeps the existing fallback behavior, and watch memory and focus. No Android device or release checks were run here.
