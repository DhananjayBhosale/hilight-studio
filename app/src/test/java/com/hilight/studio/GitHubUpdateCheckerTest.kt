package com.hilight.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubUpdateCheckerTest {

    @Test
    fun `experimental prerelease is offered when its version is newer`() {
        val result = GitHubUpdateChecker.resolve(
            currentVersionName = "1.0.6",
            response = releases(
                release("v1.0.7-experimental", prerelease = true),
                release("v1.0.6-experimental", prerelease = true),
            ),
        )

        assertTrue(result is UpdateCheckResult.Available)
        val available = result as UpdateCheckResult.Available
        assertEquals("1.0.7", available.release.versionName)
        assertEquals("v1.0.7-experimental", available.release.tagName)
        assertEquals(
            "https://github.com/DhananjayBhosale/hilight-studio/releases/tag/v1.0.7-experimental",
            available.release.pageUrl,
        )
    }

    @Test
    fun `same or older published version reports current`() {
        val result = GitHubUpdateChecker.resolve(
            currentVersionName = "1.0.6",
            response = releases(
                release("v1.0.5-experimental", prerelease = true),
                release("v1.0.6-experimental", prerelease = true),
            ),
        )

        assertTrue(result is UpdateCheckResult.Current)
        assertEquals("1.0.6", (result as UpdateCheckResult.Current).latestVersionName)

        val developerBuildAhead = GitHubUpdateChecker.resolve(
            currentVersionName = "1.0.6",
            response = releases(release("v1.0.5-experimental", prerelease = true)),
        )
        assertTrue(developerBuildAhead is UpdateCheckResult.Current)
        assertEquals(
            "1.0.5",
            (developerBuildAhead as UpdateCheckResult.Current).latestVersionName,
        )
    }

    @Test
    fun `draft and malformed releases are ignored`() {
        val result = GitHubUpdateChecker.resolve(
            currentVersionName = "1.0.6",
            response = releases(
                release("v99.0.0-experimental", draft = true),
                release("nightly/latest"),
                release("v1.0.7-experimental"),
            ),
        )

        assertTrue(result is UpdateCheckResult.Available)
        assertEquals("1.0.7", (result as UpdateCheckResult.Available).release.versionName)
    }

    @Test
    fun `targeted root test release is not offered to ordinary users`() {
        val result = GitHubUpdateChecker.resolve(
            currentVersionName = "1.0.14",
            response = releases(
                release("test/issue-19-root-cleanup-1.0.15-1", prerelease = true),
                release("v1.0.14-experimental", prerelease = true),
            ),
        )
        assertTrue(result is UpdateCheckResult.Current)
        assertEquals("1.0.14", (result as UpdateCheckResult.Current).latestVersionName)
    }

    @Test
    fun `newer release candidate or the final release is offered over an rc`() {
        val nextRc = GitHubUpdateChecker.resolve(
            currentVersionName = "1.0.19-rc.1",
            response = releases(release("v1.0.19-rc.2", prerelease = true), release("v1.0.19-rc.1")),
        )
        assertTrue(nextRc is UpdateCheckResult.Available)
        assertEquals("1.0.19-rc.2", (nextRc as UpdateCheckResult.Available).release.versionName)

        val final = GitHubUpdateChecker.resolve(
            currentVersionName = "1.0.19-rc.2",
            response = releases(release("v1.0.19-rc.2"), release("v1.0.19"), release("v1.0.19-rc.10")),
        )
        assertTrue(final is UpdateCheckResult.Available)
        assertEquals("v1.0.19", (final as UpdateCheckResult.Available).release.tagName)

        val same = GitHubUpdateChecker.resolve(
            currentVersionName = "1.0.19-rc.1",
            response = releases(release("v1.0.19-rc.1"), release("v1.0.18-rc.1")),
        )
        assertTrue(same is UpdateCheckResult.Current)
        assertEquals("1.0.19-rc.1", (same as UpdateCheckResult.Current).latestVersionName)
    }

    @Test
    fun `release candidates order numerically and below the final`() {
        fun v(text: String) = GitHubUpdateChecker.ReleaseVersion.parse(text)!!
        assertTrue(v("1.0.19-rc.2") < v("1.0.19-rc.10"))
        assertTrue(v("1.0.19-rc.10") < v("1.0.19"))
        assertTrue(v("1.0.18") < v("1.0.19-rc.1"))
        assertEquals(0, v("v1.0.7-experimental").compareTo(v("1.0.7")))
        assertEquals(0, v("1.0.7+build.5").compareTo(v("1.0.7")))
    }

    @Test
    fun `empty list and invalid response have distinct safe results`() {
        assertEquals(
            UpdateCheckResult.NoPublishedRelease,
            GitHubUpdateChecker.resolve("1.0.6", "[]"),
        )
        assertEquals(
            UpdateCheckResult.Failed,
            GitHubUpdateChecker.resolve("1.0.6", "not json"),
        )
    }

    private fun releases(vararg entries: String): String = entries.joinToString(
        prefix = "[",
        postfix = "]",
    )

    private fun release(
        tag: String,
        draft: Boolean = false,
        prerelease: Boolean = false,
    ): String = """
        {
          "tag_name": "$tag",
          "draft": $draft,
          "prerelease": $prerelease
        }
    """.trimIndent()
}
