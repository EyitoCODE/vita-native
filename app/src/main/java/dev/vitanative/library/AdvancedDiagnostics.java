package dev.vitanative.library;

import android.app.Activity;
import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.os.storage.StorageManager;
import android.provider.DocumentsContract;
import android.text.format.Formatter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/** Read-only, local diagnostics. Export uses fixed labels and bounded metadata,
 * never source URI, profile name, file path, driver ZIP label or device ID. */
final class AdvancedDiagnostics {
    private AdvancedDiagnostics() {}

    private static String present(boolean state) { return state ? "present" : "not found"; }

    private static boolean asset(Context c, String name) {
        try (var input = c.getAssets().open(name)) { return input.read() != -1; }
        catch (IOException | RuntimeException absent) { return false; }
    }

    private static boolean nativeFile(Context c, String name) {
        var dir = java.nio.file.Paths.get(c.getApplicationInfo().nativeLibraryDir);
        return Files.isRegularFile(dir.resolve(name), LinkOption.NOFOLLOW_LINKS);
    }

    static String runtime(Context c) {
        boolean prepared = PreparedBuildRequest.preparedOnly(c);
        return "Runtime and compiler (packaged capabilities, not an execution test)"
                + "\nBuild mode: " + (prepared ? "Prepared ELF only" : "Classic / compatible prepared inputs")
                + "\nHosted ARM64 runtime: " + present(nativeFile(c, "libmain.so"))
                + "\nSDL3: " + present(nativeFile(c, "libSDL3.so"))
                + "\nCustom Vulkan loader: " + present(nativeFile(c, "libnativ_vulkan.so"))
                + "\nClassic toolkit: " + present(asset(c, "builder.zip"))
                + "\nPrepared toolkit: " + present(PreparedBuildRequest.available(c))
                + "\nPrepared compatibility marker: " + present(PreparedBuildRequest.launchCompatibility(c) != null)
                + "\nBuild service activity: " + present(HostedBuild.builderAvailable(c))
                + "\nPython executable: " + present(nativeFile(c, "libvita_python.so"))
                + "\nZig executable: " + present(nativeFile(c, "libvita_zig.so"))
                + "\nRaw firmware PUP extractor marker: " + (AndroidBuildService.supportsPup(c) ? "reported" : "not reported")
                + "\nThe presence of payloads or markers does not establish their integrity or successful execution.";
    }

    static String full(Activity c, HostedBuild build, String selectedDriver, String readiness,
                       LibraryFolderHealth.Counts counts, boolean catalogLoaded, boolean catalogFailed) {
        var drivers = new GpuDrivers(c);
        var custom = selectedDriver == null || selectedDriver.isEmpty() ? null : drivers.lookup(selectedDriver);
        String driver = selectedDriver == null || selectedDriver.isEmpty() ? "System"
                : custom == null ? "Custom; package no longer in local driver library"
                : "Custom; family " + custom.family().name()
                    + "; " + (drivers.mismatch(custom) ? "family mismatch" : "family not rejected")
                    + "; revision " + (DriverLaunchRecovery.validRevision(custom.revision()) ? "recorded" : "unverified");
        return DeviceReport.version(c) + "\n" + DeviceReport.describe(c)
                + "\n\nSelected launch driver at request: " + driver
                + "\nStored driver selection only; the renderer query describes the Android system EGL driver, not a loaded custom Vulkan driver."
                + "\n\n" + runtime(c) + "\n\n" + storage(c, counts, catalogLoaded, catalogFailed, build.titleId)
                + "\n\n" + compatibility(c, build, readiness)
                + "\n\nFirmware: " + (new FirmwareStore(c).ready() ? "archive present; use Verify firmware" : "not installed")
                + "\nAll observations are local. This report does not launch a game or run a compiler.";
    }

    static String compatibility(Context c, HostedBuild build, String readiness) {
        String state;
        try {
            if (AndroidBuildService.building(build.titleId) || AndroidBuildService.queued(build.titleId))
                state = "Build pending; recheck after completion";
            else if (GameDataStorage.unavailable(build)) state = "Required game storage disconnected";
            else if (build.missingCompiledFilesInPreparedOnly()) state = "Compiled files missing for prepared-only package";
            else if (build.ready()) state = "Hosted launch-file checks passed";
            else if (build.hasRecordedPreparedBuild()) state = "Recorded prepared build needs review";
            else state = "No verified hosted build";
        } catch (RuntimeException unavailable) { state = "Could not inspect hosted readiness"; }
        String revision = PreparedPlay.validVersion(build.gameVersion) ? build.gameVersion : "unknown";
        return "Selected game: " + build.titleId + " (" + revision + ")"
                + "\nLibrary status at request: " + readiness
                + "\nHosted compatibility: " + state
                + "\nA ready standalone build may be separate. Readiness never implies gameplay compatibility.";
    }

    /** Comparing URI grants is local; do not query arbitrary document providers
     * (which may themselves be network-backed). Report inherited/unknown grants honestly. */
    private static boolean exactGrant(Context c, Uri uri, boolean write) {
        if (uri == null) return false;
        for (var permission : c.getContentResolver().getPersistedUriPermissions()) {
            if (!permission.isReadPermission() || (write && !permission.isWritePermission())) continue;
            Uri granted = permission.getUri();
            try {
                if (uri.equals(granted) || LibraryFiles.treeDocument(uri).equals(LibraryFiles.treeDocument(granted))) return true;
                // Android external storage document IDs have a volume:path hierarchy.
                // Other providers may use opaque IDs; do not infer their grants.
                if ("com.android.externalstorage.documents".equals(uri.getAuthority())
                        && uri.getAuthority().equals(granted.getAuthority())) {
                    String child = DocumentsContract.getDocumentId(LibraryFiles.treeDocument(uri));
                    String parent = DocumentsContract.getDocumentId(LibraryFiles.treeDocument(granted));
                    if (child.equals(parent) || child.startsWith(parent.endsWith(":") ? parent : parent + "/")) return true;
                }
            } catch (RuntimeException invalid) { /* A provider may use opaque document IDs. */ }
        }
        return false;
    }

    static String storage(Context c, LibraryFolderHealth.Counts counts, boolean loaded, boolean failed, String title) {
        StringBuilder report = new StringBuilder("Storage diagnostics (read-only)")
                .append("\nApp-private free space: ").append(Formatter.formatFileSize(c, c.getFilesDir().getUsableSpace()))
                .append(" / ").append(Formatter.formatFileSize(c, c.getFilesDir().getTotalSpace()))
                .append("\nDirect shared-file access: ").append(Environment.isExternalStorageManager() ? "allowed" : "not allowed");
        int mounted = 0, removable = 0, unavailable = 0;
        var manager = c.getSystemService(StorageManager.class);
        if (manager != null) for (var volume : manager.getStorageVolumes()) {
            if (Environment.MEDIA_MOUNTED.equals(volume.getState()) || Environment.MEDIA_MOUNTED_READ_ONLY.equals(volume.getState())) {
                mounted++;
                if (volume.isRemovable()) removable++;
            } else unavailable++;
        }
        report.append("\nMounted device volumes: ").append(mounted).append(" (").append(removable)
                .append(" removable); not mounted: ").append(unavailable);
        var files = new LibraryFiles(c);
        int links = 0, reads = 0;
        for (var folder : files.folders()) {
            links++;
            if (exactGrant(c, folder.uri(), false)) reads++;
        }
        report.append("\nLibrary folder links: ").append(links)
                .append("; locally recognizable read grants: ").append(reads)
                .append("\nOther providers may use inherited grants; unrecognized does not prove access denied.")
                .append("\nLast catalog scan: ").append(failed ? "failed" : !loaded ? "not yet completed"
                        : counts.unavailable() + " unavailable, " + counts.pending() + " pending");
        var source = files.vita3kSource();
        report.append("\nVita3K source: ").append(source == null ? "not linked" :
                (exactGrant(c, source.root(), false) ? "linked; read grant recognized" : "linked; read grant not recognized"));
        var storage = new VitaNativeStorage(c);
        Uri destination = storage.location();
        report.append("\nManaged backup destination: ").append(destination == null ? "not selected"
                : exactGrant(c, destination, true) ? "selected; read/write grant recognized"
                : "selected; local read/write grant not recognized")
                .append("\nPrevious storage sync error: ").append(storage.hasSyncError() ? "recorded" : "none recorded")
                .append("\nInterrupted storage migration: ").append(storage.interrupted() ? "recorded" : "none recorded");
        if (HostedBuild.validTitle(title)) {
            report.append("\nGame storage selection: ").append(storage.hasOverride(title) ? "per-game override" : "global default");
            try {
                Path direct = storage.gameRoot(title);
                report.append("\nDirect game-data folder: ").append(direct == null ? "internal / archive-only"
                        : "device path resolved");
            } catch (IOException | RuntimeException disconnected) {
                report.append("\nDirect game-data folder: unavailable; reconnect the selected device");
            }
        }
        return report.append("\nNo storage locations, URI values, drive IDs or file names are included. No repair or move was attempted.").toString();
    }

    static String privacy() {
        return "Vita Native does not include app usage analytics or automatic crash uploads.\n\n"
                + "Local data: profiles, settings, playtime, saves, trophies, optional performance logs and redacted crash reports stay on this device unless you choose to export, share or sync to your selected storage folder.\n\n"
                + "Online features: automatic foreground release checks fetch public GitHub release metadata without sending your library data. Release, driver and patch downloads, public compatibility reports, community links and guest online gameplay use network access where requested or enabled. Public report searches are local. These are distinct from diagnostics.\n\n"
                + "Report sharing: Copy places exactly the preview on the Android clipboard. Export writes the preview to a destination you choose, which may be cloud-backed. Nothing is sent to a crash-reporting service. Review title IDs, device details and timestamps before sharing.";
    }
}
