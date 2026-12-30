package dev.vitanative.library;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.app.ApplicationExitInfo;
import android.content.pm.PackageManager;
import android.opengl.EGL14;
import android.opengl.GLES20;
import android.os.Build;
import java.nio.charset.StandardCharsets;
import java.util.Date;

public final class DeviceReport {
    // Android persists up to 128 bytes of process state, including after a native crash.
    // Only game processes use this format. The build service owns its own recovery token.
    public static void recordGameStage(Activity activity, String title, boolean loaded) {
        if (!HostedBuild.validTitle(title)) return;
        try {
            var options = activity.getIntent().getBundleExtra("dev.vitanative.graphics.v1");
            int scale = options == null ? 0 : options.getInt("render_scale");
            int aa = options == null ? 0 : options.getInt("post_aa");
            if (scale < 0 || scale > 99) scale = 0;
            if (aa < 0 || aa > 99) aa = 0;
            var pkg = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0);
            String state = title + "|" + pkg.getLongVersionCode() + "|" + scale + "|" + aa
                    + "|" + (loaded ? "loaded" : "loading");
            String scope = activity.getIntent().getStringExtra(DriverLaunchRecovery.SCOPE);
            String token = activity.getIntent().getStringExtra(DriverLaunchRecovery.TOKEN);
            if (scope != null && token != null && scope.matches("[a-f0-9]{32}") && token.matches("[a-f0-9]{32}"))
                state += "|" + scope + "|" + token;
            // Eight two-character fields; even with both driver recovery IDs,
            // a maximum-length legacy summary plus this suffix fits 128 bytes.
            StringBuilder compact = new StringBuilder();
            for (String key : new String[]{"scale_filter","graphics_accuracy","texture_budget"})
                compact.append(CrashEvidence.compact(options == null ? -1 : options.getInt(key, -1)));
            for (String key : new String[]{"vita_dynamic_scale","vita_frame_cap_fps","vita_warmup","vita_pipelines"})
                compact.append(CrashEvidence.compact(activity.getIntent().getIntExtra(key, -1)));
            compact.append(CrashEvidence.compact(options == null ? -1 : options.containsKey("driver_uri") ? 1 : 0));
            state += "|" + compact;
            if (state.length() > 128) return;
            activity.getSystemService(ActivityManager.class).setProcessStateSummary(
                    state.getBytes(StandardCharsets.US_ASCII));
        } catch (RuntimeException | PackageManager.NameNotFoundException ignored) {
            // Diagnostics must never interrupt launch.
        }
    }

    static String version(Context owner) {
        try {
            var p = owner.getPackageManager().getPackageInfo(owner.getPackageName(), 0);
            return "Vita Native " + p.versionName + " · Build " + p.getLongVersionCode();
        } catch (PackageManager.NameNotFoundException ignored) {
            return "Vita Native · version unavailable";
        }
    }

    private static final String REPORTS = "local_exit_reports";

    // Capture on library startup/resume, outside the crashing process. Never export raw
    // log text, arbitrary exit descriptions, stack dumps, user labels, paths or driver URIs.
    static synchronized void captureExits(Context owner) {
        try {
            var manager = owner.getSystemService(ActivityManager.class);
            var records = manager.getHistoricalProcessExitReasons(owner.getPackageName(), 0, 32);
            var prefs = owner.getSharedPreferences(REPORTS, Activity.MODE_PRIVATE);
            long previous = prefs.getInt("schema", 0) == 2 ? prefs.getLong("latest", 0) : 0;
            long latest = previous;
            StringBuilder log = new StringBuilder();
            int shown = 0;
            records = new java.util.ArrayList<>(records);
            records.sort(java.util.Comparator.comparingLong(ApplicationExitInfo::getTimestamp).reversed());
            for (var exit : records) {
                String reason = switch (exit.getReason()) {
                    case ApplicationExitInfo.REASON_CRASH -> "Java crash";
                    case ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native crash";
                    case ApplicationExitInfo.REASON_ANR -> "App stopped responding";
                    case ApplicationExitInfo.REASON_LOW_MEMORY -> "Android reclaimed memory";
                    case ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "Initialization failed";
                    default -> null;
                };
                if (reason == null) continue;
                latest = Math.max(latest, exit.getTimestamp());
                log.append("\n\n").append(java.text.DateFormat.getDateTimeInstance().format(new Date(exit.getTimestamp())))
                        .append(" · ").append(reason).append(" · status ").append(exit.getStatus());
                if (exit.getPss() > 0) log.append("\nMemory (PSS) ").append(size(owner, exit.getPss() * 1024L));
                byte[] bytes = exit.getProcessStateSummary();
                if (exit.getReason() == ApplicationExitInfo.REASON_CRASH)
                    log.append(CrashEvidence.javaDetails(owner, exit.getPid(), exit.getTimestamp()));
                if (bytes != null && bytes.length <= 128)
                    appendGame(owner, log, new String(bytes, StandardCharsets.US_ASCII), exit.getPid(), exit.getTimestamp());
                if (++shown == 5) break;
            }
            if (latest > previous) {
                var ram = new ActivityManager.MemoryInfo();
                manager.getMemoryInfo(ram);
                int vk = 0;
                for (var feature : owner.getPackageManager().getSystemAvailableFeatures())
                    if (PackageManager.FEATURE_VULKAN_HARDWARE_VERSION.equals(feature.name)) vk = feature.version;
                String report = "Collected by " + version(owner) + "\n" + label(Build.MANUFACTURER) + " " + label(Build.MODEL)
                        + "\nAndroid " + label(Build.VERSION.RELEASE) + " (API " + Build.VERSION.SDK_INT + ")"
                        + "\nCPU " + (label(Build.VERSION.SDK_INT >= 31 ? Build.SOC_MODEL : Build.HARDWARE))
                        + " - " + Runtime.getRuntime().availableProcessors() + " cores"
                        + "\nABIs " + String.join(", ", Build.SUPPORTED_ABIS)
                        + "\nTotal RAM " + size(owner, ram.totalMem)
                        + "\nAdvertised Vulkan " + (vk == 0 ? "unknown" : (vk >>> 22) + "." + ((vk >>> 12) & 1023))
                        + "\nRecent abnormal exits (redacted local evidence; not uploaded)" + log;
                prefs.edit().putInt("schema", 2).putLong("latest", latest).putString("preview", report).commit();
            }
        } catch (RuntimeException ignored) {
            // Leave the previous local report intact if exit history is unavailable.
        }
    }

    private static boolean validGameState(String state) {
        return state != null && state.length() <= 128 && state.matches("PCS[A-I][0-9]{5}[|][0-9]{1,19}[|][0-9]{1,2}[|][0-9]{1,2}[|](loading|loaded)([|][a-f0-9]{32}[|][a-f0-9]{32})?([|](?:[0-9a-z]{2}|--){8})?");
    }

    static boolean sameBuild(String state, String title, long code) {
        return code > 0 && validGameState(state) && state.startsWith(title + "|" + code + "|");
    }

    static String recentGameExit(Context owner, String title, long code) {
        try {
            var manager = owner.getSystemService(ActivityManager.class);
            long latest = 0;
            String match = null, matchedState = null;
            ApplicationExitInfo matchedExit = null;
            for (var exit : manager.getHistoricalProcessExitReasons(owner.getPackageName(), 0, 32)) {
                byte[] marker = exit.getProcessStateSummary();
                if(marker==null||marker.length>128||exit.getTimestamp()<=latest)continue;
                String state=new String(marker,StandardCharsets.US_ASCII);
                if(!sameBuild(state,title,code))continue;
                String reason = switch (exit.getReason()) {
                    case ApplicationExitInfo.REASON_CRASH -> "Java crash";
                    case ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native crash";
                    case ApplicationExitInfo.REASON_ANR -> "App stopped responding";
                    case ApplicationExitInfo.REASON_LOW_MEMORY -> "Low memory";
                    case ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "Initialization failed";
                    default -> null;
                };
                if(reason!=null){match=reason;matchedState=state;matchedExit=exit;latest=exit.getTimestamp();}
            }
            if(matchedExit!=null){
                String javaDetail=matchedExit.getReason()==ApplicationExitInfo.REASON_CRASH
                        ?CrashEvidence.javaDetails(owner,matchedExit.getPid(),latest):"";
                String stop="";
                try{stop=CrashEvidence.correlatedStopKind(RuntimeFirstStop.read(owner.getFilesDir(),title),title,matchedExit.getPid(),latest);}
                catch(java.io.IOException|RuntimeException absent){/* omit uncorrelated stop */}
                return CrashEvidence.compatibilityExit(matchedState,match,matchedExit.getStatus(),matchedExit.getPss(),javaDetail,stop);
            }
        } catch (RuntimeException unavailable) { /* No raw Android descriptions in previews. */ }
        return "No matching evidence";
    }

    private static void appendGame(Context owner, StringBuilder log, String state, int pid, long exitTime) {
        if (HostedBuild.validTitle(state)) {
            log.append("\nGame ").append(state);
            return;
        }
        if (!validGameState(state)) return;
        String[] parts = state.split("[|]");
        String aa = switch (parts[3]) {
            case "1" -> "Off (extra post AA)";
            case "2" -> "FXAA";
            case "3" -> "Game original";
            default -> "not reported / unknown option";
        };
        log.append("\nGame ").append(parts[0]).append(" · Build ").append(parts[1])
                .append("\nLaunch settings · scale option ").append(parts[2]).append(" · requested AA ").append(aa)
                .append("\nRuntime libraries · ").append(parts[4]);
        if (parts.length == 6 || parts.length == 8) {
            String packed = parts[parts.length - 1];
            String[] labels = {"scale filter", "graphics accuracy", "texture budget", "dynamic resolution",
                    "frame cap FPS (0 = game default)", "shader warmup", "pipeline policy", "custom driver requested"};
            log.append("\nAdditional requested settings (option codes, not measured runtime):");
            for (int i=0; i<labels.length; i++) {
                String value = packed.substring(i*2, i*2+2);
                if (!"--".equals(value)) log.append("\n  ").append(labels[i]).append(": ").append(Integer.parseInt(value, 36));
            }
        }
        try {
            String stop = RuntimeFirstStop.read(owner.getFilesDir(), parts[0]);
            String[] fields = stop.split(" ");
            if (fields.length == 7 && fields[1].equals("pid=" + pid)) {
                long time = Long.parseLong(fields[2].substring(5)) * 1000L;
                if (time <= exitTime && exitTime - time <= 60_000L)
                    log.append("\nRuntime stop: ").append(fields[3])
                            .append(" (guest ").append(fields[4]).append(", ").append(fields[5])
                            .append(", ").append(fields[6]).append(")");
            }
        } catch (java.io.IOException | RuntimeException absent) {
            // Only include a validated event for this game and process.
        }
        java.io.File games = new java.io.File(owner.getFilesDir(), "games");
        if (java.nio.file.Files.isDirectory(games.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS))
            log.append(CrashEvidence.logSummary(new java.io.File(games, parts[0]), exitTime));
    }

    public static String latest(Context owner) {
        captureExits(owner);
        return owner.getSharedPreferences(REPORTS, Activity.MODE_PRIVATE)
                .getString("preview", "No recent crash reports available.");
    }

    static String bugTemplate(String version) {
        return "Vita Native version: " + version + "\n"
                + "Device model:\nAndroid version:\nGame title ID (if relevant):\n"
                + "\nWhat failed (setup, build, launch, or gameplay):\n"
                + "Steps to reproduce:\nExpected result:\nActual result:\n"
                + "\nShort error excerpt (remove private paths and identifiers):\n";
    }

    static String describe(Activity activity) {
        var manager = activity.getSystemService(ActivityManager.class);
        var ram = new ActivityManager.MemoryInfo();
        manager.getMemoryInfo(ram);
        EglInfo egl;
        try { egl = renderer(); }
        catch (RuntimeException | LinkageError unavailable) { egl = EglInfo.UNKNOWN; }
        String gpu = egl.renderer();
        int vk = 0;
        int level = -1, compute = -1;
        for (var feature : activity.getPackageManager().getSystemAvailableFeatures()) {
            if (PackageManager.FEATURE_VULKAN_HARDWARE_VERSION.equals(feature.name)) vk = feature.version;
            if (PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL.equals(feature.name)) level = feature.version;
            if ("android.hardware.vulkan.compute".equals(feature.name)) compute = feature.version;
        }
        StringBuilder info = new StringBuilder(label(Build.MANUFACTURER) + " " + label(Build.MODEL))
                .append("\nAndroid ").append(label(Build.VERSION.RELEASE)).append(" · API ").append(Build.VERSION.SDK_INT)
                .append("\nCPU ").append(label(Build.VERSION.SDK_INT >= 31 ? Build.SOC_MODEL : Build.HARDWARE))
                .append(" · ").append(Runtime.getRuntime().availableProcessors()).append(" cores")
                .append("\nABIs ").append(String.join(", ", Build.SUPPORTED_ABIS))
                .append("\nAndroid security patch ").append(label(Build.VERSION.SECURITY_PATCH))
                .append("\nDisplay metrics ").append(activity.getResources().getDisplayMetrics().widthPixels)
                .append(" x ").append(activity.getResources().getDisplayMetrics().heightPixels)
                .append(" px (current app resources)")
                .append("\nSystem GPU renderer (EGL query) ").append(gpu)
                .append("\nSystem EGL/GL vendor ").append(egl.vendor())
                .append("\nSystem OpenGL ES driver version ").append(egl.version())
                .append("\nVulkan ").append(vk == 0 ? "not reported" : (vk >>> 22) + "." + ((vk >>> 12) & 1023) + "." + (vk & 4095))
                .append(" · hardware level ").append(level < 0 ? "not reported" : String.valueOf(level))
                .append("\nVulkan compute feature ").append(compute < 0 ? "not advertised" : String.valueOf(compute))
                .append("\nVulkan values are Android-advertised; actual physical-device extensions and active Vulkan driver version are not queried by this launcher.")
                .append("\nRAM ").append(size(activity, ram.availMem)).append(" available / ").append(size(activity, ram.totalMem))
                .append("\nInternal space ").append(size(activity, activity.getFilesDir().getUsableSpace())).append(" free");
        if (!java.util.Arrays.asList(Build.SUPPORTED_ABIS).contains("arm64-v8a")) info.append("\n• The builder requires ARM64.");
        if (vk < 0x401000) info.append("\n• Vulkan 1.1 is not advertised. Rendering may fail.");
        if (Build.VERSION.SDK_INT < 33) info.append("\n• Android 11 and 12 support is experimental.");
        if (ram.lowMemory || ram.availMem < 1536L * 1024 * 1024) info.append("\n• Close other apps before compiling.");
        if (activity.getFilesDir().getUsableSpace() < 2147483648L) info.append("\n• Free at least 2 GB before building.");
        if (gpu.contains("Mali")) info.append("\n• Try system driver, native render scale and individual shader settings if graphics are unstable.");
        return info.toString();
    }

    static String label(String value) {
        if (value == null || value.length() > 192 || !value.matches("[A-Za-z0-9 ._()+,:;-]+")) return "Unknown";
        return value;
    }

    // Vendor strings can embed proprietary build metadata. Extract only recognized
    // numeric versions, rather than exporting the arbitrary suffix.
    static String glDriverVersion(String raw) {
        if (raw == null || raw.length() > 4096) return "Unknown";
        var api = java.util.regex.Pattern.compile("^OpenGL ES(?:-CM)? ([0-9]{1,2}\\.[0-9]{1,2}(?:\\.[0-9]{1,4})?)").matcher(raw);
        if (!api.find()) return "Unknown";
        String result = "OpenGL ES " + api.group(1);
        var mesa = java.util.regex.Pattern.compile("\\bMesa ([0-9]{1,4}\\.[0-9]{1,4}(?:\\.[0-9]{1,4})?)\\b").matcher(raw);
        var qualcomm = java.util.regex.Pattern.compile("\\bV@([0-9]{1,6}(?:\\.[0-9]{1,6}){0,3})\\b").matcher(raw);
        if (mesa.find()) return result + " / Mesa " + mesa.group(1);
        if (qualcomm.find()) return result + " / Qualcomm V@" + qualcomm.group(1);
        return result + " / vendor build not recognized";
    }

    private record EglInfo(String renderer, String vendor, String version) {
        static final EglInfo UNKNOWN = new EglInfo("Unknown", "Unknown", "Unknown");
    }

    private static String size(Context owner, long bytes) {
        return android.text.format.Formatter.formatFileSize(owner, bytes);
    }

    // Called on the file worker. Never replace the UI or game thread's graphics context.
    private static EglInfo renderer() {
        var d = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        if (d == EGL14.EGL_NO_DISPLAY || !EGL14.eglInitialize(d, null, 0, null, 0)) return EglInfo.UNKNOWN;
        var ctx = EGL14.EGL_NO_CONTEXT;
        var surface = EGL14.EGL_NO_SURFACE;
        try {
            int end = EGL14.EGL_NONE;
            int[] attrs = {EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, end};
            var config = new android.opengl.EGLConfig[1];
            if (!EGL14.eglChooseConfig(d, attrs, 0, config, 0, 1, new int[1], 0) || config[0] == null) return EglInfo.UNKNOWN;
            ctx = EGL14.eglCreateContext(d, config[0], EGL14.EGL_NO_CONTEXT,
                    new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, end}, 0);
            surface = EGL14.eglCreatePbufferSurface(d, config[0],
                    new int[]{EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, end}, 0);
            if (ctx == EGL14.EGL_NO_CONTEXT || surface == EGL14.EGL_NO_SURFACE ||
                    !EGL14.eglMakeCurrent(d, surface, surface, ctx)) return EglInfo.UNKNOWN;
            return new EglInfo(label(GLES20.glGetString(GLES20.GL_RENDERER)),
                    label(GLES20.glGetString(GLES20.GL_VENDOR)),
                    glDriverVersion(GLES20.glGetString(GLES20.GL_VERSION)));
        } finally {
            EGL14.eglMakeCurrent(d, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(d, surface);
            if (ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(d, ctx);
            EGL14.eglTerminate(d);
        }
    }
}
