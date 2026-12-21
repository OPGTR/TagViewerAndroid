package dev.wander.android.opentagviewer.ui.findmy;

import static androidx.test.platform.app.InstrumentationRegistry.getInstrumentation;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.res.Configuration;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import dev.wander.android.opentagviewer.R;
import dev.wander.android.opentagviewer.ui.find.ProximityCircleView;

/**
 * Inflates and measures the new Find My-style layouts and the Find screen, light and dark, and
 * checks what each row says - AGENTS.md rule 12. No activity, no map, no account.
 */
@RunWith(AndroidJUnit4.class)
public class FindMyLayoutTest {

    private static final int WIDTH_PX = 1080;
    private static final int SCREEN_HEIGHT_PX = 2200;

    private static final String A_RIDICULOUS_NAME =
            "My absolutely enormous and unreasonably descriptive spare bicycle key tag";

    private Context light;
    private Context dark;

    @Before
    public void setUp() {
        final Context target = getInstrumentation().getTargetContext();
        this.light = new ContextThemeWrapper(target, R.style.Theme_OpenTagViewer);

        final Configuration night = new Configuration(target.getResources().getConfiguration());
        night.uiMode = (night.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                | Configuration.UI_MODE_NIGHT_YES;
        this.dark = new ContextThemeWrapper(
                target.createConfigurationContext(night), R.style.Theme_OpenTagViewer);
    }

    private static List<FindMyList.Row> threeRows() {
        final List<FindMyList.Row> rows = new ArrayList<>();
        rows.add(FindMyList.Row.builder().beaconId("bag").name("Sac à dos").emoji("🎒")
                .hasLocation(false).build());
        rows.add(FindMyList.Row.builder().beaconId("keys").name(A_RIDICULOUS_NAME)
                .hasLocation(true).address("Rue du Galz").lastSeenMs(System.currentTimeMillis())
                .distanceMetres(2_340.0).build());
        rows.add(FindMyList.Row.builder().beaconId("wallet").name("Wallet")
                .hasLocation(true).withYou(true).distanceMetres(3.0).build());
        return rows;
    }

    private View inflateSheet(final Context context, final List<FindMyList.Row> rows,
                              final FindMyListSheet.Kind kind, final List<String> picked) {
        final AtomicReference<View> out = new AtomicReference<>();
        getInstrumentation().runOnMainSync(() -> {
            final View sheet = LayoutInflater.from(context).inflate(R.layout.findmy_sheet, null);
            FindMyListSheet.bind(sheet, kind, rows, (view, id) -> view.setImageResource(
                    R.drawable.findmy_items_24), picked::add);
            measure(sheet);
            out.set(sheet);
        });
        return out.get();
    }

    private static void measure(final View view) {
        view.measure(View.MeasureSpec.makeMeasureSpec(WIDTH_PX, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        view.layout(0, 0, view.getMeasuredWidth(), view.getMeasuredHeight());
    }

    @Test
    public void everyRowIsDrawnAndSaysWhereTheItemIs() {
        for (final Context context : List.of(this.light, this.dark)) {
            final View sheet = this.inflateSheet(context, threeRows(),
                    FindMyListSheet.Kind.ITEMS, new ArrayList<>());
            final LinearLayout list = sheet.findViewById(R.id.findmy_sheet_rows);
            assertEquals(3, list.getChildCount());
            assertTrue(sheet.getMeasuredHeight() > 0);

            final View bag = list.getChildAt(0);
            assertEquals(context.getString(R.string.findmy_no_location),
                    ((TextView) bag.findViewById(R.id.findmy_row_detail)).getText().toString());
            assertEquals(View.VISIBLE, bag.findViewById(R.id.findmy_row_emoji).getVisibility());
            assertEquals(View.GONE, bag.findViewById(R.id.findmy_row_icon).getVisibility());
            assertEquals(View.GONE, bag.findViewById(R.id.findmy_row_distance).getVisibility());

            final View keys = list.getChildAt(1);
            assertTrue(((TextView) keys.findViewById(R.id.findmy_row_detail)).getText()
                    .toString().startsWith("Rue du Galz · "));
            assertEquals(View.VISIBLE, keys.findViewById(R.id.findmy_row_distance).getVisibility());
            assertEquals(View.VISIBLE, keys.findViewById(R.id.findmy_row_icon).getVisibility());
            assertTrue("a long name must not push the distance off the row",
                    keys.findViewById(R.id.findmy_row_distance).getRight() <= WIDTH_PX);
            assertTrue(keys.findViewById(R.id.findmy_row_distance).getWidth() > 0);

            final View wallet = list.getChildAt(2);
            assertEquals(context.getString(R.string.findmy_with_you),
                    ((TextView) wallet.findViewById(R.id.findmy_row_detail)).getText().toString());
            assertEquals("no distance for an item in hand", View.GONE,
                    wallet.findViewById(R.id.findmy_row_distance).getVisibility());
        }
    }

    @Test
    public void tappingARowReportsItsTag() {
        final List<String> picked = new ArrayList<>();
        final View sheet = this.inflateSheet(this.light, threeRows(),
                FindMyListSheet.Kind.ITEMS, picked);
        getInstrumentation().runOnMainSync(() ->
                ((LinearLayout) sheet.findViewById(R.id.findmy_sheet_rows)).getChildAt(1)
                        .performClick());
        assertEquals(List.of("keys"), picked);
    }

    @Test
    public void anEmptyTabSaysSo() {
        final View items = this.inflateSheet(this.light, List.of(),
                FindMyListSheet.Kind.ITEMS, new ArrayList<>());
        final TextView empty = items.findViewById(R.id.findmy_sheet_empty);
        assertEquals(View.VISIBLE, empty.getVisibility());
        assertEquals(this.light.getString(R.string.findmy_empty_items), empty.getText().toString());

        final View devices = this.inflateSheet(this.light, List.of(),
                FindMyListSheet.Kind.DEVICES, new ArrayList<>());
        assertEquals(this.light.getString(R.string.findmy_empty_devices),
                ((TextView) devices.findViewById(R.id.findmy_sheet_empty)).getText().toString());
    }

    @Test
    public void theMePanelsButtonsDoWhatTheySay() {
        final List<String> done = new ArrayList<>();
        final AtomicReference<View> out = new AtomicReference<>();
        getInstrumentation().runOnMainSync(() -> {
            final View sheet = LayoutInflater.from(this.dark).inflate(R.layout.findmy_sheet, null);
            FindMyListSheet.bindMe(sheet, "5 Rue du Galz", new FindMyListSheet.MeActions() {
                @Override public void manageItems() { done.add("manage"); }
                @Override public void notificationSettings() { done.add("notifications"); }
                @Override public void settings() { done.add("settings"); }
            }, () -> done.add("closed"));
            measure(sheet);
            out.set(sheet);
            sheet.findViewById(R.id.findmy_me_manage).performClick();
            sheet.findViewById(R.id.findmy_me_notifications).performClick();
            sheet.findViewById(R.id.findmy_me_settings).performClick();
        });
        assertEquals("5 Rue du Galz",
                ((TextView) out.get().findViewById(R.id.findmy_me_address)).getText().toString());
        assertEquals(List.of("closed", "manage", "closed", "notifications", "closed", "settings"),
                done);
    }

    @Test
    public void theTabBarInflatesWithThreeTabs() {
        for (final Context context : List.of(this.light, this.dark)) {
            getInstrumentation().runOnMainSync(() -> {
                final View bar = LayoutInflater.from(context)
                        .inflate(R.layout.findmy_tab_bar, null);
                measure(bar);
                assertNotNull(bar.findViewById(R.id.findmy_tab_devices));
                assertNotNull(bar.findViewById(R.id.findmy_tab_items));
                assertNotNull(bar.findViewById(R.id.findmy_tab_me));
                assertTrue(bar.getMeasuredHeight() > 0);
                assertEquals(3, ((LinearLayout) bar).getChildCount());
            });
        }
    }

    @Test
    public void theFindScreenInflatesAndItsCircleKeepsItsTarget() {
        for (final Context context : List.of(this.light, this.dark)) {
            getInstrumentation().runOnMainSync(() -> {
                final View screen = LayoutInflater.from(context)
                        .inflate(R.layout.activity_find_nearby, null);
                // A real screen's height, not UNSPECIFIED: the circle takes the space left over
                // (height 0dp, weight 1), so with no height to share out it gets none.
                screen.measure(
                        View.MeasureSpec.makeMeasureSpec(WIDTH_PX, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(SCREEN_HEIGHT_PX, View.MeasureSpec.EXACTLY));
                screen.layout(0, 0, WIDTH_PX, SCREEN_HEIGHT_PX);
                assertNotNull(screen.findViewById(R.id.find_back));
                assertNotNull(screen.findViewById(R.id.find_title));
                assertNotNull(screen.findViewById(R.id.find_level));
                assertNotNull(screen.findViewById(R.id.find_trend));
                final ProximityCircleView circle = screen.findViewById(R.id.find_circle);
                assertTrue("the circle must have room to draw, got "
                        + circle.getMeasuredHeight() + "px", circle.getMeasuredHeight() > 600);

                circle.setFraction(0.8f);
                assertEquals(0.8f, circle.getTargetFraction(), 0f);
                circle.setFraction(3f);
                assertEquals("clamped", 1f, circle.getTargetFraction(), 0f);
            });
        }
    }

    @Test
    public void theDeviceScreenHasTheNewControls() {
        getInstrumentation().runOnMainSync(() -> {
            final View screen = LayoutInflater.from(this.light)
                    .inflate(R.layout.activity_device_info, null);
            assertNotNull(screen.findViewById(R.id.device_notify_when_found));
            assertNotNull(screen.findViewById(R.id.device_notify_when_found_explainer));
            assertNotNull(screen.findViewById(R.id.device_find_nearby));
        });
    }
}
