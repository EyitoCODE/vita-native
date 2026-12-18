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
import android.graphics.Typeface;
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
import android.widget.Toast;

import java.io.IOException;
import java.io.OutputStream;
import java.util.List;

/** Renders setup, the catalog, and profile settings. File imports and native execution are delegated to their owners. */
public final class LibraryActivity extends Activity {
    private static final String PLAY = "dev.vitanative.library.PLAY";
    private java.util.Map<String, LibraryFiles.Patch> localUpdates = java.util.Map.of();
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
    private static final int IMPORT_LSFG = 29;
    private static final int IMPORT_GRAPHICS = 40;
    private static final int EXPORT_GRAPHICS = 41;
    private static final int EXPORT_FRONTEND = 42;
    private static final int IMPORT_COVER = 43;
    private static final int ADD_GAME_ZIP = 44;
    private static final int ADD_GAME_FOLDER = 45;
    private static final int IMPORT_PATCH_PLAN = 46;
    private String frontendText;
    private String coverPickerTitle, overviewCoverTitle;
    private String patchPickerTitle, patchPickerProfile;
    private android.widget.ImageView overviewArt;
    private Button overviewCoverPick, overviewCoverRemove;
    private String graphicsTitle, graphicsProfile;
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
    private static final String[] DISPLAY_CHOICES = {"Let Android choose", "Prefer an external display"};
    private static final String NATIVE_GRAPHICS = "dev.vitanative.graphics.v1";
    private static final String[] RENDER_SCALES = {"Default", "1× · 960 × 544",
            "2× · 1920 × 1088", "3× · 2880 × 1632", "4× · 3840 × 2176", "5× · 4800 × 2720", "6× · 5760 × 3264"};
    private static final String[] GRAPHICS_TOGGLE = {"Default", "Off", "On"};
    private static final String[] OSD_CHOICES = {"Default", "Off", "Basic", "Full", "FPS only"};
    private static final String SHOULDER_NAV = "shoulder_navigation";
    private static final String MY_GAMES_ONLY = "library_my_games_only";
    private static final String STARTUP = "startup";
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
        ABOUT("About"), DLC("DLC"), BUILD_FILES("Build files"), GAME_TOOLS("More tools");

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
    private TextView updateCheckStatus;
    private Button reviewUpdateButton;
    private final java.util.Map<Game, HostedBuild> hostedBuilds = new java.util.HashMap<>();
    private List<LibraryFiles.Entry> libraryEntries = List.of(
            new LibraryFiles.Entry(Game.SUPPORTED.get(0), null));
    private boolean catalogLoaded;
    private ScrollView libraryViewport;
    private HorizontalScrollView libraryRail;
    private String pendingLibraryFocus;
    private LibraryRegion regionFilter = LibraryRegion.ALL;
    private String librarySearch = "";
    private static final String LIBRARY_LAYOUT = "library_layout", LIBRARY_SORT = "library_sort",
            LIBRARY_ADDED = "library_added.", LIBRARY_PLAYED = "library_played.";
    private boolean scanning;
    private boolean scanAgain;
    private LibraryFolderHealth.Counts folderCounts = new LibraryFolderHealth.Counts(0, 0);
    private boolean libraryRefreshFailed;
    private Game selected = Game.SUPPORTED.get(0);
    private Game editingGame;
    private boolean gameSettingsFromLibrary;
    private boolean gameSavesFromDirectory;
    private boolean gameSettingsOverview;
    private String savePickerTitle;
    private String buildPickerTitle;
    private String savePickerBackup;
    private String dlcPickerTitle;
    private boolean saving;
    private SetupStep setupStep;
    private String setupSaveSummary = "";
    private String setupFirmwareSummary = "", setupTrophyRendered = "";
    private Uri pendingVita3kUser;
    private TextView status;
    private TextView buildState;
    private Button buildPlay;
    private TextView availableSpace;
    private TextView connectedDisplay;
    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int id) { refreshConnectedDisplays(); }
        @Override public void onDisplayRemoved(int id) { refreshConnectedDisplays(); }
        @Override public void onDisplayChanged(int id) { refreshConnectedDisplays(); }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        RegionalEditions.load(this);
        runtimeSettings = new RuntimeSettings(this);
        if (state != null) {
            frontendText = state.getString("frontend_text");
            coverPickerTitle = state.getString("cover_picker_title");
            patchPickerTitle = state.getString("patch_picker_title");
            patchPickerProfile = state.getString("patch_picker_profile");
            pendingLibraryFocus = state.getString("library_focus");
            librarySearch = state.getString("library_search", "");
        }
        appUpdates = new AppUpdates(this, () -> {
            if (active == Tab.SETTINGS && section == Section.ABOUT && settingsPage == 3) refreshSettings(false);
        }, this::refreshUpdateCheckStatus);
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
            regionFilter = LibraryRegion.restore(state.getString("library_region_filter"));
            String savedTab = state.getString("tab");
            if (savedTab != null) active = Tab.valueOf(savedTab);
            section = Section.valueOf(state.getString("section", Section.LIBRARY.name()));
            settingsPage = state.getInt("settings_page");
            if (section == Section.CONSOLE && !state.containsKey("console_page_without_online")) {
                if (!state.containsKey("console_page_without_runtime")) settingsPage = Math.max(0, settingsPage - 1);
                if (settingsPage == 2) settingsPage = 0; // Online moved into Game.
                else if (settingsPage == 3) settingsPage = 2; // Reset moved left.
            }
            if (section == Section.SCREENS && !state.getBoolean("screens_page_without_android")) {
                settingsPage = switch (settingsPage) {
                    case 2 -> 1; // Picture.
                    case 3 -> 2; // Reset.
                    default -> 0; // Displays now contains the Android shortcut.
                };
            }
            if (section == Section.APP && !state.getBoolean("app_page_without_android"))
                settingsPage = settingsPage == 2 ? 1 : 0; // Keep Reset selected; Android moved to Startup.
            Game restored = Game.restore(state.getString("selected"), state.getString("selected_name"), state.getString("selected_version"));
            if (restored != null) selected = restored;
            editingGame = Game.restore(state.getString("editing_game"), state.getString("editing_name"), state.getString("editing_version"));
            if (editingGame != null && section == Section.LIBRARY) {
                section = Section.CONSOLE;
                settingsPage = 0;
            }
            gameSettingsFromLibrary = state.getBoolean("game_settings_from_library");
            gameSavesFromDirectory = state.getBoolean("game_saves_from_directory");
            gameSettingsOverview = state.getBoolean("game_settings_overview");
            graphicsTitle = state.getString("graphics_title");
            graphicsProfile = state.getString("graphics_profile");
            savePickerTitle = state.getString("save_picker_title");
            buildPickerTitle = state.getString("build_picker_title");
            savePickerBackup = state.getString("save_picker_backup");
            dlcPickerTitle = state.getString("dlc_picker_title");
            pendingVita3kUser = state.getParcelable("pending_user");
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

    private final CatalogIconCache<android.graphics.Bitmap> catalogIcons =
            new CatalogIconCache<>(android.graphics.Bitmap::getAllocationByteCount);

    // Only the UI thread publishes a catalog. If a folder changes during a scan, run another pass after it completes.
    private void refreshLibrary() {
        if (scanning) {
            scanAgain = true;
            return;
        }
        scanning = true;
        new Thread(() -> {
            LibraryFiles.Catalog result;
            try { result = new LibraryFiles(this, catalogIcons).catalog(); }
            catch (RuntimeException unavailable) {
                android.util.Log.w("VitaNativeLibrary", "Library refresh could not finish");
                result = null;
            }
            var discovered = result;
            runOnUiThread(() -> {
                scanning = false;
                if (isDestroyed() || isFinishing()) return;
                List<LibraryFiles.Entry> previousEntries = libraryEntries;
                libraryRefreshFailed = discovered == null;
                if (discovered != null) {
                    libraryEntries = discovered.entries();
                    rememberLibraryAdditions();
                    updateGameCover();
                    localUpdates = discovered.updates();
                    catalogLoaded = true;
                    folderCounts = discovered.health();
                    continueSetupTrophies();
                }
                if (active == Tab.SETTINGS && editingGame == null && section == Section.SAVES
                        && !libraryEntries.stream().map(LibraryFiles.Entry::game).collect(java.util.stream.Collectors.toList())
                                .equals(previousEntries.stream().map(LibraryFiles.Entry::game)
                                        .collect(java.util.stream.Collectors.toList()))) showPage(false);
                if (setupStep == null && active == Tab.LIBRARY) {
                    View focusedView = getCurrentFocus();
                    boolean controller = !getWindow().getDecorView().isInTouchMode();
                    Object focused = pendingLibraryFocus != null ? pendingLibraryFocus
                            : focusedView == null ? null : focusedView.getTag();
                    pendingLibraryFocus = null;
                    int vertical = libraryViewport == null ? 0 : libraryViewport.getScrollY();
                    int horizontal = libraryRail == null ? 0 : libraryRail.getScrollX();
                    showPage(false);
                    if (controller && focused != null) {
                        View target = getWindow().getDecorView().findViewWithTag(focused);
                        if (target != null && target.isEnabled()) target.requestFocusFromTouch();
                        else focusLibrarySelection();
                    } else {
                        ScrollView viewport = libraryViewport;
                        HorizontalScrollView rail = libraryRail;
                        if (viewport != null) viewport.post(() -> {
                            if (viewport == libraryViewport) viewport.scrollTo(0, vertical);
                            if (rail != null && rail == libraryRail) rail.scrollTo(horizontal, 0);
                        });
                    }
                }
                if (scanAgain) {
                    scanAgain = false;
                    refreshLibrary();
                }
                if (setupStep == null && (PLAY.equals(getIntent().getAction())
                        || Intent.ACTION_VIEW.equals(getIntent().getAction()))) handleLaunch(getIntent());
            });
        }, "vita-library-scan").start();
    }

    @Override protected void onResume() {
        super.onResume();
        getSystemService(DisplayManager.class).registerDisplayListener(
                displayListener, new android.os.Handler(getMainLooper()));
        SAVE_WORKER.execute(() -> {
            var roots = new java.io.File(getFilesDir(), "games").listFiles();
            if (roots == null) return;
            for (var root : roots) {
                if (!HostedBuild.validTitle(root.getName())) continue;
                try {
                    var saves = new HostedSaves(getFilesDir(), root.getName());
                    if (new java.io.File(root, ".update").isDirectory() && !AndroidBuildService.building(root.getName())) {
                        try (var recovered = saves.openSession()) {
                            runOnUiThread(() -> {
                                if (isDestroyed() || isFinishing()) return;
                                hostedBuilds.clear();
                                refreshLibrary();
                            });
                        }
                    }
                    saves.finishAutomaticBackup();
                }
                catch (IOException failure) { android.util.Log.w("VitaNative", "Backup deferred until next resume", failure); }
            }
        });
        if (active == Tab.SETTINGS && section == Section.SAVES && editingGame != null
                && getWindow().getDecorView().findViewWithTag("save.auto.status") instanceof TextView row) {
            showAutomaticBackupStatus(row, hostedSaves(editingGame));
        }
        hostedBuilds.clear();
        continueSetupTrophies();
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
                && (librarySettings.showingPlaytime() || librarySettings.showingBuilds())) showPage(false);
        else refreshPage();
        refreshLibrary();
    }

    @Override protected void onPause() {
        getSystemService(DisplayManager.class).unregisterDisplayListener(displayListener);
        appUpdates.onPause();
        if (librarySettings != null) librarySettings.stopSoundPreview();
        super.onPause();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (setupStep == null) handleLaunch(intent);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString("frontend_text",frontendText);
        state.putString("cover_picker_title", coverPickerTitle);
        state.putString("patch_picker_title", patchPickerTitle);
        state.putString("patch_picker_profile", patchPickerProfile);
        if (active == Tab.LIBRARY && !getWindow().getDecorView().isInTouchMode()) {
            View focused = getCurrentFocus();
            if (focused != null && focused.getTag() instanceof String tag) state.putString("library_focus", tag);
        }
        state.putString("selected", selected.titleId());
        state.putString("selected_name", selected.name());
        state.putString("selected_version", selected.version());
        state.putString("tab", active.name());
        state.putString("library_search", librarySearch);
        state.putInt("filter", filter);
        state.putString("library_region_filter", regionFilter.name());
        state.putString("section", section.name());
        state.putInt("settings_page", settingsPage);
        if (section == Section.CONSOLE) state.putBoolean("console_page_without_online", true);
        if (section == Section.SCREENS) state.putBoolean("screens_page_without_android", true);
        if (section == Section.APP) state.putBoolean("app_page_without_android", true);
        if (editingGame != null) {
            state.putString("editing_game", editingGame.titleId());
            state.putString("editing_name", editingGame.name());
            state.putString("editing_version", editingGame.version());
        }
        state.putBoolean("game_settings_from_library", gameSettingsFromLibrary);
        state.putBoolean("game_saves_from_directory", gameSavesFromDirectory);
        state.putBoolean("game_settings_overview", gameSettingsOverview);
        state.putString("graphics_title", graphicsTitle);
        state.putString("graphics_profile", graphicsProfile);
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
        scroll.setBackgroundColor(BACKGROUND);
        LinearLayout page = new LinearLayout(this);
        int padding = dp(24);
        page.setPadding(padding, padding, padding, padding);
        page.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(page);
        heading(page, getString(R.string.setup_title), 26, TEXT).setAccessibilityHeading(true);
        action(page, "Step-by-step setup", false, () -> SetupGuide.show(this, 0));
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
                        Vita3kSetupTrophies.disconnect(this);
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
        setupTrophyRendered = Vita3kSetupTrophies.status(this);
        if (!setupTrophyRendered.isEmpty()) heading(page, setupTrophyRendered, 15, TEXT)
                .setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        if (!setupFirmwareSummary.isEmpty()) heading(page, setupFirmwareSummary, 15, SUBTLE);
        status = heading(page, "", 15, TEXT);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        setContentView(scroll);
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
        action(page,"Check and recover game storage",false,() ->
                runFileTask("Storage recovery failed",storage::recover,this::nativeStorageResult));
        if (storage.interrupted()) action(page,"Resume interrupted game data move",false,() ->
                runFileTask("Cannot resume migration",storage::resumeMove,this::nativeStorageResult));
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
        new AlertDialog.Builder(this)
                .setTitle(LibraryFiles.path(LibraryFiles.treeDocument(tree)))
                .setMessage(R.string.native_storage_mode)
                .setPositiveButton(R.string.native_storage_reuse, (dialog, which) -> configureStorage(tree, true))
                .setNeutralButton(R.string.native_storage_create, (dialog, which) -> configureStorage(tree, false))
                .setNegativeButton(android.R.string.cancel, null).show();
    }

    private void configureStorage(Uri tree, boolean reuse) {
        status.setText(getString(R.string.native_storage_copying));
        runFileTask(getString(R.string.native_storage_failed), () -> {
            new VitaNativeStorage(this).configure(tree, reuse);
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
        status.setText("Checking the " + app + " folder.");
        runFileTask("Could not inspect " + app, () -> {
            var source = files.inspectVita3k(tree, app);
            Uri managed = new VitaNativeStorage(this).location();
            if (managed != null && LibraryFiles.overlaps(getContentResolver(), LibraryFiles.treeDocument(tree), managed))
                throw new IOException("Choose a Vita3K folder separate from Vita Native storage.");
            return new SetupVita3kReview(source, files.vita3kSetupUsers(source));
        }, plan -> reviewVita3kSource(files, tree, plan.source(), plan.users()));
    }

    private record SetupVita3kReview(LibraryFiles.Vita3kSource source, List<LibraryFiles.Vita3kSaveUser> users) {}

    private void reviewVita3kSource(LibraryFiles files, Uri tree, LibraryFiles.Vita3kSource source,
                                  List<LibraryFiles.Vita3kSaveUser> users) {
        var items = new java.util.ArrayList<String>();
        if (source.games() != null) items.add("games");
        if (source.dlc() != null) items.add("DLC");
        if (source.licenses() != null) items.add("matching licenses");
        String link = items.isEmpty() ? "No games, DLC or licenses found."
                : "Link read-only for later use: " + String.join(", ", items) + ".";
        boolean saves = users.stream().anyMatch(user -> user.saveDirectory() != null);
        boolean trophies = users.stream().anyMatch(LibraryFiles.Vita3kSaveUser::hasTrophies);
        String actions = (!saves ? "No saves found." : "Copy only missing saves from one selected user.")
                + (!trophies ? "\nNo trophy folders found." : "\nMerge matching trophies from that same user into "
                + new UserProfiles(this).active().name() + "; uses verified game metadata. Unmatched sets wait for a local game.")
                + (new HostedBuild(this).canBuild() ? "\nPrepare compatible linked firmware only if needed (no download)." : "");
        var review = new AlertDialog.Builder(this).setTitle("Review " + source.app() + " setup")
                .setMessage(link + "\n\n" + actions
                        + "\n\nGames and DLC are not copied or built here. Emulator settings, caches and online account data are not copied. The source is never changed.")
                .setNegativeButton("Cancel", null);
        if (users.size() == 1) {
            // Games, DLC and licenses do not require a save/trophy import.
            // Keep that choice available even when the source has only one user.
            review.setNeutralButton("Link without user data",
                    (dialog, index) -> confirmVita3kSetup(files, tree, source, null));
        }
        String linkAction = users.size() > 1 ? "Choose source user"
                : users.isEmpty() ? "Link and continue" : "Link and import user data";
        review.setPositiveButton(linkAction, (d, which) -> {
            if (users.size() > 1) {
                String[] names = users.stream().map(user -> "User " + user.name() + " · "
                        + (user.saveDirectory() == null ? "trophies only" : user.hasTrophies() ? "saves and trophies" : "saves only"))
                        .toArray(String[]::new);
                new AlertDialog.Builder(this).setTitle("Choose one emulator user")
                        .setItems(names, (dialog, index) -> confirmVita3kSetup(files, tree, source, users.get(index)))
                        .setNeutralButton("Link without user data", (dialog, index) -> confirmVita3kSetup(files, tree, source, null))
                        .setNegativeButton("Cancel", null).show();
            } else confirmVita3kSetup(files, tree, source, users.isEmpty() ? null : users.get(0));
        }).show();
    }

    private void confirmVita3kSetup(LibraryFiles files, Uri tree, LibraryFiles.Vita3kSource source,
                                   LibraryFiles.Vita3kSaveUser user) {
        try {
            getContentResolver().takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException unavailable) {
            saveResult("Android could not grant access. Choose the emulator's folder in shared storage.");
            return;
        }
        files.setVita3kSource(source);
        setupSaveSummary = "";
        setupFirmwareSummary = "";
        try {
            if (user != null && user.hasTrophies()) Vita3kSetupTrophies.plan(this, source, user);
            else Vita3kSetupTrophies.disconnect(this);
        } catch (IOException unavailable) {
            setupSaveSummary = "Trophy check could not be saved. Existing progress was not changed.";
        }
        openSetup(SetupStep.NATIVE_STORAGE);
        continueSetupTrophies();
        if (user != null && user.saveDirectory() != null) importSetupSaves(files, source.app(), user);
        if (new HostedBuild(this).canBuild()) {
            final var app = getApplicationContext();
            SAVE_WORKER.execute(() -> {
                String summary;
                try {
                    var firmware = new FirmwareStore(app);
                    boolean alreadyReady = firmware.ready();
                    if (!alreadyReady) firmware.importLinked(new LibraryFiles(app), source);
                    summary = alreadyReady ? "Firmware: kept the existing setup."
                            : firmware.ready() ? "Firmware: prepared from the linked folder."
                            : "Firmware: no compatible linked input found; set it up separately.";
                } catch (Exception unavailable) {
                    summary = "Firmware: linked input could not be prepared; set it up separately.";
                }
                String result = summary;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || setupStep == null
                            || !source.equals(new LibraryFiles(this).vita3kSource())) return;
                    setupFirmwareSummary = result;
                    showSetup();
                });
            });
        }
    }

    private void continueSetupTrophies() {
        Vita3kSetupTrophies.resume(this, summary -> runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (setupStep != null && !summary.equals(setupTrophyRendered)) showSetup();
        }));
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
        overviewArt = null;
        overviewCoverTitle = null;
        overviewCoverPick = overviewCoverRemove = null;
        if (setupStep != null) {
            showSetup();
            return;
        }
        buildState = availableSpace = connectedDisplay = null;
        buildPlay = null;
        libraryViewport = null;
        libraryRail = null;
        if (editingGame != null && !canOpenGameSettings(editingGame)) editingGame = null;
        if (editingGame == null && section.ordinal() >= Section.DLC.ordinal()) section = Section.LIBRARY;
        sectionButton = null;
        int width = getResources().getConfiguration().screenWidthDp;
        boolean compactLibrary = active == Tab.LIBRARY && compactLibraryLayout();
        boolean largeLibraryText = LibraryGrid.stackForText(getResources().getConfiguration().fontScale);
        int sidePadding = dp(width < 480 ? 12 : compactLibrary ? 18 : 32);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{BACKGROUND, BrandColors.PANEL, BrandColors.DEEP}));
        buildToolbar(root, sidePadding);
        ScrollView viewport = new ScrollView(this);
        viewport.setFillViewport(true);
        if (active == Tab.LIBRARY) libraryViewport = viewport;
        root.addView(viewport, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(sidePadding, 0, sidePadding, dp(24));
        viewport.addView(page);

        switch (active) {
            case LIBRARY -> buildLibrary(page, sidePadding, compactLibrary, largeLibraryText);
            case BUILDS -> buildStatus(page);
            case STORAGE -> buildStorage(page);
            case SETTINGS -> buildSettings(page);
        }
        status = heading(page, "", 15, TEXT);
        status.setPadding(0, dp(8), 0, 0);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        refreshPage();
        setContentView(root);
        if (focusTab && active == Tab.LIBRARY) focusLibraryHeader("library.filter");
    }

    private void buildToolbar(LinearLayout root, int sidePadding) {
        if (active == Tab.LIBRARY) {
            buildLibraryToolbar(root, sidePadding);
            return;
        }
        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPadding(sidePadding, dp(6), sidePadding, dp(6));
        root.addView(toolbar);
        android.widget.ImageButton back = toolbarIcon(R.drawable.vn_back, R.string.back, false);
        back.setTag("back");
        back.setOnClickListener(view -> onBackPressed());
        LinearLayout.LayoutParams backSlot = new LinearLayout.LayoutParams(dp(48), dp(48));
        backSlot.setMarginEnd(dp(12));
        toolbar.addView(back, backSlot);
        String label = getString(switch (active) {
            case LIBRARY -> R.string.library;
            case BUILDS -> R.string.builds;
            case STORAGE -> R.string.storage;
            case SETTINGS -> R.string.settings;
        });
        if (active == Tab.SETTINGS) {
            label = editingGame == null ? getString(R.string.settings_category, sectionLabel(section))
                    : gameSettingsOverview ? getString(R.string.game_settings) : editingGame.name() + " / " + gameSectionLabel(section);
        }
        TextView toolbarTitle = heading(toolbar, label, 22, TEXT);
        toolbarTitle.setAccessibilityHeading(true);
        toolbarTitle.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        // Short handheld layouts use the same compact routes as portrait, with no bottom bar.
        if (editingGame == null) {
            android.widget.ImageButton navigation = toolbarIcon(R.drawable.vn_library,
                    R.string.launcher_navigation, false);
            navigation.setTag("library.navigation");
            navigation.setOnClickListener(this::showLibraryNavigation);
            toolbar.addView(navigation, new LinearLayout.LayoutParams(dp(48), dp(48)));
        }
        android.widget.ImageButton settings = toolbarIcon(R.drawable.vn_settings, R.string.settings,
                active == Tab.SETTINGS);
        settings.setTag("settings");
        settings.setOnClickListener(view -> switchTab(Tab.SETTINGS, false));
        toolbar.addView(settings, new LinearLayout.LayoutParams(dp(48), dp(48)));

    }

    private android.widget.ImageButton toolbarIcon(int resource, int description, boolean activePage) {
        return toolbarIcon(resource, getString(description), activePage);
    }

    private android.widget.ImageButton toolbarIcon(int resource, String description, boolean activePage) {
        var icon = new android.widget.ImageButton(this);
        icon.setContentDescription(description);
        icon.setTooltipText(description);
        icon.setImageResource(resource);
        icon.setImageTintList(android.content.res.ColorStateList.valueOf(TEXT));
        icon.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        icon.setPadding(0, 0, 0, 0);
        icon.setFocusable(true);
        icon.setStateListAnimator(null);
        var states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, shape(ACCENT, true));
        states.addState(new int[]{android.R.attr.state_pressed}, shape(ACCENT, true));
        states.addState(new int[0], shape(activePage ? ACCENT : SURFACE, false));
        icon.setBackground(states);
        return icon;
    }

    private void showLibraryNavigation(View anchor) {
        var menu = new android.widget.PopupMenu(this, anchor);
        menu.setForceShowIcon(true);
        menu.getMenu().add(0, R.string.library, 0, R.string.library).setIcon(R.drawable.vn_library);
        menu.getMenu().add(0, R.string.builds, 1, R.string.builds).setIcon(R.drawable.vn_build);
        menu.getMenu().add(0, R.string.storage, 2, R.string.storage).setIcon(R.drawable.vn_storage);
        menu.getMenu().add(1, R.string.library_build_all, 3, R.string.library_build_all)
                .setIcon(R.drawable.vn_build).setEnabled(catalogLoaded);
        menu.getMenu().add(1, R.string.library_build_queue, 4, R.string.library_build_queue)
                .setIcon(R.drawable.vn_queue);
        menu.getMenu().setGroupDividerEnabled(true);
        menu.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == R.string.library_build_all) {
                reviewBuildAll();
                return true;
            }
            if (id == R.string.library_build_queue) {
                openLibraryBuildQueue();
                return true;
            }
            Tab tab;
            if (id == R.string.library) tab = Tab.LIBRARY;
            else if (id == R.string.builds) tab = Tab.BUILDS;
            else if (id == R.string.storage) tab = Tab.STORAGE;
            else return false;
            switchTab(tab, !anchor.isInTouchMode());
            return true;
        });
        menu.show();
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
        if (setupStep == null && active == Tab.LIBRARY && effectiveChoice(null, SHOULDER_NAV) == 0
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
            if (gameSavesFromDirectory && section == Section.SAVES) {
                if (saving) return;
                String titleId = editingGame.titleId();
                boolean controller = !getWindow().getDecorView().isInTouchMode();
                editingGame = null;
                gameSavesFromDirectory = false;
                refreshSettings(false);
                View backTo = getWindow().getDecorView().findViewWithTag("save-directory." + titleId);
                if (controller && backTo != null) backTo.requestFocusFromTouch();
            } else if (gameSettingsOverview) closeGameSettings();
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

    private void buildLibrary(LinearLayout page, int sidePadding, boolean compact, boolean largeText) {
        boolean myGamesOnly = preferences.getBoolean(MY_GAMES_ONLY, false);
        if (!librarySearch.isBlank()) {
            Button search = action(page, "Search: " + librarySearch, true, this::chooseLibrarySearch);
            search.setTag("library.query");
            if (largeText) wrapLibraryAction(search, 54);
        }
        if (folderCounts.unavailable() > 0) {
            heading(page, getResources().getQuantityString(R.plurals.library_unavailable_locations,
                    folderCounts.unavailable(), folderCounts.unavailable()), 15, SUBTLE);
            Button reconnect = action(page, getString(R.string.library_open_folder_settings), false, this::openLibraryFolders);
            reconnect.setTag("library.reconnect");
            if (largeText) wrapLibraryAction(reconnect, 54);
        }
        if (folderCounts.pending() > 0) {
            heading(page, getResources().getQuantityString(R.plurals.library_pending_locations,
                    folderCounts.pending(), folderCounts.pending()), 15, SUBTLE);
        }
        if (libraryRefreshFailed) heading(page, getString(R.string.library_refresh_failed), 15, SUBTLE);
        if (folderCounts.pending() > 0 || folderCounts.unavailable() > 0 || libraryRefreshFailed) {
            Button retry = action(page, getString(R.string.library_retry_refresh), false, this::refreshLibrary);
            retry.setTag("library.refresh");
            if (largeText) wrapLibraryAction(retry, 54);
        }
        if (!catalogLoaded && !libraryRefreshFailed) {
            heading(page, "Loading your library...", 16, SUBTLE);
            return;
        }
        var catalogView = LibraryCatalogView.select(libraryEntries, AndroidBuildService.pendingLibraryGames(), regionFilter,
                this::matchesFilter, myGamesOnly, this::isMyGame, id -> RegionalEditions.name(id, null));
        var entries = catalogView.visible().stream()
                .filter(entry -> LibraryPresentation.matches(entry.game().name(), entry.game().titleId(), librarySearch))
                .collect(java.util.stream.Collectors.toCollection(java.util.ArrayList::new));
        var sort = LibraryPresentation.Sort.restore(preferences.getString(LIBRARY_SORT, null));
        boolean legacyHistory = legacyLibraryHistory();
        java.util.Map<Game, Long> standaloneTime = sort == LibraryPresentation.Sort.PLAYTIME && legacyHistory
                ? LibraryPlaytime.standaloneRecent(this, entries.stream().map(LibraryFiles.Entry::game)
                        .collect(java.util.stream.Collectors.toList())) : java.util.Map.of();
        var values = new java.util.HashMap<Game, LibraryPresentation.Item>();
        for (var entry : entries) {
            Game game = entry.game();
            values.put(game, new LibraryPresentation.Item(game.titleId(), game.name(),
                    sort == LibraryPresentation.Sort.LAST_PLAYED ? playedAt(game, legacyHistory) : 0,
                    preferences.getLong(LIBRARY_ADDED + game.titleId(), 0),
                    sort == LibraryPresentation.Sort.PLAYTIME
                            ? trackedPlaytime(game, legacyHistory) + standaloneTime.getOrDefault(game, 0L) : 0));
        }
        entries.sort(java.util.Comparator.comparing(entry -> values.get(entry.game()), LibraryPresentation.order(sort)));
        var visible = entries;
        if (visible.isEmpty()) {
            if (!librarySearch.isBlank() && !catalogView.visible().isEmpty()) {
                heading(page, "No games match your search.", 22, SUBTLE).setAccessibilityHeading(true);
                action(page, "Clear search", false, () -> { librarySearch = ""; refreshLibraryFrom("library.search"); });
                return;
            }
            boolean regionFiltered = regionFilter != LibraryRegion.ALL;
            int emptyMessage = regionFiltered ? R.string.empty_filter : switch (filter) {
                case 1 -> R.string.empty_built_games;
                case 2 -> R.string.empty_unbuilt_games;
                default -> R.string.empty_filter;
            };
            var empty = LibraryFolderHealth.empty(catalogLoaded, libraryRefreshFailed, folderCounts,
                    myGamesOnly, filter != 0 || regionFiltered);
            int message = switch (empty) {
                case LOCATIONS_UNAVAILABLE -> R.string.library_empty_unavailable;
                case PROVIDER_LOADING, LOADING -> R.string.library_empty_pending;
                case REFRESH_FAILED -> R.string.library_empty_refresh_failed;
                case MY_GAMES -> R.string.library_no_my_games;
                case FILTER -> emptyMessage;
            };
            heading(page, getString(message), 22, SUBTLE).setAccessibilityHeading(true);
            if (filter != 0 || regionFiltered) {
                String label = regionFiltered ? getString(R.string.library_clear_view_filters)
                        : myGamesOnly ? "Show all my games" : getString(R.string.show_all_games);
                Button clear = action(page, label, true, () -> {
                    regionFilter = LibraryRegion.ALL;
                    selectFilter(0, !page.isInTouchMode());
                });
                if (largeText) wrapLibraryAction(clear, 54);
            } else if (empty == LibraryFolderHealth.Empty.MY_GAMES) {
                heading(page, "Add a game above or switch back to the full catalog. This view does not remove any files.",
                        15, SUBTLE);
            }
            return;
        }
        List<String> visibleIds = visible.stream().map(entry -> entry.game().titleId())
                .collect(java.util.stream.Collectors.toList());
        selected = visible.get(LibraryGrid.selection(visibleIds, selected.titleId())).game();
        var size = getResources().getConfiguration();
        var layout = LibraryPresentation.Layout.restore(preferences.getString(LIBRARY_LAYOUT, null));
        int columns = layout.columns(size.screenWidthDp, size.fontScale);
        boolean grid = columns > 0;
        boolean compactRows = layout == LibraryPresentation.Layout.COMPACT;
        boolean covers = layout == LibraryPresentation.Layout.COVERS;
        boolean carousel = layout == LibraryPresentation.Layout.CAROUSEL;
        LinearLayout cards = new LinearLayout(this);
        cards.setOrientation(grid ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        int carouselWidth = Math.max(150, Math.min(290, size.screenWidthDp * 54 / 100));
        int railWidth = carousel ? carouselWidth : compact ? 156 : 190;
        int densitySide = Math.round(sidePadding / getResources().getDisplayMetrics().density);
        int tileInset = compactRows ? 6 : 4;
        int tileGap = size.screenWidthDp < 480 ? 8 : 12;
        int contentWidth = size.screenWidthDp - densitySide * 2;
        int coverHeight = compactRows ? 54 : grid
                ? Math.min(largeText && !covers ? 148 : 232,
                        LibraryPresentation.coverEdge(contentWidth, columns, tileGap, tileInset))
                : Math.min(carousel ? 224 : 200, railWidth - tileInset * 2);
        int inset = carousel ? Math.max(0, (size.screenWidthDp - carouselWidth) / 2
                - densitySide) : 0;
        cards.setPadding(dp(inset), dp(4), dp(inset), dp(12));
        if (grid) {
            page.addView(cards);
        } else {
            libraryRail = new HorizontalScrollView(this);
            libraryRail.setHorizontalScrollBarEnabled(false);
            libraryRail.setFocusable(false);
            libraryRail.setFillViewport(true);
            libraryRail.addView(cards);
            page.addView(libraryRail);
        }
        var cardButtons = new java.util.ArrayList<View>();
        var carouselRail = carousel ? libraryRail : null;
        LinearLayout row = cards;
        for (int index = 0; index < visible.size(); index++) {
            LibraryFiles.Entry entry = visible.get(index);
            int position = index;
            if (grid && index % columns == 0) {
                row = new LinearLayout(this);
                row.setBaselineAligned(false);
                cards.addView(row, new LinearLayout.LayoutParams(-1, -2));
            }
            Game game = entry.game();
            String name = LibraryPresentation.visibleName(game.name());
            String state = gameStatus(game);
            LinearLayout tile = new LinearLayout(this);
            tile.setOrientation(compactRows ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
            tile.setGravity(compactRows ? Gravity.CENTER_VERTICAL : Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            tile.setTag("game." + game.titleId());
            tile.setFocusable(true);
            tile.setPadding(dp(tileInset), dp(4), dp(tileInset), dp(4));
            StateListDrawable cardBackground = new StateListDrawable();
            cardBackground.addState(new int[]{android.R.attr.state_focused}, shape(SURFACE, true));
            cardBackground.addState(new int[]{android.R.attr.state_pressed}, shape(SURFACE, true));
            cardBackground.addState(new int[0], shape(android.graphics.Color.TRANSPARENT, false));
            tile.setBackground(cardBackground);
            boolean regionalVariant = catalogView.relatedEditions().contains(game.titleId());
            tile.setContentDescription(name + ", " + state + (regionalVariant
                    ? ", " + regionName(LibraryRegion.forTitle(game.titleId())) + ", " + game.titleId() : ""));
            tile.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(View host,
                        android.view.accessibility.AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setClassName(Button.class.getName());
                    info.addAction(new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                            android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK, primaryLabel(game)));
                    if (canOpenGameSettings(game)) info.addAction(
                            new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                                    android.view.accessibility.AccessibilityNodeInfo.ACTION_LONG_CLICK,
                                    getString(R.string.game_settings)));
                }
            });
            var cover = new android.widget.FrameLayout(this);
            var coverBackground = shape(SURFACE, false);
            coverBackground.setCornerRadius(dp(compactRows ? 10 : 16));
            cover.setBackground(coverBackground);
            cover.setClipToOutline(true);
            cover.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            tile.addView(cover, new LinearLayout.LayoutParams(compactRows ? dp(coverHeight) : -1, dp(coverHeight)));
            var art = new android.widget.ImageView(this);
            art.setScaleType(entry.artwork() == null ? android.widget.ImageView.ScaleType.CENTER_INSIDE
                    : android.widget.ImageView.ScaleType.FIT_CENTER);
            art.setImageDrawable(libraryArt(entry));
            cover.addView(art, new android.widget.FrameLayout.LayoutParams(-1, -1));
            if (state.equals("Ready to play") || state.equals("Build needed")) {
                var badge = new android.widget.ImageView(this);
                var badgeBackground = new GradientDrawable();
                badgeBackground.setShape(GradientDrawable.OVAL);
                badgeBackground.setColor(state.equals("Ready to play") ? 0xff9bebaf : 0xffffd97e);
                badgeBackground.setStroke(dp(1), BACKGROUND);
                badge.setBackground(badgeBackground);
                badge.setPadding(dp(3), dp(3), dp(3), dp(3));
                badge.setImageResource(R.drawable.vn_check);
                badge.setColorFilter(BACKGROUND);
                int edge = dp(compactRows ? 17 : 22);
                var badgeSlot = new android.widget.FrameLayout.LayoutParams(edge, edge, Gravity.TOP | Gravity.END);
                badgeSlot.topMargin = dp(compactRows ? 3 : 6);
                badgeSlot.setMarginEnd(dp(compactRows ? 3 : 6));
                cover.addView(badge, badgeSlot);
            }
            if (!covers) {
                TextView label = heading(tile, name, compact ? 14 : 15, TEXT);
                label.setPadding(compactRows ? dp(10) : 0, compactRows ? 0 : dp(6), 0, 0);
                label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                label.setLayoutParams(compactRows ? new LinearLayout.LayoutParams(0, -2, 1)
                        : new LinearLayout.LayoutParams(-1, -2));
                if (!largeText) {
                    label.setLines(compactRows ? 1 : 2);
                    label.setEllipsize(android.text.TextUtils.TruncateAt.END);
                }
            }
            tile.setOnFocusChangeListener((view, focused) -> {
                if (!focused) return;
                selected = game;
                if (status != null) status.setText("");
                if (carouselRail != null) centerLibraryCarousel(carouselRail, view);
            });
            tile.setOnKeyListener((view, key, event) -> {
                if (key == KeyEvent.KEYCODE_BUTTON_Y || key == KeyEvent.KEYCODE_MENU) {
                    if (!tile.isLongClickable()) return false;
                    if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) tile.performLongClick();
                    return true;
                }
                if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                LibraryGrid.Direction direction = switch (key) {
                    case KeyEvent.KEYCODE_DPAD_UP -> LibraryGrid.Direction.UP;
                    case KeyEvent.KEYCODE_DPAD_DOWN -> LibraryGrid.Direction.DOWN;
                    case KeyEvent.KEYCODE_DPAD_LEFT -> LibraryGrid.Direction.LEFT;
                    case KeyEvent.KEYCODE_DPAD_RIGHT -> LibraryGrid.Direction.RIGHT;
                    default -> null;
                };
                if (direction == null) return false;
                int move = LibraryGrid.neighbor(position, visible.size(), grid ? columns : visible.size(), direction);
                if (move >= 0) cardButtons.get(move).requestFocus();
                else if (move == LibraryGrid.ADD) focusLibraryHeader("library.continue", "library.addBuild");
                return true;
            });
            tile.setOnClickListener(view -> {
                selected = game;
                primaryGameAction(game);
            });
            if (canOpenGameSettings(game)) tile.setOnLongClickListener(view -> {
                selected = game;
                openGameSettings();
                return true;
            });
            cardButtons.add(tile);
            LinearLayout.LayoutParams slot;
            if (grid && columns > 1) slot = new LinearLayout.LayoutParams(0, -2, 1);
            else if (grid) slot = new LinearLayout.LayoutParams(-1, -2);
            else slot = new LinearLayout.LayoutParams(dp(railWidth), -2);
            if (grid ? index % columns != columns - 1 : index < visible.size() - 1)
                slot.setMarginEnd(dp(tileGap));
            if (grid) slot.bottomMargin = dp(8);
            row.addView(tile, slot);
        }
        if (grid && visible.size() % columns != 0) {
            for (int i = visible.size() % columns; i < columns; i++) {
                LinearLayout.LayoutParams blank = new LinearLayout.LayoutParams(0, 1, 1);
                if (i < columns - 1) blank.setMarginEnd(dp(tileGap));
                row.addView(new View(this), blank);
            }
        }
        if (carouselRail != null) {
            View card = cardButtons.get(LibraryGrid.selection(visibleIds, selected.titleId()));
            carouselRail.post(() -> centerLibraryCarousel(carouselRail, card));
        }
    }

    private void centerLibraryCarousel(HorizontalScrollView rail, View tile) {
        rail.smoothScrollTo(Math.max(0, tile.getLeft() + (tile.getWidth() - rail.getWidth()) / 2), 0);
    }

    private Drawable libraryArt(LibraryFiles.Entry entry) {
        if (entry.artwork() != null) {
            Drawable.ConstantState state = entry.artwork().getConstantState();
            if (state != null) return state.newDrawable(getResources());
            if (entry.artwork() instanceof android.graphics.drawable.BitmapDrawable image)
                return new android.graphics.drawable.BitmapDrawable(getResources(), image.getBitmap());
            return entry.artwork();
        }
        try { return getPackageManager().getApplicationIcon(entry.game().nativePackage()); }
        catch (PackageManager.NameNotFoundException ignored) { return getDrawable(R.drawable.vn_library); }
    }

    private void openLibraryFolders() {
        boolean controller = !getWindow().getDecorView().isInTouchMode();
        section = Section.LIBRARY;
        settingsPage = 0;
        librarySettings.selectFolders();
        switchTab(Tab.SETTINGS, false);
        View selectedTab = getWindow().getDecorView().findViewWithTag("library-tab-0");
        if (controller && selectedTab != null) selectedTab.requestFocusFromTouch();
    }

    private String regionName(LibraryRegion region) {
        return getString(switch (region) {
            case ALL -> R.string.library_region_all;
            case NORTH_AMERICA -> R.string.library_region_na;
            case EUROPE -> R.string.library_region_eu;
            case JAPAN -> R.string.library_region_jp;
            case ASIA -> R.string.library_region_asia;
            case UNKNOWN -> R.string.library_region_unknown;
        });
    }

    private void buildLibraryToolbar(LinearLayout root, int sidePadding) {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(sidePadding, dp(8), sidePadding, dp(8));
        root.addView(header, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout headerRow = new LinearLayout(this);
        boolean stacked = getResources().getConfiguration().screenWidthDp < 550
                || LibraryGrid.stackForText(getResources().getConfiguration().fontScale);
        headerRow.setOrientation(stacked ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(headerRow, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout brand = new LinearLayout(this);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        headerRow.addView(brand, stacked ? new LinearLayout.LayoutParams(-1, -2)
                : new LinearLayout.LayoutParams(0, -2, 1));
        var logo = new android.widget.ImageView(this);
        logo.setImageResource(R.mipmap.vita_native);
        logo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        brand.addView(logo, new LinearLayout.LayoutParams(dp(38), dp(38)));
        LinearLayout lettering = new LinearLayout(this);
        lettering.setOrientation(LinearLayout.VERTICAL);
        lettering.setPadding(dp(9), 0, dp(8), 0);
        brand.addView(lettering, new LinearLayout.LayoutParams(0, -2, 1));
        heading(lettering, "Vita Native", 19, TEXT).setAccessibilityHeading(true);
        String installed = version();
        if (installed != null && !installed.isBlank()) heading(lettering, "Version " + installed, 12, SUBTLE);

        var group = new LinearLayout(this);
        group.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        var groupBackground = shape(SURFACE, false);
        groupBackground.setCornerRadius(dp(24));
        group.setBackground(groupBackground);
        group.setPadding(dp(3), 0, dp(3), 0);
        var groupSlot = new LinearLayout.LayoutParams(-2, -2);
        groupSlot.gravity = Gravity.END;
        groupSlot.topMargin = stacked ? dp(6) : 0;
        headerRow.addView(group, groupSlot);

        var toolbar = new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        if (stacked) {
            // Only the tools scroll on very narrow displays. Navigation stays at the right edge.
            var actions = new HorizontalScrollView(this);
            actions.setHorizontalScrollBarEnabled(false);
            actions.setFocusable(false);
            actions.addView(toolbar, new android.widget.FrameLayout.LayoutParams(-2, -2));
            int width = Math.min(dp(48 * 6), Math.max(dp(48),
                    dp(getResources().getConfiguration().screenWidthDp) - sidePadding * 2 - dp(54)));
            group.addView(actions, new LinearLayout.LayoutParams(width, dp(48)));
        } else group.addView(toolbar, new LinearLayout.LayoutParams(-2, -2));
        headerAction(toolbar, R.drawable.vn_settings, getString(R.string.settings), "settings", false,
                () -> switchTab(Tab.SETTINGS, false));
        headerAction(toolbar, R.drawable.vn_add, "Add / Build a game", "library.addBuild", false, this::chooseGameInput);
        headerAction(toolbar, R.drawable.vn_filter, "Filter and sort games", "library.filter",
                filter != 0 || regionFilter != LibraryRegion.ALL || preferences.getBoolean(MY_GAMES_ONLY, false),
                this::chooseLibraryFilter);
        headerAction(toolbar, R.drawable.vn_search, "Search games", "library.search", !librarySearch.isBlank(),
                this::chooseLibrarySearch);
        headerAction(toolbar, R.drawable.vn_view, "Change library view", "library.view", false, this::chooseLibraryLayout);
        headerAction(toolbar, R.drawable.vn_book, getString(R.string.library_github_guides), "library.guides",
                false, () -> openWeb(PROJECT + "/blob/main/docs/guides/README.md"));
        var nav = groupedLibraryIcon(R.drawable.vn_library, getString(R.string.launcher_navigation), false);
        nav.setTag("library.navigation");
        nav.setOnClickListener(this::showLibraryNavigation);
        group.addView(nav, new LinearLayout.LayoutParams(dp(48), dp(48)));
        linkHeaderToSelection(nav);

        LibraryFiles.Entry next = latestPlayable();
        if (next != null) {
            String name = LibraryPresentation.visibleName(next.game().name());
            String lead = getString(R.string.library_continue);
            var title = new android.text.SpannableString(lead + "\n" + name);
            title.setSpan(new android.text.style.RelativeSizeSpan(0.80f), 0, lead.length(), 0);
            title.setSpan(new android.text.style.ForegroundColorSpan(SUBTLE), 0, lead.length(), 0);
            title.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                    lead.length() + 1, title.length(), 0);
            Button resume = button("", false);
            resume.setText(title);
            resume.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            resume.setMaxWidth(dp(Math.min(300, getResources().getConfiguration().screenWidthDp - 32)));
            resume.setMaxLines(3);
            resume.setEllipsize(android.text.TextUtils.TruncateAt.END);
            resume.setTag("library.continue");
            resume.setContentDescription(lead + " " + name);
            Drawable art = libraryArt(next);
            art.setBounds(0, 0, dp(36), dp(36));
            resume.setCompoundDrawablesRelative(null, null, art, null);
            resume.setCompoundDrawablePadding(dp(12));
            resume.setPadding(dp(14), dp(5), dp(9), dp(5));
            LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(-2, -2);
            slot.gravity = Gravity.END;
            slot.topMargin = dp(8);
            header.addView(resume, slot);
            resume.setMinHeight(dp(48));
            linkHeaderToSelection(resume);
            resume.setOnClickListener(view -> {
                if (installed(next.game()) && !gameStorageUnavailable(next.game())) play(next.game());
                else launchError("The last game is no longer ready to play.");
            });
        }
    }

    private void openLibraryBuildQueue() {
        AndroidBuildService.showQueue(this, this::refreshLibrary);
    }

    private void reviewBuildAll() {
        // Use the whole library, not the current search/view. Catalog-only entries are not inputs.
        var pending = new java.util.HashSet<String>();
        for (Game game : AndroidBuildService.pendingLibraryGames()) pending.add(game.titleId());
        var entries = java.util.List.copyOf(libraryEntries);
        BuildAllReview.show(this, entries, pending, this::openLibraryBuildQueue);
    }

    private void headerAction(LinearLayout toolbar, int resource, String label, String tag,
                              boolean selected, Runnable action) {
        var icon = groupedLibraryIcon(resource, label, selected);
        icon.setTag(tag);
        icon.setOnClickListener(view -> action.run());
        toolbar.addView(icon, new LinearLayout.LayoutParams(dp(48), dp(48)));
        linkHeaderToSelection(icon);
    }

    private android.widget.ImageButton groupedLibraryIcon(int resource, String label, boolean selected) {
        var icon = toolbarIcon(resource, label, selected);
        var states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, shape(ACCENT, true));
        states.addState(new int[]{android.R.attr.state_pressed}, shape(ACCENT, true));
        states.addState(new int[0], shape(selected ? ACCENT : android.graphics.Color.TRANSPARENT, false));
        icon.setBackground(states);
        return icon;
    }

    private void linkHeaderToSelection(View item) {
        item.setOnKeyListener((view, key, event) -> {
            if (key != KeyEvent.KEYCODE_DPAD_DOWN || event.getAction() != KeyEvent.ACTION_DOWN) return false;
            View content = getWindow().getDecorView();
            View resume = content.findViewWithTag("library.continue");
            if (resume != null && resume != view && resume.requestFocus()) return true;
            View card = content.findViewWithTag("game." + selected.titleId());
            return card != null && card.requestFocus();
        });
    }

    private void focusLibraryHeader(String... tags) {
        for (String tag : tags) {
            View item = getWindow().getDecorView().findViewWithTag(tag);
            if (item != null && item.requestFocusFromTouch()) return;
        }
    }

    private void refreshLibraryFrom(String tag) {
        boolean controller = !getWindow().getDecorView().isInTouchMode();
        showPage(false);
        if (controller) focusLibraryHeader(tag);
    }

    private void chooseLibrarySearch() {
        var input = new android.widget.EditText(this);
        input.setSingleLine(true);
        input.setContentDescription("Game name or title ID");
        input.setHint("Game name or title ID");
        input.setText(librarySearch);
        input.setSelectAllOnFocus(true);
        var dialog = new AlertDialog.Builder(this).setTitle("Search games").setView(input)
                .setPositiveButton("Search", (d, which) -> {
                    librarySearch = input.getText().toString().trim();
                    refreshLibraryFrom("library.search");
                }).setNeutralButton("Clear", (d, which) -> {
                    librarySearch = "";
                    refreshLibraryFrom("library.search");
                }).setNegativeButton(R.string.cancel, null).create();
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        input.setOnEditorActionListener((v, id, event) -> {
            if (id != android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) return false;
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            return true;
        });
        dialog.show();
        input.requestFocus();
    }

    private void chooseLibraryLayout() {
        var layouts = LibraryPresentation.Layout.values();
        var activeLayout = LibraryPresentation.Layout.restore(preferences.getString(LIBRARY_LAYOUT, null));
        String[] names = java.util.Arrays.stream(layouts).map(item -> item.label).toArray(String[]::new);
        new AlertDialog.Builder(this).setTitle("Library view")
                .setSingleChoiceItems(names, activeLayout.ordinal(), (dialog, index) -> {
                    dialog.dismiss();
                    preferences.edit().putString(LIBRARY_LAYOUT, layouts[index].name()).apply();
                    refreshLibraryFrom("library.view");
                }).setNegativeButton(R.string.cancel, null).show();
    }

    private void chooseLibraryFilter() {
        boolean local = preferences.getBoolean(MY_GAMES_ONLY, false);
        var sort = LibraryPresentation.Sort.restore(preferences.getString(LIBRARY_SORT, null));
        String[] options = {"Catalog: " + (local ? "My games only" : "Full catalog"),
                "Region: " + regionName(regionFilter), "Build status: " + getString(FILTERS[filter]),
                "Sort: " + sort.label};
        new AlertDialog.Builder(this).setTitle("Filter and sort games").setItems(options, (dialog, choice) -> {
            switch (choice) {
                case 0 -> libraryFilterChoice("Catalog", new String[]{"Full catalog", "My games only"}, local ? 1 : 0,
                        index -> preferences.edit().putBoolean(MY_GAMES_ONLY, index == 1).apply());
                case 1 -> {
                    var regions = LibraryRegion.values();
                    String[] labels = java.util.Arrays.stream(regions).map(this::regionName).toArray(String[]::new);
                    libraryFilterChoice("Region", labels, regionFilter.ordinal(), index -> regionFilter = regions[index]);
                }
                case 2 -> libraryFilterChoice("Build status", java.util.Arrays.stream(FILTERS)
                        .mapToObj(this::getString).toArray(String[]::new), filter, index -> filter = index);
                case 3 -> {
                    var choices = LibraryPresentation.Sort.values();
                    String[] labels = java.util.Arrays.stream(choices).map(item -> item.label).toArray(String[]::new);
                    libraryFilterChoice("Sort games by", labels, sort.ordinal(),
                            index -> preferences.edit().putString(LIBRARY_SORT, choices[index].name()).apply());
                }
            }
        }).setNegativeButton(R.string.cancel, null).show();
    }

    private void libraryFilterChoice(String title, String[] choices, int current, java.util.function.IntConsumer change) {
        new AlertDialog.Builder(this).setTitle(title)
                .setSingleChoiceItems(choices, current, (dialog, index) -> {
                    dialog.dismiss();
                    change.accept(index);
                    refreshLibraryFrom("library.filter");
                }).setNegativeButton(R.string.cancel, null).show();
    }

    private void rememberLibraryAdditions() {
        var editor = preferences.edit();
        long now = System.currentTimeMillis();
        boolean changed = false;
        for (var entry : libraryEntries) {
            String key = LIBRARY_ADDED + entry.game().titleId();
            if (!preferences.contains(key) && isMyGame(entry)) {
                editor.putLong(key, now);
                changed = true;
            }
        }
        if (changed) editor.apply();
    }

    private boolean legacyLibraryHistory() {
        return "default".equals(profiles.active().id()) && profiles.all().size() == 1;
    }

    private long playedAt(Game game, boolean legacy) {
        long known = preferences.getLong(LIBRARY_PLAYED + game.titleId(), 0);
        return known == 0 && legacy && preferences.contains(LIBRARY_ADDED + game.titleId())
                ? HostedPlaytime.lastRecorded(this, game.titleId()) : known;
    }

    private long trackedPlaytime(Game game, boolean legacy) {
        long known = preferences.getLong("library_playtime." + game.titleId(), -1);
        if (known >= 0) return known;
        return legacy && preferences.contains(LIBRARY_ADDED + game.titleId())
                ? HostedPlaytime.recent(this, game.titleId()) : 0;
    }

    private void recordLibraryPlay(Game game) {
        preferences.edit().putLong(LIBRARY_PLAYED + game.titleId(), System.currentTimeMillis()).apply();
    }

    private LibraryFiles.Entry latestPlayable() {
        long latest = 0;
        LibraryFiles.Entry match = null;
        boolean legacy = legacyLibraryHistory();
        for (var entry : libraryEntries) {
            long played = playedAt(entry.game(), legacy);
            if (played > latest && installed(entry.game()) && !gameStorageUnavailable(entry.game())) {
                match = entry;
                latest = played;
            }
        }
        return match;
    }

    private boolean isMyGame(LibraryFiles.Entry entry) {
        if (entry.localSource()) return true;
        Game game = entry.game();
        HostedBuild build = hostedBuildFor(game);
        return LibraryVisibility.isMyGame(false, build.hasData(),
                getPackageManager().getLaunchIntentForPackage(game.nativePackage()) != null,
                AndroidBuildService.building(game.titleId()) || AndroidBuildService.queued(game.titleId()),
                GameDataStorage.unavailable(build));
    }

    private void focusLibrarySelection() {
        View content = getWindow().getDecorView();
        View card = content.findViewWithTag("game." + selected.titleId());
        View target = card == null ? content.findViewWithTag("library.addBuild") : card;
        if (target != null) target.requestFocusFromTouch();
    }

    private void chooseGameInput() {
        if (!HostedBuild.builderAvailable(this)) {
            new AlertDialog.Builder(this).setTitle("Add / Build a game")
                    .setMessage("This install includes the library but not the on-device builder. "
                            + "Use the full builder APK to build from your own game files.")
                    .setNegativeButton("Close", null)
                    .setPositiveButton("Build guide", (dialog, which) ->
                            openWeb(PROJECT + "/blob/main/docs/building.md#build-on-the-handheld"))
                    .show();
            return;
        }
        new AlertDialog.Builder(this).setTitle("Add / Build a game")
                .setItems(new String[]{"Choose game folder", "Choose game ZIP"},
                        (dialog, which) -> pickGameInput(which == 0))
                .setNegativeButton("Cancel", null).show();
    }

    private void pickGameInput(boolean folder) {
        Intent picker = new Intent(folder ? Intent.ACTION_OPEN_DOCUMENT_TREE : Intent.ACTION_OPEN_DOCUMENT)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        if (!folder) picker.addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                        "application/zip", "application/x-zip-compressed", "application/octet-stream"});
        try {
            startActivityForResult(picker, folder ? ADD_GAME_FOLDER : ADD_GAME_ZIP);
        } catch (ActivityNotFoundException unavailable) {
            launchError("Android's file picker is unavailable.");
        }
    }

    private void reviewGameInput(Uri source, boolean folder, Game game) {
        if (active != Tab.LIBRARY) return;
        HostedBuild target = hostedBuildFor(game);
        if (!target.canBuild()) {
            launchError("This install cannot build " + game.name() + " (" + game.titleId() + ").");
            return;
        }
        if (gameStorageUnavailable(game)) {
            launchError("Reconnect this game's storage before continuing.");
            return;
        }
        String info = game.titleId() + (game.version().isEmpty() ? "" : " · " + game.version());
        if (target.ready()) {
            launchError(game.name() + " (" + info + ") already has a native build. Open it from the library.");
            return;
        }
        boolean reuseData = target.hasData();
        String message = info + "\n\n" + (reuseData
                ? "Prepared game data is already present and will be reused. The selected files will not replace it."
                : "Continue to the build screen to set up firmware and start the build when you are ready.");
        new AlertDialog.Builder(this).setTitle(game.name()).setMessage(message)
                .setNegativeButton("Cancel", null).setPositiveButton("Continue to build", (dialog, which) -> {
                    Intent build = target.intent();
                    if (!reuseData) {
                        try {
                            getContentResolver().takePersistableUriPermission(source, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        } catch (SecurityException temporaryGrant) {
                            // Carry the picker's temporary read permission to the build screen.
                        }
                        build.putExtra("game_source", source).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        build.setClipData(ClipData.newRawUri("Game input", source));
                    }
                    startActivity(build);
                }).show();
    }

    private String editionLabel(Game game) {
        for (var item : libraryEntries) {
            if (RegionalEditions.related(game,item.game()))
                return game.titleId() + " · " + game.name();
        }
        return game.name();
    }

    private void wrapLibraryAction(Button button, int minHeight) {
        button.setSingleLine(false);
        button.setMinHeight(dp(minHeight));
        var params = button.getLayoutParams();
        params.height = LinearLayout.LayoutParams.WRAP_CONTENT;
        button.setLayoutParams(params);
    }

    private void buildStatus(LinearLayout page) {
        heading(page, selected.name(), 25, TEXT);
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

    private void buildStorage(LinearLayout page) {
        availableSpace = heading(page, "", 22, TEXT);
        action(page, "Storage breakdown", false, () -> showUsage(null));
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

    private void showUsage(Game game) {
        runFileTask("Could not measure storage",
                () -> new StorageUsage(this).report(game == null ? null : game.titleId()), report ->
                        new AlertDialog.Builder(this).setTitle(game == null ? "Hosted storage" : game.name())
                                .setMessage(report).setNeutralButton("Refresh", (dialog, which) -> showUsage(game))
                                .setPositiveButton("Close", null).show());
    }

    private void buildSettings(LinearLayout page) {
        Game game = editingGame;
        if (game != null) {
            if (gameSettingsOverview) buildGameOverview(page, game);
            else buildSettingsSection(page, game);
            return;
        }
        // A game-only page must not become the global settings screen on back or activity recreation.
        if (section.ordinal() >= Section.DLC.ordinal()) {
            section = Section.LIBRARY;
            settingsPage = 0;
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
            heading(navigation, profiles.active().name() + " profile", 14, SUBTLE);
            for (Section entry : Section.values()) {
                if (entry.ordinal() >= Section.DLC.ordinal()) continue;
                LinearLayout.LayoutParams position = new LinearLayout.LayoutParams(-1, dp(36));
                position.topMargin = dp(3);
                navigation.addView(settingsTab(entry), position);
            }
            body = new LinearLayout(this);
            body.setOrientation(LinearLayout.VERTICAL);
            split.addView(body, new LinearLayout.LayoutParams(0, -2, 1));
        } else {
            heading(page, profiles.active().name() + " profile", 15, SUBTLE);
            buildSectionTabs(page);
            page.addView(new View(this), new LinearLayout.LayoutParams(-1, dp(12)));
        }
        buildSettingsSection(body, null);
    }

    Drawable trophyCover(Game game) {
        for (var entry : libraryEntries) {
            if (!game.titleId().equals(entry.game().titleId()) || entry.artwork() == null) continue;
            var original = entry.artwork().getConstantState();
            return original == null ? null : original.newDrawable(getResources()).mutate();
        }
        return null;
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
        gameCard.setBackground(shape(SURFACE, false));
        LinearLayout.LayoutParams cardLayout = new LinearLayout.LayoutParams(wide ? dp(spacious ? 210 : 160) : -1, -2);
        cardLayout.setMarginEnd(wide ? dp(14) : 0);
        cardLayout.bottomMargin = dp(12);
        layout.addView(gameCard, cardLayout);
        overviewCoverTitle = game.titleId();
        overviewArt = new android.widget.ImageView(this);
        overviewArt.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        overviewArt.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        gameCard.addView(overviewArt, new LinearLayout.LayoutParams(-1, dp(spacious && wide ? 120 : 48)));
        heading(gameCard, game.name(), spacious ? 22 : 20, TEXT).setAccessibilityHeading(true);
        heading(gameCard, game.titleId() + (game.version().isEmpty() ? "" : " · " + game.version()),
                spacious ? 14 : 13, SUBTLE);
        if (!game.region().isEmpty()) heading(gameCard, game.region(), spacious ? 14 : 13, SUBTLE);
        heading(gameCard, gameStatus(game), spacious ? 14 : 13, SUBTLE);
        var editions = libraryEntries.stream().map(LibraryFiles.Entry::game)
                .filter(other -> RegionalEditions.related(game,other))
                .collect(java.util.stream.Collectors.toList());
        if (!editions.isEmpty()) action(gameCard,"Other regional editions",false,() ->
                new AlertDialog.Builder(this).setTitle("Separate builds and saves")
                        .setItems(editions.stream().map(other -> other.region() + " · " + other.titleId()
                                + "\n" + other.name() + " · " + gameStatus(other)).toArray(String[]::new),
                                (dialog,index) -> {
                                    selected = editions.get(index);
                                    editingGame = selected;
                                    gameSettingsOverview = true;
                                    filter = 0;
                                    showPage(false);
                                }).setNegativeButton(android.R.string.cancel,null).show());
        action(gameCard, canBuild || gameStorageUnavailable(game) ? primaryLabel(game) : getString(R.string.play), true,
                () -> primaryGameAction(game)).setEnabled(installed(game) || canBuild || gameStorageUnavailable(game));

        overviewCoverPick = action(gameCard, "Import cover art", false, () -> chooseCover(game));
        overviewCoverRemove = action(gameCard, "Remove custom cover", false, () -> removeCover(game));
        updateGameCover();

        LinearLayout areas = new LinearLayout(this);
        areas.setOrientation(LinearLayout.VERTICAL);
        layout.addView(areas, wide ? new LinearLayout.LayoutParams(0, -2, 1) : new LinearLayout.LayoutParams(-1, -2));
        int columns = wide || layoutSize.screenWidthDp >= 400 ? 2 : 1;
        var play = new java.util.LinkedHashMap<Section, Integer>();
        play.put(Section.CONSOLE, R.string.game_menu_options_summary);
        play.put(Section.CONTROLS, R.string.game_menu_controls_summary);
        play.put(Section.GRAPHICS, R.string.game_menu_graphics_summary);
        play.put(Section.SCREENS, R.string.game_menu_display_summary);
        addGameSectionGroup(areas, R.string.game_menu_play, play, columns);

        var data = new java.util.LinkedHashMap<Section, Integer>();
        data.put(Section.SAVES, R.string.game_menu_saves_summary);
        if (hostedSetup(game) != null) data.put(Section.DLC, R.string.game_menu_dlc_summary);
        if (canBuild) data.put(Section.BUILD_FILES, R.string.game_menu_build_summary);
        addGameSectionGroup(areas, R.string.game_menu_data, data, columns);

        var more = new java.util.LinkedHashMap<Section, Integer>();
        more.put(Section.GAME_TOOLS, R.string.game_menu_tools_summary);
        addGameSectionGroup(areas, 0, more, 1);
    }

    private void updateGameCover() {
        if (overviewArt == null || editingGame == null || !editingGame.titleId().equals(overviewCoverTitle)) return;
        Drawable artwork = libraryEntries.stream().filter(entry -> overviewCoverTitle.equals(entry.game().titleId()))
                .map(LibraryFiles.Entry::artwork).filter(java.util.Objects::nonNull).findFirst().orElse(null);
        if (artwork != null && artwork.getConstantState() != null)
            artwork = artwork.getConstantState().newDrawable(getResources()).mutate();
        overviewArt.setImageDrawable(artwork);
        overviewArt.setVisibility(artwork == null ? View.GONE : View.VISIBLE);
        boolean custom = CustomCovers.has(this, overviewCoverTitle);
        overviewCoverPick.setText(custom ? "Change cover art" : "Import cover art");
        if (!custom && overviewCoverRemove.hasFocus()) overviewCoverPick.requestFocus();
        overviewCoverRemove.setVisibility(custom ? View.VISIBLE : View.GONE);
    }

    private void chooseCover(Game game) {
        if (saving) return;
        coverPickerTitle = game.titleId();
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("image/*").putExtra(Intent.EXTRA_MIME_TYPES,
                        new String[]{"image/png", "image/jpeg", "image/webp"})
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivityForResult(picker, IMPORT_COVER); }
        catch (ActivityNotFoundException error) {
            coverPickerTitle = null;
            saveResult("No Android file picker is available.");
        }
    }

    private void previewCover(String title, Uri uri) {
        runFileTask("Could not read cover art", () -> CustomCovers.preview(this, uri), image -> {
            LinearLayout body = new LinearLayout(this);
            body.setOrientation(LinearLayout.VERTICAL);
            body.setPadding(dp(20), dp(8), dp(20), dp(8));
            var preview = new android.widget.ImageView(this);
            preview.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            preview.setImageBitmap(image);
            preview.setContentDescription("Selected cover art preview");
            body.addView(preview, new LinearLayout.LayoutParams(-1, dp(220)));
            new AlertDialog.Builder(this).setTitle("Preview cover art").setView(body)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton("Use cover", (dialog, which) ->
                            runFileTask("Could not save cover art", () -> {
                                CustomCovers.save(this, title, image);
                                return "Cover art updated.";
                            }, this::coverChanged)).show();
        });
    }

    private void removeCover(Game game) {
        new AlertDialog.Builder(this).setTitle("Remove custom cover?")
                .setMessage("The library will return to its automatic artwork, if available.")
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Remove", (dialog, which) ->
                        runFileTask("Could not remove cover art", () -> {
                            CustomCovers.remove(this, game.titleId());
                            return "Custom cover removed.";
                        }, this::coverChanged)).show();
    }

    private void coverChanged(String message) {
        updateGameCover();
        refreshLibrary();
        saveResult(message);
    }

    private void addGameSectionGroup(LinearLayout parent, int title,
                                     java.util.LinkedHashMap<Section, Integer> entries, int columns) {
        if (title != 0) {
            TextView label = heading(parent, getString(title), 15, SUBTLE);
            label.setAccessibilityHeading(true);
            label.setPadding(0, 0, 0, dp(6));
        }
        var destinations = new java.util.ArrayList<>(entries.keySet());
        for (int first = 0; first < destinations.size(); first += columns) {
            LinearLayout row = new LinearLayout(this);
            row.setBaselineAligned(false);
            parent.addView(row, new LinearLayout.LayoutParams(-1, -2));
            for (int i = first; i < Math.min(first + columns, destinations.size()); i++) {
                Section destination = destinations.get(i);
                String label = gameSectionLabel(destination);
                Button tile = button(label, false);
                tile.setTag("game-section." + destination.name());
                describeOption(tile, label, getString(entries.get(destination)));
                tile.setMinHeight(dp(56));
                tile.setPadding(dp(12), dp(7), dp(12), dp(7));
                tile.setOnClickListener(view -> openGameSection(destination, !view.isInTouchMode()));
                if (destination == section) sectionButton = tile;
                LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(0, -2, 1);
                if (i > first) slot.setMarginStart(dp(8));
                slot.bottomMargin = dp(8);
                row.addView(tile, slot);
            }
        }
    }

    private void gameToolsHeading(LinearLayout parent, int label) {
        TextView title = heading(parent, getString(label), 15, SUBTLE);
        title.setAccessibilityHeading(true);
        title.setPadding(0, dp(12), 0, 0);
    }

    private void showPatchPlan(String title) {
        String profile = profiles.active().id();
        var store = new PatchPlanStore(getFilesDir().toPath(), profile, title);
        runFileTask("Could not open patch build plan", () -> {
            try { return new PatchMenuState(store.load(), null); }
            catch (IOException invalid) {
                PatchPlanStore.Repair repair = store.reviewRepair();
                if (repair == null) throw invalid;
                return new PatchMenuState(null, repair);
            }
        }, result -> {
            if (!profile.equals(profiles.active().id())) return;
            if (result.repair() == null) patchPlanDialog(title, profile, store, result.snapshot());
            else confirmPatchRepair(title, profile, store, result.repair());
        });
    }

    private record PatchMenuState(PatchPlanStore.Snapshot snapshot, PatchPlanStore.Repair repair) {}

    private void confirmPatchRepair(String title, String profile, PatchPlanStore store, PatchPlanStore.Repair repair) {
        int damaged = repair.damaged().size();
        String details = damaged == 0 ? getString(R.string.patch_plan_selection_mismatch)
                : getResources().getQuantityString(R.plurals.patch_plan_damaged_files, damaged, damaged);
        new AlertDialog.Builder(this).setTitle(R.string.patch_plan_repair_title)
                .setMessage(getString(R.string.patch_plan_repair_body, details))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.patch_plan_repair_confirm, (dialog, which) -> {
                    if (!profile.equals(profiles.active().id())) return;
                    runFileTask(getString(R.string.patch_plan_repair_failed), () -> store.repair(repair),
                            snapshot -> patchPlanDialog(title, profile, store, snapshot));
                }).show();
    }

    private void choosePatchPlanFile(String title, String profile) {
        if (!profile.equals(profiles.active().id())) return;
        patchPickerTitle = title;
        patchPickerProfile = profile;
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivityForResult(picker, IMPORT_PATCH_PLAN); }
        catch (ActivityNotFoundException unavailable) {
            patchPickerTitle = patchPickerProfile = null;
            saveResult("No Android file picker is available.");
        }
    }

    private void patchPlanDialog(String title, String profile, PatchPlanStore store, PatchPlanStore.Snapshot view) {
        if (!profile.equals(profiles.active().id())) return;
        var chosen = new java.util.HashSet<>(view.selected());
        var scroll = new ScrollView(this);
        var list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(20), dp(12), dp(20), dp(12));
        scroll.addView(list);
        heading(list, "Select entries from your imported files. A verified mix can build separately "
                + "without replacing stock. Play patched uses a separate save and runs offline.", 14, TEXT);
        var stock = new PatchPlanPresentation.Stock[1];
        var checking = new boolean[]{true};
        var stockLine = heading(list, getString(R.string.patch_stock_checking), 14, SUBTLE);
        var selectionLine = heading(list, "", 14, SUBTLE);
        selectionLine.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        Runnable redrawSelection = () -> {
            var selection = PatchPlanPresentation.assess(view.packs(), view.selected(), chosen, checking[0], stock[0]);
            String advice = switch (selection.state()) {
                case EMPTY -> getString(R.string.patch_selection_empty);
                case CONFLICT -> selection.conflict();
                case AWAITING_METADATA -> getString(R.string.patch_stock_checking);
                case REVISION_UNKNOWN -> getString(R.string.patch_selection_unknown);
                case REVISION_MISMATCH -> getString(R.string.patch_selection_wrong_revision);
                case REVISION_MATCHES -> getString(R.string.patch_selection_revision_matches);
            };
            String summary = getString(R.string.patch_selection_count, selection.count()) + "\n" + advice;
            if (selection.changed()) summary += "\n" + getString(R.string.patch_selection_unsaved);
            else if (selection.target() != null) {
                // Historical queue status belongs only to the saved mix; never label an edited mix as built.
                try {
                    String savedKey = PatchPlans.selectionKey(PatchPlans.selected(view.packs(), view.selected()));
                    String status = AndroidBuildService.patchStatus(title, profile, savedKey);
                    if (!status.isEmpty()) summary += "\n" + getString(R.string.patch_selection_saved_status, status);
                } catch (IOException unavailable) { /* Authoritative verification is still required. */ }
            }
            selectionLine.setText(summary);
        };
        redrawSelection.run();
        if (view.packs().isEmpty()) heading(list, "No files imported. Choose a .vnpack or .vnpatch file.", 14, SUBTLE);
        var dialog = new AlertDialog.Builder(this).setTitle("Patch build plan").setView(scroll)
                .setNeutralButton("Import file", (d, which) -> choosePatchPlanFile(title, profile))
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Verify and save", (d, which) -> {
                    if (!profile.equals(profiles.active().id())) return;
                    var target = new HostedBuild(this, title);
                    runFileTask("Patch plan was not saved", () -> verifyPatchPlan(store, target,
                            java.util.Set.copyOf(chosen)), plan -> {
                        if (!profile.equals(profiles.active().id())) return;
                        if (plan == null) {
                            saveResult("No patches selected.");
                            return;
                        }
                        var ready = new AlertDialog.Builder(this).setTitle("Verified patch build plan");
                        if (!target.ready() || !target.experimental()) {
                            ready.setMessage("A ready, generated stock build is required. Nothing is active in the game.")
                                    .setPositiveButton("OK", null).show();
                        } else {
                            ready.setMessage(getString(R.string.patch_verified_review, targetLine(plan.target()),
                                            plan.entries().size()))
                                    .setNegativeButton("Later", null)
                                    .setNeutralButton(R.string.patch_check_and_play, (confirm, action) -> {
                                        try {
                                            startActivity(new Intent(this, PatchPlayActivity.class).putExtra("title_id", title)
                                                    .putExtra("profile", profile).putExtra("selection", PatchPlans.selectionKey(plan.entries())));
                                        } catch (IOException invalid) { saveResult("The patch selection could not be opened."); }
                                    })
                                    .setPositiveButton("Build selected mix", (confirm, action) ->
                                            startPatchBuild(title, profile, plan)).show();
                        }
                    });
                }).create();
        int file = 0;
        for (PatchPlans.Pack pack : view.packs()) {
            heading(list, "File " + (++file) + ": " + pack.name(), 16, TEXT).setAccessibilityHeading(true);
            for (PatchPlans.Entry entry : pack.entries()) {
                var option = new android.widget.CheckBox(this);
                String key = new PatchPlans.Choice(pack, entry).key();
                option.setText(entry.name() + "\n" + targetLine(entry.target()));
                option.setChecked(chosen.contains(key));
                option.setOnCheckedChangeListener((button, checked) -> {
                    if (checked) chosen.add(key);
                    else chosen.remove(key);
                    redrawSelection.run();
                });
                list.addView(option);
            }
            action(list, "Remove this file", false, () -> new AlertDialog.Builder(this)
                    .setTitle("Remove patch file?")
                    .setMessage("Only this private import and its selections will be removed. "
                            + "The original file and your game will not be changed.")
                    .setNegativeButton("Cancel", null).setPositiveButton("Remove", (d, which) -> {
                        if (!profile.equals(profiles.active().id())) return;
                        dialog.dismiss();
                        runFileTask("Could not remove patch file", () -> store.remove(pack.id()),
                                result -> patchPlanDialog(title, profile, store, result));
                    }).show());
        }
        dialog.show();
        var stockApp = getFilesDir().toPath().resolve("games").resolve(title).resolve("fs/app0");
        new Thread(() -> {
            var found = PatchPlanPresentation.readStock(stockApp, title);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || !dialog.isShowing() || !profile.equals(profiles.active().id())) return;
                stock[0] = found;
                checking[0] = false;
                stockLine.setText(found == null ? getString(R.string.patch_stock_unavailable)
                        : getString(R.string.patch_stock_revision, found.title(), found.version(), found.appVersion()));
                redrawSelection.run();
            });
        }, "vita-patch-revision-preview").start();
    }

    private String targetLine(PatchPlans.Target target) {
        return getString(R.string.patch_target_revision, target.title(), target.version(), target.appVersion(),
                target.source().substring(0, 12));
    }

    private void startPatchBuild(String title, String profile, PatchPlans.Plan plan) {
        if (!profile.equals(profiles.active().id())) return;
        if (AndroidBuildService.building(title) || AndroidBuildService.queued(title)) {
            saveResult("Wait for the current build of this title.");
            return;
        }
        try {
            String key = PatchPlans.selectionKey(plan.entries());
            Intent request = new Intent(this, AndroidBuildService.class)
                    .putExtra("title_id", title).putExtra("patch_profile", profile).putExtra("patch_selection", key);
            startForegroundService(request);
            new AlertDialog.Builder(this).setTitle("Patch build requested")
                    .setMessage("The existing build queue checks the exact saved mix before compiling. "
                            + "Reopen the patch build plan for status. Stock Play and saves stay unchanged.")
                    .setPositiveButton("OK", null).show();
        } catch (IOException | RuntimeException unavailable) {
            saveResult("Could not start the separate patch build.");
        }
    }

    private PatchPlans.Plan verifyPatchPlan(PatchPlanStore store, HostedBuild build,
                                            java.util.Set<String> selection) throws IOException {
        if (selection.isEmpty()) return store.verifyAndSave(selection, "", "", null);
        if (AndroidBuildService.building(build.titleId)) throw new IOException("Wait until the current game build finishes.");
        GameDataStorage.requireAvailable(build);
        java.nio.file.Path app = build.fs.resolve("app0");
        java.nio.file.Path metadata = app.resolve("sce_sys/param.sfo");
        if (!java.nio.file.Files.isRegularFile(metadata)) {
            throw new IOException("Build the stock game first so Vita Native can verify the exact input.");
        }
        byte[] sfo;
        try (var input = java.nio.file.Files.newInputStream(metadata)) {
            sfo = StreamReads.read(input, 64 * 1024 + 1);
        }
        if (sfo.length > 64 * 1024 || !build.titleId.equals(LibraryFiles.readSfoString(sfo, "TITLE_ID"))) {
            throw new IOException("Stock game metadata does not match this title.");
        }
        var elf = VitaExecutable.requireElf(this, app);
        return store.verifyAndSave(selection, LibraryFiles.readSfoString(sfo, "VERSION"),
                LibraryFiles.readSfoString(sfo, "APP_VER"), elf);
    }

    private void buildGameTools(LinearLayout areas, Game game) {
        if (hostedSetup(game) != null) {
            action(areas, "Patch build plan (preview)", false, () -> showPatchPlan(game.titleId()));
            gameToolsHeading(areas, R.string.game_tools_storage);
            action(areas, "Storage breakdown", false, () -> showUsage(game));
            action(areas, "Temporary files and caches", false, () -> librarySettings.showCleanup(game.titleId()));
            action(areas, "Shader cache", false, () ->
                runFileTask("Shader cache", () -> ShaderCache.describe(this, game.titleId()), summary ->
                        new AlertDialog.Builder(this).setTitle(game.name() + " · Shader cache")
                                .setMessage(summary).setNegativeButton("Keep", null)
                                .setPositiveButton("Clear cache", (dialog, which) ->
                                        runFileTask("Cannot clear cache", () -> ShaderCache.clear(this, game.titleId()),
                                                message -> Toast.makeText(this, message, Toast.LENGTH_SHORT).show()))
                                .show()));
        }
        if (installed(game)) {
            gameToolsHeading(areas, R.string.game_tools_shortcuts);
            action(areas, "Add to home screen", false, () -> pinGame(game));
            action(areas, "ES-DE · Daijisho · Beacon", false, () -> previewFrontendShortcut(game));
            action(areas, "Copy launcher intent", false, () -> {
                getSystemService(android.content.ClipboardManager.class).setPrimaryClip(
                        ClipData.newPlainText(game.name(), gameLink(game).toUri(Intent.URI_INTENT_SCHEME)));
                Toast.makeText(this, "Android launch intent copied", Toast.LENGTH_SHORT).show();
            });
        }
        gameToolsHeading(areas, R.string.game_tools_graphics);
        action(areas, "Export graphics settings", false, () -> graphicsFile(game, false));
        action(areas, "Import graphics settings", false, () -> graphicsFile(game, true));
        gameToolsHeading(areas, R.string.game_tools_support);
        action(areas, "Trophy progress", false, () -> runFileTask("Trophy progress",
                () -> TrophyProgress.summary(this, game.titleId()), report ->
                        new AlertDialog.Builder(this).setTitle(game.name() + " · Trophies")
                                .setMessage(report).setPositiveButton("Close", null).show()));
        action(areas, "Local compatibility and recommendations", false, () -> localCompatibility(game));
        action(areas, "Community compatibility", false, () -> new CommunityReports(this, game.titleId()));
        action(areas, getString(R.string.report_compatibility), false,
                () -> CompatibilityReport.open(this, game.titleId(), game.name(), game.version(),
                        hostedSetup(game) == null ? null : hostedBuildFor(game)));
    }

    private void previewFrontendShortcut(Game game) {
        final FrontendLaunch.Shortcut shortcut;
        try {
            shortcut = new FrontendLaunch.Shortcut(game.titleId());
        } catch (IllegalArgumentException invalid) {
            launchError("This game does not have a valid Vita title ID for a shortcut.");
            return;
        }
        String readiness = gameStorageUnavailable(game) ? "Reconnect this game's storage before opening it."
                : !installed(game) ? "This title has no installed build on this device."
                : "A local build is installed on this device.";
        String message = game.name() + " (" + shortcut.id() + ")\n" + game.region()
                + (game.version().isEmpty() ? "" : " · " + game.version()) + "\n\n" + readiness
                + "\n\nUses normal Play. Hosted games use the Vita Native profile active at launch. Current profile: " + profiles.active().name()
                + ". The file contains no profile name, save, or game data. Keep its title ID filename.";
        new AlertDialog.Builder(this).setTitle("Preview launcher shortcut").setMessage(message)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Copy or export", (dialog, which) -> showFrontendOptions(game, shortcut)).show();
    }

    private void showFrontendOptions(Game game, FrontendLaunch.Shortcut shortcut) {
        String component = getComponentName().flattenToString();
        String args = "-n " + component + " -a " + PLAY + " --es title_id ";
        String[] values = {shortcut.link(), component, args + shortcut.id(),
                "%ACTION%=" + PLAY + " %EXTRA_title_id%=%BASENAME%",
                args + "{tags.vita_game_id}",
                "am start -n " + component + " -a android.intent.action.VIEW -d {file_uri} --es vita_path {file_path}"};
        new AlertDialog.Builder(this).setTitle("Frontend shortcuts")
                .setItems(new String[]{"Copy VIEW link · " + shortcut.link(), "Copy activity component",
                        "Copy intent arguments", "ES-DE · copy command suffix", "Daijisho · copy player arguments",
                        "Beacon · copy custom launch", "Export ES-DE / Beacon marker (.psvita)",
                        "Export Daijisho template (.dpt)"}, (dialog, index) -> {
                    if (index < values.length) {
                        getSystemService(android.content.ClipboardManager.class)
                                .setPrimaryClip(ClipData.newPlainText(game.name(), values[index]));
                        Toast.makeText(this, "Copied launcher setting", Toast.LENGTH_SHORT).show();
                    } else {
                        boolean daijisho = index == 7;
                        frontendText = shortcut.contents(daijisho);
                        try {
                            startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                                    .addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream")
                                    .putExtra(Intent.EXTRA_TITLE, shortcut.fileName(daijisho)), EXPORT_FRONTEND);
                        } catch (ActivityNotFoundException unavailable) {
                            frontendText = null;
                            launchError("Android's file picker is unavailable.");
                        }
                    }
                })
                .setNegativeButton(android.R.string.cancel, null).show();
    }

    private Intent gameLink(Game game) {
        return new Intent(this, LibraryActivity.class).setAction(PLAY).putExtra(TITLE_ID, game.titleId());
    }

    private void localCompatibility(Game game) {
        String prefix = key(game, "compat." + game.version() + ".");
        String[] statusLabels = {"Unknown", "Does not boot", "Menus only", "In game", "Playable"};
        int rating = preferences.getInt(prefix + "rating", 0);
        boolean saved = preferences.contains(prefix + "render_scale");
        String note = switch (game.titleId()) {
            case "PCSE00240" -> "Muramasa · Monitor frame pacing during movement.";
            case "PCSD00005" -> "WipEout · Check timing at the original frame rate.";
            case "PCSF00024", "PCSA00011" -> "Gravity Rush · Start with original timing and calibrate motion controls.";
            default -> "Start with native resolution and original timing.";
        };
        new AlertDialog.Builder(this).setTitle(game.name() + " · " + game.version())
                .setMessage("My rating · " + statusLabels[rating] + "\n" + note + "\n\n"
                        + (saved ? "Restore the graphics settings saved for this version."
                        : "Suggested baseline · 1× resolution, recorded pipelines and frame generation off."))
                .setNeutralButton("Rate", (d,i) -> new AlertDialog.Builder(this).setTitle("My compatibility rating")
                        .setSingleChoiceItems(statusLabels,rating,(picker,index) -> {
                            preferences.edit().putInt(prefix+"rating",index).apply();
                            picker.dismiss();
                        }).show())
                .setNegativeButton("Save current", (d,i) -> GamePreferences.snapshot(preferences,game,prefix,false))
                .setPositiveButton(saved ? "Restore" : "Apply baseline", (d,i) -> {
                    if (saved) GamePreferences.snapshot(preferences,game,prefix,true);
                    else GamePreferences.preset(preferences,game,1);
                    refreshSettings(false);
                }).show();
    }

    private void pinGame(Game game) {
        var shortcuts = getSystemService(android.content.pm.ShortcutManager.class);
        if (shortcuts == null || !shortcuts.isRequestPinShortcutSupported()) {
            Toast.makeText(this, "This launcher does not support pinned shortcuts.", Toast.LENGTH_LONG).show();
            return;
        }
        var icon = android.graphics.drawable.Icon.createWithResource(this, getApplicationInfo().icon);
        for (var entry : libraryEntries) {
            if (!entry.game().titleId().equals(game.titleId()) || entry.artwork() == null) continue;
            Drawable artwork = entry.artwork();
            var bounds = new android.graphics.Rect(artwork.getBounds());
            int edge = Math.max(1, Math.min(256, shortcuts.getIconMaxWidth()));
            var image = android.graphics.Bitmap.createBitmap(edge, edge, android.graphics.Bitmap.Config.ARGB_8888);
            try {
                artwork.setBounds(0, 0, edge, edge);
                artwork.draw(new android.graphics.Canvas(image));
                icon = android.graphics.drawable.Icon.createWithBitmap(image);
            } finally {
                artwork.setBounds(bounds);
            }
            break;
        }
        var item = new android.content.pm.ShortcutInfo.Builder(this, "play-" + game.titleId())
                .setShortLabel(editionLabel(game)).setIcon(icon).setIntent(gameLink(game)).build();
        if (!shortcuts.requestPinShortcut(item, null))
            Toast.makeText(this, "Shortcut request unavailable.", Toast.LENGTH_SHORT).show();
    }

    private void graphicsFile(Game game, boolean importing) {
        Intent picker = new Intent(importing ? Intent.ACTION_OPEN_DOCUMENT : Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType(importing ? "*/*" : "application/json");
        if (!importing) picker.putExtra(Intent.EXTRA_TITLE, game.titleId() + "-graphics.json");
        graphicsTitle = game.titleId();
        graphicsProfile = profiles.active().id();
        try { startActivityForResult(picker, importing ? IMPORT_GRAPHICS : EXPORT_GRAPHICS); }
        catch (android.content.ActivityNotFoundException missing) {
            graphicsTitle = graphicsProfile = null;
            Toast.makeText(this, "Android file picker unavailable.", Toast.LENGTH_LONG).show();
        }
    }

    private void openGameSection(Section destination, boolean controller) {
        gameSettingsOverview = false;
        section = destination;
        settingsPage = 0;
        showPage(false);
        if (!controller || editingGame == null) return;
        String focus = switch (destination) {
            case SAVES -> "action.Back up saves";
            case DLC -> "action.Import DLC";
            case BUILD_FILES -> "action." + getString(R.string.build_files_export);
            case GAME_TOOLS -> hostedSetup(editingGame) != null ? "action.Storage breakdown"
                    : installed(editingGame) ? "action.Add to home screen" : "action.Export graphics settings";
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
            case GAME_TOOLS -> getString(R.string.game_menu_tools);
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
        row.setPadding(dp(14), dp(6), dp(14), dp(6));
        row.setMinHeight(dp(48));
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
            heading(page, "Manage saves", 22, TEXT).setAccessibilityHeading(true);
            heading(page, "Choose a game to back up, restore, or import its saves.", 14, SUBTLE);
            boolean any = false;
            for (LibraryFiles.Entry entry : libraryEntries) {
                Game title = entry.game();
                if (hostedSetup(title) == null || !installed(title)) continue;
                any = true;
                settingRow(page, title.name() + " (" + title.titleId() + ")", "Manage saves", () -> {
                    boolean controller = !getWindow().getDecorView().isInTouchMode();
                    editingGame = title;
                    gameSettingsFromLibrary = false;
                    gameSavesFromDirectory = true;
                    openGameSection(Section.SAVES, controller);
                }).setTag("save-directory." + title.titleId());
            }
            if (!any) heading(page, "No supported builds are ready to manage saves yet.", 14, SUBTLE);
            boolean standaloneHeading = false;
            for (LibraryFiles.Entry entry : libraryEntries) {
                Game title = entry.game();
                if (hostedSetup(title) != null || !installed(title)) continue;
                if (!standaloneHeading) {
                    standaloneHeading = true;
                    heading(page, "Standalone games", 18, TEXT);
                    heading(page, "These games manage their own save files.", 14, SUBTLE);
                }
                heading(page, title.name() + " (" + title.titleId() + ")", 16, TEXT);
                addSaveLocation(page, title);
            }
            return;
        }
        if (hostedSetup(game) == null) {
            heading(page, installed(game) ? "The standalone game manages its own save files."
                    : "Install a supported build to use saves.", 14, SUBTLE);
            addSaveLocation(page, game);
            return;
        }
        HostedSaves saves = hostedSaves(game);
        heading(page, "Quit the game before managing saves.", 14, SUBTLE);
        heading(page, "Back up", 18, TEXT);
        var autoPrefs = getSharedPreferences("automatic-backups", MODE_PRIVATE);
        boolean auto = autoPrefs.getBoolean(game.titleId(), false);
        settingRow(page, "Automatic backups", auto ? "On: make a local copy after returning to the library" : "Off", () -> {
            autoPrefs.edit().putBoolean(game.titleId(), !auto).apply();
            refreshSettings(false);
        });
        var autoStatus = heading(page, getString(R.string.save_auto_checking), 14, SUBTLE);
        autoStatus.setTag("save.auto.status");
        showAutomaticBackupStatus(autoStatus, saves);
        settingRow(page, getString(R.string.back_up_saves), "Keep a local copy and optionally export a ZIP",
                () -> runSaveTask(() -> {
                    String name = saves.backup();
                    new VitaNativeStorage(this).syncSaveBackup(game.titleId(), saves, name);
                    return name;
                }, name -> {
                    new AlertDialog.Builder(this).setTitle("Backup created")
                            .setMessage("Export a ZIP to transfer this save. Vita Native reads the copy back before marking it verified.")
                            .setNegativeButton(getString(R.string.done), null)
                            .setPositiveButton("Export ZIP", (dialog, which) -> openSavePicker(game, name))
                            .show();
                }));
        settingRow(page, "Export an existing backup", "Choose a local ZIP to copy and verify before transferring saves.",
                () -> runSaveTask(saves::backups, names -> chooseExportBackup(game, names)));
        settingRow(page, "Review older automatic backups",
                "Remove eligible local restore points after reviewing them.",
                () -> reviewAutomaticSaveBackups(game, saves));
        heading(page, "Restore", 18, TEXT);
        settingRow(page, getString(R.string.restore_saves), "Replace the current save with a local backup",
                () -> runSaveTask(saves::backups, names -> chooseSaveBackup(game, saves, names)));
        heading(page, "Import", 18, TEXT);
        settingRow(page, getString(R.string.import_saves), "Replace the current save with a compatible ZIP",
                () -> openSavePicker(game, null));
        LibraryFiles files = new LibraryFiles(this);
        LibraryFiles.Vita3kSource vita3k = files.vita3kSource();
        if (vita3k != null && vita3k.users() != null) {
            settingRow(page, "Import " + vita3k.app() + " save", "Replace the current save with one from the linked folder",
                    () -> chooseVita3kSave(game, files, vita3k.app()));
        }
        heading(page, "Storage details", 18, TEXT);
        addSaveLocation(page, game);
        heading(page, "Delete save data", 18, TEXT);
        settingRow(page, getString(R.string.delete_save_data), "Back up and remove the current save",
                () -> confirmSaveChange("Delete save data?", game, "Delete", () -> runSaveTask(() -> {
                    saves.delete();
                    return "Save data deleted. A backup is available under Restore saves.";
                }, this::saveResult)));
    }

    private void showAutomaticBackupStatus(TextView row, HostedSaves saves) {
        SAVE_WORKER.execute(() -> {
            HostedSaves.AutomaticBackupStatus result;
            try { result = saves.automaticBackupStatus(); }
            catch (IOException | RuntimeException unavailable) { result = null; }
            var status = result;
            runOnUiThread(() -> {
                if (!row.isAttachedToWindow() || isFinishing() || isDestroyed()) return;
                if (status == null) {
                    row.setText(R.string.save_auto_unavailable);
                    return;
                }
                String latest = status.latest() == null ? getString(R.string.save_auto_no_marked)
                        : getString(R.string.save_auto_latest, java.text.DateFormat.getDateTimeInstance()
                                .format(java.util.Date.from(status.latest())));
                row.setText(getString(R.string.save_auto_local_detail, latest,
                        getString(status.pending() ? R.string.save_auto_pending : R.string.save_auto_not_pending)));
            });
        });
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
        settingRow(page, "Import DLC", "Choose ZIP or folder · matching linked licenses are used automatically", () ->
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
                    var pending = sources.stream().filter(item -> !names.contains(item.name()))
                            .collect(java.util.stream.Collectors.toList());
                    if (!pending.isEmpty()) settingRow(available, "Import all missing DLC", pending.size() + " linked add-ons",
                            () -> runFileTask("DLC import failed", () -> addons.addMissing(pending), this::dlcResult));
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

    private void addSaveLocation(LinearLayout page, Game game) {
        String path = saveLocation(game);
        if (path == null) return;
        settingRow(page, "Copy save path", hostedSetup(game) != null
                ? "Vita Native private storage" : "Standalone app storage", () -> {
            getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Save location", path));
        }).setContentDescription("Copy save path for " + game.name());
    }

    private void reviewAutomaticSaveBackups(Game game, HostedSaves saves) {
        runSaveTask(saves::reviewAutomaticBackups, items -> {
            String policy = "The newest " + AutoSaveRetention.KEEP + " marked automatic backups and those less than "
                    + AutoSaveRetention.MIN_DAYS + " days old are kept. Current saves, manual backups, safety copies, "
                    + "older unmarked backups, and external copies are not removed.";
            var preview = new AlertDialog.Builder(this).setTitle("Older automatic backups")
                    .setNegativeButton(getString(R.string.cancel), null);
            if (items.isEmpty()) {
                preview.setMessage("No automatic backups are eligible for this game.\n\n" + policy).show();
                return;
            }
            var detail = new StringBuilder(game.name()).append("\n\n");
            for (var item : items) {
                String date = java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(item.createdMillis()));
                detail.append(date).append("  (")
                        .append(android.text.format.Formatter.formatFileSize(this, item.bytes())).append(")\n");
            }
            detail.append("\n").append(policy)
                    .append("\n\nDeleting these local copies removes them from Restore saves on this device.");
            preview.setMessage(detail).setPositiveButton("Delete listed copies", (dialog, which) ->
                    new AlertDialog.Builder(this).setTitle("Delete these " + items.size() + " local copies?")
                            .setMessage("You will no longer be able to restore from these local copies. "
                                    + "Any external copies stay where they are.")
                            .setNegativeButton(getString(R.string.cancel), null)
                            .setPositiveButton("Delete copies", (confirmation, action) -> runSaveTask(
                                    () -> saves.removeReviewedAutomaticBackups(items, java.time.Instant.now()),
                                    result -> {
                                        String message = "Removed " + result.removed() + " local automatic backups ("
                                                + android.text.format.Formatter.formatFileSize(this, result.bytes())
                                                + ").";
                                        if (result.skipped() > 0) {
                                            message += " Skipped " + result.skipped()
                                                    + " copies that changed or are no longer eligible.";
                                        }
                                        saveResult(message);
                                    })).show()).show();
        });
    }

    private void chooseSaveBackup(Game game, HostedSaves saves, List<String> names) {
        AlertDialog.Builder picker = new AlertDialog.Builder(this).setTitle(getString(R.string.restore_saves))
                .setNegativeButton(getString(R.string.cancel), null);
        if (names.isEmpty()) picker.setMessage("No local backups yet. Use Import saves to restore a ZIP.");
        else picker.setItems(backupLabels(names), (dialog, which) -> runSaveTask(
                () -> saves.previewRestore(names.get(which)), preview -> confirmSaveRestore(game, saves, preview)));
        picker.show();
    }

    private void chooseExportBackup(Game game, List<String> names) {
        var picker = new AlertDialog.Builder(this).setTitle("Export a local backup")
                .setNegativeButton(getString(R.string.cancel), null);
        if (names.isEmpty()) picker.setMessage("No local backups yet. Back up this game's saves first.");
        else picker.setItems(backupLabels(names), (dialog, which) -> openSavePicker(game, names.get(which)));
        picker.show();
    }

    private static String[] backupLabels(List<String> names) {
        return names.stream().map(name -> {
            String[] parts = name.split("_", 5);
            return parts.length == 5 ? parts[0] + "  " + parts[1].replace('-', ':')
                    + "   ·   " + parts[3].replace('-', ' ') : name;
        }).toArray(String[]::new);
    }

    private void confirmSaveRestore(Game game, HostedSaves saves, HostedSaves.RestorePreview preview) {
        String summary = getString(R.string.save_restore_summary, preview.added(), preview.replaced(),
                preview.removed(), preview.unchanged());
        new AlertDialog.Builder(this).setTitle(R.string.save_restore_preview_title)
                .setMessage(getString(R.string.save_restore_preview_body, game.name(), summary))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save_restore_apply, (dialog, which) -> runSaveTask(() -> {
                    saves.restoreReviewed(preview);
                    VitaNativeStorage.syncSaves(this, game.titleId(), 0);
                    return getString(R.string.save_restore_complete);
                }, this::saveResult)).show();
    }

    private void confirmSaveChange(String title, Game game, String action, Runnable change) {
        String effect = "Delete".equals(action) ? "This removes the current save." : "This replaces the current save.";
        new AlertDialog.Builder(this).setTitle(title)
                .setMessage(game.name() + "\n\n" + effect + " Vita Native backs up any current save first.")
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
                saves.exportBackup(backup, new VerifiedSaveExport.Destination() {
                    @Override public OutputStream openForWrite() throws IOException {
                        return getContentResolver().openOutputStream(file, "wt");
                    }
                    @Override public java.io.InputStream reopenForRead() throws IOException {
                        return getContentResolver().openInputStream(file);
                    }
                });
                return "Backup ZIP exported and verified against the local copy.";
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
        if (build.hasData() && HostedBuild.experimentalEnabled(this) && AndroidBuildService.supportsGameLicense(this)) {
            var patch = localUpdates.get(build.titleId);
            if (patch != null) action(parent, "Review local update · " + patch.version(), false,
                    () -> startActivity(build.intent().putExtra("local_update", patch.uri())));
            action(parent, "Install game update", false, () -> startActivity(build.intent().putExtra("choose_update", true)));
        }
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
        if (section == Section.GAME_TOOLS && game != null) {
            buildGameTools(page, game);
            return;
        }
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
            case CONSOLE -> new String[]{"Game", "Audio"};
            case GRAPHICS -> new String[]{"Image", "Performance", "Driver", "Advanced"};
            case CONTROLS -> new String[]{"Navigation", "Game controls", "Touch", "Sticks", "Motion", "Button mapping", "Keyboard", "Mouse"};
            case SCREENS -> new String[]{"Displays", "Picture"};
            case USERS -> new String[]{"Profiles", "Vita3K"};
            case APP -> new String[]{"Startup"};
            case HELP -> new String[]{"Guides", "Support", "Language"};
            case DEVELOPER -> new String[]{"Diagnostics", "Runtime"};
            case ABOUT -> new String[]{"Overview", "Credits", "Roadmap", getString(R.string.updates)};
            default -> throw new IllegalStateException();
        };
        String[] groups = java.util.Arrays.copyOf(sections, sections.length + 1);
        groups[sections.length] = "Reset";
        if (settingsPage < 0 || settingsPage >= groups.length
                || !showSettingsTab(game, groups[settingsPage])) {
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
            Button tab = button(groups[i], i == settingsPage);
            tab.setTag("settings-page-" + i);
            tab.setSelected(i == settingsPage);
            tab.setOnClickListener(view -> {
                boolean focus = !view.isInTouchMode();
                settingsPage = index;
                showPage(false);
                View selected = getWindow().getDecorView().findViewWithTag("settings-page-" + index);
                if (focus && selected != null) selected.requestFocusFromTouch();
            });
            LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(-2, dp(44));
            slot.rightMargin = dp(5);
            tabs.addView(tab, slot);
            if (i == settingsPage) tab.post(() -> groupRail.smoothScrollTo(tab.getLeft(), 0));
        }
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(12), dp(12), dp(12), dp(12));
        panel.setBackground(shape(SURFACE, false));
        LinearLayout.LayoutParams position = new LinearLayout.LayoutParams(-1, -2);
        position.topMargin = dp(12);
        page.addView(panel, position);
        if (settingsPage == sections.length) buildResetSettings(panel, game);
        else {
            if (section == Section.CONTROLS && "Touch".equals(groups[settingsPage]))
                buildTouchSettings(panel, game);
            else {
                buildGroupedSettings(panel, game, groups[settingsPage]);
                buildRuntimeOptions(panel, game, groups[settingsPage]);
            }
        }
    }

    private boolean showSettingsTab(Game game, String group) {
        if (game == null) return true;
        return switch (group) {
            case "Navigation" -> false;
            case "Advanced" -> (section == Section.GRAPHICS && hostedSetup(game) != null)
                    || !runtimeOptions(game, group).isEmpty();
            default -> true;
        };
    }

    private List<org.json.JSONObject> runtimeOptions(Game game, String group) {
        var options = runtimeSettings.group(section.name(), group);
        if (section == Section.CONSOLE && "Game".equals(group)) {
            // Profile defaults are only for settings shared by compatible games.
            // A game-specific option needs both a receiver and the matching title capability.
            Intent launch = game == null ? null : buildIntent(game);
            boolean compatible = game == null || acceptsGameSettings(launch);
            if (!compatible) return java.util.List.of();
            return options.stream().filter(option -> {
                String name = option.optString("key");
                String required = option.optString("requires");
                if ("frame_rate".equals(name)) return game != null && hostedSetup(game) != null && installed(game);
                if ("online".equals(name)) return game != null && supportsOnlinePlay(game);
                return required.isEmpty() || game != null && supportsGameOption(game, launch, required);
            }).collect(java.util.stream.Collectors.toList());
        }
        if (section == Section.GRAPHICS && "Advanced".equals(group)) {
            Intent launch = game == null ? null : buildIntent(game);
            if (game != null && !acceptsGameSettings(launch)) return java.util.List.of();
            boolean ambient = game != null && supportsAmbientOcclusion(game, launch);
            String strengthMode = ambient ? RuntimeSettings.effective(preferences, game, "ssao") : "";
            return options.stream().filter(option -> switch (option.optString("key")) {
                case "ssao" -> ambient;
                case "ssao_strength" -> GraphicsImageOptions.showAmbientStrength(ambient, strengthMode);
                default -> true;
            }).collect(java.util.stream.Collectors.toList());
        }
        if (section == Section.SCREENS && "Picture".equals(group)) return options;
        return options.stream()
                .filter(option -> game == null || option.optString("requires").isEmpty()
                        || supportsRuntimeOption(game, option.optString("requires")))
                .collect(java.util.stream.Collectors.toList());
    }

    private boolean acceptsGameSettings(Intent launch) {
        return acceptsGameSettingsMetadata(runtimeMetadata(launch));
    }

    private static boolean acceptsGameSettingsMetadata(Bundle meta) {
        if (meta == null || !meta.getBoolean(NATIVE_GRAPHICS)) return false;
        return meta.getBoolean("dev.vitanative.settings.v3") || hasRuntimeCapability(meta, "settings");
    }

    private boolean supportsGameOption(Game game, Intent launch, String option) {
        Bundle meta = runtimeMetadata(launch);
        if (!hasRuntimeCapability(meta, option)) return false;
        if (!launch.hasExtra("experimental_title")) return true;
        // The shared hosted activity's metadata is for the bundled game. An experimental
        // build must also declare the option in its own launch profile.
        try (var input = java.nio.file.Files.newInputStream(hostedBuildFor(game).modules.resolve("launch.txt"))) {
            byte[] bytes = StreamReads.read(input, 32769);
            if (bytes.length > 32768) return false;
            for (String line : new String(bytes, java.nio.charset.StandardCharsets.UTF_8).split("\\R")) {
                String prefix = "env RECOMP_GAME_OPTIONS=";
                if (line.startsWith(prefix))
                    return java.util.Arrays.asList(line.substring(prefix.length()).split(",")).contains(option);
            }
        } catch (java.io.IOException | SecurityException unavailable) { return false; }
        return false;
    }

    private boolean supportsOnlinePlay(Game game) {
        Intent launch = hostedSetup(game);
        if (launch == null || !installed(game) || !hasRuntimeCapability(runtimeMetadata(launch), "online")) return false;
        boolean experimental = launch.hasExtra("experimental_title");
        try (var input = experimental
                ? java.nio.file.Files.newInputStream(hostedBuildFor(game).modules.resolve("launch.txt"))
                : getAssets().open("nativ/launch.txt")) {
            byte[] bytes = StreamReads.read(input, 32769);
            return bytes.length <= 32768 && OnlineLaunch.available(
                    new String(bytes, java.nio.charset.StandardCharsets.UTF_8), experimental);
        } catch (java.io.IOException | SecurityException unavailable) {
            return false;
        }
    }

    private void buildRuntimeOptions(LinearLayout page, Game game, String group) {
        List<org.json.JSONObject> options = runtimeOptions(game, group);
        if (options.isEmpty()) return;
        if (section == Section.HELP && "Language".equals(group)) {
            buildLanguageSettings(page, game, options);
            return;
        }
        if (section == Section.SCREENS && "Picture".equals(group)) {
            buildPictureSettings(page, game, options);
            return;
        }
        if (section == Section.CONTROLS && ("Keyboard".equals(group) || "Mouse".equals(group))) {
            heading(page, "Applies on next launch", 15, SUBTLE);
            if ("Keyboard".equals(group)) buildKeyboardSettings(page, game, options);
            else buildMouseSettings(page, game, options);
            return;
        }
        if (section == Section.CONTROLS && "Motion".equals(group)) {
            buildMotionSettings(page, game, options);
            return;
        }
        if (section == Section.CONTROLS && "Button mapping".equals(group)) {
            buildButtonMapping(page, game, options);
            return;
        }
        if (section == Section.CONTROLS && "Sticks".equals(group)) {
            heading(page, "Applies on next launch", 15, SUBTLE);
            heading(page, "If a stick moves in-game while you are not touching it, raise its dead zone a little.", 14, SUBTLE);
            settingRow(page, "Set both dead zones", "Apply to the left and right sticks", () ->
                    new AlertDialog.Builder(this).setTitle("Stick dead zones")
                            .setItems(new String[]{"0%", "5%", "10%", "15%", "20%", "25%", "30%"}, (d, i) -> {
                                String value = Float.toString(i / 20f);
                                preferences.edit().putString(key(game, "runtime.stick_l_dead"), value)
                                        .putString(key(game, "runtime.stick_r_dead"), value).apply();
                                refreshSettings(false);
                            }).show());
            for (String side : new String[]{"l", "r"}) {
                heading(page, side.equals("l") ? "Left stick" : "Right stick", 18, TEXT);
                for (var option : options)
                    if (option.optString("key").startsWith("stick_" + side + "_"))
                        runtimeOptionRow(page, game, option);
            }
            return;
        }
        if (section != Section.GRAPHICS) heading(page, "Applies on next launch", 15, SUBTLE);
        if (section == Section.CONTROLS && "Game controls".equals(group)) {
            heading(page, "Automatic follows your most recent input. Changing the default Vita L/R buttons keeps your custom bindings.", 14, SUBTLE);
        }
        for (org.json.JSONObject definition : options) {
            org.json.JSONObject option = definition.optString("key").equals("frame_rate")
                    ? RuntimeSettings.frameRates(definition, supportedFrameRates(game)::contains)
                    : definition;
            if ("frame_rate".equals(option.optString("key")) && option.optJSONArray("values").length() == 1) {
                heading(page, "Frame rate: this build uses the game's original timing.", 15, SUBTLE);
                continue;
            }
            boolean audio = section == Section.CONSOLE && "Audio".equals(group);
            String optionKey = option.optString("key");
            if (audio && "audio_sync_trim_ms".equals(optionKey)) heading(page, "Troubleshooting", 18, TEXT);
            if (section == Section.GRAPHICS && "Advanced".equals(group) && "perf_log".equals(optionKey))
                heading(page, "Diagnostics", 19, TEXT);
            runtimeOptionRow(page, game, option);
            if ("online".equals(optionKey))
                heading(page, "Allows supported online features on next launch. It does not restore the original game servers.", 15, SUBTLE);
            if ("full_res_world".equals(optionKey))
                heading(page, "Only affects games configured for higher-resolution effects. It can cost performance.", 15, SUBTLE);
            if (audio && "audio_buffers".equals(optionKey))
                heading(page, "Try more buffering for crackling or dropouts. It can add delay.", 15, SUBTLE);
        }
    }

    private void runtimeOptionRow(LinearLayout page, Game game, org.json.JSONObject option) {
        String label = option.optString("label");
        var readout = RuntimeSettings.readout(preferences, game, option);
        String current = settingReadout(readout.value(), readout.source());
        String tag = "runtime." + option.optString("key");
        settingRow(page, label, current, () -> {
            boolean controller = !getWindow().getDecorView().isInTouchMode();
            runtimeSettings.edit(this, preferences, game, option, () -> {
                showPage(false);
                View target = getWindow().getDecorView().findViewWithTag(tag);
                if (controller && target != null) target.requestFocusFromTouch();
            });
        }).setTag(tag);
    }

    private void buildLanguageSettings(LinearLayout page, Game game, List<org.json.JSONObject> options) {
        heading(page, "App interface", 18, TEXT).setAccessibilityHeading(true);
        if (Build.VERSION.SDK_INT >= 33) {
            Intent appLanguage = new Intent(Settings.ACTION_APP_LOCALE_SETTINGS,
                    Uri.parse("package:" + getPackageName()));
            if (appLanguage.resolveActivity(getPackageManager()) != null) {
                settingRow(page, "App interface language", "Open Android's language settings for Vita Native",
                        () -> openSystem(appLanguage));
            } else heading(page, "Android's per-app language screen is unavailable on this device.", 14, SUBTLE);
        } else heading(page, "On this Android version, the app follows Android's language.", 14, SUBTLE);
        heading(page, "Some launcher text may still appear in English.", 14, SUBTLE);

        heading(page, "In-game menu", 18, TEXT).setAccessibilityHeading(true);
        for (var option : options) runtimeOptionRow(page, game, option);
        heading(page, "Applies to Quick Settings when you next launch a game. This does not change the game's own language.", 14, SUBTLE);

        heading(page, "Game language", 18, TEXT).setAccessibilityHeading(true);
        heading(page, "For game text or audio, go to Console > Game > Game language. Available languages depend on the game and version.", 14, SUBTLE);
    }

    private static String keyboardBindingGroup(String key) {
        if (key.startsWith("bind_move_")) return "Movement";
        if (key.startsWith("bind_look_")) return "Camera";
        return switch (key) {
            case "bind_up", "bind_down", "bind_left", "bind_right" -> "D-pad";
            default -> "Vita buttons";
        };
    }

    private void buildKeyboardSettings(LinearLayout page, Game game, List<org.json.JSONObject> options) {
        for (String group : new String[]{"Movement", "Camera", "D-pad", "Vita buttons"}) {
            heading(page, group, 18, TEXT);
            for (var option : options)
                if (group.equals(keyboardBindingGroup(option.optString("key")))) runtimeOptionRow(page, game, option);
        }
    }

    private void buildMouseSettings(LinearLayout page, Game game, List<org.json.JSONObject> options) {
        boolean showTuning = SettingsValues.mouseLookTuningVisible(
                RuntimeSettings.effective(preferences, game, "mouse_look"));
        for (var option : options) {
            String key = option.optString("key");
            if (!"mouse_look".equals(key) && !showTuning) continue;
            runtimeOptionRow(page, game, option);
            if ("raw_look".equals(key))
                heading(page, "Games without direct aim use right-stick input instead.", 14, SUBTLE);
        }
    }

    private static String bindingGroup(String key) {
        return switch (key) {
            case "pad_bind_cross", "pad_bind_circle", "pad_bind_square", "pad_bind_triangle" -> "Face buttons";
            case "pad_bind_up", "pad_bind_down", "pad_bind_left", "pad_bind_right" -> "D-pad";
            case "pad_bind_l", "pad_bind_r", "pad_bind_l2", "pad_bind_r2" -> "Shoulders and touch cursors";
            default -> "Stick clicks and system buttons";
        };
    }

    private void buildButtonMapping(LinearLayout page, Game game, List<org.json.JSONObject> options) {
        settingRow(page, "Map by pressing a button", game == null ? "Profile defaults" : game.name(),
                () -> runtimeSettings.capture(this, preferences, game, () -> refreshSettings(false)));
        settingRow(page, "Review controller mappings", "See shared buttons and the controller capabilities Android currently reports.",
                () -> new AlertDialog.Builder(this).setTitle("Controller mapping review")
                        .setMessage(runtimeSettings.mappingReview(preferences, game))
                        .setPositiveButton(R.string.done, null).show());
        heading(page, "Bindings apply on next launch.", 15, SUBTLE);
        heading(page, "Presets", 18, TEXT);
        heading(page, "Save a layout in this profile to reuse it across games.", 14, SUBTLE);
        for (int slot = 1; slot <= 3; slot++) {
            final int preset = slot;
            boolean used = preferences.getBoolean("mapping." + preset + ".used", false);
            settingRow(page, "Preset " + preset, used ? "Saved layout" : "Empty",
                    () -> openControllerPreset(game, preset, used));
        }

        heading(page, "Manual bindings", 20, TEXT);
        for (String group : new String[]{"Face buttons", "D-pad", "Shoulders and touch cursors",
                "Stick clicks and system buttons"}) {
            heading(page, group, 18, TEXT);
            if ("Shoulders and touch cursors".equals(group)) {
                heading(page, "Use the buttons shown beside Front touch cursor and Rear touch cursor. "
                        + "Tap a binding to pick a different button.", 14, SUBTLE);
            }
            for (var option : options)
                if (group.equals(bindingGroup(option.optString("key")))) runtimeOptionRow(page, game, option);
        }
    }

    private void openControllerPreset(Game game, int preset, boolean used) {
        String label = "Preset " + preset;
        String scope = game == null ? "this profile's default button bindings" : "the button bindings for " + game.name();
        var picker = new AlertDialog.Builder(this).setTitle(label)
                .setNegativeButton(android.R.string.cancel, null);
        if (!used) {
            picker.setMessage("Save the current button bindings to this empty preset?")
                    .setPositiveButton("Save", (d, n) -> saveControllerPreset(game, preset, true));
        } else {
            picker.setMessage("Apply this saved layout, or overwrite it with your current bindings.")
                    .setNeutralButton("Overwrite", (d, n) -> new AlertDialog.Builder(this)
                            .setTitle("Overwrite " + label + "?")
                            .setMessage("This replaces the saved preset with the current bindings. It does not change active bindings.")
                            .setNegativeButton(android.R.string.cancel, null)
                            .setPositiveButton("Overwrite", (confirm, button) -> saveControllerPreset(game, preset, true))
                            .show())
                    .setPositiveButton("Apply", (d, n) -> new AlertDialog.Builder(this)
                            .setTitle("Apply " + label + "?")
                            .setMessage("This replaces " + scope + ". The saved preset stays unchanged.")
                            .setNegativeButton(android.R.string.cancel, null)
                            .setPositiveButton("Apply", (confirm, button) -> saveControllerPreset(game, preset, false))
                            .show());
        }
        picker.show();
    }

    private void saveControllerPreset(Game game, int preset, boolean save) {
        runtimeSettings.controllerSlot(preferences, game, preset, save);
        refreshSettings(false);
    }

    private void buildMotionSettings(LinearLayout page, Game game, List<org.json.JSONObject> options) {
        heading(page, "Applies on next launch", 15, SUBTLE);
        heading(page, "Controller motion", 18, TEXT);
        boolean gyroOn = SettingsValues.gyroTuningVisible(RuntimeSettings.effective(preferences, game, "gyro"));
        for (var option : options) {
            switch (option.optString("key")) {
                case "gyro" -> runtimeOptionRow(page, game, option);
                case "gyro_pose", "gyro_sens" -> {
                    if (gyroOn) runtimeOptionRow(page, game, option);
                }
            }
        }
        if (gyroOn) {
            settingChoice(page, "Calibrate gyro at launch", "gyro_calibrate", GRAPHICS_TOGGLE, game);
            heading(page, "If calibration is on, hold the controller still when motion input starts. Hold it still again after reconnecting.", 14, SUBTLE);
        }
        heading(page, "Vita camera", 18, TEXT);
        for (var option : options)
            if ("camera".equals(option.optString("key"))) runtimeOptionRow(page, game, option);
        heading(page, "Both sources are simulated. This app does not use the Android camera.", 14, SUBTLE);
    }

    private void buildTouchSettings(LinearLayout page, Game game) {
        var options = runtimeOptions(game, "Touch");
        heading(page, "Applies on next launch", 15, SUBTLE);
        heading(page, "On-screen buttons", 18, TEXT);
        settingChoice(page, "Show on-screen buttons", "touch_controls",
                new String[]{"Default", "Automatic", "Always show", "Hide"}, game);
        if (SettingsValues.touchButtonSizeVisible(effectiveChoice(game, "touch_controls"))) {
            for (var option : options)
                if ("osb_size".equals(option.optString("key"))) runtimeOptionRow(page, game, option);
        }

        heading(page, "Controller touch cursor", 18, TEXT);
        heading(page, "Base speed applies to both Vita touch panels. The rear multiplier adjusts only the rear panel.", 14, SUBTLE);
        for (var option : options)
            if ("touch_cursor_speed".equals(option.optString("key"))) runtimeOptionRow(page, game, option);
        settingChoice(page, "Rear speed multiplier", "rear_speed",
                new String[]{"Default", "1×", "0.5×", "1.5×", "2×"}, game);
        settingChoice(page, "Rear cursor axes", "rear_axis",
                new String[]{"Default", "Standard", "Invert X", "Invert Y", "Invert both"}, game);
        heading(page, "Swipe in from the left edge, press Back, or press the controller Guide button to open the game sidebar.", 15, SUBTLE);
    }

    private void buildPictureSettings(LinearLayout page, Game game, List<org.json.JSONObject> options) {
        heading(page, "Applies on next launch", 15, SUBTLE);
        Intent launch = game == null ? null : buildIntent(game);
        Intent hosted = game == null ? null : hostedSetup(game);
        GraphicsImageOptions capabilities = hostedImageOptions(game, hosted);
        boolean customSupported = capabilities.aspect();
        boolean compatible = customSupported || (hosted == null && acceptsGameSettings(launch)
                && hasRuntimeCapability(runtimeMetadata(launch), "aspect"));
        int ratioW = customSupported ? effectiveChoice(game, "ratio_w") : 0;
        int ratioH = customSupported ? effectiveChoice(game, "ratio_h") : 0;
        boolean custom = GraphicsImageOptions.customAspectActive(ratioW, ratioH);
        String preset = RuntimeSettings.effective(preferences, game, "aspect_ratio");
        double displayRatio = 0;
        if (compatible && !custom && "window".equals(preset)) {
            Display output = gameLaunchDisplay(game, launch);
            if (output != null) {
                Display.Mode mode = output.getMode();
                int w = mode.getPhysicalWidth(), h = mode.getPhysicalHeight();
                if (h > 0 && w > 0) displayRatio = (double) Math.max(w, h) / Math.min(w, h);
            }
        }
        boolean showHud = GraphicsImageOptions.showWidescreenHud(compatible, ratioW, ratioH, preset, displayRatio);
        for (var option : options) {
            switch (option.optString("key")) {
                case "aspect" -> {
                    runtimeOptionRow(page, game, option);
                    heading(page, "Fit keeps proportions and may leave bars. Fill crops to cover the screen. Stretch covers the screen but can distort the image.", 14, SUBTLE);
                }
                case "aspect_ratio" -> {
                    if (game != null && !compatible) break;
                    if (custom) {
                        heading(page, "Using custom aspect ratio " + ratioW + ":" + ratioH
                                + ". Set it to Automatic in Graphics > Image to use the widescreen preset.", 14, SUBTLE);
                    } else {
                        runtimeOptionRow(page, game, option);
                        heading(page, game == null
                                ? "For compatible games. A game's custom aspect ratio in Graphics > Image overrides this preset."
                                : "A custom aspect ratio in Graphics > Image overrides this preset.", 14, SUBTLE);
                    }
                }
                case "hud_layout" -> {
                    if (showHud) runtimeOptionRow(page, game, option);
                }
            }
        }
        if (game == null)
            heading(page, "HUD layout is available in game settings when a compatible game is set to a wider view.", 14, SUBTLE);
    }

    private java.util.Set<String> supportedFrameRates(Game game) {
        Display output = gameLaunchDisplay(game, buildIntent(game));
        return GameFrameRates.supported(this, hostedSetup(game) == null ? null : hostedBuildFor(game), output);
    }

    private Display gameLaunchDisplay(Game game, Intent launch) {
        Display output = getDisplay();
        if (effectiveChoice(game, "game_display") == 1) {
            ActivityManager manager = getSystemService(ActivityManager.class);
            for (Display display : secondaryDisplays()) {
                if (launch != null && manager.isActivityStartAllowedOnDisplay(this, display.getDisplayId(), launch)) {
                    output = display;
                    break;
                }
            }
        }
        return output;
    }

    private List<String> sectionPreferenceKeys() {
        java.util.ArrayList<String> keys = new java.util.ArrayList<>(runtimeSettings.keys(section.name()));
        String[] additional = switch (section) {
            case LIBRARY -> new String[]{MY_GAMES_ONLY};
            case CONSOLE -> new String[]{"launch"};
            case GRAPHICS -> new String[]{"render_scale", "post_aa", "sharpen", "fps_overlay", "driver_uri",
                    "exact_half", "trial60", "lsfg", "shader_build", "shader_warmup", "pipelines", "adaptive_fg",
                    "guest_lto", "guest_profile", "cpu_hint", "dynamic_scale", "zero_scale", "fg_quality", "fg_multiplier", "fg_cuts", "fg_flow",
                    "hud_position", "hud_size", "hud_opacity", "hud_mask", "ratio_w", "ratio_h",
                    "output_w", "output_h", "fsr_input", "fsr_sharp", "protect_text", "power_guard",
                    "preferred_driver", "preferred_revision", "preferred_device", "avoid_revision"};
            case CONTROLS -> new String[]{SHOULDER_NAV, "touch_controls","rear_speed","rear_axis","gyro_calibrate"};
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
        var target = game == null ? SettingsResetPlan.Scope.PROFILE : SettingsResetPlan.Scope.GAME;
        var sectionNames = sectionPreferenceKeys();
        Button resetSection = action(page, "Reset " + section.label + " settings", false,
                () -> confirmSettingsReset(game, target, false, sectionNames));
        resetSection.setEnabled(!sectionNames.isEmpty());
        if (sectionNames.isEmpty()) heading(page, "This section has no saved preferences to reset.", 15, SUBTLE);
        action(page, getString(game == null ? R.string.reset_profile_defaults : R.string.reset_game_overrides),
                false, () -> confirmSettingsReset(game, target, true, sectionNames));
        if (game == null) {
            action(page, getString(R.string.reset_all_game_overrides), false,
                    () -> confirmSettingsReset(null, SettingsResetPlan.Scope.ALL_GAMES, true, sectionNames));
        }
    }

    private void confirmSettingsReset(Game game, SettingsResetPlan.Scope target, boolean all, List<String> names) {
        String profile = profiles.active().id();
        var prefs = preferences;
        String scope = game == null ? profiles.active().name() : game.name();
        String titleId = game == null ? null : game.titleId();
        String selection = all ? scope : scope + " / " + sectionLabel(section);
        var plan = SettingsResetPlan.capture(prefs.getAll(), target, titleId, all, names);
        if (plan.values().isEmpty()) {
            new AlertDialog.Builder(this).setTitle(R.string.reset_settings_preview)
                    .setMessage(R.string.reset_settings_empty)
                    .setPositiveButton(R.string.done, null).show();
            return;
        }
        String effect = getString(switch (target) {
            case PROFILE -> R.string.reset_effect_profile;
            case GAME -> R.string.reset_effect_game;
            case ALL_GAMES -> R.string.reset_effect_all_games;
        });
        var labels = plan.labels();
        int visible = Math.min(8, labels.size());
        String summary = String.join("\n", labels.subList(0, visible));
        if (visible < labels.size()) summary += "\n" + getString(R.string.reset_more_names, labels.size() - visible);
        new AlertDialog.Builder(this).setTitle(R.string.reset_settings_preview)
                .setMessage(getString(R.string.reset_settings_summary, selection, plan.values().size(), effect, summary))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.reset_settings_apply, (dialog, which) -> {
                    if (!profile.equals(profiles.active().id()) || preferences != prefs
                            || !plan.equals(SettingsResetPlan.capture(prefs.getAll(), target, titleId, all, names))) {
                        Toast.makeText(this, R.string.reset_settings_stale, Toast.LENGTH_LONG).show();
                        return;
                    }
                    var changes = prefs.edit();
                    for (String name : plan.values().keySet()) changes.remove(name);
                    changes.apply();
                    showPage(false);
                    new AlertDialog.Builder(this).setTitle(R.string.reset_settings_done)
                            .setMessage(R.string.reset_settings_undo_hint)
                            .setNegativeButton(R.string.done, null)
                            .setPositiveButton(R.string.reset_settings_undo, (undo, button) -> {
                                if (!profile.equals(profiles.active().id()) || preferences != prefs || !plan.canUndo(prefs.getAll())) {
                                    Toast.makeText(this, R.string.reset_settings_undo_stale, Toast.LENGTH_LONG).show();
                                    return;
                                }
                                var recovery = prefs.edit();
                                plan.values().forEach((name, value) -> restorePreference(recovery, name, value));
                                recovery.apply();
                                showPage(false);
                            }).show();
                }).show();
    }

    @SuppressWarnings("unchecked")
    private static void restorePreference(SharedPreferences.Editor editor, String key, Object value) {
        if (value instanceof String v) editor.putString(key, v);
        else if (value instanceof Integer v) editor.putInt(key, v);
        else if (value instanceof Long v) editor.putLong(key, v);
        else if (value instanceof Float v) editor.putFloat(key, v);
        else if (value instanceof Boolean v) editor.putBoolean(key, v);
        else if (value instanceof java.util.Set<?> v) editor.putStringSet(key, (java.util.Set<String>) v);
    }

    private boolean supportsRuntimeOption(Game game, String option) {
        return hasRuntimeCapability(runtimeMetadata(buildIntent(game)), option);
    }

    private static boolean hasRuntimeCapability(Bundle meta, String option) {
        return meta != null && java.util.Arrays.asList(
                meta.getString("dev.vitanative.features", "").split(",")).contains(option);
    }

    private Bundle runtimeMetadata(Intent intent) {
        if (intent == null || intent.getComponent() == null) return null;
        try {
            return getPackageManager().getActivityInfo(intent.getComponent(), PackageManager.GET_META_DATA).metaData;
        } catch (PackageManager.NameNotFoundException error) { return null; }
    }

    private void buildGroupedSettings(LinearLayout page, Game game, String group) {
        Game target = game == null ? selected : game;
        switch (section) {
            case LIBRARY -> buildLibrarySettings(page);
            case CONSOLE -> {
                if (settingsPage == 0) {
                    settingChoice(page, "When you press Play", "launch", LAUNCH_CHOICES, game);
                    if (game == null) {
                        heading(page, "Defaults for compatible games. Available languages depend on the game.", 15, SUBTLE);
                    } else {
                        heading(page, target.name(), 23, TEXT);
                        heading(page, target.titleId() + " · " + gameStatus(target), 15, SUBTLE);
                        Intent launch = buildIntent(target);
                        if (!acceptsGameSettings(launch))
                            heading(page, "No in-game settings are available for this build.", 15, SUBTLE);
                        if (installed(target) && hostedSetup(target) == null)
                            action(page, "Android app info", false, () -> openSystem(
                                    new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + buildPackage(target)))));
                    }
                }
            }
            case GRAPHICS -> buildGraphicsSettings(page, game);
            case CONTROLS -> {
                if ("Navigation".equals(group) && game == null) {
                    settingChoice(page, "Use L1/R1 to switch library filters", SHOULDER_NAV,
                            new String[]{"On", "Off"}, null);
                    heading(page, "Use the D-pad to move, Confirm to select, and Back to return. To configure a title, select it and choose Game Settings.", 15, SUBTLE);
                }
            }
            case SCREENS -> {
                if ("Picture".equals(group)) break;
                settingChoice(page, "Game launch display", "game_display", DISPLAY_CHOICES, game);
                connectedDisplay = heading(page, "", 15, SUBTLE);
                connectedDisplay.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
                heading(page, "Applies when a game starts. If Android cannot open it on an external display, it opens normally.", 15, SUBTLE);
                heading(page, "System settings", 18, TEXT);
                action(page, "Open Android display settings", false, () -> openSystem(new Intent(Settings.ACTION_DISPLAY_SETTINGS)));
            }
            case USERS -> buildUserSettings(page);
            case APP -> {
                settingChoice(page, "When Vita Native opens", STARTUP,
                        new String[]{"Open Library", "Reopen last main tab"}, null);
                heading(page, "Setup", 18, TEXT).setAccessibilityHeading(true);
                settingRow(page, getString(R.string.edit_setup), "Review and edit your current folder links",
                        () -> openSetup(SetupStep.FOLDERS));
                settingRow(page, getString(R.string.restart_setup), "Start again from the first step", () -> {
                    if (saving) return;
                    new AlertDialog.Builder(this).setTitle("Restart setup guide?")
                            .setMessage("This starts the guide from the first step without deleting linked folders, builds, or saves. "
                                    + "If you close Vita Native before finishing, the guide can reopen on the next launch.")
                            .setNegativeButton(getString(R.string.cancel), null)
                            .setPositiveButton("Restart guide", (dialog, which) -> {
                                if (saving) return;
                                new LibraryFiles(this).restartSetup();
                                openSetup(SetupStep.SOURCE);
                            }).show();
                });
                heading(page, "System settings", 18, TEXT).setAccessibilityHeading(true);
                settingRow(page, "Open Android app info", "Opens Android settings without making changes",
                        () -> openSystem(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:" + getPackageName()))));
                heading(page, "Android's Clear storage can erase local app data, including saves stored inside Vita Native.", 14, SUBTLE);
            }
            case HELP -> {
                if ("Support".equals(group)) {
                    heading(page, "Get help", 18, TEXT).setAccessibilityHeading(true);
                    settingRow(page, "Discord", "Setup questions and build help",
                            () -> openWeb("https://discord.gg/zcxVEgkZR"));
                    settingRow(page, "GitHub Issues", "Search for known issues or report a reproducible bug",
                            () -> openWeb(PROJECT + "/issues"));
                    settingRow(page, "Copy bug report template", "Copy a checklist to fill in; nothing is posted", () -> {
                        getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText(
                                "Vita Native bug report template", DeviceReport.bugTemplate(version())));
                        Toast.makeText(this, "Bug report template copied", Toast.LENGTH_SHORT).show();
                    });
                    heading(page, "Share only the relevant error lines. Remove private paths and identifiers. "
                            + "Do not upload game files, firmware, keys, or licenses.", 14, SUBTLE);
                    heading(page, "Diagnostics", 18, TEXT).setAccessibilityHeading(true);
                    heading(page, "Reports open here for review. Nothing is sent automatically.", 14, SUBTLE);
                    settingRow(page, "Device compatibility", "Preview device and graphics details", () -> showDeviceReport(false));
                    settingRow(page, "Recent crash report", "Preview Android's recent exit history for this app", () -> showDeviceReport(true));
                } else if ("Guides".equals(group)) {
                    heading(page, "Offline guides", 18, TEXT).setAccessibilityHeading(true);
                    for (int i = 0; i < SetupGuide.stepCount(); i++) {
                        final int step = i;
                        action(page, SetupGuide.stepTitle(step), false, () -> SetupGuide.show(this, step));
                    }
                    action(page, "Back up or transfer saves", false, () -> SetupGuide.showSaves(this));
                    heading(page, "Online resources", 18, TEXT).setAccessibilityHeading(true);
                    action(page, "Online build guide", false, () -> openWeb(PROJECT + "#build-and-use-the-app"));
                    action(page, "Community compatibility", false, () -> new CommunityReports(this, ""));
                }
            }
            case DEVELOPER -> {
                if ("Runtime".equals(group)) {
                    buildDeveloperRuntime(page, target);
                    break;
                }
                buildDeveloperDiagnostics(page, target);
            }
            case ABOUT -> {
                if ("Overview".equals(group)) {
                    buildAboutOverview(page);
                } else if (settingsPage == 1) {
                    buildAboutCredits(page);
                } else if (settingsPage == 2) {
                    buildAboutRoadmap(page);
                } else {
                    buildAboutUpdates(page);
                }
            }
        }
    }

    private void buildSectionTabs(LinearLayout page) {
        int columns = getResources().getConfiguration().screenWidthDp < 480 ? 3 : 5;
        int count = Section.DLC.ordinal();
        for (int first = 0; first < count; first += columns) {
            LinearLayout row = new LinearLayout(this);
            page.addView(row);
            for (int index = first; index < first + columns; index++) {
                LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(0, dp(48), 1);
                slot.setMargins(0, dp(4), dp(5), 0);
                if (index >= count) {
                    row.addView(new View(this), slot);
                    continue;
                }
                row.addView(settingsTab(Section.values()[index]), slot);
            }
        }
    }

    private Button settingsTab(Section entry) {
        Button tab = button(sectionLabel(entry), entry == section);
        tab.setPadding(dp(2), 0, dp(2), 0);
        tab.setSelected(entry == section);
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
        librarySettings.show(page, () -> buildResetSettings(page, null));
    }

    private void nativeSetupAction(LinearLayout page, Game game) {
        action(page, "Open " + game.name() + " setup", false, () -> launchBuild(game, false));
    }

    private void buildGraphicsSettings(LinearLayout page, Game game) {
        if (settingsPage == 2) {
            driverSettings(page, game);
            driverTroubleshooting(page, game);
            return;
        }
        if (settingsPage == 3) {
            buildAdvancedGraphics(page, game);
            return;
        }
        Game target = game == null ? selected : game;
        Intent launch = buildIntent(target);
        heading(page, supportsGraphics(launch)
                ? "Applies on next launch"
                : "These settings require a compatible native build to take effect.", 15, SUBTLE);
        if (settingsPage == 1) {
            performanceProfile(page, game);
            settingChoice(page, "FPS overlay", "fps_overlay", OSD_CHOICES, game);
            if (game == null || hostedSetup(game) != null) {
                int overlay = effectiveChoice(game, "fps_overlay");
                if (overlay == 3) action(page, "Full overlay metrics", false, () -> chooseMetrics(game));
                if (overlay >= 2) {
                    settingChoice(page, "Overlay position", "hud_position",
                            new String[]{"Default", "Top left", "Top right", "Bottom left", "Bottom right"}, game);
                    settingChoice(page, "Overlay size", "hud_size",
                            new String[]{"Default", "Small", "Medium", "Large"}, game);
                    settingChoice(page, "Overlay opacity", "hud_opacity",
                            new String[]{"Default", "55%", "85%", "100%"}, game);
                }
                if (PerformanceOptions.dynamicScaleVisible(effectiveChoice(game, "render_scale"))) {
                    settingChoice(page, "Dynamic render scale", "dynamic_scale",
                            new String[]{"Default", "Off", "Target 30 FPS", "Target 60 FPS"}, game);
                    heading(page, "Lowers render scale as needed. It does not raise the game’s native frame-rate limit.", 15, SUBTLE);
                } else heading(page, "Choose at least 2× render scale to use dynamic scaling.", 15, SUBTLE);
            }
            if (FrameGeneration.available(this) && (game == null || hostedSetup(game) != null))
                frameGenerationSettings(page, game);
            if (game != null && installed(game) && GameFrameRates.offersTrial(this, hostedBuildFor(game))) {
                String trial = key(game, "trial60");
                boolean enabled = preferences.getBoolean(trial, false);
                settingRow(page, "Experimental 60 FPS", enabled ? "Enabled for matching profiles" : "Off", () -> {
                    if (enabled) {
                        preferences.edit().remove(trial).apply();
                        refreshSettings(false);
                    } else new AlertDialog.Builder(this).setTitle("Allow experimental 60 FPS?")
                            .setMessage("Only available after rebuilding with a matching timing profile and a compatible display. Animation, audio or game speed may be wrong. Choose the rate under Game options → Game.")
                            .setNegativeButton("Cancel", null).setPositiveButton("Allow", (dialog, which) -> {
                                preferences.edit().putBoolean(trial, true).apply();
                                refreshSettings(false);
                            }).show();
                });
            }
            heading(page, "Choose the game’s native frame rate under Game options → Game. Available rates depend on the build and display.", 15, SUBTLE);
            return;
        }
        settingChoice(page, "Render scale", "render_scale", RENDER_SCALES, game);
        heading(page, "Changes the resolution the game renders at. Higher scales can cost performance.", 15, SUBTLE);
        if (game == null || hostedSetup(game) != null) {
            dimensions(page, game, "output", "Output resolution");
            heading(page, "Sets the output size, not the game’s render scale.", 15, SUBTLE);
        }
        settingChoice(page, "Anti-aliasing", "post_aa", GRAPHICS_TOGGLE, game);
        if (game != null) buildCompatibleImageOptions(page, game);
    }

    private void buildAdvancedGraphics(LinearLayout page, Game game) {
        if (game == null || hostedBuildFor(game).canBuild()) {
            heading(page, "Next build", 19, TEXT);
            settingChoice(page, "Compiler optimization", "guest_lto",
                    new String[]{"Default", "Standard", "Whole module · ThinLTO"}, game);
            heading(page, "ThinLTO may use more memory and take longer.", 15, SUBTLE);
            settingChoice(page, "Profile-guided optimization", "guest_profile",
                    new String[]{"Default", "Off", "Collect on next build", "Optimize on next build"}, game);
            String training = game == null ? "Training data is stored per game." : hasTrainingData(game)
                    ? "Training data found for this game."
                    : "No usable training data found for this game. Optimize won't apply without it.";
            heading(page, training + " Build with Collect, play a few representative scenes, then rebuild with Optimize.", 15, SUBTLE);
            settingChoice(page, "Build-time shaders", "shader_build",
                    new String[]{"Default", "Fast build", "Balanced", "Maximum precompilation"}, game);
            heading(page, "Fast skips precompilation. Balanced allows 32 MB of shaders and 16 MB of textures. Maximum allows 128 MB of shaders and 64 MB of textures.", 15, SUBTLE);
        }
        if (game == null || acceptsGameSettings(buildIntent(game))) heading(page, "Next launch", 19, TEXT);
        if (game == null || hostedSetup(game) != null) {
            settingChoice(page, "Battery and thermal guard", "power_guard", GRAPHICS_TOGGLE, game);
            heading(page, "Temporarily use 1× rendering and pause interpolation in battery saver, at 20% or less while unplugged, or during severe thermal pressure.", 15, SUBTLE);
            if (GraphicsPolicy.qualcomm())
                settingChoice(page, "Snapdragon thread scheduling", "cpu_hint", GRAPHICS_TOGGLE, game);
            settingChoice(page, "Shader warm-up", "shader_warmup",
                    new String[]{"Default", "Light", "Balanced", "Aggressive"}, game);
            heading(page, "Aggressive warm-up may increase CPU load.", 15, SUBTLE);
            settingChoice(page, "Vulkan pipeline precompilation", "pipelines",
                    new String[]{"Default", "On demand", "Recorded pipelines", "Recorded + predicted"}, game);
            heading(page, "Recorded pipelines reuse previous sessions. Prediction also prepares likely combinations on the active driver.", 15, SUBTLE);
        }
    }

    private boolean hasTrainingData(Game game) {
        try {
            return ShaderCache.isTrainingProfile(ShaderCache.profile(this, game.titleId()));
        } catch (java.io.IOException | SecurityException unavailable) {
            return false;
        }
    }

    private boolean supportsAmbientOcclusion(Game game, Intent launch) {
        if (!hasRuntimeCapability(runtimeMetadata(launch), "ssao")) return false;
        if (!launch.hasExtra("experimental_title")) return true;
        try (var input = java.nio.file.Files.newInputStream(hostedBuildFor(game).modules.resolve("launch.txt"))) {
            byte[] bytes = StreamReads.read(input, 32769);
            return bytes.length <= 32768 && GraphicsImageOptions.fromLaunch(
                    new String(bytes, java.nio.charset.StandardCharsets.UTF_8)).ssao();
        } catch (java.io.IOException | SecurityException unavailable) {
            return false;
        }
    }

    private void frameGenerationSettings(LinearLayout page, Game game) {
        heading(page, "Frame generation (experimental)", 18, TEXT);
        heading(page, "Adds generated frames between game frames. It does not raise the game’s native FPS.", 15, SUBTLE);
        boolean ready = FrameGeneration.ready(this);
        boolean zero = FrameGeneration.zeroAvailable(this);
        int savedEngine = effectiveChoice(game, "lsfg");
        var engine = PerformanceOptions.engine(savedEngine, ready, zero);
        boolean unavailable = engine == PerformanceOptions.Engine.OFF && savedEngine > 1;
        settingRow(page, "Frame generation engine", settingReadout(
                unavailable ? "Off · saved engine unavailable" : engine.label, choiceSource(game, "lsfg")),
                () -> chooseFrameGenerationEngine(game, ready, zero)).setTag("frame-generation-engine");
        int suggestion = GraphicsPolicy.recommend(this);
        String advice = suggestion == 3 ? "ZeroFG 2×" : suggestion == 2 ? "Lossless Scaling 2×" : "Off";
        heading(page, "Suggested for this device · " + advice
                + ". Based on display refresh, Vulkan support, memory, power and available engines."
                + (suggestion == 1 ? "" : " Applies Performance quality and adaptive pacing."), 15, SUBTLE);
        action(page, "Apply suggestion · " + advice, false, () -> {
            var edit = preferences.edit().putInt(key(game, "lsfg"), suggestion);
            if (suggestion != 1) edit.putInt(key(game, "fg_multiplier"), 1)
                    .putInt(key(game, "adaptive_fg"), 2).putInt(key(game, "fg_quality"), 1);
            edit.apply();
            showPage(false);
        });
        if (!ready || engine == PerformanceOptions.Engine.LOSSLESS) {
            action(page, ready ? "Replace Lossless Scaling DLL" : "Import Lossless Scaling DLL", false, () ->
                    startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), IMPORT_LSFG));
            heading(page, "Use your own Steam Lossless Scaling DLL. Only converted shaders are kept.", 15, SUBTLE);
        }
        if (engine == PerformanceOptions.Engine.OFF) return;
        if (engine == PerformanceOptions.Engine.ZERO_FG)
            heading(page, "ZeroFG uses Vulkan 1.3 and does not need a DLL.", 15, SUBTLE);
        heading(page, "Interpolation may add latency or visual artifacts.", 15, SUBTLE);
        settingChoice(page, "Protect HUD and subtitles", "protect_text", GRAPHICS_TOGGLE, game);
        heading(page, "Skips interpolation when sharp text-like edges change near the screen borders. Adds CPU sampling.", 15, SUBTLE);
        settingChoice(page, "Interpolation quality", "fg_quality",
                new String[]{"Default", "Performance", "Quality"}, game);
        settingChoice(page, "Output multiplier", "fg_multiplier",
                new String[]{"Default", "2×", "3×", "4×"}, game);
        heading(page, "Quality uses ZeroFG’s layered model or the standard Lossless Scaling model. Higher multipliers require more GPU memory.", 15, SUBTLE);
        if (engine == PerformanceOptions.Engine.ZERO_FG) {
            settingChoice(page, "ZeroFG interpolation resolution", "zero_scale",
                    new String[]{"Default", "100%", "75%", "50%"}, game);
        } else {
            settingChoice(page, "Lossless Scaling motion resolution", "fg_flow",
                    new String[]{"Default", "Follow quality", "25%", "50%", "75%", "100%"}, game);
            heading(page, "Motion estimation resolution does not change game resolution.", 15, SUBTLE);
        }
        settingChoice(page, "Frame generation pacing", "adaptive_fg",
                new String[]{"Default", "Fixed", "Adaptive"}, game);
        heading(page, "Adaptive pauses interpolation when game FPS approaches the display limit or processing falls behind. It retries when there is room.", 15, SUBTLE);
        settingChoice(page, "Scene change detection", "fg_cuts", GRAPHICS_TOGGLE, game);
        heading(page, "Skip intermediate frames across abrupt scene changes. Reading frame samples can add overhead.", 15, SUBTLE);
    }

    private void chooseFrameGenerationEngine(Game game, boolean losslessReady, boolean zeroAvailable) {
        String key = key(game, "lsfg");
        var choices = PerformanceOptions.engineChoices(losslessReady, zeroAvailable);
        boolean inherit = game != null;
        var labels = new java.util.ArrayList<String>();
        if (inherit) labels.add(getString(R.string.setting_use_profile));
        int checked = inherit ? 0 : -1;
        int saved = preferences.getInt(key, 1);
        for (var engine : choices) {
            if ((!inherit || preferences.contains(key)) && (saved == engine.stored
                    || (saved == 0 && engine == PerformanceOptions.Engine.OFF))) checked = labels.size();
            labels.add(engine.label + (engine == PerformanceOptions.Engine.OFF ? " (default)" : ""));
        }
        boolean controller = !getWindow().getDecorView().isInTouchMode();
        new AlertDialog.Builder(this).setTitle("Frame generation engine")
                .setSingleChoiceItems(labels.toArray(new String[0]), checked, (dialog, index) -> {
                    var edit = preferences.edit();
                    if (inherit && index == 0) edit.remove(key);
                    else edit.putInt(key, choices.get(index - (inherit ? 1 : 0)).stored);
                    edit.apply();
                    dialog.dismiss();
                    refreshSettings(false);
                    View row = getWindow().getDecorView().findViewWithTag("frame-generation-engine");
                    if (controller && row != null) row.requestFocusFromTouch();
                }).setNegativeButton(getString(R.string.cancel), null).show();
    }

    private void performanceProfile(LinearLayout page, Game game) {
        settingRow(page, "Performance profile", GamePreferences.current(preferences, game), () ->
                new AlertDialog.Builder(this).setTitle("Performance profile")
                        .setItems(GamePreferences.NAMES, (dialog, which) ->
                                new AlertDialog.Builder(this).setTitle(GamePreferences.NAMES[which])
                                        .setMessage(GamePreferences.DESCRIPTIONS[which]
                                                + " This turns off frame generation. Adjust individual settings to customize the profile.")
                                        .setNegativeButton("Cancel", null).setPositiveButton("Apply", (confirm, button) -> {
                                            GamePreferences.preset(preferences, game, which);
                                            refreshSettings(false);
                                        }).show()).show());
    }

    private void driverTroubleshooting(LinearLayout page, Game game) {
        heading(page, "Troubleshooting", 18, TEXT);
        savedDriverTroubleshooting(page, game);
        settingChoice(page, "Precise shader conversion", "exact_half", GRAPHICS_TOGGLE, game);
        heading(page, "Try this if lighting or shaders look wrong on Mali. It can reduce performance.", 15, SUBTLE);
        settingRow(page, "Mali and low-power preset", "System driver · native render scale · anti-aliasing off",
                () -> new AlertDialog.Builder(this).setTitle("Apply the Mali and low-power preset?")
                        .setMessage("For " + (game == null ? "this profile’s defaults" : game.name())
                                + ", this selects the system driver, sets render scale to 1×, and turns off anti-aliasing and sharpening.")
                        .setNegativeButton(getString(R.string.cancel), null)
                        .setPositiveButton("Apply preset", (dialog, button) -> {
                            preferences.edit().putString(key(game, "driver_uri"), "")
                                    .putInt(key(game, "render_scale"), 1).putInt(key(game, "post_aa"), 1)
                                    .putString(key(game, "runtime.sharpen"), "0").apply();
                            refreshSettings(false);
                        }).show());
    }

    private GraphicsImageOptions hostedImageOptions(Game game, Intent launch) {
        if (supportsGraphics(launch)) {
            try (var input = launch.hasExtra("experimental_title")
                    ? java.nio.file.Files.newInputStream(hostedBuildFor(game).modules.resolve("launch.txt"))
                    : getAssets().open("nativ/launch.txt")) {
                byte[] bytes = StreamReads.read(input, 32769);
                if (bytes.length <= 32768)
                    return GraphicsImageOptions.fromLaunch(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
            } catch (java.io.IOException | SecurityException unavailable) {
                // The launch profile could not be read; don't advertise optional settings.
            }
        }
        return new GraphicsImageOptions(false, false, false);
    }

    private void buildCompatibleImageOptions(LinearLayout page, Game game) {
        Intent launch = hostedSetup(game);
        GraphicsImageOptions capabilities = hostedImageOptions(game, launch);
        if (capabilities.aspect()) dimensions(page, game, "ratio", "Custom aspect ratio");
        if (!capabilities.fsr() || !hasRuntimeCapability(runtimeMetadata(launch), "fsr")) return;
        heading(page, "Upscaling", 18, TEXT);
        buildRuntimeOptions(page, game, "Upscaling");
        if (GraphicsImageOptions.showFsrTuning(RuntimeSettings.effective(preferences, game, "fsr"),
                effectiveChoice(game, "render_scale"))) {
            settingChoice(page, "FSR input scale", "fsr_input",
                    new String[]{"Default", "Game setting", "Quality · one scale lower", "Performance · half scale"}, game);
            settingChoice(page, "FSR sharpening", "fsr_sharp",
                    new String[]{"Default", "Game setting", "Off", "Light", "Medium", "Strong"}, game);
        } else heading(page, "Turn on FSR and use at least 2× render scale to see the tuning options.", 15, SUBTLE);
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

    private void dimensions(LinearLayout page, Game game, String prefix, String label) {
        String x = prefix + "_w", y = prefix + "_h";
        boolean ratio = prefix.equals("ratio");
        int w = effectiveChoice(game, x), h = effectiveChoice(game, y);
        boolean inherited = game != null && !preferences.contains(key(game, x))
                && !preferences.contains(key(game, y));
        String current = SettingsValues.dimensionLabel(ratio, w, h);
        String tag = "dimensions." + prefix;
        settingRow(page, label, settingReadout(current, choiceSource(game, x, y)), () -> {
            boolean controller = !getWindow().getDecorView().isInTouchMode();
            var values = SettingsValues.dimensions(ratio, w, h);
            java.util.ArrayList<String> labels = new java.util.ArrayList<>();
            int offset = game != null ? 1 : 0;
            if (offset != 0) labels.add(getString(R.string.setting_use_profile));
            int checked = inherited ? 0 : -1;
            for (var value : values) {
                labels.add(value.label());
                if (!inherited && value.width() == w && value.height() == h) checked = labels.size() - 1;
            }
            new AlertDialog.Builder(this).setTitle(label)
                    .setSingleChoiceItems(labels.toArray(new String[0]), checked, (dialog, index) -> {
                        var edit = preferences.edit();
                        if (offset != 0 && index == 0) edit.remove(key(game, x)).remove(key(game, y));
                        else {
                            var value = values.get(index - offset);
                            edit.putInt(key(game, x), value.width()).putInt(key(game, y), value.height());
                        }
                        edit.apply();
                        dialog.dismiss();
                        showPage(false);
                        View target = getWindow().getDecorView().findViewWithTag(tag);
                        if (controller && target != null) target.requestFocusFromTouch();
                    }).setNegativeButton("Cancel", null).show();
        }).setTag(tag);
    }

    private void chooseMetrics(Game game) {
        String[] labels = {"FPS", "Frame graph", "1% low", "Frame time", "GPU", "CPU clock",
                "Temperature", "Power", "Battery", "Game memory", "RAM", "Driver"};
        int mask = effectiveChoice(game, "hud_mask");
        boolean[] picked = new boolean[labels.length];
        for (int i=0; i<picked.length; i++) picked[i] = mask == 0 || (mask & (1 << i)) != 0;
        var picker = new AlertDialog.Builder(this).setTitle("Full overlay metrics")
                .setMultiChoiceItems(labels, picked, (d,i,on) -> picked[i] = on)
                .setNeutralButton(game == null ? "All" : "Use global", (d,i) ->
                        preferences.edit().remove(key(game,"hud_mask")).apply())
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton("Save", null).show();
        picker.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int bits = 0;
            for (int j=0; j<picked.length; j++) if (picked[j]) bits |= 1 << j;
            if (bits == 0) {
                Toast.makeText(this, "Select a metric or turn off the FPS overlay.", Toast.LENGTH_SHORT).show();
                return;
            }
            preferences.edit().putInt(key(game,"hud_mask"),bits).apply();
            picker.dismiss();
        });
    }

    private void driverSettings(LinearLayout page, Game game) {
        GpuDrivers drivers = new GpuDrivers(this);
        String uri = driverUri(game);
        heading(page, "Driver selection", 20, TEXT);
        settingRow(page, "Select GPU driver", settingReadout(drivers.label(uri), choiceSource(game, "driver_uri")),
                () -> chooseGpuDriver(game, drivers, driverUri(game))).setTag("gpu-driver-picker");
        if (drivers.mismatch(drivers.lookup(uri))) {
            heading(page, "The selected ZIP declares a different GPU family. Choose the system driver.", 15, SUBTLE);
        }
        heading(page, "Driver changes apply on the next game start. ZIP checks do not verify game compatibility.", 15, SUBTLE);
        action(page, "Import GPU driver ZIP", false, () -> {
            Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/zip")
                    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    .putExtra(DocumentsContract.EXTRA_INITIAL_URI, driverPickerFolder())
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            try { startActivityForResult(picker, IMPORT_DRIVER); }
            catch (ActivityNotFoundException error) { status.setText("No Android file picker is available."); }
        });
        heading(page, "Import adds drivers to the library without selecting them.", 15, SUBTLE);
    }

    private void chooseGpuDriver(Game game, GpuDrivers drivers, String current) {
        String key = key(game, "driver_uri");
        boolean inherited = game != null && !preferences.contains(key);
        String flagged = preferences.getString(key(game, "avoid_revision"), "");
        var labels = new java.util.ArrayList<String>();
        var choices = new java.util.ArrayList<String>();
        if (game != null) {
            choices.add(null);
            labels.add(getString(R.string.setting_use_profile));
        }
        int checked = inherited ? 0 : current.isEmpty() ? choices.size() : -1;
        choices.add("");
        labels.add("System GPU driver (default)");
        for (var item : drivers.all()) {
            if (drivers.mismatch(item)) continue;
            if (!inherited && item.uri().equals(current)) checked = choices.size();
            choices.add(item.uri());
            labels.add(item.label() + "\n" + drivers.compatibility(item)
                    + (!flagged.isEmpty() && flagged.equals(item.revision()) ? " · Flagged for this game" : ""));
        }
        boolean controller = !getWindow().getDecorView().isInTouchMode();
        new AlertDialog.Builder(this).setTitle("Select GPU driver")
                .setSingleChoiceItems(labels.toArray(new String[0]), checked, (dialog, index) -> {
                    var changes = preferences.edit();
                    String selected = choices.get(index);
                    if (selected == null) changes.remove(key);
                    else changes.putString(key, selected);
                    changes.apply();
                    dialog.dismiss();
                    refreshSettings(false);
                    View row = getWindow().getDecorView().findViewWithTag("gpu-driver-picker");
                    if (controller && row != null) row.requestFocusFromTouch();
                }).setNegativeButton(getString(R.string.cancel), null).show();
    }

    private void savedDriverTroubleshooting(LinearLayout page, Game game) {
        if (game == null) return;
        GpuDrivers drivers = new GpuDrivers(this);
        String current = driverUri(game);
        String preferred = preferences.getString(key(game, "preferred_driver"), null);
        String flagged = preferences.getString(key(game, "avoid_revision"), "");
        String revision = drivers.revision(current);
        if (current.isEmpty() || (!revision.isEmpty() && !drivers.mismatch(drivers.lookup(current)))) {
            action(page, "Remember current driver for this game", false, () -> {
                var changes = preferences.edit().putString(key(game, "preferred_driver"), current)
                        .putString(key(game, "preferred_device"), android.os.Build.FINGERPRINT)
                        .putString(key(game, "preferred_revision"), revision);
                if (flagged.equals(revision)) changes.remove(key(game, "avoid_revision"));
                changes.apply();
                refreshSettings(false);
            });
        }
        if (preferred != null) {
            String rememberedRevision = drivers.revision(preferred);
            boolean usable = preferred.isEmpty() || (!rememberedRevision.isEmpty()
                    && rememberedRevision.equals(preferences.getString(key(game, "preferred_revision"), ""))
                    && android.os.Build.FINGERPRINT.equals(preferences.getString(key(game, "preferred_device"), ""))
                    && !rememberedRevision.equals(flagged) && !drivers.mismatch(drivers.lookup(preferred)));
            heading(page, "Remembered driver: " + drivers.label(preferred) + (usable ? ""
                    : " · unavailable, flagged, or device software changed"), 15, SUBTLE);
            if (usable && !preferred.equals(current)) action(page, "Use remembered driver", false, () -> {
                preferences.edit().putString(key(game, "driver_uri"), preferred).apply();
                refreshSettings(false);
            });
            action(page, "Forget remembered driver", false, () -> {
                preferences.edit().remove(key(game, "preferred_driver")).remove(key(game, "preferred_revision"))
                        .remove(key(game, "preferred_device")).apply();
                refreshSettings(false);
            });
        }
        if (!revision.isEmpty()) action(page, "Flag this revision and use system driver", false, () -> {
            preferences.edit().putString(key(game, "avoid_revision"), revision)
                    .putString(key(game, "driver_uri"), "").apply();
            refreshSettings(false);
        });
        if (!flagged.isEmpty()) action(page, "Clear flagged revision", false, () -> {
            preferences.edit().remove(key(game, "avoid_revision")).apply();
            refreshSettings(false);
        });
    }

    private void openGameSettings() {
        if (!canOpenGameSettings(selected)) {
            primaryGameAction(selected);
            return;
        }
        gameSavesFromDirectory = false;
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
            boolean controller = !getWindow().getDecorView().isInTouchMode();
            switchTab(Tab.LIBRARY, false);
            if (controller) focusLibrarySelection();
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

    private void buildAboutOverview(LinearLayout page) {
        heading(page, "Vita Native", 23, TEXT).setAccessibilityHeading(true);
        try {
            var installed = getPackageManager().getPackageInfo(getPackageName(), 0);
            String info = installed.versionName + " · Build " + installed.getLongVersionCode();
            heading(page, info, 17, TEXT);
            action(page, "Copy version info", false, () -> {
                getSystemService(ClipboardManager.class).setPrimaryClip(
                        ClipData.newPlainText("Vita Native version", "Vita Native " + info));
                Toast.makeText(this, "Version info copied", Toast.LENGTH_SHORT).show();
            });
        } catch (PackageManager.NameNotFoundException unavailable) {
            heading(page, "Installed version info unavailable.", 15, SUBTLE);
        }
        heading(page, "An Android launcher for building and running supported PS Vita games. "
                + "Vita Native recompiles compatible games; it is not a general-purpose Vita emulator.", 15, SUBTLE);
        heading(page, "Project links", 18, TEXT).setAccessibilityHeading(true);
        action(page, "GitHub project", false, () -> openWeb(PROJECT));
        action(page, getString(R.string.support_on_ko_fi), false, () -> openWeb("https://ko-fi.com/emmaxepie"));
    }

    private void buildAboutCredits(LinearLayout page) {
        heading(page, "Build and runtime", 18, TEXT).setAccessibilityHeading(true);
        creditLink(page, "Project Nativ", "The recompiler that turns supported PS Vita games into native code.",
                "https://github.com/TheLostPantheon/nativ");
        creditLink(page, "nativ-SP", "The Project Nativ fork used as the basis for the Android runtime.",
                "https://github.com/Luufen/nativ-SP");
        heading(page, "Related projects", 18, TEXT).setAccessibilityHeading(true);
        creditLink(page, "Peanuts Native", "Inspiration for Vita Native's build and play experience.",
                "https://github.com/igawa6/peanuts-native");
        creditLink(page, "Vita3K", "A separate PS Vita emulator. Vita Native can import compatible saves from it.",
                "https://github.com/Vita3K/Vita3K");
        heading(page, "Third-party software", 18, TEXT).setAccessibilityHeading(true);
        action(page, "Third-party sources and licenses", false,
                () -> openWeb(PROJECT + "/blob/main/docs/third-party.md"));
    }

    private void creditLink(LinearLayout page, String name, String description, String url) {
        action(page, name, false, () -> openWeb(url));
        heading(page, description, 14, SUBTLE);
    }

    private void buildAboutRoadmap(LinearLayout page) {
        heading(page, "What we're exploring", 18, TEXT).setAccessibilityHeading(true);
        heading(page, "These are plans, not promises for a particular release.", 15, SUBTLE);

        heading(page, "More games and regions", 16, TEXT).setAccessibilityHeading(true);
        heading(page, "Expand support for more titles and regional editions.", 14, SUBTLE);
        heading(page, "Graphics compatibility", 16, TEXT).setAccessibilityHeading(true);
        heading(page, "Improve rendering and frame pacing across Android GPU drivers.", 14, SUBTLE);
        heading(page, "PS5 DualSense touchpad", 16, TEXT).setAccessibilityHeading(true);
        heading(page, "Explore using the touchpad for Vita front and rear touch.", 14, SUBTLE);

        action(page, "Open full roadmap on GitHub", false, () -> openWeb(PROJECT + "/blob/main/TODO.md"));
    }

    private void buildAboutUpdates(LinearLayout page) {
        heading(page, getString(R.string.update_installed, version()), 18, TEXT).setAccessibilityHeading(true);
        if (!appUpdates.supported()) {
            heading(page, getString(R.string.update_dev_only), 15, SUBTLE);
            return;
        }
        settingRow(page, getString(R.string.update_automatic), appUpdates.automatic()
                ? getString(R.string.update_on) : getString(R.string.update_off), () -> {
            appUpdates.setAutomatic(!appUpdates.automatic());
            refreshSettings(false);
        });
        heading(page, "Automatic checks only look for updates. You choose whether to download and install.",
                14, SUBTLE);
        updateCheckStatus = heading(page, appUpdates.checkStatus(), 16, TEXT);
        updateCheckStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        action(page, getString(R.string.update_check_now), false, appUpdates::checkNow);
        reviewUpdateButton = action(page, "Review available update", false, appUpdates::reviewAvailableRelease);
        refreshUpdateCheckStatus();
        if (appUpdates.hasDownload()) {
            heading(page, "Downloaded update ready", 18, TEXT).setAccessibilityHeading(true);
            action(page, getString(R.string.update_install_download), false, appUpdates::installDownload);
            heading(page, "If Android asks for permission, allow it and return here to install the downloaded update.",
                    14, SUBTLE);
        }
    }

    private void refreshUpdateCheckStatus() {
        if (active != Tab.SETTINGS || section != Section.ABOUT || settingsPage != 3
                || updateCheckStatus == null || reviewUpdateButton == null) return;
        updateCheckStatus.setText(appUpdates.checkStatus());
        reviewUpdateButton.setVisibility(appUpdates.hasAvailableRelease() ? View.VISIBLE : View.GONE);
    }

    private void showDeviceReport(boolean history) {
        String heading = history ? "Recent crash report" : "Device compatibility";
        runFileTask(heading, () -> "Vita Native " + version() + "\n" + DeviceReport.describe(this, history),
                message -> new AlertDialog.Builder(this).setTitle(heading).setMessage(message)
                        .setNeutralButton("Copy", (d, i) -> getSystemService(ClipboardManager.class)
                                .setPrimaryClip(ClipData.newPlainText(heading, message)))
                        .setPositiveButton("Close", null).show());
    }

    private void buildDeveloperRuntime(LinearLayout page, Game game) {
        heading(page, "Selected game", 18, TEXT).setAccessibilityHeading(true);
        heading(page, game.name() + " (" + game.titleId() + ")", 20, TEXT);
        if (gameStorageUnavailable(game)) {
            heading(page, "Storage unavailable", 16, TEXT);
            heading(page, "Reconnect the game's storage to check this build.", 14, SUBTLE);
            return;
        }
        if (!installed(game)) {
            String readiness = AndroidBuildService.building(game.titleId()) ? "Building"
                    : AndroidBuildService.queued(game.titleId()) ? getString(R.string.build_queued)
                    : hasBuildPath(game) ? "Not built yet" : "No launchable build";
            heading(page, readiness, 16, TEXT);
            heading(page, "Runtime support can be checked after a build is ready.", 14, SUBTLE);
            return;
        }

        Intent hosted = hostedSetup(game);
        Intent launch = hosted == null ? buildIntent(game) : hosted;
        heading(page, "Build ready", 16, TEXT);
        heading(page, hosted == null ? "Standalone Android app" : "Hosted by Vita Native", 14, SUBTLE);
        heading(page, "Reported runtime support", 18, TEXT).setAccessibilityHeading(true);
        Bundle metadata = runtimeMetadata(launch);
        if (metadata == null) heading(page, "The build did not provide runtime details.", 15, SUBTLE);
        else {
            heading(page, "Vita Native graphics controls: "
                    + (metadata.getBoolean(NATIVE_GRAPHICS) ? "Reported" : "Not reported"), 15, SUBTLE);
            heading(page, "Vita Native game settings: "
                    + (acceptsGameSettingsMetadata(metadata) ? "Reported" : "Not reported"), 15, SUBTLE);
        }
        heading(page, "This shows what the build reports. It does not test gameplay.", 14, SUBTLE);
    }

    private void buildDeveloperDiagnostics(LinearLayout page, Game game) {
        String device = "Vita Native " + version() + "\n" + Build.MANUFACTURER + " " + Build.MODEL
                + "\nAndroid " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")"
                + "\nABIs: " + String.join(", ", Build.SUPPORTED_ABIS);
        String buildStatus;
        if (gameStorageUnavailable(game)) buildStatus = getString(R.string.game_storage_unavailable);
        else if (installed(game)) buildStatus = "Build ready to launch";
        else if (AndroidBuildService.building(game.titleId())) buildStatus = "Building";
        else if (AndroidBuildService.queued(game.titleId())) buildStatus = getString(R.string.build_queued);
        else buildStatus = "No playable build";
        String gameInfo = game.name() + " (" + game.titleId() + ")"
                + "\nBuild status: " + buildStatus + "\nPackage target: " + buildPackage(game);

        heading(page, "App and device", 18, TEXT).setAccessibilityHeading(true);
        heading(page, device, 15, SUBTLE);
        if (DualSenseProbe.available(this)) {
            settingRow(page, "Check DualSense touchpad", "Debug check only. Does not change control mappings.",
                    () -> DualSenseProbe.show(this));
        }
        heading(page, "Selected game", 18, TEXT).setAccessibilityHeading(true);
        heading(page, gameInfo, 15, SUBTLE);
        settingRow(page, "Copy diagnostics", "Copies this summary only. Nothing is sent.", () -> {
            String summary = "App and device\n" + device + "\n\nSelected game\n" + gameInfo;
            getSystemService(ClipboardManager.class).setPrimaryClip(
                    ClipData.newPlainText("Vita Native diagnostics", summary));
            status.setText("Diagnostics copied.");
        });
    }

    private void buildUserSettings(LinearLayout page) {
        UserProfiles.Profile current = profiles.active();
        if (settingsPage == 1) {
            heading(page, "Transfer game saves", 20, TEXT).setAccessibilityHeading(true);
            heading(page, "Link your Vita3K storage folder in Edit setup. Then open the game's Saves page "
                    + "and choose Import Vita3K save. You don't need a new profile.", 15, SUBTLE);
            var source = new LibraryFiles(this).vita3kSource();
            String sourceStatus = source == null ? "No Vita3K source linked for save transfer."
                    : !hasReadAccess(source.root()) ? "Android read access to the save source is missing."
                    : source.users() == null ? "Source linked, but no Vita3K user folders were found."
                    : "Vita3K save source linked.";
            settingRow(page, "Open source setup", sourceStatus, () -> openSetup(SetupStep.FOLDERS));

            heading(page, "Optional profile link", 20, TEXT).setAccessibilityHeading(true);
            String profileStatus = current.vita3kFolder() == null ? "No Vita3K user folder linked to this profile."
                    : hasReadAccess(Uri.parse(current.vita3kFolder())) ? "Profile folder linked; Android read access granted."
                    : "Profile folder linked, but Android read access is missing.";
            heading(page, profileStatus, 14, SUBTLE);
            settingRow(page, "Create profile with a linked Vita3K folder",
                    "Switches to the new profile. Does not copy saves.", this::pickVita3kUser);
            return;
        }
        heading(page, "Active profile", 18, TEXT).setAccessibilityHeading(true);
        heading(page, current.name(), 22, TEXT);
        heading(page, "Vita Native profiles are separate from Android users. Each profile has its own app settings "
                + "and per-game overrides. Local game saves are shared by title within this Android user.", 15, SUBTLE);
        if (profiles.all().size() > 1) {
            action(page, "Switch profile", false, this::chooseProfile);
            settingRow(page, "Compare profile defaults", "Compare common settings without switching or editing a profile.",
                    this::chooseProfileComparison);
        }
        settingRow(page, "Add local profile", "Creating a profile switches to it right away.", () -> addProfile(null));
        if (current.vita3kFolder() != null) {
            Uri folder = Uri.parse(current.vita3kFolder());
            boolean linked = hasReadAccess(folder);
            heading(page, linked ? "Vita3K user folder linked." : "Vita3K folder access expired.", 15, SUBTLE);
        }
        if (profiles.canRemove(current)) {
            heading(page, "Remove profile", 18, TEXT).setAccessibilityHeading(true);
            settingRow(page, "Remove current profile", "Deletes its app settings and returns to Default",
                    () -> confirmRemoveProfile(current));
        } else {
            heading(page, "The Default profile cannot be removed.", 14, SUBTLE);
        }
    }

    private boolean hasReadAccess(Uri folder) {
        return getContentResolver().getPersistedUriPermissions().stream()
                .anyMatch(permission -> permission.isReadPermission() && folder.equals(permission.getUri()));
    }

    private void confirmRemoveProfile(UserProfiles.Profile profile) {
        new AlertDialog.Builder(this).setTitle("Remove " + profile.name() + "?")
                .setMessage("This deletes this profile's Vita Native settings and switches to Default. "
                        + "Local game saves are shared by title and are not deleted.")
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

    private void chooseProfileComparison() {
        UserProfiles.Profile current = profiles.active();
        var other = profiles.all().stream().filter(profile -> !profile.id().equals(current.id())).toList();
        if (other.isEmpty()) return;
        String[] names = other.stream().map(UserProfiles.Profile::name).toArray(String[]::new);
        new AlertDialog.Builder(this).setTitle("Compare " + current.name() + " with")
                .setItems(names, (dialog, index) -> showProfileComparison(current, other.get(index)))
                .setNegativeButton(getString(R.string.cancel), null).show();
    }

    private void showProfileComparison(UserProfiles.Profile leftProfile, UserProfiles.Profile rightProfile) {
        var left = profiles.settings(leftProfile);
        var right = profiles.settings(rightProfile);
        var options = runtimeSettings.profileComparisonOptions();
        StringBuilder details = new StringBuilder();
        var results = new java.util.ArrayList<SettingsValues.Difference>();
        results.add(addProfileComparison(details, "Render scale", compareRenderScale(left), compareRenderScale(right)));
        for (var option : options) {
            results.add(addProfileComparison(details, option.optString("label"),
                    readProfileOption(left, option), readProfileOption(right, option)));
        }
        long differences = results.stream().filter(result -> result == SettingsValues.Difference.VALUE
                || result == SettingsValues.Difference.SOURCE).count();
        long unavailable = results.stream().filter(result -> result == SettingsValues.Difference.UNAVAILABLE).count();
        String summary = "A: " + leftProfile.name() + "\nB: " + rightProfile.name()
                + "\n\nDifferences: " + differences + " of " + (results.size() - unavailable) + " comparable settings."
                + (unavailable == 0 ? "" : " Unavailable: " + unavailable + ".")
                + " A value can match but come from a different source."
                + "\n\nRead-only. Per-game overrides, shared build settings, and device or file links are not compared."
                + details;
        new AlertDialog.Builder(this).setTitle("Profile defaults").setMessage(summary)
                .setPositiveButton("Done", null).show();
    }

    private RuntimeSettings.Readout compareRenderScale(SharedPreferences prefs) {
        String key = "render_scale";
        try {
            int fallback = defaultChoice(key);
            int position = SettingsValues.profileChoice(prefs.getInt(key, fallback), fallback, RENDER_SCALES.length);
            return position < 0 ? null : new RuntimeSettings.Readout(RENDER_SCALES[position],
                    prefs.contains(key) ? SettingsValues.Source.PROFILE_SETTING : SettingsValues.Source.APP_DEFAULT);
        } catch (ClassCastException invalid) { return null; }
    }

    private RuntimeSettings.Readout readProfileOption(SharedPreferences prefs, org.json.JSONObject option) {
        try { return RuntimeSettings.readout(prefs, null, option); }
        catch (ClassCastException invalid) { return null; }
    }

    private SettingsValues.Difference addProfileComparison(StringBuilder text, String label, RuntimeSettings.Readout a, RuntimeSettings.Readout b) {
        var difference = SettingsValues.compareProfileValues(a == null ? null : a.value(), a == null ? null : a.source(),
                b == null ? null : b.value(), b == null ? null : b.source());
        text.append("\n\n").append(label).append(switch (difference) {
            case MATCH -> "";
            case VALUE -> " (different values)";
            case SOURCE -> " (same value, different source)";
            case UNAVAILABLE -> " (comparison unavailable)";
        }).append("\nA: ").append(a == null ? "Unavailable" : settingReadout(a.value(), a.source()))
                .append("\nB: ").append(b == null ? "Unavailable" : settingReadout(b.value(), b.source()));
        return difference;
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
        new AlertDialog.Builder(this).setTitle("Link a Vita3K user folder to a new profile")
                .setMessage("Choose the Vita3K user folder that contains savedata, such as ux0/user/00. "
                        + "If Android hides your Vita3K folder, use a copy in shared storage. This does not copy saves into Vita Native.")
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
                .setTitle(vita3kFolder == null ? "Add local profile" : "Create linked profile")
                .setMessage("Vita Native switches to the new profile as soon as you create it.")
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
        librarySearch = "";
        filter = 0;
        regionFilter = LibraryRegion.ALL;
        RuntimeSettings.migrate(preferences);
        rememberTab();
        refreshSettings(!getWindow().getDecorView().isInTouchMode());
    }

    private String key(Game game, String name) {
        return game == null ? name : "game." + game.titleId() + "." + name;
    }

    private SettingsValues.Source choiceSource(Game game, String... names) {
        int overrides = 0, profileValues = 0;
        for (String name : names) {
            if (game != null && preferences.contains(key(game, name))) overrides++;
            if (preferences.contains(key(null, name))) profileValues++;
        }
        return SettingsValues.source(game != null, false, names.length, overrides, profileValues);
    }

    private String settingReadout(String value, SettingsValues.Source source) {
        return getString(R.string.setting_value_source, value, getString(switch (source) {
            case APP_DEFAULT -> R.string.setting_source_app;
            case PROFILE_SETTING -> R.string.setting_source_profile;
            case INHERITED_APP_DEFAULT -> R.string.setting_source_inherited_app;
            case INHERITED_PROFILE -> R.string.setting_source_inherited_profile;
            case GAME_OVERRIDE -> R.string.setting_source_game;
            case GAME_DEFAULT -> R.string.setting_source_game_default;
            case MIXED_GAME -> R.string.setting_source_mixed_game;
            case MIXED_PROFILE -> R.string.setting_source_mixed_profile;
        }));
    }

    private int effectiveChoice(Game game, String name) {
        return preferences.getInt(key(game, name), preferences.getInt(name, 0));
    }

    private int defaultChoice(String name) {
        return switch (name) {
            case "rear_speed","rear_axis","gyro_calibrate" -> 1;
            case "fsr_input", "fsr_sharp", "power_guard", "protect_text" -> 1;
            case "render_scale", "fps_overlay", "touch_controls", "lsfg" -> 1;
            case "hud_position", "guest_lto", "guest_profile", "cpu_hint", "dynamic_scale", "zero_scale", "fg_quality", "fg_multiplier", "fg_cuts", "fg_flow" -> 1;
            case "shader_build", "shader_warmup", "pipelines", "adaptive_fg", "hud_size", "hud_opacity" -> 2;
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
        String current = settingReadout(options[effective], choiceSource(game, name));
        settingRow(page, label, current, () -> {
            boolean controller = !getWindow().getDecorView().isInTouchMode();
            java.util.ArrayList<String> choices = new java.util.ArrayList<>();
            if (override) choices.add(getString(R.string.setting_use_profile));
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
        if (active == Tab.BUILDS) {
            buildState.setText(gameStatus(selected));
            buildPlay.setText(primaryLabel(selected));
            buildPlay.setEnabled(gameStorageUnavailable(selected) || installed(selected)
                    || hostedBuildFor(selected).canBuild() || hostedSetup(selected) != null);
        }
        if (active == Tab.STORAGE) {
            long free = new StatFs(getFilesDir().getPath()).getAvailableBytes();
            availableSpace.setText(Formatter.formatFileSize(this, free) + " free on internal storage\n"
                    + BuildFolderSpace.summary(this, new VitaNativeStorage(this).location()));
        }
        refreshConnectedDisplays();
    }

    private void refreshConnectedDisplays() {
        if (connectedDisplay == null) return;
        var names = java.util.Arrays.stream(secondaryDisplays()).map(Display::getName)
                .collect(java.util.stream.Collectors.toList());
        String latest = SettingsValues.externalDisplayStatus(names);
        if (!latest.contentEquals(connectedDisplay.getText())) connectedDisplay.setText(latest);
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
    private String bundledTitle;

    private Intent hostedSetup(Game game) {
        if ("".equals(bundledTitle)) return null;
        Intent setup = new Intent().setClassName(getPackageName(), "org.projectnativ.app.SetupActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("hosted_title", game.titleId());
        if (bundledTitle == null) {
            try {
                Bundle metadata = getPackageManager().getActivityInfo(setup.getComponent(),
                        PackageManager.GET_META_DATA).metaData;
                bundledTitle = metadata == null ? HostedBuild.TITLE
                        : metadata.getString("dev.vitanative.hosted_title", HostedBuild.TITLE);
            } catch (PackageManager.NameNotFoundException missing) {
                bundledTitle = "";
                return null;
            }
        }
        HostedBuild build = hostedBuildFor(game);
        if (build.experimental() && build.ready())
            return setup.putExtra("experimental_title", game.titleId()).putExtra("game_name", game.name());
        return game.titleId().equals(bundledTitle) ? setup : null;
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
                recordLibraryPlay(requested);
                return true;
            }
        }
        return false;
    }

    private boolean gameStorageUnavailable(Game game) {
        return GameDataStorage.unavailable(hostedBuildFor(game));
    }

    private String gameStatus(Game game) {
        if (gameStorageUnavailable(game)) return getString(R.string.game_storage_unavailable);
        if (installed(game)) return "Ready to play";
        if (AndroidBuildService.building(game.titleId())) return "Building";
        if (AndroidBuildService.queued(game.titleId())) return getString(R.string.build_queued);
        return hasBuildPath(game) ? "Build needed" : "Not supported yet";
    }

    private String primaryLabel(Game game) {
        if (gameStorageUnavailable(game)) return getString(R.string.open_storage_settings);
        if (installed(game)) return getString(R.string.play);
        if (AndroidBuildService.building(game.titleId()) || AndroidBuildService.queued(game.titleId())) return getString(R.string.view_build);
        return hasBuildPath(game) ? getString(R.string.build) : getString(R.string.unavailable);
    }

    // The same tile action opens an installed game or passes a discovered source URI to the build screen.
    private void primaryGameAction(Game game) {
        if (gameStorageUnavailable(game)) {
            openNativeStorage();
            status.setText(R.string.native_storage_disconnected);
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

    private void handleLaunch(Intent intent) {
        if (intent == null) return;
        if (RETURN_TO_LIBRARY.equals(intent.getAction())) {
            // The native process can shut down during SDL's exit. Take the snapshot here after its save lock clears.
            VitaNativeStorage.syncSaves(this, intent.getStringExtra(TITLE_ID), 10_000);
            setIntent(new Intent(Intent.ACTION_MAIN));
            switchTab(Tab.LIBRARY, false);
            return;
        }
        String id;
        if (Intent.ACTION_VIEW.equals(intent.getAction())) {
            Uri data = intent.getData();
            if (data == null || !data.isHierarchical()) return;
            if ("vitanative".equals(data.getScheme()) && "play".equals(data.getHost())) {
                id = data.getPathSegments().size() == 1 ? FrontendLaunch.titleId(data.getLastPathSegment()) : null;
            } else if ("content".equals(data.getScheme()) || "file".equals(data.getScheme())) {
                String path = intent.getStringExtra("vita_path");
                if (path == null || !path.toLowerCase(java.util.Locale.ROOT).endsWith(".psvita"))
                    path = data.getLastPathSegment();
                id = FrontendLaunch.markerTitle(path);
            } else return;
        } else if (PLAY.equals(intent.getAction())) id = FrontendLaunch.titleId(intent.getStringExtra(TITLE_ID));
        else return;
        if (id == null) {
            setIntent(new Intent(Intent.ACTION_MAIN));
            launchError("Pass a Vita title ID or vitanative://play/TITLE_ID.");
            return;
        }
        Game requested = libraryGame(id);
        boolean alreadyInstalled = requested != null && installed(requested);
        boolean buildPath = catalogLoaded && requested != null && !alreadyInstalled && hasBuildPath(requested);
        var route = FrontendLaunch.route(alreadyInstalled, catalogLoaded, libraryRefreshFailed && !scanning, buildPath);
        if (route == FrontendLaunch.Route.WAIT_FOR_CATALOG) return;
        setIntent(new Intent(Intent.ACTION_MAIN));
        if (route == FrontendLaunch.Route.CATALOG_UNAVAILABLE) {
            launchError("The library scan couldn't finish. Refresh the library, then open the shortcut again.");
            return;
        }
        if (route == FrontendLaunch.Route.UNSUPPORTED) {
            launchError("This game has no supported native build.");
            return;
        }
        selected = requested;
        filter = 0;
        regionFilter = LibraryRegion.ALL;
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
        if (hosted != null) {
            launch.putExtra("vita_profile", profiles.active().id());
            launch.putExtra("vita_cache_version", game.version());
            for (String key : new String[]{"hud_position", "hud_size", "hud_opacity"}) {
                int choice = applyGraphics ? effectiveChoice(game, key) : 0;
                launch.putExtra("vita_" + key, choice == 0 ? defaultChoice(key) : choice);
            }
            launch.putExtra("vita_cache_driver", "system");
            for (String option : new String[]{"rear_speed","rear_axis","gyro_calibrate",
                    "ratio_w","ratio_h","output_w","output_h","hud_mask",
                    "fsr_input","fsr_sharp","protect_text","power_guard"})
                launch.putExtra("vita_" + option, applyGraphics ? effectiveChoice(game, option) : 0);
            for (String option : new String[]{"dynamic_scale", "cpu_hint", "zero_scale"})
                launch.putExtra("vita_" + option, applyGraphics ? effectiveChoice(game, option) : 1);
            launch.putExtra("vita_warmup", applyGraphics ? effectiveChoice(game, "shader_warmup") : 2);
            launch.putExtra("vita_pipelines", applyGraphics ? effectiveChoice(game, "pipelines") : 2);
            launch.putExtra("vita_adaptive_fg", effectiveChoice(game, "adaptive_fg") != 1);
            launch.putExtra("vita_fg_quality", effectiveChoice(game, "fg_quality") == 2);
            launch.putExtra("vita_fg_flow", effectiveChoice(game, "fg_flow"));
            launch.putExtra("vita_fg_cuts", effectiveChoice(game, "fg_cuts") == 2);
            launch.putExtra("vita_fg_multiplier", Math.max(2, Math.min(4, effectiveChoice(game, "fg_multiplier") + 1)));
            launch.putExtra("vita_lsfg", applyGraphics && effectiveChoice(game, "lsfg") == 2
                    && FrameGeneration.available(this) && FrameGeneration.ready(this));
            launch.putExtra("vita_zerofg", applyGraphics && effectiveChoice(game, "lsfg") == 3
                    && FrameGeneration.zeroAvailable(this));
            launch.putExtra("vita_backup", getSharedPreferences("automatic-backups", MODE_PRIVATE)
                    .getBoolean(game.titleId(), false));
        }
        if (applyGraphics && supportsGraphics(launch)) {
            Bundle graphics = new Bundle();
            for (String key : new String[]{"render_scale", "post_aa", "sharpen", "fps_overlay", "touch_controls"}) {
                int value = effectiveChoice(game, key);
                graphics.putInt(key, value == 0 ? defaultChoice(key) : value);
            }
            graphics.putBoolean("exact_half", effectiveChoice(game, "exact_half") == 2);
            graphics.putBoolean("trial60", preferences.getBoolean(key(game, "trial60"), false));
            graphics.putString("runtime_settings", runtimeSettings.serialize(preferences, game,
                    hosted == null ? java.util.Set.of(GameFrameRates.OWN) : supportedFrameRates(game)));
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
                if (hosted != null) launch.putExtra("vita_driver_name", new GpuDrivers(this).label(driver));
                if (hosted != null) launch.putExtra("vita_cache_driver", driver + "\n" + graphics.getString("driver_revision"));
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
                        if (hosted == null) recordLibraryPlay(game);
                        return;
                    } catch (IllegalArgumentException | SecurityException ignored) {
                        // Android may disconnect or revoke access to the display between checks.
                    }
                }
            }
            startActivity(launch);
            if (hosted == null) recordLibraryPlay(game);
        } catch (ActivityNotFoundException | SecurityException error) {
            launchError("Could not open the installed native build.");
        }
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == BuildResultNotifications.PERMISSION_REQUEST && active == Tab.SETTINGS
                && section == Section.LIBRARY && editingGame == null && librarySettings.showingBuilds()) {
            showPage(false);
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == ADD_GAME_FOLDER || request == ADD_GAME_ZIP) {
            if (result == RESULT_OK && data != null && data.getData() != null) {
                Uri source = data.getData();
                boolean folder = request == ADD_GAME_FOLDER;
                runFileTask("Could not identify the game",
                        () -> new LibraryFiles(this).inspectBuildSource(source, folder),
                        game -> reviewGameInput(source, folder, game));
            }
            return;
        }
        if (request == IMPORT_PATCH_PLAN) {
            String title = patchPickerTitle;
            String profile = patchPickerProfile;
            patchPickerTitle = patchPickerProfile = null;
            if (HostedBuild.validTitle(title) && profiles.active().id().equals(profile)
                    && result == RESULT_OK && data != null && data.getData() != null) {
                Uri document = data.getData();
                if (!"content".equals(document.getScheme())) {
                    saveResult("Choose a local patch file through the Android picker.");
                    return;
                }
                var store = new PatchPlanStore(getFilesDir().toPath(), profile, title);
                runFileTask("Could not import patch file", () -> {
                    try (var input = getContentResolver().openInputStream(document)) {
                        return store.add(input);
                    }
                }, snapshot -> patchPlanDialog(title, profile, store, snapshot));
            }
            return;
        }
        if (request == IMPORT_COVER) {
            String title = coverPickerTitle;
            coverPickerTitle = null;
            if (HostedBuild.validTitle(title) && result == RESULT_OK && data != null && data.getData() != null)
                previewCover(title, data.getData());
            return;
        }
        if (request == EXPORT_FRONTEND) {
            String content = frontendText;
            frontendText = null;
            if (result == RESULT_OK && data != null && data.getData() != null && content != null)
                runFileTask("Launcher export failed", () -> {
                    try (var out = getContentResolver().openOutputStream(data.getData(),"wt")) {
                        if (out == null) throw new IOException("Cannot write shortcut");
                        out.write(content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    }
                    return "Launcher file exported";
                }, message -> Toast.makeText(this,message,Toast.LENGTH_SHORT).show());
            return;
        }
        if (request == IMPORT_GRAPHICS || request == EXPORT_GRAPHICS) {
            String id = graphicsTitle, profile = graphicsProfile;
            graphicsTitle = graphicsProfile = null;
            if (result != RESULT_OK || data == null || data.getData() == null || id == null) return;
            Game game = libraryGame(id);
            if (game == null || !profiles.active().id().equals(profile)) {
                Toast.makeText(this, "Reopen the game in the original profile.", Toast.LENGTH_LONG).show();
                return;
            }
            var prefs = preferences;
            Uri uri = data.getData();
            if (request == EXPORT_GRAPHICS) {
                runFileTask("Could not export graphics settings", () -> GamePreferences.export(this, uri, prefs, game),
                        message -> Toast.makeText(this, message, Toast.LENGTH_SHORT).show());
            } else {
                runFileTask("Could not import graphics settings", () -> GamePreferences.read(this, uri, game), choices ->
                        new AlertDialog.Builder(this).setTitle("Import settings for " + game.name() + "?")
                                .setMessage("Replace " + choices.size() + " graphics options for this game. Your driver stays unchanged.")
                                .setNegativeButton("Cancel", null).setPositiveButton("Import", (dialog, which) -> {
                                    if (!profiles.active().id().equals(profile)) return;
                                    var editor = prefs.edit();
                                    choices.forEach(editor::putInt);
                                    editor.apply();
                                    refreshSettings(false);
                                }).show());
            }
            return;
        }
        if (request == IMPORT_LSFG) {
            if (result == RESULT_OK && data != null && data.getData() != null) {
                saveResult("Converting and verifying shaders…");
                runFileTask("Shader import failed", () -> FrameGeneration.install(this, data.getData()), message -> {
                    showPage(false);
                    saveResult(message);
                });
            }
            return;
        }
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
            if (result == RESULT_OK && data != null) {
                java.util.ArrayList<Uri> imports = new java.util.ArrayList<>();
                if (data.getClipData() != null) {
                    for (int i = 0; i < data.getClipData().getItemCount(); i++) imports.add(data.getClipData().getItemAt(i).getUri());
                } else if (data.getData() != null) imports.add(data.getData());
                status.setText("Reading driver packages…");
                new Thread(() -> {
                    GpuDrivers drivers = new GpuDrivers(this);
                    int added = 0;
                    for (Uri uri : imports) {
                        try {
                            GpuDrivers.Driver driver = drivers.inspect(uri);
                            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            drivers.add(driver);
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
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setTypeface(Typeface.DEFAULT, size > 19 ? Typeface.BOLD : Typeface.NORMAL);
        parent.addView(text, new LinearLayout.LayoutParams(-1, -2));
        return text;
    }

    private Button action(LinearLayout parent, String label, boolean primary, Runnable handler) {
        Button button = actionButton(label, primary, handler);
        LinearLayout.LayoutParams position = new LinearLayout.LayoutParams(
                parent.getOrientation() == LinearLayout.VERTICAL ? -1 : -2, dp(54));
        position.setMargins(0, dp(6), dp(8), 0);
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
