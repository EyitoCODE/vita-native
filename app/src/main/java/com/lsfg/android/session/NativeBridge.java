package com.lsfg.android.session;

import android.hardware.HardwareBuffer;
import android.view.Surface;

/** JNI ABI from LSFG-Android-Application b8475419. */
public final class NativeBridge {
    static { System.loadLibrary("lsfg-android"); }
    public static native int initZero(int width, int height);
    public static native int initZeroConfigured(int width, int height, int multiplier, boolean quality);
    public static native int initZeroScaled(int width, int height, int multiplier, boolean quality, int percent);
    public static native void setAdaptive(boolean enabled);
    private static native void setProtection(boolean text, boolean conserve);
    /** Preserve the existing JNI ABI but never request battery/heat conservation. */
    public static void setTextProtection(boolean text) { setProtection(text, false); }
    public static native void setAntiArtifacts(boolean enabled);
    public static native boolean adaptivePaused();
    public static native boolean setOutputFpsLimit(int fps);
    public static native long getGeneratedPostedFrameCount();
    public static native int activeMultiplier();
    public static native int extractShaders(String dll, String sha, String cache);
    public static native int probeShaders(String cache);
    // Keep the upstream JNI ABI intact, but expose only the interpolation
    // subset to the launcher. No user-selectable color, vignette, sharpening,
    // HDR or post-process shader path in this optional frame generator.
    public static int initLosslessInterpolation(String cache, int w, int h, int multiplier, float flow, boolean quality) {
        return initContext(cache, w, h, multiplier, flow, !quality, false, false, false,
                false, 0, 1, 0, 1, 0, false, false, 0, 0, 0, 0, 0,
                false, 0, 0, 1, 0, 0, 0, 0.2f, 2f, 1f, 1);
    }
    private static native int initContext(String cache, int w, int h, int multiplier, float flow,
            boolean performance, boolean hdr, boolean antiArtifacts, boolean fp16,
            boolean npu, int preset, int upscale, float amount, float radius, float threshold, boolean npuHalf,
            boolean cpu, int cpuPreset, float strength, float saturation, float vibrance, float vignette,
            boolean gpu, int stage, int method, float scale, float sharpness, float gpuStrength,
            int cap, float alpha, float outlier, float slack, int queue);
    public static native void setOutputSurface(Surface surface, int w, int h);
    public static native void pushFrame(HardwareBuffer buffer, long timestamp);
    public static native boolean inUse(HardwareBuffer buffer);
    public static native long getGeneratedFrameCount();
    public static native long getPostedFrameCount();
    public static native void setVsyncPeriodNs(long period);
    public static native void destroyContext();
}
