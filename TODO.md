# Vita Native Feature Roadmap

- **Builder release checks** — Before release, verify PKG selection, linked packages, PFS folders, missing and incorrect licenses, low storage, cancellation and existing decrypted ZIP and folder imports together.
- **Single APK release coverage** — Use the final candidate on the Android 13 RP6 for upgrades, gameplay, audio, timing, setup, offline reports and mixed successful and failing DLC imports. Record Android 11, Android 12 and Mali separately as unverified until covered on compatible devices. Recheck affected flows if the candidate changes.
- **Game-specific follow-up** — Check WipEout 2048 PCSD00005 1.00 timing and investigate Ridge Racer independently. Identify the codec used by missing FIFA 15 commentary before claiming a fix.
- **Broader game support** — Build more titles and regional editions from user-provided game files.
- **Graphics compatibility** — Improve frame pacing and rendering across Android GPU drivers, with per-game options for titles that need them.
- **Release candidate frame pacing** — Compare original frames, ZeroFG 2× and LSFG 2× in the same RP6 scene. Check Muramasa texture edges, frame times, motion artifacts, input latency, power, thermal throttling and fallback on unsupported devices.
- **Vita driver research** — Collect per-title results for the system driver and identified Turnip revisions. Record firmware, hardware, render settings and reproducible failures before considering title-specific driver changes.
- **Release coverage for new features** — Check update mismatch handling and clean fallback, package metadata, cached report badges, device and exit reports, cold and incremental builds, trophy profile isolation, rotating backups, controller swaps and touch cursors on the same final candidate.
- **Release checks for installed updates** — Back up saves first. Exercise fixed and generated profiles, internal storage and SD cards, insufficient space, cancellation, interruptions during the swap, storage reconnection and competing sessions. Confirm saves and DLC survive, older build archives are rejected after an asset-only update, and the new version launches.
- **Release checks for trophies** — Verify legacy default progress, switching between two profiles, missing trophy definitions and unlock persistence after relaunch on the release runtime.

## Future roadmap

- **PS5 DualSense touchpad** - Map the controller touchpad to either the Vita front touchscreen or rear touch panel, with a per-game setting and a controller shortcut to switch surfaces. Prototype USB and Bluetooth support on Android first; fall back to existing touch controls when touchpad input is unavailable.

- **Game shortcuts** — Verify home-screen pinning and copied Android intents on the final release candidate. Add frontend-specific exports where needed.
- **Frontend integration** — Explore ES-DE, Daijishō and Beacon launch formats.
- **Performance profiles** — Measure battery saver, balanced, performance and custom settings on the final release candidate.
- **Save states** — Investigate restoring complete runtime snapshots.
- **Wireless multiplayer** — Investigate local ad-hoc and compatible networking.
