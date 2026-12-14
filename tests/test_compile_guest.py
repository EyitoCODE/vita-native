import importlib.util
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch


ASSET = Path(__file__).resolve().parents[1] / "app/src/main/assets/build/compile_guest.py"
SPEC = importlib.util.spec_from_file_location("compile_guest", ASSET)
GUEST = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(GUEST)


class DispatcherTest(unittest.TestCase):
    @unittest.skipUnless(shutil.which("cc"), "requires a host C compiler")
    def test_large_lookup_keeps_exact_addresses(self):
        with tempfile.TemporaryDirectory() as scratch:
            workspace = Path(scratch)
            original = workspace / "game.c"
            indexed = workspace / "indexed.c"
            addresses = [0x81000000 + i * 4 + 4096 * (i // 1024) for i in range(8192)]
            source = ("#include <assert.h>\n#include <stdint.h>\n"
                      "typedef void (*GuestFn)(void);\n"
                      "void fn_100(void) {}\nvoid fn_200(void) {}\n"
                      "GuestFn recomp_lookup(uint32_t a) {\n\tswitch (a) {\n")
            source += "".join(f"\tcase 0x{address:x}u: return fn_{100 + i % 2 * 100};\n"
                              for i, address in reversed(list(enumerate(addresses))))
            source += "\tdefault: return 0;\n\t}\n}\n"
            source += "int main(void) {\n"
            for i in (0, 1023, 1024, 1025, len(addresses) - 1):
                source += f"assert(recomp_lookup({addresses[i]}u) == fn_{100 + i % 2 * 100});\n"
                source += f"assert(!recomp_lookup({addresses[i] + 1}u));\n"
            source += "assert(!recomp_lookup(0));\nassert(!recomp_lookup(UINT32_MAX));\nreturn 0;\n}\n"
            original.write_text(source, encoding="utf-8")
            self.assertEqual(GUEST.compact_lookup(original, indexed), indexed)
            executable = workspace / "test-lookup"
            subprocess.run(["cc", "-O2", indexed, "-o", executable], check=True)
            subprocess.run([executable], check=True)

    def test_unrecognized_dispatch_is_left_unchanged(self):
        with tempfile.TemporaryDirectory() as scratch:
            original = Path(scratch) / "game.c"
            indexed = Path(scratch) / "indexed.c"
            original.write_text("int a;", encoding="utf-8")
            self.assertEqual(GUEST.compact_lookup(original, indexed), original)
            self.assertFalse(indexed.exists())


class CompilerQueueTest(unittest.TestCase):
    def test_free_worker_starts_next_file_before_slow_worker_finishes(self):
        with tempfile.TemporaryDirectory() as scratch:
            workspace = Path(scratch)
            fixture = workspace / "compiler.py"
            fixture.write_text("""
from pathlib import Path
import sys
import time

_, _, source, _, output = sys.argv
path = Path(source)
marker = path.with_name("refilled")
if path.stem == "slow":
    deadline = time.monotonic() + 5
    while not marker.exists() and time.monotonic() < deadline:
        time.sleep(0.02)
    assert marker.exists(), "the queue waited for the slow worker"
elif path.stem == "third":
    marker.touch()
Path(output).touch()
""", encoding="utf-8")
            sources = [workspace / name for name in ("slow.c", "fast.c", "third.c")]
            for source in sources:
                source.touch()
            memory = 6 * 1024 * GUEST.MIB
            metrics = {}
            with patch.object(GUEST, "available_memory", return_value=memory):
                objects = GUEST.compile_objects(sources, workspace, [sys.executable, str(fixture)], 2, memory, metrics)
            self.assertEqual([path.name for path in objects], ["fast.o", "slow.o", "third.o"])
            self.assertEqual(metrics, {"compiled": 3, "peak_workers": 2})


if __name__ == "__main__":
    unittest.main()
