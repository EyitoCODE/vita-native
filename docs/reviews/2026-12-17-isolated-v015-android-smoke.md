# Isolated v0.15 Android smoke test

**Passed the checks below. Not a production upgrade or release pass.**

- Source commit: 74574bf6120df195b27d1877e1864bb5fc444782.
- Device: Galaxy Tab S9, Android 16. Reused existing Android QA user 11; no new Android or Vita Native profiles. Left the tablet in QA.
- APK: dev.vitanative.v015reviewqa, v0.15.0, version code 25, ARM64, debug-signed.
- APK SHA-256: 755497b5f0bd7a83e9b2f64ec3eb9b67a9ded1e7196e807e1cff7e3067ca8402. Validated archive integrity, 16 KiB alignment, debug signature, the runtime-source sidecar hash, and installed APK hash. The bundled compiler script matched the checkout.
- Only the isolated QA package was installed, and only for QA user 11. The existing production package was not installed, upgraded, signed, or used in the checks. No personal saves or folders were linked.

## Observed on the tablet

| Check | Evidence |
| --- | --- |
| Fresh start | Opened setup from a cold start, deferred personal folder setup, and reached the library. |
| Region filter | Europe showed Gravity Rush PCSF00024 and excluded PCSA00011. The unfiltered view showed both exact IDs with distinct region labels. Neither game was launched. |
| Save ZIP transfer | Created a disposable Muramasa save, backed it up, and used Export an existing backup through Android Downloads. Changed only the disposable input, re-imported that exported ZIP through the Android picker, and found the before-import safety copy. The restored save SHA-256 matched the initial save exactly: be8869beb1625b503cf7e48e7dc168f6aad51616ab2d627cb2f3a98c14407f72. Shell access to the exported document was blocked by Android, so no independent Downloads-file hash comparison was made. |
| Mapping conflict | Manual choice flagged Circle's existing assignment. Deliberately shared it with Cross and confirmed both appeared in the read-only review. An injected gamepad event for Square showed all three affected actions. Cancel preserved each binding, and restoring the test mapping to its inherited value removed the conflict. No physical controller was connected. |
| Cold and warm frontends | Targeted the isolated Activity with the exact Muramasa link from a cold start and again with the library already open. Both reached Muramasa build setup. No build or gameplay was started. |

## Still open

The production-signed upgrade needs a genuinely spare device: Android user separation does not isolate the version of the regular APK installed on a shared device. Device coverage of gameplay, a full native compile, physical controller reconnect or DualSense touch contacts, update staging on a removable drive, TalkBack and large text, and the other release-candidate scenarios in the test handoff is not implied by this smoke test. No release asset was uploaded, tagged or published.
