package dev.vitanative.library;

import android.app.Notification;
import android.app.ActivityManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

import java.io.BufferedReader;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.zip.ZipInputStream;

/** Owns the foreground build queue and stages each title's private files before publishing the result. */
public final class AndroidBuildService extends Service {
    private static final String CHANNEL = "game_build";
    private static final int NOTIFICATION = 40;
    private static final String[] GUEST_FILES = {"guest_module.c", "guest_module.h", "guest_module.map"};
    private static final Map<String, String> FIRMWARE = Map.of(
            "libc.suprx.elf", "3689dad1a200c53abb5b946dd5007768dfdf20555a05660ce7050553168f1058",
            "libfios2.suprx.elf", "a469bbf1999a647de28dd155cfbfd29b5b0dbbee9992e971ee83f4d5b3f67f7c",
            "libgxm_es4.suprx.elf", "2af77400b18f6b2b29989ad52c9503ef1542cf1e19c977ed2c852faafeabd293",
            "libgpu_es4.suprx.elf", "30ca3f547edfa5e26eb9600c2645fbb922497b1fd48803106554bd74cac11843");
    private static final Map<String, String> OFFICIAL_374 = Map.of(
            "libc.suprx.elf", "55bf89362b8af0b806a43cdfe96b13c6a58fb435eae79e3c2b901700a3413347",
            "libfios2.suprx.elf", "1017ebcbb7b5121dec41f7ce0fbd05c1bd198a38bbbe2cce2ca81313a1a14452");
    private static final long PUP_SIZE = 133_834_240L;
    private static final String PUP_SHA256 = "6ef6dc8da6db026f28647713e473486d770087a605c52a8d751bfca7478386cf";
    private static final int MAX_FIRMWARE_ELF = 2 * 1024 * 1024;

    static volatile boolean running;
    static volatile String state = "";
    static volatile int progress = -1;
    static volatile boolean cancelled;
    static volatile long startedAt;
    static volatile long stageStartedAt;
    private static volatile String activeTitle = "";
    private static final Map<String, Job> queue = new LinkedHashMap<>();
    private static final Map<String, String> results = new LinkedHashMap<>();
    private static AndroidBuildService instance;
    private static Process activeProcess;
    private static int activeGroup;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable advance = this::startNext;
    private NotificationManager notifications;
    private String notificationTitle = "Building game";
    private Stage stage;
    private long lastCopyUpdate;

    private enum Stage {
        FIRMWARE("Prepare firmware and tools"), GAME("Copy and check game files"),
        EXECUTABLES("Prepare game executables"), ANALYZE("Analyze game code"),
        TRANSLATE("Translate game code"), COMPILE("Compile native files"),
        LINK("Link native module"), INSTALL("Install native build");

        final String label;
        Stage(String label) { this.label = label; }
    }

    private record Job(HostedBuild target, Uri game, Uri firmware, Uri license) {}

    static boolean building(String id) { return id.equals(activeTitle); }
    static boolean queued(String id) { return queue.containsKey(id); }
    static String status(String id) { return building(id) ? state : results.getOrDefault(id, ""); }
    static int pendingCount() { return queue.size() + (running ? 1 : 0); }

    static void requestCancel(String id) {
        if (building(id)) {
            cancelled = true;
            stopProcess();
        } else if (queue.remove(id) != null) {
            results.put(id, "Build cancelled.");
            if (instance != null) instance.startNext();
        }
    }

    static void scheduleChanged() {
        if (instance != null) instance.startNext();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        instance = this;
        HostedBuild target = new HostedBuild(this, intent.getStringExtra("title_id"),
                intent.getStringExtra("game_name"), intent.getStringExtra("game_version"));
        notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL, "Game builds",
                NotificationManager.IMPORTANCE_LOW));
        startForeground(NOTIFICATION, notification(running ? state : "Checking build queue…"));
        if (!target.ready() && !building(target.titleId) && !queued(target.titleId)) {
            if (target.canBuild()) {
                queue.put(target.titleId, new Job(target, intent.getParcelableExtra("game", Uri.class),
                        intent.getParcelableExtra("firmware", Uri.class), intent.getParcelableExtra("license", Uri.class)));
                results.put(target.titleId, "Queued.");
            } else {
                results.put(target.titleId, "Build failed. This title has no packaged build profile.");
            }
        }
        startNext();
        return START_NOT_STICKY;
    }

    // Queue transitions run on the service's main thread. A single worker owns the active title and hands completion back here.
    private void startNext() {
        if (running) return;
        main.removeCallbacks(advance);
        var next = queue.values().iterator();
        if (!next.hasNext()) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return;
        }
        Job job = next.next();
        HostedBuild target = job.target();
        String wait = waitReason();
        if (wait != null) {
            results.put(target.titleId, wait);
            notificationTitle = "Waiting to build " + target.gameName;
            notifications.notify(NOTIFICATION, notification(wait));
            main.postDelayed(advance, 30000);
            return;
        }
        next.remove();
        activeTitle = target.titleId;
        running = true;
        cancelled = false;
        progress = -1;
        startedAt = SystemClock.elapsedRealtime();
        stageStartedAt = startedAt;
        stage = null;
        lastCopyUpdate = 0;
        state = "Preparing the build…";
        notificationTitle = "Building " + target.gameName;
        notifications.notify(NOTIFICATION, notification(state));
        new Thread(() -> {
            PowerManager.WakeLock wakeLock = getSystemService(PowerManager.class)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VitaNative:GameBuild");
            wakeLock.acquire(45 * 60 * 1000L);
            try {
                build(target, job.game(), job.firmware(), job.license());
                progress = 1000;
                state = "Build complete.";
            } catch (Exception | LinkageError failure) {
                if (cancelled) {
                    state = "Build cancelled.";
                } else {
                    android.util.Log.e("VitaNativeBuild", "Game build failed", failure);
                    state = "Build failed. " + (failure.getMessage() == null ? "See the build log." : failure.getMessage());
                }
            } finally {
                if (wakeLock.isHeld()) wakeLock.release();
                main.post(() -> {
                    results.put(target.titleId, state);
                    activeTitle = "";
                    running = false;
                    startNext();
                });
            }
        }, "vita-android-build").start();
    }

    // The schedule gates the start of a job and supports windows that cross midnight.
    private String waitReason() {
        var preferences = getSharedPreferences("build_preferences", MODE_PRIVATE);
        if (preferences.getBoolean("charging", false)) {
            Intent battery = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (battery == null || battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) == 0) {
                return "Queued · Waiting for charger power";
            }
        }
        if (preferences.getBoolean("overnight", false)) {
            var now = java.time.LocalTime.now();
            int minute = now.getHour() * 60 + now.getMinute();
            int start = preferences.getInt("start", 23 * 60);
            int end = preferences.getInt("end", 7 * 60);
            boolean within = start == end || (start < end
                    ? start <= minute && minute < end : minute >= start || minute < end);
            if (!within) return "Queued · Waiting for the overnight window";
        }
        return null;
    }

    @Override public void onDestroy() {
        main.removeCallbacks(advance);
        if (running) requestCancel(activeTitle);
        if (instance == this) instance = null;
        super.onDestroy();
    }

    private Notification notification(String message) {
        String title = running ? activeTitle : queue.keySet().stream().findFirst().orElse(HostedBuild.TITLE);
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, AndroidBuildActivity.class)
                        .putExtra("title_id", title), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL).setContentTitle(notificationTitle)
                .setContentText(message).setContentIntent(open).setSmallIcon(android.R.drawable.stat_sys_download)
                .setStyle(new Notification.BigTextStyle().bigText(message))
                .setOngoing(true).setOnlyAlertOnce(true).build();
    }

    private void update(Stage next, String detail, int stepProgress) {
        if (stage != next) {
            stage = next;
            stageStartedAt = SystemClock.elapsedRealtime();
        }
        state = "Step " + (next.ordinal() + 1) + " of " + Stage.values().length + " · " + next.label
                + (detail.isEmpty() ? "" : "\n" + detail);
        progress = stepProgress;
        notifications.notify(NOTIFICATION, notification(state));
    }

    private void checkCancelled() throws IOException {
        if (cancelled) throw new IOException("Build cancelled.");
    }

    private static synchronized void stopProcess() {
        if (activeGroup > 1) {
            try {
                Os.kill(-activeGroup, OsConstants.SIGKILL);
            } catch (ErrnoException error) {
                if (error.errno != OsConstants.ESRCH) {
                    android.util.Log.w("VitaNativeBuild", "Could not stop the build process group", error);
                }
            }
        }
        if (activeProcess != null && activeProcess.isAlive()) activeProcess.destroyForcibly();
    }

    // Use a work directory under the title root so staged artifacts can be moved into place on the same filesystem.
    private void build(HostedBuild target, Uri game, Uri firmware, Uri license) throws Exception {
        if (!target.canBuild() || firmware == null) throw new IOException("Choose the firmware file.");
        if (target.ready()) return;
        boolean imported = target.hasData();
        if (!imported && game == null) throw new IOException("Choose the " + target.gameName + " game files.");
        if (getFilesDir().getUsableSpace() < 2L * 1024 * 1024 * 1024) {
            throw new IOException("Free up at least 2 GB of internal storage.");
        }
        Files.createDirectories(target.root);
        try (var files = Files.newDirectoryStream(target.root, ".build-*")) {
            for (Path path : files) HostedBuild.remove(path);
        }
        Path work = Files.createTempDirectory(target.root, ".build-");
        Path log = target.root.resolve("build.log");
        Files.deleteIfExists(log);
        Path bin = new java.io.File(getApplicationInfo().nativeLibraryDir).toPath();
        try {
            Path tools = Files.createDirectory(work.resolve("tools"));
            Path firmwareDir = Files.createDirectory(work.resolve("firmware"));
            update(Stage.FIRMWARE, "Verifying the selected firmware", -1);
            checkCancelled();
            boolean toolsReady = importFirmware(firmware, firmwareDir, tools, work, log, bin);
            if (!toolsReady) {
                update(Stage.FIRMWARE, "Unpacking the Android build tools", -1);
                unpackTools(tools);
            }
            Path app0 = imported ? target.fs.resolve("app0") : Files.createDirectory(work.resolve("app0"));
            update(Stage.GAME, imported ? "Using the existing game copy" : "Copying the selected game", -1);
            checkCancelled();
            if (!imported) {
                LibraryFiles sources = new LibraryFiles(this);
                if (android.provider.DocumentsContract.isTreeUri(game)) {
                    byte[] sfo = sources.folderMetadata(game);
                    if (!target.titleId.equals(LibraryFiles.readSfoTitleId(sfo))) {
                        throw new IOException("The selected folder is for a different title. Choose " + target.titleId + ".");
                    }
                    sources.copyTree(game, app0, target.dataLimit(), this::copiedBytes);
                } else {
                    VitaDump.extract(sources.input(game), app0, target.titleId,
                            target.experimental() ? null : target.dataId(), target.dataLimit(), this::copiedBytes);
                    if (target.experimental()) {
                        Path metadata = app0.resolve("sce_sys/param.sfo");
                        try (var input = Files.newInputStream(metadata)) {
                            if (!target.titleId.equals(LibraryFiles.readSfoTitleId(input.readNBytes(128 * 1024)))) {
                                throw new IOException("The selected archive is for a different title. Choose " + target.titleId + ".");
                            }
                        }
                    }
                }
            }
            checkCancelled();
            if (!imported && Files.isDirectory(app0.resolve("sce_pfs"))) {
                throw new IOException("Choose a dump with decrypted game data. This folder still uses PFS encryption.");
            }
            update(Stage.EXECUTABLES, "Checking decrypted executables and available licenses", -1);
            checkCancelled();
            Path eboot = app0.resolve("eboot.bin.elf");
            if (!imported && supportsGameLicense(this)) {
                Path licenseFile = work.resolve("game-license");
                Path sfo = app0.resolve("sce_sys/param.sfo");
                if (license == null && Files.isRegularFile(sfo)
                        && !Files.isRegularFile(app0.resolve("sce_sys/package/work.bin"))) {
                    try (var metadata = Files.newInputStream(sfo)) {
                        license = new LibraryFiles(this).vita3kLicense(metadata.readNBytes(128 * 1024), target.titleId);
                    }
                    if (license != null) Files.writeString(log, "Using the linked Vita3K base-game license.\n",
                            java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
                }
                if (license != null) {
                    try (var input = open(license)) {
                        byte[] bytes = input.readNBytes(8193);
                        if (bytes.length > 8192) throw new IOException("The selected game license is too large.");
                        Files.write(licenseFile, bytes);
                    }
                }
                run(tools, work, log, "prepare_game.sh", bin.resolve("libvita_python.so"), tools,
                        app0, new java.io.File(target.titleId).toPath(), licenseFile);
                Files.deleteIfExists(licenseFile);
            }
            if (!Files.isRegularFile(eboot)) eboot = app0.resolve("eboot.bin");
            try (var input = Files.newInputStream(eboot)) {
                if (!java.util.Arrays.equals(input.readNBytes(4), new byte[]{0x7f, 'E', 'L', 'F'})) {
                    throw new IOException("Choose a decrypted executable or use a toolkit that accepts your game’s local license.");
                }
            }
            Path generation = work.resolve("generated");
            update(Stage.ANALYZE, "Preparing the game profile and discovering functions", -1);
            String expectedHash = target.expectedEbootSha256.isEmpty() ? "any" : target.expectedEbootSha256;
            var generatorArgs = new java.util.ArrayList<>(java.util.List.of(bin.resolve("libvita_python.so"),
                    tools.resolve("nativ"), tools.resolve("packs"), new java.io.File(target.titleId).toPath(),
                    new java.io.File(expectedHash).toPath(), eboot, firmwareDir, generation));
            if (target.experimental()) generatorArgs.add(app0);
            run(tools, work, log, "generate_guest.sh", generatorArgs.toArray(new Path[0]));
            checkCancelled();
            Path sources = generation.resolve("library/decrypted/" + target.titleId + "/recomp");
            for (String file : GUEST_FILES) Files.copy(tools.resolve(file), sources.resolve(file));
            Path module = Files.createDirectory(work.resolve("modules"));
            Path compiler = work.resolve("compile_guest.py");
            try (var input = getAssets().open("build/compile_guest.py")) {
                Files.copy(input, compiler);
            }
            var memory = new ActivityManager.MemoryInfo();
            getSystemService(ActivityManager.class).getMemoryInfo(memory);
            int cpus = Runtime.getRuntime().availableProcessors();
            update(Stage.COMPILE, "Preparing the native compiler", -1);
            run(tools, work, log, "compile_guest.py", bin.resolve("libvita_python.so"), compiler,
                    bin.resolve("libvita_zig.so"), tools.resolve("kit"), sources, bin.resolve("libmain.so"),
                    Paths.get(target.moduleName), module, Paths.get(Integer.toString(cpus)),
                    Paths.get(Long.toString(memory.availMem)));
            checkCancelled();
            update(Stage.INSTALL, "Verifying and installing the title’s build", -1);
            if (target.experimental()) {
                try (var images = Files.newDirectoryStream(sources, "*.img")) {
                    for (Path image : images) Files.copy(image, module.resolve(image.getFileName()));
                }
                Files.copy(sources.resolve("launch.txt"), module.resolve("launch.txt"));
            } else {
                for (String image : HostedBuild.IMAGES) Files.copy(sources.resolve(image), module.resolve(image));
            }
            // The loader needs both the compiled guest and its generated memory images.
            if (!target.completeModule(module)) throw new IOException("The compiler returned an incomplete build.");
            Files.createDirectories(target.fs);
            if (!imported) {
                Path installed = target.fs.resolve("app0");
                if (Files.exists(installed)) HostedBuild.move(installed, work.resolve("previous-app0"));
                HostedBuild.move(app0, installed);
                Path stamp = work.resolve("app0.id");
                Files.write(stamp, (target.dataId() + "\n").getBytes(StandardCharsets.UTF_8));
                Files.move(stamp, target.fs.resolve("app0.id"), java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            if (Files.exists(target.modules)) HostedBuild.move(target.modules, work.resolve("previous-modules"));
            HostedBuild.move(module, target.modules);
        } catch (Exception failure) {
            try (var writer = Files.newBufferedWriter(log, StandardCharsets.UTF_8,
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND)) {
                writer.write(cancelled ? "Build cancelled." : failure.toString());
                writer.newLine();
            } catch (IOException loggingFailed) {
                failure.addSuppressed(loggingFailed);
            }
            throw failure;
        } finally {
            HostedBuild.remove(work);
        }
    }

    private void copiedBytes(long bytes) {
        try {
            checkCancelled();
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
        long now = SystemClock.elapsedRealtime();
        if (now - lastCopyUpdate >= 1000) {
            lastCopyUpdate = now;
            update(Stage.GAME, android.text.format.Formatter.formatShortFileSize(this, bytes) + " copied", -1);
        }
    }

    private void run(Path tools, Path work, Path log, String script, Path... arguments)
            throws IOException, InterruptedException {
        var words = new java.util.ArrayList<String>();
        // Register the isolated process group before letting it spawn workers,
        // so Cancel build stops the compiler and every child it started.
        words.addAll(java.util.List.of("/system/bin/setsid", "/system/bin/sh", "-c",
                "printf 'VITA_GROUP %s\\n' \"$$\"; IFS= read -r permit && [ \"$permit\" = start ] && exec \"$@\"",
                "vita-build"));
        int firstArgument = 0;
        if (script.endsWith(".py")) {
            words.add(arguments[0].toString());
            words.addAll(java.util.List.of("-B", "-u"));
            firstArgument = 1;
        } else {
            words.add("/system/bin/sh");
            words.add(tools.resolve(script).toString());
        }
        for (int i = firstArgument; i < arguments.length; i++) words.add(arguments[i].toString());
        ProcessBuilder command = new ProcessBuilder(words).directory(work.toFile()).redirectErrorStream(true);
        command.environment().put("PYTHONHOME", tools.resolve("python").toString());
        command.environment().put("PYTHONPATH", tools.resolve("bindings").toString());
        command.environment().put("PYTHONUNBUFFERED", "1");
        command.environment().put("LD_LIBRARY_PATH", tools.resolve("python/lib").toString());
        command.environment().put("ZIG_LIB_DIR", tools.resolve("zig-lib").toString());
        command.environment().put("ZIG_GLOBAL_CACHE_DIR", work.resolve("zig-cache").toString());
        command.environment().put("ZIG_LOCAL_CACHE_DIR", work.resolve("zig-local").toString());
        command.environment().put("TMPDIR", work.toString());
        checkCancelled();
        Process process = command.start();
        synchronized (AndroidBuildService.class) {
            activeProcess = process;
            if (cancelled) stopProcess();
        }
        String last = "";
        int compiled = 0;
        int sourceCount = 0;
        String workers = "";
        boolean finished = false;
        try (var input = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
                var output = Files.newBufferedWriter(log, StandardCharsets.UTF_8,
                        java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND)) {
            // Wait for the isolated process group before allowing it to spawn tools, so cancellation can reach its compiler workers.
            String group = input.readLine();
            if (group == null || !group.matches("VITA_GROUP [1-9][0-9]{0,9}")) {
                throw new IOException("Could not start an isolated Android build process.");
            }
            synchronized (AndroidBuildService.class) {
                activeGroup = Integer.parseInt(group.substring("VITA_GROUP ".length()));
                checkCancelled();
            }
            checkCancelled();
            try (var permit = process.getOutputStream()) {
                permit.write("start\n".getBytes(StandardCharsets.US_ASCII));
            }
            for (String line; (line = input.readLine()) != null; ) {
                output.write(line);
                output.newLine();
                output.flush();
                if (!line.isBlank()) last = line;
                if (script.equals("generate_guest.sh") && line.matches("Analyzing PCS[A-I][0-9]{5}")) {
                    update(Stage.ANALYZE, "Reading executable and firmware functions", -1);
                } else if (script.equals("generate_guest.sh") && line.matches("Generating PCS[A-I][0-9]{5} native sources")) {
                    update(Stage.TRANSLATE, "Generating native C and guest memory images", -1);
                } else if (script.equals("compile_guest.py")) {
                    if (line.matches("Compiling [0-9]+ native files")) {
                        sourceCount = Integer.parseInt(line.split(" ")[1]);
                        update(Stage.COMPILE, "0 of " + sourceCount + " files compiled", 0);
                    } else if (line.startsWith("Compiler workers: ")) {
                        workers = line.substring("Compiler workers: ".length());
                        update(Stage.COMPILE, compiled + " of " + sourceCount + " files compiled · " + workers,
                                sourceCount == 0 ? -1 : Math.min(1000, 1000 * compiled / sourceCount));
                    } else if (sourceCount > 0 && line.startsWith("Compiled ")) {
                        compiled++;
                        update(Stage.COMPILE, compiled + " of " + sourceCount + " files compiled"
                                + (workers.isEmpty() ? "" : " · Up to " + workers),
                                Math.min(1000, 1000 * compiled / sourceCount));
                    } else if (line.equals("Linking native module")) {
                        update(Stage.LINK, "Combining the compiled files into the Android library", -1);
                    }
                }
            }
            checkCancelled();
            if (process.waitFor() != 0) {
                throw new IOException(last.isEmpty() ? "The build tool stopped." : last);
            }
            finished = true;
        } finally {
            synchronized (AndroidBuildService.class) {
                if (!finished) stopProcess();
                activeGroup = 0;
                activeProcess = null;
            }
            if (!finished) process.waitFor();
        }
    }

    static boolean supportsPup(android.content.Context context) {
        return hasMarker(context, "firmware-pup.txt");
    }

    static boolean supportsGameLicense(android.content.Context context) {
        return hasMarker(context, "game-license.txt");
    }

    private static boolean hasMarker(android.content.Context context, String name) {
        try (var marker = context.getAssets().open(name)) {
            return marker.read() != -1;
        } catch (IOException missing) {
            return false;
        }
    }

    private boolean importFirmware(Uri source, Path folder, Path tools, Path work, Path log, Path bin)
            throws Exception {
        boolean pup;
        try (var input = new BufferedInputStream(open(source))) {
            input.mark(5);
            pup = "SCEUF".equals(new String(input.readNBytes(5), StandardCharsets.US_ASCII));
            input.reset();
            if (pup) {
                if (!supportsPup(this)) throw new IOException("This build toolkit requires a decrypted firmware ZIP.");
                Path pupFile = work.resolve("PSVUPDAT.PUP");
                Path extracted = work.resolve("unpacked-firmware");
                copyVerifiedPup(input, pupFile);
                update(Stage.FIRMWARE, "Unpacking the firmware tools", -1);
                unpackTools(tools);
                update(Stage.FIRMWARE, "Extracting the official PS Vita 3.74 update", -1);
                run(tools, work, log, "extract_firmware.sh", bin.resolve("libvita_python.so"), tools,
                        pupFile, folder, extracted);
                HostedBuild.remove(extracted);
                Files.delete(pupFile);
            } else {
                unzipFirmware(input, folder);
            }
        }
        validateFirmware(folder);
        return pup;
    }

    private void copyVerifiedPup(InputStream input, Path path) throws Exception {
        var digest = MessageDigest.getInstance("SHA-256");
        long total = 0;
        String error = "Choose the full official PS Vita 3.74 system update (PSVUPDAT.PUP).";
        try (var output = Files.newOutputStream(path)) {
            byte[] buffer = new byte[128 * 1024];
            for (int count; (count = input.read(buffer)) != -1; ) {
                checkCancelled();
                total += count;
                if (total > PUP_SIZE) throw new IOException(error);
                digest.update(buffer, 0, count);
                output.write(buffer, 0, count);
            }
        }
        if (total != PUP_SIZE || !PUP_SHA256.equals(hex(digest.digest()))) throw new IOException(error);
    }

    private void unzipFirmware(InputStream input, Path folder) throws Exception {
        try (var zip = new ZipInputStream(input)) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                checkCancelled();
                String name = entry.getName();
                if (entry.isDirectory() || !FIRMWARE.containsKey(name)) {
                    throw new IOException("The firmware ZIP must contain the four supported ELF files at its root.");
                }
                byte[] bytes = zip.readNBytes(MAX_FIRMWARE_ELF + 1);
                if (bytes.length > MAX_FIRMWARE_ELF) throw new IOException("Unsupported firmware file " + name);
                Files.write(folder.resolve(name), bytes, java.nio.file.StandardOpenOption.CREATE_NEW);
            }
        }
    }

    private void validateFirmware(Path folder) throws Exception {
        int officialModules = 0;
        for (var module : FIRMWARE.entrySet()) {
            String name = module.getKey();
            Path path = folder.resolve(name);
            if (!Files.isRegularFile(path)) throw new IOException("Missing firmware file " + name);
            if (Files.size(path) > MAX_FIRMWARE_ELF) throw new IOException("Unsupported firmware file " + name);
            String hash = hex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)));
            if (hash.equals(OFFICIAL_374.get(name))) officialModules++;
            else if (!module.getValue().equals(hash)) throw new IOException("Unsupported firmware file " + name);
        }
        if (officialModules == 1) throw new IOException("Use libc and libfios2 from the same firmware source.");
    }

    private static String hex(byte[] digest) {
        return String.format(java.util.Locale.ROOT, "%064x", new java.math.BigInteger(1, digest));
    }

    private InputStream open(Uri uri) throws IOException {
        InputStream stream = getContentResolver().openInputStream(uri);
        if (stream == null) throw new IOException("Android could not open the selected file.");
        return stream;
    }

    private void unpackTools(Path directory) throws IOException {
        try (var zip = new ZipInputStream(getAssets().open("builder.zip"))) {
            byte[] buffer = new byte[128 * 1024];
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                checkCancelled();
                Path target = directory.resolve(entry.getName()).normalize();
                if (!target.startsWith(directory)) throw new IOException("Invalid build toolkit.");
                if (entry.isDirectory()) continue;
                Files.createDirectories(target.getParent());
                try (var output = Files.newOutputStream(target, java.nio.file.StandardOpenOption.CREATE_NEW)) {
                    for (int count; (count = zip.read(buffer)) != -1; ) {
                        checkCancelled();
                        output.write(buffer, 0, count);
                    }
                }
            }
        }
    }
}
