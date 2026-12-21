package dev.wander.android.opentagviewer.ui.find;

import dev.wander.android.opentagviewer.R;
import dev.wander.android.opentagviewer.ble.TagLocator;

/**
 * What the Find screen says, from what {@link TagLocator} believes. Decisions only, no views, so
 * they are tested on the JVM.
 */
public final class FindTexts {

    /** Below this, the item is "here" rather than a number of metres away. */
    public static final double HERE_M = 0.7;

    private FindTexts() {
    }

    /** "Ahead", "to your right" and so on, for an angle relative to where the person faces. */
    public static int directionWords(final double relativeDeg) {
        if (Double.isNaN(relativeDeg)) {
            return 0;
        }
        final double a = Math.abs(relativeDeg);
        if (a <= FindNearbyView.FACING_DEG) {
            return R.string.find_ahead;
        }
        if (a >= 135) {
            return R.string.find_behind;
        }
        if (a < 60) {
            return relativeDeg > 0 ? R.string.find_slightly_right : R.string.find_slightly_left;
        }
        return relativeDeg > 0 ? R.string.find_to_the_right : R.string.find_to_the_left;
    }

    /**
     * The distance to show, in whole metres, or 0 for "here", or -1 when it is not known well
     * enough to show a number at all.
     */
    public static int metres(final TagLocator.Estimate estimate) {
        if (!estimate.distanceKnown || Double.isNaN(estimate.distanceM)) {
            return -1;
        }
        if (estimate.distanceM < HERE_M) {
            return 0;
        }
        return (int) Math.max(1, Math.round(estimate.distanceM));
    }

    /** The instruction under the distance. */
    public static int hint(final TagLocator.Estimate estimate, final double walkedM) {
        switch (estimate.quality) {
            case GOOD:
                return R.string.find_direction_good;
            case ROUGH:
                return R.string.find_direction_rough;
            default:
                if (estimate.readings == 0) {
                    return R.string.find_direction_turn;
                }
                // Walked a good way, heard it plenty, and still no direction: the signal is
                // bouncing around too much here for walking to help.
                if (walkedM > 25 && estimate.readings > 30) {
                    return R.string.find_direction_unclear;
                }
                return estimate.confidencePercent > 0 ? R.string.find_direction_progress
                        : R.string.find_direction_turn;
        }
    }
}
