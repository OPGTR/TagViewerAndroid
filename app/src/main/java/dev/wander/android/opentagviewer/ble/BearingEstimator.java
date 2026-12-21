package dev.wander.android.opentagviewer.ble;

import androidx.annotation.Nullable;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Estimates which way a tag lies from one phone, by the "turn on the spot" method: the person
 * holds the phone against their chest and turns slowly. Their body blocks part of the signal, so
 * the strength is highest while they face the tag. Pairing each Bluetooth reading with the compass
 * heading it was taken at, and fitting the strongest direction, gives a bearing.
 *
 * <p><b>This is not triangulation, and it is not Apple's arrow.</b> Triangulating needs readings
 * from several known positions, and a phone does not know its own position indoors to within the
 * metres that would take. Apple points with UWB, which an AirTag will not speak to Android
 * (upstream #253). What is left is body shadowing, which is the approach proposed upstream in #254
 * and #255. It gives a rough direction, typically within a few tens of degrees in open space, and
 * walls and reflections can mislead it outright. The UI says so.
 *
 * <p><b>How it fits.</b> Readings fall into {@link #BINS} sectors of the compass. Each sector keeps
 * the mean of its readings, and a first harmonic {@code r = a + b cos t + c sin t} is fitted to the
 * sector means by least squares. The phase of that harmonic is the bearing; its amplitude, in dB, is
 * how much the body shadow showed. Fitting sector means rather than raw readings stops a person who
 * lingered facing one way from outvoting the rest of the circle.
 *
 * <p>Readings older than {@link #WINDOW_MS} are dropped, so the estimate follows someone who walks
 * to a new spot and turns again. Pure Java, so it runs in the JVM suite (AGENTS.md rule 13).
 */
public final class BearingEstimator {

    /** Compass sectors of 30 degrees. An AirTag advertises about every two seconds, so finer
     *  sectors would mostly stay empty during one slow turn. */
    public static final int BINS = 12;

    /** How long a reading counts. Long enough for one slow turn of about half a minute. */
    public static final long WINDOW_MS = 45_000L;

    /** Sectors needed before any direction is given: 7 of 12, i.e. 210 degrees turned. */
    public static final int MIN_BINS = 7;

    /** Sectors needed for a direction called reliable: 10 of 12. */
    public static final int GOOD_BINS = 10;

    /** Below this much difference between facing the tag and turning away, in dB, the body showed
     *  no shadow worth trusting - the signal is as strong everywhere, or noise dominates. */
    static final double MIN_AMPLITUDE_DB = 1.5;

    /** For a "good" direction, the shadow must be at least this clear. */
    static final double GOOD_AMPLITUDE_DB = 3.0;

    public enum Quality {
        /** Not enough of the circle covered, or no shadow seen: no direction. */
        NONE,
        /** A direction, to be taken loosely. */
        ROUGH,
        /** A direction with most of the circle covered and a clear shadow. */
        GOOD
    }

    /** What the estimator currently believes. */
    public static final class Estimate {
        public final Quality quality;
        /** Compass bearing to the tag in degrees [0, 360), or NaN when {@link #quality} is NONE. */
        public final double bearingDeg;
        /** Difference between facing the tag and the mean, in dB. */
        public final double amplitudeDb;
        /** Which sectors hold at least one reading, sector i covering [30i, 30i+30). */
        public final boolean[] covered;

        Estimate(final Quality quality, final double bearingDeg, final double amplitudeDb,
                 final boolean[] covered) {
            this.quality = quality;
            this.bearingDeg = bearingDeg;
            this.amplitudeDb = amplitudeDb;
            this.covered = covered;
        }

        public int coveredCount() {
            int n = 0;
            for (final boolean c : this.covered) {
                if (c) {
                    n++;
                }
            }
            return n;
        }
    }

    private static final class Reading {
        final double headingDeg;
        final int rssi;
        final long atMs;

        Reading(final double headingDeg, final int rssi, final long atMs) {
            this.headingDeg = headingDeg;
            this.rssi = rssi;
            this.atMs = atMs;
        }
    }

    private final Deque<Reading> readings = new ArrayDeque<>();

    /**
     * One Bluetooth reading, taken while the phone pointed at {@code headingDeg}.
     * A positive or zero RSSI is a placeholder some stacks report and is ignored, as in
     * {@link ProximityMeter}.
     */
    public void add(final double headingDeg, final int rssi, final long atMs) {
        if (rssi >= 0 || Double.isNaN(headingDeg)) {
            return;
        }
        this.readings.addLast(new Reading(normalise(headingDeg), rssi, atMs));
        this.expire(atMs);
    }

    public void reset() {
        this.readings.clear();
    }

    public Estimate estimate(final long nowMs) {
        this.expire(nowMs);

        final double[] sum = new double[BINS];
        final int[] count = new int[BINS];
        for (final Reading r : this.readings) {
            final int bin = binOf(r.headingDeg);
            sum[bin] += r.rssi;
            count[bin]++;
        }

        final boolean[] covered = new boolean[BINS];
        int filled = 0;
        for (int i = 0; i < BINS; i++) {
            covered[i] = count[i] > 0;
            if (covered[i]) {
                filled++;
            }
        }
        if (filled < MIN_BINS) {
            return new Estimate(Quality.NONE, Double.NaN, 0, covered);
        }

        // Least squares for r = a + b cos t + c sin t over the sector means, via the normal
        // equations. With uneven coverage the cos and sin columns are not orthogonal, so the
        // shortcut of summing r*cos and r*sin would pull the bearing towards the covered side.
        final double[][] m = new double[3][3];
        final double[] v = new double[3];
        for (int i = 0; i < BINS; i++) {
            if (!covered[i]) {
                continue;
            }
            final double t = Math.toRadians(centreOf(i));
            final double[] x = {1, Math.cos(t), Math.sin(t)};
            final double y = sum[i] / count[i];
            for (int r = 0; r < 3; r++) {
                for (int c = 0; c < 3; c++) {
                    m[r][c] += x[r] * x[c];
                }
                v[r] += x[r] * y;
            }
        }
        final double[] coef = solve3(m, v);
        if (coef == null) {
            return new Estimate(Quality.NONE, Double.NaN, 0, covered);
        }

        final double amplitude = Math.hypot(coef[1], coef[2]);
        if (amplitude < MIN_AMPLITUDE_DB) {
            return new Estimate(Quality.NONE, Double.NaN, amplitude, covered);
        }
        final double bearing = normalise(Math.toDegrees(Math.atan2(coef[2], coef[1])));
        final Quality quality = filled >= GOOD_BINS && amplitude >= GOOD_AMPLITUDE_DB
                ? Quality.GOOD : Quality.ROUGH;
        return new Estimate(quality, bearing, amplitude, covered);
    }

    private void expire(final long nowMs) {
        while (!this.readings.isEmpty() && nowMs - this.readings.peekFirst().atMs > WINDOW_MS) {
            this.readings.removeFirst();
        }
    }

    static int binOf(final double headingDeg) {
        return Math.min(BINS - 1, (int) (normalise(headingDeg) / (360.0 / BINS)));
    }

    static double centreOf(final int bin) {
        return (bin + 0.5) * (360.0 / BINS);
    }

    /** Any angle into [0, 360). */
    public static double normalise(final double deg) {
        final double d = deg % 360.0;
        return d < 0 ? d + 360.0 : d;
    }

    /** Signed difference {@code to - from}, in (-180, 180]. */
    public static double difference(final double fromDeg, final double toDeg) {
        final double d = normalise(toDeg - fromDeg);
        return d > 180.0 ? d - 360.0 : d;
    }

    /** Gaussian elimination with partial pivoting; null if the system is singular. */
    @Nullable
    private static double[] solve3(final double[][] a, final double[] b) {
        final int n = 3;
        final double[][] m = new double[n][n + 1];
        for (int r = 0; r < n; r++) {
            System.arraycopy(a[r], 0, m[r], 0, n);
            m[r][n] = b[r];
        }
        for (int col = 0; col < n; col++) {
            int pivot = col;
            for (int r = col + 1; r < n; r++) {
                if (Math.abs(m[r][col]) > Math.abs(m[pivot][col])) {
                    pivot = r;
                }
            }
            if (Math.abs(m[pivot][col]) < 1e-9) {
                return null;
            }
            final double[] tmp = m[col];
            m[col] = m[pivot];
            m[pivot] = tmp;
            for (int r = 0; r < n; r++) {
                if (r == col) {
                    continue;
                }
                final double f = m[r][col] / m[col][col];
                for (int c = col; c <= n; c++) {
                    m[r][c] -= f * m[col][c];
                }
            }
        }
        final double[] x = new double[n];
        for (int r = 0; r < n; r++) {
            x[r] = m[r][n] / m[r][r];
        }
        return x;
    }
}
