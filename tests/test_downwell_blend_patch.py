"""Off-device regression for the Downwell-only blend-state override."""
from pathlib import Path
import shutil
import subprocess
from tempfile import TemporaryDirectory
import unittest

PATCH = Path(__file__).resolve().parents[1] / "tools/android/downwell_style_blend.patch"
HEADER = "runtime/gfx/vita_native_downwell_blend.h"


class DownwellBlendPatchTest(unittest.TestCase):
    def test_rule_is_applied_before_capture_and_gpu_dispatch(self):
        text = PATCH.read_text(encoding="utf-8")
        self.assertIn('fixed.blend.color_func = 1;', text)
        self.assertIn('\t\tdraw_body_fixed(&fixed);', text)
        self.assertIn('draw_body_fixed(const GfxDraw *d)', text)
        self.assertIn('gfxcap_draw(d)', text)
        self.assertIn(f"+++ b/{HEADER}", text)

    @unittest.skipUnless(shutil.which("cc"), "requires a C compiler")
    def test_only_the_captured_shader_and_blend_state_are_selected(self):
        lines = PATCH.read_text(encoding="utf-8").split("+++ b/" + HEADER + "\n", 1)[1].splitlines()
        header = "\n".join(line[1:] for line in lines if line.startswith("+"))
        fixture = r"""
#include <assert.h>
#include "vita_native_downwell_blend.h"
#define VP 0x036b92b5u
#define FP 0x548998edu
int main(void) {
    GfxBlend good = {1, 15, 0, 1, 4, 5, 4, 5}, changed = good;
    assert(vita_downwell_style_blend("PCSE00873", &good, VP, 418, FP, 299));
    assert(!vita_downwell_style_blend("PCSB00952", &good, VP, 418, FP, 299));
    assert(!vita_downwell_style_blend("PCSE00240", &good, VP, 418, FP, 299));
    assert(!vita_downwell_style_blend(0, &good, VP, 418, FP, 299));
    assert(!vita_downwell_style_blend("PCSE00873", &good, VP, 418, FP + 1, 299));
    assert(!vita_downwell_style_blend("PCSE00873", &good, VP, 419, FP, 299));
    changed.alpha_func = 0;
    assert(!vita_downwell_style_blend("PCSE00873", &changed, VP, 418, FP, 299));
    changed = good; changed.mask = 1; changed.color_src = 0; changed.color_dst = 1;
    assert(!vita_downwell_style_blend("PCSE00873", &changed, VP, 418, FP, 299));
    changed = good; changed.alpha_dst = 0;
    assert(!vita_downwell_style_blend("PCSE00873", &changed, VP, 418, FP, 299));
    changed = good; changed.color_func = 1;
    assert(!vita_downwell_style_blend("PCSE00873", &changed, VP, 418, FP, 299));
}
"""
        stub = ("#include <stdint.h>\n"
                "typedef struct { int present; uint8_t mask, color_func, alpha_func, "
                "color_src, color_dst, alpha_src, alpha_dst; } GfxBlend;\n")
        with TemporaryDirectory() as directory:
            root = Path(directory)
            (root / "gfx.h").write_text(stub, encoding="ascii")
            (root / "vita_native_downwell_blend.h").write_text(header, encoding="ascii")
            (root / "guard.c").write_text(fixture, encoding="ascii")
            subprocess.run(["cc", "-Wall", "-Wextra", "-Werror", "guard.c", "-o", "guard"], cwd=root, check=True)
            subprocess.run([str(root / "guard")], check=True)


if __name__ == "__main__":
    unittest.main()
