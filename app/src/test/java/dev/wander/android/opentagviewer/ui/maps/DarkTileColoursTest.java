package dev.wander.android.opentagviewer.ui.maps;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The colours of openstreetmap-carto, which are what the tiles are drawn in. */
public class DarkTileColoursTest {
    private static final int LAND = 0xFFF2EFE9;
    private static final int RESIDENTIAL = 0xFFE0DFDF;
    private static final int BUILDING = 0xFFD9D0C9;
    private static final int WHITE_ROAD = 0xFFFFFFFF;
    private static final int[] BIG_ROADS = {0xFFF7FABF, 0xFFFCD6A4, 0xFFF9B29C, 0xFFE892A2};
    private static final int WATER = 0xFFAAD3DF;
    private static final int PARK = 0xFFC8FACC;
    private static final int GRASS = 0xFFCDEBB0;
    private static final int LABEL = 0xFF333333;

    private static double light(final int argb) {
        return .299 * (argb >> 16 & 0xFF) + .587 * (argb >> 8 & 0xFF) + .114 * (argb & 0xFF);
    }

    private static double mapped(final int argb) {
        return light(DarkTileColours.recolour(argb));
    }

    @Test
    public void landIsDark() {
        for (final int land : new int[]{LAND, RESIDENTIAL, BUILDING}) {
            assertTrue(Integer.toHexString(land) + " came out " + mapped(land), mapped(land) < 50);
        }
    }

    /** What an inverted map gets wrong: roads have to be lighter than what they cross. */
    @Test
    public void everyRoadIsLighterThanTheLandItCrosses() {
        for (final int land : new int[]{LAND, RESIDENTIAL}) {
            assertTrue(mapped(WHITE_ROAD) > mapped(land) + 15);
            for (final int road : BIG_ROADS) {
                assertTrue(Integer.toHexString(road) + ": " + mapped(road) + " against " + mapped(land),
                        mapped(road) > mapped(land) + 8);
            }
        }
    }

    @Test
    public void labelsAreLightOnDark() {
        assertTrue("came out " + mapped(LABEL), mapped(LABEL) > 150);
    }

    @Test
    public void waterIsBlueAndParksAreGreen() {
        final int water = DarkTileColours.recolour(WATER);
        assertTrue((water & 0xFF) > (water >> 16 & 0xFF) + 15);
        assertTrue(light(water) < 60);
        for (final int park : new int[]{PARK, GRASS}) {
            final int out = DarkTileColours.recolour(park);
            assertTrue(Integer.toHexString(out), (out >> 8 & 0xFF) > (out >> 16 & 0xFF) + 4);
            assertTrue(Integer.toHexString(out), (out >> 8 & 0xFF) > (out & 0xFF) + 2);
            assertTrue(light(out) < 60);
        }
    }

    /** The motorway yellow is not taken for a park: red and green are close on it. */
    @Test
    public void aYellowRoadIsNotGreen() {
        final int out = DarkTileColours.recolour(BIG_ROADS[0]);
        assertTrue(Integer.toHexString(out), (out >> 8 & 0xFF) - (out >> 16 & 0xFF) < 8);
    }

    @Test
    public void aWholeTileIsThePixelsOneByOneAndKeepsItsAlpha() {
        final int[] tile = {LAND, LAND, WATER, 0x80FFFFFF, LAND, 0, WHITE_ROAD};
        final int[] expected = new int[tile.length];
        for (int i = 0; i < tile.length; i++) {
            expected[i] = DarkTileColours.recolour(tile[i]);
        }
        DarkTileColours.recolour(tile);
        assertArrayEquals(expected, tile);
        assertEquals(0x80, tile[3] >>> 24);
        assertEquals(0, tile[5] >>> 24);
    }
}
