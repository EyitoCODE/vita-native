# Local official firmware setup preview

> These development notes describe an earlier interface. For the v0.15.29 preview, see the [setup guide](guides/setup-and-firmware.md).

This tablet QA flavor is based on frozen 0.13.0 RC3. It is not a production release or a change to what the signed RC3 supports. The separate `dev.vitanative.firmwareqa` Android app does not replace stable or read its private data.

Use the existing toolkit packer with the pinned build inputs and the explicit `--firmware-crypto <local-android-crypto-dir> --no-game-license` options in a fresh directory. Firmware extraction does not implicitly enable game-package, PFS or license handling. Assemble the isolated builder with `--application-id dev.vitanative.firmwareqa --firmware-preview`. The assembly checks require working extraction inputs and reject optional game-package tooling. The production artifact and review rules are unchanged.

Start with no firmware in the preview, use **Firmware setup > Download official firmware**, and verify the app saves the prepared ZIP. The downloader checks the pinned size and SHA-256 from the project's official 3.74 input before any extraction. Then choose the approved plaintext QA game input, build it on-device and reach the opening. Check that the saved firmware is reused after relaunch. If checking network failure, verify a bad or interrupted attempt does not mark firmware ready or invalidate a known-good archive. Keep downloaded firmware, keys, APK, toolkit and game inputs local. A successful test is not redistribution approval.
