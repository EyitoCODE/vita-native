# 2026-12-17: RP6 signed v0.15 recovery test

**Passed:** The corrected, production-signed v0.15.0 (code 25) restored Play for the existing stock Muramasa build on Retroid Pocket 6 (Android 13). The native activity rendered the publisher splash and game intro without recompiling. The per-game Controller override survived, the linked Vita3K User 00 remained readable without importing, and all three exported save files matched v0.14 byte for byte before game launch.

## Test sequence

1. Installed the archived signed v0.14.0 (code 24) over the existing v0.13.0 on the RP6. Confirmed Muramasa Play and exported a verified baseline save ZIP.
2. Installed the first v0.15.0 build over v0.14.0. Saves, the Controller override, and the folder link survived, but Muramasa incorrectly showed “Needs a build”: the candidate selected the QA name `libvitanative_pcse00240.so` rather than v0.14's stock `libvitanative_muramasa.so`.
3. Installed the corrected v0.15.0 over the first v0.15.0, keeping app data. The corrected production profile and packaging guard (commit `ec22204`) preserve the stock module name. Verified the installed APK hash, library Play, save-file hashes, and native launch. No uninstall, data clear, rebuild, or Vita3K save import.

## Artifact and test evidence

- Corrected signed APK SHA-256: `4f97af7b7dc958a85a6c43b0375036526e06043c67af933c8301d2bef84df0d6`. APK v3 signature verified against the archived release certificate; 16 KiB alignment and production package identity verified.
- Superseded APK with the module regression (do not use): `a71f022e03bcf660264ff4c40b89c13c9018e7c3bcc8c133432d4e42dbe38404`.
- Canonical save-file manifest SHA-256 (v0.14 and both v0.15 exports): `284bca404c7e677cb87bf7dce9e6c8e2b27ee284a7ac5bd2ab0a05f53f54d7f2`.
- Corrected PC checks: 35 Java host suites passed; 73 Python tests passed, 3 expected skips.

**Still open:** A direct v0.14.0 → exact corrected APK rehearsal, the live in-app updater, and in-game save-slot loading were not tested. This verifies in-place recovery of an existing install, not the full production release gate. No Tab S9 changes and no publication.
