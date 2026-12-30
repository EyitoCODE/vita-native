package dev.vitanative.library;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.StatFs;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.provider.Settings;
import android.text.format.DateFormat;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/** Owns the storage picker and library maintenance screens, including the device-wide build schedule. */
final class LibrarySettings {
    private static final String[] TABS = {"Folders", "Builds", "Space", "Playtime", "Reset"};
    private static final int ROOT = 30, IMPORT_FILE = 31, IMPORT_FOLDER = 32, MOVE = 33, RELINK = 35;
    private static final int READ = Intent.FLAG_GRANT_READ_URI_PERMISSION;
    private static final int WRITE = Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    private static final int PANEL = BrandColors.PANEL;
    private static final int OUTLINE = BrandColors.OUTLINE;
    private static final int FG = BrandColors.TEXT;
    private static final int MUTED = BrandColors.SUBTLE;
    private static final ExecutorService STORAGE = Executors.newSingleThreadExecutor();

    private final AchievementSoundSettings achievementSound;
    private static final int TROPHY_IMPORT_FILE=4794,TROPHY_EXPORT_FILE=4795;
    private String transferTitle,transferProfile,transferSet;
    private final LibraryActivity activity;
    private final LibraryFiles files;
    private final SharedPreferences build;
    private final Runnable redraw;
    private final Runnable libraryChanged;
    private final Consumer<String> status;
    private final java.util.function.Supplier<List<Game>> games;
    private int tab;
    private LibraryFiles.Kind picking;
    private boolean primary,writableRoot;
    private Uri moving;
    private LibraryFiles.Folder relinking;
    private TextView feedback;
    private String message = "";
    private boolean busy;

    LibrarySettings(LibraryActivity activity, Bundle saved, Runnable redraw, Runnable libraryChanged, Consumer<String> status,
                    java.util.function.Supplier<List<Game>> games) {
        this.activity = activity;
        achievementSound = new AchievementSoundSettings(activity, saved);
        this.redraw = redraw;
        this.libraryChanged = libraryChanged;
        this.status = status;
        this.games = games;
        files = new LibraryFiles(activity);
        build = activity.getSharedPreferences("build_preferences", Activity.MODE_PRIVATE);
        if (saved != null) {
            tab = saved.getInt("library_tab");
            transferTitle=saved.getString("trophy_transfer_title");
            transferProfile=saved.getString("trophy_transfer_profile");
            transferSet=saved.getString("trophy_transfer_set");
            String kind = saved.getString("library_picking");
            // Ignore picker state for folder kinds removed in newer versions.
            picking = java.util.Arrays.stream(LibraryFiles.Kind.values())
                    .filter(candidate -> candidate.name().equals(kind)).findFirst().orElse(null);
            primary = saved.getBoolean("library_primary");
            writableRoot=saved.getBoolean("library_writable_root");
            moving = saved.getParcelable("library_moving");
            Uri old = saved.getParcelable("library_relink_original");
            String oldKind = saved.getString("library_relink_kind");
            if (old != null) for (LibraryFiles.Kind candidate : LibraryFiles.Kind.values()) {
                if (candidate.name().equals(oldKind)) relinking = new LibraryFiles.Folder(candidate, old);
            }
        }
    }

    void stopSoundPreview() { achievementSound.stop(); }

    void save(Bundle state) {
        achievementSound.save(state);
        state.putString("trophy_transfer_title",transferTitle);
        state.putString("trophy_transfer_profile",transferProfile);
        state.putString("trophy_transfer_set",transferSet);
        state.putInt("library_tab", tab);
        if (picking != null) state.putString("library_picking", picking.name());
        state.putBoolean("library_primary", primary);
        state.putBoolean("library_writable_root",writableRoot);
        state.putParcelable("library_moving", moving);
        if (relinking != null) {
            state.putString("library_relink_kind", relinking.kind().name());
            state.putParcelable("library_relink_original", relinking.uri());
        }
    }


    int selectedTab() { return tab; }

    void selectSearchTab(int page) {
        if (page < 0 || page >= TABS.length) return;
        tab = page;
        message = "";
    }

    void selectFolders() {
        tab = 0;
        message = "";
    }

    void show(LinearLayout parent, java.util.function.Consumer<LinearLayout> reset) {
        var ui = new SettingsSurface(activity);
        LinearLayout tabs = ui.tabs(parent, false);
        for (int i = 0; i < TABS.length; i++) {
            int index = i;
            TextView item = text(TABS[i], 15, FG, true);
            item.setGravity(Gravity.CENTER);
            item.setSelected(i == tab);
            item.setContentDescription(TABS[i] + (i == tab ? ", selected" : ""));
            item.setFocusable(true);
            item.setScreenReaderFocusable(true);
            item.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(View host,
                        android.view.accessibility.AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setClassName(android.widget.Button.class.getName());
                }
            });
            item.setOnClickListener(view -> {
                boolean fromController = !view.isInTouchMode();
                tab = index;
                message = "";
                redraw.run();
                View selected = activity.getWindow().getDecorView().findViewWithTag("library-tab-" + index);
                if (fromController && selected != null) selected.requestFocusFromTouch();
                activity.focusReaderTag("library-tab-" + index);
            });
            item.setTag("library-tab-" + index);
            ui.tab(tabs,item,false);
        }
        feedback = text(message, 14, MUTED, false);
        feedback.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        feedback.setPadding(0, dp(5), 0, dp(4));
        feedback.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
        parent.addView(feedback);
        var content = ui.pane(parent,true);
        switch (tab) {
            case 0 -> folders(content);
            case 1 -> builds(content);
            case 2 -> space(content);
            case 3 -> playtime(content);
            case 4 -> reset.accept(content);
        }
        ui.finish(content);
    }

    private void folders(LinearLayout parent) {
        LinearLayout storage = group(parent);
        nativeStorageRow(storage);

        LinearLayout sources = group(parent);
        sectionHeading(sources, "Source folders");
        for (LibraryFiles.Kind kind : LibraryFiles.Kind.values()) {
            Uri uri = files.primary(kind);
            String detail = uri == null ? folderPurpose(kind) : "Default: " + visibleFolderPath(uri) + " · " + grantLabel(uri);
            row(sources, "▣", sourceLabel(kind), detail,
                    uri == null ? "Not linked" : detail, () -> chooseRoot(kind, true));
        }
        row(sources, "+", "Link game files", "Link one Vita PKG or extracted game folder.",
                "›", this::linkGameFiles);
        row(sources, "▣", "Manage linked folders", files.folders().size() + " linked locations. Add, replace or disconnect manually linked locations.",
                "›", this::listFolders);

        for (String root : files.startupFolders()) {
            Uri tree = Uri.parse(root);
            row(sources, "↻", "Scan at startup", visibleFolderPath(tree) + " · Review new titles before adding.",
                    "›", () -> new ReviewSheet.Builder(activity).setTitle("Stop scanning at startup?")
                            .setMessage("Existing links and files will stay in place.")
                            .setPositiveButton("Stop scanning", (d, i) -> {
                                files.startupFolder(tree, false);
                                redraw.run();
                            }).setNegativeButton(android.R.string.cancel, null).show());
        }
        LinearLayout refresh = group(parent);
        sectionHeading(refresh, "Refresh and availability");
        row(refresh, "↻", "Refresh library", "Scan linked sources again. Does not rebuild games.",
                "›", this::scanResults);
    }

    private void sectionHeading(LinearLayout panel, String label) {
        if (panel instanceof SettingsSurface.Pane p) {
            p.ui.section(panel,label);
            return;
        }
        TextView heading = text(label, 16, MUTED, true);
        heading.setAccessibilityHeading(true);
        heading.setPadding(dp(9), dp(6), dp(9), dp(2));
        panel.addView(heading);
    }

    private static String sourceLabel(LibraryFiles.Kind kind) {
        return switch (kind) {
            case GAME -> "Game files";
            case DLC -> "DLC";
            case BUILD -> "Standalone APKs (optional)";
        };
    }

    private static String folderPurpose(LibraryFiles.Kind kind) {
        return switch (kind) {
            case GAME -> "Not linked. Choose a folder with Vita PKGs or extracted games.";
            case DLC -> "Not linked. Choose a folder with DLC ZIPs or folders.";
            case BUILD -> "Not linked. Choose a folder with exported native APKs.";
        };
    }

    private void addFolder() {
        LibraryFiles.Kind[] kinds = LibraryFiles.Kind.values();
        String[] labels = java.util.Arrays.stream(kinds).map(LibrarySettings::sourceLabel).toArray(String[]::new);
        new ReviewSheet.Builder(activity).setTitle("Add another folder").setAdapter(SettingsReviewUi.rows(activity, labels),
                (dialog, index) -> chooseRoot(kinds[index], false)).setNegativeButton("Cancel", null).show();
    }

    private void listFolders() {
        List<LibraryFiles.Folder> folders = files.folders();
        String[] options = new String[folders.size() + 1];
        options[0] = "Add another folder";
        for (int i = 0; i < folders.size(); i++) {
            LibraryFiles.Folder folder = folders.get(i);
            options[i + 1] = sourceLabel(folder.kind()) + "\n" + visibleFolderPath(folder.uri())
                    + (folder.uri().equals(files.primary(folder.kind())) ? " · Default" : "");
        }
        new ReviewSheet.Builder(activity).setTitle("Manage linked folders").setAdapter(SettingsReviewUi.rows(activity, options), (dialog, index) -> {
            if (index == 0) {
                addFolder();
                return;
            }
            LibraryFiles.Folder folder = folders.get(index - 1);
            new ReviewSheet.Builder(activity).setTitle(R.string.folder_relink_manage_title)
                    .setView(SettingsReviewUi.message(activity, sourceLabel(folder.kind()), visibleFolderPath(folder.uri()) + "\n" + grantLabel(folder.uri())))
                    .setNeutralButton("Disconnect", (confirm, button) -> disconnectFolder(folder))
                    .setNegativeButton(R.string.cancel, (confirm, button) -> listFolders())
                    .setPositiveButton(R.string.folder_relink_pick, (confirm, button) -> pickRelink(folder)).show();
        }).setNegativeButton("Done", null).show();
    }

    private String grantLabel(Uri uri) {
        return recordedGrantLabel(activity.getContentResolver(), uri);
    }

    static String recordedGrantLabel(android.content.ContentResolver resolver, Uri uri) {
        try {
            int best = 0;
            for (var grant : resolver.getPersistedUriPermissions()) {
                if (!grant.isReadPermission()) continue;
                Uri granted = grant.getUri();
                if (uri.equals(granted)) {
                    best = Math.max(best, grant.isWritePermission() ? 4 : 2);
                    continue;
                }
                try {
                    if (!android.provider.DocumentsContract.isTreeUri(granted)
                            || !android.provider.DocumentsContract.isTreeUri(uri)) continue;
                    Uri parent = LibraryFiles.treeDocument(granted), child = LibraryFiles.treeDocument(uri);
                    best = Math.max(best, FolderGrantDiagnostic.rank(child.getAuthority(),
                            android.provider.DocumentsContract.getDocumentId(child), parent.getAuthority(),
                            android.provider.DocumentsContract.getDocumentId(parent), true, grant.isWritePermission(),
                            () -> LibraryFiles.contains(resolver, parent, child)));
                } catch (RuntimeException invalidGrant) { /* Ignore malformed or unavailable grant, never grant access here. */ }
            }
            return FolderGrantDiagnostic.label(best);
        } catch (RuntimeException unavailable) { return "Stored permission status unavailable"; }
    }

    private String visibleFolderPath(Uri uri) {
        try { return LibraryFiles.path(uri); }
        catch (RuntimeException unavailable) { return activity.getString(R.string.folder_relink_unreadable); }
    }

    private void disconnectFolder(LibraryFiles.Folder folder) {
        new ReviewSheet.Builder(activity).setTitle("Disconnect folder?")
                .setView(SettingsReviewUi.message(activity, "Library link only", visibleFolderPath(folder.uri()) + "\nOnly the library link will be removed. No files will be deleted."))
                .setNegativeButton(R.string.cancel, (confirm, button) -> listFolders())
                .setPositiveButton("Disconnect", (confirm, button) -> {
                    files.removeFolder(folder);
                    libraryChanged.run();
                    report("Folder disconnected. No files were deleted.");
                    redraw.run();
                }).show();
    }

    private void pickRelink(LibraryFiles.Folder folder) {
        if (busy) return;
        relinking = folder;
        try {
            activity.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                    .addFlags(READ | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), RELINK);
        } catch (android.content.ActivityNotFoundException unavailable) {
            relinking = null;
            report("No Android file picker is available.");
        }
    }

    private boolean relinkResult(int result, Intent intent) {
        var old = relinking;
        relinking = null;
        if (old == null || result != Activity.RESULT_OK || intent == null || intent.getData() == null) return true;
        if ((intent.getFlags() & READ) == 0) {
            report(activity.getString(R.string.folder_relink_grant));
            return true;
        }
        Uri replacement = intent.getData();
        run(activity.getString(R.string.folder_relink_checking), () -> files.reviewRelink(old, replacement), plan -> {
            new ReviewSheet.Builder(activity).setTitle(R.string.folder_relink_pick)
                    .setView(SettingsReviewUi.message(activity, "Review old and new locations", activity.getString(R.string.folder_relink_review, sourceLabel(old.kind()),
                            visibleFolderPath(old.uri()), visibleFolderPath(replacement))))
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.folder_relink_apply, (dialog, which) ->
                            run(activity.getString(R.string.folder_relink_checking), () -> {
                                files.relink(old, replacement, plan);
                                return plan.before().equals(plan.after());
                            }, sameFolder -> {
                                libraryChanged.run();
                                message = activity.getString(sameFolder
                                        ? R.string.folder_relink_access_renewed : R.string.folder_relink_done);
                                redraw.run();
                            })).show();
        });
        return true;
    }

    boolean showingBuilds() { return tab == 1; }

    private void channelSettings(String id, String name, int importance) {
        try {
            var manager = activity.getSystemService(android.app.NotificationManager.class);
            if (manager.getNotificationChannel(id) == null)
                manager.createNotificationChannel(new android.app.NotificationChannel(id, name, importance));
            activity.startActivity(new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, activity.getPackageName())
                    .putExtra(Settings.EXTRA_CHANNEL_ID, id));
        } catch (RuntimeException unavailable) {
            android.widget.Toast.makeText(activity, "Use Android notification settings for Vita Native.",
                    android.widget.Toast.LENGTH_LONG).show();
        }
    }

    private void toggleBuildAlerts(boolean optedIn, boolean available) {
        if (optedIn && !available) {
            new ReviewSheet.Builder(activity).setTitle(R.string.build_alerts_title)
                    .setMessage(R.string.build_alerts_blocked_description)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setNeutralButton(R.string.build_alerts_off, (dialog, which) -> saveBuildAlerts(false))
                    .setPositiveButton(R.string.build_alerts_android_settings, (dialog, which) ->
                            activity.startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                    .putExtra(Settings.EXTRA_APP_PACKAGE, activity.getPackageName())))
                    .show();
            return;
        }
        saveBuildAlerts(!optedIn);
        if (!optedIn && android.os.Build.VERSION.SDK_INT >= 33
                && activity.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            activity.requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},
                    BuildResultNotifications.PERMISSION_REQUEST);
        }
    }

    private void saveBuildAlerts(boolean enabled) {
        build.edit().putBoolean(BuildResultNotifications.PREFERENCE, enabled).apply();
        if (!enabled) BuildResultNotifications.cancel(activity);
        redraw.run();
    }

    private void builds(LinearLayout parent) {
        LinearLayout schedule = group(parent);
        sectionHeading(schedule, "When builds start");
        ((SettingsSurface.Pane) schedule).ui.warning(schedule, "Charging is recommended. Compilation can heat the device.");
        boolean scheduled = build.getBoolean("overnight", false);
        int start = build.getInt("start", 23 * 60);
        int end = build.getInt("end", 7 * 60);
        row(schedule, "▶", "Continue builds during gameplay",
                "By default builds pause at checkpoints during hosted play. Enable to request lower priority for new builds instead.",
                state(GameplayBuildLock.CONTINUE), () -> toggle(GameplayBuildLock.CONTINUE));
        String hours = start == end ? "All day (start and end are the same)"
                : formatBuildTime(start) + "–" + formatBuildTime(end);
        row(schedule, "◷", "Build schedule", scheduled ? hours : "No time restriction.",
                state("overnight"), () -> toggle("overnight"));
        if (scheduled) {
            timeRow(schedule, "Start time", "start", start);
            timeRow(schedule, "End time", "end", end);
        }


        LinearLayout alerts = group(parent);
        sectionHeading(alerts, activity.getString(R.string.build_alerts_settings_group));
        boolean optedIn = build.getBoolean(BuildResultNotifications.PREFERENCE, false);
        boolean available = BuildResultNotifications.available(activity);
        int alertState = !optedIn ? R.string.build_alerts_off
                : available ? R.string.build_alerts_on : R.string.build_alerts_blocked;
        row(alerts, "?", activity.getString(R.string.build_alerts_title),
                activity.getString(R.string.build_alerts_description), activity.getString(alertState),
                () -> toggleBuildAlerts(optedIn, available));
        if (optedIn) {
            for (String key : List.of(BuildResultNotifications.SUCCESS, BuildResultNotifications.FAILURE)) {
                boolean on = build.getBoolean(key, true);
                row(alerts, "›", key.equals(BuildResultNotifications.SUCCESS) ? "Build complete" : "Build failed",
                        "Notify when a background build ends with this result.", on ? "On" : "Off", () -> {
                            build.edit().putBoolean(key, !on).apply();
                            redraw.run();
                        });
            }
            row(alerts, "›", "Result sounds and vibration", "Choose how Android delivers completion and failure alerts.",
                    "›", () -> channelSettings(BuildResultNotifications.CHANNEL,
                    activity.getString(R.string.build_alerts_channel), android.app.NotificationManager.IMPORTANCE_DEFAULT));
        }
        row(alerts, "›", "Progress sounds and vibration", "Adjust the ongoing build notification in Android.",
                "›", () -> channelSettings(AndroidBuildService.CHANNEL, "Game builds", android.app.NotificationManager.IMPORTANCE_LOW));


        LinearLayout queue = group(parent);
        sectionHeading(queue, "Queue and recovery");
        TextView summary = row(queue, "ⓘ", "Build queue", AndroidBuildService.queueSummary(), "", null);
        row(queue, "?", "Review interrupted builds", "Check interrupted builds and choose inputs again.",
                ">", () -> AndroidBuildService.showInterrupted(activity));
        Runnable update = new Runnable() {
            @Override public void run() {
                if (!summary.isAttachedToWindow()) return;
                if (summary.getWindowVisibility() == View.VISIBLE) {
                    String label = AndroidBuildService.queueSummary();
                    if (!label.contentEquals(summary.getText())) {
                        summary.setAccessibilityLiveRegion(activity.screenReaderActive() && summary.isAccessibilityFocused()
                                ? View.ACCESSIBILITY_LIVE_REGION_POLITE : View.ACCESSIBILITY_LIVE_REGION_NONE);
                        summary.setText(label);
                    }
                }
                summary.postDelayed(this, 2000);
            }
        };
        summary.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) { view.post(update); }
            @Override public void onViewDetachedFromWindow(View view) { view.removeCallbacks(update); }
        });
        if (summary.isAttachedToWindow()) summary.post(update);
    }

    private String formatBuildTime(int minutes) {
        return BuildStartConditions.formatBuildTime(activity, minutes);
    }

    private void timeRow(LinearLayout panel, String label, String key, int value) {
        row(panel, "◷", label, formatBuildTime(value), formatBuildTime(value),
                () -> new TimePickerDialog(activity, (picker, hour, minute) -> {
                    build.edit().putInt(key, hour * 60 + minute).apply();
                    AndroidBuildService.scheduleChanged();
                    redraw.run();
                }, value / 60, value % 60, DateFormat.is24HourFormat(activity)).show());
    }

    private String state(String key) { return build.getBoolean(key, false) ? "On" : "Off"; }

    private void toggle(String key) {
        build.edit().putBoolean(key, !build.getBoolean(key, false)).apply();
        AndroidBuildService.scheduleChanged();
        redraw.run();
    }

    private void space(LinearLayout parent) {
        LinearLayout capacity = group(parent);
        sectionHeading(capacity, "Available space");
        row(capacity, "▣", "Internal storage", availableSpace(activity.getFilesDir()), "", null);
        StorageManager manager = activity.getSystemService(StorageManager.class);
        for (StorageVolume volume : manager.getStorageVolumes()) {
            if (volume.isPrimary() || volume.getDirectory() == null) continue;
            String state = volume.getState();
            if (!Environment.MEDIA_MOUNTED.equals(state) && !Environment.MEDIA_MOUNTED_READ_ONLY.equals(state))
                continue;
            row(capacity, "▣", volume.getDescription(activity), availableSpace(volume.getDirectory()), "", null);
        }
        TextView note = text("Builds need free internal space to compile, even when game files live on an SD card.",
                14, MUTED, false);
        note.setPadding(dp(9), dp(4), dp(9), dp(8));
        capacity.addView(note);
        row(capacity, "▣", "Android Storage", "See what is using space on this device.", "›",
                () -> openSettings(Settings.ACTION_INTERNAL_STORAGE_SETTINGS));

        LinearLayout cleanup = group(parent);
        sectionHeading(cleanup, "Temporary files and caches");
        row(cleanup, "", "Review temporary files and caches",
                "Remove one item or all listed items without deleting games, saves, or playable builds.", ">",
                () -> showCleanup(null));

        LinearLayout tools = group(parent);
        sectionHeading(tools, "File tools");
        row(tools, "≡", "Find duplicate files", "Review identical PKGs and APKs before removing a copy.", "›",
                this::findDuplicates);
        row(tools, "↔", "Move a PKG or APK", "Copy to another folder and verify before removing the original.", "›",
                this::selectMove);
    }

    void showCleanup(String selectedTitle) {
        run("Checking removable temporary files and caches.",
                () -> new FreeSpaceCleanup(activity).catalog(selectedTitle), catalog -> {
            report("");
            Map<String, String> names = new java.util.HashMap<>();
            for (Game game : games.get()) names.putIfAbsent(game.titleId(), game.name());
            var items = catalog.items();
            String title = selectedTitle == null ? "Temporary files and caches"
                    : names.getOrDefault(selectedTitle, selectedTitle) + " temporary files and caches";
            String safe = "Games, DLC, saves and backups, trophies, firmware, and playable builds are not removed.";
            String held = catalog.protectedScratch() > 0
                    ? "\n\nCurrent or unverified build workspaces are left untouched. A tablet restart can make a recorded interrupted build eligible."
                    : "";
            String unavailable = catalog.unavailable() > 0
                    ? "\n\nSome items could not be measured and were left untouched." : "";
            if (items.isEmpty()) {
                new ReviewSheet.Builder(activity).setTitle(title)
                        .setMessage("No eligible temporary files or caches." + held + unavailable)
                        .setPositiveButton("Close", null).show();
                return;
            }
            String[] labels = items.stream().map(item -> cleanupLabel(item, names) + "\n"
                    + Formatter.formatFileSize(activity, item.bytes()) + " estimated").toArray(String[]::new);
            new ReviewSheet.Builder(activity).setTitle(title)
                    .setAdapter(SettingsReviewUi.rows(activity, labels), (dialog, which) -> confirmCleanup(selectedTitle,
                            List.of(items.get(which)), cleanupLabel(items.get(which), names), safe))
                    .setNeutralButton("Delete all listed", (dialog, which) -> confirmCleanup(selectedTitle,
                            items, null, safe + held + unavailable))
                    .setNegativeButton("Close", null).show();
        });
    }

    private static String cleanupLabel(FreeSpaceFiles.Item item, Map<String, String> names) {
        if (item.kind() == FreeSpaceFiles.Kind.COMPILER && item.title().isEmpty()) return "Shared compiler cache (all games)";
        String game = names.getOrDefault(item.title(), item.title()) + " (" + item.title() + ")";
        String label = switch (item.kind()) {
            case GRAPHICS -> "Graphics cache";
            case GENERATION -> "Game code generation cache";
            case PREPARED_TEMP -> "Interrupted prepared build " + item.name().substring(item.name().lastIndexOf('-') + 1);
            case STOCK_TEMP -> "Interrupted build workspace " + item.name().substring(".build-".length());
            case PATCH_TEMP -> "Interrupted patch workspace " + item.name().substring(".patch-build-".length());
            case COMPILER -> "Prepared compiler cache";
        };
        return game + " · " + label;
    }

    private static String cleanupConsequence(FreeSpaceFiles.Kind kind) {
        return switch (kind) {
            case STOCK_TEMP, PATCH_TEMP, PREPARED_TEMP ->
                    "Interrupted build files: unfinished work is discarded. Start that build again if you still need it.";
            case GRAPHICS ->
                    "Graphics cache: shaders and textures regenerate as you play. The first launch may stutter. Precompiled data or training profiles may need to be rebuilt.";
            case GENERATION, COMPILER ->
                    "Build cache: the next build may take longer while the app regenerates cached files.";
        };
    }

    private void confirmCleanup(String selectedTitle, List<FreeSpaceFiles.Item> approved, String label, String safe) {
        long bytes = approved.stream().mapToLong(FreeSpaceFiles.Item::bytes).sum();
        String estimate = Formatter.formatFileSize(activity, bytes);
        String consequences = approved.stream().map(item -> cleanupConsequence(item.kind())).distinct()
                .collect(Collectors.joining("\n\n"));
        String prompt = "Estimated size: " + estimate + ". Actual space freed can differ.\n\n"
                + consequences + "\n\n" + safe;
        new ReviewSheet.Builder(activity)
                .setTitle(label == null ? "Delete all listed items?" : "Delete " + label + "?")
                .setView(SettingsReviewUi.message(activity, approved.size() + " reviewed item(s)", prompt)).setNegativeButton("Keep files", null)
                .setPositiveButton(label == null ? "Delete all listed" : "Delete item", (dialog, which) ->
                        run("Removing approved temporary files and caches.",
                                () -> new FreeSpaceCleanup(activity).clear(approved), result -> {
                            String message = result.cleared() == 0 ? "No items removed."
                                    : "Removed " + result.cleared() + (result.cleared() == 1 ? " item" : " items")
                                    + " (" + Formatter.formatFileSize(activity, result.bytes()) + " counted).";
                            if (result.skipped() > 0) {
                                message += " Skipped " + result.skipped() + " in-use or unavailable items. "
                                        + "Close any active game or build and refresh before retrying.";
                            }
                            report(message);
                            redraw.run();
                            new ReviewSheet.Builder(activity).setTitle("Free Space cleanup").setMessage(message)
                                    .setNeutralButton("Review remaining", (d, w) -> showCleanup(selectedTitle))
                                    .setPositiveButton("Done", null).show();
                        })).show();
    }

    private String availableSpace(java.io.File directory) {
        try {
            long bytes = new StatFs(directory.getPath()).getAvailableBytes();
            return Formatter.formatFileSize(activity, bytes) + " free";
        } catch (IllegalArgumentException | SecurityException unavailable) {
            return "Free space unavailable";
        }
    }

    private void linkGameFiles() {
        new ReviewSheet.Builder(activity).setTitle("Link game files")
                .setAdapter(SettingsReviewUi.rows(activity, new String[]{"Choose PKG\nLink a Vita package file", "Choose extracted folder\nLink an extracted game directory"}), (dialog, which) -> {
                    if (which == 0) openPicker(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), IMPORT_FILE);
                    else pickTree(IMPORT_FOLDER);
                }).setNegativeButton("Cancel", null).show();
    }

    private void nativeStorageRow(LinearLayout panel) {
        VitaNativeStorage storage = new VitaNativeStorage(activity);
        String summary = activity.nativeLocationLabel(storage);
        row(panel, "▣", activity.getString(R.string.native_storage_title), summary,
                summary, activity::openNativeStorage);
    }

    private void playtime(LinearLayout parent) {
        LinearLayout panel = group(parent);
        row(panel, "★", "Achievements", "Browse locked and unlocked trophies by game.", "›",
                this::chooseAchievementGame);
        row(panel, "♪", "Achievement sound", "Choose, preview or mute the unlock cue for this profile.", "›",
                achievementSound::show);
        String trophySetup = Vita3kSetupTrophies.status(activity);
        if (!trophySetup.isEmpty()) row(panel, "", "Setup trophy import", trophySetup, "", null);
        var prefs = new UserProfiles(activity).settings();
        Map<Game, Long> totals = new java.util.LinkedHashMap<>();
        for (Game game : games.get()) {
            long time = LibraryPlaytime.total(prefs, game.titleId());
            if (time > 0) totals.put(game, time);
        }
        LinearLayout history = group(parent);
        sectionHeading(history, "Recorded playtime");
        if (totals.isEmpty()) row(history, "◷", "Playtime", "No playtime recorded yet.", "", null);
        totals.keySet().stream()
                .sorted(java.util.Comparator.comparingLong((Game game) -> totals.get(game)).reversed())
                .forEach(game -> row(history, "◷", game.name(), LibraryPlaytime.format(totals.get(game)), "", null));
    }

    void openTrophyGame(Game game){
        String profile=new UserProfiles(activity).active().id();
        run("Reading local trophies.",()->TrophyProgress.achievements(activity,game.titleId(),profile),view->{
            if(new UserProfiles(activity).active().id().equals(profile)){report("");showAchievements(game,view);}
        });
    }
    private record CollectionAward(Game game,TrophyCatalog.View view,TrophyCatalog.Trophy trophy){}
    /** Dedicated Settings page. Derived cache counts are refreshed from local
     * per-title/profile snapshots; no stale profile results are published. */
    void showCollection(LinearLayout page){
        String profile=new UserProfiles(activity).active().id();
        page.addView(text("Trophy collection",22,FG,true));
        page.addView(text("Local progress / " + new UserProfiles(activity).active().name() + " profile",15,MUTED,false));
        var notices = group(page);
        notices.addView(text("Trophy preferences",18,FG,true));
        row(notices,"","Notification settings","Popup position, display time, vibration and mute",">",
                ()->TrophyNotificationSettings.show(activity));
        row(notices,"","Trophy sounds","Preview, choose or mute sounds by tier",">",achievementSound::show);
        var status=text("Reading local trophies…",15,MUTED,false);page.addView(status);
        var catalog=new java.util.LinkedHashMap<String,Game>();
        for(Game game:games.get())catalog.putIfAbsent(game.titleId(),game);
        STORAGE.execute(()->{
            var views=new java.util.LinkedHashMap<Game,TrophyCatalog.View>();
            for(Game game:catalog.values()){
                try{
                    if(!new UserProfiles(activity).active().id().equals(profile))return;
                    views.put(game,TrophyProgress.achievements(activity,game.titleId(),profile));
                }catch(IOException|RuntimeException unavailable){views.put(game,new TrophyCatalog.View(List.of(),true));}
            }
            Map<String,Integer> totals;
            try{totals=TrophyIndex.refresh(activity,profile,views);}
            catch(IOException|RuntimeException unavailable){
                var counts=new java.util.HashMap<String,Integer>();
                for(var v:views.values())for(var t:v.trophies())if(t.state()==TrophyCatalog.State.UNLOCKED)counts.merge(t.grade(),1,Integer::sum);
                totals=Map.copyOf(counts);
            }
            var counts=totals;activity.runOnUiThread(()->{
                if(!page.isAttachedToWindow()||activity.isDestroyed()||!new UserProfiles(activity).active().id().equals(profile))return;
                status.setText(views.isEmpty()?"No local games.":"Offline progress for the active profile. Partial titles have unknown counts.");
                renderCollection(page,views,counts);
            });
        });
    }
    private void renderCollection(LinearLayout page,Map<Game,TrophyCatalog.View> views,Map<String,Integer> totals){
        // Bind duplicate-name labels to the full same-profile snapshot, not the filtered/paged rows.
        var names=TrophyDisplayNames.collisions(views.keySet());
        var summary=group(page);
        summary.addView(text("Earned trophies",18,FG,true));
        StringBuilder counts=new StringBuilder();
        for(String grade:TROPHY_GRADES){if(counts.length()>0)counts.append("  •  ");counts.append(grade).append(' ').append(totals.getOrDefault(grade,0));}
        summary.addView(text(counts.toString(),17,FG,true));
        var awards=new java.util.ArrayList<CollectionAward>();
        for(var e:views.entrySet())for(var t:e.getValue().trophies())if(t.state()==TrophyCatalog.State.UNLOCKED)
            awards.add(new CollectionAward(e.getKey(),e.getValue(),t));
        awards.sort(java.util.Comparator.comparing((CollectionAward x)->x.trophy().unlockedAtMillis(),
                java.util.Comparator.nullsLast(java.util.Comparator.reverseOrder())));
        page.addView(text("Recent unlocks",18,FG,true));
        var recent=group(page);int shown=0;
        for(var award:awards){
            if(award.trophy().unlockedAtMillis()==null||shown++>=5)break;
            row(recent,"",award.trophy().name(),TrophyDisplayNames.label(award.game(),names)+" • "+trophyStatus(award.trophy()),">",
                    ()->showTrophy(award.game(),award.view(),award.trophy(),false));
        }
        if(shown==0)recent.addView(text("No known unlock dates yet.",14,MUTED,false));
        page.addView(text("Platinum collection",18,FG,true));
        var platinum=group(page);
        var plats=awards.stream().filter(x->"Platinum".equals(x.trophy().grade())).collect(StreamLists.immutable());
        row(platinum,"","View earned Platinum trophies",plats.size()+" earned",">",()->{
            if(plats.isEmpty()){notice("Platinum collection","No Platinum trophies earned yet.");return;}
            new ReviewSheet.Builder(activity).setTitle("Platinum collection")
                    .setItems(plats.stream().map(x->TrophyDisplayNames.label(x.game(),names)+" — "+x.trophy().name()).toArray(String[]::new),
                            (d,i)->{var x=plats.get(i);showTrophy(x.game(),x.view(),x.trophy(),false);})
                    .setNegativeButton("Close",null).show();
        });
        page.addView(text("Games",18,FG,true));
        var search=activity.launcherField();search.setSingleLine(true);search.setHint("Search games or visible trophies");
        search.setContentDescription("Search trophy collection");page.addView(search);
        var filter=new android.widget.Spinner(activity);
        filter.setAdapter(new android.widget.ArrayAdapter<>(activity,android.R.layout.simple_spinner_dropdown_item,
                new String[]{"All games","Earned trophies","Platinum earned","Incomplete"}));
        filter.setMinimumHeight(dp(48)); filter.setContentDescription("Filter trophy collection"); page.addView(filter);
        var results=group(page);int[] limit={30};
        Runnable[] redrawRows=new Runnable[1];
        Runnable draw=()->{
            results.removeAllViews();String q=search.getText().toString().toLowerCase(java.util.Locale.ROOT);
            var matches=views.entrySet().stream().filter(e->{
                var v=e.getValue();long earned=v.trophies().stream().filter(t->t.state()==TrophyCatalog.State.UNLOCKED).count();
                boolean match=e.getKey().name().toLowerCase(java.util.Locale.ROOT).contains(q)||e.getKey().titleId().toLowerCase(java.util.Locale.ROOT).contains(q)
                        ||v.trophies().stream().anyMatch(t->t.name().toLowerCase(java.util.Locale.ROOT).contains(q));
                return match&&switch(filter.getSelectedItemPosition()){
                    case 1->earned>0;case 2->v.trophies().stream().anyMatch(t->t.state()==TrophyCatalog.State.UNLOCKED&&"Platinum".equals(t.grade()));
                    case 3->!v.partial()&&!v.trophies().isEmpty()&&earned<v.trophies().size();default->true;};
            }).sorted(java.util.Comparator.comparing(e->e.getKey().name(),String.CASE_INSENSITIVE_ORDER)).collect(StreamLists.immutable());
            for(var e:matches.stream().limit(limit[0]).collect(StreamLists.immutable()))row(results,"",TrophyDisplayNames.label(e.getKey(),names),trophySummary(e.getValue()),">",
                    ()->openTrophyGame(e.getKey()));
            if(matches.isEmpty())results.addView(text("No matching games.",14,MUTED,false));
            if(matches.size()>limit[0])row(results,"","Show more",matches.size()-limit[0]+" remaining",">",()->{limit[0]+=30;redrawRows[0].run();});
        };
        // Use the same redraw closure for pagination without recreating controls.
        redrawRows[0]=draw;
        search.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){limit[0]=30;draw.run();}
            public void afterTextChanged(android.text.Editable e){}
        });
        filter.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            public void onItemSelected(android.widget.AdapterView<?> p,View v,int pos,long id){limit[0]=30;draw.run();}
            public void onNothingSelected(android.widget.AdapterView<?> p){}
        });
        draw.run();
    }

    private void chooseAchievementGame() {
        Map<String, Game> titles = new java.util.LinkedHashMap<>();
        for (Game game : games.get()) titles.putIfAbsent(game.titleId(), game);
        List<Game> catalog = titles.values().stream()
                .sorted(java.util.Comparator.comparing(Game::name, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(Game::titleId)).collect(Collectors.toList());
        if (catalog.isEmpty()) {
            notice("Achievements", "No games in your library yet.");
            return;
        }
        var profile = new UserProfiles(activity).active();
        var list = new android.widget.ListView(activity);
        list.setBackgroundColor(activity.launcherColor(PANEL));
        var dialog = new ReviewSheet.Builder(activity).setTitle("Achievements · " + profile.name())
                .setView(list).setNegativeButton("Close", null).create();
        var summaries = new android.util.LruCache<String, String>(64);
        list.setAdapter(new android.widget.BaseAdapter() {
            @Override public int getCount() { return catalog.size(); }
            @Override public Game getItem(int position) { return catalog.get(position); }
            @Override public long getItemId(int position) { return position; }
            @Override public View getView(int position, View reuse, android.view.ViewGroup parent) {
                Game game = getItem(position);
                TrophyRow row = reuse instanceof TrophyRow existing ? existing : new TrophyRow();
                String title = game.titleId();
                String label = game.name() + " · " + title;
                row.setTag(title);
                row.badge.setText("★");
                String summary = summaries.get(title);
                row.readerLabel(label + "\n" + (summary == null ? "Reading local progress…" : summary));
                var cover = activity.trophyIcon(game);
                row.showIcon(null);
                if (cover != null) {
                    row.icon.setImageDrawable(cover);
                    row.icon.setVisibility(View.VISIBLE);
                    row.badge.setVisibility(View.GONE);
                }
                if (summary == null) row.post(() -> {
                    // ListView can bind a row solely to measure it. Do not scan an unshown title.
                    if (!dialog.isShowing() || !row.isShown() || !row.isAttachedToWindow()
                            || !title.equals(row.getTag())) return;
                    TROPHY_ICONS.execute(() -> {
                        String result = summaries.get(title);
                        if (result == null) {
                            try {
                                result = trophySummary(TrophyProgress.achievements(activity, title, profile.id()));
                            } catch (java.io.IOException | SecurityException unavailable) {
                                result = "Local trophy data unavailable";
                            }
                            summaries.put(title, result);
                        }
                        String summaryText = result;
                        row.post(() -> {
                            if (dialog.isShowing() && title.equals(row.getTag()))
                                row.readerLabel(label + "\n" + summaryText);
                        });
                    });
                });
                return row;
            }
        });
        list.setOnItemClickListener((parent, row, index, id) -> {
            dialog.dismiss();
            Game game = catalog.get(index);
            openTrophyGame(game);
        });
        dialog.show();
    }

    private static String trophySummary(TrophyCatalog.View view) {
        int total = view.trophies().size();
        if (total == 0) return view.partial() ? "Local trophy data unavailable" : "No local trophies found";
        long earned = view.trophies().stream().filter(t -> t.state() == TrophyCatalog.State.UNLOCKED).count();
        String progress = view.partial() ? earned + " unlocked · Partial data"
                : (100 * earned / total) + "% · " + earned + " of " + total + " unlocked";
        return progress + "\n" + trophyGrades(view);
    }

    private static String trophyGrades(TrophyCatalog.View view) {
        StringBuilder grades = new StringBuilder();
        for (String grade : TROPHY_GRADES) {
            long count = view.trophies().stream().filter(t -> t.state() == TrophyCatalog.State.UNLOCKED
                    && grade.equals(t.grade())).count();
            if (grades.length() != 0) grades.append("  ·  ");
            grades.append(grade).append(' ').append(count);
        }
        return grades.toString();
    }
    private static final String[] TROPHY_GRADES = {"Platinum", "Gold", "Silver", "Bronze"};

    private static final java.util.concurrent.Executor TROPHY_ICONS =
            new java.util.concurrent.ThreadPoolExecutor(1, 1, 0,
                    java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.ArrayBlockingQueue<>(24),
                    task -> new Thread(task, "vita-trophy-icons"),
                    new java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy());

    private final class TrophyRow extends LinearLayout {
        final android.widget.ImageView icon;
        final TextView badge;
        final TextView label;

        TrophyRow() {
            super(activity);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(dp(16), dp(8), dp(16), dp(8));
            var art = new android.widget.FrameLayout(activity);
            art.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            addView(art, new LinearLayout.LayoutParams(dp(44), dp(44)));
            icon = new android.widget.ImageView(activity);
            icon.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            art.addView(icon, new android.widget.FrameLayout.LayoutParams(-1, -1));
            badge = text("", 21, FG, true);
            badge.setGravity(Gravity.CENTER);
            art.addView(badge, new android.widget.FrameLayout.LayoutParams(-1, -1));
            label = text("", 16, FG, false);
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            setScreenReaderFocusable(true);
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            var placement = new LinearLayout.LayoutParams(0, -2, 1);
            placement.setMarginStart(dp(12));
            addView(label, placement);
        }

        void readerLabel(String value) {
            label.setText(value);
            if (!value.contentEquals(getContentDescription() == null ? "" : getContentDescription())) {
                setAccessibilityLiveRegion(activity.screenReaderActive() && isAccessibilityFocused()
                        ? View.ACCESSIBILITY_LIVE_REGION_POLITE : View.ACCESSIBILITY_LIVE_REGION_NONE);
                setContentDescription(value);
            }
        }

        void showIcon(android.graphics.Bitmap bitmap) {
            icon.setImageBitmap(bitmap);
            icon.setVisibility(bitmap == null ? View.GONE : View.VISIBLE);
            badge.setVisibility(bitmap == null ? View.VISIBLE : View.GONE);
        }
    }
    private ScrollView trophyPage() {
        var scroll = new ScrollView(activity);
        scroll.setFillViewport(false);
        scroll.setBackgroundColor(activity.launcherColor(PANEL));
        scroll.setSmoothScrollingEnabled(activity.launcherSmoothScrolling());
        return scroll;
    }

    private LinearLayout trophyBody(ScrollView scroll) {
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(8), dp(16), dp(8));
        scroll.addView(body);
        return body;
    }

    private void chooseTrophyImport(Game game, TrophyCatalog.View view, UserProfiles.Profile profile) {
        var sets = view.trophies().stream().map(TrophyCatalog.Trophy::set)
                .filter(set -> set.matches(Vita3kTrophyMerge.SET)).distinct().sorted().collect(java.util.stream.Collectors.toList());
        if (sets.isEmpty()) {
            notice("Import Vita3K trophies", "Build or import the matching game's local trophy definitions first.");
            return;
        }
        if (sets.size() == 1) {
            previewTrophyImport(game, profile, sets.get(0));
            return;
        }
        new ReviewSheet.Builder(activity).setTitle("Choose the trophy set to import")
                .setItems(sets.toArray(new String[0]), (d, i) -> previewTrophyImport(game, profile, sets.get(i)))
                .setNegativeButton("Cancel", (d, i) -> showAchievements(game, view)).show();
    }

    private void previewTrophyImport(Game game, UserProfiles.Profile profile, String set) {
        run("Reading the linked trophy file.", () -> Vita3kTrophyImport.preview(activity, game.titleId(), profile, set),
                preview -> {
                    report("");
                    var result = preview.result();
                    String message = result.added() + " new unlocked trophies, " + result.duplicates()
                            + " already unlocked. " + result.withoutDates() + " new unlock dates unavailable. "
                            + result.earlierDates() + " existing dates can be updated to an earlier verified date.\n\n"
                            + "Only this trophy set in the active profile will change. The source stays untouched.";
                    var confirm = new ReviewSheet.Builder(activity).setTitle("Review trophy import · " + set)
                            .setMessage(message).setNegativeButton("Cancel", null);
                    if (result.changed()) confirm.setPositiveButton("Import trophies", (dialog, which) ->
                            run("Importing the reviewed trophies.", () -> Vita3kTrophyImport.commit(activity, preview, () -> {
                                if (Thread.currentThread().isInterrupted() || activity.isFinishing() || activity.isDestroyed())
                                    throw new IOException("Trophy import cancelled.");
                            }), committed -> {
                                report(committed.added() + " trophies imported; " + committed.earlierDates() + " earlier dates saved.");
                                openTrophyGame(game);
                            }));
                    else confirm.setPositiveButton("Done", null);
                    confirm.show();
                });
    }
    private void showAchievements(Game game, TrophyCatalog.View view) {
        var scroll = trophyPage();
        var body = trophyBody(scroll);
        body.addView(text(game.titleId() + " / " + new UserProfiles(activity).active().name() + " profile",15,MUTED,false));
        var cover = activity.trophyIcon(game);
        if (cover != null) {
            var image = new android.widget.ImageView(activity);
            image.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            image.setImageDrawable(cover);
            image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            body.addView(image, new LinearLayout.LayoutParams(dp(80), dp(80)));
        }
        long earned = view.trophies().stream().filter(t -> t.state() == TrophyCatalog.State.UNLOCKED).count();
        int total = view.trophies().size();
        if (total == 0) {
            body.addView(text("No local trophies found. Only compatible games’ local data is shown.", 15, FG, false));
        } else {
            var header = group(body);
            int percent = (int) (100 * earned / total);
            header.addView(text(view.partial() ? earned + " unlocked · Partial data"
                    : percent + "%  ·  " + earned + " of " + total + " unlocked", 19, FG, true));
            if (!view.partial()) {
                var bar = new android.widget.ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
                bar.setProgress(percent);
                bar.setContentDescription("Trophy progress: " + percent + " percent");
                header.addView(bar);
            }
            header.addView(text(trophyGrades(view), 14, FG, false));
        }
        var linkedProfile=new UserProfiles(activity).active();
        var activeDialog=new java.util.concurrent.atomic.AtomicReference<AlertDialog>();
        var transferPanel=group(body);
        transferPanel.addView(text("Import and export",18,FG,true));
        row(transferPanel,"","Import trophy file","Compatible local Vita3K-format DAT or Vita Native .vntrophy",">",
                ()->{var old=activeDialog.get();if(old!=null)old.dismiss();chooseTransfer(game,view,linkedProfile,false);});
        row(transferPanel,"","Export trophy file","Export a verified Vita Native trophy set locally",">",
                ()->{var old=activeDialog.get();if(old!=null)old.dismiss();chooseTransfer(game,view,linkedProfile,true);});
        var search=activity.launcherField();search.setSingleLine(true);search.setHint("Search trophy names");
        body.addView(search);
        var filter=new android.widget.Spinner(activity);filter.setAdapter(new android.widget.ArrayAdapter<>(activity,
                android.R.layout.simple_spinner_dropdown_item,new String[]{"All","Unlocked","Locked","Platinum","Gold","Silver","Bronze"}));
        filter.setMinimumHeight(dp(48)); filter.setContentDescription("Filter trophies"); body.addView(filter);
        var reveal=new android.widget.CheckBox(activity);reveal.setText("Reveal hidden trophy names and artwork");
        AddGameReviewUi.control(activity,reveal); body.addView(reveal);
        var filtered=new java.util.ArrayList<>(view.trophies());
        var list = new android.widget.ListView(activity);
        var dialog = new ReviewSheet.Builder(activity).setTitle(game.name() + " · Trophies")
                .setNeutralButton("Games", (d, which) -> chooseAchievementGame())
                .setPositiveButton("Close", null);
        var linked = new UserProfiles(activity).active();
        if (linked.vita3kFolder() != null) dialog.setNegativeButton("Import Vita3K trophies",
                (d, which) -> chooseTrophyImport(game, view, linked));
        if (total == 0) {
            activeDialog.set(dialog.setView(scroll).show());
            return;
        }
        // Use Android's recycling list so full catalogs do not allocate every row or decode every icon.
        list.addHeaderView(bodyForHeader(scroll, body), null, false);
        list.setBackgroundColor(activity.launcherColor(PANEL));
        // Cache is scoped to this dialog, and keys identify the exact trophy set and ID.
        var icons = new android.util.LruCache<String, android.graphics.Bitmap>(2 * 1024 * 1024) {
            @Override protected int sizeOf(String key, android.graphics.Bitmap icon) { return icon.getByteCount(); }
        };
        var adapter=new android.widget.BaseAdapter() {
            @Override public int getCount(){return filtered.size();}
            @Override public TrophyCatalog.Trophy getItem(int position){return filtered.get(position);}
            @Override public long getItemId(int position) { return position; }
            @Override public View getView(int position, View reuse, android.view.ViewGroup parent) {
                var trophy = getItem(position);
                TrophyRow row = reuse instanceof TrophyRow existing ? existing : new TrophyRow();
                boolean revealNow=reveal.isChecked();
                String key=trophy.set()+":"+trophy.id()+":"+revealNow;
                row.setTag(key);
                row.readerLabel(trophy.name(revealNow)+"\n"+trophyStatus(trophy));
                row.badge.setText(trophyMarker(trophy));
                var cached=trophy.concealed()&&!revealNow?null:icons.get(key);
                row.showIcon(cached);
                if ((!trophy.concealed()||revealNow)&&cached==null) TROPHY_ICONS.execute(() -> {
                    var image = icons.get(key);
                    if (image == null) {
                        image = decodeTrophyIcon(trophy.icon(revealNow));
                        if (image == null) return;
                        icons.put(key, image);
                    }
                    var result = image;
                    row.post(() -> {
                        if (key.equals(row.getTag()) && row.isAttachedToWindow()) row.showIcon(result);
                    });
                });
                return row;
            }
        };
        list.setAdapter(adapter);
        Runnable applyFilter=()->{
            String q=search.getText().toString().toLowerCase(java.util.Locale.ROOT);
            int f=filter.getSelectedItemPosition();boolean visible=reveal.isChecked();
            filtered.clear();
            for(var t:view.trophies()){
                boolean match=t.name(visible).toLowerCase(java.util.Locale.ROOT).contains(q);
                boolean include=switch(f){case 1->t.state()==TrophyCatalog.State.UNLOCKED;
                    case 2->t.state()==TrophyCatalog.State.LOCKED;case 3,4,5,6->TROPHY_GRADES[f-3].equals(t.grade());default->true;};
                if(match&&include)filtered.add(t);
            }
            adapter.notifyDataSetChanged();
        };
        search.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){applyFilter.run();}
            public void afterTextChanged(android.text.Editable e){}
        });
        reveal.setOnCheckedChangeListener((button,checked)->applyFilter.run());
        filter.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            public void onItemSelected(android.widget.AdapterView<?> p,View v,int pos,long id){applyFilter.run();}
            public void onNothingSelected(android.widget.AdapterView<?> p){}
        });
        var shown = dialog.setView(list).create();activeDialog.set(shown);
        list.setOnItemClickListener((parent,row,position,id)->{
            if(position==0||position-1>=filtered.size())return;
            shown.dismiss();
            showTrophy(game,view,filtered.get(position-1),reveal.isChecked());
        });
        shown.show();
    }

    private void chooseTransfer(Game game,TrophyCatalog.View view,UserProfiles.Profile profile,boolean export){
        var sets=view.trophies().stream().map(TrophyCatalog.Trophy::set).distinct().sorted().collect(StreamLists.immutable());
        if(sets.isEmpty()){notice("Trophy files","Matching local trophy definitions are required.");return;}
        new ReviewSheet.Builder(activity).setTitle(export?"Export trophy set":"Import into trophy set")
                .setItems(sets.toArray(new String[0]),(d,i)->{
                    if(!new UserProfiles(activity).active().id().equals(profile.id()))return;
                    transferTitle=game.titleId();transferProfile=profile.id();transferSet=sets.get(i);
                    Intent intent=new Intent(export?Intent.ACTION_CREATE_DOCUMENT:Intent.ACTION_OPEN_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream");
                    if(export)intent.putExtra(Intent.EXTRA_TITLE,transferTitle+"-"+transferSet+".vntrophy");
                    else intent.setType("*/*");
                    try{activity.startActivityForResult(intent,export?TROPHY_EXPORT_FILE:TROPHY_IMPORT_FILE);}
                    catch(android.content.ActivityNotFoundException missing){transferTitle=null;notice("Trophy files","Android file picker unavailable.");}
                }).setNegativeButton("Cancel",null).show();
    }
    private byte[] readTrophyFile(Uri uri)throws IOException{
        try(var in=activity.getContentResolver().openInputStream(uri)){
            if(in==null)throw new IOException("Trophy file unavailable.");
            byte[] data=StreamReads.read(in,TrophyTransfer.MAX+1);
            if(data.length>TrophyTransfer.MAX)throw new IOException("Unsupported trophy file.");
            return data;
        }
    }
    private boolean trophyFileResult(int request,int result,Intent intent){
        String title=transferTitle,profile=transferProfile,set=transferSet;
        transferTitle=transferProfile=transferSet=null;
        if(result!=Activity.RESULT_OK||intent==null||intent.getData()==null||title==null||profile==null||set==null)return true;
        if(!profile.equals(new UserProfiles(activity).active().id())){notice("Trophy files","Active profile changed.");return true;}
        Uri uri=intent.getData();
        if(request==TROPHY_EXPORT_FILE){
            run("Exporting trophy archive.",()->{
                byte[] archive=TrophyTransfer.export(activity,title,profile,set);
                try(var out=activity.getContentResolver().openOutputStream(uri,"wt")){
                    if(out==null)throw new IOException("Destination unavailable.");out.write(archive);
                }
                if(!java.util.Arrays.equals(archive,readTrophyFile(uri)))throw new IOException("Export read-back verification failed.");
                return "Trophy archive exported and verified.";
            },this::report);
        }else run("Reviewing trophy import.",()->TrophyTransfer.preview(activity,title,profile,set,readTrophyFile(uri)),preview->{
            var m=preview.merge();
            new ReviewSheet.Builder(activity).setTitle("Review trophy import")
                    .setMessage(title+" / "+set+"\nNew: "+m.added()+" • Duplicate: "+m.duplicates()
                            +" • Earlier/filled dates: "+m.earlierDates()+" • Unknown dates: "+m.withoutDates()
                            +"\nExisting progress is backed up before any change. Only this profile and set are affected.")
                    .setNegativeButton("Cancel",null)
                    .setPositiveButton(m.changed()?"Merge":"Done",(d,w)->{
                        if(m.changed())run("Merging trophies.",()->TrophyTransfer.commit(activity,preview,readTrophyFile(uri)),merged->{
                            report(merged.added()+" trophies merged; prior progress preserved.");redraw.run();
                        });
                    }).show();
        });
        return true;
    }

    private View bodyForHeader(ScrollView scroll, LinearLayout body) {
        scroll.removeView(body);
        return body;
    }

    private String trophyStatus(TrophyCatalog.Trophy trophy) {
        var mark = switch (trophy.state()) {
            case UNLOCKED -> LibraryStatus.Mark.READY;
            case LOCKED -> LibraryStatus.Mark.LOCKED;
            case UNAVAILABLE -> LibraryStatus.Mark.UNKNOWN;
        };
        String label = trophy.state().label + (trophy.grade().isEmpty() ? "" : " · " + trophy.grade());
        if(trophy.state()==TrophyCatalog.State.UNLOCKED)
            label+=" • "+(trophy.unlockedAtMillis()==null?"Date unavailable":java.text.DateFormat.getDateTimeInstance()
                    .format(new java.util.Date(trophy.unlockedAtMillis())));
        return LibraryStatus.decorate(mark, label, activity.launcherAccessibility().colourblind());
    }

    private static String trophyMarker(TrophyCatalog.Trophy trophy) {
        return trophy.concealed() ? "?"
                : switch (trophy.grade()) {
                    case "Platinum" -> "◆"; case "Gold" -> "●"; case "Silver" -> "◈";
                    case "Bronze" -> "▲"; default -> "★";
                };
    }

    private void showTrophy(Game game, TrophyCatalog.View view, TrophyCatalog.Trophy trophy, boolean reveal) {
        var scroll = trophyPage();
        var body = trophyBody(scroll);
        body.addView(text(game.name() + " / " + game.titleId(),15,MUTED,false));
        var panel = group(body);
        var icon = new android.widget.ImageView(activity);
        icon.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        icon.setVisibility(View.GONE);
        panel.addView(icon, new LinearLayout.LayoutParams(dp(88), dp(88)));
        TextView marker = text(trophyMarker(trophy), 32, FG, true);
        marker.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        panel.addView(marker);
        panel.addView(text(trophyStatus(trophy), 17, FG, true));
        String detail = trophy.detail(reveal);
        if (!detail.isEmpty()) panel.addView(text(detail, 16, FG, false));
        var builder = new ReviewSheet.Builder(activity).setTitle(trophy.name(reveal)).setView(scroll)
                .setNegativeButton("Back to trophies", (d, which) -> showAchievements(game, view))
                .setOnCancelListener(d -> showAchievements(game, view));
        if (trophy.concealed() && !reveal) {
            builder.setPositiveButton("Reveal details", (d, which) -> showTrophy(game, view, trophy, true));
        }
        var dialog = builder.show();
        if (!trophy.concealed() || reveal) {
            STORAGE.execute(() -> {
                var bitmap = decodeTrophyIcon(trophy.icon(reveal));
                if (bitmap == null) return;
                activity.runOnUiThread(() -> {
                    if (!dialog.isShowing() || activity.isDestroyed()) return;
                    icon.setImageBitmap(bitmap);
                    icon.setVisibility(View.VISIBLE);
                    marker.setVisibility(View.GONE);
                });
            });
        }
    }

    private static android.graphics.Bitmap decodeTrophyIcon(byte[] bytes) {
        if (bytes == null) return null;
        try {
            var opts = new android.graphics.BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
            if (opts.outWidth < 1 || opts.outHeight < 1 || opts.outWidth > 1024 || opts.outHeight > 1024) return null;
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = 1;
            while (Math.max(opts.outWidth, opts.outHeight) / opts.inSampleSize > 192) opts.inSampleSize *= 2;
            return android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    boolean showingPlaytime() { return tab == 3; }

    private void openSettings(String action) {
        try {
            activity.startActivity(new Intent(action));
        } catch (android.content.ActivityNotFoundException error) {
            report("That Android settings screen is unavailable.");
        }
    }

    private void scanResults() {
        run("Scanning folders.", files::scan, result -> {
            libraryChanged.run();
            List<LibraryFiles.Item> items = result.items();
            String summary = items.size() + (items.size() == 1 ? " item found" : " items found")
                    + (result.inaccessible() == 0 ? "" : " · " + result.inaccessible() + " locations unavailable")
                    + (result.health().pending() == 0 ? "" : "\n" + activity.getResources().getQuantityString(
                            R.plurals.library_pending_locations, result.health().pending(), result.health().pending()));
            report(summary);
            if (items.isEmpty()) notice("Refresh library", summary);
            else new ReviewSheet.Builder(activity).setTitle("Refresh results")
                    .setAdapter(SettingsReviewUi.rows(activity, items.stream().map(LibraryFiles.Item::description).toArray(String[]::new)), null)
                    .setNegativeButton("Done", null).show();
        });
    }

    private void findDuplicates() {
        run("Comparing files…", () -> files.duplicates(files.scan().items()), matches -> {
            report("");
            if (matches.isEmpty()) {
                notice("Find duplicate files", "No removable identical copies were found in your folders.");
                return;
            }
            String[] labels = matches.stream().map(match -> location(match.copy()) + "  ·  "
                    + Formatter.formatFileSize(activity, match.copy().size())).toArray(String[]::new);
            new ReviewSheet.Builder(activity).setTitle("Review duplicate files")
                    .setAdapter(SettingsReviewUi.rows(activity, labels), (dialog, index) -> {
                        LibraryFiles.Duplicate match = matches.get(index);
                        new ReviewSheet.Builder(activity).setTitle("Remove duplicate?")
                                .setView(SettingsReviewUi.message(activity, "Remove only the reviewed copy", "Remove " + location(match.copy()) + "\n\nKeep " + location(match.keep())))
                                .setNegativeButton("Cancel", null).setPositiveButton("Remove copy", (confirm, which) ->
                                        run("Verifying both files…", () -> {
                                            files.deleteDuplicate(match);
                                            return "Duplicate removed.";
                                        }, message -> {
                                            libraryChanged.run();
                                            report(message);
                                        })).show();
                    }).setNegativeButton("Cancel", null).show();
        });
    }

    private String location(LibraryFiles.Item item) {
        return android.provider.DocumentsContract.getDocumentId(item.uri());
    }

    private void selectMove() {
        run("Looking for movable files…", () -> files.scan().items().stream()
                .filter(item -> !item.directory() && files.writable(item)).collect(Collectors.toList()), items -> {
            report("");
            if (items.isEmpty()) {
                new ReviewSheet.Builder(activity).setTitle("Move a PKG or APK")
                        .setMessage("Browsing uses read-only folder access. Moving an original file needs explicit write access to its source folder. Vita3K folders remain read-only.")
                        .setItems(new String[]{"Grant write access to a game folder","Grant write access to a build folder"},(d,i)->{
                            picking=i==0?LibraryFiles.Kind.GAME:LibraryFiles.Kind.BUILD;
                            primary=false;writableRoot=true;pickTree(ROOT);
                        }).setNegativeButton("Cancel",null).show();
                return;
            }
            new ReviewSheet.Builder(activity).setTitle("Move a PKG or APK")
                    .setAdapter(SettingsReviewUi.rows(activity, items.stream().map(this::location).toArray(String[]::new)), (dialog, index) -> {
                        moving = items.get(index).uri();
                        pickTree(MOVE);
                    }).setNegativeButton("Cancel", null).show();
        });
    }

    void chooseRoot(LibraryFiles.Kind kind, boolean makePrimary) {
        picking = kind;
        primary = makePrimary;writableRoot=false;
        pickTree(ROOT);
    }

    private void pickTree(int request) { openPicker(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), request); }

    private void openPicker(Intent intent, int request) {
        if (busy) return;
        try {
            int access=READ|((request==MOVE||request==ROOT&&writableRoot)?WRITE:0);
            activity.startActivityForResult(intent.addFlags(access|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),request);
        } catch (android.content.ActivityNotFoundException error) {
            report("No Android file picker is available.");
        }
    }

    // Persist the provider's actual grant flags. Scanning needs read access, and moving a file also needs write access.
    boolean result(int request, int result, Intent intent) {
        if (achievementSound.result(request, result, intent)) return true;
        if(request==TROPHY_IMPORT_FILE||request==TROPHY_EXPORT_FILE)return trophyFileResult(request,result,intent);
        if (request == RELINK) return relinkResult(result, intent);
        if (request < ROOT || request > MOVE) return false;
        if (result != Activity.RESULT_OK || intent == null || intent.getData() == null) return true;
        Uri uri = intent.getData();
        boolean write=request==MOVE||request==ROOT&&writableRoot;
        int granted=intent.getFlags()&(READ|(write?WRITE:0));
        if ((granted & READ) == 0 || write && (granted & WRITE) == 0) {
            report("The selected location did not grant the required access.");
            return true;
        }
        if (request == IMPORT_FILE || request == IMPORT_FOLDER) {
            run("Checking Vita game source…", () -> {
                LibraryFiles.Item item = files.inspect(uri);
                activity.getContentResolver().takePersistableUriPermission(uri, granted);
                if (request == IMPORT_FOLDER) {
                    Game game = files.inspectBuildSource(uri, true);
                    files.addReviewed(java.util.List.of(new LibraryFiles.Discovery(item, game)));
                } else files.addImport(uri);
                return item;
            }, item -> {
                libraryChanged.run();
                report(item.description() + " linked.");
                notice("Game source linked", item.description() + "\n\nPlay requires a compatible native Android build.");
            });
            return true;
        }
        if(write&&files.overlapsVita3k(LibraryFiles.treeDocument(uri))){
            writableRoot=false;report("Choose a separate writable folder. Linked emulator originals stay read-only.");return true;
        }
        try {
            activity.getContentResolver().takePersistableUriPermission(uri, granted);
        } catch (SecurityException error) {
            report("Android did not grant lasting access to this location.");
            return true;
        }
        if (request == ROOT && picking != null) {
            files.addFolder(picking, uri, primary);
            libraryChanged.run();
            picking = null;writableRoot=false;
            message = "Folder registered.";
            redraw.run();
        } else if (request == MOVE && moving != null) {
            Uri source = moving;
            moving = null;
            new ReviewSheet.Builder(activity).setTitle("Move selected file?")
                    .setView(SettingsReviewUi.message(activity, "Review destination", "Destination: " + LibraryFiles.path(uri)
                            + "\nThe original is removed after the copy is verified."))
                    .setNegativeButton("Cancel", null).setPositiveButton("Move", (dialog, which) ->
                            run("Copying and verifying…", () -> {
                                LibraryFiles.Item item = files.scan().items().stream().filter(file -> file.uri().equals(source))
                                        .findFirst().orElseThrow(() -> new IOException("The source is no longer available."));
                                return files.move(item, uri);
                            }, removed -> {
                                libraryChanged.run();
                                report(removed ? "File moved." : "Copy verified. The original could not be removed.");
                            }))
                    .show();
        }
        return true;
    }

    // Serialize storage operations off the UI thread and send results back only while the owning activity is alive.
    private <T> void run(String progress, Callable<T> work, Consumer<T> done) {
        if (busy) return;
        busy = true;
        report(progress);
        STORAGE.execute(() -> {
            try {
                T result = work.call();
                activity.runOnUiThread(() -> {
                    busy = false;
                    if (!activity.isFinishing() && !activity.isDestroyed()) done.accept(result);
                });
            } catch (Exception error) {
                activity.runOnUiThread(() -> {
                    busy = false;
                    if (!activity.isFinishing() && !activity.isDestroyed()) {
                        report(error instanceof IOException && error.getMessage() != null
                                ? error.getMessage() : "The selected file or folder could not be accessed.");
                    }
                });
            }
        });
    }

    private void report(String value) {
        message = value;
        if (feedback != null && feedback.isAttachedToWindow()) {
            feedback.setText(value);
            feedback.setVisibility(value.isEmpty() ? View.GONE : View.VISIBLE);
        } else status.accept(value);
    }

    private void notice(String title, String summary) {
        new ReviewSheet.Builder(activity).setTitle(title).setMessage(summary).setPositiveButton("OK", null).show();
    }

    private LinearLayout group(LinearLayout parent) {
        if (parent instanceof SettingsSurface.Pane p) return p.ui.group(parent,null);
        LinearLayout panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(8), dp(8), dp(8), dp(8));
        var card = shape(PANEL, OUTLINE);
        card.setCornerRadius(dp(LauncherVisualStyle.PANEL_RADIUS_DP));
        panel.setBackground(card);
        LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(-1, -2);
        slot.topMargin = dp(8);
        slot.bottomMargin = dp(12);
        parent.addView(panel, slot);
        return panel;
    }

    private TextView row(LinearLayout panel, String icon, String title, String description, String trailing, Runnable action) {
        if (panel instanceof SettingsSurface.Pane p && action != null) {
            boolean chevron = trailing.equals(">") || trailing.equals("›");
            String readout = chevron ? "" : trailing;
            if (title.equals("Scan at startup") || (icon.isEmpty() && !title.equals("Notification settings")
                    && !title.equals("Trophy sounds"))) readout = description;
            var item = p.ui.row(panel,title,readout,description,action);
            item.setTag("library.setting." + title);
            return item;
        }
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int inset = LauncherVisualStyle.rowInset(activity.getResources().getConfiguration().screenWidthDp,
                activity.launcherAccessibility().effectiveFontScale(activity.getResources().getConfiguration().fontScale));
        row.setPadding(dp(inset - 4), dp(8), dp(inset - 4), dp(8));
        row.setMinimumHeight(dp(LauncherVisualStyle.ROW_MIN_DP));
        TextView marker = text(icon, 20, FG, true);
        marker.setGravity(Gravity.CENTER);
        marker.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        marker.setBackground(shape(BrandColors.PANEL, 0));
        row.addView(marker, new LinearLayout.LayoutParams(dp(38), dp(38)));
        LinearLayout labels = new LinearLayout(activity);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPadding(dp(11), 0, dp(7), 0);
        labels.addView(text(title, 17, FG, true));
        TextView detail = text(description, 14, MUTED, false);
        labels.addView(detail);
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        TextView trailingText = trailing.isEmpty() ? null : text(trailing, 16, MUTED, true);
        if (trailingText != null) row.addView(trailingText);
        if (action != null) {
            row.setFocusable(true);
            row.setScreenReaderFocusable(true);
            row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            row.setTag("library.setting." + title);
            labels.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            if (trailingText != null) trailingText.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(View host,
                        android.view.accessibility.AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setClassName(android.widget.Button.class.getName());
                    String value = detail.getText().toString();
                    String extra = trailingText == null ? "" : trailingText.getText().toString();
                    if (extra.equals(">") || extra.equals("›")) extra = "";
                    info.setContentDescription(title + (value.isBlank() ? "" : ", " + value)
                            + (extra.isBlank() ? "" : ", " + extra));
                }
            });
            row.setBackground(states(BrandColors.SURFACE));
            row.setPadding(dp(inset - 4), dp(8), dp(inset - 4), dp(8));
            row.setOnClickListener(view -> action.run());
        }
        var rowSlot = new LinearLayout.LayoutParams(-1, -2);
        rowSlot.bottomMargin = dp(4);
        panel.addView(row, rowSlot);
        return detail;
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView text = new TextView(activity);
        text.setText(value);
        text.setTextSize(activity.launcherAccessibility().textSp(size));
        text.setTextColor(activity.launcherColor(color));
        if (bold) text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        text.setLineSpacing(0f, 1.08f);
        return text;
    }

    private GradientDrawable shape(int color, int edge) {
        GradientDrawable shape = new GradientDrawable();
        var accessibility = activity.launcherAccessibility();
        shape.setColor(activity.launcherPanelColor(color));
        shape.setCornerRadius(dp(LauncherVisualStyle.CONTROL_RADIUS_DP));
        if (edge != 0) shape.setStroke(dp(edge == BrandColors.HIGHLIGHT ? accessibility.focusDp(LauncherVisualStyle.FOCUS_DP) : 1),
                activity.launcherColor(edge));
        else if (accessibility.highContrast()) shape.setStroke(dp(1), activity.launcherColor(BrandColors.OUTLINE));
        return shape;
    }

    private StateListDrawable states(int color) {
        StateListDrawable state = new StateListDrawable();
        state.addState(new int[]{android.R.attr.state_focused}, shape(BrandColors.ACCENT, BrandColors.HIGHLIGHT));
        state.addState(new int[]{android.R.attr.state_pressed}, shape(BrandColors.ACTIVE, BrandColors.HIGHLIGHT));
        state.addState(new int[0], shape(color, 0));
        return state;
    }

    private int dp(int value) { return Math.round(value * activity.getResources().getDisplayMetrics().density); }
}
