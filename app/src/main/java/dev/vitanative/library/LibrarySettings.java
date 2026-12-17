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
    private final LibraryActivity activity;
    private final LibraryFiles files;
    private final SharedPreferences build;
    private final Runnable redraw;
    private final Runnable libraryChanged;
    private final Consumer<String> status;
    private final java.util.function.Supplier<List<Game>> games;
    private int tab;
    private LibraryFiles.Kind picking;
    private boolean primary;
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
            String kind = saved.getString("library_picking");
            // Ignore picker state for folder kinds removed in newer versions.
            picking = java.util.Arrays.stream(LibraryFiles.Kind.values())
                    .filter(candidate -> candidate.name().equals(kind)).findFirst().orElse(null);
            primary = saved.getBoolean("library_primary");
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
        state.putInt("library_tab", tab);
        if (picking != null) state.putString("library_picking", picking.name());
        state.putBoolean("library_primary", primary);
        state.putParcelable("library_moving", moving);
        if (relinking != null) {
            state.putString("library_relink_kind", relinking.kind().name());
            state.putParcelable("library_relink_original", relinking.uri());
        }
    }


    void selectFolders() {
        tab = 0;
        message = "";
    }

    void show(LinearLayout parent, Runnable reset) {
        LinearLayout tabs = new LinearLayout(activity);
        parent.addView(tabs);
        for (int i = 0; i < TABS.length; i++) {
            int index = i;
            TextView item = text(TABS[i], 15, FG, true);
            item.setGravity(Gravity.CENTER);
            item.setSelected(i == tab);
            item.setBackground(states(i == tab ? BrandColors.ACCENT : PANEL));
            item.setFocusable(true);
            item.setOnClickListener(view -> {
                boolean fromController = !view.isInTouchMode();
                tab = index;
                message = "";
                redraw.run();
                View selected = activity.getWindow().getDecorView().findViewWithTag("library-tab-" + index);
                if (fromController && selected != null) selected.requestFocusFromTouch();
            });
            item.setTag("library-tab-" + index);
            LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(0, dp(44), 1);
            slot.rightMargin = dp(4);
            tabs.addView(item, slot);
        }
        feedback = text(message, 14, MUTED, false);
        feedback.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        feedback.setPadding(0, dp(5), 0, dp(4));
        feedback.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
        parent.addView(feedback);
        switch (tab) {
            case 0 -> folders(parent);
            case 1 -> builds(parent);
            case 2 -> space(parent);
            case 3 -> playtime(parent);
            case 4 -> reset.run();
        }
    }

    private void folders(LinearLayout parent) {
        LinearLayout storage = group(parent);
        nativeStorageRow(storage);

        LinearLayout sources = group(parent);
        sectionHeading(sources, "Source folders");
        for (LibraryFiles.Kind kind : LibraryFiles.Kind.values()) {
            Uri uri = files.primary(kind);
            row(sources, "▣", sourceLabel(kind), uri == null ? folderPurpose(kind) : "Default: " + LibraryFiles.path(uri),
                    "›", () -> chooseRoot(kind, true));
        }
        row(sources, "+", "Link game files", "Link one Vita PKG or extracted game folder.",
                "›", this::linkGameFiles);
        row(sources, "▣", "Manage linked folders", "Add, replace or disconnect manually linked locations.",
                "›", this::listFolders);

        LinearLayout refresh = group(parent);
        row(refresh, "↻", "Refresh library", "Scan linked sources again. Does not rebuild games.",
                "›", this::scanResults);
    }

    private void sectionHeading(LinearLayout panel, String label) {
        TextView heading = text(label, 16, FG, true);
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
        new AlertDialog.Builder(activity).setTitle("Add another folder").setItems(labels,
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
        new AlertDialog.Builder(activity).setTitle("Manage linked folders").setItems(options, (dialog, index) -> {
            if (index == 0) {
                addFolder();
                return;
            }
            LibraryFiles.Folder folder = folders.get(index - 1);
            new AlertDialog.Builder(activity).setTitle(R.string.folder_relink_manage_title)
                    .setMessage(visibleFolderPath(folder.uri()))
                    .setNeutralButton("Disconnect", (confirm, button) -> disconnectFolder(folder))
                    .setNegativeButton(R.string.cancel, (confirm, button) -> listFolders())
                    .setPositiveButton(R.string.folder_relink_pick, (confirm, button) -> pickRelink(folder)).show();
        }).setNegativeButton("Done", null).show();
    }

    private String visibleFolderPath(Uri uri) {
        try { return LibraryFiles.path(uri); }
        catch (RuntimeException unavailable) { return activity.getString(R.string.folder_relink_unreadable); }
    }

    private void disconnectFolder(LibraryFiles.Folder folder) {
        new AlertDialog.Builder(activity).setTitle("Disconnect folder?")
                .setMessage(visibleFolderPath(folder.uri()) + "\nOnly the library link will be removed. No files will be deleted.")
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
            new AlertDialog.Builder(activity).setTitle(R.string.folder_relink_pick)
                    .setMessage(activity.getString(R.string.folder_relink_review, sourceLabel(old.kind()),
                            visibleFolderPath(old.uri()), visibleFolderPath(replacement)))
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

    private void toggleBuildAlerts(boolean optedIn, boolean available) {
        if (optedIn && !available) {
            new AlertDialog.Builder(activity).setTitle(R.string.build_alerts_title)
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
        boolean charging = build.getBoolean("charging", false);
        boolean scheduled = build.getBoolean("overnight", false);
        int start = build.getInt("start", 23 * 60);
        int end = build.getInt("end", 7 * 60);
        row(schedule, "⚡", "Start builds only while charging",
                "Unplugging does not pause a build that has already started.",
                state("charging"), () -> toggle("charging"));
        String hours = start == end ? "All day (start and end are the same)"
                : formatBuildTime(start) + "–" + formatBuildTime(end);
        row(schedule, "◷", "Build schedule", scheduled ? hours : "No time restriction.",
                state("overnight"), () -> toggle("overnight"));
        if (scheduled) {
            timeRow(schedule, "Start time", "start", start);
            timeRow(schedule, "End time", "end", end);
        }
        if (charging && scheduled) {
            TextView note = text("Both rules must be met before a build starts.", 14, MUTED, false);
            note.setPadding(dp(9), dp(4), dp(9), dp(8));
            schedule.addView(note);
        }

        LinearLayout alerts = group(parent);
        boolean optedIn = build.getBoolean(BuildResultNotifications.PREFERENCE, false);
        boolean available = BuildResultNotifications.available(activity);
        int alertState = !optedIn ? R.string.build_alerts_off
                : available ? R.string.build_alerts_on : R.string.build_alerts_blocked;
        row(alerts, "?", activity.getString(R.string.build_alerts_title),
                activity.getString(R.string.build_alerts_description), activity.getString(alertState),
                () -> toggleBuildAlerts(optedIn, available));

        LinearLayout queue = group(parent);
        TextView summary = row(queue, "ⓘ", "Build queue", AndroidBuildService.queueSummary(), "", null);
        row(queue, "?", "Review interrupted builds", "Check interrupted builds and choose inputs again.",
                ">", () -> AndroidBuildService.showInterrupted(activity));
        Runnable update = new Runnable() {
            @Override public void run() {
                if (!summary.isAttachedToWindow()) return;
                if (summary.getWindowVisibility() == View.VISIBLE) {
                    String label = AndroidBuildService.queueSummary();
                    if (!label.contentEquals(summary.getText())) summary.setText(label);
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
        var format = DateFormat.getTimeFormat(activity);
        format.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        return format.format(new java.util.Date(minutes * 60_000L));
    }

    private void timeRow(LinearLayout panel, String label, String key, int value) {
        row(panel, "◷", label, formatBuildTime(value), "›",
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
                () -> new FreeSpaceCleanup(activity).catalog(), catalog -> {
            report("");
            Map<String, String> names = new java.util.HashMap<>();
            for (Game game : games.get()) names.putIfAbsent(game.titleId(), game.name());
            var items = catalog.items().stream()
                    .filter(item -> selectedTitle == null || selectedTitle.equals(item.title())).collect(Collectors.toList());
            String title = selectedTitle == null ? "Temporary files and caches"
                    : names.getOrDefault(selectedTitle, selectedTitle) + " temporary files and caches";
            String safe = "Games, DLC, saves and backups, trophies, firmware, and playable builds are not removed.";
            String held = catalog.protectedScratch() > 0
                    ? "\n\nCurrent or unverified build workspaces are left untouched. A tablet restart can make a recorded interrupted build eligible."
                    : "";
            String unavailable = catalog.unavailable() > 0
                    ? "\n\nSome items could not be measured and were left untouched." : "";
            if (items.isEmpty()) {
                new AlertDialog.Builder(activity).setTitle(title)
                        .setMessage("No eligible temporary files or caches." + held + unavailable)
                        .setPositiveButton("Close", null).show();
                return;
            }
            String[] labels = items.stream().map(item -> cleanupLabel(item, names) + "\n"
                    + Formatter.formatFileSize(activity, item.bytes()) + " estimated").toArray(String[]::new);
            new AlertDialog.Builder(activity).setTitle(title)
                    .setItems(labels, (dialog, which) -> confirmCleanup(selectedTitle,
                            List.of(items.get(which)), cleanupLabel(items.get(which), names), safe))
                    .setNeutralButton("Delete all listed", (dialog, which) -> confirmCleanup(selectedTitle,
                            items, null, safe + held + unavailable))
                    .setNegativeButton("Close", null).show();
        });
    }

    private static String cleanupLabel(FreeSpaceFiles.Item item, Map<String, String> names) {
        if (item.kind() == FreeSpaceFiles.Kind.COMPILER) return "Shared compiler cache (all games)";
        String game = names.getOrDefault(item.title(), item.title()) + " (" + item.title() + ")";
        String label = switch (item.kind()) {
            case GRAPHICS -> "Graphics cache";
            case GENERATION -> "Game code generation cache";
            case STOCK_TEMP -> "Interrupted build workspace " + item.name().substring(".build-".length());
            case PATCH_TEMP -> "Interrupted patch workspace " + item.name().substring(".patch-build-".length());
            case COMPILER -> "Shared compiler cache";
        };
        return game + " · " + label;
    }

    private static String cleanupConsequence(FreeSpaceFiles.Kind kind) {
        return switch (kind) {
            case STOCK_TEMP, PATCH_TEMP ->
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
        new AlertDialog.Builder(activity)
                .setTitle(label == null ? "Delete all listed items?" : "Delete " + label + "?")
                .setMessage(prompt).setNegativeButton("Keep files", null)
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
                            new AlertDialog.Builder(activity).setTitle("Free Space cleanup").setMessage(message)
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
        new AlertDialog.Builder(activity).setTitle("Link game files")
                .setItems(new String[]{"Choose PKG", "Choose extracted folder"}, (dialog, which) -> {
                    if (which == 0) openPicker(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), IMPORT_FILE);
                    else pickTree(IMPORT_FOLDER);
                }).setNegativeButton("Cancel", null).show();
    }

    private void nativeStorageRow(LinearLayout panel) {
        VitaNativeStorage storage = new VitaNativeStorage(activity);
        row(panel, "▣", activity.getString(R.string.native_storage_title), activity.nativeLocationLabel(storage),
                "›", activity::openNativeStorage);
    }

    private void playtime(LinearLayout parent) {
        LinearLayout panel = group(parent);
        row(panel, "★", "Achievements", "Browse locked and unlocked trophies by game.", "›",
                this::chooseAchievementGame);
        row(panel, "♪", "Achievement sound", "Choose, preview or mute the unlock cue for this profile.", "›",
                achievementSound::show);
        String trophySetup = Vita3kSetupTrophies.status(activity);
        if (!trophySetup.isEmpty()) row(panel, "", "Setup trophy import", trophySetup, "", null);
        if (!LibraryPlaytime.hasAccess(activity)) {
            row(panel, "◷", "Include standalone games", "Allow Android usage access to count standalone game sessions.", "›",
                    () -> openSettings(Settings.ACTION_USAGE_ACCESS_SETTINGS));
        }
        List<Game> catalog = games.get();
        Map<Game, Long> totals = LibraryPlaytime.recent(activity, catalog);
        long total = totals.values().stream().mapToLong(Long::longValue).sum();
        long played = totals.values().stream().filter(time -> time > 0).count();
        row(panel, "◷", "Last 7 days", total == 0 ? "No playtime recorded yet."
                : LibraryPlaytime.format(total) + " across " + played + (played == 1 ? " game" : " games"), "", null);
        catalog.stream().filter(game -> totals.getOrDefault(game, 0L) > 0)
                .sorted(java.util.Comparator.comparingLong((Game game) -> totals.get(game)).reversed())
                .forEach(game -> row(panel, "◷", game.name(), LibraryPlaytime.format(totals.get(game)), "", null));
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
        list.setBackgroundColor(PANEL);
        var dialog = new AlertDialog.Builder(activity).setTitle("Achievements · " + profile.name())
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
                row.label.setText(label + "\n" + (summary == null ? "Reading local progress…" : summary));
                var cover = activity.trophyCover(game);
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
                                row.label.setText(label + "\n" + summaryText);
                        });
                    });
                });
                return row;
            }
        });
        list.setOnItemClickListener((parent, row, index, id) -> {
            dialog.dismiss();
            Game game = catalog.get(index);
            run("Reading local trophies.", () -> TrophyProgress.achievements(activity, game.titleId(), profile.id()),
                    trophies -> { report(""); showAchievements(game, trophies); });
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
            var placement = new LinearLayout.LayoutParams(0, -2, 1);
            placement.setMarginStart(dp(12));
            addView(label, placement);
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
        scroll.setBackgroundColor(PANEL);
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
                .filter(set -> set.matches(Vita3kTrophyMerge.SET)).distinct().sorted().toList();
        if (sets.isEmpty()) {
            notice("Import Vita3K trophies", "Build or import the matching game's local trophy definitions first.");
            return;
        }
        if (sets.size() == 1) {
            previewTrophyImport(game, profile, sets.get(0));
            return;
        }
        new AlertDialog.Builder(activity).setTitle("Choose the trophy set to import")
                .setItems(sets.toArray(String[]::new), (d, i) -> previewTrophyImport(game, profile, sets.get(i)))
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
                    var confirm = new AlertDialog.Builder(activity).setTitle("Review trophy import · " + set)
                            .setMessage(message).setNegativeButton("Cancel", null);
                    if (result.changed()) confirm.setPositiveButton("Import trophies", (dialog, which) ->
                            run("Importing the reviewed trophies.", () -> Vita3kTrophyImport.commit(activity, preview, () -> {
                                if (Thread.currentThread().isInterrupted() || activity.isFinishing() || activity.isDestroyed())
                                    throw new IOException("Trophy import cancelled.");
                            }), committed -> {
                                report(committed.added() + " trophies imported; " + committed.earlierDates() + " earlier dates saved.");
                                run("Reading local trophies.", () -> TrophyProgress.achievements(activity, game.titleId(), profile.id()),
                                        trophies -> showAchievements(game, trophies));
                            }));
                    else confirm.setPositiveButton("Done", null);
                    confirm.show();
                });
    }
    private void showAchievements(Game game, TrophyCatalog.View view) {
        var scroll = trophyPage();
        var body = trophyBody(scroll);
        var cover = activity.trophyCover(game);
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
        var list = new android.widget.ListView(activity);
        var dialog = new AlertDialog.Builder(activity).setTitle(game.name() + " · Trophies")
                .setNeutralButton("Games", (d, which) -> chooseAchievementGame())
                .setPositiveButton("Close", null);
        var linked = new UserProfiles(activity).active();
        if (linked.vita3kFolder() != null) dialog.setNegativeButton("Import Vita3K trophies",
                (d, which) -> chooseTrophyImport(game, view, linked));
        if (total == 0) {
            dialog.setView(scroll).show();
            return;
        }
        // Use Android's recycling list so full catalogs do not allocate every row or decode every icon.
        list.addHeaderView(bodyForHeader(scroll, body), null, false);
        list.setBackgroundColor(PANEL);
        // Cache is scoped to this dialog, and keys identify the exact trophy set and ID.
        var icons = new android.util.LruCache<String, android.graphics.Bitmap>(2 * 1024 * 1024) {
            @Override protected int sizeOf(String key, android.graphics.Bitmap icon) { return icon.getByteCount(); }
        };
        list.setAdapter(new android.widget.BaseAdapter() {
            @Override public int getCount() { return total; }
            @Override public TrophyCatalog.Trophy getItem(int position) { return view.trophies().get(position); }
            @Override public long getItemId(int position) { return position; }
            @Override public View getView(int position, View reuse, android.view.ViewGroup parent) {
                var trophy = getItem(position);
                TrophyRow row = reuse instanceof TrophyRow existing ? existing : new TrophyRow();
                String key = trophy.set() + ":" + trophy.id();
                row.setTag(key);
                row.label.setText(trophy.name() + "\n" + trophyStatus(trophy));
                row.badge.setText(trophyMarker(trophy));
                var cached = trophy.concealed() ? null : icons.get(key);
                row.showIcon(cached);
                if (!trophy.concealed() && cached == null) TROPHY_ICONS.execute(() -> {
                    var image = icons.get(key);
                    if (image == null) {
                        image = decodeTrophyIcon(trophy.icon(false));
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
        });
        var shown = dialog.setView(list).create();
        list.setOnItemClickListener((parent, row, position, id) -> {
            if (position == 0) return;
            shown.dismiss();
            showTrophy(game, view, view.trophies().get(position - 1), false);
        });
        shown.show();
    }

    private View bodyForHeader(ScrollView scroll, LinearLayout body) {
        scroll.removeView(body);
        return body;
    }

    private static String trophyStatus(TrophyCatalog.Trophy trophy) {
        return trophy.state().label + (trophy.grade().isEmpty() ? "" : " · " + trophy.grade());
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
        var builder = new AlertDialog.Builder(activity).setTitle(trophy.name(reveal)).setView(scroll)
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
            else new AlertDialog.Builder(activity).setTitle("Refresh results")
                    .setItems(items.stream().map(LibraryFiles.Item::description).toArray(String[]::new), null)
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
            new AlertDialog.Builder(activity).setTitle("Review duplicate files")
                    .setItems(labels, (dialog, index) -> {
                        LibraryFiles.Duplicate match = matches.get(index);
                        new AlertDialog.Builder(activity).setTitle("Remove duplicate?")
                                .setMessage("Remove " + location(match.copy()) + "\n\nKeep " + location(match.keep()))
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
                notice("Move a PKG or APK", "Add a writable game or build folder and scan for PKGs or APKs.");
                return;
            }
            new AlertDialog.Builder(activity).setTitle("Move a PKG or APK")
                    .setItems(items.stream().map(this::location).toArray(String[]::new), (dialog, index) -> {
                        moving = items.get(index).uri();
                        pickTree(MOVE);
                    }).setNegativeButton("Cancel", null).show();
        });
    }

    void chooseRoot(LibraryFiles.Kind kind, boolean makePrimary) {
        picking = kind;
        primary = makePrimary;
        pickTree(ROOT);
    }

    private void pickTree(int request) { openPicker(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), request); }

    private void openPicker(Intent intent, int request) {
        if (busy) return;
        try {
            activity.startActivityForResult(intent.addFlags(READ | WRITE | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), request);
        } catch (android.content.ActivityNotFoundException error) {
            report("No Android file picker is available.");
        }
    }

    // Persist the provider's actual grant flags. Scanning needs read access, and moving a file also needs write access.
    boolean result(int request, int result, Intent intent) {
        if (achievementSound.result(request, result, intent)) return true;
        if (request == RELINK) return relinkResult(result, intent);
        if (request < ROOT || request > MOVE) return false;
        if (result != Activity.RESULT_OK || intent == null || intent.getData() == null) return true;
        Uri uri = intent.getData();
        int granted = intent.getFlags() & (READ | WRITE);
        if ((granted & READ) == 0 || request == MOVE && (granted & WRITE) == 0) {
            report("The selected location did not grant the required access.");
            return true;
        }
        if (request == IMPORT_FILE || request == IMPORT_FOLDER) {
            run("Checking Vita game source…", () -> {
                LibraryFiles.Item item = files.inspect(uri);
                activity.getContentResolver().takePersistableUriPermission(uri, granted);
                files.addImport(uri);
                return item;
            }, item -> {
                libraryChanged.run();
                report(item.description() + " linked.");
                notice("Game source linked", item.description() + "\n\nPlay requires a compatible native Android build.");
            });
            return true;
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
            picking = null;
            message = "Folder registered.";
            redraw.run();
        } else if (request == MOVE && moving != null) {
            Uri source = moving;
            moving = null;
            new AlertDialog.Builder(activity).setTitle("Move selected file?")
                    .setMessage("Destination: " + LibraryFiles.path(uri)
                            + "\nThe original is removed after the copy is verified.")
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
        new AlertDialog.Builder(activity).setTitle(title).setMessage(summary).setPositiveButton("OK", null).show();
    }

    private LinearLayout group(LinearLayout parent) {
        LinearLayout panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(7), dp(5), dp(7), dp(5));
        panel.setBackground(shape(PANEL, OUTLINE));
        LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(-1, -2);
        slot.topMargin = dp(8);
        slot.bottomMargin = dp(12);
        parent.addView(panel, slot);
        return panel;
    }

    private TextView row(LinearLayout panel, String icon, String title, String description, String trailing, Runnable action) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(9), dp(9), dp(9), dp(9));
        TextView marker = text(icon, 20, FG, true);
        marker.setGravity(Gravity.CENTER);
        marker.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        marker.setBackground(shape(BrandColors.OUTLINE, 0));
        row.addView(marker, new LinearLayout.LayoutParams(dp(38), dp(38)));
        LinearLayout labels = new LinearLayout(activity);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPadding(dp(11), 0, dp(7), 0);
        labels.addView(text(title, 17, FG, true));
        TextView detail = text(description, 14, MUTED, false);
        labels.addView(detail);
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        if (!trailing.isEmpty()) row.addView(text(trailing, 16, MUTED, true));
        if (action != null) {
            row.setFocusable(true);
            row.setBackground(states(PANEL));
            row.setOnClickListener(view -> action.run());
        }
        panel.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return detail;
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView text = new TextView(activity);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        if (bold) text.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return text;
    }

    private GradientDrawable shape(int color, int edge) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(12));
        if (edge != 0) shape.setStroke(dp(1), edge);
        return shape;
    }

    private StateListDrawable states(int color) {
        StateListDrawable state = new StateListDrawable();
        state.addState(new int[]{android.R.attr.state_focused}, shape(BrandColors.ACCENT, BrandColors.HIGHLIGHT));
        state.addState(new int[]{android.R.attr.state_pressed}, shape(BrandColors.ACCENT, 0));
        state.addState(new int[0], shape(color, 0));
        return state;
    }

    private int dp(int value) { return Math.round(value * activity.getResources().getDisplayMetrics().density); }
}
