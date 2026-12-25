package dev.wander.android.opentagviewer;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.closeSoftKeyboard;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.hasErrorText;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static androidx.test.platform.app.InstrumentationRegistry.getInstrumentation;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.res.Configuration;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;

import dev.wander.android.opentagviewer.homeassistant.HomeAssistantSettings;
import dev.wander.android.opentagviewer.samsung.SamsungAuth;
import dev.wander.android.opentagviewer.service.BackgroundRefreshJob;
import dev.wander.android.opentagviewer.samsung.SamsungSession;
import dev.wander.android.opentagviewer.source.ExtraSourcesSettings;

/**
 * The Home Assistant and Samsung SmartThings Find screens: they inflate in light and dark, say
 * what state they are in, and refuse to start signing in without an address. Nothing here talks
 * to Home Assistant or Samsung - the sign-in pages themselves are theirs.
 */
@RunWith(AndroidJUnit4.class)
public class LinkingScreensTest {

    private ActivityScenario<?> scenario;
    private Context target;

    @Before
    public void forgetBothLinks() {
        this.target = getInstrumentation().getTargetContext();
        new HomeAssistantSettings(this.target).unlink();
        new SamsungSession(new ExtraSourcesSettings(this.target)).signOut();
    }

    @After
    public void tearDown() {
        if (this.scenario != null) {
            this.scenario.close();
        }
        new HomeAssistantSettings(this.target).unlink();
        BackgroundRefreshJob.sync(this.target);
        new SamsungSession(new ExtraSourcesSettings(this.target)).signOut();
    }

    @Test
    public void bothScreensInflateWithEveryIdTheirCodeLooksUp() {
        final Configuration night = new Configuration(this.target.getResources().getConfiguration());
        night.uiMode = (night.uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | Configuration.UI_MODE_NIGHT_YES;
        final List<Context> contexts = List.of(
                new ContextThemeWrapper(this.target, R.style.Theme_OpenTagViewer),
                new ContextThemeWrapper(this.target.createConfigurationContext(night), R.style.Theme_OpenTagViewer));
        for (final Context context : contexts) {
            getInstrumentation().runOnMainSync(() -> {
                final View ha = LayoutInflater.from(context).inflate(R.layout.activity_home_assistant, null);
                for (final int id : new int[] {R.id.home_assistant_root, R.id.home_assistant_back,
                        R.id.home_assistant_explainer, R.id.home_assistant_url, R.id.home_assistant_status,
                        R.id.home_assistant_connect, R.id.home_assistant_send_now,
                        R.id.home_assistant_disconnect, R.id.home_assistant_enabled,
                        R.id.home_assistant_battery_limit, R.id.home_assistant_battery_limit_lift,
                        R.id.home_assistant_login, R.id.home_assistant_login_cancel,
                        R.id.home_assistant_login_progress, R.id.home_assistant_webview_holder}) {
                    assertNotNull("home assistant id " + id, ha.findViewById(id));
                }
                final View samsung = LayoutInflater.from(context).inflate(R.layout.activity_samsung_find, null);
                for (final int id : new int[] {R.id.samsung_find_root, R.id.samsung_find_back,
                        R.id.samsung_find_explainer, R.id.samsung_find_status, R.id.samsung_find_connect,
                        R.id.samsung_find_import, R.id.samsung_find_disconnect}) {
                    assertNotNull("samsung id " + id, samsung.findViewById(id));
                }
            });
        }
    }

    @Test
    public void homeAssistantNotLinkedOffersOnlySigningIn() {
        this.scenario = ActivityScenario.launch(HomeAssistantActivity.class);
        Eventually.check(() -> onView(withId(R.id.home_assistant_status))
                .check(matches(withText(R.string.home_assistant_not_linked))));
        onView(withId(R.id.home_assistant_connect)).check(matches(withText(R.string.home_assistant_connect)));
        onView(withId(R.id.home_assistant_send_now)).check(matches(not(isDisplayed())));
        onView(withId(R.id.home_assistant_disconnect)).check(matches(not(isDisplayed())));
        onView(withId(R.id.home_assistant_enabled)).check(matches(not(isDisplayed())));
    }

    /**
     * Linked, it says when it last updated by itself and what went wrong, and offers to lift the
     * limit Android puts on it - which a freshly installed app always has.
     */
    @Test
    public void homeAssistantLinkedSaysWhatHappensInTheBackground() {
        final HomeAssistantSettings settings = new HomeAssistantSettings(this.target);
        settings.link("http://127.0.0.1:1", "token");
        settings.recordBackground(System.currentTimeMillis(), true);
        this.scenario = ActivityScenario.launch(HomeAssistantActivity.class);
        Eventually.check(() -> onView(withId(R.id.home_assistant_status)).check(matches(withText(
                containsString(this.target.getString(R.string.home_assistant_background_apple_failed))))));
        onView(withId(R.id.home_assistant_battery_limit_lift)).perform(scrollTo())
                .check(matches(isDisplayed()));
    }

    /** The switch is what decides whether anything runs with the app closed. */
    @Test
    public void turningSendingOffCancelsTheBackgroundRefreshAndOnBringsItBack() {
        new HomeAssistantSettings(this.target).link("http://127.0.0.1:1", "token");
        BackgroundRefreshJob.sync(this.target);
        assertTrue(BackgroundRefreshJob.isScheduled(this.target));
        this.scenario = ActivityScenario.launch(HomeAssistantActivity.class);
        Eventually.perform("the switch, off", () -> !BackgroundRefreshJob.isScheduled(this.target),
                () -> onView(withId(R.id.home_assistant_enabled)).perform(scrollTo(), click()));
        Eventually.check(() -> onView(withId(R.id.home_assistant_battery_limit))
                .check(matches(not(isDisplayed()))));
        Eventually.perform("the switch, on", () -> BackgroundRefreshJob.isScheduled(this.target),
                () -> onView(withId(R.id.home_assistant_enabled)).perform(scrollTo(), click()));
    }

    /** No address: say so on the field, and do not open a sign-in page to nowhere. */
    @Test
    public void homeAssistantWithNoAddressSaysSoAndOpensNothing() {
        this.scenario = ActivityScenario.launch(HomeAssistantActivity.class);
        Eventually.check(() -> onView(withId(R.id.home_assistant_connect)).check(matches(isDisplayed())));
        onView(withId(R.id.home_assistant_url)).perform(replaceText("   "), closeSoftKeyboard());
        onView(withId(R.id.home_assistant_connect)).perform(scrollTo(), click());
        Eventually.check(() -> onView(withId(R.id.home_assistant_url)).check(matches(hasErrorText(
                this.target.getString(R.string.home_assistant_url_missing)))));
        onView(withId(R.id.home_assistant_login)).check(matches(not(isDisplayed())));
    }

    @Test
    public void samsungNotSignedInOffersOnlySigningIn() {
        this.scenario = ActivityScenario.launch(SamsungFindActivity.class);
        Eventually.check(() -> onView(withId(R.id.samsung_find_status))
                .check(matches(withText(R.string.samsung_find_not_signed_in))));
        onView(withId(R.id.samsung_find_connect)).check(matches(withText(R.string.samsung_find_connect)));
        onView(withId(R.id.samsung_find_import)).check(matches(not(isDisplayed())));
        onView(withId(R.id.samsung_find_disconnect)).check(matches(not(isDisplayed())));
    }

    @Test
    public void samsungSignedInOffersAddingDevices() {
        new SamsungSession(new ExtraSourcesSettings(this.target)).signedIn(
                new SamsungAuth.Tokens("ACC", "REF", "user", "https://auth"));
        this.scenario = ActivityScenario.launch(SamsungFindActivity.class);
        Eventually.check(() -> onView(withId(R.id.samsung_find_status))
                .check(matches(withText(R.string.samsung_find_signed_in))));
        onView(withId(R.id.samsung_find_import)).check(matches(isDisplayed()));
        onView(withId(R.id.samsung_find_connect)).check(matches(not(isDisplayed())));
    }

    /** An ended session says so and offers signing in again, rather than going quiet. */
    @Test
    public void anExpiredSamsungSessionAsksToSignInAgain() {
        final SamsungSession session = new SamsungSession(new ExtraSourcesSettings(this.target));
        session.signedIn(new SamsungAuth.Tokens("ACC", "REF", "user", "https://auth"));
        session.markExpired();
        this.scenario = ActivityScenario.launch(SamsungFindActivity.class);
        Eventually.check(() -> onView(withId(R.id.samsung_find_status))
                .check(matches(withText(R.string.samsung_find_expired))));
        onView(withId(R.id.samsung_find_connect)).check(matches(withText(R.string.samsung_find_reconnect)));
        onView(withId(R.id.samsung_find_import)).check(matches(not(isDisplayed())));
        onView(withId(R.id.samsung_find_disconnect)).check(matches(isDisplayed()));
    }
}
