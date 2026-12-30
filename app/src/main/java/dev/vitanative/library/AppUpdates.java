package dev.vitanative.library;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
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

/** Throttled foreground checks and user-confirmed installation of public GitHub releases. */
final class AppUpdates {
    private static final String PRODUCTION = "dev.vitanative.library";
    private static final URI FEED = URI.create("https://api.github.com/repos/EyitoCODE/vita-native/releases?per_page=20");
    private static final Set<String> ASSET_HOSTS = Set.of(
            "github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com");
    private static final int MAX_FEED_BYTES = 2 * 1024 * 1024;
    private static final String LAST_ATTEMPT = "last_check";
    private static final String LAST_SUCCESS = "last_successful_check";
    private static final String DISMISSED = "dismissed_release_version";
    private static final String CHECKED_INSTALL = "checked_install_version";
    private static final String CACHED_VERSION = "available_release_version", CACHED_NOTES = "available_release_notes",
            CACHED_DIGEST = "available_release_digest", CACHED_SIZE = "available_release_size";
    // Only the UI thread touches this process-wide check state. A rotated or
    // backgrounded activity cannot launch a second check or lose its result.
    private static AppUpdates foregroundOwner;
    private static boolean checking;
    private static int checkMessage;
    private static UpdateRelease availableRelease;
    private static String attemptedThisSession;
    private static final Object CACHE_LOCK = new Object();
    private static final AtomicBoolean DOWNLOADING = new AtomicBoolean();
    private final Activity activity;
    private final SharedPreferences preferences;
    private final Runnable redraw;
    private final Runnable checkChanged;
    private boolean foreground;
    private boolean manualReview;
    private AlertDialog releaseDialog;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable opportunity = this::automaticOpportunity;
    private boolean verifyingInstall;

    AppUpdates(Activity activity, Runnable redraw, Runnable checkChanged) {
        this.activity = activity;
        this.redraw = redraw;
        this.checkChanged = checkChanged;
        preferences = activity.getSharedPreferences("release_updates", Activity.MODE_PRIVATE);
        PackageInfo current = installed();
        String install = UpdateCheckSchedule.installationKey(current.versionName, current.getLongVersionCode());
        if (!install.equals(preferences.getString(CHECKED_INSTALL,null))) {
            // An upgrade is a new foreground-check opportunity. Keep Later and
            // a still-valid cached release, but never inherit the old app cadence.
            preferences.edit().putString(CHECKED_INSTALL,install).remove(LAST_ATTEMPT).remove(LAST_SUCCESS).apply();
            if (!checking) availableRelease=null;
        }
        if (!checking && availableRelease==null) {
            availableRelease=UpdateRelease.cached(preferences.getString(CACHED_VERSION,null),
                    preferences.getString(CACHED_NOTES,null),preferences.getString(CACHED_DIGEST,null),
                    preferences.getLong(CACHED_SIZE,0),current.versionName);
        }
        synchronized (CACHE_LOCK) {
            if (preferences.getLong("download_version_code", Long.MAX_VALUE) <= current.getLongVersionCode()) {
                File downloaded = downloadedFile();
                if (downloaded != null) downloaded.delete();
                preferences.edit().remove("download_file").remove("download_version_code").apply();
            }
        }
    }

    boolean supported() { return PRODUCTION.equals(activity.getPackageName()); }
    void onResume() {
        if (foregroundOwner!=null && foregroundOwner!=this) foregroundOwner.dismissRelease();
        foreground=true; foregroundOwner=this; scheduleOpportunity();
    }
    void onPause() {
        foreground=false; manualReview=false; ui.removeCallbacks(opportunity);
        if(foregroundOwner==this)foregroundOwner=null;
        dismissRelease();
    }
    void checkNow() { if (canShow() && supported()) { manualReview=true; check(); } }
    void scheduleOpportunity() {
        if(!canShow()||!supported())return;
        ui.removeCallbacks(opportunity);
        ui.postDelayed(opportunity,LibraryRefreshPolicy.IDLE_MS);
    }
    private void automaticOpportunity() {
        if(!canShow()||!supported()||checking||releaseDialog!=null||verifyingInstall||DOWNLOADING.get()
                ||!(activity instanceof LibraryActivity library)||!library.automaticUpdateReady())return;
        long now=System.currentTimeMillis();
        long attempt=preferences.getLong(LAST_ATTEMPT,0), success=preferences.getLong(LAST_SUCCESS,0);
        if(UpdateCheckSchedule.due(now,attempt,success)) {check();return;}
        if(success>=attempt&&success>0&&availableRelease!=null&&UpdateVersion.shouldPrompt(installed().versionName,
                preferences.getString(DISMISSED,null),attemptedThisSession,availableRelease.version())) showRelease(availableRelease,true);
    }
    private void dismissRelease(){if(releaseDialog!=null){AlertDialog old=releaseDialog;releaseDialog=null;old.dismiss();}}

    String checkStatus() {
        if(checking)return activity.getString(R.string.update_checking);
        if (checkMessage == R.string.online_connection_required || checkMessage == R.string.update_check_failed)
            return activity.getString(checkMessage);
        if (availableRelease != null) return "Update available: " + availableRelease.version();
        return checkMessage == 0 ? "No update check yet this session." : activity.getString(checkMessage);
    }

    boolean hasAvailableRelease() { return availableRelease != null; }

    void reviewAvailableRelease() {
        if (availableRelease != null && canShow()) showRelease(availableRelease,false);
    }

    private void check() {
        if (!supported() || checking) return;
        long started = System.currentTimeMillis();
        var attempt = preferences.edit().putLong(LAST_ATTEMPT, started);
        if (preferences.getLong(LAST_SUCCESS, 0) >= started) attempt.remove(LAST_SUCCESS);
        attempt.apply();
        if (OnlineRequests.disconnected(activity)) {
            manualReview=false;
            checkMessage = R.string.online_connection_required;
            checkChanged.run();
            return;
        }
        checking = true;
        checkMessage = R.string.update_checking;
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
                boolean current = preferences.getLong(LAST_ATTEMPT, 0) == started;
                if (!unavailable && current) {
                    long completed = System.currentTimeMillis();
                    var success = preferences.edit().putLong(LAST_SUCCESS, completed);
                    if (completed < started) success.putLong(LAST_ATTEMPT, completed);
                    if(result==null)success.remove(CACHED_VERSION).remove(CACHED_NOTES).remove(CACHED_DIGEST).remove(CACHED_SIZE);
                    else success.putString(CACHED_VERSION,result.version()).putString(CACHED_NOTES,result.notes())
                            .putString(CACHED_DIGEST,result.sha256()).putLong(CACHED_SIZE,result.size());
                    success.apply();
                    availableRelease=result;
                }
                if(current)checkMessage=unavailable?OnlineRequests.failure(activity,R.string.update_check_failed):R.string.update_current;
                AppUpdates owner=foregroundOwner;
                if(owner==null||!owner.canShow())return;
                owner.checkChanged.run();
                boolean manual=owner.manualReview;owner.manualReview=false;
                if(current&&!unavailable&&result!=null&&manual&&owner.activity instanceof LibraryActivity library
                        &&library.reviewingUpdates())owner.showRelease(result,false);
                else owner.scheduleOpportunity();
            });
        }, "vita-update-check").start();
    }

    private void acknowledge(UpdateRelease release) {
        String old=preferences.getString(DISMISSED,null), next=UpdateVersion.acknowledge(old,release.version());
        if(!java.util.Objects.equals(old,next)&&!preferences.edit().putString(DISMISSED,next).commit())
            toast(R.string.update_dismiss_save_failed);
    }
    private void showRelease(UpdateRelease release,boolean automatic) {
        if(!canShow()||!activity.hasWindowFocus()||releaseDialog!=null||DOWNLOADING.get()||verifyingInstall
                ||!UpdateVersion.shouldPrompt(installed().versionName,automatic?preferences.getString(DISMISSED,null):null,
                        automatic?attemptedThisSession:null,release.version()))return;
        String versions=activity.getString(R.string.update_comparison,installed().versionName,release.version());
        String notes=release.notes().isEmpty()?activity.getString(R.string.update_no_notes):release.notes();
        var builder=new ReviewSheet.Builder(activity).setTitle(R.string.update_available)
                .setView(AboutPresentationUi.release(activity,versions,activity.getString(R.string.update_changelog),notes))
                .setNegativeButton(R.string.update_later,(dialog,which)->acknowledge(release))
                .setPositiveButton(R.string.update_now,(dialog,which)->{attemptedThisSession=UpdateVersion.acknowledge(attemptedThisSession,release.version());download(release);})
                .setOnCancelListener(dialog->acknowledge(release));
        if(!automatic)builder.setNeutralButton("GitHub release",(dialog,which)->launch(new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://github.com/EyitoCODE/vita-native/releases/tag/v"+release.version()))));
        AlertDialog shown=builder.create();releaseDialog=shown;
        shown.setOnDismissListener(dialog->{if(releaseDialog==shown)releaseDialog=null;});
        try{shown.show();}catch(android.view.WindowManager.BadTokenException unavailable){if(releaseDialog==shown)releaseDialog=null;}
    }

    private void download(UpdateRelease release) {
        if (!canShow()) return;
        if (OnlineRequests.disconnected(activity)) {
            toast(R.string.online_connection_required);
            return;
        }
        if (!DOWNLOADING.compareAndSet(false, true)) {
            toast(R.string.update_downloading);
            return;
        }
        AtomicBoolean cancelled = new AtomicBoolean();
        var progressView = new AboutPresentationUi.DownloadProgress(activity,activity.getString(R.string.update_download_wait));
        AlertDialog progress = new ReviewSheet.Builder(activity).setTitle(R.string.update_downloading)
                .setView(progressView.view)
                .setNegativeButton(R.string.cancel, (dialog, which) -> cancelled.set(true))
                .setOnCancelListener(dialog -> cancelled.set(true)).show();
        progress.setCanceledOnTouchOutside(false);
        new Thread(() -> {
            boolean success = false;
            try {
                verifyAndCache(release, cancelled, percent -> activity.runOnUiThread(() -> {
                    if (canShow() && progress.isShowing() && !cancelled.get()) {
                        progressView.update(percent, percent < 100 ? "Downloading update: " + percent + "%"
                                : "Download complete. Verifying checksum and APK signature...");
                    }
                }));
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
                else toast(OnlineRequests.failure(activity, R.string.update_download_failed));
            });
        }, "vita-update-download").start();
    }

    private void verifyAndCache(UpdateRelease release, AtomicBoolean cancelled, java.util.function.IntConsumer progress) throws Exception {
        File directory = UpdateApkProvider.directory(activity);
        Files.createDirectories(directory.toPath());
        File temporary = File.createTempFile("pending-", ".apk", directory);
        try {
            HttpsURLConnection connection = openAsset(release.download());
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            long bytes = 0;
            int lastPercent = -1;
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
                    int percent = (int)(bytes * 100 / release.size());
                    if (percent != lastPercent) { lastPercent = percent; progress.accept(percent); }
                }
            } finally {
                connection.disconnect();
            }
            if (cancelled.get() || bytes != release.size()
                    || !release.sha256().equals(String.format(java.util.Locale.ROOT, "%064x",
                            new java.math.BigInteger(1, hash.digest())))) throw new IOException("Update checksum mismatch");
            if (!release.sha256().equals(fileDigest(temporary, cancelled)))
                throw new IOException("Cached update read-back mismatch");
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
                || (version != null && !version.equals(candidate.versionName))
                || candidate.getLongVersionCode() <= current.getLongVersionCode()
                || candidate.signingInfo == null || current.signingInfo == null
                || current.signingInfo.getApkContentsSigners() == null
                || current.signingInfo.getApkContentsSigners().length == 0
                || candidate.signingInfo.getApkContentsSigners() == null
                || !java.util.Set.copyOf(Arrays.asList(current.signingInfo.getApkContentsSigners())).equals(
                        java.util.Set.copyOf(Arrays.asList(candidate.signingInfo.getApkContentsSigners())))) {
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

    private static String fileDigest(File file, AtomicBoolean cancelled) throws Exception {
        if (!Files.isRegularFile(file.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)
                || Files.size(file.toPath()) > UpdateRelease.MAX_APK_BYTES) throw new IOException("Invalid cached APK");
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (var input = Files.newInputStream(file.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            byte[] buffer = new byte[64 * 1024];
            long total = 0;
            for (int count; (count = input.read(buffer)) != -1;) {
                total += count;
                if (cancelled.get() || total > UpdateRelease.MAX_APK_BYTES) throw new IOException("Verification stopped");
                digest.update(buffer, 0, count);
            }
        }
        return String.format(java.util.Locale.ROOT, "%064x", new java.math.BigInteger(1, digest.digest()));
    }

    void installDownload() {
        if (!supported() || !canShow() || verifyingInstall || DOWNLOADING.get()) return;
        File download = readyDownload();
        if (download == null) return;
        verifyingInstall = true;
        long expectedCode = preferences.getLong("download_version_code", 0);
        AtomicBoolean cancelled = new AtomicBoolean();
        AlertDialog verification = new ReviewSheet.Builder(activity).setTitle("Verify downloaded update")
                .setView(AboutPresentationUi.notice(activity,"Rechecking cached APK","Checking the cached APK again before installation."))
                .setNegativeButton(R.string.cancel, (dialog, which) -> cancelled.set(true))
                .setOnCancelListener(dialog -> cancelled.set(true)).show();
        verification.setCanceledOnTouchOutside(false);
        new Thread(() -> {
            PackageInfo candidate = null;
            try {
                synchronized (CACHE_LOCK) {
                    if (!download.equals(readyDownload()) || cancelled.get()
                            || !download.getName().equals(fileDigest(download, cancelled) + ".apk"))
                        throw new IOException("Cached update changed");
                    candidate = verifiedPackage(download, null);
                    if (candidate.getLongVersionCode() != expectedCode || cancelled.get()) candidate = null;
                }
            } catch (Exception invalid) { candidate = null; }
            PackageInfo verified = candidate;
            activity.runOnUiThread(() -> {
                verifyingInstall = false;
                if (!activity.isDestroyed()) verification.dismiss();
                if (!canShow() || cancelled.get()) return;
                if (verified == null || !download.equals(readyDownload()) || DOWNLOADING.get()) {
                    toast(R.string.update_download_failed);
                    return;
                }
                new ReviewSheet.Builder(activity).setTitle("Install verified Vita Native update?")
                        .setView(AboutPresentationUi.notice(activity,"Verified download", "Version " + verified.versionName + " (build " + expectedCode
                                + "). APK checksum and installed app signing certificates match. Android will ask you to approve installation."))
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton("Continue to installer", (dialog, which) -> {
                            if (canShow() && !DOWNLOADING.get() && download.equals(readyDownload())
                                    && expectedCode == preferences.getLong("download_version_code", 0)) launchInstaller(download);
                        }).show();
            });
        }, "vita-update-verify").start();
    }

    private void launchInstaller(File download) {
        if (!activity.getPackageManager().canRequestPackageInstalls()) {
            new ReviewSheet.Builder(activity).setTitle(R.string.update_permission_title)
                    .setView(AboutPresentationUi.notice(activity,"Android installer permission",activity.getString(R.string.update_permission_message)))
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

    private boolean canShow() { return foreground && foregroundOwner==this && !activity.isFinishing() && !activity.isDestroyed(); }
    private void toast(int string) { Toast.makeText(activity, string, Toast.LENGTH_LONG).show(); }

    private static String readFeed() throws IOException {
        HttpsURLConnection connection = connect(FEED, Set.of("api.github.com"));
        connection.setRequestProperty("Accept", "application/vnd.github+json");
        connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
        try {
            if (connection.getResponseCode() != 200) throw new IOException("Release feed unavailable");
            try (var input = connection.getInputStream(); var buffer = new ByteArrayOutputStream()) {
                byte[] chunk = new byte[8 * 1024];
                long deadline=android.os.SystemClock.elapsedRealtime()+30_000L;
                for (int count; (count = input.read(chunk)) != -1;) {
                    if (buffer.size() + count > MAX_FEED_BYTES||android.os.SystemClock.elapsedRealtime()>deadline)
                        throw new IOException("Release feed limit reached");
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
