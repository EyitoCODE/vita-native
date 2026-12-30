package dev.vitanative.library;

import android.app.Activity;
import android.content.Context;
import android.graphics.PixelFormat;
import android.hardware.HardwareBuffer;
import android.hardware.display.DisplayManager;
import android.media.ImageReader;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.view.Surface;
import android.view.View;
import android.widget.Toast;
import com.lsfg.android.session.NativeBridge;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Feed only this game's SDL frames to the private Vulkan interpolator. */
public final class FrameGeneration {
    private static final String TAG = "VitaFrameGen";
    private static View owner;
    private static ImageReader reader;
    private static HandlerThread worker;
    private static DisplayManager displays;
    private static DisplayManager.DisplayListener refreshListener;

    private static synchronized void refreshPeriod(View view) {
        if (view != owner || view.getDisplay() == null) return;
        float hz = view.getDisplay().getRefreshRate();
        if (Float.isFinite(hz) && hz > 0) NativeBridge.setVsyncPeriodNs(Math.round(1e9 / hz));
    }
    private static native long latestFlip();
    private static final int MAX_PENDING = 4;
    private static String engine;
    private static boolean adaptive;
    private static int liveOutputCap=-1;
    /** Do not assume a launch-time setter is safe while the optional native
     * renderer's worker is active. A verified separate capability is required. */
    static synchronized int quickOutputCap(Context c) {
        if (worker==null || liveOutputCap<0 || !outputLimitAvailable(c)) return -1;
        try(var in=c.getAssets().open("nativ/fg-live-output-cap-v1.txt")){
            byte[] bytes=StreamReads.read(in,65);
            return bytes.length<=64 && "VITANATIVE_FG_LIVE_OUTPUT_CAP_V1".equals(new String(bytes,java.nio.charset.StandardCharsets.US_ASCII).trim())
                    ?liveOutputCap:-1;
        }catch(IOException|RuntimeException unavailable){return -1;}
    }
    static synchronized boolean requestQuickOutputCap(Context c,int fps) {
        if(quickOutputCap(c)<0 || !FrameLimitPolicy.validCap(fps))return false;
        try {
            if(!NativeBridge.setOutputFpsLimit(fps))return false;
            liveOutputCap=fps;
            return true;
        }catch(UnsatisfiedLinkError|RuntimeException unavailable){return false;}
    }
    private static boolean slotTelemetry;
    static synchronized String engineName() {
        if (worker == null) return "Off";
        if (adaptive && NativeBridge.adaptivePaused()) return engine + " (bypass)";
        if (slotTelemetry) {
            try {
                return engine + " (active " + NativeBridge.activeMultiplier() + "×)";
            } catch (UnsatisfiedLinkError legacy) {
                slotTelemetry = false;
            }
        }
        return engine;
    }
    private static long lastFlip, lastSubmission;
    private static boolean trackFlips, postedTelemetry;
    private static long counterSession;
    record CounterSample(long session, long generated, long posted, boolean generatedPosted) {}
    static synchronized CounterSample counters() {
        if (worker == null) return null;
        try {
            long total = NativeBridge.getPostedFrameCount();
            if (postedTelemetry) {
                try { return new CounterSample(counterSession, NativeBridge.getGeneratedPostedFrameCount(), total, true); }
                catch (UnsatisfiedLinkError olderRenderer) { postedTelemetry = false; }
            }
            return new CounterSample(counterSession, NativeBridge.getGeneratedFrameCount(), total, false);
        } catch (RuntimeException | LinkageError unavailable) { return null; }
    }
    private record Pending(android.media.Image image, HardwareBuffer buffer) {
        void close() { buffer.close(); image.close(); }
    }
    private static final java.util.List<Pending> pending = new java.util.ArrayList<>();

    static boolean available(Context context) {
        return new File(context.getApplicationInfo().nativeLibraryDir, "liblsfg-android.so").isFile();
    }

    static boolean zeroAvailable(Context context) {
        try (var marker = context.getAssets().open("nativ/zerofg.txt")) {
            return marker.read() == '1' && available(context)
                    && context.getPackageManager().hasSystemFeature("android.hardware.vulkan.version", 0x403000);
        } catch (IOException | RuntimeException absent) {
            return false;
        }
    }

    static boolean outputLimitAvailable(Context context) {
        if (!available(context)) return false;
        try (var marker = context.getAssets().open("nativ/fg-output-cap-v1.txt")) {
            byte[] bytes = StreamReads.read(marker, 65);
            return bytes.length <= 64 && "VITANATIVE_FG_OUTPUT_CAP_V1".equals(
                    new String(bytes, java.nio.charset.StandardCharsets.US_ASCII).trim());
        } catch (IOException | RuntimeException unavailable) { return false; }
    }

    private static Surface unsupported(Activity activity, View view, Surface display, int message) {
        activity.getIntent().removeExtra("vita_lsfg");
        activity.getIntent().removeExtra("vita_zerofg");
        view.post(() -> Toast.makeText(activity, message, Toast.LENGTH_LONG).show());
        return display;
    }

    private static Path cache(Context context) {
        return context.getNoBackupFilesDir().toPath().resolve("lsfg");
    }

    static boolean ready(Context context) {
        return Files.isDirectory(cache(context).resolve("active"));
    }

    static String install(Context context, Uri uri) throws IOException {
        Path root = Files.createDirectories(cache(context));
        Path staged = Files.createTempDirectory(root, "shaders-");
        Path dll = staged.resolve("Lossless.dll");
        Path active = root.resolve("active"), old = root.resolve("previous");
        try {
            if (Files.exists(old) && !Files.exists(active)) HostedBuild.move(old, active);
            try (var input = context.getContentResolver().openInputStream(uri);
                 var output = Files.newOutputStream(dll)) {
                if (input == null || input.read() != 'M' || input.read() != 'Z')
                    throw new IOException("Select Lossless.dll from your Lossless Scaling installation.");
                output.write('M');
                output.write('Z');
                byte[] buffer = new byte[65536];
                long size = 2;
                for (int n; (n = input.read(buffer)) != -1;) {
                    if ((size += n) > 64L * 1024 * 1024) throw new IOException("DLL exceeds 64 MB.");
                    output.write(buffer, 0, n);
                }
            }
            int code = NativeBridge.extractShaders(dll.toString(), "", staged.toString());
            Files.delete(dll);
            if (code != 0) throw new IOException("Unsupported Lossless.dll or shader conversion failed (" + code + ").");
            code = NativeBridge.probeShaders(staged.toString());
            if (code != 0) throw new IOException("Vulkan rejected these shaders (" + code + ").");
            HostedBuild.remove(old);
            if (Files.exists(active)) HostedBuild.move(active, old);
            try {
                HostedBuild.move(staged, active);
            } catch (IOException failure) {
                if (Files.exists(old)) HostedBuild.move(old, active);
                throw failure;
            }
            HostedBuild.remove(old);
            Log.i(TAG, "Shader import and Vulkan probe passed");
            return "Shaders verified. Choose 2× in graphics settings to enable frame generation.";
        } catch (LinkageError error) {
            throw new IOException("The frame generator could not load on this device.", error);
        } finally {
            HostedBuild.remove(staged);
        }
    }

    public static synchronized Surface input(View view, Surface display) {
        if (!(view.getContext() instanceof Activity activity)) return display;
        boolean zero = activity.getIntent().getBooleanExtra("vita_zerofg", false);
        boolean lossless = activity.getIntent().getBooleanExtra("vita_lsfg", false);
        if (!zero && !lossless) return display;
        if (zero ? !zeroAvailable(activity) : !available(activity) || !ready(activity))
            return unsupported(activity, view, display, R.string.fg_unavailable_original);
        int requestedCap = activity.getIntent().getIntExtra("vita_fg_output_cap", 0);
        if (!FrameLimitPolicy.validCap(requestedCap) || requestedCap > 0 && !outputLimitAvailable(activity))
            return unsupported(activity, view, display, R.string.fg_cap_unavailable_original);
        if (owner == view && reader != null) return reader.getSurface();
        int w = view.getWidth(), h = view.getHeight();
        if (view instanceof android.view.SurfaceView surface) {
            var bounds = surface.getHolder().getSurfaceFrame();
            if (!bounds.isEmpty()) { w = bounds.width(); h = bounds.height(); }
        }
        if (owner != null || w <= 0 || h <= 0 || !display.isValid()) return display;
        owner = view;
        try {
            // acquireLatestImage needs two free slots to discard obsolete captures.
            reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, MAX_PENDING + 2,
                    HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE | HardwareBuffer.USAGE_GPU_COLOR_OUTPUT);
            int multiplier = Math.max(2, Math.min(4, activity.getIntent().getIntExtra("vita_fg_multiplier", 2)));
            boolean quality = activity.getIntent().getBooleanExtra("vita_fg_quality", false);
            int result;
            if (zero) {
                try {
                    int scale = activity.getIntent().getIntExtra("vita_zero_scale", 1);
                    try {
                        result = NativeBridge.initZeroScaled(w, h, multiplier, quality,
                                scale == 2 ? 75 : scale == 3 ? 50 : 100);
                    } catch (UnsatisfiedLinkError previous) {
                        result = NativeBridge.initZeroConfigured(w, h, multiplier, quality);
                    }
                } catch (UnsatisfiedLinkError legacy) {
                    if (multiplier != 2 || quality) throw legacy;
                    result = NativeBridge.initZero(w, h);
                }
            } else {
                int motion = activity.getIntent().getIntExtra("vita_fg_flow", 1);
                float flow = switch (motion) {
                    case 2 -> 0.25f;
                    case 3 -> 0.5f;
                    case 4 -> 0.75f;
                    case 5 -> 1.0f;
                    default -> quality ? 1.0f : 0.5f;
                };
                result = NativeBridge.initLosslessInterpolation(cache(activity).resolve("active").toString(), w, h,
                    multiplier, flow, quality);
            }
            if (result != 0) throw new IllegalStateException("Vulkan initialization " + result);
            // This setter controls only the interpolation output scheduler.
            // Unsupported saved limits must not silently become uncapped interpolation.
            try {
                boolean accepted=NativeBridge.setOutputFpsLimit(requestedCap);
                liveOutputCap=accepted?requestedCap:-1;
                if (!accepted && requestedCap != 0)
                    throw new IllegalStateException("Frame generation output limit rejected.");
            } catch (UnsatisfiedLinkError olderRenderer) {
                liveOutputCap=-1;
                if (requestedCap != 0) throw olderRenderer;
            }
            boolean protectText = activity.getIntent().getIntExtra("vita_protect_text", 0) == 2;
            try { NativeBridge.setTextProtection(protectText); }
            catch (UnsatisfiedLinkError olderRenderer) { /* No optional text protection API. */ }
            if (protectText || activity.getIntent().getBooleanExtra("vita_fg_cuts", false)) {
                try {
                    NativeBridge.setAntiArtifacts(true);
                } catch (UnsatisfiedLinkError olderRenderer) {
                    Log.w(TAG, "Scene change detection unavailable");
                }
            }
            adaptive = activity.getIntent().getBooleanExtra("vita_adaptive_fg", true);
            try {
                NativeBridge.setAdaptive(adaptive);
            } catch (UnsatisfiedLinkError olderRenderer) {
                adaptive = false;
            }
            NativeBridge.setOutputSurface(display, w, h);
            refreshPeriod(view);
            displays = activity.getSystemService(DisplayManager.class);
            refreshListener = new DisplayManager.DisplayListener() {
                @Override public void onDisplayAdded(int id) { refreshPeriod(view); }
                @Override public void onDisplayRemoved(int id) { refreshPeriod(view); }
                @Override public void onDisplayChanged(int id) { refreshPeriod(view); }
            };
            displays.registerDisplayListener(refreshListener, new Handler(activity.getMainLooper()));
            worker = new HandlerThread(zero ? "vita-zerofg" : "vita-lsfg");
            engine = (zero ? "ZeroFG" : "LSFG") + " " + multiplier + "× " + (quality ? "Quality" : "Performance");
            slotTelemetry = true;
            postedTelemetry = true;
            counterSession++;
            lastFlip = lastSubmission = 0;
            trackFlips = true;
            worker.start();
            reader.setOnImageAvailableListener(FrameGeneration::frame, new Handler(worker.getLooper()));
            Log.i(TAG, engine + " input " + w + "x" + h);
            return reader.getSurface();
        } catch (RuntimeException | LinkageError failure) {
            Log.w(TAG, "Using original game frames", failure);
            stop(view);
            return unsupported(activity, view, display, R.string.fg_unavailable_original);
        }
    }

    private static synchronized void frame(ImageReader source) {
        if (source != reader) return;
        // An AHardwareBuffer reference keeps the allocation alive but does not prevent
        // SDL reusing the queue slot. Hold each Image until the GPU copy has finished.
        for (int i = pending.size() - 1; i >= 0; --i) {
            if (!NativeBridge.inUse(pending.get(i).buffer())) pending.remove(i).close();
        }
        var image = source.acquireLatestImage();
        if (image == null) return;
        if (pending.size() >= MAX_PENDING) {
            image.close();
            return;
        }
        long timestamp = image.getTimestamp();
        // SDL can submit a repeat on every display tick. Allow menu-only redraws
        // when the guest stops flipping, and support runtimes without telemetry.
        if (trackFlips) {
            try {
                long flip = latestFlip();
                long now = System.nanoTime();
                if (flip > 0 && flip == lastFlip && now - lastSubmission < 100_000_000L) {
                    image.close();
                    return;
                }
                if (flip > 0 && flip != lastFlip) timestamp = flip;
                lastFlip = flip;
                lastSubmission = now;
            } catch (UnsatisfiedLinkError olderRuntime) {
                trackFlips = false;
            }
        }
        var buffer = image.getHardwareBuffer();
        if (buffer == null) { image.close(); return; }
        pending.add(new Pending(image, buffer));
        NativeBridge.pushFrame(buffer, timestamp);
    }

    public static synchronized void stop(View view) {
        if (owner != view) return;
        liveOutputCap=-1;
        if (displays != null && refreshListener != null) displays.unregisterDisplayListener(refreshListener);
        displays = null;
        refreshListener = null;
        if (worker != null) worker.quitSafely();
        try {
            Log.i(TAG, "Generated " + NativeBridge.getGeneratedFrameCount()
                    + ", posted " + NativeBridge.getPostedFrameCount());
        } catch (RuntimeException | LinkageError unavailable) {
            Log.w(TAG, "Renderer counters unavailable", unavailable);
        }
        try {
            NativeBridge.destroyContext();
        } catch (RuntimeException | LinkageError unavailable) {
            Log.w(TAG, "Renderer unavailable", unavailable);
        } finally {
            for (var entry : pending) entry.close();
            pending.clear();
            if (reader != null) reader.close();
            worker = null;
            engine = null;
            reader = null;
            owner = null;
        }
    }
}
