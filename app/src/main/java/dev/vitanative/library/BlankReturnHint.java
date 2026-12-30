package dev.vitanative.library;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.View;
import android.view.WindowInsets;

/** One dim label moving within the safe OLED area. Time-based, not frame-based. */
final class BlankReturnHint extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final long origin = SystemClock.elapsedRealtime();
    private android.graphics.Insets safeInsets = android.graphics.Insets.NONE;
    private final java.util.function.BooleanSupplier reducedMotion;

    BlankReturnHint(Activity activity,java.util.function.BooleanSupplier reducedMotion) {
        super(activity);
        this.reducedMotion=reducedMotion;
        setBackgroundColor(android.graphics.Color.BLACK);
        setOnApplyWindowInsetsListener((v,insets)->{
            safeInsets=insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            invalidate();
            return insets;
        });
    }
    boolean motionAllowed() { return ValueAnimator.areAnimatorsEnabled() && !reducedMotion.getAsBoolean(); }
    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float density = getResources().getDisplayMetrics().density;
        float margin = 8 * density;
        float left = safeInsets.left + margin, right = getWidth() - safeInsets.right - margin;
        float top = safeInsets.top + margin, bottom = getHeight() - safeInsets.bottom - margin;
        if (!(right > left && bottom > top)) return;
        String label = getResources().getString(R.string.build_blank_return_hint);
        paint.setColor(0xffb5c4dc);
        paint.setTextSize(15 * getResources().getDisplayMetrics().scaledDensity);
        float width = paint.measureText(label);
        Paint.FontMetrics fm = paint.getFontMetrics();
        float height = fm.descent - fm.ascent;
        float scale = Math.min(1, Math.min((right-left)/Math.max(1,width), (bottom-top)/Math.max(1,height)));
        paint.setTextSize(paint.getTextSize() * scale);
        fm = paint.getFontMetrics();
        width = Math.min(right-left, paint.measureText(label));
        height = Math.min(bottom-top, fm.descent-fm.ascent);
        boolean moving = motionAllowed();
        double elapsed = Math.max(0L, SystemClock.elapsedRealtime()-origin)/1000.0;
        float x = BlankScreenMotion.position(left,right,width,elapsed,26*density,0.50,moving);
        float y = BlankScreenMotion.position(top,bottom,height,elapsed,19*density,0.50,moving);
        int save = canvas.save();
        canvas.clipRect(left,top,right,bottom);
        canvas.drawText(label,x,y-fm.ascent,paint);
        canvas.restoreToCount(save);
    }
}

