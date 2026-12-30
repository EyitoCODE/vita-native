package dev.vitanative.library;

/** Pure dialog geometry for report/config review; never interprets report content. */
final class DiagnosticPresentationPolicy {
    private DiagnosticPresentationPolicy() {}
    static boolean columns(int screenWidth,int screenHeight,float effectiveFont) {
        return screenWidth>screenHeight && dialogWidth(screenWidth)>=560
                && Float.isFinite(effectiveFont)&&effectiveFont<=1.25f;
    }
    static int dialogWidth(int screenWidth) {return Math.max(1,Math.min(620,screenWidth-32));}
}
