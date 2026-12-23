package dev.wander.android.opentagviewer.ui.maps;

/**
 * How the panel over the map moves: the arithmetic of {@link SlidingPanelLayout}, with nothing of
 * Android in it. Distances in pixels, down is positive, 0 is fully shown.
 *
 * <p>The figures are the ones Apple gives for its own sheets (Designing Fluid Interfaces, WWDC
 * 2018): a spring described by how quickly it responds and how much it bounces, a flick carried on
 * to where it would have stopped by itself, and an edge that gives way less the further it is
 * pulled.
 */
final class PanelMotion {
    /** Per millisecond, the share of its speed a flick keeps: ordinary scrolling. */
    private static final double DECELERATION = 0.998;
    private static final float GIVE = 0.55f;

    /** Seconds the spring takes to respond. Not a duration: it settles when it settles. */
    static final float RESPONSE = 0.35f;
    /** No overshoot, for a panel that was told to move rather than thrown. */
    static final float SMOOTH = 1f;
    /** A little overshoot, for one that was thrown. */
    static final float THROWN = 0.8f;
    /** dp per second below which letting go is not a throw. */
    static final float THROW_FROM = 300f;

    private PanelMotion() {
    }

    /** How much further something moving at this speed (px/s) goes before it stops. */
    static float project(final float velocity) {
        return (float) (velocity / 1000d * DECELERATION / (1 - DECELERATION));
    }

    /** Whether a panel let go here, at this speed, comes to rest hidden. */
    static boolean endsHidden(final float offset, final float velocity, final float travel) {
        return offset + project(velocity) > travel / 2;
    }

    /** Where the panel is for a finger asking for {@code wanted}: exact between the ends, reluctant past them. */
    static float follow(final float wanted, final float travel, final float size) {
        if (wanted < 0) {
            return -give(-wanted, size);
        }
        return wanted > travel ? travel + give(wanted - travel, size) : wanted;
    }

    /** The {@code wanted} that {@link #follow} answers with this offset, to pick a moving panel up. */
    static float unfollow(final float offset, final float travel, final float size) {
        if (offset < 0) {
            return -taken(-offset, size);
        }
        return offset > travel ? travel + taken(offset - travel, size) : offset;
    }

    private static float give(final float past, final float size) {
        return past * size * GIVE / (size + GIVE * past);
    }

    private static float taken(final float given, final float size) {
        final float g = Math.min(given, size * .99f);
        return g * size / (GIVE * (size - g));
    }

    /** What is written on the panel is gone before the panel stops, so no half lines show at the edge. */
    static float contentAlpha(final float offset, final float travel) {
        if (travel <= 0) {
            return 1;
        }
        return 1 - Math.max(0, Math.min(1, (offset / travel - .35f) / .5f));
    }

    static float stiffness(final float response) {
        final double w = 2 * Math.PI / response;
        return (float) (w * w);
    }
}
