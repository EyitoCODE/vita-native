package dev.vitanative.library;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;

/** Locally drawn typographic placeholder, not official cover art. Constant memory per drawable. */
final class TitleCoverDrawable extends Drawable {
    private static final int W = 256, H = 320;
    private final Drawable illustration;
    private final TextPaint titlePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final StaticLayout titleLayout;

    TitleCoverDrawable(Game game) {
        this(game, TitleArtworkSpec.from(game.name(), game.titleId()).palette());
    }

    TitleCoverDrawable(Game game, int position) {
        var spec = TitleArtworkSpec.from(LibraryPresentation.visibleName(game.name()), game.titleId());
        illustration = ReviewIcons.sky(Math.floorMod(position, 6));
        illustration.setBounds(0, 0, W, H);
        String title = spec.title().toUpperCase(java.util.Locale.ROOT);
        titlePaint.setTypeface(Typeface.create(Typeface.DEFAULT, 900, false));
        titlePaint.setTextSize(W * .11f);
        titlePaint.setTextSkewX(-.12f);
        titlePaint.setLetterSpacing(-.025f);
        titlePaint.setColor(0xffffffff);
        titlePaint.setShadowLayer(4f, 0f, 1f, 0x9906102f);
        int width = Math.round(W * .91f);
        float measured = titlePaint.measureText(title);
        if (measured > width)
            titlePaint.setTextSize(Math.max(18f, titlePaint.getTextSize() * width / measured));
        titleLayout = StaticLayout.Builder.obtain(title, 0, title.length(), titlePaint, width)
                .setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(false)
                .setEllipsize(TextUtils.TruncateAt.END).setMaxLines(3).build();
    }

    @Override public void draw(Canvas canvas) {
        var rect = getBounds();
        if (rect.isEmpty()) return;
        int save = canvas.save();
        try {
            canvas.translate(rect.left, rect.top);
            canvas.scale(rect.width() / (float) W, rect.height() / (float) H);
            illustration.draw(canvas);
            canvas.translate((W - titleLayout.getWidth()) / 2f, H * .93f - titleLayout.getHeight());
            titleLayout.draw(canvas);
        } finally {
            canvas.restoreToCount(save);
        }
    }

    @Override public int getIntrinsicWidth() { return W; }
    @Override public int getIntrinsicHeight() { return H; }
    @Override public void setAlpha(int value) {
        illustration.setAlpha(value);
        titlePaint.setAlpha(value);
        invalidateSelf();
    }
    @Override public void setColorFilter(ColorFilter value) {
        illustration.setColorFilter(value);
        titlePaint.setColorFilter(value);
        invalidateSelf();
    }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
