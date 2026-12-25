package dev.wander.android.opentagviewer.service;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.util.Log;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import dev.wander.android.opentagviewer.battery.BatteryReading;
import dev.wander.android.opentagviewer.battery.KnownBattery;
import dev.wander.android.opentagviewer.data.model.BeaconInformation;
import dev.wander.android.opentagviewer.data.model.BeaconLocationReport;
import dev.wander.android.opentagviewer.db.datastore.UserAuthDataStore;
import dev.wander.android.opentagviewer.db.datastore.UserSettingsDataStore;
import dev.wander.android.opentagviewer.db.repo.BeaconRepository;
import dev.wander.android.opentagviewer.db.repo.UserAuthRepository;
import dev.wander.android.opentagviewer.db.repo.UserSettingsRepository;
import dev.wander.android.opentagviewer.db.repo.model.AppleUserData;
import dev.wander.android.opentagviewer.db.repo.model.UserSettings;
import dev.wander.android.opentagviewer.db.room.OpenTagViewerDatabase;
import dev.wander.android.opentagviewer.homeassistant.HomeAssistantPublisher;
import dev.wander.android.opentagviewer.homeassistant.HomeAssistantSettings;
import dev.wander.android.opentagviewer.python.AccessoryRequest;
import dev.wander.android.opentagviewer.python.AppDependencies;
import dev.wander.android.opentagviewer.python.FetchResult;
import dev.wander.android.opentagviewer.python.PythonAppleService;
import dev.wander.android.opentagviewer.python.PythonAuthService;
import dev.wander.android.opentagviewer.source.ReportSources;
import dev.wander.android.opentagviewer.util.TagVisibility;
import dev.wander.android.opentagviewer.util.android.AppCryptographyUtil;
import dev.wander.android.opentagviewer.util.parse.BeaconDataParser;
import dev.wander.android.opentagviewer.util.rx.RefreshPolicy;
import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;

/**
 * Updates the tags with the app closed, for as long as Home Assistant is linked. What it does is in
 * {@link BackgroundRefresh}; this is when.
 *
 * <p><b>A job and not a service.</b> Fetching takes seconds every quarter of an hour, so there is
 * nothing to stay awake for between two of them, and a job needs no permanent notification, waits
 * for a network by itself and comes back after a restart. Fifteen minutes is the shortest period
 * Android allows a job. JobScheduler rather than WorkManager, which would be a dependency for what
 * the platform already does on every version this app runs on.
 *
 * <p><b>Android still decides when.</b> With the phone asleep a job waits for the next maintenance
 * window, and for an app nobody opens it can be held back for hours, unless the person exempted the
 * app from battery optimisation - which the Home Assistant screen offers.
 */
public class BackgroundRefreshJob extends JobService {
    private static final String TAG = BackgroundRefreshJob.class.getSimpleName();

    static final int JOB_ID = 4712;
    static final long EVERY_MS = 15 * 60_000L;

    /**
     * How far back to ask. The same day the map asks for when it opens: a report can reach Apple
     * hours after the phone that made it heard the tag, so asking only since last time would miss
     * the late ones, and a day of keys is one request either way.
     */
    private static final int HOURS_BACK = 24;

    @Nullable
    private Disposable running;

    /**
     * Schedules the job if Home Assistant is linked and on, and cancels it otherwise. Leaves one
     * that is already scheduled alone, since scheduling again would restart its period every time
     * the app is opened. Reads the keystore, so not on the main thread at start-up.
     */
    public static void sync(final Context context) {
        final Context app = context.getApplicationContext();
        final JobScheduler scheduler = app.getSystemService(JobScheduler.class);
        final JobInfo pending = scheduler.getPendingJob(JOB_ID);
        if (!new HomeAssistantSettings(app).isEnabled()) {
            if (pending != null) {
                scheduler.cancel(JOB_ID);
            }
            return;
        }
        if (pending != null && pending.getIntervalMillis() == EVERY_MS) {
            return;
        }
        final int result = scheduler.schedule(
                new JobInfo.Builder(JOB_ID, new ComponentName(app, BackgroundRefreshJob.class))
                        .setPeriodic(EVERY_MS)
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                        .setPersisted(true)
                        .build());
        Log.i(TAG, "Scheduled the background refresh: " + (result == JobScheduler.RESULT_SUCCESS));
    }

    /** Whether Android has it down to run. */
    public static boolean isScheduled(final Context context) {
        return context.getApplicationContext().getSystemService(JobScheduler.class)
                .getPendingJob(JOB_ID) != null;
    }

    @Override
    public boolean onStartJob(final JobParameters params) {
        this.running = Completable.fromAction(this::refresh)
                .subscribeOn(Schedulers.io())
                .doFinally(() -> this.jobFinished(params, false))
                .subscribe(
                        () -> Log.i(TAG, "Updated in the background"),
                        // Not retried sooner: the next period is soon enough, and sends whatever
                        // this one could not.
                        error -> Log.w(TAG, "The background refresh did not finish", error));
        return true;
    }

    @Override
    public boolean onStopJob(final JobParameters params) {
        if (this.running != null) {
            this.running.dispose();
        }
        return false;
    }

    private void refresh() throws Exception {
        if (!new HomeAssistantSettings(this).isEnabled()) {
            // Unlinked somewhere that did not say so, such as erasing everything.
            sync(this);
            return;
        }
        new BackgroundRefresh(new TheRealOne(this.getApplicationContext())).run();
    }

    private static final class TheRealOne implements BackgroundRefresh.World {
        private final Context context;
        private final BeaconRepository beacons;
        private final UserSettings settings;
        private final ReportSources sources;
        private final KnownBattery battery;
        @Nullable
        private PythonAppleService apple;

        private TheRealOne(final Context context) {
            this.context = context;
            this.beacons = new BeaconRepository(OpenTagViewerDatabase.getInstance(context));
            this.settings = new UserSettingsRepository(UserSettingsDataStore.getInstance(context))
                    .getUserSettings();
            this.sources = ReportSources.create(context);
            this.battery = new KnownBattery(context);
        }

        @Override
        public long now() {
            return System.currentTimeMillis();
        }

        @Override
        public long lastFetchAt() {
            return RefreshPolicy.sharedLastFetchAt();
        }

        @Override
        public List<AccessoryRequest> due() {
            final List<BeaconInformation> visible = TagVisibility.visible(
                    BeaconDataParser.parse(this.beacons.getAllBeacons().blockingFirst()),
                    this.settings.shouldShowAppleDevices());
            final Map<String, String> plists = new HashMap<>();
            visible.forEach(b -> plists.put(b.getBeaconId(), b.getOwnedBeaconPlistRaw()));
            return this.beacons.toScheduledAccessoryRequests(plists).blockingFirst();
        }

        @Override
        public Long keysAlignedAt(final String beaconId) {
            return this.beacons.keysAlignedAt(beaconId).blockingFirst().orElse(null);
        }

        /** The account the map restored if this process has one, or the stored one restored. */
        @Override
        public boolean appleIsReady() {
            this.apple = PythonAppleService.getInstance();
            if (this.apple == null) {
                final Optional<AppleUserData> stored = new UserAuthRepository(
                        UserAuthDataStore.getInstance(this.context), new AppCryptographyUtil())
                        .getUserAuth().blockingFirst();
                if (stored.isEmpty()) {
                    return false;
                }
                this.apple = PythonAppleService.setupUnlessThereIsOne(PythonAuthService.restoreAccount(
                        stored.get(),
                        AppDependencies.anisette(this.context, this.settings, true)).blockingFirst());
            }
            return true;
        }

        @Override
        public FetchResult fetch(final AccessoryRequest request) {
            final long now = this.now();
            final FetchResult result = this.sources.fetch(request, now - HOURS_BACK * 3_600_000L,
                    now, false, ReportSources.appleFetchOrNull(this.apple, request, HOURS_BACK))
                    .blockingFirst();
            // Before the reports are stored, which is what tells Home Assistant to send them.
            for (final Map.Entry<String, List<BeaconLocationReport>> e : result.getReports().entrySet()) {
                this.battery.put(e.getKey(), BatteryReading.fromNetworkReports(e.getValue()));
            }
            return result;
        }

        @Override
        public void store(final FetchResult result) {
            this.beacons.storeFetchResult(result).blockingFirst();
        }

        @Override
        public void send() throws IOException {
            new HomeAssistantPublisher(this.context).publishPending();
        }

        @Override
        public void finished(final boolean appleFailed) {
            new HomeAssistantSettings(this.context).recordBackground(this.now(), appleFailed);
        }
    }
}
