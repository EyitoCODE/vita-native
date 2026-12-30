package dev.vitanative.library;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.AssetManager;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.TextView;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Displays only bundled About documents and packaged component license notices. */
final class AboutDocuments {
    static final String CHANGELOG = "about/rp6-changelog.txt";
    static final String APP_LICENSE = "about/vita-native-license.txt";
    private static final int PAGE = 12_000, LIMIT = 2_000_000;
    private AboutDocuments() {}

    static List<String> licenses(AssetManager assets) {
        var result = new ArrayList<String>();
        try { collect(assets, "licenses", 0, result); }
        catch (IOException unavailable) { /* A developer build may not include the native kit. */ }
        return List.copyOf(result);
    }

    private static void collect(AssetManager assets, String root, int depth, ArrayList<String> output) throws IOException {
        if (depth > 4 || output.size() >= 256) return;
        String[] children = assets.list(root);
        if (children == null) return;
        Arrays.sort(children);
        for (String child : children) {
            if (output.size() >= 256) return;
            if (!child.matches("[A-Za-z0-9][A-Za-z0-9_.+-]{0,150}") || ".".equals(child) || "..".equals(child)) continue;
            String path = root + "/" + child;
            if (child.toLowerCase(java.util.Locale.ROOT).endsWith(".txt")
                    || child.matches("(?i)(LICENSE|NOTICE|COPYING)([.-].*)?")) {
                try (var text = assets.open(path)) { if (text.read() != -1) output.add(path); }
                catch (IOException unavailable) { /* Skip missing or non-file entries. */ }
            } else {
                try { collect(assets, path, depth + 1, output); }
                catch (IOException unavailable) { /* Continue listing other bundled notices. */ }
            }
        }
    }

    private static boolean allowed(String asset) {
        return CHANGELOG.equals(asset) || APP_LICENSE.equals(asset)
                || asset != null && asset.matches("licenses/(?:[A-Za-z0-9][A-Za-z0-9_.+-]{0,150}/){0,4}[A-Za-z0-9][A-Za-z0-9_.+-]{0,150}");
    }

    private record DocumentPage(String text, int next, boolean more, boolean limited) {}

    private static DocumentPage read(AssetManager assets, String asset, int offset) throws IOException {
        if (!allowed(asset) || offset < 0 || offset >= LIMIT) throw new IOException("Invalid document page.");
        try (var r = new InputStreamReader(assets.open(asset), StandardCharsets.UTF_8)) {
            int remaining = offset;
            while (remaining > 0) {
                long skipped = r.skip(remaining);
                if (skipped > 0) remaining -= (int) skipped;
                else if (r.read() == -1) throw new IOException("Page unavailable.");
                else remaining--;
            }
            int capacity = Math.min(PAGE, LIMIT - offset);
            char[] chars = new char[capacity];
            int size = 0;
            while (size < chars.length) {
                int count = r.read(chars, size, chars.length - size);
                if (count < 0) break;
                if (count == 0) throw new IOException("Document stopped responding.");
                size += count;
            }
            boolean more = r.read() != -1;
            int next = offset + size;
            return new DocumentPage(new String(chars, 0, size), next, more && next < LIMIT, more && next >= LIMIT);
        }
    }

    static void show(Activity owner, String title, String asset) {
        page(owner, title, asset, new ArrayList<>(List.of(0)), 0);
    }

    private static void page(Activity owner, String title, String asset, ArrayList<Integer> starts, int index) {
        new Thread(() -> {
            DocumentPage found = null;
            try { found = read(owner.getAssets(), asset, starts.get(index)); }
            catch (IOException | RuntimeException unavailable) { /* Explain missing bundled notices rather than fetch. */ }
            DocumentPage document = found;
            owner.runOnUiThread(() -> {
                if (owner.isFinishing() || owner.isDestroyed()) return;
                if (document == null) {
                    new ReviewSheet.Builder(owner).setTitle(title)
                            .setView(AboutPresentationUi.notice(owner,"Document unavailable","This document is not available in the installed package. Use the project source links when online."))
                            .setPositiveButton("Close", null).show();
                    return;
                }
                var dialog = new ReviewSheet.Builder(owner).setTitle(title + (index > 0 || document.more() ? " - part " + (index + 1) : ""))
                        .setView(AboutPresentationUi.document(owner,index+1,document.text() + (document.limited() ? "\n\nDisplay limit reached. See the complete bundled license in the package." : "")))
                        .setNegativeButton("Close", null);
                if (index > 0) dialog.setNeutralButton("Previous", (d, w) -> page(owner, title, asset, starts, index - 1));
                if (document.more()) dialog.setPositiveButton("Next", (d, w) -> {
                    if (starts.size() == index + 1) starts.add(document.next());
                    page(owner, title, asset, starts, index + 1);
                });
                dialog.show();
            });
        }, "vita-about-document").start();
    }

    static void showLicenses(Activity owner) {
        new Thread(() -> {
            List<String> paths = licenses(owner.getAssets());
            owner.runOnUiThread(() -> {
                if (owner.isFinishing() || owner.isDestroyed()) return;
                if (paths.isEmpty()) {
                    new ReviewSheet.Builder(owner).setTitle("Component licenses")
                            .setView(AboutPresentationUi.notice(owner,"No files found","No component-license files were found in this installed package. A launcher-only developer build can omit the native toolkit."))
                            .setPositiveButton("Close", null).show();
                    return;
                }
                String[] names = paths.stream().map(p -> p.substring("licenses/".length())).toArray(String[]::new);
                var adapter = new ArrayAdapter<String>(owner,android.R.layout.simple_list_item_1,names) {
                    @Override public View getView(int position, View recycled, ViewGroup parent) {
                        View row=super.getView(position,recycled,parent);
                        if(row instanceof TextView text){
                            text.setTextSize(DiagnosticPresentationUi.textSp(owner,16));
                            text.setSingleLine(false);text.setEllipsize(null);
                            text.setMinHeight(DiagnosticPresentationUi.dp(owner,53));
                            text.setPadding(DiagnosticPresentationUi.dp(owner,16),DiagnosticPresentationUi.dp(owner,10),
                                    DiagnosticPresentationUi.dp(owner,16),DiagnosticPresentationUi.dp(owner,10));
                        }
                        return row;
                    }
                };
                new ReviewSheet.Builder(owner).setTitle("Packaged component licenses")
                        .setAdapter(adapter, (d, which) -> show(owner, names[which], paths.get(which)))
                        .setPositiveButton("Close", null).show();
            });
        }, "vita-license-index").start();
    }
}
