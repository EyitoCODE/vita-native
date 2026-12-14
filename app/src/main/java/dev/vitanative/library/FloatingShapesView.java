package dev.vitanative.library;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

import java.util.Random;

/**
 * The launcher backdrop: a deep blue gradient with outlined triangles, circles, crosses and squares drifting upward.
 * Shapes rise at depth-scaled speeds, sway and turn slowly, and wrap from top to bottom. Every screen shares one
 * clock, so the motion continues across page changes. The view draws about 30 frames a second while visible,
 * stops when hidden, and stays still when Android animations are off.
 */
final class FloatingShapesView extends View {
    private static final int TRIANGLE = 0, CIRCLE = 1, CROSS = 2, SQUARE = 3;
    private static final int[] TINTS = {0xFF87E0FF, 0xFF6FA8FF, 0xFFB9D4FF, 0xFF4F8BE0};
    private static final long FRAME_MS = 33;

    private final Paint fill = new Paint();
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final float density;
    private final boolean animate;
    // One clock for the whole app: pages are rebuilt on every change, and the shapes keep drifting across them.
    private static final long START = SystemClock.uptimeMillis();
    private Shape[] shapes = new Shape[0];
    private boolean visible;

    private static final class Shape {
        int type, color;
        float x, y, size, speed, sway, phase, spin, angle, alpha;
    }

    FloatingShapesView(Context context, boolean animate) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        this.animate = animate;
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        fill.setShader(new LinearGradient(0, 0, w * 0.35f, h,
                new int[]{0xFF10295C, BrandColors.BACKGROUND, BrandColors.DEEP}, new float[]{0f, 0.55f, 1f},
                Shader.TileMode.CLAMP));
        float radius = Math.max(w, h) * 0.75f;
        glow.setShader(new RadialGradient(w * 0.85f, h * 0.05f, radius,
                new int[]{0x552A62C9, 0x00000000}, null, Shader.TileMode.CLAMP));
        // A fixed seed keeps the arrangement identical when the page is rebuilt.
        Random random = new Random(0x5649544AL);
        float area = (w / density) * (h / density);
        int count = Math.max(10, Math.min(28, Math.round(area / 15000f)));
        shapes = new Shape[count];
        for (int i = 0; i < count; i++) {
            Shape shape = new Shape();
            float depth = 0.35f + random.nextFloat() * 0.65f;   // far shapes are smaller, fainter and slower
            shape.type = i % 4;
            shape.color = TINTS[random.nextInt(TINTS.length)];
            shape.size = (14 + 40 * depth) * density;
            shape.x = random.nextFloat() * w;
            shape.y = random.nextFloat() * h;
            shape.speed = (5 + 13 * depth) * density;
            shape.sway = (6 + random.nextFloat() * 14) * density;
            shape.phase = random.nextFloat() * 6.283f;
            shape.spin = (random.nextFloat() * 2 - 1) * 9;
            shape.angle = random.nextFloat() * 360;
            shape.alpha = 0.05f + 0.13f * depth;
            shapes[i] = shape;
        }
    }

    @Override public void onVisibilityAggregated(boolean isVisible) {
        super.onVisibilityAggregated(isVisible);
        visible = isVisible;
        if (visible) invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        canvas.drawRect(0, 0, w, h, fill);
        canvas.drawRect(0, 0, w, h, glow);
        boolean moving = animate && ValueAnimator.areAnimatorsEnabled();
        float seconds = moving ? (SystemClock.uptimeMillis() - START) / 1000f : 0;
        for (Shape shape : shapes) {
            float span = h + shape.size * 2;
            float y = shape.y - shape.speed * seconds;
            y = ((y + shape.size) % span + span) % span - shape.size;
            float x = shape.x + (float) Math.sin(seconds * 0.35f + shape.phase) * shape.sway;
            stroke.setStrokeWidth(Math.max(1.5f * density, shape.size * 0.075f));
            stroke.setColor(shape.color);
            stroke.setAlpha(Math.round(255 * shape.alpha));
            canvas.save();
            canvas.translate(x, y);
            canvas.rotate(shape.angle + shape.spin * seconds);
            drawShape(canvas, shape.type, shape.size / 2);
            canvas.restore();
        }
        if (moving && visible) postInvalidateDelayed(FRAME_MS);
    }

    private void drawShape(Canvas canvas, int type, float r) {
        switch (type) {
            case TRIANGLE -> {
                path.reset();
                path.moveTo(0, -r);
                path.lineTo(r * 0.866f, r * 0.5f);
                path.lineTo(-r * 0.866f, r * 0.5f);
                path.close();
                canvas.drawPath(path, stroke);
            }
            case CIRCLE -> canvas.drawCircle(0, 0, r * 0.85f, stroke);
            case CROSS -> {
                float a = r * 0.75f;
                canvas.drawLine(-a, -a, a, a, stroke);
                canvas.drawLine(-a, a, a, -a, stroke);
            }
            case SQUARE -> {
                float a = r * 0.72f;
                canvas.drawRoundRect(-a, -a, a, a, r * 0.08f, r * 0.08f, stroke);
            }
            default -> { }
        }
    }
}
