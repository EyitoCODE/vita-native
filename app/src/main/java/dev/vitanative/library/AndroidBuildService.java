package dev.vitanative.library;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.net.Uri;
import android.os.IBinder;
import android.os.PowerManager;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Map;
import java.util.zip.ZipInputStream;

public final class AndroidBuildService extends Service {
    private static final String CHANNEL = "game_build";
    private static final int NOTIFICATION = 40;
    private static final String[] GUEST_FILES = {"guest_module.c", "guest_module.h", "guest_module.map"};
    private static final Map<String, String> FIRMWARE = Map.of(
            "libc.suprx.elf", "3689dad1a200c53abb5b946dd5007768dfdf20555a05660ce7050553168f1058",
            "libfios2.suprx.elf", "a469bbf1999a647de28dd155cfbfd29b5b0dbbee9992e971ee83f4d5b3f67f7c",
            "libgxm_es4.suprx.elf", "2af77400b18f6b2b29989ad52c9503ef1542cf1e19c977ed2c852faafeabd293",
            "libgpu_es4.suprx.elf", "30ca3f547edfa5e26eb9600c2645fbb922497b1fd48803106554bd74cac11843");

    static volatile boolean running;
    static volatile String state = "";
    private NotificationManager notifications;

    @Override public IBinder onBind(Intent intent) {
        return null;
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (running) return START_NOT_STICKY;
        running = true;
        state = "Preparing the build…";
        notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL, "Game builds",
                NotificationManager.IMPORTANCE_LOW));
        startForeground(NOTIFICATION, notification(state));
        Uri game = intent.getParcelableExtra("game", Uri.class);
        Uri firmware = intent.getParcelableExtra("firmware", Uri.class);
        new Thread(() -> {
            PowerManager.WakeLock wakeLock = getSystemService(PowerManager.class)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VitaNative:GameBuild");
            wakeLock.acquire(45 * 60 * 1000L);
            try {
                build(new HostedBuild(this), game, firmware);
                state = "Build complete.";
            } catch (Exception | LinkageError failure) {
                android.util.Log.e("VitaNativeBuild", "Game build failed", failure);
                state = "Build failed. " + (failure.getMessage() == null ? "See the build log." : failure.getMessage());
            } finally {
                if (wakeLock.isHeld()) wakeLock.release();
                running = false;
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
            }
        }, "vita-android-build").start();
        return START_NOT_STICKY;
    }

    private Notification notification(String message) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, AndroidBuildActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL).setContentTitle("Building Muramasa Rebirth")
                .setContentText(message).setContentIntent(open).setSmallIcon(android.R.drawable.stat_sys_download)
                .setOngoing(true).setOnlyAlertOnce(true).build();
    }

    private void update(String message) {
        state = message;
        notifications.notify(NOTIFICATION, notification(message));
    }

    private void build(HostedBuild target, Uri game, Uri firmware) throws Exception {
        if (!target.canBuild() || firmware == null) throw new IOException("Choose the decrypted firmware ZIP.");
        if (target.ready()) return;
        boolean imported = target.hasData();
        if (!imported && game == null) throw new IOException("Choose the Muramasa US 1.00 game ZIP.");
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
        try {
            Path tools = Files.createDirectory(work.resolve("tools"));
            Path firmwareDir = Files.createDirectory(work.resolve("firmware"));
            update("Checking firmware…");
            importFirmware(firmware, firmwareDir);
            Path app0 = imported ? target.fs.resolve("app0") : Files.createDirectory(work.resolve("app0"));
            if (!imported) {
                update("Importing game files…");
                VitaDump.extract(getContentResolver().openInputStream(game), app0, HostedBuild.TITLE,
                        target.dataId(), target.dataLimit(), size -> {});
            }
            Path eboot = app0.resolve("eboot.bin.elf");
            if (!Files.isRegularFile(eboot)) throw new IOException("The dump must include decrypted eboot.bin.elf.");
            update("Preparing build tools…");
            unpackTools(tools);
            Path bin = new java.io.File(getApplicationInfo().nativeLibraryDir).toPath();
            Path generation = work.resolve("generated");
            update("Analyzing and translating game code…");
            run(tools, work, log, "generate_guest.sh", 0, bin.resolve("libvita_python.so"), tools.resolve("nativ"),
                    tools.resolve("packs"), eboot, firmwareDir, generation);
            Path sources = generation.resolve("library/decrypted/" + HostedBuild.TITLE + "/recomp");
            for (String file : GUEST_FILES) Files.copy(tools.resolve(file), sources.resolve(file));
            Path module = Files.createDirectory(work.resolve("modules"));
            long sourceCount;
            try (var files = Files.list(sources)) {
                sourceCount = files.filter(file -> file.getFileName().toString().endsWith(".c")).count();
            }
            update("Compiling game code…");
            run(tools, work, log, "compile_guest.sh", sourceCount, bin.resolve("libvita_zig.so"), tools.resolve("kit"), sources,
                    bin.resolve("libmain.so"), module);
            for (String image : HostedBuild.IMAGES) Files.copy(sources.resolve(image), module.resolve(image));
            if (!HostedBuild.complete(module)) throw new IOException("The compiler returned an incomplete build.");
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
        } finally {
            HostedBuild.remove(work);
        }
    }

    private void run(Path tools, Path work, Path log, String script, long sourceCount, Path... arguments)
            throws IOException, InterruptedException {
        var words = new java.util.ArrayList<String>();
        words.add("/system/bin/sh");
        words.add(tools.resolve(script).toString());
        for (Path argument : arguments) words.add(argument.toString());
        ProcessBuilder command = new ProcessBuilder(words).directory(work.toFile()).redirectErrorStream(true);
        command.environment().put("PYTHONHOME", tools.resolve("python").toString());
        command.environment().put("PYTHONPATH", tools.resolve("bindings").toString());
        command.environment().put("LD_LIBRARY_PATH", tools.resolve("python/lib").toString());
        command.environment().put("ZIG_LIB_DIR", tools.resolve("zig-lib").toString());
        command.environment().put("ZIG_GLOBAL_CACHE_DIR", work.resolve("zig-cache").toString());
        command.environment().put("ZIG_LOCAL_CACHE_DIR", work.resolve("zig-local").toString());
        command.environment().put("TMPDIR", work.toString());
        Process process = command.start();
        String last = "";
        int compiled = 0;
        try (var input = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
                var output = Files.newBufferedWriter(log, StandardCharsets.UTF_8,
                        java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND)) {
            for (String line; (line = input.readLine()) != null; ) {
                output.write(line);
                output.newLine();
                output.flush();
                if (!line.isBlank()) last = line;
                if (sourceCount > 0 && line.startsWith("Compiled ")) {
                    update("Compiling game code… " + ++compiled + " / " + sourceCount);
                }
            }
        } finally {
            if (Thread.currentThread().isInterrupted()) process.destroy();
        }
        if (process.waitFor() != 0) {
            throw new IOException(last.isEmpty() ? "The build tool stopped." : last);
        }
    }

    private void importFirmware(Uri source, Path folder) throws Exception {
        try (var zip = new ZipInputStream(open(source))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                String name = entry.getName();
                if (entry.isDirectory() || !FIRMWARE.containsKey(name)) {
                    throw new IOException("The firmware ZIP must contain the four supported ELF files at its root.");
                }
                byte[] bytes = zip.readNBytes(2 * 1024 * 1024 + 1);
                String hash = String.format(java.util.Locale.ROOT, "%064x",
                        new java.math.BigInteger(1, MessageDigest.getInstance("SHA-256").digest(bytes)));
                if (!FIRMWARE.get(name).equals(hash)) throw new IOException("Unsupported firmware file " + name);
                Files.write(folder.resolve(name), bytes, java.nio.file.StandardOpenOption.CREATE_NEW);
            }
        }
        for (String name : FIRMWARE.keySet()) {
            if (!Files.isRegularFile(folder.resolve(name))) throw new IOException("Missing firmware file " + name);
        }
    }

    private InputStream open(Uri uri) throws IOException {
        InputStream stream = getContentResolver().openInputStream(uri);
        if (stream == null) throw new IOException("Android could not open the selected ZIP.");
        return stream;
    }

    private void unpackTools(Path directory) throws IOException {
        try (var zip = new ZipInputStream(getAssets().open("builder.zip"))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                Path target = directory.resolve(entry.getName()).normalize();
                if (!target.startsWith(directory)) throw new IOException("Invalid build toolkit.");
                if (entry.isDirectory()) continue;
                Files.createDirectories(target.getParent());
                Files.copy(zip, target);
            }
        }
    }
}
