package org.wiringworkbench.android;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;

/**
 * Shapes of the high-speed train livery (inspiration only, no marks of any maker): a copper speed stripe with a
 * slanted end under the graphite window band and the slanted tab marker. Drawn on the canvas, so one drawable
 * fits any width. The main button is a plain plate (ISA-101: no decoration on controls).
 */
final class Livery extends Drawable {
    static final int STRIPE = 0, SLANT = 2;
    private final int kind, color;
    private final float unit;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    /** @param unit one dp in pixels */
    Livery(int kind, int color, float unit) { this.kind = kind; this.color = color; this.unit = unit; }

    @Override public void draw(Canvas c) {
        float l = getBounds().left, t = getBounds().top, r = getBounds().right, b = getBounds().bottom, w = r - l, h = b - t;
        paint.setColor(color); paint.setAlpha(255); path.reset();
        if (kind == STRIPE) {
            // bottom edge: a 3dp band to 42% of the width cut at 45°, then a 1dp line on to 70%, also cut
            float band = 3 * unit, thin = unit;
            path.moveTo(l, b - band); path.lineTo(l + w * 0.42f, b - band); path.lineTo(l + w * 0.42f + band, b); path.lineTo(l, b); path.close();
            path.moveTo(l + w * 0.42f + 4 * unit, b - thin); path.lineTo(l + w * 0.70f, b - thin); path.lineTo(l + w * 0.70f + thin, b); path.lineTo(l + w * 0.42f + 4 * unit + thin, b); path.close();
            c.drawPath(path, paint);
        } else {
            // indicator: a parallelogram, both ends cut like the stripe
            float s = Math.min(h, w / 4);
            path.moveTo(l + s, t); path.lineTo(r, t); path.lineTo(r - s, b); path.lineTo(l, b); path.close();
            c.drawPath(path, paint);
        }
    }

    @Override public void setAlpha(int alpha) { }
    @Override public void setColorFilter(ColorFilter filter) { }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
