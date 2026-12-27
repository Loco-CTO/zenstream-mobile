package com.zenstream.zenstreammobile.offline

import android.net.Uri
import androidx.room.withTransaction
import com.zenstream.zenstreammobile.model.AuthSession
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal enum class OfflineStageResult {
    STAGED,
    WAITING,
    RECOVERED,
    RELEASED,
    NO_PREPARATION,
}

internal class OfflineAccountStaging(
    private val database: OfflineDatabase,
    private val paths: OfflinePaths,
    private val request: OfflineRequest,
) {
    private val dao = database.offline()

    suspend fun prepare(
        session: AuthSession,
        profile: OfflineProfile,
        device: String,
        requireSession: suspend () -> Unit,
    ): OfflineStageResult {
        val preparations = request(session, PREPARATIONS, "GET", null).getJSONArray("preparations")
        val relevant =
            (0 until preparations.length()).map(preparations::getJSONObject).filter {
                it.getString("serverInstanceId") == profile.serverInstance &&
                    session.userId in
                        listOf(
                            it.getString("sourceAccountId"),
                            it.getString("destinationAccountId"),
                        )
            }
        val pending = relevant.filter { it.getString("state") == "preparing" }
        check(pending.size < 2)
        val preparation = pending.singleOrNull()
        if (preparation == null) {
            var released = false
            for (terminal in relevant.filter { it.getString("state") in TERMINAL_STATES }) {
                val operation = terminal.getString("operationId")
                val stage = dao.accountStage(operation) ?: continue
                if (profile.id == stage.sourceProfile && stage.deviceId == device) {
                    requireSession()
                    dao.removeAccountStage(operation)
                    released = true
                }
            }
            return if (released) OfflineStageResult.RELEASED else OfflineStageResult.NO_PREPARATION
        }
        val operation = preparation.getString("operationId")
        val source =
            OfflineProfile.identity(
                profile.serverInstance,
                preparation.getString("sourceAccountId"),
            )
        val destination =
            OfflineProfile.identity(
                profile.serverInstance,
                preparation.getString("destinationAccountId"),
            )
        check(source != destination)
        requireSession()
        val verified = verifyFiles(source, destination)
        val stage = database.withTransaction {
            val sourceProfile = requireNotNull(dao.profile(source))
            val destinationProfile = requireNotNull(dao.profile(destination))
            for (current in listOf(sourceProfile, destinationProfile)) {
                check(current.serverUrl.trimEnd('/') == profile.serverUrl.trimEnd('/'))
                check(!current.deletePending && !dao.isRetiredProfile(current.id))
                requireCursor(current)
            }
            val previous = dao.accountStage(operation)
            val inventory = inventory(sourceProfile, destinationProfile, verified)
            if (previous != null) {
                check(
                    previous.sourceProfile == source && previous.destinationProfile == destination
                )
                check(
                    previous.serverInstance == profile.serverInstance && previous.deviceId == device
                )
                check(previous.inventory == inventory.toString())
                return@withTransaction previous
            }
            check(dao.accountStagesForProfile(source).isEmpty())
            check(dao.accountStagesForProfile(destination).isEmpty())
            val document = inventory.toString()
            OfflineAccountStage(
                    operation,
                    source,
                    destination,
                    profile.serverInstance,
                    device,
                    UUID.randomUUID().toString(),
                    ByteArray(32).also(SecureRandom()::nextBytes).hex(),
                    MessageDigest.getInstance("SHA-256").digest(document.toByteArray()).hex(),
                    document,
                )
                .also { dao.insertAccountStage(it) }
        }
        requireSession()
        val cursor = cursorFor(stage, profile.id)
        val response =
            request(
                session,
                "$PREPARATIONS/${Uri.encode(operation)}/stage",
                "POST",
                deviceRequest(stage)
                    .put("syncDeviceId", device)
                    .put("sequence", cursor.getLong("sequence"))
                    .put("acknowledgedOperationId", cursor.get("acknowledgedOperationId"))
                    .put("inventoryDigest", stage.digest)
                    .put("collisions", JSONObject()),
            )
        check(
            response.getInt("version") == 1 &&
                response.getString("state") == "staged" &&
                response.getString("stageId") == stage.stageId
        )
        requireSession()
        val confirmed =
            if (profile.id == stage.sourceProfile)
                dao.confirmSourceAccountStage(operation, stage.stageId, profile.id)
            else dao.confirmDestinationAccountStage(operation, stage.stageId, profile.id)
        check(confirmed == 1)
        return OfflineStageResult.STAGED
    }

    suspend fun recover(
        session: AuthSession,
        profile: OfflineProfile,
        device: String,
        requireSession: suspend () -> Unit,
        apply: suspend (VerifiedOfflineAccountTransfer) -> Boolean,
    ): OfflineStageResult {
        val stage =
            dao.accountStagesForProfile(profile.id).singleOrNull()
                ?: return OfflineStageResult.NO_PREPARATION
        if (profile.id != stage.destinationProfile) return OfflineStageResult.WAITING
        check(stage.serverInstance == profile.serverInstance && stage.deviceId == device)
        requireSession()
        val response =
            request(
                session,
                "$PREPARATIONS/${Uri.encode(stage.operationId)}/recover-device",
                "POST",
                deviceRequest(stage),
            )
        check(
            response.getInt("version") == 1 &&
                response.getString("operationId") == stage.operationId &&
                response.getString("serverInstanceId") == stage.serverInstance &&
                response.getString("destinationAccountId") == profile.account &&
                response.getString("deviceId") == device &&
                response.getString("stageId") == stage.stageId
        )
        val state = response.getString("state")
        requireSession()
        if (state in TERMINAL_STATES) {
            dao.removeAccountStage(stage.operationId)
            return OfflineStageResult.RELEASED
        }
        if (state == "pending") return OfflineStageResult.WAITING
        check(state == "committed")
        val source = requireNotNull(dao.profile(stage.sourceProfile))
        check(response.getString("sourceAccountId") == source.account)
        check(response.getString("inventoryDigest") == stage.digest)
        check(response.getJSONObject("collisions").length() == 0)
        for ((name, id) in
            listOf("sourceCursor" to stage.sourceProfile, "destinationCursor" to profile.id)) {
            val remote = response.getJSONObject(name)
            val local = cursorFor(stage, id)
            check(
                remote.getString("deviceId") == device &&
                    remote.getLong("sequence") == local.getLong("sequence") &&
                    remote.optString("acknowledgedOperationId") ==
                        local.optString("acknowledgedOperationId")
            )
        }
        val sealed = JSONObject(stage.inventory)
        check(
            inventory(source, profile, verifyFiles(source.id, profile.id)).toString() ==
                stage.inventory
        )
        val assets =
            sealed.getJSONArray("sourceAssets").objects().map { asset ->
                val destinationAssets =
                    sealed
                        .getJSONArray("destinationAssets")
                        .objects()
                        .filter { it.getString("item") == asset.getString("item") }
                        .associate { it.getString("id") to it.getString("sha256") }
                ReviewedOfflineTransferAsset(
                    asset.getString("id"),
                    asset.getString("item"),
                    asset.getString("sha256"),
                    destinationAssets,
                )
            }
        apply(
            VerifiedOfflineAccountTransfer(
                stage.operationId,
                response.getString("reviewId"),
                stage.serverInstance,
                profile.serverUrl,
                source.account,
                profile.account,
                device,
                cursorFor(stage, source.id).getLong("sequence"),
                cursorFor(stage, profile.id).getLong("sequence"),
                sealed.getJSONArray("catalog").strings().toSet(),
                sealed.getJSONArray("selections").strings().toSet(),
                assets,
                stage.stageId,
            )
        )
        return OfflineStageResult.RECOVERED
    }

    private suspend fun requireCursor(profile: OfflineProfile): JSONObject {
        val sequence = profile.acknowledgedSequence
        check(sequence >= 0 && sequence < Long.MAX_VALUE && profile.nextSequence == sequence + 1)
        check(dao.operations(profile.id, 1).isEmpty() && !dao.hasUnfinishedTransfer(profile.id))
        val receipt = dao.accountSyncReceipt(profile.id)
        check(sequence == 0L || receipt?.sequence == sequence) {
            "This account must synchronize a new edit before staging its existing queue."
        }
        return JSONObject()
            .put("sequence", sequence)
            .put("acknowledgedOperationId", receipt?.operationId ?: JSONObject.NULL)
    }

    private suspend fun inventory(
        source: OfflineProfile,
        destination: OfflineProfile,
        verified: Map<String, FileProof>,
    ): JSONObject {
        val incoming = assets(source.id, verified)
        val existing = assets(destination.id, verified)
        val byId = existing.objects().associateBy { it.getString("id") }
        val catalog = sortedSetOf<String>()
        val selections = sortedSetOf<String>()
        suspend fun includeItem(item: String) {
            var next: String? = item
            while (next != null && catalog.add(next)) next =
                requireNotNull(dao.item(source.id, next)).parentId
        }
        for (asset in incoming.objects()) {
            val id = asset.getString("id")
            byId[id]?.let { variant ->
                check(
                    variant.getString("item") == asset.getString("item") &&
                        variant.getString("sha256") == asset.getString("sha256")
                )
                val localSupplements =
                    variant.getJSONArray("supplements").objects().associate {
                        it.getString("key") to it.getString("sha256")
                    }
                for (supplement in asset.getJSONArray("supplements").objects()) {
                    val existingDigest = localSupplements[supplement.getString("key")]
                    check(
                        existingDigest == null || existingDigest == supplement.getString("sha256")
                    )
                }
            }
            includeItem(asset.getString("item"))
            val references = dao.assetSelections(source.id, id)
            check(references.isNotEmpty())
            asset.put("selections", JSONArray(references.sorted()))
            selections.addAll(references)
        }
        for (id in selections) {
            val selection = requireNotNull(dao.selection(source.id, id))
            check(selection.state == "complete" && dao.selection(destination.id, id) == null)
            if (selection.kind != "playlist") includeItem(selection.rootId)
            dao.accountTransferMembers(source.id, id).forEach { includeItem(it.item) }
        }
        return JSONObject()
            .put("sourceCursor", requireCursor(source))
            .put("destinationCursor", requireCursor(destination))
            .put("sourceAssets", incoming)
            .put("destinationAssets", existing)
            .put("catalog", JSONArray(catalog.toList()))
            .put("selections", JSONArray(selections.toList()))
    }

    private data class FileProof(val length: Long, val modifiedAt: Long, val digest: String)

    private suspend fun verifyFiles(vararg profiles: String): Map<String, FileProof> = buildMap {
        suspend fun verify(relative: String) {
            val file = paths.resolve(relative)
            check(file == java.io.File(paths.root.canonicalFile, relative).absoluteFile)
            check(file.isFile)
            val proof = FileProof(file.length(), file.lastModified(), sha256(file))
            check(file.length() == proof.length && file.lastModified() == proof.modifiedAt)
            put(relative, proof)
        }
        for (profile in profiles) {
            for (asset in dao.assets(profile)) {
                verify(asset.relativePath)
                for (supplement in dao.supplements(profile, asset.id)) verify(
                    supplement.relativePath
                )
            }
        }
    }

    private fun requireProof(path: String, verified: Map<String, FileProof>): FileProof {
        val file = paths.resolve(path)
        return requireNotNull(verified[path]).also {
            check(file.isFile && file.length() == it.length && file.lastModified() == it.modifiedAt)
        }
    }

    private suspend fun assets(profile: String, verified: Map<String, FileProof>): JSONArray =
        JSONArray().apply {
            for (asset in dao.assets(profile).sortedBy { it.id }) {
                check(asset.state == "complete" && !asset.locked)
                check(asset.relativePath == paths.relative(profile, asset.id))
                val proof = requireProof(asset.relativePath, verified)
                check(proof.length == asset.size && proof.digest == asset.sha256)
                val supplements = JSONArray()
                for (supplement in dao.supplements(profile, asset.id).sortedBy { it.key }) {
                    check(supplement.relativePath.startsWith("$profile/"))
                    supplements.put(
                        JSONObject()
                            .put("key", supplement.key)
                            .put("sha256", requireProof(supplement.relativePath, verified).digest)
                    )
                }
                put(
                    JSONObject()
                        .put("id", asset.id)
                        .put("item", asset.item)
                        .put("sha256", asset.sha256)
                        .put("supplements", supplements)
                )
            }
        }

    private fun cursorFor(stage: OfflineAccountStage, profile: String): JSONObject =
        JSONObject(stage.inventory)
            .getJSONObject(
                if (profile == stage.sourceProfile) "sourceCursor" else "destinationCursor"
            )

    private fun deviceRequest(stage: OfflineAccountStage): JSONObject =
        JSONObject()
            .put("version", 1)
            .put("serverInstanceId", stage.serverInstance)
            .put("deviceId", stage.deviceId)
            .put("stageId", stage.stageId)
            .put("stageSecret", stage.secret)

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map(::getJSONObject)

    private fun JSONArray.strings(): List<String> = (0 until length()).map(::getString)

    private fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }

    companion object {
        private const val PREPARATIONS = "/api/account/consolidation-preparations"
        private val TERMINAL_STATES = setOf("cancelled", "expired")
    }
}
