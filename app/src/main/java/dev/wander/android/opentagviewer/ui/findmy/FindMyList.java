package dev.wander.android.opentagviewer.ui.findmy;

import androidx.annotation.Nullable;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import dev.wander.android.opentagviewer.ble.FindMyAdvertisement;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * What the Find My-style list shows, worked out from plain values so it can be tested on the JVM
 * ({@code FindMyListTest}).
 *
 * <p><b>Devices and items, split the way Apple splits them.</b> Apple devices on the account, and
 * Galaxy phones, watches and earbuds from SmartThings Find, go under Devices; AirTags, SmartTags
 * and other accessories under Items. The caller decides, and hands it in as a boolean so this
 * class stays free of the model.
 *
 * <p><b>Every tag gets a row, with or without a location.</b> The map's card carousel only shows
 * tags it can draw, so a freshly imported AirTag with no report yet had nowhere on the map screen
 * at all - which is exactly the tag somebody is worried about. Apple lists it with "No location
 * found", and so does this.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class FindMyList {

    /** One tag, as handed in. */
    @Builder
    @Getter
    public static final class Input {
        private final String beaconId;
        private final String name;
        @Nullable private final String emoji;
        /** Under Devices rather than Items: an Apple device, or a Galaxy phone, watch or earbuds. */
        private final boolean device;
        @Nullable private final Double latitude;
        @Nullable private final Double longitude;
        @Nullable private final Long lastSeenMs;
        @Nullable private final String address;
        private final boolean heardNearbyNow;
        /** The last battery level known from any source, or null. */
        @Nullable private final FindMyAdvertisement.BatteryLevel battery;
        /** Its percentage, when the source gave one (Samsung does, Apple does not). */
        @Nullable private final Integer batteryPercent;
    }

    /** One row, ready to draw. */
    @Builder
    @Getter
    public static final class Row {
        private final String beaconId;
        private final String name;
        @Nullable private final String emoji;
        private final boolean hasLocation;
        /** "With you" instead of an address, the way Find My labels an item in hand. */
        private final boolean withYou;
        @Nullable private final String address;
        @Nullable private final Long lastSeenMs;
        /** Metres from the phone, or null if either position is unknown. */
        @Nullable private final Double distanceMetres;
        @Nullable private final FindMyAdvertisement.BatteryLevel battery;
        @Nullable private final Integer batteryPercent;
    }

    /** Which tab. */
    /** The tabs of the bar. ME has a card of its own and never a row. */
    public enum Tab { ITEMS, DEVICES, ME }

    /**
     * The rows for one tab, in the order given (the caller passes the user's arrangement, see
     * {@code TagOrder}).
     */
    public static List<Row> rowsFor(final Tab tab, final List<Input> inputs,
                                    @Nullable final Double myLat, @Nullable final Double myLon) {
        final List<Row> rows = new ArrayList<>();
        for (final Input in : inputs) {
            if ((tab == Tab.DEVICES) != in.isDevice()) {
                continue;
            }
            final boolean located = in.getLatitude() != null && in.getLongitude() != null;
            rows.add(Row.builder()
                    .beaconId(in.getBeaconId())
                    .name(in.getName())
                    .emoji(in.getEmoji())
                    .hasLocation(located || in.isHeardNearbyNow())
                    .withYou(in.isHeardNearbyNow())
                    .address(in.getAddress())
                    .lastSeenMs(in.getLastSeenMs())
                    .battery(in.getBattery())
                    .batteryPercent(in.getBattery() == null ? null : in.getBatteryPercent())
                    .distanceMetres(located && myLat != null && myLon != null
                            ? metresBetween(myLat, myLon, in.getLatitude(), in.getLongitude())
                            : null)
                    .build());
        }
        return Collections.unmodifiableList(rows);
    }

    /**
     * The rows whose name or address contains every word typed, ignoring case and accents: "cle"
     * finds "Clé". All of them when nothing is typed.
     */
    public static List<Row> matching(final List<Row> rows, @Nullable final String typed) {
        final String[] words = plain(typed).trim().split("\\s+");
        final List<Row> found = new ArrayList<>();
        for (final Row row : rows) {
            final String text = plain(row.getName()) + " " + plain(row.getAddress());
            boolean all = true;
            for (final String word : words) {
                all &= text.contains(word);
            }
            if (all) {
                found.add(row);
            }
        }
        return found;
    }

    private static String plain(@Nullable final String text) {
        return text == null ? "" : Normalizer.normalize(text, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT);
    }

    /** Great-circle distance, haversine. Accurate to well under a metre at the scales shown. */
    public static double metresBetween(final double lat1, final double lon1,
                                       final double lat2, final double lon2) {
        final double r = 6_371_000.0;
        final double dLat = Math.toRadians(lat2 - lat1);
        final double dLon = Math.toRadians(lon2 - lon1);
        final double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * r * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    /**
     * How a distance is worded: whole metres below 1 km, rounded to 10 m so it does not claim a
     * precision a location report does not have; kilometres with one decimal below 10 km, whole
     * kilometres above.
     */
    @Getter
    public static final class DistanceText {
        private final boolean kilometres;
        private final int metres;
        private final double km;
        private final int kmDecimals;

        private DistanceText(final boolean kilometres, final int metres,
                             final double km, final int kmDecimals) {
            this.kilometres = kilometres;
            this.metres = metres;
            this.km = km;
            this.kmDecimals = kmDecimals;
        }

        public static DistanceText of(final double metres) {
            if (metres < 1000) {
                final int rounded = Math.max(10, (int) (Math.round(metres / 10.0) * 10));
                if (rounded < 1000) {
                    return new DistanceText(false, rounded, 0, 0);
                }
            }
            final double km = metres / 1000.0;
            return km < 10
                    ? new DistanceText(true, 0, Math.round(km * 10) / 10.0, 1)
                    : new DistanceText(true, 0, Math.round(km), 0);
        }
    }
}
