package dev.vitanative.library;

/** Shared colors for programmatically built Android views. Keep these aligned with the XML and native themes. */
final class BrandColors {
    static final int BACKGROUND = 0xFF0A193B;
    static final int DEEP = 0xFF060E23;
    static final int PANEL = 0xFF10254A;
    static final int SURFACE = 0xFF142C56;
    static final int OUTLINE = 0xFF345882;
    static final int ACCENT = 0xFF23548D;
    static final int ACTIVE = 0xFF2D66A0;
    static final int HIGHLIGHT = 0xFF87E0FF;
    static final int TEXT = 0xFFE8F6FF;
    static final int SUBTLE = 0xFFACC5E5;
    // New launcher-only roles; never reuse a raw semantic discriminant.
    // ACCENT/ACTIVE are muted selection backgrounds, not primary action fills.
    static final int PRIMARY = 0xFF6AF2CF;
    static final int ON_PRIMARY = 0xFF080F1E;
    static final int CONTROL_OUTLINE = 0xFF7385A2;

    private BrandColors() {}
}
