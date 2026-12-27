@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.zenstream.zenstreammobile.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.composables.icons.lucide.R as LucideR
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.data.MusicDataSource
import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.model.MediaItem
import com.zenstream.zenstreammobile.model.MusicAlbumData
import com.zenstream.zenstreammobile.model.MusicArtistData
import com.zenstream.zenstreammobile.ui.MusicAlbumViewModel
import com.zenstream.zenstreammobile.ui.MusicArtistViewModel
import com.zenstream.zenstreammobile.ui.components.AppModalBottomSheet
import com.zenstream.zenstreammobile.ui.components.ArtworkPalette
import com.zenstream.zenstreammobile.ui.components.AudioCard
import com.zenstream.zenstreammobile.ui.components.AudioTrackRow
import com.zenstream.zenstreammobile.ui.components.ExpandableDescription
import com.zenstream.zenstreammobile.ui.components.IllustratedStatus
import com.zenstream.zenstreammobile.ui.components.MusicArtistCard
import com.zenstream.zenstreammobile.ui.components.MusicArtwork
import com.zenstream.zenstreammobile.ui.components.MusicCreditLine
import com.zenstream.zenstreammobile.ui.components.musicArtworkPalette
import com.zenstream.zenstreammobile.ui.components.musicReleaseYear
import com.zenstream.zenstreammobile.ui.musicAlbumSharePath
import com.zenstream.zenstreammobile.ui.musicArtistSharePath
import com.zenstream.zenstreammobile.ui.navigation.LocalBottomOverlayHeight
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

private val MUSIC_DETAIL_TOP_CONTENT_PADDING = 96.dp
private const val ALBUM_TRACK_LOCATOR_DURATION_MS = 5_000L

private fun withPrimaryArtworkFallback(track: MediaItem, fallback: MediaItem): MediaItem {
    if (!track.imageTags["Primary"].isNullOrBlank() || track.primaryArtworkFallback != null)
        return track
    if (fallback.imageTags["Primary"].isNullOrBlank()) return track
    return track.copy(primaryArtworkFallback = fallback)
}

private fun artistTracksWithArtwork(
    data: MusicArtistData,
    tracks: List<MediaItem>,
): List<MediaItem> {
    val releases = (data.albums + data.appearsIn).associateBy { it.id }
    return tracks.map { track ->
        withPrimaryArtworkFallback(track, releases[track.albumId] ?: data.artist)
    }
}

@Composable
internal fun MusicPlaybackButtons(
    onShuffle: () -> Unit,
    onPlay: () -> Unit,
    shuffleLabel: Int,
    playLabel: Int,
    palette: ArtworkPalette,
    enabled: Boolean,
    loading: Boolean = false,
    modifier: Modifier = Modifier,
    showShuffle: Boolean = true,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showShuffle) {
            IconButton(onClick = onShuffle, enabled = enabled, modifier = Modifier.size(44.dp)) {
                Icon(
                    painterResource(LucideR.drawable.lucide_ic_shuffle),
                    contentDescription = stringResource(shuffleLabel),
                    tint =
                        if (enabled) palette.accent else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        IconButton(onClick = onPlay, enabled = enabled, modifier = Modifier.size(54.dp)) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                shape = CircleShape,
                color = palette.accent,
                contentColor = palette.onAccent,
            ) {
                if (loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.padding(15.dp),
                        strokeWidth = 2.dp,
                        color = palette.onAccent,
                    )
                } else {
                    Icon(
                        painterResource(LucideR.drawable.lucide_ic_play),
                        contentDescription = stringResource(playLabel),
                        modifier = Modifier.padding(15.dp),
                        tint = palette.onAccent,
                    )
                }
            }
        }
    }
}

@Composable
fun MusicAlbumScreen(
    repository: MusicDataSource,
    session: AuthSession,
    albumId: String,
    selectedTrackId: String? = null,
    currentTrackId: String? = null,
    outerPadding: PaddingValues = PaddingValues(),
    onBack: () -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenAlbum: (String) -> Unit,
    onPlayTracks: (List<MediaItem>, Int, Boolean) -> Unit,
    onAddToQueue: (List<MediaItem>) -> Unit,
    onScrollabilityChanged: (Boolean) -> Unit = {},
    onCopyShareLink: ((String) -> Unit)? = null,
) {
    val vm: MusicAlbumViewModel =
        viewModel(
            key =
                "music-album-${session.serverUrl}-${session.userId}-$albumId-${com.zenstream.zenstreammobile.offline.LocalDownloadUi.current?.runtime?.connection?.state?.collectAsStateWithLifecycle()?.value?.mode}",
            factory = MusicAlbumViewModel.Factory(repository, session, albumId),
        )
    val state by vm.uiState.collectAsStateWithLifecycle()
    BackHandler(onBack = onBack)
    var detailScrolled by remember(albumId) { mutableStateOf(false) }
    var topOverlayHeightPx by remember { mutableStateOf(0) }
    val bottomOverlayOverlap =
        (LocalBottomOverlayHeight.current - outerPadding.calculateBottomPadding()).coerceAtLeast(
            0.dp
        )
    Box(
        modifier =
            Modifier.fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(outerPadding)
    ) {
        when {
            state.loading && state.data == null ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            state.error && state.data == null ->
                MusicErrorState(
                    Modifier.fillMaxSize(),
                    stringResource(R.string.music_album_load_failed),
                    vm::load,
                )
            state.data != null ->
                AlbumContent(
                    data = state.data!!,
                    repository = repository,
                    session = session,
                    selectedTrackId = selectedTrackId,
                    topOverlayHeightPx = topOverlayHeightPx,
                    bottomOverlayOverlap = bottomOverlayOverlap,
                    padding = PaddingValues(),
                    onArtistClick = onOpenArtist,
                    onAlbumClick = onOpenAlbum,
                    onPlayTracks = onPlayTracks,
                    onAddToQueue = onAddToQueue,
                    onFavoriteAlbum = vm::toggleFavorite,
                    onFavoriteTrack = { vm.toggleTrackFavorite(it.id) },
                    currentTrackId = currentTrackId,
                    onScrollabilityChanged = onScrollabilityChanged,
                    onDetailScrolled = { detailScrolled = it },
                )
        }

        DetailOverlayTopBar(
            title = state.data?.album?.name ?: stringResource(R.string.music_album),
            downloadItem = state.data?.album,
            modifier = Modifier.onSizeChanged { topOverlayHeightPx = it.height },
            visible = true,
            scrolled = detailScrolled,
            backOnly = state.data == null,
            onBack = onBack,
            onCopyShareLink =
                onCopyShareLink?.let { copyShareLink ->
                    state.data?.let {
                        { copyShareLink(musicAlbumSharePath(it.album.id, selectedTrackId)) }
                    }
                },
        )
    }
}

@Composable
private fun AlbumContent(
    data: MusicAlbumData,
    repository: MusicDataSource,
    session: AuthSession,
    selectedTrackId: String?,
    topOverlayHeightPx: Int,
    bottomOverlayOverlap: Dp,
    padding: PaddingValues,
    onArtistClick: (String) -> Unit,
    onAlbumClick: (String) -> Unit,
    onPlayTracks: (List<MediaItem>, Int, Boolean) -> Unit,
    onAddToQueue: (List<MediaItem>) -> Unit,
    onFavoriteAlbum: () -> Unit,
    onFavoriteTrack: (MediaItem) -> Unit,
    currentTrackId: String?,
    onScrollabilityChanged: (Boolean) -> Unit,
    onDetailScrolled: (Boolean) -> Unit = {},
) {
    val listState = rememberLazyListState()
    var listResetForAlbum by remember(data.album.id) { mutableStateOf(false) }
    ObserveDetailScroll(listState, onDetailScrolled)
    val accent =
        remember(data.album.id, data.album.imageBlurHashes["Primary"]) {
            musicArtworkPalette(data.album).accent
        }
    val tracks =
        remember(data.tracks, data.album) {
            data.tracks
                .distinctBy { it.id }
                .sortedWith(
                    compareBy<MediaItem> { it.discNumber ?: 1 }
                        .thenBy { it.trackNumber ?: Int.MAX_VALUE }
                        .thenBy { it.name.lowercase() }
                )
                .map { track -> withPrimaryArtworkFallback(track, data.album) }
        }
    val grouped = remember(tracks) { tracks.groupBy { it.discNumber ?: 1 }.toSortedMap() }
    val duration = remember(tracks) { tracks.sumOf { it.durationSeconds ?: 0.0 } }
    ObserveScrollability(
        canScroll = { listState.canScrollForward || listState.canScrollBackward },
        onScrollabilityChanged = onScrollabilityChanged,
    )
    val selectedListIndex =
        remember(selectedTrackId, tracks) {
            albumTrackListIndex(grouped, selectedTrackId)
        }
    val requestedLocatorId = selectedTrackId.takeIf { selectedListIndex >= 0 }
    var locatorTrackId by
        remember(data.album.id, requestedLocatorId) {
            mutableStateOf(requestedLocatorId)
        }
    val bottomOverlayHeightPx = with(LocalDensity.current) { bottomOverlayOverlap.roundToPx() }
    LaunchedEffect(data.album.id, locatorTrackId, topOverlayHeightPx, bottomOverlayHeightPx) {
        val trackId = locatorTrackId ?: return@LaunchedEffect
        if (topOverlayHeightPx == 0) return@LaunchedEffect
        snapshotFlow {
                listState.layoutInfo.isAlbumTrackUnobscured(
                    trackId,
                    topOverlayHeightPx,
                    bottomOverlayHeightPx,
                )
            }
            .first { it }
        delay(ALBUM_TRACK_LOCATOR_DURATION_MS)
        locatorTrackId = null
    }
    val locatorColor = MaterialTheme.colorScheme.tertiary
    LaunchedEffect(data.album.id, selectedTrackId, selectedListIndex, topOverlayHeightPx) {
        if (!listResetForAlbum) {
            onDetailScrolled(false)
            listState.scrollToItem(0)
            listResetForAlbum = true
        }
        if (selectedListIndex >= 0 && topOverlayHeightPx > 0) {
            // Wait until the LazyColumn has measured its items before jumping to a deep track.
            snapshotFlow { listState.layoutInfo.totalItemsCount }
                .first { itemCount -> itemCount > selectedListIndex }
            // The fixed album bar shares the list origin and draws above its first rows.
            listState.animateScrollToItem(selectedListIndex, scrollOffset = -topOverlayHeightPx)
        }
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(bottom = 32.dp + LocalBottomOverlayHeight.current),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        item(key = "album-header") {
            AlbumHeader(
                data = data,
                repository = repository,
                tracks = tracks,
                session = session,
                onArtistClick = onArtistClick,
                onPlay = { onPlayTracks(tracks, 0, false) },
                onShuffle = { onPlayTracks(tracks, 0, true) },
                onFavorite = onFavoriteAlbum,
                onAddToQueue = { onAddToQueue(tracks) },
            )
        }
        grouped.forEach { (disc, discTracks) ->
            if (grouped.size > 1) {
                item(key = "disc-$disc") {
                    Text(
                        stringResource(R.string.music_disc, disc),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                    )
                }
            }
            itemsIndexed(discTracks, key = { _, track -> "track-${track.id}" }) { _, track ->
                val isLocated = track.id == locatorTrackId
                AudioTrackRow(
                    item = track,
                    isCurrent = track.id == currentTrackId,
                    onClick = {
                        if (isLocated) locatorTrackId = null
                        onPlayTracks(
                            tracks,
                            tracks.indexOfFirst { it.id == track.id }.coerceAtLeast(0),
                            false,
                        )
                    },
                    onFavorite = onFavoriteTrack,
                    onAddToPlaylist = { showTrigger, openRequest ->
                        PlaylistPickerButton(
                            repository,
                            session,
                            track,
                            listOf(track),
                            showTrigger = showTrigger,
                            openRequest = openRequest,
                        )
                    },
                    accentColor = accent,
                    modifier =
                        Modifier.padding(horizontal = 12.dp)
                            .then(
                                if (isLocated) {
                                    Modifier.testTag("album-search-track-${track.id}")
                                        .border(2.dp, locatorColor, RoundedCornerShape(10.dp))
                                } else Modifier
                            ),
                )
            }
        }
        if (data.album.genres.isNotEmpty() || !data.album.overview.isNullOrBlank()) {
            item(key = "album-details") {
                AlbumDetails(data.album)
            }
        }
        item(key = "album-footer") {
            AlbumFooter(
                album = data.album,
                trackCount = tracks.size,
                durationSeconds = duration,
            )
        }
        if (data.relatedAlbums.isNotEmpty()) {
            item(key = "related-albums") {
                MusicSection(
                    title = stringResource(R.string.music_related_albums),
                    items = data.relatedAlbums,
                    session = session,
                    onClick = onAlbumClick,
                )
            }
        }
    }
}

@Composable
private fun AlbumHeader(
    data: MusicAlbumData,
    repository: MusicDataSource,
    tracks: List<MediaItem>,
    session: AuthSession,
    onArtistClick: (String) -> Unit,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onFavorite: () -> Unit,
    onAddToQueue: () -> Unit,
) {
    val album = data.album
    var moreOpen by remember(album.id) { mutableStateOf(false) }
    var playlistPickerRequest by remember(album.id) { mutableStateOf(0) }
    val year = musicReleaseYear(album)
    val palette =
        remember(album.id, album.imageBlurHashes["Primary"]) { musicArtworkPalette(album) }
    val accent = palette.accent
    Column(Modifier.fillMaxWidth()) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth().height(320.dp + MUSIC_DETAIL_TOP_CONTENT_PADDING)
        ) {
            Box(
                Modifier.fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                palette.background.copy(alpha = .92f),
                                palette.surface.copy(alpha = .62f),
                                MaterialTheme.colorScheme.background,
                                MaterialTheme.colorScheme.background,
                            )
                        )
                    )
            )
            val artworkSize = (maxWidth - 32.dp).coerceAtMost(272.dp).coerceAtLeast(0.dp)
            Box(
                modifier = Modifier.fillMaxSize().padding(top = MUSIC_DETAIL_TOP_CONTENT_PADDING),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    modifier = Modifier.size(artworkSize),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    MusicArtwork(
                        album,
                        session,
                        modifier = Modifier.fillMaxSize(),
                        contentDescription = album.name,
                        requestedSize = 560,
                        shape = RoundedCornerShape(18.dp),
                    )
                }
            }
        }
        Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Text(
                album.name,
                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            MusicCreditLine(
                album,
                data.artist,
                onArtistClick,
                modifier = Modifier.fillMaxWidth(),
                accentColor = accent,
            )
            Text(
                listOfNotNull(
                        year,
                        album.albumType?.takeIf(String::isNotBlank)
                            ?: stringResource(R.string.music_album),
                    )
                    .joinToString(" · "),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val compact = maxWidth < 600.dp
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (compact) {
                        PlaylistPickerButton(
                            repository,
                            session,
                            album,
                            tracks,
                            openRequest = playlistPickerRequest,
                            showTrigger = false,
                        )
                        IconButton(onClick = { moreOpen = true }, modifier = Modifier.size(48.dp)) {
                            Icon(
                                painterResource(LucideR.drawable.lucide_ic_ellipsis_vertical),
                                contentDescription = stringResource(R.string.show_more),
                            )
                        }
                    } else {
                        MusicDetailFavoriteButton(album, accent, onFavorite)
                        PlaylistPickerButton(
                            repository,
                            session,
                            album,
                            tracks,
                            openRequest = playlistPickerRequest,
                        )
                        IconButton(onClick = onAddToQueue, modifier = Modifier.size(48.dp)) {
                            Icon(
                                painterResource(LucideR.drawable.lucide_ic_list_plus),
                                contentDescription =
                                    stringResource(R.string.music_add_album_to_queue),
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    MusicPlaybackButtons(
                        onShuffle = onShuffle,
                        onPlay = onPlay,
                        shuffleLabel = R.string.music_shuffle_album,
                        playLabel = R.string.music_play_album,
                        palette = palette,
                        enabled = true,
                        showShuffle = !compact,
                    )
                }
            }
            if (moreOpen) {
                MusicDetailActionSheet(
                    item = album,
                    subtitle = album.albumArtist ?: data.artist?.name,
                    session = session,
                    shuffleLabel = R.string.music_shuffle_album,
                    queueLabel = R.string.music_add_album_to_queue,
                    onFavorite = {
                        moreOpen = false
                        onFavorite()
                    },
                    onShuffle = {
                        moreOpen = false
                        onShuffle()
                    },
                    onAddToPlaylist = {
                        moreOpen = false
                        playlistPickerRequest += 1
                    },
                    onAddToQueue = {
                        moreOpen = false
                        onAddToQueue()
                    },
                    onGoToArtist =
                        data.artist?.let {
                            {
                                moreOpen = false
                                onArtistClick(it.id)
                            }
                        },
                    onDismiss = { moreOpen = false },
                )
            }
        }
    }
}

@Composable
private fun AlbumFooter(
    album: MediaItem,
    trackCount: Int,
    durationSeconds: Double,
) {
    val summary = buildList {
        if (trackCount > 0) {
            add(stringResource(R.string.music_album_track_count, trackCount))
        }
        formatAlbumDuration(durationSeconds)?.let { add(it) }
    }
    val label = album.label?.trim()?.takeIf(String::isNotBlank)
    if (summary.isEmpty() && label == null) return

    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (summary.isNotEmpty()) {
            Text(
                summary.joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        label?.let {
            Text(
                "© $it",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun formatAlbumDuration(seconds: Double): String? {
    if (!seconds.isFinite() || seconds <= 0.0) return null
    val totalMinutes = (seconds / 60.0).toInt()
    if (totalMinutes <= 0) return stringResource(R.string.music_album_duration_one_minute)
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    return when {
        hours > 0 && minutes > 0 ->
            stringResource(R.string.music_album_duration_hours_minutes, hours, minutes)
        hours > 0 -> pluralStringResource(R.plurals.music_album_duration_hours, hours, hours)
        else -> pluralStringResource(R.plurals.music_album_duration_minutes, minutes, minutes)
    }
}

@Composable
private fun AlbumDetails(album: MediaItem) {
    val palette =
        remember(album.id, album.imageBlurHashes["Primary"]) { musicArtworkPalette(album) }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (album.genres.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(album.genres.distinct().take(8), key = { it }) { genre ->
                    AssistChip(
                        onClick = {},
                        label = { Text(genre, maxLines = 1) },
                        colors = AssistChipDefaults.assistChipColors(labelColor = palette.accent),
                        border = BorderStroke(1.dp, palette.accent.copy(alpha = .46f)),
                    )
                }
            }
        }
        album.overview?.takeIf(String::isNotBlank)?.let {
            ExpandableDescription(
                description = it,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}

@Composable
fun MusicArtistScreen(
    repository: MusicDataSource,
    session: AuthSession,
    artistId: String,
    outerPadding: PaddingValues = PaddingValues(),
    onBack: () -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenAlbum: (String) -> Unit,
    onPlayTracks: (List<MediaItem>, Int, Boolean) -> Unit,
    onAddToQueue: (List<MediaItem>) -> Unit,
    onShuffleTracks: (List<MediaItem>) -> Unit = {},
    currentTrackId: String? = null,
    onScrollabilityChanged: (Boolean) -> Unit = {},
    onCopyShareLink: ((String) -> Unit)? = null,
) {
    val vm: MusicArtistViewModel =
        viewModel(
            key =
                "music-artist-${session.serverUrl}-${session.userId}-$artistId-${com.zenstream.zenstreammobile.offline.LocalDownloadUi.current?.runtime?.connection?.state?.collectAsStateWithLifecycle()?.value?.mode}",
            factory = MusicArtistViewModel.Factory(repository, session, artistId),
        )
    val state by vm.uiState.collectAsStateWithLifecycle()
    BackHandler(onBack = onBack)
    var detailScrolled by remember(artistId) { mutableStateOf(false) }
    Box(
        modifier =
            Modifier.fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(outerPadding)
    ) {
        when {
            state.loading && state.data == null ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            state.error && state.data == null ->
                MusicErrorState(
                    Modifier.fillMaxSize(),
                    stringResource(R.string.music_artist_load_failed),
                    vm::load,
                )
            state.data != null ->
                ArtistContent(
                    data = state.data!!,
                    repository = repository,
                    session = session,
                    padding = PaddingValues(),
                    tracksLoading = state.tracksLoading,
                    tracksError = state.tracksError,
                    onFollow = vm::toggleFollowing,
                    onFavorite = vm::toggleFavorite,
                    onPlayAll = {
                        vm.playAll { tracks ->
                            onPlayTracks(artistTracksWithArtwork(state.data!!, tracks), 0, false)
                        }
                    },
                    onShuffleAll = {
                        vm.playAll { tracks ->
                            onShuffleTracks(artistTracksWithArtwork(state.data!!, tracks))
                        }
                    },
                    onArtistClick = onOpenArtist,
                    onAlbumClick = onOpenAlbum,
                    onTrackClick = { tracks, index -> onPlayTracks(tracks, index, false) },
                    onAddToQueue = {
                        vm.playAll { tracks ->
                            onAddToQueue(artistTracksWithArtwork(state.data!!, tracks))
                        }
                    },
                    currentTrackId = currentTrackId,
                    onScrollabilityChanged = onScrollabilityChanged,
                    onDetailScrolled = { detailScrolled = it },
                )
        }

        DetailOverlayTopBar(
            title = state.data?.artist?.name ?: stringResource(R.string.music_artist),
            downloadItem = state.data?.artist,
            visible = true,
            scrolled = detailScrolled,
            backOnly = state.data == null,
            onBack = onBack,
            onCopyShareLink =
                onCopyShareLink?.let { copyShareLink ->
                    state.data?.let { { copyShareLink(musicArtistSharePath(it.artist.id)) } }
                },
        )
    }
}

@Composable
private fun ArtistContent(
    data: MusicArtistData,
    repository: MusicDataSource,
    session: AuthSession,
    padding: PaddingValues,
    tracksLoading: Boolean,
    tracksError: Boolean,
    onFollow: () -> Unit,
    onFavorite: () -> Unit,
    onPlayAll: () -> Unit,
    onShuffleAll: () -> Unit,
    onArtistClick: (String) -> Unit,
    onAlbumClick: (String) -> Unit,
    onTrackClick: (List<MediaItem>, Int) -> Unit,
    onAddToQueue: () -> Unit,
    currentTrackId: String?,
    onScrollabilityChanged: (Boolean) -> Unit,
    onDetailScrolled: (Boolean) -> Unit = {},
) {
    val artist = data.artist
    var moreOpen by remember(artist.id) { mutableStateOf(false) }
    var playlistPickerRequest by remember(artist.id) { mutableStateOf(0) }
    val tracks =
        remember(data.tracks, data.albums, data.appearsIn, data.artist) {
            artistTracksWithArtwork(data, data.tracks.distinctBy { it.id })
        }
    val albums = remember(data.albums) { data.albums.distinctBy { it.id } }
    val palette =
        remember(artist.id, artist.imageBlurHashes["Primary"]) { musicArtworkPalette(artist) }
    val accent = palette.accent
    val listState = rememberLazyListState()
    LaunchedEffect(artist.id) {
        onDetailScrolled(false)
        listState.scrollToItem(0)
    }
    ObserveDetailScroll(listState, onDetailScrolled)
    ObserveScrollability(
        canScroll = { listState.canScrollForward || listState.canScrollBackward },
        onScrollabilityChanged = onScrollabilityChanged,
    )
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(bottom = 32.dp + LocalBottomOverlayHeight.current),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item(key = "artist-header") {
            Column(Modifier.fillMaxWidth()) {
                BoxWithConstraints(
                    modifier =
                        Modifier.fillMaxWidth().height(320.dp + MUSIC_DETAIL_TOP_CONTENT_PADDING)
                ) {
                    Box(
                        Modifier.fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        palette.background.copy(alpha = .92f),
                                        palette.surface.copy(alpha = .58f),
                                        MaterialTheme.colorScheme.background,
                                        MaterialTheme.colorScheme.background,
                                    )
                                )
                            )
                    )
                    val artworkSize = (maxWidth - 32.dp).coerceAtMost(272.dp).coerceAtLeast(0.dp)
                    Box(
                        modifier =
                            Modifier.fillMaxSize().padding(top = MUSIC_DETAIL_TOP_CONTENT_PADDING),
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(
                            modifier = Modifier.size(artworkSize),
                            shape = RoundedCornerShape(22.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                        ) {
                            MusicArtwork(
                                artist,
                                session,
                                modifier = Modifier.fillMaxSize(),
                                contentDescription = artist.name,
                                requestedSize = 560,
                                shape = RoundedCornerShape(22.dp),
                                fallbackGlyph = "★",
                            )
                        }
                    }
                }
                Column(
                    Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(11.dp),
                ) {
                    Text(
                        artist.name,
                        style = MaterialTheme.typography.headlineLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        stringResource(R.string.music_artist_summary, albums.size, data.trackCount),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val compact = maxWidth < 600.dp
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (compact) {
                                PlaylistPickerButton(
                                    repository,
                                    session,
                                    artist,
                                    tracks,
                                    openRequest = playlistPickerRequest,
                                    showTrigger = false,
                                )
                                IconButton(
                                    onClick = { moreOpen = true },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(
                                        painterResource(
                                            LucideR.drawable.lucide_ic_ellipsis_vertical
                                        ),
                                        contentDescription = stringResource(R.string.show_more),
                                    )
                                }
                            } else {
                                IconButton(onClick = onFollow, modifier = Modifier.size(48.dp)) {
                                    Icon(
                                        painterResource(LucideR.drawable.lucide_ic_bookmark),
                                        contentDescription =
                                            stringResource(
                                                if (artist.following == true)
                                                    R.string.music_following
                                                else R.string.follow
                                            ),
                                        tint =
                                            if (artist.following == true) accent
                                            else MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                                MusicDetailFavoriteButton(artist, accent, onFavorite)
                                PlaylistPickerButton(
                                    repository,
                                    session,
                                    artist,
                                    tracks,
                                    openRequest = playlistPickerRequest,
                                )
                                IconButton(
                                    onClick = onAddToQueue,
                                    enabled = data.trackCount > 0 && !tracksLoading,
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(
                                        painterResource(LucideR.drawable.lucide_ic_list_plus),
                                        contentDescription =
                                            stringResource(R.string.music_add_to_queue),
                                        tint = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                            Spacer(Modifier.weight(1f))
                            MusicPlaybackButtons(
                                onShuffle = onShuffleAll,
                                onPlay = onPlayAll,
                                shuffleLabel = R.string.music_shuffle_artist_tracks,
                                playLabel = R.string.music_play_all_artist_tracks,
                                palette = palette,
                                enabled = !tracksLoading,
                                loading = tracksLoading,
                                showShuffle = !compact,
                            )
                        }
                    }
                    if (moreOpen) {
                        MusicDetailActionSheet(
                            item = artist,
                            subtitle = stringResource(R.string.music_artist),
                            session = session,
                            shuffleLabel = R.string.music_shuffle_artist_tracks,
                            queueLabel = R.string.music_add_to_queue,
                            shuffleEnabled = !tracksLoading,
                            queueEnabled = data.trackCount > 0 && !tracksLoading,
                            onFavorite = {
                                moreOpen = false
                                onFavorite()
                            },
                            onFollow = {
                                moreOpen = false
                                onFollow()
                            },
                            onShuffle = {
                                moreOpen = false
                                onShuffleAll()
                            },
                            onAddToPlaylist = {
                                moreOpen = false
                                playlistPickerRequest += 1
                            },
                            onAddToQueue = {
                                moreOpen = false
                                onAddToQueue()
                            },
                            onDismiss = { moreOpen = false },
                        )
                    }
                    if (tracksError)
                        Text(
                            stringResource(R.string.music_tracks_load_failed),
                            color = MaterialTheme.colorScheme.error,
                        )
                }
            }
        }
        if (artist.genres.isNotEmpty() || !artist.overview.isNullOrBlank()) {
            item(key = "artist-details") {
                ArtistDetails(artist)
            }
        }
        val releaseGroups = albums.groupBy { releaseLabel(it) }
        releaseGroups.forEach { (label, groupedAlbums) ->
            item(key = "artist-release-$label") {
                MusicSection(
                    label.ifBlank { stringResource(R.string.music_albums) },
                    groupedAlbums,
                    session,
                    onAlbumClick,
                )
            }
        }
        if (data.appearsIn.isNotEmpty()) {
            item(key = "artist-appears-in") {
                MusicSection(
                    stringResource(R.string.music_appears_in),
                    data.appearsIn,
                    session,
                    onAlbumClick,
                )
            }
        }
        if (data.relatedArtists.isNotEmpty()) {
            item(key = "artist-related") {
                MusicSection(
                    stringResource(R.string.music_similar_artists),
                    data.relatedArtists,
                    session,
                    onArtistClick,
                    artistItems = true,
                )
            }
        }
        if (tracks.isNotEmpty()) {
            item(key = "artist-tracks-header") {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.music_tracks),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            itemsIndexed(tracks, key = { _, track -> "artist-track-${track.id}" }) { index, track ->
                AudioTrackRow(
                    item = track,
                    isCurrent = track.id == currentTrackId,
                    onClick = { onTrackClick(tracks, index) },
                    onAddToPlaylist = { showTrigger, openRequest ->
                        PlaylistPickerButton(
                            repository,
                            session,
                            track,
                            listOf(track),
                            showTrigger = showTrigger,
                            openRequest = openRequest,
                        )
                    },
                    accentColor = accent,
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
            }
        }
    }
}

@Composable
private fun ArtistDetails(artist: MediaItem) {
    val palette =
        remember(artist.id, artist.imageBlurHashes["Primary"]) { musicArtworkPalette(artist) }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (artist.genres.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(artist.genres.distinct().take(8), key = { it }) { genre ->
                    AssistChip(
                        onClick = {},
                        label = { Text(genre, maxLines = 1) },
                        colors = AssistChipDefaults.assistChipColors(labelColor = palette.accent),
                        border = BorderStroke(1.dp, palette.accent.copy(alpha = .46f)),
                    )
                }
            }
        }
        artist.overview?.takeIf(String::isNotBlank)?.let {
            ExpandableDescription(
                description = it,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}

@Composable
private fun MusicDetailFavoriteButton(item: MediaItem, accent: Color, onFavorite: () -> Unit) {
    IconButton(onClick = onFavorite, modifier = Modifier.size(48.dp)) {
        Icon(
            painterResource(LucideR.drawable.lucide_ic_heart),
            contentDescription =
                stringResource(
                    if (item.favorite) R.string.remove_favorite else R.string.add_favorite
                ),
            tint = if (item.favorite) accent else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun MusicDetailActionSheet(
    item: MediaItem,
    subtitle: String?,
    session: AuthSession,
    shuffleLabel: Int,
    queueLabel: Int,
    onFavorite: () -> Unit,
    onShuffle: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onAddToQueue: () -> Unit,
    onFollow: (() -> Unit)? = null,
    onGoToArtist: (() -> Unit)? = null,
    shuffleEnabled: Boolean = true,
    queueEnabled: Boolean = true,
    onDismiss: () -> Unit,
) {
    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        scrimColor = androidx.compose.ui.graphics.Color.Black.copy(alpha = .58f),
    ) {
        Column(
            Modifier.fillMaxWidth()
                .heightIn(max = 620.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MusicArtwork(
                    item = item,
                    session = session,
                    modifier = Modifier.size(72.dp),
                    contentDescription = item.name,
                    requestedSize = 256,
                    shape = RoundedCornerShape(10.dp),
                )
                Column(Modifier.weight(1f).padding(start = 16.dp)) {
                    Text(
                        item.name,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    subtitle?.takeIf(String::isNotBlank)?.let {
                        Text(
                            it,
                            modifier = Modifier.padding(top = 4.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            MusicSheetAction(
                LucideR.drawable.lucide_ic_shuffle,
                stringResource(shuffleLabel),
                onShuffle,
                enabled = shuffleEnabled,
            )
            MusicSheetAction(
                LucideR.drawable.lucide_ic_heart,
                stringResource(
                    if (item.favorite) R.string.remove_favorite else R.string.add_favorite
                ),
                onFavorite,
            )
            if (onFollow != null) {
                MusicSheetAction(
                    LucideR.drawable.lucide_ic_bookmark,
                    stringResource(
                        if (item.following == true) R.string.unfollow else R.string.follow
                    ),
                    onFollow,
                )
            }
            MusicSheetAction(
                LucideR.drawable.lucide_ic_circle_plus,
                stringResource(R.string.add_to_playlist),
                onAddToPlaylist,
            )
            MusicSheetAction(
                LucideR.drawable.lucide_ic_list_plus,
                stringResource(queueLabel),
                onAddToQueue,
                enabled = queueEnabled,
            )
            if (onGoToArtist != null) {
                MusicSheetAction(
                    LucideR.drawable.lucide_ic_users,
                    stringResource(R.string.music_artist),
                    onGoToArtist,
                )
            }
        }
    }
}

@Composable
private fun MusicSheetAction(
    icon: Int,
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val color =
        if (enabled) MaterialTheme.colorScheme.onSurface
        else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(28.dp),
            tint = color,
        )
        Text(
            label,
            modifier = Modifier.padding(start = 18.dp),
            color = color,
            style = MaterialTheme.typography.titleMedium,
        )
    }
}

private fun releaseLabel(item: MediaItem): String {
    val secondary = item.albumSecondaryTypes.firstOrNull()?.trim().orEmpty()
    return secondary.ifBlank { item.albumType?.trim().orEmpty() }
}

private fun LazyListLayoutInfo.isAlbumTrackUnobscured(
    trackId: String,
    topOverlayHeightPx: Int,
    bottomOverlayHeightPx: Int,
): Boolean {
    val item = visibleItemsInfo.firstOrNull { it.key == "track-$trackId" } ?: return false
    return item.offset >= viewportStartOffset + topOverlayHeightPx &&
        item.offset + item.size <= viewportEndOffset - bottomOverlayHeightPx
}

private fun albumTrackListIndex(
    grouped: Map<Int, List<MediaItem>>,
    selectedTrackId: String?,
): Int {
    if (selectedTrackId.isNullOrBlank()) return -1
    var index = 1
    grouped.forEach { (_, discTracks) ->
        if (grouped.size > 1) index += 1
        val selected = discTracks.indexOfFirst { it.id == selectedTrackId }
        if (selected >= 0) return index + selected
        index += discTracks.size
    }
    return -1
}

@Composable
private fun MusicSection(
    title: String,
    items: List<MediaItem>,
    session: AuthSession,
    onClick: (String) -> Unit,
    artistItems: Boolean = false,
) {
    val uniqueItems = items.distinctBy { it.id }
    if (uniqueItems.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        Spacer(Modifier.height(10.dp))
        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(uniqueItems, key = { it.id }) { item ->
                if (artistItems) {
                    MusicArtistCard(item, session, onClick = { onClick(item.id) })
                } else {
                    AudioCard(
                        item = item,
                        session = session,
                        onClick = { onClick(item.id) },
                        width = 156.dp,
                    )
                }
            }
        }
    }
}

@Composable
private fun MusicErrorState(modifier: Modifier, message: String, onRetry: () -> Unit) {
    IllustratedStatus(
        title = message,
        modifier = modifier,
        onRetry = onRetry,
    )
}
