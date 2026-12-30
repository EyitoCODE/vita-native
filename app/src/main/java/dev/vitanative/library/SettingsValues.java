package dev.vitanative.library;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/** Picker values are a UI convenience, not a new wire format or validation rule. */
final class SettingsValues {
    private SettingsValues() {}

    record NumberChoice(String value, String label, boolean saved) {}
    record Dimension(int width, int height, String label) {}
    enum Source { APP_DEFAULT, PROFILE_SETTING, INHERITED_APP_DEFAULT, INHERITED_PROFILE,
        GAME_OVERRIDE, GAME_DEFAULT, MIXED_GAME, MIXED_PROFILE }

    static Source source(boolean perGame, boolean titleOnly, int columns, int overrides, int profileValues) {
        if (perGame) {
            if (overrides == columns) return Source.GAME_OVERRIDE;
            if (titleOnly) return Source.GAME_DEFAULT;
            if (overrides != 0) return Source.MIXED_GAME;
            if (profileValues == columns) return Source.INHERITED_PROFILE;
            return profileValues == 0 ? Source.INHERITED_APP_DEFAULT : Source.MIXED_PROFILE;
        }
        if (profileValues == columns) return Source.PROFILE_SETTING;
        return profileValues == 0 ? Source.APP_DEFAULT : Source.MIXED_PROFILE;
    }

    enum Difference { MATCH, VALUE, SOURCE, UNAVAILABLE }

    static Difference compareProfileValues(String left, Source leftSource, String right, Source rightSource) {
        if (left == null || right == null) return Difference.UNAVAILABLE;
        if (!left.equals(right)) return Difference.VALUE;
        return leftSource == rightSource ? Difference.MATCH : Difference.SOURCE;
    }

    static int profileChoice(int saved, int fallback, int choices) {
        int value = saved == 0 && fallback > 0 ? fallback : saved;
        return value >= 0 && value < choices ? value : -1;
    }

    enum AudioSlider {
        VOLUME("volume", 0, 100), MASTER("audio_master_volume", 0, 100), SYNC("audio_sync_trim_ms", -100, 100), SHARPEN("sharpen", 0, 100);

        final String key;
        final int min, max;
        AudioSlider(String key, int min, int max) {
            this.key = key;
            this.min = min;
            this.max = max;
        }

        static AudioSlider forKey(String key) {
            for (AudioSlider slider : values()) if (slider.key.equals(key)) return slider;
            return null;
        }

        int position(String value) {
            BigDecimal number = parse(value);
            if (number == null) number = (this == VOLUME || this == MASTER) ? BigDecimal.ONE : BigDecimal.ZERO;
            if (this != SYNC) number = number.movePointRight(2);
            return number.max(BigDecimal.valueOf(min)).min(BigDecimal.valueOf(max))
                    .setScale(0, java.math.RoundingMode.HALF_UP).intValue() - min;
        }

        String valueAt(int position) {
            int value = min + Math.max(0, Math.min(max - min, position));
            return display(this != SYNC ? BigDecimal.valueOf(value, 2) : BigDecimal.valueOf(value));
        }
    }

    static List<NumberChoice> numeric(String key, String min, String max, String step,
            String fallback, String selected) {
        BigDecimal low = new BigDecimal(min), high = new BigDecimal(max);
        boolean integer = new BigDecimal(step).compareTo(BigDecimal.ONE) == 0;
        String spacing = switch (key) {
            case "audio_sync_trim_ms" -> "10";
            case "fov", "osb_size", "stick_l_dead", "stick_r_dead" -> "0.05";
            case "volume", "audio_master_volume", "sharpen" -> "0.1";
            case "ssao_strength", "view_distance", "touch_cursor_speed", "gyro_sens",
                    "stick_l_sens", "stick_r_sens" -> "0.25";
            case "mouse_sens" -> "0.5";
            case "scenery_detail", "character_detail" -> "1";
            default -> null;
        };
        BigDecimal increment = spacing == null ? high.subtract(low).movePointLeft(1)
                : new BigDecimal(spacing);
        TreeSet<BigDecimal> values = new TreeSet<>();
        values.add(low);
        values.add(high);
        if (increment.signum() > 0) {
            // Anchor at zero, so e.g. mouse sensitivity includes 0.5× and 1.0×.
            BigDecimal n = low.divide(increment, 0, java.math.RoundingMode.CEILING).multiply(increment);
            for (int i = 0; i < 24 && n.compareTo(high) <= 0; i++, n = n.add(increment)) {
                if (!integer || n.stripTrailingZeros().scale() <= 0) values.add(n);
            }
        }
        BigDecimal defaultValue = new BigDecimal(fallback);
        values.add(defaultValue);
        BigDecimal saved = parse(selected);
        boolean keepSaved = saved != null && saved.compareTo(low) >= 0 && saved.compareTo(high) <= 0
                && (!integer || saved.stripTrailingZeros().scale() <= 0) && values.add(saved);
        List<NumberChoice> out = new ArrayList<>();
        for (BigDecimal n : values) {
            boolean legacy = keepSaved && n.compareTo(saved) == 0;
            String value = legacy ? selected : display(n);
            out.add(new NumberChoice(value, label(key, value), legacy));
        }
        return out;
    }

    private static BigDecimal parse(String value) {
        try {
            // Reject invalid or pathological imported numbers before expanding them as decimals.
            double n = Double.parseDouble(value);
            if (!Double.isFinite(n) || value.length() > 96) return null;
            BigDecimal decimal = new BigDecimal(value);
            return Math.abs((long) decimal.scale()) <= 340 ? decimal : null;
        } catch (NumberFormatException error) { return null; }
    }

    static boolean sameNumber(String a, String b) {
        BigDecimal x = parse(a), y = parse(b);
        return x != null && y != null && x.compareTo(y) == 0;
    }

    private static String display(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    static String label(String key, String value) {
        BigDecimal n = parse(value);
        if (n == null) return value;
        return switch (key) {
            case "volume", "audio_master_volume" -> n.signum() == 0 ? "Mute (0%)" : display(n.movePointRight(2)) + "%";
            case "sharpen", "ssao_strength", "stick_l_dead", "stick_r_dead", "osb_size" ->
                    display(n.movePointRight(2)) + "%";
            case "stick_l_sens", "stick_r_sens", "mouse_sens" ->
                    (n.stripTrailingZeros().scale() <= 0 ? n.setScale(1).toPlainString() : display(n)) + "×";
            case "texture_lod_bias" -> n.signum() == 0 ? "Original (0)"
                    : (n.signum() > 0 ? "+" : "") + display(n) + " mip";
            case "audio_sync_trim_ms" -> n.signum() == 0 ? "No adjustment (0 ms)"
                    : (n.signum() > 0 ? "+" : "") + display(n) + " ms";
            default -> display(n) + "×";
        };
    }

    static String externalDisplayStatus(List<String> names) {
        if (names.isEmpty()) return "No external display detected.";
        return (names.size() == 1 ? "External display detected: " : "External displays detected: ")
                + String.join(", ", names);
    }

    static boolean mouseLookTuningVisible(String effectiveLook) {
        return !"0".equals(effectiveLook);
    }

    static boolean gyroTuningVisible(String effectiveGyro) {
        return !"0".equals(effectiveGyro);
    }

    static String androidCameraSource(String value) {
        return "webcam".equals(value) ? "light" : value;
    }

    static boolean touchButtonSizeVisible(int displayChoice) {
        return displayChoice != 3; // Hide; 0 is unset/inherited, 1 is Automatic, 2 is Always show.
    }

    static String dimensionLabel(boolean ratio, int w, int h) {
        return w <= 0 || h <= 0 ? "Automatic" : w + (ratio ? ":" : " × ") + h;
    }

    static List<Dimension> dimensions(boolean ratio, int w, int h) {
        int[][] sizes = ratio ? new int[][]{{4, 3}, {16, 10}, {16, 9}, {21, 9}}
                : new int[][]{{960, 544}, {1280, 720}, {1600, 900}, {1920, 1080}, {1920, 1200},
                        {2560, 1440}, {2560, 1600}, {3840, 2160}};
        List<Dimension> out = new ArrayList<>();
        out.add(new Dimension(0, 0, "Automatic"));
        boolean listed = false;
        for (int[] size : sizes) {
            listed |= size[0] == w && size[1] == h;
            out.add(new Dimension(size[0], size[1], dimensionLabel(ratio, size[0], size[1])));
        }
        boolean valid = ratio ? h > 0 && w >= 1.324 * h && w <= 4.41 * h
                : w >= 320 && w <= 3840 && h >= 240 && h <= 2160 && ((w | h) & 1) == 0;
        if (valid && !listed) out.add(new Dimension(w, h, dimensionLabel(ratio, w, h) + " (saved value)"));
        return out;
    }
}
