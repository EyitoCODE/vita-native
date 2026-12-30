package dev.vitanative.library;

import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.util.Locale;

/** Layout for both settings scopes. Only the owning screen selects actions and reads preferences. */
final class SettingsSurface {
    private final LibraryActivity a;
    private final boolean narrow, shortWindow;
    private final int bright, muted, ink, surface;
    private final Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final java.util.LinkedHashSet<String> notes = new java.util.LinkedHashSet<>();

    SettingsSurface(LibraryActivity activity) {
        a = activity;
        var config = a.getResources().getConfiguration();
        narrow = config.screenWidthDp < 650 || a.launcherAccessibility().effectiveFontScale(config.fontScale) >= 1.30f;
        shortWindow = config.screenHeightDp < 450;
        bright = a.launcherColor(BrandColors.HIGHLIGHT);
        muted = a.launcherColor(BrandColors.SUBTLE);
        ink = a.launcherColor(BrandColors.TEXT);
        surface = a.launcherPanelColor(BrandColors.SURFACE);
    }

    int dp(int n) { return Math.round(n * a.getResources().getDisplayMetrics().density); }
    private float sp(int n) { return a.launcherAccessibility().textSp(n); }
    int inset() { return dp(narrow ? 12 : 26); }
    boolean stacked() { return narrow; }
    private boolean standard() { return a.launcherColor(BrandColors.BACKGROUND) == 0xff080f1e; }

    Drawable backdrop() {
        int base = a.launcherColor(BrandColors.BACKGROUND);
        if (!standard() || a.launcherAccessibility().opaqueSurfaces()) return new ColorDrawable(base);
        return new Drawable() {
            private final Paint paint = new Paint(Paint.DITHER_FLAG);
            private Shader top, bottom;
            @Override protected void onBoundsChange(Rect r) {
                if (r.isEmpty()) return;
                top = glow(.85f, -.27f, .745f, 1.114f, 0x88184451);
                bottom = glow(-.05f, 1.1f, .89f, .93f, 0x5734356c);
            }
            private Shader glow(float cx, float cy, float rx, float ry, int color) {
                Rect r = getBounds();
                Matrix m = new Matrix();
                m.setScale(r.width() * rx, r.height() * ry);
                m.postTranslate(r.left + r.width() * cx, r.top + r.height() * cy);
                Shader shader = new RadialGradient(0, 0, 1, color, color & 0x00ffffff, Shader.TileMode.CLAMP);
                shader.setLocalMatrix(m);
                return shader;
            }
            @Override public void draw(Canvas canvas) {
                canvas.drawColor(base);
                paint.setShader(bottom); canvas.drawRect(getBounds(), paint);
                paint.setShader(top); canvas.drawRect(getBounds(), paint);
            }
            @Override public void setAlpha(int value) { paint.setAlpha(value); }
            @Override public void setColorFilter(ColorFilter value) { paint.setColorFilter(value); }
            @Override public int getOpacity() { return PixelFormat.OPAQUE; }
        };
    }

    private Drawable face(int color, boolean focused, boolean edge) {
        return face(color, focused, edge, false);
    }

    private Drawable face(int color, boolean focused, boolean edge, boolean ring) {
        int border = dp(a.launcherAccessibility().focusDp(3));
        int accent = bright;
        boolean highContrast = a.launcherAccessibility().highContrast();
        return new Drawable() {
            private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override public void draw(Canvas c) {
                var rect = new RectF(getBounds());
                int radius = dp(11);
                p.setStyle(Paint.Style.FILL);
                p.setColor(color);
                c.drawRoundRect(rect, radius, radius, p);
                if (edge) {
                    p.setColor(accent);
                    c.drawRoundRect(rect, radius, radius, p);
                    rect.left += dp(4);
                    p.setColor(color);
                    c.drawRoundRect(rect, radius, radius, p);
                    rect.left -= dp(4);
                }
                if (!focused && !highContrast) return;
                int width = focused ? border : dp(1);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(width);
                p.setColor(focused ? accent : muted);
                if (focused && ring) {
                    rect.inset(-dp(2)-width/2f, -dp(2)-width/2f);
                    radius += dp(2)+width/2;
                } else rect.inset(width / 2f, width / 2f);
                c.drawRoundRect(rect, radius, radius, p);
            }
            @Override public void setAlpha(int alpha) { p.setAlpha(alpha); }
            @Override public void setColorFilter(ColorFilter filter) { p.setColorFilter(filter); }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };
    }

    Drawable states(int idle, boolean railEdge) {
        return states(idle,railEdge,false);
    }

    private Drawable states(int idle, boolean railEdge, boolean ring) {
        int active = standard() ? 0xff20334b : a.launcherColor(BrandColors.ACTIVE);
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{-android.R.attr.state_enabled}, face(a.launcherPanelColor(BrandColors.PANEL), false, false));
        s.addState(new int[]{android.R.attr.state_pressed}, face(active, true, false, ring));
        s.addState(new int[]{android.R.attr.state_focused}, face(active, true, false, ring));
        s.addState(new int[]{android.R.attr.state_activated}, face(active, true, false, ring));
        s.addState(new int[0], face(idle, false, railEdge));
        return s;
    }

    private void style(TextView text, int size, int color) {
        text.setIncludeFontPadding(false);
        text.setTypeface(medium);
        text.setTextSize(sp(size));
        text.setTextColor(color);
        text.setAllCaps(false);
        text.setLetterSpacing(-.006f);
        text.setSingleLine(false);
        text.setEllipsize(null);
        text.setMaxLines(Integer.MAX_VALUE);
        text.setBackgroundTintList(null);
        text.setStateListAnimator(null);
        text.setDefaultFocusHighlightEnabled(false);
    }

    private TextView copy(String text, int size, int color) {
        var t = new TextView(a);
        style(t, size, color);
        t.setText(text);
        return t;
    }

    private ImageButton iconButton(String name, String tag, String description, Runnable action) {
        var v = new ImageButton(a);
        v.setBackgroundTintList(null);
        v.setBackground(states(Color.TRANSPARENT, false));
        v.setStateListAnimator(null);
        v.setTag(tag);
        v.setImageDrawable(ReviewIcons.icon(a, name, ink, 23));
        v.setContentDescription(description);
        v.setTooltipText(description);
        v.setPadding(0, 0, 0, 0);
        v.setFocusable(true);
        v.setScreenReaderFocusable(true);
        v.setOnClickListener(view -> action.run());
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(48),dp(48)));
        return v;
    }

    void header(LinearLayout root, String scope, String title, boolean game, View.OnClickListener navigate, Runnable search) {
        var head = new LinearLayout(a);
        head.setGravity(Gravity.CENTER_VERTICAL);
        int side = dp(narrow ? 5 : shortWindow ? 6 : 16);
        int vertical = dp(shortWindow ? 7 : narrow ? 13 : 15);
        head.setPadding(side, vertical, side, vertical);
        head.setMinimumHeight(dp(shortWindow ? 52 : 88));
        head.addView(iconButton("back", "back", a.getString(R.string.back), a::onBackPressed));
        var stack = new LinearLayout(a);
        stack.setOrientation(LinearLayout.VERTICAL);
        stack.setTag(game ? "settings" : "library.navigation");
        stack.setFocusable(true);
        stack.setOnClickListener(navigate);
        stack.setTooltipText(a.getString(game ? R.string.settings : R.string.launcher_navigation));
        stack.setBackground(states(Color.TRANSPARENT, false));
        stack.setPadding(dp(1),0,dp(2),0);
        var caption = copy(scope,14,bright);
        caption.setPadding(0,0,0,dp(3));
        caption.setMaxLines(shortWindow ? 1 : 2);
        caption.setEllipsize(TextUtils.TruncateAt.END);
        caption.setContentDescription(scope + ", " + stack.getTooltipText());
        stack.addView(caption);
        var name = copy(title,shortWindow ? 22 : 29,ink);
        name.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        name.setLetterSpacing(-.024f);
        name.setAccessibilityHeading(true);
        stack.addView(name);
        head.addView(stack, new LinearLayout.LayoutParams(0,-2,1));
        head.addView(iconButton("search","settings.search","Search settings",search));
        root.addView(head,new LinearLayout.LayoutParams(-1,-2));
    }

    LinearLayout tabs(LinearLayout parent, boolean categories) {
        var rail = new LauncherRail(a);
        rail.setHorizontalScrollBarEnabled(false);
        rail.setSmoothScrollingEnabled(a.launcherSmoothScrolling());
        var line = new LinearLayout(a);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(dp(categories ? 0 : 3), 0,dp(3),dp(categories ? 8 : 7));
        line.setBaselineAligned(false);
        rail.addView(line);
        parent.addView(rail,new LinearLayout.LayoutParams(-1,-2));
        return line;
    }

    void tab(LinearLayout parent, TextView tab, boolean rail) {
        boolean selected = tab.isSelected();
        style(tab,16,selected ? bright : muted);
        tab.setMinHeight(dp(48));
        tab.setMinimumHeight(dp(48));
        tab.setMinWidth(dp(88));
        tab.setMinimumWidth(dp(88));
        tab.setGravity((rail && !narrow ? Gravity.START : Gravity.CENTER_HORIZONTAL) | Gravity.CENTER_VERTICAL);
        tab.setBackground(new InsetDrawable(states(selected ? a.launcherColor(BrandColors.ACCENT) : Color.TRANSPARENT,
                rail && selected),0,dp(2),0,dp(2)));
        tab.setPadding(dp(16),dp(8),dp(16),dp(8));
        boolean vertical = rail && !narrow;
        var slot = new LinearLayout.LayoutParams(vertical ? -1 : -2,-2);
        if (vertical) slot.bottomMargin = dp(2);
        else slot.setMarginEnd(dp(6));
        parent.addView(tab,slot);
        if (selected && parent.getParent() instanceof HorizontalScrollView scroller)
            // Place the selected tab before the first draw. A timed scroll from zero
            // can leave the last action partly outside a narrow viewport.
            parent.addOnLayoutChangeListener((line, l, t, r, b, oldL, oldT, oldR, oldB) -> {
                if (r - l != oldR - oldL)
                    scroller.scrollTo(tab.getLeft() - (scroller.getWidth() - tab.getWidth()) / 2, 0);
            });
    }

    void profile(LinearLayout parent, String label) {
        TextView text = copy(label,15,muted);
        text.setCompoundDrawablesRelativeWithIntrinsicBounds(ReviewIcons.icon(a,"user",muted,17),null,null,null);
        text.setCompoundDrawablePadding(dp(6));
        text.setPadding(dp(5),dp(5),dp(2),dp(11));
        text.setAccessibilityHeading(true);
        parent.addView(text,new LinearLayout.LayoutParams(-1,-2));
    }

    /** Only these containers receive preference-specific styling. Dialog and setup content stay independent. */
    static final class Pane extends LinearLayout {
        final SettingsSurface ui;
        Pane(SettingsSurface ui) {
            super(ui.a);
            this.ui = ui;
            setOrientation(VERTICAL);
            setClipToPadding(false);
            setClipChildren(false);
        }
    }

    Pane pane(LinearLayout parent, boolean hasTabs) {
        var content = new Pane(this);
        int pad = dp(narrow ? 6 : 12);
        content.setPadding(pad, pad + (hasTabs ? dp(6) : 0),pad,pad);
        parent.addView(content,new LinearLayout.LayoutParams(-1,-2));
        return content;
    }

    Pane group(LinearLayout parent, String title) {
        var panel = new Pane(this);
        parent.addView(panel,new LinearLayout.LayoutParams(-1,-2));
        if (title != null && !title.isBlank()) section(panel,title);
        return panel;
    }

    TextView section(LinearLayout parent,String title) {
        var label = copy(title,16,muted);
        label.setAccessibilityHeading(true);
        label.setPadding(dp(4),dp(parent.getChildCount()==0 ? 5 : 10),dp(4),dp(9));
        parent.addView(label,new LinearLayout.LayoutParams(-1,-2));
        return label;
    }

    void hint(LinearLayout parent,String text) {
        var t = copy(text,15,muted);
        t.setPadding(dp(3),dp(5),dp(3),dp(14));
        parent.addView(t,new LinearLayout.LayoutParams(-1,-2));
    }

    void guidance(LinearLayout parent,String message,boolean primary) {
        var text=copy(message,16,ink);
        text.setBackground(states(primary?a.launcherColor(BrandColors.ACTIVE):surface,false));
        text.setPadding(dp(16),dp(13),dp(16),dp(13));
        text.setScreenReaderFocusable(true);text.setFocusable(true);
        var slot=new LinearLayout.LayoutParams(-1,-2);slot.bottomMargin=dp(5);
        parent.addView(text,slot);
    }

    void warning(LinearLayout parent,String message) {
        var warning = copy(message,16,standard() ? 0xffffe0ac : ink);
        warning.setCompoundDrawablesRelativeWithIntrinsicBounds(ReviewIcons.icon(a,"warn",standard() ? 0xffffbf62 : bright,23),null,null,null);
        warning.setCompoundDrawablePadding(dp(12));
        warning.setBackground(face(standard() ? 0xff423529 : surface,false,false));
        warning.setPadding(dp(16),dp(13),dp(16),dp(13));
        var slot = new LinearLayout.LayoutParams(-1,-2);
        slot.bottomMargin = dp(9);
        parent.addView(warning,slot);
    }

    private static String icon(String title) {
        String s = title.toLowerCase(Locale.ROOT);
        if (s.startsWith("play") || s.startsWith("resume")) return "play";
        if (s.contains("performance") || s.contains("statistics")) return "chart";
        if (s.contains("dlc") || s.contains("pkg")) return "box";
        if (s.contains("zip") || s.contains("file") || s.contains("log")) return "file";
        if (s.contains("folder") || s.contains("scan")) return "folder";
        if (s.contains("save") || s.contains("backup")) return "save";
        if (s.contains("storage") || s.contains("disk")) return "disk";
        if (s.contains("profile") || s.contains("user")) return "user";
        if (s.contains("troph") || s.contains("achievement")) return "trophy";
        if (s.contains("input") || s.contains("button") || s.contains("controller") || s.contains("controls")) return "device";
        if (s.contains("display") || s.contains("screen") || s.contains("graphics")) return "monitor";
        if (s.contains("help") || s.contains("guide") || s.contains("about")) return "book";
        if (s.contains("build") || s.contains("queue")) return "queue";
        if (s.contains("artwork") || s.contains("screenshot")) return "camera";
        if (s.contains("time") || s.contains("schedule")) return "clock";
        if (s.contains("library") || s.contains("layout")) return "grid";
        if (s.contains("advanced") || s.contains("tools")) return "spark";
        return "gear";
    }

    private boolean risk(String title) {
        return title.matches("(?i)^(remove|reset|disconnect|delete|overwrite|uninstall|replace|clear cache|quit|exit).*");
    }

    void actionStyle(Button b, String title, boolean icons) {
        style(b,17, risk(title) && standard() ? 0xffffafac : ink);
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        b.setMinHeight(dp(a.getResources().getConfiguration().screenWidthDp > 1050 ? 59 : 53));
        b.setBackground(states(surface,false));
        b.setPadding(dp(narrow ? 12 : 16),dp(11),dp(narrow ? 12 : 16),dp(11));
        if (icons) {
            b.setCompoundDrawablesRelativeWithIntrinsicBounds(ReviewIcons.icon(a,icon(title),standard() ? 0xffafc2f6 : muted,narrow ? 20 : 23),
                    null,ReviewIcons.icon(a,"right",muted,16),null);
            b.setCompoundDrawablePadding(dp(13));
        }
        b.setTextColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled},{}},new int[]{muted,b.getCurrentTextColor()}));
    }

    private String compact(String value) {
        String readout = value.split("\n",2)[0];
        for (int id : new int[]{R.string.setting_source_app,R.string.setting_source_inherited_app}) {
            String suffix = a.getString(R.string.setting_value_source, "", a.getString(id));
            if (readout.endsWith(suffix)) return readout.substring(0,readout.length()-suffix.length());
        }
        return readout;
    }

    Button row(LinearLayout parent,String label,String value,String detail,Runnable handler) {
        String readout = compact(value == null ? "" : value);
        var button = new Preference(label,readout);
        button.setTag("action." + label);
        String help = detail == null ? "" : detail;
        button.setContentDescription(label + (value == null || value.isBlank() ? "" : ", " + value)
                + (help.isBlank() || help.equals(value) ? "" : ". " + help));
        if (!help.isBlank()) button.setTooltipText(help);
        button.setOnClickListener(v -> handler.run());
        var slot = new LinearLayout.LayoutParams(-1,-2);
        slot.bottomMargin = dp(5);
        parent.addView(button,slot);
        return button;
    }

    /** One framework Button owns focus, accessibility, taps and long presses.
     * The readout moves under the label when it would truncate either column. */
    private final class Preference extends Button {
        private final TextView value;
        private int measuredFor = -1;
        private boolean below;
        private int inset;

        Preference(String label,String readout) {
            super(SettingsSurface.this.a);
            boolean action = readout.isEmpty();
            actionStyle(this,label,action);
            setBackground(states(surface,false,true));
            inset = getPaddingStart();
            setText(label);
            value = action ? null : copy(readout,16,bright);
            if (value != null && (readout.equals("On") || readout.equals("Off"))
                    && !label.matches("(?i)^(FPS overlay|frame generation|anti-aliasing|dynamic resolution target|background blur).*")) {
                boolean on = readout.equals("On");
                var track = new GradientDrawable();
                track.setColor(on ? bright : 0xff56667c);
                track.setCornerRadius(dp(10));
                var handle = new GradientDrawable();
                handle.setShape(GradientDrawable.OVAL);
                handle.setColor(on ? a.launcherColor(BrandColors.ON_PRIMARY) : Color.WHITE);
                var thumb = new LayerDrawable(new Drawable[]{track, handle});
                thumb.setLayerInset(1,dp(on ? 18 : 3),dp(3),dp(on ? 3 : 18),dp(3));
                thumb.setBounds(0,0,dp(34),dp(19));
                value.setCompoundDrawablesRelative(null,null,thumb,null);
                value.setCompoundDrawablePadding(dp(9));
            }
        }

        @Override protected void onMeasure(int widthSpec,int heightSpec) {
            if (value != null && measuredFor != MeasureSpec.getSize(widthSpec)) {
                measuredFor = MeasureSpec.getSize(widthSpec);
                int available = Math.max(1,measuredFor - 2*inset);
                value.measure(MeasureSpec.makeMeasureSpec(available,MeasureSpec.AT_MOST),
                        MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED));
                value.layout(0,0,value.getMeasuredWidth(),value.getMeasuredHeight());
                int gap = dp(narrow ? 10 : 20);
                float labelWidth=getPaint().measureText(getText().toString());
                int labelSpace=available-value.getMeasuredWidth()-gap;
                boolean twoLines=labelSpace>=dp(100) && value.getMeasuredWidth()<=available*.55f
                        && labelWidth<=labelSpace*1.8f
                        && a.launcherAccessibility().effectiveFontScale(a.getResources().getConfiguration().fontScale)<=1.15f;
                below = value.getMeasuredWidth()+gap+labelWidth > available && !twoLines;
                setPaddingRelative(inset,dp(11),inset+(below ? 0 : value.getMeasuredWidth()+gap),
                        dp(11)+(below ? value.getMeasuredHeight()+dp(5) : 0));
            }
            super.onMeasure(widthSpec, heightSpec);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (value == null) return;
            boolean rtl = getLayoutDirection()==LAYOUT_DIRECTION_RTL;
            int x = below == rtl ? getWidth()-inset-value.getWidth() : inset;
            int y = below ? getHeight()-dp(11)-value.getHeight() : (getHeight()-value.getHeight())/2;
            canvas.save();
            canvas.translate(x,y);
            value.draw(canvas);
            canvas.restore();
        }
    }

    void note(String message) { if (message != null && !message.isBlank()) notes.add(message); }

    void finish(LinearLayout content) {
        if (!notes.isEmpty()) {
            section(content, "Additional information");
            for (String message : notes) hint(content, message);
        }
        final View initial = firstSafeRow(content);
        if (initial == null) return;
        if (initial instanceof Preference && initial.getLayoutParams() instanceof LinearLayout.LayoutParams lp)
            lp.bottomMargin += dp(5);
        initial.setFocusedByDefault(true);
        if (a.screenReaderActive()) return;
        // Keep an unambiguous start target in touch mode until focus moves.
        initial.setActivated(true);
        initial.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            private final ViewTreeObserver.OnGlobalFocusChangeListener changes = (oldView,newView) -> {
                if (newView != null) initial.setActivated(false);
            };
            @Override public void onViewAttachedToWindow(View v) {
                v.getViewTreeObserver().addOnGlobalFocusChangeListener(changes);
            }
            @Override public void onViewDetachedFromWindow(View v) {
                if (v.getViewTreeObserver().isAlive()) v.getViewTreeObserver().removeOnGlobalFocusChangeListener(changes);
            }
        });
    }

    private View firstSafeRow(ViewGroup parent) {
        for (int i=0;i<parent.getChildCount();i++) {
            View v = parent.getChildAt(i);
            if (v.getVisibility()!=View.VISIBLE || !v.isEnabled()) continue;
            if (v instanceof TextView && !(v instanceof Button) && v.isFocusable() && v.isScreenReaderFocusable()) return v;
            if (v instanceof Button button && !risk(button.getText().toString()) && !button.isSelected()) return v;
                    if (v instanceof ViewGroup group && !(v instanceof HorizontalScrollView)) {
                View found = firstSafeRow(group);
                if (found != null) return found;
            }
        }
        return null;
    }
}
