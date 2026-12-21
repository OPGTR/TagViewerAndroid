package dev.wander.android.opentagviewer.ui.find;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.CornerPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Build;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;

import dev.wander.android.opentagviewer.ble.TagLocator;

/**
 * The middle of the Find screen, drawn the way Apple's Find Nearby is: a field of dots while
 * there is no direction, brighter and fuller the stronger the signal, and one large rounded arrow
 * once {@link TagLocator} has a direction. Within reach, a solid circle says "it is here", in
 * place of an arrow that would swing about at that range.
 *
 * <p><b>The state it is given is the state it holds, at once.</b> The arrow eases round to its
 * new angle and the dots shimmer, but both are decoration: every getter answers the target, so
 * tests need no animator (AGENTS.md: "animationsDisabled does not disable animations"). With the
 * system's animations off - Settings, Accessibility, Remove animations - nothing moves at all.
 */
public class FindNearbyView extends View {

    /**
     * The "you are facing it" green, behind the whole screen. Deeper than Apple's #30D158 on
     * purpose: white text on that is 2:1, and the instructions are small text, which needs 4.5:1.
     * This is 4.7:1 - {@code FindMyLayoutTest} checks it.
     */
    public static final int FACING_GREEN = Color.rgb(35, 132, 59);

    /** Within this many degrees of the arrow counts as facing the item. */
    public static final double FACING_DEG = 15.0;

    /** From this proximity, with no direction, the "it is here" circle replaces the dots' centre. */
    static final float HERE_FRACTION = 0.85f;

    private static final int GRID = 13;

    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint herePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path arrow = new Path();
    private float arrowBuiltFor = -1f;
    private final float density;

    private float fraction = 0f;
    private boolean signal = false;
    private TagLocator.Quality quality = TagLocator.Quality.NONE;
    private double bearingDeg = Double.NaN;
    private double headingDeg = Double.NaN;
    private boolean here = false;

    /** The angle the arrow is drawn at, easing towards {@link #getRelativeBearing()}. */
    private double shownAngle = Double.NaN;

    public FindNearbyView(final Context context) {
        this(context, null);
    }

    public FindNearbyView(final Context context, @Nullable final AttributeSet attrs) {
        super(context, attrs);
        this.density = context.getResources().getDisplayMetrics().density;
        this.dot.setStyle(Paint.Style.FILL);
        this.dot.setColor(Color.WHITE);
        this.arrowPaint.setStyle(Paint.Style.FILL);
        this.arrowPaint.setColor(Color.WHITE);
        this.herePaint.setStyle(Paint.Style.FILL);
        this.herePaint.setColor(Color.WHITE);
    }

    // ---- state ----

    /** 0..1, see {@code ProximityMeter#fraction}; {@code signal} false when nothing is heard. */
    public void setProximity(final float fraction, final boolean signal) {
        this.fraction = Math.max(0f, Math.min(1f, fraction));
        this.signal = signal;
        this.invalidate();
    }

    public void setDirection(final TagLocator.Quality quality, final double bearingDeg) {
        this.quality = quality;
        this.bearingDeg = bearingDeg;
        this.invalidate();
    }

    /** Within reach: the circle replaces the arrow. */
    public void setHere(final boolean here) {
        this.here = here;
        this.invalidate();
    }

    public void setHeading(final double headingDeg) {
        this.headingDeg = headingDeg;
        this.invalidate();
    }

    public void clear() {
        this.fraction = 0f;
        this.signal = false;
        this.here = false;
        this.quality = TagLocator.Quality.NONE;
        this.bearingDeg = Double.NaN;
        this.shownAngle = Double.NaN;
        this.invalidate();
    }

    public float getTargetFraction() {
        return this.fraction;
    }

    public boolean hasSignal() {
        return this.signal;
    }

    public TagLocator.Quality getQuality() {
        return this.quality;
    }

    /** Where the item is relative to where the person faces, in (-180, 180]; NaN when unknown. */
    public double getRelativeBearing() {
        if (this.here || this.quality == TagLocator.Quality.NONE
                || Double.isNaN(this.bearingDeg) || Double.isNaN(this.headingDeg)) {
            return Double.NaN;
        }
        return TagLocator.difference(this.headingDeg, this.bearingDeg);
    }

    public boolean isShowingArrow() {
        return !Double.isNaN(this.getRelativeBearing());
    }

    public boolean isFacing() {
        final double relative = this.getRelativeBearing();
        return !Double.isNaN(relative) && Math.abs(relative) <= FACING_DEG;
    }

    /** Whether the "it is here" circle is drawn: within reach, or a very strong signal and no arrow. */
    public boolean isShowingHere() {
        return this.signal && (this.here || (!this.isShowingArrow() && this.fraction >= HERE_FRACTION));
    }

    // ---- drawing ----

    private static boolean animationsOn() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ValueAnimator.areAnimatorsEnabled();
    }

    @Override
    protected void onDraw(final Canvas canvas) {
        super.onDraw(canvas);
        final float cx = this.getWidth() / 2f;
        final float cy = this.getHeight() / 2f;
        final float radius = Math.min(cx, cy) * 0.92f;
        if (radius <= 0) {
            return;
        }
        final boolean animate = animationsOn() && this.isAttachedToWindow();
        final double t = animate ? SystemClock.uptimeMillis() / 1000.0 : 0.0;

        boolean moving = false;
        final double target = this.getRelativeBearing();
        if (Double.isNaN(target)) {
            this.shownAngle = Double.NaN;
            this.drawDots(canvas, cx, cy, radius, t);
            if (this.isShowingHere()) {
                this.herePaint.setAlpha(255);
                canvas.drawCircle(cx, cy, radius * 0.34f, this.herePaint);
            }
            moving = animate;
        } else {
            if (Double.isNaN(this.shownAngle) || !animate) {
                this.shownAngle = target;
            } else {
                final double diff = TagLocator.difference(this.shownAngle, target);
                if (Math.abs(diff) > 0.3) {
                    this.shownAngle = TagLocator.normalise(this.shownAngle + diff * 0.22);
                    moving = true;
                } else {
                    this.shownAngle = target;
                }
            }
            this.drawArrow(canvas, cx, cy, radius);
        }
        if (moving) {
            this.postInvalidateOnAnimation();
        }
    }

    /**
     * The dot field: a disc of dots, dim and sparse when the signal is weak or absent, brighter,
     * larger and denser towards the centre as it gets stronger, each shimmering at its own pace.
     */
    private void drawDots(final Canvas canvas, final float cx, final float cy, final float radius,
                          final double t) {
        final float step = 2 * radius / (GRID - 1);
        final float strength = this.signal ? this.fraction : 0f;
        for (int i = 0; i < GRID; i++) {
            for (int j = 0; j < GRID; j++) {
                final float x = -radius + i * step;
                final float y = -radius + j * step;
                final float d = (float) Math.hypot(x, y) / radius;
                if (d > 1f) {
                    continue;
                }
                final double phase = (i * 7.31 + j * 3.17) % (2 * Math.PI);
                final float shimmer = (float) (0.65 + 0.35 * Math.sin(t * 2.2 + phase));
                // Stronger signal lights the dots from the centre outwards.
                final float lit = Math.max(0f, Math.min(1f, strength * 1.6f - d * 0.8f));
                final float alpha = (0.16f + 0.84f * lit) * shimmer;
                final float r = this.density * (1.6f + 2.6f * lit);
                this.dot.setAlpha(Math.round(255 * Math.max(0f, Math.min(1f, alpha))));
                canvas.drawCircle(cx + x, cy + y, r, this.dot);
            }
        }
    }

    /** One large arrow with rounded corners, like Apple's: a wide head on a thick shaft. */
    private void drawArrow(final Canvas canvas, final float cx, final float cy, final float radius) {
        final float s = radius * 0.62f;
        if (this.arrowBuiltFor != s) {
            this.arrow.reset();
            this.arrow.moveTo(0, -s);
            this.arrow.lineTo(s * 0.62f, -s * 0.18f);
            this.arrow.lineTo(s * 0.21f, -s * 0.18f);
            this.arrow.lineTo(s * 0.21f, s);
            this.arrow.lineTo(-s * 0.21f, s);
            this.arrow.lineTo(-s * 0.21f, -s * 0.18f);
            this.arrow.lineTo(-s * 0.62f, -s * 0.18f);
            this.arrow.close();
            this.arrowPaint.setPathEffect(new CornerPathEffect(s * 0.14f));
            this.arrowBuiltFor = s;
        }
        // A rough direction is drawn fainter, so it reads as a hint rather than a fact.
        this.arrowPaint.setAlpha(this.quality == TagLocator.Quality.GOOD ? 255 : 140);
        canvas.save();
        canvas.translate(cx, cy);
        canvas.rotate((float) this.shownAngle);
        canvas.drawPath(this.arrow, this.arrowPaint);
        canvas.restore();
    }
}
