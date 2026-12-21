package dev.wander.android.opentagviewer.ui.find;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class HeadingTest {

    /**
     * A device-to-world rotation (East, North, Up), row-major, for a phone turned to {@code yawDeg}
     * clockwise from north and tilted back by {@code pitchDeg} from lying flat (0 flat, 90 upright).
     */
    private static float[] phone(final double yawDeg, final double pitchDeg) {
        final double y = Math.toRadians(yawDeg);
        final double p = Math.toRadians(pitchDeg);
        // Flat phone: device Y = forward, Z = up. Pitch rotates about the device X axis.
        // Forward horizontal unit vector at this yaw, and right-hand unit vector.
        final double[] fwd = {Math.sin(y), Math.cos(y), 0};
        final double[] right = {Math.cos(y), -Math.sin(y), 0};
        final double[] up = {0, 0, 1};
        final double[] dx = right;
        final double[] dy = {fwd[0] * Math.cos(p) + up[0] * Math.sin(p),
                fwd[1] * Math.cos(p) + up[1] * Math.sin(p), Math.sin(p)};
        final double[] dz = {-fwd[0] * Math.sin(p) + up[0] * Math.cos(p),
                -fwd[1] * Math.sin(p) + up[1] * Math.cos(p), Math.cos(p)};
        return new float[] {
                (float) dx[0], (float) dy[0], (float) dz[0],
                (float) dx[1], (float) dy[1], (float) dz[1],
                (float) dx[2], (float) dy[2], (float) dz[2],
        };
    }

    @Test
    public void aFlatPhoneFacesWhereItsTopEdgePoints() {
        for (final double yaw : new double[] {0, 37, 90, 180, 271}) {
            assertEquals(yaw, Heading.degreesFrom(phone(yaw, 0)), 0.01);
        }
    }

    @Test
    public void anUprightPhoneFacesWhereItsBackPoints() {
        for (final double yaw : new double[] {0, 37, 90, 180, 271}) {
            assertEquals(yaw, Heading.degreesFrom(phone(yaw, 90)), 0.01);
        }
    }

    /** Tilting between the two postures must not make the heading jump. */
    @Test
    public void tiltingTheSamePhoneKeepsTheSameHeading() {
        for (double pitch = 0; pitch <= 90; pitch += 5) {
            assertEquals("at pitch " + pitch, 123, Heading.degreesFrom(phone(123, pitch)), 0.01);
        }
    }

    @Test
    public void aDegenerateMatrixHasNoHeading() {
        assertTrue(Double.isNaN(Heading.degreesFrom(new float[9])));
    }

    @Test
    public void smoothingTakesTheShortWayRound() {
        assertEquals(355, Heading.smooth(350, 0, 0.5), 1e-9);
        assertEquals(5, Heading.smooth(10, 0, 0.5), 1e-9);
        assertEquals(42, Heading.smooth(Double.NaN, 42, 0.2), 1e-9);
    }
}
