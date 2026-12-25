package dev.wander.android.opentagviewer.update;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.Nullable;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dev.wander.android.opentagviewer.BuildConfig;
import lombok.Value;

/**
 * Test builds: the debug APK that {@code build-debug.yml} builds for every push, published by the
 * same run as a pre-release under the tag {@value #TAG}, so a tester can install the next one
 * from inside the app rather than through GitHub's Actions page.
 *
 * <p><b>Only in an APK that CI built for this purpose.</b> The build stamps the repository it
 * publishes to and its run number into {@code BuildConfig}; any other build - a release, a local
 * build, a fork without the shared debug key - has no repository and the whole feature is absent.
 * A release APK also has no install permission and no file provider to hand an APK over: both are
 * declared in the debug manifest only.
 *
 * <p><b>Numbered by the workflow's run number</b>, which only grows, rather than by version name,
 * which every test build shares. The release's title carries it ("Test build 42").
 *
 * <p><b>It asks GitHub without the opt-in that release update checks have</b>, because it exists
 * only in builds the tester asked for this in; still at most every {@link #CHECK_EVERY_MS}.
 */
public final class TestBuilds {

    public static final String TAG = "test-build";
    static final long CHECK_EVERY_MS = 30 * 60_000L;
    private static final Pattern TITLE = Pattern.compile("^Test build (\\d+)$");
    private static final int TIMEOUT_MS = 15_000;

    /** A published test build. */
    @Value
    public static class Release {
        int number;
        String apkUrl;
        long apkSize;
    }

    private final String repository;
    private final String apiBase;

    public TestBuilds(final String repository) {
        this(repository, "https://api.github.com");
    }

    /** For {@code TestBuildsTest}, which serves the answer from a local socket. */
    TestBuilds(final String repository, final String apiBase) {
        this.repository = repository;
        this.apiBase = apiBase;
    }

    /** Whether this APK is a test build that can update itself. */
    public static boolean inThisBuild() {
        return BuildConfig.TEST_BUILD_REPO != null;
    }

    public static int installedNumber() {
        return BuildConfig.TEST_BUILD_NUMBER;
    }

    /** The published test build, or empty if there is none. */
    public Optional<Release> latest() throws IOException {
        final HttpURLConnection c = (HttpURLConnection) new URL(this.apiBase + "/repos/"
                + this.repository + "/releases/tags/" + TAG).openConnection();
        try {
            c.setConnectTimeout(TIMEOUT_MS);
            c.setReadTimeout(TIMEOUT_MS);
            c.setRequestProperty("Accept", "application/vnd.github+json");
            c.setRequestProperty("User-Agent", "OpenTagViewer-test-build-check");
            final int status = c.getResponseCode();
            if (status == 404) {
                return Optional.empty();
            }
            if (status >= 400) {
                throw new IOException("GitHub answered HTTP " + status);
            }
            try (InputStream in = c.getInputStream()) {
                return parse(readAll(in), this.repository);
            }
        } finally {
            c.disconnect();
        }
    }

    /**
     * The test build in a release answer. The download address must be this repository's own
     * release download, so an answer cannot point the installer anywhere else.
     */
    static Optional<Release> parse(final String json, final String repository) throws IOException {
        final JsonNode release = new ObjectMapper().readTree(json);
        if (release == null || !TAG.equals(release.path("tag_name").asText(""))) {
            return Optional.empty();
        }
        final Matcher title = TITLE.matcher(release.path("name").asText(""));
        if (!title.matches()) {
            return Optional.empty();
        }
        final String allowed = "https://github.com/" + repository + "/releases/download/" + TAG + "/";
        for (final JsonNode asset : release.path("assets")) {
            final String url = asset.path("browser_download_url").asText("");
            if (url.startsWith(allowed) && url.endsWith(".apk")) {
                return Optional.of(new Release(Integer.parseInt(title.group(1)), url,
                        asset.path("size").asLong(0)));
            }
        }
        return Optional.empty();
    }

    // ---- what the last check found, kept between launches ----

    /** The last check's answer and when it was made. */
    public static final class Memory {
        private static final String FILE = "test_builds";
        private static final String CHECKED_AT = "checked_at";
        private static final String NUMBER = "number";
        private static final String URL_KEY = "url";
        private static final String SIZE = "size";
        private static final String OFFERED = "offered";

        private final SharedPreferences prefs;

        public Memory(final Context context) {
            this.prefs = context.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
        }

        public boolean checkIsDue(final long now) {
            final long last = this.prefs.getLong(CHECKED_AT, 0);
            return last <= 0 || last > now || now - last >= CHECK_EVERY_MS;
        }

        public void record(final long now, @Nullable final Release found) {
            final SharedPreferences.Editor edit = this.prefs.edit().putLong(CHECKED_AT, now);
            if (found == null) {
                edit.remove(NUMBER).remove(URL_KEY).remove(SIZE);
            } else {
                edit.putInt(NUMBER, found.getNumber()).putString(URL_KEY, found.getApkUrl())
                        .putLong(SIZE, found.getApkSize());
            }
            edit.apply();
        }

        /** The newest build the last check found, if it is newer than this one. */
        @Nullable
        public Release newer() {
            final int number = this.prefs.getInt(NUMBER, 0);
            final String url = this.prefs.getString(URL_KEY, null);
            if (url == null || number <= installedNumber()) {
                return null;
            }
            return new Release(number, url, this.prefs.getLong(SIZE, 0));
        }

        /** Whether the map already offered this build: it offers each one once. */
        public boolean offered(final int number) {
            return this.prefs.getInt(OFFERED, 0) >= number;
        }

        public void markOffered(final int number) {
            this.prefs.edit().putInt(OFFERED, number).apply();
        }
    }

    private static String readAll(final InputStream in) throws IOException {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
        return out.toString(StandardCharsets.UTF_8.name());
    }
}
