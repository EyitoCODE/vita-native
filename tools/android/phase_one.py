"""Source adaptations shared by packaged and split Android runtimes."""
from pathlib import Path
import shutil


def integrate_phase_one(root, replace):
    integrate_controls(root, replace)
    integrate_display(root, replace)
    gpu = root / 'gfx/gfx_gpu.c'
    soft = root / 'gfx/gfx_soft.c'
    kernel = root / 'core/kernel.c'
    libc = root / 'core/libc.c'
    shutil.copyfile(Path(__file__).with_name('texture_decode.h'), soft.with_name('texture_decode.h'))
    code = soft.read_text(encoding='utf-8')
    if 'vita_swizzled(' not in code:
        anchor = 'void gfx_decode_texture_rgba8(const GfxTexture *t, uint8_t *out) {'
        code = replace(code, anchor, '#include "texture_decode.h"\n' + anchor + '''
#ifdef __ANDROID__
    if ((t->format & 0xff007000u) == 0x0c000000u && vita_swizzled(t, out)) return;
#endif''')
        soft.write_text(code, encoding='utf-8')

    code = libc.read_text(encoding='utf-8')
    if 'vita_roundf' not in code:
        anchor = 'static void h_exp2f(Cpu *c)'
        names = ('roundf', 'truncf', 'log2f', 'hypotf', 'copysignf')
        functions = ''.join('static void vita_%s(Cpu *c) { F0 = %s(%s); }\n' %
                            (name, name, 'F0, F1' if name in names[-2:] else 'F0') for name in names)
        code = replace(code, anchor, functions + anchor)
        anchor = '{"exp2f", h_exp2f},'
        code = replace(code, anchor, anchor + ''.join(' {"%s", vita_%s},' % (n,n) for n in names))
        code = replace(code, 'memmove(G(A0), G(A1), A2); watch_bulk(A0, A2);',
                       '''uint32_t dst = A0, src = A1, size = A2;
    if ((dst > src ? dst-src : src-dst) >= size) memcpy(G(dst), G(src), size);
    else memmove(G(dst), G(src), size);
    watch_bulk(dst, size);''')
        libc.write_text(code, encoding='utf-8')

    code = kernel.read_text(encoding='utf-8')
    if 'vita_schedule' not in code:
        anchor = 'static void *thread_main(void *p) {'
        code = replace(code, anchor, '''#ifdef __ANDROID__
#include <sched.h>
static void vita_schedule(int priority) {
    if (priority >= 160 || !getenv("VITA_BIG_CORES")) return;
    cpu_set_t allowed, fast;
    if (sched_getaffinity(0, sizeof allowed, &allowed)) return;
    unsigned capacity[CPU_SETSIZE] = {0}, peak = 0;
    for (int i = 0; i < CPU_SETSIZE; i++) if (CPU_ISSET(i, &allowed)) {
        char path[96];
        snprintf(path, sizeof path, "/sys/devices/system/cpu/cpu%d/cpu_capacity", i);
        FILE *file = fopen(path, "r");
        if (!file) return;
        int read_ok = fscanf(file, "%u", &capacity[i]);
        fclose(file);
        if (read_ok != 1 || !capacity[i]) return;
        if (capacity[i] > peak) peak = capacity[i];
    }
    CPU_ZERO(&fast);
    int count = 0;
    for (int i = 0; i < CPU_SETSIZE; i++)
        if (capacity[i] && capacity[i] >= peak * 7 / 10) { CPU_SET(i, &fast); ++count; }
    if (count >= 2) sched_setaffinity(0, sizeof fast, &fast);
}
#endif
''' + anchor)
        anchor = 'sched_thread_start(t);   /* admitted'
        code = replace(code, anchor, '''#ifdef __ANDROID__
    vita_schedule(t->init_prio);
#endif
    ''' + anchor)
        kernel.write_text(code, encoding='utf-8')

    code = gpu.read_text(encoding='utf-8')
    if 'vita_dynamic_tick' in code:
        return
    anchor = 'uint64_t rows_gen; uint32_t rows_y0, rows_y1;'
    code = replace(code, anchor, anchor + '\n    uint64_t previous_gen; uint32_t previous_lo, previous_hi;')
    anchor = 'const uint64_t row_generation = e->gen;'
    code = replace(code, anchor, anchor + '''
    if (e->previous_gen == row_generation && y0 >= e->previous_lo && y1 <= e->previous_hi) return;
    if (e->rows_gen == row_generation && (y1 < e->rows_y0 || y0 > e->rows_y1)) {
        e->previous_gen = row_generation;
        e->previous_lo = e->rows_y0;
        e->previous_hi = e->rows_y1;
    }''')
    anchor = 'static int rscale = 1, rscale_req;'
    code = replace(code, anchor, anchor + '''
static int vita_ceiling, vita_goal, vita_next, vita_adjusting;
static int vita_conserve, vita_restore;
#ifdef __ANDROID__
#include <jni.h>
JNIEXPORT void JNICALL Java_dev_vitanative_library_GameHud_conserve(JNIEnv *env, jclass cls, jboolean state) {
    (void)env; (void)cls;
    __atomic_store_n(&vita_conserve, state == JNI_TRUE, __ATOMIC_RELAXED);
}
#endif
static void vita_dynamic_tick(void) {
    static uint64_t last, elapsed, cooldown;
    static unsigned samples, good;
    if (__atomic_load_n(&vita_conserve, __ATOMIC_RELAXED)) {
        if (!vita_restore) vita_restore = rscale;
        if (rscale > 1) vita_next = 1;
        elapsed = samples = good = 0;
        return;
    }
    if (vita_restore) {
        vita_next = vita_restore;
        vita_restore = 0;
        cooldown = us_now() + 5000000;
        return;
    }
    if (!vita_goal || vita_ceiling <= 1) return;
    uint64_t now = us_now(), dt = now - last;
    last = now;
    if (now < cooldown || dt > 200000 || dt < 1000) {
        elapsed = samples = good = 0;
        return;
    }
    elapsed += dt;
    if (++samples < 60) return;
    uint64_t avg = elapsed / samples;
    elapsed = samples = 0;
    if (avg > 1100000u / vita_goal) {
        good = 0;
        if (rscale > 1) vita_next = rscale - 1;
    } else if (avg <= 1010000u / vita_goal && rscale < vita_ceiling) {
        if (++good >= 5) vita_next = rscale + 1;
    } else good = 0;
    if (vita_next) { good = 0; cooldown = now + 5000000; }
}''')
    anchor = 'if (getenv("RECOMP_GFX_CHECK")) n = 1;'
    code = replace(code, anchor, anchor + '''
    const char *goal = getenv("VITA_DYNAMIC_FPS");
    vita_ceiling = n;
    if (goal && (atoi(goal) == 30 || atoi(goal) == 60)) vita_goal = atoi(goal);''')
    anchor = 'int req = __atomic_exchange_n(&rscale_req, 0, __ATOMIC_RELAXED); if (req && req != rscale && gpu())'
    code = replace(code, anchor, '''int req = __atomic_exchange_n(&rscale_req, 0, __ATOMIC_RELAXED);
      if (req) { vita_goal = 0; if (vita_restore) vita_restore = req; }
      vita_adjusting = !req && vita_next;
      if (!req) req = vita_next;
      vita_next = 0;
      if (req && req != rscale && gpu())''')
    anchor = 'settings_set_int("render_scale", n); settings_save();'
    code = replace(code, anchor, 'if (!vita_adjusting) { ' + anchor + ' }')
    anchor = '\n\thud_note_present(base);'
    code = replace(code, anchor, anchor + '\n    vita_dynamic_tick();')
    gpu.write_text(code, encoding='utf-8')


def integrate_controls(root, replace):
    window = root / 'ui/window.c'
    code = window.read_text(encoding='utf-8')
    if 'VITA_REAR_AXIS' not in code:
        anchor = 'int port = cur_mode - 1;'
        code = replace(code, anchor, anchor + '''
                static int rear_axis = -1;
                static double rear_factor = 1;
                if (rear_axis < 0) {
                    const char *a = getenv("VITA_REAR_AXIS"), *s = getenv("VITA_REAR_SPEED");
                    rear_axis = a ? atoi(a) : 0;
                    int speed = s ? atoi(s) : 0;
                    rear_factor = speed == 2 ? 0.5 : speed == 3 ? 1.5 : speed == 4 ? 2.0 : 1.0;
                }
                const double cursor_dt = port ? dt * rear_factor : dt;''')
        start = code.index('static int rear_axis')
        axis = 'float mag = sqrtf(ax * ax + ay * ay);'
        at = code.index(axis,start)
        code = code[:at] + '''if (port && (rear_axis == 2 || rear_axis == 4)) ax = -ax;
                    if (port && (rear_axis == 3 || rear_axis == 4)) ay = -ay;
                    ''' + code[at:]
        scale = 'settings_float("touch_cursor_speed", 1.0) * dt'
        code = code[:start] + code[start:].replace(scale,scale.replace('* dt','* cursor_dt'),2)
        window.write_text(code, encoding='utf-8')
    motion = root / 'input/motion.c'
    code = motion.read_text(encoding='utf-8')
    if 'VITA_GYRO_CAL' not in code:
        anchor = 'void motion_feed_gyro(const float s[3], uint64_t t_ns) { if (use_virt != 1) feed_gyro(s, t_ns, settings_float("gyro_sens", 1.0)); }'
        code = replace(code,anchor,'''#include <stdlib.h>
static unsigned vita_samples;
static float vita_sum[3], vita_bias[3];
static uint64_t vita_first;
static int vita_ready, vita_calibrate = -1;
static void vita_reset_motion(void) {
    vita_samples = vita_ready = 0;
    memset(vita_sum, 0, sizeof vita_sum);
    memset(vita_bias, 0, sizeof vita_bias);
}
void motion_feed_gyro(const float s[3], uint64_t t_ns) {
    if (use_virt == 1) return;
    float adjusted[3];
    pthread_mutex_lock(&mx);
    if (vita_calibrate < 0) vita_calibrate = getenv("VITA_GYRO_CAL") != NULL;
    if (vita_calibrate && !vita_ready) {
        if (s[0]*s[0]+s[1]*s[1]+s[2]*s[2] > 0.0025f || !isfinite(s[0]+s[1]+s[2])) vita_reset_motion();
        else {
            if (!vita_samples) vita_first = t_ns;
            ++vita_samples;
            for (int i=0;i<3;i++) vita_sum[i] += s[i];
            if (vita_samples >= 30 && t_ns > vita_first && t_ns-vita_first >= 1000000000ull) {
                for (int i=0;i<3;i++) vita_bias[i] = vita_sum[i]/vita_samples;
                vita_ready = 1;
            }
        }
    }
    for (int i=0;i<3;i++) adjusted[i] = s[i]-vita_bias[i];
    pthread_mutex_unlock(&mx);
    feed_gyro(adjusted,t_ns,settings_float("gyro_sens",1.0));
}''')
        anchor = 'void motion_lost(void) { pthread_mutex_lock(&mx);'
        code = replace(code,anchor,anchor+' vita_reset_motion();')
        motion.write_text(code, encoding='utf-8')


def integrate_display(root, replace):
    window = root / 'ui/window.c'
    code = window.read_text(encoding='utf-8')
    if 'VITA_RATIO' not in code:
        anchor = 'int explicit_ratio = a > 0;'
        code = replace(code, anchor, '''static float custom = -1.0f;
    if (custom < 0) {
        const char *ratio = getenv("VITA_RATIO");
        custom = ratio ? (float)atof(ratio) : 0.0f;
    }
    if (custom >= 1.323f && custom <= 4.412f) {
        a = custom;
        b[0] = 0;
    }
    ''' + anchor)
        window.write_text(code, encoding='utf-8')
    gpu = root / 'gfx/gfx_gpu.c'
    code = gpu.read_text(encoding='utf-8')
    if 'VITA_FSR_INPUT' not in code:
        anchor = 'static int fsr_render_scale(void) {'
        code = replace(code, anchor, anchor + '''
    static int mode = -1;
    if (mode < 0) {
        const char *choice = getenv("VITA_FSR_INPUT");
        mode = choice ? atoi(choice) : 0;
    }
    if (mode == 2 || mode == 3) {
        if (rscale < 2) return 0;
        return mode == 2 ? rscale - 1 : rscale / 2;
    }
    ''')
        gpu.write_text(code, encoding='utf-8')
    post = root / 'gfx/post.c'
    code = post.read_text(encoding='utf-8')
    if 'vita_rcas' not in code:
        anchor = 'if (sharp < 0) sharp = 0;'
        code = replace(code, anchor, '''static int vita_rcas = -1;
    if (vita_rcas < 0) {
        const char *v = getenv("RECOMP_FSR_SHARPNESS");
        vita_rcas = v && atof(v) >= 0;
    }
    if (vita_rcas && gfx_gpu_fsr_active()) sharp = 0;
    ''' + anchor)
        post.write_text(code, encoding='utf-8')
