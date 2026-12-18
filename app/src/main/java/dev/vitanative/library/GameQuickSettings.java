package dev.vitanative.library;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.os.Bundle;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.HorizontalScrollView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** Android-hosted Quick Settings: native touch scrolling, per-title staging, and an explicit save. */
public final class GameQuickSettings {
    private static final String[] TABS = {"Display", "Game", "Controls", "Performance", "Help"};
    private final Activity owner;
    private final GameHud hud;
    private final String title;
    private final Runnable restart, closed;
    private final String profile;
    private final boolean isolatedPatch;
    private final Map<String, String> saved = new HashMap<>(), draft = new HashMap<>();
    private Set<String> rates = Set.of(GameFrameRates.OWN);
    private List<GamePatches.Patch> patches = List.of();
    private boolean hasTouch, hasZero, hasLsfg;
    private Dialog panel;
    private Button saveButton, closeButton;
    private HorizontalScrollView tabScroll;
    private final Map<String, Button> tabButtons = new java.util.LinkedHashMap<>();
    private ScrollView scroll;
    private LinearLayout contents;
    private TextView description;
    private String tab = TABS[0];
    private boolean saving, loaded;

    private GameQuickSettings(Activity owner, GameHud hud, String title, Runnable restart, Runnable closed) {
        this.owner = owner;
        this.hud = hud;
        this.title = title;
        this.restart = restart;
        this.closed = closed;
        this.profile = owner.getIntent().getStringExtra("vita_profile");
        isolatedPatch = owner.getIntent().hasExtra(PatchPlayActivity.TICKET);
    }

    public static void show(Activity owner, GameHud hud, String title, Runnable restart, Runnable closed) {
        if (owner.isFinishing() || owner.isDestroyed()) { closed.run(); return; }
        new GameQuickSettings(owner, hud, title, restart, closed).open();
    }

    /** Native Quick Settings uses the same private provider as the hosted panel. */
    public static void saveOverlay(Activity owner, String title, int setting) {
        if (setting < 1 || setting > 4) throw new IllegalArgumentException("Unknown overlay mode");
        var request = new Bundle();
        String profile = owner.getIntent().getStringExtra("vita_profile");
        request.putString("profile", profile == null ? "default" : profile);
        var value = new Bundle();
        value.putString("fps_overlay", Integer.toString(setting));
        request.putBundle("values", value);
        var saved = owner.getContentResolver().call(QuickSettingsProvider.uri(owner), "save", title, request);
        if (saved == null || !Integer.toString(setting).equals(saved.getString("fps_overlay")))
            throw new IllegalStateException("Couldn't save overlay mode");
    }

    private int dp(int value) { return Math.round(owner.getResources().getDisplayMetrics().density * value); }

    private int drawerWidth() {
        int available = owner.getWindowManager().getCurrentWindowMetrics().getBounds().width();
        return Math.min(dp(540), (int) (available * (available >= dp(710) ? .62f : .94f)));
    }

    private View divider() {
        var line = new View(owner);
        line.setBackgroundColor(BrandColors.OUTLINE);
        line.setLayoutParams(new LinearLayout.LayoutParams(-1, Math.max(1, dp(1))));
        return line;
    }

    private void open() {
        var content = new LinearLayout(owner);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setBackgroundColor(BrandColors.BACKGROUND);
        content.setPadding(dp(16), 0, dp(16), 0);
        var titleView = new TextView(owner);
        titleView.setText("Quick Settings");
        titleView.setTextColor(BrandColors.TEXT);
        titleView.setTextSize(23);
        titleView.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        titleView.setAccessibilityHeading(true);
        titleView.setPadding(0, dp(16), 0, dp(8));
        content.addView(titleView, new LinearLayout.LayoutParams(-1, -2));
        tabScroll = new HorizontalScrollView(owner);
        tabScroll.setHorizontalScrollBarEnabled(false);
        var tabRow = new LinearLayout(owner);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        for (String name : TABS) {
            var button = new Button(owner);
            button.setAllCaps(false);
            button.setText(name);
            button.setEnabled(false);
            button.setOnClickListener(view -> switchTab(name));
            tabButtons.put(name, button);
            tabRow.addView(button, new LinearLayout.LayoutParams(-2, dp(46)));
        }
        tabScroll.addView(tabRow);
        content.addView(tabScroll, new LinearLayout.LayoutParams(-1, -2));
        description = new TextView(owner);
        description.setTextColor(BrandColors.SUBTLE);
        description.setPadding(0, dp(4), 0, dp(8));
        description.setText("Loading this game's settings…");
        content.addView(description);
        scroll = new ScrollView(owner);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(true);
        contents = new LinearLayout(owner);
        contents.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(contents);
        content.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        content.addView(divider());
        var footer = new LinearLayout(owner);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.END);
        footer.setPadding(0, dp(4), 0, dp(8));
        closeButton = new Button(owner);
        closeButton.setText("Close");
        closeButton.setAllCaps(false);
        closeButton.setMinHeight(dp(48));
        closeButton.setOnClickListener(view -> requestClose());
        footer.addView(closeButton);
        saveButton = new Button(owner);
        saveButton.setText("Save");
        saveButton.setAllCaps(false);
        saveButton.setMinHeight(dp(48));
        saveButton.setEnabled(false);
        saveButton.setOnClickListener(view -> save());
        footer.addView(saveButton);
        content.addView(footer, new LinearLayout.LayoutParams(-1, -2));

        panel = new Dialog(owner, R.style.VitaNativeDialog);
        panel.requestWindowFeature(Window.FEATURE_NO_TITLE);
        panel.setContentView(content);
        panel.setCancelable(false);
        var window = panel.getWindow();
        var ownerDecor = owner.getWindow().getDecorView();
        View.OnLayoutChangeListener resize = (view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (window != null && right - left != oldRight - oldLeft)
                window.setLayout(drawerWidth(), WindowManager.LayoutParams.MATCH_PARENT);
        };
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setDecorFitsSystemWindows(false);
            var attributes = window.getAttributes();
            attributes.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.setAttributes(attributes);
            content.setOnApplyWindowInsetsListener((view, insets) -> {
                var safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                int left = Math.max(0, safe.left - (ownerDecor.getWidth() - drawerWidth()));
                view.setPadding(dp(16) + left, safe.top, dp(16) + safe.right, safe.bottom);
                return insets;
            });
            window.setGravity(Gravity.TOP | Gravity.RIGHT);
            window.setWindowAnimations(R.style.VitaDrawerAnimation);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(.32f);
            window.setLayout(drawerWidth(), WindowManager.LayoutParams.MATCH_PARENT);
            ownerDecor.addOnLayoutChangeListener(resize);
        }
        panel.setOnDismissListener(d -> {
            ownerDecor.removeOnLayoutChangeListener(resize);
            closed.run();
        });
        panel.setOnKeyListener((dialog, key, event) -> {
            if (key == KeyEvent.KEYCODE_BACK || key == KeyEvent.KEYCODE_BUTTON_B) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) requestClose();
                return true;
            }
            if (key == KeyEvent.KEYCODE_BUTTON_L1 || key == KeyEvent.KEYCODE_BUTTON_R1) {
                if (loaded && !saving && event.getAction() == KeyEvent.ACTION_UP) {
                    int index = List.of(TABS).indexOf(tab);
                    switchTab(TABS[Math.floorMod(index + (key == KeyEvent.KEYCODE_BUTTON_R1 ? 1 : -1), TABS.length)]);
                }
                return true;
            }
            return false;
        });
        panel.show();
        if (window != null) {
            window.setLayout(drawerWidth(), WindowManager.LayoutParams.MATCH_PARENT);
            var controller = window.getInsetsController();
            if (controller != null) {
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                controller.hide(WindowInsets.Type.systemBars());
            }
            content.requestApplyInsets();
        }
        new Thread(() -> {
            try {
                Bundle current = call("read", Map.of());
                var build = new HostedBuild(owner, title);
                Set<String> supported = GameFrameRates.supported(owner, build, owner.getDisplay());
                List<GamePatches.Patch> installed = GamePatches.installed(owner, build);
                boolean touch = supportsTouch();
                boolean zero = FrameGeneration.zeroAvailable(owner);
                boolean lsfg = FrameGeneration.available(owner) && FrameGeneration.ready(owner);
                owner.runOnUiThread(() -> {
                    if (!panel.isShowing()) return;
                    rates = supported;
                    patches = installed;
                    hasTouch = touch;
                    hasZero = zero;
                    hasLsfg = lsfg;
                    copy(current, saved);
                    draft.putAll(saved);
                    loaded = true;
                    tabButtons.values().forEach(button -> button.setEnabled(true));
                    render();
                });
            } catch (RuntimeException unavailable) {
                owner.runOnUiThread(() -> {
                    if (panel.isShowing()) description.setText("Couldn't load this game's settings. Close the menu and try again.");
                });
            }
        }, "vita-quick-settings-read").start();
    }

    private boolean supportsTouch() {
        try (var ignored = owner.getAssets().open("nativ/touch-input.txt")) { return true; }
        catch (java.io.IOException older) { return false; }
    }

    private Bundle call(String method, Map<String, String> values) {
        Bundle args = new Bundle();
        args.putString("profile", profile);
        if (!values.isEmpty()) {
            Bundle extras = new Bundle();
            values.forEach(extras::putString);
            args.putBundle("values", extras);
        }
        var result = owner.getContentResolver().call(QuickSettingsProvider.uri(owner), method, title, args);
        if (result == null) throw new IllegalStateException("Settings service unavailable");
        return result;
    }

    private static void copy(Bundle source, Map<String, String> target) {
        target.clear();
        for (var option : QuickSettingValues.OPTIONS)
            target.put(option.key(), source.getString(option.key(), option.fallback()));
    }

    private void switchTab(String name) {
        tab = name;
        render();
        scroll.scrollTo(0, 0);
        var activeButton = tabButtons.get(tab);
        if (activeButton != null) {
            tabScroll.smoothScrollTo(activeButton.getLeft(), 0);
            if (!activeButton.isInTouchMode()) activeButton.requestFocus();
        }
    }

    private void requestClose() {
        if (saving) return;
        if (QuickSettingValues.changes(saved, draft).isEmpty()) {
            panel.dismiss();
            return;
        }
        new AlertDialog.Builder(owner).setTitle("Discard unsaved settings?")
                .setMessage("Your game and previously saved settings won't change.")
                .setNegativeButton("Keep editing", null)
                .setPositiveButton("Discard", (dialog, which) -> panel.dismiss()).show();
    }

    private void save() {
        if (saving || !loaded) return;
        var changes = QuickSettingValues.changes(saved, draft);
        if (changes.isEmpty()) return;
        saving = true;
        tabButtons.values().forEach(button -> button.setEnabled(false));
        saveButton.setEnabled(false);
        closeButton.setEnabled(false);
        description.setText("Saving settings…");
        new Thread(() -> {
            try {
                Bundle updated = call("save", changes);
                owner.runOnUiThread(() -> {
                    if (!panel.isShowing()) return;
                    copy(updated, saved);
                    draft.clear();
                    draft.putAll(saved);
                    finishSave();
                    if (hud != null && changes.containsKey("fps_overlay"))
                        hud.setOverlaySetting(Integer.parseInt(saved.get("fps_overlay")));
                    if (QuickSettingValues.needsRestart(changes)) promptRestart();
                    else Toast.makeText(owner, "Settings saved", Toast.LENGTH_SHORT).show();
                });
            } catch (RuntimeException unavailable) {
                owner.runOnUiThread(() -> {
                    if (!panel.isShowing()) return;
                    finishSave();
                    description.setText("Couldn't save the settings. Try again.");
                });
            }
        }, "vita-quick-settings-save").start();
    }

    private void finishSave() {
        saving = false;
        tabButtons.values().forEach(button -> button.setEnabled(true));
        closeButton.setEnabled(true);
        render();
    }

    private void promptRestart() {
        new AlertDialog.Builder(owner).setTitle("Restart game to apply settings?")
                .setMessage("Your settings are saved. Restart now only if you've saved your progress inside the game. Restarting ends the current session.")
                .setCancelable(false)
                .setNegativeButton("Restart later", (dialog, which) -> panel.dismiss())
                .setPositiveButton("Restart now", (dialog, which) -> {
                    restart.run();
                    panel.dismiss();
                }).show();
    }

    private void note(String text) {
        var note = new TextView(owner);
        note.setPadding(0, dp(5), 0, dp(9));
        note.setText(text);
        contents.addView(note);
    }

    private void render() {
        for (var entry : tabButtons.entrySet()) {
            boolean selected = entry.getKey().equals(tab);
            var button = entry.getValue();
            button.setSelected(selected);
            button.setAlpha(selected ? 1f : .8f);
            button.setContentDescription(entry.getKey() + (selected ? " tab, selected" : " tab"));
        }
        description.setText("Changes are saved for this game in the active profile.");
        contents.removeAllViews();
        if (isolatedPatch && !"Help".equals(tab))
            note("This patched session keeps its verified launch settings. On-screen stats can still be changed under Display.");
        for (var option : QuickSettingValues.OPTIONS) {
            if (!option.tab().equals(tab)) continue;
            if (isolatedPatch && !option.key().equals("fps_overlay") && !option.key().startsWith("hud_")) continue;
            if (option.key().equals("fg_multiplier") && "1".equals(draft.get("lsfg"))) continue;
            if (option.key().startsWith("hud_") && ("1".equals(draft.get("fps_overlay")) || hud == null)) continue;
            if (option.key().equals("fps_overlay") && hud == null) continue;
            if (option.key().equals("lsfg") && !hasZero && !hasLsfg) {
                note("Frame generation isn't available for this install. See Graphics settings in the library.");
                continue;
            }
            if (option.key().equals("runtime.frame_rate") && rates.size() <= 1) {
                note("Game FPS limit: Original timing. No verified alternate rate for this build and display.");
                continue;
            }
            showOption(option);
        }
        switch (tab) {
            case "Game" -> {
                note("Game patches and cheats can be managed from the game's Patches screen in the library.");
                if (!patches.isEmpty()) note("Installed FPS variants: "
                        + patches.stream().map(p -> p.fps() + " FPS").distinct().sorted().collect(java.util.stream.Collectors.joining(", "))
                        + (isolatedPatch ? "." : ". Compatible variants may be selected in Performance.")
                        + " This menu doesn't change active patch sets.");
            }
            case "Performance" -> note("The FPS limit changes game timing. Frame generation adds displayed frames without speeding up the game.");
            case "Controls" -> {
                var check = new Button(owner);
                check.setAllCaps(false);
                check.setText("Check connected controllers");
                check.setOnClickListener(view -> {
                    var names = new ArrayList<String>();
                    for (int id : InputDevice.getDeviceIds()) {
                        var device = InputDevice.getDevice(id);
                        if (device != null && !device.isVirtual() && (device.supportsSource(InputDevice.SOURCE_GAMEPAD)
                                || device.supportsSource(InputDevice.SOURCE_JOYSTICK))) names.add(device.getName());
                    }
                    new AlertDialog.Builder(owner).setTitle("Connected controllers")
                            .setMessage(names.isEmpty() ? "Android hasn't detected a controller." : String.join("\n", names))
                            .setPositiveButton("Done", null).show();
                });
                contents.addView(check);
            }
            case "Help" -> {
                note("Swipe up or down to scroll. Choose a tab at the top, or press L1/R1 on a controller.");
                note("Use Save to keep your changes. If a setting needs a restart, choose Restart later to keep playing and apply it next time.");
                note("Drag the FPS overlay to move it. Tap it to change how much it shows.");
                note("Find captures and exports in Capture & diagnostics from the in-game menu.");
            }
        }
        saveButton
                .setEnabled(!saving && !QuickSettingValues.changes(saved, draft).isEmpty());
    }

    private void showOption(QuickSettingValues.Option option) {
        Predicate<String> allowed = switch (option.key()) {
            case "runtime.frame_rate" -> rates::contains;
            case "runtime.input_mode" -> value -> hasTouch || !"touch".equals(value);
            case "lsfg" -> value -> switch (value) {
                case "2" -> hasLsfg;
                case "3" -> hasZero;
                default -> true;
            };
            default -> ignored -> true;
        };
        var values = new ArrayList<String>();
        var labels = new ArrayList<String>();
        for (int i = 0; i < option.choices().length; i += 2)
            if (allowed.test(option.choices()[i])) {
                values.add(option.choices()[i]);
                labels.add(option.choices()[i + 1]);
            }
        int current = values.indexOf(draft.get(option.key()));
        String selected = current >= 0 ? labels.get(current) : "Saved choice unavailable";
        var button = new Button(owner);
        button.setText(option.label() + ": " + selected + (option.restart() ? "\nApplies on restart" : ""));
        button.setAllCaps(false);
        button.setGravity(android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
        button.setMinHeight(dp(48));
        button.setOnClickListener(view -> {
            if (saving) return;
            new AlertDialog.Builder(owner).setTitle(option.label())
                    .setSingleChoiceItems(labels.toArray(String[]::new), current, (dialog, index) -> {
                        draft.put(option.key(), values.get(index));
                        dialog.dismiss();
                        int y = scroll.getScrollY();
                        render();
                        scroll.post(() -> scroll.scrollTo(0, y));
                    })
                    .setNegativeButton("Cancel", null).show();
        });
        contents.addView(button);
    }
}
