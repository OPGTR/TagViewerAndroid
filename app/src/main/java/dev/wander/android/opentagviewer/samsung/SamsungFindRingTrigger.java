package dev.wander.android.opentagviewer.samsung;

import android.content.Context;

import dev.wander.android.opentagviewer.ble.AccessorySoundTrigger;
import dev.wander.android.opentagviewer.ble.BleSoundTriggerPhase;
import dev.wander.android.opentagviewer.ble.BleSoundTriggerResult;
import dev.wander.android.opentagviewer.ble.BleSoundTriggerStatus;
import dev.wander.android.opentagviewer.ble.BleSoundTriggerUpdate;
import dev.wander.android.opentagviewer.source.ExternalAccessory;
import dev.wander.android.opentagviewer.source.ExtraSourcesSettings;
import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.schedulers.Schedulers;

/**
 * Rings a Samsung device through SmartThings Find, as the website's "Ring" button does. Not over
 * Bluetooth: Samsung relays it to the device, through a Galaxy phone near it for a SmartTag, so
 * it works from anywhere - and only when such a phone is there.
 */
public final class SamsungFindRingTrigger implements AccessorySoundTrigger {

    private static SamsungFindApi api(final Context context) {
        final ExtraSourcesSettings settings = new ExtraSourcesSettings(context);
        final String session = settings.get(ExtraSourcesSettings.SAMSUNG_SESSION);
        if (session.isEmpty()) {
            throw new IllegalStateException("Not signed in to SmartThings Find");
        }
        return SamsungFindSource.api(session);
    }

    @Override
    public Observable<BleSoundTriggerUpdate> playSound(final Context context, final String accessoryJson) {
        return Observable.<BleSoundTriggerUpdate>create(emitter -> {
            emitter.onNext(BleSoundTriggerUpdate.progress(BleSoundTriggerPhase.TRIGGERING));
            try {
                api(context).ring(ExternalAccessory.samsungDeviceId(accessoryJson),
                        nullToEmpty(ExternalAccessory.samsungUserId(accessoryJson)), true);
                emitter.onNext(BleSoundTriggerUpdate.done(new BleSoundTriggerResult(
                        BleSoundTriggerStatus.SUCCESS, "SmartThings Find", null, null)));
            } catch (final Exception e) {
                emitter.onNext(BleSoundTriggerUpdate.done(new BleSoundTriggerResult(
                        BleSoundTriggerStatus.FAILED, null, e.getMessage(), null)));
            }
            emitter.onComplete();
        }).subscribeOn(Schedulers.io());
    }

    @Override
    public Observable<BleSoundTriggerUpdate> playSoundContinuously(final Context context, final String accessoryJson) {
        // SmartThings Find rings until stopped or for its own minute; one request is all of it.
        return this.playSound(context, accessoryJson);
    }

    @Override
    public Completable stopSound(final Context context, final String accessoryJson) {
        return Completable.fromAction(() -> api(context).ring(ExternalAccessory.samsungDeviceId(accessoryJson),
                nullToEmpty(ExternalAccessory.samsungUserId(accessoryJson)), false))
                .subscribeOn(Schedulers.io());
    }

    private static String nullToEmpty(final String s) {
        return s == null ? "" : s;
    }
}
