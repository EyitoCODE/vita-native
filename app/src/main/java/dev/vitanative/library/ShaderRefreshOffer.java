package dev.vitanative.library;

/** Private presentation-only dismissal: one exact shader identity per profile/title/revision. */
final class ShaderRefreshOffer {
    private ShaderRefreshOffer() {}

    static String dismissalKey(String profile, String title, String version) {
        if (profile == null || !profile.matches("default|[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")
                || title == null || !title.matches("PCS[A-I][0-9]{5}")
                || version == null || !version.matches("[0-9]{1,4}[.][0-9]{1,2}")) return null;
        return profile + ":" + title + ":" + version;
    }

    static boolean shouldOffer(boolean stale, String identity, Object dismissed) {
        return stale && identity != null && identity.matches("[0-9a-f]{64}") && !identity.equals(dismissed);
    }
}
