package dev.vitanative.library;

import android.content.Context;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.TreeSet;

/** Signed-package opt-in only. The packager must derive the full candidate and
 * prior identities from reviewed deterministic evidence before emitting this asset.
 * This never changes compiler, publication, upgrade or recorded edition identities. */
final class PreparedLaunchCompatibility {
    static final String ASSET = "prepared-launch-prior-v1.txt";
    private static final int LIMIT = 666; // exact maximum: six prior rows
    private final String current;
    private final Set<String> prior;
    private PreparedLaunchCompatibility(String current, Set<String> prior) {
        this.current = current;
        this.prior = Set.copyOf(prior);
    }
    String current() { return current; }
    boolean permitsPrior(String token) {
        return token != null && !token.equals(current) && prior.contains(token);
    }
    static PreparedLaunchCompatibility read(Context context) {
        String current = PreparedBuildRequest.launchCompatibility(context);
        if (!PreparedBuildRequest.preparedOnly(context)) return new PreparedLaunchCompatibility(current, Set.of());
        try (var input = context.getAssets().open(ASSET)) {
            return parse(current, StreamReads.read(input, LIMIT + 1));
        } catch (IOException | RuntimeException invalid) {
            return new PreparedLaunchCompatibility(current, Set.of());
        }
    }
    static PreparedLaunchCompatibility parse(String current, byte[] bytes) {
        var strict = new PreparedLaunchCompatibility(current, Set.of());
        if (current == null || !current.matches("[0-9a-f]{64}") || bytes == null || bytes.length > LIMIT) return strict;
        String[] lines = new String(bytes, StandardCharsets.US_ASCII).split("\n", -1);
        // Full pair digest and native evidence digest are required package provenance;
        // the packager validates them from the exact audited full maps, not from this text.
        if (lines.length < 6 || lines.length > 11 || !lines[0].equals("prepared-launch-prior-v1")
                || !lines[1].equals("current " + current)
                || !lines[2].matches("pair [0-9a-f]{64}")
                || !lines[3].matches("native [0-9a-f]{64}")
                || !lines[lines.length - 1].isEmpty()) return strict;
        var older = new TreeSet<String>();
        String previous = "";
        for (int i = 4; i < lines.length - 1; i++) {
            if (!lines[i].matches("prior [0-9a-f]{64}")) return strict;
            String token = lines[i].substring(6);
            if (token.equals(current) || token.compareTo(previous) <= 0 || !older.add(token)) return strict;
            previous = token;
        }
        return new PreparedLaunchCompatibility(current, older);
    }
}
