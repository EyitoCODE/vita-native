#!/usr/bin/env python3
"""PC-only numeric graphics conformance gate for a staged native source tree.
No commercial game files, Android device, or network required.
Run on Linux/WSL with a local SDL3 build and Vulkan software driver.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile
import time

ROOT = Path(__file__).resolve().parents[1]

def digest(p):
    return hashlib.sha256(p.read_bytes()).hexdigest()

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--source",type=Path,required=True,help="Staged/integrated native source root")
    p.add_argument("--sdl-include",type=Path,required=True)
    p.add_argument("--sdl-lib",type=Path,required=True)
    p.add_argument("--vk-driver",type=Path,required=True,help="Vulkan ICD JSON; e.g. llvmpipe")
    p.add_argument("--report",type=Path,required=True)
    a=p.parse_args()
    source=a.source.resolve(); rt=source/"runtime"; gfx=rt/"gfx"
    t=ROOT/"tests"
    includes=[f"-I{x}" for x in [gfx,rt/"core",rt/"debug",rt/"platform",source/"recompiler",source,
                                 rt/"ui",rt/"audio",rt/"media",rt/"input",rt/"net"]]
    common=["cc","-std=gnu11","-O2",*includes]
    sections=["-ffunction-sections","-fdata-sections","-Wl,--gc-sections"]
    sdl=[f"-L{a.sdl_lib.resolve()}",f"-Wl,-rpath,{a.sdl_lib.resolve()}","-lSDL3","-lm"]
    cases=[
      ("depth-target-dimensions", "depth-only target and MSAA dimension rules",common+sections+[str(t/"native_depth_only_dims_test.c"),"-pthread","-lm"]),
      ("float-depth-routing", "formats, swizzles and F32M view selection",common+["-Wall","-Werror",str(t/"native_float_depth_view_test.c")]),
      ("stripped-vertex-layout", "reflected, stripped and partially reflected GXP attributes",common+sections+[str(t/"native_stripped_vertex_test.c"),"-lm"]),
      ("vulkan-depth-view","numeric Vulkan attachment/sample/readback oracle; 512 pixels", common+[f"-I{a.sdl_include.resolve()}",str(t/"native_float_depth_gpu_test.c"),*sdl]),
      ("separate-ds-routing","DF32_S8 identity, pitch, layout and plane exclusions",common+["-Wall","-Werror",str(t/"native_separate_depth_stencil_seed.c")]),
      ("vulkan-separate-ds","D32/S8 load, extract, masked writes, swizzles, padded store, independent generations, one fence, map failure and sparse bits",
       common+sections+[f"-I{a.sdl_include.resolve()}",str(t/"native_separate_depth_stencil_gpu_test.c"),
                        str(gfx/"gfx_soft.c"),str(gfx/"gpulock.c"),"-pthread",*sdl]),
      ("mobile-command-capture","three frames, abort/retry, no guest sync or compression",common+[f"-I{t/'fixtures/mobile-capture'}",str(t/"native_graphics_state_capture_test.c"),"-pthread"])
    ]
    # Build81 additions use exact production helpers and old semantic oracles.
    # Keep this harness usable against historical Build78-80 sources.
    if "static VfRecipe vf_recent" in (gfx/"gfx_gpu.c").read_text(encoding="utf8"):
        cases += [
          ("shader-key-static", "old/new equivalence, zero-mask scan elimination and dynamic sampler disabled", common+sections+[str(t/"native_shader_key_zero_mask_test.c"),"-lm"]),
          ("shader-key-dynamic", "old/new equivalence, zero-mask scan elimination and dynamic sampler enabled", common+sections+[str(t/"native_shader_key_zero_mask_test.c"),"-lm"]),
          ("vertex-fetch-recipe", "exact old/new semantic plans, mutable indices/addresses, current layout identity, sparse and overflow fallback", common+sections+[f"-I{a.sdl_include.resolve()}",f"-I{t/'fixtures/vf-recipe'}",str(t/"native_vf_recipe_cache_test.c"),str(gfx/"gfx_soft.c"),str(gfx/"usse.c"),"-pthread",*sdl]),
        ]
    if "AudioPaceState" in (rt/"ui/audio_pace.h").read_text(encoding="utf8"):
        cases.append(("android-audio-pacing","synthetic SDL PCM exact, frame-domain reserve, healthy no-pad, shortfall, partial failure and resampling",common+[f"-I{a.sdl_include.resolve()}",str(t/"native_android_audio_pacing_test.c"),*sdl]))
    if "static int fragment_uniform_push_needed" in (gfx/"gfx_gpu.c").read_text(encoding="utf8"):
        cases += [
          ("null-fragment-uniforms", "actual null shader only, exact real bytes through transitions, failed draws and pass reset", common+sections+[f"-I{a.sdl_include.resolve()}",str(t/"native_null_fragment_uniforms_test.c"),"-lm"]),
          ("vulkan-null-fragment-uniforms", "actual builtin SPIR-V null pipeline and two pushes across real pipeline rebind, exact 16 pixels", common+sections+[f"-I{a.sdl_include.resolve()}",str(t/"native_null_fragment_gpu_test.c"),str(gfx/"usse_spirv.c"),"-pthread",*sdl]),
        ]
    if "#define GFX_DS_S8" in (gfx/"gfx.h").read_text(encoding="utf8"):
        cases += [
          ("stencil-only-s8-dimensions", "S8-only no-color dimensions; preserves old/transient and packed plane gates", common+sections+[str(t/"native_s8_dims_test.c"),"-pthread","-lm"]),
          ("stencil-only-s8-software", "explicit S8 no-Z software linear/tiled storage, raster masks, padding", common+sections+[f"-I{a.sdl_include.resolve()}",str(t/"native_s8_soft_test.c"),str(gfx/"usse.c"),"-pthread","-lm"]),
          ("stencil-only-s8-vulkan", "4096 real Vulkan pixels; independent S-only transfer/store, all byte values and swizzles, masks, padding", common+sections+[f"-I{a.sdl_include.resolve()}",str(t/"native_s8_gpu_test.c"),str(gfx/"gfx_soft.c"),str(gfx/"gpulock.c"),"-pthread",*sdl]),
        ]
    if "one-shot experimental framebuffer transfer" in (gfx/"gfx_gpu.c").read_text(encoding="utf8"):
        cases.append(("vulkan-fetch-copy-blit", "exact partial rectangle, guard and all five ordinary/special color formats, synthetic Vulkan", common+[f"-I{a.sdl_include.resolve()}",str(t/"native_fetch_copy_blit_test.c"),*sdl]))
    if "static void fbs_observe(void)" in (gfx/"gfx_gpu.c").read_text(encoding="utf8"):
        cases.append(("framebuffer-snapshot-observe", "actual opt-in metadata-only counters, conservative pairs, hot table cap and 60-frame reset; unchanged events and draws", common+sections+[f"-I{a.sdl_include.resolve()}",str(t/"native_fb_snapshot_observe_test.c"),"-lm"]))
    env=os.environ.copy()
    env.update(SDL_VIDEODRIVER="offscreen",VK_DRIVER_FILES=str(a.vk_driver.resolve()))
    files=[gfx/n for n in ("gfx.h","gfx_dispatch.c","gfx_gpu.c","gfx_soft.c","view_swz.h","vk_shaders.h","vk_stencil_bit.h","usse.c","usse.h")]
    files.extend([rt/"debug/gfx_capture.c", gfx/"usse_spirv.c", gfx/"pass_count.h", rt/"ui/audio_pace.h", rt/"core/metrics.c", rt/"core/metrics.h"])
    report={"source":str(source),"vk_driver":str(a.vk_driver.resolve()),"source_sha256":{str(f.relative_to(source)):digest(f) for f in files},"tests":[]}
    with tempfile.TemporaryDirectory(prefix="vita-graphics-conformance-") as temp:
        for name,coverage,command in cases:
            binary=Path(temp)/name
            start=time.monotonic()
            compile_result=subprocess.run([*command,"-o",str(binary)],capture_output=True,text=True,timeout=180)
            row={"id":name,"coverage":coverage,"compile_output":compile_result.stdout+compile_result.stderr}
            if compile_result.returncode!=0:
                row.update(status="compile_failed",returncode=compile_result.returncode)
            else:
                try:
                    fixture=Path(temp)/"synthetic.vfm"
                    args=[str(binary),str(fixture)] if name=="mobile-command-capture" else [str(binary)]
                    case_env=dict(env)
                    if name.startswith("shader-key-"): case_env["RECOMP_GPU_DYNAMIC_SMP"]="1" if name.endswith("dynamic") else "0"
                    result=subprocess.run(args,cwd=temp,env=case_env,capture_output=True,text=True,timeout=120)
                    row.update(status="pass" if result.returncode==0 else "fail",returncode=result.returncode,output=result.stdout+result.stderr)
                    if name=="mobile-command-capture" and result.returncode==0:
                        analyzer=Path(temp)/"state-report"
                        parser_compile=subprocess.run([*common,str(ROOT/"tools/graphics_state_report.c"),"-o",str(analyzer)],capture_output=True,text=True,timeout=120)
                        if parser_compile.returncode!=0:
                            row.update(status="fail",output=row["output"]+parser_compile.stdout+parser_compile.stderr)
                        else:
                            parsed=subprocess.run([str(analyzer),str(fixture)],capture_output=True,text=True,timeout=30)
                            if parsed.returncode or "SUMMARY frames=3 scenes=3 draws=3 exact_address_aliases=2" not in parsed.stdout:
                                row["status"]="fail"
                            row["output"]+=parsed.stdout+parsed.stderr
                except subprocess.TimeoutExpired:
                    row.update(status="timeout")
            row["seconds"]=round(time.monotonic()-start,3)
            report["tests"].append(row); print(row["status"].upper(),name,flush=True)
    report["passed"]=sum(row["status"]=="pass" for row in report["tests"])
    a.report.parent.mkdir(parents=True,exist_ok=True)
    a.report.write_text(json.dumps(report,indent=2)+"\n",encoding="utf8")
    if report["passed"]!=len(cases): raise SystemExit(1)

if __name__=="__main__": main()

