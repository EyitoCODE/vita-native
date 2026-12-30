import errno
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


class ConservativeGuestOptimizationTest(unittest.TestCase):
    def test_threshold_counts_one_function_including_the_last(self):
        command = ["zig", "clang", "-O2", "-DRECOMP_GUEST_CODE"]
        with tempfile.TemporaryDirectory() as tmp:
            part = Path(tmp) / "game_part0.c"
            for prefix in (b"", b"__attribute__((hot)) "):
                head = prefix + b"void fn_81001234(Cpu *c) {\n"
                for size in (249999, 250000, 250001):
                    fn = head + b" " * (size - len(head) - 2) + b"}\n"
                    for tail in (b"", b"void fn_81002222(Cpu *c) {\n}\n"):
                        with self.subTest(size=size, hot=bool(prefix), last=not tail):
                            part.write_bytes(fn + tail)
                            self.assertEqual(GUEST.conservative_guest_flags(part, command),
                                             ["-O1"] if size >= 250000 else [])
                            self.assertEqual(GUEST.conservative_guest_flags(part, command + ["-flto=thin"]),
                                             ["-O1", "-fno-lto"] if size >= 250000 else [])

    def test_rejects_missing_generated_part_before_compilation(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for name in ("game.c", "game.h", "rt.h", "guest_module.c", "guest_module.h",
                         "guest_module.map", "game_part0.c", "game_part2.c"):
                (root / name).write_bytes(b"/* fixture */")
            with self.assertRaisesRegex(RuntimeError, "not consecutive"):
                GUEST.generated_sources(root)

    def test_content_based_limit_and_thin_lto(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            big = root / "game_part28.c"
            module = root / "mod_libc_part1.c"
            small = root / "game_part1.c"
            ordinary = root / "helper.c"
            start = b"void fn_81001234(Cpu *c) {\n"
            hot = b"__attribute__((hot)) void fn_81001234(Cpu *c) {\n"
            payload = b"x" * GUEST.LARGE_GUEST_FUNCTION_BYTES
            big.write_bytes(start + payload + b"\n}\n")
            module.write_bytes(hot + payload + b"\n}\n")
            ordinary.write_bytes(start + payload + b"\n}\n")
            small.write_bytes((start + b"x" * 1000 + b"\n}\n") * 300)
            command = ["zig", "clang", "-O2", "-DRECOMP_GUEST_CODE"]
            self.assertEqual(GUEST.conservative_guest_flags(big, command), ["-O1"])
            self.assertEqual(GUEST.conservative_guest_flags(module, command), ["-O1"])
            self.assertEqual(GUEST.conservative_guest_flags(big, command + ["-flto=thin"]), ["-O1", "-fno-lto"])
            self.assertEqual(GUEST.conservative_guest_flags(small, command), [])
            self.assertEqual(GUEST.conservative_guest_flags(ordinary, command), [])
            self.assertEqual(GUEST.conservative_guest_flags(big, ["zig", "clang", "-O2"]), [])

    def test_only_affected_old_cache_entry_is_invalidated(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            kit, source, cache = (root / n for n in ("kit", "src", "cache"))
            for d in (kit, source, cache):
                d.mkdir()
            (kit / ".toolchain-sha256").write_bytes(b"a" * 64)
            large, small = source / "game_part0.c", source / "game_part1.c"
            header = b"void fn_81001234(Cpu *c) {\n"
            large.write_bytes(header + b"x" * GUEST.LARGE_GUEST_FUNCTION_BYTES)
            small.write_bytes(header + b"x" * 100)
            units = [large, small]
            command = ["zig", "clang", "-O2", "-DRECOMP_GUEST_CODE"]
            def compile_fixture(pending, work, command, cpu_count, memory, metrics):
                outputs = []
                for unit in pending:
                    path = work / (unit.stem + ".o")
                    path.write_bytes(unit.name.encode() + b":" + " ".join(
                        GUEST.conservative_guest_flags(unit, command)).encode())
                    outputs.append(path)
                metrics["compiled"] = len(outputs)
                return outputs
            with patch.object(GUEST, "compile_objects", side_effect=compile_fixture), patch.object(
                    GUEST.shutil, "disk_usage", return_value=shutil._ntuple_diskusage(8<<30, 0, 8<<30)):
                def run_mode(name):
                    work = root / name
                    work.mkdir()
                    metrics = {}
                    objects = GUEST.incremental_with_cache(str(cache), units, work, command, 2, 4<<30, kit, source, metrics)
                    return metrics, [o.read_bytes() for o in objects]
                with patch.object(GUEST, "conservative_guest_flags", return_value=[]):
                    old, _ = run_mode("old")
                fixed, outputs = run_mode("fixed")
                warm, repeated = run_mode("warm")
                self.assertEqual((old["cache_hits"], old["compiled"]), (0, 2))
                self.assertEqual((fixed["cache_hits"], fixed["compiled"]), (1, 1))
                self.assertEqual((warm["cache_hits"], warm["compiled"]), (2, 0))
                self.assertIn(b"game_part0.c:-O1", outputs)
                self.assertEqual(outputs, repeated)


class CacheCleanupLockTest(unittest.TestCase):
    @unittest.skipUnless(os.name == "posix", "requires POSIX record locks")
    def test_cleanup_lock_blocks_cache_access_in_another_process(self):
        with tempfile.TemporaryDirectory() as tmp:
            lock = Path(tmp) / "guest-objects.access.lock"
            worker = ("import fcntl, sys; "
                      "f=open(sys.argv[1], 'w'); fcntl.lockf(f, fcntl.LOCK_EX); "
                      "print('locked', flush=True); sys.stdin.read(1)")
            args = ([], None, None, 1, 0, None, None)
            cache_path = str(Path(tmp) / "guest-objects")
            env = {"VITA_OBJECT_CACHE": cache_path, "VITA_OBJECT_CACHE_LOCK": str(lock)}
            with patch.dict(os.environ, env), patch.object(
                    GUEST, "incremental_with_cache", side_effect=lambda root, *a: root):
                with subprocess.Popen([sys.executable, "-c", worker, str(lock)], text=True,
                                      stdin=subprocess.PIPE, stdout=subprocess.PIPE) as owner:
                    try:
                        self.assertEqual(owner.stdout.readline().strip(), "locked")
                        self.assertIsNone(GUEST.incremental(*args))
                    finally:
                        owner.communicate(input="x", timeout=5)
                self.assertEqual(GUEST.incremental(*args), cache_path)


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


    @unittest.skipUnless(os.name == "posix", "requires POSIX child termination")
    def test_failing_compiler_reaps_other_worker_and_never_starts_pending_work(self):
        with tempfile.TemporaryDirectory() as scratch:
            work = Path(scratch)
            compiler = work / "worker.py"
            compiler.write_text("""
import sys
import time
from pathlib import Path
source = Path(sys.argv[2])
if source.stem == "bad":
    deadline = time.monotonic() + 4
    while not source.with_name("sibling-started").exists():
        if time.monotonic() > deadline:
            sys.exit(29)
        time.sleep(.01)
    sys.exit(17)
if source.stem == "sibling":
    source.with_name("sibling-started").touch()
    time.sleep(5)
else:
    source.with_name("pending-started").touch()
""", encoding="utf-8")
            files = [work / (name + ".c") for name in ("bad", "sibling", "pending")]
            for source in files:
                source.touch()
            real_popen = subprocess.Popen
            children = []

            def record(*args, **kwargs):
                child = real_popen(*args, **kwargs)
                children.append(child)
                return child

            memory = 6 * 1024 * GUEST.MIB
            metrics = {}
            with patch.dict(os.environ, {"VITA_QA_WORKER_CAP": "0", "VITA_QA_COLD_PROFILE": "0",
                                         "VITA_COMPILER_CONTROL_FILE": ""}), patch.object(
                    GUEST, "available_memory", return_value=memory), patch.object(
                    GUEST.subprocess, "Popen", side_effect=record):
                with self.assertRaisesRegex(RuntimeError, r"Could not compile bad\.c \(exit 17\)"):
                    GUEST.compile_objects(files, work, [sys.executable, str(compiler)], 2, memory, metrics)
            self.assertEqual([child.poll() for child in children], [17, -9])
            self.assertFalse((work / "pending-started").exists())
            self.assertEqual(metrics, {})


class WorkerAuditTest(unittest.TestCase):
    def measure(self, cap, memory_values, profile="0", count=4):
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

        env = {"VITA_QA_WORKER_CAP": cap, "VITA_QA_COLD_PROFILE": profile, "VITA_QA_PEAK_MEMORY": "0"}
        with tempfile.TemporaryDirectory() as tmp, patch.dict(os.environ, env):
            workspace = Path(tmp)
            files = [workspace / f"fixture-private-name-{i}.c" for i in range(count)]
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

    def test_profile_is_opt_in_and_does_not_require_a_cap(self):
        self.assertEqual(self.measure("4", [], profile="yes"), {"compiled": 4, "peak_workers": 4})
        measured = self.measure("4", [2100], profile="1")
        self.assertEqual(measured["compiled"], 4)
        self.assertNotIn("worker_audit", measured)
        summary = measured["cold_profile"]
        self.assertIn("slots=4 peak=2 samples=4 omitted=0", summary)
        self.assertIn("occupied_slot_ms=400 pending_empty_slot_ms=200", summary)
        self.assertIn("budget_wait_ms=100 live_wait_ms=0 both_wait_ms=0 drain_wait_ms=100", summary)
        self.assertEqual(measured["cold_samples"], [(i, 0, 256, 100) for i in range(1, 5)])
        self.assertNotIn("fixture-private-name", str(measured))

    def test_profile_sample_count_is_bounded_without_dropping_work(self):
        measured = self.measure("", [], profile="1", count=130)
        self.assertEqual(measured["compiled"], 130)
        self.assertIn("samples=128 omitted=2", measured["cold_profile"])
        self.assertEqual(len(measured["cold_samples"]), 128)
        self.assertEqual(measured["cold_samples"][-1][0], 128)

    def test_profile_keeps_compiler_outputs_unchanged(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            src = root / "fixture.c"
            src.write_text("fixture input", encoding="ascii")
            command = [sys.executable, "-c",
                       "import pathlib, sys; pathlib.Path(sys.argv[4]).write_bytes(pathlib.Path(sys.argv[2]).read_bytes())"]
            artifacts = []
            for profile in ("0", "1"):
                work = root / profile
                work.mkdir()
                metrics = {}
                env = {"VITA_QA_WORKER_CAP": "", "VITA_QA_COLD_PROFILE": profile}
                with patch.dict(os.environ, env), patch.object(GUEST, "available_memory", return_value=3000 * GUEST.MIB):
                    outputs = GUEST.compile_objects([src], work, command, 2, 3000 * GUEST.MIB, metrics)
                artifacts.append(outputs[0].read_bytes())
                self.assertEqual("cold_profile" in metrics, profile == "1")
            self.assertEqual(artifacts, [b"fixture input", b"fixture input"])

    def test_unknown_memory_is_not_a_sample(self):
        info = self.measure("3", [0]*5)["worker_audit"]
        self.assertIn("min_free_mib=0 known_free=0 missing=5", info)


class CompilerPauseTest(unittest.TestCase):
    def test_wait_is_cooperative_and_resumes_after_marker_removal(self):
        with tempfile.TemporaryDirectory() as tmp:
            marker = Path(tmp) / "user-paused"
            marker.touch()
            with patch.dict(os.environ, {"VITA_BUILD_PAUSE_FILE": str(marker)}):
                control = GUEST.CompilerPause()
                with patch.object(GUEST.time, "sleep", side_effect=lambda _seconds: marker.unlink()) as sleep:
                    control.wait()
                    sleep.assert_called_once()
                self.assertFalse(control.requested())



class CompilerRssTest(unittest.TestCase):
    def process(self, proc, pid, parent, rss, hwm, children=b""):
        root = proc / str(pid)
        task = root / "task" / str(pid)
        task.mkdir(parents=True)
        (root / "status").write_bytes(
            f"Name:\tprivate-fixture\nPPid:\t{parent}\nVmRSS:\t{rss} kB\nVmHWM:\t{hwm} kB\n".encode())
        (task / "children").write_bytes(children)

    def test_includes_nested_processes_once_without_opening_unrelated_pids(self):
        with tempfile.TemporaryDirectory() as tmp:
            proc = Path(tmp)
            self.process(proc, 21, 20, 1024, 2048, b"22 23 ")
            self.process(proc, 22, 21, 3072, 4096, b"24 ")
            self.process(proc, 23, 21, 512, 768)
            self.process(proc, 24, 22, 256, 512)
            task = proc / "21" / "task" / "99"
            task.mkdir()
            (task / "children").write_bytes(b"22 ")
            self.process(proc, 400, 1, 99999, 99999)
            self.assertEqual(GUEST.compiler_tree_rss(21, 20, proc), (2048, 4864, 3))

    def test_races_or_unreadable_descendants_do_not_become_zero_usage(self):
        with tempfile.TemporaryDirectory() as tmp:
            proc = Path(tmp)
            self.process(proc, 21, 20, 90, 100, b"22 23 ")
            self.process(proc, 22, 77, 99999, 99999)
            self.assertEqual(GUEST.compiler_tree_rss(21, 20, proc), (100, None, 0))
            self.assertEqual(GUEST.compiler_tree_rss(21, 99, proc), (None, None, 0))
            self.assertEqual(GUEST.compiler_tree_rss(77, 20, proc), (None, None, 0))

    def test_probe_is_rate_limited_and_tracks_incomplete_frames_separately(self):
        class Child:
            def __init__(self, pid):
                self.pid = pid

        left, right = Child(21), Child(22)
        probe = GUEST.CompilerRssProbe()
        running = {left: None, right: None}
        objects = {left: (1,), right: (2,)}
        with patch.object(GUEST, "compiler_tree_rss", side_effect=[
                (1000, 1800, 1), (900, None, 0), (1200, 2000, 1), (1100, 1300, 0)]) as tree:
            with patch.object(GUEST.time, "monotonic_ns", side_effect=[0, 1_000_000, 100_000_000,
                                                                       500_000_000, 501_000_000]):
                for _ in range(3):
                    probe.tick(running, objects)
            self.assertEqual(tree.call_count, 4)
        metrics = {}
        probe.report(metrics, [(1,), (2,), (3,)])
        self.assertEqual(metrics["rss_profile"], "frames=2 complete_frames=1 probe_ms=2 peak_complete_rss_kib=3300")
        self.assertEqual(metrics["rss_samples"], [(1, 2, 2, 2, 1200, 2000, 1),
                                                   (2, 2, 2, 1, 1100, 1300, 0),
                                                   (3, 0, 0, 0, 0, 0, 0)])


class ObjectCacheTest(unittest.TestCase):
    def test_only_verified_objects_are_reused(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            source, kit, cache, first, second = [root / n for n in ("source", "kit", "cache", "first", "second")]
            for path in (source, kit, first, second):
                path.mkdir()
            (kit / ".toolchain-sha256").write_text("a" * 64, encoding="ascii")
            units = [source / "one.c", source / "two.c"]
            for unit in units:
                unit.write_bytes(unit.name.encode())

            def fake_compile(pending, work, command, cpu_count, memory, metrics):
                result = []
                for unit in pending:
                    obj = work / (unit.stem + ".o")
                    obj.write_bytes(b"object:" + unit.read_bytes())
                    result.append(obj)
                metrics.update(compiled=len(result), peak_workers=int(bool(result)))
                return result

            with patch.dict(os.environ, {"VITA_OBJECT_CACHE": str(cache)}), \
                    patch.object(GUEST.os, "link", side_effect=PermissionError(errno.EACCES, "link denied")), \
                    patch.object(GUEST, "compile_objects", side_effect=fake_compile), \
                    patch.object(GUEST.shutil, "disk_usage", return_value=shutil._ntuple_diskusage(8<<30, 0, 8<<30)):
                cold, warm = {}, {}
                command = ["zig", "-O2", "-I" + str(source)]
                original = GUEST.incremental(units, first, command, 2, 6<<30, kit, source, cold)
                repeated = GUEST.incremental(units, second, command, 2, 6<<30, kit, source, warm)
                for case in ("changed", "legacy", "short"):
                    item = next(path for path in cache.glob("*.o") if path.read_bytes().endswith(b"one.c"))
                    record = item.read_bytes()
                    invalid = {"changed": record[:-1] + b"!", "legacy": b"legacy:one.c", "short": record[:-4]}
                    item.write_bytes(invalid[case])
                    folder = root / case
                    folder.mkdir()
                    metrics = {}
                    repaired = GUEST.incremental(units, folder, command, 2, 6<<30, kit, source, metrics)
                    self.assertEqual((metrics["cache_hits"], metrics["compiled"]), (1, 1))
                    self.assertEqual(metrics["cache_misses"], {"missing": 0, "invalid": 1, "unreadable": 0})
                    self.assertEqual([p.read_bytes() for p in original], [p.read_bytes() for p in repaired])
                with patch.object(GUEST.os, "replace", side_effect=OSError(errno.ENOSPC, "work disk full")):
                    with self.assertRaises(GUEST.ObjectCacheWorkError):
                        GUEST.incremental(units, second, command, 2, 6<<30, kit, source, {})
            self.assertEqual((cold["cache_hits"], cold["compiled"]), (0, 2))
            self.assertEqual(cold["cache_misses"], {"missing": 2, "invalid": 0, "unreadable": 0})
            self.assertEqual((warm["cache_hits"], warm["compiled"]), (2, 0))
            self.assertEqual(warm["cache_misses"], {"missing": 0, "invalid": 0, "unreadable": 0})
            self.assertEqual([p.read_bytes() for p in original], [p.read_bytes() for p in repeated])
            self.assertFalse(list(cache.glob(".object-*.tmp")))

    def test_cache_open_failure_is_not_misreported_as_a_missing_record(self):
        with tempfile.TemporaryDirectory() as tmp:
            item = Path(tmp) / "entry.o"
            dest = Path(tmp) / "work.o"
            self.assertEqual(GUEST.read_cached_object(item, dest), GUEST.ObjectCacheRead.MISSING)
            with patch.object(GUEST.os, "open", side_effect=PermissionError(errno.EACCES, "provider denied")):
                self.assertEqual(GUEST.read_cached_object(item, dest), GUEST.ObjectCacheRead.UNREADABLE)
            self.assertFalse(dest.exists())

    def test_cache_stage_flush_failure_is_not_a_miss_or_published(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            source, item, dest = [root / n for n in ("compiled.o", "cached.o", "linked.o")]
            source.write_bytes(b"normal object data")
            GUEST.store_cached_object(source, item)
            open_temp = tempfile.NamedTemporaryFile

            def fail_flush(**kwargs):
                stage = open_temp(**kwargs)
                stage.flush = lambda: (_ for _ in ()).throw(OSError(errno.ENOSPC, "fixture flush failure"))
                return stage

            old_unlink = Path.unlink

            def fail_stage_cleanup(path, *args, **kwargs):
                if path.suffix == ".tmp":
                    raise OSError(errno.EACCES, "fixture cleanup failure")
                return old_unlink(path, *args, **kwargs)

            with patch.object(GUEST.tempfile, "NamedTemporaryFile", side_effect=fail_flush), \
                    patch.object(Path, "unlink", fail_stage_cleanup):
                with self.assertRaisesRegex(GUEST.ObjectCacheWorkError, "fixture flush failure"):
                    GUEST.read_cached_object(item, dest)
            self.assertFalse(dest.exists())
            self.assertTrue(item.is_file())

    def test_failed_cache_publication_preserves_prior_record(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            source, dest = root / "input.o", root / "object.o"
            source.write_bytes(b"new")
            dest.write_bytes(b"prior")

            with patch.object(GUEST.os, "replace", side_effect=OSError(errno.ENOSPC, "test cache is full")):
                with self.assertRaises(OSError):
                    GUEST.store_cached_object(source, dest)
            self.assertEqual(dest.read_bytes(), b"prior")
            self.assertEqual(sorted(p.name for p in root.iterdir()), ["input.o", "object.o"])


if __name__ == "__main__":
    unittest.main()
