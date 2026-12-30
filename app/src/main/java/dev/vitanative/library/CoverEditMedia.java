package dev.vitanative.library;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** Preview and final raster use the same transform. No original file is ever rewritten. */
final class CoverEditMedia {
    private CoverEditMedia() {}

    private static void draw(Canvas canvas, Bitmap source, CoverCrop crop, RectF dest) {
        var plan = crop.plan(source.getWidth(), source.getHeight());
        var transform = new Matrix();
        transform.setRotate(crop.turns() * 90f);
        var rotated = new RectF(0, 0, source.getWidth(), source.getHeight());
        transform.mapRect(rotated);
        transform.postTranslate(-rotated.left - plan.left(), -rotated.top - plan.top());
        transform.postScale(dest.width() / plan.width(), dest.height() / plan.height());
        transform.postTranslate(dest.left, dest.top);
        int save = canvas.save();
        try {
            canvas.clipRect(dest);
            canvas.drawBitmap(source, transform, new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG));
        } finally { canvas.restoreToCount(save); }
    }

    static Bitmap render(Bitmap source, CoverCrop crop) {
        var plan = crop.plan(source.getWidth(), source.getHeight());
        Bitmap result = Bitmap.createBitmap(plan.outputWidth(), plan.outputHeight(), Bitmap.Config.ARGB_8888);
        try {
            draw(new Canvas(result), source, crop, new RectF(0, 0, result.getWidth(), result.getHeight()));
            return result;
        } catch (RuntimeException failure) {
            result.recycle();
            throw failure;
        }
    }

    /** Draw the selected crop directly; does not allocate a new bitmap on every slider movement. */
    static final class Preview extends View {
        private final Bitmap source;
        private CoverCrop crop = CoverCrop.DEFAULT;
        private final Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
        Preview(Context context, Bitmap source, int outline) {
            super(context);
            this.source = source;
            border.setColor(outline);
            border.setStyle(Paint.Style.STROKE);
            border.setStrokeWidth(Math.max(1, getResources().getDisplayMetrics().density * 2));
            setFocusable(false);
        }
        void crop(CoverCrop draft) { crop = draft; invalidate(); }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (source.isRecycled() || getWidth() <= 2 || getHeight() <= 2) return;
            var plan = crop.plan(source.getWidth(), source.getHeight());
            float scale = Math.min((getWidth() - 2f) / plan.outputWidth(),
                    (getHeight() - 2f) / plan.outputHeight());
            float w = plan.outputWidth() * scale, h = plan.outputHeight() * scale;
            var dest = new RectF((getWidth()-w)/2, (getHeight()-h)/2, (getWidth()+w)/2, (getHeight()+h)/2);
            CoverEditMedia.draw(canvas, source, crop, dest);
            canvas.drawRect(dest, border);
        }
    }
}
