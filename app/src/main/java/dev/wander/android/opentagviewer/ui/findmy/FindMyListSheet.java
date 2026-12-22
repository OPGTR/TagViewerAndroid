package dev.wander.android.opentagviewer.ui.findmy;

import static android.view.View.GONE;
import static android.view.View.VISIBLE;

import android.content.Context;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;

import java.text.NumberFormat;
import java.util.List;
import java.util.function.Consumer;

import dev.wander.android.opentagviewer.R;
import dev.wander.android.opentagviewer.ui.maps.NearbyBatteryIcon;

/**
 * The sheet a Find My tab opens over the map: a list of items or devices, or the Me panel.
 *
 * <p>Built as a {@link BottomSheetDialog} rather than a persistent sheet inside the map's layout
 * on purpose. The card carousel at the bottom of the map carries most of what the screen does -
 * ring, refresh, history, the nearby label, marker focus - and has its own tests. A persistent
 * sheet would have to take its place; a dialog sits over it and leaves it untouched, so this adds
 * the Find My way of browsing without rewriting what already works.
 *
 * <p>The rows are built by {@link #bind}, which takes plain {@link FindMyList.Row}s, so the
 * layout can be inflated and checked in a test without an activity.
 */
public final class FindMyListSheet {

    /** What a sheet shows. SEARCH is everything, with a field to narrow it. */
    public enum Kind { ITEMS, DEVICES, SEARCH, ME }

    /** The Me panel's buttons. */
    public interface MeActions {
        void manageItems();
        void notificationSettings();
        void settings();
    }

    private FindMyListSheet() {
    }

    /** Shows a list sheet. {@code onPick} gets the tapped row's beacon id; the sheet closes. */
    public static BottomSheetDialog showList(final Context context, final Kind kind,
                                             final List<FindMyList.Row> rows,
                                             final IconSource icons,
                                             final Consumer<String> onPick) {
        final BottomSheetDialog dialog = new BottomSheetDialog(context);
        final View sheet = LayoutInflater.from(context).inflate(R.layout.findmy_sheet, null);
        final Consumer<String> pick = beaconId -> {
            dialog.dismiss();
            onPick.accept(beaconId);
        };
        bind(sheet, kind, rows, icons, pick);
        dialog.setContentView(sheet);
        if (kind == Kind.SEARCH) {
            final EditText search = sheet.findViewById(R.id.findmy_sheet_search);
            search.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(final CharSequence s, final int a, final int b, final int c) {
                }

                @Override
                public void onTextChanged(final CharSequence s, final int a, final int b, final int c) {
                }

                @Override
                public void afterTextChanged(final Editable typed) {
                    bind(sheet, kind, FindMyList.matching(rows, typed.toString()), icons, pick);
                }
            });
            // Tall from the start: a sheet that shrank with the matches would jump about while
            // somebody types, and sit under the keyboard.
            sheet.setMinimumHeight(context.getResources().getDisplayMetrics().heightPixels);
            dialog.getBehavior().setSkipCollapsed(true);
            dialog.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
            if (dialog.getWindow() != null) {
                dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                        | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            }
            search.requestFocus();
        }
        dialog.show();
        return dialog;
    }

    /** Shows the Me sheet. */
    public static BottomSheetDialog showMe(final Context context, @Nullable final String myAddress,
                                           final MeActions actions) {
        final BottomSheetDialog dialog = new BottomSheetDialog(context);
        final View sheet = LayoutInflater.from(context).inflate(R.layout.findmy_sheet, null);
        bindMe(sheet, myAddress, actions, dialog::dismiss);
        dialog.setContentView(sheet);
        dialog.show();
        return dialog;
    }

    /** Fills an inflated {@code findmy_sheet} with rows. Public for the layout test. */
    public static void bind(final View sheet, final Kind kind, final List<FindMyList.Row> rows,
                            final IconSource icons, final Consumer<String> onPick) {
        final Context context = sheet.getContext();
        ((TextView) sheet.findViewById(R.id.findmy_sheet_title)).setText(
                kind == Kind.DEVICES ? R.string.findmy_tab_devices
                        : kind == Kind.SEARCH ? R.string.map_search_title : R.string.findmy_tab_items);
        sheet.findViewById(R.id.findmy_sheet_search_field)
                .setVisibility(kind == Kind.SEARCH ? VISIBLE : GONE);

        final LinearLayout list = sheet.findViewById(R.id.findmy_sheet_rows);
        list.removeAllViews();
        final LayoutInflater inflater = LayoutInflater.from(context);
        final long now = System.currentTimeMillis();

        for (final FindMyList.Row row : rows) {
            final View v = inflater.inflate(R.layout.findmy_list_row, list, false);
            ((TextView) v.findViewById(R.id.findmy_row_name)).setText(row.getName());

            final TextView emoji = v.findViewById(R.id.findmy_row_emoji);
            final ImageView icon = v.findViewById(R.id.findmy_row_icon);
            if (row.getEmoji() != null && !row.getEmoji().isEmpty()) {
                emoji.setText(row.getEmoji());
                emoji.setVisibility(VISIBLE);
                icon.setVisibility(GONE);
            } else {
                icons.applyTo(icon, row.getBeaconId());
                icon.setVisibility(VISIBLE);
                emoji.setVisibility(GONE);
            }

            ((TextView) v.findViewById(R.id.findmy_row_detail)).setText(detailFor(context, row, now));
            bindBattery(v, row);

            final TextView distance = v.findViewById(R.id.findmy_row_distance);
            if (row.getDistanceMetres() != null && !row.isWithYou()) {
                distance.setText(distanceText(context, row.getDistanceMetres()));
                distance.setVisibility(VISIBLE);
            } else {
                distance.setVisibility(GONE);
            }

            v.setOnClickListener(clicked -> onPick.accept(row.getBeaconId()));
            v.setTag(row.getBeaconId());
            list.addView(v);
        }

        final TextView empty = sheet.findViewById(R.id.findmy_sheet_empty);
        if (rows.isEmpty()) {
            empty.setText(kind == Kind.DEVICES
                    ? R.string.findmy_empty_devices
                    : kind == Kind.SEARCH ? R.string.map_search_nothing
                    : R.string.findmy_empty_items);
            empty.setVisibility(VISIBLE);
        } else {
            empty.setVisibility(GONE);
        }
    }

    /** The battery icon, with its percentage beside it when the source gave one. */
    static void bindBattery(final View row, final FindMyList.Row data) {
        final View group = row.findViewById(R.id.findmy_row_battery_group);
        final TextView percent = row.findViewById(R.id.findmy_row_battery_percent);
        NearbyBatteryIcon.show(row.findViewById(R.id.findmy_row_battery), data.getBattery());
        group.setVisibility(data.getBattery() == null ? GONE : VISIBLE);
        if (data.getBattery() != null && data.getBatteryPercent() != null) {
            percent.setText(row.getContext().getString(R.string.battery_percent, data.getBatteryPercent()));
            percent.setVisibility(VISIBLE);
        } else {
            percent.setVisibility(GONE);
        }
    }

    /** Fills an inflated {@code findmy_sheet} with the Me panel. Public for the layout test. */
    public static void bindMe(final View sheet, @Nullable final String myAddress,
                              final MeActions actions, final Runnable close) {
        ((TextView) sheet.findViewById(R.id.findmy_sheet_title)).setText(R.string.findmy_tab_me);
        final LinearLayout list = sheet.findViewById(R.id.findmy_sheet_rows);
        list.removeAllViews();
        final View me = LayoutInflater.from(sheet.getContext())
                .inflate(R.layout.findmy_me_panel, list, false);
        if (myAddress != null) {
            ((TextView) me.findViewById(R.id.findmy_me_address)).setText(myAddress);
        }
        me.findViewById(R.id.findmy_me_manage).setOnClickListener(v -> {
            close.run();
            actions.manageItems();
        });
        me.findViewById(R.id.findmy_me_notifications).setOnClickListener(v -> {
            close.run();
            actions.notificationSettings();
        });
        me.findViewById(R.id.findmy_me_settings).setOnClickListener(v -> {
            close.run();
            actions.settings();
        });
        list.addView(me, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        sheet.findViewById(R.id.findmy_sheet_empty).setVisibility(GONE);
    }

    /** "Rue du Galz · 5 minutes ago", "With you", or "No location found". */
    static CharSequence detailFor(final Context context, final FindMyList.Row row, final long now) {
        if (row.isWithYou()) {
            return context.getString(R.string.findmy_with_you);
        }
        if (!row.isHasLocation()) {
            return context.getString(R.string.findmy_no_location);
        }
        final CharSequence when = row.getLastSeenMs() == null ? null
                : DateUtils.getRelativeTimeSpanString(
                        row.getLastSeenMs(), now, DateUtils.MINUTE_IN_MILLIS);
        if (row.getAddress() == null || row.getAddress().isEmpty()) {
            return when == null ? "" : when;
        }
        return when == null ? row.getAddress() : row.getAddress() + " · " + when;
    }

    static String distanceText(final Context context, final double metres) {
        final FindMyList.DistanceText text = FindMyList.DistanceText.of(metres);
        if (!text.isKilometres()) {
            return context.getString(R.string.findmy_distance_m, text.getMetres());
        }
        final NumberFormat format = NumberFormat.getNumberInstance();
        format.setMaximumFractionDigits(text.getKmDecimals());
        format.setMinimumFractionDigits(text.getKmDecimals());
        return context.getString(R.string.findmy_distance_km, format.format(text.getKm()));
    }

    /** Draws the icon for a row with no emoji - the map passes {@code BeaconIcon.applyTo}. */
    public interface IconSource {
        void applyTo(ImageView view, String beaconId);
    }
}
