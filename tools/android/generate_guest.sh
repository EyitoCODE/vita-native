#!/system/bin/sh
# Run the pinned Project Nativ analyzer and recompiler inside an Android build directory.
set -eu

if [ "$#" -ne 6 ]; then
    echo "Usage: generate_guest.sh <python> <nativ-source> <packs> <decrypted-eboot.elf> <firmware-elf-dir> <work-dir>" >&2
    exit 2
fi
python=$1
nativ=$2
packs=$3
eboot=$4
firmware=$5
work=$6
title=PCSE00240
library="$work/library"
game="$library/decrypted/$title"
if [ ! -s "$nativ/decrypt/nidmap.tsv" ]; then
    echo "The Project Nativ import name database is missing from the build kit." >&2
    exit 1
fi
expected_eboot=0302e49c64eaf0cff6fe1e0e1c0b2e73dd839ac43c28751c5532dc513e36b05a
eboot_hash=$(sha256sum < "$eboot")
if [ "${eboot_hash%% *}" != "$expected_eboot" ]; then
    echo "The decrypted executable must match Muramasa Rebirth US 1.00." >&2
    exit 1
fi
mkdir -p "$game/elf" "$work/tmp"
cp "$eboot" "$game/elf/eboot.bin.elf"
for module in libc libfios2 libgxm_es4 libgpu_es4; do
    cp "$firmware/$module.suprx.elf" "$game/elf/"
done
ATIV_DUMP="$library" ATIV_PACKS="$packs" TMPDIR="$work/tmp"
export ATIV_DUMP ATIV_PACKS TMPDIR

echo "Analyzing Muramasa Rebirth"
"$python" -B "$nativ/pipeline/vitarecomp.py" analyze "$title"
echo "Generating Muramasa native sources"
"$python" -B "$nativ/pipeline/vitarecomp.py" recompile "$title"
cp "$nativ/recompiler/rt.h" "$game/recomp/"
echo "Generated sources in $game/recomp"
