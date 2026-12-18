#ifdef __ANDROID__
#include <jni.h>
#include <pthread.h>
#include <time.h>
#include <stdlib.h>
#include <android/log.h>
static pthread_mutex_t vita_flip_lock = PTHREAD_MUTEX_INITIALIZER;
static jlong vita_flips[128], vita_flip_count;
static void vita_record_flip(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    pthread_mutex_lock(&vita_flip_lock);
    jlong now = (jlong)t.tv_sec * 1000000000LL + t.tv_nsec;
    static int trace = -1;
    if (trace < 0) trace = getenv("VITA_PACE_LOG") != NULL;
    if (trace && vita_flip_count) {
        static jlong start, longest;
        static unsigned total, slow, late;
        jlong delta = now - vita_flips[(vita_flip_count - 1) % 128];
        if (!start) start = now - delta;
        ++total;
        slow += delta > 20000000;
        late += delta >= 50000000;
        if (delta > longest) longest = delta;
        if (now - start >= 2000000000LL) {
            __android_log_print(ANDROID_LOG_DEBUG, "VitaPace",
                "guestUs=%lld flips=%u over20=%u over50=%u maxFlip=%lld",
                (long long)((now-start)/1000), total, slow, late, (long long)(longest/1000));
            start = now;
            total = slow = late = 0;
            longest = 0;
        }
    }
    vita_flips[vita_flip_count++ % 128] = now;
    pthread_mutex_unlock(&vita_flip_lock);
}
JNIEXPORT jlong JNICALL Java_dev_vitanative_library_FrameGeneration_latestFlip(JNIEnv *env, jclass type) {
    (void)env;
    (void)type;
    pthread_mutex_lock(&vita_flip_lock);
    jlong timestamp = vita_flip_count ? vita_flips[(vita_flip_count - 1) % 128] : 0;
    pthread_mutex_unlock(&vita_flip_lock);
    return timestamp;
}
JNIEXPORT jlong JNICALL Java_dev_vitanative_library_GameHud_snapshot(JNIEnv *env, jclass type, jlongArray dest) {
    (void)type;
    if ((*env)->GetArrayLength(env, dest) < 128) return 0;
    jlong copy[128];
    pthread_mutex_lock(&vita_flip_lock);
    jlong count = vita_flip_count;
    for (int i = 0; i < 128; ++i) copy[i] = vita_flips[i];
    pthread_mutex_unlock(&vita_flip_lock);
    (*env)->SetLongArrayRegion(env, dest, 0, 128, copy);
    return count;
}
#else
static void vita_record_flip(void) {}
#endif
