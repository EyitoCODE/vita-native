package dev.vitanative.library;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.ArrayAdapter;
import org.json.JSONArray;
import org.json.JSONObject;
import javax.net.ssl.HttpsURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.regex.Pattern;

/** On-demand public issue index. Never send the library, device or search term. */
final class CommunityReports {
    private static final String REPO = "EyitoCODE/vita-native";
    private static final Pattern TITLE = Pattern.compile("\\bPCS[A-I][0-9]{5}\\b");
    private static final int LIMIT = 2 * 1024 * 1024;
    private final Activity activity;
    private final ArrayList<String> labels = new ArrayList<>();
    private final ArrayList<Integer> ids = new ArrayList<>();
    private final ArrayAdapter<String> adapter;
    private final TextView status;
    private final EditText search;
    private JSONArray entries;
    private long updated;
    private String refreshMessage = "";

    CommunityReports(Activity activity, String title) {
        this.activity = activity;
        var cache = activity.getSharedPreferences("community-v1", 0);
        try { entries = new JSONArray(cache.getString("reports", "[]")); }
        catch (org.json.JSONException malformed) { entries = new JSONArray(); }
        updated = cache.getLong("time", 0);
        var panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        int margin = (int)(16 * activity.getResources().getDisplayMetrics().density);
        panel.setPadding(margin, 0, margin, 0);
        search = new EditText(activity);
        search.setSingleLine();
        search.setHint("Title, ID, device or result");
        search.setText(title);
        panel.addView(search);
        status = new TextView(activity);
        panel.addView(status);
        var list = new ListView(activity);
        adapter = new ArrayAdapter<>(activity, android.R.layout.simple_list_item_1, labels);
        list.setAdapter(adapter);
        panel.addView(list, new LinearLayout.LayoutParams(-1, -1));
        list.setOnItemClickListener((parent, row, position, id) -> {
            Uri link = Uri.parse("https://github.com/" + REPO + "/issues/" + ids.get(position));
            try { activity.startActivity(new Intent(Intent.ACTION_VIEW, link)); }
            catch (android.content.ActivityNotFoundException unavailable) { status.setText("No browser available."); }
        });
        search.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(android.text.Editable s) { filter(); }
        });
        filter();
        var dialog = new AlertDialog.Builder(activity).setTitle("Community compatibility")
                .setView(panel).setPositiveButton("Close", null).setNeutralButton("Refresh GitHub", null).show();
        dialog.getWindow().setLayout(-1, (int)(activity.getResources().getDisplayMetrics().heightPixels * .85));
        var refresh = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        refresh.setOnClickListener(v -> {
            refresh.setEnabled(false);
            refreshMessage = "Reading public compatibility reports.";
            filter();
            new Thread(() -> {
                try {
                    var reports = download();
                    long time = System.currentTimeMillis();
                    cache.edit().putString("reports", reports.toString()).putLong("time", time).apply();
                    activity.runOnUiThread(() -> {
                        if (!dialog.isShowing()) return;
                        entries = reports;
                        updated = time;
                        refreshMessage = "";
                        filter();
                        refresh.setEnabled(true);
                    });
                } catch (Exception error) {
                    activity.runOnUiThread(() -> {
                        if (!dialog.isShowing()) return;
                        refreshMessage = "Refresh failed. Try again later.";
                        filter();
                        refresh.setEnabled(true);
                    });
                }
            }, "compatibility-index").start();
        });
    }

    private static String badgeSource;
    private static java.util.Map<String, String> badgeCache;

    static synchronized java.util.Map<String, String> badges(Activity activity) {
        String source = activity.getSharedPreferences("community-v1", 0).getString("reports", "[]");
        if (source.equals(badgeSource)) return badgeCache;
        var map = new java.util.HashMap<String, String>();
        try {
            var reports = new JSONArray(source);
            for (int i = 0; i < reports.length(); i++) {
                String label = reports.getJSONObject(i).optString("label");
                var match = TITLE.matcher(label.split("\n", 2)[0]);
                if (!match.find()) continue;
                for (String line : label.split("\n")) {
                    String result = switch (line.trim()) {
                        case "Result: Playable" -> "Playable";
                        case "Result: Gameplay has issues" -> "In-game";
                        case "Result: Boots only" -> "Boots";
                        case "Result: Won’t build or launch", "Result: Won't build or launch" -> "Broken";
                        default -> "";
                    };
                    if (!result.isEmpty()) map.merge(match.group(), result, (a, b) -> a.equals(b) ? a : "Mixed");
                }
            }
        } catch (org.json.JSONException ignored) { /* Older cache. */ }
        badgeSource = source;
        badgeCache = java.util.Collections.unmodifiableMap(map);
        return badgeCache;
    }

    private void filter() {
        String query = search.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
        labels.clear();
        ids.clear();
        int saved = 0;
        for (int i = 0; i < entries.length(); i++) {
            JSONObject entry = entries.optJSONObject(i);
            if (entry == null) continue;
            String text = entry.optString("label");
            int number = entry.optInt("number");
            if (number <= 0 || text.isBlank()) continue;
            saved++;
            if (!text.toLowerCase(java.util.Locale.ROOT).contains(query)) continue;
            String date = CommunityReportDates.issueOpened(entry.optString("created_at"));
            labels.add(text + "\n" + (date.isEmpty() ? "Issue opened: date unavailable" : "Issue opened (UTC): " + date));
            ids.add(number);
        }
        adapter.notifyDataSetChanged();
        String caption = CommunityReportDates.counts(labels.size(), saved);
        if (updated > 0) {
            caption += "\nLast fetched: " + java.text.DateFormat.getDateTimeInstance(
                    java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(new java.util.Date(updated));
        } else {
            caption += "\nNo recorded fetch date. Refresh to download public reports.";
        }
        caption += "\nUnverified reports. Issue dates are not playtest dates. Searches stay on this device.";
        status.setText(refreshMessage.isEmpty() ? caption : refreshMessage + "\n" + caption);
    }

    private static JSONArray download() throws Exception {
        JSONArray result = new JSONArray();
        for (int page = 1; page <= 5; page++) {
            var conn = (HttpsURLConnection)new URL("https://api.github.com/repos/" + REPO
                    + "/issues?state=all&sort=updated&per_page=50&page=" + page).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(12000);
            conn.setRequestProperty("User-Agent", "Vita-Native-Android");
            try (var in = conn.getInputStream()) {
                byte[] bytes = StreamReads.read(in, LIMIT + 1);
                if (bytes.length > LIMIT) throw new java.io.IOException("Response too large");
                var issues = new JSONArray(new String(bytes, StandardCharsets.UTF_8));
                for (int i = 0; i < issues.length(); i++) {
                    JSONObject issue = issues.getJSONObject(i);
                    String title = issue.optString("title");
                    if (issue.has("pull_request") || !TITLE.matcher(title).find()) continue;
                    var label = new StringBuilder(title);
                    for (String line : issue.optString("body").split("\n")) {
                        if (line.matches("^(Version|App version|Device|Android|Result|Region|Failure phase):.*"))
                            label.append('\n').append(line.substring(0, Math.min(100, line.length())).trim());
                    }
                    String opened = issue.optString("created_at", "");
                    var report = new JSONObject().put("label", label.toString()).put("number", issue.getInt("number"));
                    if (!CommunityReportDates.issueOpened(opened).isEmpty()) report.put("created_at", opened);
                    result.put(report);
                }
                if (issues.length() < 50) break;
            } finally { conn.disconnect(); }
        }
        return result;
    }
}
