package dev.wander.android.opentagviewer.ui.maps;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class ShortAddressTest {
    @Test
    public void thePostcodeAndCountryGo() {
        assertEquals("5 Rue du Galz, Wintzenheim", ShortAddress.of("5", "Rue du Galz", "Wintzenheim",
                "5 Rue du Galz, 68920 Wintzenheim, France"));
    }

    @Test
    public void theHouseNumberStaysOnTheSideThePlacePutsIt() {
        assertEquals("Hauptstraße 5, Freiburg", ShortAddress.of("5", "Hauptstraße", "Freiburg",
                "Hauptstraße 5, 79098 Freiburg, Deutschland"));
    }

    @Test
    public void whatCannotBeShortenedSafelyIsLeftWhole() {
        assertNull(ShortAddress.of(null, null, null, null));
        final String japanese = "日本、〒100-0001 東京都千代田区千代田１−１";
        assertEquals(japanese, ShortAddress.of("1", "千代田", "千代田区", japanese));
        final String noStreet = "68920 Wintzenheim, France";
        assertEquals(noStreet, ShortAddress.of(null, null, "Wintzenheim", noStreet));
        final String elsewhere = "Aire de jeux, Rue du Galz, 68920 Wintzenheim";
        assertEquals(elsewhere, ShortAddress.of(null, "Rue du Galz", "Wintzenheim", elsewhere));
    }
}
