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

final class GpuDrivers {
    record Driver(String uri, String label) {}
    private final Context context;
    private final SharedPreferences store;

    GpuDrivers(Context context) {
        this.context = context;
        store = context.getSharedPreferences("gpu_driver_library", Context.MODE_PRIVATE);
    }

    List<Driver> all() {
        List<Driver> result = new ArrayList<>();
        for (String uri : store.getAll().keySet()) result.add(new Driver(uri, store.getString(uri, uri)));
        result.sort(Comparator.comparing(Driver::label, String.CASE_INSENSITIVE_ORDER));
        return result;
    }

    String label(String uri) {
        return uri.isEmpty() ? "System GPU driver (default)" : store.getString(uri, "Previously selected custom driver");
    }

    Driver inspect(Uri uri) throws Exception {
        InputStream source = context.getContentResolver().openInputStream(uri);
        if (source == null) throw new IOException("The driver ZIP could not be opened.");
        try (ZipInputStream zip = new ZipInputStream(source)) {
            long total = 0;
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null;) {
                ByteArrayOutputStream metadata = new ByteArrayOutputStream();
                boolean meta = entry.getName().equals("meta.json");
                byte[] buffer = new byte[8192];
                for (int count; (count = zip.read(buffer)) != -1;) {
                    total += count;
                    if (total > 256L * 1024 * 1024) throw new IOException("Driver archive exceeds 256 MB.");
                    if (meta) {
                        if (metadata.size() + count > 64 * 1024) throw new IOException("Driver metadata is too large.");
                        metadata.write(buffer, 0, count);
                    }
                }
                if (!meta) continue;
                JSONObject json = new JSONObject(new String(metadata.toByteArray(), StandardCharsets.UTF_8));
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
                return new Driver(uri.toString(), version.isEmpty() ? name : name + " (" + version + ")");
            }
        }
        throw new IOException("Choose a driver ZIP containing meta.json.");
    }

    void add(Driver driver) {
        store.edit().putString(driver.uri(), driver.label()).apply();
    }
}
