package dev.vitanative.library;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputFilter;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.function.Function;

/** Local config library and Android document-picker flow for Game settings. */
final class CommunityConfigDialog {
    private static final int IMPORT = 47, EXPORT = 48;
    private static final String STATE = "community_config_picker";

    private record Selection(String title, String version, String profile) {}
    private record Picker(Selection selection, String json, Uri document) {}
    private record ImportResult(CommunityConfig config, String error) {}

    private final LibraryActivity activity;
    private final UserProfiles profiles;
    private final Function<String, Game> currentGame;
    private Picker pending;
    private ImportResult importResult;
    private boolean resumed, reading;

    CommunityConfigDialog(LibraryActivity activity, UserProfiles profiles, Function<String, Game> currentGame,
                          Bundle state) {
        this.activity = activity;
        this.profiles = profiles;
        this.currentGame = currentGame;
        Bundle picker = state == null ? null : state.getBundle(STATE);
        if (picker != null) {
            String title = picker.getString("title"), version = picker.getString("version");
            String profile = picker.getString("profile"), document = picker.getString("document");
            Uri uri = document == null ? null : Uri.parse(document);
            String json = picker.getString("json");
            if (CommunityConfig.validEdition(title, version) && profile != null
                    && (uri == null || json == null && "content".equals(uri.getScheme()))) {
                pending = new Picker(new Selection(title, version, profile), json, uri);
                if (uri != null) restoreImportResult(picker, title, version);
            }
        }
    }

    void saveState(Bundle state) {
        resumed = false;
        if (pending == null) return;
        Bundle picker = new Bundle();
        picker.putString("title", pending.selection().title());
        picker.putString("version", pending.selection().version());
        picker.putString("profile", pending.selection().profile());
        picker.putString("json", pending.json());
        if (pending.document() != null) picker.putString("document", pending.document().toString());
        if (importResult != null) {
            if (importResult.config() != null) picker.putString("importedConfig", importResult.config().encode());
            else picker.putString("importError", importResult.error());
        }
        state.putBundle(STATE, picker);
    }

    void resume() {
        resumed = true;
        readPendingImport();
    }

    void pause() { resumed = false; }

    void show(Game selected) {
        if (pending != null && pending.document() != null) {
            message("Reading the selected config file.");
            return;
        }
        Game game = currentGame.apply(selected.titleId());
        if (game == null || !CommunityConfig.validEdition(game.titleId(), game.version())) {
            message("Community configs require a game version verified from local prepared data.");
            return;
        }
        show(new Selection(game.titleId(), game.version(), profiles.active().id()));
    }

    private void show(Selection selection) {
        var store = store(selection);
        if (store == null) return;
        var entries = store.list();
        var body = dialogBody(selection);
        if (entries.isEmpty()) {
            sectionLabel(body, "No saved configs");
            body.addView(label("Save your current settings or import a JSON file.", 14, BrandColors.SUBTLE));
        } else {
            sectionLabel(body, entries.size() == 1 ? "1 saved config" : entries.size() + " saved configs");
            for (var entry : entries) {
                addListAction(body, entry.config().name(), () -> preview(selection, entry));
            }
        }
        if (store.hasUndo()) addListAction(body, "Undo last applied config", () -> confirmUndo(selection));
        showReview(new ReviewSheet.Builder(activity).setTitle("Community configs").setView(scroll(body))
                .setPositiveButton("Save current", (d, i) -> name(selection))
                .setNeutralButton("Import JSON", (d, i) -> pick(selection, null))
                .setNegativeButton(android.R.string.cancel, null), false);
    }

    private void name(Selection selection) {
        EditText name = activity.launcherField();
        name.setSingleLine(true);
        name.setHint("Config name");
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(64)});
        name.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_FULLSCREEN
                | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        Button save = new Button(activity, null, android.R.attr.borderlessButtonStyle);
        save.setText("Save");
        var row=DiagnosticPresentationUi.body(activity);
        DiagnosticPresentationUi.label(row,edition(selection),14,BrandColors.SUBTLE,false,false);
        var label=DiagnosticPresentationUi.label(row,"Config name",16,BrandColors.TEXT,true,false);
        name.setId(android.view.View.generateViewId());
        label.setLabelFor(name.getId());
        row.addView(name,new LinearLayout.LayoutParams(-1,-2));
        styleButton(save,BrandColors.PRIMARY);
        row.addView(save,new LinearLayout.LayoutParams(-1,-2));
        var dialog = new ReviewSheet.Builder(activity).setTitle("Save current settings").setView(row)
                .setNegativeButton(android.R.string.cancel, (d, i) -> show(selection))
                .create();
        save.setOnClickListener(view -> {
            if (!dialog.isShowing()) return;
            var store = store(selection);
            if (store == null) { dialog.dismiss(); return; }
            try {
                store.save(store.capture(name.getText().toString()));
                dialog.dismiss();
                show(selection);
            } catch (IllegalArgumentException | IOException invalid) {
                name.setError(invalid.getMessage());
            }
        });
        name.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            save.performClick();
            return true;
        });
        dialog.show();
        var window = dialog.getWindow();
        if (window != null) {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            if (activity.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE)
                window.setGravity(Gravity.TOP);
        }
    }

    private void preview(Selection selection, CommunityConfigStore.Entry entry) {
        var store = store(selection);
        if (store == null) return;
        try {
            var changes = store.preview(entry.config());
            var body = dialogBody(selection);
            if (changes.isEmpty()) {
                sectionLabel(body, "No changes");
                body.addView(label("Current settings match this config.", 14, BrandColors.SUBTLE));
            } else {
                sectionLabel(body, changes.size() == 1 ? "1 setting change" : changes.size() + " setting changes");
                var display = activity.getResources().getConfiguration();
                boolean columns=DiagnosticPresentationPolicy.columns(display.screenWidthDp,
                        display.screenHeightDp,activity.launcherAccessibility().effectiveFontScale(display.fontScale));
                if (columns) body.addView(comparisonRow("Setting", "Current", "Proposed", true));
                for (var change : changes) {
                    var option = change.option();
                    String before = option.describe(change.before()), after = option.describe(change.after());
                    LinearLayout row = columns ? comparisonRow(option.label, before, after, false)
                            : stackedChange(option.label, before, after);
                    row.setBackground(surface(BrandColors.PANEL, false));
                    row.setContentDescription(option.label + ". Current: " + before + ". Proposed: " + after);
                    row.setScreenReaderFocusable(true);
                    for (int i = 0; i < row.getChildCount(); i++) {
                        row.getChildAt(i).setImportantForAccessibility(TextView.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    }
                    addSpaced(body, row);
                }
                boolean buildTime = changes.stream().anyMatch(change -> change.option() == CommunityConfig.Option.SHADER_BUILD);
                if (changes.size() > (buildTime ? 1 : 0)) {
                    addSpaced(body, label("Launch choices take effect the next time you open the game.", 13, BrandColors.SUBTLE));
                }
                if (buildTime) addSpaced(body, label("Build-time shaders take effect on the next build.", 13, BrandColors.SUBTLE));
            }
            var dialog = new ReviewSheet.Builder(activity).setTitle(entry.config().name()).setView(scroll(body))
                    .setNegativeButton("Back", (d, i) -> show(selection))
                    .setNeutralButton("File options", (d, i) -> fileOptions(selection, entry));
            if (!changes.isEmpty()) dialog.setPositiveButton("Apply", (d, i) -> {
                var current = store(selection);
                if (current == null) return;
                try {
                    current.apply(entry.config(), changes);
                    message("Config applied. Undo is available in Community configs.");
                    show(selection);
                } catch (IOException stale) {
                    message(stale.getMessage());
                    preview(selection, entry);
                }
            });
            showReview(dialog, !changes.isEmpty());
        } catch (IOException invalid) {
            message(invalid.getMessage());
        }
    }

    private LinearLayout dialogBody(Selection selection) {
        var body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(4), dp(16), dp(12));
        body.addView(label(edition(selection), 14, BrandColors.SUBTLE));
        return body;
    }

    private ScrollView scroll(LinearLayout body) {
        var scroll = new ScrollView(activity);
        scroll.setFocusable(true);
        scroll.addView(body);
        return scroll;
    }

    private void sectionLabel(LinearLayout body, String text) {
        var heading = label(text, 16, BrandColors.TEXT);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setAccessibilityHeading(true);
        addSpaced(body, heading);
    }

    private TextView label(String text, int size, int color) {
        var view = new TextView(activity);
        view.setText(text);
        view.setTextSize(activity.launcherAccessibility().textSp(size));
        view.setTextColor(activity.launcherColor(color));
        return view;
    }

    private void addSpaced(LinearLayout body, android.view.View view) {
        var params = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(6);
        body.addView(view, params);
    }

    private void addListAction(LinearLayout body, String title, Runnable action) {
        var button = new Button(activity);
        button.setText(title);
        button.setTextSize(activity.launcherAccessibility().textSp(15));
        button.setSingleLine(false);
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        styleButton(button, BrandColors.PANEL);
        button.setOnClickListener(view -> action.run());
        addSpaced(body, button);
    }

    private LinearLayout comparisonRow(String option, String before, String after, boolean headings) {
        var row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(7), dp(10), dp(7));
        addColumn(row, option, 1.25f, headings ? BrandColors.SUBTLE : BrandColors.TEXT);
        addColumn(row, before, 1, BrandColors.SUBTLE);
        var arrow = label(headings ? "" : "→", 14, BrandColors.SUBTLE);
        arrow.setGravity(Gravity.CENTER);
        row.addView(arrow, new LinearLayout.LayoutParams(dp(24), LinearLayout.LayoutParams.WRAP_CONTENT));
        addColumn(row, after, 1, headings ? BrandColors.SUBTLE : BrandColors.HIGHLIGHT);
        return row;
    }

    private void addColumn(LinearLayout row, String text, float weight, int color) {
        var column = label(text, 14, color);
        column.setPadding(0, 0, dp(6), 0);
        row.addView(column, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight));
    }

    private LinearLayout stackedChange(String option, String before, String after) {
        var row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(10), dp(8), dp(10), dp(8));
        row.addView(label(option, 15, BrandColors.TEXT));
        row.addView(label("Current: " + before, 14, BrandColors.SUBTLE));
        row.addView(label("Proposed: " + after, 14, BrandColors.HIGHLIGHT));
        return row;
    }

    private void showReview(ReviewSheet.Builder builder, boolean apply) {
        var dialog = builder.show();
        if (apply) styleButton(dialog.getButton(AlertDialog.BUTTON_POSITIVE), BrandColors.PRIMARY);
        var display = activity.getResources().getConfiguration();
        if (display.orientation == Configuration.ORIENTATION_LANDSCAPE && dialog.getWindow() != null) {
            int width = dp(Math.min(620, Math.max(1, display.screenWidthDp - 32)));
            dialog.getWindow().setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT);
        }
    }

    private void styleButton(Button button, int color) {
        boolean primary=color==BrandColors.PRIMARY;
        button.setAllCaps(false);
        button.setTextColor(activity.launcherColor(primary?BrandColors.ON_PRIMARY:BrandColors.TEXT));
        button.setMinHeight(dp(48));
        button.setSingleLine(false);
        var states=new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused},surface(primary?color:BrandColors.ACTIVE,true));
        states.addState(new int[]{android.R.attr.state_pressed},surface(primary?color:BrandColors.ACTIVE,true));
        states.addState(new int[0],surface(color,false));
        button.setBackgroundTintList(null);
        button.setBackground(states);
        button.setPadding(dp(12),dp(8),dp(12),dp(8));
    }

    private GradientDrawable surface(int color, boolean focused) {
        var shape=new GradientDrawable();
        shape.setColor(activity.launcherPanelColor(color));
        shape.setCornerRadius(dp(LauncherVisualStyle.CONTROL_RADIUS_DP));
        int edge=focused?(color==BrandColors.PRIMARY?BrandColors.ON_PRIMARY:BrandColors.HIGHLIGHT):BrandColors.CONTROL_OUTLINE;
        if(focused||color!=BrandColors.PRIMARY)
            shape.setStroke(dp(focused?activity.launcherAccessibility().focusDp(3):1),activity.launcherColor(edge));
        return shape;
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private void fileOptions(Selection selection, CommunityConfigStore.Entry entry) {
        new ReviewSheet.Builder(activity).setTitle(entry.config().name())
                .setAdapter(DiagnosticPresentationUi.choices(activity,new String[]{"Export JSON", "Remove saved config"},false), (d, i) -> {
                    if (i == 0) pick(selection, entry.config());
                    else new ReviewSheet.Builder(activity).setTitle("Remove saved config?")
                            .setMessage(entry.config().name()+"\nOnly this saved config is removed.")
                            .setNegativeButton(android.R.string.cancel, (confirm, ignored) -> preview(selection, entry))
                            .setPositiveButton("Remove", (confirm, ignored) -> {
                                var store = store(selection);
                                if (store == null) return;
                                try { store.remove(entry); }
                                catch (IOException error) { message(error.getMessage()); }
                                show(selection);
                            }).show();
                }).setNegativeButton("Back", (d, i) -> preview(selection, entry)).show();
    }

    private void confirmUndo(Selection selection) {
        var current = store(selection);
        if (current == null) return;
        var reviewed = current.previewUndo();
        if (reviewed == null) {
            message("There is no config to undo.");
            show(selection);
            return;
        }
        new ReviewSheet.Builder(activity).setTitle("Undo last applied config?")
                .setMessage("Restore the previous per-game choices and inherited settings.")
                .setNegativeButton(android.R.string.cancel, (d, i) -> show(selection))
                .setPositiveButton("Undo", (d, i) -> {
                    var store = store(selection);
                    if (store == null) return;
                    try { store.undo(reviewed); message("Previous settings restored."); }
                    catch (IOException error) { message(error.getMessage()); }
                    show(selection);
                }).show();
    }

    private void pick(Selection selection, CommunityConfig config) {
        if (store(selection) == null) return;
        if (pending != null) {
            message("A config file operation is already in progress.");
            return;
        }
        boolean importing = config == null;
        Intent intent = new Intent(importing ? Intent.ACTION_OPEN_DOCUMENT : Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType(importing ? "*/*" : "application/json")
                .putExtra(Intent.EXTRA_LOCAL_ONLY, true);
        if (!importing) intent.putExtra(Intent.EXTRA_TITLE, selection.title() + "-community-config.json");
        pending = new Picker(selection, importing ? null : config.encode(), null);
        try {
            activity.startActivityForResult(intent, importing ? IMPORT : EXPORT);
        } catch (ActivityNotFoundException unavailable) {
            pending = null;
            message("Android file picker unavailable.");
            show(selection);
        }
    }

    boolean onActivityResult(int request, int result, Intent data) {
        if (request != IMPORT && request != EXPORT) return false;
        Picker picker = pending;
        if (picker == null || picker.document() != null || (request == IMPORT) != (picker.json() == null)) return true;
        pending = null;
        Selection selection = picker.selection();
        if (store(selection) == null) return true;
        if (result != android.app.Activity.RESULT_OK || data == null || data.getData() == null) {
            show(selection);
            return true;
        }
        Uri uri = data.getData();
        if (!"content".equals(uri.getScheme())) {
            message("Choose a local file through the Android picker.");
            show(selection);
            return true;
        }
        if (request == IMPORT) {
            pending = new Picker(selection, null, uri);
            readPendingImport();
        } else {
            export(picker, uri);
            show(selection);
        }
        return true;
    }

    private void export(Picker picker, Uri uri) {
        LibraryActivity.SAVE_WORKER.execute(() -> {
            try (var out = activity.getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) throw new IOException("Could not create the config file.");
                out.write(picker.json().getBytes(StandardCharsets.UTF_8));
            } catch (IOException | SecurityException | IllegalArgumentException unavailable) {
                activity.runOnUiThread(() -> finishExport("Could not write the config file. Choose its destination again."));
                return;
            }
            activity.runOnUiThread(() -> finishExport("Config exported"));
        });
    }

    private void finishExport(String status) {
        if (!resumed || activity.isFinishing() || activity.isDestroyed()) return;
        message(status);
    }

    private void restoreImportResult(Bundle state, String title, String version) {
        String imported = state.getString("importedConfig"), error = state.getString("importError");
        if (imported != null) {
            try (var in = new ByteArrayInputStream(imported.getBytes(StandardCharsets.UTF_8))) {
                importResult = new ImportResult(CommunityConfig.read(in, title, version), null);
            } catch (IOException invalid) {
                // Resume the pending URI read if the saved result is unusable.
            }
        } else if (error != null) {
            importResult = new ImportResult(null, error);
        }
    }

    private void readPendingImport() {
        Picker picker = pending;
        if (!resumed || reading || picker == null || picker.document() == null) return;
        if (importResult != null) {
            finishImport(picker);
            return;
        }
        Selection selection = picker.selection();
        if (store(selection) == null) {
            pending = null;
            return;
        }
        reading = true;
        LibraryActivity.SAVE_WORKER.execute(() -> {
            ImportResult result;
            try (var in = activity.getContentResolver().openInputStream(picker.document())) {
                if (in == null) throw new FileNotFoundException();
                result = new ImportResult(CommunityConfig.read(in, selection.title(), selection.version()), null);
            } catch (FileNotFoundException | SecurityException | IllegalArgumentException unavailable) {
                result = new ImportResult(null, "Android could not open the config file. Choose it again.");
            } catch (IOException invalid) {
                result = new ImportResult(null, invalid.getMessage());
            }
            ImportResult completed = result;
            activity.runOnUiThread(() -> {
                reading = false;
                if (pending != picker || activity.isFinishing() || activity.isDestroyed()) return;
                importResult = completed;
                finishImport(picker);
            });
        });
    }

    private void finishImport(Picker picker) {
        if (!resumed || activity.isFinishing() || activity.isDestroyed()) return;
        ImportResult result = importResult;
        importResult = null;
        pending = null;
        Selection selection = picker.selection();
        var store = store(selection);
        if (store == null) return;
        if (result.config() == null) {
            message(result.error() == null ? "Could not read the config file." : result.error());
            show(selection);
            return;
        }
        try {
            var entry = store.save(result.config());
            message("Config saved for review.");
            preview(selection, entry);
        } catch (IOException unavailable) {
            message(unavailable.getMessage());
            show(selection);
        }
    }

    private CommunityConfigStore store(Selection selection) {
        var profile = profiles.active();
        Game game = currentGame.apply(selection.title());
        if (!profile.id().equals(selection.profile()) || game == null
                || !game.version().equals(selection.version())) {
            message("Reopen Community configs for the original title, version and profile.");
            return null;
        }
        return new CommunityConfigStore(profiles.settings(profile), selection.title(), selection.version());
    }

    private static String edition(Selection selection) {
        return selection.title() + " · " + selection.version();
    }

    private void message(String text) { Toast.makeText(activity, text, Toast.LENGTH_LONG).show(); }
}
