package dev.wander.android.opentagviewer.ble;

/**
 * Counts steps from the accelerometer, for {@link TagLocator}'s idea of where the person is.
 *
 * <p><b>Why not Android's own step detector.</b> {@code Sensor.TYPE_STEP_DETECTOR} needs the
 * "physical activity" permission from Android 10 on, which would be one more prompt on a screen
 * somebody opens because they have lost something. A step is a clear bump in the acceleration's
 * magnitude, once or twice a second, which this finds well enough on its own.
 *
 * <p>The gravity in the reading is tracked with a slow average and taken off, the rest is smoothed
 * a little, and a step is a peak above {@link #RISE} followed by a dip below {@link #FALL}, no
 * sooner than {@link #MIN_INTERVAL_MS} after the last one. Turning the phone over or tilting it
 * changes the direction of gravity, not its size, so it does not count. Pure Java, tested on the JVM.
 */
public final class StepDetector {

    /** m/s² above gravity that a step's push reaches. */
    static final double RISE = 1.3;
    /** m/s² below gravity that re-arms the detector between steps. */
    static final double FALL = -0.3;
    /** Faster than this is not walking: about 3.5 steps a second. */
    static final long MIN_INTERVAL_MS = 280;

    private double gravity = Double.NaN;
    private double smooth = 0;
    private boolean armed = true;
    private double peak = 0;
    private long lastStepMs = -1;

    /**
     * One accelerometer sample, gravity included.
     *
     * @return true if it completed a step
     */
    public boolean add(final float ax, final float ay, final float az, final long atMs) {
        final double magnitude = Math.sqrt(ax * ax + ay * ay + az * az);
        if (Double.isNaN(this.gravity)) {
            this.gravity = magnitude;
        }
        this.gravity += 0.02 * (magnitude - this.gravity);
        this.smooth += 0.35 * ((magnitude - this.gravity) - this.smooth);

        if (this.armed) {
            if (this.smooth > RISE) {
                this.armed = false;
                this.peak = this.smooth;
            }
            return false;
        }
        this.peak = Math.max(this.peak, this.smooth);
        if (this.smooth < FALL) {
            this.armed = true;
            if (this.lastStepMs < 0 || atMs - this.lastStepMs >= MIN_INTERVAL_MS) {
                this.lastStepMs = atMs;
                return true;
            }
        }
        return false;
    }

    public void reset() {
        this.gravity = Double.NaN;
        this.smooth = 0;
        this.armed = true;
        this.lastStepMs = -1;
    }
}
