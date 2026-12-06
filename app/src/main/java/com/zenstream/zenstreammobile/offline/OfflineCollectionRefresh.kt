package com.zenstream.zenstreammobile.offline

import androidx.room.withTransaction
import com.zenstream.zenstreammobile.data.CatalogException
import com.zenstream.zenstreammobile.model.AuthSession
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

private const val SNAPSHOT = "collectionSnapshot"
private const val OFFSET = "collectionOffset"
private const val CHECKED_AT = "collectionCheckedAt"
internal const val COLLECTION_SELECTION_ID = "collectionSelectionId"
internal const val COLLECTION_FOLLOW_DISABLED = "collectionFollowDisabled"
internal const val COLLECTION_REMOVED_ITEMS = "collectionRemovedItems"

internal fun followsCollection(kind: String, type: String?): Boolean =
    kind == "playlist" ||
        type?.lowercase() in
            setOf(
                "series",
                "season",
                "artist",
                "musicartist",
                "release",
                "musicalbum",
                "collection",
                "boxset",
            )

/** Re-enumerates one page of a followed collection without replacing the saved selection. */
internal class OfflineCollectionRefresh(
    private val catalog: OfflineCatalogRepository,
    private val request: OfflineRequest,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val dao = catalog.dao
    private val mutex = Mutex()

    /** True when another bounded maintenance pass should run soon. */
    suspend fun refresh(profile: String, session: AuthSession): Boolean = mutex.withLock {
        val retained = catalog.requireProfile(profile)
        require(retained.account == session.userId && retained.serverUrl == session.serverUrl)
        val cutoff = now() - TimeUnit.MINUTES.toMillis(15)
        val candidates =
            dao.collectionSelections(profile)
                .map { it to JSONObject(it.options) }
                .filter { (_, options) ->
                    !options.optBoolean(COLLECTION_FOLLOW_DISABLED) &&
                        (options.has(SNAPSHOT) || options.optLong(CHECKED_AT) <= cutoff)
                }
        val (selection, options) =
            candidates.minWithOrNull(
                compareBy(
                    { (_, settings) -> !settings.has(SNAPSHOT) },
                    { (_, settings) -> settings.optLong(CHECKED_AT) },
                )
            ) ?: return@withLock false

        val more =
            try {
                refreshPage(profile, session, selection, options)
            } catch (error: CatalogException) {
                if (error.statusCode !in setOf(400, 403, 404)) throw error
                finish(options)
                catalog.database.withTransaction {
                    if (
                        dao.profile(profile)?.locked == false &&
                            dao.selection(profile, selection.id) == selection
                    )
                        dao.putSelection(selection.copy(options = options.toString()))
                }
                false
            }
        more || candidates.size > 1
    }

    private suspend fun refreshPage(
        profile: String,
        session: AuthSession,
        selection: OfflineSelection,
        options: JSONObject,
    ): Boolean {
        val snapshot = options.optString(SNAPSHOT)
        if (snapshot.isBlank()) {
            val created =
                request(
                        session,
                        "/api/offline/selections",
                        "POST",
                        JSONObject()
                            .put("itemId", selection.rootId)
                            .put(
                                "kind",
                                if (selection.kind == "playlist") "playlist" else "catalog",
                            )
                            .put("language", options.optString("language", "en")),
                    )
                    .getString("id")
            val saved =
                catalog.database.withTransaction {
                    if (
                        dao.profile(profile)?.locked != false ||
                            dao.selection(profile, selection.id) != selection
                    )
                        return@withTransaction false
                    dao.putSelection(
                        selection.copy(options = options.put(SNAPSHOT, created).toString())
                    )
                    true
                }
            if (!saved) releaseSnapshot(session, "/api/offline/selections/$created")
            return true
        }

        val offset = options.optInt(OFFSET)
        val path = "/api/offline/selections/$snapshot"
        val page =
            SelectionPage.parse(request(session, "$path?offset=$offset", "GET", null), offset)
        require(page.id == snapshot)
        if (page.state == "enumerating") return true
        val more =
            catalog.database.withTransaction {
                if (
                    dao.profile(profile)?.locked != false ||
                        dao.selection(profile, selection.id) != selection
                )
                    return@withTransaction null
                val added =
                    if (page.state == "ready") addMembers(selection, options, page, snapshot) else 0
                if (page.next != null) options.put(OFFSET, page.next) else finish(options)
                dao.putSelection(
                    selection.copy(
                        itemCount = selection.itemCount + added,
                        options = options.toString(),
                    )
                )
                page.next != null
            }
        if (more == null) return true
        if (!more && !dao.hasCollectionSnapshotTransfers(profile, snapshot))
            releaseSnapshot(session, path)
        return more
    }

    private suspend fun releaseSnapshot(session: AuthSession, path: String) {
        try {
            request(session, path, "DELETE", null)
        } catch (error: CatalogException) {
            if (error.statusCode !in setOf(403, 404)) throw error
        }
    }

    private fun finish(options: JSONObject) {
        options.remove(SNAPSHOT)
        options.remove(OFFSET)
        options.put(CHECKED_AT, now())
    }

    private suspend fun addMembers(
        selection: OfflineSelection,
        options: JSONObject,
        page: SelectionPage,
        snapshot: String,
    ): Int {
        val (profile, id) = selection
        val exclusions = options.optJSONArray(COLLECTION_REMOVED_ITEMS)
        val removed =
            if (exclusions == null) emptySet()
            else (0 until exclusions.length()).map { exclusions.getString(it) }.toSet()
        val newItems =
            page.items
                .distinctBy { it.getString("id") }
                .filter { item ->
                    val itemId = item.getString("id")
                    itemId !in removed &&
                        dao.member(profile, id, itemId) == null &&
                        dao.transfer(profile, transferIdentity(profile, id, itemId)) == null
                }
        if (newItems.isEmpty()) return 0

        catalog.ingestItems(profile, page.metadata + newItems)
        val transferOptions =
            JSONObject(selection.options)
                .apply {
                    listOf(SNAPSHOT, OFFSET, CHECKED_AT, COLLECTION_REMOVED_ITEMS).forEach {
                        remove(it)
                    }
                    put(COLLECTION_SELECTION_ID, snapshot)
                    put("skipExisting", true)
                }
                .toString()
        val firstOrdinal = dao.nextMemberOrdinal(profile, id)
        dao.putMembers(
            newItems.mapIndexed { index, item ->
                OfflineMember(profile, id, item.getString("id"), firstOrdinal + index)
            }
        )
        for (item in newItems) {
            val itemId = item.getString("id")
            dao.putTransfer(
                OfflineTransfer(
                    profile,
                    transferIdentity(profile, id, itemId),
                    id,
                    itemId,
                    transferOptions,
                )
            )
        }
        return newItems.size
    }
}
