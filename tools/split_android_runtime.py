"""Enable a separate Android guest module in a local nativ-SP checkout."""

import argparse
from pathlib import Path
import shutil

from hosted_android import replace
from trophy_chime import install_trophy_chime
from trophy_notification import install_trophy_notification


def pipeline_and_transfers(root):
    source = root / 'gfx/gfx_gpu.c'
    code = source.read_text(encoding='utf-8')
    if 'vita_pipeline_prepared' not in code:
        anchor = 'j->p->pipe = pp;'
        code = replace(code, anchor, '''#ifdef __ANDROID__
    if (pp) {
        uint32_t *counter = j->p->prebuilt ? &vita_pipeline_prepared : &vita_pipeline_live;
        __atomic_add_fetch(counter, 1, __ATOMIC_RELAXED);
    }
#endif
    ''' + anchor)
    if 'vita_pipeline_seed' in code:
        source.write_text(code, encoding='utf-8')
        return
    # Prefer recorded states. Without a single recipe, give the predictor one
    # opaque RGBA8 state using the renderer's own packing and cull conventions.
    anchor = 'if (pipe_predict_on()) { pred_states(); if (rc.npst) rc.stand_vs = stand_in_vs(); }'
    code = replace(code, anchor, '''if (pipe_predict_on()) {
            pred_states();
            if (!rc.npst && getenv("VITA_PIPELINE_SEED")) {
                GfxDraw vita_pipeline_seed = {0};
                vita_pipeline_seed.blend.mask = 15;
                pipe_state(&vita_pipeline_seed, 0, TK_U8, 0, 0, SDL_GPU_CULLMODE_NONE, 0,
                           rc.pst[rc.npst++]);
            }
            if (rc.npst) rc.stand_vs = stand_in_vs();
        }''')
    # Overlapping downloads of a single target generation can share their
    # resident rows. A request surrounding the old interval still uses one
    # contiguous copy instead of paying for two separate submits and waits.
    anchor = 'static void target_download_rows(TargetEntry *e, uint32_t y0, uint32_t y1) {'
    at = code.index(anchor)
    boundary = code.index('uint64_t tdl0 = us_now();', at)
    code = code[:boundary] + '''const uint64_t row_generation = e->gen;
    uint32_t resident_lo = y0, resident_hi = y1;
    if (e->rows_gen == row_generation && e->rows_y0 < e->rows_y1 &&
            y0 <= e->rows_y1 && y1 >= e->rows_y0) {
        if (e->rows_y0 < resident_lo) resident_lo = e->rows_y0;
        if (e->rows_y1 > resident_hi) resident_hi = e->rows_y1;
        if (y0 >= e->rows_y0) y0 = e->rows_y1;
        else if (y1 <= e->rows_y1) y1 = e->rows_y0;
        if (y0 >= y1) return;
    }
    ''' + code[boundary:]
    code = replace(code, 'e->rows_gen = e->gen; e->rows_y0 = y0; e->rows_y1 = y1;',
                   'e->rows_gen = row_generation; e->rows_y0 = resident_lo; e->rows_y1 = resident_hi;')
    # Retain fences until either reuse or a periodic sweep. Same-lap upload
    # allocations never overlap, so querying every fence per upload is wasteful.
    anchor = 'for (int i = 0; i < ntring_use; i++) {'
    code = replace(code, anchor, '''static unsigned vita_sweep;
    const int collect = (++vita_sweep % 16 == 0) || ntring_use >= NTRING_USE - 1;
    for (int i = 0; i < ntring_use; i++) {''')
    code = replace(code, 'else if (SDL_QueryGPUFence(gpu(), u->f)) SDL_ReleaseGPUFence(gpu(), u->f);',
                   'else if (collect && SDL_QueryGPUFence(gpu(), u->f)) SDL_ReleaseGPUFence(gpu(), u->f);')
    source.write_text(code, encoding='utf-8')


def shader_archive(root):
    pipeline_and_transfers(root)
    from android.phase_one import integrate_phase_one
    integrate_phase_one(root, replace)
    gpu = root / 'gfx/gfx_gpu.c'
    spirv = root / 'gfx/usse_spirv.c'
    code = gpu.read_text(encoding='utf-8')
    translator = spirv.read_text(encoding='utf-8')
    shutil.copyfile(Path(__file__).with_name('android') / 'shader_archive.h', gpu.with_name('shader_archive.h'))
    if 'int vita_spv_defaults(void)' not in translator:
        translator += '''
#ifdef __ANDROID__
int vita_spv_defaults(void) {
    return canon_vary && fetch_mode == 1 && f16_mode() == 1 && !f16_lean &&
           !dynamic_smp_on() && !getenv("RECOMP_GPU_F16_COMPACT") &&
           !getenv("RECOMP_GPU_REGSPLIT") && !getenv("RECOMP_PROBE") &&
           !getenv("RECOMP_SHADER_RECIPES_VERIFY");
}
void vita_spv_restore_reads(const uint32_t *bits) { memcpy(sa_read, bits, sizeof sa_read); }
#endif
'''
        spirv.write_text(translator, encoding='utf-8')
    if 'vita_cached_spv(' in code:
        return
    anchor = 'static int shader_translate(ShaderEntry *e,'
    code = replace(code, anchor, '#include "shader_archive.h"\n' + anchor)
    anchor = 'SpirvModule m = usse_spirv_translate(prog, vl, fl, sa_tex_unit, 16, smp_units, &nsmp,'
    code = replace(code, anchor, '''SpirvModule m;
#ifdef __ANDROID__
    if (!vita_cached_spv(e, prog, sa_tex_unit, vf, &m, smp_units, &nsmp))
#endif
        m = usse_spirv_translate(prog, vl, fl, sa_tex_unit, 16, smp_units, &nsmp,''')
    gpu.write_text(code, encoding='utf-8')


def padded_views(root):
    soft = root / 'gfx/gfx_soft.c'
    decode = soft.read_text(encoding='utf-8')
    if 'Vita linear RGBA' not in decode:
        anchor = '} else if (base == 0x0c000000u) {   /* U8U8U8U8: bytes'
        decode = replace(decode, anchor, '''} else if (base == 0x0c000000u && !sw && !(t->u_mode & 0x30)) {
        /* Vita linear RGBA: preserve explicit stride and row alignment. */
        for (uint32_t y = 0; y < h; ++y)
            memcpy(out + (size_t)y * w * 4, G(t->data + 4 * texel_index(t, 0, y)), (size_t)w * 4);
        fast = 1;
    ''' + anchor)
        soft.write_text(decode, encoding='utf-8')
    source = root / 'gfx/gfx_gpu.c'
    code = source.read_text(encoding='utf-8')
    snippet = Path(__file__).with_name('android').joinpath('padded_view.h').read_text(encoding='utf-8')
    anchor = "/* the texture's binding when it reads a render target's memory:"
    if 'vita_padded_view(' in code:
        start = code.index('/* A taller linear texture can include')
        end = code.index(anchor, start)
        source.write_text(code[:start] + snippet + '\n' + code[end:], encoding='utf-8')
        return
    code = replace(code, anchor, snippet + '\n' + anchor)
    anchor = 'if (best && !dbest && gfx_texture_levels(tex) > 1 && !no_views())'
    code = replace(code, anchor, '''if (best && !dbest && !no_views() && !getenv("RECOMP_GPU_DEBUG_NO_RTT")) {
        TexEntry *padded = vita_padded_view(tex, best, snap2);
        if (padded) return padded;
    }
    ''' + anchor)
    source.write_text(code, encoding='utf-8')


def frame_stats(root):
    window = root / 'ui/window.c'
    ui = window.read_text(encoding='utf-8')
    if 'vita_exit_state' not in ui:
        bridge = Path(__file__).with_name('android').joinpath('window_lifecycle.h').read_text(encoding='utf-8')
        anchor = 'static int self_paced; static uint64_t last_paced_us;'
        ui = replace(ui, anchor, bridge + '\n' + anchor)
        anchor = 'if (overlay_wants_quit())'
        ui = replace(ui, anchor, '''if (vita_park_window()) { SDL_Delay(4); continue; }
        ''' + anchor)
        anchor = 'if (e.type == SDL_EVENT_QUIT && !overlay_quit_confirm())'
        ui = replace(ui, anchor, '''if (e.type == SDL_EVENT_QUIT && (vita_window_parked() || !overlay_quit_confirm()))''')
        anchor = 'uint64_t t_blit3 = now_us();'
        ui = replace(ui, anchor, anchor + '''
        vita_window_sample(t_blit3, t_blit2 - t_blit1, t_blit3 - t_blit2,
                           submitted && has_picture && gsrc && gshow >= 0 ? gready_us[gshow] : 0);''')
        window.write_text(ui, encoding='utf-8')
    source = root / 'gfx/display.c'
    code = source.read_text(encoding='utf-8')
    snippet = Path(__file__).with_name('android').joinpath('frame_stats.h').read_text(encoding='utf-8')
    if 'vita_record_flip' in code:
        if 'Java_dev_vitanative_library_FrameGeneration_latestFlip' not in code:
            anchor = 'JNIEXPORT jlong JNICALL Java_dev_vitanative_library_GameHud_snapshot'
            start = snippet.index('JNIEXPORT jlong JNICALL Java_dev_vitanative_library_FrameGeneration_latestFlip')
            source.write_text(replace(code, anchor, snippet[start:snippet.index(anchor)] + anchor),
                              encoding='utf-8')
        return
    code = replace(code, 'static void h_set_frame_buf(Cpu *c) {',
                   snippet + '\nstatic void h_set_frame_buf(Cpu *c) {\n    vita_record_flip();')
    source.write_text(code, encoding='utf-8')


def profile_trophies(root):
    """Redirect unlock state only. Trophy definitions still come from app0."""
    source = root / 'core' / 'trophy.c'
    if not source.exists():
        return
    code = source.read_text(encoding='utf-8')
    if 'VITA_TROPHY_FOLDER' in code:
        return
    code = replace(code, 'static void state_path(', '''static const char *vita_trophy_folder(void) {
    const char *folder = getenv("VITA_TROPHY_FOLDER");
    return folder && *folder ? folder : "trophy";
}
static void state_path(''')
    code = replace(code, '"%s/trophy/%s.dat", fs_root(), x->id',
                   '"%s/%s/%s.dat", fs_root(), vita_trophy_folder(), x->id')
    code = replace(code, '"%s/trophy", fs_root()', '"%s/%s", fs_root(), vita_trophy_folder()')
    code = replace(code, 'if (num > 99) { RET(E_INVALID_NPCOMMID); return; }',
                   '''if (num > 99) { RET(E_INVALID_NPCOMMID); return; }
    for (int j = 0; j < 9; j++) {
        if (!((id[j] >= 'A' && id[j] <= 'Z') || (id[j] >= '0' && id[j] <= '9'))) {
            RET(E_INVALID_NPCOMMID); return;
        }
    }''')
    code = replace(code, 'state_load(x); x->used = 1;', r'''state_load(x); x->used = 1;
    char folder[1024], catalog[1200];
    snprintf(folder, sizeof folder, "%s/%s", fs_root(), vita_trophy_folder());
    mkdir(folder, 0755);
    snprintf(catalog, sizeof catalog, "%s/%s.count", folder, x->id);
    FILE *total = fopen(catalog, "wb");
    if (total) { fprintf(total, "%d", x->count); fclose(total); }''')
    source.write_text(code, encoding='utf-8')


def improve_audio(root):
    """Respect ADTS frame boundaries and convert additional FFmpeg PCM layouts."""
    source = root / 'audio' / 'audiodec.c'
    if not source.exists():
        return
    code = source.read_text(encoding='utf-8')
    if 'vita_adts_length' in code:
        return
    code = replace(code, 'AVCodecContext *aac; AVFrame *frame; AVPacket *pkt;',
                   'AVCodecContext *aac; AVFrame *frame; AVPacket *pkt; int vita_adts;')
    code = replace(code, 'd->type = SCE_AUDIODEC_TYPE_AAC;',
                   'd->type = SCE_AUDIODEC_TYPE_AAC; d->vita_adts = adts != 0;')
    code = replace(code, 'static uint32_t decode_aac(', '''static uint32_t vita_adts_length(const uint8_t *p, uint32_t max) {
    if (max < 7 || p[0] != 0xff || (p[1] & 0xf6) != 0xf0) return 0;
    uint32_t length = ((p[3] & 3u) << 11) | ((uint32_t)p[4] << 3) | (p[5] >> 5);
    return length >= ((p[1] & 1) ? 7u : 9u) && length <= max ? length : 0;
}
static uint32_t decode_aac(''')
    code = replace(code, '''memcpy(d->in, G(es + used_total), d->es_max);
		memset(d->in + d->es_max, 0, AV_INPUT_BUFFER_PADDING_SIZE);
		d->pkt->data = d->in; d->pkt->size = (int)d->es_max;''',
                   '''const uint8_t *src = G(es + used_total);
        uint32_t framed = d->vita_adts ? vita_adts_length(src, d->es_max) : 0;
        uint32_t size = framed ? framed : d->es_max;
        memcpy(d->in, src, size);
        memset(d->in + size, 0, AV_INPUT_BUFFER_PADDING_SIZE);
        d->pkt->data = d->in; d->pkt->size = (int)size;''')
    code = replace(code, 'if ((uint32_t)used == d->es_max) while',
                   'if (framed) used = (int)framed;\n        else if ((uint32_t)used == d->es_max) while')
    code = replace(code, 'case AV_SAMPLE_FMT_FLTP: v =', '''case AV_SAMPLE_FMT_S32P: v = (int16_t)(((const int32_t *)fr->extended_data[k])[s] >> 16); break;
            case AV_SAMPLE_FMT_S32: v = (int16_t)(((const int32_t *)fr->data[0])[s * ch + k] >> 16); break;
            case AV_SAMPLE_FMT_DBLP: v = to_s16((float)((const double *)fr->extended_data[k])[s]); break;
            case AV_SAMPLE_FMT_DBL: v = to_s16((float)((const double *)fr->data[0])[s * ch + k]); break;
            case AV_SAMPLE_FMT_FLTP: v =''')
    source.write_text(code, encoding='utf-8')


def integrate(checkout):
    """Move generated guest objects into a separate module linked against libmain.so."""
    root = checkout / 'runtime'
    build = root / 'build.py'
    main = root / 'core' / 'main.c'
    sources = root / 'platform' / 'android' / 'vitanative'
    build_text = build.read_text(encoding='utf-8')
    main_text = main.read_text(encoding='utf-8')
    if 'VITANATIVE_SPLIT_DIR' not in build_text:
        build_text = replace(build_text, '    ENVDEF = [f\'-DRECOMP_BUILTIN_ENV=',
                             '''    split_dir = ENV.get("VITANATIVE_SPLIT_DIR")
    if split_dir and ANDROID != "arm64-v8a":
        die("VITANATIVE_SPLIT_DIR requires TARGET=android-arm64")
    split_sources = os.path.join(RT, "platform", "android", "vitanative")
    ENVDEF = [f'-DRECOMP_BUILTIN_ENV=''')
        build_text = replace(build_text, '    lists = EXTRA + SPIRV_CROSS + AVCODEC + CURL',
                             '''    if split_dir:
        host.append(os.path.join(split_sources, "guest_loader.c"))
        ENVDEF.append("-DVITANATIVE_SPLIT_MODULE")
    lists = EXTRA + SPIRV_CROSS + AVCODEC + CURL''')
        build_text = replace(build_text, '    # (Linux links libm/pthread explicitly;',
                             '''    if split_dir:
        directory = os.path.abspath(split_dir)
        os.makedirs(directory, exist_ok=True)
        OUT = os.path.join(directory, "libmain.so")
        guest_objs = [os.path.join(OBJ, os.path.splitext(os.path.basename(s))[0] + ".o") for s in header]
        objs = [obj for obj in objs if obj not in guest_objs]
        LIBS.append("-Wl,-soname,libmain.so")
    # (Linux links libm/pthread explicitly;''')
        build_text = replace(build_text, '    def beside(src):', '''    if split_dir:
        guest_abi = os.path.join(directory, "guest_module.o")
        subprocess.run([CC, "-c", *FLAGS, os.path.join(split_sources, "guest_module.c"),
                        "-o", guest_abi], check=True)
        guest_name = "libvitanative_muramasa.so"
        module = os.path.join(directory, guest_name)
        temporary = module + ".new"
        subprocess.run([CC, "-shared", "-Wl,--no-undefined", "-Wl,-Bsymbolic-functions",
                        "-Wl,-z,max-page-size=16384", "-Wl,-soname," + guest_name,
                        "-Wl,--version-script=" + os.path.join(split_sources, "guest_module.map"),
                        guest_abi, *guest_objs, OUT, "-lm", "-o", temporary], check=True)
        os.replace(temporary, module)
        say(f"built {module}")
    def beside(src):''')
    if 'VITANATIVE_GUEST_NAME' not in build_text:
        build_text = replace(build_text, '        guest_name = "libvitanative_muramasa.so"',
                             '''        import re
        guest_name = ENV.get("VITANATIVE_GUEST_NAME", "libvitanative_muramasa.so")
        if not re.fullmatch(r"libvitanative_[a-z0-9_]+[.]so", guest_name):
            die("VITANATIVE_GUEST_NAME must be a title-specific libvitanative_*.so basename")''')
    if 'VITANATIVE_SPLIT_MODULE' not in main_text:
        main_text = replace(main_text, 'int main(int argc, char **argv) {',
                            '''#ifdef VITANATIVE_SPLIT_MODULE
int vitanative_load_guest(void);
#endif
int main(int argc, char **argv) {''')
        main_text = replace(main_text, '\tbuiltin_env();',
                            '''#ifdef VITANATIVE_SPLIT_MODULE
    if (!vitanative_load_guest()) return 1;
#endif
\tbuiltin_env();''')
    sources.mkdir(parents=True, exist_ok=True)
    for name in ('guest_module.h', 'guest_module.c', 'guest_module.map', 'guest_loader.c'):
        shutil.copyfile(Path(__file__).with_name('android') / name, sources / name)
    profile_trophies(root)
    install_trophy_chime(root)
    install_trophy_notification(root)
    padded_views(root)
    shader_archive(root)
    frame_stats(root)
    improve_audio(root)
    build.write_text(build_text, encoding='utf-8')
    main.write_text(main_text, encoding='utf-8')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('checkout', type=Path)
    integrate(parser.parse_args().checkout)
