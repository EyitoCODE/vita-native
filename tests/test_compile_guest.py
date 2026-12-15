import importlib.util
import os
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


class WorkerAuditTest(unittest.TestCase):
    def measure(self, cap, memory_values):
        class Fixture:
            def __init__(self, *args):
                self.done = False

            def poll(self):
                return 0 if self.done else None

            def kill(self):
                self.done = True

            def wait(self):
                return self.poll()

        running = []
        now = 0
        memory = iter(memory_values)

        def make_process(*args):
            item = Fixture()
            running.append(item)
            return item

        def sleep(_):
            nonlocal now
            now += 100_000_000
            for item in running:
                item.done = True

        with tempfile.TemporaryDirectory() as tmp, patch.dict(os.environ, {"VITA_QA_WORKER_CAP": cap}):
            workspace = Path(tmp)
            files = [workspace / f"{i}.c" for i in range(4)]
            for source in files:
                source.touch()
            metrics = {}
            with patch.object(GUEST, "available_memory", side_effect=lambda: next(memory, 2600) * GUEST.MIB):
                with patch.object(GUEST.subprocess, "Popen", side_effect=make_process):
                    with patch.object(GUEST.time, "sleep", side_effect=sleep):
                        with patch.object(GUEST.time, "monotonic_ns", side_effect=lambda: now):
                            GUEST.compile_objects(files, workspace, [], 4, 2600 * GUEST.MIB, metrics)
            return metrics

    def test_caps_and_invalid_input(self):
        self.assertEqual(self.measure("2", [])["peak_workers"], 2)
        self.assertEqual(self.measure("3", [])["peak_workers"], 3)
        self.assertEqual(self.measure("4", []), {"compiled": 4, "peak_workers": 4})

    def test_memory_gates_are_independent_and_exclusive(self):
        fixed = self.measure("3", [2100])["worker_audit"]  # budget 564 MiB, two 256 MiB jobs
        live = self.measure("3", [2600, 2600, 2600, 1750])["worker_audit"]
        both = self.measure("3", [2100, 2600, 2600, 1750])["worker_audit"]
        self.assertIn("peak=2 ", fixed)
        self.assertIn("budget_wait_ms=100 live_wait_ms=0 both_wait_ms=0", fixed)
        self.assertIn("budget_wait_ms=0 live_wait_ms=100 both_wait_ms=0", live)
        self.assertIn("budget_wait_ms=0 live_wait_ms=0 both_wait_ms=100", both)

    def test_unknown_memory_is_not_a_sample(self):
        info = self.measure("3", [0]*5)["worker_audit"]
        self.assertIn("min_free_mib=0 known_free=0 missing=5", info)


class ThermalGateTest(unittest.TestCase):
    def test_moderate_caps_and_severe_holds_until_stable_cool(self):
        with tempfile.TemporaryDirectory() as tmp:
            status = Path(tmp) / "thermal-status"
            gate = GUEST.ThermalGate(status)
            status.write_bytes(b"0")
            self.assertEqual(gate.limit(3, 0), 3)
            status.write_bytes(b"2")
            self.assertEqual(gate.limit(3, 1), 1)
            status.write_bytes(b"3")
            self.assertEqual(gate.limit(3, 2), 0)
            status.write_bytes(b"2")  # Do not immediately recover into a moderate state.
            self.assertEqual(gate.limit(3, 3), 0)
            status.write_bytes(b"1")
            self.assertEqual(gate.limit(3, 4), 0)
            self.assertEqual(gate.limit(3, 18), 0)
            self.assertEqual(gate.limit(3, 19), 3)

    def test_invalid_sample_cannot_clear_heat_state(self):
        with tempfile.TemporaryDirectory() as tmp:
            status = Path(tmp) / "thermal-status"
            gate = GUEST.ThermalGate(status)
            self.assertEqual(GUEST.ThermalGate(None).limit(2, 0), 2)
            self.assertEqual(gate.limit(2, 0), 2)
            status.write_bytes(b"3")
            self.assertEqual(gate.limit(2, 1), 0)
            status.write_bytes(b"0")
            self.assertEqual(gate.limit(2, 2), 0)
            status.write_bytes(b"99")
            self.assertEqual(gate.limit(2, 17), 0)
            status.write_bytes(b"0")
            self.assertEqual(gate.limit(2, 18), 0)
            self.assertEqual(gate.limit(2, 33), 2)


if __name__ == "__main__":
    unittest.main()
