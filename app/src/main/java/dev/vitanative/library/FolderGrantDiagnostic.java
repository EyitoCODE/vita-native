package dev.vitanative.library;

import java.util.function.BooleanSupplier;

/** Presentation only: a persisted grant recorded for an enclosing tree may
 * cover the displayed child. Never changes or guarantees actual provider access. */
final class FolderGrantDiagnostic {
    static final String EXTERNAL = "com.android.externalstorage.documents";
    private FolderGrantDiagnostic() {}

    // Relative rank: direct read/write, enclosing read/write, direct read, enclosing read.
    static int rank(String targetAuthority, String targetId, String grantAuthority, String grantId,
                    boolean read, boolean write, BooleanSupplier providerChild) {
        if (!read || targetAuthority == null || !targetAuthority.equals(grantAuthority)
                || targetId == null || grantId == null || targetId.isEmpty() || grantId.isEmpty()) return 0;
        if (targetId.equals(grantId)) return write ? 4 : 2;
        boolean child;
        if (EXTERNAL.equals(targetAuthority)) child = externalChild(grantId, targetId);
        else try { child = providerChild.getAsBoolean(); }
        catch (RuntimeException unsupported) { return 0; }
        return child ? (write ? 3 : 1) : 0;
    }

    private static boolean externalChild(String parent, String child) {
        int split = parent.indexOf(':'), childSplit = child.indexOf(':');
        if (split <= 0 || childSplit <= 0 || !parent.substring(0,split).equals(child.substring(0,childSplit))) return false;
        String root = parent.substring(split+1), item = child.substring(childSplit+1);
        // Compare complete path segments, not arbitrary string prefixes. Do not
        // infer case changes, traversal or malformed provider IDs as coverage.
        if (!safeRelative(root) || !safeRelative(item) || item.isEmpty()) return false;
        return root.isEmpty() || item.startsWith(root + "/");
    }

    private static boolean safeRelative(String value) {
        if (value.isEmpty()) return true;
        if (value.contains("\\") || value.contains(":")) return false;
        for (String part : value.split("/", -1))
            if (part.isEmpty() || part.equals(".") || part.equals("..")) return false;
        return true;
    }

    static String label(int rank) {
        return switch(rank) {
            case 4 -> "Read and write grant recorded";
            case 3 -> "Read and write grant recorded for enclosing folder";
            case 2 -> "Read grant recorded";
            case 1 -> "Read grant recorded for enclosing folder";
            default -> "No matching persisted read grant; access may need renewal";
        };
    }
}
