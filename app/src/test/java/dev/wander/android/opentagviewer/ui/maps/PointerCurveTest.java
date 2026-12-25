package dev.wander.android.opentagviewer.ui.maps;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class PointerCurveTest {
    private static MapPolyline.LatLng at(final List<MapPolyline.LatLng> line, final int i) {
        return line.get(i);
    }

    @Test
    public void itStartsAtThePhoneAndEndsAtTheTag() {
        final List<MapPolyline.LatLng> line = PointerCurve.between(48.08, 7.35, 48.10, 7.30);
        assertEquals(48.08, at(line, 0).getLatitude(), 1e-9);
        assertEquals(7.35, at(line, 0).getLongitude(), 1e-9);
        assertEquals(48.10, at(line, line.size() - 1).getLatitude(), 1e-9);
        assertEquals(7.30, at(line, line.size() - 1).getLongitude(), 1e-9);
    }

    /** Over the top in both directions, never a sag. */
    @Test
    public void itArchesUpwardsEastAndWest() {
        for (final double to : new double[]{7.40, 7.30}) {
            final List<MapPolyline.LatLng> line = PointerCurve.between(48.08, 7.35, 48.08, to);
            assertTrue("to " + to, at(line, line.size() / 2).getLatitude() > 48.08);
        }
    }

    /** A bow, not a loop: the middle stands off by a small share of the length. */
    @Test
    public void theBowStaysGentle() {
        final List<MapPolyline.LatLng> line = PointerCurve.between(0, 0, 0, 1);
        final double height = at(line, line.size() / 2).getLatitude();
        assertEquals(0.14, height, 0.02);
    }
}
