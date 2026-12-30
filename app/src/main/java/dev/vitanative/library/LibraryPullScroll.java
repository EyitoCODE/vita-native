package dev.vitanative.library;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.ScrollView;

/** Pull only from the top, with a vertical single-finger drag; ordinary tile/rail gestures stay native. */
final class LibraryPullScroll extends ScrollView {
    private final Runnable refresh;
    private final float slop, threshold;
    private final android.text.TextPaint paint = new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final int panel, text;
    private float x, y, distance;
    private long start;
    private boolean candidate, pulling, consumeUntilUp;

    LibraryPullScroll(Context context, Runnable refresh, int panel, int text) {
        super(context);
        this.refresh = refresh;
        this.panel = panel; this.text = text;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        threshold = Math.max(slop * 2, 64 * getResources().getDisplayMetrics().density);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) consumeUntilUp = false;
        if (consumeUntilUp) {
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) consumeUntilUp = false;
            return true;
        }
        if (action == MotionEvent.ACTION_DOWN) {
            candidate = !canScrollVertically(-1) && event.getPointerCount() == 1;
            pulling = false; distance = 0; x = event.getX(); y = event.getY(); start = event.getEventTime();
        } else if (event.getPointerCount() > 1 || action == MotionEvent.ACTION_POINTER_DOWN) {
            candidate = false;
            if (pulling) { pulling = false; consumeUntilUp = true; distance = 0; invalidate(); return true; }
        } else if (action == MotionEvent.ACTION_MOVE && (candidate || pulling)) {
            float dx = event.getX() - x, dy = event.getY() - y;
            if (!pulling) {
                if (dy < -slop || Math.abs(dx) > slop && Math.abs(dx) >= Math.abs(dy)
                        || event.getEventTime() - start > ViewConfiguration.getLongPressTimeout()) candidate = false;
                else if (LibraryRefreshPolicy.pull(dx, dy, slop)) {
                    pulling = true;
                    MotionEvent cancel = MotionEvent.obtain(event);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    super.dispatchTouchEvent(cancel);
                    cancel.recycle();
                }
            }
            if (pulling) { distance = Math.max(0, dy); invalidate(); return true; }
        } else if (pulling && (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL)) {
            boolean trigger = action == MotionEvent.ACTION_UP && distance >= threshold;
            pulling = candidate = false; distance = 0; invalidate();
            if (trigger) refresh.run();
            return true;
        } else if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_UP) candidate = false;
        boolean handled = super.dispatchTouchEvent(event);
        return handled || action == MotionEvent.ACTION_DOWN && candidate;
    }

    @Override public void onDrawForeground(Canvas canvas) {
        super.onDrawForeground(canvas);
        if (!pulling) return;
        float dp = getResources().getDisplayMetrics().density;
        String label = getResources().getString(distance >= threshold
                ? R.string.library_release_refresh : R.string.library_pull_refresh);
        paint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        paint.setTextSize(13 * getResources().getDisplayMetrics().scaledDensity);
        float available = getWidth() - 40 * dp;
        if (available <= 0) return;
        label = android.text.TextUtils.ellipsize(label, paint, available,
                android.text.TextUtils.TruncateAt.END).toString();
        float half = Math.min(getWidth() / 2f - 4 * dp, paint.measureText(label) / 2 + 16 * dp);
        float center = getWidth() / 2f;
        paint.setColor(panel);
        canvas.drawRoundRect(center - half, 4 * dp, center + half, 38 * dp, 10 * dp, 10 * dp, paint);
        paint.setColor(text);
        paint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(label, center, 25 * dp, paint);
    }
}
