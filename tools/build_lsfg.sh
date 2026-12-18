#!/bin/bash
# Run from repository root with an Android NDK and an initialized LSFG-Android checkout.
set -euo pipefail
src=$(realpath "$1")
out=$(realpath "$2")
work=${3:-$(mktemp -d)}
zero=$(realpath "${ZEROFG_ROOT:-build/zero-ref}")
if [[ ! -f "$zero/include/zerofg/zerofg.h" ]]; then
    echo "Set ZEROFG_ROOT to the pinned ZeroFG checkout. See docs/building.md." >&2
    exit 1
fi
mkdir -p "$work/source"
require_revision() {
    if [[ "$(git -C "$1" rev-parse HEAD)" != "$2" ]]; then
        echo "Expected revision $2 in $1. See docs/building.md." >&2
        exit 1
    fi
}
require_revision "$src" da867e918d65289ceb38f75e354b197dc08ffd29
require_revision "$zero" 2d15f6e935aae056fabb57a8fde196475fb92a77
cp -R "$src/LSFG-Android-Application/app/src/main/cpp/." "$work/source/"
sed -i "s|^set(LSFG_ROOT .*|set(LSFG_ROOT \"$src/lsfg-vk-android\")|" "$work/source/CMakeLists.txt"
python3 "$(dirname "$0")/lsfg_surface.py" "$work/source/lsfg_render_loop.cpp"
python3 "$(dirname "$0")/zero_surface.py" "$work/source"
cp "$(dirname "$0")/android/zero_bridge.hpp" "$work/source/"
cp "$(dirname "$0")/android/adaptive_frames.hpp" "$work/source/"
cat >> "$work/source/CMakeLists.txt" <<'CMAKE'

set(ZEROFG_PREBUILT_SHADERS ON CACHE STRING "" FORCE)
set(ZEROFG_VULKAN_HEADERS_DIR "${CMAKE_SYSROOT}/usr/include" CACHE PATH "" FORCE)
add_subdirectory("${VITA_ZEROFG}" "${CMAKE_BINARY_DIR}/zero" EXCLUDE_FROM_ALL)
target_link_libraries(lsfg-android PRIVATE zerofg::zerofg)
CMAKE
cmake -S "$work/source" -B "$work" -G Ninja \
  -DVITA_ZEROFG="$zero" \
  -DCMAKE_TOOLCHAIN_FILE="${ANDROID_NDK_ROOT:?}/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-30 -DANDROID_STL=c++_static \
  -DCMAKE_BUILD_TYPE=Release -DCMAKE_CXX_FLAGS="-fvisibility=hidden -fvisibility-inlines-hidden" \
  -DCMAKE_SHARED_LINKER_FLAGS="-Wl,--gc-sections,--icf=safe,-z,max-page-size=16384"
cmake --build "$work" --target lsfg-android -j 6
strip_tool=$(sed -n 's/^CMAKE_STRIP:FILEPATH=//p' "$work/CMakeCache.txt")
if [[ -x "$strip_tool" ]]; then
    "$strip_tool" --strip-unneeded -o "$out/liblsfg-android.so" "$work/liblsfg-android.so"
else
    cp "$work/liblsfg-android.so" "$out/"
fi
mkdir -p "$out/licenses/lsfg"
mkdir -p "$out/licenses/zerofg"
cp "$zero/LICENSE" "$zero/LICENSE-GPL-2.0" "$zero/README.md" "$out/licenses/zerofg/"
for project in . LSFG-Android-Application lsfg-vk-android lsfg-vk-android/thirdparty/{dxbc,pe-parse,volk}; do
    dest="$out/licenses/lsfg/$project"
    mkdir -p "$dest"
    find "$src/$project" -maxdepth 1 -iname 'license*' -type f -exec cp {} "$dest/" \;
done
