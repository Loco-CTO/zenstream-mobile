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

class AppUpdateTest {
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
        assertEquals("1.2.0", updateChecker(200, releaseJson()).checkForUpdate()?.version)
        assertNull(updateChecker(200, releaseJson(), "1.2.0").checkForUpdate())
    }

    @Test
    fun previewUsesTheReleaseFeedAndSelectsTheHighestInstallableVersion() = runTest {
        val releases =
            listOf(
                releaseJson("v2.1.0-rc.2"),
                releaseJson("v9.0.0-rc.1", draft = true),
                releaseJson("v1.9.0"),
                releaseJson("v2.1.0-rc.10"),
                releaseJson("v5.0.0-beta.1", prerelease = true),
                releaseJson("v6.0.0-rc.1").replace(".apk", "-debug.apk"),
            )
        val checker =
            updateChecker(200, releases.joinToString(",", "[", "]")) { path ->
                assertEquals("/repos/Loco-CTO/zenstream-mobile/releases", path)
            }

        assertEquals("2.1.0-rc.10", checker.checkForUpdate(UpdateChannel.PREVIEW)?.version)
    }

    @Test
    fun stableCheckRejectsReleaseCandidatesAndPreviewCanGraduateToStable() = runTest {
        val rc = releaseJson("v1.2.0-rc.10")
        val stable = releaseJson()
        val checker =
            updateChecker(200, rc) { path ->
                assertEquals("/repos/Loco-CTO/zenstream-mobile/releases/latest", path)
            }
        assertNull(checker.checkForUpdate(UpdateChannel.STABLE))
        assertEquals("1.2.0", parsePreviewReleaseUpdate("[$rc,$stable]", "1.2.0-rc.2")?.version)
        assertNull(parsePreviewReleaseUpdate("[$rc,$stable]", "1.2.0"))
    }

    @Test
    fun newerStableReleaseWithTheExpectedApkIsReturned() {
        val update = parseLatestReleaseUpdate(releaseJson(), "1.1.0-main.4")

        assertNotNull(update)
        assertEquals("1.2.0", update?.version)
        assertEquals(
            "https://github.com/Loco-CTO/zenstream-mobile/releases/download/v1.2.0/zenstream-mobile-v1.2.0.apk",
            update?.downloadUrl,
        )
    }

    @Test
    fun equalOrOlderReleasesAreIgnored() {
        assertNull(parseLatestReleaseUpdate(releaseJson(), "1.2.0"))
        assertFalse(isNewerVersion("v1.2.0", "1.3.0"))
        assertTrue(isNewerVersion("1.3.0-main.1", "1.2.9"))
    }

    @Test
    fun finalReleaseIsNewerThanItsCandidate() {
        assertEquals("1.2.0", parseLatestReleaseUpdate(releaseJson(), "1.2.0-rc.2")?.version)
        assertFalse(isNewerVersion("1.2.0-rc.2", "1.2.0"))
        assertTrue(isNewerVersion("1.2.0-rc.10", "1.2.0-rc.2"))
    }

    @Test
    fun releasesWithoutATrustedApkAreIgnored() {
        val body = releaseJson().replace("https://github.com/Loco-CTO", "https://example.com")

        assertNull(parseLatestReleaseUpdate(body, "1.1.0"))
    }

    private fun updateChecker(
        statusCode: Int,
        body: String,
        currentVersion: String = "1.1.0",
        onRequest: (String) -> Unit = {},
    ): GitHubUpdateChecker {
        val client =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    onRequest(chain.request().url.encodedPath)
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(statusCode)
                        .message("Test response")
                        .body(body.toResponseBody())
                        .build()
                }
                .build()
        return GitHubUpdateChecker(client, currentVersion)
    }

    private fun releaseJson(
        tag: String = "v1.2.0",
        prerelease: Boolean = "-rc." in tag,
        draft: Boolean = false,
    ): String =
        """
        {
          "tag_name": "$tag",
          "draft": $draft,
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
