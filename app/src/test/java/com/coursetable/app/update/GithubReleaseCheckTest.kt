package com.coursetable.app.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GithubReleaseCheckTest {
    @Test
    fun parsesReleaseTagsAndPreviewSuffixes() {
        assertEquals(SemanticVersion(1, 10, 0), GithubReleaseCheck.parseVersion("v1.10.0"))
        assertEquals(SemanticVersion(1, 10, 0, preRelease = true), GithubReleaseCheck.parseVersion("1.10.0-preview"))
        assertNull(GithubReleaseCheck.parseVersion("preview"))
    }

    @Test
    fun reportsAnUpdateOnlyWhenTheReleaseIsNewer() {
        val newer = GithubReleaseCheck.interpret("1.9.1", "v1.10.0", "https://github.com/liondoge123/CourseTable/releases/tag/v1.10.0")
        assertEquals(
            UpdateCheckResult.UpdateAvailable("1.10.0", "https://github.com/liondoge123/CourseTable/releases/tag/v1.10.0"),
            newer,
        )
        assertEquals(UpdateCheckResult.UpToDate, GithubReleaseCheck.interpret("1.10.0", "v1.10.0", null))
        assertEquals(UpdateCheckResult.UpToDate, GithubReleaseCheck.interpret("1.10.0-preview", "v1.9.2", null))
        assertEquals(
            UpdateCheckResult.UpdateAvailable("1.9.2", "https://github.com/liondoge123/CourseTable/releases/tag/v1.9.2"),
            GithubReleaseCheck.interpret("1.9.2-preview", "v1.9.2", "https://github.com/liondoge123/CourseTable/releases/tag/v1.9.2"),
        )
    }

    @Test
    fun ignoresReleaseLinksOutsideThisRepository() {
        val result = GithubReleaseCheck.interpret("1.0.0", "v1.1.0", "https://example.com/install")
        assertEquals(
            UpdateCheckResult.UpdateAvailable("1.1.0", GithubReleaseCheck.RELEASES_URL),
            result,
        )
    }

    @Test
    fun readsTheLatestReleaseTagAndPage() {
        val body = """{"tag_name":"v1.10.0","html_url":"https://github.com/liondoge123/CourseTable/releases/tag/v1.10.0"}"""
        val release = GithubReleaseCheck.parseRelease(body)
        assertEquals(GithubReleaseCheck.Release("v1.10.0", "https://github.com/liondoge123/CourseTable/releases/tag/v1.10.0", ""), release)
        assertTrue(GithubReleaseCheck.parseRelease("not-json") == null)
        assertTrue(GithubReleaseCheck.parseRelease("{}") == null)
    }

    @Test fun readsNotesOnlyForPublishedStableReleases() {
        assertEquals("更新内容\n\n• 修复提醒",
            GithubReleaseCheck.parseRelease("""{"tag_name":"v1.2.3","body":"## 更新内容\n\n- 修复提醒"}""")?.notes)
        assertNull(GithubReleaseCheck.parseRelease("""{"tag_name":"v1.2.3","prerelease":true}"""))
        assertNull(GithubReleaseCheck.parseRelease("""{"tag_name":"v1.2.3","draft":true}"""))
        assertNull(GithubReleaseCheck.parseVersion("999999999999999.1.0"))
        assertEquals(UpdateCheckResult.UpdateAvailable("1.2.3", GithubReleaseCheck.RELEASES_URL),
            GithubReleaseCheck.interpret("1.1.0", "v1.2.3", GithubReleaseCheck.RELEASES_URL + "/download/v1.2.3/test.apk"))
    }
}
