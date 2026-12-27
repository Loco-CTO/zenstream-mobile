package com.zenstream.zenstreammobile.offline

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import java.security.MessageDigest

/** Credentials and signed playback/transfer URLs never belong in this database. */
@Entity(
    tableName = "offline_profiles",
    indices = [Index(value = ["serverInstance", "account"], unique = true)],
)
data class OfflineProfile(
    @PrimaryKey val id: String,
    val serverInstance: String,
    val account: String,
    val serverUrl: String,
    val displayName: String,
    val locked: Boolean = false,
    val nextSequence: Long = 1,
    val acknowledgedSequence: Long = 0,
    val historyEpoch: Long = 0,
    val privacyEpoch: Long = 0,
    val historyEnabled: Boolean = true,
    val anchorServerMs: Long = 0,
    val anchorElapsedMs: Long = 0,
    val anchorBoot: Long = -1,
    val deletePending: Boolean = false,
) {
    companion object {
        fun identity(serverInstance: String, account: String): String =
            MessageDigest.getInstance("SHA-256")
                .digest("$serverInstance\u0000$account".toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }
}

@Entity(
    tableName = "offline_catalog",
    primaryKeys = ["profile", "id"],
    indices = [Index(value = ["profile", "parentId"]), Index(value = ["profile", "type", "name"])],
)
data class OfflineCatalogItem(
    val profile: String,
    val id: String,
    val libraryId: String?,
    val parentId: String?,
    val type: String,
    val name: String,
    val season: Int = 0,
    val episode: Int = 0,
    val episodeEnd: Int = 0,
    val disc: Int = 0,
    val track: Int = 0,
    val payload: String,
    val presentationRevision: String = "",
    val unavailable: Boolean = false,
    val newSourceAvailable: Boolean = false,
) {
    @ColumnInfo(defaultValue = "''") var searchName: String = offlineSearchName(name)
}

@Entity(tableName = "offline_libraries", primaryKeys = ["profile", "id"])
data class OfflineLibraryName(
    val profile: String,
    val id: String,
    val name: String,
    val type: String?,
)

data class OfflineDownloadLibrary(
    val id: String,
    val name: String,
    val type: String?,
)

@Entity(tableName = "offline_selections", primaryKeys = ["profile", "id"])
data class OfflineSelection(
    val profile: String,
    val id: String,
    val rootId: String,
    val kind: String,
    val title: String,
    val options: String,
    val state: String = "enumerating",
    val cursor: Int = 0,
    val itemCount: Int = 0,
    val error: String? = null,
)

@Entity(
    tableName = "offline_members",
    primaryKeys = ["profile", "selection", "item"],
    indices = [Index(value = ["profile", "item"])],
)
data class OfflineMember(
    val profile: String,
    val selection: String,
    val item: String,
    val ordinal: Int,
)

@Entity(
    tableName = "offline_assets",
    primaryKeys = ["profile", "id"],
    indices = [Index(value = ["profile", "item"])],
)
data class OfflineAsset(
    val profile: String,
    val id: String,
    val item: String,
    val quality: String,
    val sourceId: String,
    val sourceRevision: String,
    val size: Long,
    val sha256: String,
    val mimeType: String,
    val descriptor: String,
    val relativePath: String,
    val state: String = "staged",
    val verifiedAt: Long = 0,
    val locked: Boolean = false,
)

@Entity(
    tableName = "offline_asset_refs",
    primaryKeys = ["profile", "selection", "asset"],
    indices = [Index(value = ["profile", "asset"])],
)
data class OfflineAssetReference(val profile: String, val selection: String, val asset: String)

@Entity(
    tableName = "offline_transfers",
    primaryKeys = ["profile", "id"],
    indices =
        [
            Index(value = ["profile", "state", "priority"]),
            Index(value = ["profile", "selection", "state"]),
        ],
)
data class OfflineTransfer(
    val profile: String,
    val id: String,
    val selection: String,
    val item: String,
    val options: String,
    val state: String = "queued",
    val assetId: String? = null,
    val descriptor: String? = null,
    val bytes: Long = 0,
    val total: Long = 0,
    val etag: String? = null,
    val attempt: Int = 0,
    val nextAttemptMs: Long = 0,
    val priority: Int = 0,
    val error: String? = null,
    val reserved: Long = 0,
)

@Entity(tableName = "offline_supplements", primaryKeys = ["profile", "asset", "key"])
data class OfflineSupplement(
    val profile: String,
    val asset: String,
    val key: String,
    val relativePath: String,
    val revision: String,
    val descriptor: String,
)

@Entity(tableName = "offline_asset_maintenance", primaryKeys = ["profile", "asset"])
data class OfflineAssetMaintenance(
    val profile: String,
    val asset: String,
    val lastChecked: Long = 0,
    val lastSuccess: Long = 0,
    val nextAttempt: Long = 0,
    val attempts: Int = 0,
    val error: String? = null,
    val sourceStatus: String = "unchanged",
    val sourceRevision: String? = null,
)

@Entity(tableName = "offline_states", primaryKeys = ["profile", "target"])
data class OfflineUserState(
    val profile: String,
    val target: String,
    val canonical: String = "{}",
    val overlay: String = "{}",
    val revisions: String = "{}",
    val localOnlyResume: String? = null,
)

@Entity(
    tableName = "offline_playback_states",
    primaryKeys = ["profile", "target"],
    indices = [Index(value = ["profile", "played", "activityMs"])],
)
data class OfflinePlaybackState(
    val profile: String,
    val target: String,
    val positionSeconds: Double = 0.0,
    val durationSeconds: Double = 0.0,
    val played: Boolean = false,
    val activityMs: Long = 0,
    val previousEpisodeId: String? = null,
    val nextEpisodeId: String? = null,
)

@Entity(tableName = "offline_playlists", primaryKeys = ["profile", "id"])
data class OfflinePlaylist(
    val profile: String,
    val id: String,
    val metadata: String,
    val revision: String = "",
    val complete: Boolean = false,
    val expectedCount: Int = 0,
    val cursor: Int = 0,
    val deleted: Boolean = false,
)

@Entity(
    tableName = "offline_playlist_entries",
    primaryKeys = ["profile", "playlist", "track"],
    indices = [Index(value = ["profile", "playlist", "position"])],
)
data class OfflinePlaylistEntry(
    val profile: String,
    val playlist: String,
    val track: String,
    val entryId: String,
    val position: Int,
)

@Entity(
    tableName = "offline_operations",
    primaryKeys = ["profile", "sequence"],
    indices = [Index(value = ["id"], unique = true), Index(value = ["profile", "target"])],
)
data class OfflineOperation(
    val profile: String,
    val sequence: Long,
    val id: String,
    val target: String,
    val kind: String,
    val activityMs: Long,
    val clockTrusted: Boolean,
    val baseRevision: Long,
    val historyEpoch: Long,
    val privacyEpoch: Long,
    val payload: String,
    val inFlight: Boolean = false,
)

@Entity(tableName = "offline_audio_queues")
data class OfflineAudioQueue(
    @PrimaryKey val profile: String,
    val payload: String,
    val updatedAt: Long,
)

@Entity(
    tableName = "offline_account_transfer_receipts",
    indices = [Index(value = ["sourceProfile"], unique = true)],
)
data class OfflineAccountTransferReceipt(
    @PrimaryKey val operationId: String,
    val sourceProfile: String,
    val destinationProfile: String,
    val deviceId: String,
    val reviewId: String,
)

@Entity(tableName = "offline_account_sync_receipts")
data class OfflineAccountSyncReceipt(
    @PrimaryKey val profile: String,
    val sequence: Long,
    val operationId: String,
)

@Entity(tableName = "offline_account_stages")
data class OfflineAccountStage(
    @PrimaryKey val operationId: String,
    val sourceProfile: String,
    val destinationProfile: String,
    val serverInstance: String,
    val deviceId: String,
    val stageId: String,
    val secret: String,
    val digest: String,
    val inventory: String,
    val sourceConfirmed: Boolean = false,
    val destinationConfirmed: Boolean = false,
)

private fun createAccountStageGuards(db: SupportSQLiteDatabase) {
    for (table in
        listOf(
            "offline_operations",
            "offline_assets",
            "offline_asset_refs",
            "offline_selections",
            "offline_members",
            "offline_supplements",
            "offline_transfers",
        )) {
        for (action in listOf("INSERT", "UPDATE", "DELETE")) {
            val sides =
                when (action) {
                    "INSERT" -> "NEW.profile"
                    "DELETE" -> "OLD.profile"
                    else -> "OLD.profile, NEW.profile"
                }
            db.execSQL(
                "CREATE TRIGGER IF NOT EXISTS ${table}_account_stage_${action.lowercase()} " +
                    "BEFORE $action ON $table WHEN EXISTS(" +
                    "SELECT 1 FROM offline_account_stages WHERE sourceProfile IN ($sides) " +
                    "OR destinationProfile IN ($sides)) " +
                    "BEGIN SELECT RAISE(ABORT,'Offline account transfer is staged'); END"
            )
        }
    }
}

@Database(
    entities =
        [
            OfflineProfile::class,
            OfflineCatalogItem::class,
            OfflineLibraryName::class,
            OfflineSelection::class,
            OfflineMember::class,
            OfflineAsset::class,
            OfflineAssetReference::class,
            OfflineTransfer::class,
            OfflineSupplement::class,
            OfflineAssetMaintenance::class,
            OfflineUserState::class,
            OfflinePlaybackState::class,
            OfflinePlaylist::class,
            OfflinePlaylistEntry::class,
            OfflineOperation::class,
            OfflineAudioQueue::class,
            OfflineAccountTransferReceipt::class,
            OfflineAccountSyncReceipt::class,
            OfflineAccountStage::class,
        ],
    version = 10,
    exportSchema = true,
)
abstract class OfflineDatabase : RoomDatabase() {
    abstract fun offline(): OfflineDao

    companion object {
        val MIGRATION_1_2 =
            object : Migration(1, 2) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS index_offline_transfers_profile_selection_state ON offline_transfers(profile,selection,state)"
                    )
                }
            }
        val MIGRATION_2_3 =
            object : Migration(2, 3) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS offline_audio_queues (profile TEXT NOT NULL, payload TEXT NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(profile))"
                    )
                }
            }
        val MIGRATION_3_4 =
            object : Migration(3, 4) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS offline_playback_states (profile TEXT NOT NULL, target TEXT NOT NULL, positionSeconds REAL NOT NULL, durationSeconds REAL NOT NULL, played INTEGER NOT NULL, activityMs INTEGER NOT NULL, previousEpisodeId TEXT, nextEpisodeId TEXT, PRIMARY KEY(profile, target))"
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS index_offline_playback_states_profile_played_activityMs ON offline_playback_states(profile, played, activityMs)"
                    )
                }
            }
        val MIGRATION_4_5 =
            object : Migration(4, 5) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "ALTER TABLE offline_profiles ADD COLUMN deletePending INTEGER NOT NULL DEFAULT 0"
                    )
                }
            }
        val MIGRATION_5_6 =
            object : Migration(5, 6) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS offline_libraries (profile TEXT NOT NULL, id TEXT NOT NULL, name TEXT NOT NULL, type TEXT, PRIMARY KEY(profile, id))"
                    )
                }
            }
        @Volatile private var instance: OfflineDatabase? = null

        val MIGRATION_6_7 =
            object : Migration(6, 7) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS offline_asset_maintenance (profile TEXT NOT NULL, asset TEXT NOT NULL, lastChecked INTEGER NOT NULL, lastSuccess INTEGER NOT NULL, nextAttempt INTEGER NOT NULL, attempts INTEGER NOT NULL, error TEXT, sourceStatus TEXT NOT NULL, sourceRevision TEXT, PRIMARY KEY(profile, asset))"
                    )
                }
            }

        val MIGRATION_7_8 =
            object : Migration(7, 8) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "ALTER TABLE offline_catalog ADD COLUMN searchName TEXT NOT NULL DEFAULT ''"
                    )
                    // Close each page before updating it. Catalog payloads can be large.
                    db.compileStatement("UPDATE offline_catalog SET searchName=? WHERE rowid=?")
                        .use { update ->
                            var after = 0L
                            while (true) {
                                val page = buildList {
                                    db.query(
                                            "SELECT rowid,name FROM offline_catalog WHERE rowid>? ORDER BY rowid LIMIT 256",
                                            arrayOf(after),
                                        )
                                        .use { rows ->
                                            while (rows.moveToNext()) add(
                                                rows.getLong(0) to rows.getString(1)
                                            )
                                        }
                                }
                                if (page.isEmpty()) break
                                for ((row, name) in page) {
                                    update.bindString(1, offlineSearchName(name))
                                    update.bindLong(2, row)
                                    update.executeUpdateDelete()
                                }
                                after = page.last().first
                            }
                        }
                }
            }

        val MIGRATION_8_9 =
            object : Migration(8, 9) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE offline_account_transfer_receipts (operationId TEXT NOT NULL, sourceProfile TEXT NOT NULL, destinationProfile TEXT NOT NULL, deviceId TEXT NOT NULL, reviewId TEXT NOT NULL, PRIMARY KEY(operationId))"
                    )
                    db.execSQL(
                        "CREATE UNIQUE INDEX index_offline_account_transfer_receipts_sourceProfile ON offline_account_transfer_receipts(sourceProfile)"
                    )
                }
            }

        val MIGRATION_9_10 =
            object : Migration(9, 10) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE offline_account_sync_receipts (profile TEXT NOT NULL, sequence INTEGER NOT NULL, operationId TEXT NOT NULL, PRIMARY KEY(profile))"
                    )
                    db.execSQL(
                        "CREATE TABLE offline_account_stages (operationId TEXT NOT NULL, sourceProfile TEXT NOT NULL, destinationProfile TEXT NOT NULL, serverInstance TEXT NOT NULL, deviceId TEXT NOT NULL, stageId TEXT NOT NULL, secret TEXT NOT NULL, digest TEXT NOT NULL, inventory TEXT NOT NULL, sourceConfirmed INTEGER NOT NULL, destinationConfirmed INTEGER NOT NULL, PRIMARY KEY(operationId))"
                    )
                    createAccountStageGuards(db)
                }
            }

        internal val accountStageCallback =
            object : RoomDatabase.Callback() {
                override fun onCreate(db: SupportSQLiteDatabase) = createAccountStageGuards(db)
            }

        fun get(context: Context): OfflineDatabase =
            instance
                ?: synchronized(this) {
                    instance
                        ?: Room.databaseBuilder(
                                context.applicationContext,
                                OfflineDatabase::class.java,
                                "offline.db",
                            )
                            .addMigrations(
                                MIGRATION_1_2,
                                MIGRATION_2_3,
                                MIGRATION_3_4,
                                MIGRATION_4_5,
                                MIGRATION_5_6,
                                MIGRATION_6_7,
                                MIGRATION_7_8,
                                MIGRATION_8_9,
                                MIGRATION_9_10,
                            )
                            .addCallback(accountStageCallback)
                            .build()
                            .also { instance = it }
                }
    }
}
