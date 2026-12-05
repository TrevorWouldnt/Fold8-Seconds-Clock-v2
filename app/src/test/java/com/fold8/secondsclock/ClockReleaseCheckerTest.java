package com.fold8.secondsclock;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class ClockReleaseCheckerTest {
    @Test public void modernFlavorAndBuildSuffixesDoNotTriggerFalseUpdates() {
        assertEquals(0, ClockReleaseChecker.compareVersions("1.3.2", "1.3.2-api102"));
        assertEquals(0, ClockReleaseChecker.compareVersions("v1.3.2", "1.3.2+build.9"));
        assertEquals(0, ClockReleaseChecker.compareVersions("1.9", "1.9.0"));
        assertTrue(ClockReleaseChecker.compareVersions("1.10", "1.9") > 0);
    }

    @Test public void latestReleaseParsesVersionCodeAndRejectsNonVersionTags() {
        assertEquals("1.3.2", ClockReleaseChecker.versionFromTag("355-1.3.2-api102"));
        assertEquals("1.9", ClockReleaseChecker.versionFromTag("v1.9"));
        assertNull(ClockReleaseChecker.versionFromTag("continuous"));
        assertNull(ClockReleaseChecker.versionFromTag("a-b-1.9"));
    }
}
