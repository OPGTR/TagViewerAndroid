package dev.wander.android.opentagviewer.ble;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Random;

/**
 * The locator against simulated searches - see {@link SearchSimulation} for what the simulated
 * world gets wrong on purpose: the tag's strength, the room, the person's steps, the gyroscope,
 * fading and reflections.
 */
public class TagLocatorTest {

    private static int found(final boolean connected, final double distance, final int searches) {
        int found = 0;
        for (int seed = 0; seed < searches; seed++) {
            final SearchSimulation sim = new SearchSimulation(seed * 31L + (long) distance, connected, distance);
            if (sim.run(new TagLocator(new Random(seed), null), 120).found) {
                found++;
            }
        }
        return found;
    }

    /** Polled over a connection, a tag eight metres away is found almost every time. */
    @Test
    public void connectedSearchesFindTheTag() {
        final int found = found(true, 8, 60);
        assertTrue("found " + found + " of 60", found >= 56);
    }

    /** From advertisements alone, every two seconds, a tag across a room is still found. */
    @Test
    public void advertisementSearchesFindANearbyTag() {
        final int found = found(false, 4, 60);
        assertTrue("found " + found + " of 60", found >= 52);
    }

    /**
     * On a fixed walk, when it claims a direction, the truth is within twice the spread it claims:
     * the arrow's confidence means something.
     */
    @Test
    public void itsConfidenceIsHonest() {
        int claimed = 0;
        int within = 0;
        int badlyWrong = 0;
        for (int seed = 0; seed < 200; seed++) {
            final SearchSimulation sim = new SearchSimulation(seed + 5000, false, 4 + seed % 8);
            final TagLocator locator = new TagLocator(new Random(seed), null);
            double px = 0;
            double py = 0;
            double facing = 0;
            for (int leg = 0; leg < 3; leg++) {
                for (int s = 0; s < 6; s++) {
                    px += 0.65 * Math.sin(Math.toRadians(facing));
                    py += 0.65 * Math.cos(Math.toRadians(facing));
                    locator.step(facing, 0.65);
                    locator.observe(facing, sim.rssiAt(px, py, facing), 1.0);
                }
                facing += 120;
            }
            final TagLocator.Estimate e = locator.estimate();
            if (e.quality == TagLocator.Quality.NONE) {
                continue;
            }
            claimed++;
            final double truth = Math.toDegrees(Math.atan2(sim.tagX - px, sim.tagY - py));
            final double error = Math.abs(TagLocator.difference(truth, e.bearingDeg));
            if (error <= 2 * e.bearingSpreadDeg) {
                within++;
            }
            if (e.quality == TagLocator.Quality.GOOD && error > 60) {
                badlyWrong++;
            }
        }
        assertTrue("only " + claimed + " walks gave a direction", claimed >= 100);
        assertTrue(within + " of " + claimed + " within twice the spread", within >= claimed * 0.85);
        assertTrue(badlyWrong + " confident arrows off by more than 60 degrees", badlyWrong <= claimed * 0.05);
    }

    /** Standing still says how far, roughly, and not which way. */
    @Test
    public void standingStillGivesNoArrow() {
        int arrows = 0;
        for (int seed = 0; seed < 100; seed++) {
            final SearchSimulation sim = new SearchSimulation(seed, true, 6);
            final TagLocator locator = new TagLocator(new Random(seed), null);
            for (int i = 0; i < 40; i++) {
                locator.observe(0, sim.rssiAt(0, 0, 0), TagLocator.CONNECTED_WEIGHT);
            }
            if (locator.estimate().quality == TagLocator.Quality.GOOD) {
                arrows++;
            }
        }
        assertTrue(arrows + " confident arrows from standing still", arrows <= 5);
    }

    @Test
    public void distancesAfterAShortWalkAreInTheRightRange() {
        final double[] errors = new double[100];
        for (int seed = 0; seed < 100; seed++) {
            final SearchSimulation sim = new SearchSimulation(seed + 1000, false, 3 + (seed % 10));
            errors[seed] = sim.lWalk(new TagLocator(new Random(seed), null), true)[1];
        }
        Arrays.sort(errors);
        assertTrue("median relative distance error " + errors[50], errors[50] < 0.45);
    }

    /** A remembered strength at one metre makes the first distance better (about a fifth, from three readings). */
    @Test
    public void aRememberedReferenceNarrowsTheFirstDistance() {
        double without = 0;
        double with = 0;
        for (int seed = 0; seed < 100; seed++) {
            final SearchSimulation sim = new SearchSimulation(seed + 77, false, 5);
            final double truth = Math.hypot(sim.tagX, sim.tagY);
            final TagLocator blind = new TagLocator(new Random(seed), null);
            final TagLocator primed = new TagLocator(new Random(seed), sim.trueRef);
            for (int i = 0; i < 3; i++) {
                final int rssi = sim.rssiAt(0, 0, 0);
                blind.observe(Double.NaN, rssi, 1.0);
                primed.observe(Double.NaN, rssi, 1.0);
            }
            without += Math.abs(Math.log(blind.estimate().distanceM / truth));
            with += Math.abs(Math.log(primed.estimate().distanceM / truth));
        }
        assertTrue("with " + with + " without " + without, with < without * 0.9);
    }

    @Test
    public void nothingIsClaimedBeforeAReading() {
        final TagLocator locator = new TagLocator(new Random(1), null);
        locator.step(0, 0.65);
        locator.observe(0, 0, 1.0);
        final TagLocator.Estimate e = locator.estimate();
        assertEquals(TagLocator.Quality.NONE, e.quality);
        assertTrue(Double.isNaN(e.distanceM));
        assertFalse(locator.hasReadings());
        assertEquals(0.65, locator.walkedMetres(), 1e-9);
    }

    @Test
    public void anglesWrapTheShortWayRound() {
        assertEquals(20, TagLocator.difference(350, 10), 1e-9);
        assertEquals(-20, TagLocator.difference(10, 350), 1e-9);
        assertEquals(350, TagLocator.normalise(-10), 1e-9);
    }
}
