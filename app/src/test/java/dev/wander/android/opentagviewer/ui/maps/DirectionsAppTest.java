package dev.wander.android.opentagviewer.ui.maps;

import static org.junit.Assert.assertEquals;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.Locale;

/** The links, on a phone whose language writes decimals with a comma. */
public class DirectionsAppTest {
    private final Locale before = Locale.getDefault();

    @Before
    public void inFrench() {
        Locale.setDefault(Locale.FRANCE);
    }

    @After
    public void putItBack() {
        Locale.setDefault(this.before);
    }

    @Test
    public void eachLinkCarriesThePositionWithDots() {
        assertEquals("https://www.google.com/maps/dir/?api=1&destination=48.0794000,7.3585000",
                DirectionsApp.MAPS.address(48.0794, 7.3585));
        assertEquals("https://waze.com/ul?ll=48.0794000,7.3585000&navigate=yes",
                DirectionsApp.WAZE.address(48.0794, 7.3585));
        assertEquals("geo:-33.8000000,-151.2000000?q=-33.8000000,-151.2000000",
                DirectionsApp.OTHER.address(-33.8, -151.2));
    }
}
