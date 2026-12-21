package dev.wander.android.opentagviewer.ui.find;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.Nullable;

/**
 * How strong each tag was at one metre in its last search, so the next search's first distance
 * starts nearer the truth (see {@code TagLocator}'s reference prior). Tags, cases and pockets
 * differ by ten dB or more, which is a factor of three in distance.
 */
public final class FindReferenceStore {
    private final SharedPreferences prefs;

    public FindReferenceStore(final Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences("find_reference", Context.MODE_PRIVATE);
    }

    @Nullable
    public Double referenceFor(final String beaconId) {
        return this.prefs.contains(beaconId) ? (double) this.prefs.getFloat(beaconId, -60f) : null;
    }

    public void remember(final String beaconId, final double referenceDbm) {
        this.prefs.edit().putFloat(beaconId, (float) referenceDbm).apply();
    }
}
