package dev.vitanative.library;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.widget.EditText;
import android.widget.Toast;

/** Builds a user-reviewed compatibility draft from title metadata and optional notes. */
final class CompatibilityReport {
    private CompatibilityReport() {}

    static void open(Activity activity, String title, String name, String version) {
        String[] outcomes = {"Playable", "Gameplay has issues", "Boots only", "Won’t build or launch"};
        new AlertDialog.Builder(activity).setTitle("Report compatibility")
                .setItems(outcomes, (dialog, which) -> preview(activity, title, name, version, outcomes[which]))
                .setNegativeButton("Cancel", null).show();
    }

    private static void preview(Activity activity, String title, String name, String version, String outcome) {
        String subject = "Vita Native compatibility · " + title + " · " + name;
        String summary = "Game: " + name + "\nTitle ID: " + title
                + "\nVersion: " + (version.trim().isEmpty() ? "Unknown" : version)
                + "\nDevice: " + Build.MODEL + "\nAndroid: " + Build.VERSION.RELEASE
                + "\nResult: " + outcome;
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
