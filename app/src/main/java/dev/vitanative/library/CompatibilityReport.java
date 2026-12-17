package dev.vitanative.library;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.widget.EditText;
import android.widget.Toast;

/** Builds a user-reviewed compatibility draft from title metadata and optional notes. */
final class CompatibilityReport {
    private CompatibilityReport() {}

    static void open(Activity activity, String title, String name, String version, HostedBuild hosted) {
        var outcomes = CompatibilityReportText.Result.values();
        String[] choices = java.util.Arrays.stream(outcomes).map(result -> result.label).toArray(String[]::new);
        new AlertDialog.Builder(activity).setTitle("Report compatibility")
                .setItems(choices, (dialog, which) -> {
                    var result = outcomes[which];
                    if (result != CompatibilityReportText.Result.FAILED) {
                        preview(activity, title, name, version, result, null, hosted);
                        return;
                    }
                    new AlertDialog.Builder(activity).setTitle("Where did it fail?")
                            .setItems(new String[]{"During the build", "When launching the game", "Not sure"},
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
        String subject = CompatibilityReportText.subject(title, name);
        String appVersion;
        try { appVersion = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName; }
        catch (PackageManager.NameNotFoundException unavailable) { appVersion = null; }
        String summary = CompatibilityReportText.summary(title, name, version, appVersion, Build.MODEL,
                Build.VERSION.RELEASE, result, phase);
        var scroll = new android.widget.ScrollView(activity);
        var panel = new android.widget.LinearLayout(activity);
        panel.setOrientation(android.widget.LinearLayout.VERTICAL);
        int padding = (int) (20 * activity.getResources().getDisplayMetrics().density + 0.5f);
        panel.setPadding(padding, padding / 2, padding, padding / 2);
        scroll.addView(panel);
        var reportText = new android.widget.TextView(activity);
        reportText.setText(summary);
        reportText.setTextIsSelectable(true);
        panel.addView(reportText);
        var details = new android.widget.CheckBox(activity);
        details.setText(R.string.report_include_stock_context);
        if (hosted != null) panel.addView(details);
        EditText notes = new EditText(activity);
        notes.setHint("Gameplay, controls, audio, saves or DLC tested");
        notes.setMinLines(2);
        panel.addView(notes);
        var dialog = new AlertDialog.Builder(activity).setTitle("Share compatibility report").setView(scroll)
                .setNegativeButton("Cancel", null)
                .setNeutralButton("GitHub", (button, which) -> draft(activity, subject,
                        report(reportText.getText().toString(), notes)))
                .setPositiveButton("Share", (button, which) -> {
                    Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_SUBJECT, subject)
                            .putExtra(Intent.EXTRA_TEXT, report(reportText.getText().toString(), notes));
                    activity.startActivity(Intent.createChooser(share, "Share compatibility report"));
                }).show();
        if (hosted == null) return;
        var cached = new CompatibilityReportText.Technical[1];
        var loading = new boolean[1];
        Runnable redraw = () -> {
            boolean include = details.isChecked();
            boolean waiting = include && loading[0];
            reportText.setText(waiting ? summary + "\n\n" + activity.getString(R.string.report_context_checking)
                    : include && cached[0] == null ? summary + "\n\n" + activity.getString(R.string.report_context_unavailable)
                    : CompatibilityReportText.withTechnical(summary, cached[0], include));
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(!waiting);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(!waiting);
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

    private static void draft(Activity activity, String subject, String body) {
        Uri draft = Uri.parse("https://github.com/EyitoCODE/vita-native/issues/new").buildUpon()
                .appendQueryParameter("title", subject)
                .appendQueryParameter("body", body).build();
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, draft).addCategory(Intent.CATEGORY_BROWSABLE));
        } catch (ActivityNotFoundException unavailable) {
            Toast.makeText(activity, "Open GitHub in a browser to submit a report.", Toast.LENGTH_LONG).show();
        }
    }
}
