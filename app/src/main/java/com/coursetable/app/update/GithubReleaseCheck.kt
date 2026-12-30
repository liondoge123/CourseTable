package com.coursetable.app.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal data class SemanticVersion(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val preRelease: Boolean = false,
) : Comparable<SemanticVersion> {
    override fun compareTo(other: SemanticVersion): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        if (patch != other.patch) return patch.compareTo(other.patch)
        return when {
            preRelease == other.preRelease -> 0
            preRelease -> -1
            else -> 1
        }
    }

    override fun toString(): String = "$major.$minor.$patch"
}

internal sealed class UpdateCheckResult {
    data object UpToDate : UpdateCheckResult()
    data class UpdateAvailable(val latestVersion: String, val releaseUrl: String, val notes: String = "") : UpdateCheckResult()
    data class Failed(val message: String) : UpdateCheckResult()
}

internal object GithubReleaseCheck {
    const val LATEST_RELEASE_URL =
        "https://api.github.com/repos/liondoge123/CourseTable/releases/latest"
    const val RELEASES_URL = "https://github.com/liondoge123/CourseTable/releases"
    const val UNAVAILABLE = "暂时无法连接 GitHub"

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .build()

    fun parseVersion(raw: String): SemanticVersion? {
        val match = VERSION.matchEntire(raw.trim()) ?: return null
        return SemanticVersion(
            match.groupValues[1].toIntOrNull() ?: return null,
            match.groupValues[2].toIntOrNull() ?: return null,
            match.groupValues[3].toIntOrNull() ?: return null,
            preRelease = match.groupValues[4].isNotEmpty(),
        )
    }

    fun interpret(currentVersionName: String, tagName: String, htmlUrl: String?, notes: String = ""): UpdateCheckResult {
        val current = parseVersion(currentVersionName)
            ?: return UpdateCheckResult.Failed("无法识别当前版本")
        val latest = parseVersion(tagName)
            ?: return UpdateCheckResult.Failed("无法识别最新版本")
        if (latest.preRelease) return UpdateCheckResult.Failed("没有读到正式版本")
        if (latest <= current) return UpdateCheckResult.UpToDate
        val releaseUrl = htmlUrl
            ?.takeIf { it == "$RELEASES_URL/tag/v$latest" || it == "$RELEASES_URL/tag/$latest" }
            ?: RELEASES_URL
        return UpdateCheckResult.UpdateAvailable(latest.toString(), releaseUrl, notes)
    }

    data class Release(val tag: String, val url: String?, val notes: String)

    fun parseRelease(body: String): Release? {
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
        if (json.optBoolean("draft") || json.optBoolean("prerelease")) return null
        val tag = json.optString("tag_name").takeIf { it.isNotBlank() } ?: return null
        val url = json.optString("html_url").takeIf { it.isNotBlank() }
        val raw = (json.opt("body") as? String).orEmpty().trim()
        // Render the repository's Markdown headings and lists as plain text, never as HTML.
        val notes = raw.take(8000).lineSequence().joinToString("\n") { line ->
            when {
                line.startsWith("- ") -> "• " + line.drop(2)
                line.startsWith("#") -> line.trimStart('#').trimStart()
                else -> line
            }
        }
        return Release(tag, url, if (raw.length > 8000) "$notes…" else notes)
    }

    suspend fun check(currentVersionName: String): UpdateCheckResult = withContext(Dispatchers.IO) {
        val body = try {
            val request = Request.Builder()
                .url(LATEST_RELEASE_URL)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "CourseTable")
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext UpdateCheckResult.Failed(UNAVAILABLE)
                response.body?.string().orEmpty()
            }
        } catch (_: Exception) {
            return@withContext UpdateCheckResult.Failed(UNAVAILABLE)
        }
        val release = parseRelease(body) ?: return@withContext UpdateCheckResult.Failed("没有读到最新版本")
        interpret(currentVersionName, release.tag, release.url, release.notes)
    }

    private val VERSION = Regex("""v?(\d+)\.(\d+)\.(\d+)(.*)""")
}
