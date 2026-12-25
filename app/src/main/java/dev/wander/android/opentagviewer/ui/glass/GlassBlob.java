package dev.wander.android.opentagviewer.ui.glass;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.List;

/**
 * Glass in a shape no single view has: two panels running into one another. Behind the panels it
 * stands in for, whose own glass is off meanwhile ({@link GlassDrawable#lend}), and drawing
 * nothing the rest of the time.
 */
public final class GlassBlob extends View {
    private static final int MOST = 2;

    private final Glass glass;
    private final Path[] shapes = {new Path(), new Path()};
    private final RectF[] lights = {new RectF(), new RectF()};
    private int count;
    @Nullable private GlassBackdrop backdrop;

    @Nullable private View icon;
    private float iconX;
    private float iconY;
    private float iconScale;
    private float iconAlpha;

    public GlassBlob(final Context context, @Nullable final AttributeSet attrs) {
        super(context, attrs);
        this.glass = new Glass(this);
    }

    public void setBackdrop(@Nullable final GlassBackdrop behind) {
        this.backdrop = behind;
        if (behind != null) {
            behind.add(this);
        }
        this.invalidate();
    }

    /** Whether there is anything to see. */
    public boolean isDrawing() {
        return this.count > 0;
    }

    public void clear() {
        if (this.count > 0) {
            this.count = 0;
            this.icon = null;
            this.invalidate();
        }
    }

    /** @param light the box the tint and the rim run from top to bottom of */
    public void addRoundRect(final RectF box, final float radius, final RectF light) {
        this.nextShape(light).addRoundRect(box, radius, radius, Path.Direction.CW);
    }

    /** @param loops closed outlines, x, y, x, y… */
    public void addOutline(final List<float[]> loops, final RectF light) {
        final Path path = this.nextShape(light);
        for (final float[] loop : loops) {
            // Curved through the middle of each side, with the points themselves as the pull
            final int size = loop.length;
            path.moveTo((loop[size - 2] + loop[0]) / 2, (loop[size - 1] + loop[1]) / 2);
            for (int i = 0; i < size; i += 2) {
                final int then = (i + 2) % size;
                path.quadTo(loop[i], loop[i + 1],
                        (loop[i] + loop[then]) / 2, (loop[i + 1] + loop[then + 1]) / 2);
            }
            path.close();
        }
    }

    /** A view from one of the panels, drawn here, centred on this point, instead of where it is. */
    public void setIcon(final View view, final float x, final float y, final float scale, final float alpha) {
        this.icon = view;
        this.iconX = x;
        this.iconY = y;
        this.iconScale = scale;
        this.iconAlpha = alpha;
    }

    private Path nextShape(final RectF light) {
        if (this.count == MOST) {
            throw new IllegalStateException("clear() first");
        }
        this.lights[this.count].set(light);
        final Path path = this.shapes[this.count++];
        path.rewind();
        this.invalidate();
        return path;
    }

    @Override
    protected void onDraw(@NonNull final Canvas canvas) {
        if (this.count == 0) {
            return;
        }
        this.glass.look(this.backdrop);
        for (int i = 0; i < this.count; i++) {
            this.glass.draw(canvas, this.shapes[i], this.lights[i]);
        }
        if (this.icon != null && this.iconAlpha > 0) {
            final float w = this.icon.getWidth();
            final float h = this.icon.getHeight();
            final int saved = canvas.save();
            canvas.translate(this.iconX, this.iconY);
            canvas.scale(this.iconScale, this.iconScale);
            canvas.translate(-w / 2, -h / 2);
            if (this.iconAlpha < 1) {
                canvas.saveLayerAlpha(0, 0, w, h, Math.round(this.iconAlpha * 255));
            }
            this.icon.draw(canvas);
            canvas.restoreToCount(saved);
        }
    }
}
