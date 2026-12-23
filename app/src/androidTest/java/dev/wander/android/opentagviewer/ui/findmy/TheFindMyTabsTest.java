package dev.wander.android.opentagviewer.ui.findmy;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.assertion.ViewAssertions.doesNotExist;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.intent.Intents.intended;
import static androidx.test.espresso.intent.Intents.intending;
import static androidx.test.espresso.intent.matcher.IntentMatchers.hasAction;
import static androidx.test.espresso.intent.matcher.IntentMatchers.hasComponent;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.not;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Instrumentation.ActivityResult;
import android.provider.Settings;

import androidx.test.espresso.intent.Intents;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.LargeTest;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import dev.wander.android.opentagviewer.Eventually;
import dev.wander.android.opentagviewer.MapsActivity;
import dev.wander.android.opentagviewer.MyDevicesListActivity;
import dev.wander.android.opentagviewer.R;
import dev.wander.android.opentagviewer.SettingsActivity;
import dev.wander.android.opentagviewer.ui.maps.AMapWithTagsOnIt;

/**
 * The Find My-style tabs at the bottom of the map: each opens its sheet, the rows are the seeded
 * tags, a tapped row closes the sheet, and the Me tab's buttons reach their screens.
 *
 * <p>Destinations are stubbed at the door, as in {@code EveryButtonOnTheMapGoesSomewhereTest},
 * and for the same reason - see its comment on why {@code anyIntent()} would stub the map too.
 */
@LargeTest
@RunWith(AndroidJUnit4.class)
public class TheFindMyTabsTest {

    private final AMapWithTagsOnIt theMap = new AMapWithTagsOnIt();

    @Before
    public void openTheMapWithTwoTagsOnIt() {
        Intents.init();
        intending(not(hasComponent(MapsActivity.class.getName())))
                .respondWith(new ActivityResult(Activity.RESULT_OK, null));

        this.theMap.seed("Bike", "Keys").open();

        Eventually.check(() -> assertTrue("the map never became ready",
                this.theMap.map().isReady()));
        Eventually.check(() -> assertTrue("the tag cards were never built",
                this.theMap.cards().size() >= 2));
    }

    @After
    public void putEverythingBack() {
        this.theMap.putItBack();
        Intents.release();
    }

    @Test
    public void theTabBarIsOnTheMap() {
        onView(withId(R.id.findmy_tab_items)).check(matches(isDisplayed()));
        onView(withId(R.id.findmy_tab_devices)).check(matches(isDisplayed()));
        onView(withId(R.id.findmy_tab_me)).check(matches(isDisplayed()));
    }

    /** Their cards are up already, so the tab goes on to the whole list. */
    @Test
    public void theItemsTabListsTheTags() {
        onView(withId(R.id.findmy_tab_items)).perform(click());

        Eventually.check(() -> onView(withText("Bike")).inRoot(isDialog())
                .check(matches(isDisplayed())));
        onView(withText("Keys")).inRoot(isDialog()).check(matches(isDisplayed()));
        onView(withId(R.id.findmy_sheet_title)).inRoot(isDialog())
                .check(matches(withText(R.string.findmy_tab_items)));
    }

    /** Tapping a tag with a card brings it into view and closes the sheet. */
    @Test
    public void tappingARowClosesTheSheet() {
        onView(withId(R.id.findmy_tab_items)).perform(click());
        Eventually.check(() -> onView(withText("Keys")).inRoot(isDialog())
                .check(matches(isDisplayed())));

        onView(withText("Keys")).inRoot(isDialog()).perform(click());

        Eventually.check(() -> onView(withId(R.id.findmy_sheet)).check(doesNotExist()));
    }

    /** The seeded tags are accessories, so the Devices tab says how to show devices instead. */
    @Test
    public void theDevicesTabExplainsWhenItIsEmpty() {
        onView(withId(R.id.findmy_tab_devices)).perform(click());

        Eventually.check(() -> onView(withText(R.string.findmy_empty_devices)).inRoot(isDialog())
                .check(matches(isDisplayed())));
    }

    @Test
    public void theMeTabReachesSettings() {
        onView(withId(R.id.findmy_tab_me)).perform(click());
        Eventually.check(() -> onView(withId(R.id.findmy_me_settings)).inRoot(isDialog())
                .check(matches(isDisplayed())));

        onView(withId(R.id.findmy_me_settings)).inRoot(isDialog()).perform(click());

        Eventually.check(() -> intended(hasComponent(SettingsActivity.class.getName())));
    }

    @Test
    public void theMeTabReachesMyItems() {
        onView(withId(R.id.findmy_tab_me)).perform(click());
        Eventually.check(() -> onView(withId(R.id.findmy_me_manage)).inRoot(isDialog())
                .check(matches(isDisplayed())));

        onView(withId(R.id.findmy_me_manage)).inRoot(isDialog()).perform(click());

        Eventually.check(() -> intended(hasComponent(MyDevicesListActivity.class.getName())));
    }

    @Test
    public void theMeTabReachesNotificationSettings() {
        onView(withId(R.id.findmy_tab_me)).perform(click());
        Eventually.check(() -> onView(withId(R.id.findmy_me_notifications)).inRoot(isDialog())
                .check(matches(isDisplayed())));

        onView(withId(R.id.findmy_me_notifications)).inRoot(isDialog()).perform(click());

        Eventually.check(() -> intended(hasAction(Settings.ACTION_APP_NOTIFICATION_SETTINGS)));
    }
}
