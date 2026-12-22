package com.hilight.studio

import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray

internal data class GitHubRelease(
    val tagName: String,
    val versionName: String,
    val pageUrl: String,
)

internal sealed interface UpdateCheckResult {
    data class Available(val release: GitHubRelease) : UpdateCheckResult
    data class Current(val latestVersionName: String) : UpdateCheckResult
    data object NoPublishedRelease : UpdateCheckResult
    data object Failed : UpdateCheckResult
}

/**
 * Manual update lookup for the project's public GitHub releases.
 *
 * GitHub's `releases/latest` endpoint excludes prereleases, and every HiLight build is intentionally
 * published as an experimental prerelease. The list endpoint includes them, so we resolve the
 * greatest semantic version ourselves and ignore drafts and non-version tags.
 */
internal object GitHubUpdateChecker {
    private const val RELEASES_API =
        "https://api.github.com/repos/DhananjayBhosale/hilight-studio/releases?per_page=10"
    private const val RELEASES_PAGE =
        "https://github.com/DhananjayBhosale/hilight-studio/releases/tag/"

    fun check(currentVersionName: String): UpdateCheckResult {
        var connection: HttpURLConnection? = null
        return try {
            connection = URL(RELEASES_API).openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.connectTimeout = 8_000
            connection.readTimeout = 8_000
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("X-GitHub-Api-Version", "2026-03-10")
            connection.setRequestProperty("User-Agent", "HiLight-Studio/$currentVersionName")

            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                connection.errorStream?.close()
                UpdateCheckResult.Failed
            } else {
                val response = connection.inputStream.bufferedReader(Charsets.UTF_8).use {
                    it.readText()
                }
                resolve(currentVersionName, response)
            }
        } catch (_: Exception) {
            UpdateCheckResult.Failed
        } finally {
            connection?.disconnect()
        }
    }

    internal fun resolve(
        currentVersionName: String,
        response: String,
    ): UpdateCheckResult = try {
        val current = ReleaseVersion.parse(currentVersionName)
            ?: return UpdateCheckResult.Failed
        val releases = JSONArray(response)
        var latest: ResolvedRelease? = null

        for (index in 0 until releases.length()) {
            val entry = releases.optJSONObject(index) ?: continue
            if (entry.optBoolean("draft", false)) continue
            val tag = entry.optString("tag_name")
            val version = ReleaseVersion.parse(tag) ?: continue
            if (latest == null || version > latest.version) {
                latest = ResolvedRelease(tag, version)
            }
        }

        val published = latest ?: return UpdateCheckResult.NoPublishedRelease
        if (published.version > current) {
            UpdateCheckResult.Available(
                GitHubRelease(
                    tagName = published.tag,
                    versionName = published.version.displayName,
                    pageUrl = RELEASES_PAGE + published.tag,
                )
            )
        } else {
            UpdateCheckResult.Current(published.version.displayName)
        }
    } catch (_: Exception) {
        UpdateCheckResult.Failed
    }

    private data class ResolvedRelease(
        val tag: String,
        val version: ReleaseVersion,
    )

    /**
     * major.minor.patch plus semantic-version pre-release identifiers, so 1.0.19-rc.1 < 1.0.19-rc.2
     * < 1.0.19. The old "-experimental" tags were finished builds published as GitHub pre-releases,
     * so that one label counts as no pre-release. Build metadata after "+" is ignored.
     */
    internal data class ReleaseVersion(
        val major: Int,
        val minor: Int,
        val patch: Int,
        val preRelease: List<String> = emptyList(),
    ) : Comparable<ReleaseVersion> {
        val displayName: String =
            "$major.$minor.$patch" + if (preRelease.isEmpty()) "" else "-" + preRelease.joinToString(".")

        override fun compareTo(other: ReleaseVersion): Int {
            val core = compareValuesBy(
                this, other, ReleaseVersion::major, ReleaseVersion::minor, ReleaseVersion::patch,
            )
            if (core != 0) return core
            if (preRelease.isEmpty() || other.preRelease.isEmpty()) {
                // A final release is newer than any of its pre-releases.
                return other.preRelease.size.coerceAtMost(1) - preRelease.size.coerceAtMost(1)
            }
            for (index in 0 until minOf(preRelease.size, other.preRelease.size)) {
                val order = compareIdentifier(preRelease[index], other.preRelease[index])
                if (order != 0) return order
            }
            return preRelease.size - other.preRelease.size
        }

        companion object {
            private val VERSION_TAG =
                Regex("^v?(\\d+)\\.(\\d+)\\.(\\d+)(?:-([0-9A-Za-z.-]+))?(?:\\+[0-9A-Za-z.-]+)?$")

            private const val FINISHED_BUILD_LABEL = "experimental"

            fun parse(value: String): ReleaseVersion? {
                val match = VERSION_TAG.matchEntire(value.trim()) ?: return null
                val preRelease = match.groupValues[4]
                    .takeUnless { it.isEmpty() || it == FINISHED_BUILD_LABEL }
                    ?.split('.')
                    ?: emptyList()
                if (preRelease.any { it.isEmpty() }) return null
                return ReleaseVersion(
                    major = match.groupValues[1].toIntOrNull() ?: return null,
                    minor = match.groupValues[2].toIntOrNull() ?: return null,
                    patch = match.groupValues[3].toIntOrNull() ?: return null,
                    preRelease = preRelease,
                )
            }

            /** Numeric identifiers compare as numbers and sort before alphanumeric ones. */
            private fun compareIdentifier(a: String, b: String): Int {
                val an = a.toLongOrNull()
                val bn = b.toLongOrNull()
                return when {
                    an != null && bn != null -> an.compareTo(bn)
                    an != null -> -1
                    bn != null -> 1
                    else -> a.compareTo(b)
                }
            }
        }
    }
}
