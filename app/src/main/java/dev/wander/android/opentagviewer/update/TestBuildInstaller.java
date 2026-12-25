package dev.wander.android.opentagviewer.update;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.FileProvider;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;

import dev.wander.android.opentagviewer.BuildConfig;
import dev.wander.android.opentagviewer.R;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;

/**
 * Downloads a test build and hands it to Android's package installer, which shows its own
 * "update this app?" screen. The APK is signed by the same shared debug key as this one, so it
 * installs over it and keeps everything stored; Android refuses one that is not.
 *
 * <p>The first time, Android asks the tester to allow this app to install apps. The download is
 * kept, so pressing Install again after allowing it does not download it twice.
 */
public final class TestBuildInstaller {
    private static final String TAG = TestBuildInstaller.class.getSimpleName();
    private static final String FOLDER = "test-builds";
    private static final int TIMEOUT_MS = 30_000;

    private TestBuildInstaller() {
    }

    public static void downloadAndInstall(final Activity activity, final TestBuilds.Release release) {
        final File folder = new File(activity.getCacheDir(), FOLDER);
        final File apk = new File(folder, "OpenTagViewer-test-" + release.getNumber() + ".apk");
        if (isComplete(apk, release)) {
            install(activity, apk);
            return;
        }

        final View view = LayoutInflater.from(activity).inflate(R.layout.test_build_download, null);
        final LinearProgressIndicator bar = view.findViewById(R.id.test_build_progress);
        final TextView label = view.findViewById(R.id.test_build_progress_label);
        label.setText(activity.getString(R.string.test_build_downloading, release.getNumber()));
        final Disposable[] download = new Disposable[1];
        final AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setView(view)
                .setCancelable(false)
                .setNegativeButton(R.string.cancel, (d, w) -> {
                    if (download[0] != null) {
                        download[0].dispose();
                    }
                })
                .show();

        download[0] = Observable.<Integer>create(emitter -> {
                    clearOldDownloads(folder);
                    fetch(release, apk, percent -> {
                        if (!emitter.isDisposed()) {
                            emitter.onNext(percent);
                        }
                    }, emitter::isDisposed);
                    emitter.onComplete();
                })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(percent -> {
                    bar.setIndeterminate(percent < 0);
                    if (percent >= 0) {
                        bar.setProgressCompat(percent, true);
                    }
                }, error -> {
                    Log.w(TAG, "Could not download test build " + release.getNumber(), error);
                    dialog.dismiss();
                    Toast.makeText(activity, activity.getString(R.string.test_build_download_failed,
                            error.getMessage() == null ? error.getClass().getSimpleName()
                                    : error.getMessage()), Toast.LENGTH_LONG).show();
                }, () -> {
                    dialog.dismiss();
                    install(activity, apk);
                });
    }

    interface Progress {
        void percent(int percent);
    }

    interface Cancelled {
        boolean asked();
    }

    /** Downloads to a temporary name and renames on success, so a half file is never installed. */
    static void fetch(final TestBuilds.Release release, final File apk, final Progress progress,
                      final Cancelled cancelled) throws IOException {
        final File folder = apk.getParentFile();
        if (folder != null && !folder.isDirectory() && !folder.mkdirs()) {
            throw new IOException("Could not create " + folder);
        }
        final File partial = new File(apk.getPath() + ".part");
        final HttpURLConnection c = (HttpURLConnection) new URL(release.getApkUrl()).openConnection();
        try {
            c.setConnectTimeout(TIMEOUT_MS);
            c.setReadTimeout(TIMEOUT_MS);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", "OpenTagViewer-test-build");
            final int status = c.getResponseCode();
            if (status >= 400) {
                throw new IOException("HTTP " + status);
            }
            final long total = release.getApkSize() > 0 ? release.getApkSize() : c.getContentLengthLong();
            progress.percent(total > 0 ? 0 : -1);
            long done = 0;
            int lastPercent = 0;
            try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(partial)) {
                final byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    if (cancelled.asked()) {
                        throw new IOException("cancelled");
                    }
                    out.write(buffer, 0, read);
                    done += read;
                    if (total > 0) {
                        final int percent = (int) Math.min(100, done * 100 / total);
                        if (percent != lastPercent) {
                            lastPercent = percent;
                            progress.percent(percent);
                        }
                    }
                }
            }
            if (release.getApkSize() > 0 && done != release.getApkSize()) {
                throw new IOException("Incomplete download (" + done + " of " + release.getApkSize() + " bytes)");
            }
            if (!looksLikeAnApk(partial)) {
                throw new IOException("The download is not an APK");
            }
            if (!partial.renameTo(apk)) {
                throw new IOException("Could not keep the download");
            }
        } finally {
            c.disconnect();
            if (partial.exists() && !partial.delete()) {
                Log.w(TAG, "Could not remove " + partial);
            }
        }
    }

    static boolean isComplete(final File apk, final TestBuilds.Release release) {
        return apk.isFile() && (release.getApkSize() <= 0 || apk.length() == release.getApkSize())
                && looksLikeAnApk(apk);
    }

    /** An APK is a zip: it starts with "PK\3\4". */
    static boolean looksLikeAnApk(final File file) {
        try (RandomAccessFile f = new RandomAccessFile(file, "r")) {
            return f.length() > 4 && f.read() == 'P' && f.read() == 'K' && f.read() == 3 && f.read() == 4;
        } catch (final IOException e) {
            return false;
        }
    }

    private static void clearOldDownloads(final File folder) {
        final File[] old = folder.listFiles();
        for (int i = 0; old != null && i < old.length; i++) {
            if (!old[i].delete()) {
                Log.w(TAG, "Could not remove an old download " + old[i]);
            }
        }
    }

    private static void install(final Activity activity, final File apk) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !activity.getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(activity, R.string.test_build_allow_install, Toast.LENGTH_LONG).show();
            try {
                activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName())));
            } catch (final ActivityNotFoundException e) {
                Log.w(TAG, "No settings screen for installing apps", e);
            }
            return;
        }
        final Uri uri = FileProvider.getUriForFile(activity,
                BuildConfig.APPLICATION_ID + ".testbuilds", apk);
        final Intent intent = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            activity.startActivity(intent);
        } catch (final ActivityNotFoundException e) {
            Toast.makeText(activity, activity.getString(R.string.test_build_download_failed,
                    e.getMessage()), Toast.LENGTH_LONG).show();
        }
    }
}
