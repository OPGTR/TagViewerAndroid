package dev.wander.android.opentagviewer.found;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class FoundDecisionTest {

    private static final long ARMED = 1_800_000_000_000L;

    @Test
    public void nothingIsFoundWhileOff() {
        assertFalse(FoundDecision.isFound(null, ARMED + 1));
    }

    @Test
    public void aReportObservedAfterArmingIsFound() {
        assertTrue(FoundDecision.isFound(ARMED, ARMED + 5 * 60_000L));
    }

    /** A fetch bringing back yesterday's position is not news - see the class comment. */
    @Test
    public void anOldReportFetchedLaterIsNotFound() {
        assertFalse(FoundDecision.isFound(ARMED, ARMED - 24 * 3_600_000L));
    }

    @Test
    public void allowsForClockSkew() {
        assertTrue(FoundDecision.isFound(ARMED, ARMED - 30_000L));
        assertFalse(FoundDecision.isFound(ARMED, ARMED - FoundDecision.CLOCK_SLACK_MS - 1));
    }
}
