package dev.vitanative.library;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;

final class CommunityReportDates {
    private CommunityReportDates() {}

    static String issueOpened(String timestamp) {
        if (timestamp == null || timestamp.length() > 32) return "";
        try {
            // API 30 Instant.parse accepts Z but rejects valid numeric offsets.
            Instant opened = OffsetDateTime.parse(timestamp).toInstant();
            if (opened.isBefore(Instant.EPOCH)) return "";
            var day = opened.atOffset(ZoneOffset.UTC).toLocalDate();
            return day.getYear() <= 9999 ? day.toString() : "";
        } catch (DateTimeParseException malformed) {
            return "";
        }
    }

    static String counts(int matching, int saved) {
        return matching + " shown out of " + saved + (saved == 1 ? " saved report" : " saved reports");
    }
}
