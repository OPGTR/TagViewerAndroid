package dev.wander.android.opentagviewer.battery;

import androidx.annotation.Nullable;

import java.util.List;
import java.util.Locale;

import dev.wander.android.opentagviewer.ble.FindMyAdvertisement;
import dev.wander.android.opentagviewer.data.model.BeaconLocationReport;
import dev.wander.android.opentagviewer.db.room.entity.LocationReport;

/**
 * A battery level some source reported for a device, and when.
 *
 * <p>Kept as the four levels Apple's status byte has, because that is the coarsest any source
 * gives and every screen already draws them; a source that gives a percentage (Samsung, and a
 * SmartThings device) keeps the number too, for the device page.
 */
public final class BatteryReading {

    /** Where the reading came from, so the device page can say. */
    public enum Source { BLUETOOTH, APPLE_NETWORK, SAMSUNG }

    public final FindMyAdvertisement.BatteryLevel level;
    @Nullable
    public final Integer percent;
    public final long atMs;
    public final Source source;

    public BatteryReading(final FindMyAdvertisement.BatteryLevel level, @Nullable final Integer percent,
                          final long atMs, final Source source) {
        this.level = level;
        this.percent = percent;
        this.atMs = atMs;
        this.source = source;
    }

    /** From a percentage; null for a negative one, which means "unknown" everywhere it comes from. */
    @Nullable
    public static BatteryReading ofPercent(final int percent, final long atMs, final Source source) {
        if (percent < 0) {
            return null;
        }
        final int p = Math.min(100, percent);
        return new BatteryReading(levelOf(p), p, atMs, source);
    }

    /**
     * A Samsung battery: its level always, its percentage only when Samsung sent a number. A
     * SmartTag usually sends a word, and a word shown as "15 %" would claim a precision nobody
     * measured.
     */
    @Nullable
    public static BatteryReading ofSamsung(final int percent, final boolean exact, final long atMs) {
        final BatteryReading reading = ofPercent(percent, atMs, Source.SAMSUNG);
        return reading == null || exact ? reading
                : new BatteryReading(reading.level, null, atMs, Source.SAMSUNG);
    }

    /**
     * Samsung's words map to 100, 50, 15 and 5 (as HA-SmartThings-Find has them), and these
     * thresholds put each back on the level it came from.
     */
    static FindMyAdvertisement.BatteryLevel levelOf(final int percent) {
        if (percent >= 60) {
            return FindMyAdvertisement.BatteryLevel.FULL;
        }
        if (percent >= 30) {
            return FindMyAdvertisement.BatteryLevel.MEDIUM;
        }
        if (percent >= 10) {
            return FindMyAdvertisement.BatteryLevel.LOW;
        }
        return FindMyAdvertisement.BatteryLevel.VERY_LOW;
    }

    /**
     * The battery bits of a Find My status byte, from an advertisement or a network report, which
     * carries the same byte copied through by the finder.
     *
     * <p>Only for a byte whose shape is known - see {@code LocationReportFields}: the layout of
     * Apple's accessory specification (bit 5 set, reserved bits clear), or the one AirTags send
     * instead (low six bits {@code 0x10}, observed as 0x10, 0x50 and 0x90 across a battery
     * change). Anything else returns null rather than a guess.
     */
    @Nullable
    public static FindMyAdvertisement.BatteryLevel levelOfStatusByte(final long status) {
        if (status < 0 || status > 0xFF) {
            return null;
        }
        final boolean airTag = (status & 0x3F) == 0x10;
        final boolean specification = (status & 0x20) != 0 && (status & 0x1B) == 0;
        if (!airTag && !specification) {
            return null;
        }
        switch ((int) ((status >> 6) & 0b11)) {
            case 0b01: return FindMyAdvertisement.BatteryLevel.MEDIUM;
            case 0b10: return FindMyAdvertisement.BatteryLevel.LOW;
            case 0b11: return FindMyAdvertisement.BatteryLevel.VERY_LOW;
            default: return FindMyAdvertisement.BatteryLevel.FULL;
        }
    }

    /**
     * The battery level the newest Find My network report says, when its status byte has a known
     * shape. Apple's reports only: a report this phone wrote itself carries the advertisement's
     * byte, which for an AirTag (2nd generation) near its owner is a DULT one with no known
     * battery bits - and the live sighting already gave whatever battery it had.
     */
    @Nullable
    public static BatteryReading fromNetworkReports(final List<BeaconLocationReport> reports) {
        BatteryReading newest = null;
        for (final BeaconLocationReport r : reports) {
            final String provenance = r.getProvenance();
            if (provenance != null && !LocationReport.PROVENANCE_APPLE.equals(provenance)) {
                continue;
            }
            final FindMyAdvertisement.BatteryLevel level = levelOfStatusByte(r.getStatus());
            if (level != null) {
                newest = newer(newest, new BatteryReading(level, null, r.getTimestamp(),
                        Source.APPLE_NETWORK));
            }
        }
        return newest;
    }

    /** The newer of two, either of which may be missing. */
    @Nullable
    public static BatteryReading newer(@Nullable final BatteryReading a, @Nullable final BatteryReading b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        return b.atMs > a.atMs ? b : a;
    }

    String encode() {
        return String.format(Locale.ROOT, "%s|%s|%d|%s", this.level.name(),
                this.percent == null ? "" : this.percent.toString(), this.atMs, this.source.name());
    }

    @Nullable
    static BatteryReading decode(@Nullable final String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        final String[] parts = text.split("\\|", -1);
        if (parts.length != 4) {
            return null;
        }
        try {
            return new BatteryReading(FindMyAdvertisement.BatteryLevel.valueOf(parts[0]),
                    parts[1].isEmpty() ? null : Integer.valueOf(parts[1]),
                    Long.parseLong(parts[2]), Source.valueOf(parts[3]));
        } catch (final IllegalArgumentException e) {
            // Written by a later version that knows a level or source this one does not
            return null;
        }
    }
}
