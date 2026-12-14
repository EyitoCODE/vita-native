# Vita Native game patches

Patch files describe same-length byte edits for a matching decrypted executable. Vita Native downloads the payload from a pinned GitHub commit and verifies its SHA-256 before use. Each record uses a file offset, expected bytes, and replacement bytes. The payload also identifies the source and expected output digests.

## Gravity Rush US 60 FPS

The pinned patch payload, which is not included in this source-review snapshot, contains the 227 verified stage 1 and 2 timing edits generated from [notquite28/gravity-rush-recomp at 588c01e](https://github.com/notquite28/gravity-rush-recomp/tree/588c01e), based on [h5nlol/GRportStaticRecomp](https://github.com/h5nlol/GRportStaticRecomp). The patch is distributed under GPL-2.0-or-later. The upstream verifier and timing tables document the derivation and original-byte checks.

The supported input is PCSA00011 with SFO `VERSION=01.01` and `APP_VER=01.00`, plus the exact decrypted executable digest in the patch. The tested build used the game's own decrypted libc and libfios2 and the optional media and font libraries from Vita firmware. The catalog checks those inputs before generating the variant.

On the Retroid Pocket 6 at 1× Vulkan, 50 matching frames in the apple-fall scene measured 1.013 patched seconds per stock second. From the same Episode 1 save, 16 steady walking matches across an identical input measured 0.533 seconds in both modes. The patched walk clip had a median of 59.2 FPS, with intermittent longer frames. The current catalog enables the optional variant on this device.
