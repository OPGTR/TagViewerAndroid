package dev.wander.android.opentagviewer.ui.glass;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import dev.wander.android.opentagviewer.R;

/**
 * A frosted-glass panel: the blurred map behind it, a tint, and a rim that is brighter at the top.
 *
 * <p>Set as a view's background over a map that has a {@link GlassBackdrop}; without one, or
 * before it has drawn, the tint alone is used and is nearly opaque, so text on it stays readable
 * either way. The same look with nothing behind it is {@code drawable/glass_panel}.
 */
public final class GlassDrawable extends Drawable {
    private final View panel;
    @Nullable private final GlassBackdrop backdrop;
    private final float radius;
    private final float rim;
    private final int[] plain;
    private final int[] through;
    private final int rimTop;
    private final int rimBottom;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint tint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final Matrix matrix = new Matrix();
    private final int[] here = new int[2];
    private final int[] there = new int[2];
    @Nullable private Bitmap shaderOf;
    @Nullable private BitmapShader shader;
    private boolean tintedThrough;

    /** @param radiusDp the corner radius; anything past half the height gives a pill or a circle */
    public static void on(final View panel, @Nullable final GlassBackdrop backdrop, final int radiusDp) {
        if (backdrop != null) {
            backdrop.add(panel);
        }
        panel.setBackground(new GlassDrawable(panel, backdrop, radiusDp));
    }

    private GlassDrawable(final View panel, @Nullable final GlassBackdrop backdrop, final int radiusDp) {
        final Context context = panel.getContext();
        final float dp = context.getResources().getDisplayMetrics().density;
        this.panel = panel;
        this.backdrop = backdrop;
        this.radius = radiusDp * dp;
        this.rim = dp;
        this.plain = colours(context, R.color.glass_top, R.color.glass_mid, R.color.glass_bottom);
        this.through = colours(context, R.color.glass_blur_top, R.color.glass_blur_mid, R.color.glass_blur_bottom);
        this.rimTop = ContextCompat.getColor(context, R.color.glass_stroke_top);
        this.rimBottom = ContextCompat.getColor(context, R.color.glass_stroke_bottom);
        this.edge.setStyle(Paint.Style.STROKE);
        this.edge.setStrokeWidth(this.rim);
    }

    private static int[] colours(final Context context, final int... ids) {
        final int[] out = new int[ids.length];
        for (int i = 0; i < ids.length; i++) {
            out[i] = ContextCompat.getColor(context, ids[i]);
        }
        return out;
    }

    @Override
    public void draw(@NonNull final Canvas canvas) {
        final Bitmap picture = this.backdrop == null ? null : this.backdrop.picture();
        final float r = this.cornerRadius();
        if (picture != null) {
            if (this.shaderOf != picture || this.shader == null) {
                this.shader = new BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                this.shaderOf = picture;
            }
            this.panel.getLocationInWindow(this.here);
            this.backdrop.source().getLocationInWindow(this.there);
            this.matrix.setScale(GlassBackdrop.SHRINK, GlassBackdrop.SHRINK);
            this.matrix.postTranslate(this.there[0] - this.here[0], this.there[1] - this.here[1]);
            this.shader.setLocalMatrix(this.matrix);
            this.paint.setShader(this.shader);
            canvas.drawRoundRect(this.box, r, r, this.paint);
        }
        if (this.tint.getShader() == null || this.tintedThrough != (picture != null)) {
            this.tintedThrough = picture != null;
            this.tint.setShader(new LinearGradient(this.box.left, this.box.top, this.box.right, this.box.bottom,
                    this.tintedThrough ? this.through : this.plain, null, Shader.TileMode.CLAMP));
        }
        canvas.drawRoundRect(this.box, r, r, this.tint);
        canvas.drawRoundRect(this.box, r, r, this.edge);
    }

    private float cornerRadius() {
        return Math.min(this.radius, Math.min(this.box.width(), this.box.height()) / 2f);
    }

    @Override
    protected void onBoundsChange(@NonNull final Rect bounds) {
        this.box.set(bounds);
        this.box.inset(this.rim / 2, this.rim / 2);
        this.tint.setShader(null);
        this.edge.setShader(new LinearGradient(0, this.box.top, 0, this.box.bottom,
                this.rimTop, this.rimBottom, Shader.TileMode.CLAMP));
    }

    @Override
    public void getOutline(@NonNull final Outline outline) {
        // Shaped, for clipping a ripple - and with no alpha, because a shadow would show through
        outline.setRoundRect(this.getBounds(), this.cornerRadius());
        outline.setAlpha(0f);
    }

    @Override
    public void setAlpha(final int alpha) {
        // Always as designed
    }

    @Override
    public void setColorFilter(@Nullable final ColorFilter colorFilter) {
        // Always as designed
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
