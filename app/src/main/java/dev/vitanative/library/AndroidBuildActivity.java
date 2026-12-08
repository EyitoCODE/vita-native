package dev.vitanative.library;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public final class AndroidBuildActivity extends Activity {
    private static final int GAME = 1;
    private static final int FIRMWARE = 2;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable update = new Runnable() {
        @Override public void run() {
            renderState();
            handler.postDelayed(this, 700);
        }
    };
    private HostedBuild target;
    private Uri game;
    private Uri firmware;
    private Button gameButton;
    private Button firmwareButton;
    private Button buildButton;
    private TextView status;
    private boolean starting;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        target = new HostedBuild(this);
        if (saved != null) {
            game = saved.getParcelable("game", Uri.class);
            firmware = saved.getParcelable("firmware", Uri.class);
        }
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(20 * getResources().getDisplayMetrics().density);
        page.setPadding(padding, padding, padding, padding);
        page.setBackgroundColor(Color.rgb(10, 24, 32));
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(page);
        setContentView(scroll);
        TextView title = text(page, "Build Muramasa Rebirth", 24);
        title.setAccessibilityHeading(true);
        text(page, "US 1.00 · PCSE00240", 15);
        gameButton = button(page, "Choose game ZIP", () -> pick(GAME));
        text(page, "Use the matching decrypted dump with eboot.bin.elf.", 14);
        firmwareButton = button(page, "Choose firmware ZIP", () -> pick(FIRMWARE));
        text(page, "Include libc, libfios2, libgxm_es4 and libgpu_es4 as decrypted .suprx.elf files.", 14);
        buildButton = button(page, "Build on this device", this::build);
        status = text(page, "", 15);
        renderState();
    }

    @Override protected void onResume() {
        super.onResume();
        handler.post(update);
    }

    @Override protected void onPause() {
        handler.removeCallbacks(update);
        super.onPause();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putParcelable("game", game);
        state.putParcelable("firmware", firmware);
        super.onSaveInstanceState(state);
    }

    private void pick(int request) {
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES,
                        new String[]{"application/zip", "application/x-zip-compressed", "application/octet-stream"}), request);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        if (request == GAME) game = data.getData();
        else if (request == FIRMWARE) firmware = data.getData();
        if (!AndroidBuildService.running) AndroidBuildService.state = "";
        renderState();
    }

    private void build() {
        if (target.ready()) {
            finish();
            return;
        }
        if (AndroidBuildService.running || firmware == null || (game == null && !target.hasData())) return;
        Intent intent = new Intent(this, AndroidBuildService.class)
                .putExtra("game", game).putExtra("firmware", firmware);
        ClipData permissions = ClipData.newRawUri("Firmware ZIP", firmware);
        if (game != null) permissions.addItem(new ClipData.Item(game));
        intent.setClipData(permissions);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            AndroidBuildService.state = "";
            starting = true;
            startForegroundService(intent);
        } catch (RuntimeException error) {
            starting = false;
            AndroidBuildService.state = "Android couldn't start the build service.";
        }
        renderState();
    }

    private void renderState() {
        boolean ready = target.ready();
        if (AndroidBuildService.running || !AndroidBuildService.state.isEmpty()) starting = false;
        boolean busy = starting || AndroidBuildService.running;
        boolean hasData = target.hasData();
        gameButton.setText(hasData ? "Game data ready" : game == null ? "Choose game ZIP" : "Game ZIP selected");
        firmwareButton.setText(firmware == null ? "Choose firmware ZIP" : "Firmware ZIP selected");
        gameButton.setEnabled(!ready && !busy && !hasData);
        firmwareButton.setEnabled(!ready && !busy);
        buildButton.setText(ready ? "Back to library" : "Build on this device");
        buildButton.setEnabled(ready || !busy && target.canBuild() && (hasData || game != null) && firmware != null);
        status.setText(ready ? "Build complete." : starting ? "Preparing the build…" : AndroidBuildService.state);
    }

    private TextView text(LinearLayout page, String value, float size) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(Color.rgb(239, 242, 240));
        page.addView(text);
        return text;
    }

    private Button button(LinearLayout page, String label, Runnable action) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(label);
        button.setOnClickListener(view -> action.run());
        page.addView(button, new LinearLayout.LayoutParams(-1, -2));
        return button;
    }
}
