package dev.wander.android.opentagviewer.ble;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Random;

public class StepDetectorTest {
    private static final double G = 9.81;

    /** Walking at {@code hz} steps a second for {@code seconds}, sampled at 50 Hz, phone tilted. */
    private static int walk(final double hz, final double amplitude, final double seconds, final long seed) {
        final StepDetector d = new StepDetector();
        final Random r = new Random(seed);
        int steps = 0;
        for (int i = 0; i < seconds * 50; i++) {
            final double t = i / 50.0;
            // A step is a sharp push and a softer landing: not a pure sine.
            final double phase = (t * hz) % 1.0;
            final double bump = amplitude * (phase < 0.3 ? Math.sin(Math.PI * phase / 0.3) : -0.35 * Math.sin(Math.PI * (phase - 0.3) / 0.7));
            final double m = G + bump + 0.25 * r.nextGaussian();
            // Split between axes as a phone held at an angle would see it.
            if (d.add((float) (m * 0.3), (float) (m * 0.7), (float) (m * Math.sqrt(1 - 0.09 - 0.49)), (long) (t * 1000))) {
                steps++;
            }
        }
        return steps;
    }

    @Test
    public void countsAnOrdinaryWalk() {
        for (long seed = 0; seed < 10; seed++) {
            final int steps = walk(1.8, 3.0, 20, seed);
            assertTrue("counted " + steps + " of 36", Math.abs(steps - 36) <= 3);
        }
    }

    @Test
    public void countsASlowCarefulWalk() {
        final int steps = walk(1.2, 2.2, 20, 3);
        assertTrue("counted " + steps + " of 24", Math.abs(steps - 24) <= 3);
    }

    @Test
    public void standingStillIsNoSteps() {
        final StepDetector d = new StepDetector();
        final Random r = new Random(1);
        int steps = 0;
        for (int i = 0; i < 1000; i++) {
            final double m = G + 0.2 * r.nextGaussian();
            if (d.add(0, 0, (float) m, i * 20L)) steps++;
        }
        assertEquals(0, steps);
    }

    /** Turning the phone round in the hand moves gravity between axes, not its size. */
    @Test
    public void turningThePhoneIsNoSteps() {
        final StepDetector d = new StepDetector();
        int steps = 0;
        for (int i = 0; i < 500; i++) {
            final double a = i * 0.05;
            if (d.add((float) (G * Math.sin(a)), 0, (float) (G * Math.cos(a)), i * 20L)) steps++;
        }
        assertEquals(0, steps);
    }

    /**
     * Standing and handling the phone - lifting it to look, small sways - moves it by under a
     * metre per second squared. Counting that as steps would walk the person through walls.
     */
    @Test
    public void handlingThePhoneWhileStandingIsNoSteps() {
        final StepDetector d = new StepDetector();
        final Random r = new Random(9);
        int steps = 0;
        for (int i = 0; i < 1500; i++) {
            final double t = i / 50.0;
            final double m = G + 0.8 * Math.sin(2 * Math.PI * 1.5 * t) * Math.sin(2 * Math.PI * 0.2 * t)
                    + 0.2 * r.nextGaussian();
            if (d.add(0, (float) (m * 0.6), (float) (m * 0.8), (long) (t * 1000))) steps++;
        }
        assertEquals(0, steps);
    }

    @Test
    public void jitterFasterThanAStepIsNotCountedTwice() {
        final int steps = walk(6.0, 3.0, 10, 5);
        assertTrue("counted " + steps, steps <= 10 * 1000 / StepDetector.MIN_INTERVAL_MS + 1);
    }
}
