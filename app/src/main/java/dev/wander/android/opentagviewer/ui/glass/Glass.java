package dev.wander.android.opentagviewer.ui.glass;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import dev.wander.android.opentagviewer.R;

/**
 * What a frosted panel is painted with: the blurred map behind it, a tint, and a rim that is
 * brighter at the top. Shared by the panels ({@link GlassDrawable}) and by the shape one of them
 * takes on its way somewhere ({@link GlassBlob}), which have to look like the same glass.
 */
final class Glass {
    final float rim;
    private final View view;
    private final int[] plain;
    private final int[] through;
    private final int rimTop;
    private final int rimBottom;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint tint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF light = new RectF();
    private final Matrix matrix = new Matrix();
    private final int[] here = new int[2];
    private final int[] there = new int[2];
    @Nullable private Bitmap picture;
    @Nullable private BitmapShader shader;
    private boolean lit;

    /** @param view what is drawn on, whose place in the window says which bit of map is behind it */
    Glass(final View view) {
        final Context context = view.getContext();
        this.view = view;
        this.rim = context.getResources().getDisplayMetrics().density;
        this.plain = colours(context, R.color.glass_top, R.color.glass_mid, R.color.glass_bottom);
        this.through = colours(context, R.color.glass_blur_top, R.color.glass_blur_mid, R.color.glass_blur_bottom);
        this.rimTop = ContextCompat.getColor(context, R.color.glass_stroke_top);
        this.rimBottom = ContextCompat.getColor(context, R.color.glass_stroke_bottom);
        this.edge.setStyle(Paint.Style.STROKE);
        this.edge.setStrokeWidth(this.rim);
        this.edge.setStrokeJoin(Paint.Join.ROUND);
    }

    private static int[] colours(final Context context, final int... ids) {
        final int[] out = new int[ids.length];
        for (int i = 0; i < ids.length; i++) {
            out[i] = ContextCompat.getColor(context, ids[i]);
        }
        return out;
    }

    /** To be called before drawing anything, every time: the map or the view may have moved. */
    void look(@Nullable final GlassBackdrop backdrop) {
        final Bitmap now = backdrop == null ? null : backdrop.picture();
        if (now != this.picture) {
            if (now == null || this.picture == null) {
                this.lit = false;
            }
            this.picture = now;
            this.shader = now == null ? null
                    : new BitmapShader(now, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        }
        if (this.shader != null) {
            this.view.getLocationInWindow(this.here);
            backdrop.source().getLocationInWindow(this.there);
            this.matrix.setScale(GlassBackdrop.SHRINK, GlassBackdrop.SHRINK);
            this.matrix.postTranslate(this.there[0] - this.here[0], this.there[1] - this.here[1]);
            this.shader.setLocalMatrix(this.matrix);
            this.paint.setShader(this.shader);
        }
    }

    /** Which box the tint and the rim run from top to bottom of. */
    private void light(final RectF box) {
        if (this.lit && this.light.equals(box)) {
            return;
        }
        this.lit = true;
        this.light.set(box);
        this.tint.setShader(new LinearGradient(box.left, box.top, box.right, box.bottom,
                this.picture != null ? this.through : this.plain, null, Shader.TileMode.CLAMP));
        this.edge.setShader(new LinearGradient(0, box.top, 0, box.bottom,
                this.rimTop, this.rimBottom, Shader.TileMode.CLAMP));
    }

    void draw(final Canvas canvas, final RectF box, final float radius) {
        this.light(box);
        if (this.shader != null) {
            canvas.drawRoundRect(box, radius, radius, this.paint);
        }
        canvas.drawRoundRect(box, radius, radius, this.tint);
        canvas.drawRoundRect(box, radius, radius, this.edge);
    }

    void draw(final Canvas canvas, final Path shape, final RectF lightBox) {
        this.light(lightBox);
        if (this.shader != null) {
            canvas.drawPath(shape, this.paint);
        }
        canvas.drawPath(shape, this.tint);
        canvas.drawPath(shape, this.edge);
    }
}
