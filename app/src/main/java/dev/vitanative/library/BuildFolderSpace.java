package dev.vitanative.library;

import android.content.Context;
import android.net.Uri;
import android.os.StatFs;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.provider.DocumentsContract;
import android.text.format.Formatter;

/** Reports capacity for an Android storage-provider volume. The compiler uses app-private internal space. */
final class BuildFolderSpace {
    private BuildFolderSpace() {}

    static String summary(Context context, Uri folder) {
        if (folder == null) return context.getString(R.string.native_storage_internal);
        if ("com.android.externalstorage.documents".equals(folder.getAuthority())) {
            try {
                String id = DocumentsContract.getTreeDocumentId(folder);
                int delimiter = id.indexOf(':');
                String key = delimiter < 0 ? id : id.substring(0, delimiter);
                for (StorageVolume volume : context.getSystemService(StorageManager.class).getStorageVolumes()) {
                    boolean matches = "primary".equalsIgnoreCase(key)
                            ? volume.isPrimary() : key.equalsIgnoreCase(volume.getUuid());
                    if (!matches || volume.getDirectory() == null) continue;
                    long bytes = new StatFs(volume.getDirectory().getPath()).getAvailableBytes();
                    return context.getString(R.string.native_storage_free, volume.getDescription(context),
                            Formatter.formatShortFileSize(context, bytes));
                }
            } catch (IllegalArgumentException | SecurityException ignored) {
                // A provider may revoke access or the drive may have been removed.
            }
        }
        return context.getString(R.string.native_storage_free_unavailable);
    }
}
