package dev.wander.android.opentagviewer.ui.glass;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.ViewTreeObserver;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * A small, blurred picture of the map, for {@link GlassDrawable} panels to show through.
 *
 * <p>Android blurs what is behind a <i>window</i>, not what is behind a view in the same one, so
 * the map is drawn into a bitmap a sixteenth of its size and blurred there: at that size it costs
 * a few milliseconds, and scaling it back up is most of the blur.
 *
 * <p><b>Redrawn only when the map changed, at most {@link #EVERY_MS} apart.</b> The hook is the
 * window's pre-draw, which the panels redrawing themselves also triggers; comparing the new
 * picture with the last one is what stops that from going round for ever.
 *
 * <p><b>Any failure turns it off for good</b> and the panels fall back to being nearly opaque:
 * it is decoration, and must never be the reason the map screen fails.
 */
public final class GlassBackdrop implements ViewTreeObserver.OnPreDrawListener {
    private static final String TAG = GlassBackdrop.class.getSimpleName();
    static final int SHRINK = 16;
    private static final long EVERY_MS = 66;

    private final View source;
    private final List<View> panels = new ArrayList<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable late = this::refresh;

    /** What the panels show; replaced, never written to. */
    @Nullable private Bitmap picture;
    @Nullable private Bitmap work;
    private int[] pixels;
    private int[] scratch;
    private int[] last;
    private long lastAt;
    private boolean broken;
    private boolean drawing;

    public GlassBackdrop(final View source) {
        this.source = source;
        source.getViewTreeObserver().addOnPreDrawListener(this);
    }

    public void stop() {
        this.handler.removeCallbacks(this.late);
        this.source.getViewTreeObserver().removeOnPreDrawListener(this);
        this.panels.clear();
    }

    void add(final View panel) {
        if (!this.panels.contains(panel)) {
            this.panels.add(panel);
        }
    }

    /** For a panel that moved without being redrawn, such as a card scrolled sideways. */
    public void panelsMoved() {
        for (final View panel : this.panels) {
            panel.invalidate();
        }
    }

    View source() {
        return this.source;
    }

    @Nullable
    Bitmap picture() {
        return this.broken ? null : this.picture;
    }

    @Override
    public boolean onPreDraw() {
        if (!this.broken && !this.drawing) {
            final long wait = this.lastAt + EVERY_MS - SystemClock.uptimeMillis();
            this.handler.removeCallbacks(this.late);
            if (wait <= 0) {
                this.refresh();
            } else {
                this.handler.postDelayed(this.late, wait);
            }
        }
        return true;
    }

    void refresh() {
        final int width = this.source.getWidth() / SHRINK;
        final int height = this.source.getHeight() / SHRINK;
        if (this.broken || width < 4 || height < 4) {
            return;
        }
        this.lastAt = SystemClock.uptimeMillis();
        this.drawing = true;
        try {
            if (this.work == null || this.work.getWidth() != width || this.work.getHeight() != height) {
                this.work = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                this.pixels = new int[width * height];
                this.scratch = new int[width * height];
                this.last = null;
            }
            this.work.eraseColor(0xFF15161B);
            final Canvas canvas = new Canvas(this.work);
            canvas.scale(1f / SHRINK, 1f / SHRINK);
            this.source.draw(canvas);
            this.work.getPixels(this.pixels, 0, width, 0, 0, width, height);
            if (this.last != null && Arrays.equals(this.pixels, this.last)) {
                return;
            }
            this.last = this.pixels.clone();
            BoxBlur.blur(this.pixels, this.scratch, width, height, 1);
            BoxBlur.blur(this.pixels, this.scratch, width, height, 1);
            // A new bitmap each time: the render thread may still be drawing the last one
            this.picture = Bitmap.createBitmap(this.pixels, width, height, Bitmap.Config.ARGB_8888);
            this.panelsMoved();
        } catch (final RuntimeException | OutOfMemoryError e) {
            Log.w(TAG, "The map cannot be drawn behind the panels; leaving them plain", e);
            this.broken = true;
            this.panelsMoved();
        } finally {
            this.drawing = false;
        }
    }
}
