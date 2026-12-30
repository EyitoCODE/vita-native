package dev.vitanative.library;

/** The current renderer addresses guest pixels using whole-number texel blocks. */
final class RenderResolution {
    static final int WIDTH = 960, HEIGHT = 544, MIN = 1, MAX = 6;
    // Historical portable storage can contain sub-native requests. Preserve
    // those bytes, but the qualified internal trial admits >= native only.
    static final int MIN_TARGET_W = 480, MIN_TARGET_H = 272;
    static final int MIN_TRIAL_W = WIDTH, MIN_TRIAL_H = HEIGHT;
    static final int MAX_TARGET_W = WIDTH * MAX, MAX_TARGET_H = HEIGHT * MAX;
    static final String TARGET_W = "render_w", TARGET_H = "render_h", TARGET_OPTION = "render_target";
    static final String LEGACY_TARGET = "0x0";
    static final Size LEGACY = new Size(0, 0);
    record Size(int width, int height) {
        String label() { return width + " x " + height; }
    }
    record Bounds(int min, int max) {
        int clamp(int scale) { return Math.max(min, Math.min(max, scale)); }
    }
    private RenderResolution() {}
    static boolean validScale(int scale) { return scale >= MIN && scale <= MAX; }
    static int scale(int saved) { return validScale(saved) ? saved : MIN; }
    static Size nominal(int saved) {
        int scale = scale(saved);
        return new Size(WIDTH * scale, HEIGHT * scale);
    }
    /** Menu choices are nominal Vita-frame targets, not display/output sizes or
     * measurements of every game render pass. Persistence still uses 1..6. */
    static String[] quickChoices() {
        String[] choices = new String[2 * (MAX - MIN + 1)];
        for (int n = MIN; n <= MAX; n++) {
            Size size = nominal(n);
            int i = 2 * (n - MIN);
            choices[i] = Integer.toString(n);
            choices[i + 1] = n + "× · " + size.width() + " × " + size.height();
        }
        return choices;
    }

    static String quickBufferNote(Size latest) {
        String prefix = latest == null ? "" : "Last render buffer: " + latest.width() + " × " + latest.height() + ". ";
        return prefix + "Scale sizes are nominal; game, aspect and dynamic scaling may vary. Output resolution is separate.";
    }

    /** Exact dimensions represent the nominal 960x544 guest frame. Other
     * targets/passes can have different actual dimensions or fall back safely. */
    static boolean validTarget(int w, int h) {
        return w == 0 && h == 0 || w >= MIN_TARGET_W && w <= MAX_TARGET_W
                && h >= MIN_TARGET_H && h <= MAX_TARGET_H;
    }
    static boolean isExact(Size size) {
        return size != null && size.width() > 0 && validTarget(size.width(), size.height());
    }
    static boolean validTrialTarget(int w,int h) {
        return w==0&&h==0 || w>=MIN_TRIAL_W&&h>=MIN_TRIAL_H&&validTarget(w,h);
    }
    static boolean isTrialExact(Size size) {
        return size!=null&&size.width()>0&&validTrialTarget(size.width(),size.height());
    }
    static Size parseTrialTarget(String value) {
        Size size=parseTarget(value);
        return size!=null&&validTrialTarget(size.width(),size.height())?size:null;
    }
    static boolean dormantTarget(Size size) {
        return isExact(size)&&!isTrialExact(size);
    }
    static Size parseTarget(String value) {
        if (LEGACY_TARGET.equals(value)) return LEGACY;
        if (value == null || !value.matches("[1-9][0-9]{2,3}x[1-9][0-9]{2,3}")) return null;
        String[] axes = value.split("x", -1);
        int w = Integer.parseInt(axes[0]), h = Integer.parseInt(axes[1]);
        return validTarget(w,h) ? new Size(w,h) : null;
    }
    static String targetValue(Size target) {
        if (target == null || !validTarget(target.width(), target.height())) return LEGACY_TARGET;
        return target.width() + "x" + target.height();
    }
    /** Read both axes from the same scope. A malformed or half-written local
     * pair fails closed to the legacy multiplier, never mixed-profile axes. */
    static Size requested(java.util.Map<String,?> values, String title) {
        String prefix = title == null ? "" : "game." + title + ".";
        if (!prefix.isEmpty() && !values.containsKey(prefix+TARGET_W) && !values.containsKey(prefix+TARGET_H)) prefix="";
        Object w = values.get(prefix+TARGET_W), h = values.get(prefix+TARGET_H);
        return w instanceof Integer wi && h instanceof Integer hi && validTarget(wi,hi) ? new Size(wi,hi) : LEGACY;
    }
    static boolean inherited(java.util.Map<String,?> values, String title) {
        return title != null && !values.containsKey("game."+title+"."+TARGET_W)
                && !values.containsKey("game."+title+"."+TARGET_H);
    }
    /** Nearest integer height at the native 30:17 aspect; exact selected width. */
    static int lockedHeight(int width) {
        return width >= MIN_TRIAL_W && width <= MAX_TARGET_W
                ? (width * HEIGHT + WIDTH / 2) / WIDTH : 0;
    }
    static String targetLabel(Size size) {
        return isExact(size) ? size.width() + " × " + size.height() : "Use legacy multiplier";
    }
    static String[] targetChoices() {
        return new String[]{
                LEGACY_TARGET, "Use legacy multiplier",
                "1200x680", "1.25× · 1200 × 680",
                "1440x816", "1.5× · 1440 × 816",
                "1680x952", "1.75× · 1680 × 952"};
    }
    static final String TRIAL_NAME = "Requested render target (trial)";
    static final String DORMANT_HELP = "Saved below-native target is unavailable in this trial. The legacy multiplier is used; the saved pair is kept until you replace it.";
    static final String EXACT_HELP = "Internal trial. Requested nominal size for eligible game render passes, not output resolution. Requires restart. "
            + "Below-native targets are unavailable. Unsupported passes can stay at native size; the last actual buffer may differ. "
            + "Exact requests pause integer dynamic resolution for that launch; its saved bounds are kept. "
            + "Temporal FSR must be off. SSAO is not changed and can limit eligible depth passes.";
    static int exactScale(int width, int height) {
        if (width <= 0 || height <= 0 || width % WIDTH != 0 || height % HEIGHT != 0) return 0;
        int scale = width / WIDTH;
        return validScale(scale) && height / HEIGHT == scale ? scale : 0;
    }
    static boolean validBounds(int selected, int min, int max) {
        int ceiling = max == 0 ? scale(selected) : max;
        return validScale(min) && validScale(ceiling) && min <= ceiling;
    }
    static Bounds bounds(int selected, int min, int max) {
        int base = scale(selected), floor = min == 0 ? MIN : min;
        return validBounds(base, floor, max) ? new Bounds(floor, max == 0 ? base : max)
                : new Bounds(MIN, base);
    }
    static Size unpack(long dimensions) {
        long w = dimensions >>> 32, h = dimensions & 0xffffffffL;
        // Vastly exceeds the Vita display, but remains bounded if a bad bridge returns garbage.
        return w > 0 && h > 0 && w <= 16384 && h <= 16384 ? new Size((int)w, (int)h) : null;
    }
}
