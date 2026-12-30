package dev.vitanative.library;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.TypefaceSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import static dev.vitanative.library.BrandColors.*;

/** Library, setup and add-source surfaces. All navigation and capabilities come from the activity. */
final class CatalogUi {
    private CatalogUi() {}
    private static int dp(LibraryActivity a, int value) {
        return Math.round(value * a.getResources().getDisplayMetrics().density);
    }

    static Drawable backdrop(LibraryActivity a) {
        int color = a.launcherColor(BACKGROUND);
        return a.launcherAccessibility().opaqueSurfaces() || color == Color.BLACK
                ? new android.graphics.drawable.ColorDrawable(color) : ReviewIcons.backdrop(color);
    }

    static GradientDrawable shape(LibraryActivity a, int color, int radius) {
        var shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(a, radius));
        return shape;
    }

    private static Drawable outline(LibraryActivity a, int radius) {
        var ring = shape(a, Color.TRANSPARENT, radius);
        ring.setStroke(dp(a, a.launcherAccessibility().focusDp(3)), a.launcherColor(HIGHLIGHT));
        return ring;
    }

    static StateListDrawable states(LibraryActivity a, int fill, int radius, boolean inset) {
        var states = new StateListDrawable();
        int gap = inset ? dp(a, 5) : 0;
        Drawable ordinary = new InsetDrawable(shape(a, fill, radius), gap);
        Drawable emphasized = new InsetDrawable(shape(a,
                fill == a.launcherPanelColor(SURFACE) ? a.launcherColor(ACTIVE) : fill, radius), gap);
        Drawable focused = new LayerDrawable(new Drawable[]{emphasized, outline(a, radius + (inset ? 5 : 0))});
        states.addState(new int[]{-android.R.attr.state_enabled}, shape(a, a.launcherPanelColor(PANEL), radius));
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        states.addState(new int[]{android.R.attr.state_pressed}, focused);
        states.addState(new int[]{android.R.attr.state_activated}, focused);
        states.addState(new int[0], ordinary);
        return states;
    }

    static Drawable tileRing(LibraryActivity a, boolean recent, boolean row) {
        int fill = row ? a.launcherPanelColor(SURFACE) : Color.TRANSPARENT;
        var states = new StateListDrawable();
        var ring = new LayerDrawable(new Drawable[]{
                new InsetDrawable(shape(a, fill, 17), dp(a, 5)), outline(a, 22)});
        for (int state : new int[]{android.R.attr.state_pressed, android.R.attr.state_focused, android.R.attr.state_selected})
            states.addState(new int[]{state}, ring);
        var idle = shape(a, fill, 17);
        if (recent) {
            if (a.launcherAccessibility().colourblind())
                idle.setStroke(dp(a, 2), a.launcherColor(HIGHLIGHT), dp(a, 5), dp(a, 3));
            else idle.setStroke(dp(a, 2), a.launcherColor(HIGHLIGHT));
        }
        states.addState(new int[0], new InsetDrawable(idle, dp(a, 5)));
        return states;
    }

    static TextView text(LibraryActivity a, String value, int size, int color, int weight) {
        var label = new TextView(a);
        label.setText(value);
        label.setTypeface(Typeface.create(Typeface.DEFAULT, weight, false));
        label.setTextSize(a.launcherAccessibility().textSp(size));
        label.setTextColor(a.launcherColor(color));
        label.setIncludeFontPadding(false);
        label.setLetterSpacing(size >= 22 ? -.028f : -.005f);
        label.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        return label;
    }

    static LinearLayout brand(LibraryActivity a) {
        var line = new LinearLayout(a);
        line.setGravity(Gravity.CENTER_VERTICAL);
        var mark = new ImageView(a);
        boolean narrow = a.getResources().getConfiguration().screenWidthDp < 650;
        int edge = narrow ? 32 : 36;
        mark.setImageDrawable(ReviewIcons.icon(a, "brand", a.launcherColor(HIGHLIGHT), edge));
        mark.setScaleType(ImageView.ScaleType.FIT_CENTER);
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        line.addView(mark, new LinearLayout.LayoutParams(dp(a, edge), dp(a, edge)));
        var name = text(a, "Vita Native", narrow ? 20 : 22, TEXT, 750);
        name.setAccessibilityHeading(true);
        name.setLetterSpacing(-.035f);
        var slot = new LinearLayout.LayoutParams(0, -2, 1);
        slot.setMarginStart(dp(a, narrow ? 5 : 11));
        line.addView(name, slot);
        return line;
    }

    private static ImageButton headerButton(LibraryActivity a, String icon, String description, Runnable click) {
        var view = new ImageButton(a);
        view.setImageDrawable(ReviewIcons.icon(a, icon, a.launcherColor(TEXT), 23));
        view.setContentDescription(description);
        view.setBackground(states(a, Color.TRANSPARENT, 12, false));
        view.setPadding(0, 0, 0, 0);
        view.setOnClickListener(v -> click.run());
        return view;
    }

    static void header(LibraryActivity a, LinearLayout parent, String title, Runnable back, Runnable search) {
        var row = new LinearLayout(a);
        var cfg = a.getResources().getConfiguration();
        boolean compact = cfg.screenHeightDp < 450;
        int margin = cfg.screenWidthDp < 650 || compact ? 5 : 15;
        row.setPadding(dp(a, margin), dp(a, compact ? 6 : 14), dp(a, margin), dp(a, compact ? 6 : 14));
        row.setMinimumHeight(dp(a, compact ? 58 : 85));
        row.setGravity(Gravity.CENTER_VERTICAL);
        var backButton = headerButton(a, "back", a.getString(R.string.back), back);
        backButton.setTag("back");
        row.addView(backButton, dp(a, 48), dp(a, 48));
        var headings = new LinearLayout(a);
        headings.setOrientation(LinearLayout.VERTICAL);
        headings.setPadding(dp(a, 2), 0, dp(a, 2), 0);
        var scope = text(a, a.getString(R.string.library), 14, HIGHLIGHT, 600);
        scope.setPadding(0, 0, 0, dp(a, 4));
        headings.addView(scope);
        var name = text(a, title, compact ? 22 : 29, TEXT, 750);
        name.setAccessibilityHeading(true);
        headings.addView(name);
        row.addView(headings, new LinearLayout.LayoutParams(0, -2, 1));
        if (search != null && !compact) {
            var find = headerButton(a, "search", a.getString(R.string.library_toolbar_search), search);
            find.setTag("library.search");
            row.addView(find, dp(a, 48), dp(a, 48));
        }
        parent.addView(row, -1, -2);
    }

    private static Drawable icon(LibraryActivity a, String name, int color, int size) {
        var image = ReviewIcons.icon(a, name, color, size);
        image.setBounds(0, 0, dp(a, size), dp(a, size));
        return image;
    }

    static Button choice(LibraryActivity a, String title, String detail, String symbol,
                         boolean card, Runnable click) {
        var button = new Button(a);
        boolean narrow = a.getResources().getConfiguration().screenWidthDp < 650;
        button.setStateListAnimator(null);
        button.setBackgroundTintList(null);
        button.setBackground(states(a, a.launcherPanelColor(SURFACE), 11, card));
        button.setTextColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}},
                new int[]{a.launcherColor(SUBTLE), a.launcherColor(TEXT)}));
        button.setAllCaps(false);
        button.setSingleLine(false);
        button.setLetterSpacing(-.005f);
        button.setTextSize(a.launcherAccessibility().textSp(17));
        button.setTypeface(Typeface.create(Typeface.DEFAULT, 600, false));
        button.setIncludeFontPadding(false);
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        button.setLineSpacing(0, 1.1f);
        button.setMinHeight(dp(a, card ? 105 : a.getResources().getConfiguration().screenWidthDp > 1050 ? 59 : 53));
        int x = dp(a, (narrow ? 12 : 16) + (card ? 5 : 0)), y = dp(a, card ? 17 : 10);
        button.setPaddingRelative(x, y, x, y);
        int leading = a.launcherColor(BACKGROUND) == 0xff080f1e ? 0xffafc2f6 : a.launcherColor(SUBTLE);
        button.setCompoundDrawablesRelative(icon(a, symbol, leading, narrow ? 20 : 23), null,
                detail.isEmpty() && click != null ? icon(a, "right", a.launcherColor(SUBTLE), 16) : null, null);
        button.setCompoundDrawablePadding(dp(a, narrow ? 10 : 13));
        if (detail.isEmpty()) button.setText(title);
        else {
            var label = new SpannableString(title + "\n" + detail);
            int pos = title.length() + 1;
            label.setSpan(new RelativeSizeSpan(15f/17), pos, label.length(), 0);
            label.setSpan(new TypefaceSpan(Typeface.DEFAULT), pos, label.length(), 0);
            label.setSpan(new ForegroundColorSpan(a.launcherColor(SUBTLE)), pos, label.length(), 0);
            button.setText(label);
        }
        button.setTag("action." + title);
        if (click == null) {
            button.setClickable(false);
            button.setFocusable(false);
            button.setAccessibilityHeading(true);
        } else button.setOnClickListener(v -> click.run());
        return button;
    }

    static Button action(LibraryActivity a, LinearLayout parent, String label, String icon, Runnable handler) {
        var view = choice(a, label, "", icon, false, handler);
        var lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(a, 6);
        parent.addView(view, lp);
        return view;
    }

    static View feature(LibraryActivity a, Drawable art, String lead, String name, String status, boolean side) {
        var cfg = a.getResources().getConfiguration();
        boolean compact = cfg.screenHeightDp < 450;
        var frame = new android.widget.FrameLayout(a);
        frame.setFocusable(true);
        frame.setScreenReaderFocusable(true);
        frame.setMinimumHeight(dp(a, side ? compact ? 183 : cfg.screenWidthDp > 1050 ? 340 : 263 : 188));
        frame.setBackground(shape(a, 0xff16243b, 20));
        frame.setClipToOutline(true);
        frame.setForeground(states(a, Color.TRANSPARENT, 20, false));
        // Use a cropped copy of the existing drawable. The underlying cover remains unchanged.
        var image = new ImageView(a);
        image.setImageDrawable(art);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        frame.addView(image, -1, -1);
        var copy = new LinearLayout(a);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.setGravity(Gravity.BOTTOM);
        copy.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        int pad = dp(a, compact ? 15 : 24);
        copy.setPadding(pad, dp(a, 24), pad, dp(a, compact ? 15 : side ? 22 : 16));
        copy.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                a.launcherAccessibility().opaqueSurfaces() ? new int[]{0xff060e25, 0xff0a1733}
                        : new int[]{0xff060e25, 0xd80a1733, 0x7c0a1733, 0x000a1733}));
        var resume = text(a, lead, 15, TEXT, 650);
        resume.setTextColor(Color.WHITE);
        resume.setCompoundDrawablesRelative(icon(a, "play", Color.WHITE, 18), null, null, null);
        resume.setCompoundDrawablePadding(dp(a, 7));
        resume.setShadowLayer(3, 0, 1, Color.BLACK);
        copy.addView(resume, -1, -2);
        var game = text(a, name, compact ? 25 : side ? 34 : 27, TEXT, 750);
        game.setTextColor(Color.WHITE);
        game.setShadowLayer(3, 0, 1, Color.BLACK);
        game.setPadding(0, dp(a, 8), 0, dp(a, 5));
        if (!a.largeLauncherText()) {
            game.setMaxLines(2);
            game.setEllipsize(android.text.TextUtils.TruncateAt.END);
        }
        copy.addView(game, -1, -2);
        var state = text(a, "●  " + status, 16, HIGHLIGHT, 650);
        if (Color.luminance(state.getCurrentTextColor()) < .4f) state.setTextColor(Color.WHITE);
        state.setShadowLayer(3, 0, 1, Color.BLACK);
        copy.addView(state, -1, -2);
        frame.addView(copy, -1, -1);
        return frame;
    }

    static void prompts(LibraryActivity a, TextView target, String back, String confirm, String action) {
        String prefix = back + "  " + a.getString(R.string.back) + "      ";
        String line = prefix + confirm + "  " + action;
        if (line.contentEquals(target.getText())) return;
        var styled = new SpannableString(line);
        int color = a.launcherColor(TEXT);
        styled.setSpan(new Keycap(color), 0, back.length(), 0);
        styled.setSpan(new Keycap(color), prefix.length(), prefix.length() + confirm.length(), 0);
        target.setTextColor(a.launcherColor(SUBTLE));
        target.setText(styled);
    }

    private static final class Keycap extends android.text.style.ReplacementSpan {
        private final int color;
        Keycap(int color) { this.color = color; }
        @Override public int getSize(android.graphics.Paint p, CharSequence text, int start, int end,
                                     android.graphics.Paint.FontMetricsInt fm) {
            int edge = Math.round(p.getTextSize() * 1.67f);
            if (fm != null) {
                fm.ascent = fm.top = -Math.round(edge * .72f);
                fm.descent = fm.bottom = edge + fm.ascent;
            }
            return Math.max(edge, Math.round(p.measureText(text, start, end) + p.getTextSize()));
        }
        @Override public void draw(android.graphics.Canvas canvas, CharSequence text, int start, int end,
                                  float x, int top, int y, int bottom, android.graphics.Paint source) {
            var p = new android.graphics.Paint(source);
            float width = getSize(p, text, start, end, null);
            float edge = p.getTextSize() * 1.67f, cy = y - edge * .22f;
            p.setColor(color);
            p.setAlpha(145);
            p.setStyle(android.graphics.Paint.Style.STROKE);
            p.setStrokeWidth(edge * .05f);
            canvas.drawRoundRect(x + 1, cy - edge / 2 + 1, x + width - 1, cy + edge / 2 - 1, edge / 2, edge / 2, p);
            p.setStyle(android.graphics.Paint.Style.FILL);
            p.setAlpha(255);
            p.setTypeface(Typeface.DEFAULT_BOLD);
            p.setTextSize(edge * .56f);
            p.setTextAlign(android.graphics.Paint.Align.CENTER);
            canvas.drawText(text, start, end, x + width / 2, cy - (p.ascent() + p.descent()) / 2, p);
        }
    }

    /** One full-width introduction, then two equal cards per row where text can fit. */
    static final class Choices {
        private final LibraryActivity host;
        private final LinearLayout body;
        private final boolean paired;
        private LinearLayout last;
        private Button first;
        Choices(LibraryActivity a, LinearLayout parent) {
            host = a;
            var cfg = a.getResources().getConfiguration();
            paired = cfg.screenWidthDp >= 590 && cfg.screenWidthDp > cfg.screenHeightDp && !a.largeLauncherText();
            body = new LinearLayout(a);
            body.setOrientation(LinearLayout.VERTICAL);
            parent.addView(body, -1, -2);
        }

        void add(String title, String detail, String name, boolean full, Runnable click) {
            var view = choice(host, title, detail, name, true, click);
            if (last == null || !paired || full || last.getChildCount() == 2) {
                last = new LinearLayout(host);
                last.setBaselineAligned(false);
                var row = new LinearLayout.LayoutParams(-1, -2);
                row.bottomMargin = dp(host, 3);
                body.addView(last, row);
            }
            var slot = new LinearLayout.LayoutParams(0, -1, 1);
            if (last.getChildCount() > 0) slot.setMarginStart(dp(host, 3));
            last.addView(view, slot);
            if (paired && !full && last.getChildCount() == 1) {
                last.setWeightSum(2);
                ((LinearLayout.LayoutParams)view.getLayoutParams()).setMarginEnd(dp(host, 2));
            } else if (last.getChildCount() == 2) {
                ((LinearLayout.LayoutParams)last.getChildAt(0).getLayoutParams()).setMarginEnd(0);
            }
            if (full) last = null;
            if (click != null && first == null) {
                first = view;
                first.setActivated(true);
                first.setFocusedByDefault(true);
            }
            if (click != null) view.setOnFocusChangeListener((v, focused) -> {
                if (focused) first.setActivated(false);
            });
        }
    }
}
