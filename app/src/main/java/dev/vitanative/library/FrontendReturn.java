package dev.vitanative.library;

import java.util.UUID;

/** Returned frontend is a bounded, known launcher; never an arbitrary intent or package extra. */
final class FrontendReturn {
    private FrontendReturn() {}

    enum Origin {
        ES_DE("org.es_de.frontend"),
        DAIJISHO("com.magneticchen.daijishou");
        final String packageName;
        Origin(String packageName) { this.packageName = packageName; }
        static Origin forPackage(String name) {
            for (Origin origin : values()) if (origin.packageName.equals(name)) return origin;
            return null;
        }
    }

    static Origin origin(String platformCaller, String frameworkReferrer, boolean intentSuppliedReferrer) {
        // A known caller from Android takes precedence. An unknown caller is not
        // relabeled by a contradictory referrer. Legacy explicitly provided referrers are ignored.
        if (platformCaller != null) return Origin.forPackage(platformCaller);
        return intentSuppliedReferrer ? null : Origin.forPackage(frameworkReferrer);
    }

    record Request(Origin origin, String profile, String title) {
        Request {
            if (origin == null || profile == null || profile.isBlank() || title == null
                    || !title.equals(FrontendLaunch.titleId(title)))
                throw new IllegalArgumentException("Invalid frontend request");
        }
        boolean matches(String activeProfile, String requestedTitle) {
            return profile.equals(activeProfile) && title.equals(requestedTitle);
        }
    }

    record Session(Request request, String token, boolean hosted) {
        Session {
            if (request == null || !LibraryReturn.validToken(token))
                throw new IllegalArgumentException("Invalid frontend session");
        }
        static Session create(Request request) { return new Session(request, UUID.randomUUID().toString(), false); }
        Session forHosted(boolean hosted) { return new Session(request, token, hosted); }
        boolean matches(String activeProfile, String title, String returnedToken, String returnedProfile) {
            return hosted && request.matches(activeProfile, title) && request.profile().equals(returnedProfile)
                    && token.equals(returnedToken);
        }
    }
}
