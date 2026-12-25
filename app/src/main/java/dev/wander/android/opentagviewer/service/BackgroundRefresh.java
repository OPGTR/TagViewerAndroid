package dev.wander.android.opentagviewer.service;

import android.util.Log;

import java.io.IOException;
import java.util.List;

import dev.wander.android.opentagviewer.python.AccessoryRequest;
import dev.wander.android.opentagviewer.python.FetchResult;
import dev.wander.android.opentagviewer.source.ExternalAccessory;

/**
 * One update with the app closed: ask each source where the tags are, store it, and send Home
 * Assistant what it does not have.
 *
 * <p>Storing a report publishes it (AGENTS.md rule 25), so Home Assistant and "Notify when found"
 * hear about each one as they would from the map. This class only decides what is asked.
 *
 * <p><b>Nobody is watching, so it never does what needs somebody.</b> A session Apple refuses is
 * reported on the Home Assistant screen and otherwise left alone: signing somebody out from a job
 * they did not start is its own bug (rule 15).
 *
 * <p>Plain Java behind {@link World}, so the decisions are tested on the JVM (rule 13).
 */
final class BackgroundRefresh {
    private static final String TAG = BackgroundRefresh.class.getSimpleName();

    /** The map fetches every minute while it is open; a fetch this recent makes ours redundant. */
    static final long THE_MAP_IS_DOING_IT_MS = 5 * 60_000L;

    /**
     * How old a tag's key alignment may be for a search from here. A month is about ten requests
     * to Apple; with none at all it is every key since pairing, minutes of requests which Android
     * may cut short - and a search cut short keeps nothing, so it would start over every quarter of
     * an hour, which is what gets an account flagged (rule 6). Those are left to the map.
     */
    static final long OLDEST_ALIGNMENT_MS = 30 * 86_400_000L;

    /** What the refresh touches. Blocking, every one. */
    interface World {
        long now();

        /** When the map last fetched in this process, or 0. */
        long lastFetchAt();

        /** The visible tags that are due, with the backoff already applied. */
        List<AccessoryRequest> due() throws Exception;

        /** When the tag's keys were last aligned, or null. */
        Long keysAlignedAt(String beaconId) throws Exception;

        /** Whether an Apple account is signed in, restoring it if this process has not. */
        boolean appleIsReady() throws Exception;

        FetchResult fetch(AccessoryRequest request) throws Exception;

        void store(FetchResult result) throws Exception;

        /** Sends what Home Assistant does not have yet. */
        void send() throws IOException;

        void finished(boolean appleFailed);
    }

    private final World world;

    BackgroundRefresh(final World world) {
        this.world = world;
    }

    void run() throws Exception {
        boolean appleFailed = false;
        if (this.world.now() - this.world.lastFetchAt() < THE_MAP_IS_DOING_IT_MS) {
            Log.d(TAG, "The map fetched just now, so only sending what is left to send");
        } else {
            appleFailed = this.fetchEverything();
        }
        this.world.finished(appleFailed);
        this.world.send();
    }

    /** Returns whether Apple could not be asked. */
    private boolean fetchEverything() throws Exception {
        // Asked for once, on the first tag that needs it: somebody with only Samsung tags has no
        // use for an Apple session being restored four times an hour.
        Boolean appleReady = null;
        boolean appleFailed = false;

        for (final AccessoryRequest request : this.world.due()) {
            stopIfInterrupted();
            final boolean needsApple = !ExternalAccessory.hasNoAppleKeys(request.getAccessoryJson());
            if (needsApple) {
                if (!this.isAShortSearch(request)) {
                    Log.d(TAG, "Leaving " + request.getBeaconId() + "'s long search to the map");
                    continue;
                }
                if (appleReady == null) {
                    try {
                        appleReady = this.world.appleIsReady();
                    } catch (final Exception e) {
                        stopIfThatWasAnInterruption(e);
                        Log.w(TAG, "Could not restore the Apple account in the background", e);
                        appleReady = false;
                        appleFailed = true;
                    }
                }
                if (!appleReady) {
                    // Skipped rather than fetched without an account: an empty answer would be
                    // recorded as a search that found nothing.
                    continue;
                }
            }
            try {
                this.world.store(this.world.fetch(request));
            } catch (final Exception e) {
                stopIfThatWasAnInterruption(e);
                Log.w(TAG, "Could not update " + request.getBeaconId() + " in the background", e);
                appleFailed |= needsApple;
            }
        }
        return appleFailed;
    }

    private boolean isAShortSearch(final AccessoryRequest request) throws Exception {
        if (ExternalAccessory.isOpenHaystack(request.getAccessoryJson())) {
            // Its keys are the ones it was given, so there is nothing to search through.
            return true;
        }
        final Long alignedAt = this.world.keysAlignedAt(request.getBeaconId());
        return alignedAt != null && this.world.now() - alignedAt <= OLDEST_ALIGNMENT_MS;
    }

    /** Android ending the job interrupts this thread; the next tag must not start. */
    private static void stopIfInterrupted() throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedException("The background refresh was stopped");
        }
    }

    /** RxJava's blocking calls wrap an interruption and clear the flag, so the cause is asked too. */
    private static void stopIfThatWasAnInterruption(final Exception e) throws InterruptedException {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof InterruptedException) {
                throw new InterruptedException("The background refresh was stopped");
            }
        }
        stopIfInterrupted();
    }
}
