package dev.vitanative.library;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.pm.PackageManager;
import android.opengl.EGL14;
import android.opengl.GLES20;
import android.os.Build;
import java.nio.charset.StandardCharsets;
import java.util.Date;

final class DeviceReport {
    static String bugTemplate(String version) {
        return "Vita Native version: " + version + "\n"
                + "Device model:\nAndroid version:\nGame title ID (if relevant):\n"
                + "\nWhat failed (setup, build, launch, or gameplay):\n"
                + "Steps to reproduce:\nExpected result:\nActual result:\n"
                + "\nShort error excerpt (remove private paths and identifiers):\n";
    }

    static String describe(Activity activity, boolean history) {
        var manager = activity.getSystemService(ActivityManager.class);
        var ram = new ActivityManager.MemoryInfo();
        manager.getMemoryInfo(ram);
        String gpu = renderer();
        int vk = 0;
        for (var feature : activity.getPackageManager().getSystemAvailableFeatures())
            if (PackageManager.FEATURE_VULKAN_HARDWARE_VERSION.equals(feature.name)) vk = feature.version;
        StringBuilder info = new StringBuilder(Build.MANUFACTURER + " " + Build.MODEL)
                .append("\nAndroid ").append(Build.VERSION.RELEASE).append(" · API ").append(Build.VERSION.SDK_INT)
                .append("\nCPU ").append(Build.VERSION.SDK_INT >= 31 ? Build.SOC_MODEL : Build.HARDWARE)
                .append(" · ").append(Runtime.getRuntime().availableProcessors()).append(" cores")
                .append("\nABIs ").append(String.join(", ", Build.SUPPORTED_ABIS))
                .append("\nGPU (OpenGL) ").append(gpu)
                .append("\nVulkan ").append(vk == 0 ? "not reported" : (vk >>> 22) + "." + ((vk >>> 12) & 1023))
                .append("\nRAM ").append(size(activity, ram.availMem)).append(" available / ").append(size(activity, ram.totalMem))
                .append("\nInternal space ").append(size(activity, activity.getFilesDir().getUsableSpace())).append(" free");
        if (!java.util.Arrays.asList(Build.SUPPORTED_ABIS).contains("arm64-v8a")) info.append("\n• The builder requires ARM64.");
        if (vk < 0x401000) info.append("\n• Vulkan 1.1 is not advertised. Rendering may fail.");
        if (Build.VERSION.SDK_INT < 33) info.append("\n• Android 11 and 12 support is experimental.");
        if (ram.lowMemory || ram.availMem < 1536L * 1024 * 1024) info.append("\n• Close other apps before compiling.");
        if (activity.getFilesDir().getUsableSpace() < 2147483648L) info.append("\n• Free at least 2 GB before building.");
        if (gpu.contains("Mali")) info.append("\n• Try the Mali preset if graphics are unstable.");
        if (history) {
            info.append("\n\nRecent abnormal exits for this app");
            int shown = 0;
            for (var exit : manager.getHistoricalProcessExitReasons(null, 0, 32)) {
                String reason = switch (exit.getReason()) {
                    case ApplicationExitInfo.REASON_CRASH -> "Java crash";
                    case ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native crash";
                    case ApplicationExitInfo.REASON_ANR -> "App stopped responding";
                    case ApplicationExitInfo.REASON_LOW_MEMORY -> "Android reclaimed memory";
                    case ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "Initialization failed";
                    default -> null;
                };
                if (reason == null) continue;
                info.append("\n\n").append(java.text.DateFormat.getDateTimeInstance().format(new Date(exit.getTimestamp())))
                        .append("\n").append(exit.getProcessName()).append(" · ").append(reason)
                        .append(" · status ").append(exit.getStatus());
                byte[] state = exit.getProcessStateSummary();
                if (state != null) {
                    String title = new String(state, StandardCharsets.US_ASCII);
                    if (HostedBuild.validTitle(title)) info.append("\nGame ").append(title);
                }
                if (exit.getPss() > 0) info.append("\nMemory (PSS) ").append(size(activity, exit.getPss() * 1024L));
                if (++shown == 5) break;
            }
            if (shown == 0) info.append("\nNo matching records in Android’s recent history.");
        }
        return info.toString();
    }

    private static String size(Activity owner, long bytes) {
        return android.text.format.Formatter.formatFileSize(owner, bytes);
    }

    // Called on the file worker. Never replace the UI or game thread's graphics context.
    private static String renderer() {
        var d = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        if (d == EGL14.EGL_NO_DISPLAY || !EGL14.eglInitialize(d, null, 0, null, 0)) return "Unknown";
        var ctx = EGL14.EGL_NO_CONTEXT;
        var surface = EGL14.EGL_NO_SURFACE;
        try {
            int end = EGL14.EGL_NONE;
            int[] attrs = {EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, end};
            var config = new android.opengl.EGLConfig[1];
            if (!EGL14.eglChooseConfig(d, attrs, 0, config, 0, 1, new int[1], 0) || config[0] == null) return "Unknown";
            ctx = EGL14.eglCreateContext(d, config[0], EGL14.EGL_NO_CONTEXT,
                    new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, end}, 0);
            surface = EGL14.eglCreatePbufferSurface(d, config[0],
                    new int[]{EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, end}, 0);
            if (ctx == EGL14.EGL_NO_CONTEXT || surface == EGL14.EGL_NO_SURFACE ||
                    !EGL14.eglMakeCurrent(d, surface, surface, ctx)) return "Unknown";
            String gpu = GLES20.glGetString(GLES20.GL_RENDERER);
            return gpu == null ? "Unknown" : gpu;
        } finally {
            EGL14.eglMakeCurrent(d, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(d, surface);
            if (ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(d, ctx);
            EGL14.eglTerminate(d);
        }
    }
}
