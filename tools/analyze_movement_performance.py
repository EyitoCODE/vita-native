#!/usr/bin/env python3
"""Analyze ordinary exported Vita Native performance reports, offline.

Capture on the existing device (only with owner-approved gameplay):
1. Graphics > Advanced > Record performance log, relaunch. Keep the same
   save/route, inputs, output resolution, driver, settings and HUD. Do not
   automate game input. Allow warm-up; perform the same route for A1/B/A2 =
   original/changed/original internal scale. Optional COLD/WARM repeats the
   same scale/route; do not claim cold cache unless start state was verified.
2. Mark each observed route START/END in device epoch seconds; the operator
   must explicitly know the native log's local UTC offset. Preserve stable
   clock/no pause and start/end safe margins. Observe actual HUD render
   buffer, or record null; never infer it from nominal scale.
3. Export ordinary reports from Capture & diagnostics or Saved performance
   reports. Restore the original setting and logging preference. Place each
   ZIP alongside this JSON manifest, then run from repository root:
       python tools/analyze_movement_performance.py path/to/manifest.json

Example JSON (illustrative timestamps and observed dimensions; replace with
actual captures, never fabricate data):
{"utc_offset":"-05:00","duration_s":20,"trim_s":2,"runs":[
 {"label":"A1","archive":"A1.zip","start":"1798477810","end":"1798477852",
  "nominal_scale":"2x","observed_render_buffer":"1920x1088"},
 {"label":"B","archive":"B.zip","start":"1798477910","end":"1798477952",
  "nominal_scale":"1x","observed_render_buffer":"960x544"},
 {"label":"A2","archive":"A2.zip","start":"1798478010","end":"1798478052",
  "nominal_scale":"2x","observed_render_buffer":"1920x1088"}]}
KGSL file optional: timestamp busy total per line, with epoch timestamp as END
of interval. Untimestamped samples are deliberately not treated as matched.
Optional java_window_ms:[start,end] only when independently recorded on the
Java report's own relative clock; never infer its offset from native time.
Interpretation: a candidate is worth further gates when both A observations
agree and B improves median or rolling-tail frame time by roughly >=2 ms
(or ~10%) beyond A1/A2 variability, with output, route and correctness held.
If actual frame intervals are available, inspect their p95/1% low and hitches.
Higher matched GPU busy with improvement at lower measured internal resolution
supports a GPU workload hypothesis; low GPU busy and unchanged FPS suggest
serial/CPU cost. Declining live shader/pipeline deltas on warm repeat only
support a warm-up hypothesis; native sampled build costs are not event totals.
No automatic causal conclusion is produced. Native render-scale header is
initial state, not proof that live scale was fixed during measurement.
Relative archive/KGSL paths are resolved against the manifest directory.
Output is numeric summaries, exact archive digests and caveats; no raw content,
paths, title IDs, device names, or settings that identify the user.
"""
import argparse
import csv
import datetime as dt
import hashlib
import io
import json
import math
import re
import statistics
import sys
import zipfile
from pathlib import Path

MIB = 1 << 20
METRICS = tuple("""fps frame_avg_ms frame_max_ms frame_low1_ms low1pct_fps_10s speed
window_fps render_ms present_ms scenes draws gpu_draws fallback_draws shader_builds build_ms
tex_uploads wait_ms skipped_draws cpu_game_pct cpu_total_pct threads ram_game_mb ram_used_mb
gpu_pct gpu_clock_mhz gpu_temp_c audio_queued_ms audio_underruns lock_wait_ms acquire_ms
draw_path_ms setup_ms vfetch_ms shader_ms pipe_ms vbuf_ms bind_ms texhash_ms texup_ms
scene_sync_ms pass_ms submit_ms ds_store_ms ds_record_ms ds_wait_ms ds_copy_ms ds_track_ms
ds_check_ms scene_pass_api_ms scene_record_ms scene_passes scene_recorded_draws
scene_pipe_binds scene_uniform_pushes""".split())
REQUIRED = {"t_s", "fps", "frame_avg_ms", "frame_max_ms", "renderer", "res",
            "shader_builds", "build_ms", "draw_path_ms", "ds_wait_ms", "render_ms"}
SIZE = re.compile(r"[1-9][0-9]{0,4}x[1-9][0-9]{0,4}")
SAMPLE_COUNTERS = ("spv_cache_misses_total", "pipeline_prepared_total", "pipeline_live_total",
                   "hitches_ge_50ms", "long_stalls_gt_500ms", "ring_overwritten_intervals")
CAPS = {"summary.txt": 65536, "frames.csv": 8*MIB, "samples.csv": 2*MIB,
        "capture-status.txt": 65536}
ROLES = {"A1", "B", "A2", "COLD", "WARM"}

def require(ok, message):
    if not ok:
        raise ValueError(message)

def number(value):
    require(not isinstance(value, bool), "invalid boolean numeric field")
    value = float(value)
    require(math.isfinite(value), "non-finite numeric field")
    return value

def epoch(value):
    require(isinstance(value, str) and re.fullmatch(r"[0-9]{10}(?:\.[0-9]{1,6})?", value),
            "epoch markers must be strings with explicit seconds precision")
    return float(value), 10 ** -len(value.split(".")[1]) if "." in value else 1.0

def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()

def stats(values):
    values = sorted(values)
    if not values:
        return None
    n = len(values)
    return {"n": n, "median": round(statistics.median(values), 4),
            "p95": round(values[math.ceil(.95*n)-1], 4),
            "min": round(values[0], 4), "max": round(values[-1], 4)}

def csv_rows(text, required):
    reader = csv.DictReader(io.StringIO(text), strict=True)
    fields = reader.fieldnames
    require(fields and len(set(fields)) == len(fields) and required <= set(fields),
            "missing or duplicate CSV schema")
    rows = list(reader)
    require(all(None not in row and all(value is not None for value in row.values()) for row in rows),
            "incomplete CSV row")
    return rows

def archive_read(path):
    require(0 < path.stat().st_size <= 40*MIB, "invalid report size")
    with zipfile.ZipFile(path) as archive:
        infos = archive.infolist()
        require(0 < len(infos) <= 10 and len({i.filename for i in infos}) == len(infos),
                "unexpected or duplicate report member")
        native = []
        for item in infos:
            name = item.filename
            if re.fullmatch(r"native/perf-[0-9]{8}-[0-9]{6}\.csv", name):
                require(0 < item.file_size <= 8*MIB+65536, "invalid native CSV size")
                native.append(name)
            else:
                require(name in CAPS and 0 <= item.file_size <= CAPS[name], "unexpected report member or size")
        require(1 <= len(native) <= 2 and archive.testzip() is None, "missing or invalid native report")
        return {name: archive.read(name).decode("utf-8", errors="strict")
                for name in native + [n for n in ("frames.csv", "samples.csv") if n in archive.namelist()]}

def parse_native(text, timezone):
    origins, identities, render_headers = [], [], []
    csv_lines = []
    for line in text.splitlines():
        match = re.fullmatch(r"# ([0-9]{4}-[0-9]{2}-[0-9]{2} [0-9]{2}:[0-9]{2}:[0-9]{2}), [0-9]+ logical processors", line)
        if match:
            origins.append(dt.datetime.strptime(match[1], "%Y-%m-%d %H:%M:%S").replace(tzinfo=timezone).timestamp())
        header = re.fullmatch(r"# nativ .*?, title (PCS[A-I][0-9]{5}) ([0-9]{1,4}\.[0-9]{1,2})", line)
        if header:
            identities.append((header[1], header[2]))
        render = re.fullmatch(r"# renderer: (gpu|soft), render scale ([0-9]{1,2}), window ([0-9]+x[0-9]+)", line)
        if render:
            render_headers.append(render[2])
        if line and not line.startswith("#"):
            csv_lines.append(line)
    require(len(origins) == 1 and len(identities) == 1, "missing or ambiguous native time/title identity")
    require(len(render_headers) == 1, "missing native render header")
    raw = csv_rows("\n".join(csv_lines), REQUIRED)
    rows = []
    for row in raw:
        values = {key: number(row[key]) for key in ("t_s", *METRICS) if key in row}
        require(values["t_s"] >= 0 and values["fps"] >= 0 and values["frame_max_ms"] >= 0
                and values["frame_avg_ms"] >= 0, "invalid native frame metrics")
        require(row["renderer"] in ("gpu", "soft") and (SIZE.fullmatch(row["res"]) or row["res"]=="0x0"),
                "invalid native renderer/output")
        values.update(renderer=row["renderer"], res=row["res"])
        rows.append(values)
    require(len(rows) >= 2 and all(b["t_s"] > a["t_s"] for a,b in zip(rows,rows[1:])),
            "nonmonotonic or insufficient native samples")
    return origins[0], identities[0], int(render_headers[0]), rows

def native_window(origin, rows, lo, hi):
    selected = []
    for previous, row in zip(rows, rows[1:]):
        # Header wall origin seconds-only, relative t_s rounded 0.1s.
        # Native frame statistics roll over ~1.5s of end timestamps. Bound
        # entire rolling history + longest frame + preceding row interval.
        earliest = origin + min(previous["t_s"]-.05, row["t_s"]-.05-1.5-row["frame_max_ms"]/1000)
        latest = origin + row["t_s"]+1.05
        if earliest >= lo and latest <= hi:
            # The separate 10s low counter may still include the route's
            # lead-in; omit it until its full window and frame are contained.
            kept=dict(row)
            if origin+row["t_s"]-.05-10-row["frame_max_ms"]/1000 < lo:
                kept.pop("low1pct_fps_10s",None)
            selected.append(kept)
    return selected

def kgsl(path, lo, hi):
    require(0 < path.stat().st_size <= 65536, "invalid KGSL file size")
    rows = []
    for line in path.read_text(encoding="utf-8-sig").splitlines():
        if not line.strip(): continue
        fields = line.split()
        require(len(fields) == 3 and all(re.fullmatch(r"[0-9]{1,20}", v) for v in fields[1:]),
                "timestamped KGSL rows required")
        end, precision = epoch(fields[0])
        busy,total = map(int,fields[1:])
        require(0 <= busy <= total and 0 < total < 2**64, "invalid KGSL interval")
        rows.append((end,precision,busy,total))
    require(len(rows)>=3 and all(b[0]>a[0] for a,b in zip(rows,rows[1:])), "invalid KGSL timestamps")
    selected = [r for prev,r in zip(rows,rows[1:]) if prev[0]>=lo and r[0]+r[1]<=hi]
    busy,total = sum(r[2] for r in selected),sum(r[3] for r in selected)
    return {"n":len(selected),"weighted_busy_pct":round(100*busy/total,4) if total and len(selected)>=3 else None,
            "sha256":digest(path)}

def java_summary(members, window):
    require(isinstance(window,list) and len(window)==2, "invalid Java elapsed window")
    lo,hi=map(number,window)
    require(0<=lo<hi and hi-lo>=1000, "invalid Java elapsed interval")
    result={"window_ms":[lo,hi],"frames":None,"sample_deltas":None,"observed_buffer_counts":{}}
    if "frames.csv" in members:
        rows=csv_rows(members["frames.csv"],{"elapsed_guest_ns","guest_frame_ns","segment"})
        usable=[]
        previous=-1
        for r in rows:
            require(all(re.fullmatch(r"[0-9]{1,19}",r[k]) for k in ("elapsed_guest_ns","guest_frame_ns","segment")),
                    "invalid Java frame row")
            end,span,segment=(int(r[k]) for k in ("elapsed_guest_ns","guest_frame_ns","segment"))
            require(end>previous and span>0, "nonmonotonic Java frame data")
            previous=end
            if end-span>=lo*1e6 and end<=hi*1e6:
                usable.append((span,segment))
        if usable:
            # A split segment means pause, ring gap or interrupted recording.
            if len({seg for _,seg in usable})!=1:
                result["frame_refusal"]="multiple frame segments"
            else:
                values=[span/1e6 for span,_ in usable]
                total=sum(values)
                if total < .8*(hi-lo) or total > hi-lo+.001:
                    result["frame_refusal"]="insufficient or overlapping frame intervals"
                else:
                    tail=sorted(values,reverse=True)[:max(1,math.ceil(len(values)/100))]
                    result["frames"]={"frame_ms":stats(values),"interval_count":len(values),
                       "captured_s":round(total/1000,4),"rate_fps":round(len(values)*1000/total,4),
                       "slowest_1pct_mean_fps":round(1000/statistics.mean(tail),4) if len(values)>=100 else None,
                       "hitches_ge_50ms":sum(x>=50 for x in values),"stalls_gt_500ms":sum(x>500 for x in values)}
    if "samples.csv" in members:
        rows=csv_rows(members["samples.csv"],{"elapsed_ms","render_buffer",*SAMPLE_COUNTERS})
        selected=[]
        previous=-1
        for r in rows:
            t=number(r["elapsed_ms"])
            require(t>=0 and t>previous,"nonmonotonic Java sample data")
            previous=t
            if lo<=t<=hi:
                selected.append(r)
                size=r["render_buffer"].replace(" ","")
                if SIZE.fullmatch(size):
                    result["observed_buffer_counts"][size]=result["observed_buffer_counts"].get(size,0)+1
        deltas={}
        if len(selected)>=2:
            for name in SAMPLE_COUNTERS:
                vals=[r[name] for r in selected]
                if all(re.fullmatch(r"[0-9]{1,19}",x) for x in vals):
                    nums=list(map(int,vals))
                    if all(b>=a for a,b in zip(nums,nums[1:])):
                        deltas[name]=nums[-1]-nums[0]
            result["sample_deltas"]=deltas
            result["sample_delta_actual_span_ms"]=round(number(selected[-1]["elapsed_ms"])-number(selected[0]["elapsed_ms"]),3)
    return result

def run(config, base, timezone, duration, trim):
    required={"label","archive","start","end","nominal_scale","observed_render_buffer"}
    require(isinstance(config,dict) and required<=set(config)<=required|{"kgsl","java_window_ms"},
            "unknown or missing run fields")
    label=config["label"]; require(label in ROLES,"invalid run label")
    scale=config["nominal_scale"]
    require(isinstance(scale,str) and re.fullmatch(r"[1-6](?:\.[0-9]{1,2})?x",scale)
            and 1<=float(scale[:-1])<=6,"invalid nominal scale")
    observed=config["observed_render_buffer"]
    require(observed is None or isinstance(observed,str) and SIZE.fullmatch(observed),"invalid observed render buffer")
    start,precision=epoch(config["start"]); end,_=epoch(config["end"])
    lo=start+precision+trim; hi=lo+duration
    require(hi<=end-trim+1e-6,"route interval too short after precision/trim")
    path=base/config["archive"]
    members=archive_read(path)
    candidates=[]
    for name,text in members.items():
        if name.startswith("native/"):
            origin,identity,initial,rows=parse_native(text,timezone)
            selected=native_window(origin,rows,lo,hi)
            if selected: candidates.append((identity,initial,selected))
    require(len(candidates)==1,"route window absent or ambiguous")
    identity,initial,rows=candidates[0]
    require(len(rows)>=max(5,math.floor(duration*.65)),"too few completely contained native rows")
    outputs={(r["renderer"],r["res"]) for r in rows}
    require(len(outputs)==1,"renderer/output changed during route")
    gaps=[b["t_s"]-a["t_s"] for a,b in zip(rows,rows[1:])]
    require(max(gaps,default=0)<=2.0,"native route has an unexplained sampling gap")
    renderer,output=next(iter(outputs))
    require(SIZE.fullmatch(output),"route output dimensions unavailable")
    data={"label":label,"report_sha256":digest(path),"selected_native_rows":len(rows),
          "window_duration_s":duration,"renderer":renderer,"output_resolution":output,
          "nominal_scale_requested":scale,"native_initial_integer_scale":initial,
          "observed_render_buffer":observed,"stats":{k:stats([r[k] for r in rows if k in r and r[k]>=0]) for k in METRICS}}
    if "kgsl" in config: data["kgsl"]=kgsl(base/config["kgsl"],lo,hi)
    if "java_window_ms" in config: data["java"]=java_summary(members,config["java_window_ms"])
    return identity,data

def compare(runs):
    by={r["label"]:r for r in runs}
    require(set(by) in ({"A1","B","A2"},{"COLD","WARM"},ROLES),"require A1/B/A2 and/or COLD/WARM")
    pairs={}
    for name,labels in (("aba",("A1","B","A2")),("cold_warm",("COLD","WARM"))):
        if not set(labels)<=set(by): continue
        rows=[by[label] for label in labels]
        require(len({(r["renderer"],r["output_resolution"]) for r in rows})==1,"renderer/output differs across comparison")
        if name=="aba":
            require(rows[0]["nominal_scale_requested"]==rows[2]["nominal_scale_requested"],"A1/A2 nominal settings differ")
            # Identical scale permits same-scale engine/code trials, but does not prove an actual internal change.
        else:
            require(rows[0]["nominal_scale_requested"]==rows[1]["nominal_scale_requested"],"cold/warm scale differs")
        if rows[0]["observed_render_buffer"] and rows[-1]["observed_render_buffer"]:
            require(rows[0]["observed_render_buffer"]==rows[-1]["observed_render_buffer"],"same-setting observed buffers differ")
        output={}
        for metric in METRICS:
            for stat in ("median","p95"):
                values=[r["stats"][metric][stat] if r["stats"][metric] else None for r in rows]
                if any(v is None for v in values): continue
                a=statistics.mean((values[0],values[2])) if name=="aba" else values[0]
                b=values[1]
                output[f"{metric}.{stat}"]={"observations":dict(zip(labels,values)),
                    "b_minus_reference":round(b-a,4),"pct":round(100*(b-a)/a,4) if a else None,
                    "a2_minus_a1":round(values[2]-values[0],4) if name=="aba" else None}
        detail={"native_sample_comparison":output}
        # Never align native and Java clocks by inference. Compare independent
        # Java windows only when their lengths and coverage are comparable.
        javas=[r.get("java") for r in rows]
        if all(javas):
            spans=[j["window_ms"][1]-j["window_ms"][0] for j in javas]
            if max(spans)-min(spans)<=100:
                if all(j["frames"] for j in javas):
                    detail["individual_guest_frame_comparison"]={
                        key:dict(zip(labels,[j["frames"]["frame_ms"][key] for j in javas]))
                        for key in ("median","p95","max")}
                    for key in ("rate_fps","slowest_1pct_mean_fps","hitches_ge_50ms","stalls_gt_500ms"):
                        detail["individual_guest_frame_comparison"][key]=dict(zip(labels,[j["frames"][key] for j in javas]))
                if all(j["sample_deltas"] is not None for j in javas):
                    detail["java_counter_deltas_independent_windows"]={
                        key:dict(zip(labels,[j["sample_deltas"].get(key) for j in javas]))
                        for key in SAMPLE_COUNTERS}
        pairs[name]=detail
    return pairs

def analyze(manifest):
    require(0<manifest.stat().st_size<=32768,"invalid manifest size")
    config=json.loads(manifest.read_text(encoding="utf-8"))
    require(isinstance(config,dict) and set(config)=={"utc_offset","duration_s","trim_s","runs"},"invalid manifest fields")
    match=re.fullmatch(r"([+-])([0-9]{2}):([0-9]{2})",config["utc_offset"])
    require(match and int(match[2])<=14 and int(match[3])<60,"invalid explicit native time zone")
    timezone=dt.timezone(dt.timedelta(minutes=(1 if match[1]=="+" else -1)*(int(match[2])*60+int(match[3]))))
    duration,trim=number(config["duration_s"]),number(config["trim_s"])
    require(10<=duration<=120 and 0<=trim<=30,"invalid duration/trim")
    require(isinstance(config["runs"],list) and 2<=len(config["runs"])<=5,"invalid run count")
    rows=[run(r,manifest.parent,timezone,duration,trim) for r in config["runs"]]
    require(len({identity for identity,_ in rows})==1,"title/revision differs across reports")
    runs=[r for _,r in rows]
    require(len({r["label"] for r in runs})==len(runs),"duplicate run label")
    return {"runs":runs,"comparison":compare(runs),"limits":[
       "Native timestamps assume unchanged device wall clock and supplied UTC offset. Fully-contained rolling history selected; no interpolation or padding.",
       "Native p95 refers to logged rolling values (~1Hz), NOT individual frame p95. Renderer phases overlap; never sum as exclusive CPU/GPU time.",
       "Native output resolution and requested nominal scale do not prove actual internal buffers. Observed HUD value is operator evidence only; Java sampled render_buffer is separate.",
       "Shader builds/build_ms are native observations, not cumulative counter deltas. Optional Java counter deltas require independent elapsed-window anchors; archive misses are not equivalent to runtime shader compilation.",
       "KGSL busy/total is device aggregate, not app-only GPU time. Temperature/clock correlation cannot establish throttling alone.",
       "A/B/A drift and cold/warm comparison are associations only. Same route/input/profile/thermal state is an operator prerequisite, not inferred from logs. No causal speed or release claim."]}

def main():
    parser=argparse.ArgumentParser(description=__doc__,formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("manifest",type=Path)
    args=parser.parse_args()
    try:
        print(json.dumps(analyze(args.manifest),indent=2,allow_nan=False))
    except (OSError,ValueError,TypeError,KeyError,csv.Error,zipfile.BadZipFile,UnicodeError):
        # Exception paths or malformed arbitrary payloads must not be echoed.
        print("INVALID/INSUFFICIENT performance report or matched window.",file=sys.stderr)
        return 2
    return 0
if __name__=="__main__":
    sys.exit(main())
