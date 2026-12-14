/* Embedded in window.c. The Java menu requests a one-way render stop before
 * Android is allowed to release the Surface. Keep pumping SDL lifecycle events. */
#ifdef __ANDROID__
#include <jni.h>
#include <android/log.h>
#include <stdint.h>
#include <stdlib.h>
enum { VITA_RUNNING, VITA_DRAINING, VITA_PARKED };
static int vita_exit_state;

JNIEXPORT jboolean JNICALL Java_org_projectnativ_app_NativActivity_vitaParkWindow(
        JNIEnv *env, jclass type, jboolean cancel) {
    (void)env;
    (void)type;
    int expected = cancel ? VITA_DRAINING : VITA_RUNNING;
    __atomic_compare_exchange_n(&vita_exit_state, &expected,
        cancel ? VITA_RUNNING : VITA_DRAINING, 0, __ATOMIC_ACQ_REL, __ATOMIC_ACQUIRE);
    return __atomic_load_n(&vita_exit_state, __ATOMIC_ACQUIRE) == VITA_PARKED;
}

static int vita_window_parked(void) {
    return __atomic_load_n(&vita_exit_state, __ATOMIC_ACQUIRE) == VITA_PARKED;
}

static int vita_park_window(void) {
    if (__atomic_load_n(&vita_exit_state, __ATOMIC_RELAXED) == VITA_RUNNING) return 0;
    int expected = VITA_DRAINING;
    /* Called on the SDL thread between submissions, outside the GPU lock.
     * A timeout can cancel only a request that hasn't been acknowledged. */
    __atomic_compare_exchange_n(&vita_exit_state, &expected, VITA_PARKED, 0,
                                __ATOMIC_ACQ_REL, __ATOMIC_ACQUIRE);
    return vita_window_parked();
}

/* Enabled at game launch with log.tag.VitaPace=DEBUG. Count distinct GPU
 * textures by their production timestamp, not repeated swapchain presents. */
static void vita_window_sample(uint64_t now, uint64_t wait, uint64_t submit, uint64_t ready) {
    static int enabled = -1;
    if (enabled < 0) enabled = getenv("VITA_PACE_LOG") != NULL;
    if (!enabled) return;
    static uint64_t start, prev_ready, prev_shown, max_ready, max_shown, max_wait, max_submit;
    static unsigned loops, frames, slow_ready, slow_shown;
    if (!start) start = now;
    ++loops;
    if (wait > max_wait) max_wait = wait;
    if (submit > max_submit) max_submit = submit;
    if (ready && ready > prev_ready) {
        ++frames;
        if (prev_ready) {
            uint64_t gap = ready - prev_ready, interval = now - prev_shown;
            if (gap > max_ready) max_ready = gap;
            if (interval > max_shown) max_shown = interval;
            slow_ready += gap > 20000;
            slow_shown += interval > 20000;
        }
        prev_ready = ready;
        prev_shown = now;
    }
    if (now - start < 2000000) return;
    __android_log_print(ANDROID_LOG_DEBUG, "VitaPace",
        "us=%llu loops=%u frames=%u ready20=%u shown20=%u maxReady=%llu maxShown=%llu maxWait=%llu maxSubmit=%llu",
        (unsigned long long)(now-start), loops, frames, slow_ready, slow_shown,
        (unsigned long long)max_ready, (unsigned long long)max_shown,
        (unsigned long long)max_wait, (unsigned long long)max_submit);
    start = now;
    loops = frames = slow_ready = slow_shown = 0;
    max_ready = max_shown = max_wait = max_submit = 0;
}
#else
#define vita_park_window() 0
#define vita_window_parked() 0
#define vita_window_sample(...) ((void)0)
#endif
