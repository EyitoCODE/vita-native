package dev.vitanative.library;

import android.animation.ObjectAnimator;
import android.content.Context;
import android.view.MotionEvent;
import android.widget.HorizontalScrollView;

/** Timing for launcher-owned programmatic rail movement; direct gestures stay native. */
final class LauncherRail extends HorizontalScrollView {
    private ObjectAnimator movement;

    LauncherRail(Context context) { super(context); }

    void scrollToTimed(int x, int durationMs) {
        cancelMovement();
        int range = Math.max(0, getChildCount() == 0 ? 0
                : getChildAt(0).getWidth() - getWidth() + getPaddingLeft() + getPaddingRight());
        int target = Math.max(0, Math.min(x, range));
        if (durationMs <= 0 || !isAttachedToWindow() || target == getScrollX()) {
            scrollTo(target, 0);
            return;
        }
        movement = ObjectAnimator.ofInt(this, "scrollX", getScrollX(), target);
        movement.setDuration(durationMs);
        movement.start();
    }

    private void cancelMovement() {
        if (movement != null) {
            movement.cancel();
            movement = null;
        }
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) cancelMovement();
        return super.dispatchTouchEvent(event);
    }

    @Override protected void onDetachedFromWindow() {
        cancelMovement();
        super.onDetachedFromWindow();
    }
}
