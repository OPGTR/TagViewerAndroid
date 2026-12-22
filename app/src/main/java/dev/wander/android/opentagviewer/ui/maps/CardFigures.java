package dev.wander.android.opentagviewer.ui.maps;

import android.content.Context;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.RelativeSizeSpan;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.text.NumberFormat;

import dev.wander.android.opentagviewer.R;
import dev.wander.android.opentagviewer.ui.findmy.FindMyList;

/** The words in the card's three tiles. The numbers behind them are {@link TagDistance}'s. */
public final class CardFigures {
    private CardFigures() {
    }

    /** Closer than a phone's own position is accurate to. */
    private static final double HERE_M = 10;

    public static String distance(final Context context, final double metres) {
        if (metres < HERE_M) {
            return context.getString(R.string.card_metres_under, (int) HERE_M);
        }
        final FindMyList.DistanceText text = FindMyList.DistanceText.of(metres);
        if (!text.isKilometres()) {
            return context.getString(R.string.card_metres, text.getMetres());
        }
        final NumberFormat format = NumberFormat.getNumberInstance();
        format.setMaximumFractionDigits(text.getKmDecimals());
        format.setMinimumFractionDigits(text.getKmDecimals());
        return context.getString(R.string.card_kilometres, format.format(text.getKm()));
    }

    /** Null when it is too far to walk. */
    @Nullable
    public static String onFoot(final Context context, final double metres) {
        final int minutes = TagDistance.walkingMinutes(metres);
        if (minutes < 0) {
            return null;
        }
        return minutes < 60 ? context.getString(R.string.card_minutes, minutes)
                : context.getString(R.string.card_hours_minutes, minutes / 60, minutes % 60);
    }

    /** Null when the report says nothing about it. */
    @Nullable
    public static String accuracy(final Context context, final long reported) {
        final int metres = TagDistance.accuracyMetres(reported);
        if (metres < 0) {
            return null;
        }
        return metres < 1000 ? context.getString(R.string.card_accuracy_metres, metres)
                : "± " + distance(context, metres);
    }

    /** Puts a figure in its tile, its unit smaller, or a dash when there is none. */
    public static void show(final View card, final int tile, @Nullable final String figure) {
        final TextView view = card.findViewById(tile);
        if (figure == null) {
            view.setText("–");
            return;
        }
        int lastDigit = figure.length() - 1;
        while (lastDigit >= 0 && !Character.isDigit(figure.charAt(lastDigit))) {
            lastDigit--;
        }
        final SpannableString text = new SpannableString(figure);
        if (lastDigit >= 0 && lastDigit < figure.length() - 1) {
            text.setSpan(new RelativeSizeSpan(0.68f), lastDigit + 1, figure.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        view.setText(text);
    }
}
