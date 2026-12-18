package dev.vitanative.library;

/** Local wall-clock start conditions; never changes a running build. */
final class BuildStartWindow {
    private BuildStartWindow() {}
    enum Wait { NONE, POWER, WINDOW, POWER_AND_WINDOW }

    static Wait check(boolean requirePower, boolean plugged, boolean scheduled,
                      int minute, int start, int end) {
        boolean needsPower = requirePower && !plugged;
        boolean inWindow = start == end || (start < end
                ? start <= minute && minute < end : minute >= start || minute < end);
        boolean needsWindow = scheduled && !inWindow;
        if (needsPower) return needsWindow ? Wait.POWER_AND_WINDOW : Wait.POWER;
        return needsWindow ? Wait.WINDOW : Wait.NONE;
    }
}
