package com.zenstream.zenstreammobile.data

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

private const val RELEASE_VERSION = "1.2.0"
private const val INSTALLED_VERSION = "1.1.0"
private const val INSTALLED_CANDIDATE = "1.2.0-rc.2"
private const val PREVIEW_BRANCH_PATH = "/repos/Loco-CTO/zenstream-mobile/branches/preview"
private const val PREVIEW_COMMIT = "preview-tip"

class AppUpdateTest {
    @Test
    fun stableMinorUpgradeKeepsGithubAssetsAndUsesOfficialNotes() {
        val update = checkNotNull(parseLatestReleaseUpdate(releaseJson("v1.13.0"), "1.12.1"))
        assertEquals("https://zenstream.dev/download/android/#v1.13.0", update.releaseNotesUrl)
        assertEquals(
            "https://github.com/Loco-CTO/zenstream-mobile/releases/tag/v1.13.0",
            update.releaseUrl,
        )
        assertEquals(
            "https://github.com/Loco-CTO/zenstream-mobile/releases/download/v1.13.0/zenstream-mobile-v1.13.0.apk",
            update.downloadUrl,
        )
    }

    @Test
    fun missingReleasePageUsesTheSelectedTagRatherThanAGenericReleasePath() {
        val body =
            releaseJson()
                .replace(
                    "https://github.com/Loco-CTO/zenstream-mobile/releases/tag/v$RELEASE_VERSION",
                    "",
                )

        val update = checkNotNull(parseLatestReleaseUpdate(body, INSTALLED_VERSION))

        assertEquals(
            "https://github.com/Loco-CTO/zenstream-mobile/releases/tag/v$RELEASE_VERSION",
            update.releaseUrl,
        )
    }

    @Test
    fun previewIgnoresAnApkLinkServingADifferentReleaseTag() {
        val tag = "v1.2.0-rc.4"
        val body =
            releaseJson(tag)
                .replace(
                    "/releases/download/$tag/",
                    "/releases/download/v1.2.0-rc.3/",
                )

        assertNull(parsePreviewReleaseUpdate("[$body]", INSTALLED_CANDIDATE, PREVIEW_COMMIT))
    }

    @Test
    fun releaseNotesCannotPointAtADifferentReleaseFromTheSelectedApk() {
        val body = releaseJson().replace("/releases/tag/v$RELEASE_VERSION", "/releases/latest")

        val update = checkNotNull(parseLatestReleaseUpdate(body, INSTALLED_VERSION))

        assertEquals(
            "https://github.com/Loco-CTO/zenstream-mobile/releases/tag/v$RELEASE_VERSION",
            update.releaseUrl,
        )
    }

    @Test
    fun startupUpdateCheckTreatsNetworkFailureAsNoUpdate() = runTest {
        val updateSource =
            object : UpdateSource {
                override suspend fun checkForUpdate(channel: UpdateChannel): AppUpdate? =
                    throw IOException("offline")
            }

        assertNull(checkForUpdateBestEffort(updateSource))
    }

    @Test
    fun startupUpdateCheckStillPropagatesCancellation() = runTest {
        val cancellation = CancellationException("cancel update check")
        val updateSource =
            object : UpdateSource {
                override suspend fun checkForUpdate(channel: UpdateChannel): AppUpdate? =
                    throw cancellation
            }
        val caught =
            try {
                checkForUpdateBestEffort(updateSource)
                null
            } catch (error: CancellationException) {
                error
            }

        assertSame(cancellation, caught)
    }

    @Test
    fun unsuccessfulHttpResponsesDoNotReportNoUpdate() = runTest {
        for (statusCode in listOf(403, 429, 503)) {
            val checker = updateChecker(statusCode, "{}")
            val error = runCatching { checker.checkForUpdate() }.exceptionOrNull()

            assertTrue("HTTP $statusCode should fail the check", error is IOException)
        }
    }

    @Test
    fun successfulHttpResponseReportsWhetherThereIsAnUpdate() = runTest {
        assertEquals(RELEASE_VERSION, updateChecker(200, releaseJson()).checkForUpdate()?.version)
        assertNull(updateChecker(200, releaseJson(), RELEASE_VERSION).checkForUpdate())
    }

    @Test
    fun previewUsesThePublishedBranchTipAndOmitsIneligibleCandidates() = runTest {
        val releases =
            listOf(
                releaseJson("v2.1.0-rc.2"),
                releaseJson("v9.0.0-rc.1", draft = true),
                releaseJson("v1.9.0"),
                releaseJson("v2.1.0-rc.10"),
                releaseJson("v5.0.0-beta.1", prerelease = true),
                releaseJson("v6.0.0-rc.1").replace(".apk", "-debug.apk"),
                releaseJson("v7.0.0-rc.1", targetCommit = "different-commit"),
            )
        val requested = mutableListOf<String>()
        val checker =
            updateChecker(
                200,
                releases.joinToString(",", "[", "]"),
                previewCommit = PREVIEW_COMMIT,
            ) {
                requested += it
            }

        assertEquals("2.1.0-rc.10", checker.checkForUpdate(UpdateChannel.PREVIEW)?.version)
        assertEquals(
            listOf(
                PREVIEW_BRANCH_PATH,
                "/repos/Loco-CTO/zenstream-mobile/releases",
            ),
            requested,
        )
    }

    @Test
    fun previewWithoutABranchCommitDoesNotReadTheReleaseFeed() = runTest {
        val requested = mutableListOf<String>()
        val checker = updateChecker(200, "[]", previewCommit = "") { requested += it }

        val error = runCatching { checker.checkForUpdate(UpdateChannel.PREVIEW) }.exceptionOrNull()

        assertTrue(error is IOException)
        assertEquals(listOf(PREVIEW_BRANCH_PATH), requested)
    }

    @Test
    fun stableCheckRejectsReleaseCandidatesAndPreviewCanGraduateToStable() = runTest {
        val rc = releaseJson("v1.2.0-rc.10")
        val stable = releaseJson()
        val previewFeed = "[$rc,$stable]"
        val checker =
            updateChecker(200, rc) { path ->
                assertEquals("/repos/Loco-CTO/zenstream-mobile/releases/latest", path)
            }
        assertNull(checker.checkForUpdate(UpdateChannel.STABLE))
        assertEquals(
            RELEASE_VERSION,
            parsePreviewReleaseUpdate(previewFeed, INSTALLED_CANDIDATE, PREVIEW_COMMIT)?.version,
        )
        assertNull(parsePreviewReleaseUpdate(previewFeed, RELEASE_VERSION, PREVIEW_COMMIT))
        assertEquals(
            RELEASE_VERSION,
            parsePreviewReleaseUpdate(previewFeed, INSTALLED_VERSION, "stable-tip")?.version,
        )
    }

    @Test
    fun newerStableReleaseWithTheExpectedApkIsReturned() {
        val update = parseLatestReleaseUpdate(releaseJson(), "1.1.0-main.4")

        assertNotNull(update)
        assertEquals(RELEASE_VERSION, update?.version)
        assertEquals(
            "https://github.com/Loco-CTO/zenstream-mobile/releases/download/v1.2.0/zenstream-mobile-v1.2.0.apk",
            update?.downloadUrl,
        )
    }

    @Test
    fun olderStablePackagingStillUsesATrustedLegacyApk() {
        val legacyName = "zenstream-mobile-legacy.apk"
        val body = releaseJson().replace("zenstream-mobile-v$RELEASE_VERSION.apk", legacyName)

        val update = parseLatestReleaseUpdate(body, INSTALLED_VERSION)

        assertEquals(RELEASE_VERSION, update?.version)
        assertTrue(update?.downloadUrl?.endsWith("/$legacyName") == true)
    }

    @Test
    fun previewIgnoresCandidatesWithoutTheVersionedApk() {
        val candidate = releaseJson("v2.1.0-rc.1").replace(".apk", "-unsigned.apk")

        assertNull(parsePreviewReleaseUpdate("[$candidate]", INSTALLED_VERSION, PREVIEW_COMMIT))
    }

    @Test
    fun equalOrOlderReleasesAreIgnored() {
        assertNull(parseLatestReleaseUpdate(releaseJson(), RELEASE_VERSION))
        assertFalse(isNewerVersion("v1.2.0", "1.3.0"))
        assertTrue(isNewerVersion("1.3.0-main.1", "1.2.9"))
    }

    @Test
    fun finalReleaseIsNewerThanItsCandidate() {
        assertEquals(
            RELEASE_VERSION,
            parseLatestReleaseUpdate(releaseJson(), INSTALLED_CANDIDATE)?.version,
        )
        assertFalse(isNewerVersion(INSTALLED_CANDIDATE, RELEASE_VERSION))
        assertTrue(isNewerVersion("1.2.0-rc.10", INSTALLED_CANDIDATE))
    }

    @Test
    fun releasesWithoutATrustedApkAreIgnored() {
        val body = releaseJson().replace("https://github.com/Loco-CTO", "https://example.com")

        assertNull(parseLatestReleaseUpdate(body, INSTALLED_VERSION))
    }

    private fun updateChecker(
        statusCode: Int,
        body: String,
        currentVersion: String = INSTALLED_VERSION,
        previewCommit: String? = null,
        onRequest: (String) -> Unit = {},
    ): GitHubUpdateChecker {
        val client =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val path = chain.request().url.encodedPath
                    onRequest(path)
                    val payload =
                        if (path.endsWith("/branches/preview")) {
                            val commit = requireNotNull(previewCommit)
                            """{"commit":{"sha":"$commit"}}"""
                        } else {
                            body
                        }
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(statusCode)
                        .message("Test response")
                        .body(payload.toResponseBody())
                        .build()
                }
                .build()
        return GitHubUpdateChecker(client, currentVersion)
    }

    private fun releaseJson(
        tag: String = "v1.2.0",
        prerelease: Boolean = "-rc." in tag,
        draft: Boolean = false,
        targetCommit: String = PREVIEW_COMMIT,
    ): String =
        """
        {
          "tag_name": "$tag",
          "draft": $draft,
          "target_commitish": "$targetCommit",
          "prerelease": $prerelease,
          "html_url": "https://github.com/Loco-CTO/zenstream-mobile/releases/tag/$tag",
          "assets": [
            {
              "name": "zenstream-mobile-$tag.apk",
              "browser_download_url": "https://github.com/Loco-CTO/zenstream-mobile/releases/download/$tag/zenstream-mobile-$tag.apk"
            }
          ]
        }
        """
            .trimIndent()
}
