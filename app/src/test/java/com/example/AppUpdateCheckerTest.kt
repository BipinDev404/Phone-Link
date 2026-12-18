package com.example

import com.example.system.AppUpdateChecker
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateCheckerTest {

    @Test
    fun isNewerVersion_comparesNumericSegments() {
        assertTrue(AppUpdateChecker.isNewerVersion("v1.0.2", "1.0.1"))
        assertTrue(AppUpdateChecker.isNewerVersion("v1.0.10", "1.0.2"))
        assertTrue(AppUpdateChecker.isNewerVersion("1.1.0", "1.0.9"))
        assertTrue(AppUpdateChecker.isNewerVersion("v2.0.0", "1.99.99"))

        assertFalse(AppUpdateChecker.isNewerVersion("v1.0.1", "1.0.1"))
        assertFalse(AppUpdateChecker.isNewerVersion("v1.0.1", "1.0.2"))
        assertFalse(AppUpdateChecker.isNewerVersion("v1.0", "1.0.0"))
        assertFalse(AppUpdateChecker.isNewerVersion("invalid-tag", "1.0.1"))
    }

    @Test
    fun isRepoConfigured_rejectsPlaceholders() {
        assertFalse(AppUpdateChecker.isRepoConfigured("YOUR_GITHUB_USERNAME/YOUR_REPO_NAME"))
        assertFalse(AppUpdateChecker.isRepoConfigured("invalid"))
        assertTrue(AppUpdateChecker.isRepoConfigured("octocat/phonelink-android"))
    }
}
