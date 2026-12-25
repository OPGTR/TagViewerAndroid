package dev.wander.android.opentagviewer.ui.glass;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;

public class BoxBlurTest {
    @Test
    public void aPlainPictureStaysPlain() {
        final int[] pixels = new int[7 * 4];
        Arrays.fill(pixels, 0xFF204060);
        final int[] expected = pixels.clone();
        BoxBlur.blur(pixels, new int[pixels.length], 7, 4, 2);
        assertArrayEquals(expected, pixels);
    }

    /** Spread the same way in both directions, on a picture that is not square. */
    @Test
    public void aDotSpreadsEvenlyBothWays() {
        final int width = 9;
        final int[] pixels = new int[width * 7];
        Arrays.fill(pixels, 0xFF000000);
        pixels[3 * width + 4] = 0xFFFFFFFF;
        BoxBlur.blur(pixels, new int[pixels.length], width, 7, 1);
        for (int y = 0; y < 7; y++) {
            for (int x = 0; x < width; x++) {
                final int blue = pixels[y * width + x] & 0xFF;
                final boolean near = Math.abs(x - 4) <= 1 && Math.abs(y - 3) <= 1;
                assertEquals(x + "," + y, near, blue > 0);
                assertTrue((pixels[y * width + x] >>> 24) == 0xFF);
            }
        }
    }
}
