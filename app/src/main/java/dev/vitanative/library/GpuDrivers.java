package dev.vitanative.library;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Inspects and remembers user-selected driver ZIPs. The native setup activity installs the package when a game opens. */
final class GpuDrivers {
    record Driver(String uri, String label, String revision) {}
    private final Context context;
    private final SharedPreferences store;

    GpuDrivers(Context context) {
        this.context = context;
        store = context.getSharedPreferences("gpu_driver_library", Context.MODE_PRIVATE);
    }

    List<Driver> all() {
        List<Driver> result = new ArrayList<>();
        for (String uri : store.getAll().keySet()) {
            if (!uri.startsWith("revision.")) result.add(new Driver(uri, store.getString(uri, uri), revision(uri)));
        }
        result.sort(Comparator.comparing(Driver::label, String.CASE_INSENSITIVE_ORDER));
        return result;
    }

    String label(String uri) {
        return uri.isEmpty() ? "System GPU driver (default)" : store.getString(uri, "Previously selected custom driver");
    }

    String revision(String uri) { return store.getString("revision." + uri, ""); }

    String compatibility(Driver driver) {
        String name = driver.label().toLowerCase(java.util.Locale.ROOT);
        boolean adreno = name.contains("turnip") || name.contains("adreno") || name.contains("qualcomm");
        if (adreno && !GraphicsPolicy.qualcomm()) return "Adreno hardware unconfirmed";
        if (name.contains("mali") && GraphicsPolicy.qualcomm()) return "GPU family mismatch";
        if (adreno) return "Adreno candidate · game unverified";
        return "GPU family unknown";
    }

    boolean candidate(Driver driver) {
        String label = driver.label().toLowerCase(java.util.Locale.ROOT);
        return GraphicsPolicy.qualcomm() && !label.contains("mali") && !driver.revision().isEmpty()
                && (label.contains("turnip") || label.contains("adreno") || label.contains("qualcomm"));
    }

    // Check metadata and the ELF header without loading native code during library import.
    Driver inspect(Uri uri) throws Exception {
        InputStream source = context.getContentResolver().openInputStream(uri);
        if (source == null) throw new IOException("The driver ZIP could not be opened.");
        java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
        try (var archive = new java.security.DigestInputStream(source, digest);
                ZipInputStream zip = new ZipInputStream(archive)) {
            long total = 0;
            JSONObject json = null;
            java.util.Map<String, byte[]> libraries = new java.util.HashMap<>();
            java.util.Set<String> names = new java.util.HashSet<>();
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null;) {
                String path = entry.getName();
                if (!names.add(path) || names.size() > 1024 || path.startsWith("/")
                        || path.contains("../") || path.contains("\\")) throw new IOException("Invalid driver archive.");
                ByteArrayOutputStream metadata = new ByteArrayOutputStream();
                ByteArrayOutputStream header = new ByteArrayOutputStream();
                boolean libraryEntry = path.matches("[A-Za-z0-9_][A-Za-z0-9_.+-]{0,126}\\.so(\\.[0-9]+)*");
                boolean meta = path.equals("meta.json");
                byte[] buffer = new byte[8192];
                for (int count; (count = zip.read(buffer)) != -1;) {
                    total += count;
                    if (total > 256L * 1024 * 1024) throw new IOException("Driver archive exceeds 256 MB.");
                    if (meta) {
                        if (metadata.size() + count > 64 * 1024) throw new IOException("Driver metadata is too large.");
                        metadata.write(buffer, 0, count);
                    }
                    if (libraryEntry && header.size() < 20) header.write(buffer, 0, Math.min(count, 20 - header.size()));
                }
                if (meta) json = new JSONObject(new String(metadata.toByteArray(), StandardCharsets.UTF_8));
                if (libraryEntry) libraries.put(path, header.toByteArray());
            }
            // ZipInputStream stops at the central directory. Include the rest of
            // the file so the runtime can verify the exact bytes it installs.
            byte[] remaining = new byte[8192];
            long trailer = 0;
            for (int count; (count = archive.read(remaining)) != -1;) {
                trailer += count;
                if (trailer > 16L * 1024 * 1024) throw new IOException("Driver archive trailer is too large.");
            }
            if (json == null) throw new IOException("Choose a driver ZIP containing meta.json.");
            String name = json.getString("name").replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").trim();
            String version = json.optString("driverVersion").replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").trim();
            String library = json.getString("libraryName");
            if (name.isEmpty() || name.length() > 180 || version.length() > 180
                    || !library.matches("[A-Za-z0-9_][A-Za-z0-9_.+-]{0,126}\\.so(\\.[0-9]+)*")) {
                throw new IOException("Invalid driver metadata.");
            }
            if (json.optInt("minApi", 0) > Build.VERSION.SDK_INT) {
                throw new IOException("This driver needs a newer Android version.");
            }
            byte[] header = libraries.get(library);
            if (header == null || header.length != 20 || header[0] != 0x7f || header[1] != 'E'
                    || header[2] != 'L' || header[3] != 'F' || header[4] != 2 || header[5] != 1
                    || header[16] != 3 || header[17] != 0 || (header[18] & 255) != 183 || header[19] != 0) {
                throw new IOException("The ZIP does not contain the named ARM64 Vulkan driver.");
            }
            String revision = android.util.Base64.encodeToString(digest.digest(), android.util.Base64.NO_WRAP);
            return new Driver(uri.toString(), version.isEmpty() ? name : name + " (" + version + ")", revision);
        }
    }

    void add(Driver driver) {
        store.edit().putString(driver.uri(), driver.label()).putString("revision." + driver.uri(), driver.revision()).apply();
    }
}
