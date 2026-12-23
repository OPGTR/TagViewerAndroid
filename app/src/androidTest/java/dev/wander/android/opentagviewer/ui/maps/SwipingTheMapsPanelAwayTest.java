package dev.wander.android.opentagviewer.ui.maps;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.swipeLeft;
import static androidx.test.espresso.action.ViewActions.swipeUp;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.platform.app.InstrumentationRegistry.getInstrumentation;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.view.View;
import android.view.ViewGroup;

import androidx.test.espresso.action.GeneralClickAction;
import androidx.test.espresso.action.GeneralLocation;
import androidx.test.espresso.action.GeneralSwipeAction;
import androidx.test.espresso.action.Press;
import androidx.test.espresso.action.Swipe;
import androidx.test.espresso.action.Tap;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.LargeTest;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.function.ToIntFunction;

import dev.wander.android.opentagviewer.Eventually;
import dev.wander.android.opentagviewer.MapsActivity;
import dev.wander.android.opentagviewer.R;

/**
 * The lower part of the map screen swiped out of the way, and every way back from there.
 *
 * <p>Judged by where things are on the screen rather than by the panel's own flag: a panel that
 * says hidden and has not moved is the failure this is for, and so is one that cannot be got back.
 */
@LargeTest
@RunWith(AndroidJUnit4.class)
public class SwipingTheMapsPanelAwayTest {
    private final AMapWithTagsOnIt theMap = new AMapWithTagsOnIt();

    @Before
    public void openTheMapWithTwoTagsOnIt() {
        this.theMap.seed("Bike", "Keys").open();
        Eventually.check(() -> assertTrue("the map never became ready", this.theMap.map().isReady()));
        Eventually.check(() -> assertEquals(2, this.theMap.cards().size()));
        this.isShown();
    }

    @After
    public void putEverythingBack() {
        this.theMap.putItBack();
    }

    @Test
    public void swipingDownOnTheCardLeavesOnlyItsHandle() {
        this.swipeDownOnTheCard();
        this.isHidden();
        this.theMap.scenario().onActivity(a -> {
            final View handle = this.firstCard(a).findViewById(R.id.card_handle);
            assertEquals("the handle offers the wrong thing",
                    a.getString(R.string.panel_show), handle.getContentDescription());
            assertEquals("the writing is still there", 0f,
                    this.firstCard(a).findViewById(R.id.tag_item_top_text).getAlpha(), 0f);
            assertEquals("the tab bar is read out though nobody can see it",
                    View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS,
                    a.findViewById(R.id.findmy_tab_bar).getImportantForAccessibility());
        });
    }

    @Test
    public void swipingUpOnTheHandleBringsItBack() {
        this.swipeDownOnTheCard();
        this.isHidden();
        // From the handle up: the middle of the row is below the screen now
        onView(withId(R.id.map_container)).perform(new GeneralSwipeAction(
                Swipe.FAST, this::theHandle, GeneralLocation.CENTER, Press.FINGER));
        this.isShown();
    }

    @Test
    public void aTapOnTheHandleDoesBoth() {
        this.tapTheHandle();
        this.isHidden();
        this.tapTheHandle();
        this.isShown();
    }

    /** Picking a tag is asking to see its card. */
    @Test
    public void tappingAMarkerBringsItBack() {
        this.swipeDownOnTheCard();
        this.isHidden();
        this.theMap.scenario().onActivity(a -> a.onMarkerClick(this.theMap.tagIds().get(1)));
        this.isShown();
    }

    /** Sideways still changes card, and upwards does nothing: both leave the panel where it is. */
    @Test
    public void otherSwipesLeaveItAlone() {
        onView(withId(R.id.tags_scrollable_area)).perform(swipeLeft());
        this.isShown();
        onView(withId(R.id.findmy_tab_bar)).perform(swipeUp());
        this.isShown();
    }

    /** A theme or language change rebuilds the screen; it should not undo what somebody did. */
    @Test
    public void itStaysAwayWhenTheScreenIsRebuilt() {
        this.swipeDownOnTheCard();
        this.isHidden();
        this.theMap.scenario().recreate();
        Eventually.check(() -> assertEquals(2, this.theMap.cards().size()));
        this.isHidden();
    }

    // ------------------------------------------------------------------ helpers

    private void swipeDownOnTheCard() {
        onView(withId(R.id.tags_scrollable_area)).perform(new GeneralSwipeAction(
                Swipe.FAST, GeneralLocation.TOP_CENTER, GeneralLocation.BOTTOM_CENTER, Press.FINGER));
    }

    private void tapTheHandle() {
        onView(withId(R.id.map_container)).perform(new GeneralClickAction(
                Tap.SINGLE, this::theHandle, Press.PINPOINT, 0, 0));
    }

    private float[] theHandle(final View screen) {
        final int[] at = new int[2];
        screen.findViewById(R.id.tags_scrollable_area).getLocationOnScreen(at);
        return new float[] {screen.getWidth() / 2f, at[1] + 10 * this.density()};
    }

    private View firstCard(final MapsActivity activity) {
        return ((ViewGroup) activity.findViewById(R.id.tags_scroll_container)).getChildAt(0);
    }

    private void isHidden() {
        Eventually.check(() -> {
            final int left = this.ask(a -> this.screenHeight(a) - this.topOf(a, R.id.tags_scrollable_area));
            final float dp = this.density();
            assertTrue("nothing is left to pull it back by: " + left + "px", left >= 20 * dp);
            assertTrue("it still covers " + left + "px", left <= 110 * dp);
            assertTrue("the tab bar is still on the screen", this.ask(a ->
                    this.topOf(a, R.id.findmy_tab_bar) - this.screenHeight(a)) >= 0);
        });
    }

    private void isShown() {
        Eventually.check(() -> {
            assertEquals("it did not come all the way back", 0,
                    this.ask(a -> Math.round(a.findViewById(R.id.tags_scrollable_area).getTranslationY())));
            assertEquals("the writing did not come back", 100, this.ask(a -> Math.round(100
                    * this.firstCard(a).findViewById(R.id.tag_item_top_text).getAlpha())));
            assertFalse(this.ask(a -> ((SlidingPanelLayout) a.findViewById(R.id.map_container))
                    .isPanelHidden() ? 1 : 0) == 1);
        });
    }

    private int screenHeight(final MapsActivity activity) {
        return activity.findViewById(R.id.map_container).getHeight();
    }

    private int topOf(final MapsActivity activity, final int id) {
        final int[] at = new int[2];
        activity.findViewById(id).getLocationInWindow(at);
        return at[1];
    }

    private float density() {
        return getInstrumentation()
                .getTargetContext().getResources().getDisplayMetrics().density;
    }

    private int ask(final ToIntFunction<MapsActivity> question) {
        final int[] answer = new int[1];
        this.theMap.scenario().onActivity(a -> answer[0] = question.applyAsInt(a));
        return answer[0];
    }
}
