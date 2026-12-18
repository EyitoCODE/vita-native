#pragma once
#include <atomic>
#include <chrono>
#include <cstdint>
#include <jni.h>

// The render loop owns one processor. Settings are written by the Android UI
// before the first input arrives, while policy state belongs to the worker.
static std::atomic<bool> vitaAdaptiveEnabled{false};
static std::atomic<bool> vitaText{false}, vitaConserve{false};
extern "C" JNIEXPORT void JNICALL
Java_com_lsfg_android_session_NativeBridge_setProtection(JNIEnv*, jclass, jboolean text, jboolean conserve) {
    vitaText.store(text == JNI_TRUE);
    vitaConserve.store(conserve == JNI_TRUE);
}
static std::atomic<bool> vitaAdaptivePaused{false};
static std::atomic<int> vitaActiveSlots{1};
extern "C" JNIEXPORT jint JNICALL
Java_com_lsfg_android_session_NativeBridge_activeMultiplier(JNIEnv*, jclass) {
    return vitaActiveSlots.load(std::memory_order_relaxed);
}
extern "C" JNIEXPORT void JNICALL
Java_com_lsfg_android_session_NativeBridge_setAdaptive(JNIEnv*, jclass, jboolean enabled) {
    vitaAdaptiveEnabled.store(enabled == JNI_TRUE);
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_lsfg_android_session_NativeBridge_adaptivePaused(JNIEnv*, jclass) {
    return vitaAdaptivePaused.load() ? JNI_TRUE : JNI_FALSE;
}

struct VitaCadence {
    int64_t previous = 0, retryAt = 0, lastRefresh = 0;
    double period = 0;
    int pressure = 0, saturated = 0, room = 0;
    bool paused = false, resume = false;

    unsigned slots(unsigned requested) const {
        if (!vitaAdaptiveEnabled.load() || lastRefresh <= 0 || period <= 0) return requested;
        // Avoid oscillating up to a mode that only just exceeds the panel rate.
        // Saturation and GPU pressure are handled separately by bypass().
        unsigned fitting = static_cast<unsigned>(period / lastRefresh + 0.12);
        if (fitting < 2) fitting = 2;
        return fitting < requested ? fitting : requested;
    }

    bool bypass(int64_t stamp, int64_t refresh, int64_t now) {
        resume = false;
        if (vitaConserve.load()) {
            paused = true;
            previous = 0;
            period = 0;
            retryAt = now;
            vitaAdaptivePaused.store(true);
            return true;
        }
        if (!vitaAdaptiveEnabled.load()) {
            resume = paused;
            paused = false;
            vitaAdaptivePaused.store(false);
            return false;
        }
        if (lastRefresh != refresh) {
            lastRefresh = refresh;
            previous = 0;
            retryAt = now;
        }
        const int64_t delta = stamp > previous && previous > 0 ? stamp - previous : 0;
        previous = stamp;
        if (delta <= 0 || delta > 100000000) {
            period = 0;
            pressure = saturated = room = 0;
        } else {
            period = period == 0 ? double(delta) : 0.85 * period + 0.15 * delta;
            // Require sustained evidence. Short spikes and an occasional
            // duplicate display tick must not keep switching the renderer.
            saturated = refresh > 0 && period < 1.18 * refresh ? saturated + 1 : 0;
            room = refresh <= 0 || period > 1.50 * refresh ? room + 1 : 0;
        }
        if (!paused && (pressure >= 10 || saturated >= 18)) {
            paused = true;
            retryAt = now + (pressure >= 10 ? 3000000000LL : 750000000LL);
            pressure = room = 0;
        } else if (paused && now >= retryAt && room >= 12) {
            paused = false;
            resume = true;
            pressure = saturated = room = 0;
        }
        vitaAdaptivePaused.store(paused);
        return paused;
    }

    void observe(int64_t workNs, int64_t queueNs) {
        if (paused || !vitaAdaptiveEnabled.load() || period <= 0) return;
        // Copy + interpolation + fence completion, excluding deliberate pacing.
        if (workNs > 0.85 * period || queueNs > 1.25 * period) ++pressure;
        else if (pressure > 0) --pressure;
    }
};
