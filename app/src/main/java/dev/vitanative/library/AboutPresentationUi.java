package dev.vitanative.library;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

/** About-only presentation: the existing updater owns all state, bytes and consent. */
final class AboutPresentationUi {
    private AboutPresentationUi() {}
    private static LinearLayout body(Activity owner) {
        return DiagnosticPresentationUi.body(owner);
    }
    private static LinearLayout card(LinearLayout parent, String title) {
        return DiagnosticPresentationUi.card(parent, title);
    }
    static ScrollView notice(Activity owner, String title, String message) {
        return DiagnosticPresentationUi.notice(owner, title, message);
    }
    static ScrollView release(Activity owner, String versions, String heading, String notes) {
        var body=body(owner);
        var version=card(body,"Installed and available");
        DiagnosticPresentationUi.label(version,versions,17,BrandColors.TEXT,false,false);
        var changes=card(body,heading);
        DiagnosticPresentationUi.label(changes,notes,15,BrandColors.TEXT,false,false);
        return DiagnosticPresentationUi.scroll(body);
    }
    static ScrollView document(Activity owner, int part, String text) {
        var body=body(owner);
        var document=card(body,"Part "+part);
        DiagnosticPresentationUi.label(document,text,15,BrandColors.TEXT,false,true);
        return DiagnosticPresentationUi.scroll(body);
    }
    static final class DownloadProgress {
        final ScrollView view;
        private final TextView status;
        private final ProgressBar bar;
        DownloadProgress(Activity owner, String initial) {
            var body=body(owner);
            var card=card(body,"Download and verification");
            status=DiagnosticPresentationUi.label(card,initial,16,BrandColors.TEXT,false,false);
            status.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
            bar=new ProgressBar(owner,null,android.R.attr.progressBarStyleHorizontal);
            bar.setMax(100);
            bar.setIndeterminateTintList(ColorStateList.valueOf(DiagnosticPresentationUi.color(owner,BrandColors.HIGHLIGHT)));
            bar.setProgressTintList(ColorStateList.valueOf(DiagnosticPresentationUi.color(owner,BrandColors.HIGHLIGHT)));
            bar.setIndeterminate(true);
            var slot=new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    DiagnosticPresentationUi.dp(owner,16));
            slot.topMargin=DiagnosticPresentationUi.dp(owner,8);
            card.addView(bar,slot);
            DiagnosticPresentationUi.label(card,"Android will ask before installation.",14,BrandColors.SUBTLE,false,false);
            view=DiagnosticPresentationUi.scroll(body);
        }
        void update(int percent, String text) {
            // The owner supplies real byte-count progress. 100% means checking, not verified.
            status.setText(text);
            bar.setIndeterminate(percent>=100);
            if(percent<100)bar.setProgress(Math.max(0,Math.min(100,percent)));
        }
    }
}
