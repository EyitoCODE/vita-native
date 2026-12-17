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

    static void open(Activity activity, String title, String name, String version) {
        var outcomes = CompatibilityReportText.Result.values();
        String[] choices = java.util.Arrays.stream(outcomes).map(result -> result.label).toArray(String[]::new);
        new AlertDialog.Builder(activity).setTitle("Report compatibility")
                .setItems(choices, (dialog, which) -> {
                    var result = outcomes[which];
                    if (result != CompatibilityReportText.Result.FAILED) {
                        preview(activity, title, name, version, result, null);
                        return;
                    }
                    new AlertDialog.Builder(activity).setTitle("Where did it fail?")
                            .setItems(new String[]{"During the build", "When launching the game", "Not sure"},
                                    (phase, choice) -> preview(activity, title, name, version, result, switch (choice) {
                                        case 0 -> CompatibilityReportText.FailurePhase.BUILD;
                                        case 1 -> CompatibilityReportText.FailurePhase.LAUNCH;
                                        default -> CompatibilityReportText.FailurePhase.UNKNOWN;
                                    }))
                            .setNegativeButton("Back", (phase, button) -> open(activity, title, name, version)).show();
                })
                .setNegativeButton("Cancel", null).show();
    }

    private static void preview(Activity activity, String title, String name, String version,
                                CompatibilityReportText.Result result, CompatibilityReportText.FailurePhase phase) {
        String subject = CompatibilityReportText.subject(title, name);
        String appVersion;
        try { appVersion = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName; }
        catch (PackageManager.NameNotFoundException unavailable) { appVersion = null; }
        String summary = CompatibilityReportText.summary(title, name, version, appVersion, Build.MODEL,
                Build.VERSION.RELEASE, result, phase);
        EditText notes = new EditText(activity);
        notes.setHint("Gameplay, controls, audio, saves or DLC tested");
        notes.setMinLines(2);
        new AlertDialog.Builder(activity).setTitle("Share compatibility report").setMessage(summary).setView(notes)
                .setNegativeButton("Cancel", null)
                .setNeutralButton("GitHub", (dialog, which) -> draft(activity, subject, report(summary, notes)))
                .setPositiveButton("Share", (dialog, which) -> {
                    Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_SUBJECT, subject).putExtra(Intent.EXTRA_TEXT, report(summary, notes));
                    activity.startActivity(Intent.createChooser(share, "Share compatibility report"));
                }).show();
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
