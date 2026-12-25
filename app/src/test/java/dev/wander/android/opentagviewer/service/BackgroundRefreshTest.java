package dev.wander.android.opentagviewer.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import org.junit.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import dev.wander.android.opentagviewer.python.AccessoryRequest;
import dev.wander.android.opentagviewer.python.FetchResult;
import dev.wander.android.opentagviewer.source.ExternalAccessory;

/** What the background refresh asks for, and what it leaves alone. */
public class BackgroundRefreshTest {
    private static final long NOW = 1_800_000_000_000L;
    private static final long DAY = 86_400_000L;

    /** Writes down everything asked of it, in order. */
    private static final class FakeWorld implements BackgroundRefresh.World {
        final List<String> log = new ArrayList<>();
        final List<AccessoryRequest> due = new ArrayList<>();
        final Map<String, Long> aligned = new HashMap<>();
        final Map<String, Exception> failures = new HashMap<>();
        long lastFetchAt = 0;
        boolean signedIn = true;
        Exception restoreFailure;

        FakeWorld airTag(final String id, final Long alignedAt) {
            this.due.add(new AccessoryRequest(id, "{\"type\":\"accessory\"}"));
            this.aligned.put(id, alignedAt);
            return this;
        }

        FakeWorld samsung(final String id) {
            this.due.add(new AccessoryRequest(id, ExternalAccessory.newSamsung("d", "u", id, "TAG")));
            return this;
        }

        @Override
        public long now() {
            return NOW;
        }

        @Override
        public long lastFetchAt() {
            return this.lastFetchAt;
        }

        @Override
        public List<AccessoryRequest> due() {
            return this.due;
        }

        @Override
        public Long keysAlignedAt(final String beaconId) {
            return this.aligned.get(beaconId);
        }

        @Override
        public boolean appleIsReady() throws Exception {
            this.log.add("restore");
            if (this.restoreFailure != null) {
                throw this.restoreFailure;
            }
            return this.signedIn;
        }

        @Override
        public FetchResult fetch(final AccessoryRequest request) throws Exception {
            final Exception failure = this.failures.get(request.getBeaconId());
            if (failure != null) {
                throw failure;
            }
            this.log.add("fetch " + request.getBeaconId());
            return new FetchResult(new HashMap<>(), new HashMap<>(), new HashSet<>(), new HashSet<>());
        }

        @Override
        public void store(final FetchResult result) {
            this.log.add("store");
        }

        @Override
        public void send() {
            this.log.add("send");
        }

        @Override
        public void finished(final boolean appleFailed) {
            this.log.add(appleFailed ? "finished, Apple failed" : "finished");
        }
    }

    private static List<String> run(final FakeWorld world) throws Exception {
        new BackgroundRefresh(world).run();
        return world.log;
    }

    @Test
    public void everyTagIsFetchedAndStoredAndTheAccountRestoredOnce() throws Exception {
        assertEquals(List.of("restore", "fetch bag", "store", "fetch keys", "store", "finished", "send"),
                run(new FakeWorld().airTag("bag", NOW - DAY).airTag("keys", NOW - DAY)));
    }

    /** The map is open and asks every minute; asking again beside it doubles the requests. */
    @Test
    public void whileTheMapIsFetchingItOnlySendsWhatIsLeft() throws Exception {
        final FakeWorld world = new FakeWorld().airTag("bag", NOW - DAY);
        world.lastFetchAt = NOW - 60_000L;
        assertEquals(List.of("finished", "send"), run(world));
    }

    /** A search from the pairing date is minutes long, and Android may stop it part-way. */
    @Test
    public void aLongKeySearchIsLeftToTheMap() throws Exception {
        assertEquals(List.of("restore", "fetch month", "store", "finished", "send"),
                run(new FakeWorld().airTag("never", null).airTag("old", NOW - 31 * DAY)
                        .airTag("month", NOW - 29 * DAY)));
    }

    /** OpenHaystack keys have no alignment and need none. */
    @Test
    public void anOpenHaystackTagNeedsNoAlignment() throws Exception {
        final FakeWorld world = new FakeWorld();
        world.due.add(new AccessoryRequest("diy",
                ExternalAccessory.newOpenHaystack("diy", "DIY", List.of("00"))));
        assertEquals(List.of("restore", "fetch diy", "store", "finished", "send"), run(world));
    }

    @Test
    public void samsungAloneNeverRestoresTheAppleAccount() throws Exception {
        assertEquals(List.of("fetch tag", "store", "finished", "send"),
                run(new FakeWorld().samsung("tag")));
    }

    /**
     * An Apple session that cannot be restored is reported, costs Samsung nothing, and no Apple tag
     * is fetched without it: an empty answer would count as a search that found nothing.
     */
    @Test
    public void aDeadAppleSessionIsReportedAndTheRestStillUpdates() throws Exception {
        final FakeWorld world = new FakeWorld().airTag("bag", NOW - DAY).airTag("keys", NOW - DAY)
                .samsung("tag");
        world.restoreFailure = new IllegalStateException("refused");
        assertEquals(List.of("restore", "fetch tag", "store", "finished, Apple failed", "send"),
                run(world));
    }

    @Test
    public void nobodySignedInToAppleIsNotAFailure() throws Exception {
        final FakeWorld world = new FakeWorld().airTag("bag", NOW - DAY);
        world.signedIn = false;
        assertEquals(List.of("restore", "finished", "send"), run(world));
    }

    @Test
    public void oneTagThatFailsDoesNotStopTheOthers() throws Exception {
        final FakeWorld world = new FakeWorld().airTag("bag", NOW - DAY).airTag("keys", NOW - DAY);
        world.failures.put("bag", new IllegalStateException("no answer"));
        assertEquals(List.of("restore", "fetch keys", "store", "finished, Apple failed", "send"),
                run(world));
    }

    @Test
    public void aSamsungFailureIsNotBlamedOnApple() throws Exception {
        final FakeWorld world = new FakeWorld().samsung("tag");
        world.failures.put("tag", new IllegalStateException("expired"));
        assertEquals(List.of("finished", "send"), run(world));
    }

    /** RxJava wraps the interruption and clears the flag, so the wrapped one has to count. */
    @Test
    public void whenAndroidStopsTheJobTheNextTagIsNotStarted() {
        final FakeWorld world = new FakeWorld().airTag("bag", NOW - DAY).airTag("keys", NOW - DAY);
        world.failures.put("bag", new RuntimeException(new InterruptedException()));
        assertThrows(InterruptedException.class, () -> new BackgroundRefresh(world).run());
        assertEquals(List.of("restore"), world.log);
    }
}
