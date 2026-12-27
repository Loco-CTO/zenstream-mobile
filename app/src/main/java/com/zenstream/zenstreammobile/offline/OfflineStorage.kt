package com.zenstream.zenstreammobile.offline

import android.os.StatFs
import androidx.room.withTransaction
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal const val OFFLINE_FREE_RESERVE = 1073741824L

internal fun fitsOfflineBudget(
    free: Long,
    reserved: Long,
    requested: Long,
    used: Long,
    limit: Long?,
): Boolean {
    if (free < 0 || reserved < 0 || requested < 0 || used < 0) return false
    val available = (free - OFFLINE_FREE_RESERVE).coerceAtLeast(0)
    if (reserved > available || requested > available - reserved) return false
    if (limit != null) {
        if (used > limit || reserved > limit - used || requested > limit - used - reserved)
            return false
    }
    return true
}

class OfflinePaths(val root: File) {
    private val identity = Regex("[a-f0-9]{64}")

    fun relative(profile: String, asset: String, extension: String = "media"): String {
        require(identity.matches(profile) && identity.matches(asset))
        require(Regex("[a-z0-9.-]+").matches(extension) && !extension.contains(".."))
        return "$profile/${asset.take(2)}/$asset.$extension"
    }

    fun resolve(relative: String): File {
        val parts = relative.split("/")
        require(
            parts.size == 3 &&
                identity.matches(parts[0]) &&
                Regex("[a-f0-9]{2}").matches(parts[1]) &&
                Regex("[a-f0-9]{64}\\.[a-z0-9.-]+").matches(parts[2]) &&
                parts[2].startsWith(parts[1]) &&
                !parts[2].contains("..")
        )
        val result = File(root, relative).canonicalFile
        require(result.path.startsWith(root.canonicalPath + File.separator))
        return result
    }
}

internal suspend fun sha256(file: File): String =
    withContext(Dispatchers.IO) {
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = ByteArray(1024 * 1024)
        file.inputStream().use { input ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(bytes)
                if (count < 0) break
                digest.update(bytes, 0, count)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }

class OfflineFileLease internal constructor(val file: File, private val release: () -> Unit) :
    Closeable {
    private val closed = AtomicBoolean(false)

    override fun close() {
        if (closed.compareAndSet(false, true)) release()
    }
}

class OfflineStorage(
    private val database: OfflineDatabase,
    root: File,
    private val scope: CoroutineScope,
    private val freeBytes: () -> Long = { StatFs(root.absolutePath).availableBytes },
    private val limitBytes: () -> Long? = { null },
) {
    val paths = OfflinePaths(root)
    private val dao = database.offline()
    private val mutex = Mutex()
    private val leases = ConcurrentHashMap<String, Int>()
    private val supplementLeases = ConcurrentHashMap<String, Int>()

    suspend fun canStoreSupplement(profile: String, bytes: Long): Boolean = mutex.withLock {
        fitsOfflineBudget(
            freeBytes(),
            dao.reservedBytes(),
            bytes,
            dao.totalAssetBytes() + dao.totalPartialBytes(),
            limitBytes(),
        )
    }

    suspend fun deleteSupplementWhenUnused(profile: String, relative: String) = mutex.withLock {
        if (
            (supplementLeases[relative] ?: 0) == 0 && dao.fileReferences(profile, relative, "") == 0
        ) {
            paths.resolve(relative).let { if (it.exists()) it.delete() }
        }
    }

    suspend fun leaseSupplements(
        profile: String,
        asset: String,
    ): Pair<List<LocalSupplement>, Closeable> = mutex.withLock {
        val records = dao.supplements(profile, asset)
        val rows = records.mapNotNull { row ->
            val file = paths.resolve(row.relativePath)
            if (!file.isFile) null
            else {
                supplementLeases.compute(row.relativePath) { _, value -> (value ?: 0) + 1 }
                LocalSupplement(row.key, file, JSONObject(row.descriptor))
            }
        }
        val closed = AtomicBoolean(false)
        rows to
            Closeable {
                if (closed.compareAndSet(false, true))
                    rows.forEach { row ->
                        val relative = records.first { it.key == row.key }.relativePath
                        supplementLeases.compute(relative) { _, count ->
                            ((count ?: 1) - 1).takeIf { it > 0 }
                        }
                        scope.launch {
                            runCatching { deleteSupplementWhenUnused(profile, relative) }
                        }
                    }
            }
    }

    internal fun leaseCount(profile: String, assetId: String): Int =
        leases["$profile:$assetId"] ?: 0

    internal suspend fun <T> withAccountStaging(block: suspend () -> T): T = mutex.withLock {
        block()
    }

    init {
        check(root.isDirectory || root.mkdirs()) { "Download storage is unavailable." }
    }

    internal suspend fun recoverAccountTransfer(
        plan: VerifiedOfflineAccountTransfer,
        requireDestinationSession: suspend () -> Unit,
    ): Boolean =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                OfflineAccountTransfer(database, paths)
                    .recover(
                        plan,
                        requireDestinationSession,
                        { profile, asset ->
                            leaseCount(profile, asset) > 0 ||
                                dao.supplements(profile, asset).any {
                                    (supplementLeases[it.relativePath] ?: 0) > 0
                                }
                        },
                    )
            }
        }

    suspend fun reserve(profile: String, transferId: String, total: Long): OfflineTransfer =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                database.withTransaction {
                    val current = requireNotNull(dao.transfer(profile, transferId))
                    require(total >= current.bytes && total >= 0)
                    val remaining = total - current.bytes
                    val others = dao.reservedExcept(profile, transferId)
                    val used = dao.totalAssetBytes() + dao.totalPartialBytes()
                    if (!fitsOfflineBudget(freeBytes(), others, remaining, used, limitBytes())) {
                        throw IOException(
                            "Not enough download storage. Keep at least 1 GiB free or raise your download limit."
                        )
                    }
                    current.copy(total = total, reserved = remaining).also { dao.putTransfer(it) }
                }
            }
        }

    fun staging(profile: String, asset: String): File =
        paths.resolve(paths.relative(profile, asset, "media.part"))

    suspend fun publish(asset: OfflineAsset, transferId: String): OfflineAsset =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val transfer = requireNotNull(dao.transfer(asset.profile, transferId))
                check(transfer.state !in setOf("cancelled", "paused", "identity_paused")) {
                    "Download publication was cancelled."
                }
                val profile = requireNotNull(dao.profile(asset.profile))
                check(!profile.locked) { "Offline profile is locked." }
                val replacing = JSONObject(transfer.options).optString("replacesAssetId")
                if (replacing.isNotBlank()) {
                    check(
                        dao.asset(asset.profile, replacing)?.state == "complete" &&
                            dao.references(asset.profile, replacing) > 0
                    ) {
                        "The original download was removed."
                    }
                }
                val relative = paths.relative(asset.profile, asset.id)
                val target = paths.resolve(relative)
                val temporary = staging(asset.profile, asset.id)
                val existing = dao.asset(asset.profile, asset.id)
                if (
                    existing?.state == "complete" &&
                        existing.sha256 == asset.sha256 &&
                        target.isFile &&
                        target.length() == asset.size
                ) {
                    temporary.delete()
                    complete(existing, transfer)
                    return@withLock existing
                }
                check(
                    temporary.isFile &&
                        temporary.length() == asset.size &&
                        sha256(temporary) == asset.sha256
                ) {
                    "Downloaded media failed its integrity check."
                }
                FileOutputStream(temporary, true).use { it.fd.sync() }
                check(!target.exists() || (leases["${asset.profile}:${asset.id}"] ?: 0) == 0) {
                    "Stop playback before replacing this download."
                }
                val staged = asset.copy(relativePath = relative, state = "staged")
                dao.putAsset(staged)
                target.parentFile?.let { check(it.isDirectory || it.mkdirs()) }
                check(!target.exists() || target.delete()) { "Cannot replace incomplete download." }
                check(temporary.renameTo(target)) { "Cannot finalize downloaded media." }
                val completed =
                    staged.copy(
                        state = "complete",
                        verifiedAt = System.currentTimeMillis(),
                        descriptor =
                            JSONObject(staged.descriptor)
                                .put("localModifiedMs", target.lastModified())
                                .toString(),
                    )
                complete(completed, transfer)
                completed
            }
        }

    private suspend fun complete(asset: OfflineAsset, transfer: OfflineTransfer) {
        database.withTransaction {
            val latest = requireNotNull(dao.transfer(transfer.profile, transfer.id))
            check(dao.profile(asset.profile)?.locked == false)
            check(latest.state != "identity_paused")
            check(latest.state !in setOf("paused", "cancelled", "identity_paused")) {
                "Download was cancelled."
            }
            dao.putAsset(asset)
            val replacedId = JSONObject(latest.options).optString("replacesAssetId")
            check(replacedId != asset.id) { "The download is already up to date." }
            if (replacedId.isBlank()) {
                dao.putReference(OfflineAssetReference(asset.profile, transfer.selection, asset.id))
            } else {
                val previous = requireNotNull(dao.asset(asset.profile, replacedId))
                check(previous.state == "complete" && dao.references(asset.profile, replacedId) > 0)
                dao.assetSelections(asset.profile, replacedId).forEach { selection ->
                    if (dao.selection(asset.profile, selection)?.state != "removal_pending")
                        dao.putReference(OfflineAssetReference(asset.profile, selection, asset.id))
                }
                dao.removeAssetReferences(asset.profile, replacedId)
                dao.putAsset(previous.copy(state = "pending_delete"))
                dao.transfersForAsset(asset.profile, replacedId)
                    .filter { it.id != latest.id }
                    .forEach { old ->
                        if (old.state == "complete")
                            dao.putTransfer(
                                old.copy(
                                    assetId = asset.id,
                                    descriptor = asset.descriptor,
                                    bytes = asset.size,
                                    total = asset.size,
                                )
                            )
                    }
                dao.item(asset.profile, asset.item)?.let { item ->
                    val observed = dao.maintenance(asset.profile, replacedId)?.sourceRevision
                    dao.putItems(
                        listOf(
                            item.copy(
                                newSourceAvailable =
                                    observed != null && observed != asset.sourceRevision
                            )
                        )
                    )
                }
                scope.launch { prune(asset.profile, replacedId) }
            }
            dao.putTransfer(
                latest.copy(
                    state = "complete",
                    assetId = asset.id,
                    descriptor = asset.descriptor,
                    bytes = asset.size,
                    total = asset.size,
                    reserved = 0,
                    error = null,
                )
            )
        }
    }

    suspend fun adoptCompleted(
        profile: String,
        id: String,
        transferId: String,
        digest: String,
        preserveDownloadOptions: Boolean = false,
    ): Boolean =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val existing = dao.asset(profile, id) ?: return@withLock false
                require(existing.relativePath == paths.relative(profile, id))
                val target = paths.resolve(existing.relativePath)
                if (
                    existing.state !in setOf("complete", "pending_delete") ||
                        existing.locked ||
                        existing.sha256 != digest ||
                        !target.isFile ||
                        target.length() != existing.size
                )
                    return@withLock false
                check(dao.profile(profile)?.locked == false)
                val transfer = requireNotNull(dao.transfer(profile, transferId))
                val descriptor =
                    if (preserveDownloadOptions) existing.descriptor
                    else
                        JSONObject(existing.descriptor)
                            .put("downloadOptions", JSONObject(transfer.options))
                            .toString()
                complete(existing.copy(state = "complete", descriptor = descriptor), transfer)
                true
            }
        }

    suspend fun acquire(profile: String, assetId: String): OfflineFileLease =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                check(dao.profile(profile)?.locked == false) {
                    "Sign in to unlock these downloads."
                }
                val asset = requireNotNull(dao.asset(profile, assetId))
                check(asset.state == "complete" && !asset.locked)
                require(asset.relativePath == paths.relative(profile, assetId))
                val target = paths.resolve(asset.relativePath)
                check(target.isFile && target.length() == asset.size) {
                    "Saved media is missing or damaged. Retry its download."
                }
                val key = "$profile:$assetId"
                leases.compute(key) { _, count -> (count ?: 0) + 1 }
                OfflineFileLease(target) {
                    leases.compute(key) { _, count -> ((count ?: 1) - 1).takeIf { it > 0 } }
                    scope.launch { prune(profile, assetId) }
                }
            }
        }

    /** Publication hashes the file once; changed or legacy stat stamps require revalidation. */
    suspend fun acquireVerified(profile: String, assetId: String): OfflineFileLease {
        val lease = acquire(profile, assetId)
        try {
            return withContext(Dispatchers.IO) {
                val asset = requireNotNull(dao.asset(profile, assetId))
                val descriptor = JSONObject(asset.descriptor)
                val modified = lease.file.lastModified()
                if (
                    !descriptor.has("localModifiedMs") ||
                        descriptor.getLong("localModifiedMs") != modified
                ) {
                    val valid = sha256(lease.file) == asset.sha256
                    database.withTransaction {
                        val latest = dao.asset(profile, assetId)
                        if (
                            latest != null &&
                                latest.state == "complete" &&
                                latest.sha256 == asset.sha256
                        ) {
                            dao.putAsset(
                                if (valid)
                                    latest.copy(
                                        descriptor =
                                            JSONObject(latest.descriptor)
                                                .put("localModifiedMs", modified)
                                                .toString(),
                                        verifiedAt = System.currentTimeMillis(),
                                    )
                                else latest.copy(state = "corrupt")
                            )
                        }
                    }
                    check(valid) { "Saved media failed its integrity check." }
                }
                check(dao.profile(profile)?.locked == false)
                lease
            }
        } catch (error: Exception) {
            lease.close()
            throw error
        }
    }

    /** Remove saved media under a catalog item, including references from other selections. */
    suspend fun removeDownloadedItem(profile: String, root: String) =
        withContext(Dispatchers.IO) {
            database.withTransaction {
                for (selection in dao.selectionsUnder(profile, root)) {
                    val options =
                        JSONObject(selection.options).put(COLLECTION_FOLLOW_DISABLED, true)
                    dao.putSelection(selection.copy(options = options.toString()))
                }
            }
            var after = ""
            while (true) {
                val items = dao.downloadedItemsUnder(profile, root, after, 100)
                if (items.isEmpty()) break
                for (item in items) {
                    mutex.withLock {
                        database.withTransaction {
                            dao.cancelItemDownloads(profile, item)
                            dao.removeItemReferences(profile, item)
                            dao.markItemAssetsForDeletion(profile, item)
                        }
                    }
                    // Leased files remain pending until playback releases them.
                    var afterAsset = ""
                    while (true) {
                        val assets = dao.itemAssetPage(profile, item, afterAsset, 100)
                        if (assets.isEmpty()) break
                        assets.forEach { prune(profile, it.id) }
                        afterAsset = assets.last().id
                    }
                }
                after = items.last()
            }
        }

    suspend fun removeSelection(profile: String, selection: String) =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                database.withTransaction {
                    dao.cancelSelectionTransfers(profile, selection)
                    dao.markSelectionAssetsPendingDelete(profile, selection)
                    dao.removeReferences(profile, selection)
                    dao.deleteMembers(profile, selection)
                    dao.selection(profile, selection)?.let {
                        dao.putSelection(it.copy(state = "removal_pending", itemCount = 0))
                    }
                }
            }
            var offset = 0
            while (true) {
                val assets = dao.assetPage(profile, 100, offset)
                assets.forEach { prune(profile, it.id) }
                if (assets.size < 100) break
                // Deletions shrink this page, so restart after each destructive pass.
                if (assets.all { dao.asset(profile, it.id) != null }) offset += assets.size
            }
        }

    /** Removes one item from its selection and prunes only assets no longer referenced. */
    suspend fun removeSelectionItem(profile: String, selectionId: String, item: String) =
        withContext(Dispatchers.IO) {
            val selection = dao.selection(profile, selectionId) ?: return@withContext
            if (selection.rootId == item) {
                removeSelection(profile, selectionId)
                return@withContext
            }
            val (assets, transfers) =
                mutex.withLock {
                    val assets = dao.assetsForItem(profile, item)
                    val transfers = dao.transfersForSelectionItem(profile, selectionId, item)
                    database.withTransaction {
                        val latest = dao.selection(profile, selectionId)
                        if (latest != null && latest.state != "removal_pending") {
                            val member = dao.member(profile, selectionId, item)
                            val memberPosition = member?.let {
                                dao.memberPosition(profile, selectionId, it.ordinal, item)
                            }
                            dao.markSelectionItemAssetsPendingDelete(profile, selectionId, item)
                            dao.removeSelectionItemReferences(profile, selectionId, item)
                            dao.deleteSelectionMember(profile, selectionId, item)
                            if (member != null) {
                                val options = JSONObject(latest.options)
                                if (
                                    followsCollection(
                                        latest.kind,
                                        dao.item(profile, latest.rootId)?.type,
                                    )
                                ) {
                                    val removed =
                                        options.optJSONArray(COLLECTION_REMOVED_ITEMS)
                                            ?: JSONArray()
                                    options.put(COLLECTION_REMOVED_ITEMS, removed.put(item))
                                }
                                val cursor =
                                    if (
                                        latest.state in
                                            setOf(
                                                "queueing",
                                                "paused_queueing",
                                                "identity_paused_queueing",
                                            ) && memberPosition!! < latest.cursor
                                    )
                                        latest.cursor - 1
                                    else latest.cursor
                                dao.putSelection(
                                    latest.copy(
                                        itemCount = (latest.itemCount - 1).coerceAtLeast(0),
                                        cursor = cursor,
                                        options = options.toString(),
                                    )
                                )
                            }
                            dao.deleteSelectionItemTransfers(profile, selectionId, item)
                        }
                    }
                    assets to transfers
                }

            transfers.forEach { transfer ->
                transfer.assetId?.let { assetId ->
                    val part = runCatching { staging(profile, assetId) }.getOrNull()
                    if (part != null) check(!part.exists() || part.delete())
                }
            }
            assets.forEach { prune(profile, it.id) }
        }

    /**
     * Removes one account profile, retaining only leased files until active playback releases them.
     */
    suspend fun removeProfile(profile: String) =
        withContext(Dispatchers.IO) {
            val current = dao.profile(profile) ?: return@withContext
            database.withTransaction {
                check(dao.accountStagesForProfile(profile).isEmpty()) {
                    "Resolve the staged account transfer before deleting downloads."
                }
                dao.putProfile(current.copy(locked = true, deletePending = true))
                dao.cancelAllTransfers(profile)
                dao.cancelEnumeration(profile)
                dao.deleteAllAssetReferences(profile)
                dao.removeAccountSyncReceipt(profile)
            }

            var transferOffset = 0
            while (true) {
                val transfers = dao.profileTransferPage(profile, 100, transferOffset)
                transfers.forEach { transfer ->
                    transfer.assetId?.let { assetId ->
                        runCatching { staging(profile, assetId) }
                            .getOrNull()
                            ?.let { part ->
                                if (part.exists()) check(part.delete())
                            }
                    }
                }
                if (transfers.size < 100) break
                transferOffset += transfers.size
            }

            database.withTransaction {
                dao.deleteAllTransfers(profile)
                dao.deleteAllSelections(profile)
                dao.deleteAllMembers(profile)
                dao.deleteAllCatalog(profile)
                dao.deleteAllStates(profile)
                dao.deleteAllPlaybackStates(profile)
                dao.deleteAllPlaylistEntries(profile)
                dao.deleteAllPlaylists(profile)
                dao.deleteAllOperations(profile)
                dao.deleteAllAudioQueues(profile)
                dao.deleteAllLibraryNames(profile)
                dao.deleteMaintenance(profile)
            }

            var afterAssetId = ""
            while (true) {
                val assets = dao.assetPageAfter(profile, afterAssetId, 100)
                if (assets.isEmpty()) break
                afterAssetId = assets.last().id
                assets.forEach { prune(profile, it.id) }
                if (assets.size < 100) break
            }
            finalizeProfileDeletion(profile)
        }

    private suspend fun prune(profile: String, assetId: String) = mutex.withLock {
        if (dao.references(profile, assetId) != 0) return@withLock
        val asset = dao.asset(profile, assetId) ?: return@withLock
        dao.putAsset(asset.copy(state = "pending_delete"))
        if ((leases["$profile:$assetId"] ?: 0) > 0) return@withLock
        paths.resolve(asset.relativePath).let { check(!it.exists() || it.delete()) }
        val supplements = dao.supplements(profile, assetId)
        database.withTransaction {
            dao.deleteSupplements(profile, assetId)
            dao.deleteAsset(profile, assetId)
            dao.deleteAssetMaintenance(profile, assetId)
        }
        supplements.forEach {
            val file = paths.resolve(it.relativePath)
            if (
                (supplementLeases[it.relativePath] ?: 0) == 0 &&
                    dao.fileReferences(profile, it.relativePath, file.name.substringBefore('.')) ==
                        0
            )
                check(!file.exists() || file.delete())
        }
        finalizeProfileDeletion(profile)
    }

    private suspend fun finalizeProfileDeletion(profile: String) {
        val current = dao.profile(profile) ?: return
        if (!current.deletePending || dao.assetCount(profile) != 0) return
        while (true) {
            val first = dao.supplementPage(profile, 100, 0).firstOrNull() ?: break
            val supplements = dao.supplements(profile, first.asset)
            database.withTransaction { dao.deleteSupplements(profile, first.asset) }
            supplements.forEach { supplement ->
                val file = paths.resolve(supplement.relativePath)
                if (dao.fileReferences(profile, supplement.relativePath, "") == 0 && file.exists())
                    check(file.delete())
            }
        }
        dao.deleteProfileRecord(profile)
    }

    /** One bounded journal page. The caller persists the next offset for further work. */
    suspend fun repairPage(profile: String, offset: Int = 0): Int? =
        withContext(Dispatchers.IO) {
            val assets = dao.assetPage(profile, 100, offset)
            for (asset in assets) {
                if (asset.state == "pending_delete") {
                    prune(profile, asset.id)
                    continue
                }
                val target = paths.resolve(asset.relativePath)
                if (
                    asset.state == "staged" &&
                        target.isFile &&
                        target.length() == asset.size &&
                        sha256(target) == asset.sha256
                ) {
                    dao.putAsset(
                        asset.copy(state = "complete", verifiedAt = System.currentTimeMillis())
                    )
                } else if (
                    asset.state == "complete" && (!target.isFile || target.length() != asset.size)
                ) {
                    dao.putAsset(asset.copy(state = "corrupt"))
                }
            }
            if (assets.size == 100) offset + 100 else null
        }

    /** Hash buckets keep directory inspection small; no recursive whole-storage walk. */
    suspend fun sweepBucket(profile: String, bucket: Int, offset: Int = 0): Int? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                require(bucket in 0..255 && offset >= 0)
                val bucketName = bucket.toString(16).padStart(2, '0')
                val probe = paths.resolve(paths.relative(profile, bucketName.padEnd(64, '0')))
                val entries = probe.parentFile?.listFiles()?.sortedBy { it.name }.orEmpty()
                val page = entries.drop(offset).take(100)
                for (file in page) {
                    if (!file.isFile || System.currentTimeMillis() - file.lastModified() < 86400000)
                        continue
                    val relative = file.relativeTo(paths.root.canonicalFile).invariantSeparatorsPath
                    val id = file.name.substringBefore('.')
                    if (
                        dao.fileReferences(profile, relative, id) == 0 &&
                            (supplementLeases[relative] ?: 0) == 0 &&
                            paths.resolve(relative) == file.canonicalFile
                    )
                        file.delete()
                }
                if (offset + page.size < entries.size) offset + page.size else null
            }
        }
}
