#!/system/bin/sh
# Compile Project Nativ's generated C with ARM64 Zig and the Android 29 NDK headers/stubs.
set -eu

if [ "$#" -ne 6 ]; then
    echo "Usage: compile_guest.sh <zig> <ndk-kit> <generated-source> <libmain.so> <guest-soname> <output-dir>" >&2
    exit 2
fi
zig=$1
kit=$2
source=$3
runtime=$4
guest=$5
destination=$6
target=aarch64-linux-android29
mkdir -p "$destination"
work=$(mktemp -d "$destination/.compile-XXXXXX")
trap 'rm -f "$work"/*.o "$work/$guest"; rmdir "$work"' EXIT

compile() {
    input=$1
    name=${input##*/}
    "$zig" clang -target "$target" -O2 -w -fPIC -ffp-contract=off -mno-outline-atomics \
        -DRECOMP_GUEST_CODE -nostdinc -isystem "$kit/clang/include" \
        -isystem "$kit/sysroot/usr/include/aarch64-linux-android" \
        -isystem "$kit/sysroot/usr/include" -I "$source" \
        -c "$input" -o "$work/${name%.c}.o"
    echo "Compiled $name"
}

set --
for input in "$source"/game.c "$source"/game_part*.c "$source"/mod_*.c "$source"/guest_module.c; do
    [ -f "$input" ] || continue
    compile "$input" &
    set -- "$@" "$!"
    if [ "$#" -eq 3 ]; then
        failed=0
        for pid do wait "$pid" || failed=1; done
        [ "$failed" -eq 0 ] || exit 1
        set --
    fi
done
failed=0
for pid do wait "$pid" || failed=1; done
[ "$failed" -eq 0 ] || exit 1

api="$kit/sysroot/usr/lib/aarch64-linux-android/29"
"$zig" ld.lld -shared --no-undefined -Bsymbolic-functions -z max-page-size=16384 \
    -soname "$guest" --version-script="$source/guest_module.map" -o "$work/$guest" \
    "$api/crtbegin_so.o" "$work"/*.o "$runtime" "$kit/clang/builtins.a" \
    "$api/libm.so" "$api/libdl.so" "$api/libc.so" "$api/crtend_so.o"
mv -f "$work/$guest" "$destination/$guest"
echo "Built $destination/$guest"
