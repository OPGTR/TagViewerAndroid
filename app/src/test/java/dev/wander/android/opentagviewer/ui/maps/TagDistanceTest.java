package dev.wander.android.opentagviewer.ui.maps;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class TagDistanceTest {
    @Test
    public void theWalkIsAQuarterLongerThanTheStraightLine() {
        assertEquals(1, TagDistance.walkingMinutes(0));
        assertEquals(1, TagDistance.walkingMinutes(64));
        assertEquals(16, TagDistance.walkingMinutes(1_000));
        assertEquals(36, TagDistance.walkingMinutes(2_300));
    }

    @Test
    public void nobodyIsToldToWalkAcrossTheCountry() {
        assertEquals(719, TagDistance.walkingMinutes(46_000));
        assertEquals(-1, TagDistance.walkingMinutes(400_000));
    }

    /** Zero means the report gave none. A circle of zero metres would claim the opposite. */
    @Test
    public void noAccuracyIsNotAPerfectOne() {
        assertEquals(-1, TagDistance.accuracyMetres(0));
        assertEquals(-1, TagDistance.accuracyMetres(-5));
        assertEquals(40, TagDistance.accuracyMetres(40));
    }
}
