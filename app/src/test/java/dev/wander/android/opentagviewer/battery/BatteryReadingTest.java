package dev.wander.android.opentagviewer.battery;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.Test;

import java.util.List;

import dev.wander.android.opentagviewer.ble.FindMyAdvertisement.BatteryLevel;
import dev.wander.android.opentagviewer.data.model.BeaconLocationReport;
import dev.wander.android.opentagviewer.db.room.entity.LocationReport;

public class BatteryReadingTest {

    /** The three bytes two AirTags sent across a battery change, and the specification's layout. */
    @Test
    public void knownStatusBytesAreRead() {
        assertEquals(BatteryLevel.FULL, BatteryReading.levelOfStatusByte(0x10));
        assertEquals(BatteryLevel.MEDIUM, BatteryReading.levelOfStatusByte(0x50));
        assertEquals(BatteryLevel.LOW, BatteryReading.levelOfStatusByte(0x90));
        assertEquals(BatteryLevel.VERY_LOW, BatteryReading.levelOfStatusByte(0xD0));
        assertEquals(BatteryLevel.FULL, BatteryReading.levelOfStatusByte(0x20));
        assertEquals(BatteryLevel.MEDIUM, BatteryReading.levelOfStatusByte(0x64));
    }

    /** A byte of unknown shape says nothing, rather than a wrong level. */
    @Test
    public void unknownStatusBytesAreNotRead() {
        assertNull(BatteryReading.levelOfStatusByte(0x00));
        assertNull(BatteryReading.levelOfStatusByte(0x12));
        assertNull(BatteryReading.levelOfStatusByte(0x30));
        assertNull(BatteryReading.levelOfStatusByte(0x21));
        assertNull(BatteryReading.levelOfStatusByte(0x100));
        assertNull(BatteryReading.levelOfStatusByte(-1));
    }

    /** Samsung's FULL, MEDIUM, LOW and VERY_LOW are 100, 50, 15 and 5. */
    @Test
    public void percentagesMapBackToTheirLevels() {
        assertEquals(BatteryLevel.FULL, BatteryReading.ofPercent(100, 1, BatteryReading.Source.SAMSUNG).level);
        assertEquals(BatteryLevel.MEDIUM, BatteryReading.ofPercent(50, 1, BatteryReading.Source.SAMSUNG).level);
        assertEquals(BatteryLevel.LOW, BatteryReading.ofPercent(15, 1, BatteryReading.Source.SAMSUNG).level);
        assertEquals(BatteryLevel.VERY_LOW, BatteryReading.ofPercent(5, 1, BatteryReading.Source.SAMSUNG).level);
        assertNull(BatteryReading.ofPercent(-1, 1, BatteryReading.Source.SAMSUNG));
    }

    /** Samsung's words give a level and no percentage; only a number it sent is shown as one. */
    @Test
    public void aSamsungWordIsALevelNotAPercentage() {
        final BatteryReading word = BatteryReading.ofSamsung(5, false, 1);
        assertEquals(BatteryLevel.VERY_LOW, word.level);
        assertNull(word.percent);
        assertEquals(Integer.valueOf(64), BatteryReading.ofSamsung(64, true, 1).percent);
        assertNull(BatteryReading.ofSamsung(-1, true, 1));
    }

    @Test
    public void aReadingSurvivesStorage() {
        final BatteryReading r = new BatteryReading(BatteryLevel.LOW, 15, 1798200000000L, BatteryReading.Source.SAMSUNG);
        final BatteryReading back = BatteryReading.decode(r.encode());
        assertEquals(BatteryLevel.LOW, back.level);
        assertEquals(Integer.valueOf(15), back.percent);
        assertEquals(1798200000000L, back.atMs);
        assertEquals(BatteryReading.Source.SAMSUNG, back.source);
        assertNull(BatteryReading.decode("FUTURE_LEVEL||1|SAMSUNG"));
        assertNull(BatteryReading.decode(null));
    }

    @Test
    public void theNewestReadableNetworkReportWinsAndOthersAreIgnored() {
        final BatteryReading r = BatteryReading.fromNetworkReports(List.of(
                report(1000, 0x10, LocationReport.PROVENANCE_APPLE),
                report(3000, 0x90, LocationReport.PROVENANCE_APPLE),
                // Newer, but this phone's own report carrying a DULT byte
                report(5000, 0x50, LocationReport.PROVENANCE_LOCAL),
                // Newer, but a byte of unknown shape
                report(4000, 0x00, LocationReport.PROVENANCE_APPLE)));
        assertEquals(BatteryLevel.LOW, r.level);
        assertEquals(3000, r.atMs);
        assertSame(BatteryReading.Source.APPLE_NETWORK, r.source);
        assertNull(BatteryReading.fromNetworkReports(List.of(report(1, 0x00, null))));
    }

    private static BeaconLocationReport report(final long at, final long status, final String provenance) {
        return BeaconLocationReport.builder().timestamp(at).publishedAt(at).status(status)
                .provenance(provenance).latitude(1).longitude(1).build();
    }
}
