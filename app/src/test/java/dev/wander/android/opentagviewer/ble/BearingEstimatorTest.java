package dev.wander.android.opentagviewer.ble;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Random;

public class BearingEstimatorTest {

    /**
     * One slow turn: a reading every {@code stepDeg} degrees, two seconds apart, as an AirTag
     * advertises. The signal peaks by {@code shadowDb} towards {@code tagBearing} and carries
     * {@code noiseDb} of Gaussian noise.
     */
    private static BearingEstimator turn(final double tagBearing, final double shadowDb,
                                         final double noiseDb, final double fromDeg,
                                         final double spanDeg, final double stepDeg,
                                         final long seed) {
        final BearingEstimator estimator = new BearingEstimator();
        final Random random = new Random(seed);
        long t = 0;
        for (double h = fromDeg; h <= fromDeg + spanDeg; h += stepDeg) {
            final double r = -70 + shadowDb * Math.cos(Math.toRadians(h - tagBearing))
                    + noiseDb * random.nextGaussian();
            estimator.add(h, (int) Math.round(r), t);
            t += 2_000;
        }
        return estimator;
    }

    private static long end() {
        return 30_000;
    }

    @Test
    public void findsTheDirectionOfTheShadowFromOneFullTurn() {
        for (final double tag : new double[] {0, 45, 120, 200, 359}) {
            final BearingEstimator.Estimate e = turn(tag, 5, 0, 0, 360, 25, 1).estimate(end());
            assertEquals(BearingEstimator.Quality.GOOD, e.quality);
            assertEquals("tag at " + tag, 0,
                    BearingEstimator.difference(tag, e.bearingDeg), 8);
        }
    }

    /** Real readings are noisy by several dB. The bearing should survive it on most turns. */
    @Test
    public void staysCloseUnderRealisticNoise() {
        int close = 0;
        final int turns = 200;
        for (int seed = 0; seed < turns; seed++) {
            final BearingEstimator.Estimate e = turn(140, 6, 3, 10, 360, 25, seed).estimate(end());
            if (e.quality != BearingEstimator.Quality.NONE
                    && Math.abs(BearingEstimator.difference(140, e.bearingDeg)) <= 45) {
                close++;
            }
        }
        assertTrue("only " + close + "/" + turns + " within 45 degrees", close >= turns * 0.8);
    }

    @Test
    public void givesNoDirectionBeforeEnoughOfTheCircleIsCovered() {
        final BearingEstimator.Estimate e = turn(90, 6, 0, 0, 150, 25, 1).estimate(end());
        assertEquals(BearingEstimator.Quality.NONE, e.quality);
        assertTrue(Double.isNaN(e.bearingDeg));
        assertTrue(e.coveredCount() < BearingEstimator.MIN_BINS);
    }

    /** With 210 to 300 degrees turned a direction is offered, but only as a rough one. */
    @Test
    public void aPartialTurnGivesARoughDirection() {
        final BearingEstimator.Estimate e = turn(100, 6, 0, 0, 230, 20, 1).estimate(end());
        assertEquals(BearingEstimator.Quality.ROUGH, e.quality);
        assertEquals(0, BearingEstimator.difference(100, e.bearingDeg), 15);
    }

    /**
     * A partial turn whose peak sits at the edge of what was covered. A plain sum of r*cos and
     * r*sin would be dragged towards the middle of the covered arc; the least squares fit is not.
     */
    @Test
    public void unevenCoverageDoesNotPullTheBearingTowardsTheCoveredSide() {
        final BearingEstimator.Estimate e = turn(20, 6, 0, 0, 240, 15, 1).estimate(end());
        assertNotEquals(BearingEstimator.Quality.NONE, e.quality);
        assertEquals(0, BearingEstimator.difference(20, e.bearingDeg), 10);
    }

    /** No body shadow - the signal is the same every way - means no arrow, not a random one. */
    @Test
    public void aFlatSignalGivesNoDirection() {
        final BearingEstimator.Estimate e = turn(0, 0, 0, 0, 360, 20, 1).estimate(end());
        assertEquals(BearingEstimator.Quality.NONE, e.quality);
    }

    /** Lingering facing one way must not outvote the rest of the circle. */
    @Test
    public void manyReadingsInOneSectorDoNotDominate() {
        final BearingEstimator estimator = turn(270, 5, 0, 0, 360, 25, 1);
        for (int i = 0; i < 40; i++) {
            // Strong readings facing 90, as if someone stood still near a reflection there.
            estimator.add(90, -60, 20_000 + i);
        }
        final BearingEstimator.Estimate e = estimator.estimate(end());
        assertEquals(0, BearingEstimator.difference(270, e.bearingDeg), 45);
    }

    @Test
    public void oldReadingsExpire() {
        final BearingEstimator estimator = turn(90, 6, 0, 0, 360, 25, 1);
        assertNotEquals(BearingEstimator.Quality.NONE, estimator.estimate(end()).quality);
        final BearingEstimator.Estimate later =
                estimator.estimate(end() + BearingEstimator.WINDOW_MS + 1);
        assertEquals(BearingEstimator.Quality.NONE, later.quality);
        assertEquals(0, later.coveredCount());
    }

    @Test
    public void ignoresPlaceholderReadingsAndMissingHeadings() {
        final BearingEstimator estimator = new BearingEstimator();
        for (int h = 0; h < 360; h += 20) {
            estimator.add(h, 0, 0);
            estimator.add(Double.NaN, -60, 0);
        }
        assertEquals(0, estimator.estimate(0).coveredCount());
    }

    @Test
    public void resetForgetsEverything() {
        final BearingEstimator estimator = turn(90, 6, 0, 0, 360, 25, 1);
        estimator.reset();
        assertEquals(0, estimator.estimate(end()).coveredCount());
    }

    @Test
    public void anglesWrapTheShortWayRound() {
        assertEquals(20, BearingEstimator.difference(350, 10), 1e-9);
        assertEquals(-20, BearingEstimator.difference(10, 350), 1e-9);
        assertEquals(180, BearingEstimator.difference(0, 180), 1e-9);
        assertEquals(350, BearingEstimator.normalise(-10), 1e-9);
        assertEquals(0, BearingEstimator.binOf(359.999 + 0.001));
        assertEquals(BearingEstimator.BINS - 1, BearingEstimator.binOf(359.9));
    }
}
