package dev.vitanative.library;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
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
    private static final String[] TABS = {"Display","Graphics","Game","Audio","Controls","Performance","Advanced","Help"};
    private final Activity owner;
    private final HostedMenuVisuals visuals;
    private final GameHud hud;
    private final String title;
    private final Runnable restartConfirmed, diagnostics, nativeSettings, manualPause;
    private final java.util.function.Consumer<Runnable> closed;
    private final java.util.function.BooleanSupplier canPresentSavePrompt;
    private final java.util.function.Consumer<Bundle> rebuildConfirmed;
    private List<QuickSettingValues.Option> settings=List.of();
    private Bundle pendingRebuild;
    private Runnable afterClose, deferredSavePrompt;
    private final String profile;
    private final boolean isolatedPatch, sessionPaused, nativeExitConfirmation;
    private final LiveGraphics live;
    private final Map<String, String> saved = new HashMap<>(), draft = new HashMap<>();
    private Set<String> rates = Set.of(GameFrameRates.OWN);
    private List<GamePatches.Patch> patches = List.of();
    private boolean hasTouch, hasZero, hasLsfg, hasCap, hasFgCap;
    private Dialog panel;
    private Button saveButton, closeButton, revertButton;
    private HorizontalScrollView tabScroll;
    private ScrollView categoryScroll;
    private LinearLayout tabRow, tabContainer, settingsPane, panes;
    private boolean splitPanes;
    private int railWidth, stackedColumns;
    private final Map<String, Button> tabButtons = new java.util.LinkedHashMap<>();
    private ScrollView scroll;
    private LinearLayout contents;
    private TextView description;
    private String tab = TABS[0];
    private boolean saving, loaded, failedToLoad;

    private GameQuickSettings(Activity owner, GameHud hud, String title, boolean sessionPaused, boolean nativeExitConfirmation,
                              String initialTab, Runnable restartConfirmed, java.util.function.Consumer<Bundle> rebuildConfirmed,
                              java.util.function.Consumer<Runnable> closed, Runnable diagnostics, Runnable nativeSettings, Runnable manualPause,
                            java.util.function.BooleanSupplier canPresentSavePrompt) {
        this.owner = owner;
        this.visuals = HostedMenuVisuals.read(owner);
        this.hud = hud;
        this.title = title;
        this.restartConfirmed = restartConfirmed;
        this.rebuildConfirmed = rebuildConfirmed;
        this.closed = closed;
        this.canPresentSavePrompt = canPresentSavePrompt;
        this.diagnostics = diagnostics;
        this.nativeSettings = nativeSettings;
        this.manualPause = manualPause;
        this.sessionPaused = sessionPaused;
        this.nativeExitConfirmation = nativeExitConfirmation;
        tab = initialTab != null && List.of(TABS).contains(initialTab) ? initialTab : TABS[0];
        this.profile = owner.getIntent().getStringExtra("vita_profile");
        isolatedPatch = owner.getIntent().hasExtra(PatchPlayActivity.TICKET);
        live = new LiveGraphics(owner,hud,isolatedPatch);
    }

    public static void show(Activity owner, GameHud hud, String title, boolean sessionPaused, boolean nativeExitConfirmation,
                            String initialTab, Runnable restartConfirmed, java.util.function.Consumer<Bundle> rebuildConfirmed,
                            java.util.function.Consumer<Runnable> closed, Runnable diagnostics, Runnable nativeSettings, Runnable manualPause,
                            java.util.function.BooleanSupplier canPresentSavePrompt) {
        if (owner.isFinishing() || owner.isDestroyed()) { closed.accept(null); return; }
        new GameQuickSettings(owner, hud, title, sessionPaused, nativeExitConfirmation, initialTab, restartConfirmed, rebuildConfirmed, closed,
                diagnostics, nativeSettings, manualPause, canPresentSavePrompt).open();
    }

    /** Native Quick Settings uses the same private provider as the hosted panel. */
    public static void saveOverlay(Activity owner, String title, int setting) {
        if (setting < 1 || setting > 4) throw new IllegalArgumentException("Unknown overlay mode");
        var request = scopedRequest(owner.getIntent().getStringExtra("vita_profile"),
                owner.getIntent().hasExtra(PatchPlayActivity.TICKET));
        var value = new Bundle();
        value.putString("fps_overlay", Integer.toString(setting));
        request.putBundle("values", value);
        var saved = owner.getContentResolver().call(QuickSettingsProvider.uri(owner), "save", title, request);
        if (saved == null || !Integer.toString(setting).equals(saved.getString("fps_overlay")))
            throw new IllegalStateException("Couldn't save overlay mode");
    }

    private static Bundle scopedRequest(String profile, boolean isolated) {
        // Never silently fall back to Default if the launch identity is missing.
        if (profile == null || !profile.matches("default|[a-f0-9-]{36}"))
            throw new IllegalStateException("Missing session profile");
        var request = new Bundle();
        request.putString("profile", profile);
        request.putBoolean("isolated", isolated);
        return request;
    }

    private int dp(int value) { return Math.round(owner.getResources().getDisplayMetrics().density * value); }

    private View divider() {
        var line = new View(owner);
        line.setBackgroundColor(visuals.color(BrandColors.OUTLINE));
        line.setLayoutParams(new LinearLayout.LayoutParams(-1, Math.max(1, dp(1))));
        return line;
    }

    private void open() {
        var content = new LinearLayout(owner);
        content.setOrientation(LinearLayout.VERTICAL);
        var appearance = QuickMenuAppearance.read(owner);
        content.setAccessibilityPaneTitle("Game Settings");
        boolean compact=owner.getResources().getConfiguration().screenHeightDp<450 || visuals.fontScale()>1.3f;
        int pad=dp(compact?13:20), verticalPad=dp(compact?7:14);
        content.setPadding(pad,verticalPad,pad,verticalPad);
        String subtitle=android.system.Os.getenv("RECOMP_GAME_NAME");
        if(subtitle==null || subtitle.trim().isEmpty())subtitle=owner.getIntent().getStringExtra("game_name");
        content.addView(visuals.heading("Game Settings",subtitle==null || subtitle.trim().isEmpty()?title:subtitle),
                new LinearLayout.LayoutParams(-1,-2));
        if(!sessionPaused) {
            var warning=new TextView(owner);
            warning.setText(R.string.menu_pause_unavailable);
            visuals.warning(warning);
            content.addView(warning);
        }
        tabScroll = new HorizontalScrollView(owner);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabRow = new LinearLayout(owner);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        categoryScroll = new ScrollView(owner);
        categoryScroll.setFillViewport(true);
        categoryScroll.setVerticalScrollBarEnabled(true);
        tabContainer = new LinearLayout(owner);
        tabContainer.setOrientation(LinearLayout.VERTICAL);
        panes = new LinearLayout(owner);
        panes.setOrientation(LinearLayout.VERTICAL);
        settingsPane = new LinearLayout(owner);
        settingsPane.setOrientation(LinearLayout.VERTICAL);
        for (String name : TABS) {
            var button = visuals.button(false);
            button.setAllCaps(false);
            button.setText(name);
            visuals.styleTab(button);
            // Diagnostics must remain reachable even on a failed settings
            // provider read; only help is independent of the saved choices.
            button.setEnabled("Help".equals(name));
            button.setOnClickListener(view -> switchTab(name));
            tabButtons.put(name, button);
            tabRow.addView(button, new LinearLayout.LayoutParams(-2, -2));
        }
        tabScroll.addView(tabRow);
        tabContainer.addView(tabScroll, new LinearLayout.LayoutParams(-1, -2));
        panes.addView(tabContainer, new LinearLayout.LayoutParams(-1, -2));
        description = new TextView(owner);
        visuals.label(description,15,true);
        description.setPadding(dp(3), dp(6), dp(3), dp(13));
        description.setText("Loading this game's settings…");

        scroll = new ScrollView(owner);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(true);
        contents = new LinearLayout(owner);
        contents.setOrientation(LinearLayout.VERTICAL);
        contents.setPadding(dp(6),dp(6),dp(6),dp(6));
        contents.addView(description);
        scroll.addView(contents);
        settingsPane.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        panes.addView(settingsPane, new LinearLayout.LayoutParams(-1, 0, 1f));
        content.addView(panes, new LinearLayout.LayoutParams(-1, 0, 1f));
        panes.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (right - left > 0) panes.post(() -> {
                if (panel != null && panel.isShowing() && panes.getWidth() > 0) layoutPanes(panes.getWidth());
            });
        });
        content.addView(divider());
        var footer = new LinearLayout(owner);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.END);
        footer.setPadding(dp(6),dp(compact?4:10),dp(6),dp(3));
        closeButton = visuals.button(false);
        closeButton.setText("Close");
        closeButton.setAllCaps(false);
        closeButton.setMinHeight(dp(48));
        closeButton.setOnClickListener(view -> requestClose());
        closeButton.setMinWidth(0);
        closeButton.setMinimumWidth(0);
        closeButton.setPadding(dp(4),dp(4),dp(4),dp(4));
        footer.addView(closeButton,new LinearLayout.LayoutParams(0,-2,1f));
        revertButton = visuals.button(false);
        revertButton.setText(R.string.quick_revert);
        revertButton.setAllCaps(false);
        revertButton.setMinHeight(dp(48));
        revertButton.setEnabled(false);
        revertButton.setOnClickListener(view -> revert());
        revertButton.setMinWidth(0);
        revertButton.setMinimumWidth(0);
        revertButton.setPadding(dp(4),dp(4),dp(4),dp(4));
        var centerAction=new LinearLayout.LayoutParams(0,-2,1f);
        centerAction.setMargins(dp(10),0,dp(10),0);
        footer.addView(revertButton,centerAction);
        saveButton = visuals.button(true);
        saveButton.setText("Save");
        saveButton.setContentDescription(owner.getString(R.string.quick_save_game));
        saveButton.setAllCaps(false);
        saveButton.setMinHeight(dp(48));
        saveButton.setEnabled(false);
        saveButton.setOnClickListener(view -> save());
        saveButton.setMinWidth(0);
        saveButton.setMinimumWidth(0);
        saveButton.setPadding(dp(4),dp(4),dp(4),dp(4));
        footer.addView(saveButton,new LinearLayout.LayoutParams(0,-2,1f));
        content.addView(footer, new LinearLayout.LayoutParams(-1, -2));

        panel = new Dialog(owner, R.style.VitaNativeDialog);
        panel.requestWindowFeature(Window.FEATURE_NO_TITLE);
        panel.setContentView(content);
        // Back (including system predictive Back) and outside taps can
        // dismiss the drawer. All dismissal paths share the rollback below.
        setCloseEnabled(true);
        var window = panel.getWindow();
        var ownerDecor = owner.getWindow().getDecorView();
        View.OnLayoutChangeListener resize = (view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (window != null && panel.isShowing()
                    && (right-left != oldRight-oldLeft || bottom-top != oldBottom-oldTop))
                appearance.resizeSettings(owner,window,content);
        };
        if (window != null) {
            appearance.configure(owner,window,content,visuals.drawerColor(),pad,verticalPad);
            appearance.resizeSettings(owner,window,content);
            ownerDecor.addOnLayoutChangeListener(resize);
        }
        View root = content;
        android.view.ViewTreeObserver.OnWindowFocusChangeListener promptFocus = focused -> {
            if (focused && deferredSavePrompt != null && panel.isShowing() && canPresentSavePrompt.getAsBoolean()) {
                Runnable prompt = deferredSavePrompt;
                deferredSavePrompt = null;
                prompt.run();
            }
        };
        panel.setOnDismissListener(d -> {
            ownerDecor.removeOnLayoutChangeListener(resize);
            deferredSavePrompt = null;
            if (root.getViewTreeObserver().isAlive()) root.getViewTreeObserver().removeOnWindowFocusChangeListener(promptFocus);
            Runnable next = afterClose;
            afterClose = null;
            // Roll back before releasing the menu hold or opening another
            // screen. A successful Save has already advanced the live baseline.
            // Do not issue stale native requests during terminal teardown of
            // an explicitly requested, in-flight Save.
            boolean rolledBack = false;
            try {
                if (!saving || (!owner.isFinishing() && !owner.isDestroyed()))
                    discardUnsaved();
                rolledBack = true;
            } finally {
                // Give the host the next action in this same callback. It
                // transfers the hold or releases gameplay/audio immediately.
                closed.accept(rolledBack ? next : null);
            }
        });
        panel.setOnKeyListener((dialog, key, event) -> {
            if (key == KeyEvent.KEYCODE_BACK || key == KeyEvent.KEYCODE_BUTTON_B) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) requestClose();
                return true;
            }
            View focus=panel.getCurrentFocus();
            if (event.getAction() == KeyEvent.ACTION_DOWN && !saving
                    && (key == KeyEvent.KEYCODE_DPAD_RIGHT || key == KeyEvent.KEYCODE_DPAD_LEFT)
                    && navigatePanes(key, focus)) return true;
            if(key==KeyEvent.KEYCODE_BUTTON_A && (focus instanceof Button || focus instanceof HostedMenuVisuals.Choice)){
                if(event.getAction()==KeyEvent.ACTION_UP && !event.isCanceled() && focus.isEnabled())focus.performClick();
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
        root.getViewTreeObserver().addOnWindowFocusChangeListener(promptFocus);
        if (window != null) {
            appearance.resizeSettings(owner,window,content);
            var controller = window.getInsetsController();
            if (controller != null) {
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                controller.hide(WindowInsets.Type.systemBars());
            }
            content.requestApplyInsets();
        }
        if ("Help".equals(tab)) switchTab(tab);
        new Thread(() -> {
            try {
                Bundle current = call("read", Map.of());
                List<QuickSettingValues.Option> catalog=GameSettingsCatalog.decode(current);
                var build = new HostedBuild(owner, title);
                Set<String> supported = GameFrameRates.supported(owner, build, owner.getDisplay());
                List<GamePatches.Patch> installed = GamePatches.installed(owner, build);
                boolean touch = supportsTouch();
                boolean zero = FrameGeneration.zeroAvailable(owner);
                boolean lsfg = FrameGeneration.available(owner) && FrameGeneration.ready(owner);
                boolean cap = GameFrameRates.supportsCap(owner,build);
                boolean fgCap = FrameGeneration.outputLimitAvailable(owner);
                owner.runOnUiThread(() -> {
                    if (!panel.isShowing()) return;
                    rates = supported;
                    patches = installed;
                    hasTouch = touch;
                    hasZero = zero;
                    hasLsfg = lsfg;
                    hasCap = cap;
                    hasFgCap = fgCap;
                    settings=catalog;
                    pendingRebuild=current.getBundle(SettingsRebuildRequest.EXTRA);
                    copy(current, saved);
                    draft.putAll(saved);
                    loaded = true;
                    tabButtons.values().forEach(button -> button.setEnabled(true));
                    switchTab(tab);
                    if(!"Help".equals(tab)){
                        var options=contents.getFocusables(View.FOCUS_FORWARD);
                        if(!options.isEmpty()){
                            View first=options.get(0);
                            visuals.markInitial(first);
                            first.post(()->{if(panel.isShowing() && first.isShown())first.requestFocusFromTouch();});
                        }
                    }
                });
            } catch (RuntimeException unavailable) {
                owner.runOnUiThread(() -> {
                    if (!panel.isShowing()) return;
                    failedToLoad = true;
                    visuals.warning(description);
                    description.setText("Couldn't load this game's settings. Help and diagnostics are still available.");
                });
            }
        }, "vita-quick-settings-read").start();
    }

    private boolean supportsTouch() {
        try (var ignored = owner.getAssets().open("nativ/touch-input.txt")) { return true; }
        catch (java.io.IOException older) { return false; }
    }

    private Bundle call(String method, Map<String, String> values) {
        Bundle args = scopedRequest(profile, isolatedPatch);
        if(owner.getDisplay()!=null)args.putInt("display_id",owner.getDisplay().getDisplayId());
        if (!values.isEmpty()) {
            Bundle extras = new Bundle();
            values.forEach(extras::putString);
            args.putBundle("values", extras);
        }
        var result = owner.getContentResolver().call(QuickSettingsProvider.uri(owner), method, title, args);
        if (result == null) throw new IllegalStateException("Settings service unavailable");
        return result;
    }

    private void copy(Bundle source, Map<String, String> target) {
        target.clear();
        for (var option : settings)
            target.put(option.key(), source.getString(option.key(), option.fallback()));
    }

    private void layoutPanes(int interiorPx) {
        float density = owner.getResources().getDisplayMetrics().density;
        float scale = visuals.fontScale();
        int interiorDp = Math.max(1, (int)(interiorPx / density));
        boolean wide = GameSettingsPanePolicy.twoPane(interiorDp, scale);
        int width = wide ? dp(GameSettingsPanePolicy.railDp(interiorDp, scale)) : 0;
        int columns=!wide && interiorDp>=270*scale && panes.getHeight()>=dp(320)*scale
                ? (interiorDp>=390*scale?4:3):0;
        if (wide == splitPanes && width == railWidth && columns==stackedColumns) return;
        View focused = panel == null ? null : panel.getCurrentFocus();
        boolean categoryFocused = inside(focused, tabRow);
        boolean changed = splitPanes != wide || columns!=stackedColumns;
        stackedColumns=columns;
        splitPanes = wide;
        railWidth = width;
        if (changed) {
            if (tabRow.getParent() instanceof android.view.ViewGroup parent) parent.removeView(tabRow);
            tabContainer.removeAllViews();
            for (Button button : tabButtons.values())
                if(button.getParent() instanceof android.view.ViewGroup parent)parent.removeView(button);
            tabRow.removeAllViews();
            tabRow.setOrientation(wide || columns>0 ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
            int index=0;
            LinearLayout line=tabRow;
            for (Button button : tabButtons.values()) {
                if(columns>0 && index%columns==0) {
                    line=new LinearLayout(owner);
                    line.setWeightSum(columns);
                    tabRow.addView(line,new LinearLayout.LayoutParams(-1,-2));
                }
                button.setTextSize(visuals.sp(columns==3?13:14));
                var slot=columns>0 ? new LinearLayout.LayoutParams(0,-2,1)
                        : new LinearLayout.LayoutParams(wide?-1:-2,-2);
                slot.setMargins(dp(2),dp(2),dp(2),dp(2));
                line.addView(button,slot);
                index++;
            }
            if (wide) {
                categoryScroll.addView(tabRow, new ScrollView.LayoutParams(-1, -2));
                tabContainer.addView(categoryScroll, new LinearLayout.LayoutParams(-1, -1));
            } else if(columns>0) {
                tabContainer.addView(tabRow,new LinearLayout.LayoutParams(-1,-2));
            } else {
                tabScroll.addView(tabRow, new HorizontalScrollView.LayoutParams(-2, -2));
                tabContainer.addView(tabScroll, new LinearLayout.LayoutParams(-1, -2));
            }
            panes.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
            panes.setLayoutDirection(wide ? View.LAYOUT_DIRECTION_LTR : View.LAYOUT_DIRECTION_INHERIT);
            settingsPane.setLayoutDirection(wide ? View.LAYOUT_DIRECTION_LOCALE : View.LAYOUT_DIRECTION_INHERIT);
            tabRow.setLayoutDirection(wide ? View.LAYOUT_DIRECTION_LOCALE : View.LAYOUT_DIRECTION_INHERIT);
        }
        var rail = new LinearLayout.LayoutParams(wide ? width : -1, wide ? -1 : -2);
        rail.rightMargin = wide ? dp(GameSettingsPanePolicy.GAP_DP) : 0;
        tabContainer.setLayoutParams(rail);
        settingsPane.setLayoutParams(wide ? new LinearLayout.LayoutParams(0, -1, 1f)
                : new LinearLayout.LayoutParams(-1, 0, 1f));
        // Do not recreate the selected settings view or its draft. Only the
        // category row is reparented, and its previous keyboard focus is restored.
        panes.post(() -> {
            if (panel == null || !panel.isShowing()) return;
            keepCategoryVisible();
            View current = panel.getCurrentFocus();
            if (categoryFocused && focused != null && focused.isEnabled() && !focused.isInTouchMode()
                    && (current == null || inside(current, tabRow))) focused.requestFocus();
        });
    }

    private static boolean inside(View view, View parent) {
        for (View current = view; current != null; ) {
            if (current == parent) return true;
            current = current.getParent() instanceof View next ? next : null;
        }
        return false;
    }

    private void keepCategoryVisible() {
        Button selected = tabButtons.get(tab);
        if (selected == null) return;
        if (splitPanes) categoryScroll.smoothScrollTo(0, selected.getTop());
        else if(stackedColumns==0)tabScroll.smoothScrollTo(selected.getLeft(),0);
    }

    private boolean navigatePanes(int key, View focus) {
        if (!splitPanes || focus == null) return false;
        boolean inCategory = inside(focus, tabRow), inOptions = inside(focus, contents);
        boolean nearest = false;
        if (inOptions && key == KeyEvent.KEYCODE_DPAD_LEFT) {
            View left = android.view.FocusFinder.getInstance().findNextFocus(contents, focus, View.FOCUS_LEFT);
            nearest = left != null && left != focus && left.isEnabled() && inside(left, contents);
        }
        var crossing = GameSettingsPanePolicy.crossing(splitPanes, key == KeyEvent.KEYCODE_DPAD_LEFT,
                key == KeyEvent.KEYCODE_DPAD_RIGHT, inCategory, inOptions, nearest);
        if (crossing == GameSettingsPanePolicy.Cross.CATEGORIES) {
            Button selected = tabButtons.get(tab);
            return selected != null && selected.isEnabled() && selected.requestFocus();
        }
        if (crossing == GameSettingsPanePolicy.Cross.OPTIONS) {
            // Right from a highlighted category selects it before entering its
            // options. Up/down on the category rail remain normal Android focus.
            for (var entry : tabButtons.entrySet()) {
                if (entry.getValue() == focus && focus.isEnabled() && !entry.getKey().equals(tab)) {
                    switchTab(entry.getKey());
                    break;
                }
            }
            for (View option : contents.getFocusables(View.FOCUS_FORWARD)) {
                if (option != contents && option.isEnabled() && option.isShown() && option.requestFocus()) return true;
            }
        }
        return false;
    }

    private void switchTab(String name) {
        tab = name;
        render();
        scroll.scrollTo(0, 0);
        var activeButton = tabButtons.get(tab);
        if (activeButton != null) {
            keepCategoryVisible();
            if (!activeButton.isInTouchMode()) activeButton.requestFocus();
        }
    }

    private boolean dirty(){return !QuickSettingValues.changes(settings,saved,draft).isEmpty()||live.hasChanges();}
    private QuickSettingValues.Option option(String key){
        for(var o:settings)if(o.key().equals(key))return o;
        return null;
    }
    private void restoreLive(){
        if(!live.restore()&&!owner.isFinishing())
            Toast.makeText(owner,R.string.quick_restore_failed,Toast.LENGTH_LONG).show();
    }
    private void discardUnsaved() {
        restoreLive();
        draft.clear();
        draft.putAll(saved);
    }
    private void revert(){
        if(saving||!loaded)return;
        discardUnsaved();
        render();
    }
    private void setCloseEnabled(boolean enabled) {
        // An explicit Save must finish before the user can dismiss. This
        // covers Android's default Back/outside path as well as our buttons.
        panel.setCancelable(enabled);
        panel.setCanceledOnTouchOutside(enabled);
        closeButton.setEnabled(enabled);
    }
    private void requestClose() { requestClose(null); }

    private void requestClose(Runnable next) {
        if (saving || !panel.isShowing()) return;
        afterClose = next;
        panel.dismiss();
    }

    private void secondaryAction(int label, Runnable action) {
        if (action == null) return;
        var button = visuals.action(label);
        button.setMinHeight(dp(48));
        button.setOnClickListener(view -> requestClose(action));
        contents.addView(button, new LinearLayout.LayoutParams(-1,-2));
    }

    private void save() {
        if (saving || !loaded) return;
        var changes = QuickSettingValues.changes(settings,saved,draft);
        if(changes.isEmpty()){
            if(live.hasChanges()){live.commit();render();Toast.makeText(owner,"Settings saved",Toast.LENGTH_SHORT).show();}
            if(pendingRebuild!=null)promptRebuild(false);
            return;
        }
        if(option("dynamic_min")!=null&&(changes.containsKey("render_scale")||changes.containsKey("dynamic_min")||changes.containsKey("dynamic_max"))
                &&!RenderResolution.validBounds(Integer.parseInt(draft.getOrDefault("render_scale","1")),
                Integer.parseInt(draft.getOrDefault("dynamic_min","1")),Integer.parseInt(draft.getOrDefault("dynamic_max","0")))){
            Toast.makeText(owner,"Choose dynamic resolution bounds within the selected maximum scale.",Toast.LENGTH_LONG).show();
            return;
        }
        boolean needsRestart=changes.entrySet().stream().anyMatch(e->{
            var option=option(e.getKey());
            return option!=null&&option.restart()&&!option.rebuild()&&!live.matches(e.getKey(),e.getValue());
        });
        boolean rebuildChanged=changes.keySet().stream().anyMatch(k->option(k)!=null&&option(k).rebuild());
        saving = true;
        tabButtons.values().forEach(button -> button.setEnabled(false));
        saveButton.setEnabled(false);
        setCloseEnabled(false);
        revertButton.setEnabled(false);
        description.setVisibility(View.VISIBLE);
        description.setText("Saving settings…");
        for(int i=0;i<contents.getChildCount();i++)
            if(contents.getChildAt(i)!=description)contents.getChildAt(i).setEnabled(false);
        scroll.scrollTo(0,0);
        new Thread(() -> {
            try {
                Bundle updated = call("save", changes);
                List<QuickSettingValues.Option> catalog=GameSettingsCatalog.decode(updated);
                owner.runOnUiThread(() -> {
                    if (!panel.isShowing()) return;
                    settings=catalog;
                    pendingRebuild=updated.getBundle(SettingsRebuildRequest.EXTRA);
                    copy(updated, saved);
                    draft.clear();
                    draft.putAll(saved);
                    // Live state already accepted before Save. No second
                    // native request or dismissal rollback of committed picks.
                    live.commit();
                    finishSave();
                    // A write started before app switching can complete in
                    // the background. Do not cover the single Resume dialog
                    // with a new restart/rebuild prompt; wait for drawer focus.
                    Runnable prompt = () -> {
                        if (pendingRebuild!=null) promptRebuild(needsRestart);
                        else if (rebuildChanged) {
                            new ReviewSheet.Builder(owner).setTitle(R.string.settings_rebuild_title)
                                    .setMessage(R.string.settings_rebuild_unavailable)
                                    .setPositiveButton(R.string.settings_rebuild_later,(d,w)->{if(needsRestart)promptRestart();})
                                    .show();
                        } else if (needsRestart) promptRestart();
                        else Toast.makeText(owner, "Settings saved", Toast.LENGTH_SHORT).show();
                    };
                    if (canPresentSavePrompt.getAsBoolean() && panel.getWindow()!=null && panel.getWindow().getDecorView().hasWindowFocus()) prompt.run();
                    else deferredSavePrompt = prompt;
                });
            } catch (RuntimeException unavailable) {
                owner.runOnUiThread(() -> {
                    if (!panel.isShowing()) return;
                    finishSave();
                    visuals.warning(description);
                    description.setVisibility(View.VISIBLE);
                    description.setText("Couldn't save the settings. Try again.");
                    scroll.scrollTo(0,0);
                });
            }
        }, "vita-quick-settings-save").start();
    }

    private void finishSave() {
        saving = false;
        tabButtons.values().forEach(button -> button.setEnabled(true));
        setCloseEnabled(true);
        render();
    }

    private void promptRebuild(boolean needsRestart) {
        if(pendingRebuild==null||rebuildConfirmed==null)return;
        Bundle reviewed=new Bundle(pendingRebuild);
        try {
            SessionEndConfirmation.show(owner,SessionEndConfirmation.Kind.REBUILD,()->{
                rebuildConfirmed.accept(reviewed);panel.dismiss();
            },()->{if(needsRestart)promptRestart();},null);
        }catch(android.view.WindowManager.BadTokenException detached){panel.dismiss();}
    }

    private void promptRestart() {
        try {
            SessionEndConfirmation.show(owner,SessionEndConfirmation.Kind.APPLY_SETTINGS,() -> {
                restartConfirmed.run();
                panel.dismiss();
            },panel::dismiss,null);
        } catch (android.view.WindowManager.BadTokenException detached) {
            // The saved settings remain saved; never restart if the prompt cannot attach.
            panel.dismiss();
        }
    }

    private void note(String text) {
        var note = new TextView(owner);
        note.setPadding(dp(3),dp(8),dp(3),dp(10));
        note.setText(text);
        visuals.label(note,15,true);
        if(text.equals(owner.getString(R.string.frame_no_alternate)) || text.startsWith("Frame generation isn't")
                || text.startsWith("This patched session"))visuals.warning(note);
        contents.addView(note);
    }

    private void render() {
        for (var entry : tabButtons.entrySet()) {
            boolean selected = entry.getKey().equals(tab);
            var button = entry.getValue();
            button.setSelected(selected);
            button.setAlpha(1f);
            button.setContentDescription(entry.getKey() + (selected ? " tab, selected" : " tab"));
        }
        description.setBackground(null);
        description.setCompoundDrawablesRelative(null,null,null,null);
        description.setPadding(dp(3),dp(6),dp(3),dp(13));
        visuals.label(description,15,true);
        if (loaded) description.setText("Preview supported changes · Save for this game only. Closing discards unsaved changes.");
        else description.setText(failedToLoad ? "Couldn't load this game's settings. Help and diagnostics are still available."
                : "Loading this game's settings.");
        contents.removeAllViews();
        description.setVisibility(!loaded || !"Help".equals(tab)?View.VISIBLE:View.GONE);
        contents.addView(description);
        if (isolatedPatch && !"Help".equals(tab))
            note("This patched session keeps its verified launch settings. On-screen stats can still be changed under Display.");
        for (var option : settings) {
            if (!option.tab().equals(tab)) continue;
            if (isolatedPatch && !option.hudOnly()) continue;
            if (draftExactActive() && option.key().startsWith("dynamic_")) continue;
            if (Set.of("protect_text","fg_quality","zero_scale","fg_flow","adaptive_fg","fg_cuts").contains(option.key())
                    && "1".equals(draft.get("lsfg")))continue;
            if ("zero_scale".equals(option.key())&&!"3".equals(draft.get("lsfg")))continue;
            if ("fg_flow".equals(option.key())&&!"2".equals(draft.get("lsfg")))continue;
            if ("cpu_mask".equals(option.key())) {
                if("5".equals(draft.get("cpu_hint")))showCpuMask(option);
                continue;
            }
            if ((option.key().equals("fg_multiplier") || option.key().equals("fg_output_cap")) && "1".equals(draft.get("lsfg"))) continue;
            if (option.key().equals("frame_cap_fps") && (!hasCap || !GameFrameRates.OWN.equals(draft.get("runtime.frame_rate")))) continue;
            if (option.key().equals("fg_output_cap") && !hasFgCap) continue;
            if (option.key().startsWith("hud_") && ("1".equals(draft.get("fps_overlay")) || hud == null)) continue;
            if (option.key().equals("fps_overlay") && hud == null) continue;
            if (option.key().equals("hud_mask")) {
                if ("3".equals(draft.get("fps_overlay"))) showMetricOption(option);
                continue;
            }
            if (option.key().equals("lsfg") && !hasZero && !hasLsfg) {
                note("Frame generation isn't available for this install. See Graphics settings in the library.");
                continue;
            }
            if (option.key().equals("runtime.frame_rate") && rates.size() <= 1)
                note(owner.getString(R.string.frame_no_alternate));
            showOption(option);
        }
        switch (tab) {
            case "Display" -> {
                if(hud!=null)note(owner.getString(R.string.quick_overlay_help));
            }
            case "Graphics" -> note("Only installed, compatible driver choices are shown. Driver imports and compatibility diagnostics are available in the library.");
            case "Advanced" -> note("Settings are saved for this game only. File imports, save management, DLC, patches and build-file removal remain in the library to protect the running session.");
            case "Game" -> {
                note("Game patches and cheats can be managed from the game's Patches screen in the library.");
                if (!patches.isEmpty()) note("Installed FPS variants: "
                        + patches.stream().map(p -> p.fps() + " FPS").distinct().sorted().collect(java.util.stream.Collectors.joining(", "))
                        + (isolatedPatch ? "." : ". Compatible variants may be selected in Performance.")
                        + " This menu doesn't change active patch sets.");
            }
            case "Audio" -> {
                note("Audio settings apply on the next launch. Lower buffering may crackle or drop out; more buffering may add delay.");
                if(AudioSettings.available(owner))
                    note("Profile master volume is set in the library. Android manages default routing and focus; a disconnected preferred output falls back to default. Time stretching is experimental and off by default.");
            }
            case "Performance" -> {
                if (draftExactActive()) note("Integer dynamic resolution is paused for the requested exact target. Saved bounds remain unchanged.");
                note(PresentationSettings.summary(owner));
                note(GpuMemory.summary(owner));
                note(CpuScheduling.summary(owner));
                note(WorkerPolicy.summary(owner));
                note(ThermalWarnings.summary(owner));
                note(BatteryWarnings.summary(owner));
                note(owner.getString(R.string.frame_timing_warning));
                note(owner.getString(R.string.frame_quick_more));
            }
            case "Controls" -> {
                var check = visuals.button(false);
                check.setAllCaps(false);
                check.setText("Check connected controllers");
                check.setOnClickListener(view -> {
                    var names = new ArrayList<String>();
                    for (int id : InputDevice.getDeviceIds()) {
                        var device = InputDevice.getDevice(id);
                        if (device != null && !device.isVirtual() && (device.supportsSource(InputDevice.SOURCE_GAMEPAD)
                                || device.supportsSource(InputDevice.SOURCE_JOYSTICK))) names.add(device.getName());
                    }
                    new ReviewSheet.Builder(owner).setTitle("Connected controllers")
                            .setMessage(names.isEmpty() ? "Android hasn't detected a controller." : String.join("\n", names))
                            .setPositiveButton("Done", null).show();
                });
                contents.addView(check);
                var test = visuals.button(false);
                test.setAllCaps(false);
                test.setText("Test controller inputs");
                test.setOnClickListener(view -> {if(!saving)ControllerProfiles.testHosted(owner,title);});
                contents.addView(test);
                var recenter = visuals.button(false);
                recenter.setAllCaps(false);
                recenter.setText("Recenter motion");
                recenter.setOnClickListener(view -> {if(!saving)DeviceMotionBridge.recenterNow(owner);});
                contents.addView(recenter);
                var sensors = visuals.button(false);
                sensors.setAllCaps(false);
                sensors.setText("Test device sensors");
                sensors.setOnClickListener(view -> {if(!saving)TouchMotionOptions.sensorTest(owner);});
                contents.addView(sensors);
                note("Custom touch zones, virtual placement, motion source and vibration strength can be set in the library's Touch settings for the next launch.");
            }
            case "Help" -> {
                note("Scroll the settings. Choose a category on the left (or at the top on a narrow screen), or press L1/R1 on a controller.");
                note(owner.getString(R.string.quick_preview_help));
                note("Use Save to keep your changes. If a setting needs a restart, choose Restart Later to keep playing and apply it next time.");
                note(owner.getString(R.string.quick_overlay_help));
                if (!nativeExitConfirmation) note(owner.getString(R.string.session_confirm_legacy));
                secondaryAction(R.string.quick_menu_diagnostics, diagnostics);
                secondaryAction(R.string.quick_menu_native_settings, nativeSettings);
                secondaryAction(R.string.quick_menu_manual_pause, manualPause);
            }
        }
        for(int i=0;i<contents.getChildCount();i++){
            var item=contents.getChildAt(i);
            if(item.getLayoutParams() instanceof LinearLayout.LayoutParams lp && item!=description)
                lp.bottomMargin=dp(5);
        }
        saveButton.setEnabled(!saving && loaded && (dirty()||pendingRebuild!=null));
        revertButton.setEnabled(!saving && loaded && dirty());
    }

    private void showMetricOption(QuickSettingValues.Option option) {
        String value=draft.get(option.key());
        int mask=HudMetrics.decode(option.accepts(value)?Integer.parseInt(value):HudMetrics.MAX_STORED);
        var button=visuals.button(false);
        button.setAllCaps(false);
        button.setMinHeight(dp(48));
        button.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        String detail=HostedMenuVisuals.changeLabel(!java.util.Objects.equals(value,saved.get(option.key())),
                option.rebuild(),option.restart(),value!=null&&live.matches(option.key(),value));
        button.setText(owner.getString(R.string.quick_overlay_metrics_count,Integer.bitCount(mask),HudMetrics.COUNT)
                +(detail.isEmpty()?"":"\n"+detail));
        button.setOnClickListener(view->{
            if(saving||!loaded)return;
            String[] labels=HudMetrics.labels(owner);
            boolean[] picked=new boolean[labels.length];
            for(int i=0;i<picked.length;i++)picked[i]=HudMetrics.has(mask,i);
            var picker=new ReviewSheet.Builder(owner).setTitle(R.string.hud_metrics_title)
                    .setMultiChoiceItems(labels,picked,(dialog,i,on)->picked[i]=on)
                    .setNeutralButton(R.string.quick_overlay_all,(dialog,which)->stage(option,Integer.toString(HudMetrics.MAX_STORED)))
                    .setNegativeButton(R.string.cancel,null)
                    .setPositiveButton(R.string.quick_overlay_apply,null).show();
            picker.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
                int selected=0;
                for(int i=0;i<picked.length;i++)if(picked[i])selected|=HudMetrics.bit(i);
                if(selected==0){Toast.makeText(owner,R.string.hud_select_metric,Toast.LENGTH_SHORT).show();return;}
                picker.dismiss();
                stage(option,Integer.toString(HudMetrics.encode(selected)));
            });
        });
        contents.addView(button,new LinearLayout.LayoutParams(-1,-2));
        note(owner.getString(R.string.hud_help));
    }

    private boolean draftExactActive() {
        return option(RenderResolution.TARGET_OPTION)!=null
                && RenderResolution.isTrialExact(RenderResolution.parseTarget(draft.get(RenderResolution.TARGET_OPTION)))
                && !"1".equals(draft.get("runtime.fsr"));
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
        String stored=draft.get(option.key());
        if(!values.contains(stored)&&option.accepts(stored)&&(QuickSettingValues.isCap(option.key())||"output_resolution".equals(option.key())||"screen_ratio".equals(option.key())||RenderResolution.TARGET_OPTION.equals(option.key()))){
            values.add(stored);labels.add(QuickSettingValues.isCap(option.key())?stored+" FPS":stored.replace("x"," × "));
        }
        int current = values.indexOf(stored);
        var dormantTarget=RenderResolution.TARGET_OPTION.equals(option.key())?RenderResolution.parseTarget(stored):null;
        String selected = current >= 0 ? labels.get(current) : RenderResolution.dormantTarget(dormantTarget)
                ? RenderResolution.targetLabel(dormantTarget)+" (saved; unavailable)" : "Saved choice unavailable";
        if(QuickSettingValues.isCap(option.key())){values.add("custom");labels.add(owner.getString(R.string.quick_custom_cap));}
        if("output_resolution".equals(option.key())||"screen_ratio".equals(option.key())||RenderResolution.TARGET_OPTION.equals(option.key())){values.add("custom");labels.add("Custom dimensions");}
        String change=HostedMenuVisuals.changeLabel(!java.util.Objects.equals(stored,saved.get(option.key())),
                option.rebuild(),option.restart(),stored!=null&&live.matches(option.key(),stored));
        boolean toggle=values.size()==2 && labels.contains("On") && labels.contains("Off") && current>=0;
        var button=visuals.new Choice(option.label(),selected,change,toggle);
        button.setOnClickListener(view -> {
            if (saving) return;
            var choice=new ReviewSheet.Builder(owner).setTitle(option.label());
            if(RenderResolution.TARGET_OPTION.equals(option.key()))
                choice.setMessage(RenderResolution.dormantTarget(dormantTarget)?RenderResolution.DORMANT_HELP:RenderResolution.EXACT_HELP);
            choice.setSingleChoiceItems(labels.toArray(new String[0]), current, (dialog, index) -> {
                        String chosen = values.get(index);
                        dialog.dismiss();
                        if("custom".equals(chosen)){
                            if(QuickSettingValues.isCap(option.key()))customCap(option);
                            else if(RenderResolution.TARGET_OPTION.equals(option.key())){
                                var before=RenderResolution.parseTarget(draft.get(option.key()));
                                var size=RenderResolution.isTrialExact(before)?before:RenderResolution.nominal(Integer.parseInt(draft.getOrDefault("render_scale","1")));
                                RenderTargetDialog.show(owner,size,target->stage(option,RenderResolution.targetValue(target)));
                            }else customDimensions(option);
                            return;
                        }
                        Runnable stage = () -> stage(option,chosen);
                        if (option.key().equals("runtime.frame_rate") && !GameFrameRates.OWN.equals(chosen))
                            new ReviewSheet.Builder(owner).setTitle(labels.get(index))
                                    .setMessage(R.string.frame_timing_warning).setNegativeButton(R.string.cancel, null)
                                    .setPositiveButton(R.string.graphics_apply_preset, (d, which) -> stage.run()).show();
                        else stage.run();
                    })
                    .setNegativeButton("Cancel", null).show();
        });
        contents.addView(button);
        if (RenderResolution.TARGET_OPTION.equals(option.key())
                || "render_scale".equals(option.key()) && option(RenderResolution.TARGET_OPTION)==null) {
            // This existing JNI metric measures the last actual rendered game
            // buffer, independently of the requested scale and display output.
            RenderResolution.Size actual = null;
            if (hud != null) {
                try { actual = RenderResolution.unpack(GameHud.renderDimensions()); }
                catch (UnsatisfiedLinkError | RuntimeException unavailable) { /* nominal choices still truthful */ }
            }
            note(RenderResolution.quickBufferNote(actual));
            if(RenderResolution.TARGET_OPTION.equals(option.key())){
                note(RenderResolution.dormantTarget(dormantTarget)?RenderResolution.DORMANT_HELP:RenderResolution.EXACT_HELP);
                if(RenderResolution.isTrialExact(RenderResolution.parseTarget(stored)) && "1".equals(draft.get("runtime.fsr")))
                    note("Temporal FSR is enabled; the exact target will not be applied until FSR is off.");
            }
        }
    }
    private void stage(QuickSettingValues.Option option,String chosen){
        if(saving||!panel.isShowing()||!option.accepts(chosen))return;
        draft.put(option.key(),chosen);
        if(!RenderResolution.TARGET_OPTION.equals(option.key())
                && !("render_scale".equals(option.key()) && draftExactActive()))live.preview(option.key(),chosen);
        int y=scroll.getScrollY();render();scroll.post(()->scroll.scrollTo(0,y));
    }
    private void showCpuMask(QuickSettingValues.Option option) {
        int allowed=CpuScheduling.allowedMask();
        if(allowed==0){note("CPU topology unavailable.");return;}
        int current=Integer.parseInt(draft.getOrDefault(option.key(),"0"));
        var ids=new ArrayList<Integer>();var labels=new ArrayList<String>();
        for(int i=0;i<31;i++)if((allowed&(1<<i))!=0){ids.add(i);labels.add("CPU "+i);}
        boolean[] checked=new boolean[ids.size()];
        for(int i=0;i<ids.size();i++)checked[i]=(current&(1<<ids.get(i)))!=0;
        var button=visuals.button(false);button.setText("Manual CPU cores: "+Integer.bitCount(current));button.setAllCaps(false);
        button.setOnClickListener(v->new ReviewSheet.Builder(owner).setTitle("Manual CPU cores")
                .setMultiChoiceItems(labels.toArray(new String[0]),checked,(d,i,on)->checked[i]=on)
                .setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.quick_overlay_apply,(d,w)->{
                    int mask=0;for(int i=0;i<checked.length;i++)if(checked[i])mask|=1<<ids.get(i);
                    if(mask==0){Toast.makeText(owner,"Select at least one CPU.",Toast.LENGTH_SHORT).show();return;}
                    stage(option,Integer.toString(mask));
                }).show());
        contents.addView(button);
    }

    private void customDimensions(QuickSettingValues.Option option) {
        var input=new android.widget.EditText(owner);
        input.setSingleLine(true);input.setHint("Width x height");input.setText(draft.get(option.key()));
        var dialog=new ReviewSheet.Builder(owner).setTitle(option.label()).setView(input)
                .setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.quick_overlay_apply,null).create();
        dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String value=input.getText().toString().trim().toLowerCase(java.util.Locale.ROOT).replace(" ","");
            if(!option.accepts(value)){input.setError("Enter a supported width x height.");return;}
            dialog.dismiss();stage(option,value);
        }));dialog.show();
    }
    private void customCap(QuickSettingValues.Option option){
        var input=new android.widget.EditText(owner);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input.setHint("15–240");
        input.setText(draft.get(option.key()));
        var dialog=new ReviewSheet.Builder(owner).setTitle(option.label()).setMessage(R.string.quick_cap_range)
                .setView(input).setNegativeButton(R.string.cancel,null).setPositiveButton("Apply",null).create();
        dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String value=input.getText().toString().trim();
            if(!option.accepts(value)){input.setError(owner.getString(R.string.quick_cap_range));return;}
            dialog.dismiss();stage(option,value);
        }));
        dialog.show();
    }
}
