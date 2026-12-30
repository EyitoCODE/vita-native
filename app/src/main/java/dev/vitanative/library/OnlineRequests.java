package dev.vitanative.library;

import android.content.Context;
import android.net.ConnectivityManager;
import java.io.IOException;

/** Used by online operations including foreground release checks; local-only paths must not consult network state. */
final class OnlineRequests {
    private OnlineRequests() {}

    static boolean disconnected(Context context) {
        try {
            ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
            return manager != null && manager.getActiveNetwork() == null;
        } catch (RuntimeException unavailable) {
            // Unknown status is not proof of disconnection. Let the requested
            // operation attempt its normal connection and report actual errors.
            return false;
        }
    }

    static int failure(Context context, int otherwise) {
        return disconnected(context) ? R.string.online_connection_required : otherwise;
    }

    static void require(Context context) throws IOException {
        if (disconnected(context)) throw new IOException(context.getString(R.string.online_connection_required));
    }
}
