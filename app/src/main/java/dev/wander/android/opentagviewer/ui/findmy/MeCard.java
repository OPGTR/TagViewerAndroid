package dev.wander.android.opentagviewer.ui.findmy;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;

import dev.wander.android.opentagviewer.R;

/** The Me tab's card. Built like a tag's, so that it moves like one; see the layout. */
public final class MeCard {

    /** The card's buttons. */
    public interface Actions {
        void manageItems();
        void notificationSettings();
        void settings();
    }

    private MeCard() {
    }

    public static View create(final Context context, final Actions actions) {
        final View card = LayoutInflater.from(context).inflate(R.layout.findmy_me_card, null);
        card.findViewById(R.id.findmy_me_manage).setOnClickListener(v -> actions.manageItems());
        card.findViewById(R.id.findmy_me_notifications)
                .setOnClickListener(v -> actions.notificationSettings());
        card.findViewById(R.id.findmy_me_settings).setOnClickListener(v -> actions.settings());
        return card;
    }

    public static void showAddress(final View card, @NonNull final String address) {
        ((TextView) card.findViewById(R.id.findmy_me_address)).setText(address);
    }
}
