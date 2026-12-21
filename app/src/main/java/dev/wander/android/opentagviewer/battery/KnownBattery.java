package dev.wander.android.opentagviewer.battery;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.Nullable;

import java.util.Objects;

/**
 * The last battery level known for each device, whichever source said it: this phone hearing the
 * tag, a Find My network report, or Samsung.
 *
 * <p>SharedPreferences rather than a table: it is one small value per device, read synchronously
 * while a card or a list row is drawn, and a Room column would be a migration (rule 1) for
 * something that is only ever overwritten. Losing it costs nothing that the next fetch does not
 * put back.
 */
public final class KnownBattery {
    static final String FILE = "known_battery";
    /** How long an unchanged reading from the same source is not rewritten. */
    static final long SAME_READING_KEPT_FOR_MS = 10 * 60_000L;

    private final SharedPreferences prefs;

    public KnownBattery(final Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    @Nullable
    public BatteryReading get(final String beaconId) {
        return BatteryReading.decode(this.prefs.getString(beaconId, null));
    }

    /** Keeps {@code reading} unless an equally new or newer one is already stored. */
    public void put(final String beaconId, @Nullable final BatteryReading reading) {
        if (reading == null) {
            return;
        }
        final BatteryReading stored = this.get(beaconId);
        if (stored != null && stored.atMs >= reading.atMs) {
            return;
        }
        // A tag in earshot says the same thing every second or two: write it once in a while
        // rather than on every advertisement.
        if (stored != null && stored.level == reading.level && stored.source == reading.source
                && Objects.equals(stored.percent, reading.percent)
                && reading.atMs - stored.atMs < SAME_READING_KEPT_FOR_MS) {
            return;
        }
        this.prefs.edit().putString(beaconId, reading.encode()).apply();
    }

    public void forget(final String beaconId) {
        this.prefs.edit().remove(beaconId).apply();
    }

    public void forgetAll() {
        this.prefs.edit().clear().apply();
    }
}
