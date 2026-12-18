import json
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[1]


class TouchInputTests(unittest.TestCase):
    def test_android_schema_uses_matching_input_values(self):
        schema = json.loads((ROOT / "app/src/main/assets/runtime-options.json").read_text(encoding="utf-8"))
        mode = next(option for option in schema["options"] if option["key"] == "input_mode")
        self.assertEqual(["auto", "touch", "pad", "kbm"], mode["values"])
        self.assertEqual("Touch", mode["labels"][1])
        self.assertEqual("auto", mode["default"])

    @unittest.skipUnless(shutil.which("cc"), "requires a host C compiler")
    def test_touch_routing_and_button_policy(self):
        c_program = r"""
#include <assert.h>
#include "vitanative_touch_input.h"
int main(void) {
    assert(vn_touch_mode("touch", 0) == VN_TOUCH_SELECTED);
    assert(vn_touch_mode("auto", 0) == VN_TOUCH_INACTIVE);
    assert(vn_touch_mode("auto", 1) == VN_TOUCH_AUTOMATIC);
    assert(vn_touch_mode("pad", 1) == VN_TOUCH_INACTIVE);
    assert(vn_touch_mode("kbm", 1) == VN_TOUCH_INACTIVE);
    assert(vn_touch_buttons(VN_TOUCH_SELECTED, 0, 0));
    assert(vn_touch_buttons(VN_TOUCH_AUTOMATIC, 1, 0));
    assert(!vn_touch_buttons(VN_TOUCH_AUTOMATIC, 0, 0));
    assert(vn_touch_buttons(VN_TOUCH_INACTIVE, 0, 1));
    assert(!vn_touch_buttons(VN_TOUCH_INACTIVE, 0, 0));
}
"""
        with tempfile.TemporaryDirectory() as work:
            source, executable = Path(work) / "check.c", Path(work) / "check"
            source.write_text(c_program, encoding="ascii")
            subprocess.run(["cc", "-std=c11", "-Wall", "-Wextra", "-Werror",
                            "-I", str(ROOT / "tools/android"), str(source),
                            "-o", str(executable)], check=True)
            subprocess.run([str(executable)], check=True)


if __name__ == "__main__":
    unittest.main()
