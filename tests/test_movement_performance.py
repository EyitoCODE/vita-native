"""Synthetic original report fixtures for the offline movement analyzer."""
from pathlib import Path
import csv
import datetime as dt
import io
import json
import subprocess
import sys
import tempfile
import unittest
import zipfile

sys.path.insert(0,str(Path(__file__).resolve().parents[1]/"tools"))
import analyze_movement_performance as m

ORIGIN=dt.datetime(2026,1,1,tzinfo=dt.timezone.utc).timestamp()
def native(fps=30, output="1920x1080", title="PCSE99999", gap=False, duplicate=False):
    fields=["t_s","fps","frame_avg_ms","frame_max_ms","renderer","res",
            "shader_builds","build_ms","draw_path_ms","ds_wait_ms","render_ms","low1pct_fps_10s"]
    f=io.StringIO()
    w=csv.writer(f,lineterminator="\n"); w.writerow(fields)
    for i in range(40):
        if gap and 10<=i<=15: continue
        w.writerow([i,fps,1000/fps,40,"soft" if i==0 else "gpu","0x0" if i==0 else output,
                    1,2,20,4,30,24])
        if duplicate and i==15: w.writerow([i,fps,1000/fps,40,"gpu",output,1,2,20,4,30,24])
    return ("# nativ performance log\n# nativ -, title "+title+" 01.00\n"+
       "# 2026-01-01 00:00:00, 8 logical processors\n# renderer: soft, render scale 2, window 0x0\n"+f.getvalue())

def java(segment_break=False, sparse=False):
    frames="elapsed_guest_ns,guest_frame_ns,segment\n"
    for i in range(1,331 if not sparse else 30):
        frames+=f"{i*33333333},33333333,{2 if segment_break and i>150 else 1}\n"
    s=io.StringIO(); w=csv.writer(s,lineterminator="\n")
    w.writerow(["elapsed_ms","render_buffer",*m.SAMPLE_COUNTERS])
    for i in range(12):
        w.writerow([i*1000,"960 x 544",i,2*i,3*i,0,0,0])
    return {"frames.csv":frames,"samples.csv":s.getvalue()}

class MovementTest(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory()
        self.root=Path(self.temp.name)
    def tearDown(self): self.temp.cleanup()
    def make_run(self,label, fps=30,output="1920x1080",title="PCSE99999",gap=False,duplicate=False,with_java=False):
        path=self.root/(label+".zip")
        with zipfile.ZipFile(path,"w") as z:
            z.writestr("native/perf-20260101-000000.csv",native(fps,output,title,gap,duplicate))
            if with_java:
                for k,v in java().items():z.writestr(k,v)
        return {"label":label,"archive":path.name,"start":str(int(ORIGIN+3)),"end":str(int(ORIGIN+30)),
                "nominal_scale":"1x" if label=="B" else "2x",
                "observed_render_buffer":"960x544" if label=="B" else "1920x1088"}
    def write_manifest(self,runs):
        path=self.root/"manifest.json"
        path.write_text(json.dumps({"utc_offset":"+00:00","duration_s":20,"trim_s":2,"runs":runs}),encoding="utf8")
        return path
    def test_actual_cli_aba_no_private_output(self):
        rows=[self.make_run("A1",22),self.make_run("B",30),self.make_run("A2",22)]
        path=self.write_manifest(rows)
        tool=Path(m.__file__)
        run=subprocess.run([sys.executable,str(tool),str(path)],capture_output=True,text=True,check=True)
        result=json.loads(run.stdout)
        delta=result["comparison"]["aba"]["native_sample_comparison"]["fps.median"]
        self.assertEqual(delta["b_minus_reference"],8)
        self.assertEqual(delta["a2_minus_a1"],0)
        self.assertNotIn("PCSE99999",run.stdout)
        self.assertNotIn(str(self.root),run.stdout)
        self.assertEqual(result["runs"][1]["output_resolution"],"1920x1080")
        self.assertEqual(result["runs"][1]["observed_render_buffer"],"960x544")
        self.assertLess(result["runs"][1]["stats"]["low1pct_fps_10s"]["n"],result["runs"][1]["selected_native_rows"])
    def test_refuse_different_output_title_and_gap(self):
        for change in ({"output":"1280x720"},{"title":"PCSE99998"},{"gap":True},{"duplicate":True}):
            with self.subTest(change=change):
                rows=[self.make_run("A1"),self.make_run("B",**change),self.make_run("A2")]
                with self.assertRaises(ValueError):m.analyze(self.write_manifest(rows))
    def test_kgsl_timestamp_and_weight(self):
        p=self.root/"kgsl.txt"
        p.write_text("\n".join(f"{int(ORIGIN+i)} {busy} 1000" for i,busy in [(1,100),(2,100),(3,800),(4,600),(5,400),(6,100)]))
        report=m.kgsl(p,ORIGIN+2,ORIGIN+6)
        self.assertEqual(report["n"],3)
        self.assertEqual(report["weighted_busy_pct"],60)
        p.write_text("100 200\n100 200\n100 200\n")
        with self.assertRaises(ValueError):m.kgsl(p,ORIGIN+2,ORIGIN+6)
    def test_individual_guest_intervals_and_counter_deltas(self):
        result=m.java_summary(java(),[1000,11000])
        self.assertAlmostEqual(result["frames"]["rate_fps"],30,places=3)
        self.assertEqual(result["frames"]["hitches_ge_50ms"],0)
        self.assertEqual(result["sample_deltas"]["pipeline_live_total"],30)
        self.assertEqual(result["observed_buffer_counts"],{"960x544":11})
        self.assertIsNone(m.java_summary(java(segment_break=True),[1000,11000])["frames"])
        self.assertIsNone(m.java_summary(java(sparse=True),[1000,11000])["frames"])
    def test_cold_warm_java_compare_and_unavailable(self):
        cold=self.make_run("COLD",22,with_java=True); warm=self.make_run("WARM",30,with_java=True)
        for row in (cold,warm):row["java_window_ms"]=[1000,11000]
        result=m.analyze(self.write_manifest([cold,warm]))
        self.assertIn("individual_guest_frame_comparison",result["comparison"]["cold_warm"])
        self.assertIn("java_counter_deltas_independent_windows",result["comparison"]["cold_warm"])
        cold.pop("java_window_ms"); result=m.analyze(self.write_manifest([cold,warm]))
        self.assertNotIn("individual_guest_frame_comparison",result["comparison"]["cold_warm"])
    def test_short_route_and_duplicate_archive_member(self):
        rows=[self.make_run("A1"),self.make_run("B"),self.make_run("A2")]
        rows[1]["end"]=rows[1]["start"]
        with self.assertRaises(ValueError):m.analyze(self.write_manifest(rows))
        with zipfile.ZipFile(self.root/"A1.zip","a") as z:z.writestr("unexpected.txt","private data")
        with self.assertRaises(ValueError):m.archive_read(self.root/"A1.zip")

if __name__=="__main__": unittest.main()
