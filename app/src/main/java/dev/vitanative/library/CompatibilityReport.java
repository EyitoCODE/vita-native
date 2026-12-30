package dev.vitanative.library;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.os.Build;
import android.widget.EditText;

/** Builds a user-reviewed compatibility draft from title metadata and optional notes. */
final class CompatibilityReport {
    private CompatibilityReport() {}

    static void open(Activity activity, String title, String name, String version, HostedBuild hosted) {
        var outcomes = CompatibilityReportText.Result.values();
        String[] choices = java.util.Arrays.stream(outcomes).map(result -> result.label).toArray(String[]::new);
        new ReviewSheet.Builder(activity).setTitle(R.string.report_compatibility)
                .setAdapter(DiagnosticPresentationUi.choices(activity,choices,false), (dialog, which) -> {
                    var result = outcomes[which];
                    if (result != CompatibilityReportText.Result.FAILED) {
                        preview(activity, title, name, version, result, null, hosted);
                        return;
                    }
                    new ReviewSheet.Builder(activity).setTitle("Where did it fail?")
                            .setAdapter(DiagnosticPresentationUi.choices(activity,new String[]{"During the build", "When launching the game", "Not sure"},false),
                                    (phase, choice) -> preview(activity, title, name, version, result, switch (choice) {
                                        case 0 -> CompatibilityReportText.FailurePhase.BUILD;
                                        case 1 -> CompatibilityReportText.FailurePhase.LAUNCH;
                                        default -> CompatibilityReportText.FailurePhase.UNKNOWN;
                                    }, hosted))
                            .setNegativeButton("Back", (phase, button) -> open(activity, title, name, version, hosted)).show();
                })
                .setNegativeButton("Cancel", null).show();
    }

    private static void preview(Activity activity, String title, String name, String version,
                                CompatibilityReportText.Result result, CompatibilityReportText.FailurePhase phase,
                                HostedBuild hosted) {
        String appVersion = null;
        long build = 0;
        try {
            var info = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0);
            appVersion = info.versionName;
            build = info.getLongVersionCode();
        } catch (PackageManager.NameNotFoundException unavailable) {
            // Keep the local preview available even if the package lookup fails.
        }
        String summary = CompatibilityReportText.localSummary(title, name, version, appVersion, build,
                Build.MODEL, Build.VERSION.RELEASE, result, phase);
        var panel=DiagnosticPresentationUi.body(activity);
        var summaryCard=DiagnosticPresentationUi.card(panel,"Report details");
        var reportText=DiagnosticPresentationUi.label(summaryCard,summary,15,BrandColors.TEXT,false,true);
        var measurementCard=DiagnosticPresentationUi.card(panel,"Local measurements");
        var local=DiagnosticPresentationUi.label(measurementCard,"Checking local measurements.",15,BrandColors.TEXT,false,true);
        var privacy=DiagnosticPresentationUi.card(panel,"Local preview only");
        DiagnosticPresentationUi.label(privacy,activity.getString(R.string.report_local_notice),15,BrandColors.SUBTLE,false,false);
        var details=new android.widget.CheckBox(activity);
        details.setText(R.string.report_include_stock_context);
        details.setTextSize(DiagnosticPresentationUi.textSp(activity,15));
        details.setTextColor(DiagnosticPresentationUi.color(activity,BrandColors.TEXT));
        details.setMinHeight(DiagnosticPresentationUi.dp(activity,48));
        if(hosted!=null) privacy.addView(details);
        var notesCard=DiagnosticPresentationUi.card(panel,"Notes");
        EditText notes=DiagnosticPresentationUi.field(activity);
        notes.setHint("Gameplay, controls, audio, saves or DLC tested");
        notes.setMinLines(3);
        notes.setGravity(android.view.Gravity.TOP|android.view.Gravity.START);
        notes.setContentDescription("What was tested");
        notesCard.addView(notes);
        var scroll=DiagnosticPresentationUi.scroll(panel);
        // Decisions 20–22 keep online contributions on hold. Never put a report into a URL.
        var dialog = new ReviewSheet.Builder(activity).setTitle(R.string.report_compatibility).setView(scroll)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.report_preview, null).show();
        // Only aggregate existing opt-in evidence. No new collection, file names, log lines or identifiers.
        String profile = UserProfiles.activeId(activity);
        long code = build;
        var waitingForMeasurements = new boolean[]{true};
        var loading = new boolean[1];
        Runnable previewReady = () -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setEnabled(!waitingForMeasurements[0] && !(details.isChecked() && loading[0]));
        previewReady.run();
        new Thread(() -> {
            String stats = PerformanceLog.latestStatistics(activity, profile, title);
            String exit = DeviceReport.recentGameExit(activity, title, code);
            String outcome = "Unavailable";
            try {
                for (var item : BuildQueueHistoryStore.recent(activity)) {
                    if (item.status() != BuildQueueHistory.Status.REMOVED && title.equals(item.id())
                            && (item.kind() == BuildResultPolicy.Kind.GAME || item.kind() == BuildResultPolicy.Kind.PREPARED)) {
                        outcome = item.status().name();
                        break;
                    }
                }
            } catch (RuntimeException unavailable) { /* No inference from absent or unreadable history. */ }
            String measurements = "\nLatest recorded build for this title · " + outcome
                    + "\nRecent abnormal exit for this title and app build (game revision and profile not recorded) · " + exit
                    + "\nLatest performance log for this profile and title (revision unknown)\n" + stats;
            activity.runOnUiThread(() -> {
                if (!dialog.isShowing() || activity.isDestroyed() || activity.isFinishing()) return;
                if (!profile.equals(UserProfiles.activeId(activity))) { dialog.dismiss(); return; }
                local.setText(measurements);
                waitingForMeasurements[0] = false;
                previewReady.run();
            });
        }, "vita-compatibility-evidence").start();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (!profile.equals(UserProfiles.activeId(activity))) { dialog.dismiss(); return; }
            String exact=report(reportText.getText().toString()+"\n"+local.getText(),notes);
            var body=DiagnosticPresentationUi.body(activity);
            var card=DiagnosticPresentationUi.card(body,"Local report preview");
            DiagnosticPresentationUi.label(card,exact,15,BrandColors.TEXT,false,true);
            new ReviewSheet.Builder(activity).setTitle(R.string.report_preview)
                    .setView(DiagnosticPresentationUi.scroll(body))
                    .setPositiveButton(android.R.string.ok, null).show();
        });
        if (hosted == null) return;
        var cached = new CompatibilityReportText.Technical[1];
        Runnable redraw = () -> {
            boolean include = details.isChecked();
            boolean waiting = include && loading[0];
            reportText.setText(waiting ? summary + "\n\n" + activity.getString(R.string.report_context_checking)
                    : include && cached[0] == null ? summary + "\n\n" + activity.getString(R.string.report_context_unavailable)
                    : CompatibilityReportText.withTechnical(summary, cached[0], include));
            previewReady.run();
        };
        details.setOnCheckedChangeListener((button, checked) -> {
            if (checked && cached[0] == null && !loading[0]) {
                loading[0] = true;
                new Thread(() -> {
                    CompatibilityReportText.Technical found;
                    try { found = CompatibilityContext.capture(activity, hosted); }
                    catch (RuntimeException unavailable) { found = null; }
                    var resultContext = found;
                    activity.runOnUiThread(() -> {
                        if (!dialog.isShowing() || activity.isFinishing() || activity.isDestroyed()) return;
                        if (!profile.equals(UserProfiles.activeId(activity))) { dialog.dismiss(); return; }
                        loading[0] = false;
                        cached[0] = resultContext;
                        redraw.run();
                    });
                }, "vita-compatibility-context").start();
            }
            redraw.run();
        });
    }

    private static String report(String summary, EditText notes) {
        String detail = notes.getText().toString().trim();
        return detail.isEmpty() ? summary : summary + "\n\n" + detail;
    }
}
