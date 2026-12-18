package dev.vitanative.library;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/** Metadata-only dialog hints. This cannot establish patch or artifact validity. */
final class PatchPlanPresentation {
    private static final int MAX_SFO = 64 * 1024;

    record Stock(String title, String version, String appVersion) {}
    enum State { EMPTY, CONFLICT, AWAITING_METADATA, REVISION_UNKNOWN, REVISION_MISMATCH, REVISION_MATCHES }
    record Selection(int count, boolean changed, State state, String conflict, PatchPlans.Target target) {}

    static Stock readStock(Path app, String expectedTitle) {
        Path metadata = app.resolve("sce_sys/param.sfo");
        try (var input = Files.newInputStream(metadata, LinkOption.NOFOLLOW_LINKS)) {
            byte[] raw = StreamReads.read(input, MAX_SFO + 1);
            if (raw.length > MAX_SFO || !expectedTitle.equals(LibraryFiles.readSfoTitleId(raw))) return null;
            String version = LibraryFiles.readSfoString(raw, "VERSION");
            String appVersion = LibraryFiles.readSfoString(raw, "APP_VER");
            if (!version.matches("[0-9]{2}[.][0-9]{2}") || !appVersion.matches("[0-9]{2}[.][0-9]{2}"))
                return null;
            return new Stock(expectedTitle, version, appVersion);
        } catch (IOException | RuntimeException unavailable) {
            return null;
        }
    }

    static Selection assess(List<PatchPlans.Pack> packs, Set<String> saved, Set<String> draft,
                            boolean checking, Stock stock) {
        boolean changed = !saved.equals(draft);
        int count = draft.size();
        if (count == 0) return new Selection(0, changed, State.EMPTY, "", null);
        PatchPlans.Target target;
        try {
            target = PatchPlans.selected(packs, draft).get(0).entry().target();
        } catch (IOException conflict) {
            // The pure selection checker emits fixed validation messages, never file paths or payload bytes.
            return new Selection(count, changed, State.CONFLICT, conflict.getMessage(), null);
        }
        State state = checking ? State.AWAITING_METADATA : stock == null ? State.REVISION_UNKNOWN
                : stock.title().equals(target.title()) && stock.version().equals(target.version())
                    && stock.appVersion().equals(target.appVersion()) ? State.REVISION_MATCHES
                : State.REVISION_MISMATCH;
        return new Selection(count, changed, state, "", target);
    }
}
