package com.zenstream.zenstreammobile.offline

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.zenstream.zenstreammobile.model.AuthSession
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class OfflineCollectionRefreshTest {
    @Test
    fun existingSeriesResumesPagingAndQueuesOnlyNewMembersWithSavedQuality() = runBlocking {
        withDatabase { db ->
            val dao = db.offline()
            seedSelection(dao, "series", "series", "old-episode", "episode")
            var creates = 0
            var deletions = 0
            var currentTime = 3_600_000L
            val request: OfflineRequest = { _, path, method, body ->
                when (method) {
                    "POST" -> {
                        assertEquals("series", body?.getString("itemId"))
                        creates++
                        JSONObject().put("id", "snapshot-$creates")
                    }
                    "DELETE" -> {
                        deletions++
                        JSONObject()
                    }
                    else ->
                        page(
                            id = "snapshot-$creates",
                            items =
                                if (path.endsWith("offset=0")) listOf("old-episode", "new-episode")
                                else listOf("another-episode"),
                            type = "episode",
                            parent = "series",
                            count = 3,
                            next = if (path.endsWith("offset=0")) 2 else null,
                        )
                }
            }
            val catalog = OfflineCatalogRepository(db, request)
            fun refresh() = OfflineCollectionRefresh(catalog, request) { currentTime }

            assertTrue(refresh().refresh(PROFILE, session))
            assertTrue(refresh().refresh(PROFILE, session))
            assertEquals(2, dao.selection(PROFILE, SELECTION)?.itemCount)
            assertEquals(OfflineDownloadStatus("series", true, true), rootStatus(dao, "series"))
            assertFalse(refresh().refresh(PROFILE, session))
            assertEquals(3, dao.selection(PROFILE, SELECTION)?.itemCount)

            val queued = dao.pendingTransfers(PROFILE, currentTime, 10, backgroundOnly = true)
            assertEquals(setOf("new-episode", "another-episode"), queued.map { it.item }.toSet())
            assertEquals(2, dao.backgroundTransferQueue(PROFILE).count)
            for (transfer in queued) {
                assertEquals(SELECTION, transfer.selection)
                val options = JSONObject(transfer.options)
                assertEquals("video-720p", options.getString("profile"))
                assertEquals("snapshot-1", options.getString(COLLECTION_SELECTION_ID))
                dao.putAsset(savedAsset(transfer.item))
                dao.putTransfer(transfer.copy(state = "complete"))
            }
            assertEquals(OfflineDownloadStatus("series", true), rootStatus(dao, "series"))
            assertFalse(refresh().refresh(PROFILE, session))
            assertEquals(1, creates)

            currentTime += 16 * 60_000L
            assertTrue(refresh().refresh(PROFILE, session))
            assertTrue(refresh().refresh(PROFILE, session))
            assertFalse(refresh().refresh(PROFILE, session))
            assertEquals(0, dao.backgroundTransferQueue(PROFILE).count)
            assertEquals(3, dao.selection(PROFILE, SELECTION)?.itemCount)
            assertEquals(1, deletions)
        }
    }

    @Test
    fun creditedArtistAddsNewTracksAndRespectsRemovedMembers() = runBlocking {
        withDatabase { db ->
            val dao = db.offline()
            seedSelection(dao, "artist", "artist", "old-track", "track")
            val original = requireNotNull(dao.selection(PROFILE, SELECTION))
            val options =
                JSONObject(original.options)
                    .put(COLLECTION_REMOVED_ITEMS, JSONArray().put("removed-track"))
            dao.putSelection(original.copy(options = options.toString()))
            val request: OfflineRequest = { _, _, method, _ ->
                if (method == "POST") JSONObject().put("id", "artist-snapshot")
                else
                    page(
                        id = "artist-snapshot",
                        items = listOf("old-track", "removed-track", "new-credit"),
                        type = "track",
                        parent = "other-artist",
                        count = 3,
                    )
            }
            val refresh =
                OfflineCollectionRefresh(OfflineCatalogRepository(db, request), request) {
                    3_600_000L
                }
            assertTrue(refresh.refresh(PROFILE, session))
            assertFalse(refresh.refresh(PROFILE, session))
            assertEquals(
                listOf("new-credit"),
                dao.pendingTransfers(PROFILE, 3_600_000L, 10, backgroundOnly = true).map {
                    it.item
                },
            )
            assertEquals("other-artist", dao.item(PROFILE, "new-credit")?.parentId)
            assertNull(dao.member(PROFILE, SELECTION, "removed-track"))
            assertTrue(rootStatus(dao, "artist").isPartial)
        }
    }

    @Test
    fun removingCollectionDuringRefreshPreventsQueuedMembers() = runBlocking {
        withDatabase { db ->
            val dao = db.offline()
            seedSelection(dao, "series", "series", "old-episode", "episode")
            val request: OfflineRequest = { _, _, method, _ ->
                if (method == "POST") JSONObject().put("id", "removed-snapshot")
                else {
                    val selection = requireNotNull(dao.selection(PROFILE, SELECTION))
                    dao.putSelection(selection.copy(state = "removal_pending"))
                    page("removed-snapshot", listOf("late-episode"), "episode", "series", 1)
                }
            }
            val refresh =
                OfflineCollectionRefresh(OfflineCatalogRepository(db, request), request) {
                    3_600_000L
                }
            assertTrue(refresh.refresh(PROFILE, session))
            refresh.refresh(PROFILE, session)
            assertFalse(refresh.refresh(PROFILE, session))
            assertNull(dao.member(PROFILE, SELECTION, "late-episode"))
            assertEquals(0, dao.backgroundTransferQueue(PROFILE).count)
            assertEquals("removal_pending", dao.selection(PROFILE, SELECTION)?.state)
        }
    }

    private suspend fun withDatabase(block: suspend (OfflineDatabase) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, OfflineDatabase::class.java).build()
        try {
            db.offline()
                .putProfile(
                    OfflineProfile(
                        PROFILE,
                        "server",
                        session.userId,
                        session.serverUrl,
                        session.username,
                    )
                )
            block(db)
        } finally {
            db.close()
        }
    }

    private suspend fun seedSelection(
        dao: OfflineDao,
        root: String,
        rootType: String,
        saved: String,
        leafType: String,
    ) {
        dao.putItems(
            listOf(
                offlineCatalogItem(PROFILE, item(root, rootType)),
                offlineCatalogItem(
                    PROFILE,
                    item(saved, leafType, if (rootType == "series") root else "other-artist"),
                ),
            )
        )
        dao.putSelection(
            OfflineSelection(
                PROFILE,
                SELECTION,
                root,
                "catalog",
                root,
                "{\"profile\":\"video-720p\"}",
                state = "queued",
                cursor = 1,
                itemCount = 1,
            )
        )
        dao.putMembers(listOf(OfflineMember(PROFILE, SELECTION, saved, 0)))
        dao.putAsset(savedAsset(saved))
    }

    private suspend fun rootStatus(dao: OfflineDao, root: String) =
        dao.observeDownloadStatuses(PROFILE, session.userId, session.serverUrl).first().single {
            it.id == root
        }

    private fun savedAsset(item: String) =
        OfflineAsset(
            PROFILE,
            "asset-$item",
            item,
            "video-720p",
            "source",
            "revision",
            1,
            "digest",
            "video/mp4",
            "{}",
            "path",
            state = "complete",
        )

    private fun page(
        id: String,
        items: List<String>,
        type: String,
        parent: String,
        count: Int,
        next: Int? = null,
    ) =
        JSONObject()
            .put("id", id)
            .put("state", "ready")
            .put("itemCount", count)
            .put("items", JSONArray(items.map { item(it, type, parent) }))
            .put("nextOffset", next ?: JSONObject.NULL)

    private fun item(id: String, type: String, parent: String? = null) =
        JSONObject().put("id", id).put("type", type).put("name", id).put("parentId", parent)

    private companion object {
        const val PROFILE = "profile"
        const val SELECTION = "selection"
        val session = AuthSession("https://example.test", "token", "user", "User")
    }
}
