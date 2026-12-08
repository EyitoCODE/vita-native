#!/system/bin/sh
# Run the pinned Project Nativ analyzer and recompiler inside an Android build directory.
set -eu

if [ "$#" -ne 8 ]; then
    echo "Usage: generate_guest.sh <python> <nativ-source> <packs> <title-id> <expected-eboot-sha256> <decrypted-eboot.elf> <firmware-elf-dir> <work-dir>" >&2
    exit 2
fi
python=$1
nativ=$2
packs=$3
title=$4
expected_eboot=$5
eboot=$6
firmware=$7
work=$8
library="$work/library"
game="$library/decrypted/$title"
if [ ! -s "$nativ/decrypt/nidmap.tsv" ]; then
    echo "The Project Nativ import name database is missing from the build kit." >&2
    exit 1
fi
if [ -n "$expected_eboot" ] && [ "$expected_eboot" != "any" ]; then
    eboot_hash=$(sha256sum < "$eboot")
    if [ "${eboot_hash%% *}" != "$expected_eboot" ]; then
        echo "The decrypted executable does not match $title." >&2
        exit 1
    fi
fi
mkdir -p "$game/elf" "$work/tmp"
cp "$eboot" "$game/elf/eboot.bin.elf"
for module in libc libfios2 libgxm_es4 libgpu_es4; do
    cp "$firmware/$module.suprx.elf" "$game/elf/"
done
ATIV_DUMP="$library" ATIV_PACKS="$packs" TMPDIR="$work/tmp"
export ATIV_DUMP ATIV_PACKS TMPDIR

echo "Analyzing $title"
"$python" -B "$nativ/pipeline/vitarecomp.py" analyze "$title"
echo "Generating $title native sources"
"$python" -B "$nativ/pipeline/vitarecomp.py" recompile "$title"
cp "$nativ/recompiler/rt.h" "$game/recomp/"
echo "Generated sources in $game/recomp"
