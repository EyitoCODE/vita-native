"""Integrate ZeroFG into the pinned Android capture and presentation sources."""
from pathlib import Path
import re
import sys

root = Path(sys.argv[1])


def change(old, new, count=1):
    global code
    if code.count(old) != count:
        raise ValueError(f"Unexpected upstream source near {old}")
    code = code.replace(old, new)


def edit(filename, old, new):
    global code
    path = root / filename
    code = path.read_text()
    change(old, new)
    path.write_text(code)


session = 'int create_session(VulkanSession &out'
edit('android_vk_session.hpp', session + ');', session + ', bool zero = false);')
path = root / 'android_vk_session.cpp'
code = path.read_text()
change(session + ') {', session + ', bool zero) {')
change('make_instance(bool &hasSurfaceExts)', 'make_instance(bool &hasSurfaceExts, bool zero)')
change('out.instance = make_instance(hasSurfaceExts);', '''if (zero && volkGetInstanceVersion() < VK_API_VERSION_1_3) return kSessionNoVulkan;
    out.instance = make_instance(hasSurfaceExts, zero);''')
change('.apiVersion = VK_API_VERSION_1_2,', '.apiVersion = zero ? VK_API_VERSION_1_3 : VK_API_VERSION_1_2,')
change('VkPhysicalDeviceFeatures2 features2Query{', '''VkPhysicalDeviceSynchronization2FeaturesKHR syncQuery{
        VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SYNCHRONIZATION_2_FEATURES_KHR};
    if (zero && !api13) return kSessionNoVulkan;
    if (zero) memModelQuery.pNext = &syncQuery;
    VkPhysicalDeviceFeatures2 features2Query{''')
query = 'vkGetPhysicalDeviceFeatures2(out.physicalDevice, &features2Query);'
change(query, query + '''
    VkPhysicalDeviceFeatures zeroFeatures{};
    if (zero) {
        if (!syncQuery.synchronization2 || !features2Query.features.shaderStorageImageExtendedFormats)
            return kSessionNoVulkan;
        zeroFeatures.shaderStorageImageExtendedFormats = VK_TRUE;
    }''')
ext = '.ppEnabledExtensionNames = enabledExts.data(),'
change(ext, ext + '\n        .pEnabledFeatures = zero ? &zeroFeatures : nullptr,')
path.write_text(code)

edit('lsfg_render_loop.hpp', 'int queueDepth;', 'int queueDepth;\n    bool zero = false;\n    bool zeroQuality = false;\n    unsigned zeroPercent = 100;')
with (root / 'lsfg_jni.cpp').open('a') as jni:
    jni.write('''
extern "C" JNIEXPORT jint JNICALL
Java_com_lsfg_android_session_NativeBridge_initZeroScaled(
        JNIEnv*, jclass, jint width, jint height, jint multiplier, jboolean quality, jint percent) {
    if (width <= 0 || height <= 0 || multiplier < 2 || multiplier > 4)
        return lsfg_android::kRenderLoopFramegenFailed;
    lsfg_android::RenderLoopConfig cfg{};
    cfg.width = width;
    cfg.height = height;
    cfg.multiplier = multiplier;
    cfg.flowScale = 0.5f;
    cfg.zero = true;
    cfg.zeroQuality = quality == JNI_TRUE;
    cfg.zeroPercent = percent == 50 || percent == 75 ? percent : 100;
    cfg.npuUpscaleFactor = 1;
    cfg.gpuUpscaleFactor = 1.f;
    cfg.queueDepth = 2;
    cfg.emaAlpha = 0.2f;
    cfg.outlierRatio = 2.f;
    cfg.vsyncSlackMs = 1.f;
    return lsfg_android::initRenderLoop("", cfg);
}
extern "C" JNIEXPORT jint JNICALL
Java_com_lsfg_android_session_NativeBridge_initZeroConfigured(
        JNIEnv* env, jclass type, jint w, jint h, jint multiplier, jboolean quality) {
    return Java_com_lsfg_android_session_NativeBridge_initZeroScaled(env, type, w, h, multiplier, quality, 100);
}
''')

path = root / 'lsfg_render_loop.cpp'
code = path.read_text()
header = '#include "lsfg_render_loop.hpp"'
change(header, header + '\n#include "zero_bridge.hpp"\n#include "adaptive_frames.hpp"')
anchor = '    AHardwareBuffer_unlock(cur.ahb, nullptr);\n    AHardwareBuffer_unlock(prev.ahb, nullptr);'
change(anchor, '''    // Reuse the scene detector's mapped inputs. Look for clusters
    // of thin high-contrast strokes that changed in title and subtitle bands.
    bool protect = false;
    if (vitaText.load() && w >= 96 && h >= 64) {
        const auto luma = [](const uint8_t *p) {
            return (77*p[0] + 150*p[1] + 29*p[2]) >> 8;
        };
        const auto stroke = [&](const uint8_t *p) {
            int a = luma(p)-luma(p-8), b = luma(p)-luma(p+8);
            return (a > 65 && b > 65) || (a < -65 && b < -65);
        };
        for (uint32_t j=0; j<32 && !protect; ++j) {
            const uint32_t y = j < 12 ? j*h/64 : h-1-(j-12)*h/80;
            int changed = 0;
            for (uint32_t x=2; x+2<w; x+=std::max(1u,w/384u)) {
                const auto *a = prevBytes + y*prevStride + 4*x;
                const auto *b = curBytes + y*curStride + 4*x;
                if (std::abs(luma(a)-luma(b)) > 44 && (stroke(a) || stroke(b)) && ++changed >= 5) {
                    protect = true;
                    break;
                }
            }
        }
    }
''' + anchor + '\n    if (protect) return true;')
namespace = '\nnamespace lsfg_android {'
change(namespace, namespace + '\nstatic ZeroBridge zeroBridge;')
# Reuse the renderer's command ring for each incoming AHB. Preserve both
# ownership transfers and the host-read barrier for optional scene detection.
copy = code.index('bool copyAhbImage(const AhbImage &src, const AhbImage &dst) {')
alloc = code.index('    VkCommandBufferAllocateInfo cbai{', copy)
begin = code.index('    const VkCommandBufferBeginInfo bi{', alloc)
submit = code.index('    g.vk.fn.vkEndCommandBuffer(cb);', begin)
end = code.index('\n}', submit)
record = code[begin:submit].replace('g.vk.fn.vkBeginCommandBuffer(cb, &bi);',
    'if (g.vk.fn.vkBeginCommandBuffer(cb, &bi) != VK_SUCCESS) return false;')
transfer = '    g.vk.fn.vkCmdCopyImage(cb,'
scaled = code.index('    const VkImageBlit ', code.index('bool blitAhbImageGpu('))
scaled_end = code.index('    VkImageMemoryBarrier releaseSrc', scaled)
record = record.replace(transfer, '''    if (g.original.ahb && dst.image != g.original.image) {
''' + code[scaled:scaled_end] + '''    } else
''' + transfer)
record = record.replace('.oldLayout = VK_IMAGE_LAYOUT_UNDEFINED,',
                        '.oldLayout = src.image == g.original.image ? VK_IMAGE_LAYOUT_GENERAL : VK_IMAGE_LAYOUT_UNDEFINED,', 1)
code = code[:alloc] + '''    VkCommandBuffer cb{};
    VkFence copyFence{};
    if (!acquireCommandRing(g.vk, cb, copyFence)) return false;
''' + record + '''    if (g.vk.fn.vkEndCommandBuffer(cb) != VK_SUCCESS ||
        !submitCommandRing(g.vk, cb, copyFence)) return false;
    if (waitCommandRing(g.vk, copyFence)) return true;
    // Do not release the imported input while a timed-out copy still uses it.
    return g.vk.fn.vkQueueWaitIdle(g.vk.computeQueue) == VK_SUCCESS;''' + code[end:]
start = code.index('int initRenderLoop(')
code = code[:start] + code[start:].replace('std::lock_guard<std::mutex> lock(g.mu);',
                                          'std::unique_lock<std::mutex> lock(g.mu);', 1)
change('            shutdownRenderLoop();', '            lock.unlock(); shutdownRenderLoop();', 2)
change('create_session(g.vk);', 'create_session(g.vk, cfg.zero);')
init = '    g.framegenInitOk = initFramegen(cacheDir);'
change(init, '''    if (cfg.zero) {
        g.framegenInitOk = false;
        g.framegenCtxId = -1;
        for (auto& output : g.outputs) initInSlotImageLayout(output.image);
        bool ready = false;
        try {
            ready = zeroBridge.start(g.vk, g.inSlot[0], g.inSlot[1], g.outputs, cfg.zeroQuality);
        } catch (...) { LOGE("ZeroFG initialization failed"); }
        if (!ready) {
            lock.unlock();
            shutdownRenderLoop();
            return kRenderLoopFramegenFailed;
        }
    } else {
''' + init)
change('    g.initialized = true;', '    }\n    g.initialized = true;')
src = code.index('VkImageMemoryBarrier srcAcquire{')
code = code[:src] + code[src:].replace('.oldLayout = VK_IMAGE_LAYOUT_UNDEFINED,',
    '.oldLayout = zeroBridge.engine ? VK_IMAGE_LAYOUT_GENERAL : VK_IMAGE_LAYOUT_UNDEFINED,', 1)
change('const bool runFramegen = g.framegenCtxId >= 0',
       'const bool runFramegen = !adaptiveBypass && (zeroBridge.engine || g.framegenCtxId >= 0)')
change('int64_t prevCaptureTimestampNs = 0;', '''VitaCadence cadence;
    vitaAdaptivePaused.store(false);
    vitaActiveSlots.store(1);
    vitaGeneratedPosted.store(0, std::memory_order_relaxed);
    int64_t prevCaptureTimestampNs = 0;''')
slot = 'const int prevSlot = 1 - newSlot;'
change(slot, slot + '''
        bool adaptiveBypass = cadence.bypass(pendingFrame.captureTimestampNs,
            g.vsyncPeriodNs.load(std::memory_order_relaxed),
            std::chrono::duration_cast<std::chrono::nanoseconds>(frameWorkStartedAt.time_since_epoch()).count());
        const unsigned requestedSlots = static_cast<unsigned>(g.outputs.size()) + 1;
        const unsigned outputSlots = cadence.slots(requestedSlots);
        adaptiveBypass = adaptiveBypass || outputSlots <= 1;
        vitaActiveSlots.store(adaptiveBypass || cadence.resume || !g.framesCopied ||
                g.framegenAutoDisabled.load(std::memory_order_relaxed) ? 1 : static_cast<int>(outputSlots),
                std::memory_order_relaxed);
        if (adaptiveBypass || cadence.resume) {
            displayDeadline = 0;
            havePrevCaptureTimestamp = false;
            prevCaptureTimestampNs = 0;
            emaNs = 0;
            nextPost = {};
            backlog = 0;
        }''')
bootstrap = 'if (g.framesCopied == 0) {\n            if (!processRealFrameIntoSlot'
change(bootstrap, bootstrap.replace('g.framesCopied == 0', 'g.framesCopied == 0 || cadence.resume'))
change('if (suppressGeneratedFrames) {', 'if (g.framesCopied == 1 || cadence.resume || suppressGeneratedFrames) {')
change('g.antiArtifacts.load(std::memory_order_relaxed)\n            && g.framesCopied > 1',
       '!adaptiveBypass && !cadence.resume && g.antiArtifacts.load(std::memory_order_relaxed)\n            && g.framesCopied > 1')
change('if (!suppressGeneratedFrames) {', 'if (g.framesCopied > 1 && !cadence.resume && !suppressGeneratedFrames) {')
change('g.generatedFrames.fetch_add(g.outputs.size(),', 'g.generatedFrames.fetch_add(outputSlots - 1,')
change('emaNs / (g.outputs.size() + 1)', 'emaNs / outputSlots')
change('const ns step(std::clamp<int64_t>(interval, 4000000, 33333333));',
       'const ns step(std::max(vitaOutputPeriodNs(), std::clamp<int64_t>(interval, 4000000, 33333333)));')
change('for (auto &o : g.outputs) { pace(); timedBlit(o); }', '''for (unsigned phase = 1; phase < outputSlots; ++phase) {
                    // ZeroFG can synthesize only the requested phases. LSFG has a
                    // fixed context, so select the closest existing phase.
                    unsigned index = zeroBridge.engine ? phase - 1 :
                        (phase * requestedSlots + outputSlots / 2) / outputSlots - 1;
                    pace();
                    VitaGeneratedScope generated;
                    timedBlit(g.outputs[index]);
                }''')
change('for (auto &o : g.outputs) timedBlit(o);', '''for (unsigned phase = 1; phase < outputSlots; ++phase) {
                    unsigned index = zeroBridge.engine ? phase - 1 :
                        (phase * requestedSlots + outputSlots / 2) / outputSlots - 1;
                    VitaGeneratedScope generated;
                    timedBlit(g.outputs[index]);
                }''')
done = 'const auto tWaitIdleDone = State::Clock::now();'
change(done, done + '''
            if (!cadence.resume) cadence.observe(
                std::chrono::duration_cast<std::chrono::nanoseconds>(tWaitIdleDone - frameWorkStartedAt).count(),
                std::chrono::duration_cast<std::chrono::nanoseconds>(frameWorkStartedAt - pendingFrame.queuedAt).count());''')
change('return (g.framegenCtxId >= 0) ? kOk', 'return (zeroBridge.engine || g.framegenCtxId >= 0) ? kOk')
present = 'if (g.performanceMode)\n                    LSFG_3_1P::presentContext'
change(present, '''if (zeroBridge.engine) {
                    if (g.framesCopied == 1 || !zeroBridge.generate(g.vk, prevSlot, newSlot, g.framesCopied, outputSlots)) {
                        if (g.framesCopied != 1) {
                            LOGE("ZeroFG interpolation failed, using game frames");
                            g.framegenAutoDisabled.store(true, std::memory_order_relaxed);
                        }
                        blitOutputToWindow(g.inSlot[newSlot]);
                        ++g.presentsDone;
                        continue;
                    }
                } else ''' + present)
change('const bool isDeviceLost = std::strstr', 'const bool isDeviceLost = zeroBridge.engine || std::strstr')
idle = 'if (g.performanceMode) LSFG_3_1P::waitIdle();\n            else                   LSFG_3_1::waitIdle();'
change(idle, 'if (!zeroBridge.engine) {\n            ' + idle + '\n            }')
cleanup = '        if (g.framegenCtxId >= 0) {'
change(cleanup, '        zeroBridge.stop(g.vk);\n' + cleanup)
change('AhbImage inSlot[2]{};', 'AhbImage original{};\n    AhbImage inSlot[2]{};')
for axis, field in [('W', 'width'), ('H', 'height')]:
    token = f'const uint32_t render{axis} = '
    change(token + 'gpuWantsPreLsfg()', token +
           f'cfg.zero && cfg.zeroPercent < 100 ? std::max(2u, (uint32_t(cfg.{field}) * cfg.zeroPercent / 100u) & ~1u) : gpuWantsPreLsfg()')
change('    g.outputs.resize(g.multiplier);', '''    if (cfg.zero && cfg.zeroPercent < 100) {
        if (createAhbImage(g.vk, cfg.width, cfg.height, fmt, g.original) != kOk) {
            lock.unlock();
            shutdownRenderLoop();
            return kRenderLoopBufferAlloc;
        }
        initInSlotImageLayout(g.original.image);
    }
    g.outputs.resize(g.multiplier);''')
change('        zeroBridge.stop(g.vk);', '''        zeroBridge.stop(g.vk);
        if (g.original.ahb) destroyAhbImage(g.vk, g.original);
        g.original = {};''')
marker = '        if (g.framesCopied == 0 || cadence.resume) {'
change(marker, '''        if (g.original.ahb && !copyAhbImage(src, g.original)) {
            destroyAhbImage(g.vk, src);
            releaseInput(ahb);
            continue;
        }
''' + marker)
change('bool processRealFrameIntoSlot(const AhbImage &src, const AhbImage &dst) {',
       '''bool processRealFrameIntoSlot(const AhbImage &src, const AhbImage &dst) {
    if (g.original.ahb) return copyAhbImage(g.original, dst);''')
for present_fn in ('timedBlit', 'blitOutputToWindow'):
    code = code.replace(present_fn + '(g.inSlot[newSlot]);',
                        present_fn + '(g.original.ahb ? g.original : g.inSlot[newSlot]);')
# lsfg_surface.py has already removed the OUT_OF_DATE path's false post.
# Count generated posts only at the renderer's remaining post-accounting
# statements, never by multiplying guest FPS or counting computed phases.
code, posts = re.subn(r'(?m)^([ \t]*)recordOverlayPost\(\);[ \t]*$',
    r'\1{ recordOverlayPost(); if (vitaPostingGenerated) vitaGeneratedPosted.fetch_add(1, std::memory_order_relaxed); }',
    code)
if posts < 1:
    raise ValueError("Review native successful-post accounting before enabling generated FPS telemetry")
path.write_text(code)
