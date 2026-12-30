/* The first screen of a game exported by vitarecomp export-apk (pipeline/apk.py): it puts the game's files (app0) into
 * the app's data folder (Android/data/<package>/files/fs/app0), then starts the game (NativActivity).
 * assets/nativ/data.txt says how they come:
 *   mode inside   the APK carries them (assets/nativ-data/app0.zip): unpacked on the first start, with a progress bar
 *   mode apart    a data file the player copied to the device beside the APK (<name>-data.zip): picked in Android's
 *                 file picker -- or opened with this app from a file manager -- and unpacked from there
 *   id <hex>      which files: a data file names its id in its first entry (nativ-data.txt); another game's is refused.
 *                 fs/app0.id records the id unpacked: a new APK with other files unpacks again
 * Files pushed by `vitarecomp export-apk --install` (adb) come with their app0.id: nothing to unpack. */
package org.projectnativ.app;

import android.app.Activity;
import dev.vitanative.library.ReviewSheet;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.StatFs;
import android.provider.OpenableColumns;
import android.util.Log;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class SetupActivity extends Activity {
    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(dev.vitanative.library.AppInterfaceLanguage.wrap(base));
    }

    private static final String TAG = "Nativ";
    private static final int PICK = 1;
    private static final int PICK_DRIVER = 2;
    private static final int SAVE_LOGS = 3;
    private static final int SAVE_CRASH_REPORT = 4;
    private final HashMap<String, String> info = new HashMap<>();
    private TextView text;
    private TextView setupHeading;
    private ProgressBar bar;
    private Button pick;
    private Button playButton;
    private Button settings;
    private DriverStore drivers;
    private Integer gpuFamily;
    private File fs;
    private volatile boolean busy;

    private static String read(InputStream in) throws Exception {
        StringBuilder s = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            for (String l; (l = r.readLine()) != null; ) s.append(l).append('\n');
        }
        return s.toString();
    }

    private static void parse(String s, HashMap<String, String> into) {
        for (String l : s.split("\n")) { int i = l.indexOf(' '); if (i > 0) into.put(l.substring(0, i), l.substring(i + 1).trim()); }
    }

    @Override
    protected void onCreate(Bundle state) {
        dev.vitanative.library.CrashEvidence.install(this);
        super.onCreate(state);
        String titleId = getIntent().getStringExtra("experimental_title");
        if (dev.vitanative.library.HostedBuild.requiresPreparedLaunch(this)) {
            if (!dev.vitanative.library.HostedBuild.canEnterHostedAcknowledged(this, titleId, getIntent().getStringExtra("vita_profile"))) {
                toast("A verified prepared build is required. Reopen from the library.");
                finish();
                return;
            }
            getIntent().putExtra("prepared_build", true);
        }
        if (getIntent().getStringExtra("vita_profile") == null)
            getIntent().putExtra("vita_profile", dev.vitanative.library.UserProfiles.activeId(this));
        var orientation = dev.vitanative.library.ActivityOrientation.gameplay(this, getIntent(),
                titleId == null ? "PCSE00240" : titleId);
        getIntent().putExtra(dev.vitanative.library.ActivityOrientation.EXTRA_MODE, orientation.name());
        dev.vitanative.library.ActivityOrientation.apply(this, orientation);
        if (getIntent().getBooleanExtra("prepared_build", false)
                && !dev.vitanative.library.HostedBuild.canLaunchPreparedAcknowledged(this, titleId, getIntent().getStringExtra("vita_profile"))) {
            android.widget.Toast.makeText(this, "Prepared build is unavailable.", android.widget.Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        if (dev.vitanative.library.HostedBuild.canLaunchGenerated(this, titleId)) {
            fs = new File(getFilesDir(), "games/" + titleId + "/fs");
            setTitle(getIntent().getStringExtra("game_name"));
        } else {
            fs = new File(getFilesDir(), "games/PCSE00240/fs");
        }
        drivers = new DriverStore(this);
        try { parse(read(getAssets().open("nativ/data.txt")), info); } catch (Exception e) { Log.e(TAG, "no data.txt", e); }
        int padding = Math.round(24 * getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL); box.setGravity(Gravity.TOP);
        box.setPadding(padding, padding, padding, padding);
        setupHeading = new TextView(this);
        setupHeading.setText("Packaged game setup");
        setupHeading.setTextSize(24);
        setupHeading.setTextColor(0xFFF1F5FF);
        setupHeading.setAccessibilityHeading(true);
        setupHeading.setPadding(0, 0, 0, padding / 2);
        text = new TextView(this); text.setTextColor(0xFFB5C4DC); text.setTextSize(16);
        text.setGravity(Gravity.START);
        text.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal); bar.setMax(1000);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFF6AF2CF));
        bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF344660));
        pick = new Button(this); pick.setText("Choose game ZIP");
        pick.setOnClickListener(v -> choose());
        playButton = new Button(this); playButton.setText("Play");
        playButton.setOnClickListener(v -> {
            if (getIntent().hasExtra("dev.vitanative.graphics.v1")) vitaNativeStart();
            else play();
        });
        playButton.setVisibility(android.view.View.GONE);
        settings = new Button(this); settings.setText("Settings");
        settings.setOnClickListener(v -> showSettings());
        box.addView(setupHeading); box.addView(text);
        bar.setContentDescription("Game files import progress");
        box.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        packageAction(box, pick, true); packageAction(box, playButton, true); packageAction(box, settings, false);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(0xFF080F1E);
        LinearLayout centered = new LinearLayout(this);
        centered.setOrientation(LinearLayout.VERTICAL);
        centered.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        scroll.addView(centered);
        int width = getResources().getConfiguration().screenWidthDp;
        centered.addView(box, new LinearLayout.LayoutParams(width > 760
                ? Math.round(760 * getResources().getDisplayMetrics().density) : -1, -2));
        centered.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int available = right - left;
            int cap = Math.round(760 * getResources().getDisplayMetrics().density);
            int desired = available > cap ? cap : -1;
            if (available > 0 && box.getLayoutParams().width != desired) {
                box.getLayoutParams().width = desired;
                box.requestLayout();
            }
        });
        setContentView(scroll);
        String title = getTitle().toString();
        if (installed()) {
            ready();
            vitaNativeStart();
        } else if (dev.vitanative.library.HostedBuild.requiresPreparedLaunch(this)) {
            toast("The prepared build changed. Reopen from the library.");
            finish();
        } else if ("inside".equals(info.get("mode"))) {
            pick.setVisibility(android.view.View.GONE);
            setupHeading.setText("Preparing game files");
            text.setText(title + "\n\nPreparing the game's files (only this once)...");
            unpack(null);
        } else {
            bar.setVisibility(android.view.View.GONE);
            text.setText(title + "\n\nChoose the matching decrypted game data ZIP.");
            Uri u = getIntent() != null && Intent.ACTION_VIEW.equals(getIntent().getAction()) ? getIntent().getData() : null;
            if (u != null) fromUri(u);
        }
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (dev.vitanative.library.HostedBuild.requiresPreparedLaunch(this)) {
            if (i == null || !java.util.Objects.equals(getIntent().getStringExtra("experimental_title"),
                    i.getStringExtra("experimental_title"))
                    || !dev.vitanative.library.HostedBuild.canEnterHostedAcknowledged(this, i.getStringExtra("experimental_title"), i.getStringExtra("vita_profile"))) {
                toast("Reopen the selected prepared build from the library.");
                finish();
                return;
            }
            i.putExtra("prepared_build", true);
        }
        setIntent(i);
        vitaNativeStart();
        if (i != null && Intent.ACTION_VIEW.equals(i.getAction()) && i.getData() != null && !busy && !installed())
            fromUri(i.getData());
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!busy && playButton != null) playButton.setEnabled(true);
    }

    private static long parseLong(String s) { try { return Long.parseLong(s); } catch (Exception e) { return 0; } }

    private boolean installed() {
        if (dev.vitanative.library.HostedBuild.requiresPreparedLaunch(this))
            return dev.vitanative.library.HostedBuild.canLaunchPreparedAcknowledged(this, getIntent().getStringExtra("experimental_title"), getIntent().getStringExtra("vita_profile"));
        if (dev.vitanative.library.HostedBuild.canLaunchGenerated(this,
                getIntent().getStringExtra("experimental_title"))) return true;
        try {
            File id = new File(fs, "app0.id");
            return id.isFile() && read(new FileInputStream(id)).trim().equals(info.get("id")) && new File(fs, "app0").isDirectory();
        } catch (Exception e) { return false; }
    }


    private void vitaNativeStart() {
        if (busy || !installed()) return;
        final Intent reviewed = getIntent();
        Bundle options = reviewed.getBundleExtra("dev.vitanative.graphics.v1");
        if (options == null) {
            if (reviewed.getBooleanExtra("vita_library_hosted", false)) play();
            return;
        }
        String uri = options.getString("driver_uri", "");
        if (uri.isEmpty()) {
            reviewed.removeExtra("vita_native_driver");
            reviewed.removeExtra(dev.vitanative.library.DriverLaunchRecovery.REVISION);
            play();
            return;
        }
        final String revision = options.getString("driver_revision", "");
        final String title = reviewed.getStringExtra("experimental_title") == null
                ? "PCSE00240" : reviewed.getStringExtra("experimental_title");
        final String profile = reviewed.getStringExtra("vita_profile");
        final String edition = reviewed.getStringExtra("vita_cache_version");
        if (!dev.vitanative.library.DriverLaunchRecovery.loaderAvailable(this)
                || dev.vitanative.library.DriverLaunchRecovery.blocked(this, title, revision)) {
            getIntent().removeExtra("vita_native_driver");
            getIntent().removeExtra(dev.vitanative.library.DriverLaunchRecovery.REVISION);
            getIntent().putExtra("vita_cache_driver", "system").putExtra("vita_driver_name", "System driver");
            Toast.makeText(this, dev.vitanative.library.R.string.driver_fallback_system, Toast.LENGTH_LONG).show();
            play();
            return;
        }
        busy = true;
        playButton.setEnabled(false);
        text.setText("Preparing selected GPU driver…");
        new Thread(() -> {
            String failure = null;
            String id = null;
            try {
                android.content.SharedPreferences cache = getSharedPreferences("vita-native-verified-drivers", MODE_PRIVATE);
                if (revision.isEmpty()) throw new java.io.IOException("Reimport the driver before using it.");
                String cacheKey = uri + "#" + revision;
                DriverStore.Driver driver = drivers.find(cache.getString(cacheKey, null));
                if (driver == null) {
                    driver = drivers.install(Uri.parse(uri), revision);
                    cache.edit().putString(cacheKey, driver.id).apply();
                }
                id = driver.id;
            } catch (Exception | LinkageError error) {
                failure = "Selected driver unavailable. Using the system GPU driver.";
                dev.vitanative.library.DriverLaunchRecovery.importFailed(this, profile, title, edition, revision);
                Log.w(TAG, "Vita Native driver import failed", error);
            }
            final String imported = id;
            final String warning = failure;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                ready();
                playButton.setEnabled(true);
                if (getIntent() != reviewed) {
                    vitaNativeStart(); // Do not give a new intent the old requested driver.
                    return;
                }
                getIntent().putExtra("vita_native_driver", imported);
                if (imported != null) getIntent().putExtra(dev.vitanative.library.DriverLaunchRecovery.REVISION, revision);
                else {
                    getIntent().removeExtra(dev.vitanative.library.DriverLaunchRecovery.REVISION);
                    getIntent().putExtra("vita_cache_driver", "system").putExtra("vita_driver_name", "System driver");
                }
                if (warning != null) Toast.makeText(this, warning, Toast.LENGTH_LONG).show();
                play();
            });
        }, "vita-native-driver").start();
    }

    private void play() {
        if (busy || !playButton.isEnabled()) return;
        if (dev.vitanative.library.HostedBuild.requiresPreparedLaunch(this) && !installed()) {
            toast("The prepared build changed. Reopen from the library."); finish(); return;
        }
        playButton.setEnabled(false);
        Intent game = new Intent(this, NativActivity.class);
        game.putExtra("experimental_title", getIntent().getStringExtra("experimental_title"));
        game.putExtra("prepared_build", getIntent().getBooleanExtra("prepared_build", false));
        game.putExtra("game_name", getIntent().getStringExtra("game_name"));
        game.putExtra("hosted_title", getIntent().getStringExtra("experimental_title") == null
                ? "PCSE00240" : getIntent().getStringExtra("experimental_title"));
        DriverStore.Driver driver = getIntent().getBooleanExtra("vita_library_hosted", false) ? null : drivers.selected();
        if (driver != null) game.putExtra(DriverStore.EXTRA_DRIVER, driver.id);
        try {
            Bundle graphics = getIntent().getBundleExtra("dev.vitanative.graphics.v1");
            if (graphics != null) {
                Bundle options = new Bundle();
                for (String key : new String[]{"render_scale", "post_aa", "scale_filter", "graphics_accuracy", "texture_budget", "sharpen", "fps_overlay"}) {
                    options.putInt(key, graphics.getInt(key, 0));
                }
                options.putInt("touch_controls", graphics.getInt("touch_controls", 0));
                options.putString("runtime_settings", graphics.getString("runtime_settings", "{}"));
                game.putExtra("dev.vitanative.graphics.v1", options);
            }
        } catch (android.os.BadParcelableException ignored) {
            // Unreadable extras still allow the game to open with its own settings.
        }
        if (getIntent().hasExtra("dev.vitanative.graphics.v1")) {
            game.removeExtra(DriverStore.EXTRA_DRIVER);
            String imported = getIntent().getStringExtra("vita_native_driver");
            if (imported != null) {
                game.putExtra(DriverStore.EXTRA_DRIVER, imported);
                game.putExtra(dev.vitanative.library.DriverLaunchRecovery.REVISION,
                        getIntent().getStringExtra(dev.vitanative.library.DriverLaunchRecovery.REVISION));
            }
        }
        game.putExtra("vita_profile", getIntent().getStringExtra("vita_profile"));
        game.putExtra(dev.vitanative.library.ActivityOrientation.EXTRA_MODE,
                getIntent().getStringExtra(dev.vitanative.library.ActivityOrientation.EXTRA_MODE));
        game.putExtra(dev.vitanative.library.LibraryReturn.EXTRA_TOKEN,
                getIntent().getStringExtra(dev.vitanative.library.LibraryReturn.EXTRA_TOKEN));
        game.putExtra("vita_backup", getIntent().getBooleanExtra("vita_backup", false));
        game.putExtra("vita_lsfg", getIntent().getBooleanExtra("vita_lsfg", false));
        game.putExtra("vita_zerofg", getIntent().getBooleanExtra("vita_zerofg", false));
        game.putExtra("vita_cache_driver", getIntent().getStringExtra("vita_cache_driver"));
        game.putExtra("vita_driver_fallback_notice", getIntent().getBooleanExtra("vita_driver_fallback_notice", false));
        game.putExtra("vita_driver_name", getIntent().getStringExtra("vita_driver_name"));
        game.putExtra("vita_cache_version", getIntent().getStringExtra("vita_cache_version"));
        game.putExtra("vita_warmup", getIntent().getIntExtra("vita_warmup", 2));
        game.putExtra("vita_dynamic_scale", getIntent().getIntExtra("vita_dynamic_scale", 1));
        game.putExtra("vita_dynamic_min", getIntent().getIntExtra("vita_dynamic_min", 1));
        game.putExtra("vita_dynamic_max", getIntent().getIntExtra("vita_dynamic_max", 0));
        game.putExtra("vita_dynamic_custom_fps", getIntent().getIntExtra("vita_dynamic_custom_fps", 60));
        game.putExtra("vita_dynamic_speed", getIntent().getIntExtra("vita_dynamic_speed", 2));
        game.putExtra("vita_dynamic_recovery_seconds", getIntent().getIntExtra("vita_dynamic_recovery_seconds", 5));
        game.putExtra("vita_frame_pacing", getIntent().getIntExtra("vita_frame_pacing", 1));
        game.putExtra("vita_frame_precision", getIntent().getIntExtra("vita_frame_precision", 1));
        game.putExtra("vita_frame_cap_fps", getIntent().getIntExtra("vita_frame_cap_fps", 0));
        game.putExtra("vita_cpu_hint", getIntent().getIntExtra("vita_cpu_hint", 1));
        game.putExtra("vita_cpu_mask", getIntent().getIntExtra("vita_cpu_mask", 0));
        game.putExtra("vita_cpu_priority", getIntent().getIntExtra("vita_cpu_priority", 1));
        for (String setting : new String[]{"workers_total", "render_workers", "compile_workers", "task_async"})
            game.putExtra("vita_" + setting, getIntent().getIntExtra("vita_" + setting, 1));
        game.putExtra("vita_zero_scale", getIntent().getIntExtra("vita_zero_scale", 1));
        for(String key:new String[]{"menu_activation","menu_chord","menu_keyboard"})
            game.putExtra("vita_"+key,getIntent().getIntExtra("vita_"+key,0));
        for(String key:dev.vitanative.library.QuickMenuAppearance.keys())
            game.putExtra("vita_"+key,dev.vitanative.library.QuickMenuAppearance.normalize(key,getIntent().getIntExtra("vita_"+key,0)));
        for (String name : new String[] { "render_w", "render_h", "output_w", "output_h", "ratio_w", "ratio_h", "screen_zoom", "screen_pos_x", "screen_pos_y", "fsr_input",
                "fsr_sharp", "hud_mask", "protect_text", "rear_speed", "rear_axis", "gyro_calibrate" })
            game.putExtra("vita_" + name, getIntent().getIntExtra("vita_" + name, 0));
        game.putExtra("vita_pipelines", getIntent().getIntExtra("vita_pipelines", 2));
        game.putExtra("vita_pipeline_intensity", getIntent().getIntExtra("vita_pipeline_intensity", 2));
        game.putExtra("vita_pipeline_startup", getIntent().getIntExtra("vita_pipeline_startup", 1));
        game.putExtra("vita_adaptive_fg", getIntent().getBooleanExtra("vita_adaptive_fg", true));
        game.putExtra("vita_fg_multiplier", getIntent().getIntExtra("vita_fg_multiplier", 2));
        game.putExtra("vita_fg_output_cap", getIntent().getIntExtra("vita_fg_output_cap", 0));
        game.putExtra("vita_fg_quality", getIntent().getBooleanExtra("vita_fg_quality", false));
        game.putExtra("vita_fg_flow", getIntent().getIntExtra("vita_fg_flow", 1));
        game.putExtra("vita_fg_cuts", getIntent().getBooleanExtra("vita_fg_cuts", false));
        for (String option : new String[]{"vita_hud_position", "vita_hud_size", "vita_hud_opacity", "vita_hud_color"})
            game.putExtra(option, getIntent().getIntExtra(option,
                    option.equals("vita_hud_position") || option.equals("vita_hud_color") ? 1 : 2));
        Bundle graphicsRequest = getIntent().getBundleExtra("dev.vitanative.graphics.v1");
        Bundle forwarded = game.getBundleExtra("dev.vitanative.graphics.v1");
        if (graphicsRequest != null && forwarded != null) {
            forwarded.putBoolean("exact_half", graphicsRequest.getBoolean("exact_half", false));
            forwarded.putBoolean("trial60", graphicsRequest.getBoolean("trial60", false));
            forwarded.putString(dev.vitanative.library.ControllerProfiles.EXTRA,
                    graphicsRequest.getString(dev.vitanative.library.ControllerProfiles.EXTRA,""));
            forwarded.putString(dev.vitanative.library.TouchMotionOptions.EXTRA,
                    graphicsRequest.getString(dev.vitanative.library.TouchMotionOptions.EXTRA,""));
            forwarded.putIntArray(dev.vitanative.library.GameplayHotkeys.EXTRA,graphicsRequest.getIntArray(dev.vitanative.library.GameplayHotkeys.EXTRA));
            forwarded.putInt("controller_icon_family",graphicsRequest.getInt("controller_icon_family",3));
            game.putExtra("dev.vitanative.graphics.v1", forwarded);
        }
        startActivity(game);
        finish();
    }

    private void ready() {
        busy = false;
        setupHeading.setText("Game files ready");
        text.setText(getTitle());
        bar.setVisibility(android.view.View.GONE);
        pick.setVisibility(android.view.View.GONE);
        playButton.setVisibility(android.view.View.VISIBLE);
        playButton.requestFocus();
        settings.setEnabled(true);
    }

    // Standalone export screen uses the approved launcher colors; Android dialog and picker
    // remain platform-owned. No driver/import/launch behavior is changed.
    private void packageAction(LinearLayout parent, Button button, boolean primary) {
        int dp = Math.round(getResources().getDisplayMetrics().density * 8);
        button.setAllCaps(false);
        button.setTextSize(16);
        button.setMinHeight(Math.round(getResources().getDisplayMetrics().density * 48));
        button.setSingleLine(false);
        android.graphics.drawable.StateListDrawable states = new android.graphics.drawable.StateListDrawable();
        for (int i = 0; i < 4; i++) {
            android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
            shape.setCornerRadius(dp * 1.5f);
            shape.setColor(i == 0 ? 0xFF111B2D : primary ? 0xFF6AF2CF : 0xFF16223A);
            shape.setStroke(i == 1 || i == 2 ? Math.max(1, dp / 2) : Math.max(1, dp / 8),
                    i == 1 || i == 2 ? (primary ? 0xFF080F1E : 0xFF6AF2CF) : 0xFF7385A2);
            int[] state = switch (i) {
                case 0 -> new int[]{-android.R.attr.state_enabled};
                case 1 -> new int[]{android.R.attr.state_focused};
                case 2 -> new int[]{android.R.attr.state_pressed};
                default -> new int[0];
            };
            states.addState(state, shape);
        }
        button.setBackgroundTintList(null);
        button.setBackground(states);
        button.setTextColor(new android.content.res.ColorStateList(new int[][]{
                {-android.R.attr.state_enabled}, {}}, new int[]{0xFFA1AEC3, primary ? 0xFF080F1E : 0xFFF1F5FF}));
        button.setPadding(dp * 2, dp, dp * 2, dp);
        var lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp;
        parent.addView(button, lp);
    }

    private void showSettings() {
        if (busy) return;
        new ReviewSheet.Builder(this).setTitle("Settings")
                .setItems(new String[] {"GPU driver", "Export session logs", "Export crash report"}, (d, which) -> {
                    if (which == 0) showGpuSettings();
                    else chooseDiagnosticDestination(which == 1 ? SAVE_LOGS : SAVE_CRASH_REPORT);
                })
                .setPositiveButton("Done", null).show();
    }

    private void showGpuSettings() {
        if (gpuFamily == null) gpuFamily = drivers.deviceFamily();
        boolean custom = gpuFamily != DriverPackage.UNKNOWN;
        ReviewSheet.Builder dialog = new ReviewSheet.Builder(this)
                .setTitle("Settings · GPU driver" + (custom ? " (" + DriverPackage.familyName(gpuFamily) + ")" : ""))
                .setPositiveButton("Done", null);
        if (!custom) {
            dialog.setMessage("System driver\n\nCustom Vulkan drivers require an ARM64 device with a Qualcomm Adreno, "
                    + "Arm Mali or Samsung Xclipse GPU.")
                    .show();
            return;
        }
        List<DriverStore.Driver> installed = drivers.list();
        DriverStore.Driver active = drivers.selected();
        String[] labels = new String[installed.size() + 1];
        labels[0] = DriverStore.SYSTEM;
        int checked = 0;
        for (int i = 0; i < installed.size(); i++) {
            DriverStore.Driver driver = installed.get(i);
            labels[i + 1] = driver.label;
            if (active != null && active.id.equals(driver.id)) checked = i + 1;
        }
        dialog.setSingleChoiceItems(labels, checked, (d, which) -> {
            if (!drivers.select(which == 0 ? null : installed.get(which - 1))) {
                toast("Could not save the GPU driver selection.");
                d.dismiss();
                showGpuSettings();
            }
        }).setNeutralButton("Import ZIP", (d, which) -> choose(PICK_DRIVER));
        if (!installed.isEmpty()) dialog.setNegativeButton("Remove…", (d, which) -> removeDriver(installed));
        dialog.show();
    }

    private void removeDriver(List<DriverStore.Driver> installed) {
        String[] labels = installed.stream().map(driver -> driver.label).toArray(String[]::new);
        new ReviewSheet.Builder(this).setTitle("Remove a GPU driver")
                .setNegativeButton("Cancel", (d, which) -> showGpuSettings())
                .setItems(labels, (d, which) -> {
                    DriverStore.Driver driver = installed.get(which);
                    new ReviewSheet.Builder(this).setTitle("Remove GPU driver?")
                            .setMessage(driver.label)
                            .setNegativeButton("Cancel", (confirm, button) -> showGpuSettings())
                            .setPositiveButton("Remove", (confirm, button) -> {
                                if (!drivers.remove(driver)) toast("Could not remove the GPU driver.");
                                showGpuSettings();
                            }).show();
                }).show();
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private void importDriver(Uri uri) {
        setSettingsBusy("Importing GPU driver...");
        new Thread(() -> {
            DriverStore.Driver installed = null;
            String error = null;
            try {
                installed = drivers.install(uri);
            } catch (Exception e) {
                Log.w(TAG, "Could not import GPU driver", e);
                error = "Could not import the GPU driver. " + e.getMessage();
            }
            final DriverStore.Driver driver = installed;
            final String message = error;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                setSettingsBusy(null);
                if (message != null) {
                    new ReviewSheet.Builder(this).setTitle("GPU driver import failed").setMessage(message)
                            .setPositiveButton("OK", (d, which) -> showGpuSettings()).show();
                    return;
                }
                if (!drivers.select(driver)) toast("Driver installed. Could not save the selection.");
                showGpuSettings();
            });
        }, "driver-import").start();
    }

    private void setSettingsBusy(String message) {
        busy = message != null;
        settings.setEnabled(!busy);
        pick.setEnabled(!busy);
        playButton.setEnabled(!busy);
        settings.setText(busy ? message : "Settings");
    }

    private String reviewedDiagnostics;
    private int reviewedDiagnosticRequest;

    private void chooseDiagnosticDestination(int request) {
        boolean crashReport = request == SAVE_CRASH_REPORT;
        if (!crashReport && !DiagnosticsExport.hasLogs(fs.getParentFile())) {
            toast("No session logs yet. Start the game to create a log.");
            return;
        }

        setSettingsBusy("Preparing redacted preview...");
        new Thread(() -> {
            String preview = DiagnosticsExport.preview(getApplicationContext(), fs.getParentFile(), crashReport);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                setSettingsBusy(null);
                new ReviewSheet.Builder(this).setTitle(crashReport ? "Local crash report" : "Redacted session diagnostics")
                        .setMessage(preview).setNegativeButton("Close", null)
                        .setPositiveButton("Export", (d, which) -> {
                            reviewedDiagnostics = preview;
                            reviewedDiagnosticRequest = request;
                            Intent save = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                                    .setType("application/zip").putExtra(Intent.EXTRA_TITLE,
                                            crashReport ? "nativ-crash-report.zip" : "nativ-session-logs.zip");
                            try { startActivityForResult(save, request); }
                            catch (ActivityNotFoundException | SecurityException unavailable) {
                                reviewedDiagnostics = null;
                                toast("Android's file picker is unavailable.");
                            }
                        }).show();
            });
        }, "redacted-diagnostics-preview").start();
    }

    private void exportDiagnostics(Uri destination, boolean crashReport, String reviewed) {
        setSettingsBusy(crashReport ? "Exporting crash report..." : "Exporting session logs...");
        new Thread(() -> {
            boolean saved = false;
            try {
                DiagnosticsExport.save(getApplicationContext(), destination, reviewed);
                saved = true;
            } catch (Exception e) {
                Log.w(TAG, "Could not export diagnostics", e);
            }
            final boolean completed = saved;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                setSettingsBusy(null);
                if (completed) toast(crashReport ? "Crash report saved." : "Session logs saved.");
                else toast("Could not save the export. Try another folder.");
            });
        }, "diagnostics-export").start();
    }

    private void choose() {
        choose(PICK);
    }

    private void choose(int request) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[] {"application/zip", "application/x-zip-compressed", "application/octet-stream"});
        startActivityForResult(i, request);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == PICK_DRIVER && !busy) {
            if (res == RESULT_OK && data != null && data.getData() != null) importDriver(data.getData());
            else showGpuSettings();
        }
        if (req == SAVE_LOGS || req == SAVE_CRASH_REPORT) {
            String reviewed = reviewedDiagnosticRequest == req ? reviewedDiagnostics : null;
            reviewedDiagnostics = null;
            reviewedDiagnosticRequest = 0;
            if (res == RESULT_OK && data != null && data.getData() != null) {
                if (reviewed != null) exportDiagnostics(data.getData(), req == SAVE_CRASH_REPORT, reviewed);
                else toast("Preview expired. Open diagnostics again.");
            }
        }
        if (req == PICK && res == RESULT_OK && data != null && data.getData() != null) fromUri(data.getData());
    }

    private void fromUri(Uri u) {
        if (dev.vitanative.library.HostedBuild.requiresPreparedLaunch(this)) {
            toast("Review new game sources in the library."); return;
        }
        if (busy) return;
        pick.setEnabled(false);
        bar.setProgress(0);
        bar.setVisibility(android.view.View.VISIBLE);
        text.setText("Checking and importing game files…");
        unpack(u);
    }

    private void fail(String why) {
        runOnUiThread(() -> {
            busy = false;
            settings.setEnabled(true);
            setupHeading.setText("Game data import failed");
            text.setText(why); bar.setVisibility(android.view.View.GONE);
            if (!"inside".equals(info.get("mode"))) { pick.setEnabled(true); pick.setVisibility(android.view.View.VISIBLE); }
        });
    }

    private void unpack(Uri uri) {
        if (dev.vitanative.library.HostedBuild.requiresPreparedLaunch(this)) {
            toast("Review new game sources in the library."); return;
        }
        busy = true;
        settings.setEnabled(false);
        new Thread(() -> {
            java.nio.file.Path staging = null;
            File stamp = new File(fs, "app0.id");
            File newStamp = new File(fs, ".app0.id.import");
            try (var session = new dev.vitanative.library.HostedSaves(getFilesDir(), "PCSE00240").openSession()) {
                long limit = parseLong(info.get("bytes"));
                if (limit <= 0) throw new java.io.IOException("The build is missing its game data metadata.");
                staging = dev.vitanative.library.GameDataStorage.stageApp(this, "PCSE00240", fs.toPath());
                if (staging.toFile().getUsableSpace() < limit + (64L << 20)) {
                    throw new java.io.IOException("The game's files need " + (limit >> 20) + " MB of free space.");
                }
                int[] lastProgress = {0};
                InputStream input = uri == null ? getAssets().open("nativ-data/app0.zip")
                        : getContentResolver().openInputStream(uri);
                dev.vitanative.library.VitaDump.extract(input, staging, "PCSE00240", info.get("id"), limit, size -> {
                    int progress = (int) (size * 1000 / limit);
                    if (progress >= lastProgress[0] + 5) {
                        lastProgress[0] = progress;
                        runOnUiThread(() -> bar.setProgress(progress));
                    }
                });
                java.nio.file.Files.write(newStamp.toPath(), (info.get("id") + "\n").getBytes(StandardCharsets.UTF_8));
                dev.vitanative.library.GameDataStorage.installApp(this, "PCSE00240", staging);
                moveData(newStamp, stamp);
                runOnUiThread(this::ready);
            } catch (Exception error) {
                Log.e(TAG, "Importing game files", error);
                fail("Could not import game files. " + error.getMessage());
            } finally {
                if (staging != null) delete(staging.toFile());
                delete(newStamp);
            }
        }, "vita-game-import").start();
    }

    private static void moveData(File source, File destination) throws java.io.IOException {
        java.nio.file.Files.move(source.toPath(), destination.toPath(),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    private static void delete(File f) {
        File[] l = f.listFiles();
        if (l != null) for (File c : l) delete(c);
        f.delete();
    }

    /* the zip's current entry as a stream whose close() leaves the zip open */
    private static final class NonClosing extends java.io.FilterInputStream {
        NonClosing(InputStream in) { super(in); }
        @Override public void close() { }
    }
}
