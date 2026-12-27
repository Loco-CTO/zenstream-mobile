package com.zenstream.zenstreammobile.offline

import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineAccountTransferTest {
    @Test
    fun rollsBackAndRecoversVerifiedFilesAcrossDatabaseReopen() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "offline-transfer-${UUID.randomUUID()}"
        val root = File(context.cacheDir, name)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        fun open() =
            Room.databaseBuilder(context, OfflineDatabase::class.java, name)
                .addCallback(OfflineDatabase.accountStageCallback)
                .build()
        var database = open()
        try {
            val server = "installation"
            val url = "https://example.invalid"
            val source = OfflineProfile.identity(server, "source")
            val destination = OfflineProfile.identity(server, "destination")
            val storage = OfflineStorage(database, root, scope)
            val dao = database.offline()
            dao.putProfile(OfflineProfile(source, server, "source", url, "Old", locked = true))
            dao.putProfile(OfflineProfile(destination, server, "destination", url, "New"))
            val sourceBytes = "source variant"
            val destinationBytes = "destination variant"
            val sourceId = "a".repeat(64)
            val destinationId = "b".repeat(64)
            suspend fun createAsset(profile: String, id: String, content: String): OfflineAsset {
                val relative = storage.paths.relative(profile, id)
                val file = storage.paths.resolve(relative)
                file.parentFile!!.mkdirs()
                file.writeText(content)
                return OfflineAsset(
                        profile,
                        id,
                        "track",
                        "quality",
                        "representation",
                        "revision",
                        file.length(),
                        sha256(file),
                        "audio/mpeg",
                        "{}",
                        relative,
                        "complete",
                    )
                    .also { dao.putAsset(it) }
            }
            val first = createAsset(source, sourceId, sourceBytes)
            val second = createAsset(destination, destinationId, destinationBytes)
            dao.putReference(
                OfflineAssetReference(destination, "existing-selection", destinationId)
            )
            val sourcePath = storage.paths.resolve(first.relativePath)
            val importedPath = storage.paths.resolve(storage.paths.relative(destination, sourceId))
            dao.putItems(
                listOf(
                    OfflineCatalogItem(
                        source,
                        "track",
                        "library",
                        null,
                        "track",
                        "Song",
                        payload = """{"userState":{"played":true}}""",
                    )
                )
            )
            dao.putState(OfflineUserState(source, "track", overlay = """{"played":true}"""))
            dao.putSelection(
                OfflineSelection(
                    source,
                    "selection",
                    "track",
                    "catalog",
                    "Song",
                    "{}",
                    state = "complete",
                )
            )
            dao.putMembers(listOf(OfflineMember(source, "selection", "track", 0)))
            dao.putReference(OfflineAssetReference(source, "selection", sourceId))
            val supplementPath = storage.paths.relative(source, sourceId, "lyrics")
            storage.paths.resolve(supplementPath).writeText("saved lyrics")
            dao.putSupplements(
                listOf(OfflineSupplement(source, sourceId, "lyrics", supplementPath, "v1", "{}"))
            )
            val plan =
                VerifiedOfflineAccountTransfer(
                    "operation",
                    "review",
                    server,
                    url,
                    "source",
                    "destination",
                    "device",
                    0,
                    0,
                    setOf("track"),
                    setOf("selection"),
                    listOf(
                        ReviewedOfflineTransferAsset(
                            sourceId,
                            "track",
                            first.sha256,
                            mapOf(destinationId to second.sha256),
                        )
                    ),
                    stageId = "stage",
                )

            val unreviewed =
                plan.copy(
                    assets = listOf(plan.assets.single().copy(destinationAssets = emptyMap()))
                )
            val collision = runCatching { storage.recoverAccountTransfer(unreviewed) {} }
            assertTrue(collision.isFailure)
            assertFalse(importedPath.exists())
            dao.insertOperation(
                OfflineOperation(
                    source,
                    1,
                    "pending-operation",
                    "track",
                    "checkpoint",
                    0L,
                    false,
                    0L,
                    0L,
                    0L,
                    "{}",
                )
            )
            val pending = runCatching { storage.recoverAccountTransfer(plan) {} }
            assertTrue(pending.isFailure)
            assertEquals("pending-operation", dao.operations(source, 1).single().id)
            assertTrue(dao.operations(destination, 1).isEmpty())
            assertFalse(importedPath.exists())
            dao.deleteAllOperations(source)

            dao.insertAccountStage(
                OfflineAccountStage(
                    plan.operationId,
                    source,
                    destination,
                    server,
                    plan.deviceId,
                    requireNotNull(plan.stageId),
                    "0".repeat(64),
                    "1".repeat(64),
                    "{}",
                )
            )
            for (profile in listOf(source, destination)) {
                assertTrue(
                    runCatching { dao.deleteAsset(profile, sourceId) }.isSuccess ==
                        (profile == destination)
                )
                assertTrue(
                    runCatching {
                            dao.insertOperation(
                                OfflineOperation(
                                    profile,
                                    1,
                                    "late",
                                    "track",
                                    "checkpoint",
                                    0L,
                                    false,
                                    0L,
                                    0L,
                                    0L,
                                    "{}",
                                )
                            )
                        }
                        .exceptionOrNull() is SQLiteConstraintException
                )
            }
            database.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER fail_receipt BEFORE INSERT ON offline_account_transfer_receipts BEGIN SELECT RAISE(ABORT, 'injected failure'); END"
            )
            val interrupted = runCatching { storage.recoverAccountTransfer(plan) {} }
            val failure =
                requireNotNull(interrupted.exceptionOrNull()) {
                    "Recovery committed despite the injected receipt-write failure."
                }
            if (
                failure !is SQLiteConstraintException ||
                    failure.message?.contains("injected failure") != true
            ) {
                throw AssertionError(
                    "Recovery failed before the injected receipt-write failure.",
                    failure,
                )
            }
            assertNull(dao.accountTransferReceipt(plan.operationId))
            assertNotNull(dao.accountStage(plan.operationId))
            assertNotNull(dao.asset(source, sourceId))
            assertNull(dao.asset(destination, sourceId))
            assertEquals(sourceBytes, sourcePath.readText())
            assertEquals(sourceBytes, importedPath.readText())

            database.close()
            database = open()
            database.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_receipt")
            val resumed = OfflineStorage(database, root, scope)
            assertTrue(resumed.recoverAccountTransfer(plan) {})
            assertNull(database.offline().asset(source, sourceId))
            assertNull(database.offline().accountStage(plan.operationId))
            assertTrue(database.offline().isRetiredProfile(source))
            assertEquals(
                "selection",
                database.offline().assetSelections(destination, sourceId).single(),
            )
            resumed.acquireVerified(destination, sourceId).use {
                assertEquals(sourceBytes, it.file.readText())
            }
            resumed.acquireVerified(destination, destinationId).use {
                assertEquals(destinationBytes, it.file.readText())
            }
            val lyrics = database.offline().supplements(destination, sourceId).single()
            assertEquals("saved lyrics", resumed.paths.resolve(lyrics.relativePath).readText())
            assertNull(database.offline().state(destination, "track"))
            val imported = requireNotNull(database.offline().item(destination, "track"))
            assertFalse(JSONObject(imported.payload).has("userState"))
            assertTrue(runCatching { resumed.acquireVerified(source, sourceId) }.isFailure)

            scope.coroutineContext[Job]?.children?.forEach { it.join() }
            database.close()
            database = open()
            val reopened = OfflineStorage(database, root, scope)
            assertFalse(reopened.recoverAccountTransfer(plan) {})
            assertTrue(
                runCatching { reopened.recoverAccountTransfer(plan.copy(deviceId = "other")) {} }
                    .isFailure
            )
            assertEquals(2, database.offline().playable(destination, "track").size)
            assertEquals(sourceBytes, sourcePath.readText())
        } finally {
            scope.cancel()
            database.close()
            context.deleteDatabase(name)
            root.deleteRecursively()
        }
    }
}
