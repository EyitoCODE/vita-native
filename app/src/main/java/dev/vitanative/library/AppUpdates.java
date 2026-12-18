package dev.vitanative.library;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.Settings;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.net.ssl.HttpsURLConnection;

/** Optional foreground checks and user-confirmed installation of public GitHub releases. */
final class AppUpdates {
    private static final String PRODUCTION = "dev.vitanative.library";
    private static final URI FEED = URI.create("https://api.github.com/repos/EyitoCODE/vita-native/releases?per_page=20");
    private static final Set<String> ASSET_HOSTS = Set.of(
            "github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com");
    private static final int MAX_FEED_BYTES = 2 * 1024 * 1024;
    private static final String LAST_ATTEMPT = "last_check";
    private static final String LAST_SUCCESS = "last_successful_check";
    private static final Object CACHE_LOCK = new Object();
    private static final AtomicBoolean DOWNLOADING = new AtomicBoolean();
    private final Activity activity;
    private final SharedPreferences preferences;
    private final Runnable redraw;
    private final Runnable checkChanged;
    private boolean checking;
    private boolean manualCheck;
    private int checkMessage;
    private UpdateRelease availableRelease;
    private boolean foreground;
    private int preferenceGeneration;

    AppUpdates(Activity activity, Runnable redraw, Runnable checkChanged) {
        this.activity = activity;
        this.redraw = redraw;
        this.checkChanged = checkChanged;
        preferences = activity.getSharedPreferences("release_updates", Activity.MODE_PRIVATE);
        synchronized (CACHE_LOCK) {
            if (preferences.getLong("download_version_code", Long.MAX_VALUE) <= installed().getLongVersionCode()) {
                File downloaded = downloadedFile();
                if (downloaded != null) downloaded.delete();
                preferences.edit().remove("download_file").remove("download_version_code").apply();
            }
        }
    }

    boolean supported() { return PRODUCTION.equals(activity.getPackageName()); }
    boolean automatic() { return preferences.getBoolean("automatic", false); }

    void setAutomatic(boolean enabled) {
        preferenceGeneration++;
        preferences.edit().putBoolean("automatic", enabled).apply();
    }

    void onResume() {
        foreground = true;
        if (!supported() || !automatic()) return;
        if (UpdateCheckSchedule.due(System.currentTimeMillis(), preferences.getLong(LAST_ATTEMPT, 0),
                preferences.getLong(LAST_SUCCESS, 0))) check(false);
    }

    void onPause() { foreground = false; }
    void checkNow() { check(true); }

    String checkStatus() {
        if (availableRelease != null) return "Update available: " + availableRelease.version();
        return checkMessage == 0 ? "No update check yet this session." : activity.getString(checkMessage);
    }

    boolean hasAvailableRelease() { return availableRelease != null; }

    void reviewAvailableRelease() {
        if (availableRelease != null && canShow()) showRelease(availableRelease);
    }

    private void check(boolean manual) {
        if (!supported()) return;
        if (checking) {
            manualCheck |= manual;
            return;
        }
        checking = true;
        manualCheck = manual;
        availableRelease = null;
        checkMessage = R.string.update_checking;
        int generation = preferenceGeneration;
        long started = System.currentTimeMillis();
        var attempt = preferences.edit().putLong(LAST_ATTEMPT, started);
        if (preferences.getLong(LAST_SUCCESS, 0) > started) attempt.remove(LAST_SUCCESS);
        attempt.apply();
        checkChanged.run();
        new Thread(() -> {
            UpdateRelease release = null;
            boolean failed = false;
            try {
                release = UpdateRelease.newest(readFeed(), installed().versionName);
            } catch (Exception error) {
                failed = true;
            }
            UpdateRelease result = release;
            boolean unavailable = failed;
            activity.runOnUiThread(() -> {
                checking = false;
                // A successful feed with no update still counts. Do not let a late
                // result reset the cadence for a newer check in another activity.
                if (!unavailable && preferences.getLong(LAST_ATTEMPT, 0) == started) {
                    long completed = System.currentTimeMillis();
                    var success = preferences.edit().putLong(LAST_SUCCESS, completed);
                    if (completed < started) success.putLong(LAST_ATTEMPT, completed);
                    success.apply();
                }
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (!manualCheck && (!automatic() || preferenceGeneration != generation)) {
                    checkMessage = 0;
                    checkChanged.run();
                    return;
                }
                availableRelease = result;
                checkMessage = unavailable ? R.string.update_check_failed : R.string.update_current;
                checkChanged.run();
                if (!manualCheck && result != null && canShow()) showRelease(result);
            });
        }, "vita-update-check").start();
    }

    private void showRelease(UpdateRelease release) {
        String versions = activity.getString(R.string.update_comparison, installed().versionName, release.version());
        String notes = release.notes().isEmpty() ? activity.getString(R.string.update_no_notes) : release.notes();
        new AlertDialog.Builder(activity).setTitle(R.string.update_available)
                .setMessage(versions + "\n\n" + notes)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.update_download, (dialog, which) -> download(release))
                .show();
    }

    private void download(UpdateRelease release) {
        if (!DOWNLOADING.compareAndSet(false, true)) {
            toast(R.string.update_downloading);
            return;
        }
        AtomicBoolean cancelled = new AtomicBoolean();
        AlertDialog progress = new AlertDialog.Builder(activity).setTitle(R.string.update_downloading)
                .setMessage(R.string.update_download_wait)
                .setNegativeButton(R.string.cancel, (dialog, which) -> cancelled.set(true))
                .setOnCancelListener(dialog -> cancelled.set(true)).show();
        progress.setCanceledOnTouchOutside(false);
        new Thread(() -> {
            boolean success = false;
            try {
                verifyAndCache(release, cancelled);
                success = true;
            } catch (Exception ignored) {
                // A failed or cancelled download never replaces the last verified APK.
            } finally {
                DOWNLOADING.set(false);
            }
            boolean ready = success;
            activity.runOnUiThread(() -> {
                if (!activity.isDestroyed()) progress.dismiss();
                if (!canShow() || cancelled.get()) return;
                redraw.run();
                if (ready) installDownload();
                else toast(R.string.update_download_failed);
            });
        }, "vita-update-download").start();
    }

    private void verifyAndCache(UpdateRelease release, AtomicBoolean cancelled) throws Exception {
        File directory = UpdateApkProvider.directory(activity);
        Files.createDirectories(directory.toPath());
        File temporary = File.createTempFile("pending-", ".apk", directory);
        try {
            HttpsURLConnection connection = openAsset(release.download());
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            long bytes = 0;
            long deadline = android.os.SystemClock.elapsedRealtime() + 15 * 60 * 1000L;
            try (var input = connection.getInputStream(); var output = Files.newOutputStream(temporary.toPath())) {
                byte[] buffer = new byte[64 * 1024];
                for (int count; (count = input.read(buffer)) != -1;) {
                    bytes += count;
                    if (cancelled.get() || bytes > release.size() || android.os.SystemClock.elapsedRealtime() > deadline) {
                        throw new IOException("Update download stopped");
                    }
                    hash.update(buffer, 0, count);
                    output.write(buffer, 0, count);
                }
            } finally {
                connection.disconnect();
            }
            if (cancelled.get() || bytes != release.size()
                    || !release.sha256().equals(String.format(java.util.Locale.ROOT, "%064x",
                            new java.math.BigInteger(1, hash.digest())))) throw new IOException("Update checksum mismatch");
            PackageInfo candidate = verifiedPackage(temporary, release.version());
            String filename = release.sha256() + ".apk";
            File verified = UpdateApkProvider.file(activity, filename);
            synchronized (CACHE_LOCK) {
                if (cancelled.get()) throw new IOException("Update download stopped");
                String previousName = preferences.getString("download_file", null);
                File previous = UpdateApkProvider.file(activity, previousName);
                boolean hadVersion = preferences.contains("download_version_code");
                long previousVersion = preferences.getLong("download_version_code", 0);
                UpdateCachePublication.publish(temporary.toPath(), verified.toPath(),
                        previous == null ? null : previous.toPath(), () -> {
                            if (preferences.edit().putString("download_file", filename)
                                    .putLong("download_version_code", candidate.getLongVersionCode()).commit()) {
                                return true;
                            }
                            // Failed commit may already have changed the in-memory preferences.
                            // Restore them, and keep both verified files if disk state is uncertain.
                            SharedPreferences.Editor restore = preferences.edit().putString("download_file", previousName);
                            if (hadVersion) restore.putLong("download_version_code", previousVersion);
                            else restore.remove("download_version_code");
                            restore.commit();
                            return false;
                        });
            }
        } finally {
            Files.deleteIfExists(temporary.toPath());
        }
    }

    private PackageInfo verifiedPackage(File file, String version) throws IOException {
        PackageManager pm = activity.getPackageManager();
        PackageInfo current = installed();
        PackageInfo candidate = pm.getPackageArchiveInfo(file.getAbsolutePath(), PackageManager.GET_SIGNING_CERTIFICATES);
        if (candidate == null || !current.packageName.equals(candidate.packageName)
                || !version.equals(candidate.versionName) || candidate.getLongVersionCode() <= current.getLongVersionCode()
                || candidate.signingInfo == null || current.signingInfo == null
                || !Arrays.equals(current.signingInfo.getApkContentsSigners(), candidate.signingInfo.getApkContentsSigners())) {
            throw new IOException("APK is not a signed upgrade for Vita Native");
        }
        return candidate;
    }

    private PackageInfo installed() {
        try {
            return activity.getPackageManager().getPackageInfo(activity.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
        } catch (PackageManager.NameNotFoundException error) {
            throw new IllegalStateException(error);
        }
    }

    boolean hasDownload() { return readyDownload() != null; }

    private File readyDownload() {
        synchronized (CACHE_LOCK) {
            File file = downloadedFile();
            return file != null && file.isFile()
                    && preferences.getLong("download_version_code", 0) > installed().getLongVersionCode()
                    ? file : null;
        }
    }

    private File downloadedFile() {
        return UpdateApkProvider.file(activity, preferences.getString("download_file", null));
    }

    void installDownload() {
        if (!supported()) return;
        File download = readyDownload();
        if (download == null) return;
        if (!activity.getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(activity).setTitle(R.string.update_permission_title)
                    .setMessage(R.string.update_permission_message)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.update_open_settings, (dialog, which) -> launch(new Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + activity.getPackageName()))))
                    .show();
            return;
        }
        Uri uri = UpdateApkProvider.uri(activity, download);
        Intent install = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, UpdateApkProvider.MIME)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        install.setClipData(ClipData.newRawUri("Vita Native update", uri));
        launch(install);
    }

    private void launch(Intent intent) {
        try {
            activity.startActivity(intent);
        } catch (android.content.ActivityNotFoundException | SecurityException error) {
            toast(R.string.update_installer_failed);
        }
    }

    private boolean canShow() { return foreground && !activity.isFinishing() && !activity.isDestroyed(); }
    private void toast(int string) { Toast.makeText(activity, string, Toast.LENGTH_LONG).show(); }

    private static String readFeed() throws IOException {
        HttpsURLConnection connection = connect(FEED, Set.of("api.github.com"));
        connection.setRequestProperty("Accept", "application/vnd.github+json");
        connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
        try {
            if (connection.getResponseCode() != 200) throw new IOException("Release feed unavailable");
            try (var input = connection.getInputStream(); var buffer = new ByteArrayOutputStream()) {
                byte[] chunk = new byte[8 * 1024];
                for (int count; (count = input.read(chunk)) != -1;) {
                    if (buffer.size() + count > MAX_FEED_BYTES) throw new IOException("Release feed too large");
                    buffer.write(chunk, 0, count);
                }
                return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            connection.disconnect();
        }
    }

    private static HttpsURLConnection openAsset(URI target) throws IOException {
        for (int i = 0; i < 5; i++) {
            HttpsURLConnection connection = connect(target, ASSET_HOSTS);
            boolean transfer = false;
            try {
                int status = connection.getResponseCode();
                if (status == 200) {
                    transfer = true;
                    return connection;
                }
                String redirect = connection.getHeaderField("Location");
                if (status < 300 || status >= 400 || redirect == null) throw new IOException("Release asset unavailable");
                target = target.resolve(redirect);
            } finally {
                if (!transfer) connection.disconnect();
            }
        }
        throw new IOException("Too many release asset redirects");
    }

    private static HttpsURLConnection connect(URI target, Set<String> hosts) throws IOException {
        if (!"https".equals(target.getScheme()) || target.getHost() == null || !hosts.contains(target.getHost())
                || target.getUserInfo() != null || (target.getPort() != -1 && target.getPort() != 443)) {
            throw new IOException("Untrusted update URL");
        }
        HttpsURLConnection connection = (HttpsURLConnection) target.toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(15_000);
        connection.setReadTimeout(15_000);
        connection.setRequestProperty("User-Agent", "VitaNative-Updater");
        return connection;
    }
}
