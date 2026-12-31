package app.laftel.extension.shared;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;

/** The dark round face of the patches' floating buttons, with a white glyph on it. */
public abstract class RoundIcon extends Drawable {

    protected final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    protected final float density;
    private int alpha = 255;

    protected RoundIcon(float density) {
        this.density = density;
    }

    /** Draws the glyph around (cx, cy). Set colors with {@link #color}. */
    protected abstract void drawGlyph(Canvas canvas, float cx, float cy);

    /** The paint's color, with the drawable's own alpha applied. */
    protected final void color(int color) {
        paint.setColor(color);
        paint.setAlpha(Math.round(paint.getAlpha() * alpha / 255f));
    }

    @Override
    protected boolean onStateChange(int[] state) {
        invalidateSelf();
        return true;
    }

    @Override
    public boolean isStateful() {
        return true;
    }

    @Override
    public void draw(Canvas canvas) {
        android.graphics.Rect b = getBounds();
        float cx = b.exactCenterX();
        float cy = b.exactCenterY();
        float radius = Math.min(b.width(), b.height()) / 2f;
        boolean pressed = false;
        for (int s : getState()) if (s == android.R.attr.state_pressed) pressed = true;
        paint.setStyle(Paint.Style.FILL);
        color(pressed ? 0xCC816BFF : 0x99000000);
        canvas.drawCircle(cx, cy, radius, paint);
        // A light ring: the dark circle alone is invisible on a black picture (bm-1 D2).
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.5f * density);
        color(0x80FFFFFF);
        canvas.drawCircle(cx, cy, radius - 0.75f * density, paint);
        paint.setStyle(Paint.Style.FILL);
        drawGlyph(canvas, cx, cy);
    }

    @Override
    public void setAlpha(int alpha) {
        this.alpha = alpha;
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter filter) {
        paint.setColorFilter(filter);
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
