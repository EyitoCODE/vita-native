package dev.vitanative.library;

/** Optional non-colour status marks supplement literal status labels; never infer a state from text. */
final class LibraryStatus {
    enum Mark {
        READY("\u2713"), RUNNING("\u21bb"), QUEUED("\u2026"), ACTION("+"), WARNING("!"),
        ERROR("\u00d7"), OFFLINE("\u25c7"), UNKNOWN("?"), UNSUPPORTED("\u2014"),
        PERFECT("\u2605"), IN_GAME("\u25b3"), BOOTS("\u25b7"), MIXED("\u2248"),
        LOCKED("\u25a1"), NEW("\u25c6"), UPDATE("\u2191");
        final String symbol;
        Mark(String symbol) { this.symbol = symbol; }
    }
    record State(Mark mark, String text) {
        String display(boolean enabled) { return decorate(mark, text, enabled); }
    }
    private LibraryStatus() {}
    static String decorate(Mark mark, String text, boolean enabled) {
        return enabled ? mark.symbol + "  " + text : text;
    }
    static Mark rating(CommunityRating rating) {
        return switch (rating) {
            case PERFECT -> Mark.PERFECT;
            case PLAYABLE -> Mark.READY;
            case IN_GAME -> Mark.IN_GAME;
            case BOOTS -> Mark.BOOTS;
            case BROKEN -> Mark.ERROR;
            case UNTESTED -> Mark.UNKNOWN;
            case MIXED -> Mark.MIXED;
        };
    }
}
