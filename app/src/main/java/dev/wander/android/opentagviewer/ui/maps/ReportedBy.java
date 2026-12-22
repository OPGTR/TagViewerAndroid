package dev.wander.android.opentagviewer.ui.maps;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import dev.wander.android.opentagviewer.R;
import dev.wander.android.opentagviewer.db.room.entity.LocationReport;

/**
 * What kind of device reported a position, from the report's provenance.
 *
 * <p>The kind is all there is: Apple's network encrypts a report so that only the owner can read
 * the position, and nothing in it says who found the tag; Samsung's and Google's answers carry no
 * finder either. A Galaxy or Android device "nearby" may be one of the owner's own.
 */
public final class ReportedBy {
    private ReportedBy() {
    }

    @StringRes
    public static int of(@Nullable final String provenance) {
        if (LocationReport.PROVENANCE_SAMSUNG.equals(provenance)) {
            return R.string.reported_by_galaxy_nearby;
        }
        if (LocationReport.PROVENANCE_GOOGLE.equals(provenance)) {
            return R.string.reported_by_android_nearby;
        }
        if (LocationReport.PROVENANCE_LOCAL.equals(provenance)) {
            return R.string.reported_by_this_phone;
        }
        // Apple's network, which is also what a report with no provenance (stored before the
        // column existed) came from
        return R.string.reported_by_apple_nearby;
    }
}
