package dev.wander.android.opentagviewer.update;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Optional;

public class TestBuildsTest {
    private static final String REPO = "OPGTR/TagViewerAndroid";

    private static String release(final String tag, final String title, final String url) {
        return "{\"tag_name\":\"" + tag + "\",\"name\":\"" + title + "\",\"prerelease\":true,"
                + "\"assets\":[{\"name\":\"OpenTagViewer-test.apk\",\"size\":65874811,"
                + "\"browser_download_url\":\"" + url + "\"}]}";
    }

    @Test
    public void aPublishedTestBuildIsRead() throws Exception {
        final Optional<TestBuilds.Release> found = TestBuilds.parse(release("test-build", "Test build 42",
                "https://github.com/" + REPO + "/releases/download/test-build/OpenTagViewer-test.apk"), REPO);
        assertTrue(found.isPresent());
        assertEquals(42, found.get().getNumber());
        assertEquals(65874811L, found.get().getApkSize());
    }

    /** The installer only ever downloads this repository's own test-build asset. */
    @Test
    public void aDownloadFromAnywhereElseIsRefused() throws Exception {
        assertFalse(TestBuilds.parse(release("test-build", "Test build 42",
                "https://example.com/OpenTagViewer-test.apk"), REPO).isPresent());
        assertFalse(TestBuilds.parse(release("test-build", "Test build 42",
                "https://github.com/someone/else/releases/download/test-build/OpenTagViewer-test.apk"), REPO).isPresent());
        assertFalse(TestBuilds.parse(release("test-build", "Test build 42",
                "https://github.com/" + REPO + "/releases/download/test-build/notes.txt"), REPO).isPresent());
    }

    @Test
    public void anotherReleaseOrAnUnnumberedTitleIsNotATestBuild() throws Exception {
        final String url = "https://github.com/" + REPO + "/releases/download/test-build/OpenTagViewer-test.apk";
        assertFalse(TestBuilds.parse(release("android-app-v1.2.0", "Test build 42", url), REPO).isPresent());
        assertFalse(TestBuilds.parse(release("test-build", "Test build", url), REPO).isPresent());
        assertFalse(TestBuilds.parse(release("test-build", "Test build 42 (old)", url), REPO).isPresent());
    }
}
