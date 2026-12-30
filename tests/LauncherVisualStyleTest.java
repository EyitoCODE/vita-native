package dev.vitanative.library;

public final class LauncherVisualStyleTest {
    public static void main(String[] args) {
        if (LauncherVisualStyle.TOUCH_MIN_DP < 48 || LauncherVisualStyle.ROW_MIN_DP < 48
                || LauncherVisualStyle.CONTROL_RADIUS_DP >= LauncherVisualStyle.PANEL_RADIUS_DP
                || LauncherVisualStyle.FOCUS_DP != 3 || LauncherVisualStyle.CONTROL_SP != 16)
            throw new AssertionError("Shared design metrics");
        for(int width : new int[]{320,360,393,640,720,1024}) {
            for(float scale : new float[]{1,1.15f,1.3f,1.5f,2}) {
                int inset=LauncherVisualStyle.rowInset(width,scale);
                if(inset<12 || inset>16 || width-2*inset<48) throw new AssertionError("Inset and usable area");
                if((width<400 || scale>=1.3f) && inset!=12) throw new AssertionError("Compact breakpoint");
                if(!LauncherVisualStyle.wrapAction(true,scale>=1.3f)
                        || LauncherVisualStyle.wrapAction(false,scale>=1.3f)!=(scale>=1.3f))
                    throw new AssertionError("Vertical reflow or large-font horizontal reflow");
            }
        }
        if(LauncherVisualStyle.headingSp(15)!=16 || LauncherVisualStyle.headingSp(14)!=14
                || LauncherVisualStyle.headingSp(26)!=26 || !LauncherVisualStyle.strongHeading(20)
                || LauncherVisualStyle.strongHeading(16)) throw new AssertionError("Typography roles");
        for (int content : new int[]{288, 360, 539, 540, 576, 640, 720, 992}) {
            for (boolean large : new boolean[]{false, true}) {
                int rail = SettingsReviewUi.railWidth(content, large);
                if ((large || content < 540) && rail != 0) throw new AssertionError("Settings compact rail");
                if (rail != 0 && (rail < 148 || rail > 192 || content - rail - SettingsReviewUi.RAIL_GAP_DP < 360))
                    throw new AssertionError("Settings body usable width");
            }
        }
        if (SettingsReviewUi.railWidth(576, false) == 0 || SettingsReviewUi.railWidth(576, true) != 0)
            throw new AssertionError("640dp RP6 content with 64dp inset / large font fallback");
        System.out.println("Settings category rail: 16 exact adaptive width/font cases passed.");
        for (int width : new int[]{320, 640, 873, 874, 1000, 1280}) {
            for (int height : new int[]{320, 360, 540, 900, 1400}) {
                for (float font : new float[]{1f, 1.15f, 1.16f, 1.3f, 2f, Float.NaN}) {
                    boolean split = SetupGuide.twoColumn(width, height, font);
                    boolean expected = width >= 874 && width > height && height >= 360 && font <= 1.15f;
                    if (split != expected || split && (width - 62 - SetupGuide.COLUMN_GAP_DP) / 2 < 400)
                        throw new AssertionError("Advanced Setup column width/font policy");
                }
            }
        }
        System.out.println("Advanced Setup: 180 responsive width/height/font observations passed.");
        System.out.println("Launcher visual dimensions and 30 narrow/handheld/tablet font-width cases passed.");
    }
}
