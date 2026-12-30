package dev.vitanative.library;

import android.content.Context;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.FileObserver;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import java.io.File;
import java.util.Set;
import java.util.function.BooleanSupplier;

/** Foreground-only observer and low-frequency poll fallback for linked storage providers. */
final class LibraryRefreshMonitor {
    private final Context context;
    private final BooleanSupplier refresh;
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean active, changeQueued;
    private Set<Uri> sources = Set.of();
    private FileObserver games;
    private final Runnable changed = this::runChange;

    private void runChange() {
        changeQueued = false;
        if (active && !refresh.getAsBoolean()) {
            changeQueued = true;
            main.postDelayed(changed, LibraryRefreshPolicy.RETRY_MS);
        }
    }
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (!active) return;
            queueChange();
            main.postDelayed(this, LibraryRefreshPolicy.POLL_MS);
        }
    };
    private final ContentObserver observer = new ContentObserver(main) {
        @Override public void onChange(boolean selfChange, Uri uri) { queueChange(); }
        @Override public void onChange(boolean selfChange) { queueChange(); }
    };

    LibraryRefreshMonitor(Context context, BooleanSupplier refresh) {
        this.context = context.getApplicationContext();
        this.refresh = refresh;
    }

    void start(Set<Uri> linked) {
        if (!active) {
            active = true;
            main.postDelayed(poll, LibraryRefreshPolicy.POLL_MS);
        }
        if (!sources.equals(linked)) {
            try { context.getContentResolver().unregisterContentObserver(observer); }
            catch (RuntimeException ignored) {}
            sources = Set.copyOf(linked);
            int count = 0;
            for (Uri uri : sources) {
                if (count++ >= 32) break; // The periodic scan covers additional explicit links.
                try {
                    context.getContentResolver().registerContentObserver(uri, true, observer);
                    if (DocumentsContract.isTreeUri(uri)) {
                        String id;
                        try { id = DocumentsContract.getDocumentId(uri); }
                        catch (IllegalArgumentException notDocument) { id = DocumentsContract.getTreeDocumentId(uri); }
                        context.getContentResolver().registerContentObserver(
                                DocumentsContract.buildChildDocumentsUriUsingTree(uri, id), true, observer);
                    }
                } catch (RuntimeException unsupported) { /* Provider may not support observation; polling remains. */ }
            }
        }
        File root = new File(context.getFilesDir(), "games");
        if (games == null && root.isDirectory()) {
            try {
                games = new FileObserver(root, FileObserver.CREATE | FileObserver.DELETE | FileObserver.MOVED_FROM
                        | FileObserver.MOVED_TO | FileObserver.CLOSE_WRITE | FileObserver.ATTRIB) {
                    @Override public void onEvent(int event, String path) { main.post(LibraryRefreshMonitor.this::queueChange); }
                };
                games.startWatching();
            } catch (RuntimeException unsupported) { games = null; }
        }
    }

    private void queueChange() {
        if (!active || changeQueued) return;
        // One outstanding coalesced check: sustained provider notifications do not starve it.
        changeQueued = true;
        main.postDelayed(changed, LibraryRefreshPolicy.DEBOUNCE_MS);
    }

    void stop() {
        if (!active) return;
        active = false;
        changeQueued = false;
        main.removeCallbacksAndMessages(null);
        try { context.getContentResolver().unregisterContentObserver(observer); }
        catch (RuntimeException ignored) {}
        sources = Set.of();
        if (games != null) { games.stopWatching(); games = null; }
    }
}
