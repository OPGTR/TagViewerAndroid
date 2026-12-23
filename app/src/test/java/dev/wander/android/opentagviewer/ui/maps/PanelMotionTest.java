package dev.wander.android.opentagviewer.ui.maps;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PanelMotionTest {
    private static final float TRAVEL = 1000;
    private static final float SCREEN = 2400;

    @Test
    public void letGoSlowlyItGoesToTheNearerEnd() {
        assertFalse(PanelMotion.endsHidden(400, 0, TRAVEL));
        assertTrue(PanelMotion.endsHidden(600, 0, TRAVEL));
    }

    /** The point of projecting: a short quick flick is enough, whichever way it started. */
    @Test
    public void aFlickDecidesWhereverItIsLetGo() {
        assertTrue("a flick down from the top", PanelMotion.endsHidden(60, 1500, TRAVEL));
        assertFalse("a flick up from the bottom", PanelMotion.endsHidden(940, -1500, TRAVEL));
    }

    @Test
    public void betweenTheEndsItIsUnderTheFinger() {
        for (final float at : new float[]{0, 1, 333, TRAVEL}) {
            assertEquals(at, PanelMotion.follow(at, TRAVEL, SCREEN), 0);
        }
    }

    /** It gives way at both ends, less and less, and never lets go. */
    @Test
    public void pastTheEndsItResists() {
        float before = 0;
        float step = Float.MAX_VALUE;
        for (int pull = 100; pull <= 2000; pull += 100) {
            final float given = -PanelMotion.follow(-pull, TRAVEL, SCREEN);
            assertTrue("stopped dead at " + pull, given > before);
            assertTrue("resisted less at " + pull, given - before < step);
            assertTrue(given < pull);
            assertEquals("the two ends differ",
                    TRAVEL + given, PanelMotion.follow(TRAVEL + pull, TRAVEL, SCREEN), .01f);
            step = given - before;
            before = given;
        }
    }

    /** Caught while past an end, it must not jump under the finger. */
    @Test
    public void pickedUpAnywhereItStaysWhereItWas() {
        for (final float at : new float[]{-300, -20, 0, 500, TRAVEL, TRAVEL + 40}) {
            assertEquals(at, PanelMotion.follow(
                    PanelMotion.unfollow(at, TRAVEL, SCREEN), TRAVEL, SCREEN), .05f);
        }
    }

    @Test
    public void theWritingIsGoneBeforeItArrives() {
        assertEquals(1, PanelMotion.contentAlpha(0, TRAVEL), 0);
        assertEquals(1, PanelMotion.contentAlpha(-50, TRAVEL), 0);
        assertEquals(0, PanelMotion.contentAlpha(TRAVEL * .9f, TRAVEL), 0);
        assertEquals("no cards, nothing to fade", 1, PanelMotion.contentAlpha(0, 0), 0);
    }
}
