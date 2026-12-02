package com.zenstream.zenstreammobile.offline

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.net.URI
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Invoked separately in the original APK to seed, then in the replacement APK to verify. */
class OfflineUpgradeFixtureTest {
    @Test
    fun retainsPublishedDownloadAndResume() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val phase = InstrumentationRegistry.getArguments().getString("exactSourceUpgradePhase")
        assumeTrue("The exact-source emulator runner supplies the phase", phase != null)
        val context = instrumentation.targetContext
        check(context.packageName.startsWith("com.zenstream.zenstreammobile.upgradeqa_"))
        check(OfflineRuntime.ENABLED)
        val runtime = OfflineRuntime.get(context)
        val dao = runtime.database.offline()
        val profile =
            OfflineProfile(
                OfflineProfile.identity("upgrade-fixture-server", "upgrade-fixture-user"),
                "upgrade-fixture-server",
                "upgrade-fixture-user",
                "https://example.invalid",
                "Upgrade fixture",
            )
        val fixture =
            instrumentation.context.assets.open("offline/video.mp4").use { it.readBytes() }
        val item = "upgrade-video"
        val selection = "upgrade-selection"
        val transfer = "upgrade-transfer"
        val asset = "e".repeat(64)
        when (phase) {
            "seed" -> {
                check(dao.profile(profile.id) == null)
                dao.putProfile(profile)
                dao.putSelection(
                    OfflineSelection(
                        profile.id,
                        selection,
                        item,
                        "catalog",
                        "Upgrade video",
                        "{}",
                        state = "queued",
                        itemCount = 1,
                    )
                )
                runtime.catalog.ingestItems(
                    profile.id,
                    listOf(
                        JSONObject()
                            .put("id", item)
                            .put("type", "movie")
                            .put("metadata", JSONObject().put("title", "Upgrade video"))
                    ),
                )
                dao.putTransfer(
                    OfflineTransfer(
                        profile.id,
                        transfer,
                        selection,
                        item,
                        "{}",
                        state = "publishing",
                        assetId = asset,
                        bytes = fixture.size.toLong(),
                        total = fixture.size.toLong(),
                    )
                )
                val staged = runtime.storage.staging(profile.id, asset)
                staged.parentFile!!.mkdirs()
                staged.writeBytes(fixture)
                runtime.storage.publish(
                    OfflineAsset(
                        profile.id,
                        asset,
                        item,
                        "original",
                        "upgrade-source",
                        "revision",
                        fixture.size.toLong(),
                        sha256(staged),
                        "video/mp4",
                        """{"durationSeconds":12,"trackManifest":[{"index":0,"type":"video","codec":"h264"}]}""",
                        "",
                    ),
                    transfer,
                )
                runtime.playbackState.checkpoint(profile.id, item, 4.0, 12.0, false)
                assertEquals("complete", dao.asset(profile.id, asset)?.state)
            }
            "verify" -> {
                assertNotNull("Profile must have survived the APK update", dao.profile(profile.id))
                assertEquals("complete", dao.asset(profile.id, asset)?.state)
                assertEquals("complete", dao.transfer(profile.id, transfer)?.state)
                assertTrue(dao.references(profile.id, asset) > 0)
                assertEquals(
                    4.0,
                    requireNotNull(dao.playbackState(profile.id, item)).positionSeconds,
                    0.01,
                )
                runtime.connection.selectProfile(profile.id)
                runtime.connection.setMode(ConnectionMode.OFFLINE)
                withTimeout(5_000) {
                    runtime.connection.state.first {
                        it.initialized &&
                            it.mode == ConnectionMode.OFFLINE &&
                            it.profile == profile.id
                    }
                }
                assertFalse(OfflineNetworkPolicy.allowed)
                runtime.playbackSources
                    .resolve(
                        item,
                        session = null,
                        preference = PlaybackSourcePreference.DOWNLOAD_ONLY,
                        profileId = profile.id,
                    )
                    .use { source ->
                        check(source is ResolvedPlaybackSource.Local)
                        assertEquals("Upgrade video", source.data.item.name)
                        assertEquals(asset, source.asset.id)
                        assertTrue(fixture.contentEquals(File(URI(source.uri)).readBytes()))
                    }
            }
            else -> error("Unknown exact-source upgrade phase: $phase")
        }
        Unit
    }
}
