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
    private static final int ROOT = 30, IMPORT_FILE = 31, IMPORT_FOLDER = 32, MOVE = 33;
    private static final int READ = Intent.FLAG_GRANT_READ_URI_PERMISSION;
    private static final int WRITE = Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    private static final int PANEL = BrandColors.PANEL;
    private static final int OUTLINE = BrandColors.OUTLINE;
    private static final int FG = BrandColors.TEXT;
    private static final int MUTED = BrandColors.SUBTLE;
    private static final ExecutorService STORAGE = Executors.newSingleThreadExecutor();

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
    private TextView feedback;
    private String message = "";
    private boolean busy;

    LibrarySettings(LibraryActivity activity, Bundle saved, Runnable redraw, Runnable libraryChanged, Consumer<String> status,
                    java.util.function.Supplier<List<Game>> games) {
        this.activity = activity;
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
        }
    }

    void save(Bundle state) {
        state.putInt("library_tab", tab);
        if (picking != null) state.putString("library_picking", picking.name());
        state.putBoolean("library_primary", primary);
        state.putParcelable("library_moving", moving);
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
        row(sources, "▣", "Manage linked folders", "Add or disconnect manually linked locations.",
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
            options[i + 1] = sourceLabel(folder.kind()) + "\n" + LibraryFiles.path(folder.uri())
                    + (folder.uri().equals(files.primary(folder.kind())) ? " · Default" : "");
        }
        new AlertDialog.Builder(activity).setTitle("Manage linked folders").setItems(options, (dialog, index) -> {
            if (index == 0) {
                addFolder();
                return;
            }
            LibraryFiles.Folder folder = folders.get(index - 1);
            new AlertDialog.Builder(activity).setTitle("Disconnect folder?")
                    .setMessage(LibraryFiles.path(folder.uri()) + "\nOnly the library link will be removed. No files will be deleted.")
                    .setNegativeButton("Cancel", (confirm, button) -> listFolders())
                    .setPositiveButton("Disconnect", (confirm, button) -> {
                        files.removeFolder(folder);
                        libraryChanged.run();
                        report("Folder disconnected. No files were deleted.");
                        redraw.run();
                    }).show();
        }).setNegativeButton("Done", null).show();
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

        LinearLayout queue = group(parent);
        TextView summary = row(queue, "ⓘ", "Build queue", AndroidBuildService.queueSummary(), "", null);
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

        LinearLayout tools = group(parent);
        sectionHeading(tools, "File tools");
        row(tools, "≡", "Find duplicate files", "Review identical PKGs and APKs before removing a copy.", "›",
                this::findDuplicates);
        row(tools, "↔", "Move a PKG or APK", "Copy to another folder and verify before removing the original.", "›",
                this::selectMove);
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
        String[] labels = catalog.stream().map(game -> game.name() + " · " + game.titleId()).toArray(String[]::new);
        new AlertDialog.Builder(activity).setTitle("Achievements · " + profile.name())
                .setItems(labels, (dialog, index) -> {
                    Game game = catalog.get(index);
                    run("Reading local trophies.", () -> TrophyProgress.achievements(activity, game.titleId(), profile.id()),
                            trophies -> {
                                report("");
                                showAchievements(game, trophies);
                            });
                }).setNegativeButton("Close", null).show();
    }

    private void showAchievements(Game game, TrophyCatalog.View view) {
        var dialog = new AlertDialog.Builder(activity)
                .setNeutralButton("Games", (d, which) -> chooseAchievementGame())
                .setPositiveButton("Close", null);
        if (view.trophies().isEmpty()) {
            dialog.setTitle(game.name() + " · Achievements")
                    .setMessage("No local trophy data is available for this game. Achievements are read from a compatible hosted game’s files, not from standalone apps or PSN.").show();
            return;
        }
        long unlocked = view.trophies().stream().filter(trophy -> trophy.state() == TrophyCatalog.State.UNLOCKED).count();
        String status = view.partial() ? unlocked + " unlocked · Partial data"
                : unlocked + " of " + view.trophies().size() + " unlocked";
        String[] labels = view.trophies().stream().map(trophy -> trophy.name() + "\n" + trophy.state().label
                + (trophy.grade().isEmpty() ? "" : " · " + trophy.grade())).toArray(String[]::new);
        dialog.setTitle(game.name() + " · " + status)
                .setItems(labels, (d, which) -> {
                    var trophy = view.trophies().get(which);
                    new AlertDialog.Builder(activity).setTitle(trophy.name())
                            .setMessage(trophy.state().label + " · " + trophy.set()
                                    + (trophy.detail().isEmpty() ? "" : "\n\n" + trophy.detail()))
                            .setPositiveButton("Back to trophies", (details, button) -> showAchievements(game, view)).show();
                }).show();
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
                    + (result.inaccessible() == 0 ? "" : " · " + result.inaccessible() + " locations unavailable");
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
