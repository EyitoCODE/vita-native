package dev.vitanative.library;

import android.content.Context;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;

/** Production build and launch must compute precisely the same complete identity under the title lock. */
record PatchBuildIdentity(Path app, Path eboot, PatchPlans.Plan plan, FirmwareArchive firmware,
                          PatchLaunchRoute.Fingerprint fingerprint) {
    static java.util.List<PatchPlans.Choice> selected(Context context, String profile, String title, String selection)
            throws IOException {
        if (!profile.equals(new UserProfiles(context).active().id())) {
            throw new IOException("Switch back to the profile that selected these patches.");
        }
        var stored = new PatchPlanStore(context.getFilesDir().toPath(), profile, title).load();
        var choices = PatchPlans.selected(stored.packs(), stored.selected());
        if (choices.isEmpty() || !selection.equals(PatchPlans.selectionKey(choices))) {
            throw new IOException("The saved patch selection changed. Verify it and build again.");
        }
        return choices;
    }

    static PatchBuildIdentity read(Context context, HostedBuild target, String profile, String selection,
                                   PatchArtifacts.Checkpoint check) throws IOException, InterruptedException {
        if (!target.experimental() || !target.ready()) throw new IOException("Build the generated stock title first.");
        Path app = target.fs.resolve("app0");
        Path expected = context.getFilesDir().toPath().toRealPath().resolve("games").resolve(target.titleId).resolve("fs/app0");
        if (!Files.isDirectory(app, LinkOption.NOFOLLOW_LINKS) || !app.toRealPath().equals(expected)) {
            throw new IOException("Patched gameplay needs a stock copy in private internal storage.");
        }
        var choices = selected(context, profile, target.titleId, selection);
        Path eboot;
        PatchPlans.Plan plan;
        try {
            byte[] sfo;
            try (var input = Files.newInputStream(app.resolve("sce_sys/param.sfo"), LinkOption.NOFOLLOW_LINKS)) {
                sfo = StreamReads.read(input, 64 * 1024 + 1);
            }
            if (sfo.length > 64 * 1024 || !target.titleId.equals(LibraryFiles.readSfoString(sfo, "TITLE_ID")))
                throw new IOException("Unexpected stock metadata.");
            eboot = VitaExecutable.requireElf(context, app);
            plan = PatchPlans.verify(choices, target.titleId, LibraryFiles.readSfoString(sfo, "VERSION"),
                    LibraryFiles.readSfoString(sfo, "APP_VER"), eboot, check);
        } catch (IOException invalid) {
            throw new IOException("Selected patches no longer match this stock title, revision or executable.");
        }
        FirmwareArchive firmware;
        try { firmware = new FirmwareStore(context).read(); }
        catch (IOException invalid) { throw new IOException("Set up verified firmware before using patches."); }
        var application = context.getApplicationInfo();
        if (application.splitSourceDirs != null && application.splitSourceDirs.length != 0)
            throw new IOException("Split app installs do not support this separate build yet.");
        String tree = PatchArtifacts.inputTree(app, check);
        String recipe = PatchArtifacts.fileHash(Paths.get(application.sourceDir), 1024L * 1024 * 1024, check);
        String key = PatchArtifacts.key(selection, plan, profile, tree, firmware.patchBuildIdentity(), recipe);
        return new PatchBuildIdentity(app, eboot, plan, firmware, new PatchLaunchRoute.Fingerprint(key, tree));
    }
}
