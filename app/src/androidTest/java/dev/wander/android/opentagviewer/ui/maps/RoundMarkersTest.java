package dev.wander.android.opentagviewer.ui.maps;

import static androidx.test.platform.app.InstrumentationRegistry.getInstrumentation;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.core.graphics.ColorUtils;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.google.android.material.color.MaterialColors;

import org.junit.Test;
import org.junit.runner.RunWith;

import dev.wander.android.opentagviewer.R;

/**
 * The map's round markers, read back from the pixels.
 *
 * <p>A marker is drawn by hand onto a bitmap, so nothing throws when it is wrong: a pin here once
 * landed at 1.23:1 against its own icon - present, correct and invisible.
 */
@RunWith(AndroidJUnit4.class)
public class RoundMarkersTest {
    /** WCAG for non-text. */
    private static final double MINIMUM_CONTRAST = 3.0d;

    private static Context themed(final boolean night) {
        final Context base = getInstrumentation().getTargetContext();
        final Configuration configuration = new Configuration(base.getResources().getConfiguration());
        configuration.uiMode = (configuration.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                | (night ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
        return new ContextThemeWrapper(
                base.createConfigurationContext(configuration), R.style.Theme_OpenTagViewer);
    }

    private static Bitmap marker(final Context context, final String emoji, final boolean selected) {
        return RoundMarkers.forTag(context, emoji, R.drawable.apple, true, selected);
    }

    /** Just inside the disc's left edge: past the ring and shadow, short of the icon. */
    private static int fillOf(final Bitmap marker) {
        return marker.getPixel(Math.round(marker.getWidth() * .20f), marker.getHeight() / 2);
    }

    @Test
    public void theIconIsLegibleOnItsDisc() {
        for (final boolean night : new boolean[]{false, true}) {
            for (final boolean selected : new boolean[]{false, true}) {
                final Context context = themed(night);
                final Bitmap marker = marker(context, null, selected);
                final int fill = fillOf(marker);
                assertEquals("the disc is see-through", 255, Color.alpha(fill));

                double best = 0;
                for (int x = marker.getWidth() / 3; x < marker.getWidth() * 2 / 3; x++) {
                    for (int y = marker.getHeight() / 3; y < marker.getHeight() * 2 / 3; y++) {
                        best = Math.max(best, ColorUtils.calculateContrast(
                                marker.getPixel(x, y) | 0xFF000000, fill));
                    }
                }
                assertTrue("night=" + night + " selected=" + selected + ": " + best
                        + ":1 is the most the icon stands out", best >= MINIMUM_CONTRAST);
            }
        }
    }

    @Test
    public void theSelectedTagStandsOutFromTheRest() {
        final Context context = themed(true);
        final Bitmap plain = marker(context, "🚲", false);
        final Bitmap selected = marker(context, "🚲", true);

        assertTrue("the selected marker is not larger", selected.getWidth() > plain.getWidth());
        assertEquals("the selected disc is not the theme's tertiary colour",
                MaterialColors.getColor(context, com.google.android.material.R.attr.colorTertiary, 0),
                fillOf(selected));
        assertNotEquals(fillOf(plain), fillOf(selected));
    }

    /** Neither map moves the picture: the anchor is the centre, so the disc has to be centred. */
    @Test
    public void anEmojiSitsInTheMiddle() {
        final Bitmap marker = marker(themed(true), "🚲", true);
        final int fill = fillOf(marker);
        final int inset = marker.getWidth() / 5;
        int minX = marker.getWidth();
        int minY = marker.getHeight();
        int maxX = -1;
        int maxY = -1;
        for (int x = inset; x < marker.getWidth() - inset; x++) {
            for (int y = inset; y < marker.getHeight() - inset; y++) {
                final int pixel = marker.getPixel(x, y);
                if (Math.abs(Color.red(pixel) - Color.red(fill)) < 24
                        && Math.abs(Color.green(pixel) - Color.green(fill)) < 24
                        && Math.abs(Color.blue(pixel) - Color.blue(fill)) < 24) {
                    continue;
                }
                minX = Math.min(minX, x);
                minY = Math.min(minY, y);
                maxX = Math.max(maxX, x);
                maxY = Math.max(maxY, y);
            }
        }
        assertTrue("nothing was drawn on the disc", maxX >= 0);
        final float slack = marker.getWidth() * .06f;
        assertEquals(marker.getWidth() / 2f, (minX + maxX) / 2f, slack);
        assertEquals(marker.getHeight() / 2f, (minY + maxY) / 2f, slack);
    }

    /** The cache must not hand one theme the other's marker. */
    @Test
    public void twoThemesDoNotShareOneMarker() {
        final Bitmap light = marker(themed(false), "🚲", false);
        final Bitmap dark = marker(themed(true), "🚲", false);
        assertNotEquals(fillOf(light), fillOf(dark));
        assertSame("the same marker was drawn twice", dark, marker(themed(true), "🚲", false));
    }
}
