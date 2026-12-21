package dev.wander.android.opentagviewer.ui.find;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import dev.wander.android.opentagviewer.FindNearbyActivity;
import dev.wander.android.opentagviewer.R;
import dev.wander.android.opentagviewer.SamsungFindActivity;
import dev.wander.android.opentagviewer.ble.BearingEstimator;

public class FindNearbyWordsTest {

    @Test
    public void anglesBecomeWordsAPersonActsOn() {
        assertEquals(R.string.find_ahead, FindNearbyActivity.directionWords(0));
        assertEquals(R.string.find_ahead, FindNearbyActivity.directionWords(-15));
        assertEquals(R.string.find_slightly_right, FindNearbyActivity.directionWords(30));
        assertEquals(R.string.find_slightly_left, FindNearbyActivity.directionWords(-30));
        assertEquals(R.string.find_to_the_right, FindNearbyActivity.directionWords(90));
        assertEquals(R.string.find_to_the_left, FindNearbyActivity.directionWords(-90));
        assertEquals(R.string.find_behind, FindNearbyActivity.directionWords(180));
        assertEquals(R.string.find_behind, FindNearbyActivity.directionWords(-140));
        assertEquals(0, FindNearbyActivity.directionWords(Double.NaN));
    }

    @Test
    public void theTurnIsShownAsProgressTowardsAGoodDirection() {
        final BearingEstimator estimator = new BearingEstimator();
        assertEquals(0, FindNearbyActivity.turnProgressPercent(estimator.estimate(0)));
        for (int h = 0; h < 150; h += 30) {
            estimator.add(h, -70, 0);
        }
        assertEquals(50, FindNearbyActivity.turnProgressPercent(estimator.estimate(0)));
        for (int h = 0; h < 360; h += 30) {
            estimator.add(h, -70, 0);
        }
        assertEquals(100, FindNearbyActivity.turnProgressPercent(estimator.estimate(0)));
    }

    @Test
    public void theSamsungSessionIsReadOutOfTheCookies() {
        assertEquals("abc", SamsungFindActivity.sessionCookie("WMONID=x; JSESSIONID=abc; other=y"));
        assertEquals(null, SamsungFindActivity.sessionCookie("WMONID=x"));
        assertEquals(null, SamsungFindActivity.sessionCookie("JSESSIONID="));
        assertEquals(null, SamsungFindActivity.sessionCookie(null));
    }
}
