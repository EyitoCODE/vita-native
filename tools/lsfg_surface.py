"""Adapt LSFG Android's MediaProjection input to SDL's own producer queue."""
from pathlib import Path
import sys

path = Path(sys.argv[1])
code = path.read_text()


def change(file, old, new):
    target = path.with_name(file)
    source = target.read_text()
    if source.count(old) != 1:
        raise ValueError(f'Review Vulkan timing support in {file}')
    target.write_text(source.replace(old, new))


change('android_vk_session.hpp', 'bool hasSwapchain = false;',
       'bool hasSwapchain = false; bool displayTiming = false;')
change('android_vk_session.cpp', 'out.hasSwapchain = hasSurfaceExts && hasSwapchainDevExt;', '''
    out.hasSwapchain = hasSurfaceExts && hasSwapchainDevExt;
    out.displayTiming = out.hasSwapchain && has_extension(avail, VK_GOOGLE_DISPLAY_TIMING_EXTENSION_NAME);
    if (out.displayTiming) enabledExts.push_back(VK_GOOGLE_DISPLAY_TIMING_EXTENSION_NAME);
    LOGI("Vita display timing: %d", int(out.displayTiming));''')
code = code.replace('namespace lsfg_android {', '''namespace lsfg_android {
static thread_local uint64_t displayDeadline;
static thread_local uint32_t displayTicket;''', 1)
code = code.replace('    const VkPresentInfoKHR pi{', '''
    VkPresentTimeGOOGLE desired{++displayTicket, displayDeadline};
    VkPresentTimesInfoGOOGLE timing{VK_STRUCTURE_TYPE_PRESENT_TIMES_INFO_GOOGLE, nullptr, 1, &desired};
    const VkPresentInfoKHR pi{''').replace('.sType = VK_STRUCTURE_TYPE_PRESENT_INFO_KHR,',
    '.sType = VK_STRUCTURE_TYPE_PRESENT_INFO_KHR, .pNext = g.vk.displayTiming && displayDeadline ? &timing : nullptr,')
code = code.replace('if (suppressGeneratedFrames) {', 'displayDeadline = 0; if (suppressGeneratedFrames) {')
code = code.replace('if (g.framesCopied < 30) {', 'if (false) {').replace('if (g.framesCopied < 8) {', 'if (false) {')
# SDL submits upright images in window coordinates. Let Android apply display rotation.
if code.count('.preTransform = caps.currentTransform,') != 1:
    raise ValueError('Review LSFG swapchain transform')
# Android reports SUBOPTIMAL on every successful unrotated present in landscape.
# Recreating the same swapchain each time stalls the queue. Retain OUT_OF_DATE recovery.
code = code.replace('if (pr == VK_ERROR_OUT_OF_DATE_KHR || pr == VK_SUBOPTIMAL_KHR) {',
                    'if (pr == VK_ERROR_OUT_OF_DATE_KHR) {')
code = code.replace('g.swap.outOfDate = true;\n        recordOverlayPost();\n    } else if (pr != VK_SUCCESS) {',
                    'g.swap.outOfDate = true;\n    } else if (pr != VK_SUCCESS && pr != VK_SUBOPTIMAL_KHR) {')
if 'else if (pr != VK_SUCCESS && pr != VK_SUBOPTIMAL_KHR)' not in code:
    raise ValueError('Review LSFG present result handling')
code = code.replace('.preTransform = caps.currentTransform,',
                    '.preTransform = (caps.supportedTransforms & VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR) '
                    '? VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR : caps.currentTransform,')
start = code.index('    // Unique-capture detection for the HUD', code.index('void pushFrame('))
end = code.index('    AHardwareBuffer_acquire(ahb);', start)
# Each submitted SDL frame is intentional. Sampling a sparse hash misses small movements.
code = code[:start] + '''    g.uniqueCaptures.fetch_add(1, std::memory_order_relaxed);
    { std::lock_guard<std::mutex> lock(inputMutex); inputs.insert(ahb); }
''' + code[end:]
if code.count('AHardwareBuffer_release(') != 8:
    raise ValueError('Review changed frame ownership in the LSFG source')
code = code.replace('AHardwareBuffer_release(', 'releaseInput(')
code = code.replace('namespace lsfg_android {', '''
#include <unordered_set>
#include <android/hardware_buffer_jni.h>
static std::mutex inputMutex;
static std::unordered_set<AHardwareBuffer*> inputs;
static void releaseInput(AHardwareBuffer *buffer) {
    std::lock_guard<std::mutex> lock(inputMutex);
    inputs.erase(buffer);
    AHardwareBuffer_release(buffer);
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_lsfg_android_session_NativeBridge_inUse(JNIEnv *env, jclass, jobject buffer) {
    auto *handle = AHardwareBuffer_fromHardwareBuffer(env, buffer);
    std::lock_guard<std::mutex> lock(inputMutex);
    return inputs.count(handle) != 0;
}
namespace lsfg_android {''', 1)
# Pace both output frames across the full source interval. Subtracting GPU time
# from each interval alternated short and long presents even at a steady 30 Hz.
code = code.replace('int64_t prevCaptureTimestampNs = 0;',
                    'int64_t prevCaptureTimestampNs = 0; State::Clock::time_point nextPost{}; int backlog = 0;')
start = code.index('                const auto now = State::Clock::now();',
                   code.index('} else if (!g.outputs.empty() && captureInterval !='))
end = code.index('            } else {\n                for (auto &o : g.outputs) timedBlit(o);', start)
code = code[:start] + '''                using ns = std::chrono::nanoseconds;
                const auto hzPeriod = g.vsyncPeriodNs.load(std::memory_order_relaxed);
                int64_t interval = static_cast<int64_t>(emaNs / (g.outputs.size() + 1));
                if (hzPeriod > 0) {
                    const int64_t ticks = (interval + hzPeriod / 2) / hzPeriod;
                    if (ticks > 0 && std::abs(interval - ticks * hzPeriod) < hzPeriod / 5)
                        interval = ticks * hzPeriod;
                }
                const ns step(std::clamp<int64_t>(interval, 4000000, 33333333));
                // A late frame can shift a steady 30 Hz stream one refresh behind
                // forever. Recover one panel tick only after sustained queueing.
                if (hzPeriod > 0 && step.count() >= 2 * hzPeriod &&
                        frameWorkStartedAt - pendingFrame.queuedAt > ns(hzPeriod)) {
                    if (++backlog >= 6) {
                        nextPost -= ns(hzPeriod);
                        backlog = 0;
                    }
                } else backlog = 0;
                auto pace = [&]() {
                    const auto now = State::Clock::now();
                    if (nextPost + step / 2 < now || nextPost > now + step * 2)
                        nextPost = now;
                    if (g.vk.displayTiming && hzPeriod > 0) {
                        displayDeadline = std::chrono::duration_cast<ns>(nextPost.time_since_epoch()).count() + hzPeriod;
                        const auto submit = nextPost - ns(hzPeriod / 2);
                        if (submit > now) std::this_thread::sleep_until(submit);
                    } else if (nextPost > now) std::this_thread::sleep_until(nextPost);
                    nextPost += step;
                };
                for (auto &o : g.outputs) { pace(); timedBlit(o); }
                pace();
                timedBlit(g.inSlot[newSlot]);
''' + code[end:]
path.write_text(code)
