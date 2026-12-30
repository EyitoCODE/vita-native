package dev.vitanative.library;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import java.util.ArrayList;

/** Explicit review for prepared builds, including individually linked ZIP titles. */
final class PreparedBuildPicker {
    static final int MENU = 784;
    private static final int LINKED_LICENSE = 790;
    // A manual metadata check is transient. Never persist its URI in picker state or a request.
    private PreparedBuildRequest checkingLinked;
    private LinkedVitaTree.Summary checkingSummary;
    private static final int MAIN = 782, MODULES = 783, FOLDER = 786, ZIP = 787, PKG = 788, LICENSE = 789;
    private final Activity activity;
    private final Runnable queued;
    private String title, version;
    private String packageName, packageContentId, legacyToken;
    private PkgLicenseIdentity.Review<Uri> licenseReview;
    private Uri main;
    private int sourceKind;
    private String archivePrefix;
    private PreparedPlay.Edition previous;
    private PreparedPlay.UpgradeReview upgrade;
    private BuildQueueRecovery.Entry recovery;
    private PlainStartupSelection.Selection startup;
    private String reviewedSource;
    private Thread inspection;
    private AlertDialog proofProgress;
    private boolean restoreInspection;
    private record Options(int workers, int shaders, boolean internal) {}
    private Options options;
    private java.util.function.Supplier<PreparedBuildRequest> displayedReview;
    private String externalProfile, externalTitle, externalVersion;
    private final ArrayList<Uri> modules = new ArrayList<>();

    PreparedBuildPicker(Activity activity, Bundle state, Runnable queued) {
        this.activity = activity;
        this.queued = queued;
        if (state == null) return;
        try { restore(state); }
        catch (RuntimeException invalid) {
            clear();
            title = version = null;
        }
    }

    private void restore(Bundle state) {
        previous = PreparedBuildRequest.reviewed(state);
        upgrade = PreparedBuildRequest.upgrade(state);
        String review = state.getString("prepared_review");
        if (state.containsKey("prepared_review")) recovery = BuildQueueRecovery.Entry.parse(review);
        title = state.getString("prepared_title");
        version = state.getString("prepared_version");
        packageName = state.getString("prepared_pkg_name");
        packageContentId = state.getString("prepared_pkg_content");
        legacyToken = state.getString("prepared_legacy_token");
        main = state.getParcelable("prepared_main");
        sourceKind = state.getInt("prepared_source_kind", PlainGameInput.ELF);
        archivePrefix = state.getString("prepared_archive_prefix");
        externalProfile = state.getString("prepared_external_profile");
        externalTitle = state.getString("prepared_external_title");
        externalVersion = state.getString("prepared_external_version");
        ArrayList<Uri> restored = state.getParcelableArrayList("prepared_modules");
        if (restored != null) modules.addAll(restored);
        startup = PreparedBuildRequest.startup(state);
        if (state.containsKey(PreparedBuildRequest.SOURCE))
            reviewedSource = java.util.Objects.requireNonNull(state.getString(PreparedBuildRequest.SOURCE));
        if (state.containsKey("startup_workers")) {
            options = new Options(state.getInt("startup_workers"), state.getInt("startup_shaders"),
                    state.getBoolean("startup_internal"));
            if (!PreparedBuildRequest.validWorkerCount(options.workers) || options.shaders < 1 || options.shaders > 3)
                throw new IllegalArgumentException("Invalid compiler settings.");
        }
        if (recovery != null && !java.util.Objects.equals(recovery.plan().startup(), startup)
                || startup != null && recovery == null && reviewedSource == null
                || reviewedSource != null && (main == null || !plainSource()))
            throw new IllegalArgumentException("Incomplete startup review.");
        restoreInspection = reviewedSource != null || main != null && sourceKind == PlainGameInput.LINKED;
    }

    // A recreated dialog may inspect the same source again. It cannot enqueue on its own.
    void resumeInspection() {
        if (!restoreInspection) return;
        restoreInspection = false;
        if (inspection == null && main != null) review();
    }

    void saveState(Bundle state) {
        var displayed = displayedReview == null ? null : displayedReview.get();
        var saved = displayed == null ? options
                : new Options(displayed.workers(), displayed.shaderMode(), displayed.internal());
        PreparedBuildRequest.remember(state, previous);
        PreparedBuildRequest.rememberUpgrade(state, upgrade);
        if (recovery != null) state.putString("prepared_review", recovery.encode());
        if (startup != null) state.putString(PreparedBuildRequest.STARTUP, startup.encode());
        if (reviewedSource != null) state.putString(PreparedBuildRequest.SOURCE,
                displayed == null ? reviewedSource : displayed.reviewDigest());
        if (saved != null) {
            state.putInt("startup_workers", saved.workers);
            state.putInt("startup_shaders", saved.shaders);
            state.putBoolean("startup_internal", saved.internal);
        }
        state.putString("prepared_title", title);
        state.putString("prepared_version", version);
        state.putString("prepared_pkg_name", packageName);
        state.putString("prepared_pkg_content", packageContentId);
        state.putString("prepared_legacy_token", legacyToken);
        state.putParcelable("prepared_main", main);
        state.putInt("prepared_source_kind", sourceKind);
        state.putString("prepared_archive_prefix", archivePrefix);
        state.putString("prepared_external_profile", externalProfile);
        state.putString("prepared_external_title", externalTitle);
        state.putString("prepared_external_version", externalVersion);
        state.putParcelableArrayList("prepared_modules", new ArrayList<>(modules));
    }

    void show() {
        if (!externalProfileCurrent()) return;
        showForm(externalTitle, externalVersion);
    }

    void showPkg() {
        if (classicPlainReview() || stockPreparedReview()) { notice("Finish or cancel the pending stock/plain review first."); return; }
        if (!LicensedPkgInput.available(activity) || !externalProfileCurrent()) return;
        if (main != null) {
            if (sourceKind == PlainGameInput.PKG && modules.isEmpty()) {
                if (packageName == null || needsExistingPkgReview()) inspectSelectedPackage(main);
                else askPackageLicense();
            } else review();
            return;
        }
        // The package's own metadata, not stale text from an earlier review, selects the edition.
        if (externalProfile == null && recovery == null) { title = null; version = null; }
        PackageSteps.choose(activity, () -> pick(PKG), this::clear);
    }

    private void inspectSelectedPackage(Uri selected) {
        if (startup != null) { stale(); return; }
        String expectedTitle = title, expectedVersion = version;
        String profile = UserProfiles.activeId(activity);
        BuildQueueRecovery.Entry pendingPackageReview = recovery;
        PreparedPlay.Edition expectedPackageEdition = previous;
        PreparedPlay.UpgradeReview expectedUpgrade = upgrade;
        main = selected;
        sourceKind = PlainGameInput.PKG;
        archivePrefix = null;
        modules.clear();
        packageName = packageContentId = null;
        licenseReview = null;
        var progress = PackageSteps.reading(activity, this::clear);
        new Thread(() -> {
            LibraryFiles.PackageGame detected = null;
            PreparedPlay.Edition installedProof = null;
            PreparedPlay.UpgradeReview upgradeProof = null;
            String legacyProof = null;
            String failure = "Choose a complete local base-game PKG (up to 8 GiB), not an update or DLC.";
            try {
                detected = new LibraryFiles(activity).basePackageEdition(selected);
                // Validate bound edition before any existing-title recovery. An
                // interrupted review is read-only here, even if a prior publication
                // journal exists or the picker was cancelled while reading metadata.
                if (expectedTitle != null && !expectedTitle.equals(detected.game().titleId())
                        || expectedVersion != null && !expectedVersion.equals(detected.game().version())) {
                    failure = "The PKG does not match the selected game or revision.";
                    detected = null;
                } else if (!profile.equals(UserProfiles.activeId(activity))) {
                    failure = "The selected profile changed. Review the source again.";
                    detected = null;
                } else if (pendingPackageReview == null) {
                    var files = activity.getFilesDir().toPath();
                    var root = files.resolve("games").resolve(detected.game().titleId());
                    if (LegacyPkgPublication.pending(root)) {
                        if (LegacyPkgPublication.pendingPlain(root)) {
                            failure = "Review the interrupted plain migration from the library first.";
                            detected = null;
                        } else if (expectedTitle != null || expectedVersion != null) {
                            failure = "Review the existing title's pending storage recovery first.";
                            detected = null;
                        } else {
                            if (!GameRemoval.localPath(files, root.resolve("save.lock")))
                                throw new java.io.IOException("The existing game location is unavailable.");
                            try (var lock = new HostedSaves(activity.getFilesDir(), detected.game().titleId())
                                    .openLegacyPkgRecoverySession()) { /* Existing unbound recovery. */ }
                        }
                    }
                }
            }
            catch (LibraryFiles.PackageSelectionException invalid) { failure = invalid.getMessage(); }
            catch (java.io.IOException | RuntimeException invalid) {
                if (detected != null) failure = "The existing title has a pending recovery. Its original data was preserved.";
                detected = null; // Never expose provider paths.
            }
            // Expensive generation fingerprints and legacy replacement proof run with metadata I/O.
            if (detected != null && pendingPackageReview == null && expectedPackageEdition == null) try {
                var root = activity.getFilesDir().toPath().resolve("games").resolve(detected.game().titleId());
                if (!java.nio.file.Files.notExists(root, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                    installedProof = PreparedPlay.recordedEdition(root, detected.game().titleId());
                    legacyProof = LegacyPkgPublication.reviewToken(root);
                    if (installedProof != null && !PreparedPlay.emptyRetained(root))
                        upgradeProof = PreparedPlay.upgradeReview(root, installedProof,
                                PreparedBuildRequest.launchCompatibility(activity));
                }
            } catch (RuntimeException invalid) {
                installedProof = null; upgradeProof = null; legacyProof = null;
            }
            var game = detected;
            var reviewedInstalled = installedProof;
            var reviewedUpgrade = upgradeProof;
            String reviewed = legacyProof;
            String errorText = failure;
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                progress.dismiss();
                if (!selected.equals(main) || !profile.equals(UserProfiles.activeId(activity))
                        || !java.util.Objects.equals(pendingPackageReview, recovery)
                        || !java.util.Objects.equals(expectedPackageEdition, previous)
                        || !java.util.Objects.equals(expectedUpgrade, upgrade)
                        || !externalProfileCurrent()) return;
                if (game == null) {
                    boolean bound = pendingPackageReview != null || expectedTitle != null || expectedVersion != null;
                    clear();
                    var error = new ReviewSheet.Builder(activity).setTitle("Cannot read Vita PKG").setMessage(AddGameReviewUi.stepMessage(1, errorText));
                    // A failed bound review must not silently turn into a fresh unrelated import.
                    if (bound) error.setPositiveButton("Close and review source again", null);
                    else error.setPositiveButton("Choose another PKG", (dialog, which) -> showPkg())
                            .setNegativeButton("Cancel", null);
                    error.show();
                    return;
                }
                String detectedTitle = game.game().titleId(), detectedVersion = game.game().version();
                if (expectedTitle != null && !expectedTitle.equals(detectedTitle)
                        || expectedVersion != null && !expectedVersion.equals(detectedVersion)) {
                    clear();
                    notice("The PKG does not match the selected game or revision.");
                    return;
                }
                if (!PreparedBuildRequest.supportsTarget(detectedTitle,
                        new HostedBuild(activity, detectedTitle).hasPackagedProfile())) {
                    clear();
                    notice("This title is reserved for another build profile.");
                    return;
                }
                var root = activity.getFilesDir().toPath().resolve("games").resolve(detectedTitle);
                title = detectedTitle;
                version = detectedVersion;
                packageName = game.game().name();
                packageContentId = game.contentId();
                if (pendingPackageReview != null) {
                    if (!pendingPackageReview.equals(recovery)
                            || !java.util.Objects.equals(expectedPackageEdition, previous)
                            || !recoveryPackageCurrent()) { stale(); return; }
                    new ReviewSheet.Builder(activity).setTitle("Review interrupted package")
                            .setMessage(title + " / " + version + "\n\nSelect the original matching license again. The original build and saves stay untouched; only verified compiler output can be reused.")
                            .setNegativeButton("Cancel", (dialog, which) -> clear())
                            .setOnCancelListener(dialog -> clear())
                            .setPositiveButton("Choose matching license", (dialog, which) -> askPackageLicense()).show();
                    return;
                }
                if (expectedPackageEdition != null) {
                    if (!recoveryPackageCurrent()) { stale(); return; }
                    askPackageLicense();
                    return;
                }
                if (java.nio.file.Files.notExists(root, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                    askPackageLicense();
                    return;
                }
                var installed = reviewedInstalled;
                boolean compatibleRebuild = installed != null && detectedVersion.equals(installed.version())
                        && installed.equals(PreparedPlay.recordedEdition(root, detectedTitle))
                        && (reviewedUpgrade == null ? PreparedPlay.emptyRetained(root)
                            : PreparedPlay.upgradeEligible(root, installed, reviewedUpgrade.token()))
                        && !java.nio.file.Files.isSymbolicLink(root.resolve("fs/app0"));
                if (reviewed == null && !compatibleRebuild) {
                    clear();
                    new ReviewSheet.Builder(activity).setTitle("Game needs a separate rebuild review")
                            .setMessage(AddGameReviewUi.stepMessage(1, "The existing game has a different revision, retained build, linked data or pending recovery. Nothing was overwritten."))
                            .setPositiveButton("OK", null).show();
                    return;
                }
                new ReviewSheet.Builder(activity).setTitle("Rebuild existing game?")
                        .setMessage(AddGameReviewUi.stepMessage(1, packageName + "\n" + title + " / " + version
                                + "\n\nYour saves and other profile data stay in place. The old game data and build are kept until the new build succeeds."
                                + (reviewed == null ? "" : " The replacement will be stored internally; any original external data will be retained.")))
                        .setPositiveButton("Rebuild and choose license", (dialog, which) -> {
                            if (reviewed != null) legacyToken = reviewed;
                            else {
                                if (!lockExternal(profile, detectedTitle, detectedVersion)) { stale(); return; }
                                previous = installed;
                                upgrade = reviewedUpgrade;
                                if (!recoveryPackageCurrent()) { stale(); return; }
                            }
                            askPackageLicense();
                        }).setNegativeButton("Cancel", (dialog, which) -> clear())
                        .setOnCancelListener(dialog -> clear()).show();
            });
        }, "vita-pkg-metadata").start();
    }

    private boolean needsExistingPkgReview() {
        return title != null && previous == null && legacyToken == null
                && !java.nio.file.Files.notExists(activity.getFilesDir().toPath().resolve("games").resolve(title),
                java.nio.file.LinkOption.NOFOLLOW_LINKS);
    }

    // Call on the Activity thread before opening a license picker or accepting
    // its result; no implicit recovery, deletion, or journal replacement.
    private boolean recoveryPackageCurrent() {
        if (recovery == null && previous == null) return true;
        if (externalProfile == null || !externalProfile.equals(UserProfiles.activeId(activity))
                || !externalProfileCurrent() || recovery != null && !AndroidBuildService.stillPending(activity, recovery)
                || !PreparedPlay.validTitle(title) || !PreparedPlay.validVersion(version)) return false;
        var root = activity.getFilesDir().toPath().resolve("games").resolve(title);
        var noLinks = java.nio.file.LinkOption.NOFOLLOW_LINKS;
        boolean reviewedSlot = upgrade != null
                ? upgrade.token().equals(PreparedBuildRequest.launchCompatibility(activity))
                    && PreparedPlay.upgradeEligible(root, previous, upgrade.token())
                : PreparedPlay.emptyRetained(root);
        if (previous != null && (!previous.equals(PreparedPlay.recordedEdition(root, title)) || !reviewedSlot
                || java.nio.file.Files.isSymbolicLink(root.resolve("fs/app0")) || LegacyPkgPublication.pending(root))) return false;
        if (recovery == null) return previous != null;
        return recovery.packageTarget(title, version, previous, PreparedPlay.recordedEdition(root, title),
                java.nio.file.Files.notExists(root, noLinks), !reviewedSlot,
                java.nio.file.Files.isSymbolicLink(root.resolve("fs/app0")), LegacyPkgPublication.pending(root));
    }

    private void askPackageLicense() {
        if (!recoveryPackageCurrent()) { stale(); return; }
        PackageSteps.license(activity, packageName + " · " + title + " / " + version
                + (packageContentId == null || packageContentId.isEmpty() ? "" : "\n" + packageContentId),
                () -> pick(LICENSE), this::clear);
    }

    private PkgLicenseIdentity.Selection<Uri> currentLicenseSelection() {
        return sourceKind == PlainGameInput.PKG && main != null && modules.size() == 1
                && PreparedPlay.validTitle(title) && PreparedPlay.validVersion(version)
                ? new PkgLicenseIdentity.Selection<>(main, modules.get(0), UserProfiles.activeId(activity),
                        title, version, packageContentId, previous, upgrade, recovery) : null;
    }

    private PkgLicenseIdentity.Review<Uri> readLicenseMetadata(PkgLicenseIdentity.Selection<Uri> selection) {
        // Provider display-name helper sanitizes and bounds the leaf; never substitute URI/path.
        String name = new LibraryFiles(activity).displayName(selection.license());
        if (name.isBlank()) name = "Selected license (name unavailable)";
        PkgLicenseIdentity.Result result;
        try (var fd = activity.getContentResolver().openAssetFileDescriptor(selection.license(), "r")) {
            if (fd == null) result=PkgLicenseIdentity.Result.UNREADABLE;
            else {
                long length=fd.getLength();
                if (PkgLicenseIdentity.needsBinaryMetadata(length)) {
                    try (var input=fd.createInputStream()) {
                        result=PkgLicenseIdentity.metadata(length,input,selection.title(),selection.contentId());
                    }
                } else result=PkgLicenseIdentity.metadata(length,null,selection.title(),selection.contentId());
            }
        } catch (java.io.IOException | RuntimeException unavailable) { result=PkgLicenseIdentity.Result.UNREADABLE; }
        return new PkgLicenseIdentity.Review<>(selection,name,result);
    }

    private void showLicenseMismatch(PkgLicenseIdentity.Review<Uri> reviewed) {
        licenseReview=null; modules.clear();
        String name=reviewed==null?"Selected license (name unavailable)":reviewed.filename();
        var result=reviewed==null?PkgLicenseIdentity.Result.UNREADABLE:reviewed.result();
        PackageSteps.licenseMismatch(activity,title+" / "+version,name,result.detail,
                this::askPackageLicense,this::clear);
    }

    void showElf() { showForm(externalTitle, externalVersion, MAIN); }

    private boolean lockExternal(String profile, String requestedTitle, String requestedVersion) {
        if (profile == null || !profile.equals(UserProfiles.activeId(activity))
                || !PreparedPlay.validTitle(requestedTitle) || !PreparedPlay.validVersion(requestedVersion)) {
            notice(activity.getString(R.string.frontend_build_stale));
            return false;
        }
        if (!externalProfileCurrent()) return false;
        if (main != null && (!requestedTitle.equals(title) || !requestedVersion.equals(version))) {
            notice("Finish or cancel the pending build from the library toolbar first.");
            return false;
        }
        if (externalProfile != null && (!requestedTitle.equals(externalTitle) || !requestedVersion.equals(externalVersion))) {
            notice("Finish or cancel the pending external build review first.");
            return false;
        }
        externalProfile = profile;
        externalTitle = requestedTitle;
        externalVersion = requestedVersion;
        return true;
    }

    void showExternalTile(String title, String version, String profile) {
        if (lockExternal(profile, title, version)) showForm(title, version);
    }

    void showExternalArchive(LibraryFiles.ArchiveImport archive, String profile) {
        if (main != null && (!main.equals(archive.uri())
                || !archive.selected().prefix().equals(archivePrefix))) {
            notice("Finish or cancel the pending build from the library toolbar first.");
            return;
        }
        if (lockExternal(profile, archive.game().titleId(), archive.game().version())) showForArchive(archive);
    }

    private boolean externalProfileCurrent() {
        if (externalProfile == null || externalProfile.equals(UserProfiles.activeId(activity))) return true;
        clear();
        notice(activity.getString(R.string.frontend_build_stale));
        return false;
    }

    private boolean externalEditionCurrent() {
        if (!externalProfileCurrent()) return false;
        if (externalProfile == null || java.util.Objects.equals(externalTitle, title)
                && java.util.Objects.equals(externalVersion, version)) return true;
        clear();
        notice(activity.getString(R.string.frontend_build_stale));
        return false;
    }

    void showFolder(Game game, Uri source, String profile) {
        if (main != null || previous != null || !PreparedPlay.validVersion(game.version())) {
            notice("Finish the pending review or select an edition with a valid revision.");
            return;
        }
        var files = new LibraryFiles(activity);
        boolean linked = files.linkedTree(source);
        if (!linked && files.wasLinkedTree(source)) { stale(); return; }
        if (linked && profile == null) profile = UserProfiles.activeId(activity);
        if (profile != null && !lockExternal(profile, game.titleId(), game.version())) return;
        if (!externalProfileCurrent() || externalProfile != null && profile == null) return;
        title = game.titleId();
        version = game.version();
        main = source;
        sourceKind = linked ? PlainGameInput.LINKED : PlainGameInput.FOLDER;
        archivePrefix = null;
        modules.clear();
        review();
    }

    void showForTile(String tileTitle, String tileVersion) {
        showForm(tileTitle, PreparedPlay.validVersion(tileVersion) ? tileVersion : "01.00");
    }

    void resume(BuildQueueRecovery.Entry entry, PreparedPlay.Edition installed,
                LibraryFiles.ArchiveImport archive, Uri folder) {
        if (main != null || externalProfile != null || previous != null || recovery != null
                || !AndroidBuildService.stillPending(activity, entry)) {
            notice("The review changed or another build review is open.");
            return;
        }
        if (entry.plan() == null || entry.plan().rebuild() != (installed != null)) {
            if (entry.plan() != null && entry.plan().startup() != null) {
                notice("The installation changed. Start a separate review of the game and startup modules.");
                return;
            }
            // A newly published title or a legacy hint needs a separate new selection.
            if (installed != null) rebuild(installed);
            else showForTile(entry.title(), entry.revision());
            return;
        }
        if (installed != null) {
            rebuild(installed, entry);
            return;
        }
        if (!lockExternal(UserProfiles.activeId(activity), entry.title(), entry.revision())) return;
        recovery = entry;
        startup = entry.plan().startup();
        title = entry.title();
        version = entry.revision();
        if (archive != null || folder != null) {
            main = archive != null ? archive.uri() : folder;
            archivePrefix = archive == null ? null : archive.selected().prefix();
            sourceKind = archive == null ? PlainGameInput.FOLDER : PlainGameInput.ZIP;
            // A recovery hint has no URI. Only the exact original source hash may select this route.
            if (archive == null && startup != null && new LibraryFiles(activity).linkedTree(main)
                    && PreparedBuildRequest.supportsTarget(title, false)) {
                sourceKind = PlainGameInput.LINKED;
                if (!request(1, 1, true, externalProfile, PreparedBuildRequest.destination(activity, title)).matchesReview())
                    sourceKind = PlainGameInput.FOLDER;
            }
            if (request(1, 1, false, externalProfile, PreparedBuildRequest.destination(activity, title)).matchesReview()) {
                review();
                return;
            }
            main = null;
            archivePrefix = null;
        }
        showForm(title, version);
    }

    boolean canReviewStockRebuild(PreparedPlay.Edition installed) {
        return installed != null && (!HostedBuild.TITLE.equals(installed.title())
                || LegacyStockMigration.preparedCandidate(new HostedBuild(activity, installed.title()), installed));
    }

    boolean canUpgrade(PreparedPlay.Edition installed) {
        return canReviewStockRebuild(installed) && PreparedPlay.upgradeEligible(activity.getFilesDir().toPath().resolve("games").resolve(installed.title()),
                installed, PreparedBuildRequest.launchCompatibility(activity));
    }
    void rebuild(PreparedPlay.Edition installed) { rebuild(installed, null); }

    private void rebuild(PreparedPlay.Edition installed, BuildQueueRecovery.Entry interrupted) {
        if (main != null || externalProfile != null) {
            notice("Finish or cancel the pending review first.");
            return;
        }
        var root = activity.getFilesDir().toPath().resolve("games").resolve(installed.title());
        String profile = UserProfiles.activeId(activity), token = PreparedBuildRequest.launchCompatibility(activity);
        checkBuildProof("Reviewing existing builds", () -> {
            if (!installed.equals(PreparedPlay.recordedEdition(root, installed.title())) || !canReviewStockRebuild(installed)) return null;
            if (HostedBuild.TITLE.equals(installed.title())) {
                try { LegacyStockMigration.verifyPrepared(root, installed, () -> {
                    if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
                }); } catch (java.io.IOException invalid) { return null; }
            }
            if (PreparedPlay.emptyRetained(root)) return new ExistingReview(null);
            var proof = PreparedPlay.upgradeReview(root, installed, token);
            return proof == null ? null : new ExistingReview(proof);
        }, result -> {
            if (main != null || externalProfile != null || !profile.equals(UserProfiles.activeId(activity))
                    || !java.util.Objects.equals(token, PreparedBuildRequest.launchCompatibility(activity))
                    || !AndroidBuildService.stillPending(activity, interrupted)) return;
            if (result == null) { notice(HostedBuild.TITLE.equals(installed.title())
                    ? "The original stock migration or prepared checksums could not be verified. Keep the existing builds and saves."
                    : "Review the retained build before compiling another copy."); return; }
            showRebuildSources(installed, interrupted, result.proof(), profile);
        });
    }

    private record ExistingReview(PreparedPlay.UpgradeReview proof) {}
    private void showRebuildSources(PreparedPlay.Edition installed, BuildQueueRecovery.Entry interrupted,
                                    PreparedPlay.UpgradeReview reviewedUpgrade, String profile) {
        var root = activity.getFilesDir().toPath().resolve("games").resolve(installed.title());
        if (!canReviewStockRebuild(installed) || !installed.equals(PreparedPlay.recordedEdition(root, installed.title()))
                || (reviewedUpgrade == null ? !PreparedPlay.emptyRetained(root)
                    : !PreparedPlay.upgradeEligible(root, installed, reviewedUpgrade.token()))) {
            notice("Review the retained build before compiling another copy.");
            return;
        }
        boolean data = java.nio.file.Files.exists(PreparedPlay.slot(root, false).resolve("requires-app0"),
                java.nio.file.LinkOption.NOFOLLOW_LINKS);
        if (data && java.nio.file.Files.isSymbolicLink(root.resolve("fs/app0"))) {
            notice("Move game data back to internal storage before rebuilding so the original files can be compared.");
            return;
        }
        // A fresh explicit same-edition rebuild may use the original licensed PKG.
        // Interrupted plain-startup reviews cannot switch source types.
        boolean stock = HostedBuild.TITLE.equals(installed.title());
        if (stock && !data) { notice("Original stock game data is required. Keep the existing build."); return; }
        boolean pkgRecovery = !stock && data && (interrupted == null || interrupted.plan() != null
                && interrupted.plan().startup() == null) && LicensedPkgInput.available(activity);
        String[] inputs = !data ? new String[]{"Original plain ELF"} : pkgRecovery
                ? new String[]{"Original game folder", "Original single-game ZIP or VPK", "Original Vita PKG and matching license"}
                : new String[]{"Original game folder", "Original single-game ZIP or VPK"};
        new ReviewSheet.Builder(activity).setTitle("Rebuild " + installed.title() + " " + installed.version())
                .setItems(inputs, (d, i) -> {
                    if (!AndroidBuildService.stillPending(activity, interrupted) || !canReviewStockRebuild(installed)
                            || !installed.equals(PreparedPlay.recordedEdition(root, installed.title()))
                            || (reviewedUpgrade == null ? !PreparedPlay.emptyRetained(root)
                                : !PreparedPlay.upgradeEligible(root, installed, reviewedUpgrade.token()))) {
                        stale(); return;
                    }
                    if (!lockExternal(profile, installed.title(), installed.version())) return;
                    recovery = interrupted;
                    startup = interrupted == null ? null : interrupted.plan().startup();
                    previous = installed;
                    upgrade = reviewedUpgrade;
                    title = installed.title();
                    version = installed.version();
                    if (pkgRecovery && i == 2) {
                        if (!recoveryPackageCurrent()) { stale(); return; }
                        showPkg();
                    } else pick(data ? (i == 0 ? FOLDER : ZIP) : MAIN);
                }).setNegativeButton("Cancel", null).show();
    }

    void showForArchive(LibraryFiles.ArchiveImport archive) {
        if (!PreparedBuildRequest.available(activity) || !externalProfileCurrent()) return;
        Game game = archive.game();
        if (externalProfile != null && (!game.titleId().equals(externalTitle) || !game.version().equals(externalVersion))) {
            notice("Finish or cancel the pending external build review first.");
            return;
        }
        if (!PreparedPlay.validVersion(game.version())) {
            notice("This ZIP title has no valid game revision. Choose a complete game source.");
            return;
        }
        if (main != null && (!main.equals(archive.uri()) || !game.titleId().equals(title)
                || !game.version().equals(version) || !archive.selected().prefix().equals(archivePrefix))) {
            notice("Finish or cancel the pending build from the library toolbar first.");
            return;
        }
        title = game.titleId();
        version = game.version();
        main = archive.uri();
        sourceKind = PlainGameInput.ZIP;
        archivePrefix = archive.selected().prefix();
        modules.clear();
        review();
    }

    private void showForm(String tileTitle, String tileVersion) {
        showForm(tileTitle, tileVersion, 0);
    }

    private void showForm(String tileTitle, String tileVersion, int fixedRequest) {
        if (classicPlainReview() && main == null) { notice("Finish or cancel the pending plain migration review first."); return; }
        if (!PreparedBuildRequest.available(activity) || !externalProfileCurrent()) return;
        if (externalProfile != null && (!externalTitle.equals(tileTitle) || !externalVersion.equals(tileVersion))) {
            notice("Finish or cancel the pending external build review first.");
            return;
        }
        if (main != null) {
            if (sourceKind == PlainGameInput.PKG && modules.isEmpty()) {
                if (packageName == null || needsExistingPkgReview()) inspectSelectedPackage(main);
                else askPackageLicense();
                return;
            }
            if (tileTitle != null && (!tileTitle.equals(title) || !tileVersion.equals(version))) {
                notice("Finish or cancel the pending build from the library toolbar first.");
                return;
            }
            review();
            return;
        }
        var fields = AddGameReviewUi.body(activity);
        AddGameReviewUi.heading(activity, fields, "Game identity");
        var id = activity instanceof LibraryActivity library ? library.launcherField() : new EditText(activity);
        id.setSingleLine();
        id.setHint("Unused title ID");
        id.setText(tileTitle == null ? (fixedRequest == 0 ? title : "") : tileTitle);
        if (tileTitle != null) id.setEnabled(false);
        var revision = activity instanceof LibraryActivity library ? library.launcherField() : new EditText(activity);
        revision.setSingleLine();
        revision.setHint("Revision");
        revision.setText(tileTitle != null ? tileVersion : fixedRequest != 0 || version == null ? "01.00" : version);
        if (tileTitle != null) revision.setEnabled(false);
        if (fixedRequest != 0) {
            var hint = new android.widget.TextView(activity);
            int inset = Math.round(20 * activity.getResources().getDisplayMetrics().density);
            fields.setPadding(inset, inset / 2, inset, inset / 2);
            hint.setText("Enter a title ID and revision, then choose the already-unprotected ARM executable.");
            fields.addView(hint);
        }
        AddGameReviewUi.heading(activity, fields, "Title ID");
        AddGameReviewUi.control(activity, id);
        fields.addView(id);
        AddGameReviewUi.heading(activity, fields, "Revision");
        AddGameReviewUi.control(activity, revision);
        fields.addView(revision);
        var builder = new ReviewSheet.Builder(activity)
                .setTitle(fixedRequest == MAIN ? "Build from ARM ELF" : "Build a compatible game")
                .setView(AddGameReviewUi.scroll(activity, fields))
                .setNegativeButton(android.R.string.cancel, (d, which) -> { if (externalProfile != null) clear(); })
                .setOnCancelListener(d -> { if (externalProfile != null) clear(); });
        if (fixedRequest != 0) {
            builder.setPositiveButton("Choose ELF", (dialog, which) -> {
                if (setEdition(id, revision)) pick(fixedRequest);
            });
        } else {
            builder.setPositiveButton("Choose source", (dialog, which) -> {
                if (!setEdition(id, revision)) return;
                if (startup != null) {
                    AddGameReviewUi.sourceChoices(activity, "Select the original source",
                            new String[]{"ZIP or VPK archive", "Extracted game folder"},
                            new String[]{"Select the original archive.", "Select the original game's folder."},
                            index -> pick(index == 0 ? ZIP : FOLDER), this::clear);
                    return;
                }
                boolean hasPkg = LicensedPkgInput.available(activity);
                AddGameReviewUi.sourceChoices(activity, "Choose game source",
                        hasPkg ? new String[]{"Vita PKG (.pkg + license)", "ZIP or VPK archive", "Extracted game folder", "Plain ARM ELF (advanced)"}
                               : new String[]{"ZIP or VPK archive", "Extracted game folder", "Plain ARM ELF (advanced)"},
                        hasPkg ? new String[]{"Choose a package, then its matching license.", "Select a game archive.", "Select a single game folder.", "Select an already-unprotected executable."}
                               : new String[]{"Select a game archive.", "Select a single game folder.", "Select an already-unprotected executable."},
                        index -> {
                            if (hasPkg != LicensedPkgInput.available(activity)) { stale(); return; }
                            if (hasPkg && index == 0) pick(PKG);
                            else {
                                int offset = hasPkg ? index - 1 : index;
                                pick(offset == 0 ? ZIP : offset == 1 ? FOLDER : MAIN);
                            }
                        }, () -> { if (externalProfile != null) clear(); });
            });
        }
        builder.show();
    }

    private boolean setEdition(EditText id, EditText revision) {
        title = id.getText().toString().trim();
        version = revision.getText().toString().trim();
        if (!externalEditionCurrent()) return false;
        if (!PreparedPlay.validTitle(title) || !PreparedPlay.validVersion(version)
                || !PreparedBuildRequest.supportsTarget(title, new HostedBuild(activity, title).hasPackagedProfile())
                || !java.nio.file.Files.notExists(
                activity.getFilesDir().toPath().resolve("games").resolve(title),
                java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            notice("Enter an unused title ID and a revision such as 01.00.");
            return false;
        }
        return true;
    }

    private void pick(int request) {
        var intent = request == FOLDER ? new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                : new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, request == MODULES);
        intent.putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { activity.startActivityForResult(intent, request); }
        catch (android.content.ActivityNotFoundException unavailable) {
            if (externalProfile != null) clear();
            notice("Document picker unavailable.");
        }
    }

    boolean onActivityResult(int request, int result, Intent data) {
        if (request == LINKED_LICENSE) {
            var pending = checkingLinked;
            var summary = checkingSummary;
            checkingLinked = null;
            checkingSummary = null;
            if (pending == null || summary == null) return true;
            if (result != Activity.RESULT_OK || data == null || data.getData() == null || data.getClipData() != null) {
                clear();
            } else checkLinkedMetadata(pending, summary, data.getData());
            return true;
        }
        if (request != MAIN && request != MODULES && request != FOLDER && request != ZIP && request != PKG && request != LICENSE) return false;
        if (main != null && sourceKind == PlainGameInput.LINKED) { stale(); return true; }
        if ((classicPlainReview() || stockPreparedReview()) && request != FOLDER && request != ZIP) { stale(); return true; }
        if (request == MODULES && sourceKind != PlainGameInput.ELF
                || startup != null && request != FOLDER && request != ZIP) {
            stale();
            return true;
        }
        if (request == PKG) {
            if (!externalProfileCurrent()) return true;
            if (result != Activity.RESULT_OK || data == null || data.getData() == null) {
                clear();
                return true;
            }
            inspectSelectedPackage(data.getData());
            return true;
        }
        if (!externalEditionCurrent()) return true;
        if (result != Activity.RESULT_OK || data == null) {
            if (request == LICENSE) clear();
            else if (request == MODULES && main != null) review();
            else if (externalProfile != null) clear();
            return true;
        }
        if (!PreparedPlay.validTitle(title) || !PreparedPlay.validVersion(version)) return true;
        if (request == LICENSE) {
            if (!recoveryPackageCurrent()) { stale(); return true; }
            if (sourceKind != PlainGameInput.PKG || main == null || data.getData() == null) { clear(); return true; }
            if (main.equals(data.getData())) { notice("Select the matching license, not the PKG again."); askPackageLicense(); return true; }
            modules.clear();
            modules.add(data.getData());
            licenseReview = null;
        } else if (request != MODULES) {
            if (recovery == null) resetStartup();
            main = data.getData();
            archivePrefix = null;
            sourceKind = request == FOLDER ? PlainGameInput.FOLDER
                    : request == ZIP ? PlainGameInput.ZIP : PlainGameInput.ELF;
            modules.clear();
        } else if (main != null) {
            var choice = new ArrayList<Uri>();
            var clip = data.getClipData();
            if (clip != null) {
                if (clip.getItemCount() > 15) { notice("Choose up to 15 optional ELF modules."); review(); return true; }
                for (int i = 0; i < clip.getItemCount(); i++) choice.add(clip.getItemAt(i).getUri());
            } else if (data.getData() != null) choice.add(data.getData());
            try { new PreparedBuildRequest(title, version, main, choice); }
            catch (IllegalArgumentException | NullPointerException invalid) {
                notice("Choose distinct optional ELF documents."); review(); return true;
            }
            modules.clear();
            modules.addAll(choice);
        }
        if (main != null) review();
        return true;
    }

    private String storageReview() {
        if (sourceKind == PlainGameInput.LINKED) return "\nBuild and game data · internal storage. The linked source stays read-only.";
        StringBuilder text = new StringBuilder("\nTemporary files and the first copy of the build need internal storage. "
                + "Final size depends on the compiled modules and game data. ");
        var storage = new VitaNativeStorage(activity);
        text.append(previous != null ? "Rebuilds keep the existing data location."
                : storage.gameLocation(title) == null ? "Final location · internal storage."
                : "Selected game folder · " + BuildFolderSpace.summary(activity, storage.gameLocation(title)));
        try {
            var manager = activity.getSystemService(android.os.storage.StorageManager.class);
            for (var volume : manager.getStorageVolumes()) {
                if (volume.isPrimary() || volume.getDirectory() == null
                        || !android.os.Environment.MEDIA_MOUNTED.equals(volume.getState())) continue;
                long free = volume.getDirectory().getUsableSpace();
                text.append("\n").append(volume.getDescription(activity)).append(" · ")
                        .append(free > 0 ? android.text.format.Formatter.formatShortFileSize(activity, free) + " free"
                                : "free space unknown");
            }
        } catch (RuntimeException unavailable) { text.append("\nAdditional storage information unavailable."); }
        return text.toString();
    }

    private PreparedBuildRequest request(int workers, int shaders, boolean internal, String profile, String destination) {
        return new PreparedBuildRequest(title, version, main, modules, sourceKind, archivePrefix, previous, workers,
                shaders, profile, destination, sourceKind == PlainGameInput.LINKED || legacyToken != null || internal, recovery,
                java.util.UUID.randomUUID().toString(), legacyToken, startup, upgrade);
    }

    private String size(long bytes) {
        return bytes < 0 ? "unknown" : android.text.format.Formatter.formatShortFileSize(activity, bytes);
    }

    private record Preview(PlainGameInput.Sizes sizes, long prior, long saveReserve, boolean configured,
                           boolean direct, boolean primary, long free, boolean disconnected) {}

    private Preview preview(PreparedBuildRequest request, PlainGameInput.Sizes sizes, long prior) {
        Uri folder = request.sourceKind() == PlainGameInput.LINKED ? null : new VitaNativeStorage(activity).gameLocation(request.title());
        long saveReserve = 0;
        if (request.previous() != null || request.legacyToken() != null) {
            try {
                saveReserve = new HostedSaves(activity.getFilesDir(), request.title(), request.profile())
                        .buildBackupPlanningBytes();
            } catch (java.io.IOException | RuntimeException unavailable) { saveReserve = -1; }
        }
        if (folder == null) return new Preview(sizes, prior, saveReserve, false, false, false, -1, false);
        try {
            var root = request.previous() == null ? GameDataStorage.directRoot(activity, folder) : null;
            if (root != null) {
                var parent = root.getParent().toFile();
                var manager = activity.getSystemService(android.os.storage.StorageManager.class);
                var volume = manager.getStorageVolume(parent);
                return new Preview(sizes, prior, saveReserve, true, true, volume == null || volume.isPrimary(),
                        new android.os.StatFs(parent.getPath()).getAvailableBytes(), false);
            }
        } catch (java.io.IOException | RuntimeException unavailable) {
            return new Preview(sizes, prior, saveReserve, true, false, false, -1, true);
        }
        return new Preview(sizes, prior, saveReserve, true, false, false, -1, false);
    }

    private String planText(Preview info, int mode, boolean internal, boolean rebuild) {
        var sizes = info.sizes();
        boolean move = info.direct() && !internal;
        long peak = sizes.internalPlan(mode, move && info.primary());
        if (info.saveReserve() > 0) peak = BuildWorkspaceFiles.plusReserve(peak, info.saveReserve());
        long free = activity.getFilesDir().getUsableSpace();
        boolean low = BuildPreflight.estimateLow(peak, free)
                || (move && BuildPreflight.estimateLow(sizes.retainedPlan(), info.free()));
        String modules = info.prior() > 0 ? size(info.prior()) + " based on the current build" : "size unknown";
        return "Selected input · " + size(sizes.input())
                + (sizes.input() < 0 ? " (planning for the " + size(sizes.unknownLimit()) + " staging limit)" : "")
                + (sizes.snapshot() == 0 ? "" : "\n" + (sourceKind == PlainGameInput.PKG ? "Temporary PKG copy" : "Streamed ZIP copy") + " · " + size(sizes.snapshot())
                + (sizes.snapshot() < 0 ? sourceKind == PlainGameInput.PKG ? " (estimated in the budget)" : " (extra space required, excluded below)" : ""))
                + "\nInternal planning estimate · " + size(peak) + " including compiler reserve · " + size(free) + " free"
                + "\nShader and texture cache budget · " + size(PlainGameInput.Sizes.shaderBudget(mode))
                + (info.saveReserve() == 0 ? "" : "\nSave safety backup and verification allowance · "
                        + (info.saveReserve() < 0 ? "unknown (allow extra internal space)" : size(info.saveReserve())))
                + "\nPrivate compiled modules · " + modules
                + "\nGame data · " + size(sizes.retained()) + (rebuild ? " already installed"
                : move ? (sizes.retained() < 0 ? " (allow up to " + size(sizes.retainedPlan()) + ")" : "")
                        + " on selected volume · " + size(info.free()) + " free" : " internal")
                + (!info.configured() || internal ? "" : info.disconnected()
                ? "\nSelected volume unavailable. Reconnect it or choose internal storage."
                : "\nAllow extra space in the selected folder for a compressed build copy.")
                + (low ? "\nSpace may be insufficient. Review temporary files and rebuildable caches in Library settings." : "");
    }

    private void estimate(PreparedBuildRequest request, android.widget.TextView label, AlertDialog dialog,
                          int[] mode, android.widget.CheckBox internal, Runnable[] refresh) {
        var queue = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        queue.setEnabled(false);
        Runnable timeout = () -> {
            if (!dialog.isShowing()) return;
            label.setText("The provider has not reported sizes yet. Allow extra room for input, compiler files and any archive copy.");
            queue.setEnabled(true);
        };
        label.postDelayed(timeout, 5000);
        var task = new Thread(() -> {
            Preview result;
            try {
                var sizes = PlainGameInput.estimate(activity, request, () -> {
                    if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
                });
                long prior = request.previous() == null ? -1 : BuildStorageReview.measureExistingModules(
                        PreparedPlay.modules(activity.getFilesDir().toPath().resolve("games").resolve(request.title())));
                result = preview(request, sizes, prior);
            } catch (java.io.IOException | RuntimeException unavailable) {
                result = null;
            }
            Preview measured = result;
            activity.runOnUiThread(() -> {
                label.removeCallbacks(timeout);
                if (!activity.isDestroyed() && dialog.isShowing()) {
                    if (measured == null) {
                        label.setText("Sizes unavailable. Keep extra space for input, compilation and archive copies.");
                    } else {
                        refresh[0] = () -> label.setText(planText(measured, mode[0], internal.isChecked(), request.previous() != null));
                        refresh[0].run();
                    }
                    queue.setEnabled(true);
                }
            });
        }, "prepared-size-preview");
        dialog.setOnDismissListener(d -> {
            label.removeCallbacks(timeout);
            task.interrupt();
        });
        task.start();
    }

    private boolean classicPlainReview() { return legacyToken != null && plainSource(); }
    private boolean stockPreparedReview() { return previous != null && HostedBuild.TITLE.equals(previous.title()); }

    void rebuildClassic(String oldTitle, String oldVersion) {
        if (!PreparedBuildRequest.available(activity) || !PreparedBuildRequest.preparedOnly(activity)
                || !PreparedPlay.validTitle(oldTitle) || !classicMigrationTarget(new HostedBuild(activity, oldTitle))
                || !PreparedPlay.validVersion(oldVersion) || main != null || externalProfile != null
                || recovery != null || previous != null || legacyToken != null) {
            notice("Finish the current review or choose a supported earlier edition.");
            return;
        }
        String profile = UserProfiles.activeId(activity);
        var root = activity.getFilesDir().toPath().resolve("games").resolve(oldTitle);
        checkBuildProof("Reviewing earlier game files", () -> LegacyPkgPublication.plainReviewToken(root, oldTitle, oldVersion),
                proof -> {
                    if (proof == null) { notice("Only a matching local earlier edition without pending recovery can migrate."); return; }
                    if (!profile.equals(UserProfiles.activeId(activity)) || main != null || externalProfile != null) { stale(); return; }
                    AddGameReviewUi.sourceChoices(activity, "Prepare " + oldTitle + " / " + oldVersion,
                            new String[]{"Original game folder", "Original single-game ZIP or VPK"},
                            new String[]{"Select already-unprotected files for this exact edition. Existing data, saves and old code are kept.",
                                    "Select a complete already-unprotected archive for this exact edition. The replacement stays on internal storage."},
                            i -> {
                                if (!classicMigrationTarget(new HostedBuild(activity, oldTitle))
                                        || !LegacyPkgPublication.matchesPlain(root, oldTitle, oldVersion, proof)
                                        || !lockExternal(profile, oldTitle, oldVersion)) { stale(); return; }
                                title = oldTitle; version = oldVersion; legacyToken = proof;
                                sourceKind = i == 0 ? PlainGameInput.FOLDER : PlainGameInput.ZIP;
                                pick(i == 0 ? FOLDER : ZIP);
                            }, this::clear);
                });
    }

    private boolean classicMigrationTarget(HostedBuild build) {
        return PreparedBuildRequest.supportsTarget(build.titleId, build.hasPackagedProfile())
                || LegacyStockMigration.possible(build);
    }

    private boolean plainSource() {
        return sourceKind == PlainGameInput.FOLDER || sourceKind == PlainGameInput.ZIP || sourceKind == PlainGameInput.LINKED;
    }

    private void stale() {
        clear();
        notice("The game, modules, firmware, profile or destination changed. Review the source again.");
    }

    private <T> void checkBuildProof(String title, java.util.function.Supplier<T> verify,
                                     java.util.function.Consumer<T> completed) {
        if (inspection != null) { notice("Finish or cancel the current review first."); return; }
        var dialog = new ReviewSheet.Builder(activity).setTitle(title)
                .setMessage("Checking selected local files. Nothing is changed during review.")
                .setNegativeButton("Cancel", (d, which) -> clear())
                .setOnCancelListener(d -> clear()).create();
        Thread worker = new Thread(() -> {
            T outcome;
            try { outcome = verify.get(); }
            catch (RuntimeException invalid) { outcome = null; }
            T result = outcome;
            Thread owner = Thread.currentThread();
            activity.runOnUiThread(() -> {
                if (inspection != owner) return;
                inspection = null; proofProgress = null;
                dialog.dismiss();
                if (activity.isFinishing() || activity.isDestroyed()) return;
                completed.accept(result);
            });
        }, "vita-build-proof");
        inspection = worker;
        proofProgress = dialog;
        try { dialog.show(); worker.start(); }
        catch (RuntimeException unavailable) { clear(); notice("Could not open the build review."); }
    }

    void cancelInspection() {
        if (inspection != null) inspection.interrupt();
        inspection = null;
        if (proofProgress != null) { var dialog = proofProgress; proofProgress = null; dialog.dismiss(); }
    }

    private void resetStartup() {
        cancelInspection();
        restoreInspection = false;
        reviewedSource = null;
        startup = null;
        options = null;
        displayedReview = null;
    }

    private boolean current(PreparedBuildRequest preview) {
        return main != null && preview.current(activity) && preview.matchesReview()
                && java.util.Objects.equals(recovery, preview.recovery())
                && preview.plan().source().equals(request(1, 1, false, preview.profile(), preview.destination()).plan().source())
                && (reviewedSource == null || reviewedSource.equals(preview.reviewDigest()));
    }

    private void inspect(PreparedBuildRequest preview) {
        if (!current(preview) || !plainSource() || !preview.supportsReviewedTarget(new HostedBuild(activity, title))) { stale(); return; }
        reviewedSource = preview.reviewDigest();
        inspection = PlainStartupDialog.inspect(activity, preview, inventory -> {
            inspection = null;
            if (!current(preview)) { stale(); return; }
            if (startup == null && preview.reviewedStockSource()) {
                try {
                    // Exact four already-plain original/firmware inputs only. The
                    // following review displays their identities before explicit queue consent.
                    startup = LegacyStockMigration.select(inventory);
                    var updated = request(preview.workers(), preview.shaderMode(), preview.internal(),
                            preview.profile(), preview.destination());
                    reviewedSource = updated.reviewDigest();
                    showReview(updated, inventory);
                } catch (java.io.IOException | IllegalArgumentException invalid) {
                    clear(); notice("Use the original already-plain stock edition and its four exact startup modules with verified firmware. No files were changed.");
                }
            } else if (startup == null) choose(preview, inventory);
            else {
                try {
                    if (!startup.equals(inventory.select(startup.picks()))) { stale(); return; }
                    showReview(preview, inventory);
                } catch (java.io.IOException | IllegalArgumentException changed) { stale(); }
            }
        }, this::clear);
    }

    private void choose(PreparedBuildRequest preview, PlainStartupSelection.Inventory inventory) {
        PlainStartupDialog.choose(activity, inventory, startup, sourceKind == PlainGameInput.LINKED, selected -> {
            if (!current(preview) || recovery != null) { stale(); return; }
            startup = selected;
            var updated = request(preview.workers(), preview.shaderMode(), preview.internal(),
                    preview.profile(), preview.destination());
            reviewedSource = selected == null && !classicPlainReview() ? null : updated.reviewDigest();
            showReview(updated, inventory);
        }, this::clear);
    }

    private static void checkLinked() throws java.io.InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
    }

    private void reviewLinked(PreparedBuildRequest preview) {
        if (!current(preview) || !preview.supportsReviewedTarget(new HostedBuild(activity, title))) {
            stale(); return;
        }
        checkBuildProof("Checking linked game", () -> {
            try {
                var tree = LinkedVitaTree.open(activity, preview.main(), preview.title(), PreparedBuildPicker::checkLinked);
                return tree.summary(preview.title(), preview.version(), PreparedBuildPicker::checkLinked);
            } catch (java.io.IOException unavailable) { return null; }
        }, summary -> {
            if (!current(preview)) { stale(); return; }
            if (summary == null) {
                clear();
                new ReviewSheet.Builder(activity).setTitle("Cannot review linked game")
                        .setMessage("Check read access in Advanced Setup and select the same base title and revision. "
                                + "Use one complete game without embedded licenses, saves or unsupported files.")
                        .setPositiveButton("Close", null).show();
                return;
            }
            var sheet = new ReviewSheet.Builder(activity).setTitle(summary.emulator() + " · " + title + " / " + version)
                    .setMessage(summary.description())
                    .setNegativeButton("Cancel", (d, w) -> clear()).setOnCancelListener(d -> clear());
            if (summary.eligible()) {
                sheet.setPositiveButton("Verify files", (d, w) -> inspect(preview));
            } else {
                if (summary.candidate()) sheet.setPositiveButton("Check metadata",
                        (d, w) -> checkLinkedMetadata(preview, summary, null));
                sheet.setNeutralButton("Choose my license", (d, w) -> {
                    if (!current(preview)) { stale(); return; }
                    checkingLinked = preview;
                    checkingSummary = summary;
                    pick(LINKED_LICENSE);
                });
            }
            sheet.show();
        });
    }

    private void checkLinkedMetadata(PreparedBuildRequest preview, LinkedVitaTree.Summary reviewed, Uri manual) {
        if (!current(preview) || reviewed.eligible() || manual == null && !reviewed.candidate()) { stale(); return; }
        checkBuildProof("Comparing edition metadata", () -> {
            try {
                var tree = LinkedVitaTree.open(activity, preview.main(), preview.title(), PreparedBuildPicker::checkLinked);
                return tree.checkMetadata(activity, preview.title(), preview.version(), manual,
                        PreparedBuildPicker::checkLinked, reviewed);
            } catch (java.io.IOException unavailable) { return null; }
        }, result -> {
            if (!current(preview)) { stale(); return; }
            String message = result == null ? "The source changed or metadata is unavailable. Review the link again."
                    : result.detail();
            clear();
            new ReviewSheet.Builder(activity).setTitle(reviewed.emulator() + " · " + preview.title() + " / " + preview.version())
                    .setMessage(message + "\n\nThis check cannot enable protected builds. Nothing was copied or queued.")
                    .setPositiveButton("Close", null).show();
        });
    }

    private void review() {
        if (!externalEditionCurrent()) return;
        restoreInspection = false;
        if (inspection != null) return;
        if (sourceKind == PlainGameInput.PKG) {
            var selection = currentLicenseSelection();
            if (selection == null) { askPackageLicense(); return; }
            if (licenseReview == null || !PkgLicenseIdentity.current(licenseReview.selection(), selection)) {
                checkBuildProof("Checking license metadata", () -> readLicenseMetadata(selection), reviewed -> {
                    if (!PkgLicenseIdentity.current(selection, currentLicenseSelection())) return;
                    if (!externalEditionCurrent() || !recoveryPackageCurrent()) { stale(); return; }
                    if (reviewed == null || !reviewed.result().canReview) {
                        showLicenseMismatch(reviewed); return;
                    }
                    licenseReview = reviewed;
                    review();
                });
                return;
            }
        }
        try {
            var preview = request(options == null ? 1 : options.workers, options == null ? 1 : options.shaders,
                    options != null && options.internal, UserProfiles.activeId(activity), PreparedBuildRequest.destination(activity, title));
            if (sourceKind == PlainGameInput.PKG && (recovery != null || previous != null)
                    && (!recoveryPackageCurrent() || !preview.matchesReview())) { stale(); return; }
            if (sourceKind == PlainGameInput.LINKED) {
                reviewLinked(preview);
            } else if (classicPlainReview() || preview.stockPreparedRebuild()) {
                var root = activity.getFilesDir().toPath().resolve("games").resolve(title);
                if (!preview.targetAvailable(root)) { stale(); return; }
                if (reviewedSource == null) reviewedSource = preview.reviewDigest();
                inspect(preview);
            } else if (startup != null || reviewedSource != null) inspect(preview);
            else showReview(preview, null);
        } catch (IllegalArgumentException invalid) { stale(); }
    }

    private String workerEstimate(int requested) {
        int limit = 1;
        try {
            var manager = activity.getSystemService(android.app.ActivityManager.class);
            if (manager != null) {
                var memory = new android.app.ActivityManager.MemoryInfo();
                manager.getMemoryInfo(memory);
                limit = PreparedBuildRequest.workerLimit(requested, Runtime.getRuntime().availableProcessors(),
                        memory.availMem, memory.lowMemory);
            }
        } catch (RuntimeException unavailable) { /* A missing memory reading is not permission for parallel work. */ }
        return "Estimated safe upper limit now: " + limit + " worker(s). Rechecked at compilation; actual workers may be fewer.";
    }

    private void showReview(PreparedBuildRequest preview, PlainStartupSelection.Inventory inventory) {
        var plan = recovery == null ? null : recovery.plan();
        boolean plainEntry = sourceKind == PlainGameInput.ELF;
        // Preserve a restored request, even when the current device/CPU budget is lower.
        // All new choices are limited to the current hardware ceiling, and the worker clamps again at launch.
        int[] selectedWorkers = {options != null ? options.workers : plan != null ? plan.workers() : 1};
        var fields = AddGameReviewUi.body(activity);
        if (sourceKind == PlainGameInput.PKG) AddGameReviewUi.note(activity, fields, "Confirm the edition and build settings before queuing.");
        AddGameReviewUi.heading(activity, fields, "Game and source");
        int margin = Math.round(20 * activity.getResources().getDisplayMetrics().density);
        fields.setPadding(margin, margin / 2, margin, 0);
        var description = new android.widget.TextView(activity);
        description.setText((sourceKind == PlainGameInput.PKG && packageName != null ? packageName + "\n" : "")
                + title + " / " + version + "\n" + (plainEntry
                        ? "One plain ELF and " + modules.size() + " optional module(s)."
                        : sourceKind == PlainGameInput.PKG ? "One licensed base-game PKG and its matching license. Experimental: extraction and compilation must both succeed; not every game is supported."
                        : sourceKind == PlainGameInput.LINKED ? "Verified linked base game and startup modules. No update, DLC or license will be copied."
                        : "One game " + (sourceKind == PlainGameInput.FOLDER ? "folder" : "ZIP")
                        + ". Vita Native checks the edition and copies only this title's supported, already-unprotected game data.")
                        + (legacyToken == null ? "" : "\n\nThe existing title is preserved until the replacement succeeds. Saves, settings and DLC stay in place; prior game data is retained as a backup.")
                        + (previous == null ? "" : "\n\nUse the original input for this edition. This switches all profiles to a new compiled copy. The old build stays on disk. Only compatible copies can be reactivated. Saves and installed data stay in place.")
                        + "\n\nStandard compiler · one worker by default. Plug in if possible. Compilation can heat the device."
                        + "\n\n" + activity.getString(R.string.frontend_build_time)
                        + "\n" + activity.getString(R.string.frontend_build_space,
                                android.text.format.Formatter.formatShortFileSize(activity, BuildPreflight.REQUIRED_SPACE_BYTES),
                                android.text.format.Formatter.formatShortFileSize(activity, activity.getFilesDir().getUsableSpace()))
                        + "\n\n" + activity.getString(R.string.frontend_build_final_note) + storageReview());
        fields.addView(description);
        if (sourceKind == PlainGameInput.PKG && licenseReview != null) {
            AddGameReviewUi.heading(activity, fields, "Selected license");
            AddGameReviewUi.note(activity, fields, licenseReview.filename() + "\n" + licenseReview.result().detail);
        }
        if (plainSource()) PlainStartupDialog.summary(activity, fields, inventory, startup);
        if (plan != null) description.append(startup != null
                ? "\n\nRestored the original startup selection. To change it, cancel and start a new build."
                : "\n\nRestored for review. Choose the same source and modules in the original order. Only matching, verified compiler output can be reused.");
        var estimate = new android.widget.TextView(activity);
        estimate.setText("Estimating internal and final storage…");
        AddGameReviewUi.heading(activity, fields, "Storage estimate");
        fields.addView(estimate);
        var internal = new android.widget.CheckBox(activity);
        if (sourceKind == PlainGameInput.LINKED) {
            internal.setChecked(true);
            internal.setEnabled(false);
        } else if (legacyToken != null) {
            internal.setChecked(true);
            internal.setEnabled(false);
            internal.setText("Keep replacement on internal storage. Existing saves and original game data are retained.");
            AddGameReviewUi.control(activity, internal);
            fields.addView(internal);
        } else if (previous == null && new VitaNativeStorage(activity).gameLocation(title) != null) {
            internal.setText("Keep this title on internal storage instead of moving its data to the selected folder.");
            internal.setChecked(options != null ? options.internal : plan != null && plan.internal());
            AddGameReviewUi.control(activity, internal);
            fields.addView(internal);
        }
        Runnable[] refresh = { () -> {} };
        internal.setOnCheckedChangeListener((v, on) -> refresh[0].run());
        AddGameReviewUi.heading(activity, fields, "Build options");
        var workerChoice = new android.widget.Button(activity);
        workerChoice.setAllCaps(false);
        AddGameReviewUi.control(activity, workerChoice);
        fields.addView(workerChoice, new LinearLayout.LayoutParams(-1, -2));
        var workerHint = new android.widget.TextView(activity);
        if (activity instanceof LibraryActivity library) {
            workerHint.setTextSize(library.launcherAccessibility().textSp(14));
            workerHint.setTextColor(library.launcherColor(BrandColors.SUBTLE));
        } else workerHint.setTextSize(14);
        workerHint.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        fields.addView(workerHint, new LinearLayout.LayoutParams(-1, -2));
        Runnable refreshWorkers = () -> {
            workerChoice.setText("Compiler CPU count: " + selectedWorkers[0]);
            workerChoice.setEnabled(PreparedBuildRequest.workerCeiling(Runtime.getRuntime().availableProcessors()) > 1
                    || selectedWorkers[0] != 1);
            workerHint.setText(workerEstimate(selectedWorkers[0]));
        };
        workerChoice.setOnClickListener(view -> {
            int maximum = PreparedBuildRequest.workerCeiling(Runtime.getRuntime().availableProcessors());
            String[] counts = new String[maximum];
            for (int i = 0; i < maximum; i++) counts[i] = (i + 1) + (i == 0 ? " CPU (recommended)" : " CPUs");
            new ReviewSheet.Builder(activity).setTitle("Compiler CPU count")
                    .setItems(counts, (dialog, which) -> {
                        selectedWorkers[0] = which + 1;
                        refreshWorkers.run();
                    }).setNegativeButton(android.R.string.cancel, null).show();
        });
        refreshWorkers.run();
        String workerWarning = "One CPU is recommended. More compiler workers increase heat, battery use and RAM demand, "
                + "and may cause thermal throttling or build failure. The compiler reduces concurrency when resources are limited.";
        if (activity instanceof LibraryActivity library) new SettingsSurface(library).warning(fields, workerWarning);
        else AddGameReviewUi.note(activity, fields, workerWarning);
        int[] shaderMode = {plainEntry ? 1 : options != null ? options.shaders
                : plan != null ? plan.shaders() : ShaderPreparation.buildMode(activity, title)};
        if (!plainEntry && ShaderPreparation.available(activity)) {
            var presets = new android.widget.RadioGroup(activity);
            String[] options = {"Fast · skip shader preparation", "Balanced · prepare common shaders and textures",
                    "Maximum Performance · allow more time and space for shader and texture preparation"};
            for (int i = 0; i < options.length; i++) {
                int mode = i + 1;
                var radio = new android.widget.RadioButton(activity);
                radio.setId(android.view.View.generateViewId());
                radio.setText(options[i]);
                AddGameReviewUi.control(activity, radio);
                presets.addView(radio);
                if (mode == shaderMode[0]) presets.check(radio.getId());
                radio.setOnCheckedChangeListener((v, on) -> { if (on) { shaderMode[0] = mode; refresh[0].run(); } });
            }
            fields.addView(presets);
            var hint = new android.widget.TextView(activity);
            hint.setText("Applies to this build. Unsupported shaders use runtime translation. All modes use the standard CPU optimizer.");
            fields.addView(hint);
        } else shaderMode[0] = 1;
        if (preview.upgrade() != null) AddGameReviewUi.heading(activity, fields,
                "Both incompatible older builds stay intact. New code needs extra local space; only a verified new build can be selected.");
        var scroll = new android.widget.ScrollView(activity);
        scroll.addView(fields);
        var dialog = new ReviewSheet.Builder(activity).setTitle(previous == null && legacyToken == null ? "Review game build" : "Review rebuild")
                .setNegativeButton(android.R.string.cancel, (choice, which) -> clear())
                .setView(scroll)
                .setPositiveButton(plan == null ? "Queue build" : "Confirm and queue", (choice, which) ->
                        submit(selectedWorkers[0], shaderMode[0], internal.isChecked(), preview));
        if (sourceKind == PlainGameInput.PKG) dialog.packageStep(3);
        if (plainEntry) dialog.setNeutralButton("Choose optional modules", (choice, which) -> {
            options = new Options(selectedWorkers[0], shaderMode[0], internal.isChecked());
            pick(MODULES);
        });
        if (sourceKind == PlainGameInput.PKG) dialog.setNeutralButton("Choose another license", (choice, which) -> {
            if (!current(preview) || !recoveryPackageCurrent()) { stale(); return; }
            options = new Options(selectedWorkers[0], shaderMode[0], internal.isChecked());
            licenseReview=null; modules.clear(); askPackageLicense();
        });
        if (plainSource() && plan == null && !preview.reviewedStockSource()) dialog.setNeutralButton("Startup modules", (choice, which) -> {
            if (!current(preview)) { stale(); return; }
            options = new Options(selectedWorkers[0], shaderMode[0], internal.isChecked());
            var selected = request(options.workers, options.shaders, options.internal, preview.profile(), preview.destination());
            reviewedSource = selected.reviewDigest();
            if (inventory == null) inspect(selected);
            else choose(selected, inventory);
        });
        dialog.setOnCancelListener(d -> clear());
        try {
            var shown = dialog.show();
            displayedReview = () -> shown.isShowing() && current(preview)
                    ? request(selectedWorkers[0], shaderMode[0], internal.isChecked(),
                            preview.profile(), preview.destination()) : null;
            estimate(preview, estimate, shown, shaderMode, internal, refresh);
        } catch (IllegalArgumentException invalid) {
            clear();
            notice("Select the game source again.");
        }
    }

    private void submit(int workers, int shaderMode, boolean internal, PreparedBuildRequest preview) {
        if (!externalEditionCurrent()) return;
        if (sourceKind == PlainGameInput.PKG && (recovery != null || previous != null) && !recoveryPackageCurrent()) {
            stale(); return;
        }
        if (activity.getFilesDir().getUsableSpace() < BuildPreflight.REQUIRED_SPACE_BYTES) {
            clear();
            new ReviewSheet.Builder(activity).setTitle(R.string.frontend_build_low_space)
                    .setMessage("Review temporary files and rebuildable caches in Library settings. Original game files stay in place.")
                    .setPositiveButton(android.R.string.ok, null).show();
            return;
        }
        try {
            if (!current(preview)) { stale(); return; }
            var request = request(workers, shaderMode, internal, preview.profile(), preview.destination());
            if (!request.current(activity) || !request.matchesReview()
                    || !AndroidBuildService.stillPending(activity, recovery)) {
                clear();
                notice("The source, profile, folder or queue changed. Review the original job or start a new build.");
                return;
            }
            if (AndroidBuildService.building(title) || AndroidBuildService.queued(title)
                    || !request.supportsReviewedTarget(new HostedBuild(activity, title)) || !request.sourceReviewedForQueue()) {
                clear();
                notice("Build destination changed or already in use. Review the title again.");
                return;
            }
            var targetRoot = activity.getFilesDir().toPath().resolve("games").resolve(request.title());
            var selection = currentLicenseSelection();
            var confirmedLicense = selection == null ? null : licenseReview;
            if (sourceKind == PlainGameInput.PKG && (selection == null || confirmedLicense == null
                    || !PkgLicenseIdentity.current(selection, confirmedLicense.selection()))) { stale(); return; }
            checkBuildProof("Verifying build destination", () -> {
                if (request.sourceKind() == PlainGameInput.LINKED) {
                    try { LinkedVitaTree.open(activity, request.main(), request.title(), PreparedBuildPicker::checkLinked); }
                    catch (java.io.IOException unavailable) { return null; }
                }
                var checked = selection == null ? null : readLicenseMetadata(selection);
                if (!java.util.Objects.equals(confirmedLicense,checked)) return new QueueProof(false,checked);
                return new QueueProof(request.targetAvailable(targetRoot),checked);
            }, verified -> {
                try {
                    // Full proof belongs to this immutable request only. UI/profile/queue changes invalidate the result.
                    if (selection != null && verified != null && current(preview) && request.current(activity)
                            && PkgLicenseIdentity.current(selection,currentLicenseSelection())
                            && !java.util.Objects.equals(confirmedLicense,verified.license())) {
                        if (!externalEditionCurrent() || !recoveryPackageCurrent()) { stale(); return; }
                        var changed = verified.license();
                        if (changed == null || !changed.result().canReview) showLicenseMismatch(changed);
                        else {
                            licenseReview=changed;
                            notice("The selected license review changed. Confirm the displayed file again.");
                            review();
                        }
                        return;
                    }
                    if (verified == null || !verified.targetAvailable() || !current(preview) || !request.current(activity)
                            || !request.matchesReview() || !AndroidBuildService.stillPending(activity, recovery)
                            || AndroidBuildService.building(request.title()) || AndroidBuildService.queued(request.title())
                            || !request.supportsReviewedTarget(new HostedBuild(activity, request.title())) || !request.sourceReviewedForQueue()
                            || sourceKind == PlainGameInput.PKG && (recovery != null || previous != null) && !recoveryPackageCurrent()) {
                        clear(); notice("Build destination changed or already in use. Review the title again."); return;
                    }
                    // Carry the already reviewed PKG or exact library label for queue presentation only.
                    String displayName = sourceKind == PlainGameInput.PKG ? packageName : null;
                    if (AndroidBuildService.usableDisplayName(request.title(), displayName) == null
                            && activity instanceof LibraryActivity library)
                        displayName = library.queueDisplayName(request.title(), null);
                    activity.startForegroundService(request.toIntent(activity, AndroidBuildService.class)
                            .putExtra(AndroidBuildService.PREPARED_DISPLAY_NAME,
                                    AndroidBuildService.usableDisplayName(request.title(), displayName)));
                    clear(); queued.run();
                } catch (IllegalArgumentException | IllegalStateException | SecurityException invalid) {
                    clear(); notice("Could not queue the selected game input. Select it again.");
                }
            });
        } catch (IllegalArgumentException | IllegalStateException | SecurityException invalid) {
            clear();
            notice("Could not queue the selected game input. Select it again.");
        }
    }

    private record QueueProof(boolean targetAvailable,PkgLicenseIdentity.Review<Uri> license) {}

    private void clear() {
        resetStartup();
        checkingLinked = null;
        checkingSummary = null;
        licenseReview = null;
        recovery = null;
        previous = null;
        upgrade = null;
        main = null;
        archivePrefix = null;
        modules.clear();
        packageName = packageContentId = legacyToken = null;
        externalProfile = externalTitle = externalVersion = null;
    }

    private void notice(String message) { Toast.makeText(activity, message, Toast.LENGTH_LONG).show(); }
}
