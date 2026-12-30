package dev.vitanative.library;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.format.Formatter;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Collects build inputs and displays service state. The activity can be recreated while the service keeps working. */
public final class AndroidBuildActivity extends Activity {
    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(AppInterfaceLanguage.wrap(base));
    }

    private static final int GAME = 1;
    private static final int FIRMWARE = 2;
    private static final int EXPORT_LOG = 3;
    private static final int GAME_FOLDER = 4;
    private static final int GAME_LICENSE = 5;
    private static final int GAME_UPDATE = 6;
    private Uri updatePackage;
    private boolean updateSubmitted;
    private Button updatePicker;
    private TextView updateReviewRow;
    private GameUpdateReview.Installed reviewedInstalled;
    private GameUpdateReview.Revision reviewedUpdate;
    private boolean checkingUpdate, wasUpdating;
    private BuildStorageReview.Estimate buildSpaceEstimate;
    private ChecklistRow gameDataSpace;
    private int updateReviewSequence;
    private static final int PROGRESS_MAX = 1000;
    private static final int LOW_BATTERY_PERCENT = 20;
    private LibraryAccessibility accessibility;
    private LibraryTheme theme;
    private int BG,PANEL,OUTLINE,ACCENT,FOCUS,FG,MUTED,WARN;

    private int ink(int role){
        boolean dark=(getResources().getConfiguration().uiMode&android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                ==android.content.res.Configuration.UI_MODE_NIGHT_YES;
        return accessibility.highContrast()?accessibility.color(role):theme.color(role,dark);
    }

    private void loadAppearance(){
        var preferences=new UserProfiles(this).settings().getAll();
        accessibility=LibraryAccessibility.restore(preferences);
        theme=LibraryTheme.restore(preferences);
        BG=ink(BrandColors.BACKGROUND);
        PANEL=ink(BrandColors.SURFACE);
        OUTLINE=ink(BrandColors.OUTLINE);
        ACCENT=ink(BrandColors.ACTIVE);
        FOCUS=ink(BrandColors.HIGHLIGHT);
        FG=ink(BrandColors.TEXT);
        MUTED=ink(BrandColors.SUBTLE);
        WARN=accessibility.highContrast()?FG:Color.luminance(PANEL)>.4f?0xff8c3400:0xffffda97;
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable update = new Runnable() {
        @Override public void run() {
            renderState();
            handler.postDelayed(this, 1250);
        }
    };
    private HostedBuild target;
    private String externalBuildProfile;
    private Bundle settingsRebuild;
    private Uri game;
    private FirmwareStore firmware;
    private boolean preparingFirmware;
    private boolean firmwareOnly;
    private String firmwareError = "";
    private Uri license;
    private boolean supportsPup;
    private ChecklistRow storageCheck;
    private ChecklistRow gameChecklist, firmwareChecklist, destinationChecklist;
    private TextView checklistResult;
    private TextView compatibilityEdition, compatibilityInput, compatibilityProfile, compatibilityOptional;
    private FirmwareArchive.OptionalInventory optionalInventory;
    private boolean checkingOptionalInventory = true; // First check starts in onResume.
    private int optionalInventoryGeneration;
    private LinearLayout checksCard;
    private BuildPreflight.Destination destination = BuildPreflight.Destination.CHECKING;
    private boolean checkingDestination;
    private long nextDestinationCheck;
    private ChecklistRow batteryCheck;
    private ChecklistRow cpuCheck;
    private long nextCpuRead;
    private boolean cpuSampling;
    private boolean cpuPermissionDenied;
    private Button gameButton;
    private Button gameFolderButton;
    private TextView gameFeedback;
    private TextView selectedSource;
    private String sourceName = "";
    private int gameCheck;
    private boolean checkingGame;
    private boolean deferredGameCheck;
    private boolean gameRejected;
    private boolean linkedPackage;
    private boolean packageSupport;
    private String gameCheckMessage = "";
    private Button firmwareButton;
    private Button downloadFirmware;
    private TextView firmwareFeedback;
    private ProgressBar progressBar;
    private Button buildButton;
    private Button cancelButton;
    private Button pauseButton, blankScreenButton;
    private Button copyErrorButton;
    private String shareableError = "";
    private BuildAttempt priorAttempt;
    private boolean showPriorAttempt = true;
    private String revealedFailure = "";
    private Button logButton;
    private Button exportLogButton;
    private Button reportButton;
    private Button timingReportButton;
    private ChecklistRow buildFolderSpace;
    private TextView status, buildStepDetail;
    private TextView buildTelemetry;
    private ScrollView buildScroll;
    private LinearLayout gameCard;
    private LinearLayout firmwareSection;
    private LinearLayout buildCard;
    private Button nextStep;
    private LinearLayout nextSection;
    private View nextControl;
    private boolean showingProgress;
    private boolean starting;
    private String startError = "";

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        firmware = new FirmwareStore(this);
        firmwareOnly = getIntent().getBooleanExtra("firmware_only", false);
        supportsPup = AndroidBuildService.supportsPup(this);
        packageSupport = AndroidBuildService.supportsGameLicense(this);
        String titleId = getIntent() != null ? getIntent().getStringExtra("title_id") : null;
        if (titleId == null && saved != null) titleId = saved.getString("title_id");
        target = new HostedBuild(this, titleId, getIntent().getStringExtra("game_name"),
                getIntent().getStringExtra("game_version"));
        externalBuildProfile = getIntent().getStringExtra(FrontendLaunch.EXTERNAL_BUILD_PROFILE);
        settingsRebuild=getIntent().getBundleExtra(SettingsRebuildRequest.EXTRA);
        if (!firmwareOnly) {
            String buildTitle = target.titleId;
            new Thread(() -> {
                BuildAttempt last = BuildAttemptStore.latest(this, buildTitle);
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed() && showPriorAttempt) {
                        priorAttempt = last;
                        renderState();
                    }
                });
            }, "vita-build-history").start();
        }
        game = getIntent().getParcelableExtra("game_source");
        if (saved != null) {
            updatePackage = saved.getParcelable("updatePackage");
            updateSubmitted = saved.getBoolean("updateSubmitted");
        }
        if (saved != null) {
            game = saved.getParcelable("game");
            license = saved.getParcelable("license");
        }
        loadAppearance();
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        var config=getResources().getConfiguration();
        int padding=dp(config.screenWidthDp<650?16:36);
        page.setPadding(padding,dp(12),padding,padding);
        buildScroll = new ScrollView(this);
        buildScroll.setFillViewport(true);
        var centered=new LinearLayout(this);
        centered.setOrientation(LinearLayout.VERTICAL);
        centered.setGravity(android.view.Gravity.TOP|android.view.Gravity.CENTER_HORIZONTAL);
        if(BG==0xff080f1e)
            centered.setBackground(new GradientDrawable(GradientDrawable.Orientation.TR_BL,
                    new int[]{0xff102430,BG,0xff14192f}));
        else centered.setBackgroundColor(BG);
        buildScroll.addView(centered,new ScrollView.LayoutParams(-1,-2));
        centered.addView(page,new LinearLayout.LayoutParams(-1,-2));
        centered.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            int width=r-l, cap=dp(1280), desired=width>cap?cap:-1;
            if(width>0&&page.getLayoutParams().width!=desired){page.getLayoutParams().width=desired;page.requestLayout();}
        });
        setContentView(buildScroll);
        addPageHeader(page);
        var guide=button(page,"Setup help",false,()->SetupGuide.show(this,firmwareOnly?2:3));
        guide.requestFocusFromTouch();
        if (firmwareOnly) {
            firmwareCard(page);
            button(page, getString(R.string.back), false, this::finish);
            inspectOptionalInventory();
            renderState();
            return;
        }

        nextStep = button(page, getString(R.string.build_jump_game), false, this::jumpToNextStep);
        ((LinearLayout.LayoutParams) nextStep.getLayoutParams()).bottomMargin = dp(12);
        checksCard = card(page);
        gameChecklist = checklistRow(checksCard);
        firmwareChecklist = checklistRow(checksCard);
        destinationChecklist = checklistRow(checksCard);
        storageCheck = checklistRow(checksCard);
        batteryCheck = checklistRow(checksCard);
        cpuCheck = checklistRow(checksCard);
        cpuCheck.setText(getString(R.string.build_cpu_unavailable));
        checklistResult = text(checksCard, "", 14, FG, true);
        checklistResult.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        buildFolderSpace = checklistRow(checksCard);
        gameDataSpace = checklistRow(checksCard);
        TextView note = text(checksCard,
                getString(R.string.build_background),
                13, MUTED, false);
        note.setPadding(0, dp(6), 0, 0);

        LinearLayout compatibilityCard = card(page);
        text(compatibilityCard, getString(R.string.build_compat_title), 16, FG, true)
                .setAccessibilityHeading(true);
        compatibilityEdition = text(compatibilityCard, "", 14, MUTED, false);
        compatibilityInput = text(compatibilityCard, "", 14, MUTED, false);
        compatibilityProfile = text(compatibilityCard, "", 14, MUTED, false);
        compatibilityOptional = text(compatibilityCard, "", 14, MUTED, false);
        text(compatibilityCard, getString(R.string.build_compat_note), 13, MUTED, false);

        gameCard = card(page);
        text(gameCard, getString(R.string.build_setup_game), 16, FG, true).setAccessibilityHeading(true);
        text(gameCard, getString(packageSupport ? R.string.build_package_input : R.string.build_decrypted_input, target.gameName),
                13, MUTED, false).setPadding(0, dp(4), 0, dp(10));
        gameButton = button(gameCard, getString(R.string.build_game_zip), false, () -> pick(GAME));
        gameFolderButton = button(gameCard, getString(R.string.build_game_folder), false,
                () -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), GAME_FOLDER));
        ((LinearLayout.LayoutParams) gameFolderButton.getLayoutParams()).topMargin = dp(8);
        selectedSource = text(gameCard, "", 13, MUTED, false);
        selectedSource.setMaxLines(2);
        selectedSource.setEllipsize(android.text.TextUtils.TruncateAt.END);
        selectedSource.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        selectedSource.setVisibility(View.GONE);
        gameFeedback = text(gameCard, "", 13, MUTED, false);
        gameFeedback.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        updateReviewRow = text(gameCard, "", 13, MUTED, false);
        updateReviewRow.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        LibraryFiles.Vita3kSource vita3k = new LibraryFiles(this).vita3kSource();
        if (AndroidBuildService.supportsGameLicense(this)) {
            if (HostedBuild.experimentalEnabled(this)) {
                updatePicker = button(gameCard, "Add game update PKG (optional)", false, () -> {
                    if (updatePackage == null) pick(GAME_UPDATE);
                    else { updatePackage = null; inspectUpdateMetadata(); renderState(); }
                });
            }
            Button licenseButton = button(gameCard, getString(R.string.build_game_license), false, () -> pick(GAME_LICENSE));
            licenseButton.setTag("game-license");
            text(gameCard, vita3k != null && vita3k.licenses() != null
                            ? "Vita Native uses the matching base-game license from your linked folder when available."
                            : "Needed for encrypted executables. Use the matching .rif or work.bin from your dump.",
                    13, MUTED, false);
        }

        firmwareCard(page);

        buildCard = card(page);
        text(buildCard, getString(R.string.build_setup_native), 16, FG, true).setAccessibilityHeading(true);
        buildCard.setFocusable(true);
        status = text(buildCard, "", 14, MUTED, false);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setPadding(0, dp(4), 0, dp(8));
        buildStepDetail = text(buildCard, "", 14, MUTED, false);
        buildStepDetail.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_NONE);
        buildStepDetail.setVisibility(View.GONE);
        buildTelemetry = text(buildCard, "", 13, MUTED, false);
        buildTelemetry.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_NONE);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(PROGRESS_MAX);
        progressBar.setIndeterminate(true);
        progressBar.setProgressTintList(ColorStateList.valueOf(FOCUS));
        progressBar.setProgressBackgroundTintList(ColorStateList.valueOf(OUTLINE));
        progressBar.setIndeterminateTintList(ColorStateList.valueOf(FOCUS));
        LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(-1, -2);
        barParams.bottomMargin = dp(10);
        buildCard.addView(progressBar, barParams);
        progressBar.setVisibility(View.GONE);

        buildButton = button(buildCard, getString(R.string.build_on_device), true, this::confirmBuild);
        button(buildCard, "Manage build queue", false, () -> AndroidBuildService.showQueue(this));

        pauseButton = button(buildCard, getString(R.string.build_pause), false, () -> {
            if (AndroidBuildService.storagePaused(target.titleId)) {
                AndroidBuildService.showQueue(this);
            } else if (!AndroidBuildService.togglePause(target.titleId)) {
                android.widget.Toast.makeText(this, R.string.build_pause_failed, android.widget.Toast.LENGTH_SHORT).show();
            }
            renderState();
        });
        pauseButton.setVisibility(View.GONE);
        blankScreenButton = button(buildCard, getString(R.string.build_blank_screen), false,
                () -> BuildBlankScreenActivity.open(this, target.titleId));
        blankScreenButton.setVisibility(View.GONE);
        cancelButton = button(buildCard, getString(R.string.build_cancel), false, () -> {
            String id = target.titleId;
            Object reviewed = AndroidBuildService.cancelHandle(id);
            if (reviewed == null) { renderState(); return; }
            new ReviewSheet.Builder(this)
                    .setTitle("Cancel " + target.titleId + "?")
                    .setMessage("Temporary files and checkpoints for this build will be cleared. Original game files and any existing playable build stay untouched.")
                    .setNegativeButton("Keep building", null)
                    .setPositiveButton("Cancel build", (d, w) -> {
                        AndroidBuildService.requestCancel(id, reviewed);
                        renderState();
                    }).show();
        });
        LinearLayout.LayoutParams cancelMargin = (LinearLayout.LayoutParams) cancelButton.getLayoutParams();
        cancelMargin.topMargin = dp(8);
        cancelButton.setLayoutParams(cancelMargin);
        cancelButton.setVisibility(View.GONE);

        copyErrorButton = button(buildCard, getString(R.string.build_copy_error), false, this::copyError);
        copyErrorButton.setVisibility(View.GONE);
        logButton = button(buildCard, getString(R.string.build_log), false, this::showBuildLog);
        LinearLayout.LayoutParams logMargin = (LinearLayout.LayoutParams) logButton.getLayoutParams();
        logMargin.topMargin = dp(8);
        logButton.setLayoutParams(logMargin);
        logButton.setVisibility(View.GONE);
        exportLogButton = button(buildCard, getString(R.string.build_export_log), false, this::pickLogDestination);
        exportLogButton.setVisibility(View.GONE);
        timingReportButton = button(buildCard, getString(R.string.build_timing_preview), false, this::previewTimings);
        timingReportButton.setVisibility(View.GONE);
        reportButton = button(buildCard, getString(R.string.report_compatibility), false,
                () -> CompatibilityReport.open(this, target.titleId, target.gameName, reportGameVersion(), target));
        reportButton.setVisibility(View.GONE);

        if (settingsRebuild!=null){game=null;license=null;updatePackage=null;}
        else if (saved == null && updatePicker != null && !hasPendingBuild())
            updatePackage = getIntent().getParcelableExtra("local_update");
        checkGameFolder();
        inspectOptionalInventory();
        renderState();
        if (saved == null && updatePicker != null && getIntent().getBooleanExtra("choose_update", false)
                && !hasPendingBuild()) pick(GAME_UPDATE);
    }

    @Override protected void onResume() {
        super.onResume();
        if(firmwareOnly)inspectOptionalInventory();
        if (!firmwareOnly) {
            buildFolderSpace.setText(BuildFolderSpace.summary(this, new VitaNativeStorage(this).gameLocation(target.titleId)));
            nextDestinationCheck = 0;
            inspectOptionalInventory();
            if (!hasPendingBuild()) inspectUpdateMetadata();
        }
        handler.post(update);
    }

    @Override protected void onPause() {
        handler.removeCallbacks(update);
        super.onPause();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString("title_id", target.titleId);
        state.putParcelable("game", game);
        state.putParcelable("updatePackage", updatePackage);
        state.putBoolean("updateSubmitted", updateSubmitted);
        state.putParcelable("license", license);
        super.onSaveInstanceState(state);
    }

    private void pick(int request) {
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        if (request == FIRMWARE && !supportsPup || request == GAME && !packageSupport) {
            picker.putExtra(Intent.EXTRA_MIME_TYPES,
                    new String[]{"application/zip", "application/x-zip-compressed", "application/octet-stream"});
        }
        if (request == GAME_LICENSE && game != null && android.provider.DocumentsContract.isTreeUri(game)
                && "com.android.externalstorage.documents".equals(game.getAuthority())) {
            String id = LibraryFiles.isTreeSelection(game)
                    ? android.provider.DocumentsContract.getTreeDocumentId(game)
                    : android.provider.DocumentsContract.getDocumentId(game);
            String suffix = "/app/" + target.titleId;
            if (id.endsWith(suffix)) {
                String root = id.substring(0, id.length() - suffix.length());
                picker.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI,
                        android.provider.DocumentsContract.buildDocumentUri(game.getAuthority(),
                                root + "/license/" + target.titleId));
            }
        }
        startActivityForResult(picker, request);
    }

    private String firmwareAction() {
        return supportsPup ? getString(R.string.build_firmware_pup) : getString(R.string.build_firmware_zip);
    }

    private void firmwareCard(LinearLayout page) {
        LinearLayout card = firmwareSection = card(page);
        text(card, getString(firmwareOnly ? R.string.firmware_setup : R.string.build_setup_firmware), 16, FG, true)
                .setAccessibilityHeading(true);
        text(card, getString(supportsPup ? R.string.firmware_phone_help : R.string.build_firmware_zip_help),
                13, MUTED, false).setPadding(0, dp(4), 0, dp(10));
        firmwareFeedback = text(card, "", 13, MUTED, false);
        firmwareFeedback.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        firmwareButton = button(card, firmwareAction(), false, () -> pick(FIRMWARE));
        if(new LibraryFiles(this).vita3kSource()!=null)
            button(card,"Import linked firmware",false,this::importLinkedFirmware);
        text(card,"Prepared compatible builds and library access do not require firmware. This classic recompilation route uses verified firmware modules.",
                13,MUTED,false);
        if (supportsPup) {
            downloadFirmware = button(card, getString(R.string.build_download_firmware), true,
                    () -> new ReviewSheet.Builder(this).setTitle("Download official PS Vita 3.74?")
                            .setMessage("Download approximately 134 MB from Sony. The full file and prepared modules are verified before replacing any existing firmware.")
                            .setNegativeButton("Cancel",null).setPositiveButton("Download",(d,w)->prepareFirmware(firmware::download)).show());
            button(card, getString(R.string.firmware_sony_support), false, () ->
                    openFirmwareLink(FirmwareLinks.officialPage(getResources().getConfiguration().getLocales().get(0))));
        } else {
            button(card, getString(R.string.build_firmware_guide), false, () -> openFirmwareLink(
                    "https://github.com/EyitoCODE/vita-native/blob/main/docs/building.md#prepare-firmware-for-the-public-apk"));
        }
    }

    private void openFirmwareLink(String url) {
        if (OnlineRequests.disconnected(this)) {
            new ReviewSheet.Builder(this).setMessage(R.string.online_connection_required)
                    .setPositiveButton(R.string.cancel, null).show();
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE));
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            new ReviewSheet.Builder(this).setTitle("Browser unavailable").setMessage(url)
                    .setPositiveButton("Copy link", (copy, choice) ->
                            getSystemService(android.content.ClipboardManager.class)
                                    .setPrimaryClip(ClipData.newPlainText("Firmware preparation", url)))
                    .setNegativeButton("Close", null).show();
        }
    }

    private void importLinkedFirmware(){
        LibraryFiles files=new LibraryFiles(this);var source=files.vita3kSource();if(source==null||preparingFirmware)return;
        new ReviewSheet.Builder(this).setTitle("Import verified firmware from linked folder?")
                .setMessage("Only compatible local modules are copied. Existing firmware is replaced only after verification; no network download.")
                .setNegativeButton("Cancel",null).setPositiveButton("Import",(d,w)->prepareFirmware(()->firmware.importLinked(files,source,true))).show();
    }

    @FunctionalInterface
    private interface FirmwarePreparation { void run() throws Exception; }

    private void prepareFirmware(FirmwarePreparation operation) {
        if (preparingFirmware) return;
        firmwareError = "";
        preparingFirmware = true;
        optionalInventoryGeneration++;
        optionalInventory = null;
        checkingOptionalInventory = false;
        renderState();
        new Thread(() -> {
            String reason;
            try {
                operation.run();
                reason = "";
            } catch (Exception error) {
                android.util.Log.w("VitaNativeFirmware", "Could not prepare firmware", error);
                reason = error instanceof IOException && error.getMessage() != null
                        ? error.getMessage() : getString(R.string.firmware_prepare_failed);
            }
            String result = reason;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                preparingFirmware = false;
                firmwareError = result;
                inspectOptionalInventory();
                renderState();
            });
        }, "vita-firmware-check").start();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        if (request == EXPORT_LOG) {
            exportLog(data.getData());
            return;
        }
        if (request != GAME && request != GAME_FOLDER && request != FIRMWARE && request != GAME_LICENSE && request != GAME_UPDATE) return;
        try {
            getContentResolver().takePersistableUriPermission(data.getData(), Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException temporaryGrant) {
            android.util.Log.w("VitaNativeBuild", "Build input provider offers temporary access", temporaryGrant);
        }
        if (request == GAME || request == GAME_FOLDER) {
            if (!data.getData().equals(game)) {
                license = null;
                updatePackage = null;
                inspectUpdateMetadata();
            }
            game = data.getData();
            checkGameFolder();
        }
        else if (request == FIRMWARE) prepareFirmware(() -> firmware.select(data.getData()));
        else if (request == GAME_LICENSE) license = data.getData();
        else if (request == GAME_UPDATE) {
            updatePackage = data.getData();
            if (!hasPendingBuild()) AndroidBuildService.clearResult(target.titleId);
            inspectUpdateMetadata();
        }
        startError = "";
        renderState();
    }

    private void checkGameFolder() {
        int check = ++gameCheck;
        Uri folder = game;
        gameRejected = false;
        deferredGameCheck = false;
        linkedPackage = false;
        sourceName = "";
        boolean usesExistingData = target.hasData();
        HostedBuild checkedTarget = target;
        checkingGame = folder != null && !usesExistingData;
        gameCheckMessage = checkingGame ? "Checking game input..." : "";
        if (folder == null || usesExistingData) return;
        new Thread(() -> {
            LibraryFiles files = new LibraryFiles(this);
            String name = files.displayName(folder);
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing() || check != gameCheck) return;
                sourceName = name;
                renderState();
            });
            VitaExecutable executable = null;
            boolean packageInput = false, deferred = false;
            String error = "";
            try {
                if (android.provider.DocumentsContract.isTreeUri(folder) && files.buildFolder(folder)) {
                    executable = files.checkBuildFolder(folder, checkedTarget.titleId, packageSupport);
                } else {
                    var file = files.checkBuildFile(folder, checkedTarget.titleId, packageSupport, checkedTarget.experimental());
                    executable = file.executable();
                    packageInput = file.linkedPackage();
                    deferred = file.deferred();
                }
            } catch (IOException failure) {
                error = failure.getMessage() == null ? getString(R.string.build_game_unreadable) : failure.getMessage();
            } catch (RuntimeException failure) {
                android.util.Log.w("VitaNativeBuild", "Could not read game folder", failure);
                error = getString(R.string.build_game_unreadable);
            }
            VitaExecutable result = executable;
            boolean isPackage = packageInput, deferredValidation = deferred;
            String reason = error;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing() || check != gameCheck) return;
                checkingGame = false;
                linkedPackage = isPackage;
                deferredGameCheck = deferredValidation;
                gameRejected = result == null && !deferredValidation;
                gameCheckMessage = gameRejected ? reason : deferredValidation
                        ? "Could not inspect the ZIP here. Vita Native will check it during import."
                        : result == VitaExecutable.PFS ? getString(R.string.build_pfs_license) : result == VitaExecutable.SELF
                        ? getString(R.string.build_executable_self_supported)
                        : result == VitaExecutable.PLAIN_SELF ? getString(R.string.build_executable_self_plain)
                        : getString(R.string.build_executable_ready, result.fileName);
                renderState();
            });
        }, "vita-game-folder-check").start();
    }

    private void inspectUpdateMetadata() {
        int generation = ++updateReviewSequence;
        Uri uri = updatePackage;
        HostedBuild build = target;
        checkingUpdate = true;
        reviewedUpdate = null;
        buildSpaceEstimate = null;
        new Thread(() -> {
            var installed = GameUpdateReview.installed(build.root, build.titleId, build.hasData());
            GameUpdateReview.Revision candidate = null;
            if (uri != null) {
                try { candidate = new LibraryFiles(this).updateMetadata(uri); }
                catch (IOException | RuntimeException unavailable) { /* Streaming providers may lack preview metadata. */ }
            }
            var selected = candidate;
            var estimate = BuildStorageReview.inspect(this, build, uri);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || generation != updateReviewSequence
                        || target != build || !java.util.Objects.equals(uri, updatePackage)) return;
                reviewedInstalled = installed;
                reviewedUpdate = selected;
                buildSpaceEstimate = estimate;
                checkingUpdate = false;
                renderState();
            });
        }, "vita-update-metadata").start();
    }

    private String reportGameVersion() {
        var installed = reviewedInstalled;
        if (checkingUpdate) return "";
        if (installed != null && installed.revision() != null) return installed.revision().version();
        return target.hasData() ? "" : target.gameVersion;
    }

    private String updateReview(boolean building) {
        var live = reviewedInstalled;
        String installed;
        if (building) installed = getString(R.string.build_revision_after_build);
        else if (checkingUpdate || live == null) installed = getString(R.string.build_revision_checking);
        else if (live.recovering()) installed = getString(R.string.build_revision_recovery);
        else if (!live.prepared()) installed = getString(R.string.build_revision_not_prepared);
        else if (live.revision() == null || live.revision().version().isEmpty())
            installed = getString(R.string.build_revision_unknown);
        else installed = getString(R.string.build_revision_installed, live.revision().version());
        if (updatePackage == null) return installed;

        String detail;
        if (building) detail = getString(R.string.build_update_running);
        else if (checkingUpdate) detail = getString(R.string.build_update_checking);
        else detail = switch (GameUpdateReview.compare(target.titleId, live, reviewedUpdate)) {
            case UNVERIFIED -> getString(R.string.build_update_version_unavailable);
            case WRONG_TITLE -> getString(R.string.build_update_wrong_title);
            case NOT_UPDATE -> getString(R.string.build_update_wrong_type);
            case WRONG_EDITION -> getString(R.string.build_update_wrong_edition, reviewedUpdate.version());
            case NOT_NEWER -> getString(R.string.build_update_not_newer, reviewedUpdate.version());
            case REVIEWED -> getString(R.string.build_update_candidate, reviewedUpdate.version());
        };
        return installed + "\n" + detail;
    }

    private String buildStorageReview(boolean details) {
        var estimate = buildSpaceEstimate;
        if (estimate == null) return getString(R.string.build_space_sampling)
                + (details ? "\n" + getString(R.string.build_space_final_unknown) : "");
        String route = switch (estimate.destination()) {
            case INTERNAL -> getString(R.string.build_space_game_internal);
            case UNAVAILABLE -> getString(R.string.build_space_game_unavailable);
            case LINKED -> estimate.volume().isEmpty() ? getString(R.string.build_space_game_linked)
                    : getString(R.string.build_space_game_volume, estimate.volume());
        };
        if (estimate.volumeFree() >= 0)
            route = getString(R.string.build_space_game_available, route,
                    Formatter.formatShortFileSize(this, estimate.volumeFree()));
        String copy = switch (estimate.work()) {
            case REUSE -> getString(R.string.build_space_reuse_existing);
            case NEW_COPY -> getString(R.string.build_space_new_copy);
            case UPDATE_COPY -> estimate.gameCopyBytes() < 0 ? getString(R.string.build_space_update_unknown)
                    : getString(R.string.build_space_update_copy,
                            Formatter.formatShortFileSize(this, estimate.gameCopyBytes()));
        };
        String text = route + "\n" + copy;
        if (estimate.hasUpdate()) text += "\n" + (estimate.updateArchiveBytes() < 0
                ? getString(R.string.build_space_update_pkg_unknown)
                : getString(R.string.build_space_update_pkg,
                        Formatter.formatShortFileSize(this, estimate.updateArchiveBytes())));
        if (details && estimate.work() == BuildStorageReview.Work.UPDATE_COPY) {
            long subtotal = BuildStorageReview.internalStageSubtotal(estimate);
            if (subtotal >= 0) text += "\n" + getString(R.string.build_space_update_internal_subtotal,
                    Formatter.formatShortFileSize(this, subtotal));
            if (estimate.destination() == BuildStorageReview.Destination.LINKED)
                text += "\n" + getString(R.string.build_space_do_not_add_free);
            text += "\n\n" + (estimate.gameCopyBytes() < 0 ? getString(R.string.build_space_rollback_game_unknown)
                    : getString(R.string.build_space_rollback_game,
                            Formatter.formatShortFileSize(this, estimate.gameCopyBytes())));
            if (estimate.oldModuleBytes() > 0)
                text += "\n" + getString(R.string.build_space_rollback_native,
                        Formatter.formatShortFileSize(this, estimate.oldModuleBytes()));
            else if (estimate.oldModuleBytes() < 0)
                text += "\n" + getString(R.string.build_space_rollback_native_unknown);
            text += "\n" + getString(R.string.build_space_rollback_lifetime);
        }
        if (details) text += "\n\n" + getString(R.string.build_space_final_unknown);
        return text;
    }

    private boolean hasGameInput() {
        return target.hasData() || game != null && !checkingGame && !gameRejected;
    }

    private boolean settingsRebuildActive(){
        return settingsRebuild!=null&&SettingsRebuildRequest.matches(this,target,settingsRebuild);
    }

    private boolean externalBuildCurrent() {
        if(settingsRebuild!=null&&!settingsRebuildActive()){
            new ReviewSheet.Builder(this).setTitle(R.string.settings_rebuild_title)
                    .setMessage(R.string.settings_rebuild_stale).setPositiveButton("OK",(d,w)->finish()).show();
            return false;
        }
        if (externalBuildProfile == null) return true;
        if (!externalBuildProfile.equals(UserProfiles.activeId(this)) || target.ready()) {
            new ReviewSheet.Builder(this).setTitle(R.string.frontend_build_title)
                    .setMessage(target.ready() ? R.string.frontend_build_now_ready : R.string.frontend_build_stale)
                    .setPositiveButton("OK", (d, which) -> finish()).show();
            return false;
        }
        return true;
    }

    private void confirmBuild() {
        if(settingsRebuild!=null&&target.ready()&&!settingsRebuildActive()){finish();return;}
        if (!externalBuildCurrent()) return;
        if (target.ready() && updatePackage == null && settingsRebuild==null) {
            finish();
            return;
        }
        long freeBytes = getFilesDir().getUsableSpace();
        if (hasPendingBuild() || !checkBeforeSubmitting(freeBytes)) return;

        BatteryStatus battery = batteryStatus();
        StringBuilder message = new StringBuilder()
                .append("Building ").append(target.gameName).append(" (").append(target.titleId)
                .append(" / ").append(target.gameVersion.isEmpty()
                        ? getString(R.string.frontend_build_version_unknown) : target.gameVersion)
                .append(") compiles the native game module on this device.\n\n")
                .append("• ").append(getString(R.string.build_space_internal_work,
                        Formatter.formatShortFileSize(this, freeBytes))).append("\n")
                .append("• Time & background: runs in the background and can take several minutes. Do not force-close the app.\n")
                .append("• Power: keep your device charged while building.");
        message.append("\n\n").append(getString(R.string.frontend_build_space,
                Formatter.formatShortFileSize(this, BuildPreflight.REQUIRED_SPACE_BYTES),
                Formatter.formatShortFileSize(this, freeBytes)));
        message.append("\n\n").append(buildStorageReview(true));
        if (updatePackage != null) message.append("\n\n").append(updateReview(false)).append("\n\n")
                .append(getString(R.string.build_update_rebuild));
        if (battery.percent >= 0 && !battery.charging && battery.percent < LOW_BATTERY_PERCENT) {
            message.append("\n\nWarning: Battery is at ").append(battery.percent)
                    .append("% and not charging. Plug in a charger so Android does not stop the build.");
        }

        boolean upgrading = updatePackage != null && target.hasData();
        boolean rebuilding=settingsRebuild!=null||upgrading;
        if(settingsRebuild!=null)message.append("\n\n").append(getString(R.string.settings_rebuild_message));
        new ReviewSheet.Builder(this)
                .setTitle(settingsRebuild!=null?getString(R.string.settings_rebuild_title):upgrading ? "Rebuild for game update?" : "Start on-device build?")
                .setMessage(message.toString())
                .setNegativeButton(rebuilding ? getString(R.string.settings_rebuild_later) : getString(R.string.cancel), null)
                .setPositiveButton(rebuilding ? getString(R.string.settings_rebuild_now) : getString(R.string.start_build),
                        (dialog, which) -> startBuild())
                .show();
    }

    // Pass the selected URIs to the foreground service. The build screen only observes and cancels the job.
    private void startBuild() {
        if (!externalBuildCurrent()) return;
        if (hasPendingBuild() || !checkBeforeSubmitting(getFilesDir().getUsableSpace())) return;
        Intent intent = new Intent(this, AndroidBuildService.class)
                .putExtra("title_id", target.titleId)
                .putExtra("game_name", target.gameName)
                .putExtra("game_version", target.gameVersion)
                .putExtra("game", game)
                .putExtra("updatePackage", updatePackage)
                .putExtra(GameUpdateReview.APPROVAL_EXTRA,
                        GameUpdateReview.approvalToken(target.titleId, reviewedInstalled, reviewedUpdate))
                .putExtra("license", license);
        if(settingsRebuild!=null)intent.putExtra(SettingsRebuildRequest.EXTRA,new Bundle(settingsRebuild));
        try {
            startError = "";
            starting = true;
            showPriorAttempt = false;
            priorAttempt = null;
            updateSubmitted = updatePackage != null;
            AndroidBuildService.clearResult(target.titleId);
            startForegroundService(intent);
        } catch (RuntimeException error) {
            android.util.Log.e("VitaNativeBuild", "Could not start the build service", error);
            starting = false;
            updateSubmitted = false;
            startError = "Android couldn't start the build service.";
        }
        renderState();
    }

    private void copyError() {
        if (shareableError.isEmpty()) return;
        var clipboard = getSystemService(android.content.ClipboardManager.class);
        if (clipboard == null) return;
        String summary = shareableError;
        new ReviewSheet.Builder(this).setTitle("Preview error summary").setMessage(summary)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Copy summary", (dialog, which) -> {
                    clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.build_copy_error), summary));
                    if (android.os.Build.VERSION.SDK_INT < 33)
                        android.widget.Toast.makeText(this, R.string.build_error_copied,
                                android.widget.Toast.LENGTH_SHORT).show();
                }).show();
    }

    private void previewTimings() {
        if (hasPendingBuild()) return;
        String summary = AndroidBuildService.timingReport(target.titleId);
        if (summary.isEmpty()) return;
        var clipboard = getSystemService(android.content.ClipboardManager.class);
        if (clipboard == null) return;
        new ReviewSheet.Builder(this).setTitle(R.string.build_timing_preview)
                .setMessage(getString(R.string.build_timing_preview_body, summary))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.build_timing_copy, (dialog, which) ->
                        clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.build_timing_preview), summary)))
                .show();
    }

    private void showBuildLog() {
        Path log = target.root.resolve("build.log");
        String content;
        try {
            if (!Files.isRegularFile(log)) {
                content = "No build log found.";
            } else {
                try (var input = Files.newInputStream(log)) {
                    long skip = Math.max(0, Files.size(log) - 6000);
                    while (skip > 0) {
                        long skipped = input.skip(skip);
                        if (skipped == 0) break;
                        skip -= skipped;
                    }
                    content = new String(StreamReads.read(input, 6000), StandardCharsets.UTF_8);
                }
            }
        } catch (IOException error) {
            content = "Could not read build log: " + error.getMessage();
        }
        new ReviewSheet.Builder(this)
                .setTitle("Build log")
                .setMessage(content)
                .setPositiveButton("Close", null)
                .show();
    }

    private void pickLogDestination() {
        try {
            startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain")
                    .putExtra(Intent.EXTRA_TITLE, "vita-native-" + target.titleId + "-build.log"), EXPORT_LOG);
        } catch (ActivityNotFoundException unavailable) {
            showLogResult("Android's file picker is unavailable.");
        }
    }

    private void exportLog(Uri uri) {
        new Thread(() -> {
            String result = "Build log saved.";
            try (var output = getContentResolver().openOutputStream(uri, "wt")) {
                if (output == null) throw new IOException("Couldn't open the destination.");
                Files.copy(target.root.resolve("build.log"), output);
            } catch (IOException | SecurityException failed) {
                result = "Couldn't export the build log. " + failed.getMessage();
            }
            String message = result;
            runOnUiThread(() -> showLogResult(message));
        }, "vita-log-export").start();
    }

    private void showLogResult(String message) {
        if (!isFinishing() && !isDestroyed()) {
            android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show();
        }
    }

    private void renderFirmware(boolean enabled) {
        boolean saved = firmware.ready();
        var state=firmwareStatus();
        firmwareButton.setEnabled(enabled && !preparingFirmware);
        firmwareButton.setText(saved ? getString(R.string.firmware_change) : firmwareAction());
        if (downloadFirmware != null) downloadFirmware.setEnabled(enabled && !preparingFirmware);
        String feedback = preparingFirmware ? getString(R.string.firmware_preparing)
                : !firmwareError.isEmpty() ? firmwareError
                : switch (state) {
                    case CHECKING -> getString(R.string.build_compat_firmware_checking);
                    case UNREADABLE -> getString(R.string.build_compat_firmware_unreadable);
                    case READY -> getString(R.string.firmware_saved);
                    default -> "";
                };
        if (!feedback.contentEquals(firmwareFeedback.getText())) firmwareFeedback.setText(feedback);
        firmwareFeedback.setTextColor(!preparingFirmware
                && (!firmwareError.isEmpty() || state == BuildPreflight.Firmware.UNREADABLE) ? WARN : MUTED);
        firmwareFeedback.setVisibility(feedback.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void jumpToNextStep() {
        if (nextSection == null) return;
        if (!buildScroll.isInTouchMode() && nextControl != null && nextControl.isEnabled()) {
            nextControl.requestFocus();
        }
        buildScroll.smoothScrollTo(0, nextSection.getTop());
    }

    private void renderNextStep(boolean busy, boolean ready, BuildPreflight.Blocker blocker) {
        CharSequence label;
        if (busy || ready || blocker == BuildPreflight.Blocker.NONE) {
            nextSection = buildCard;
            nextControl = busy ? buildCard : buildButton;
            label = getText(R.string.build_jump_status);
        } else if (blocker == BuildPreflight.Blocker.GAME) {
            nextSection = gameCard;
            boolean folder = game != null && android.provider.DocumentsContract.isTreeUri(game) && !linkedPackage;
            nextControl = folder ? gameFolderButton : gameButton;
            label = getText(R.string.build_jump_game);
        } else if (blocker == BuildPreflight.Blocker.FIRMWARE
                || blocker == BuildPreflight.Blocker.CHECKING_FIRMWARE
                || blocker == BuildPreflight.Blocker.UNREADABLE_FIRMWARE) {
            nextSection = firmwareSection;
            nextControl = downloadFirmware == null || blocker == BuildPreflight.Blocker.UNREADABLE_FIRMWARE
                    ? firmwareButton : downloadFirmware;
            label = getText(R.string.build_jump_firmware);
        } else {
            nextSection = checksCard;
            nextControl = null;
            label = "Review build checklist";
        }
        if (!label.equals(nextStep.getText())) nextStep.setText(label);
    }

    private BuildPreflight.Input gameInputStatus() {
        if (target.hasData()) return BuildPreflight.Input.READY;
        if (checkingGame) return BuildPreflight.Input.CHECKING;
        if (gameRejected) return BuildPreflight.Input.NEEDS_ATTENTION;
        return game == null ? BuildPreflight.Input.MISSING : BuildPreflight.Input.READY;
    }

    private BuildPreflight.Firmware firmwareStatus() {
        return BuildPreflight.firmware(preparingFirmware, firmware.ready(), checkingOptionalInventory,
                optionalInventory != null);
    }

    static BuildPreflight.Destination inspectDestination(android.content.Context context, HostedBuild build, boolean hasData) {
        if (GameDataStorage.unavailable(build)) return BuildPreflight.Destination.RECONNECT;
        if (hasData) return BuildPreflight.Destination.READY;
        try {
            Path direct = new VitaNativeStorage(context).gameRoot(build.titleId);
            if (direct == null) return BuildPreflight.Destination.READY;
            Path folder = Files.exists(direct, java.nio.file.LinkOption.NOFOLLOW_LINKS) ? direct : direct.getParent();
            return Files.isDirectory(folder, java.nio.file.LinkOption.NOFOLLOW_LINKS) && Files.isWritable(folder)
                    ? BuildPreflight.Destination.READY : BuildPreflight.Destination.RECONNECT;
        } catch (IOException | RuntimeException unavailable) {
            return BuildPreflight.Destination.RECONNECT;
        }
    }

    private void sampleDestination(boolean busy, boolean ready, boolean hasData) {
        long now = SystemClock.elapsedRealtime();
        if (busy || ready || checkingDestination || now < nextDestinationCheck) return;
        checkingDestination = true;
        nextDestinationCheck = now + 4_000;
        HostedBuild build = target;
        new Thread(() -> {
            BuildPreflight.Destination result = inspectDestination(this, build, hasData);
            runOnUiThread(() -> {
                checkingDestination = false;
                if (isFinishing() || isDestroyed() || target != build) return;
                destination = result;
                renderState();
            });
        }, "vita-build-destination-check").start();
    }

    private boolean checkBeforeSubmitting(long freeBytes) {
        if (updatePackage != null) {
            boolean allowed = !checkingUpdate && (target.hasData()
                    ? GameUpdateReview.approvalToken(target.titleId, reviewedInstalled, reviewedUpdate) != null
                    : GameUpdateReview.compare(target.titleId, reviewedInstalled, reviewedUpdate)
                        == GameUpdateReview.Candidate.REVIEWED);
            if (!allowed) {
                new ReviewSheet.Builder(this).setTitle("Update needs a verified revision")
                        .setMessage(updateReview(false) + "\n\nChoose a readable, matching, newer update. "
                                + "The existing game and saves have not been replaced.")
                        .setPositiveButton("OK", null).show();
                return false;
            }
        }
        BuildPreflight.Destination current = inspectDestination(this, target, target.hasData());
        var blocker = BuildPreflight.first(target.canBuild(), gameInputStatus(), firmwareStatus(), current, freeBytes);
        if (blocker == BuildPreflight.Blocker.NONE) return true;
        destination = current;
        renderState();
        new ReviewSheet.Builder(this).setTitle("Build isn't ready").setMessage(blocker.hint)
                .setPositiveButton("OK", null).show();
        return false;
    }

    private void inspectOptionalInventory() {
        if (preparingFirmware) return;
        int generation = ++optionalInventoryGeneration;
        optionalInventory = null;
        checkingOptionalInventory = firmware.ready();
        if (!checkingOptionalInventory) return;
        new Thread(() -> {
            FirmwareArchive.OptionalInventory found = null;
            try { found = firmware.read().optionalInventory(); }
            catch (IOException | RuntimeException unavailable) { /* Saved archive could not be verified. */ }
            var checked = found;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || generation != optionalInventoryGeneration) return;
                optionalInventory = checked;
                checkingOptionalInventory = false;
                renderState();
            });
        }, "vita-build-compatibility-inventory").start();
    }

    private void renderCompatibility(boolean hasData, boolean busy, BuildPreflight.Input input,
                                     BuildPreflight.Firmware firmwareState) {
        String title = HostedBuild.validTitle(target.titleId) ? target.titleId
                : getString(R.string.build_compat_unknown);
        var installed = reviewedInstalled;
        String revision = !busy && !checkingUpdate && hasData && installed != null && !installed.recovering()
                && installed.revision() != null && target.titleId.equals(installed.revision().title())
                ? installed.revision().version() : "";
        checklistText(compatibilityEdition, getString(R.string.build_compat_edition, title,
                revision.isEmpty() ? getString(R.string.build_compat_unknown) : revision));

        checklistText(compatibilityInput, getString(switch (input) {
            case MISSING -> R.string.build_compat_input_missing;
            case CHECKING -> R.string.build_compat_input_checking;
            case NEEDS_ATTENTION -> R.string.build_compat_input_rejected;
            case READY -> hasData ? R.string.build_compat_input_prepared : deferredGameCheck
                    ? R.string.build_compat_input_deferred : R.string.build_compat_input_selected;
        }));
        int profile = R.string.build_compat_profile_waiting;
        if (input == BuildPreflight.Input.READY) {
            if (updatePackage != null) profile = R.string.build_compat_profile_after_import;
            else if (!target.experimental()) profile = R.string.build_compat_profile_bundled;
            else profile = hasData ? R.string.build_compat_profile_after_staging : R.string.build_compat_profile_after_import;
        }
        checklistText(compatibilityProfile, getString(profile));

        var inventory = optionalInventory;
        String modules = switch (firmwareState) {
            case MISSING -> getString(R.string.build_compat_modules_none_saved);
            case PREPARING, CHECKING -> getString(R.string.build_compat_modules_checking);
            case UNREADABLE -> getString(R.string.build_compat_modules_unknown);
            case READY -> getString(R.string.build_compat_modules,
                            inventory.present().isEmpty() ? getString(R.string.build_compat_none)
                                    : String.join(", ", inventory.present()),
                            inventory.absent().isEmpty() ? getString(R.string.build_compat_none)
                                    : String.join(", ", inventory.absent()));
        };
        checklistText(compatibilityOptional, modules);
    }

    private static void checklistText(ChecklistRow row,String value){row.setText(value);}
    private static void checklistText(TextView view, String value) {
        if (!value.contentEquals(view.getText())) view.setText(value);
    }

    private void renderState() {
        if (firmwareOnly) {
            renderFirmware(true);
            return;
        }
        boolean activeBuild = AndroidBuildService.building(target.titleId);
        boolean queuedBuild = AndroidBuildService.queued(target.titleId);
        String serviceState = AndroidBuildService.status(target.titleId);
        if (activeBuild || queuedBuild || !serviceState.isEmpty()) starting = false;
        if (updateSubmitted && !activeBuild && !queuedBuild && !starting) {
            updateSubmitted = false;
            if ("Build complete.".equals(serviceState)) {
                updatePackage = null;
                target = new HostedBuild(this, target.titleId, target.gameName, target.gameVersion);
            }
        }
        boolean busy = starting || activeBuild || queuedBuild;
        if (wasUpdating && !busy) inspectUpdateMetadata();
        wasUpdating = busy;
        checklistText(updateReviewRow, updateReview(activeBuild || starting));
        boolean ready = !busy && updatePackage == null && target.ready() && !settingsRebuildActive();
        boolean hasData = target.hasData();

        blankScreenButton.setVisibility(activeBuild ? View.VISIBLE : View.GONE);
        if (activeBuild) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        long freeBytes = getFilesDir().getUsableSpace();
        boolean enoughSpace = freeBytes >= BuildPreflight.REQUIRED_SPACE_BYTES;
        sampleDestination(busy, ready, hasData);
        BuildPreflight.Input input = gameInputStatus();
        BuildPreflight.Firmware firmwareState = firmwareStatus();
        renderCompatibility(hasData, busy, input, firmwareState);
        BuildPreflight.Blocker blocker = BuildPreflight.first(target.canBuild(), input, firmwareState, destination, freeBytes);
        checklistText(gameChecklist, "Game files: " + switch (input) {
            case MISSING -> "Choose a folder or ZIP";
            case CHECKING -> "Checking input";
            case NEEDS_ATTENTION -> "Choose a compatible input below";
            case READY -> hasData ? "Prepared game data found" : "Source selected; import rechecks it";
        });
        checklistText(firmwareChecklist, "Firmware: " + switch (firmwareState) {
            case MISSING -> "Set up firmware";
            case PREPARING -> "Preparing firmware";
            case CHECKING -> "Checking the saved package";
            case UNREADABLE -> "Saved package could not be verified";
            case READY -> "Ready";
        });
        checklistText(destinationChecklist, "Build folder: " + switch (destination) {
            case CHECKING -> "Checking access";
            case READY -> "Available";
            case RECONNECT -> "Reconnect the drive or check folder access";
        });
        destinationChecklist.setVisibility(busy || ready ? View.GONE : View.VISIBLE);
        checklistText(checklistResult, busy ? "" : ready ? "Existing build ready"
                : blocker == BuildPreflight.Blocker.NONE ? "Ready to start" : blocker.hint);
        checklistResult.setVisibility(busy ? View.GONE : View.VISIBLE);
        checklistText(storageCheck, getString(R.string.build_space_internal_work,
                Formatter.formatShortFileSize(this, freeBytes)));
        storageCheck.setTextColor(enoughSpace ? MUTED : WARN);
        checklistText(gameDataSpace, buildStorageReview(false));
        gameDataSpace.setVisibility(busy ? View.GONE : View.VISIBLE);

        BatteryStatus battery = batteryStatus();
        if (battery.percent >= 0) {
            boolean lowUnplugged = !battery.charging && battery.percent < LOW_BATTERY_PERCENT;
            batteryCheck.setText((lowUnplugged ? "Low battery: " : "Battery: ")
                    + battery.percent + "% (" + (battery.charging ? "Charging" : "Not charging") + ")");
            batteryCheck.setTextColor(lowUnplugged ? WARN : MUTED);
            batteryCheck.setVisibility(View.VISIBLE);
        } else {
            batteryCheck.setVisibility(View.GONE);
        }

        boolean folderSelected = !linkedPackage && game != null && android.provider.DocumentsContract.isTreeUri(game);
        int choose = packageSupport ? R.string.build_package_choose : R.string.build_game_zip;
        int selected = packageSupport ? R.string.build_package_selected : R.string.build_game_zip_selected;
        gameButton.setText(hasData ? R.string.build_game_ready : game == null || folderSelected ? choose : selected);
        gameFolderButton.setText(folderSelected && !gameRejected ? getString(R.string.build_game_folder_selected)
                : getString(R.string.build_game_folder));
        String selection = hasData || sourceName.isEmpty() ? "" : getString(R.string.build_selected_file, sourceName);
        if (!selection.contentEquals(selectedSource.getText())) selectedSource.setText(selection);
        selectedSource.setVisibility(selection.isEmpty() ? View.GONE : View.VISIBLE);
        String inputFeedback = hasData ? "" : gameCheckMessage;
        if (!inputFeedback.contentEquals(gameFeedback.getText())) gameFeedback.setText(inputFeedback);
        gameFeedback.setVisibility(inputFeedback.isEmpty() ? View.GONE : View.VISIBLE);
        gameFeedback.setTextColor(gameRejected ? WARN : MUTED);
        renderFirmware(!ready && !busy);
        Button licenseButton = getWindow().getDecorView().findViewWithTag("game-license");
        if (licenseButton != null) {
            licenseButton.setText(license == null ? getString(R.string.build_game_license) : getString(R.string.build_license_selected));
            licenseButton.setEnabled(!ready && !busy);
        }
        gameButton.setEnabled(!ready && !busy && !hasData);
        if (updatePicker != null) {
            updatePicker.setEnabled(settingsRebuild==null && !busy && (hasGameInput() || updatePackage != null));
            updatePicker.setText(updatePackage == null ? "Add game update PKG (optional)" : "Update PKG selected · Remove");
        }
        gameFolderButton.setEnabled(!ready && !busy && !hasData);
        buildButton.setText(ready ? getString(R.string.build_return) : queuedBuild ? getString(R.string.build_queued) : busy ? getString(R.string.build_running)
                : AndroidBuildService.pendingCount() > 0 ? getString(R.string.build_queue)
                : settingsRebuildActive()?getString(R.string.settings_rebuild_now)
                : updatePackage != null ? "Build with update" : getString(R.string.build_on_device));
        buildButton.setEnabled(ready || !busy && blocker == BuildPreflight.Blocker.NONE);

        renderCpuTemperature();
        boolean pausePending = activeBuild && AndroidBuildService.pauseRequested(target.titleId);
        int pauseLabel = pausePending ? R.string.build_resume : R.string.build_pause;
        if (!getString(pauseLabel).contentEquals(pauseButton.getText())
                || pauseButton.getCompoundDrawablesRelative()[0] == null) {
            pauseButton.setText(pauseLabel);
            pauseButton.setCompoundDrawablesRelativeWithIntrinsicBounds(
                    pausePending ? R.drawable.vn_build_resume : R.drawable.vn_build_pause, 0, 0, 0);
            pauseButton.setCompoundDrawablePadding(dp(8));
        }
        boolean canPause = activeBuild && AndroidBuildService.canPause(target.titleId);
        pauseButton.setVisibility(canPause ? View.VISIBLE : View.GONE);
        if (busy) {
            progressBar.setVisibility(View.VISIBLE);
            int pct = activeBuild ? AndroidBuildService.progress : -1;
            progressBar.setIndeterminate(pct < 0);
            if (pct >= 0) progressBar.setProgress(pct);
            if (!showingProgress) buildScroll.post(() -> buildScroll.smoothScrollTo(0, buildCard.getTop()));
            cancelButton.setVisibility(View.VISIBLE);
            boolean cancelling = activeBuild && AndroidBuildService.cancelled;
            cancelButton.setEnabled(!cancelling && AndroidBuildService.cancelHandle(target.titleId) != null);
            cancelButton.setText(cancelling ? getString(R.string.build_cancelling) : getString(R.string.build_cancel));
        } else {
            progressBar.setVisibility(View.GONE);
            cancelButton.setVisibility(View.GONE);
        }
        showingProgress = busy;

        String stateText = ready ? getString(R.string.build_complete)
                : starting ? getString(R.string.build_preparing)
                : !startError.isEmpty() ? startError
                : serviceState.isEmpty() ? getString(R.string.build_choose_inputs)
                : serviceState;
        BuildAttempt report = !busy ? AndroidBuildService.diagnostic(target.titleId) : null;
        if (!busy && report == null && serviceState.isEmpty() && showPriorAttempt) report = priorAttempt;
        boolean failed = !busy && (!startError.isEmpty() || serviceState.startsWith("Build failed.")
                || (report != null && report.failed()));
        if (!busy && !ready && report != null && report.outcome() == BuildAttempt.Outcome.CANCELLED)
            stateText = "Build cancelled.";
        shareableError = "";
        if (failed) {
            int step = report == null || !startError.isEmpty() ? 0 : report.step();
            boolean lastInterrupted = startError.isEmpty() && report != null
                    && report.outcome() == BuildAttempt.Outcome.INTERRUPTED;
            BuildFeedback.Cause cause = !startError.isEmpty() ? BuildFeedback.Cause.START : report == null
                    ? BuildFeedback.classify(serviceState) : report.cause();
            int exit = report == null || !startError.isEmpty() ? 0 : report.exitCode();
            BuildFeedback.Hint hint = BuildFeedback.hint(cause, step);
            String heading = lastInterrupted ? "Interrupted at: " + BuildFeedback.stageText(step)
                    : getString(R.string.build_failed_step, BuildFeedback.stageText(step));
            stateText = heading + "\n\n" + BuildFeedback.detail(cause, step, exit)
                    + "\n\n" + getString(R.string.build_next_action, hint.nextStep());
            if (ready) stateText += "\n\nThe existing native build is still available.";
            shareableError = BuildFeedback.clipboardSummary(step, cause, exit);
        }
        copyErrorButton.setVisibility(failed ? View.VISIBLE : View.GONE);
        // Only the fixed step headline is live. Worker and byte counts remain readable on demand.
        var screenStatus = BuildFeedback.screenStatus(stateText, activeBuild);
        if (!screenStatus.headline().contentEquals(status.getText())) status.setText(screenStatus.headline());
        if (!screenStatus.detail().contentEquals(buildStepDetail.getText())) buildStepDetail.setText(screenStatus.detail());
        buildStepDetail.setVisibility(screenStatus.detail().isEmpty() ? View.GONE : View.VISIBLE);
        status.setTextColor(failed || stateText.equals("Build cancelled.") ? WARN : MUTED);
        renderBuildTelemetry(activeBuild);

        boolean hasLog = Files.isRegularFile(target.root.resolve("build.log"));
        renderNextStep(busy, ready, blocker);
        reportButton.setVisibility((!busy && hasLog) || ready ? View.VISIBLE : View.GONE);
        logButton.setVisibility(hasLog && !queuedBuild ? View.VISIBLE : View.GONE);
        exportLogButton.setVisibility(!busy && hasLog ? View.VISIBLE : View.GONE);
        timingReportButton.setVisibility(!busy && !AndroidBuildService.timingReport(target.titleId).isEmpty()
                ? View.VISIBLE : View.GONE);
        if (!failed) {
            revealedFailure = "";
        } else {
            // The error can arrive asynchronously on a cold start, below the input cards.
            // Reveal it once, without taking controller focus or re-scrolling on every render tick.
            String failureKey = report != null && startError.isEmpty() ? report.token() : shareableError;
            if (!failureKey.equals(revealedFailure)) {
                revealedFailure = failureKey;
                status.post(() -> {
                    if (failureKey.equals(revealedFailure) && status.isShown()) {
                        var bounds = new android.graphics.Rect(0, 0, status.getWidth(), status.getHeight());
                        status.requestRectangleOnScreen(bounds, false);
                    }
                });
            }
        }
    }

    private void renderCpuTemperature() {
        long now = android.os.SystemClock.elapsedRealtime();
        if (cpuSampling || now < nextCpuRead) return;
        nextCpuRead = now + 5000;
        cpuSampling = true;
        new Thread(() -> {
            float value = readCpuTemperature();
            runOnUiThread(() -> {
                cpuSampling = false;
                if (isFinishing() || isDestroyed()) return;
                cpuCheck.setText(Float.isFinite(value)
                        ? getString(R.string.build_cpu_temperature, value)
                        : getString(R.string.build_cpu_unavailable));
            });
        }, "vita-cpu-temperature").start();
    }

    private float readCpuTemperature() {
        if (!cpuPermissionDenied) {
            try {
                android.os.HardwarePropertiesManager monitor =
                        getSystemService(android.os.HardwarePropertiesManager.class);
                if (monitor != null) {
                    float[] values = monitor.getDeviceTemperatures(
                            android.os.HardwarePropertiesManager.DEVICE_TEMPERATURE_CPU,
                            android.os.HardwarePropertiesManager.TEMPERATURE_CURRENT);
                    float max = Float.NEGATIVE_INFINITY;
                    if (values != null) for (float value : values) {
                        if (Float.isFinite(value) && value > 0 && value <= 150
                                && value != android.os.HardwarePropertiesManager.UNDEFINED_TEMPERATURE) {
                            max = Math.max(max, value);
                        }
                    }
                    if (Float.isFinite(max)) return max;
                }
            } catch (SecurityException denied) {
                cpuPermissionDenied = true;
            } catch (RuntimeException unavailable) {
                // Some Android builds return no hardware readings.
            }
        }
        return CpuTemperature.read(java.nio.file.Paths.get("/sys/class/thermal"));
    }

    private void renderBuildTelemetry(boolean activeBuild) {
        buildTelemetry.setVisibility(activeBuild ? View.VISIBLE : View.GONE);
        if (!activeBuild) return;
        String telemetry = AndroidBuildService.progressTiming(this, SystemClock.elapsedRealtime());
        if (!telemetry.contentEquals(buildTelemetry.getText())) buildTelemetry.setText(telemetry);
    }

    private boolean hasPendingBuild() {
        return starting || AndroidBuildService.building(target.titleId) || AndroidBuildService.queued(target.titleId);
    }

    private record BatteryStatus(int percent, boolean charging) {}

    private BatteryStatus batteryStatus() {
        Intent battery = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (battery == null) return new BatteryStatus(-1, false);
        int level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        int status = battery.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        int percent = (level >= 0 && scale > 0) ? (level * 100) / scale : -1;
        boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                || status == BatteryManager.BATTERY_STATUS_FULL;
        return new BatteryStatus(percent, charging);
    }

    private void addPageHeader(LinearLayout page) {
        var row=new LinearLayout(this);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        page.addView(row,new LinearLayout.LayoutParams(-1,-2));
        var back=headerIcon(row,"back",getString(R.string.back));
        back.setOnClickListener(v->finish());
        var title=text(row,firmwareOnly?getString(R.string.firmware_setup):"Build checklist",29,FG,true);
        title.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        title.setAccessibilityHeading(true);
        title.setLetterSpacing(-.025f);
        var search=headerIcon(row,"search","Find a build setting");
        var find=new android.widget.EditText(this);
        find.setHint("Find a build setting");
        find.setSingleLine(true);
        find.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        find.setHintTextColor(MUTED);
        find.setTextColor(FG);
        find.setVisibility(View.GONE);
        page.addView(find,new LinearLayout.LayoutParams(-1,-2));
        search.setOnClickListener(v->{
            if(find.getVisibility()==View.VISIBLE){
                find.setText("");
                find.setVisibility(View.GONE);
                search.requestFocus();
            }else{
                find.setVisibility(View.VISIBLE);
                find.requestFocusFromTouch();
            }
        });
        find.setOnEditorActionListener((v,action,event)->{
            String query=v.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
            if(query.isEmpty())return true;
            for(int i=2;i<page.getChildCount();i++){
                var match=findText(page.getChildAt(i),query);
                if(match==null)continue;
                var rect=new android.graphics.Rect();
                match.getDrawingRect(rect);
                buildScroll.offsetDescendantRectToMyCoords(match,rect);
                buildScroll.smoothScrollTo(0,Math.max(0,rect.top-dp(16)));
                if(match.isFocusable())match.requestFocusFromTouch();
                return true;
            }
            v.setError("No matching setting");
            return true;
        });
        if(!firmwareOnly){
            String detail=getString(R.string.build_title,target.gameName)+"  ·  "+target.titleId
                    +(target.experimental()?" · Experimental build":" · On-device native module build");
            text(page,detail,14,MUTED,false).setPadding(0,0,0,dp(10));
        }
    }

    private static TextView findText(View view,String query){
        if(view.getVisibility()!=View.VISIBLE)return null;
        if(view instanceof TextView text && text.getText().toString().toLowerCase(java.util.Locale.ROOT).contains(query))
            return text;
        if(view instanceof android.view.ViewGroup group)
            for(int i=0;i<group.getChildCount();i++){
                var match=findText(group.getChildAt(i),query);
                if(match!=null)return match;
            }
        return null;
    }

    private android.widget.ImageButton headerIcon(LinearLayout parent,String icon,String label){
        var button=new android.widget.ImageButton(this);
        button.setImageDrawable(ReviewIcons.icon(this,icon,FG,24));
        button.setContentDescription(label);
        button.setBackgroundTintList(null);
        button.setBackground(states(false,true));
        parent.addView(button,new LinearLayout.LayoutParams(dp(48),dp(48)));
        return button;
    }

    private ChecklistRow checklistRow(LinearLayout parent){
        var row=new ChecklistRow();
        var params=new LinearLayout.LayoutParams(-1,-2);
        params.bottomMargin=dp(5);
        parent.addView(row,params);
        return row;
    }

    private final class ChecklistRow extends LinearLayout {
        private final TextView key,value;
        private String shown;
        ChecklistRow(){
            super(AndroidBuildActivity.this);
            setGravity(android.view.Gravity.CENTER_VERTICAL);
            setPadding(dp(16),dp(11),dp(16),dp(11));
            setBackground(rounded(PANEL,0));
            setMinimumHeight(dp(53));
            key=text(this,"",17,FG,true);
            value=text(this,"",16,FOCUS,true);
            key.setLayoutParams(new LayoutParams(0,-2,1));
            value.setLayoutParams(new LayoutParams(-2,-2));
            key.setPadding(0,0,0,0);
            value.setPadding(0,0,0,0);
        }
        void setText(String content){
            if(content.equals(shown))return;
            shown=content;
            int split=content.indexOf(": ");
            key.setText(split<0?"":content.substring(0,split));
            key.setVisibility(split<0?GONE:VISIBLE);
            value.setText(split<0?content:content.substring(split+2));
        }
        void setTextColor(int color){value.setTextColor(color==WARN?WARN:FOCUS);}
        @Override protected void onMeasure(int w,int h){
            float width=key.getPaint().measureText(key.getText().toString())
                    +value.getPaint().measureText(value.getText().toString())+dp(20);
            boolean stack=width>MeasureSpec.getSize(w)-getPaddingLeft()-getPaddingRight();
            if(stack!=(getOrientation()==VERTICAL)){
                setOrientation(stack?VERTICAL:HORIZONTAL);
                key.setLayoutParams(stack?new LayoutParams(-1,-2):new LayoutParams(0,-2,1));
                key.setPadding(0,0,0,stack?dp(4):0);
            }
            super.onMeasure(w,h);
        }
    }

    private LinearLayout card(LinearLayout parent) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(16);
        parent.addView(box, params);
        return box;
    }

    private TextView text(LinearLayout parent, String value, float size, int color, boolean bold) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(accessibility.textSp(Math.max(15,size)));
        text.setTextColor(color);
        text.setTypeface(Typeface.create(Typeface.DEFAULT,bold?(size>20?800:600):500,false));
        text.setIncludeFontPadding(false);
        text.setPadding(0,dp(5),0,dp(5));
        parent.addView(text);
        return text;
    }

    private Button button(LinearLayout parent, String label, boolean primary, Runnable action) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(label);
        int onPrimary=ink(BrandColors.ON_PRIMARY);
        button.setTextColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled},{}},
                new int[]{MUTED,primary?onPrimary:FG}));
        button.setTextSize(accessibility.textSp(17));
        button.setLetterSpacing(0);
        button.setTypeface(Typeface.create(Typeface.DEFAULT,600,false));
        button.setMinHeight(dp(53));
        button.setGravity(android.view.Gravity.START|android.view.Gravity.CENTER_VERTICAL);
        button.setSingleLine(false);
        button.setFocusable(true);
        button.setStateListAnimator(null);
        button.setBackgroundTintList(null);
        button.setBackground(states(primary,false));
        String icon=label.equals("Setup help")?"book":label.contains("PKG")?"box":
                label.contains("folder")?"folder":label.contains("license")?"key":
                label.contains("firmware")?"download":label.contains("queue")||primary?"queue":"file";
        button.setCompoundDrawablePadding(dp(13));
        int tint=primary?onPrimary:MUTED;
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(ReviewIcons.icon(this,icon,tint,23),
                null,ReviewIcons.icon(this,"right",tint,17),null);
        button.setPadding(dp(16),dp(11),dp(16),dp(11));
        button.setOnClickListener(view -> action.run());
        var params=new LinearLayout.LayoutParams(-1,-2);
        params.bottomMargin=dp(5);
        parent.addView(button,params);
        return button;
    }

    private StateListDrawable states(boolean primary,boolean transparent){
        var states=new StateListDrawable();
        int fill=primary?ink(BrandColors.PRIMARY):ACCENT;
        int focus=primary?ink(BrandColors.ON_PRIMARY):FOCUS;
        states.addState(new int[]{-android.R.attr.state_enabled},rounded(PANEL,0));
        states.addState(new int[]{android.R.attr.state_focused},rounded(fill,focus));
        states.addState(new int[]{android.R.attr.state_pressed},rounded(fill,focus));
        states.addState(new int[0],rounded(primary?fill:transparent?0:PANEL,0));
        return states;
    }

    private GradientDrawable rounded(int fill, int stroke) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(fill);
        bg.setCornerRadius(dp(11));
        if(stroke!=0)bg.setStroke(dp(accessibility.focusDp(3)),stroke);
        return bg;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
