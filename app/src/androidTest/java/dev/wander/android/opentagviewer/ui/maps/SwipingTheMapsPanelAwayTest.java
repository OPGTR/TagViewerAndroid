package dev.wander.android.opentagviewer.ui.maps;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.swipeLeft;
import static androidx.test.espresso.action.ViewActions.swipeUp;
import static androidx.test.espresso.assertion.ViewAssertions.doesNotExist;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.platform.app.InstrumentationRegistry.getInstrumentation;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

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

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;

import dev.wander.android.opentagviewer.Eventually;
import dev.wander.android.opentagviewer.MapsActivity;
import dev.wander.android.opentagviewer.R;
import dev.wander.android.opentagviewer.ui.glass.GlassBlob;

/**
 * The tag cards swiped out of the way, the tab bar that stays, and every way back from there.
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
        this.theMap.seed("Bike", "Phone", "Keys").withAPhoneAt(1).arrangedAs(0, 1, 2).open();
        Eventually.check(() -> assertTrue("the map never became ready", this.theMap.map().isReady()));
        Eventually.check(() -> assertEquals(3, this.theMap.cards().size()));
        this.isShown();
    }

    @After
    public void putEverythingBack() {
        this.theMap.putItBack();
    }

    @Test
    public void swipingDownOnTheCardLeavesTheTabBar() {
        final int tabs = this.ask(a -> this.topOf(a, R.id.findmy_tab_bar));
        this.swipeDownOnTheCard();
        this.isHidden();
        assertEquals("the tab bar moved", tabs, this.ask(a -> this.topOf(a, R.id.findmy_tab_bar)));
        this.theMap.scenario().onActivity(a -> {
            assertEquals("the cards are read out though nobody can see them",
                    View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS,
                    a.findViewById(R.id.tags_scrollable_area).getImportantForAccessibility());
            assertFalse("a tab says its cards are up", a.findViewById(R.id.findmy_tab_items).isSelected());
            final View button = a.findViewById(R.id.buttons_bottom_right);
            assertTrue("the location button is behind the tab bar",
                    button.getY() + button.getHeight() <= a.findViewById(R.id.findmy_tab_bar).getY());
        });
    }

    @Test
    public void aTapOnTheHandleDoesTheSame() {
        onView(withId(R.id.map_container)).perform(new GeneralClickAction(
                Tap.SINGLE, this::theHandle, Press.PINPOINT, 0, 0));
        this.isHidden();
    }

    @Test
    public void swipingUpOnTheTabBarBringsItBack() {
        this.swipeDownOnTheCard();
        this.isHidden();
        onView(withId(R.id.map_container)).perform(new GeneralSwipeAction(
                Swipe.FAST, this::theTabBar, GeneralLocation.CENTER, Press.FINGER));
        this.isShown();
    }

    /** What a tab is for: its cards come up, and only its cards. */
    @Test
    public void aTabBringsUpItsOwnCards() {
        this.swipeDownOnTheCard();
        this.isHidden();

        onView(withId(R.id.findmy_tab_items)).perform(click());
        this.isShown();
        this.theRowHolds(R.id.findmy_tab_items, "Bike", "Keys");

        this.swipeDownOnTheCard();
        this.isHidden();

        onView(withId(R.id.findmy_tab_devices)).perform(click());
        this.isShown();
        this.theRowHolds(R.id.findmy_tab_devices, "Phone");
    }

    /** From one tab to the other without putting the cards away in between. */
    @Test
    public void theOtherTabSwapsTheCards() {
        onView(withId(R.id.findmy_tab_devices)).perform(click());
        this.theRowHolds(R.id.findmy_tab_devices, "Phone");
        onView(withId(R.id.findmy_tab_items)).perform(click());
        this.theRowHolds(R.id.findmy_tab_items, "Bike", "Keys");
        onView(withId(R.id.findmy_sheet)).check(doesNotExist());
    }

    /** The open tab is also how its cards are put away. Nothing comes up over them. */
    @Test
    public void theOpenTabPutsItsCardsAway() {
        this.theMap.scenario().onActivity(a -> a.onMarkerClick(this.theMap.tagIds().get(0)));
        this.theRowHolds(R.id.findmy_tab_items, "Bike", "Keys");
        this.tappedAgainItGoesAwayAndComesBack(R.id.findmy_tab_items);

        onView(withId(R.id.findmy_tab_devices)).perform(click());
        this.theRowHolds(R.id.findmy_tab_devices, "Phone");
        this.isShown();
        this.tappedAgainItGoesAwayAndComesBack(R.id.findmy_tab_devices);
    }

    /** Me is one of the three: its card is in the row, and goes into the bar and out of it. */
    @Test
    public void meIsACardLikeTheOthers() {
        onView(withId(R.id.findmy_tab_me)).perform(click());
        this.isShown();
        Eventually.check(() -> this.theMap.scenario().onActivity(a -> {
            final ViewGroup row = a.findViewById(R.id.tags_scroll_container);
            for (int i = 0; i < row.getChildCount(); i++) {
                final View card = row.getChildAt(i);
                assertEquals("only Me's card is in the row", card.getId() == R.id.findmy_me_card,
                        card.getVisibility() == View.VISIBLE);
            }
            assertNotNull(a.findViewById(R.id.findmy_me_card));
            assertTrue(a.findViewById(R.id.findmy_tab_me).isSelected());
            assertFalse(a.findViewById(R.id.findmy_tab_items).isSelected());
        }));
        this.tappedAgainItGoesAwayAndComesBack(R.id.findmy_tab_me);
        this.swipeDownOnTheCard();
        this.isHidden();

        // And from inside the bar it is the tags' cards that come out, with Me's gone
        onView(withId(R.id.findmy_tab_items)).perform(click());
        this.isShown();
        this.theRowHolds(R.id.findmy_tab_items, "Bike", "Keys");
        this.theMap.scenario().onActivity(a -> assertNull(a.findViewById(R.id.findmy_me_card)));
    }

    private void tappedAgainItGoesAwayAndComesBack(final int tab) {
        onView(withId(tab)).perform(click());
        this.isHidden();
        onView(withId(R.id.findmy_sheet)).check(doesNotExist());
        onView(withId(tab)).perform(click());
        this.isShown();
    }

    /** The marker may be of a tag under the tab that is not open. */
    @Test
    public void tappingAMarkerOpensTheTabItIsUnder() {
        this.theMap.scenario().onActivity(a -> a.onMarkerClick(this.theMap.tagIds().get(1)));
        this.theRowHolds(R.id.findmy_tab_devices, "Phone");
        this.theMap.scenario().onActivity(a -> a.onMarkerClick(this.theMap.tagIds().get(2)));
        this.theRowHolds(R.id.findmy_tab_items, "Bike", "Keys");
        Eventually.check(() -> assertTrue("the row is not on the card of the marker",
                this.ask(a -> this.offCentre(a, 2)) <= 60));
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

    /**
     * Held half way, the card and the bar are one piece of glass with the card's icon in it. Then
     * the gesture is taken away, which is how a movement ends without being finished: the card must
     * be a whole card again, not one with no icon or no glass.
     */
    @Test
    public void halfWayItIsABubbleAndNothingOfItStaysBehind() {
        this.theMap.scenario().onActivity(a -> {
            final ViewGroup screen = a.findViewById(R.id.map_container);
            final View cards = a.findViewById(R.id.tags_scrollable_area);
            final float from = cards.getTop() + 40 * this.density();
            final float half = (a.findViewById(R.id.findmy_tab_bar).getTop() - cards.getTop()) / 2f;
            final long now = SystemClock.uptimeMillis();
            this.touch(screen, now, now, MotionEvent.ACTION_DOWN, from);
            this.touch(screen, now, now + 16, MotionEvent.ACTION_MOVE, from + 40 * this.density());
            this.touch(screen, now, now + 32, MotionEvent.ACTION_MOVE, from + 40 * this.density() + half);

            assertTrue("no bubble is drawn", ((GlassBlob) a.findViewById(R.id.panel_blob)).isDrawing());
            assertEquals("it is not under the finger", half, cards.getTranslationY(), 2);
            assertTrue("no card gave its icon to the bubble", this.cardsWithoutTheirIcon(a) == 1);
            this.touch(screen, now, now + 48, MotionEvent.ACTION_CANCEL, from);
        });
        this.isShown();
        Eventually.check(() -> this.theMap.scenario().onActivity(a -> {
            assertFalse("the bubble is still there", ((GlassBlob) a.findViewById(R.id.panel_blob)).isDrawing());
            assertEquals(0, this.cardsWithoutTheirIcon(a));
            final ViewGroup row = a.findViewById(R.id.tags_scroll_container);
            for (int i = 0; i < row.getChildCount(); i++) {
                final View panel = row.getChildAt(i).findViewById(R.id.tag_item_container);
                assertEquals("a card is see-through", 1, row.getChildAt(i).getAlpha() * panel.getAlpha(), 0);
                assertEquals("a card is not its own size", 1, panel.getScaleX(), 0);
                assertEquals("a card is not in its place", 0, panel.getTranslationX(), 0);
            }
        }));
    }

    /** A theme or language change rebuilds the screen; it should not undo what somebody did. */
    @Test
    public void itStaysAwayWhenTheScreenIsRebuilt() {
        this.swipeDownOnTheCard();
        this.isHidden();
        this.theMap.scenario().recreate();
        Eventually.check(() -> assertEquals(3, this.theMap.cards().size()));
        this.isHidden();
    }

    // ------------------------------------------------------------------ helpers

    private void touch(final ViewGroup screen, final long down, final long at, final int action, final float y) {
        final MotionEvent event = MotionEvent.obtain(down, at, action, screen.getWidth() / 2f, y, 0);
        screen.dispatchTouchEvent(event);
        event.recycle();
    }

    private int cardsWithoutTheirIcon(final MapsActivity activity) {
        final ViewGroup row = activity.findViewById(R.id.tags_scroll_container);
        int without = 0;
        for (int i = 0; i < row.getChildCount(); i++) {
            without += row.getChildAt(i).findViewById(R.id.tag_icon).getAlpha() == 0 ? 1 : 0;
        }
        return without;
    }

    private void swipeDownOnTheCard() {
        onView(withId(R.id.tags_scrollable_area)).perform(new GeneralSwipeAction(
                Swipe.FAST, GeneralLocation.TOP_CENTER, GeneralLocation.BOTTOM_CENTER, Press.FINGER));
    }

    private float[] theHandle(final View screen) {
        final int[] at = new int[2];
        screen.findViewById(R.id.tags_scrollable_area).getLocationOnScreen(at);
        return new float[] {screen.getWidth() / 2f, at[1] + 10 * this.density()};
    }

    private float[] theTabBar(final View screen) {
        final int[] at = new int[2];
        final View bar = screen.findViewById(R.id.findmy_tab_bar);
        bar.getLocationOnScreen(at);
        return new float[] {screen.getWidth() / 2f, at[1] + bar.getHeight() / 2f};
    }

    /** Which cards can be reached by swiping sideways, and that their tab and no other is lit. */
    private void theRowHolds(final int tab, final String... names) {
        Eventually.check(() -> this.theMap.scenario().onActivity(a -> {
            final ViewGroup row = a.findViewById(R.id.tags_scroll_container);
            final List<String> held = new ArrayList<>();
            for (int i = 0; i < row.getChildCount(); i++) {
                if (row.getChildAt(i).getVisibility() == View.VISIBLE) {
                    held.add(((TextView) row.getChildAt(i).findViewById(R.id.device_name))
                            .getText().toString());
                }
            }
            assertEquals(List.of(names), held);
            assertEquals(tab == R.id.findmy_tab_devices,
                    a.findViewById(R.id.findmy_tab_devices).isSelected());
            assertEquals(tab == R.id.findmy_tab_items,
                    a.findViewById(R.id.findmy_tab_items).isSelected());
        }));
    }

    private int offCentre(final MapsActivity activity, final int index) {
        final int[] at = new int[2];
        final View card = ((ViewGroup) activity.findViewById(R.id.tags_scroll_container)).getChildAt(index);
        card.getLocationInWindow(at);
        return Math.abs(at[0] + card.getWidth() / 2 - this.widthOf(activity) / 2);
    }

    private int widthOf(final MapsActivity activity) {
        return activity.findViewById(R.id.map_container).getWidth();
    }

    private void isHidden() {
        Eventually.check(() -> assertTrue("the cards are still on the screen", this.ask(a ->
                this.topOf(a, R.id.tags_scrollable_area)
                        - a.findViewById(R.id.map_container).getHeight()) >= 0));
    }

    private void isShown() {
        Eventually.check(() -> {
            assertEquals("it did not come all the way back", 0,
                    this.ask(a -> Math.round(a.findViewById(R.id.tags_scrollable_area).getTranslationY())));
            assertEquals("it says it is still away", 0, this.ask(a ->
                    ((SlidingPanelLayout) a.findViewById(R.id.map_container)).isPanelHidden() ? 1 : 0));
        });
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
