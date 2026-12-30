package dev.vitanative.library;

import android.app.Activity;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Android-hosted review presentation only; never selects a source or mutates a build. */
final class AddGameReviewUi {
    private AddGameReviewUi() {}
    private static int dp(Activity a, int value) {
        return Math.round(a.getResources().getDisplayMetrics().density * value);
    }
    static String stepMessage(int step, String detail) {
        if (step < 1 || step > 3) throw new IllegalArgumentException("Unknown package step");
        String[] labels = {"Package", "License", "Review"};
        return "Step " + step + " of 3 · " + labels[step - 1] + "\n"
                + "Package → License → Review\n\n" + detail;
    }
    static LinearLayout body(Activity a) {
        var content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        int inset = dp(a, LauncherVisualStyle.rowInset(
                a.getResources().getConfiguration().screenWidthDp,
                a instanceof LibraryActivity library
                        ? library.launcherAccessibility().effectiveFontScale(a.getResources().getConfiguration().fontScale)
                        : a.getResources().getConfiguration().fontScale));
        content.setPadding(inset, dp(a, 12), inset, dp(a, 8));
        return content;
    }
    static ScrollView scroll(Activity a, LinearLayout content) {
        var scroll = new ScrollView(a);
        scroll.setFillViewport(false);
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        return scroll;
    }
    static void heading(Activity a, LinearLayout content, String title) {
        var text = new TextView(a);
        text.setText(title);
        text.setTextSize(a instanceof LibraryActivity library ? library.launcherAccessibility().textSp(16) : 16);
        if (a instanceof LibraryActivity library) text.setTextColor(library.launcherColor(BrandColors.TEXT));
        text.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        text.setAccessibilityHeading(true);
        text.setPadding(0, dp(a, 10), 0, dp(a, 4));
        content.addView(text, new LinearLayout.LayoutParams(-1, -2));
    }
    static void note(Activity a, LinearLayout content, String message) {
        var text = new TextView(a);
        text.setText(message);
        text.setTextSize(a instanceof LibraryActivity library ? library.launcherAccessibility().textSp(14) : 14);
        if (a instanceof LibraryActivity library) text.setTextColor(library.launcherColor(BrandColors.SUBTLE));
        text.setPadding(0, 0, 0, dp(a, 10));
        content.addView(text, new LinearLayout.LayoutParams(-1, -2));
    }
    static void control(Activity a, TextView view) {
        view.setMinHeight(dp(a, LauncherVisualStyle.TOUCH_MIN_DP));
        if (a instanceof LibraryActivity library && view instanceof android.widget.CompoundButton button) {
            button.setTextSize(library.launcherAccessibility().textSp(LauncherVisualStyle.CONTROL_SP));
            button.setTextColor(new android.content.res.ColorStateList(
                    new int[][]{{-android.R.attr.state_enabled}, {}},
                    new int[]{library.launcherColor(BrandColors.SUBTLE), library.launcherColor(BrandColors.TEXT)}));
            button.setButtonTintList(new android.content.res.ColorStateList(
                    new int[][]{{-android.R.attr.state_enabled}, {android.R.attr.state_checked}, {}},
                    new int[]{library.launcherColor(BrandColors.SUBTLE), library.launcherColor(BrandColors.HIGHLIGHT),
                            library.launcherColor(BrandColors.CONTROL_OUTLINE)}));
        }
    }
    static void sourceChoices(Activity a, String title, String[] labels, String[] details,
                              java.util.function.IntConsumer select, Runnable cancel) {
        if (labels.length != details.length || labels.length == 0) throw new IllegalArgumentException("Source choices");
        var content = body(a);
        heading(a, content, "Source type");
        var dialog = new ReviewSheet.Builder(a).setTitle(title)
                .setView(scroll(a, content))
                .setNegativeButton(android.R.string.cancel, (d, w) -> cancel.run())
                .setOnCancelListener(d -> cancel.run()).create();
        for (int i = 0; i < labels.length; i++) {
            int index = i;
            choice(a, content, labels[i], details[i], () -> {
                if (!dialog.isShowing()) return;
                dialog.dismiss();
                select.accept(index);
            });
        }
        dialog.show();
    }
    static void choice(Activity a, LinearLayout content, String title, String detail, Runnable action) {
        var button = a instanceof LibraryActivity library
                ? library.reviewChoiceButton(title, detail) : new Button(a);
        if (!(a instanceof LibraryActivity)) {
            button.setAllCaps(false);
            button.setSingleLine(false);
            button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            button.setText(title + "\n" + detail);
            button.setTextSize(LauncherVisualStyle.CONTROL_SP);
            button.setPadding(dp(a, 16), dp(a, 12), dp(a, 16), dp(a, 12));
            control(a, button);
        }
        button.setOnClickListener(v -> action.run());
        var params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(a, 6);
        content.addView(button, params);
    }
}
