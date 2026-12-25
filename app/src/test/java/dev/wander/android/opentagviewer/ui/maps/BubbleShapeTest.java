package dev.wander.android.opentagviewer.ui.maps;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.util.List;

/** At a Galaxy S25 Ultra's size, 384dp by 2.8125, with a card 330dp high over the tab bar. */
public class BubbleShapeTest {
    private static final float DP = 2.8125f;
    private static final float TRAVEL = 338 * DP;
    private static final float TAB = 100 * DP;
    private static final int STEPS = 400;

    private final BubbleShape shape = new BubbleShape(DP);
    private final BubbleShape.Box card = new BubbleShape.Box();
    private final BubbleShape.Box bar = new BubbleShape.Box();

    @Before
    public void aCardOverTheBar() {
        this.card.set(20 * DP, 400 * DP, 344 * DP, 330 * DP, 28 * DP);
        this.bar.set(16 * DP, 738 * DP, 352 * DP, 62 * DP, 100 * DP);
    }

    private void at(final float share) {
        this.shape.at(this.card, this.bar, TRAVEL * share, TAB, 0, 42 * DP, 60 * DP);
    }

    /** Where the panels' own glass takes over again, or there is a jump at the end of every swipe. */
    @Test
    public void itStartsAsTheCardAndEndsAsTheBar() {
        this.at(0);
        assertBox(this.card, this.shape.card, .01f);
        assertBox(this.bar, this.shape.bar, .01f);
        assertEquals(1, this.shape.scale, 0);
        assertEquals(1, this.shape.content, 0);

        this.at(1);
        for (final float[] loop : this.shape.outline()) {
            for (int i = 0; i < loop.length; i += 2) {
                assertEquals("not on the edge of the bar", 0,
                        this.bar.distance(loop[i], loop[i + 1]), DP);
            }
        }
        assertEquals(0, this.shape.icon, 0);
        assertEquals(0, this.shape.lift, 0);
    }

    @Test
    public void theTopStaysUnderTheFinger() {
        for (int i = 0; i <= STEPS; i++) {
            this.at(i / (float) STEPS);
            assertEquals(this.card.y + TRAVEL * i / STEPS, this.shape.card.y, .01f);
        }
    }

    /** No size may jump: one step of the finger is under a dp here, and nothing outruns it far. */
    @Test
    public void nothingJumpsOnTheWay() {
        this.at(0);
        float w = this.shape.card.w;
        float h = this.shape.card.h;
        float x = this.shape.card.middle();
        float iconX = this.shape.iconX;
        float iconY = this.shape.iconY;
        for (int i = 1; i <= STEPS; i++) {
            this.at(i / (float) STEPS);
            final String where = " jumped at " + i + " of " + STEPS;
            assertEquals("the width" + where, w, this.shape.card.w, 4 * DP);
            assertEquals("the height" + where, h, this.shape.card.h, 4 * DP);
            assertEquals("the middle" + where, x, this.shape.card.middle(), 4 * DP);
            assertEquals("the icon" + where, iconX, this.shape.iconX, 4 * DP);
            assertEquals("the icon" + where, iconY, this.shape.iconY, 4 * DP);
            w = this.shape.card.w;
            h = this.shape.card.h;
            x = this.shape.card.middle();
            iconX = this.shape.iconX;
            iconY = this.shape.iconY;
        }
    }

    /** Apart while it is a card, then a bubble by its tab, then one with the bar - once, not in and out. */
    @Test
    public void theyJoinOnceAndForGood() {
        boolean one = false;
        for (int i = 0; i <= STEPS; i++) {
            final float p = i / (float) STEPS;
            this.at(p);
            final boolean overlap = this.shape.card.y + this.shape.card.h > this.bar.y;
            if (!this.shape.joined) {
                assertFalse("two panes of glass over each other at " + p, overlap);
                assertFalse("came apart at " + p, one);
                continue;
            }
            assertEquals("a jump in the light as they join", 1, this.shape.litAsOne, .01f);
            final int loops = this.shape.outline().size();
            assertTrue(loops + " pieces at " + p, loops == 1 || (loops == 2 && !one));
            one |= loops == 1;
        }
        assertTrue(one);
        this.at(.7f);
        assertEquals("the bubble is not over its tab", TAB, this.shape.card.middle(), DP);
    }

    @Test
    public void theUndersideOfTheBarStaysWhereItIs() {
        for (int i = 200; i <= STEPS; i++) {
            this.at(i / (float) STEPS);
            float lowest = 0;
            for (final float[] loop : this.shape.outline()) {
                for (int k = 1; k < loop.length; k += 2) {
                    lowest = Math.max(lowest, loop[k]);
                }
            }
            assertEquals("at step " + i, this.bar.y + this.bar.h, lowest, .5f * DP);
        }
    }

    /** Over the first tab or the last, the bubble is close to an end of the bar. */
    @Test
    public void theEndsOfTheBarStayWhereTheyAre() {
        for (final float tab : new float[] {78 * DP, 306 * DP}) {
            for (int i = 200; i <= STEPS; i++) {
                this.shape.at(this.card, this.bar, TRAVEL * i / STEPS, tab, 0, 42 * DP, 60 * DP);
                for (final float[] loop : this.shape.outline()) {
                    for (int k = 0; k < loop.length; k += 2) {
                        // The bubble itself is over the bar well before this
                        assertTrue("pushed out at step " + i, loop[k] > this.bar.x - DP
                                && loop[k] < this.bar.x + this.bar.w + DP);
                    }
                }
            }
        }
    }

    /** What is traced is the shape: its points are on the edge, and it closes without a gap. */
    @Test
    public void theOutlineIsClosed() {
        for (int i = 180; i <= STEPS; i++) {
            this.at(i / (float) STEPS);
            final List<float[]> loops = this.shape.outline();
            for (final float[] loop : loops) {
                for (int k = 0; k < loop.length; k += 2) {
                    final int then = (k + 2) % loop.length;
                    final double gap = Math.hypot(loop[k] - loop[then], loop[k + 1] - loop[then + 1]);
                    assertTrue("a gap of " + gap / DP + "dp at step " + i, gap < 8 * DP);
                }
            }
        }
    }

    /** A short card, as when the screen is on its side, is no taller for being on its way. */
    @Test
    public void aLowCardNeverGrowsPastTheBar() {
        this.card.set(20 * DP, 580 * DP, 344 * DP, 150 * DP, 28 * DP);
        for (int i = 0; i <= STEPS; i++) {
            this.shape.at(this.card, this.bar, 158 * DP * i / STEPS, TAB, 0, 42 * DP, 60 * DP);
            assertTrue(this.shape.card.h <= this.card.h + .01f);
            assertTrue(this.shape.card.y + this.shape.card.h <= this.bar.y + this.bar.h);
            assertTrue("two panes over each other at step " + i, this.shape.joined
                    || this.shape.card.y + this.shape.card.h <= this.bar.y);
        }
    }

    private static void assertBox(final BubbleShape.Box wanted, final BubbleShape.Box got, final float by) {
        assertEquals(wanted.x, got.x, by);
        assertEquals(wanted.y, got.y, by);
        assertEquals(wanted.w, got.w, by);
        assertEquals(wanted.h, got.h, by);
        assertEquals(wanted.r, got.r, by);
    }
}
