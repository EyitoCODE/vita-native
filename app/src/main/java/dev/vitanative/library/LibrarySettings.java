package dev.vitanative.library;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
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
            moving = saved.getParcelable("library_moving", Uri.class);
        }
    }

    void save(Bundle state) {
        state.putInt("library_tab", tab);
        if (picking != null) state.putString("library_picking", picking.name());
        state.putBoolean("library_primary", primary);
        state.putParcelable("library_moving", moving);
    }


    void show(LinearLayout parent, Runnable existingSettings, Runnable reset) {
        android.widget.HorizontalScrollView rail = new android.widget.HorizontalScrollView(activity);
        rail.setHorizontalScrollBarEnabled(false);
        LinearLayout tabs = new LinearLayout(activity);
        rail.addView(tabs);
        parent.addView(rail);
        for (int i = 0; i < TABS.length; i++) {
            int index = i;
            android.widget.Button item = VitaUi.chip(activity, TABS[i], i == tab);
            item.setTextSize(13);
            item.setMinHeight(dp(36));
            item.setMinimumHeight(dp(36));
            item.setOnClickListener(view -> {
                boolean fromController = !view.isInTouchMode();
                tab = index;
                message = "";
                redraw.run();
                View selected = activity.getWindow().getDecorView().findViewWithTag("library-tab-" + index);
                if (fromController && selected != null) selected.requestFocusFromTouch();
            });
            item.setTag("library-tab-" + index);
            LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(-2, dp(36));
            slot.rightMargin = dp(6);
            tabs.addView(item, slot);
        }
        feedback = text(message, 14, MUTED, false);
        feedback.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        feedback.setPadding(0, dp(5), 0, dp(4));
        feedback.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
        parent.addView(feedback);
        switch (tab) {
            case 0 -> folders(parent, existingSettings);
            case 1 -> builds(parent);
            case 2 -> space(parent);
            case 3 -> playtime(parent);
            case 4 -> reset.run();
        }
    }

    private void folders(LinearLayout parent, Runnable existingSettings) {
        LinearLayout panel = group(parent);
        nativeStorageRow(panel);
        for (LibraryFiles.Kind kind : LibraryFiles.Kind.values()) {
            Uri uri = files.primary(kind);
            row(panel, R.drawable.vn_folder, kind.label, uri == null ? folderPurpose(kind) : LibraryFiles.path(uri),
                    "›", () -> chooseRoot(kind, true));
        }
        row(panel, R.drawable.vn_add, "Add folder", "Register another location on internal storage or an SD card.",
                "›", () -> {
                    LibraryFiles.Kind[] kinds = LibraryFiles.Kind.values();
                    String[] labels = java.util.Arrays.stream(kinds).map(kind -> kind.label).toArray(String[]::new);
                    new AlertDialog.Builder(activity).setTitle("Add folder").setItems(labels,
                            (dialog, index) -> chooseRoot(kinds[index], false)).setNegativeButton("Cancel", null).show();
                });
        row(panel, R.drawable.vn_folder, "Folders", "View or disconnect registered folders.", "›", this::listFolders);
        row(panel, R.drawable.vn_refresh, "Rescan", "Read game and build folders again.", "›", () -> scanResults(null, null));
        row(panel, R.drawable.vn_search, "Rescan a game", "Find source files for one title.", "›", this::pickGameToScan);
        existingSettings.run();
    }

    private String folderPurpose(LibraryFiles.Kind kind) {
        return switch (kind) {
            case GAME -> "Find Vita PKGs and extracted game folders.";
            case DLC -> "Find decrypted Vita DLC ZIPs and folders.";
            case BUILD -> "Find exported native APKs.";
        };
    }

    private void listFolders() {
        List<LibraryFiles.Folder> folders = files.folders();
        if (folders.isEmpty()) {
            notice("Folders", "Add a folder to start.");
            return;
        }
        String[] paths = folders.stream().map(folder -> folder.kind().label + "\n"
                + LibraryFiles.path(folder.uri())).toArray(String[]::new);
        new AlertDialog.Builder(activity).setTitle("Folders").setItems(paths, (dialog, index) -> {
            LibraryFiles.Folder folder = folders.get(index);
            new AlertDialog.Builder(activity).setTitle("Disconnect folder?")
                    .setMessage(LibraryFiles.path(folder.uri()) + "\nOnly the library link will be removed.")
                    .setNegativeButton("Cancel", null).setPositiveButton("Disconnect", (confirm, button) -> {
                        files.removeFolder(folder);
                        libraryChanged.run();
                        redraw.run();
                    }).show();
        }).setNegativeButton("Done", null).show();
    }

    private void builds(LinearLayout parent) {
        LinearLayout panel = group(parent);
        row(panel, R.drawable.vn_bolt, "Only while charging", "Wait for charger power before starting queued builds.",
                state("charging"), () -> toggle("charging"));
        row(panel, R.drawable.vn_night, "Overnight", "Start queued builds during the time window below.",
                state("overnight"), () -> toggle("overnight"));
        timeRow(panel, "Overnight start", "start", 23 * 60);
        timeRow(panel, "Overnight end", "end", 7 * 60);
        row(panel, R.drawable.vn_info, "Build queue", AndroidBuildService.pendingCount() + " active or queued", "", null);
    }

    private void timeRow(LinearLayout panel, String label, String key, int defaultTime) {
        int value = build.getInt(key, defaultTime);
        row(panel, R.drawable.vn_clock, label, String.format(Locale.ROOT, "%02d:%02d", value / 60, value % 60), "›",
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
        LinearLayout panel = group(parent);
        nativeStorageRow(panel);
        row(panel, R.drawable.vn_download, "Link game files", "Choose a Vita PKG or extracted folder.", "›",
                () -> new AlertDialog.Builder(activity).setTitle("Link game files")
                        .setItems(new String[]{"Choose PKG", "Choose extracted folder"}, (dialog, which) -> {
                            if (which == 0) openPicker(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                                    .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), IMPORT_FILE);
                            else pickTree(IMPORT_FOLDER);
                        }).setNegativeButton("Cancel", null).show());
        row(panel, R.drawable.vn_delete, "Free up space", "Review byte-identical PKGs and APKs before removing a copy.", "›",
                this::findDuplicates);
        row(panel, R.drawable.vn_drive, "Storage", "See free space by volume and open Android Storage settings.", "›",
                this::storageSummary);
        row(panel, R.drawable.vn_move, "Move a file", "Move one scanned PKG or APK between internal storage and SD.", "›",
                this::selectMove);
    }

    private void nativeStorageRow(LinearLayout panel) {
        VitaNativeStorage storage = new VitaNativeStorage(activity);
        row(panel, R.drawable.vn_folder, activity.getString(R.string.native_storage_title), activity.nativeLocationLabel(storage),
                "›", activity::openNativeStorage);
    }

    private void storageSummary() {
        StringBuilder summary = new StringBuilder();
        StorageManager manager = activity.getSystemService(StorageManager.class);
        for (StorageVolume volume : manager.getStorageVolumes()) {
            if (volume.getDirectory() == null) continue;
            try {
                StatFs stats = new StatFs(volume.getDirectory().getPath());
                summary.append(volume.getDescription(activity)).append("  ·  ")
                        .append(Formatter.formatFileSize(activity, stats.getAvailableBytes())).append(" free\n");
            } catch (IllegalArgumentException ignored) { /* The volume may have been removed. */ }
        }
        if (summary.length() == 0) {
            StatFs stats = new StatFs(activity.getFilesDir().getPath());
            summary.append("Internal storage  ·  ").append(Formatter.formatFileSize(activity, stats.getAvailableBytes()))
                    .append(" free");
        }
        summary.append("\n\n").append(BuildFolderSpace.summary(activity, new VitaNativeStorage(activity).location()));
        new AlertDialog.Builder(activity).setTitle("Storage").setMessage(summary.toString().trim())
                .setNegativeButton("Close", null)
                .setPositiveButton("Android Storage", (dialog, which) -> openSettings(Settings.ACTION_INTERNAL_STORAGE_SETTINGS))
                .show();
    }

    private void playtime(LinearLayout parent) {
        LinearLayout panel = group(parent);
        if (!LibraryPlaytime.hasAccess(activity)) {
            row(panel, R.drawable.vn_clock, "Include standalone games", "Allow Android usage access to count standalone game sessions.", "›",
                    () -> openSettings(Settings.ACTION_USAGE_ACCESS_SETTINGS));
        }
        List<Game> catalog = games.get();
        Map<Game, Long> totals = LibraryPlaytime.recent(activity, catalog);
        long total = totals.values().stream().mapToLong(Long::longValue).sum();
        long played = totals.values().stream().filter(time -> time > 0).count();
        row(panel, R.drawable.vn_clock, "Played", LibraryPlaytime.format(total) + " across " + played
                + (played == 1 ? " game" : " games") + " · last 7 days", "", null);
        for (Game game : catalog) {
            if (!totals.containsKey(game)) continue;
            row(panel, R.drawable.vn_folder, game.name(), LibraryPlaytime.format(totals.getOrDefault(game, 0L)), "", null);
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

    private void pickGameToScan() {
        run("Looking up library titles…", files::scan, result -> {
            Map<String, String> games = new LinkedHashMap<>();
            for (Game game : Game.SUPPORTED) games.put(game.titleId(), game.name());
            for (LibraryFiles.Item item : result.items()) {
                if (!item.titleId().isEmpty()) games.putIfAbsent(item.titleId(), item.titleId());
            }
            List<String> ids = List.copyOf(games.keySet());
            report("");
            new AlertDialog.Builder(activity).setTitle("Rescan a game")
                    .setItems(games.values().toArray(String[]::new), (dialog, which) ->
                            scanResults(ids.get(which), games.get(ids.get(which))))
                    .setNegativeButton("Cancel", null).show();
        });
    }

    private void scanResults(String titleId, String titleName) {
        run("Scanning folders…", files::scan, result -> {
            libraryChanged.run();
            List<LibraryFiles.Item> items = result.items();
            if (titleId != null) {
                items = items.stream().filter(item -> titleId.equals(item.titleId())).collect(Collectors.toList());
            }
            String title = titleName == null ? "Rescan results" : titleName;
            String summary = items.size() + (items.size() == 1 ? " item found" : " items found")
                    + (result.inaccessible() == 0 ? "" : " · " + result.inaccessible() + " locations unavailable");
            report(summary);
            if (items.isEmpty()) notice(title, summary);
            else new AlertDialog.Builder(activity).setTitle(title)
                    .setItems(items.stream().map(LibraryFiles.Item::description).toArray(String[]::new), null)
                    .setNegativeButton("Done", null).show();
        });
    }

    private void findDuplicates() {
        run("Comparing files…", () -> files.duplicates(files.scan().items()), matches -> {
            report("");
            if (matches.isEmpty()) {
                notice("Free up space", "No removable identical copies were found in your folders.");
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
                notice("Move a file", "Add a writable game or build folder and scan for PKGs or APKs.");
                return;
            }
            new AlertDialog.Builder(activity).setTitle("Move a file")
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
        panel.setPadding(dp(6), dp(6), dp(6), dp(6));
        panel.setBackground(VitaUi.shape(VitaUi.ROW, dp(18), VitaUi.HAIRLINE, dp(1)));
        LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(-1, -2);
        slot.topMargin = dp(8);
        slot.bottomMargin = dp(12);
        parent.addView(panel, slot);
        return panel;
    }

    private void row(LinearLayout panel, int icon, String title, String description, String trailing, Runnable action) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(10), dp(8), dp(10));
        row.setMinimumHeight(dp(60));
        android.widget.ImageView marker = new android.widget.ImageView(activity);
        marker.setImageDrawable(VitaUi.icon(activity, icon, BrandColors.HIGHLIGHT, 20));
        marker.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        marker.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        marker.setBackground(VitaUi.shape(0x2687E0FF, dp(12), 0, 0));
        row.addView(marker, new LinearLayout.LayoutParams(dp(40), dp(40)));
        LinearLayout labels = new LinearLayout(activity);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPadding(dp(14), 0, dp(8), 0);
        TextView heading = text(title, 16, FG, true);
        labels.addView(heading);
        labels.addView(text(description, 13, MUTED, false));
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        if (!trailing.isEmpty()) {
            if ("›".equals(trailing)) {
                android.widget.ImageView chevron = new android.widget.ImageView(activity);
                chevron.setImageDrawable(VitaUi.icon(activity, R.drawable.vn_chevron, MUTED, 20));
                chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                row.addView(chevron, new LinearLayout.LayoutParams(-2, -2));
            } else row.addView(text(trailing, 14, BrandColors.HIGHLIGHT, true));
        }
        if (action != null) {
            row.setFocusable(true);
            row.setClickable(true);
            row.setBackground(VitaUi.control(activity, android.graphics.Color.TRANSPARENT, dp(14), false));
            row.setOnClickListener(view -> action.run());
        }
        panel.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView text = new TextView(activity);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        if (bold) text.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return text;
    }



    private int dp(int value) { return Math.round(value * activity.getResources().getDisplayMetrics().density); }
}
