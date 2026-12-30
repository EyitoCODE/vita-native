package dev.vitanative.library;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.net.Uri;
import java.util.ArrayList;

/** Android home-screen pinned shortcuts using vitanative://play/<titleId> direct launch (Decision 73). */
final class GameShortcuts {
    private static final String PREFIX = "vita_game_";
    private static final int ICON_PX = 192;

    private GameShortcuts() {}

    static String shortcutId(String titleId) {
        String clean = FrontendLaunch.titleId(titleId);
        if (clean == null) throw new IllegalArgumentException("Invalid title ID.");
        return PREFIX + clean;
    }

    static boolean belongsTo(String title, String id) {
        return FrontendLaunch.titleId(title) != null && (shortcutId(title).equals(id) || ("play-" + title).equals(id));
    }

    private static boolean pinned(java.util.Set<String> ids, String title) {
        return ids.contains(shortcutId(title)) || ids.contains("play-" + title);
    }

    static boolean supported(Context context) {
        ShortcutManager manager = context.getSystemService(ShortcutManager.class);
        return manager != null && manager.isRequestPinShortcutSupported();
    }

    static boolean pin(Context context, String titleId, String label, Drawable artwork) {
        String cleanId = FrontendLaunch.titleId(titleId);
        if (cleanId == null) return false;
        ShortcutManager manager = context.getSystemService(ShortcutManager.class);
        if (manager == null || !manager.isRequestPinShortcutSupported()) return false;
        String safeLabel = (label == null || label.isBlank()) ? cleanId : label.trim();
        if (safeLabel.length() > 40) safeLabel = safeLabel.substring(0, 40).trim();
        ShortcutInfo info = buildInfo(context, cleanId, safeLabel, artwork);
        return manager.requestPinShortcut(info, null);
    }

    static boolean updateArtwork(Context context, String titleId, String fallbackLabel, Bitmap artwork) {
        String cleanId = FrontendLaunch.titleId(titleId);
        if (cleanId == null) return false;
        ShortcutManager manager = context.getSystemService(ShortcutManager.class);
        if (manager == null) return false;
        var updates = new ArrayList<ShortcutInfo>();
        for (ShortcutInfo pinned : manager.getPinnedShortcuts()) {
            String targetId = pinned.getId();
            if (!belongsTo(cleanId, targetId)) continue;
            CharSequence existingLabel = pinned.getShortLabel();
            String label = (existingLabel != null && existingLabel.length() > 0)
                    ? existingLabel.toString()
                    : (fallbackLabel == null || fallbackLabel.isBlank() ? cleanId : fallbackLabel);
            Icon icon = artwork != null
                    ? Icon.createWithAdaptiveBitmap(scaleBitmap(artwork))
                    : Icon.createWithResource(context, R.mipmap.vita_native);
            ShortcutInfo updated = new ShortcutInfo.Builder(context, targetId)
                    .setShortLabel(label)
                    .setLongLabel(label)
                    .setIcon(icon)
                    .setIntent(launchIntent(cleanId))
                    .build();
            updates.add(updated);
        }
        return !updates.isEmpty() && manager.updateShortcuts(updates);
    }

    static boolean needsArtwork(long fingerprint, Long previous, boolean available) {
        return available && fingerprint != 0 && (previous == null || previous.longValue() != fingerprint);
    }

    /** Called on the catalog worker, including after a cold start. Never reset an icon on a failed read. */
    static void syncArtwork(Context context, LibraryFiles.Catalog catalog, CatalogRefreshFingerprint snapshot) {
        var manager = context.getSystemService(ShortcutManager.class);
        if (manager == null || manager.isRateLimitingActive()) return;
        var pinned = manager.getPinnedShortcuts().stream().map(ShortcutInfo::getId)
                .collect(java.util.stream.Collectors.toSet());
        if (pinned.isEmpty()) return;
        var saved = context.getSharedPreferences("shortcut_icons_v1", Context.MODE_PRIVATE);
        for (var entry : catalog.entries()) {
            var game = entry.game();
            String id = game.titleId();
            if (FrontendLaunch.titleId(id) == null || !pinned(pinned, id)) continue;
            var item = snapshot.games().get(id);
            if (item == null || !needsArtwork(item.icon(), saved.contains(id) ? saved.getLong(id, 0) : null,
                    entry.icon() != null && !catalog.unavailableSources().contains(id))) continue;
            var state = entry.icon().getConstantState();
            if (state == null) continue;
            Bitmap bitmap = toBitmap(state.newDrawable(context.getResources()).mutate());
            try {
                if (updateArtwork(context, id, game.name(), bitmap)) saved.edit().putLong(id, item.icon()).apply();
            } finally { bitmap.recycle(); }
        }
    }

    /** Restore the exact pinned shortcut's automatic artwork after removing its custom icon.
     * A fresh catalog read is needed only for titles with an existing pinned shortcut. */
    static void restoreAutomaticArtwork(Context context, Game game) {
        ShortcutManager manager = context.getSystemService(ShortcutManager.class);
        if (manager == null || manager.getPinnedShortcuts().stream()
                .noneMatch(pinned -> belongsTo(game.titleId(), pinned.getId()))) return;
        Drawable artwork = null;
        try {
            for (var entry : new LibraryFiles(context).catalog().entries()) {
                if (game.titleId().equals(entry.game().titleId()) && game.version().equals(entry.game().version())) {
                    artwork = entry.icon();
                    break;
                }
            }
        } catch (RuntimeException unavailable) { /* Use the local title fallback. */ }
        if (artwork == null) artwork = new TitleCoverDrawable(game);
        Bitmap bitmap = toBitmap(artwork);
        try { updateArtwork(context, game.titleId(), game.name(), bitmap); }
        finally { bitmap.recycle(); }
    }

    /** Refresh only existing recognized pinned icons affected by a confirmed artwork reset. */
    static void restoreAutomaticArtworkBatch(Context context, java.util.Set<String> titles) {
        if (titles.isEmpty()) return;
        ShortcutManager manager = context.getSystemService(ShortcutManager.class);
        if (manager == null) return;
        var pinned = manager.getPinnedShortcuts().stream().map(ShortcutInfo::getId)
                .collect(java.util.stream.Collectors.toSet());
        var wanted = titles.stream().filter(title -> pinned(pinned, title)).collect(StreamLists.immutable());
        if (wanted.isEmpty()) return;
        var available = new java.util.HashMap<String,LibraryFiles.Entry>();
        try {
            new LibraryFiles(context).catalog().entries().forEach(entry -> available.put(entry.game().titleId(), entry));
        } catch (RuntimeException unavailable) { /* Generated fallback for recognized pinned icons. */ }
        for (String title : wanted) {
            try {
                var entry = available.get(title);
                Game game = entry == null ? Game.restore(title, null, "") : entry.game();
                if (game == null) continue;
                Drawable icon = entry == null ? null : entry.icon();
                if (icon == null) icon = new TitleCoverDrawable(game);
                Bitmap image = toBitmap(icon);
                try { updateArtwork(context, title, game.name(), image); }
                finally { image.recycle(); }
            } catch (RuntimeException unavailable) { /* Do not undo completed artwork reset for launcher policy. */ }
        }
    }

    private static ShortcutInfo buildInfo(Context context, String cleanId, String label, Drawable artwork) {
        Icon icon = artwork != null
                ? Icon.createWithAdaptiveBitmap(toBitmap(artwork))
                : Icon.createWithResource(context, R.mipmap.vita_native);
        return new ShortcutInfo.Builder(context, shortcutId(cleanId))
                .setShortLabel(label)
                .setLongLabel(label)
                .setIcon(icon)
                .setIntent(launchIntent(cleanId))
                .build();
    }

    private static Intent launchIntent(String cleanId) {
        return new Intent(Intent.ACTION_VIEW, Uri.parse(new FrontendLaunch.Shortcut(cleanId).link()))
                .setPackage("dev.vitanative.library")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
    }

    private static Bitmap toBitmap(Drawable drawable) {
        Bitmap bitmap = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        var old = new android.graphics.Rect(drawable.getBounds());
        int w = Math.max(1, drawable.getIntrinsicWidth()), h = Math.max(1, drawable.getIntrinsicHeight());
        float scale = ICON_PX / (float)Math.min(w, h);
        int resultW = Math.max(ICON_PX, Math.round(w * scale)), resultH = Math.max(ICON_PX, Math.round(h * scale));
        int x = (ICON_PX - resultW) / 2, y = (ICON_PX - resultH) / 2;
        try {
            drawable.setBounds(x, y, x + resultW, y + resultH);
            drawable.draw(canvas);
            return bitmap;
        } catch (RuntimeException error) {
            bitmap.recycle();
            throw error;
        } finally { drawable.setBounds(old); }
    }

    private static Bitmap scaleBitmap(Bitmap source) {
        if (source.getWidth() == ICON_PX && source.getHeight() == ICON_PX) return source;
        int edge = Math.min(source.getWidth(), source.getHeight());
        int left = (source.getWidth() - edge) / 2, top = (source.getHeight() - edge) / 2;
        var output = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888);
        new Canvas(output).drawBitmap(source, new android.graphics.Rect(left, top, left+edge, top+edge),
                new android.graphics.Rect(0,0,ICON_PX,ICON_PX),
                new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
        return output;
    }
}
