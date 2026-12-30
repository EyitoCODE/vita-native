# Release dependency sources

> **Version scope** — This historical index describes the v0.15.0 source preview. The v0.15.29 runtime uses [FFmpeg 7.1.1](https://ffmpeg.org/releases/ffmpeg-7.1.1.tar.xz). Its firmware and compatible PKG tools have separate source and notice requirements. The matching runtime source, component notices and partial application source materials accompany the APK; complete corresponding source and standalone production packaging inputs are not established by this index.

Vita Native's source code is [GPL-2.0-or-later](../LICENSE). Dependencies retain their original licenses. The builder APK carries third-party license texts in `assets/licenses` and additional component notices in `assets/builder.zip`.

| Component | Source referenced by the v0.15.0 preview |
| --- | --- |
| Optional ZeroFG interpolation | [ZeroFG at 2d15f6e9](https://github.com/hy300leosquizz-ctrl/ZeroFG/tree/2d15f6e935aae056fabb57a8fde196475fb92a77), Apache-2.0 OR GPL-2.0-or-later. The integration uses the core library and its prebuilt shaders. |
| Project Nativ runtime and Vita analysis tools | [nativ-SP at `93bf3631`](https://github.com/Luufen/nativ-SP/tree/93bf3631a779ec239e2b83d6b92bc3b54a9053b6), with the Android integration and split-runtime changes described in the [build guide](building.md). |
| SDL | [SDL 3.4.16](https://github.com/libsdl-org/SDL/tree/release-3.4.16) |
| FFmpeg and zlib | [FFmpeg 7.1.6](https://ffmpeg.org/releases/ffmpeg-7.1.6.tar.xz) and [zlib 1.3.1](https://zlib.net/fossils/zlib-1.3.1.tar.gz) |
| GPU helpers | [libadrenotools at `8fae8ce`](https://github.com/bylaws/libadrenotools/tree/8fae8ce254dfc1344527e05301e43f37dea2df80) and [liblinkernsbypass at `aa39758`](https://github.com/bylaws/liblinkernsbypass/tree/aa3975893d83ef1bc84c321ec60c65fbf1287887) |
| Embedded Python and disassembler | [CPython 3.14.11](https://www.python.org/downloads/release/python-31411/) for Android ARM64 and [Capstone 5.0.9](https://github.com/capstone-engine/capstone/tree/5.0.9) |
| On-device firmware preparation | [PyCryptodome 3.23.0](https://github.com/Legrandin/pycryptodome/tree/v3.23.0), cross-compiled with `tools/android/build_firmware_crypto.py`. Its license is included in the firmware-enabled toolkit. |
| Optional Android frame interpolation | [LSFG-Android](https://github.com/FrankBarretta/LSFG-Android/tree/da867e918d65289ceb38f75e354b197dc08ffd29), including the GPLv3 Android renderer, lsfg-vk-android, DXBC, volk and pe-parse. The [build guide](building.md#optional-built-in-frame-generation) lists the pinned sources. Include corresponding source and integration scripts with distributions. Users supply their own Lossless Scaling DLL. |
| Android compiler kit | [Zig 0.15.2](https://github.com/ziglang/zig/tree/0.15.2) and open-source compiler headers, builtins, and sysroot components from [Android NDK r30](https://developer.android.com/ndk/downloads) |

For each candidate, inventory the exact APK and nested tools. Match the shipped components to their corresponding source, build recipes, required relink materials, terms and notices. Record the runtime and toolkit provenance. Optional frame-generation components do not imply availability in the distributed APK. The [v0.15.0 production profile](releasing.md#0150-production-distribution-profile) describes the intended firmware-only scope.

The historical runtime source archive includes the patched runtime and its native build scripts, plus the corresponding SDL, FFmpeg, zlib, and GPU-helper source archives. The repository contains the Android launcher, the toolkit packaging script, the Android integration patches, and the embedded Python launcher source.
