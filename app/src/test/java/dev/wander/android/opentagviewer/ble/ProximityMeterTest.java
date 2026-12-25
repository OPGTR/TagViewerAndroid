package dev.wander.android.opentagviewer.ble;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ProximityMeterTest {

    @Test
    public void isColdBeforeAnyReading() {
        final ProximityMeter meter = new ProximityMeter();
        assertFalse(meter.hasReading());
        assertEquals(0, meter.level());
        assertEquals(0f, meter.fraction(), 0f);
        assertEquals(ProximityMeter.Trend.STEADY, meter.trend());
    }

    @Test
    public void readsLevelsFromSteadySignals() {
        assertEquals(0, steady(-92).level());
        assertEquals(1, steady(-80).level());
        assertEquals(2, steady(-70).level());
        assertEquals(3, steady(-60).level());
        assertEquals(ProximityMeter.MAX_LEVEL, steady(-48).level());
    }

    /** One wild packet must not flip a cold reading to hot - the whole point of smoothing. */
    @Test
    public void aSingleSpikeDoesNotJumpLevels() {
        final ProximityMeter meter = steady(-88);
        meter.add(-45);
        assertTrue("one spike moved it to " + meter.level(), meter.level() <= 1);
    }

    @Test
    public void walkingTowardsTheTagReadsAsCloser() {
        final ProximityMeter meter = steady(-85);
        for (int i = 0; i < 20; i++) {
            meter.add(-60);
        }
        assertEquals(ProximityMeter.Trend.CLOSER, meter.trend());
        assertEquals(3, meter.level());
    }

    @Test
    public void walkingAwayReadsAsFurther() {
        final ProximityMeter meter = steady(-55);
        for (int i = 0; i < 20; i++) {
            meter.add(-80);
        }
        assertEquals(ProximityMeter.Trend.FURTHER, meter.trend());
    }

    /** Noise inside the deadband is not a direction. */
    @Test
    public void jitterStaysSteady() {
        final ProximityMeter meter = new ProximityMeter();
        for (int i = 0; i < 50; i++) {
            meter.add(i % 2 == 0 ? -70 : -73);
        }
        assertEquals(ProximityMeter.Trend.STEADY, meter.trend());
    }

    /** 127 is "unknown" on some stacks; it must not count as a very strong signal. */
    @Test
    public void ignoresNonNegativeReadings() {
        final ProximityMeter meter = new ProximityMeter();
        meter.add(127).add(0);
        assertFalse(meter.hasReading());
    }

    @Test
    public void fractionIsClamped() {
        assertEquals(0f, steady(-120).fraction(), 0f);
        assertEquals(1f, steady(-30).fraction(), 0f);
        assertEquals(0.5f, steady(-70).fraction(), 0.01f);
    }

    @Test
    public void resetForgets() {
        final ProximityMeter meter = steady(-50);
        meter.reset();
        assertFalse(meter.hasReading());
        assertEquals(0, meter.level());
    }

    private static ProximityMeter steady(final int rssi) {
        final ProximityMeter meter = new ProximityMeter();
        for (int i = 0; i < 30; i++) {
            meter.add(rssi);
        }
        return meter;
    }
}
