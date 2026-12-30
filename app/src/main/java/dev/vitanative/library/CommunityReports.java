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
        search = DiagnosticPresentationUi.field(activity);
        search.setSingleLine();
        search.setHint("Title, ID, device or result");
        search.setText(title);
        search.setContentDescription("Title, ID, device or result");
        panel.addView(search,new LinearLayout.LayoutParams(-1,-2));
        status=DiagnosticPresentationUi.label(panel,"",15,BrandColors.TEXT,false,false);
        status.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        DiagnosticPresentationUi.label(panel,"Unverified reports. Issue dates are not playtest dates. Searches stay on this device.",14,BrandColors.SUBTLE,false,false);
        var list = new ListView(activity);
        adapter=new ArrayAdapter<String>(activity,android.R.layout.simple_list_item_1,labels){
            @Override public android.view.View getView(int position,android.view.View recycled,android.view.ViewGroup parent){
                var row=super.getView(position,recycled,parent);
                if(row instanceof TextView text) DiagnosticPresentationUi.listText(activity,text);
                return row;
            }
        };
        list.setAdapter(adapter);
        panel.addView(list,new LinearLayout.LayoutParams(-1,0,1f));
        list.setOnItemClickListener((parent, row, position, id) -> {
            if (OnlineRequests.disconnected(activity)) {
                refreshMessage = activity.getString(R.string.online_connection_required);
                filter();
                return;
            }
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
        var dialog = new ReviewSheet.Builder(activity).setTitle("Community compatibility")
                .setView(panel).setPositiveButton("Close", null).setNeutralButton("Refresh GitHub", null).show();
        dialog.getWindow().setLayout(-1, (int)(activity.getResources().getDisplayMetrics().heightPixels * .85));
        var refresh = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        refresh.setOnClickListener(v -> {
            if (OnlineRequests.disconnected(activity)) {
                refreshMessage = activity.getString(R.string.online_connection_required);
                filter();
                return;
            }
            refresh.setEnabled(false);
            refreshMessage = "Reading public compatibility reports.";
            filter();
            new Thread(() -> {
                try {
                    var before = badges(activity);
                    var reports = download();
                    long time = System.currentTimeMillis();
                    cache.edit().putString("reports", reports.toString()).putLong("time", time).apply();
                    var after = badges(activity);
                    activity.runOnUiThread(() -> {
                        if (!dialog.isShowing()) return;
                        entries = reports;
                        updated = time;
                        refreshMessage = "";
                        if (activity instanceof LibraryActivity library) library.showCompatibilityChanges(before, after);
                        filter();
                        refresh.setEnabled(true);
                    });
                } catch (Exception error) {
                    activity.runOnUiThread(() -> {
                        if (!dialog.isShowing()) return;
                        refreshMessage = OnlineRequests.disconnected(activity)
                                ? activity.getString(R.string.online_connection_required)
                                : "Refresh failed. Try again later.";
                        filter();
                        refresh.setEnabled(true);
                    });
                }
            }, "compatibility-index").start();
        });
    }

    private static String badgeSource;
    private static java.util.Map<String, CommunityRating> badgeCache = java.util.Map.of();

    /** Read the locally saved public index only. Rendering a cover never refreshes the network. */
    static synchronized java.util.Map<String, CommunityRating> badges(Activity activity) {
        String source;
        try { source = activity.getSharedPreferences("community-v1", 0).getString("reports", "[]"); }
        catch (ClassCastException invalid) { source = "[]"; }
        if (source == null) source = "[]";
        if (source.equals(badgeSource)) return badgeCache;
        var map = new java.util.HashMap<String, CommunityRating>();
        try {
            var reports = new JSONArray(source);
            for (int i = 0; i < reports.length(); i++) {
                var report = reports.optJSONObject(i);
                if (report == null || report.optInt("number") <= 0) continue;
                var outcome = CommunityRating.parse(report.optString("label"));
                if (outcome != null) map.merge(outcome.title(), outcome.rating(), CommunityRating::merge);
            }
        } catch (org.json.JSONException ignored) { /* Older or unreadable cache. */ }
        badgeSource = source;
        badgeCache = java.util.Map.copyOf(map);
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
