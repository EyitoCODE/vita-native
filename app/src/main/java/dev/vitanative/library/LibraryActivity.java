package dev.vitanative.library;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.ActivityOptions;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.StateListDrawable;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.StatFs;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.format.Formatter;
import android.view.Display;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.IOException;
import java.io.OutputStream;
import java.util.List;

/** Renders setup, the catalog, and profile settings. File imports and native execution are delegated to their owners. */
public final class LibraryActivity extends Activity {
    private static final String PLAY = "dev.vitanative.library.PLAY";
    private static final String RETURN_TO_LIBRARY = "dev.vitanative.library.RETURN_TO_LIBRARY";
    private static final String TITLE_ID = "title_id";
    private static final int IMPORT_USER = 3;
    private static final int IMPORT_DRIVER = 4;
    private static final int IMPORT_SAVE = 20;
    private static final int EXPORT_SAVE = 21;
    private static final int IMPORT_DLC = 22;
    private static final int IMPORT_VITA3K = 23;
    private static final int IMPORT_BUILD = 24;
    private static final int EXPORT_BUILD = 25;
    private static final int MOVE_BUILD = 26;
    private static final int CHOOSE_NATIVE_STORAGE = 27;
    private static final int MANAGE_GAME_FILES = 28;
    private static final java.util.concurrent.Executor SAVE_WORKER =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private static final int TEXT = BrandColors.TEXT;
    private static final int SUBTLE = BrandColors.SUBTLE;
    private static final int SURFACE = BrandColors.SURFACE;
    private static final int FOCUS = BrandColors.HIGHLIGHT;
    private static final int ACCENT = BrandColors.ACCENT;
    private static final int BACKGROUND = BrandColors.BACKGROUND;
    private static final String PROJECT = "https://github.com/EyitoCODE/vita-native";
    private static final String[] LAUNCH_CHOICES = {"Open immediately", "Confirm before opening"};
    private static final String[] DISPLAY_CHOICES = {"Android default", "Prefer a secondary display"};
    private static final String NATIVE_GRAPHICS = "dev.vitanative.graphics.v1";
    private static final String[] RENDER_SCALES = {"Default", "1× · 960 × 544",
            "2× · 1920 × 1088", "3× · 2880 × 1632", "4× · 3840 × 2176", "5× · 4800 × 2720", "6× · 5760 × 3264"};
    private static final String[] GRAPHICS_TOGGLE = {"Default", "Off", "On"};
    private static final String[] OSD_CHOICES = {"Default", "Off", "Basic", "Full"};
    private static final String SHOULDER_NAV = "shoulder_navigation";
    private static final String STARTUP = "startup";
    private static final String DESKTOP_CONTROLS = "desktop_controls";
    private enum Tab {
        LIBRARY("Library"), BUILDS("Builds"), STORAGE("Storage"), SETTINGS("Settings");

        final String label;

        Tab(String label) {
            this.label = label;
        }
    }

    private enum Section {
        LIBRARY("Library"), CONSOLE("Console"), GRAPHICS("Graphics"), CONTROLS("Controls"),
        SCREENS("Screens"), SAVES("Saves"), USERS("Users"), APP("App"), HELP("Help"), DEVELOPER("Developer"),
        ABOUT("About"), DLC("DLC"), BUILD_FILES("Build files");

        final String label;

        Section(String label) {
            this.label = label;
        }
    }

    private enum SetupStep { SOURCE, VITA3K, VITA3K_PLUS, NATIVE_STORAGE, FOLDERS }

    private static final int[] FILTERS = {R.string.all_games, R.string.built_games, R.string.unbuilt_games};
    private int filter;
    private Tab active = Tab.LIBRARY;
    private Section section = Section.LIBRARY;
    private int settingsPage;
    private Button sectionButton;
    private UserProfiles profiles;
    private SharedPreferences preferences;
    private LibrarySettings librarySettings;
    private RuntimeSettings runtimeSettings;
    private AppUpdates appUpdates;
    private final java.util.Map<Game, HostedBuild> hostedBuilds = new java.util.HashMap<>();
    private List<LibraryFiles.Entry> libraryEntries = List.of(
            new LibraryFiles.Entry(Game.SUPPORTED.get(0), null));
    private boolean catalogLoaded;
    private boolean scanning;
    private boolean scanAgain;
    private int unavailableLocations;
    private Game selected = Game.SUPPORTED.get(0);
    private Game editingGame;
    private boolean gameSettingsFromLibrary;
    private boolean gameSettingsOverview;
    private String driverScope;
    private String savePickerTitle;
    private String buildPickerTitle;
    private String savePickerBackup;
    private String dlcPickerTitle;
    private boolean saving;
    private SetupStep setupStep;
    private String setupSaveSummary = "";
    private Uri pendingVita3kUser;
    private TextView title;
    private TextView details;
    private Button playButton;
    private Button gameSettingsButton;
    private TextView status;
    private TextView buildState;
    private Button buildPlay;
    private TextView availableSpace;
    private TextView connectedDisplay;
    private final java.util.List<View> libraryCards = new java.util.ArrayList<>();

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        runtimeSettings = new RuntimeSettings(this);
        appUpdates = new AppUpdates(this, () -> {
            if (active == Tab.SETTINGS && section == Section.ABOUT && settingsPage == 3) refreshSettings(false);
        });
        profiles = new UserProfiles(this);
        preferences = profiles.settings();
        RuntimeSettings.migrate(preferences);
        librarySettings = new LibrarySettings(this, state, () -> showPage(false), this::refreshLibrary,
                value -> status.setText(value), () -> libraryEntries.stream().map(LibraryFiles.Entry::game)
                        .collect(java.util.stream.Collectors.toList()));
        if (effectiveChoice(null, STARTUP) == 1) {
            active = Tab.valueOf(preferences.getString("last_tab", Tab.LIBRARY.name()));
        }
        if (state != null) {
            int restoredFilter = state.getInt("filter");
            filter = restoredFilter >= 0 && restoredFilter < FILTERS.length ? restoredFilter : 0;
            String savedTab = state.getString("tab");
            if (savedTab != null) active = Tab.valueOf(savedTab);
            section = Section.valueOf(state.getString("section", Section.LIBRARY.name()));
            settingsPage = state.getInt("settings_page");
            Game restored = Game.restore(state.getString("selected"), state.getString("selected_name"), state.getString("selected_version"));
            if (restored != null) selected = restored;
            editingGame = Game.restore(state.getString("editing_game"), state.getString("editing_name"), state.getString("editing_version"));
            if (editingGame != null && section == Section.LIBRARY) {
                section = Section.CONSOLE;
                settingsPage = 0;
            }
            gameSettingsFromLibrary = state.getBoolean("game_settings_from_library");
            gameSettingsOverview = state.getBoolean("game_settings_overview");
            driverScope = state.getString("driver_scope");
            savePickerTitle = state.getString("save_picker_title");
            buildPickerTitle = state.getString("build_picker_title");
            savePickerBackup = state.getString("save_picker_backup");
            dlcPickerTitle = state.getString("dlc_picker_title");
            pendingVita3kUser = state.getParcelable("pending_user", Uri.class);
            String step = state.getString("setup_step");
            if (step != null) setupStep = SetupStep.valueOf(step);
            setupSaveSummary = state.getString("setup_save_summary", "");
        } else if (new LibraryFiles(this).needsSetup()) {
            setupStep = SetupStep.SOURCE;
        }
        getWindow().setStatusBarColor(BACKGROUND);
        getWindow().setNavigationBarColor(BACKGROUND);
        showPage(false);
        if (pendingVita3kUser != null) addProfile(pendingVita3kUser);
        if (setupStep == null) handleLaunch(getIntent());
    }

    // Only the UI thread publishes a catalog. If a folder changes during a scan, run another pass after it completes.
    private void refreshLibrary() {
        if (scanning) {
            scanAgain = true;
            return;
        }
        scanning = true;
        new Thread(() -> {
            LibraryFiles.Catalog discovered = new LibraryFiles(this).catalog();
            runOnUiThread(() -> {
                scanning = false;
                if (isDestroyed() || isFinishing()) return;
                List<LibraryFiles.Entry> previousEntries = libraryEntries;
                libraryEntries = discovered.entries();
                catalogLoaded = true;
                unavailableLocations = discovered.unavailable();
                if (active == Tab.SETTINGS && editingGame == null && section == Section.SAVES
                        && !libraryEntries.stream().map(LibraryFiles.Entry::game).collect(java.util.stream.Collectors.toList())
                                .equals(previousEntries.stream().map(LibraryFiles.Entry::game)
                                        .collect(java.util.stream.Collectors.toList()))) showPage(false);
                if (setupStep == null && active == Tab.LIBRARY) {
                    Object focused = getCurrentFocus() == null ? null : getCurrentFocus().getTag();
                    showPage(false);
                    View target = focused == null ? null : getWindow().getDecorView().findViewWithTag(focused);
                    if (target != null) target.requestFocusFromTouch();
                }
                if (scanAgain) {
                    scanAgain = false;
                    refreshLibrary();
                }
                if (setupStep == null && PLAY.equals(getIntent().getAction())) handleLaunch(getIntent());
            });
        }, "vita-library-scan").start();
    }

    @Override protected void onResume() {
        super.onResume();
        if (setupStep != null) {
            showSetup();
            return;
        }
        appUpdates.onResume();
        if (editingGame != null && (!canOpenGameSettings(editingGame)
                || hostedBuildFor(editingGame).canBuild() && (gameSettingsOverview || section == Section.BUILD_FILES))) {
            showPage(false);
        }
        else if (active == Tab.SETTINGS && section == Section.LIBRARY && editingGame == null
                && librarySettings.showingPlaytime()) showPage(false);
        else refreshPage();
        refreshLibrary();
    }

    @Override protected void onPause() {
        appUpdates.onPause();
        super.onPause();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (setupStep == null) handleLaunch(intent);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString("selected", selected.titleId());
        state.putString("selected_name", selected.name());
        state.putString("selected_version", selected.version());
        state.putString("tab", active.name());
        state.putInt("filter", filter);
        state.putString("section", section.name());
        state.putInt("settings_page", settingsPage);
        if (editingGame != null) {
            state.putString("editing_game", editingGame.titleId());
            state.putString("editing_name", editingGame.name());
            state.putString("editing_version", editingGame.version());
        }
        state.putBoolean("game_settings_from_library", gameSettingsFromLibrary);
        state.putBoolean("game_settings_overview", gameSettingsOverview);
        if (driverScope != null) state.putString("driver_scope", driverScope);
        state.putString("save_picker_title", savePickerTitle);
        state.putString("build_picker_title", buildPickerTitle);
        state.putString("save_picker_backup", savePickerBackup);
        state.putString("dlc_picker_title", dlcPickerTitle);
        if (pendingVita3kUser != null) state.putParcelable("pending_user", pendingVita3kUser);
        if (setupStep != null) state.putString("setup_step", setupStep.name());
        state.putString("setup_save_summary", setupSaveSummary);
        librarySettings.save(state);
        super.onSaveInstanceState(state);
    }

    private void openSetup(SetupStep step) {
        if (saving) return;
        setupStep = step;
        showSetup();
    }

    // The setup state survives activity recreation so Android can return a folder picker result to the same step.
    private void showSetup() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        android.widget.FrameLayout host = new android.widget.FrameLayout(this);
        host.addView(new FloatingShapesView(this, true), new android.widget.FrameLayout.LayoutParams(-1, -1));
        host.addView(scroll, new android.widget.FrameLayout.LayoutParams(-1, -1));
        LinearLayout page = new LinearLayout(this);
        int padding = dp(24);
        page.setPadding(padding, padding, padding, padding);
        page.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(page);
        heading(page, getString(R.string.setup_title), 28, TEXT).setAccessibilityHeading(true);
        page.addView(new View(this), new LinearLayout.LayoutParams(-1, dp(8)));
        switch (setupStep) {
            case SOURCE -> {
                heading(page, getString(R.string.setup_source), 18, TEXT);
                action(page, getString(R.string.setup_use_vita3k), true, () -> openSetup(SetupStep.VITA3K));
                action(page, getString(R.string.setup_use_vita3k_plus), false, () -> openSetup(SetupStep.VITA3K_PLUS));
                action(page, getString(R.string.setup_manual), false, () -> openSetup(SetupStep.NATIVE_STORAGE));
                action(page, getString(R.string.setup_later), false, this::finishSetup);
            }
            case VITA3K, VITA3K_PLUS -> {
                String app = setupStep == SetupStep.VITA3K ? "Vita3K" : "Vita3K Plus";
                heading(page, getString(R.string.setup_choose_storage, app), 18, TEXT);
                heading(page, getString(R.string.setup_storage_help), 15, SUBTLE);
                heading(page, getString(R.string.setup_vita3k_read_only), 15, TEXT);
                heading(page, getString(R.string.setup_save_help), 15, SUBTLE);
                action(page, getString(R.string.setup_choose_link, app), true, this::pickVita3kSource);
                action(page, getString(R.string.setup_manual), false, () -> openSetup(SetupStep.NATIVE_STORAGE));
                action(page, getString(R.string.back), false, () -> openSetup(SetupStep.SOURCE));
            }
            case NATIVE_STORAGE -> {
                heading(page, getString(R.string.native_storage_title), 20, TEXT);
                heading(page, getString(R.string.native_storage_help), 15, SUBTLE);
                addNativeStorageControls(page);
                action(page, getString(R.string.native_storage_continue), false, () -> openSetup(SetupStep.FOLDERS));
            }
            case FOLDERS -> {
                LibraryFiles files = new LibraryFiles(this);
                LibraryFiles.Vita3kSource source = files.vita3kSource();
                if (source != null) {
                    heading(page, getString(R.string.setup_linked, source.app()), 19, TEXT);
                    heading(page, LibraryFiles.path(source.root()), 15, SUBTLE);
                    heading(page, getString(R.string.setup_vita3k_read_only), 15, TEXT);
                    java.util.ArrayList<String> found = new java.util.ArrayList<>();
                    if (source.games() != null) found.add("games");
                    if (source.dlc() != null) found.add("DLC");
                    if (source.licenses() != null) found.add("licenses");
                    if (source.users() != null) found.add("save locations");
                    heading(page, found.isEmpty() ? getString(R.string.setup_no_game_folders) : "Available from this folder: "
                            + String.join(", ", found) + ".", 15, SUBTLE);
                    if (!setupSaveSummary.isEmpty()) {
                        heading(page, setupSaveSummary, 15, TEXT)
                                .setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
                    }
                    if (source.users() != null) {
                        action(page, getString(R.string.setup_import_linked_saves, source.app()), false,
                                () -> chooseSetupSaveUser(files, source));
                    }
                    action(page, getString(R.string.setup_change_folder), false, () -> openSetup(SetupStep.SOURCE));
                    action(page, getString(R.string.setup_disconnect_folder), false, () -> {
                        if (saving) return;
                        files.setVita3kSource(null);
                        setupSaveSummary = "";
                        showSetup();
                    });
                } else {
                    heading(page, getString(R.string.setup_choose_folders), 15, SUBTLE);
                    action(page, getString(R.string.setup_link_folder), false, () -> openSetup(SetupStep.SOURCE));
                }
                VitaNativeStorage storage = new VitaNativeStorage(this);
                settingRow(page, getString(R.string.native_storage_title), nativeLocationLabel(storage),
                        () -> openSetup(SetupStep.NATIVE_STORAGE));
                for (LibraryFiles.Kind kind : LibraryFiles.Kind.values()) {
                    Uri folder = files.primary(kind);
                    String description = folder == null ? switch (kind) {
                        case GAME -> getString(R.string.setup_game_folders);
                        case DLC -> getString(R.string.setup_addons);
                        case BUILD -> getString(R.string.setup_build_storage);
                    } : LibraryFiles.path(folder);
                    settingRow(page, kind.label, description, () -> librarySettings.chooseRoot(kind, true));
                }
                HostedBuild builder = new HostedBuild(this);
                if (builder.canBuild()) {
                    boolean hasFirmware = new FirmwareStore(this).ready();
                    settingRow(page, getString(R.string.firmware_setup),
                            getString(hasFirmware ? R.string.firmware_saved : R.string.firmware_setup_needed),
                            () -> startActivity(builder.intent().putExtra("firmware_only", true)));
                }
                action(page, getString(R.string.setup_open_library), true, this::finishSetup);
            }
        }
        status = heading(page, "", 15, TEXT);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        setContentView(host);
    }

    String nativeLocationLabel(VitaNativeStorage storage) {
        Uri folder = storage.location();
        return folder == null ? getString(R.string.native_storage_internal) : LibraryFiles.path(folder);
    }

    void openNativeStorage() {
        switchTab(Tab.STORAGE, false);
    }

    private void addNativeStorageControls(LinearLayout page) {
        VitaNativeStorage storage = new VitaNativeStorage(this);
        heading(page, nativeLocationLabel(storage), 15, TEXT);
        action(page, getString(R.string.native_storage_choose), true, this::pickNativeStorage);
        if (storage.location() != null) {
            if (GameDataStorage.supportsDirectFiles(storage.location())) {
                if (android.os.Environment.isExternalStorageManager()) {
                    action(page, getString(R.string.native_storage_move_games), false, this::moveGameData);
                } else {
                    action(page, getString(R.string.native_storage_allow_direct), false, this::requestDirectGameFiles);
                }
            }
            if (storage.hasSyncError()) heading(page, getString(R.string.native_storage_sync_error), 15, SUBTLE);
            action(page, getString(R.string.native_storage_sync), false, () ->
                    runFileTask(getString(R.string.native_storage_failed), () -> {
                        storage.sync();
                        return getString(R.string.native_storage_synced);
                    }, this::nativeStorageResult));
            action(page, getString(R.string.native_storage_use_internal), false, () ->
                    runFileTask(getString(R.string.native_storage_failed), () -> {
                        storage.useInternal();
                        return getString(R.string.native_storage_internal);
                    }, this::nativeStorageResult));
        }
    }

    private void requestDirectGameFiles() {
        if (saving) return;
        try {
            startActivityForResult(new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName())), MANAGE_GAME_FILES);
        } catch (ActivityNotFoundException unavailable) {
            saveResult(getString(R.string.native_storage_permission_unavailable));
        }
    }

    private void moveGameData() {
        runFileTask(getString(R.string.native_storage_move_failed), () -> {
            new VitaNativeStorage(this).moveGameData();
            return getString(R.string.native_storage_games_moved);
        }, this::nativeStorageResult);
    }

    private void pickNativeStorage() {
        if (saving) return;
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), CHOOSE_NATIVE_STORAGE);
        } catch (ActivityNotFoundException unavailable) {
            saveResult("Android’s folder picker is unavailable.");
        }
    }

    private void handleNativeStorage(Intent data) {
        Uri tree = data.getData();
        int required = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        if ((data.getFlags() & required) != required) {
            saveResult(getString(R.string.native_storage_needs_access));
            return;
        }
        status.setText(getString(R.string.native_storage_copying));
        runFileTask(getString(R.string.native_storage_failed), () -> {
            new VitaNativeStorage(this).configure(tree);
            return getString(R.string.native_storage_synced);
        }, this::nativeStorageResult);
    }

    private void nativeStorageResult(String message) {
        showPage(false);
        saveResult(message);
    }

    private void pickVita3kSource() {
        if (saving) return;
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(picker, IMPORT_VITA3K);
        } catch (ActivityNotFoundException unavailable) {
            status.setText("Android’s folder picker is unavailable.");
        }
    }

    private void linkVita3kSource(Intent data) {
        if (setupStep != SetupStep.VITA3K && setupStep != SetupStep.VITA3K_PLUS) return;
        String app = setupStep == SetupStep.VITA3K ? "Vita3K" : "Vita3K Plus";
        Uri tree = data.getData();
        LibraryFiles files = new LibraryFiles(this);
        status.setText("Checking the " + app + " folder…");
        runFileTask("Could not link " + app, () -> {
            try {
                LibraryFiles.Vita3kSource source = files.inspectVita3k(tree, app);
                Uri managed = new VitaNativeStorage(this).location();
                if (managed != null && LibraryFiles.overlaps(getContentResolver(), LibraryFiles.treeDocument(tree), managed)) {
                    throw new IOException("Choose a Vita3K folder separate from Vita Native storage.");
                }
                getContentResolver().takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                if (new HostedBuild(this).canBuild()) {
                    try {
                        new FirmwareStore(this).importLinked(files, source);
                    } catch (Exception unavailable) {
                        android.util.Log.w("VitaNativeFirmware", "Linked firmware needs manual setup", unavailable);
                    }
                }
                return source;
            } catch (SecurityException unavailable) {
                throw new IOException("Android could not grant access. Choose the emulator’s folder in shared storage.");
            }
        }, source -> {
            files.setVita3kSource(source);
            setupSaveSummary = "";
            openSetup(SetupStep.NATIVE_STORAGE);
            if (source.users() != null) chooseSetupSaveUser(files, source);
        });
    }

    private void chooseSetupSaveUser(LibraryFiles files, LibraryFiles.Vita3kSource source) {
        if (saving) return;
        runFileTask("Could not read " + source.app() + " saves", () -> files.vita3kSaveUsers(source), users -> {
            if (users.isEmpty()) {
                setupSaveSummary = "No " + source.app() + " save folders found.";
                showSetup();
            } else if (users.size() == 1) {
                importSetupSaves(files, source.app(), users.get(0));
            } else {
                new AlertDialog.Builder(this).setTitle("Choose a " + source.app() + " save user")
                        .setItems(users.stream().map(user -> "User " + user.name()).toArray(String[]::new),
                                (dialog, index) -> importSetupSaves(files, source.app(), users.get(index)))
                        .setNegativeButton("Skip save import", null).show();
            }
        });
    }

    private void importSetupSaves(LibraryFiles files, String app, LibraryFiles.Vita3kSaveUser user) {
        status.setText("Copying saves from " + app + " user " + user.name() + "…");
        runFileTask("Could not copy " + app + " saves", () -> files.importVita3kSaves(user), result -> {
            setupSaveSummary = result.copied() + (result.copied() == 1 ? " save copied" : " saves copied")
                    + (result.existing() == 0 ? "" : " · Kept " + result.existing() + " existing")
                    + (result.unavailable() == 0 ? "" : " · Couldn’t copy " + result.unavailable());
            showSetup();
        });
    }

    // Completing setup unlocks the library and gives a pending title launch a chance to continue.
    private void finishSetup() {
        if (saving) return;
        new LibraryFiles(this).finishSetup();
        setupStep = null;
        appUpdates.onResume();
        active = Tab.LIBRARY;
        showPage(true);
        refreshLibrary();
        handleLaunch(getIntent());
    }

    private void showPage(boolean focusTab) {
        if (setupStep != null) {
            showSetup();
            return;
        }
        title = details = buildState = availableSpace = connectedDisplay = null;
        playButton = buildPlay = gameSettingsButton = null;
        if (editingGame != null && !canOpenGameSettings(editingGame)) editingGame = null;
        if (editingGame == null && section.ordinal() >= Section.DLC.ordinal()) section = Section.LIBRARY;
        sectionButton = null;
        int width = getResources().getConfiguration().screenWidthDp;
        boolean compactLibrary = active == Tab.LIBRARY && compactLibraryLayout();
        boolean navigation = showsNavigationBar();
        int sidePadding = dp(width < 480 ? 16 : compactLibrary ? 18 : 28);
        android.widget.FrameLayout host = new android.widget.FrameLayout(this);
        host.addView(new FloatingShapesView(this, true),
                new android.widget.FrameLayout.LayoutParams(-1, -1));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        host.addView(root, new android.widget.FrameLayout.LayoutParams(-1, -1));
        buildToolbar(root, sidePadding, navigation);
        ScrollView viewport = new ScrollView(this);
        viewport.setFillViewport(true);
        viewport.setVerticalScrollBarEnabled(false);
        viewport.setOverScrollMode(View.OVER_SCROLL_NEVER);
        root.addView(viewport, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(sidePadding, 0, sidePadding, dp(24));
        viewport.addView(page);

        Button selectedTab = null;
        if (active == Tab.LIBRARY) {
            HorizontalScrollView filterRail = new HorizontalScrollView(this);
            filterRail.setHorizontalScrollBarEnabled(false);
            filterRail.setClipToPadding(false);
            LinearLayout tabs = new LinearLayout(this);
            tabs.setPadding(0, dp(compactLibrary ? 2 : 6), 0, dp(compactLibrary ? 6 : 14));
            filterRail.addView(tabs);
            page.addView(filterRail);
            for (int i = 0; i < FILTERS.length; i++) {
                int index = i;
                Button item = VitaUi.chip(this, getString(FILTERS[i]), i == filter);
                item.setTag("filter." + i);
                if (i == filter) selectedTab = item;
                item.setOnClickListener(view -> selectFilter(index, !view.isInTouchMode()));
                item.setOnKeyListener((view, key, event) -> {
                    if (key != KeyEvent.KEYCODE_DPAD_LEFT && key != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
                    if (event.getAction() == KeyEvent.ACTION_DOWN) adjacentFilter(key == KeyEvent.KEYCODE_DPAD_RIGHT);
                    return true;
                });
                LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(-2, dp(40));
                slot.rightMargin = dp(8);
                tabs.addView(item, slot);
            }
        }
        switch (active) {
            case LIBRARY -> buildLibrary(page, root, sidePadding, compactLibrary);
            case BUILDS -> buildStatus(page);
            case STORAGE -> buildStorage(page);
            case SETTINGS -> buildSettings(page);
        }
        status = heading(page, "", 15, TEXT);
        status.setPadding(0, dp(8), 0, 0);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        if (navigation) buildNavigationBar(root);
        refreshPage();
        setContentView(host);
        if (focusTab && selectedTab != null) selectedTab.requestFocusFromTouch();
    }

    /** Phones and tall handhelds get a bottom bar for the main areas. A short landscape screen keeps its height for games. */
    private boolean showsNavigationBar() {
        return editingGame == null && getResources().getConfiguration().screenHeightDp >= 480;
    }

    private void buildNavigationBar(LinearLayout root) {
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER);
        bar.setPadding(dp(8), dp(6), dp(8), dp(8));
        GradientDrawable surface = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xF20B1C42, 0xFA081430});
        bar.setBackground(new android.graphics.drawable.LayerDrawable(new Drawable[]{surface,
                VitaUi.shape(VitaUi.HAIRLINE, 0, 0, 0)}));
        ((android.graphics.drawable.LayerDrawable) bar.getBackground()).setLayerHeight(1, dp(1));
        ((android.graphics.drawable.LayerDrawable) bar.getBackground()).setLayerGravity(1, Gravity.TOP);
        root.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        Tab[] tabs = {Tab.LIBRARY, Tab.BUILDS, Tab.STORAGE, Tab.SETTINGS};
        int[] icons = {R.drawable.vn_library, R.drawable.vn_build, R.drawable.vn_storage, R.drawable.vn_settings};
        for (int i = 0; i < tabs.length; i++) {
            Tab tab = tabs[i];
            boolean current = tab == active;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            item.setFocusable(true);
            item.setClickable(true);
            item.setTag("nav." + tab.name());
            item.setContentDescription(tab.label);
            item.setSelected(current);
            item.setPadding(0, dp(4), 0, dp(2));
            item.setBackground(VitaUi.control(this, android.graphics.Color.TRANSPARENT, dp(16), false));
            item.setOnClickListener(view -> switchTab(tab, !view.isInTouchMode()));
            android.widget.ImageView glyph = new android.widget.ImageView(this);
            glyph.setImageDrawable(VitaUi.icon(this, icons[i], current ? BrandColors.DEEP : SUBTLE, 22));
            glyph.setScaleType(android.widget.ImageView.ScaleType.CENTER);
            glyph.setBackground(current ? VitaUi.shape(FOCUS, dp(999), 0, 0) : null);
            glyph.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            item.addView(glyph, new LinearLayout.LayoutParams(dp(56), dp(30)));
            TextView label = VitaUi.text(this, getString(switch (tab) {
                case LIBRARY -> R.string.library;
                case BUILDS -> R.string.builds;
                case STORAGE -> R.string.storage;
                case SETTINGS -> R.string.settings;
            }), 12, current ? TEXT : SUBTLE, current ? 700 : 500);
            label.setGravity(Gravity.CENTER);
            label.setPadding(0, dp(3), 0, 0);
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            item.addView(label, new LinearLayout.LayoutParams(-2, -2));
            bar.addView(item, new LinearLayout.LayoutParams(0, -2, 1));
        }
    }

    private void buildToolbar(LinearLayout root, int sidePadding, boolean navigation) {
        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPadding(sidePadding - dp(4), dp(10), sidePadding - dp(4), dp(8));
        toolbar.setMinimumHeight(dp(64));
        root.addView(toolbar);
        boolean home = active == Tab.LIBRARY && editingGame == null;
        if (!home && (editingGame != null || !navigation)) {
            Button back = VitaUi.iconButton(this, R.drawable.vn_back, getString(R.string.back), false);
            back.setTag("back");
            back.setOnClickListener(view -> onBackPressed());
            LinearLayout.LayoutParams backSlot = new LinearLayout.LayoutParams(dp(48), dp(48));
            backSlot.rightMargin = dp(6);
            toolbar.addView(back, backSlot);
        } else {
            toolbar.setPadding(sidePadding, dp(10), sidePadding - dp(4), dp(8));
        }
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        toolbar.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
        String label = home ? "Vita Native" : getString(switch (active) {
            case LIBRARY -> R.string.library;
            case BUILDS -> R.string.builds;
            case STORAGE -> R.string.storage;
            case SETTINGS -> R.string.settings;
        });
        String caption = home ? profiles.active().name() + " profile" : null;
        if (active == Tab.SETTINGS) {
            if (editingGame == null) {
                caption = profiles.active().name() + " profile";
            } else if (gameSettingsOverview) {
                label = getString(R.string.game_settings);
                caption = editingGame.name();
            } else {
                label = gameSectionLabel(section);
                caption = editingGame.name();
            }
        }
        TextView toolbarTitle = VitaUi.text(this, label, home ? 26 : 22, TEXT, 800);
        toolbarTitle.setSingleLine(true);
        toolbarTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        toolbarTitle.setAccessibilityHeading(true);
        titles.addView(toolbarTitle);
        if (caption != null) {
            TextView sub = VitaUi.text(this, caption, 13, SUBTLE, 500);
            sub.setSingleLine(true);
            sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            titles.addView(sub);
        }
        if (!navigation) {
            Button settings = VitaUi.iconButton(this, R.drawable.vn_settings, getString(R.string.settings), true);
            settings.setSelected(active == Tab.SETTINGS);
            settings.setTag("settings");
            settings.setOnClickListener(view -> switchTab(Tab.SETTINGS, false));
            toolbar.addView(settings, new LinearLayout.LayoutParams(dp(48), dp(48)));
        }
    }

    private void switchTab(Tab tab, boolean focusTab) {
        if (tab == active && editingGame == null) return;
        editingGame = null;
        active = tab;
        rememberTab();
        showPage(focusTab);
    }

    private void selectFilter(int index, boolean focus) {
        filter = index;
        showPage(focus);
    }

    private void adjacentFilter(boolean forward) {
        if (active != Tab.LIBRARY) return;
        int index = filter + (forward ? 1 : -1);
        if (index >= 0 && index < FILTERS.length) selectFilter(index, true);
    }

    private boolean matchesFilter(Game game) {
        return switch (filter) {
            case 1 -> installed(game);
            case 2 -> !installed(game) && hasBuildPath(game);
            default -> true;
        };
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        if (setupStep == null && effectiveChoice(null, SHOULDER_NAV) == 0
                && (key == KeyEvent.KEYCODE_BUTTON_L1 || key == KeyEvent.KEYCODE_BUTTON_R1)) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                adjacentFilter(key == KeyEvent.KEYCODE_BUTTON_R1);
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override public void onBackPressed() {
        if (setupStep != null) {
            if (saving) return;
            if (setupStep == SetupStep.SOURCE) finishSetup();
            else openSetup(SetupStep.SOURCE);
        } else if (editingGame != null) {
            if (gameSettingsOverview) closeGameSettings();
            else {
                gameSettingsOverview = true;
                refreshSettings(!getWindow().getDecorView().isInTouchMode());
            }
        } else if (active != Tab.LIBRARY) switchTab(Tab.LIBRARY, !getWindow().getDecorView().isInTouchMode());
        else super.onBackPressed();
    }

    private boolean compactLibraryLayout() {
        android.content.res.Configuration size = getResources().getConfiguration();
        return size.screenWidthDp > size.screenHeightDp && size.screenHeightDp < 400;
    }

    private void buildLibrary(LinearLayout page, LinearLayout root, int sidePadding, boolean compact) {
        if (unavailableLocations > 0) {
            heading(page, unavailableLocations + " library locations unavailable. Reconnect storage or check Settings → Library → Folders.", 15, SUBTLE);
        }
        List<LibraryFiles.Entry> visible = libraryEntries.stream()
                .filter(entry -> matchesFilter(entry.game())).collect(java.util.stream.Collectors.toList());
        if (visible.isEmpty()) {
            heading(page, getString(R.string.empty_filter), 22, SUBTLE);
            return;
        }
        if (visible.stream().noneMatch(entry -> entry.game().titleId().equals(selected.titleId()))) {
            selected = visible.get(0).game();
        }
        Button gameSettingsButton = buildLibraryFooter(root, sidePadding, compact);
        libraryCards.clear();
        android.content.res.Configuration size = getResources().getConfiguration();
        // Portrait phones get a cover grid; landscape keeps one row of cards so the game panel stays in view.
        boolean grid = size.screenWidthDp < size.screenHeightDp;
        int columns = grid ? Math.max(2, Math.min(4, size.screenWidthDp / 170)) : 0;
        int gap = dp(12);
        int available = getResources().getDisplayMetrics().widthPixels - 2 * sidePadding;
        int cardWidth = grid ? (available - gap * (columns - 1)) / columns : dp(compact ? 116 : 156);
        LinearLayout cards = new LinearLayout(this);
        if (grid) {
            cards.setOrientation(LinearLayout.VERTICAL);
            page.addView(cards);
        } else {
            HorizontalScrollView rail = new HorizontalScrollView(this);
            rail.setHorizontalScrollBarEnabled(false);
            rail.setClipToPadding(false);
            cards.setPadding(0, dp(2), dp(8), dp(compact ? 4 : 12));
            rail.addView(cards);
            page.addView(rail);
        }
        LinearLayout row = null;
        int placed = 0;
        for (LibraryFiles.Entry entry : libraryEntries) {
            Game game = entry.game();
            if (!matchesFilter(game)) continue;
            LinearLayout card = gameCard(entry, cardWidth, compact && !grid);
            card.setOnKeyListener((view, key, event) -> {
                if (grid || key != KeyEvent.KEYCODE_DPAD_DOWN || event.getAction() != KeyEvent.ACTION_DOWN) return false;
                // Move directly out of the scroll view before it handles Down as a scroll.
                Button target = playButton.isEnabled() ? playButton : gameSettingsButton;
                return target.requestFocus();
            });
            LinearLayout.LayoutParams position = new LinearLayout.LayoutParams(cardWidth, -2);
            if (grid) {
                if (placed % columns == 0) {
                    row = new LinearLayout(this);
                    row.setBaselineAligned(false);
                    LinearLayout.LayoutParams rowSlot = new LinearLayout.LayoutParams(-1, -2);
                    rowSlot.bottomMargin = dp(16);
                    cards.addView(row, rowSlot);
                } else position.leftMargin = gap;
                row.addView(card, position);
            } else {
                position.rightMargin = gap;
                cards.addView(card, position);
            }
            placed++;
        }
    }

    /** One cover: square artwork (or a placeholder), the title and its state */
    private LinearLayout gameCard(LibraryFiles.Entry entry, int width, boolean compact) {
        Game game = entry.game();
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setFocusable(true);
        card.setClickable(true);
        card.setTag("game." + game.titleId());
        card.setPadding(dp(4), dp(4), dp(4), dp(6));
        // The artwork carries the focus and selection ring, so the card itself only shows a touch ripple.
        card.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(VitaUi.PRESSED), null,
                VitaUi.shape(android.graphics.Color.BLACK, dp(20), 0, 0)));
        card.setContentDescription(game.name() + ", " + gameStatus(game) + ", select game");

        android.widget.FrameLayout art = new android.widget.FrameLayout(this);
        art.setDuplicateParentStateEnabled(true);
        art.setBackground(VitaUi.shape(BrandColors.SURFACE, dp(16), VitaUi.HAIRLINE, dp(1)));
        VitaUi.clipRounded(art, dp(16));
        Drawable artwork = entry.artwork();
        if (artwork == null) {
            try {
                artwork = getPackageManager().getApplicationIcon(game.nativePackage());
            } catch (PackageManager.NameNotFoundException ignored) {
                // Unbuilt titles use the placeholder below.
            }
        }
        if (artwork != null) {
            android.widget.ImageView image = new android.widget.ImageView(this);
            image.setImageDrawable(artwork);
            image.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            art.addView(image, new android.widget.FrameLayout.LayoutParams(-1, -1));
        } else {
            art.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{0xFF1C3F78, BrandColors.SURFACE, 0xFF0E2148}));
            LinearLayout placeholder = new LinearLayout(this);
            placeholder.setOrientation(LinearLayout.VERTICAL);
            placeholder.setGravity(Gravity.CENTER);
            android.widget.ImageView glyph = new android.widget.ImageView(this);
            glyph.setImageDrawable(VitaUi.icon(this, R.drawable.vn_gamepad, 0x99ACC5E5, compact ? 26 : 34));
            glyph.setScaleType(android.widget.ImageView.ScaleType.CENTER);
            placeholder.addView(glyph, new LinearLayout.LayoutParams(-2, -2));
            if (!compact) {
                TextView id = VitaUi.text(this, game.titleId(), 11, 0x99ACC5E5, 600);
                id.setLetterSpacing(0.08f);
                id.setPadding(0, dp(6), 0, 0);
                placeholder.addView(id);
            }
            placeholder.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            art.addView(placeholder, new android.widget.FrameLayout.LayoutParams(-1, -1));
        }
        View ring = new View(this);
        ring.setDuplicateParentStateEnabled(true);
        StateListDrawable ringStates = new StateListDrawable();
        ringStates.addState(new int[]{android.R.attr.state_focused},
                VitaUi.shape(android.graphics.Color.TRANSPARENT, dp(16), FOCUS, dp(3)));
        ringStates.addState(new int[]{android.R.attr.state_selected},
                VitaUi.shape(android.graphics.Color.TRANSPARENT, dp(16), FOCUS, dp(2)));
        ring.setBackground(ringStates);
        art.addView(ring, new android.widget.FrameLayout.LayoutParams(-1, -1));
        int artSize = width - dp(8);
        card.addView(art, new LinearLayout.LayoutParams(-1, compact ? artSize * 3 / 4 : artSize));

        TextView name = VitaUi.text(this, game.name(), compact ? 13 : 15, TEXT, 650);
        name.setMaxLines(compact ? 1 : 2);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setPadding(dp(2), dp(8), dp(2), 0);
        card.addView(name);
        String state = gameStatus(game);
        TextView stateText = VitaUi.text(this, state, 12, SUBTLE, 500);
        stateText.setSingleLine(true);
        stateText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        stateText.setCompoundDrawablesRelative(VitaUi.dot(this, VitaUi.statusColor(state)), null, null, null);
        stateText.setCompoundDrawablePadding(dp(6));
        stateText.setPadding(dp(2), dp(3), dp(2), 0);
        card.addView(stateText);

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
        card.setOnLongClickListener(view -> {
            updateSelection(game);
            openGameSettings();
            return true;
        });
        card.setSelected(game.titleId().equals(selected.titleId()));
        libraryCards.add(card);
        return card;
    }

    private Button buildLibraryFooter(LinearLayout root, int sidePadding, boolean compact) {
        android.content.res.Configuration size = getResources().getConfiguration();
        LinearLayout footer = new LinearLayout(this);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setBaselineAligned(false);
        footer.setBackground(VitaUi.shape(VitaUi.CARD_RAISED, dp(22), VitaUi.HAIRLINE, dp(1)));
        footer.setElevation(dp(6));
        footer.setPadding(dp(16), dp(compact ? 8 : 12), dp(compact ? 8 : 12), dp(compact ? 8 : 12));
        LinearLayout.LayoutParams footerSlot = new LinearLayout.LayoutParams(-1, -2);
        footerSlot.setMargins(sidePadding - dp(4), dp(4), sidePadding - dp(4), dp(compact ? 6 : 10));
        root.addView(footer, footerSlot);

        LinearLayout selection = new LinearLayout(this);
        selection.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams selectionSlot = new LinearLayout.LayoutParams(0, -2, 1);
        selectionSlot.setMarginEnd(dp(10));
        footer.addView(selection, selectionSlot);
        title = VitaUi.text(this, "", compact ? 17 : 19, TEXT, 750);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        selection.addView(title);
        details = VitaUi.text(this, "", 13, SUBTLE, 500);
        details.setMaxLines(size.screenWidthDp < 400 ? 2 : 1);
        details.setEllipsize(android.text.TextUtils.TruncateAt.END);
        selection.addView(details);

        gameSettingsButton = VitaUi.iconButton(this, R.drawable.vn_tune, getString(R.string.game_settings), true);
        gameSettingsButton.setTag("action." + getString(R.string.game_settings));
        gameSettingsButton.setOnClickListener(view -> openGameSettings());
        LinearLayout.LayoutParams settingsSlot = new LinearLayout.LayoutParams(dp(48), dp(48));
        settingsSlot.setMarginEnd(dp(8));
        footer.addView(gameSettingsButton, settingsSlot);
        playButton = VitaUi.button(this, getString(R.string.play), VitaUi.Kind.PRIMARY);
        playButton.setTag("action." + getString(R.string.play));
        playButton.setSingleLine(true);
        playButton.setMinWidth(dp(size.screenWidthDp < 360 ? 96 : 116));
        playButton.setPadding(dp(18), 0, dp(22), 0);
        playButton.setCompoundDrawablePadding(dp(6));
        playButton.setOnClickListener(view -> primaryGameAction(selected));
        footer.addView(playButton, new LinearLayout.LayoutParams(-2, dp(48)));
        View.OnKeyListener returnToCard = (view, key, event) -> {
            if (key != KeyEvent.KEYCODE_DPAD_UP || event.getAction() != KeyEvent.ACTION_DOWN) return false;
            View card = root.findViewWithTag("game." + selected.titleId());
            return card != null && card.requestFocus();
        };
        gameSettingsButton.setOnKeyListener(returnToCard);
        playButton.setOnKeyListener(returnToCard);
        return gameSettingsButton;
    }

    private void buildStatus(LinearLayout outer) {
        LinearLayout page = card(outer);
        heading(page, selected.name(), 23, TEXT);
        buildState = heading(page, "", 15, SUBTLE);
        if (hostedSetup(selected) != null) {
            if (!installed(selected)) heading(page, hostedBuildFor(selected).canBuild()
                    ? "Choose decrypted game files and firmware to build on this device."
                    : "Import data for the matching hosted build.", 15, SUBTLE);
            if (getPackageManager().getLaunchIntentForPackage(selected.nativePackage()) != null) {
                Game game = selected;
                action(page, "Open standalone build", false, () -> launchBuild(game, true, false, true));
            }
        } else if (hasBuildPath(selected) && !installed(selected)) {
            heading(page, "Build and install your native APK on the PC using Project Nativ.", 15, SUBTLE);
        }
        buildPlay = action(page, getString(R.string.play), true, () -> primaryGameAction(selected));
        action(page, "View build guide", false, () -> openWeb(PROJECT + "#build-and-use-the-app"));
    }

    private void buildStorage(LinearLayout outer) {
        LinearLayout space = card(outer);
        space.addView(VitaUi.sectionLabel(this, "Free space"));
        availableSpace = heading(space, "", 17, TEXT);
        LinearLayout page = card(outer);
        heading(page, getString(R.string.native_storage_title), 18, TEXT);
        heading(page, getString(R.string.native_storage_help), 15, SUBTLE);
        addNativeStorageControls(page);
        if (installed(selected)) {
            String label = hostedSetup(selected) != null ? "Manage Vita Native storage" : "Manage installed game storage";
            action(page, label, false, () -> openSystem(
                    new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + buildPackage(selected)))));
        }
    }

    private void buildSettings(LinearLayout page) {
        Game game = editingGame;
        if (game != null) {
            if (gameSettingsOverview) buildGameOverview(page, game);
            else buildSettingsSection(page, game);
            return;
        }
        boolean rail = getResources().getConfiguration().screenWidthDp >= 650;
        LinearLayout body = page;
        if (rail) {
            LinearLayout split = new LinearLayout(this);
            page.addView(split);
            LinearLayout navigation = new LinearLayout(this);
            navigation.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(dp(140), -2);
            slot.rightMargin = dp(14);
            split.addView(navigation, slot);
            navigation.setPadding(dp(6), dp(6), dp(6), dp(6));
            navigation.setBackground(VitaUi.card(this));
            for (Section entry : Section.values()) {
                if (entry.ordinal() >= Section.DLC.ordinal()) continue;
                Button tab = settingsTab(entry);
                tab.setBackground(VitaUi.control(this, entry == section ? VitaUi.PRIMARY
                        : android.graphics.Color.TRANSPARENT, dp(12), false));
                tab.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                tab.setPadding(dp(14), 0, dp(8), 0);
                LinearLayout.LayoutParams position = new LinearLayout.LayoutParams(-1, dp(44));
                position.topMargin = dp(2);
                navigation.addView(tab, position);
            }
            body = new LinearLayout(this);
            body.setOrientation(LinearLayout.VERTICAL);
            split.addView(body, new LinearLayout.LayoutParams(0, -2, 1));
        } else {
            buildSectionTabs(page);
            page.addView(new View(this), new LinearLayout.LayoutParams(-1, dp(8)));
        }
        buildSettingsSection(body, null);
    }

    private void buildGameOverview(LinearLayout page, Game game) {
        android.content.res.Configuration layoutSize = getResources().getConfiguration();
        boolean wide = layoutSize.screenWidthDp >= 520 && layoutSize.screenWidthDp > layoutSize.screenHeightDp;
        boolean spacious = layoutSize.screenWidthDp >= 650 && layoutSize.screenHeightDp >= 360;
        boolean canBuild = hostedBuildFor(game).canBuild();
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        page.addView(layout, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout gameCard = new LinearLayout(this);
        gameCard.setOrientation(LinearLayout.VERTICAL);
        int padding = dp(spacious ? 14 : 10);
        gameCard.setPadding(padding, padding, padding, padding);
        gameCard.setBackground(VitaUi.card(this));
        LinearLayout.LayoutParams cardLayout = new LinearLayout.LayoutParams(wide ? dp(spacious ? 210 : 160) : -1, -2);
        cardLayout.setMarginEnd(wide ? dp(14) : 0);
        cardLayout.bottomMargin = dp(12);
        layout.addView(gameCard, cardLayout);
        Drawable artwork = libraryEntries.stream().filter(entry -> game.titleId().equals(entry.game().titleId()))
                .map(LibraryFiles.Entry::artwork).filter(java.util.Objects::nonNull).findFirst().orElse(null);
        if (artwork != null) {
            android.widget.ImageView art = new android.widget.ImageView(this);
            art.setImageDrawable(artwork);
            art.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            VitaUi.clipRounded(art, dp(14));
            art.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            gameCard.addView(art, new LinearLayout.LayoutParams(-1, dp(spacious && wide ? 120 : 48)));
        }
        heading(gameCard, game.name(), spacious ? 22 : 20, TEXT).setPadding(0, artwork == null ? 0 : dp(10), 0, 0);
        heading(gameCard, game.titleId() + (game.version().isEmpty() ? "" : "  ·  " + game.version()), spacious ? 14 : 13, SUBTLE);
        heading(gameCard, gameStatus(game), spacious ? 14 : 13, SUBTLE);
        action(gameCard, canBuild ? primaryLabel(game) : getString(R.string.play), true,
                () -> primaryGameAction(game)).setEnabled(installed(game) || canBuild);

        LinearLayout areas = new LinearLayout(this);
        areas.setOrientation(LinearLayout.VERTICAL);
        layout.addView(areas, wide ? new LinearLayout.LayoutParams(0, -2, 1) : new LinearLayout.LayoutParams(-1, -2));
        var sections = new java.util.LinkedHashMap<Section, String>();
        sections.put(Section.GRAPHICS, "Image, performance and GPU driver");
        sections.put(Section.CONSOLE, "Launch, timing, language and audio");
        sections.put(Section.CONTROLS, "Touch, sticks and button mapping");
        sections.put(Section.SCREENS, "Screen, picture fit and HUD");
        sections.put(Section.SAVES, "Back up, restore and transfer saves");
        if (hostedSetup(game) != null) sections.put(Section.DLC, "Manage installed add-ons");
        var destinations = new java.util.ArrayList<>(sections.keySet());
        int columns = wide ? 2 : 1;
        int count = destinations.size();
        for (int first = 0; first < count; first += columns) {
            LinearLayout row = new LinearLayout(this);
            row.setBaselineAligned(false);
            areas.addView(row, new LinearLayout.LayoutParams(-1, -2));
            for (int i = first; i < Math.min(first + columns, count); i++) {
                Section destination = destinations.get(i);
                Button tile = button(gameSectionLabel(destination), false);
                describeOption(tile, gameSectionLabel(destination), sections.get(destination));
                tile.setBackground(VitaUi.control(this, VitaUi.CARD, dp(18), true));
                tile.setCompoundDrawablesRelative(null, null, VitaUi.icon(this, R.drawable.vn_chevron, SUBTLE, 20), null);
                tile.setMinHeight(dp(spacious ? (canBuild ? 64 : 72) : 60));
                tile.setPadding(dp(16), dp(8), dp(10), dp(8));
                tile.setOnClickListener(view -> openGameSection(destination, !view.isInTouchMode()));
                if (destination == section) sectionButton = tile;
                LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(0, -2, 1);
                if (i > first) slot.setMarginStart(dp(8));
                slot.bottomMargin = dp(8);
                row.addView(tile, slot);
            }
        }
        if (canBuild) {
            String label = getString(R.string.build_files);
            Button details = button(label, false);
            details.setTag("action." + label);
            details.setOnClickListener(view -> openGameSection(Section.BUILD_FILES, !view.isInTouchMode()));
            details.setMinHeight(dp(40));
            areas.addView(details, new LinearLayout.LayoutParams(-1, -2));
            int actionColumns = spacious ? 4 : layoutSize.screenWidthDp >= 360 ? 2 : 1;
            buildFileActions(areas, game, actionColumns);
        }
        action(areas, getString(R.string.report_compatibility), false,
                () -> CompatibilityReport.open(this, game.titleId(), game.name(), game.version()));
    }

    private void openGameSection(Section destination, boolean controller) {
        gameSettingsOverview = false;
        section = destination;
        settingsPage = 0;
        showPage(false);
        if (!controller) return;
        String focus = switch (destination) {
            case SAVES -> "action.Back up saves";
            case DLC -> "action.Import DLC";
            case BUILD_FILES -> "action." + getString(R.string.build_files_export);
            default -> "settings-page-0";
        };
        View target = getWindow().getDecorView().findViewWithTag(focus);
        if (destination == Section.BUILD_FILES && target != null && !target.isEnabled()) {
            target = getWindow().getDecorView().findViewWithTag("action." + getString(R.string.build_files_import));
        }
        if (target != null && target.isEnabled()) target.requestFocusFromTouch();
    }

    private String gameSectionLabel(Section entry) {
        return switch (entry) {
            case CONSOLE -> getString(R.string.game_options);
            case SCREENS -> getString(R.string.display);
            case BUILD_FILES -> getString(R.string.build_files);
            default -> sectionLabel(entry);
        };
    }

    private String sectionLabel(Section entry) {
        return switch (entry) {
            case LIBRARY -> getString(R.string.library);
            case GRAPHICS -> getString(R.string.graphics);
            case CONTROLS -> getString(R.string.controls);
            case SAVES -> getString(R.string.saves);
            default -> entry.label;
        };
    }

    private void describeOption(Button button, String label, String detail) {
        android.text.SpannableString copy = new android.text.SpannableString(label + "\n" + detail);
        copy.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, label.length(), 0);
        copy.setSpan(new android.text.style.ForegroundColorSpan(SUBTLE), label.length() + 1, copy.length(), 0);
        copy.setSpan(new android.text.style.RelativeSizeSpan(0.85f), label.length() + 1, copy.length(), 0);
        button.setText(copy);
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
    }

    private Button settingRow(LinearLayout parent, String label, String value, Runnable handler) {
        Button row = action(parent, label, false, handler);
        describeOption(row, label, value);
        row.setBackground(VitaUi.control(this, VitaUi.ROW, dp(14), false));
        row.setCompoundDrawablesRelative(null, null, VitaUi.icon(this, R.drawable.vn_chevron, SUBTLE, 20), null);
        row.setTypeface(VitaUi.face(400));
        row.setPadding(dp(16), dp(10), dp(10), dp(10));
        row.setMinHeight(dp(56));
        row.getLayoutParams().height = -2;
        return row;
    }

    private HostedSaves hostedSaves(Game game) {
        return new HostedSaves(getFilesDir(), game.titleId());
    }

    private String saveLocation(Game game) {
        if (hostedSetup(game) != null) return hostedSaves(game).location().toString();
        if (installed(game)) return "Android/data/" + game.nativePackage() + "/files/fs/savedata0";
        return null;
    }

    private void buildSaveSettings(LinearLayout page, Game game) {
        if (game == null) {
            heading(page, "Save locations", 22, TEXT).setAccessibilityHeading(true);
            for (LibraryFiles.Entry entry : libraryEntries) {
                Game title = entry.game();
                addSaveLocation(page, title, title.name() + " · " + title.titleId());
            }
            return;
        }
        addSaveLocation(page, game, "Save location");
        if (hostedSetup(game) == null) {
            heading(page, installed(game) ? "The standalone game manages its own save files."
                    : "Install a supported build to use saves.", 14, SUBTLE);
            return;
        }
        HostedSaves saves = hostedSaves(game);
        heading(page, "Quit the game before managing saves.", 14, SUBTLE);
        settingRow(page, getString(R.string.back_up_saves), "Keep a local copy and optionally export a ZIP",
                () -> runSaveTask(() -> {
                    String name = saves.backup();
                    new VitaNativeStorage(this).syncSaveBackup(game.titleId(), saves, name);
                    return name;
                }, name -> {
                    new AlertDialog.Builder(this).setTitle("Backup created")
                            .setMessage("Export a ZIP to transfer this save to another device.")
                            .setNegativeButton(getString(R.string.done), null)
                            .setPositiveButton("Export ZIP", (dialog, which) -> openSavePicker(game, name))
                            .show();
                }));
        settingRow(page, getString(R.string.restore_saves), "Choose a local backup",
                () -> runSaveTask(saves::backups, names -> chooseSaveBackup(game, saves, names)));
        settingRow(page, getString(R.string.import_saves), "Choose a compatible save ZIP from Android storage",
                () -> openSavePicker(game, null));
        LibraryFiles files = new LibraryFiles(this);
        LibraryFiles.Vita3kSource vita3k = files.vita3kSource();
        if (vita3k != null && vita3k.users() != null) {
            settingRow(page, "Import " + vita3k.app() + " save", "Copy a save for this title from the linked folder",
                    () -> chooseVita3kSave(game, files, vita3k.app()));
        }
        settingRow(page, getString(R.string.delete_save_data), "Back up and remove the current save",
                () -> confirmSaveChange("Delete save data?", game, "Delete", () -> runSaveTask(() -> {
                    saves.delete();
                    return "Save data deleted. A backup is available under Restore saves.";
                }, this::saveResult)));
    }

    private void chooseVita3kSave(Game game, LibraryFiles files, String app) {
        runSaveTask(() -> files.vita3kSaves(game.titleId()), sources -> {
            AlertDialog.Builder picker = new AlertDialog.Builder(this).setTitle(app + " saves");
            if (sources.isEmpty()) {
                picker.setMessage("No saves for " + game.name() + " were found in the linked folder.");
            } else {
                picker.setItems(sources.stream().map(source -> "User " + source.user()).toArray(String[]::new),
                        (dialog, index) -> confirmSaveChange("Import save from " + app + "?", game, "Import",
                                () -> runSaveTask(() -> {
                                    var source = sources.get(index);
                                    hostedSaves(game).importFolder((stage, bytes, entries) ->
                                            files.copyTree(source.uri(), stage, bytes, entries, size -> {}));
                                    VitaNativeStorage.syncSaves(this, game.titleId(), 0);
                                    return "Save imported from " + app + ".";
                                }, this::saveResult)));
            }
            picker.setNegativeButton(getString(R.string.cancel), null).show();
        });
    }

    private void buildDlcSettings(LinearLayout page, Game game) {
        if (!installed(game) || hostedSetup(game) == null) {
            heading(page, "DLC management is available for the built hosted game.", 15, SUBTLE);
            return;
        }
        heading(page, "Quit the game before changing DLC.", 14, SUBTLE);
        settingRow(page, "Import DLC", "Choose a decrypted ZIP or add-on folder", () ->
                new AlertDialog.Builder(this).setTitle("Import DLC")
                        .setItems(new String[]{"Choose ZIP", "Choose add-on folder"},
                                (dialog, which) -> chooseDlc(game, which == 1))
                        .setNegativeButton(getString(R.string.cancel), null).show());
        HostedBuild target = hostedBuildFor(game);
        VitaAddons addons = new VitaAddons(this, target);
        try {
            List<String> names = addons.installed();
            if (names.isEmpty()) heading(page, "No DLC installed", 14, SUBTLE);
            for (String name : names) {
                settingRow(page, name, "Manage add-on", () -> new AlertDialog.Builder(this)
                        .setTitle("Remove this add-on?").setMessage(name)
                        .setNegativeButton(getString(R.string.cancel), null).setPositiveButton("Remove", (dialog, which) ->
                                runFileTask("DLC operation failed", () -> {
                                    addons.remove(name);
                                    return "DLC removed.";
                                }, this::dlcResult)).show());
            }
            LinearLayout available = new LinearLayout(this);
            available.setOrientation(LinearLayout.VERTICAL);
            page.addView(available);
            new Thread(() -> {
                List<LibraryFiles.DlcSource> sources = new LibraryFiles(this).dlcSources(game.titleId());
                runOnUiThread(() -> {
                    if (!available.isAttachedToWindow() || isFinishing()) return;
                    for (LibraryFiles.DlcSource source : sources) {
                        if (!names.contains(source.name())) settingRow(available, source.name(),
                                source.directory() ? "Install from DLC folder" : "Install ZIP from DLC folder",
                                () -> runFileTask("DLC import failed", () -> "Installed "
                                        + addons.add(source.uri(), source.directory()) + ".", this::dlcResult));
                    }
                });
            }, "vita-dlc-scan").start();
        } catch (IOException error) {
            heading(page, "Installed DLC could not be read.", 14, SUBTLE);
        }
    }

    private void chooseDlc(Game game, boolean folder) {
        dlcPickerTitle = game.titleId();
        try {
            Intent picker = folder ? new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                    : new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES,
                            new String[]{"application/zip", "application/x-zip-compressed", "application/octet-stream"});
            startActivityForResult(picker, IMPORT_DLC);
        } catch (ActivityNotFoundException unavailable) {
            dlcPickerTitle = null;
            saveResult("Android's file picker is unavailable.");
        }
    }

    private void handleDlcPicker(int result, Intent data) {
        Game game = libraryGame(dlcPickerTitle);
        dlcPickerTitle = null;
        if (result != RESULT_OK || game == null || !installed(game) || hostedSetup(game) == null
                || data == null || data.getData() == null) return;
        runFileTask("DLC import failed", () -> "Installed " + new VitaAddons(this, hostedBuildFor(game)).add(data.getData()) + ".",
                this::dlcResult);
    }

    private void dlcResult(String message) {
        if (active == Tab.SETTINGS && section == Section.DLC && editingGame != null) showPage(false);
        saveResult(message);
    }

    private void addSaveLocation(LinearLayout page, Game game, String label) {
        String path = saveLocation(game);
        if (path == null) {
            heading(page, label, 16, TEXT);
            heading(page, "Save location unavailable", 14, SUBTLE);
            return;
        }
        settingRow(page, label, path, () -> {
            getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Save location", path));
        });
        heading(page, hostedSetup(game) != null
                ? "Vita Native private storage · Select path to copy"
                : "Standalone app storage · Select path to copy", 13, SUBTLE);
    }

    private void chooseSaveBackup(Game game, HostedSaves saves, List<String> names) {
        AlertDialog.Builder picker = new AlertDialog.Builder(this).setTitle(getString(R.string.restore_saves))
                .setNegativeButton(getString(R.string.cancel), null);
        if (names.isEmpty()) picker.setMessage("No local backups yet. Use Import saves to restore a ZIP.");
        else picker.setItems(names.stream().map(name -> {
            String[] parts = name.split("_", 5);
            return parts.length == 5 ? parts[0] + "  " + parts[1].replace('-', ':')
                    + "   ·   " + parts[3].replace('-', ' ') : name;
        }).toArray(String[]::new), (dialog, which) -> confirmSaveChange("Restore saves?", game, "Restore",
                () -> runSaveTask(() -> {
                    saves.restore(names.get(which));
                    VitaNativeStorage.syncSaves(this, game.titleId(), 0);
                    return "Saves restored.";
                }, this::saveResult)));
        picker.show();
    }

    private void confirmSaveChange(String title, Game game, String action, Runnable change) {
        new AlertDialog.Builder(this).setTitle(title)
                .setMessage(game.name() + "\n\nVita Native backs up any current save before making this change.")
                .setNegativeButton(getString(R.string.cancel), null)
                .setPositiveButton(action, (dialog, which) -> change.run()).show();
    }

    private void openSavePicker(Game game, String backup) {
        if (saving) {
            saveResult("A save operation is in progress.");
            return;
        }
        Intent picker = new Intent(backup == null ? Intent.ACTION_OPEN_DOCUMENT : Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("application/zip");
        if (backup != null) picker.putExtra(Intent.EXTRA_TITLE, backup);
        else picker.setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES,
                new String[]{"application/zip", "application/x-zip-compressed", "application/octet-stream"});
        Uri storage = new VitaNativeStorage(this).location();
        if (storage != null) picker.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, storage);
        savePickerTitle = game.titleId();
        savePickerBackup = backup;
        try {
            startActivityForResult(picker, backup == null ? IMPORT_SAVE : EXPORT_SAVE);
        } catch (ActivityNotFoundException unavailable) {
            savePickerTitle = null;
            savePickerBackup = null;
            saveResult("Android's file picker is unavailable.");
        }
    }

    private void handleSavePicker(int request, int result, Intent data) {
        Game game = libraryGame(savePickerTitle);
        String backup = savePickerBackup;
        savePickerTitle = null;
        savePickerBackup = null;
        if (result != RESULT_OK || game == null || hostedSetup(game) == null
                || data == null || data.getData() == null) return;
        Uri file = data.getData();
        HostedSaves saves = hostedSaves(game);
        if (request == EXPORT_SAVE) {
            runSaveTask(() -> {
                try (OutputStream output = getContentResolver().openOutputStream(file, "wt")) {
                    if (output == null) throw new IOException("Couldn't open the export destination.");
                    java.nio.file.Files.copy(saves.backupFile(backup), output);
                }
                return "Backup ZIP exported.";
            }, this::saveResult);
        } else {
            confirmSaveChange("Import saves?", game, "Import", () -> runSaveTask(() -> {
                try (var input = getContentResolver().openInputStream(file)) {
                    if (input == null) throw new IOException("Couldn't open the save ZIP.");
                    saves.importSaves(input);
                }
                VitaNativeStorage.syncSaves(this, game.titleId(), 0);
                return "Saves imported.";
            }, this::saveResult));
        }
    }

    private <T> void runSaveTask(java.util.concurrent.Callable<T> work, java.util.function.Consumer<T> finish) {
        runFileTask("Save operation failed", work, finish);
    }

    private <T> void runFileTask(String errorTitle, java.util.concurrent.Callable<T> work,
                                 java.util.function.Consumer<T> finish) {
        if (saving) {
            saveResult("A file operation is in progress.");
            return;
        }
        saving = true;
        SAVE_WORKER.execute(() -> {
            try {
                T value = work.call();
                finishSaveTask(() -> finish.accept(value));
            } catch (Exception error) {
                android.util.Log.w("VitaNativeFiles", errorTitle, error);
                String message = error.getClass() == IOException.class ? error.getMessage()
                        : "Check the ZIP and available storage.";
                finishSaveTask(() -> new AlertDialog.Builder(this).setTitle(errorTitle)
                        .setMessage(message).setPositiveButton("OK", null).show());
            }
        });
    }

    private void finishSaveTask(Runnable finish) {
        runOnUiThread(() -> {
            saving = false;
            if (!isFinishing() && !isDestroyed()) finish.run();
        });
    }

    private void saveResult(String message) {
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show();
    }

    private void showBuildFiles(LinearLayout page, Game game) {
        HostedBuild build = hostedBuildFor(game);
        heading(page, getString(build.ready() ? R.string.build_files_ready : R.string.build_files_unbuilt), 18, TEXT);
        heading(page, getString(R.string.build_files_help), 14, SUBTLE);
        if (!build.hasData()) heading(page, getString(R.string.build_files_need_data), 14, SUBTLE);
        buildFileActions(page, game, 1);
    }

    private void buildFileActions(LinearLayout parent, Game game, int columns) {
        HostedBuild build = hostedBuildFor(game);
        boolean ready = build.ready();
        boolean idle = !saving;
        Button export = actionButton(getString(R.string.build_files_export), false, () -> openBuildPicker(game, EXPORT_BUILD));
        Button move = actionButton(getString(R.string.build_files_move), false, () -> openBuildPicker(game, MOVE_BUILD));
        Button restore = actionButton(getString(R.string.build_files_import), false, () -> openBuildPicker(game, IMPORT_BUILD));
        Button delete = actionButton(getString(R.string.build_files_delete), false, () -> new AlertDialog.Builder(this)
                .setTitle(R.string.build_files_delete)
                .setMessage(R.string.build_files_delete_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.build_files_delete,
                        (dialog, which) -> runBuildOperation(game, HostedBuildStorage.Action.DELETE, null))
                .show());
        export.setEnabled(ready && idle);
        move.setEnabled(ready && idle);
        restore.setEnabled(!ready && idle && build.hasData());
        delete.setEnabled(ready && idle);
        Button[] actions = {export, move, restore, delete};
        for (int first = 0; first < actions.length; first += columns) {
            LinearLayout row = new LinearLayout(this);
            row.setBaselineAligned(false);
            parent.addView(row, new LinearLayout.LayoutParams(-1, -2));
            for (int i = first; i < first + columns; i++) {
                Button button = actions[i];
                button.setMinHeight(dp(48));
                button.setPadding(dp(8), dp(4), dp(8), dp(4));
                if (!button.isEnabled()) button.setTextColor(SUBTLE);
                LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(0, -1, 1);
                slot.topMargin = dp(6);
                if (i > first) slot.setMarginStart(dp(6));
                row.addView(button, slot);
            }
        }
    }

    private void openBuildPicker(Game game, int request) {
        if (saving) return;
        boolean importing = request == IMPORT_BUILD;
        Intent picker = new Intent(importing ? Intent.ACTION_OPEN_DOCUMENT : Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("application/zip");
        if (importing) {
            picker.setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES,
                    new String[]{"application/zip", "application/x-zip-compressed", "application/octet-stream"});
        } else picker.putExtra(Intent.EXTRA_TITLE, game.titleId() + "-vita-native-build.zip");
        Uri storage = new VitaNativeStorage(this).location();
        if (storage != null) picker.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, storage);
        buildPickerTitle = game.titleId();
        try {
            startActivityForResult(picker, request);
        } catch (ActivityNotFoundException unavailable) {
            buildPickerTitle = null;
            saveResult("Android's file picker is unavailable.");
        }
    }

    private void handleBuildPicker(int request, int result, Intent data) {
        String titleId = buildPickerTitle;
        buildPickerTitle = null;
        if (result != RESULT_OK || titleId == null || data == null || data.getData() == null) return;
        Game game = libraryGame(titleId);
        if (game == null || !hostedBuildFor(game).canBuild()) return;
        var action = switch (request) {
            case IMPORT_BUILD -> HostedBuildStorage.Action.IMPORT;
            case EXPORT_BUILD -> HostedBuildStorage.Action.EXPORT;
            case MOVE_BUILD -> HostedBuildStorage.Action.MOVE;
            default -> throw new IllegalArgumentException();
        };
        runBuildOperation(game, action, data.getData());
    }

    private void runBuildOperation(Game game, HostedBuildStorage.Action operation, Uri uri) {
        HostedBuild build = hostedBuildFor(game);
        if (!saving) saveResult(getString(R.string.build_files_working));
        runFileTask(getString(R.string.build_files_failed), () -> {
            new HostedBuildStorage(this, build).perform(operation, uri);
            return switch (operation) {
                case IMPORT -> R.string.build_files_imported;
                case EXPORT -> R.string.build_files_exported;
                case MOVE -> R.string.build_files_moved;
                case DELETE -> R.string.build_files_deleted;
            };
        }, message -> {
            showPage(false);
            saveResult(getString(message));
        });
    }

    private void buildSettingsSection(LinearLayout page, Game game) {
        if (section == Section.BUILD_FILES && game != null) {
            showBuildFiles(page, game);
            return;
        }
        if (section == Section.DLC && game != null) {
            buildDlcSettings(page, game);
            return;
        }
        if (section == Section.SAVES) {
            buildSaveSettings(page, game);
            return;
        }
        if (section == Section.LIBRARY) {
            buildLibrarySettings(page);
            return;
        }
        String[] sections = switch (section) {
            case CONSOLE -> new String[]{"Runtime", "Game", "Audio", "Online"};
            case GRAPHICS -> new String[]{"Image", "Performance", "Driver", "Advanced"};
            case CONTROLS -> new String[]{"Navigation", "Game controls", "Touch", "Sticks", "Motion", "Button mapping", "Keyboard", "Mouse"};
            case SCREENS -> new String[]{"Displays", "Android", "Picture"};
            case USERS -> new String[]{"Profiles", "Vita3K"};
            case APP -> new String[]{"Startup", "Android"};
            case HELP -> new String[]{"Guides", "Support", "Language"};
            case DEVELOPER -> new String[]{"Diagnostics", "Runtime"};
            case ABOUT -> new String[]{"Overview", "Credits", "Future updates", getString(R.string.updates)};
            default -> throw new IllegalStateException();
        };
        String[] groups = java.util.Arrays.copyOf(sections, sections.length + 1);
        groups[sections.length] = "Reset";
        if (settingsPage < sections.length && !showSettingsTab(game, groups[settingsPage])) {
            settingsPage = section == Section.CONTROLS ? 1 : 0;
        }
        HorizontalScrollView groupRail = new HorizontalScrollView(this);
        LinearLayout tabs = new LinearLayout(this);
        groupRail.setHorizontalScrollBarEnabled(false);
        groupRail.addView(tabs);
        page.addView(groupRail);
        for (int i = 0; i < groups.length; i++) {
            if (!showSettingsTab(game, groups[i])) continue;
            int index = i;
            Button tab = VitaUi.chip(this, groups[i], i == settingsPage);
            tab.setTag("settings-page-" + i);
            tab.setOnClickListener(view -> {
                boolean focus = !view.isInTouchMode();
                settingsPage = index;
                showPage(false);
                View selected = getWindow().getDecorView().findViewWithTag("settings-page-" + index);
                if (focus && selected != null) selected.requestFocusFromTouch();
            });
            LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(-2, dp(36));
            slot.rightMargin = dp(6);
            tab.setTextSize(13);
            tab.setMinHeight(dp(36));
            tab.setMinimumHeight(dp(36));
            tabs.addView(tab, slot);
            if (i == settingsPage) tab.post(() -> groupRail.smoothScrollTo(tab.getLeft(), 0));
        }
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(14), dp(14), dp(14), dp(14));
        panel.setBackground(VitaUi.card(this));
        LinearLayout.LayoutParams position = new LinearLayout.LayoutParams(-1, -2);
        position.topMargin = dp(12);
        page.addView(panel, position);
        if (settingsPage == sections.length) buildResetSettings(panel, game);
        else {
            buildGroupedSettings(panel, game);
            buildRuntimeOptions(panel, game, groups[settingsPage]);
        }
    }

    /** Keyboard and mouse pages appear with a connected keyboard or mouse, or when the player asks for them. */
    private boolean showsDesktopControls() {
        return switch (effectiveChoice(null, DESKTOP_CONTROLS)) {
            case 1 -> true;
            case 2 -> false;
            default -> VitaUi.hasKeyboardOrMouse(this);
        };
    }

    private boolean showSettingsTab(Game game, String group) {
        if (game == null) return !"Keyboard".equals(group) && !"Mouse".equals(group) || showsDesktopControls();
        return switch (group) {
            case "Navigation" -> false;
            case "Keyboard", "Mouse" -> showsDesktopControls();
            case "Online", "Advanced" -> !runtimeOptions(game, group).isEmpty();
            default -> true;
        };
    }

    private List<org.json.JSONObject> runtimeOptions(Game game, String group) {
        return runtimeSettings.group(section.name(), group).stream()
                .filter(option -> game == null || option.optString("requires").isEmpty()
                        || supportsRuntimeOption(game, option.optString("requires")))
                .collect(java.util.stream.Collectors.toList());
    }

    private void buildRuntimeOptions(LinearLayout page, Game game, String group) {
        List<org.json.JSONObject> options = runtimeOptions(game, group);
        if (options.isEmpty()) return;
        if (section != Section.GRAPHICS) heading(page, "Applies on next launch", 15, SUBTLE);
        for (org.json.JSONObject definition : options) {
            org.json.JSONObject option = game != null && definition.optString("key").equals("frame_rate")
                    ? RuntimeSettings.frameRates(definition, rate -> supportsRuntimeOption(game, "frame_rate_" + rate))
                    : definition;
            String label = option.optString("label");
            String current = RuntimeSettings.label(preferences, game, option);
            String tag = "runtime." + option.optString("key");
            settingRow(page, label, current, () -> {
                boolean controller = !getWindow().getDecorView().isInTouchMode();
                RuntimeSettings.edit(this, preferences, game, option, () -> {
                    showPage(false);
                    View target = getWindow().getDecorView().findViewWithTag(tag);
                    if (controller && target != null) target.requestFocusFromTouch();
                });
            }).setTag(tag);
        }
    }

    private List<String> sectionPreferenceKeys() {
        java.util.ArrayList<String> keys = new java.util.ArrayList<>(runtimeSettings.keys(section.name()));
        String[] additional = switch (section) {
            case CONSOLE -> new String[]{"launch"};
            case GRAPHICS -> new String[]{"render_scale", "post_aa", "sharpen", "fps_overlay", "driver_uri"};
            case CONTROLS -> new String[]{SHOULDER_NAV, "touch_controls", DESKTOP_CONTROLS};
            case SCREENS -> new String[]{"game_display"};
            case APP -> new String[]{STARTUP, "last_tab"};
            default -> new String[0];
        };
        keys.addAll(java.util.Arrays.asList(additional));
        return keys;
    }

    private void buildResetSettings(LinearLayout page, Game game) {
        String scope = game == null ? profiles.active().name() + " profile" : game.name();
        heading(page, "Reset settings", 23, TEXT);
        heading(page, "Choose which preferences to restore for " + scope + ".", 15, SUBTLE);
        boolean configurable = !sectionPreferenceKeys().isEmpty() || game == null && section == Section.LIBRARY;
        Button resetSection = action(page, "Reset " + section.label + " settings", false,
                () -> confirmSettingsReset(game, false));
        resetSection.setEnabled(configurable);
        if (!configurable) heading(page, "This section has no saved preferences to reset.", 15, SUBTLE);
        action(page, "Reset all settings", false, () -> confirmSettingsReset(game, true));
    }

    private void confirmSettingsReset(Game game, boolean all) {
        String scope = game == null ? profiles.active().name() + " profile" : game.name();
        String description = game == null
                ? "Restore " + (all ? "all preferences" : section.label + " preferences")
                        + " and their per-game overrides for the " + scope + "?"
                : "Restore " + (all ? "all overrides" : section.label + " overrides") + " for "
                        + scope + " to the global settings?";
        if (game == null && (all || section == Section.LIBRARY)) {
            description += " This also resets the shared charging and overnight build preferences.";
        }
        new AlertDialog.Builder(this).setTitle(all ? "Reset all settings?" : "Reset " + section.label + " settings?")
                .setMessage(description).setNegativeButton(getString(R.string.cancel), null)
                .setPositiveButton("Reset", (dialog, which) -> {
                    SharedPreferences.Editor changes = preferences.edit();
                    String prefix = game == null ? "" : "game." + game.titleId() + ".";
                    List<String> names = sectionPreferenceKeys();
                    for (String saved : preferences.getAll().keySet()) {
                        String name = saved;
                        if (game != null) {
                            if (!saved.startsWith(prefix)) continue;
                            name = saved.substring(prefix.length());
                        } else if (saved.startsWith("game.")) {
                            int split = saved.indexOf('.', "game.".length());
                            if (split < 0) continue;
                            name = saved.substring(split + 1);
                        }
                        if (all || names.contains(name)) changes.remove(saved);
                    }
                    changes.apply();
                    if (game == null && (all || section == Section.LIBRARY)) {
                        getSharedPreferences("build_preferences", MODE_PRIVATE).edit().clear().apply();
                    }
                    showPage(false);
                    status.setText((all ? "All settings" : section.label + " settings") + " reset for " + scope + ".");
                }).show();
    }

    private boolean supportsRuntimeOption(Game game, String option) {
        Intent intent = buildIntent(game);
        if (intent == null || intent.getComponent() == null) return false;
        try {
            Bundle meta = getPackageManager().getActivityInfo(intent.getComponent(), PackageManager.GET_META_DATA).metaData;
            String capabilities = meta == null ? "" : meta.getString("dev.vitanative.features", "");
            return java.util.Arrays.asList(capabilities.split(",")).contains(option);
        } catch (PackageManager.NameNotFoundException error) { return false; }
    }

    private void buildGroupedSettings(LinearLayout page, Game game) {
        Game target = game == null ? selected : game;
        switch (section) {
            case LIBRARY -> buildLibrarySettings(page);
            case CONSOLE -> {
                if (settingsPage == 0) {
                    heading(page, "Native Vita runtime", 23, TEXT);
                    settingChoice(page, "Launch behavior", "launch", LAUNCH_CHOICES, game);
                    heading(page, "Graphics defaults are applied by Vita Native when a compatible game starts.", 15, SUBTLE);
                    heading(page, "Game, audio, display and control options are configured here and applied when a game starts.", 15, SUBTLE);
                } else if (settingsPage == 1) {
                    heading(page, target.name(), 23, TEXT);
                    heading(page, target.titleId() + " · " + gameStatus(target), 15, SUBTLE);
                    if (installed(target)) action(page, "Installed game details", false, () -> openSystem(
                            new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + buildPackage(target)))));
                }
            }
            case GRAPHICS -> buildGraphicsSettings(page, game);
            case CONTROLS -> {
                if (settingsPage == 0 && game == null) {
                    settingChoice(page, "L1/R1 launcher navigation", SHOULDER_NAV, new String[]{"On", "Off"}, null);
                    settingChoice(page, "Keyboard and mouse settings", DESKTOP_CONTROLS,
                            new String[]{"When connected", "Always show", "Hide"}, null);
                }
                if (settingsPage == 0) heading(page, "Tap a game to select it and long-press it for its settings. With a controller, use the D-pad to move and L1/R1 to change filters.", 15, SUBTLE);
                else if (settingsPage == 2) {
                    settingChoice(page, "Touch controls", "touch_controls",
                            new String[]{"Default", "Automatic", "Always show", "Hide"}, game);
                    heading(page, "Swipe in from the left edge, press Back, or press the controller Guide button to open the game sidebar.", 15, SUBTLE);

                }
            }
            case SCREENS -> {
                if (settingsPage == 2) {
                    heading(page, "Games start fullscreen on Android.", 15, SUBTLE);
                    break;
                }
                if (settingsPage == 1) {
                    action(page, "Android display settings", false, () -> openSystem(new Intent(Settings.ACTION_DISPLAY_SETTINGS)));
                    break;
                }
                settingChoice(page, "Game launch display", "game_display", DISPLAY_CHOICES, game);
                connectedDisplay = heading(page, "", 15, SUBTLE);
                heading(page, "Android uses its default display if the native build cannot open on a secondary screen.", 15, SUBTLE);
            }
            case USERS -> buildUserSettings(page);
            case APP -> {
                if (settingsPage == 0) {
                    settingChoice(page, "Startup page", STARTUP, new String[]{"Library", "Last main tab"}, null);
                    action(page, getString(R.string.edit_setup), false, () -> openSetup(SetupStep.FOLDERS));
                    action(page, getString(R.string.restart_setup), false, () -> {
                        new LibraryFiles(this).restartSetup();
                        openSetup(SetupStep.SOURCE);
                    });
                    break;
                }
                action(page, "Android app settings", false, () -> openSystem(
                        new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))));
            }
            case HELP -> {
                if (settingsPage == 2) break;
                if (settingsPage == 1) {
                    action(page, "GitHub issues", false, () -> openWeb(PROJECT + "/issues"));
                    break;
                }
                action(page, "Build and setup guide", false, () -> openWeb(PROJECT + "#build-and-use-the-app"));
            }
            case DEVELOPER -> {
                if (settingsPage == 1) {
                    heading(page, target.titleId() + " · " + gameStatus(target), 19, TEXT);
                    heading(page, supportsGraphics(buildIntent(target))
                            ? "Vita Native graphics integration available" : "Graphics integration unavailable for this build", 15, SUBTLE);
                    break;
                }
                String diagnostics = diagnostics(target);
                heading(page, diagnostics, 15, SUBTLE);
                action(page, "Copy diagnostics", false, () -> {
                    getSystemService(ClipboardManager.class).setPrimaryClip(
                            ClipData.newPlainText("Vita Native diagnostics", diagnostics));
                    status.setText("Diagnostics copied.");
                });
            }
            case ABOUT -> {
                if (settingsPage == 0) {
                    heading(page, "Vita Native " + version(), 23, TEXT);
                    heading(page, "Your Vita game library and native Android build settings.", 15, SUBTLE);
                    action(page, "GitHub project", false, () -> openWeb(PROJECT));
                    action(page, getString(R.string.support_on_ko_fi), false,
                            () -> openWeb("https://ko-fi.com/emmaxepie"));
                } else if (settingsPage == 1) {
                    action(page, "Project Nativ", false, () -> openWeb("https://github.com/TheLostPantheon/nativ"));
                    action(page, "nativ-SP", false, () -> openWeb("https://github.com/Luufen/nativ-SP"));
                    action(page, "Peanuts Native", false, () -> openWeb("https://github.com/igawa6/peanuts-native"));
                    action(page, "Vita3K", false, () -> openWeb("https://github.com/Vita3K/Vita3K"));
                } else if (settingsPage == 2) {
                    action(page, "Feature roadmap", false, () -> openWeb(PROJECT + "/blob/main/TODO.md"));
                } else {
                    heading(page, getString(R.string.update_installed, version()), 18, TEXT);
                    if (!appUpdates.supported()) {
                        heading(page, getString(R.string.update_dev_only), 15, SUBTLE);
                        break;
                    }
                    settingRow(page, getString(R.string.update_automatic), appUpdates.automatic()
                                    ? getString(R.string.update_on) : getString(R.string.update_off), () -> {
                                appUpdates.setAutomatic(!appUpdates.automatic());
                                refreshSettings(false);
                            });
                    action(page, getString(R.string.update_check_now), false, appUpdates::checkNow);
                    if (appUpdates.hasDownload()) {
                        action(page, getString(R.string.update_install_download), false, appUpdates::installDownload);
                    }
                }
            }
        }
    }

    /** On a narrow screen the categories scroll sideways as chips instead of filling rows of buttons */
    private void buildSectionTabs(LinearLayout page) {
        HorizontalScrollView rail = new HorizontalScrollView(this);
        rail.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        row.setPadding(0, dp(2), 0, dp(4));
        rail.addView(row);
        page.addView(rail);
        for (int index = 0; index < Section.DLC.ordinal(); index++) {
            Section entry = Section.values()[index];
            Button chip = settingsTab(entry);
            LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(-2, dp(40));
            slot.rightMargin = dp(8);
            row.addView(chip, slot);
            if (entry == section) chip.post(() -> rail.smoothScrollTo(Math.max(0, chip.getLeft() - dp(24)), 0));
        }
    }

    private Button settingsTab(Section entry) {
        Button tab = VitaUi.chip(this, sectionLabel(entry), entry == section);
        if (entry == section) sectionButton = tab;
        tab.setOnClickListener(view -> switchSection(entry, !view.isInTouchMode()));
        return tab;
    }

    private void switchSection(Section entry, boolean focusSection) {
        if (section == entry) return;
        section = entry;
        settingsPage = 0;
        refreshSettings(focusSection);
    }

    private void refreshSettings(boolean focusSection) {
        showPage(false);
        if (focusSection && sectionButton != null) sectionButton.requestFocusFromTouch();
    }

    private void buildLibrarySettings(LinearLayout page) {
        librarySettings.show(page,
                () -> action(page, selected.name() + " settings", false, this::openGameSettings)
                        .setEnabled(canOpenGameSettings(selected)),
                () -> buildResetSettings(page, null));
    }

    private void nativeSetupAction(LinearLayout page, Game game) {
        action(page, "Open " + game.name() + " setup", false, () -> launchBuild(game, false));
    }

    private void buildGraphicsSettings(LinearLayout page, Game game) {
        if (settingsPage == 2) {
            driverSettings(page, game);
            return;
        }
        Game target = game == null ? selected : game;
        Intent launch = buildIntent(target);
        heading(page, supportsGraphics(launch)
                ? "Applies on next launch"
                : "These settings require a compatible native build to take effect.", 15, SUBTLE);
        if (settingsPage == 3) return;
        if (settingsPage == 1) {
            settingChoice(page, "FPS overlay", "fps_overlay", OSD_CHOICES, game);
            heading(page, "Set game timing under Console → Game. Higher frame-rate limits depend on the game's build.", 15, SUBTLE);
            return;
        }
        settingChoice(page, "Render scale", "render_scale", RENDER_SCALES, game);
        settingChoice(page, "Anti-aliasing", "post_aa", GRAPHICS_TOGGLE, game);

    }

    private String driverUri(Game game) {
        return preferences.getString(key(game, "driver_uri"), preferences.getString("driver_uri", ""));
    }

    private Uri driverPickerFolder() {
        android.os.storage.StorageManager manager = getSystemService(android.os.storage.StorageManager.class);
        for (android.os.storage.StorageVolume volume : manager.getStorageVolumes()) {
            if (volume.isRemovable() && volume.getUuid() != null
                    && android.os.Environment.MEDIA_MOUNTED.equals(volume.getState())) {
                return DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", volume.getUuid() + ":Download");
            }
        }
        return DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Download");
    }

    private void driverSettings(LinearLayout page, Game game) {
        String uri = driverUri(game);
        GpuDrivers drivers = new GpuDrivers(this);
        heading(page, drivers.label(uri), 23, TEXT);
        action(page, "Select GPU driver", false, () -> {
            List<GpuDrivers.Driver> available = drivers.all();
            String[] labels = new String[available.size() + 1];
            labels[0] = "System GPU driver (default)";
            int checked = 0;
            for (int i = 0; i < available.size(); i++) {
                labels[i + 1] = available.get(i).label();
                if (available.get(i).uri().equals(uri)) checked = i + 1;
            }
            new AlertDialog.Builder(this).setTitle("Select GPU driver")
                    .setSingleChoiceItems(labels, checked, (dialog, index) -> {
                        preferences.edit().putString(key(game, "driver_uri"), index == 0 ? "" : available.get(index - 1).uri()).apply();
                        dialog.dismiss();
                        showPage(false);
                    }).setNegativeButton(getString(R.string.cancel), null).show();
        });
        heading(page, "Driver changes apply on the next game start. Incompatible drivers fall back to the system driver.", 15, SUBTLE);
        action(page, "Import GPU driver ZIP", false, () -> {
            driverScope = key(game, "driver_uri");
            Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/zip")
                    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    .putExtra(DocumentsContract.EXTRA_INITIAL_URI, driverPickerFolder())
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            try { startActivityForResult(picker, IMPORT_DRIVER); }
            catch (ActivityNotFoundException error) { status.setText("No Android file picker is available."); }
        });
        action(page, "Use system driver", false, () -> {
            preferences.edit().putString(key(game, "driver_uri"), "").apply();
            showPage(false);
        });
        if (game != null) action(page, "Use global driver", false, () -> {
            preferences.edit().remove(key(game, "driver_uri")).apply();
            showPage(false);
        });
    }

    private void openGameSettings() {
        if (!canOpenGameSettings(selected)) {
            primaryGameAction(selected);
            return;
        }
        gameSettingsFromLibrary = active == Tab.LIBRARY;
        active = Tab.SETTINGS;
        editingGame = selected;
        gameSettingsOverview = true;
        section = Section.GRAPHICS;
        settingsPage = 0;
        rememberTab();
        refreshSettings(!getWindow().getDecorView().isInTouchMode());
    }

    private void closeGameSettings() {
        if (gameSettingsFromLibrary) {
            switchTab(Tab.LIBRARY, !getWindow().getDecorView().isInTouchMode());
            return;
        }
        editingGame = null;
        refreshSettings(!getWindow().getDecorView().isInTouchMode());
    }

    private void rememberTab() {
        preferences.edit().putString("last_tab", active.name()).apply();
    }

    private String version() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException error) {
            return "";
        }
    }

    private String diagnostics(Game game) {
        return "Vita Native " + version() + "\n" + Build.MANUFACTURER + " " + Build.MODEL
                + "\nAndroid " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")"
                + "\nABIs: " + String.join(", ", Build.SUPPORTED_ABIS)
                + "\n" + game.titleId() + " / " + buildPackage(game)
                + (installed(game) ? " installed" : " missing");
    }

    private void buildUserSettings(LinearLayout page) {
        UserProfiles.Profile current = profiles.active();
        heading(page, "Each profile has its own launcher defaults and per-game overrides.", 15, SUBTLE);
        if (settingsPage == 1) {
            action(page, "Import Vita3K user", false, this::pickVita3kUser);
            heading(page, current.vita3kFolder() == null ? "No Vita3K user folder linked to this profile."
                    : "Vita3K user folder linked to " + current.name(), 15, SUBTLE);
            heading(page, "Import links a folder to a new profile. Native game saves are managed by the runtime.", 15, SUBTLE);
            return;
        }
        action(page, "Switch profile  ·  " + current.name(), false, this::chooseProfile);
        action(page, "Add local profile", false, () -> addProfile(null));
        if (current.vita3kFolder() != null) {
            Uri folder = Uri.parse(current.vita3kFolder());
            boolean linked = hasReadAccess(folder);
            heading(page, linked ? "Vita3K user folder linked." : "Vita3K folder access expired.", 15, SUBTLE);
        }
        heading(page, "Import links the folder to a new profile. Game saves are managed by the native build.",
                15, SUBTLE);
        if (profiles.canRemove(current)) {
            action(page, "Remove current profile", false, () -> confirmRemoveProfile(current));
        }
    }

    private boolean hasReadAccess(Uri folder) {
        return getContentResolver().getPersistedUriPermissions().stream()
                .anyMatch(permission -> permission.isReadPermission() && folder.equals(permission.getUri()));
    }

    private void confirmRemoveProfile(UserProfiles.Profile profile) {
        new AlertDialog.Builder(this).setTitle("Remove " + profile.name() + "?")
                .setMessage("This deletes the profile's Vita Native preferences. Game saves stay in their original folders.")
                .setNegativeButton(getString(R.string.cancel), null)
                .setPositiveButton("Remove profile", (dialog, which) -> {
                    profiles.remove(profile);
                    String folder = profile.vita3kFolder();
                    if (folder != null && !new LibraryFiles(this).usesUri(folder)
                            && profiles.all().stream().noneMatch(other -> folder.equals(other.vita3kFolder()))) {
                        Uri uri = Uri.parse(folder);
                        if (hasReadAccess(uri)) {
                            try {
                                getContentResolver().releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            } catch (SecurityException ignored) {
                                // Access may have been revoked outside the app.
                            }
                        }
                    }
                    applyProfile();
                }).show();
    }

    private void chooseProfile() {
        List<UserProfiles.Profile> available = profiles.all();
        String activeId = profiles.active().id();
        String[] names = new String[available.size()];
        int checked = 0;
        for (int i = 0; i < names.length; i++) {
            UserProfiles.Profile profile = available.get(i);
            names[i] = profile.name() + (profile.vita3kFolder() == null ? "" : " (Vita3K)");
            if (profile.id().equals(activeId)) checked = i;
        }
        new AlertDialog.Builder(this).setTitle("Switch profile").setSingleChoiceItems(names, checked, (dialog, index) -> {
            profiles.switchTo(available.get(index));
            dialog.dismiss();
            applyProfile();
        }).setNegativeButton(getString(R.string.cancel), null).show();
    }

    private void pickVita3kUser() {
        new AlertDialog.Builder(this).setTitle("Import Vita3K user")
                .setMessage("Choose the Vita3K user folder that contains savedata, such as ux0/user/00. "
                        + "If Android hides your Vita3K folder, use a copy in shared storage.")
                .setNegativeButton(getString(R.string.cancel), null)
                .setPositiveButton("Choose folder", (dialog, which) -> {
                    Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                    try {
                        startActivityForResult(picker, IMPORT_USER);
                    } catch (ActivityNotFoundException error) {
                        status.setText("No Android folder picker is available.");
                    }
                }).show();
    }

    private boolean isVita3kUserFolder(Uri folder) {
        try {
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(folder,
                    DocumentsContract.getTreeDocumentId(folder));
            try (Cursor cursor = getContentResolver().query(children, new String[]{
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE
            }, null, null, null)) {
                if (cursor == null) return false;
                while (cursor.moveToNext()) {
                    if ("savedata".equalsIgnoreCase(cursor.getString(0))
                            && DocumentsContract.Document.MIME_TYPE_DIR.equals(cursor.getString(1))) {
                        return true;
                    }
                }
            }
        } catch (IllegalArgumentException | SecurityException error) {
            return false;
        }
        return false;
    }

    private void addProfile(Uri vita3kFolder) {
        EditText nameField = new EditText(this);
        nameField.setSingleLine(true);
        nameField.setHint("Profile name");
        nameField.setFilters(new InputFilter[]{new InputFilter.LengthFilter(36)});
        if (vita3kFolder != null) nameField.setText("Vita3K user");
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(vita3kFolder == null ? "Add local profile" : "Import Vita3K user")
                .setView(nameField).setNegativeButton(getString(R.string.cancel), null)
                .setPositiveButton("Create profile", null).create();
        dialog.setOnDismissListener(ignored -> pendingVita3kUser = null);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String name = nameField.getText().toString().trim();
            if (name.isEmpty()) {
                nameField.setError("Enter a profile name.");
                return;
            }
            if (profiles.all().stream().anyMatch(profile -> name.equalsIgnoreCase(profile.name()))) {
                nameField.setError("That profile name is already used.");
                return;
            }
            if (vita3kFolder != null) {
                try {
                    getContentResolver().takePersistableUriPermission(vita3kFolder, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (SecurityException error) {
                    dialog.dismiss();
                    status.setText("Could not keep access to that folder. Choose another folder to try again.");
                    return;
                }
            }
            profiles.add(name, vita3kFolder == null ? null : vita3kFolder.toString());
            dialog.dismiss();
            applyProfile();
        });
    }

    private void applyProfile() {
        preferences = profiles.settings();
        RuntimeSettings.migrate(preferences);
        rememberTab();
        refreshSettings(!getWindow().getDecorView().isInTouchMode());
    }

    private String key(Game game, String name) {
        return game == null ? name : "game." + game.titleId() + "." + name;
    }

    private int effectiveChoice(Game game, String name) {
        return preferences.getInt(key(game, name), preferences.getInt(name, 0));
    }

    private int defaultChoice(String name) {
        return switch (name) {
            case "render_scale", "fps_overlay", "touch_controls" -> 1;
            case "post_aa" -> 2;
            default -> 0;
        };
    }

    private void settingChoice(LinearLayout page, String label, String name, String[] options, Game game) {
        String preference = key(game, name);
        boolean override = game != null;
        int defaultIndex = defaultChoice(name);
        int first = defaultIndex == 0 ? 0 : 1;
        int effective = effectiveChoice(game, name);
        if (first == 1 && effective == 0) effective = defaultIndex;
        String current = RuntimeSettings.settingValue(options[effective], effective == defaultIndex,
                override && !preferences.contains(preference));
        settingRow(page, label, current, () -> {
            boolean controller = !getWindow().getDecorView().isInTouchMode();
            java.util.ArrayList<String> choices = new java.util.ArrayList<>();
            if (override) choices.add("Use global default");
            for (int i = first; i < options.length; i++) {
                choices.add(options[i] + (i == defaultIndex ? " (default)" : ""));
            }
            int stored = preferences.getInt(preference, defaultIndex);
            if (first == 1 && stored == 0) stored = defaultIndex;
            int checked = override && !preferences.contains(preference) ? 0 : stored - first + (override ? 1 : 0);
            new AlertDialog.Builder(this).setTitle(label)
                    .setSingleChoiceItems(choices.toArray(new String[0]), checked, (dialog, index) -> {
                        if (override && index == 0) preferences.edit().remove(preference).apply();
                        else preferences.edit().putInt(preference, index - (override ? 1 : 0) + first).apply();
                        rememberTab();
                        dialog.dismiss();
                        refreshSettings(false);
                        View target = getWindow().getDecorView().findViewWithTag("preference." + preference);
                        if (controller && target != null) target.requestFocusFromTouch();
                    }).setNegativeButton(getString(R.string.cancel), null).show();
        }).setTag("preference." + preference);
    }

    private void refreshPage() {
        if (active == Tab.LIBRARY && title != null) updateSelection(selected);
        if (active == Tab.BUILDS) {
            buildState.setText(gameStatus(selected));
            buildPlay.setText(primaryLabel(selected));
            buildPlay.setEnabled(installed(selected) || hostedBuildFor(selected).canBuild() || hostedSetup(selected) != null);
        }
        if (active == Tab.STORAGE) {
            long free = new StatFs(getFilesDir().getPath()).getAvailableBytes();
            availableSpace.setText(Formatter.formatFileSize(this, free) + " free on internal storage\n"
                    + BuildFolderSpace.summary(this, new VitaNativeStorage(this).location()));
        }
        if (connectedDisplay != null) {
            Display[] displays = secondaryDisplays();
            connectedDisplay.setText(displays.length == 0 ? "No secondary display available."
                    : "Secondary display available: " + displays[0].getName());
        }
    }

    private Display[] secondaryDisplays() {
        return getSystemService(DisplayManager.class).getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION);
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
        details.setText(game.titleId() + (game.version().isEmpty() ? "" : "  ·  " + game.version()) + "  ·  "
                + gameStatus(game));
        gameSettingsButton.setEnabled(canOpenGameSettings(game));
        gameSettingsButton.setAlpha(gameSettingsButton.isEnabled() ? 1f : 0.4f);
        playButton.setText(primaryLabel(game));
        playButton.setEnabled(installed || hasBuildPath(game));
        playButton.setCompoundDrawablesRelative(installed ? VitaUi.icon(this, R.drawable.vn_play, TEXT, 20)
                : hasBuildPath(game) ? VitaUi.icon(this, R.drawable.vn_build, TEXT, 18) : null, null, null, null);
        String tag = "game." + game.titleId();
        for (View card : libraryCards) card.setSelected(tag.equals(card.getTag()));
    }

    private HostedBuild hostedBuildFor(Game game) {
        return hostedBuilds.computeIfAbsent(game, item -> new HostedBuild(this, item.titleId(), item.name(), item.version()));
    }

    private Game libraryGame(String id) {
        for (LibraryFiles.Entry entry : libraryEntries) {
            if (entry.game().titleId().equals(id)) return entry.game();
        }
        return Game.restore(id, null, null);
    }

    private boolean installed(Game game) {
        if (hostedSetup(game) != null) return hostedBuildFor(game).ready();
        return getPackageManager().getLaunchIntentForPackage(game.nativePackage()) != null;
    }

    private boolean canOpenGameSettings(Game game) {
        return installed(game) || hostedBuildFor(game).canBuild();
    }

    // A packaged title can enter hosted setup before its data is present. Experimental titles need a complete local build.
    private Intent hostedSetup(Game game) {
        Intent setup = new Intent().setClassName(getPackageName(), "org.projectnativ.app.SetupActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("hosted_title", game.titleId());
        try {
            Bundle metadata = getPackageManager().getActivityInfo(setup.getComponent(),
                    PackageManager.GET_META_DATA).metaData;
            String title = metadata == null ? HostedBuild.TITLE
                    : metadata.getString("dev.vitanative.hosted_title", HostedBuild.TITLE);
            if (game.titleId().equals(title)) return setup;
            HostedBuild build = hostedBuildFor(game);
            if (build.experimental() && build.ready()) {
                return setup.putExtra("experimental_title", game.titleId()).putExtra("game_name", game.name());
            }
            return null;
        } catch (PackageManager.NameNotFoundException missing) {
            return null;
        }
    }

    private boolean hasBuildPath(Game game) {
        return HostedBuild.TITLE.equals(game.titleId()) || hostedBuildFor(game).canBuild() || hostedSetup(game) != null;
    }

    private Intent buildIntent(Game game) {
        Intent hosted = hostedSetup(game);
        return hosted == null ? getPackageManager().getLaunchIntentForPackage(game.nativePackage()) : hosted;
    }

    private String buildPackage(Game game) {
        return hostedSetup(game) == null ? game.nativePackage() : getPackageName();
    }

    private boolean resumeHostedGame(Game requested) {
        for (ActivityManager.AppTask task : getSystemService(ActivityManager.class).getAppTasks()) {
            ActivityManager.RecentTaskInfo info = task.getTaskInfo();
            if (info != null && info.topActivity != null && getPackageName().equals(info.topActivity.getPackageName())
                    && "org.projectnativ.app.NativActivity".equals(info.topActivity.getClassName())) {
                String running = info.baseIntent == null ? null : info.baseIntent.getStringExtra("hosted_title");
                if (running == null && info.baseIntent != null) running = info.baseIntent.getStringExtra("experimental_title");
                if (running == null) running = HostedBuild.TITLE;
                if (!requested.titleId().equals(running)) {
                    launchError("Exit the current game before opening " + requested.name() + ".");
                    return true;
                }
                task.moveToFront();
                return true;
            }
        }
        return false;
    }

    private String gameStatus(Game game) {
        if (GameDataStorage.unavailable(hostedBuildFor(game))) return getString(R.string.native_storage_disconnected);
        if (game.verifiedPlayable()) return "Fully playable";
        if (installed(game)) {
            if (hostedBuildFor(game).experimental()) return "Experimental build";
            return hostedSetup(game) != null ? "Hosted by Vita Native" : "Ready to play";
        }
        if (AndroidBuildService.building(game.titleId())) return "Building";
        if (AndroidBuildService.queued(game.titleId())) return getString(R.string.build_queued);
        if (hostedBuildFor(game).experimental()) return "Experimental · Needs a build";
        return hasBuildPath(game) ? "Needs a build" : "Not supported yet";
    }

    private String primaryLabel(Game game) {
        if (installed(game)) return getString(R.string.play);
        if (AndroidBuildService.building(game.titleId()) || AndroidBuildService.queued(game.titleId())) return getString(R.string.view_build);
        return hasBuildPath(game) ? getString(R.string.build) : getString(R.string.unavailable);
    }

    // The same tile action opens an installed game or passes a discovered source URI to the build screen.
    private void primaryGameAction(Game game) {
        if (GameDataStorage.unavailable(hostedBuildFor(game))) {
            saveResult(getString(R.string.native_storage_disconnected));
            return;
        }
        if (installed(game)) play(game);
        else if (hostedBuildFor(game).canBuild()) {
            Intent build = hostedBuildFor(game).intent();
            for (LibraryFiles.Entry entry : libraryEntries) {
                if (entry.game().titleId().equals(game.titleId()) && entry.source() != null) {
                    build.putExtra("game_source", entry.source());
                    break;
                }
            }
            startActivity(build);
        }
        else if (hostedSetup(game) != null) launchBuild(game, false);
        else if (hasBuildPath(game)) switchTab(Tab.BUILDS, false);
        else launchError(game.name() + " has no supported build in Vita Native.");
    }

    // Consume title intents after resolving them so a later catalog refresh cannot launch the same game again.
    private void handleLaunch(Intent intent) {
        if (intent == null) return;
        if (RETURN_TO_LIBRARY.equals(intent.getAction())) {
            // The native process can shut down during SDL's exit. Take the snapshot here after its save lock clears.
            VitaNativeStorage.syncSaves(this, intent.getStringExtra(TITLE_ID), 10_000);
            setIntent(new Intent(Intent.ACTION_MAIN));
            switchTab(Tab.LIBRARY, false);
            return;
        }
        if (!PLAY.equals(intent.getAction())) return;
        String id = intent.getStringExtra(TITLE_ID);
        Game requested = libraryGame(id);
        boolean alreadyInstalled = requested != null && installed(requested);
        // An external launch for an unbuilt title needs the catalog's linked game folder.
        if (requested != null && !catalogLoaded && !alreadyInstalled) return;
        setIntent(new Intent(Intent.ACTION_MAIN));
        if (requested == null || !alreadyInstalled && !hasBuildPath(requested)) {
            launchError("This game has no supported native build.");
            return;
        }
        selected = requested;
        filter = 0;
        active = Tab.LIBRARY;
        editingGame = null;
        showPage(false);
        primaryGameAction(requested);
    }

    private void play(Game game) {
        if (installed(game) && effectiveChoice(game, "launch") == 1) {
            new AlertDialog.Builder(this).setTitle("Open " + game.name() + "?")
                    .setNegativeButton(getString(R.string.cancel), null)
                    .setPositiveButton("Open", (dialog, which) -> openBuild(game)).show();
            return;
        }
        openBuild(game);
    }

    private void openBuild(Game game) {
        launchBuild(game, true);
    }

    private void launchError(String message) {
        status.setText(message);
        new AlertDialog.Builder(this).setTitle("Game unavailable").setMessage(message)
                .setPositiveButton("OK", null).show();
    }

    private boolean supportsGraphics(Intent launch) {
        if (launch == null || launch.getComponent() == null) return false;
        try {
            Bundle metadata = getPackageManager()
                    .getActivityInfo(launch.getComponent(), PackageManager.GET_META_DATA).metaData;
            return metadata != null && metadata.getBoolean(NATIVE_GRAPHICS);
        } catch (PackageManager.NameNotFoundException error) {
            return false;
        }
    }

    private void launchBuild(Game game, boolean applyGraphics) {
        launchBuild(game, applyGraphics, false, false);
    }

    private void launchBuild(Game game, boolean applyGraphics, boolean systemDriver, boolean standalone) {
        Intent hosted = standalone ? null : hostedSetup(game);
        HostedBuild target = hosted == null ? null : hostedBuildFor(game);
        if (target != null && target.canBuild() && !target.ready()) {
            startActivity(target.intent());
            return;
        }
        Intent launch = hosted == null ? getPackageManager().getLaunchIntentForPackage(game.nativePackage()) : hosted;
        if (launch == null) {
            launchError("Install the native Android build for " + game.name() + " first.");
            return;
        }
        if (applyGraphics && supportsGraphics(launch)) {
            Bundle graphics = new Bundle();
            for (String key : new String[]{"render_scale", "post_aa", "sharpen", "fps_overlay", "touch_controls"}) {
                int value = effectiveChoice(game, key);
                graphics.putInt(key, value == 0 ? defaultChoice(key) : value);
            }
            graphics.putString("runtime_settings", runtimeSettings.serialize(preferences, game));
            launch.putExtra(NATIVE_GRAPHICS, graphics);
            String driver = systemDriver ? "" : driverUri(game);
            if (!driver.isEmpty()) {
                Uri uri = Uri.parse(driver);
                try (android.content.res.AssetFileDescriptor file = getContentResolver().openAssetFileDescriptor(uri, "r")) {
                    if (file == null) throw new IOException("Driver is unavailable");
                } catch (IOException | SecurityException error) {
                    new AlertDialog.Builder(this).setTitle("GPU driver unavailable")
                            .setMessage("Reconnect the storage containing the driver ZIP, or start with the system driver.")
                            .setNegativeButton(getString(R.string.cancel), null)
                            .setPositiveButton("Use system driver", (dialog, which) -> launchBuild(game, applyGraphics, true, standalone)).show();
                    return;
                }
                graphics.putString("driver_uri", driver);
                graphics.putString("driver_revision", new GpuDrivers(this).revision(driver));
                launch.setClipData(ClipData.newRawUri("GPU driver", uri));
                launch.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
        }
        try {
            if (hosted != null && resumeHostedGame(game)) return;
            if (effectiveChoice(game, "game_display") == 1) {
                ActivityManager manager = getSystemService(ActivityManager.class);
                for (Display display : secondaryDisplays()) {
                    int displayId = display.getDisplayId();
                    if (!manager.isActivityStartAllowedOnDisplay(this, displayId, launch)) continue;
                    try {
                        startActivity(launch, ActivityOptions.makeBasic().setLaunchDisplayId(displayId).toBundle());
                        return;
                    } catch (IllegalArgumentException | SecurityException ignored) {
                        // Android may disconnect or revoke access to the display between checks.
                    }
                }
            }
            startActivity(launch);
        } catch (ActivityNotFoundException | SecurityException error) {
            launchError("Could not open the installed native build.");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == MANAGE_GAME_FILES) {
            if (android.os.Environment.isExternalStorageManager()) moveGameData();
            else showPage(false);
            return;
        }
        if (request == CHOOSE_NATIVE_STORAGE) {
            if (result == RESULT_OK && data != null && data.getData() != null) handleNativeStorage(data);
            return;
        }
        if (request == IMPORT_VITA3K) {
            if (result == RESULT_OK && data != null && data.getData() != null) linkVita3kSource(data);
            return;
        }
        if (request == IMPORT_DLC) {
            handleDlcPicker(result, data);
            return;
        }
        if (request == IMPORT_SAVE || request == EXPORT_SAVE) {
            handleSavePicker(request, result, data);
            return;
        }
        if (request == IMPORT_BUILD || request == EXPORT_BUILD || request == MOVE_BUILD) {
            handleBuildPicker(request, result, data);
            return;
        }
        if (request == IMPORT_DRIVER) {
            String scope = driverScope;
            driverScope = null;
            if (scope != null && result == RESULT_OK && data != null) {
                java.util.ArrayList<Uri> imports = new java.util.ArrayList<>();
                if (data.getClipData() != null) {
                    for (int i = 0; i < data.getClipData().getItemCount(); i++) imports.add(data.getClipData().getItemAt(i).getUri());
                } else if (data.getData() != null) imports.add(data.getData());
                SharedPreferences importingProfile = preferences;
                status.setText("Reading driver packages…");
                new Thread(() -> {
                    GpuDrivers drivers = new GpuDrivers(this);
                    int added = 0;
                    for (Uri uri : imports) {
                        try {
                            GpuDrivers.Driver driver = drivers.inspect(uri);
                            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            drivers.add(driver);
                            if (imports.size() == 1) importingProfile.edit().putString(scope, uri.toString()).apply();
                            added++;
                        } catch (Exception ignored) {
                            // Report rejected packages in the import result.
                        }
                    }
                    final int count = added;
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        showPage(false);
                        status.setText(count + " drivers added" + (count < imports.size() ? " · " + (imports.size() - count) + " rejected" : ""));
                    });
                }, "driver-library-import").start();
            }
            return;
        }
        if (librarySettings.result(request, result, data)) return;
        if (request == IMPORT_USER) {
            if (result == RESULT_OK && data != null && data.getData() != null) {
                Uri folder = data.getData();
                if (isVita3kUserFolder(folder)) {
                    pendingVita3kUser = folder;
                    addProfile(folder);
                } else status.setText("Choose the Vita3K user folder that contains a savedata directory.");
            }
            return;
        }
    }

    private TextView heading(LinearLayout parent, String value, int size, int color) {
        TextView text = VitaUi.text(this, value, size, color, size > 19 ? 750 : size >= 17 ? 600 : 400);
        if (size <= 15 && !value.isEmpty()) text.setPadding(0, dp(4), 0, dp(2));
        parent.addView(text, new LinearLayout.LayoutParams(-1, -2));
        return text;
    }

    /** A content card for a page's group of controls */
    private LinearLayout card(LinearLayout parent) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(16));
        card.setBackground(VitaUi.card(this));
        LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(-1, -2);
        slot.bottomMargin = dp(12);
        parent.addView(card, slot);
        return card;
    }

    private Button action(LinearLayout parent, String label, boolean primary, Runnable handler) {
        Button button = actionButton(label, primary, handler);
        boolean vertical = parent.getOrientation() == LinearLayout.VERTICAL;
        LinearLayout.LayoutParams position = new LinearLayout.LayoutParams(vertical ? -1 : -2, dp(50));
        position.setMargins(0, dp(8), vertical ? 0 : dp(8), 0);
        parent.addView(button, position);
        return button;
    }

    private Button actionButton(String label, boolean primary, Runnable handler) {
        Button button = button(label, primary);
        button.setTag("action." + label);
        button.setOnClickListener(view -> handler.run());
        return button;
    }

    private Button button(String label, boolean primary) {
        return VitaUi.button(this, label, primary ? VitaUi.Kind.PRIMARY : VitaUi.Kind.SECONDARY);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
