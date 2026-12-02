package com.zenstream.zenstreammobile.offline

import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.test.platform.app.InstrumentationRegistry
import com.zenstream.zenstreammobile.model.MediaItem
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineCatalogPageTest {
    @Test
    fun hundredEpisodePagesKeepOrderAndPersonalStateWithFourReads() = runBlocking {
        withCatalog { dao, catalog, reads ->
            dao.putProfile(profile())
            dao.putProfile(profile("other"))
            val episodes =
                (1..103).map { number ->
                    val label = (104 - number).toString().padStart(3, '0')
                    row(
                        id = "episode-$number",
                        type = "episode",
                        name = "Episode $label",
                        library = "shows",
                        parent = "season",
                        episode = number,
                        seriesName = if (number == 1) "Embedded Series Name" else null,
                    )
                }
            dao.putItems(
                listOf(
                    row("series", "series", "Saved Series", "shows"),
                    row("season", "season", "Saved Season", "shows", parent = "series"),
                    row("series", "series", "Different Profile's Series", "shows", owner = "other"),
                    row(
                        "season",
                        "season",
                        "Other Season",
                        "shows",
                        parent = "series",
                        owner = "other",
                    ),
                    row(
                        "episode-103",
                        "episode",
                        "Other Episode",
                        "shows",
                        parent = "season",
                        owner = "other",
                    ),
                ) + episodes
            )
            episodes.forEach { dao.putAsset(asset(it.id)) }
            dao.putAsset(asset("episode-103", owner = "other"))
            dao.putState(
                OfflineUserState(
                    "profile",
                    "series",
                    canonical = """{"following":false}""",
                    overlay = """{"following":true}""",
                    localOnlyResume = """{"following":false}""",
                )
            )
            dao.putState(OfflineUserState("other", "series", canonical = """{"following":false}"""))
            dao.putState(
                OfflineUserState(
                    "profile",
                    "episode-103",
                    canonical = """{"favorite":true,"played":false,"positionSeconds":7}""",
                    overlay = """{"favorite":false,"played":true,"positionSeconds":20}""",
                    localOnlyResume = """{"positionSeconds":40}""",
                )
            )
            dao.putState(
                OfflineUserState(
                    "other",
                    "episode-103",
                    canonical = """{"favorite":true,"positionSeconds":99}""",
                )
            )

            val expectedSearchIds = (103 downTo 4).map { "episode-$it" }
            reads.set(0)
            val expectedSearch = expectedSearchIds.map {
                requireNotNull(catalog.item("profile", it))
            }
            assertEquals(500, reads.get())

            reads.set(0)
            val first = catalog.search("profile", "tv", "episode")
            assertEquals(4, reads.get())
            assertEquals(expectedSearch, first)
            assertNull(first.first().seriesName)
            assertEquals(400_000_000L, first.first().playbackPositionTicks)
            assertFalse(first.first().favorite)
            assertTrue(first.first().played)
            assertEquals(true, first.first().following)

            reads.set(0)
            assertEquals(
                listOf("episode-3", "episode-2", "episode-1"),
                catalog.search("profile", "tv", "Episode", offset = 100).map { it.id },
            )
            assertEquals(4, reads.get())

            val parent = MediaItem("series", "Saved Series", "Series")
            reads.set(0)
            val children = catalog.browseDownloads("profile", "shows", "", parent)
            assertEquals(4, reads.get())
            assertEquals((1..100).map { "episode-$it" }, children.map { it.id })
            assertEquals("Embedded Series Name", children.first().seriesName)
            assertEquals("Saved Series", children.last().seriesName)
            assertTrue(children.all { it.following == true })

            val other = catalog.browseDownloads("other", "shows", "Other Episode").single()
            assertEquals("Different Profile's Series", other.seriesName)
            assertEquals(false, other.following)
            assertTrue(other.favorite)
            assertEquals(990_000_000L, other.playbackPositionTicks)
        }
    }

    @Test
    fun keepsDownloadEligibilityLibraryFiltersAndLiteralSearch() = runBlocking {
        withCatalog { dao, catalog, reads ->
            dao.putProfile(profile())
            dao.putProfile(profile("other"))
            val rows =
                listOf(
                    row("ready", "movie", "Movie 100%_ saved", "movies"),
                    row("like-wildcard", "movie", "Movie 100XX saved", "movies"),
                    row("other-library", "movie", "Movie 100%_ also", "other-movies"),
                    row("locked-asset", "movie", "Movie 100%_ locked", "movies"),
                    row("staged-asset", "movie", "Movie 100%_ staged", "movies"),
                    row("not-saved", "movie", "Movie 100%_ missing", "movies"),
                    row("album", "release", "Album", "music"),
                    row("track", "track", "Movie 100%_ song", "music", parent = "album"),
                    row(
                        "not-saved",
                        "movie",
                        "Movie 100%_ other profile",
                        "movies",
                        owner = "other",
                    ),
                )
            dao.putItems(rows)
            listOf("ready", "like-wildcard", "other-library", "track").forEach {
                dao.putAsset(asset(it))
            }
            dao.putAsset(asset("locked-asset").copy(locked = true))
            dao.putAsset(asset("staged-asset").copy(state = "staged"))
            dao.putAsset(asset("not-saved", owner = "other"))

            reads.set(0)
            assertEquals(
                listOf("ready"),
                catalog.browseDownloads("profile", "movies", "100%_").map { it.id },
            )
            assertEquals(3, reads.get())
            assertEquals(
                listOf("ready", "like-wildcard"),
                catalog.browseDownloads("profile", "movies", "").map { it.id },
            )
            assertEquals(
                listOf("track"),
                catalog.search("profile", "music", "100%_").map { it.id },
            )
            assertEquals(
                listOf("other-library", "ready"),
                catalog.search("profile", "movies", "100%_").map { it.id },
            )
            reads.set(0)
            assertTrue(catalog.search("profile", "tv", "not found").isEmpty())
            assertEquals(2, reads.get())

            dao.putProfile(profile().copy(locked = true))
            reads.set(0)
            val locked =
                runCatching { catalog.browseDownloads("profile", null, "") }.exceptionOrNull()
            assertEquals("Sign in to unlock these downloads.", locked?.message)
            assertEquals(1, reads.get())
            assertEquals(
                "Offline profile is unavailable.",
                runCatching { catalog.search("absent", "", "") }.exceptionOrNull()?.message,
            )
        }
    }

    private suspend fun withCatalog(
        block: suspend (OfflineDao, OfflineCatalogRepository, AtomicInteger) -> Unit
    ) {
        val reads = AtomicInteger()
        val database =
            Room.inMemoryDatabaseBuilder(
                    InstrumentationRegistry.getInstrumentation().targetContext,
                    OfflineDatabase::class.java,
                )
                .setQueryCallback(
                    RoomDatabase.QueryCallback { sql, _ ->
                        val query = sql.trimStart()
                        if (
                            (query.startsWith("SELECT", true) || query.startsWith("WITH", true)) &&
                                listOf("offline_profiles", "offline_catalog", "offline_states")
                                    .any {
                                        it in query
                                    }
                        )
                            reads.incrementAndGet()
                    },
                    Executor(Runnable::run),
                )
                .build()
        try {
            val catalog =
                OfflineCatalogRepository(database) { _, _, _, _ ->
                    error("Offline page must not make network requests")
                }
            block(database.offline(), catalog, reads)
        } finally {
            database.close()
        }
    }

    private fun profile(id: String = "profile") =
        OfflineProfile(id, "server", id, "https://example.invalid", id)

    private fun row(
        id: String,
        type: String,
        name: String,
        library: String,
        parent: String? = null,
        episode: Int = 0,
        seriesName: String? = null,
        owner: String = "profile",
    ) =
        offlineCatalogItem(
            owner,
            JSONObject()
                .put("id", id)
                .put("type", type)
                .put("libraryId", library)
                .put("parentId", parent)
                .put("seasonNumber", 1)
                .put("episodeNumber", episode)
                .put("seriesName", seriesName)
                .put("metadata", JSONObject().put("title", name)),
        )

    private fun asset(id: String, owner: String = "profile") =
        OfflineAsset(
            profile = owner,
            id = "asset-$id",
            item = id,
            quality = "original",
            sourceId = "source-$id",
            sourceRevision = "revision",
            size = 16,
            sha256 = "digest",
            mimeType = "video/mp4",
            descriptor = "{}",
            relativePath = "$owner/$id.mp4",
            state = "complete",
        )
}
