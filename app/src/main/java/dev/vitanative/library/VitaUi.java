package dev.vitanative.library;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.hardware.input.InputManager;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.Button;
import android.widget.TextView;

/**
 * The launcher's shared look, built from platform views only so the APK stays dependency-free.
 * <ul>
 * <li>Shapes: cards 20 dp, buttons and rows 14 dp, chips fully rounded. Cards carry a hairline edge instead of a shadow.</li>
 * <li>Type: page title 24 sp heavy, heading 17 sp semibold, body 15 sp, caption 13 sp.</li>
 * <li>Every focusable control shows a cyan ring when a controller or keyboard focuses it.</li>
 * </ul>
 */
final class VitaUi {
    static final int CARD = 0xE610254A;          // translucent panel over the animated background
    static final int CARD_RAISED = 0xF2142C56;
    static final int ROW = 0x14E8F6FF;
    static final int HAIRLINE = 0x26ACC5E5;
    static final int PRIMARY = 0xFF2F6DB5;
    static final int PRESSED = 0x33E8F6FF;
    static final int READY = 0xFF87E0FF;
    static final int WORKING = 0xFFF2C46D;
    static final int IDLE = 0xFF6F8BB0;

    private VitaUi() {}

    static int dp(Context c, float value) {
        return Math.round(value * c.getResources().getDisplayMetrics().density);
    }

    static Typeface face(int weight) {
        return Typeface.create(Typeface.SANS_SERIF, weight, false);
    }

    static GradientDrawable shape(int fill, float radius, int stroke, int strokeWidth) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(radius);
        if (strokeWidth > 0) shape.setStroke(strokeWidth, stroke);
        return shape;
    }

    /** A card surface: translucent fill and a hairline edge */
    static GradientDrawable card(Context c) {
        return shape(CARD, dp(c, 20), HAIRLINE, dp(c, 1));
    }

    /**
     * A control background with a touch ripple, a cyan focus ring for controller navigation and a dim disabled state.
     * The ripple mask is opaque so transparent controls still show feedback.
     */
    static Drawable control(Context c, int fill, float radius, boolean outlined) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled},
                shape(fill == Color.TRANSPARENT ? Color.TRANSPARENT : 0x400A193B, radius, HAIRLINE, outlined ? dp(c, 1) : 0));
        states.addState(new int[]{android.R.attr.state_focused},
                shape(fill == Color.TRANSPARENT ? ROW : fill, radius, BrandColors.HIGHLIGHT, dp(c, 2)));
        states.addState(new int[0], shape(fill, radius, HAIRLINE, outlined ? dp(c, 1) : 0));
        GradientDrawable mask = shape(Color.BLACK, radius, 0, 0);
        return new RippleDrawable(ColorStateList.valueOf(PRESSED), states, mask);
    }

    static Drawable icon(Context c, int drawable, int color, int sizeDp) {
        Drawable icon = c.getDrawable(drawable).mutate();
        icon.setTint(color);
        int size = dp(c, sizeDp);
        icon.setBounds(0, 0, size, size);
        return icon;
    }

    /** A button in one of three weights: primary (filled blue), secondary (tinted with an edge) or quiet (text only). */
    enum Kind { PRIMARY, SECONDARY, QUIET }

    static Button button(Context c, CharSequence label, Kind kind) {
        Button button = new Button(c);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(15);
        button.setLetterSpacing(0.01f);
        button.setTypeface(face(600));
        button.setTextColor(textStates(kind == Kind.QUIET ? BrandColors.HIGHLIGHT : BrandColors.TEXT));
        button.setGravity(Gravity.CENTER);
        button.setStateListAnimator(null);
        button.setPadding(dp(c, 18), dp(c, 4), dp(c, 18), dp(c, 4));
        button.setMinHeight(dp(c, 48));
        button.setMinimumHeight(dp(c, 48));
        button.setSingleLine(false);
        button.setMaxLines(2);
        button.setEllipsize(TextUtils.TruncateAt.END);
        int fill = switch (kind) {
            case PRIMARY -> PRIMARY;
            case SECONDARY -> ROW;
            case QUIET -> Color.TRANSPARENT;
        };
        button.setBackground(control(c, fill, dp(c, 14), kind == Kind.SECONDARY));
        return button;
    }

    /** A round icon-only button for toolbars and the game panel */
    static Button iconButton(Context c, int drawable, CharSequence description, boolean filled) {
        Button button = new Button(c);
        button.setText("");
        button.setContentDescription(description);
        button.setStateListAnimator(null);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setPadding(0, 0, 0, 0);
        button.setBackground(control(c, filled ? ROW : Color.TRANSPARENT, dp(c, 999), filled));
        Drawable glyph = icon(c, drawable, BrandColors.TEXT, 24);
        button.setForeground(new CenteredDrawable(glyph));
        return button;
    }

    /** A rounded filter or group label; selection fills it */
    static Button chip(Context c, CharSequence label, boolean selected) {
        Button chip = new Button(c);
        chip.setText(label);
        chip.setAllCaps(false);
        chip.setTextSize(14);
        chip.setTypeface(face(selected ? 700 : 500));
        chip.setTextColor(selected ? BrandColors.DEEP : BrandColors.TEXT);
        chip.setStateListAnimator(null);
        chip.setSingleLine(true);
        chip.setMinWidth(0);
        chip.setMinimumWidth(0);
        chip.setMinHeight(dp(c, 40));
        chip.setMinimumHeight(dp(c, 40));
        chip.setPadding(dp(c, 16), 0, dp(c, 16), 0);
        chip.setSelected(selected);
        if (selected) {
            StateListDrawable states = new StateListDrawable();
            states.addState(new int[]{android.R.attr.state_focused},
                    shape(BrandColors.HIGHLIGHT, dp(c, 999), BrandColors.TEXT, dp(c, 2)));
            states.addState(new int[0], shape(BrandColors.HIGHLIGHT, dp(c, 999), 0, 0));
            chip.setBackground(new RippleDrawable(ColorStateList.valueOf(0x330A193B), states,
                    shape(Color.BLACK, dp(c, 999), 0, 0)));
        } else chip.setBackground(control(c, ROW, dp(c, 999), true));
        return chip;
    }

    static TextView text(Context c, CharSequence value, float sp, int color, int weight) {
        TextView text = new TextView(c);
        text.setText(value);
        text.setTextSize(sp);
        text.setTextColor(color);
        text.setTypeface(face(weight));
        text.setLineSpacing(0, 1.12f);
        if (sp >= 22) text.setLetterSpacing(-0.01f);
        return text;
    }

    /** A small upper-case label above a group of rows */
    static TextView sectionLabel(Context c, CharSequence value) {
        TextView label = text(c, value, 12, BrandColors.SUBTLE, 700);
        label.setAllCaps(true);
        label.setLetterSpacing(0.09f);
        label.setAccessibilityHeading(true);
        label.setPadding(dp(c, 4), dp(c, 14), 0, dp(c, 6));
        return label;
    }

    /** A small dot used before a game's state */
    static Drawable dot(Context c, int color) {
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(color);
        int size = dp(c, 7);
        dot.setBounds(0, 0, size, size);
        return dot;
    }

    static int statusColor(String status) {
        if (status.startsWith("Building") || status.contains("queued") || status.contains("Queued")) return WORKING;
        if (status.startsWith("Ready") || status.startsWith("Fully") || status.startsWith("Hosted")
                || status.startsWith("Experimental build")) return READY;
        return IDLE;
    }

    /** Clips a view's content to its rounded background */
    static void clipRounded(View view, float radius) {
        view.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View target, Outline outline) {
                outline.setRoundRect(0, 0, target.getWidth(), target.getHeight(), radius);
            }
        });
        view.setClipToOutline(true);
    }

    private static ColorStateList textStates(int color) {
        return new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}},
                new int[]{(color & 0x00FFFFFF) | 0x73000000, color});
    }

    /**
     * Keyboard and mouse settings belong to desktop-style play. Show them when such a device is attached to Android,
     * not to handheld controls or the on-screen keyboard.
     */
    static boolean hasKeyboardOrMouse(Context c) {
        InputManager input = c.getSystemService(InputManager.class);
        if (input == null) return false;
        for (int id : input.getInputDeviceIds()) {
            InputDevice device = input.getInputDevice(id);
            if (device == null || device.isVirtual() || !device.isExternal()) continue;
            // Handheld firmware often adds uinput helpers such as "ODIN Station Virtual Mouse"; controllers expose key sources too.
            String name = device.getName() == null ? "" : device.getName().toLowerCase(java.util.Locale.ROOT);
            if (name.contains("virtual") || device.supportsSource(InputDevice.SOURCE_GAMEPAD)
                    || device.supportsSource(InputDevice.SOURCE_JOYSTICK)) continue;
            if (device.supportsSource(InputDevice.SOURCE_MOUSE)) return true;
            if (device.supportsSource(InputDevice.SOURCE_KEYBOARD)
                    && device.getKeyboardType() == InputDevice.KEYBOARD_TYPE_ALPHABETIC
                    && !device.supportsSource(InputDevice.SOURCE_GAMEPAD)) return true;
        }
        return false;
    }

    /** Draws a fixed-size icon at the center of whatever view hosts it */
    static final class CenteredDrawable extends Drawable {
        private final Drawable icon;

        CenteredDrawable(Drawable icon) {
            this.icon = icon;
        }

        @Override public void draw(android.graphics.Canvas canvas) {
            android.graphics.Rect bounds = getBounds();
            int w = icon.getBounds().width(), h = icon.getBounds().height();
            int save = canvas.save();
            canvas.translate(bounds.centerX() - w / 2f, bounds.centerY() - h / 2f);
            icon.draw(canvas);
            canvas.restoreToCount(save);
        }

        @Override public void setAlpha(int alpha) { icon.setAlpha(alpha); }
        @Override public void setColorFilter(android.graphics.ColorFilter filter) { icon.setColorFilter(filter); }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }
}
