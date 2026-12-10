#!/system/bin/sh
set -eu

python=$1
tools=$2
pup=$3
output=$4
unpacked=$5
export PYTHONPATH="$PYTHONPATH:$tools/nativ/decrypt"
# Vita Native validates the official update or all four system modules before running this extractor.
if [ -d "$pup" ]; then
    for name in libc libfios2 libgxm_es4 libgpu_es4; do
        "$python" -B -m vitadecrypt.sce_self "$pup/$name.suprx" "$output/$name.suprx.elf"
    done
    exit
fi
"$python" -B -m vitadecrypt.pup "$pup" "$unpacked"
for name in libc libfios2; do
    cp "$unpacked/vs0/sys/external/$name.suprx.elf" "$output/"
done
for name in libscemp4 libpvf libSceFt2; do
    module="$unpacked/vs0/sys/external/$name.suprx.elf"
    [ ! -f "$module" ] || cp "$module" "$output/"
done
for name in libgxm_es4 libgpu_es4; do
    cp "$unpacked/os0/us/$name.suprx.elf" "$output/"
done
