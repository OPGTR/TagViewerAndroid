package dev.wander.android.opentagviewer.ui.findmy;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class FindMyListTest {

    private static final double HOME_LAT = 48.0795;
    private static final double HOME_LON = 7.2870;

    private static final FindMyList.Input BAG = FindMyList.Input.builder()
            .beaconId("bag").name("Sac à dos").emoji("🎒").device(false)
            .build();
    private static final FindMyList.Input KEYS = FindMyList.Input.builder()
            .beaconId("keys").name("Clés").device(false)
            .latitude(48.0795).longitude(7.3005).lastSeenMs(1L).address("Rue du Galz")
            .build();
    private static final FindMyList.Input IPAD = FindMyList.Input.builder()
            .beaconId("ipad").name("iPad").device(true)
            .latitude(HOME_LAT).longitude(HOME_LON).lastSeenMs(2L)
            .build();

    @Test
    public void itemsAndDevicesAreSplit() {
        final List<FindMyList.Row> items = FindMyList.rowsFor(
                FindMyList.Tab.ITEMS, List.of(BAG, KEYS, IPAD), null, null);
        final List<FindMyList.Row> devices = FindMyList.rowsFor(
                FindMyList.Tab.DEVICES, List.of(BAG, KEYS, IPAD), null, null);

        assertEquals(2, items.size());
        assertEquals("bag", items.get(0).getBeaconId());
        assertEquals("keys", items.get(1).getBeaconId());
        assertEquals(1, devices.size());
        assertEquals("ipad", devices.get(0).getBeaconId());
    }

    /** The whole point: an item with no report yet still has a row. */
    @Test
    public void anItemWithNoLocationStillGetsARow() {
        final FindMyList.Row bag = FindMyList.rowsFor(
                FindMyList.Tab.ITEMS, List.of(BAG), HOME_LAT, HOME_LON).get(0);
        assertFalse(bag.isHasLocation());
        assertNull(bag.getDistanceMetres());
    }

    @Test
    public void heardNearbyReadsAsWithYou() {
        final FindMyList.Input heard = FindMyList.Input.builder()
                .beaconId("bag").name("Sac").device(false).heardNearbyNow(true).build();
        final FindMyList.Row row = FindMyList.rowsFor(
                FindMyList.Tab.ITEMS, List.of(heard), null, null).get(0);
        assertTrue(row.isWithYou());
        assertTrue(row.isHasLocation());
    }

    @Test
    public void distanceIsComputedWhenBothPositionsAreKnown() {
        final FindMyList.Row keys = FindMyList.rowsFor(
                FindMyList.Tab.ITEMS, List.of(KEYS), HOME_LAT, HOME_LON).get(0);
        // 0.0135 degrees of longitude at 48 degrees north is about 1.0 km.
        assertEquals(1004, keys.getDistanceMetres(), 15);
    }

    @Test
    public void noDistanceWithoutMyPosition() {
        assertNull(FindMyList.rowsFor(FindMyList.Tab.ITEMS, List.of(KEYS), null, null)
                .get(0).getDistanceMetres());
    }

    @Test
    public void haversineMatchesAKnownDistance() {
        // Paris (Notre-Dame) to Strasbourg (cathedral): about 397 km.
        assertEquals(397_000, FindMyList.metresBetween(48.8530, 2.3499, 48.5818, 7.7509), 3_000);
    }

    @Test
    public void distancesAreWordedSensibly() {
        assertEquals(10, FindMyList.DistanceText.of(3).getMetres());
        assertFalse(FindMyList.DistanceText.of(3).isKilometres());
        assertEquals(350, FindMyList.DistanceText.of(347).getMetres());
        assertTrue(FindMyList.DistanceText.of(996).isKilometres());
        assertEquals(1.0, FindMyList.DistanceText.of(996).getKm(), 0);
        assertEquals(2.3, FindMyList.DistanceText.of(2_340).getKm(), 0);
        assertEquals(1, FindMyList.DistanceText.of(2_340).getKmDecimals());
        assertEquals(42.0, FindMyList.DistanceText.of(41_700).getKm(), 0);
        assertEquals(0, FindMyList.DistanceText.of(41_700).getKmDecimals());
    }

    @Test
    public void searchingIgnoresCaseAndAccentsAndLooksAtTheAddress() {
        final List<FindMyList.Row> rows = List.of(
                FindMyList.Row.builder().beaconId("a").name("Clé").address("Rue du Galz").build(),
                FindMyList.Row.builder().beaconId("b").name("Portefeuille").build());

        assertEquals(rows, FindMyList.matching(rows, null));
        assertEquals(rows, FindMyList.matching(rows, "  "));
        assertEquals(rows.subList(0, 1), FindMyList.matching(rows, "cle"));
        assertEquals("every word, in any order", rows.subList(0, 1), FindMyList.matching(rows, "GALZ clé"));
        assertEquals(rows.subList(1, 2), FindMyList.matching(rows, "feuil"));
        assertEquals(List.of(), FindMyList.matching(rows, "clé feuil"));
    }
}
