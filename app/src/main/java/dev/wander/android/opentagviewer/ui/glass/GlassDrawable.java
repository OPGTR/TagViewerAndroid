package dev.wander.android.opentagviewer.ui.glass;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * A frosted-glass panel: the blurred map behind it, a tint, and a rim that is brighter at the top.
 *
 * <p>Set as a view's background over a map that has a {@link GlassBackdrop}; without one, or
 * before it has drawn, the tint alone is used and is nearly opaque, so text on it stays readable
 * either way. The same look with nothing behind it is {@code drawable/glass_panel}.
 */
public final class GlassDrawable extends Drawable {
    private final Glass glass;
    @Nullable private final GlassBackdrop backdrop;
    private final float radius;
    private final RectF box = new RectF();
    private boolean lent;

    /** @param radiusDp the corner radius; anything past half the height gives a pill or a circle */
    public static void on(final View panel, @Nullable final GlassBackdrop backdrop, final int radiusDp) {
        if (backdrop != null) {
            backdrop.add(panel);
        }
        panel.setBackground(new GlassDrawable(panel, backdrop, radiusDp));
    }

    /**
     * Leave this view's glass to a {@link GlassBlob} for as long as it is drawing it, or take it
     * back. Nothing happens to a view whose background is something else.
     */
    public static void lend(final View panel, final boolean lent) {
        if (panel.getBackground() instanceof GlassDrawable) {
            final GlassDrawable glass = (GlassDrawable) panel.getBackground();
            if (glass.lent != lent) {
                glass.lent = lent;
                glass.invalidateSelf();
            }
        }
    }

    private GlassDrawable(final View panel, @Nullable final GlassBackdrop backdrop, final int radiusDp) {
        this.glass = new Glass(panel);
        this.backdrop = backdrop;
        this.radius = radiusDp * panel.getResources().getDisplayMetrics().density;
    }

    @Override
    public void draw(@NonNull final Canvas canvas) {
        if (!this.lent) {
            this.glass.look(this.backdrop);
            this.glass.draw(canvas, this.box, this.cornerRadius());
        }
    }

    private float cornerRadius() {
        return Math.min(this.radius, Math.min(this.box.width(), this.box.height()) / 2f);
    }

    @Override
    protected void onBoundsChange(@NonNull final Rect bounds) {
        this.box.set(bounds);
        this.box.inset(this.glass.rim / 2, this.glass.rim / 2);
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
