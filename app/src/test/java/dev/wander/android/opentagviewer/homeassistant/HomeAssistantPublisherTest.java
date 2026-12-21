package dev.wander.android.opentagviewer.homeassistant;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import dev.wander.android.opentagviewer.source.ExternalAccessory;

public class HomeAssistantPublisherTest {
    private static final long NOW = 1_800_000_000_000L;

    private static HomeAssistantPublisher.LastSent never() {
        return new HomeAssistantPublisher.LastSent(0, 0, 0, 0);
    }

    private static HomeAssistantPublisher.LastSent sent(final long reportTs, final long sentAt) {
        return new HomeAssistantPublisher.LastSent(reportTs, sentAt, 48.8566, 2.3522);
    }

    @Test
    public void theFirstReportOfATagIsSent() {
        assertTrue(HomeAssistantPublisher.shouldSend(never(), NOW - 5000, 48.85, 2.35, NOW));
    }

    @Test
    public void anOlderOrSameReportIsNeverSent() {
        assertFalse(HomeAssistantPublisher.shouldSend(sent(NOW - 1000, NOW - 600_000), NOW - 1000, 0, 0, NOW));
        assertFalse(HomeAssistantPublisher.shouldSend(sent(NOW - 1000, NOW - 600_000), NOW - 2000, 0, 0, NOW));
    }

    /** A tag on a desk, heard every few seconds, is not a request every few seconds. */
    @Test
    public void aNewerReportInTheSamePlaceWaitsAMinute() {
        assertFalse(HomeAssistantPublisher.shouldSend(sent(NOW - 10_000, NOW - 10_000),
                NOW - 1000, 48.8566, 2.3522, NOW));
        assertTrue(HomeAssistantPublisher.shouldSend(sent(NOW - 120_000, NOW - 61_000),
                NOW - 1000, 48.8566, 2.3522, NOW));
    }

    @Test
    public void aRealMoveIsSentAtOnce() {
        // About 110 m north
        assertTrue(HomeAssistantPublisher.shouldSend(sent(NOW - 10_000, NOW - 10_000),
                NOW - 1000, 48.8576, 2.3522, NOW));
    }

    @Test
    public void distancesAreRoughlyRight() {
        assertEquals(111_195, HomeAssistantPublisher.metresBetween(0, 0, 1, 0), 50);
    }

    @Test
    public void deviceIdsAreStablePerTagAndDoNotShowTheTagsId() {
        final String a = HomeAssistantPublisher.deviceIdFor("SERIAL-ABC");
        assertEquals(a, HomeAssistantPublisher.deviceIdFor("SERIAL-ABC"));
        assertNotEquals(a, HomeAssistantPublisher.deviceIdFor("SERIAL-ABD"));
        assertFalse(a.contains("SERIAL"));
        assertTrue(a.matches("opentagviewer_[0-9a-f]{16}"));
    }

    @Test
    public void makersAndModelsFollowTheKindOfDevice() {
        assertArrayEquals(new String[] {"Apple", "AirTag"}, HomeAssistantPublisher.makerAndModel(null, true));
        assertArrayEquals(new String[] {"Apple", "Find My"}, HomeAssistantPublisher.makerAndModel(null, false));
        assertArrayEquals(new String[] {"Samsung", "SmartThings Find"}, HomeAssistantPublisher.makerAndModel(
                ExternalAccessory.newSamsung("d", "u", "Keys", "TAG"), false));
        assertArrayEquals(new String[] {"Google", "Find Hub"}, HomeAssistantPublisher.makerAndModel(
                ExternalAccessory.newGoogle("g", "G"), false));
    }
}
