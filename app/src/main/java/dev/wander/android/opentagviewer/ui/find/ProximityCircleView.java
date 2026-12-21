package dev.wander.android.opentagviewer.ui.find;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

/**
 * The circle on the Find screen: it grows and turns from grey to green as the signal gets
 * stronger, the way Apple's Find Nearby screen does.
 *
 * <p><b>The size it is told is the size it ends at, immediately.</b> {@link #setFraction} stores
 * the target before animating towards it, and {@link #getTargetFraction} reads that, so a test
 * can assert the state without waiting for an animator that, under instrumentation, may not run
 * at all (AGENTS.md: "animationsDisabled does not disable animations"). The animation only
 * decorates the journey there.
 */
public class ProximityCircleView extends View {

    static final int COLD = Color.rgb(120, 120, 128);
    static final int HOT = Color.rgb(52, 199, 89);

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);

    private float shownFraction = 0f;
    private float targetFraction = 0f;
    private ValueAnimator animator;

    public ProximityCircleView(final Context context) {
        this(context, null);
    }

    public ProximityCircleView(final Context context, @Nullable final AttributeSet attrs) {
        super(context, attrs);
        this.fill.setStyle(Paint.Style.FILL);
        this.halo.setStyle(Paint.Style.FILL);
    }

    /** 0..1 - see {@code ProximityMeter#fraction}. */
    public void setFraction(final float fraction) {
        final float clamped = Math.max(0f, Math.min(1f, fraction));
        this.targetFraction = clamped;
        if (this.animator != null) {
            this.animator.cancel();
        }
        this.animator = ValueAnimator.ofFloat(this.shownFraction, clamped);
        this.animator.setDuration(350);
        this.animator.setInterpolator(new DecelerateInterpolator());
        this.animator.addUpdateListener(a -> {
            this.shownFraction = (float) a.getAnimatedValue();
            this.invalidate();
        });
        // Final value first, so nothing depends on the animator running.
        this.shownFraction = clamped;
        this.invalidate();
        this.animator.start();
    }

    public float getTargetFraction() {
        return this.targetFraction;
    }

    /** The colour the circle is drawn in for the current target, for tests and for the text. */
    public int colourFor(final float fraction) {
        return ColorUtils.blendARGB(COLD, HOT, Math.max(0f, Math.min(1f, fraction)));
    }

    @Override
    protected void onDetachedFromWindow() {
        if (this.animator != null) {
            this.animator.cancel();
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(final Canvas canvas) {
        super.onDraw(canvas);
        final float cx = this.getWidth() / 2f;
        final float cy = this.getHeight() / 2f;
        final float max = Math.min(cx, cy);
        if (max <= 0) {
            return;
        }

        // Never smaller than a dot, so "searching" still shows something is there.
        final float radius = max * (0.18f + 0.82f * this.shownFraction);
        final int colour = this.colourFor(this.shownFraction);

        this.halo.setColor(ColorUtils.setAlphaComponent(colour, 60));
        canvas.drawCircle(cx, cy, Math.min(max, radius * 1.18f), this.halo);

        this.fill.setColor(colour);
        canvas.drawCircle(cx, cy, radius, this.fill);
    }
}
