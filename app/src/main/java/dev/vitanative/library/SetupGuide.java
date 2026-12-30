package dev.vitanative.library;

import android.app.Activity;
import android.app.AlertDialog;

final class SetupGuide {
    private static final String[] STEPS = {"Link your games", "Choose storage", "Prepare firmware", "Build a game", "Play and troubleshoot"};
    static final int COLUMN_GAP_DP = 12;
    static boolean twoColumn(int widthDp, int heightDp, float effectiveFont) {
        // After existing 31dp page margins and inter-column gap, reserve >=400dp per column.
        // Narrow, portrait, short or large-font displays retain one fully scrollable column.
        return widthDp >= 874 && widthDp > heightDp && heightDp >= 360
                && Float.isFinite(effectiveFont) && effectiveFont > 0 && effectiveFont <= 1.15f;
    }
    static int contentWidthDp(int availableDp) { return availableDp > 760 ? 760 : -1; }
    static int stepCount() { return STEPS.length; }
    static String stepTitle(int step) { return STEPS[step]; }

    private static String answer(Activity owner, String id) {
        return HelpCatalog.articles(PreparedBuildRequest.preparedOnly(owner), AndroidBuildService.supportsPup(owner),
                        AndroidBuildService.supportsGameLicense(owner)).stream()
                .filter(article -> article.id().equals(id)).findFirst().map(HelpCatalog.Article::answer)
                .orElse("Open Settings > Help for the available guides.");
    }

    static void showSaves(Activity owner) {
        new ReviewSheet.Builder(owner).setTitle("Back up or transfer saves")
                .setMessage(answer(owner, "saves") + "\n\n" + answer(owner, "profiles"))
                .setPositiveButton("Done", null).show();
    }

    static void overview(Activity owner) {
        new ReviewSheet.Builder(owner).setTitle("Step-by-step setup")
                .setMessage(String.join("\n\n", STEPS))
                .setNegativeButton("Close", null)
                .setPositiveButton("Next", (dialog, which) -> show(owner, 0)).show();
    }

    static void show(Activity owner, int step) {
        if (step < 0 || step >= stepCount()) return;
        String id = new String[]{"setup", "storage", "firmware", "build", "play"}[step];
        String body = answer(owner, id);
        if (step == stepCount() - 1) body += "\n\n" + answer(owner, "launch-failure");
        var content = ControlPresentationUi.body(owner);
        var card = ControlPresentationUi.card(content, "Step " + (step + 1) + " of " + stepCount());
        var progress = new android.widget.ProgressBar(owner, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(stepCount());
        progress.setProgress(step + 1);
        progress.setContentDescription("Step " + (step + 1) + " of " + stepCount());
        if (owner instanceof LibraryActivity shell)
            progress.setProgressTintList(android.content.res.ColorStateList.valueOf(shell.launcherColor(BrandColors.HIGHLIGHT)));
        card.addView(progress, new android.widget.LinearLayout.LayoutParams(-1, -2));
        var article = ControlPresentationUi.label(owner, card, body, 16, BrandColors.TEXT, false);
        article.setTextIsSelectable(true);
        var dialog = new ReviewSheet.Builder(owner).setTitle(stepTitle(step))
                .setView(AddGameReviewUi.scroll(owner, content)).setNegativeButton("Close", null);
        if (step > 0) dialog.setNeutralButton("Previous", (d, i) -> show(owner, step - 1));
        if (step + 1 < STEPS.length) dialog.setPositiveButton("Next", (d, i) -> show(owner, step + 1));
        else dialog.setPositiveButton("Done", null);
        dialog.show();
    }
}
