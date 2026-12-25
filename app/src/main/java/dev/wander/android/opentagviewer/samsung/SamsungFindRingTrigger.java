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
 * Rings a SmartTag through SmartThings Find, as the SmartThings app does. Not over Bluetooth:
 * Samsung relays it, through a Galaxy phone near the tag, so it works from anywhere - and only when
 * such a phone is there. Phones, watches and earbuds ring only through SmartThings Find's website,
 * which this sign-in cannot open.
 */
public final class SamsungFindRingTrigger implements AccessorySoundTrigger {

    private static SmartThingsFind api(final Context context) {
        return SamsungFindSource.client(new ExtraSourcesSettings(context));
    }

    @Override
    public Observable<BleSoundTriggerUpdate> playSound(final Context context, final String accessoryJson) {
        return Observable.<BleSoundTriggerUpdate>create(emitter -> {
            emitter.onNext(BleSoundTriggerUpdate.progress(BleSoundTriggerPhase.TRIGGERING));
            try {
                if (!ExternalAccessory.isSamsungTag(accessoryJson)) {
                    throw new IllegalStateException("Only a SmartTag can be rung from here");
                }
                api(context).ring(ExternalAccessory.samsungDeviceId(accessoryJson), true);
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
        return Completable.fromAction(() -> api(context).ring(ExternalAccessory.samsungDeviceId(accessoryJson), false))
                .subscribeOn(Schedulers.io());
    }
}
