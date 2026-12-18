package dev.vitanative.library;

import android.content.Context;
import android.os.SystemClock;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Records each hosted activity under its own title ID, independently of Android usage access. */
public final class HostedPlaytime {
    private static final long WINDOW = TimeUnit.DAYS.toMillis(7);
    private final Path file;
    private final String titleId;
    private final boolean migrateLegacy;
    private final android.content.SharedPreferences history;
    private long started = -1;

    public HostedPlaytime(Context context, String titleId) {
        if (!titleId.matches("PCS[A-I][0-9]{5}")) throw new IllegalArgumentException("Invalid title ID");
        file = path(context, titleId);
        this.titleId = titleId;
        UserProfiles profiles = new UserProfiles(context);
        String launchProfile = context instanceof android.app.Activity activity
                ? activity.getIntent().getStringExtra("vita_profile") : null;
        UserProfiles.Profile owner = launchProfile == null ? profiles.active() : profiles.all().stream()
                .filter(profile -> profile.id().equals(launchProfile)).findFirst().orElse(null);
        history = owner == null ? null : profiles.settings(owner);
        migrateLegacy = owner != null && "default".equals(owner.id()) && profiles.all().size() == 1;
    }

    public void resume() {
        if (started < 0) started = SystemClock.elapsedRealtime();
    }

    public void pause() {
        if (started < 0) return;
        long end = System.currentTimeMillis();
        long elapsed = SystemClock.elapsedRealtime() - started;
        started = -1;
        if (elapsed <= 0) return;
        if (history != null) {
            String timeKey = "library_playtime." + titleId;
            long previous = history.getLong(timeKey, -1);
            // Seed only a single-profile installation from its old, unscoped 7-day history.
            if (previous < 0) previous = migrateLegacy ? recent(file, end) : 0;
            history.edit().putLong(timeKey, previous + elapsed)
                    .putLong("library_played." + titleId, end).apply();
        }
        try {
            List<String> sessions = new ArrayList<>(readWindow(file, end));
            sessions.add(end + " " + elapsed);
            Files.createDirectories(file.getParent());
            Path stage = Files.createTempFile(file.getParent(), ".playtime-", ".tmp");
            try {
                Files.write(stage, sessions, StandardCharsets.UTF_8);
                Files.move(stage, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(stage);
            }
        } catch (IOException error) {
            android.util.Log.w("VitaNativePlaytime", "Could not record hosted playtime", error);
        }
    }

    static long recent(Context context, String titleId) {
        return recent(path(context, titleId), System.currentTimeMillis());
    }

    private static long recent(Path file, long now) {
        long total = 0;
        try {
            for (String line : readWindow(file, now)) {
                int split = line.indexOf(' ');
                long end = Long.parseLong(line.substring(0, split));
                long duration = Long.parseLong(line.substring(split + 1));
                total += Math.min(duration, end - now + WINDOW);
            }
        } catch (IOException ignored) {
            // A title that has never been run has no recorded time.
        }
        return total;
    }

    static long lastRecorded(Context context, String titleId) {
        long last = 0;
        try {
            for (String line : readWindow(path(context, titleId), System.currentTimeMillis()))
                last = Math.max(last, Long.parseLong(line.substring(0, line.indexOf(' '))));
        } catch (IOException ignored) {
            // Older releases only retain the seven-day session log.
        }
        return last;
    }

    private static List<String> readWindow(Path file, long now) throws IOException {
        if (!Files.isRegularFile(file)) return List.of();
        List<String> result = new ArrayList<>();
        try (var input = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            for (String line; (line = input.readLine()) != null; ) {
                String[] fields = line.split(" ", -1);
                if (fields.length != 2) continue;
                try {
                    long end = Long.parseLong(fields[0]);
                    long duration = Long.parseLong(fields[1]);
                    if (end > now - WINDOW && end <= now && duration > 0) result.add(line);
                } catch (NumberFormatException ignored) {
                    // Skip incomplete or invalid records.
                }
            }
        }
        return result;
    }

    private static Path path(Context context, String titleId) {
        return context.getFilesDir().toPath().resolve("games").resolve(titleId).resolve("playtime.txt");
    }
}
