package com.zenstream.zenstreammobile.offline

import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.model.CatalogFilterOptions
import com.zenstream.zenstreammobile.model.DetailData
import com.zenstream.zenstreammobile.model.FavoriteSort
import com.zenstream.zenstreammobile.model.FavoriteSortBy
import com.zenstream.zenstreammobile.model.Library
import com.zenstream.zenstreammobile.model.LibraryData
import com.zenstream.zenstreammobile.model.LibraryFilters
import com.zenstream.zenstreammobile.model.LibrarySort
import com.zenstream.zenstreammobile.model.LibrarySortBy
import com.zenstream.zenstreammobile.model.MediaItem
import com.zenstream.zenstreammobile.model.MediaRow
import com.zenstream.zenstreammobile.model.MusicAlbumData
import com.zenstream.zenstreammobile.model.MusicArtistData
import com.zenstream.zenstreammobile.model.PagedFavorites
import com.zenstream.zenstreammobile.model.PagedLibrary
import com.zenstream.zenstreammobile.model.PagedSearch
import com.zenstream.zenstreammobile.model.PlaylistData
import com.zenstream.zenstreammobile.model.RowTitle
import com.zenstream.zenstreammobile.model.SearchFacets
import com.zenstream.zenstreammobile.model.SearchFilter
import com.zenstream.zenstreammobile.model.SortOrder
import kotlinx.coroutines.flow.first

internal suspend fun OfflineRuntime.localCatalogue(session: AuthSession): DownloadCatalogue? {
    val current = connection.state.first { it.initialized }
    if (current.mode != ConnectionMode.OFFLINE) return null
    val profile = checkNotNull(current.profile?.let { database.offline().profile(it) })
    check(
        !profile.locked &&
            !profile.deletePending &&
            profile.account == session.userId &&
            profile.serverUrl == session.serverUrl
    )
    return DownloadCatalogue(this, profile.id)
}

internal class DownloadCatalogue(private val runtime: OfflineRuntime, private val profile: String) {
    private val catalog = runtime.catalog

    suspend fun item(id: String) = checkNotNull(catalog.item(profile, id))

    suspend fun playbackSource(id: String): com.zenstream.zenstreammobile.model.MediaSource {
        val asset = runtime.database.offline().playbackCandidates(profile, id, 1).first()
        return localPlaybackData(item(id), asset, 0.0).source
    }

    suspend fun libraries(): List<Library> {
        val order = runtime.connection.libraryOrder(profile)
        return catalog
            .downloadedLibraries(profile)
            .first()
            .sortedBy { order[it.id] ?: Int.MAX_VALUE }
            .map { Library(it.id, it.name, it.type) }
    }

    suspend fun resume() = runtime.playbackState.continueWatching(profile)

    suspend fun next() = runtime.playbackState.nextUp(profile)

    /** Prefer local backdrops while keeping Home available for downloads without them. */
    suspend fun featured() =
        selectOfflineFeaturedItems(
            page = { offset -> catalog.browseDownloads(profile, null, "", offset = offset) },
            hasBackdrop = { item ->
                listOfNotNull(item.id, item.albumId, item.seriesId, item.parentId).distinct().any {
                    runtime.audio.artwork(profile, it, "Backdrop") != null
                }
            },
        )

    suspend fun entries(
        library: String? = null,
        parent: MediaItem? = null,
        query: String = "",
        all: Boolean = false,
    ): List<MediaItem> {
        val items = mutableListOf<MediaItem>()
        do {
            val page = catalog.browseDownloads(profile, library, query, parent, items.size, all)
            items.addAll(page)
        } while (page.size == OFFLINE_CATALOG_PAGE_SIZE)
        return items.distinctBy { it.id }
    }

    suspend fun libraryData(library: Library): LibraryData {
        val rows =
            entries(library.id).sortedByDescending { it.lastAddedAt ?: it.dateCreated }.take(20)
        return LibraryData(
            library,
            if (rows.isEmpty()) emptyList()
            else listOf(MediaRow(RowTitle.NewlyAdded, library.name, rows, libraryId = library.id)),
        )
    }

    suspend fun page(
        library: Library,
        start: Int,
        count: Int,
        sort: LibrarySort,
        filters: LibraryFilters,
    ) = downloadedPage(library, entries(library.id), start, count, sort, filters)

    suspend fun search(query: String, page: Int, filter: SearchFilter): PagedSearch {
        if (query.isBlank()) return PagedSearch(emptyList(), 0)
        val rows = entries(query = query, all = true)
        return downloadedSearch(rows, page, filter)
    }

    suspend fun detail(id: String, seasonId: String?): DetailData {
        val root = item(id)
        if (root.type == "BoxSet") return DetailData(root, collectionItems = entries(parent = root))
        if (root.type !in listOf("Series", "Season", "Episode")) return DetailData(root)
        val series =
            if (root.type == "Series") root
            else root.seriesId?.let { catalog.item(profile, it) } ?: return DetailData(root)
        val episodes = entries(parent = series).filter { it.type == "Episode" }
        val seasons =
            episodes
                .mapNotNull { it.seasonId ?: it.parentId }
                .distinct()
                .mapNotNull { catalog.item(profile, it) }
                .filter { it.type == "Season" }
                .sortedBy { it.indexNumber }
        val selected =
            listOfNotNull(seasonId, root.seasonId, root.id).firstOrNull { id ->
                seasons.any { it.id == id }
            } ?: seasons.firstOrNull()?.id
        return DetailData(
            root,
            series.takeUnless { it.id == root.id },
            seasons,
            episodes
                .filter { selected == null || (it.seasonId ?: it.parentId) == selected }
                .sortedWith(compareBy({ it.parentIndexNumber }, { it.indexNumber })),
            selectedSeasonId = selected,
        )
    }

    suspend fun album(id: String): MusicAlbumData {
        val root = item(id)
        return MusicAlbumData(
            root,
            root.artistId?.let { catalog.item(profile, it) },
            entries(parent = root)
                .filter { it.type == "Audio" }
                .sortedWith(compareBy({ it.discNumber }, { it.trackNumber ?: it.indexNumber })),
        )
    }

    suspend fun artist(id: String): MusicArtistData {
        val root = item(id)
        val children = entries(parent = root)
        val albums = children.filter { it.type == "MusicAlbum" }
        return MusicArtistData(
            root,
            albums,
            (albums.flatMap { album(it.id).tracks } + children.filter { it.type == "Audio" })
                .distinctBy { it.id },
        )
    }

    suspend fun favorites(start: Int, count: Int, sort: FavoriteSort): PagedFavorites {
        val rows = entries(all = true).filter { it.favorite }
        val sorted =
            if (sort.sortBy == FavoriteSortBy.Title) rows.sortedBy { it.name.lowercase() }
            else rows.sortedBy { it.dateCreated }
        return PagedFavorites(
            (if (sort.sortOrder == SortOrder.Descending) sorted.asReversed() else sorted)
                .drop(start)
                .take(count),
            rows.size,
        )
    }

    suspend fun watchlist() = entries(all = true).filter { it.watchlistStatus != null }

    suspend fun playlist(id: String): PlaylistData {
        val data = checkNotNull(runtime.playlists.snapshotData(profile, id))
        val available = entries(all = true).mapTo(hashSetOf()) { it.id }
        val items = data.items.filter { it.item.id in available }
        return data.copy(
            summary = data.summary.copy(itemCount = items.size),
            items = items,
            hasMore = false,
        )
    }

    suspend fun lists() =
        runtime.playlists.playlists(profile).first().mapNotNull {
            if (it.complete) playlist(it.id).summary.takeIf { it.itemCount > 0 } else null
        }
}

/** Scan bounded pages for backdrops, then fill any remaining places with video titles. */
internal suspend fun selectOfflineFeaturedItems(
    page: suspend (Int) -> List<MediaItem>,
    hasBackdrop: suspend (MediaItem) -> Boolean,
    limit: Int = com.zenstream.zenstreammobile.data.HOME_FEATURED_ITEM_LIMIT,
    pageSize: Int = OFFLINE_CATALOG_PAGE_SIZE,
): List<MediaItem> {
    require(limit > 0 && pageSize > 0)
    val selected = mutableListOf<MediaItem>()
    val fallback = mutableListOf<MediaItem>()
    val seen = mutableSetOf<String>()
    var offset = 0
    while (selected.size < limit) {
        val items = page(offset)
        for (item in items) {
            if (item.type !in setOf("Movie", "Series", "Episode") || !seen.add(item.id)) continue
            if (fallback.size < limit) fallback += item
            if (hasBackdrop(item)) selected += item
            if (selected.size == limit) break
        }
        if (items.size < pageSize) break
        offset += items.size
    }
    val selectedIds = selected.mapTo(hashSetOf()) { it.id }
    return (selected + fallback.filterNot { it.id in selectedIds }).take(limit)
}

internal fun downloadedPage(
    library: Library,
    rows: List<MediaItem>,
    start: Int,
    count: Int,
    sort: LibrarySort,
    filters: LibraryFilters,
): PagedLibrary {
    val visible = rows.filter { item ->
        (!filters.favoritesOnly || item.favorite) &&
            (filters.genres.isEmpty() || item.genres.any { it in filters.genres }) &&
            (filters.officialRatings.isEmpty() || item.officialRating in filters.officialRatings) &&
            (filters.artists.isEmpty() || item.artists.any { it in filters.artists }) &&
            (filters.albumArtists.isEmpty() || item.albumArtist in filters.albumArtists) &&
            (filters.albumTypes.isEmpty() || item.albumType in filters.albumTypes) &&
            (filters.yearFrom?.let { year -> item.productionYear?.let { it >= year } == true }
                ?: true) &&
            (filters.yearTo?.let { year -> item.productionYear?.let { it <= year } == true }
                ?: true) &&
            when (filters.watchState?.lowercase()) {
                "played",
                "watched" -> item.played
                "unplayed",
                "unwatched" -> !item.played
                "in_progress",
                "inprogress" -> !item.played && (item.playbackPositionTicks ?: 0) > 0
                else -> true
            }
    }
    val sorted =
        when (sort.sortBy) {
            LibrarySortBy.Title -> visible.sortedBy { it.name.lowercase() }
            LibrarySortBy.LastAdded -> visible.sortedBy { it.lastAddedAt ?: it.dateCreated }
            LibrarySortBy.Added -> visible.sortedBy { it.dateCreated }
            LibrarySortBy.Release -> visible.sortedBy { it.premiereDate ?: it.releaseDate }
            LibrarySortBy.Year -> visible.sortedBy { it.productionYear }
            LibrarySortBy.Rating -> visible.sortedBy { it.communityRating }
            LibrarySortBy.Runtime -> visible.sortedBy { it.runtimeTicks }
        }
    val result = if (sort.sortOrder == SortOrder.Descending) sorted.asReversed() else sorted
    return PagedLibrary(
        library,
        result.drop(start).take(count),
        result.size,
        CatalogFilterOptions(
            rows.flatMap { it.genres }.distinct(),
            rows.mapNotNull { it.officialRating }.distinct(),
            rows.flatMap { it.artists }.distinct(),
            rows.mapNotNull { it.albumArtist }.distinct(),
            rows.mapNotNull { it.albumType }.distinct(),
        ),
    )
}

internal fun downloadedSearch(rows: List<MediaItem>, page: Int, filter: SearchFilter): PagedSearch {
    val groups = rows.groupBy {
        when (it.type) {
            "Episode",
            "Series",
            "Season" -> SearchFilter.Series
            "Movie" -> SearchFilter.Movie
            "BoxSet" -> SearchFilter.Collection
            "MusicAlbum" -> SearchFilter.Release
            "MusicArtist" -> SearchFilter.Artist
            "Audio" -> SearchFilter.Track
            else -> SearchFilter.All
        }
    }
    val visible = if (filter == SearchFilter.All) rows else groups[filter].orEmpty()
    fun count(kind: SearchFilter) = groups[kind].orEmpty().size
    return PagedSearch(
        visible.drop((page.coerceAtLeast(1) - 1) * 20).take(20),
        visible.size,
        SearchFacets(
            rows.size,
            count(SearchFilter.Movie),
            count(SearchFilter.Series),
            count(SearchFilter.Collection),
            count(SearchFilter.Release),
            count(SearchFilter.Artist),
            count(SearchFilter.Track),
        ),
    )
}
