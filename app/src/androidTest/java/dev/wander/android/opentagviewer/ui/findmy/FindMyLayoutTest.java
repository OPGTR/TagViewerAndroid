package dev.wander.android.opentagviewer.ui.findmy;

import static androidx.test.platform.app.InstrumentationRegistry.getInstrumentation;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import dev.wander.android.opentagviewer.R;
import dev.wander.android.opentagviewer.ble.FindMyAdvertisement;
import dev.wander.android.opentagviewer.ble.TagLocator;
import dev.wander.android.opentagviewer.ui.find.FindNearbyView;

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

    /**
     * Every row's battery ends at the same place, whether or not the row has a distance under
     * it. It used to follow the name, so it sat mid-row on rows with a distance and at the edge
     * on the rest. The percentage shows only when the source gave one.
     */
    @Test
    public void everyBatteryEndsAtTheSameEdgeAndShowsAPercentageOnlyWhenKnown() {
        final List<FindMyList.Row> rows = new ArrayList<>();
        rows.add(FindMyList.Row.builder().beaconId("car").name("Dacia").hasLocation(true)
                .address("Rue du Galz").lastSeenMs(System.currentTimeMillis()).distanceMetres(10.0)
                .battery(FindMyAdvertisement.BatteryLevel.VERY_LOW).build());
        rows.add(FindMyList.Row.builder().beaconId("wallet").name("Portefeuille").hasLocation(true)
                .address("Rue du Galz").lastSeenMs(System.currentTimeMillis()).distanceMetres(20.0)
                .battery(FindMyAdvertisement.BatteryLevel.MEDIUM).batteryPercent(64).build());
        rows.add(FindMyList.Row.builder().beaconId("bag").name("Sac à dos").hasLocation(true)
                .withYou(true).battery(FindMyAdvertisement.BatteryLevel.FULL).build());
        rows.add(FindMyList.Row.builder().beaconId("keys").name("Clé").hasLocation(false).build());
        for (final Context context : List.of(this.light, this.dark)) {
            final LinearLayout list = this.inflateSheet(context, rows, FindMyListSheet.Kind.ITEMS,
                    new ArrayList<>()).findViewById(R.id.findmy_sheet_rows);
            final int[] ends = new int[3];
            for (int i = 0; i < 3; i++) {
                final View battery = list.getChildAt(i).findViewById(R.id.findmy_row_battery);
                assertEquals(View.VISIBLE, battery.getVisibility());
                assertTrue(battery.getWidth() > 0);
                final int[] at = new int[2];
                battery.getLocationInWindow(at);
                ends[i] = at[0] + battery.getWidth();
            }
            assertEquals("a battery above a distance must end where one without does", ends[2], ends[0]);
            assertEquals(ends[2], ends[1]);
            assertEquals(View.GONE, list.getChildAt(0).findViewById(R.id.findmy_row_battery_percent).getVisibility());
            final TextView percent = list.getChildAt(1).findViewById(R.id.findmy_row_battery_percent);
            assertEquals(View.VISIBLE, percent.getVisibility());
            assertEquals(context.getString(R.string.battery_percent, 64), percent.getText().toString());
            assertEquals(View.GONE, list.getChildAt(3).findViewById(R.id.findmy_row_battery_group).getVisibility());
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

    /** The search field belongs to the search sheet alone, and an empty result says it found none. */
    @Test
    public void onlyTheSearchSheetHasASearchField() {
        for (final FindMyListSheet.Kind kind : new FindMyListSheet.Kind[]{
                FindMyListSheet.Kind.ITEMS, FindMyListSheet.Kind.DEVICES, FindMyListSheet.Kind.SEARCH}) {
            final View sheet = this.inflateSheet(this.dark, List.of(), kind, new ArrayList<>());
            assertEquals(kind.toString(), kind == FindMyListSheet.Kind.SEARCH ? View.VISIBLE : View.GONE,
                    sheet.findViewById(R.id.findmy_sheet_search_field).getVisibility());
        }
        final View search = this.inflateSheet(this.dark, List.of(),
                FindMyListSheet.Kind.SEARCH, new ArrayList<>());
        assertEquals(this.dark.getString(R.string.map_search_nothing),
                ((TextView) search.findViewById(R.id.findmy_sheet_empty)).getText().toString());
    }

    @Test
    public void theMeCardsButtonsDoWhatTheySay() {
        for (final Context context : List.of(this.light, this.dark)) {
            final List<String> done = new ArrayList<>();
            getInstrumentation().runOnMainSync(() -> {
                final View card = MeCard.create(context, new MeCard.Actions() {
                    @Override public void manageItems() { done.add("manage"); }
                    @Override public void notificationSettings() { done.add("notifications"); }
                    @Override public void settings() { done.add("settings"); }
                });
                measure(card);
                final int before = card.getMeasuredHeight();
                MeCard.showAddress(card, "5 Rue du Galz, 68920 Wintzenheim, Alsace, France, Europe");
                measure(card);
                assertTrue(before > 0);
                assertEquals("the card grows when the address arrives", before, card.getMeasuredHeight());
                assertEquals("5 Rue du Galz, 68920 Wintzenheim, Alsace, France, Europe",
                        ((TextView) card.findViewById(R.id.findmy_me_address)).getText().toString());
                // What SlidingPanelLayout takes hold of
                assertNotNull(card.findViewById(R.id.tag_item_container));
                assertNotNull(card.findViewById(R.id.tag_icon));
                assertNotNull(card.findViewById(R.id.card_handle));
                card.findViewById(R.id.findmy_me_manage).performClick();
                card.findViewById(R.id.findmy_me_notifications).performClick();
                card.findViewById(R.id.findmy_me_settings).performClick();
            });
            assertEquals(List.of("manage", "notifications", "settings"), done);
        }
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
    public void theFindScreenInflatesWithEveryPartItLooksUp() {
        for (final Context context : List.of(this.light, this.dark)) {
            getInstrumentation().runOnMainSync(() -> {
                final View screen = LayoutInflater.from(context)
                        .inflate(R.layout.activity_find_nearby, null);
                // A real screen's height, not UNSPECIFIED: the middle takes the space left over
                // (height 0dp, weight 1), so with no height to share out it gets none.
                screen.measure(
                        View.MeasureSpec.makeMeasureSpec(WIDTH_PX, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(SCREEN_HEIGHT_PX, View.MeasureSpec.EXACTLY));
                screen.layout(0, 0, WIDTH_PX, SCREEN_HEIGHT_PX);
                for (final int id : new int[] {R.id.find_back, R.id.find_title, R.id.find_level,
                        R.id.find_trend, R.id.find_direction, R.id.find_direction_words, R.id.find_root,
                        R.id.find_fast_signal, R.id.find_ring}) {
                    assertNotNull(screen.findViewById(id));
                }
                final FindNearbyView nearby = screen.findViewById(R.id.find_nearby);
                assertTrue("the dots and arrow must have room to draw, got "
                        + nearby.getMeasuredHeight() + "px", nearby.getMeasuredHeight() > 600);

                nearby.setProximity(0.8f, true);
                assertEquals(0.8f, nearby.getTargetFraction(), 0f);
                nearby.setProximity(3f, true);
                assertEquals("clamped", 1f, nearby.getTargetFraction(), 0f);
            });
        }
    }

    private static boolean isWhiteAt(final Bitmap bitmap, final float cx, final float cy,
                                     final double screenDeg, final float distance) {
        final double rad = Math.toRadians(screenDeg);
        // Screen angle 0 is straight up; clockwise positive, as Canvas.rotate draws it.
        final int x = Math.round(cx + (float) Math.sin(rad) * distance);
        final int y = Math.round(cy - (float) Math.cos(rad) * distance);
        final int pixel = bitmap.getPixel(x, y);
        return Color.alpha(pixel) > 200 && Color.red(pixel) > 200 && Color.green(pixel) > 200;
    }

    private FindNearbyView drawnAt(final int size) {
        final FindNearbyView view = new FindNearbyView(this.light);
        view.measure(View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, size, size);
        return view;
    }

    private static Bitmap render(final View view) {
        final Bitmap bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(bitmap));
        return bitmap;
    }

    /**
     * The arrow is drawn where the item lies relative to where the person faces: item at 100
     * degrees, person facing 40, so 60 degrees to the right on screen - and not opposite, and not
     * straight up as if the bearing were ignored.
     */
    @Test
    public void theArrowPointsWhereTheItemIsRelativeToTheHeading() {
        getInstrumentation().runOnMainSync(() -> {
            final int size = 1000;
            final FindNearbyView view = this.drawnAt(size);
            view.setHeading(40);
            assertFalse("no arrow before a direction", view.isShowingArrow());

            view.setDirection(TagLocator.Quality.GOOD, 100);
            assertTrue(view.isShowingArrow());
            assertFalse(view.isFacing());
            assertEquals(60, view.getRelativeBearing(), 8);

            final Bitmap bitmap = render(view);
            final float c = size / 2f;
            final float radius = c * 0.92f;
            final double drawn = view.getRelativeBearing();
            assertTrue("arrow head missing", isWhiteAt(bitmap, c, c, drawn, radius * 0.4f));
            assertFalse("arrow drawn backwards", isWhiteAt(bitmap, c, c, drawn + 180, radius * 0.8f));
            assertFalse("arrow drawn at the heading, ignoring the bearing",
                    isWhiteAt(bitmap, c, c, 0, radius * 0.45f));

            view.setHeading(100);
            assertTrue("turned to face it", view.isFacing());
            view.setHere(true);
            assertFalse("within reach, the circle replaces the arrow", view.isShowingArrow());
            view.clear();
            assertFalse(view.isShowingArrow());
        });
    }

    /** Very close and no direction: the solid "it is here" circle, as Apple draws it. */
    @Test
    public void veryCloseWithNoDirectionShowsTheHereCircle() {
        getInstrumentation().runOnMainSync(() -> {
            final FindNearbyView view = this.drawnAt(600);
            view.setProximity(0.95f, true);
            assertTrue(view.isShowingHere());
            final Bitmap bitmap = render(view);
            final int centre = bitmap.getPixel(300, 300);
            assertEquals(255, Color.red(centre));
            assertEquals(255, Color.alpha(centre));

            view.setProximity(0.95f, false);
            assertFalse("no signal, nothing is here", view.isShowingHere());
            view.setProximity(0.3f, true);
            assertFalse(view.isShowingHere());
        });
    }

    /** White text on the facing green has to stay readable at the size the instructions use. */
    @Test
    public void textOnTheFacingGreenIsReadable() {
        final double ratio = ColorUtils.calculateContrast(Color.WHITE, FindNearbyView.FACING_GREEN);
        assertTrue("contrast " + ratio, ratio >= 4.5);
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
