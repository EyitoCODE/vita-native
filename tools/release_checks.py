"""Local, opt-in release batches. See TESTING.md for prerequisites."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shlex
import shutil
import statistics
import subprocess
import sys
import tempfile
import time
import uuid
import zipfile

import release_arm64

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / "app/src/main"
PKG = "dev.vitanative.library"
HOST_TESTS = ("BuildArchiveTest", "HostedSavesTest", "GameUpdateRecoveryTest", "HostedBuildPublicationTest", "StorageCopyTest", "VitaDumpTest", "FirmwareArchiveTest",
              "BuildFeedbackTest", "BuildAttemptTest", "BuildTimingsTest", "GuestGenerationCacheTest", "BuildPreflightTest", "BuildSourceInfoTest", "LibraryGridTest", "LibraryVisibilityTest", "DualSenseSignalsTest", "SettingsValuesTest", "TrophyCatalogTest", "OnlineLaunchTest")
TESTS = (*HOST_TESTS, "UpdateReleaseTest")


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def digest(path):
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


def snapshot():
    git = ["git", "-C", ROOT]
    rev = subprocess.check_output([*git, "rev-parse", "HEAD"]).strip()
    names = subprocess.check_output([*git, "ls-files", "-z", "--cached", "--others",
                                     "--exclude-standard"]).split(b"\0")
    h = hashlib.sha256(rev)
    for name in sorted(filter(None, names)):
        path = ROOT / os.fsdecode(name)
        h.update(name + b"\0" + (digest(path).encode() if path.is_file() else b"missing"))
    return rev.decode(), h.hexdigest()


class Batch:
    def __init__(self, args, tmp):
        self.a, self.tmp = args, tmp
        self.sha = digest(args.apk)
        self.rev, self.source = snapshot()
        device_key = (f"host-only-{time.time_ns()}" if args.host_only
                      else hashlib.sha256(f"{args.serial}:{args.user}".encode()).hexdigest()[:12])
        self.out = ROOT / "build/release-checks" / self.sha / self.source / device_key / args.title
        self.out.mkdir(parents=True, exist_ok=True)
        self.rows = []
        self.phase = args.phase
        self.bt = args.build_tools
        self.adb = [args.adb, "-s", args.serial]
        self.log = self.out / f"phase-{self.phase}-{time.time_ns()}.log"

    def cmd(self, *argv, timeout=180):
        p = subprocess.run(argv, cwd=ROOT, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                           timeout=timeout, encoding="utf8", errors="replace")
        with self.log.open("a", encoding="utf8") as log:
            print(Path(argv[0]).name, *argv[1:], "\n", p.stdout, file=log)
        if p.returncode:
            lines = p.stdout.strip().splitlines()
            raise ValueError(f"{Path(argv[0]).name} exit {p.returncode} " +
                             next((s for s in lines if "error" in s.lower()), (lines or [""])[-1])[:180])
        return p.stdout

    def shell(self, *args):
        return self.cmd(*self.adb, "shell", shlex.join(list(map(str, args)))).strip()

    def build_tool(self, name):
        return self.bt / (name + ".exe" if os.name == "nt" else name)

    def check(self, name, fn, *args):
        start = time.monotonic()
        status, detail = "FAIL", "Interrupted"
        try:
            result = fn(*args)
            detail = result if isinstance(result, str) else ""
            status = "PASS"
        except Exception as error:
            detail = str(error)[:240]
            if not self.a.host_only:
                raise
        finally:
            self.rows.append([name, status, round(time.monotonic() - start, 1), detail])
            print(status, name, detail)
            self.save()

    def skip(self, name, reason):
        self.rows.append([name, "SKIP", 0, reason])
        print("SKIP", name, reason)
        self.save()

    def manual(self, name):
        answer = input(name + " [pass/fail/skip] and evidence > ").strip().split(maxsplit=1)
        status = answer[0].upper() if answer else "SKIP"
        if status not in ("PASS", "FAIL", "SKIP") or len(answer) < 2:
            status = "SKIP"
        self.rows.append([name, status, 0, answer[1] if len(answer) > 1 else "No evidence"])
        self.save()
        require(status != "FAIL", name)
        return status == "PASS"

    def save(self, finished=False):
        data = dict(apk=self.sha, source=self.source, revision=self.rev, serial=self.a.serial,
                    rows=self.rows, finished=finished, timestamp=time.time(), log=self.log.name,
                    user=self.a.user,
                    title=self.a.title)
        path = self.out / f"{self.phase}.json"
        temp = path.with_suffix(".tmp")
        temp.write_text(json.dumps(data, indent=2), encoding="utf8")
        temp.replace(path)
        report = ["# Host diagnostics (not release approval)" if self.a.host_only else "# Local release checks",
                  "", "APK " + self.sha, "Source " + self.source,
                  "Revision " + self.rev, "", "|Phase|Pass|Fail|Skip|Seconds|Status or first issue|",
                  "|---|---|---|---|---|---|"]
        details = []
        for n in range(1, 7):
            item = self.previous(n)
            rows = item.get("rows", [])
            counts = [sum(r[1] == s for r in rows) for s in ("PASS", "FAIL", "SKIP")]
            issue = next((r[0] + " " + r[3] for r in rows if r[1] == "FAIL"), "")
            state = issue or ("Complete" if item.get("finished") and not counts[2] else "Pending")
            report.append(f"|{n}|{counts[0]}|{counts[1]}|{counts[2]}|{sum(r[2] for r in rows):.1f}|"
                          + state.replace("|", "/").replace("\n", " ") + "|")
            details.extend(f"- {n} {r[0]} {r[3]}" for r in rows if r[0].startswith("Frames "))
        (self.out / "summary.md").write_text("\n".join(report + [""] + details), encoding="utf8")

    def previous(self, n):
        path = self.out / f"{n}.json"
        return json.loads(path.read_text(encoding="utf8")) if path.exists() else {}

    def device(self):
        if self.phase >= 3:
            require(self.shell("am", "get-current-user") == str(self.a.user),
                    "Switch to the disposable QA user before app checks")
        path = self.shell("pm", "path", "--user", self.a.user, PKG)
        require(path.startswith("package:") and "\n" not in path, "Install the single signed candidate first")
        require(self.shell("sha256sum", path[8:]).split()[:1] == [self.sha], "Installed APK differs")
        return self.shell("getprop", "ro.product.model") + " Android " + self.shell("getprop", "ro.build.version.release")

    def builder(self, generate=False):
        target = self.tmp / "builder.zip"
        with zipfile.ZipFile(self.a.apk) as apk:
            for name in ("libmain.so", "libvita_python.so", "libvita_zig.so"):
                with apk.open("lib/arm64-v8a/" + name) as lib:
                    elf = lib.read(20)
                    require(elf[:6] == b"\x7fELF\x02\x01" and elf[18:] == b"\xb7\0", name)
            with apk.open("assets/builder.zip") as src, target.open("wb") as dst:
                shutil.copyfileobj(src, dst)
        with zipfile.ZipFile(target) as kit:
            for name in ("generate_guest.sh", "kit/.toolchain-sha256", "regional-editions.json"):
                require(kit.getinfo(name).file_size, name)
            if generate:
                release_arm64.generate(self.tmp, *(kit.read("nativ/recompiler/" + f).decode()
                                                  for f in ("recomp.py", "rt.h")))
        return digest(target)

    def remote(self, file, java=False):
        remote = "/data/local/tmp/vn_" + uuid.uuid4().hex + file.suffix
        try:
            self.cmd(*self.adb, "push", file, remote)
            self.shell("chmod", "500", remote)
            if java:
                output = self.shell("env", "CLASSPATH=" + remote, "app_process", "/system/bin",
                                    PKG + ".UpdateReleaseTest")
                require("Update release selection tests passed." in output, "Missing update test completion marker")
            else:
                require("ARM64_OK" in self.shell(remote), "ARM64 fixture missing completion marker")
        finally:
            self.shell("rm", "-f", remote)

    def java_classes(self):
        t = self.tmp
        manifest = (APP / "AndroidManifest.xml").read_text(encoding="utf8")
        (t / "AndroidManifest.xml").write_text(manifest.replace("<manifest ", f'<manifest package="{PKG}" ', 1)
                                               .replace("$" + "{applicationId}", PKG), encoding="utf8")
        self.cmd(self.build_tool("aapt2"), "compile", "--dir", APP / "res", "-o", t / "res.zip")
        self.cmd(self.build_tool("aapt2"), "link", "-I", self.a.android, "--manifest", t / "AndroidManifest.xml",
                 "--java", t, "-o", t / "resources.apk", t / "res.zip")
        classes = t / "classes"
        classes.mkdir()
        self.cmd("javac", "--release", "17", "-encoding", "UTF-8", "-cp", self.a.android,
                 "-sourcepath", APP / "java", "-d", classes, *t.rglob("R.java"),
                 *(ROOT / "tests" / (name + ".java") for name in TESTS))
        return classes

    def java_host_test(self, name, *fixture_paths):
        self.cmd("java", "-ea", "-cp", os.pathsep.join(map(str, [self.tmp / "classes", self.a.android])),
                 PKG + "." + name, *fixture_paths)

    def java_update(self):
        t = self.tmp
        package = t / "classes" / "dev/vitanative/library"
        self.cmd("java", "-cp", self.bt / "lib/d8.jar", "com.android.tools.r8.D8",
                 "--lib", self.a.android, "--min-api", "30", "--output", t / "update.jar",
                 *package.glob("UpdateRelease*.class"))
        self.remote(t / "update.jar", java=True)

    def phase1(self):
        def python_suite():
            # The dispatcher fixture compiles and executes a native host binary.
            python = [sys.executable]
            if os.name == "nt" and not shutil.which("cc") and shutil.which("wsl.exe"):
                if not self.a.host_only:
                    python = ["wsl.exe", "-e", "python3"]
            report = self.cmd(*python, "-B", "-m", "unittest", "discover", "-s", "tests", "-p", "test_*.py", "-v")
            count = re.search(r"Ran ([1-9]\d*) tests?", report)
            skipped = re.search(r"skipped=(\d+)", report)
            require(count, "Missing Python tests")
            if skipped:
                require(self.a.host_only, "Skipped Python tests")
                self.skip("Python fixture coverage", f"{skipped[1]} of {count[1]} tests skipped")
            return f"{int(count[1]) - (int(skipped[1]) if skipped else 0)} passed"
        self.check("Python compiler suite", python_suite)
        def verify():
            self.cmd("java", "-jar", self.bt / "lib/apksigner.jar", "verify", "--verbose", "--print-certs", self.a.apk)
            self.cmd(self.build_tool("zipalign"), "-c", "-P", "16", "4", self.a.apk)
        self.check("Signature and alignment", verify)
        self.check("ARM64 libraries and toolkit", self.builder)
        self.check("Compile Java suites", self.java_classes)
        if self.rows[-1][1] == "PASS":
            for name in HOST_TESTS:
                self.check(name, self.java_host_test, name)
            if self.a.firmware_fixtures:
                self.check("Firmware ZIP round trip", self.java_host_test,
                           "FirmwareArchiveTest", *self.a.firmware_fixtures)
            else:
                self.skip("Firmware ZIP round trip", "Supply local four- and seven-module firmware fixtures")
            if not self.a.host_only:
                self.check("Android update release suite", self.java_update)
        if self.a.host_only:
            self.skip("Android update release suite", "Requires a disposable Android profile")

    def phase2(self):
        self.check("Generate paired fixtures", self.builder, True)
        def compare(mode):
            exe = self.tmp / "flow"
            self.cmd(self.a.clang, "--target=aarch64-linux-android30", "-O2", "-ffp-contract=off",
                     mode, self.tmp / "flow.c", "-o", exe)
            self.remote(exe)
            return f"{exe.stat().st_size} bytes"
        for mode in ("-fno-lto", "-flto=thin"):
            self.check("Reference vs optimized " + mode, compare, mode)
        self.manual("Remaining item 41 cases, profile training and cold/incremental guest builds")

    def phase3(self):
        def fixtures():
            for kind in ("valid", "wrong-title"):
                with zipfile.ZipFile(self.out / (kind + ".zip"), "w") as z:
                    wrong = "PCSE99999" if self.a.title != "PCSE99999" else "PCSE99998"
                    z.writestr("vita-native-title.txt", self.a.title if kind == "valid" else wrong)
                    z.writestr("savedata0/fixture.dat", self.sha + self.source)
        self.check("Disposable save archives", fixtures)
        self.manual("New and reused roots, disconnected storage, firmware, imports and queue recovery")
        self.manual("Region, update, DLC and profile isolation on disposable data")
        if not self.manual("Disposable saves only. Reject wrong-title.zip, import valid.zip and export a fresh backup"):
            return
        def backup():
            with zipfile.ZipFile(input("Local exported backup path > ").strip().strip('"')) as z:
                require(z.read("vita-native-title.txt").decode().strip() == self.a.title, "Title mismatch")
                require(z.read("savedata0/fixture.dat") == (self.sha + self.source).encode(), "Restore mismatch")
        self.check("Round-trip save contents", backup)

    def phase4(self):
        def launch():
            result = self.shell("am", "start", "-W", "--user", self.a.user, "-a", "android.intent.action.VIEW",
                                "-d", "vitanative://play/" + self.a.title, "-p", PKG)
            require("Status: ok" in result and "Error:" not in result, "Launch intent failed")
        self.check("Title deep link", launch)
        self.manual("Actual game launch, frontends, covers, invalid IDs and switching profiles")
        self.manual("Controls, gyro, sound, capture, pause/resume and reconnects")

    def phase5(self):
        self.manual("Record scene, driver, settings, title version and power state")
        for mode in ("Off", "ZeroFG", "Lossless"):
            if not self.manual(mode + " active in the same scene, record real FPS from the overlay"):
                continue
            self.check("Frames " + mode, self.frames)
            self.manual(mode + " pacing, cuts, text, input lag and artifacts")
        self.manual("Cold/warm shaders, scaling, overlay, heat, battery and driver fallback")

    def frames(self):
        names = [s for s in self.shell("dumpsys", "SurfaceFlinger", "--list").splitlines()
                 if PKG in s and "SurfaceView" in s]
        require(names, "No candidate SurfaceView")
        if len(names) > 1:
            print(*enumerate(names), sep="\n")
        layer = names[0] if len(names) == 1 else names[int(input("Game layer number > "))]
        def timestamps():
            lines = self.shell("dumpsys", "SurfaceFlinger", "--latency", layer).splitlines()
            return {int(p[1]) for line in lines for p in [line.split()]
                    if len(p) == 3 and p[1].isdigit() and 0 < int(p[1]) < 2**63-1}
        def resources():
            thermal = self.shell("dumpsys", "thermalservice")
            memory = self.shell("dumpsys", "meminfo", PKG)
            pss = re.search(r"TOTAL PSS:\s*([\d,]+)", memory)
            status = re.search(r"Thermal Status:\s*(\d+)", thermal)
            return (pss[1] if pss else "unknown") + " KiB PSS, thermal status " + (status[1] if status else "unknown")
        before = resources()
        old = timestamps()
        times = set()
        start = time.monotonic()
        while time.monotonic() - start < self.a.seconds:
            time.sleep(.45)
            new = timestamps()
            require(new and (not old or old & new), "Missing or discontinuous presentation samples")
            times.update(new - old)
            old = new
        after = resources()
        stamps = sorted(times)
        require(len(stamps) >= 101 and stamps[-1]-stamps[0] >= .85*self.a.seconds*1e9, "Short frame sample")
        ms = sorted((b-a)/1e6 for a, b in zip(stamps, stamps[1:]))
        low = 1000/statistics.mean(ms[-max(1, len(ms)//100):])
        return (f"{1000/statistics.mean(ms):.1f} presented FPS, slowest 1% {low:.1f} FPS, "
                f"p99 {ms[int(.99*len(ms))]:.1f} ms, {sum(x > 50 for x in ms)} over 50 ms. "
                f"Start {before}. End {after}")

    def phase6(self):
        self.manual("Disposable clean install and offline restart, record result before upgrade check")
        self.check("Clean installation identity", self.device)
        self.manual("Upgrade from previous release on disposable data, save recovery and offline launch")
        self.check("Upgrade identity", self.device)
        self.manual("Review release checklist, signing identity, coverage gaps and all local evidence")

    def run(self):
        print(self.out)
        if self.a.host_only:
            self.phase1()
            require(self.sha == digest(self.a.apk) and (self.rev, self.source) == snapshot(), "Inputs changed")
            self.save(True)
            return 1 if any(row[1] == "FAIL" for row in self.rows) else 2
        for n in range(1, self.phase):
            item = self.previous(n)
            require(item.get("finished") and item["serial"] == self.a.serial and item.get("user") == self.a.user and
                    all(r[1] != "FAIL" for r in item["rows"]), f"Resolve phase {n} first")
            if self.phase == 6:
                require(all(r[1] == "PASS" for r in item["rows"]), f"Pending checks in phase {n}")
        # Supersede dependent reports on a rerun, retaining their evidence.
        for n in range(self.phase, 7):
            old = self.out / f"{n}.json"
            if old.exists():
                old.rename(self.out / f"{n}-{time.time_ns()}.json")
        self.save()
        self.check("Installed candidate", self.device)
        since = self.shell("date", "+%s")
        require(since.isdigit(), "Missing device time")
        try:
            getattr(self, "phase" + str(self.phase))()
        finally:
            def crashes():
                logs = self.shell("logcat", "-b", "crash", "-d", "-T", since + ".000")
                require(PKG not in logs, "Candidate crash log requires review")
            self.check("Crash buffer", crashes)
        require(self.sha == digest(self.a.apk) and (self.rev, self.source) == snapshot(), "Candidate changed")
        self.save(True)
        return 0 if all(row[1] == "PASS" for row in self.rows) else 2


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("phase", type=int, choices=range(1, 7))
    p.add_argument("--authorized-release", action="store_true", required=True)
    p.add_argument("--apk", type=Path, required=True)
    p.add_argument("--serial")
    p.add_argument("--host-only", action="store_true",
                   help="Phase 1 diagnostics only; no ADB and no credit toward release approval.")
    p.add_argument("--user", type=int, help="Non-owner Android user ID reserved for QA.")
    p.add_argument("--allow-gameplay", action="store_true", help="Allow gameplay batches (4 and 5).")
    p.add_argument("--adb", default="adb")
    p.add_argument("--title", default="PCSE00240")
    p.add_argument("--android", type=Path)
    p.add_argument("--build-tools", type=Path)
    p.add_argument("--firmware-fixtures", type=Path, nargs=2, metavar=("MANUAL_ZIP", "APP_PREPARED_ZIP"),
                   help="Local four-module and seven-module firmware ZIPs for the phase 1 round trip.")
    p.add_argument("--clang", type=Path)
    p.add_argument("--seconds", type=int, default=30)
    a = p.parse_args()
    for attr in ("apk", "android", "build_tools", "clang"):
        if getattr(a, attr):
            setattr(a, attr, getattr(a, attr).resolve())
    if a.host_only and (a.phase != 1 or a.serial or a.user is not None):
        p.error("--host-only is only for phase 1 without --serial or --user")
    if not a.host_only and (not a.serial or a.user is None or a.user <= 0):
        p.error("Device runs require --serial and --user with a non-owner QA user ID")
    if a.phase in (4, 5) and not a.allow_gameplay:
        p.error("Batches 4 and 5 require separate gameplay authorization and --allow-gameplay")
    if a.firmware_fixtures:
        a.firmware_fixtures = tuple(path.resolve() for path in a.firmware_fixtures)
        if a.phase != 1 or not all(path.is_file() for path in a.firmware_fixtures):
            p.error("--firmware-fixtures needs two existing local ZIPs and is only used in phase 1")
    if a.phase == 1 and not (a.android and a.build_tools):
        p.error("Phase 1 needs --android and --build-tools")
    if a.phase == 2 and not a.clang:
        p.error("Phase 2 needs --clang from the Android NDK")
    if not re.fullmatch(r"PCS[A-I]\d{5}", a.title) or a.seconds < 10:
        p.error("Use a Vita title ID and at least 10 seconds")
    try:
        with tempfile.TemporaryDirectory() as work:
            sys.exit(Batch(a, Path(work)).run())
    except (Exception, KeyboardInterrupt) as exc:
        sys.exit(f"Stopped phase {a.phase} {str(exc)[:240]}")
