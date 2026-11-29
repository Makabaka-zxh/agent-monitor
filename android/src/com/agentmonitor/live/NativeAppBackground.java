package com.agentmonitor.live;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/** Single still image with a balanced atmospheric veil that keeps daily landscapes vivid and text legible. */
public final class NativeAppBackground extends Drawable {
    private final int base;
    private final boolean dark;
    private final Bitmap image;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint veilPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF target = new RectF();
    private LinearGradient veilGradient;
    private int lastHeight = -1;

    public NativeAppBackground(int base, boolean dark, Bitmap image) {
        this.base = base;
        this.dark = dark;
        this.image = image;
    }

    @Override public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        canvas.drawColor(base);
        if (image == null || image.isRecycled() || image.getWidth() <= 0 || image.getHeight() <= 0
                || bounds.width() <= 0 || bounds.height() <= 0) return;
        float scale = Math.max((float) bounds.width() / image.getWidth(), (float) bounds.height() / image.getHeight());
        float w = image.getWidth() * scale, h = image.getHeight() * scale;
        float x = bounds.exactCenterX() - w / 2f, y = bounds.exactCenterY() - h / 2f;
        target.set(x, y, x + w, y + h);
        if (bounds.height() != lastHeight || veilGradient == null) {
            lastHeight = bounds.height();
            int rgb = base & 0x00ffffff;
            int topVeil = (dark ? 0x62000000 : 0x68000000) | rgb;
            int midVeil = (dark ? 0x38000000 : 0x42000000) | rgb;
            int botVeil = (dark ? 0x58000000 : 0x5C000000) | rgb;
            veilGradient = new LinearGradient(0, bounds.top, 0, bounds.bottom,
                    new int[]{topVeil, midVeil, botVeil},
                    new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
            veilPaint.setShader(veilGradient);
        }
        int saved = canvas.save();
        canvas.clipRect(bounds);
        canvas.drawBitmap(image, null, target, paint);
        canvas.drawRect(bounds, veilPaint);
        canvas.restoreToCount(saved);
    }

    @Override public void setAlpha(int alpha) { }
    @Override public void setColorFilter(ColorFilter filter) { }
    @Override public int getOpacity() { return PixelFormat.OPAQUE; }
}
