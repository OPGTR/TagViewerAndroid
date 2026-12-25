package dev.wander.android.opentagviewer.ui.find;

/**
 * Which way the person holding the phone is facing, from a rotation matrix as
 * {@code SensorManager.getRotationMatrixFromVector} fills it.
 *
 * <p>"Facing" depends on how the phone is held. Flat in front of the chest, the top edge (the
 * device's Y axis) points ahead. Held upright, as for the camera, the top edge points at the sky
 * and the back of the phone (-Z) points ahead. Both project to the same compass direction when the
 * phone is only tilted forward or back, so this takes whichever of the two lies more horizontally
 * and the heading does not jump as the phone tilts between the two postures.
 *
 * <p>The matrix maps device coordinates to world ones, East, North, Up, row-major. Pure arithmetic,
 * so it is tested on the JVM.
 */
public final class Heading {

    private Heading() {
    }

    /** Compass heading in degrees [0, 360), or NaN for a matrix with no usable horizontal axis. */
    public static double degreesFrom(final float[] r) {
        // Column 1: the device's Y axis in world coordinates.
        final double yEast = r[1];
        final double yNorth = r[4];
        // Column 2, negated: the direction the back of the phone faces.
        final double backEast = -r[2];
        final double backNorth = -r[5];

        final double yFlat = Math.hypot(yEast, yNorth);
        final double backFlat = Math.hypot(backEast, backNorth);
        if (Math.max(yFlat, backFlat) < 1e-3) {
            return Double.NaN;
        }
        final double deg = yFlat >= backFlat
                ? Math.toDegrees(Math.atan2(yEast, yNorth))
                : Math.toDegrees(Math.atan2(backEast, backNorth));
        return deg < 0 ? deg + 360.0 : deg;
    }

    /**
     * Moves {@code current} a fraction of the way towards {@code target}, the short way round.
     * Compass readings jitter by a few degrees; this keeps the arrow from trembling.
     */
    public static double smooth(final double current, final double target, final double alpha) {
        if (Double.isNaN(current)) {
            return target;
        }
        if (Double.isNaN(target)) {
            return current;
        }
        double diff = (target - current) % 360.0;
        if (diff > 180.0) {
            diff -= 360.0;
        } else if (diff < -180.0) {
            diff += 360.0;
        }
        final double next = (current + alpha * diff) % 360.0;
        return next < 0 ? next + 360.0 : next;
    }
}
