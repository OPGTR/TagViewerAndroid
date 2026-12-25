package dev.wander.android.opentagviewer.ui.maps;

import android.location.Address;

import androidx.annotation.Nullable;

/** An address short enough for a card: the street and the town, without postcode and country. */
public final class ShortAddress {
    private ShortAddress() {
    }

    public static String of(final Address address) {
        return of(address.getSubThoroughfare(), address.getThoroughfare(), address.getLocality(),
                address.getAddressLine(0));
    }

    /**
     * The geocoder writes the full line in the order the place uses ("5 Rue du Galz", "Hauptstraße
     * 5"), so the street part is cut from that line rather than put together from its pieces.
     * Whatever cannot be shortened safely is returned whole.
     */
    @Nullable
    static String of(@Nullable final String number, @Nullable final String street,
                     @Nullable final String town, @Nullable final String line) {
        if (line == null || street == null || town == null || street.isEmpty() || town.isEmpty()) {
            return line;
        }
        final String first = line.split(",", 2)[0].trim();
        if (!first.contains(street) || first.contains(town)) {
            return line;
        }
        return first + ", " + town;
    }
}
