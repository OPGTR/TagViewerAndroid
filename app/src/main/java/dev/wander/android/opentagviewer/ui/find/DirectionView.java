package dev.wander.android.opentagviewer.ui.find;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;

import java.util.Arrays;

import dev.wander.android.opentagviewer.ble.BearingEstimator;

/**
 * Drawn over the proximity circle on the Find screen: a ring of compass sectors that fills in as
 * the person turns, and an arrow once {@link BearingEstimator} has a direction.
 *
 * <p>The ring turns with the phone, so a lit sector always sits where that direction is relative to
 * the person. That shows at a glance which way they still have to turn, which is the instruction
 * the screen is giving them.
 *
 * <p>Like {@link ProximityCircleView}, the state it is given is the state it holds immediately and
 * can be read back, so tests need no animator (AGENTS.md: "animationsDisabled does not disable
 * animations").
 */
public class DirectionView extends View {

    static final int ARROW = Color.WHITE;
    static final int RING_ON = Color.rgb(52, 199, 89);

    private final Paint ringOff = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringOn = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrowEdge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path arrowPath = new Path();
    private final RectF ringBounds = new RectF();

    private boolean[] covered = new boolean[BearingEstimator.BINS];
    private BearingEstimator.Quality quality = BearingEstimator.Quality.NONE;
    private double bearingDeg = Double.NaN;
    private double headingDeg = Double.NaN;

    public DirectionView(final Context context) {
        this(context, null);
    }

    public DirectionView(final Context context, @Nullable final AttributeSet attrs) {
        super(context, attrs);
        final float density = context.getResources().getDisplayMetrics().density;
        this.ringOff.setStyle(Paint.Style.STROKE);
        this.ringOff.setStrokeWidth(6 * density);
        this.ringOff.setStrokeCap(Paint.Cap.ROUND);
        this.ringOff.setColor(Color.argb(70, 128, 128, 128));
        this.ringOn.set(this.ringOff);
        this.ringOn.setColor(RING_ON);
        this.arrow.setStyle(Paint.Style.FILL);
        this.arrow.setColor(ARROW);
        this.arrowEdge.setStyle(Paint.Style.STROKE);
        this.arrowEdge.setStrokeJoin(Paint.Join.ROUND);
        this.arrowEdge.setStrokeWidth(2 * density);
        this.arrowEdge.setColor(Color.argb(90, 0, 0, 0));
    }

    public void setEstimate(final BearingEstimator.Estimate estimate) {
        this.covered = Arrays.copyOf(estimate.covered, estimate.covered.length);
        this.quality = estimate.quality;
        this.bearingDeg = estimate.bearingDeg;
        this.invalidate();
    }

    public void clear() {
        this.covered = new boolean[BearingEstimator.BINS];
        this.quality = BearingEstimator.Quality.NONE;
        this.bearingDeg = Double.NaN;
        this.invalidate();
    }

    public void setHeading(final double headingDeg) {
        this.headingDeg = headingDeg;
        this.invalidate();
    }

    /** Where the tag is relative to where the person faces, in (-180, 180]; NaN when unknown. */
    public double getRelativeBearing() {
        if (this.quality == BearingEstimator.Quality.NONE
                || Double.isNaN(this.bearingDeg) || Double.isNaN(this.headingDeg)) {
            return Double.NaN;
        }
        return BearingEstimator.difference(this.headingDeg, this.bearingDeg);
    }

    public boolean isShowingArrow() {
        return !Double.isNaN(this.getRelativeBearing());
    }

    public BearingEstimator.Quality getQuality() {
        return this.quality;
    }

    @Override
    protected void onDraw(final Canvas canvas) {
        super.onDraw(canvas);
        final float cx = this.getWidth() / 2f;
        final float cy = this.getHeight() / 2f;
        final float max = Math.min(cx, cy) - this.ringOn.getStrokeWidth();
        if (max <= 0 || Double.isNaN(this.headingDeg)) {
            return;
        }

        // The ring: sector i spans compass [30i, 30i+30). On screen, straight up is where the
        // person faces, so a sector is drawn at its bearing minus the heading. Canvas angles start
        // at 3 o'clock, hence the -90.
        this.ringBounds.set(cx - max, cy - max, cx + max, cy + max);
        final float sweep = 360f / this.covered.length;
        for (int i = 0; i < this.covered.length; i++) {
            final float start = (float) (i * sweep - this.headingDeg - 90);
            canvas.drawArc(this.ringBounds, start + 3, sweep - 6, false,
                    this.covered[i] ? this.ringOn : this.ringOff);
        }

        final double relative = this.getRelativeBearing();
        if (Double.isNaN(relative)) {
            return;
        }
        final float len = max * 0.55f;
        final float head = len * 0.55f;
        final float shaft = len * 0.16f;
        this.arrowPath.reset();
        this.arrowPath.moveTo(0, -len);
        this.arrowPath.lineTo(head * 0.75f, -len + head);
        this.arrowPath.lineTo(shaft, -len + head);
        this.arrowPath.lineTo(shaft, len * 0.75f);
        this.arrowPath.lineTo(-shaft, len * 0.75f);
        this.arrowPath.lineTo(-shaft, -len + head);
        this.arrowPath.lineTo(-head * 0.75f, -len + head);
        this.arrowPath.close();

        // A rough direction is drawn fainter, so it reads as a hint rather than a fact.
        final int alpha = this.quality == BearingEstimator.Quality.GOOD ? 255 : 150;
        this.arrow.setAlpha(alpha);
        this.arrowEdge.setAlpha(alpha * 90 / 255);
        canvas.save();
        canvas.translate(cx, cy);
        canvas.rotate((float) relative);
        canvas.drawPath(this.arrowPath, this.arrow);
        canvas.drawPath(this.arrowPath, this.arrowEdge);
        canvas.restore();
    }
}
