package org.projectnativ.app;

import android.content.Context;
import android.net.Uri;
import android.provider.DocumentsContract;
import dev.vitanative.library.CrashEvidence;
import dev.vitanative.library.DeviceReport;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Legacy standalone/game-menu export uses the same strict redaction policy.
 * The exact already-reviewed snapshot is exported, never the live raw logs. */
final class DiagnosticsExport {
    static boolean hasLogs(File data) { return CrashEvidence.hasLogs(data); }

    static String preview(Context context, File data, boolean crashReport) {
        if (crashReport) return DeviceReport.latest(context);
        String summary = CrashEvidence.logSummary(data, 0);
        return "Vita Native session diagnostics\nOnly redacted runtime-event counts are included. "
                + "Raw text, paths, identities and credentials are omitted.\n"
                + (summary.isEmpty() ? "No readable session logs." : summary);
    }

    static void save(Context context, Uri destination, String reviewed) throws IOException {
        if (reviewed == null || reviewed.length() > 65536) throw new IOException("Preview required");
        var resolver = context.getContentResolver();
        try {
            var output = resolver.openOutputStream(destination, "w");
            if (output == null) throw new IOException("No output stream from the file picker");
            try (ZipOutputStream zip = new ZipOutputStream(output)) {
                zip.putNextEntry(new ZipEntry("report.txt"));
                zip.write(reviewed.getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        } catch (IOException | RuntimeException e) {
            // Save As created this document. Remove it if the provider permits cleanup.
            try { DocumentsContract.deleteDocument(resolver, destination); }
            catch (IOException | RuntimeException cleanup) { e.addSuppressed(cleanup); }
            throw e;
        }
    }
}
