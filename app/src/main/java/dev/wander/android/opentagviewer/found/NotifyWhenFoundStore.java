package dev.wander.android.opentagviewer.found;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.Nullable;

/**
 * Which items the user is waiting to hear about, and since when.
 *
 * <p><b>SharedPreferences, not a Room column.</b> The setting is per tag, so the obvious home is
 * {@code UserBeaconOptions} - but that is a schema change, and AGENTS.md rule 1 makes every one a
 * migration plus a migration test for something that is, here, a single timestamp per tag that
 * nothing else joins on. Losing it costs one notification nobody gets, never a tag or its history.
 *
 * <p><b>{@code commit()}, not {@code apply()}.</b> The switch is turned on in a screen and read
 * from the background service's thread, possibly in the same second; an asynchronous write that
 * has not landed yet reads as "off" and the first report is missed.
 *
 * <p>Cleared by {@link FoundNotifier} once it has notified, the way Apple's switch turns itself
 * off - a second report an hour later is not news.
 */
public final class NotifyWhenFoundStore {

    static final String PREFERENCES = "notify_when_found";

    private final SharedPreferences prefs;

    public NotifyWhenFoundStore(final Context context) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }

    /** When the switch was turned on for this item, or null if it is off. */
    @Nullable
    public Long armedAt(final String beaconId) {
        final long value = this.prefs.getLong(beaconId, -1L);
        return value < 0 ? null : value;
    }

    public boolean isArmed(final String beaconId) {
        return this.armedAt(beaconId) != null;
    }

    public void arm(final String beaconId, final long nowMs) {
        this.prefs.edit().putLong(beaconId, nowMs).commit();
    }

    public void disarm(final String beaconId) {
        this.prefs.edit().remove(beaconId).commit();
    }
}
