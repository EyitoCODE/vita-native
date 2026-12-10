# Release dependency sources

Vita Native's source code is [GPL-2.0-or-later](../LICENSE). Dependencies retain their original licenses. The builder APK carries third-party license texts in `assets/licenses` and additional component notices in `assets/builder.zip`.

| Component | Source used for the Android release |
| --- | --- |
| Project Nativ runtime and Vita analysis tools | [nativ-SP at `93bf3631`](https://github.com/Luufen/nativ-SP/tree/93bf3631a779ec239e2b83d6b92bc3b54a9053b6), with the Android integration and split-runtime changes described in the [build guide](building.md). |
| SDL | [SDL 3.4.16](https://github.com/libsdl-org/SDL/tree/release-3.4.16) |
| FFmpeg and zlib | [FFmpeg 7.1.6](https://ffmpeg.org/releases/ffmpeg-7.1.6.tar.xz) and [zlib 1.3.1](https://zlib.net/fossils/zlib-1.3.1.tar.gz) |
| GPU helpers | [libadrenotools at `8fae8ce`](https://github.com/bylaws/libadrenotools/tree/8fae8ce254dfc1344527e05301e43f37dea2df80) and [liblinkernsbypass at `aa39758`](https://github.com/bylaws/liblinkernsbypass/tree/aa3975893d83ef1bc84c321ec60c65fbf1287887) |
| Embedded Python and disassembler | [CPython 3.14.11](https://www.python.org/downloads/release/python-31411/) for Android ARM64 and [Capstone 5.0.9](https://github.com/capstone-engine/capstone/tree/5.0.9) |
| On-device firmware preparation | [PyCryptodome 3.23.0](https://github.com/Legrandin/pycryptodome/tree/v3.23.0), cross-compiled with `tools/android/build_firmware_crypto.py`. Its license is included in the firmware-enabled toolkit. |
| Android compiler kit | [Zig 0.15.2](https://github.com/ziglang/zig/tree/0.15.2) and open-source compiler headers, builtins, and sysroot components from [Android NDK r30](https://developer.android.com/ndk/downloads) |

The runtime source archive includes the patched runtime and its native build scripts, plus the corresponding SDL, FFmpeg, zlib, and GPU-helper source archives. The repository contains the Android launcher, the toolkit packaging script, the Android integration patches, and the embedded Python launcher source.
