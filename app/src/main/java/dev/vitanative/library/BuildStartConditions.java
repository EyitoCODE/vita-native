package dev.vitanative.library;

import android.content.Context;
/** Charging is advisory. Only the selected start window holds a pending build. */
final class BuildStartConditions {
    private BuildStartConditions() {}

    static String restriction(Context context) {
        var preferences = context.getSharedPreferences("build_preferences", Context.MODE_PRIVATE);

        var now = java.time.LocalTime.now();
        int start = preferences.getInt("start", 23 * 60);
        int end = preferences.getInt("end", 7 * 60);
        var wait = BuildStartWindow.check(false, false, preferences.getBoolean("overnight", false),
                now.getHour() * 60 + now.getMinute(), start, end);
        return switch (wait) {
            case NONE -> null;
            case POWER -> context.getString(R.string.build_wait_power);
            case WINDOW -> context.getString(R.string.build_wait_window, formatBuildTime(context, start), formatBuildTime(context, end));
            case POWER_AND_WINDOW -> context.getString(R.string.build_wait_power_and_window,
                    formatBuildTime(context, start), formatBuildTime(context, end));
        };
    }

    static String formatBuildTime(Context context, int minute) {
        var format = android.text.format.DateFormat.getTimeFormat(context);
        format.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        return format.format(new java.util.Date(minute * 60_000L));
    }
}
