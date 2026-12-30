package dev.vitanative.library;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ListAdapter;
import android.widget.ScrollView;
import android.widget.TextView;

/** Settings-only review presentation; no operation, persistence, or picker authority. */
final class SettingsReviewUi {
    private SettingsReviewUi() {}
    static final int RAIL_GAP_DP = 14;
    /** Content width, not raw device width. Retain at least 360dp for the settings body. */
    static int railWidth(int contentDp, boolean largeText) {
        if (largeText || contentDp < 540) return 0;
        int width = Math.min(192, Math.max(148, contentDp / 4));
        return contentDp - width - RAIL_GAP_DP >= 360 ? width : 0;
    }
    private static int dp(Activity a, int value) {
        return Math.round(a.getResources().getDisplayMetrics().density * value);
    }
    static ListAdapter rows(Activity a, String[] labels) {
        return new ArrayAdapter<String>(a, android.R.layout.simple_list_item_1, labels) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                TextView text = (TextView) super.getView(position, convertView, parent);
                text.setSingleLine(false);
                text.setMaxLines(Integer.MAX_VALUE);
                text.setEllipsize(null);
                text.setMinHeight(dp(a, LauncherVisualStyle.TOUCH_MIN_DP));
                int inset = LauncherVisualStyle.rowInset(a.getResources().getConfiguration().screenWidthDp,
                        a instanceof LibraryActivity l ? l.launcherAccessibility().effectiveFontScale(a.getResources().getConfiguration().fontScale)
                                : a.getResources().getConfiguration().fontScale);
                text.setPadding(dp(a, inset), dp(a, 10), dp(a, inset), dp(a, 10));
                if (a instanceof LibraryActivity l) {
                    text.setTextColor(l.launcherColor(BrandColors.TEXT));
                    text.setTextSize(l.launcherAccessibility().textSp(LauncherVisualStyle.CONTROL_SP));
                }
                return text;
            }
        };
    }
    static ScrollView message(Activity a, String heading, String value) {
        var body = AddGameReviewUi.body(a);
        AddGameReviewUi.heading(a, body, heading);
        AddGameReviewUi.note(a, body, value);
        return AddGameReviewUi.scroll(a, body);
    }
}
