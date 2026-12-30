package dev.vitanative.library;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;

/** An app-only OLED blackout. Never locks the device or changes system brightness. */
public final class BuildBlankScreenActivity extends Activity {
    private static final String TITLE = "active_title";
    private final Handler main = new Handler(Looper.getMainLooper());
    private String titleId;
    private BlankReturnHint hint;
    private boolean hintRunning, reducedMotion;
    private final Runnable animate = new Runnable() {
        @Override public void run() {
            if (!hintRunning || hint == null || isFinishing()) return;
            hint.invalidate();
            if (hint.motionAllowed()) hint.postOnAnimation(this);
        }
    };
    private final Runnable check = new Runnable() {
        @Override public void run() {
            if (isFinishing()) return;
            if (!AndroidBuildService.keepBuildScreenBlank(titleId)) {
                finish();
                return;
            }
            main.postDelayed(this, 500);
        }
    };

    static void open(Activity owner, String titleId) {
        if (owner.isFinishing() || owner.isDestroyed()
                || !AndroidBuildService.hasActiveBuildForScreen(titleId)) return;
        owner.startActivity(new Intent(owner, BuildBlankScreenActivity.class).putExtra(TITLE, titleId));
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        titleId = getIntent().getStringExtra(TITLE);
        if (!AndroidBuildService.hasActiveBuildForScreen(titleId)) {
            finish();
            return;
        }
        var window = getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        var attributes = window.getAttributes();
        attributes.screenBrightness = BlankScreenMotion.WINDOW_BRIGHTNESS;
        window.setAttributes(attributes);
        window.setDecorFitsSystemWindows(false);
        var black = new BlankReturnHint(this,()->reducedMotion);
        hint = black;
        black.setContentDescription(getString(R.string.build_restore_screen));
        black.setOnClickListener(view -> finish());
        black.setFocusable(true);
        black.requestFocus();
        setContentView(black);
        black.requestApplyInsets();
        hideBars();
    }

    // Vsync keeps the reflection continuous on high-refresh handheld panels.
    private void startHint() {
        if (!hintRunning || !hasWindowFocus() || isFinishing()) return;
        if(hint!=null)hint.removeCallbacks(animate);
        animate.run();
    }

    @Override protected void onResume() {
        super.onResume();
        reducedMotion = LibraryAccessibility.restore(new UserProfiles(this).settings().getAll()).reducedMotion();
        hintRunning = true;
        startHint();
    }

    @Override protected void onPause() {
        hintRunning = false;
        if(hint!=null)hint.removeCallbacks(animate);
        super.onPause();
    }

    private void hideBars() {
        var controller = getWindow().getInsetsController();
        if (controller == null) return;
        controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        controller.hide(WindowInsets.Type.systemBars());
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused && !isFinishing()) { hideBars(); startHint(); }
        else if(hint!=null)hint.removeCallbacks(animate);
    }

    @Override protected void onStart() {
        super.onStart();
        check.run();
    }

    @Override protected void onStop() {
        main.removeCallbacks(check);
        hintRunning = false;
        if(hint!=null)hint.removeCallbacks(animate);
        // Don't return from Home, Recents or a screen lock to a seemingly dead app.
        if (!isFinishing()) finish();
        super.onStop();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        // Keep OS-owned keys (power, volume, Back) working normally.
        if (event.isSystem()) return super.dispatchKeyEvent(event);
        if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) finish();
        return true;
    }
}
