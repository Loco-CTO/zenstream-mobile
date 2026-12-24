package com.zenstream.zenstreammobile.data

import com.zenstream.zenstreammobile.BuildConfig
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

data class AppUpdate(
    val version: String,
    val releaseUrl: String,
    val downloadUrl: String,
) {
    val releaseNotesUrl: String
        get() = "https://zenstream.dev/download/android/#v$version"
}

enum class UpdateChannel {
    STABLE,
    PREVIEW,
}

interface UpdateSource {
    suspend fun checkForUpdate(channel: UpdateChannel = UpdateChannel.STABLE): AppUpdate?
}

internal suspend fun checkForUpdateBestEffort(updateSource: UpdateSource): AppUpdate? =
    try {
        updateSource.checkForUpdate()
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        null
    }

class GitHubUpdateChecker(
    private val httpClient: OkHttpClient =
        com.zenstream.zenstreammobile.offline.OfflineNetworkPolicy.client(),
    private val currentVersion: String = BuildConfig.ZENSTREAM_VERSION,
) : UpdateSource {
    override suspend fun checkForUpdate(channel: UpdateChannel): AppUpdate? =
        withContext(Dispatchers.IO) {
            when (channel) {
                UpdateChannel.STABLE ->
                    parseLatestReleaseUpdate(getReleaseData("releases/latest"), currentVersion)
                UpdateChannel.PREVIEW -> {
                    val branch = JSONObject(getReleaseData("branches/preview"))
                    val previewCommit =
                        branch.getJSONObject("commit").getString("sha").takeIf { it.isNotBlank() }
                            ?: throw IOException("Preview branch commit is missing")
                    parsePreviewReleaseUpdate(
                        getReleaseData("releases?per_page=100"),
                        currentVersion,
                        previewCommit,
                    )
                }
            }
        }

    private fun getReleaseData(path: String): String {
        val request =
            Request.Builder()
                .url("$GITHUB_REPO_API_URL/$path")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "ZenStream-Android/$currentVersion")
                .get()
                .build()
        return httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Update check failed (HTTP ${response.code})")
            }
            response.body.string()
        }
    }
}

internal fun parseLatestReleaseUpdate(body: String, currentVersion: String): AppUpdate? {
    val release = runCatching { JSONObject(body) }.getOrNull() ?: return null
    return parseReleaseUpdate(release, currentVersion, UpdateChannel.STABLE)
}

internal fun parsePreviewReleaseUpdate(
    body: String,
    currentVersion: String,
    previewCommit: String,
): AppUpdate? {
    val releases = JSONArray(body)
    return (0 until releases.length())
        .asSequence()
        .mapNotNull { releases.optJSONObject(it) }
        .filter {
            !it.optBoolean("prerelease") || it.optString("target_commitish") == previewCommit
        }
        .mapNotNull { parseReleaseUpdate(it, currentVersion, UpdateChannel.PREVIEW) }
        .maxByOrNull { checkNotNull(parseSemanticVersion(it.version)) }
}

private fun parseReleaseUpdate(
    release: JSONObject,
    currentVersion: String,
    channel: UpdateChannel,
): AppUpdate? {
    if (release.optBoolean("draft")) return null
    val tag = release.optString("tag_name").trim()
    if (!PUBLISHED_VERSION.matches(tag)) return null
    val latest = parseSemanticVersion(tag) ?: return null
    val current = parseSemanticVersion(currentVersion) ?: return null
    val candidate = latest.releaseCandidate != null
    if (candidate != release.optBoolean("prerelease")) return null
    if (candidate && channel == UpdateChannel.STABLE) return null
    if (latest <= current) return null

    val downloadUrl = releaseApkUrl(release, tag, candidate) ?: return null

    val releaseUrl =
        release.optString("html_url").trim().takeIf {
            it.startsWith(GITHUB_RELEASE_PAGE_PREFIX)
        } ?: "$GITHUB_RELEASE_PAGE_PREFIX$tag"
    return AppUpdate(
        version = latest.toDisplayString(),
        releaseUrl = releaseUrl,
        downloadUrl = downloadUrl,
    )
}

private fun releaseApkUrl(release: JSONObject, tag: String, candidate: Boolean): String? {
    val assets = release.optJSONArray("assets") ?: return null
    val entries = (0 until assets.length()).asSequence().mapNotNull { assets.optJSONObject(it) }
    val expectedName = "zenstream-mobile-$tag.apk"
    val asset =
        entries.firstOrNull { it.optString("name") == expectedName }
            ?: if (candidate) null
            else
                entries.firstOrNull { entry ->
                    val name = entry.optString("name")
                    name.startsWith("zenstream-mobile-") && name.endsWith(".apk", ignoreCase = true)
                }
    return asset?.optString("browser_download_url")?.trim()?.takeIf {
        it.startsWith(GITHUB_RELEASE_DOWNLOAD_PREFIX)
    }
}

internal fun isNewerVersion(latestVersion: String, currentVersion: String): Boolean {
    val latest = parseSemanticVersion(latestVersion) ?: return false
    val current = parseSemanticVersion(currentVersion) ?: return false
    return latest > current
}

private data class SemanticVersion(
    val major: Long,
    val minor: Long,
    val patch: Long,
    val releaseCandidate: Long?,
) : Comparable<SemanticVersion> {
    override fun compareTo(other: SemanticVersion): Int =
        compareValuesBy(
            this,
            other,
            SemanticVersion::major,
            SemanticVersion::minor,
            SemanticVersion::patch,
            { it.releaseCandidate == null },
            SemanticVersion::releaseCandidate,
        )

    fun toDisplayString(): String =
        "$major.$minor.$patch" + (releaseCandidate?.let { "-rc.$it" } ?: "")
}

private fun parseSemanticVersion(value: String): SemanticVersion? {
    val match =
        Regex("^v?(\\d+)\\.(\\d+)\\.(\\d+)([-+].*)?$").matchEntire(value.trim()) ?: return null
    val suffix = match.groupValues[4]
    val releaseCandidate =
        if (suffix.startsWith("-rc.")) {
            suffix.removePrefix("-rc.").substringBefore("+").toLongOrNull()?.takeIf { it > 0 }
                ?: return null
        } else {
            null
        }
    return SemanticVersion(
        major = match.groupValues[1].toLongOrNull() ?: return null,
        minor = match.groupValues[2].toLongOrNull() ?: return null,
        patch = match.groupValues[3].toLongOrNull() ?: return null,
        releaseCandidate = releaseCandidate,
    )
}

private val PUBLISHED_VERSION = Regex("""^v?\d+\.\d+\.\d+(-rc\.[1-9]\d*)?$""")
private const val GITHUB_REPO_API_URL = "https://api.github.com/repos/Loco-CTO/zenstream-mobile"
private const val GITHUB_RELEASE_PAGE_PREFIX =
    "https://github.com/Loco-CTO/zenstream-mobile/releases/"
private const val GITHUB_RELEASE_DOWNLOAD_PREFIX =
    "https://github.com/Loco-CTO/zenstream-mobile/releases/download/"
