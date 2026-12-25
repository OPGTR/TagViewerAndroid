package dev.wander.android.opentagviewer.ui.maps;

import java.util.ArrayList;
import java.util.List;

/** A gentle bow between two places, to point from one to the other without posing as a route. */
public final class PointerCurve {
    private PointerCurve() {
    }

    private static final int STEPS = 28;
    /** How far the middle stands off the straight line, as a share of its length. */
    private static final double BOW = 0.14;

    public static List<MapPolyline.LatLng> between(final double lat1, final double lon1,
                                                   final double lat2, final double lon2) {
        // On a plane where a step east is as long as one north, or the bow would lean with latitude
        final double squeeze = Math.max(0.01, Math.cos(Math.toRadians((lat1 + lat2) / 2)));
        final double dx = (lon2 - lon1) * squeeze;
        final double dy = lat2 - lat1;
        // To the left of an eastward line, so the curve arches over rather than sags
        final double side = dx >= 0 ? 1 : -1;
        final double cx = dx / 2 - dy * BOW * 2 * side;
        final double cy = dy / 2 + dx * BOW * 2 * side;

        final List<MapPolyline.LatLng> points = new ArrayList<>(STEPS + 1);
        for (int i = 0; i <= STEPS; i++) {
            final double t = (double) i / STEPS;
            final double x = 2 * (1 - t) * t * cx + t * t * dx;
            final double y = 2 * (1 - t) * t * cy + t * t * dy;
            points.add(new MapPolyline.LatLng(lat1 + y, lon1 + x / squeeze));
        }
        return points;
    }
}
