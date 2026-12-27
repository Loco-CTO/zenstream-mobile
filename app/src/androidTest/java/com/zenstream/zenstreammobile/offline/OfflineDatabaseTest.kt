package com.zenstream.zenstreammobile.offline

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class OfflineDatabaseTest {
    @Test
    fun transactionsAndAccountIsolationSurviveReopen() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "offline-schema-test.db"
        context.deleteDatabase(name)
        fun open() = Room.databaseBuilder(context, OfflineDatabase::class.java, name).build()
        var db = open()
        try {
            db.offline()
                .putProfile(OfflineProfile("p", "s", "a", "https://example.invalid", "Local"))
            db.offline().putState(OfflineUserState("p", "item", overlay = "{\"played\":true}"))
            assertNull(db.offline().state("other-profile", "item"))
            try {
                db.withTransaction {
                    db.offline().putState(OfflineUserState("p", "rolled-back"))
                    error("rollback")
                }
            } catch (_: IllegalStateException) {}
            assertNull(db.offline().state("p", "rolled-back"))
            db.close()
            db = open()
            assertEquals("{\"played\":true}", db.offline().state("p", "item")?.overlay)
            assertEquals(1L, db.offline().profile("p")?.nextSequence)
            assertEquals(10, db.openHelper.readableDatabase.version)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun offlineNameSearch() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, OfflineDatabase::class.java).build()
        try {
            val dao = db.offline()
            for (profile in listOf("p", "other")) {
                for ((id, name) in
                    listOf("Édith", "ＡＢＣ", "50%", "x_y", "a!b", "plain").withIndex()) {
                    val key = "$profile-$id"
                    dao.putItems(
                        listOf(
                            OfflineCatalogItem(
                                profile,
                                key,
                                "music",
                                "album",
                                "track",
                                name,
                                payload = "{}",
                            ),
                            OfflineCatalogItem(
                                profile,
                                "group-$key",
                                "music",
                                null,
                                "artist",
                                name,
                                payload = "{}",
                            ),
                        )
                    )
                    dao.putAsset(
                        OfflineAsset(
                            profile,
                            key,
                            key,
                            "q",
                            "s",
                            "r",
                            1,
                            "",
                            "",
                            "{}",
                            key,
                            "complete",
                        )
                    )
                }
            }
            val misses = mutableListOf<String>()
            for ((id, term) in
                listOf(
                    0 to "ÉDITH",
                    0 to "édith",
                    1 to "ABC",
                    2 to "%",
                    3 to "_",
                    4 to "!",
                    2 to "％",
                    3 to "＿",
                    4 to "！",
                )) {
                val q = searchPattern(term)
                fun check(path: String, rows: List<OfflineCatalogItem>, prefix: String = "") {
                    if (rows.map { it.id } != listOf("${prefix}p-$id"))
                        misses.add("$path $term: ${rows.map { it.id }}")
                }
                check("Catalog", dao.search("p", "track", q, 20, 0))
                check("Search", dao.browse("p", "music", q, 20, 0))
                check("Downloads", dao.searchDownloadsByLibrary("p", "music", q, 20, 0))
                check("Album", dao.downloadChildren("p", "album", "release", q, 20, 0))
                check("Tracks", dao.knownTracks("p", q, 20, 0))
                check("Groups", dao.knownMusicGroups("p", q, 20, 0), "group-")
            }
            assertTrue(misses.toString(), misses.isEmpty())
        } finally {
            db.close()
        }
    }
}
