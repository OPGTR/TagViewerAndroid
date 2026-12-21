package dev.wander.android.opentagviewer.ble;

import androidx.annotation.Nullable;

import java.util.Arrays;
import java.util.Random;

/**
 * Locates a tag from one phone, in metres and degrees, by combining where the person has walked
 * with how strong the tag's signal was at each point.
 *
 * <p><b>Why this rather than "turn on the spot".</b> Signal strength from a single place says how
 * far, roughly, never which way. Taken from several places it does: the same signal heard 3 dB
 * stronger two steps to the left than two steps to the right puts the tag on the left. That is
 * triangulation, and what it needs is the places - which a phone does not know indoors from GPS,
 * but can work out from the person's own steps and the direction they walked
 * ({@link StepDetector}, and the gyroscope's heading). The body's shadow, which the old method
 * relied on alone, is still in the model as one more piece of evidence.
 *
 * <p><b>How.</b> A particle filter: a few thousand guesses at where the tag is (and at how strong
 * this particular tag is at one metre, which differs between tags, cases and pockets), each
 * weighed by how well it predicts every reading through a log-distance path-loss model. Readings
 * that fit no guess - a reflection, a hand over the antenna - are absorbed by a small outlier term
 * instead of dragging the answer. The guesses that survive are the answer; how far apart they still
 * are is how sure it is, and only a narrow spread is allowed to draw an arrow.
 *
 * <p>Coordinates are the person's starting point, x to the "east" and y to the "north" of whatever
 * frame the headings come in; the frame does not need to be true north, only consistent. Pure Java
 * with an injectable random source, so it is tested on the JVM against simulated walks.
 */
public final class TagLocator {

    static final int PARTICLES = 2000;
    /** Indoor path-loss exponent: between free space (2) and a cluttered room (3). */
    static final double PATH_LOSS = 2.2;
    /** Spread of a single reading around the model, dB. Indoor fading is about this. */
    static final double SIGMA_DB = 4.5;
    /** Share of readings that fit nothing - reflections, a hand on the antenna. */
    static final double OUTLIER_SHARE = 0.08;
    /** Attenuation when the tag is right behind the person, dB. */
    static final double BODY_SHADOW_DB = 5.0;
    /** Range of plausible strength at one metre, dBm: tags, cases and pockets differ. */
    static final double REF_MIN = -76;
    static final double REF_MAX = -48;
    static final double MAX_RANGE_M = 35;
    static final double MIN_RANGE_M = 0.25;

    /**
     * How much one reading polled over a connection counts, against one advertisement. They come
     * four times a second and fading changes more slowly than that, so four of them are worth
     * about one independent reading, not four.
     */
    public static final double CONNECTED_WEIGHT = 0.3;

    /** Share of guesses drawn afresh at each resampling - see {@link #resample}. */
    static final double FRESH_SHARE = 0.03;

    public enum Quality {
        /** Not yet enough evidence for a direction. */
        NONE,
        /** A direction, to be taken loosely. */
        ROUGH,
        /** A direction the evidence agrees on. */
        GOOD
    }

    /** What the filter currently believes, relative to where the person is now. */
    public static final class Estimate {
        public final Quality quality;
        /** Bearing from the person to the tag in the headings' frame, degrees, or NaN. */
        public final double bearingDeg;
        /** Spread of that bearing, degrees (circular standard deviation). */
        public final double bearingSpreadDeg;
        /** Most likely distance, metres, or NaN before any reading. */
        public final double distanceM;
        /** Whether {@link #distanceM} is tight enough to show as a number. */
        public final boolean distanceKnown;
        /** 0..100: how far the direction is from settled. */
        public final int confidencePercent;
        /** How strong this tag is at one metre, as far as the readings say. */
        public final double referenceDbm;
        public final int readings;

        Estimate(final Quality quality, final double bearingDeg, final double bearingSpreadDeg,
                 final double distanceM, final boolean distanceKnown, final int confidencePercent,
                 final double referenceDbm, final int readings) {
            this.quality = quality;
            this.bearingDeg = bearingDeg;
            this.bearingSpreadDeg = bearingSpreadDeg;
            this.distanceM = distanceM;
            this.distanceKnown = distanceKnown;
            this.confidencePercent = confidencePercent;
            this.referenceDbm = referenceDbm;
            this.readings = readings;
        }

        static Estimate nothing() {
            return new Estimate(Quality.NONE, Double.NaN, Double.NaN, Double.NaN, false, 0, Double.NaN, 0);
        }
    }

    private final Random random;
    @Nullable private final Double referencePrior;

    private final double[] x = new double[PARTICLES];
    private final double[] y = new double[PARTICLES];
    private final double[] ref = new double[PARTICLES];
    private final double[] w = new double[PARTICLES];
    private final double[] scratch = new double[PARTICLES];

    private double userX = 0;
    private double userY = 0;
    private boolean started = false;
    private int readings = 0;
    private double walkedM = 0;

    public TagLocator() {
        this(new Random(), null);
    }

    /**
     * @param referencePrior what this tag measured at one metre in an earlier search, if any; it
     *                       narrows the first guesses, which is most of what makes the first
     *                       distance right
     */
    public TagLocator(final Random random, @Nullable final Double referencePrior) {
        this.random = random;
        this.referencePrior = referencePrior;
    }

    public boolean hasReadings() {
        return this.readings > 0;
    }

    public double walkedMetres() {
        return this.walkedM;
    }

    public void reset() {
        this.userX = 0;
        this.userY = 0;
        this.started = false;
        this.readings = 0;
        this.walkedM = 0;
    }

    /** The person took a step of {@code lengthM} towards {@code headingDeg}. */
    public void step(final double headingDeg, final double lengthM) {
        if (Double.isNaN(headingDeg)) {
            return;
        }
        final double h = Math.toRadians(headingDeg);
        this.userX += lengthM * Math.sin(h);
        this.userY += lengthM * Math.cos(h);
        this.walkedM += lengthM;
        if (!this.started) {
            return;
        }
        // A step's length and direction are both uncertain: a tenth of a step or so. Moving the
        // guesses rather than the person keeps the person's track as the reference.
        final double noise = 0.12 * lengthM;
        for (int i = 0; i < PARTICLES; i++) {
            this.x[i] += noise * this.random.nextGaussian();
            this.y[i] += noise * this.random.nextGaussian();
        }
    }

    /**
     * One reading of the tag's signal.
     *
     * @param headingDeg  which way the person faced, for the body's shadow; NaN to leave it out
     * @param weight      1 for an independent reading. Readings polled several times a second over
     *                    a connection are not independent - fading changes slower than that - so
     *                    they count for less, or a burst of them would be believed too much
     */
    public void observe(final double headingDeg, final int rssi, final double weight) {
        if (rssi >= 0) {
            return;
        }
        if (!this.started) {
            this.seed(rssi);
            this.started = true;
        }
        this.readings++;

        final boolean shadow = !Double.isNaN(headingDeg);
        final double h = shadow ? Math.toRadians(headingDeg) : 0;
        final double norm = 1.0 / (SIGMA_DB * Math.sqrt(2 * Math.PI));
        final double floor = OUTLIER_SHARE / 60.0;
        double total = 0;
        for (int i = 0; i < PARTICLES; i++) {
            final double dx = this.x[i] - this.userX;
            final double dy = this.y[i] - this.userY;
            final double d = Math.max(MIN_RANGE_M, Math.hypot(dx, dy));
            double predicted = this.ref[i] - 10 * PATH_LOSS * Math.log10(d);
            if (shadow) {
                final double rel = Math.atan2(dx, dy) - h;
                predicted -= BODY_SHADOW_DB * (1 - Math.cos(rel)) / 2;
            }
            final double r = (rssi - predicted) / SIGMA_DB;
            final double likelihood = (1 - OUTLIER_SHARE) * norm * Math.exp(-0.5 * r * r) + floor;
            this.w[i] *= weight == 1.0 ? likelihood : Math.pow(likelihood, weight);
            total += this.w[i];
        }
        if (!(total > 0) || Double.isInfinite(total)) {
            // Every guess was absurdly far from the reading: start the guesses again from it.
            this.seed(rssi);
            return;
        }
        double sumSq = 0;
        for (int i = 0; i < PARTICLES; i++) {
            this.w[i] /= total;
            sumSq += this.w[i] * this.w[i];
        }
        if (1.0 / sumSq < PARTICLES / 2.0) {
            this.resample(rssi);
        }
    }

    /** First guesses: every direction, at distances this first reading allows. */
    private void seed(final int rssi) {
        for (int i = 0; i < PARTICLES; i++) {
            final double a = this.referencePrior != null
                    ? clamp(this.referencePrior + 3.0 * this.random.nextGaussian(), REF_MIN, REF_MAX)
                    : REF_MIN + (REF_MAX - REF_MIN) * this.random.nextDouble();
            final double logD = (a - rssi) / (10 * PATH_LOSS)
                    + (SIGMA_DB / (10 * PATH_LOSS)) * this.random.nextGaussian();
            final double d = clamp(Math.pow(10, logD), MIN_RANGE_M, MAX_RANGE_M);
            final double angle = 2 * Math.PI * this.random.nextDouble();
            this.x[i] = this.userX + d * Math.sin(angle);
            this.y[i] = this.userY + d * Math.cos(angle);
            this.ref[i] = a;
            this.w[i] = 1.0 / PARTICLES;
        }
    }

    /**
     * Systematic resampling, with a little jitter so copies of one guess spread out again - and a
     * few guesses drawn afresh from the latest reading. Without those, the cloud can settle on a
     * wrong spot early, tighten there, and have no guess left anywhere near the truth for new
     * evidence to favour: an arrow that is sure of itself and wrong, which is the worst thing
     * this screen could show.
     */
    private void resample(final int rssi) {
        final double[] nx = new double[PARTICLES];
        final double[] ny = new double[PARTICLES];
        final double[] nr = new double[PARTICLES];
        final double step = 1.0 / PARTICLES;
        double u = this.random.nextDouble() * step;
        double cumulative = this.w[0];
        int j = 0;
        for (int i = 0; i < PARTICLES; i++) {
            while (u > cumulative && j < PARTICLES - 1) {
                j++;
                cumulative += this.w[j];
            }
            nx[i] = this.x[j] + 0.10 * this.random.nextGaussian();
            ny[i] = this.y[j] + 0.10 * this.random.nextGaussian();
            nr[i] = clamp(this.ref[j] + 0.3 * this.random.nextGaussian(), REF_MIN, REF_MAX);
            u += step;
        }
        for (int i = 0; i < PARTICLES; i++) {
            if (this.random.nextDouble() < FRESH_SHARE) {
                final double a = nr[i];
                final double logD = (a - rssi) / (10 * PATH_LOSS)
                        + (SIGMA_DB / (10 * PATH_LOSS)) * this.random.nextGaussian();
                final double d = clamp(Math.pow(10, logD), MIN_RANGE_M, MAX_RANGE_M);
                final double angle = 2 * Math.PI * this.random.nextDouble();
                nx[i] = this.userX + d * Math.sin(angle);
                ny[i] = this.userY + d * Math.cos(angle);
            }
        }
        System.arraycopy(nx, 0, this.x, 0, PARTICLES);
        System.arraycopy(ny, 0, this.y, 0, PARTICLES);
        System.arraycopy(nr, 0, this.ref, 0, PARTICLES);
        Arrays.fill(this.w, 1.0 / PARTICLES);
    }

    public Estimate estimate() {
        if (!this.started) {
            return Estimate.nothing();
        }
        double sx = 0;
        double sy = 0;
        double sr = 0;
        final Integer[] order = new Integer[PARTICLES];
        for (int i = 0; i < PARTICLES; i++) {
            final double dx = this.x[i] - this.userX;
            final double dy = this.y[i] - this.userY;
            final double d = Math.hypot(dx, dy);
            if (d > 1e-9) {
                sx += this.w[i] * dx / d;
                sy += this.w[i] * dy / d;
            }
            sr += this.w[i] * this.ref[i];
            this.scratch[i] = d;
            order[i] = i;
        }
        // Circular mean and spread of the bearing, from the resultant of unit vectors.
        final double resultant = Math.min(1.0, Math.hypot(sx, sy));
        final double bearing = normalise(Math.toDegrees(Math.atan2(sx, sy)));
        final double spread = resultant > 1e-6
                ? Math.toDegrees(Math.sqrt(-2 * Math.log(resultant))) : 180.0;

        // Weighted quartiles of the distance: the median is robust to a two-lobed cloud, which
        // the mean of positions is not (it falls between the lobes, nearer than either).
        Arrays.sort(order, (a, b) -> Double.compare(this.scratch[a], this.scratch[b]));
        double q25 = Double.NaN;
        double q50 = Double.NaN;
        double q75 = Double.NaN;
        double c = 0;
        for (final Integer i : order) {
            c += this.w[i];
            if (Double.isNaN(q25) && c >= 0.25) {
                q25 = this.scratch[i];
            }
            if (Double.isNaN(q50) && c >= 0.5) {
                q50 = this.scratch[i];
            }
            if (Double.isNaN(q75) && c >= 0.75) {
                q75 = this.scratch[i];
                break;
            }
        }
        final boolean distanceKnown = this.readings >= 3 && q75 - q25 <= Math.max(1.2, 0.7 * q50);

        final Quality quality;
        if (this.readings >= 6 && spread <= 32) {
            quality = Quality.GOOD;
        } else if (this.readings >= 4 && spread <= 55) {
            quality = Quality.ROUGH;
        } else {
            quality = Quality.NONE;
        }
        final int confidence = (int) Math.round(clamp((80 - spread) / (80 - 32) * 100, 0, 100));
        return new Estimate(quality, quality == Quality.NONE ? Double.NaN : bearing, spread, q50,
                distanceKnown, confidence, sr, this.readings);
    }

    static double clamp(final double v, final double lo, final double hi) {
        return Math.max(lo, Math.min(hi, v));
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
}
