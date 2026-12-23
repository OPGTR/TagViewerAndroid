package dev.wander.android.opentagviewer.ui.maps;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.assertion.ViewAssertions.doesNotExist;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.LargeTest;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;

import dev.wander.android.opentagviewer.Eventually;
import dev.wander.android.opentagviewer.R;

/**
 * Samsung gives no location for phones, watches and earbuds, so for many people nothing under
 * Devices has one. Without cards the tab had nothing to bring up, and a list opened instead.
 */
@LargeTest
@RunWith(AndroidJUnit4.class)
public class ATagWithNoLocationHasACardTest {
    private final AMapWithTagsOnIt theMap = new AMapWithTagsOnIt();

    @Before
    public void openTheMapWithAPhoneThatIsNowhere() {
        this.theMap.seed("Phone", "Bike", "Keys").withAPhoneAt(0).nowhereAt(0).nowhereAt(1)
                .arrangedAs(0, 1, 2).open();
        Eventually.check(() -> assertTrue("the map never became ready", this.theMap.map().isReady()));
        Eventually.check(() -> assertEquals(3, this.theMap.cards().size()));
    }

    @After
    public void putEverythingBack() {
        this.theMap.putItBack();
    }

    /** What the map can show comes first, whatever order they were arranged in. */
    @Test
    public void itOpensOnATagThatIsOnTheMap() {
        Eventually.check(() -> {
            assertEquals(List.of("Keys", "Phone", "Bike"), this.theMap.cardNames());
            this.isOpen(R.id.findmy_tab_items);
        });
    }

    @Test
    public void devicesBringsUpTheCardAndNotAList() {
        Eventually.check(() -> this.isOpen(R.id.findmy_tab_items));
        onView(withId(R.id.findmy_tab_devices)).perform(click());
        Eventually.check(() -> this.isOpen(R.id.findmy_tab_devices));
        onView(withId(R.id.findmy_sheet)).check(doesNotExist());

        this.theMap.scenario().onActivity(a -> {
            final ViewGroup row = a.findViewById(R.id.tags_scroll_container);
            for (int i = 0; i < row.getChildCount(); i++) {
                final View card = row.getChildAt(i);
                if (card.getVisibility() != View.VISIBLE) {
                    continue;
                }
                assertEquals("Phone", textOf(card, R.id.device_name));
                assertEquals(a.getString(R.string.findmy_no_location), textOf(card, R.id.device_location));
                assertEquals("a distance to nowhere", "–", textOf(card, R.id.card_distance));
                assertFalse("directions to nowhere",
                        card.findViewById(R.id.device_directions_button).isEnabled());
            }
        });
    }

    private static String textOf(final View card, final int id) {
        return ((TextView) card.findViewById(id)).getText().toString();
    }

    private void isOpen(final int tab) {
        this.theMap.scenario().onActivity(a -> assertTrue(a.findViewById(tab).isSelected()));
    }
}
