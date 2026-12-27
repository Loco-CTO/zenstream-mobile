package com.zenstream.zenstreammobile.offline

import android.system.Os
import android.system.OsConstants
import androidx.room.withTransaction
import java.io.File
import java.io.FileOutputStream
import org.json.JSONObject

/** Device-specific data from the authenticated server's committed transfer receipt. */
internal data class VerifiedOfflineAccountTransfer(
    val operationId: String,
    val reviewId: String,
    val serverInstance: String,
    val serverUrl: String,
    val sourceAccount: String,
    val destinationAccount: String,
    val deviceId: String,
    val sourceAcknowledgedSequence: Long,
    val destinationAcknowledgedSequence: Long,
    val catalogIds: Set<String>,
    val selectionIds: Set<String>,
    val assets: List<ReviewedOfflineTransferAsset>,
    val stageId: String? = null,
)

internal data class ReviewedOfflineTransferAsset(
    val sourceId: String,
    val itemId: String,
    val sha256: String,
    /** Exact approved destination variants. Distinct asset IDs survive together. */
    val destinationAssets: Map<String, String>,
)

private data class TransferAsset(
    val source: OfflineAsset,
    val existing: OfflineAsset?,
    val selections: List<String>,
    val supplements: List<OfflineSupplement>,
    val existingSupplements: List<OfflineSupplement>,
)

private data class TransferSnapshot(
    val source: OfflineProfile,
    val destination: OfflineProfile,
    val items: List<OfflineCatalogItem>,
    val selections: List<OfflineSelection>,
    val members: List<OfflineMember>,
    val assets: List<TransferAsset>,
)

/** Stages files first. The Room receipt and destination ownership become visible together. */
internal class OfflineAccountTransfer(
    private val database: OfflineDatabase,
    private val paths: OfflinePaths,
) {
    private val dao = database.offline()

    suspend fun recover(
        plan: VerifiedOfflineAccountTransfer,
        requireDestinationSession: suspend () -> Unit,
        hasPlaybackLease: suspend (String, String) -> Boolean,
    ): Boolean {
        require(plan.operationId.isNotBlank() && plan.reviewId.isNotBlank())
        require(plan.sourceAccount.isNotBlank() && plan.sourceAccount != plan.destinationAccount)
        val sourceId = OfflineProfile.identity(plan.serverInstance, plan.sourceAccount)
        val destinationId = OfflineProfile.identity(plan.serverInstance, plan.destinationAccount)
        val receipt =
            OfflineAccountTransferReceipt(
                plan.operationId,
                sourceId,
                destinationId,
                plan.deviceId,
                plan.reviewId,
            )
        requireDestinationSession()
        dao.accountTransferReceipt(plan.operationId)?.let {
            check(it == receipt) {
                "This transfer receipt belongs to a different device or profile."
            }
            return false
        }
        val before = snapshot(plan, sourceId, destinationId)
        check(before.assets.none { hasPlaybackLease(sourceId, it.source.id) }) {
            "Stop playback before recovering these downloads."
        }
        val prepared = before.assets.map { prepare(it, destinationId) }
        requireDestinationSession()
        database.withTransaction {
            check(snapshot(plan, sourceId, destinationId) == before) {
                "The offline library changed after transfer review."
            }
            plan.stageId?.let {
                val stage = requireNotNull(dao.accountStage(plan.operationId))
                check(
                    stage.stageId == it &&
                        stage.sourceProfile == sourceId &&
                        stage.destinationProfile == destinationId
                )
                dao.removeAccountStage(plan.operationId)
            }
            for (item in before.items) {
                if (dao.item(destinationId, item.id) == null) {
                    val payload = JSONObject(item.payload).apply { remove("userState") }
                    val imported = item.copy(profile = destinationId, payload = payload.toString())
                    imported.searchName = item.searchName
                    dao.putItems(listOf(imported))
                }
            }
            before.selections.forEach { dao.putSelection(it.copy(profile = destinationId)) }
            dao.putMembers(before.members.map { it.copy(profile = destinationId) })
            for ((asset, supplements) in prepared) {
                dao.putAsset(asset)
                dao.putSupplements(supplements)
            }
            for (asset in before.assets) {
                for (selection in asset.selections) {
                    dao.putReference(
                        OfflineAssetReference(destinationId, selection, asset.source.id)
                    )
                }
                dao.removeAssetReferences(sourceId, asset.source.id)
                dao.deleteSupplements(sourceId, asset.source.id)
                dao.deleteAssetMaintenance(sourceId, asset.source.id)
                dao.deleteAsset(sourceId, asset.source.id)
            }
            dao.insertAccountTransferReceipt(receipt)
        }
        // Keep the old directory entries. The normal maintenance sweep can reclaim them later.
        return true
    }

    private suspend fun snapshot(
        plan: VerifiedOfflineAccountTransfer,
        sourceId: String,
        destinationId: String,
    ): TransferSnapshot {
        val source = requireNotNull(dao.profile(sourceId))
        val destination = requireNotNull(dao.profile(destinationId))
        check(
            source.account == plan.sourceAccount && destination.account == plan.destinationAccount
        )
        check(
            source.locked &&
                !destination.locked &&
                !source.deletePending &&
                !destination.deletePending
        )
        check(!dao.isRetiredProfile(sourceId) && !dao.isRetiredProfile(destinationId))
        for (profile in listOf(source, destination)) {
            check(
                profile.serverInstance == plan.serverInstance &&
                    profile.serverUrl.trimEnd('/') == plan.serverUrl.trimEnd('/')
            )
            check(!dao.hasUnfinishedTransfer(profile.id)) {
                "Finish or cancel pending downloads first."
            }
            val sequence =
                if (profile.id == sourceId) plan.sourceAcknowledgedSequence
                else plan.destinationAcknowledgedSequence
            check(
                sequence >= 0 &&
                    sequence < Long.MAX_VALUE &&
                    profile.acknowledgedSequence == sequence &&
                    profile.nextSequence == sequence + 1 &&
                    dao.operations(profile.id, 1).isEmpty()
            ) {
                "The reviewed offline sync queue is not fully acknowledged."
            }
        }
        val assets = dao.assets(sourceId).sortedBy { it.id }
        val reviewed = plan.assets.associateBy { it.sourceId }
        check(reviewed.size == plan.assets.size && assets.map { it.id }.toSet() == reviewed.keys)
        val transfers = assets.map { asset ->
            val decision = reviewed.getValue(asset.id)
            check(
                asset.state == "complete" &&
                    !asset.locked &&
                    asset.item == decision.itemId &&
                    asset.sha256 == decision.sha256
            )
            val variants = dao.assetsForItem(destinationId, asset.item).associateBy { it.id }
            check(variants.values.all { it.state == "complete" && !it.locked })
            check(variants.mapValues { it.value.sha256 } == decision.destinationAssets) {
                "Destination download variants changed after transfer review."
            }
            val existing = dao.asset(destinationId, asset.id)
            check(
                existing == null || existing.item == asset.item && existing.sha256 == asset.sha256
            )
            val selections = dao.assetSelections(sourceId, asset.id)
            check(selections.isNotEmpty())
            TransferAsset(
                asset,
                existing,
                selections,
                dao.supplements(sourceId, asset.id),
                dao.supplements(destinationId, asset.id),
            )
        }
        check(transfers.flatMap { it.selections }.toSet() == plan.selectionIds)
        val selections =
            plan.selectionIds.sorted().map { id ->
                check(dao.selection(destinationId, id) == null) {
                    "An existing destination selection needs a new transfer review."
                }
                requireNotNull(dao.selection(sourceId, id)).also { check(it.state == "complete") }
            }
        val members = selections.flatMap { dao.accountTransferMembers(sourceId, it.id) }
        check(members.all { it.item in plan.catalogIds })
        val items = plan.catalogIds.sorted().map { id -> requireNotNull(dao.item(sourceId, id)) }
        check(assets.all { it.item in plan.catalogIds })
        check(selections.all { it.kind == "playlist" || it.rootId in plan.catalogIds })
        return TransferSnapshot(source, destination, items, selections, members, transfers)
    }

    private suspend fun prepare(
        transfer: TransferAsset,
        destination: String,
    ): Pair<OfflineAsset, List<OfflineSupplement>> {
        val asset = transfer.source
        require(asset.relativePath == paths.relative(asset.profile, asset.id))
        val sourceFile = checkedPath(asset.relativePath)
        check(
            sourceFile.isFile &&
                sourceFile.length() == asset.size &&
                sha256(sourceFile) == asset.sha256
        )
        val destinationPath = paths.relative(destination, asset.id)
        val destinationFile = checkedPath(destinationPath)
        transfer.existing?.let { check(it.relativePath == destinationPath) }
        stageFile(sourceFile, destinationFile, asset.sha256, transfer.existing != null)
        val existingSupplements = transfer.existingSupplements.associateBy { it.key }
        val additions =
            transfer.supplements.mapNotNull { supplement ->
                check(supplement.relativePath.startsWith("${asset.profile}/"))
                val original = checkedPath(supplement.relativePath)
                check(original.isFile)
                val digest = sha256(original)
                val existing = existingSupplements[supplement.key]
                if (existing != null) {
                    check(
                        existing.relativePath.startsWith("$destination/") &&
                            checkedPath(existing.relativePath).isFile &&
                            sha256(checkedPath(existing.relativePath)) == digest
                    ) {
                        "An existing subtitle, artwork or other supplement needs review."
                    }
                    return@mapNotNull null
                }
                val relative = "$destination/${supplement.relativePath.substringAfter('/')}"
                stageFile(original, checkedPath(relative), digest, false)
                val descriptor =
                    JSONObject(supplement.descriptor).apply { put("localPath", relative) }
                supplement.copy(
                    profile = destination,
                    relativePath = relative,
                    descriptor = descriptor.toString(),
                )
            }
        val destinationSupplements =
            (transfer.existingSupplements + additions).associateBy { it.key }
        val imported =
            transfer.existing
                ?: asset.copy(
                    profile = destination,
                    relativePath = destinationPath,
                    descriptor =
                        JSONObject(asset.descriptor)
                            .apply {
                                put("localModifiedMs", destinationFile.lastModified())
                                optJSONObject("bundle")?.let { bundle ->
                                    bundle.remove("items")
                                    for ((kind, entries) in
                                        listOf("subtitle" to "subtitles", "art" to "artwork")) {
                                        for (entry in
                                            bundle.optJSONArray(entries)?.objects().orEmpty()) {
                                            val key =
                                                if (kind == "subtitle")
                                                    "subtitle:${entry.optInt("index", -1)}"
                                                else
                                                    "art:${entry.optString("itemId", asset.item)}:${entry.optString("type")}"
                                            val relative = destinationSupplements[key]?.relativePath
                                            if (relative == null) entry.remove("localPath")
                                            else entry.put("localPath", relative)
                                        }
                                    }
                                }
                            }
                            .toString(),
                )
        return imported to additions
    }

    private fun checkedPath(relative: String): File =
        paths.resolve(relative).also {
            check(it == File(paths.root.canonicalFile, relative).absoluteFile)
        }

    private suspend fun stageFile(
        source: File,
        destination: File,
        digest: String,
        existing: Boolean,
    ) {
        val parent = requireNotNull(destination.parentFile)
        if (destination.exists() || existing) {
            check(
                destination.isFile &&
                    destination.length() == source.length() &&
                    sha256(destination) == digest
            )
        } else {
            check(parent.isDirectory || parent.mkdirs())
            // Android app storage can deny hard links. Publish only a complete, verified copy.
            val temporary = File(parent, "${destination.name}.account-transfer-part")
            check(!temporary.exists() || temporary.delete())
            try {
                FileOutputStream(temporary).use { output ->
                    source.inputStream().use { it.copyTo(output) }
                    output.fd.sync()
                }
                check(temporary.length() == source.length() && sha256(temporary) == digest) {
                    "The copied offline download failed its integrity check."
                }
                check(!destination.exists()) {
                    "The destination offline file changed during recovery."
                }
                Os.rename(temporary.path, destination.path)
            } finally {
                temporary.delete()
            }
        }
        // An interrupted attempt can leave a verified copy before syncing its directory.
        syncDirectory(parent)
        syncDirectory(requireNotNull(parent.parentFile))
        syncDirectory(paths.root)
    }

    private fun syncDirectory(directory: File) {
        check(directory.isDirectory)
        val handle = Os.open(directory.path, OsConstants.O_RDONLY, 0)
        try {
            Os.fsync(handle)
        } finally {
            Os.close(handle)
        }
    }
}
