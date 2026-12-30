package dev.vitanative.library;

/** Geometry and display-only formatting. Queue ownership is unchanged. */
final class BuildQueueLayout {
    private BuildQueueLayout() {}
    static boolean split(int widthDp,float fontScale) {
        return widthDp>=640 && Float.isFinite(fontScale) && fontScale<=1.3f;
    }
    static String progressText(int progress) {
        return progress<0||progress>1000 ? "Progress not yet available" : (progress/10)+"%";
    }
}
