package dev.vitanative.library;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.StatFs;
import android.provider.Settings;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

public final class LibraryActivity extends Activity {
    private static final String PLAY = "dev.vitanative.library.PLAY";
    private static final String TITLE_ID = "title_id";
    private static final int EXPORT = 1;
    private static final int TEXT = Color.rgb(239, 242, 240);
    private static final int SUBTLE = Color.rgb(179, 194, 196);
    private static final int SURFACE = Color.rgb(27, 48, 51);
    private static final int FOCUS = Color.rgb(94, 150, 135);
    private static final int ACCENT = Color.rgb(44, 103, 91);
    private static final int BACKGROUND = Color.rgb(10, 24, 32);
    private static final String PROJECT = "https://github.com/EyitoCODE/vita-native";
    private static final String[] SHORTCUT_CHOICES = {"Ask each time", "Export .psvita", "Pin Android shortcut"};
    private enum Tab {
        LIBRARY("Library"), BUILDS("Builds"), STORAGE("Storage"), SETTINGS("Settings");

        final String label;

        Tab(String label) {
            this.label = label;
        }
    }

    private Tab active = Tab.LIBRARY;
    private SharedPreferences preferences;
    private Game selected = Game.SUPPORTED.get(0);
    private Game exporting;
    private TextView title;
    private TextView details;
    private Button playButton;
    private TextView status;
    private TextView buildState;
    private Button buildPlay;
    private TextView availableSpace;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        preferences = getSharedPreferences("library", MODE_PRIVATE);
        if (state != null) {
            String savedTab = state.getString("tab");
            if (savedTab != null) active = Tab.valueOf(savedTab);
            Game restored = Game.find(state.getString("selected"));
            if (restored != null) selected = restored;
            exporting = Game.find(state.getString("exporting"));
        }
        getWindow().setStatusBarColor(BACKGROUND);
        getWindow().setNavigationBarColor(BACKGROUND);
        showPage(false);
        handleLaunch(getIntent());
    }

    @Override protected void onResume() {
        super.onResume();
        refreshPage();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleLaunch(intent);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString("selected", selected.titleId());
        state.putString("tab", active.name());
        if (exporting != null) state.putString("exporting", exporting.titleId());
        super.onSaveInstanceState(state);
    }

    private void showPage(boolean focusTab) {
        title = details = buildState = availableSpace = null;
        playButton = buildPlay = null;
        ScrollView viewport = new ScrollView(this);
        viewport.setFillViewport(true);
        viewport.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{BACKGROUND, Color.rgb(21, 50, 53), Color.rgb(11, 32, 39)}));
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(32), dp(24), dp(32), dp(24));
        viewport.addView(page);

        heading(page, "Vita Native", 20, TEXT);
        LinearLayout tabs = new LinearLayout(this);
        tabs.setPadding(0, dp(10), 0, dp(18));
        page.addView(tabs);
        Button selectedTab = null;
        for (Tab tab : Tab.values()) {
            Button item = button(tab.label, tab == active);
            item.setSelected(tab == active);
            if (tab == active) selectedTab = item;
            item.setOnClickListener(view -> switchTab(tab, !view.isInTouchMode()));
            item.setOnKeyListener((view, key, event) -> {
                if (key != KeyEvent.KEYCODE_DPAD_LEFT && key != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
                if (event.getAction() == KeyEvent.ACTION_DOWN) switchAdjacentTab(tab, key == KeyEvent.KEYCODE_DPAD_RIGHT);
                return true;
            });
            LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(0, dp(48), 1);
            slot.rightMargin = dp(5);
            item.setPadding(dp(3), 0, dp(3), 0);
            tabs.addView(item, slot);
        }
        switch (active) {
            case LIBRARY -> buildLibrary(page);
            case BUILDS -> buildStatus(page);
            case STORAGE -> buildStorage(page);
            case SETTINGS -> buildSettings(page);
        }
        status = heading(page, "", 15, TEXT);
        status.setPadding(0, dp(8), 0, 0);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        refreshPage();
        setContentView(viewport);
        if (focusTab && selectedTab != null) selectedTab.requestFocusFromTouch();
    }

    private void switchTab(Tab tab, boolean focusTab) {
        if (tab == active) return;
        active = tab;
        showPage(focusTab);
    }

    private void switchAdjacentTab(Tab tab, boolean forward) {
        int index = tab.ordinal() + (forward ? 1 : -1);
        if (index >= 0 && index < Tab.values().length) switchTab(Tab.values()[index], true);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        if (key == KeyEvent.KEYCODE_BUTTON_L1 || key == KeyEvent.KEYCODE_BUTTON_R1) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                switchAdjacentTab(active, key == KeyEvent.KEYCODE_BUTTON_R1);
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override public void onBackPressed() {
        if (active != Tab.LIBRARY) switchTab(Tab.LIBRARY, !getWindow().getDecorView().isInTouchMode());
        else super.onBackPressed();
    }

    private void buildLibrary(LinearLayout page) {
        heading(page, "Library", 34, TEXT);
        HorizontalScrollView rail = new HorizontalScrollView(this);
        rail.setHorizontalScrollBarEnabled(false);
        LinearLayout cards = new LinearLayout(this);
        cards.setPadding(0, dp(10), dp(8), dp(12));
        rail.addView(cards);
        page.addView(rail);
        for (Game game : Game.SUPPORTED) {
            Button card = button(game.name(), true);
            card.setContentDescription(game.name() + ", select game");
            card.setTextSize(20);
            addInstalledIcon(card, game);
            card.setOnFocusChangeListener((view, focused) -> {
                if (focused) {
                    updateSelection(game);
                    status.setText("");
                }
            });
            card.setOnClickListener(view -> {
                updateSelection(game);
                playButton.requestFocus();
            });
            LinearLayout.LayoutParams position = new LinearLayout.LayoutParams(dp(240), dp(86));
            position.rightMargin = dp(10);
            cards.addView(card, position);
        }

        title = heading(page, "", 27, TEXT);
        details = heading(page, "", 15, SUBTLE);
        details.setPadding(0, dp(2), 0, dp(10));
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        page.addView(actions);
        playButton = action(actions, "Play", true, () -> play(selected));
        action(actions, "Create shortcut", false, this::createShortcut);
    }

    private void buildStatus(LinearLayout page) {
        heading(page, "Builds", 34, TEXT);
        heading(page, selected.name(), 25, TEXT);
        buildState = heading(page, "", 15, SUBTLE);
        heading(page, "Build and install your native APK on the PC using Project Nativ.", 15, SUBTLE);
        buildPlay = action(page, "Open installed build", true, () -> play(selected));
        action(page, "View build guide", false, () -> openWeb(PROJECT + "#build-and-use-the-app"));
    }

    private void buildStorage(LinearLayout page) {
        heading(page, "Storage", 34, TEXT);
        availableSpace = heading(page, "", 22, TEXT);
        heading(page, "Shortcut exports go to the folder you choose. Native game data stays with the installed game.", 15, SUBTLE);
        action(page, "Export " + selected.name() + " .psvita", true, this::pickExport);
        if (installed(selected)) {
            action(page, "Manage installed game storage", false, () -> openSystem(
                    new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + selected.nativePackage()))));
        }
    }

    private void buildSettings(LinearLayout page) {
        heading(page, "Settings", 34, TEXT);
        heading(page, "Shortcuts", 23, TEXT);
        int current = preferences.getInt("shortcut", 0);
        action(page, "Preferred action  ·  " + SHORTCUT_CHOICES[current], true, () ->
                new AlertDialog.Builder(this).setTitle("Preferred shortcut action")
                        .setSingleChoiceItems(SHORTCUT_CHOICES, current, (dialog, index) -> {
                            preferences.edit().putInt("shortcut", index).apply();
                            dialog.dismiss();
                            showPage(!getWindow().getDecorView().isInTouchMode());
                        }).setNegativeButton("Cancel", null).show());
        boolean supported = getSystemService(ShortcutManager.class).isRequestPinShortcutSupported();
        heading(page, supported ? "The current home launcher accepts pinned shortcuts."
                : "The current home launcher does not support pinned shortcuts.", 15, SUBTLE);
        action(page, "Android home app settings", false, () -> openSystem(new Intent(Settings.ACTION_HOME_SETTINGS)));
        heading(page, "About", 23, TEXT).setPadding(0, dp(12), 0, 0);
        action(page, "Project and credits", false, () -> openWeb(PROJECT + "#credits"));
    }

    private void refreshPage() {
        if (active == Tab.LIBRARY) updateSelection(selected);
        if (active == Tab.BUILDS) {
            boolean installed = installed(selected);
            buildState.setText(installed ? "Native Android package installed" : "Native Android package needed");
            buildPlay.setEnabled(installed);
        }
        if (active == Tab.STORAGE) {
            long free = new StatFs(getFilesDir().getPath()).getAvailableBytes();
            availableSpace.setText(Formatter.formatFileSize(this, free) + " free on internal storage");
        }
    }

    private void createShortcut() {
        switch (preferences.getInt("shortcut", 0)) {
            case 1 -> pickExport();
            case 2 -> pin();
            default -> new AlertDialog.Builder(this).setTitle("Create shortcut")
                    .setItems(new String[]{"Export .psvita", "Pin Android shortcut"}, (dialog, index) -> {
                        if (index == 0) pickExport();
                        else pin();
                    }).setNegativeButton("Cancel", null).show();
        }
    }

    private void openWeb(String url) {
        openSystem(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
    }

    private void openSystem(Intent intent) {
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException error) {
            status.setText("This action is unavailable on this device.");
        }
    }

    private void updateSelection(Game game) {
        selected = game;
        boolean installed = installed(game);
        title.setText(game.name());
        details.setText(game.titleId() + "  ·  " + game.version() + "  ·  "
                + (installed ? "Native build installed" : "Install the PC-built Android package to play"));
        playButton.setEnabled(installed);
    }

    private boolean installed(Game game) {
        return getPackageManager().getLaunchIntentForPackage(game.nativePackage()) != null;
    }

    private void addInstalledIcon(Button card, Game game) {
        try {
            Drawable icon = getPackageManager().getApplicationIcon(game.nativePackage());
            icon.setBounds(0, 0, dp(42), dp(42));
            card.setCompoundDrawablesRelative(icon, null, null, null);
            card.setCompoundDrawablePadding(dp(10));
        } catch (PackageManager.NameNotFoundException ignored) {
            // The native build is optional in the library.
        }
    }

    private void handleLaunch(Intent intent) {
        if (intent == null || !PLAY.equals(intent.getAction())) return;
        Game requested = Game.find(intent.getStringExtra(TITLE_ID));
        setIntent(new Intent(Intent.ACTION_MAIN));
        if (requested == null) {
            status.setText("Vita Native does not support that title ID.");
            return;
        }
        selected = requested;
        switchTab(Tab.LIBRARY, false);
        updateSelection(requested);
        play(requested);
    }

    private void play(Game game) {
        Intent launch = getPackageManager().getLaunchIntentForPackage(game.nativePackage());
        if (launch == null) {
            status.setText("Install the native Android build for " + game.name() + " first.");
            return;
        }
        try {
            startActivity(launch);
        } catch (ActivityNotFoundException | SecurityException error) {
            status.setText("Could not open the installed native build.");
        }
    }

    private void pin() {
        if (!installed(selected)) {
            status.setText("Install the native build before pinning an Android shortcut.");
            return;
        }
        ShortcutManager manager = getSystemService(ShortcutManager.class);
        if (!manager.isRequestPinShortcutSupported()) {
            status.setText("The current Android home launcher does not support pinned shortcuts.");
            return;
        }
        Intent launch = new Intent(PLAY, null, this, LibraryActivity.class)
                .putExtra(TITLE_ID, selected.titleId());
        ShortcutInfo shortcut = new ShortcutInfo.Builder(this, selected.titleId())
                .setShortLabel(selected.name()).setIntent(launch)
                .setIcon(Icon.createWithResource(this, android.R.drawable.ic_media_play)).build();
        try {
            status.setText(manager.requestPinShortcut(shortcut, null)
                    ? "Confirm the shortcut in your Android launcher."
                    : "The Android launcher did not accept the shortcut request.");
        } catch (IllegalStateException error) {
            status.setText("Open Vita Native in the foreground and try again.");
        }
    }

    private void pickExport() {
        new AlertDialog.Builder(this).setTitle("Export PlayStation Vita shortcut")
                .setMessage("Save the file in your frontend’s ROMs/psvita folder. Select the Vita Native launch command in the frontend to open the native build.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Choose destination", (dialog, which) -> {
                    exporting = selected;
                    Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("application/octet-stream")
                            .putExtra(Intent.EXTRA_TITLE, exporting.shortcutFileName());
                    try {
                        startActivityForResult(create, EXPORT);
                    } catch (ActivityNotFoundException error) {
                        exporting = null;
                        status.setText("No Android file picker is available.");
                    }
                }).show();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != EXPORT) return;
        Game game = exporting;
        exporting = null;
        if (result != RESULT_OK || data == null || data.getData() == null || game == null) return;
        try (OutputStream output = getContentResolver().openOutputStream(data.getData(), "wt")) {
            if (output == null) throw new IOException("Document is unavailable");
            output.write((game.titleId() + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException | SecurityException error) {
            status.setText("Could not write the shortcut file.");
            return;
        }
        status.setText("PlayStation Vita shortcut saved.");
    }

    private TextView heading(LinearLayout parent, String value, int size, int color) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setTypeface(Typeface.DEFAULT, size > 19 ? Typeface.BOLD : Typeface.NORMAL);
        parent.addView(text, new LinearLayout.LayoutParams(-1, -2));
        return text;
    }

    private Button action(LinearLayout parent, String label, boolean primary, Runnable handler) {
        Button button = button(label, primary);
        button.setOnClickListener(view -> handler.run());
        LinearLayout.LayoutParams position = new LinearLayout.LayoutParams(
                parent.getOrientation() == LinearLayout.VERTICAL ? -1 : -2, dp(54));
        position.setMargins(0, dp(6), dp(8), 0);
        parent.addView(button, position);
        return button;
    }

    private Button button(String label, boolean primary) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(15);
        button.setTextColor(TEXT);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(17), dp(4), dp(17), dp(4));
        StateListDrawable state = new StateListDrawable();
        state.addState(new int[]{-android.R.attr.state_enabled}, shape(BACKGROUND, false));
        state.addState(new int[]{android.R.attr.state_focused}, shape(ACCENT, true));
        state.addState(new int[]{android.R.attr.state_pressed}, shape(ACCENT, true));
        state.addState(new int[0], shape(primary ? ACCENT : SURFACE, false));
        button.setBackground(state);
        return button;
    }

    private GradientDrawable shape(int color, boolean focused) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(12));
        if (focused) shape.setStroke(dp(3), FOCUS);
        return shape;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
