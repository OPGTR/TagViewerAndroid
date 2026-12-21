package dev.wander.android.opentagviewer.ble;

/**
 * Turns a stream of RSSI readings for one tag into the "cold, warm, warmer, hot" reading the
 * Find screen shows.
 *
 * <p><b>Why smoothing, and why this much.</b> A single BLE advertisement's RSSI swings by 10 dB
 * or more from one packet to the next indoors - a body turning, a door, the phone's own antenna
 * orientation. Shown raw, the gauge jumps between "hot" and "cold" while nobody moves, which is
 * worse than no gauge: it teaches the user to ignore it. An exponential moving average with
 * {@link #ALPHA} follows a walk across a room within two or three seconds at the low-latency
 * scan rate (roughly ten advertisements a second from an AirTag that is being searched for)
 * while absorbing single-packet spikes.
 *
 * <p><b>What it does not claim.</b> RSSI is not distance. The same tag reads 15 dB weaker inside
 * a bag than on a table, so the levels are relative proximity, never metres - which is why the
 * screen says "warmer", not "2 m". See {@code NearbyTagLabel}, which refuses distance for the
 * same reason.
 *
 * <p>Pure Java, no Android types: tested on the JVM ({@code ProximityMeterTest}).
 */
public final class ProximityMeter {

    /** Weight of a new reading in the moving average. */
    static final double ALPHA = 0.25;

    /**
     * The smoothed RSSI, in dBm, at which each level starts: level 1 from {@code [0]}, level 2
     * from {@code [1]}, and so on. Below the first, level 0 ("cold").
     *
     * <p>Chosen from the ranges an AirTag is reported at by phones in practice: around -90 dBm at
     * the edge of hearing, -75 across a room, -60 within a couple of metres, -50 at arm's length.
     */
    static final double[] LEVEL_FLOORS = {-85.0, -75.0, -65.0, -55.0};

    /** The highest level, "right here". */
    public static final int MAX_LEVEL = LEVEL_FLOORS.length;

    /**
     * How much the smoothed value has to move before the trend is called, in dB. Smaller than
     * this is noise even after smoothing.
     */
    static final double TREND_DEADBAND_DB = 3.0;

    /** Whether the user is getting closer, further away, or neither. */
    public enum Trend { CLOSER, FURTHER, STEADY }

    private double smoothed = Double.NaN;
    private double trendAnchor = Double.NaN;
    private Trend trend = Trend.STEADY;

    /**
     * Feeds one reading. Returns this meter, for chaining in tests.
     *
     * <p>Readings of 0 or above are ignored: Android reports 127 for "unknown" on some stacks,
     * and no real advertisement arrives at a positive RSSI.
     */
    public ProximityMeter add(final int rssi) {
        if (rssi >= 0) {
            return this;
        }
        if (Double.isNaN(this.smoothed)) {
            this.smoothed = rssi;
            this.trendAnchor = rssi;
            return this;
        }
        this.smoothed = ALPHA * rssi + (1 - ALPHA) * this.smoothed;

        final double moved = this.smoothed - this.trendAnchor;
        if (moved >= TREND_DEADBAND_DB) {
            this.trend = Trend.CLOSER;
            this.trendAnchor = this.smoothed;
        } else if (moved <= -TREND_DEADBAND_DB) {
            this.trend = Trend.FURTHER;
            this.trendAnchor = this.smoothed;
        }
        return this;
    }

    /** Whether any reading has arrived yet. */
    public boolean hasReading() {
        return !Double.isNaN(this.smoothed);
    }

    /** The smoothed RSSI in dBm, or NaN before the first reading. */
    public double smoothedRssi() {
        return this.smoothed;
    }

    /** 0 ("cold") to {@link #MAX_LEVEL} ("right here"). 0 before the first reading. */
    public int level() {
        if (!this.hasReading()) {
            return 0;
        }
        int level = 0;
        for (final double floor : LEVEL_FLOORS) {
            if (this.smoothed >= floor) {
                level++;
            }
        }
        return level;
    }

    /**
     * 0..1, for sizing the on-screen circle smoothly rather than in four jumps. Linear between
     * -95 dBm (0) and -45 dBm (1), clamped.
     */
    public float fraction() {
        if (!this.hasReading()) {
            return 0f;
        }
        final double f = (this.smoothed + 95.0) / 50.0;
        return (float) Math.max(0.0, Math.min(1.0, f));
    }

    /** The last trend called. {@link Trend#STEADY} until the value has moved past the deadband. */
    public Trend trend() {
        return this.trend;
    }

    /** Forgets everything, for when the tag has gone quiet long enough that the old value lies. */
    public void reset() {
        this.smoothed = Double.NaN;
        this.trendAnchor = Double.NaN;
        this.trend = Trend.STEADY;
    }
}
