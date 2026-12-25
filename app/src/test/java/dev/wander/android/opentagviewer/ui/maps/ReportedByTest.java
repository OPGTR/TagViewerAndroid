package dev.wander.android.opentagviewer.ui.maps;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import dev.wander.android.opentagviewer.R;
import dev.wander.android.opentagviewer.db.room.entity.LocationReport;

public class ReportedByTest {
    @Test
    public void eachSourceNamesTheKindOfDeviceThatFoundIt() {
        assertEquals(R.string.reported_by_apple_nearby, ReportedBy.of(LocationReport.PROVENANCE_APPLE));
        assertEquals(R.string.reported_by_galaxy_nearby, ReportedBy.of(LocationReport.PROVENANCE_SAMSUNG));
        assertEquals(R.string.reported_by_android_nearby, ReportedBy.of(LocationReport.PROVENANCE_GOOGLE));
        assertEquals(R.string.reported_by_this_phone, ReportedBy.of(LocationReport.PROVENANCE_LOCAL));
        // Stored before provenance was recorded: Apple's network was the only source then
        assertEquals(R.string.reported_by_apple_nearby, ReportedBy.of(null));
    }
}
