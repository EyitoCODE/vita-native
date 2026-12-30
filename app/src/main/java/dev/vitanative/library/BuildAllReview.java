package dev.vitanative.library;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.net.Uri;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

/** Reviews only already imported or discovered sources, then submits a single batch. */
final class BuildAllReview {
    private static final WeakHashMap<Activity, WeakReference<AlertDialog>> checks = new WeakHashMap<>();
    private record Review(List<AndroidBuildService.BatchItem> items, List<String> skipped, String blocked) {}

    static void show(Activity activity, List<LibraryFiles.Entry> entries, Set<String> pending, Runnable openQueue) {
        if (activity.isDestroyed() || activity.isFinishing()) return;
        var prior = checks.get(activity);
        var previous = prior == null ? null : prior.get();
        if (previous != null && previous.isShowing()) return;
        var checking = new ReviewSheet.Builder(activity).setTitle("Build All")
                .setMessage("Checking eligible games.\n\nReviewing your game files and saved firmware. Nothing is queued until you confirm.")
                .setNegativeButton(android.R.string.cancel, null).create();
        var reference = new WeakReference<AlertDialog>(checking);
        checks.put(activity, reference);
        var worker = new Thread(() -> {
            Context context = activity.getApplicationContext();
            Review review;
            try {
                review = inspect(context, entries, pending);
            } catch (RuntimeException unavailable) {
                review = new Review(List.of(), List.of(), "Couldn't check the library. Refresh it and try again.");
            }
            Review result = review;
            activity.runOnUiThread(() -> {
                if (checks.get(activity) != reference || !checking.isShowing()
                        || activity.isDestroyed() || activity.isFinishing()) return;
                checking.dismiss();
                showResult(activity, result, openQueue);
            });
        }, "vita-build-all-review");
        checking.setOnDismissListener(d -> {
            checks.remove(activity, reference);
            worker.interrupt();
        });
        checking.show();
        worker.start();
    }

    private static Review inspect(Context context, List<LibraryFiles.Entry> entries, Set<String> pending) {
        var items = new ArrayList<AndroidBuildService.BatchItem>();
        var skipped = new ArrayList<String>();
        var seen = new java.util.HashSet<String>(pending);
        var files = new LibraryFiles(context);
        long freeBytes = context.getFilesDir().getUsableSpace();
        boolean licenseSupport = AndroidBuildService.supportsGameLicense(context);
        boolean firmwareChecked = false;
        String blocked = "";
        for (LibraryFiles.Entry entry : entries) {
            if (Thread.currentThread().isInterrupted()) break;
            Game game = entry.game();
            if (!HostedBuild.validTitle(game.titleId()) || !seen.add(game.titleId())) continue;
            var build = new HostedBuild(context, game.titleId(), game.name(), game.version());
            if (build.ready() || context.getPackageManager().getLaunchIntentForPackage(game.nativePackage()) != null)
                continue;
            boolean hasData = build.hasData();
            Uri source = hasData ? null : entry.source();
            if (!hasData && source == null && !entry.localSource() && !build.hasImportStamp()) continue;
            if (!firmwareChecked) {
                var firmware = new FirmwareStore(context);
                var blocker = sharedBlocker(firmware.ready(), freeBytes, firmware::read);
                if (blocker != BuildPreflight.Blocker.NONE) {
                    blocked = blocker.hint;
                    break;
                }
                firmwareChecked = true;
            }
            if (Thread.currentThread().isInterrupted()) break;
            try {
                var destination = AndroidBuildActivity.inspectDestination(context, build, hasData);
                var blocker = BuildPreflight.first(build.canBuild(), hasData || source != null
                        ? BuildPreflight.Input.READY : BuildPreflight.Input.MISSING,
                        BuildPreflight.Firmware.READY, destination, freeBytes);
                if (destination == BuildPreflight.Destination.RECONNECT)
                    blocker = BuildPreflight.Blocker.RECONNECT;
                if (blocker != BuildPreflight.Blocker.NONE) {
                    skipped.add(game.name() + ": " + blocker.hint);
                    continue;
                }
                if (!hasData) {
                    if (files.buildFolder(source)) files.checkBuildFolder(source, build.titleId, licenseSupport);
                    else files.checkBuildFile(source, build.titleId, licenseSupport, build.experimental());
                }
                items.add(new AndroidBuildService.BatchItem(game, source));
            } catch (IOException | RuntimeException unavailable) {
                skipped.add(game.name() + ": Check the game files in its Build setup.");
            }
        }
        return new Review(List.copyOf(items), List.copyOf(skipped), blocked);
    }

    @FunctionalInterface
    interface PreparedArchiveCheck { void read() throws IOException; }

    static BuildPreflight.Blocker sharedBlocker(boolean saved, long freeBytes, PreparedArchiveCheck archive) {
        if (!saved) return BuildPreflight.Blocker.FIRMWARE;
        if (freeBytes < BuildPreflight.REQUIRED_SPACE_BYTES) return BuildPreflight.Blocker.SPACE;
        try {
            archive.read();
            return BuildPreflight.Blocker.NONE;
        } catch (IOException | RuntimeException unavailable) {
            return BuildPreflight.Blocker.UNREADABLE_FIRMWARE;
        }
    }

    private static void showResult(Activity activity, Review review, Runnable openQueue) {
        int count = review.items().size();
        var message = new StringBuilder();
        if (!review.blocked().isEmpty()) message.append(review.blocked());
        else if (count == 0) message.append("No new builds are ready to queue.");
        else {
            message.append(count == 1 ? "Ready to queue: 1 game" : "Ready to queue: " + count + " games");
            message.append("\n\nGames build one at a time in the background. Keep your device charged and leave your game storage connected. Already-built games, updates and patches are not included.");
            for (var item : review.items().subList(0, Math.min(count, 8)))
                message.append("\n• ").append(item.game().name());
            if (count > 8) message.append("\n… and ").append(count - 8).append(" more");
        }
        if (!review.skipped().isEmpty()) {
            message.append("\n\nNeed attention (").append(review.skipped().size()).append("):");
            for (var line : review.skipped().subList(0, Math.min(review.skipped().size(), 8)))
                message.append("\n• ").append(line);
            if (review.skipped().size() > 8)
                message.append("\n… and ").append(review.skipped().size() - 8).append(" more");
        }
        var dialog = new ReviewSheet.Builder(activity).setTitle("Build All").setMessage(message);
        if (count == 0) dialog.setNegativeButton("Close", null)
                .setPositiveButton("Open Build Queue", (d, w) -> openQueue.run());
        else dialog.setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Queue builds", (d, w) -> {
                    if (!AndroidBuildService.submitBatch(activity, review.items())) {
                        new ReviewSheet.Builder(activity).setTitle("Could not add builds")
                                .setMessage("Open Build Queue to check whether a batch is already being added.")
                                .setPositiveButton("Open Build Queue", (e, v) -> openQueue.run())
                                .setNegativeButton("Close", null).show();
                    } else openQueue.run();
                });
        dialog.show();
    }
}
