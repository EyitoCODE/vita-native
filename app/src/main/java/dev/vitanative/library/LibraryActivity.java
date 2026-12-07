package dev.vitanative.library;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.view.Gravity;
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

    private Game selected = Game.SUPPORTED.get(0);
    private Game exporting;
    private TextView title;
    private TextView details;
    private Button playButton;
    private Button pinButton;
    private TextView status;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) {
            Game restored = Game.find(state.getString("selected"));
            if (restored != null) selected = restored;
            exporting = Game.find(state.getString("exporting"));
        }
        getWindow().setStatusBarColor(BACKGROUND);
        getWindow().setNavigationBarColor(BACKGROUND);
        buildLibrary();
        handleLaunch(getIntent());
    }

    @Override protected void onResume() {
        super.onResume();
        updateSelection(selected);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleLaunch(intent);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString("selected", selected.titleId());
        if (exporting != null) state.putString("exporting", exporting.titleId());
        super.onSaveInstanceState(state);
    }

    private void buildLibrary() {
        ScrollView viewport = new ScrollView(this);
        viewport.setFillViewport(true);
        viewport.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{BACKGROUND, Color.rgb(21, 50, 53), Color.rgb(11, 32, 39)}));
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(32), dp(24), dp(32), dp(24));
        viewport.addView(page);

        heading(page, "Vita Native", 20, TEXT);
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
        pinButton = action(actions, "Pin Android shortcut", false, this::pin);
        action(actions, "Export .psvita", false, this::pickExport);
        status = heading(page, "", 15, TEXT);
        status.setPadding(0, dp(8), 0, 0);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        updateSelection(selected);
        setContentView(viewport);
    }

    private void updateSelection(Game game) {
        selected = game;
        boolean installed = installed(game);
        title.setText(game.name());
        details.setText(game.titleId() + "  ·  " + game.version() + "  ·  "
                + (installed ? "Native build installed" : "Install the PC-built Android package to play"));
        playButton.setEnabled(installed);
        pinButton.setEnabled(installed);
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
