#!/usr/bin/env python3
"""Check a controlled scene's RECOMP_GPU_STATS evidence; no device required."""
import argparse
from collections.abc import Iterable
import json
from pathlib import Path
import re

STATS = re.compile(
    r"^\s*gpu stats: frame ([0-9]{1,20}): ([0-9]{1,10}) draws on the GPU "
    r"\([0-9]{1,20} indices\), ([0-9]{1,10}) on the software path this frame, "
    r"([0-9]{1,10}) skipped \(building\), [0-9]{1,10} readbacks,"
)
PREFIX = "gpu stats: frame "
STRUCTURED = re.compile(r"(?:branch|loop) at instructions? .*outside the structured forms translated")
MAX_LOG = 64 * 1024 * 1024
MAX_LINE = 64 * 1024


def log_lines(file: Path):
    with file.open("rb") as stream:
        budget = MAX_LOG
        while data := stream.readline(MAX_LINE + 1):
            budget -= len(data)
            if budget < 0 or len(data) > MAX_LINE:
                raise ValueError("Capture is too large; export one controlled scene.")
            yield data.decode("utf-8", "replace")


def check(lines: Iterable[str], *, min_frames: int, start: int = 0,
          end: int | None = None, max_software: int = 0, max_skipped: int = 0,
          require_complete_window: bool = False):
    if require_complete_window and end is None:
        raise ValueError("A complete window requires an explicit end frame.")
    report = dict(status="pass", samples=0, gpu_frames=0, software_draws=0,
                  skipped_draws=0, structured_branch_errors=0, issues=[])
    previous = -1
    expected = start
    violated = set()

    def flag(key, msg):
        if key not in violated:
            report["issues"].append(msg)
            violated.add(key)

    for number, line in enumerate(lines, 1):
        if STRUCTURED.search(line):
            report["structured_branch_errors"] += 1
            # Shader errors can precede the first stats line for that frame;
            # never claim a clean window from a capture with this error.
            flag("branch", f"Structured shader translation rejected (line {number}).")
        m = STATS.match(line)
        if not m:
            if line.lstrip().startswith(PREFIX):
                flag("format", f"Unrecognized GPU statistics (line {number}).")
            continue
        frame, gpu, sw, skipped = map(int, m.groups())
        if frame <= previous:
            flag("order", f"Duplicate or out-of-order frame {frame}; use one session.")
        previous = frame
        if frame < start or (end is not None and frame > end):
            continue
        if require_complete_window and frame != expected:
            flag("gap", f"Expected frame {expected} in the selected window, got {frame}.")
        expected = frame + 1
        report["samples"] += 1
        report["gpu_frames"] += bool(gpu)
        report["software_draws"] += sw
        report["skipped_draws"] += skipped
        if report["software_draws"] > max_software:
            flag("software", f"Software draw budget exceeded at frame {frame}.")
        if report["skipped_draws"] > max_skipped:
            flag("skipped", f"Skipped draw budget exceeded at frame {frame}.")
    if require_complete_window and expected <= end:
        flag("gap", f"Capture ended before frame {expected} in the selected window.")
    if report["gpu_frames"] < min_frames:
        flag("coverage", f"Need {min_frames} distinct frames with GPU draws; observed {report['gpu_frames']}.")
    if report["issues"]:
        report["status"] = "fail"
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("session_log", type=Path)
    parser.add_argument("--min-frames", type=int, default=60)
    parser.add_argument("--start", type=int, default=0, help="first frame of the controlled scene")
    parser.add_argument("--end", type=int, help="last frame of the controlled scene")
    parser.add_argument("--max-software", type=int, default=0, help="total software draws allowed in the window")
    parser.add_argument("--max-skipped", type=int, default=0, help="total build-time skipped draws allowed in the window")
    parser.add_argument("--require-complete-window", action="store_true",
                        help="reject gaps or truncation from --start through the required --end frame")
    args = parser.parse_args()
    if args.require_complete_window and args.end is None:
        parser.error("--require-complete-window also needs --end")
    if (args.min_frames < 1 or min(args.start, args.max_software, args.max_skipped) < 0
            or (args.end is not None and args.end < args.start)):
        parser.error("Use a positive minimum and nonnegative, ordered frame bounds and budgets.")
    try:
        result = check(log_lines(args.session_log), min_frames=args.min_frames, start=args.start,
                       end=args.end, max_software=args.max_software, max_skipped=args.max_skipped,
                       require_complete_window=args.require_complete_window)
    except (OSError, ValueError) as error:
        result = {"status": "fail", "issues": [str(error)]}
    print(json.dumps(result, indent=2))
    return int(result["status"] != "pass")


if __name__ == "__main__":
    raise SystemExit(main())
