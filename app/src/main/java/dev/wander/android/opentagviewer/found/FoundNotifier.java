package dev.wander.android.opentagviewer.found;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.text.format.DateUtils;
import android.util.Log;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import dev.wander.android.opentagviewer.MapsActivity;
import dev.wander.android.opentagviewer.R;
import dev.wander.android.opentagviewer.db.repo.BeaconRepository;
import dev.wander.android.opentagviewer.db.room.OpenTagViewerDatabase;
import dev.wander.android.opentagviewer.util.parse.BeaconDataParser;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;
import java.util.List;

/**
 * "Notify when found": posts a notification the first time an item the user is waiting for
 * turns up, then turns itself off - the way Apple's does.
 *
 * <p>Listens to {@link NewReportFeed}, so it hears a fetch from Apple's network and a Bluetooth
 * sighting alike. <b>What that does not cover, said plainly:</b> a report from the network is only
 * heard while the map is open (it refreshes on its own schedule), or with the app closed when it is
 * linked to Home Assistant, whose {@code BackgroundRefreshJob} fetches every quarter of an hour.
 * Otherwise only the background Bluetooth listening, when the phone itself walks past the item.
 * The switch's explainer says so, so nobody waits for a notification the app was never going to be
 * awake to send.
 */
public final class FoundNotifier {
    private static final String TAG = FoundNotifier.class.getSimpleName();

    public static final String CHANNEL_ID = "item_found";

    private static Disposable running;

    private FoundNotifier() {
    }

    /** Starts listening for the life of the process. Idempotent. */
    public static synchronized void start(final Context context) {
        if (running != null && !running.isDisposed()) {
            return;
        }
        final Context app = context.getApplicationContext();
        final NotifyWhenFoundStore store = new NotifyWhenFoundStore(app);

        running = NewReportFeed.reports()
                .observeOn(Schedulers.io())
                .filter(report -> FoundDecision.isFound(store.armedAt(report.beaconId), report.timestampMs))
                .subscribe(report -> {
                    // Disarmed first, so two reports for the same item arriving together (a
                    // fetch and a sighting) give one notification, not two.
                    store.disarm(report.beaconId);
                    notifyFound(app, report);
                }, error -> Log.e(TAG, "The found-item listener stopped", error));
    }

    private static void notifyFound(final Context context, final NewReportFeed.Report report) {
        String name = report.beaconId;
        try {
            final var data = new BeaconRepository(OpenTagViewerDatabase.getInstance(context))
                    .getById(report.beaconId)
                    .blockingFirst();
            final var parsed = BeaconDataParser.parse(List.of(data));
            if (!parsed.isEmpty() && parsed.get(0).getName() != null) {
                final var info = parsed.get(0);
                name = info.isEmojiFilled() ? info.getEmoji() + " " + info.getName() : info.getName();
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "Could not read the name of " + report.beaconId, e);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, name + " was found, but notifications are not allowed");
            return;
        }

        final NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            final NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.found_channel),
                    NotificationManager.IMPORTANCE_HIGH);
            channel.setDescription(context.getString(R.string.found_channel_description));
            manager.createNotificationChannel(channel);
        }

        final Intent open = new Intent(context, MapsActivity.class)
                .putExtra("beaconId", report.beaconId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        final PendingIntent show = PendingIntent.getActivity(
                context, ("found" + report.beaconId).hashCode(), open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        final CharSequence when = DateUtils.getRelativeTimeSpanString(
                report.timestampMs, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS);

        final String text = report.local
                ? context.getString(R.string.found_text_nearby, when)
                : context.getString(R.string.found_text_network, when);

        manager.notify(("found" + report.beaconId).hashCode(),
                new NotificationCompat.Builder(context, CHANNEL_ID)
                        .setContentTitle(context.getString(R.string.found_title, name))
                        .setContentText(text)
                        .setSmallIcon(R.drawable.ic_notification)
                        .setPriority(NotificationCompat.PRIORITY_HIGH)
                        .setCategory(NotificationCompat.CATEGORY_STATUS)
                        .setContentIntent(show)
                        .setAutoCancel(true)
                        .build());
        Log.i(TAG, "Notified that " + report.beaconId + " was found");
    }

}
