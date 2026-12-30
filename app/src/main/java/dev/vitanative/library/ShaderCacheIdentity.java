package dev.vitanative.library;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Small, independent shader identity; never authorizes compiled guest reuse. */
final class ShaderCacheIdentity {
    private ShaderCacheIdentity() {}
    private static boolean valid(String value) {
        return value != null && value.matches("[a-f0-9]{64}");
    }
    static String parse(byte[] bytes) {
        if (bytes == null || bytes.length != 65 || bytes[64] != '\n') return null;
        String value = new String(bytes, 0, 64, StandardCharsets.US_ASCII);
        return valid(value) ? value : null;
    }
    private static String hex(byte[] bytes) {
        char[] out = new char[bytes.length * 2];
        String digits = "0123456789abcdef";
        for (int i = 0; i < bytes.length; i++) {
            int b = bytes[i] & 255;
            out[2*i] = digits.charAt(b >>> 4);
            out[2*i+1] = digits.charAt(b & 15);
        }
        return new String(out);
    }
    private static String hash(String value) {
        try {
            return hex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
    static String scope(String version, byte[] data) {
        if (version == null || !version.matches("[0-9]{1,4}[.][0-9]{1,2}") || data == null || data.length != 32)
            return null;
        return hash("shader-data-v1\n" + version + "\n" + hex(data));
    }
    static String archiveName(String identity, String scope) {
        if (!valid(identity) || scope != null && !valid(scope)) throw new IllegalArgumentException("Invalid shader identity");
        return "spirv-v2-" + identity + "-" + (scope == null ? "unscoped" : scope) + ".bin";
    }
    static String offerIdentity(String identity, String scope) {
        if (!valid(identity) || !valid(scope)) throw new IllegalArgumentException("Invalid shader identity");
        return hash("shader-offer-v1\n" + identity + "\n" + scope);
    }
    static boolean prior(String name, String identity, String scope) {
        if (name == null || !valid(identity) || !valid(scope)) return false;
        // Legacy archives have unknown exact provenance, not proof of a shader
        // change. They qualify only as optional older data; no automatic reuse.
        if (name.matches("spirv-[0-9]{1,19}\\.bin")) return true;
        return name.matches("spirv-v2-[a-f0-9]{64}-" + scope + "\\.bin")
                && !name.equals(archiveName(identity, scope));
    }
}
