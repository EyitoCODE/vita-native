# Vita Native game patches

Patch files describe same-length byte edits for a matching decrypted executable. Vita Native downloads the payload from a pinned GitHub commit and verifies its SHA-256 before use. Each record uses a file offset, expected bytes, and replacement bytes. The payload also identifies the source and expected output digests.

## Gravity Rush US 60 FPS

`gravity-rush-us-01.01-60-r1.json` contains the 227 verified stage 1 and 2 timing edits generated from [notquite28/gravity-rush-recomp at 588c01e](https://github.com/notquite28/gravity-rush-recomp/tree/588c01e), based on [h5nlol/GRportStaticRecomp](https://github.com/h5nlol/GRportStaticRecomp). The patch is distributed under GPL-2.0-or-later. The upstream verifier and timing tables document the derivation and original-byte checks.

The supported input is PCSA00011 with SFO `VERSION=01.01` and `APP_VER=01.00`, plus the exact decrypted executable digest in the patch. The payload is a candidate until Vita Native validates game timing on real hardware.
