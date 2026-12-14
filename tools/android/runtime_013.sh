#!/usr/bin/env bash
# From repository root on Linux, use absolute paths:
# bash tools/android/runtime_013.sh TOOLCHAIN BASE_ARCHIVE NEW_OUTPUT PUBLIC_APK
# Both baseline files come from EyitoCODE/vita-native v0.12.0.
# Use NDK r30 30.0.16248370, SDL 3.4.16 and zlib 1.3.1.
# For dependency revisions see docs/third-party.md. Run tools/build_lsfg.sh
# afterwards with the same output directory as described in docs/building.md.
set -euo pipefail
workspace="$PWD"
original=$(realpath "$1")
base=$(realpath "$2")
out=$(realpath -m "$3")
apk=$(realpath "$4")
echo "03e4ed392efc6751880a9bfca73c228d30575eac9739d56c859cc66f01b3d70f  $base" | sha256sum -c -
echo "a85ae58e34467fc3294c5dbdb261c0bd2e499f2da285cbbb12e6a402bf012da7  $apk" | sha256sum -c -
mkdir "$out"
work=$(mktemp -d /var/tmp/vita013.XXXXXX)
printf '%s\n' "$work" > "$out/work-dir.txt"
tar -xzf "$base" -C "$work"
git -C "$work/nativ" apply --ignore-space-change "$workspace/tools/android/android_frame_rates.patch"
PYTHONPATH="$workspace/tools" python3 -c 'from pathlib import Path; import sys,split_android_runtime as r; root=Path(sys.argv[1]); r.improve_audio(root); r.profile_trophies(root); r.frame_stats(root); r.padded_views(root); r.shader_archive(root)' "$work/nativ/runtime"
toolchain="$work/toolchain"
abi="$toolchain/arm64-v8a"
mkdir -p "$abi"
ln -s "$original/bin" "$toolchain/bin"
ln -s "$original/ndk" "$toolchain/ndk"
ln -s "$original/arm64-v8a/SDL3" "$abi/SDL3"
ln -s "$original/arm64-v8a/zlib" "$abi/zlib"
llvm="$original/ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
cc="$toolchain/bin/arm64-v8a-cc"
tar -xJf "$work/dependencies/ffmpeg-7.1.6.tar.xz" -C "$work"
cd "$work/ffmpeg-7.1.6"
./configure --prefix="$abi/ffmpeg" --enable-cross-compile --target-os=android --arch=aarch64 \
  --cc="$cc" --cxx="$toolchain/bin/arm64-v8a-c++" --ar="$llvm/llvm-ar" \
  --ranlib="$llvm/llvm-ranlib" --nm="$llvm/llvm-nm" --strip="$llvm/llvm-strip" \
  --enable-static --disable-shared --enable-pic --disable-everything --disable-programs --disable-doc \
  --disable-network --disable-autodetect --disable-avdevice --disable-avformat --disable-swscale \
  --disable-swresample --disable-avfilter --disable-debug --enable-decoder=h264 --enable-parser=h264 \
  --enable-parser=hevc --enable-decoder=aac --extra-cflags=-fvisibility=hidden > "$out/ffmpeg-configure.log" 2>&1
make -j"6" > "$out/ffmpeg-build.log" 2>&1
make install >> "$out/ffmpeg-build.log" 2>&1
"$cc" -O2 -fPIC -I. -c "$work/nativ/runtime/platform/ffmpeg/rawdec.c" -o rawdec.o
"$llvm/llvm-ar" rcs "$abi/ffmpeg/lib/libnativ_rawdec.a" rawdec.o
cd "$work"
touch "$work/game.c" "$work/game.h"
TARGET=android-arm64 ATIV_ANDROID_TOOLCHAIN="$toolchain" VITANATIVE_SPLIT_DIR="$work/split" \
  python3 "$work/nativ/runtime/build.py" "$work/game" "$work/libmain.so" > "$out/native-build.log" 2>&1
# Only the split host is used. No game input is required.
python3 - "$apk" "$out" <<'PY'
from pathlib import Path
import sys, zipfile
out = Path(sys.argv[2])
with zipfile.ZipFile(sys.argv[1]) as apk:
    for lib in ('libSDL3', 'libhook_impl', 'libmain_hook', 'libnativ_vulkan'):
        (out / (lib + '.so')).write_bytes(apk.read('lib/arm64-v8a/' + lib + '.so'))
    for name in apk.namelist():
        if name.startswith('assets/licenses/') and not name.endswith('/'):
            dest = out / Path(name).relative_to('assets')
            dest.parent.mkdir(parents=True, exist_ok=True)
            dest.write_bytes(apk.read(name))
PY
cp "$work/split/libmain.so" "$out/"
grep -aq 'VITA_NATIVE_FPS_CONTROL' "$out/libmain.so"
echo 'Rebuilt the Android FPS runtime'
