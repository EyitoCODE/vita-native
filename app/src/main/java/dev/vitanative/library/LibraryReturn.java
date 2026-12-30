package dev.vitanative.library;

import java.util.UUID;

/** Transient launcher placement and one in-flight game handoff; never a play history. */
public final class LibraryReturn {
    public static final String EXTRA_TOKEN = "dev.vitanative.library.return_token";
    public static final String EXTRA_PROFILE = "dev.vitanative.library.return_profile";
    private LibraryReturn() {}

    record Position(String profile, String title, String version, String layout, int x, int y,
                    boolean controller, int filter, String region, String search) {
        Position {
            if (profile == null || profile.isBlank() || !titleValid(title) || layout == null)
                throw new IllegalArgumentException("Invalid library placement");
            x = Math.max(0, x);
            y = Math.max(0, y);
            region = region == null ? "ALL" : region;
            search = search == null ? "" : search;
        }

        Position forTitle(String id, String edition) {
            return new Position(profile, id, edition, layout, x, y, controller, filter, region, search);
        }
    }

    private static boolean titleValid(String title) {
        return title != null && title.equals(FrontendLaunch.titleId(title));
    }

    static boolean validToken(String token) {
        return token != null && token.matches("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}");
    }

    record Pending(Position position, String token, boolean hosted) {
        Pending {
            if (position == null || !validToken(token)) throw new IllegalArgumentException("Invalid game handoff");
        }
        static Pending create(Position position, boolean hosted) {
            return new Pending(position, UUID.randomUUID().toString(), hosted);
        }
        boolean matches(String activeProfile, String title, String returnedToken, String returnedProfile) {
            return hosted && position.profile().equals(activeProfile) && position.profile().equals(returnedProfile)
                    && position.title().equals(title) && token.equals(returnedToken);
        }
    }
}
