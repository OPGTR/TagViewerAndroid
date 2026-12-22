package dev.wander.android.opentagviewer.ui.maps;

/**
 * The arithmetic behind the card's three tiles: how far, how long on foot, how certain.
 *
 * <p>The walking time is an estimate from the straight line, with no route asked of anybody: a
 * route service would have to be told where the tag is.
 */
public final class TagDistance {
    private TagDistance() {
    }

    /** 4.8 km/h, an ordinary walking pace. */
    private static final double METRES_PER_MINUTE = 80;
    /** Streets are longer than the straight line, by about a quarter in a town. */
    private static final double DETOUR = 1.25;
    /** Past half a day on foot, a walking time stops being one. */
    private static final int TOO_FAR_MINUTES = 12 * 60;

    /** Minutes on foot, at least 1, or -1 when it is too far to be worth saying. */
    public static int walkingMinutes(final double straightLineMetres) {
        final int minutes = (int) Math.max(1, Math.round(straightLineMetres * DETOUR / METRES_PER_MINUTE));
        return minutes > TOO_FAR_MINUTES ? -1 : minutes;
    }

    /**
     * The radius to draw and state for a report's accuracy, or -1 when the report gives none.
     * Zero is "not given" in every source, never "exact".
     */
    public static int accuracyMetres(final long reported) {
        return reported <= 0 ? -1 : (int) Math.min(reported, 100_000);
    }
}
