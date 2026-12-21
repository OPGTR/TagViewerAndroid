package dev.wander.android.opentagviewer.ui.find;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.Random;

import dev.wander.android.opentagviewer.FindNearbyActivity;
import dev.wander.android.opentagviewer.R;
import dev.wander.android.opentagviewer.SamsungFindActivity;
import dev.wander.android.opentagviewer.ble.TagLocator;

public class FindNearbyWordsTest {

    @Test
    public void anglesBecomeWordsAPersonActsOn() {
        assertEquals(R.string.find_ahead, FindTexts.directionWords(0));
        assertEquals(R.string.find_ahead, FindTexts.directionWords(-15));
        assertEquals(R.string.find_slightly_right, FindTexts.directionWords(30));
        assertEquals(R.string.find_slightly_left, FindTexts.directionWords(-30));
        assertEquals(R.string.find_to_the_right, FindTexts.directionWords(90));
        assertEquals(R.string.find_to_the_left, FindTexts.directionWords(-90));
        assertEquals(R.string.find_behind, FindTexts.directionWords(180));
        assertEquals(R.string.find_behind, FindTexts.directionWords(-140));
        assertEquals(0, FindTexts.directionWords(Double.NaN));
    }

    /** Before any reading: the instruction to walk, and no distance. */
    @Test
    public void beforeAnythingIsHeardItAsksThePersonToWalk() {
        final TagLocator.Estimate e = new TagLocator(new Random(1), null).estimate();
        assertEquals(R.string.find_direction_turn, FindTexts.hint(e, 0));
        assertEquals(-1, FindTexts.metres(e));
    }

    /** A strong steady signal with a remembered reference: a distance, and "here" up close. */
    @Test
    public void distancesBecomeWholeMetresOrHere() {
        final TagLocator near = new TagLocator(new Random(2), -60.0);
        for (int i = 0; i < 12; i++) {
            near.observe(Double.NaN, -53, 1.0);
        }
        assertEquals(0, FindTexts.metres(near.estimate()));

        final TagLocator far = new TagLocator(new Random(3), -60.0);
        for (int i = 0; i < 12; i++) {
            far.observe(Double.NaN, -81, 1.0);
        }
        final int metres = FindTexts.metres(far.estimate());
        assertEquals("about nine metres at -81 dBm", true, metres >= 6 && metres <= 13);
    }

    @Test
    public void smartTagSignalsAreDescribedInWords() {
        assertEquals(R.string.find_signal_strong, FindNearbyActivity.signalWord(-55));
        assertEquals(R.string.find_signal_medium, FindNearbyActivity.signalWord(-72));
        assertEquals(R.string.find_signal_weak, FindNearbyActivity.signalWord(-90));
    }

    @Test
    public void theSamsungSessionIsReadOutOfTheCookies() {
        assertEquals("abc", SamsungFindActivity.sessionCookie("WMONID=x; JSESSIONID=abc; other=y"));
        assertEquals(null, SamsungFindActivity.sessionCookie("WMONID=x"));
        assertEquals(null, SamsungFindActivity.sessionCookie("JSESSIONID="));
        assertEquals(null, SamsungFindActivity.sessionCookie(null));
    }
}
