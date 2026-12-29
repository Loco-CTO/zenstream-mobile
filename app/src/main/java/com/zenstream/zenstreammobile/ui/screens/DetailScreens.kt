package com.zenstream.zenstreammobile.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.composables.icons.lucide.R as LucideR
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.data.CatalogRepository
import com.zenstream.zenstreammobile.data.imageBlurHash
import com.zenstream.zenstreammobile.data.imageUrl
import com.zenstream.zenstreammobile.data.landscapeImageType
import com.zenstream.zenstreammobile.data.posterImageType
import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.model.BazarrSearchResult
import com.zenstream.zenstreammobile.model.BazarrStatus
import com.zenstream.zenstreammobile.model.DetailData
import com.zenstream.zenstreammobile.model.MediaItem
import com.zenstream.zenstreammobile.model.MediaPerson
import com.zenstream.zenstreammobile.model.MediaSource
import com.zenstream.zenstreammobile.model.MediaStream
import com.zenstream.zenstreammobile.model.PlaybackTrackSelection
import com.zenstream.zenstreammobile.offline.DownloadRemovalDialog
import com.zenstream.zenstreammobile.offline.DownloadSpec
import com.zenstream.zenstreammobile.offline.DownloadStatus
import com.zenstream.zenstreammobile.offline.DownloadedBadge
import com.zenstream.zenstreammobile.offline.LocalDownloadStatuses
import com.zenstream.zenstreammobile.offline.SeasonDownloadActivity
import com.zenstream.zenstreammobile.offline.SeasonDownloadButton
import com.zenstream.zenstreammobile.offline.collectionDownloadStates
import com.zenstream.zenstreammobile.offline.seasonDownloadActivity
import com.zenstream.zenstreammobile.ui.DetailViewModel
import com.zenstream.zenstreammobile.ui.components.AppModalBottomSheet
import com.zenstream.zenstreammobile.ui.components.BlurHashAsyncImage
import com.zenstream.zenstreammobile.ui.components.DetailMoreMenu
import com.zenstream.zenstreammobile.ui.components.ExpandableDescription
import com.zenstream.zenstreammobile.ui.components.IllustratedStatus
import com.zenstream.zenstreammobile.ui.components.MediaCard
import com.zenstream.zenstreammobile.ui.components.SheetHeading
import com.zenstream.zenstreammobile.ui.components.SheetOption
import com.zenstream.zenstreammobile.ui.components.StatusArt
import com.zenstream.zenstreammobile.ui.components.progressPercent
import com.zenstream.zenstreammobile.ui.detailPlaybackTarget
import com.zenstream.zenstreammobile.ui.detailSharePath
import com.zenstream.zenstreammobile.ui.navigation.LocalBottomOverlayHeight
import java.util.Locale
import kotlinx.coroutines.delay

@Composable
fun DetailScreen(
    repository: CatalogRepository,
    session: AuthSession,
    itemId: String,
    outerPadding: PaddingValues,
    onBack: () -> Unit,
    onOpenItem: (MediaItem) -> Unit,
    onPlay: (MediaItem, PlaybackTrackSelection?) -> Unit,
    onCopyShareLink: ((String) -> Unit)? = null,
) {
    val vm: DetailViewModel =
        viewModel(
            key =
                "detail-${session.serverUrl}-${session.userId}-$itemId-${com.zenstream.zenstreammobile.offline.LocalDownloadUi.current?.runtime?.connection?.state?.collectAsStateWithLifecycle()?.value?.mode}",
            factory = DetailViewModel.Factory(repository, session, itemId),
        )
    val state by vm.uiState.collectAsStateWithLifecycle()
    if (state.data != null) {
        LaunchedEffect(vm) { vm.onDetailComposed() }
    }
    LaunchedEffect(vm, state.trackSource, state.loading) {
        val source = state.trackSource ?: return@LaunchedEffect
        if (!state.loading) {
            withFrameNanos {}
            vm.loadSubtitleAvailability(source)
        }
    }
    val title = state.data?.item?.name.orEmpty()
    val parentSeries = state.data?.takeIf { it.item.type == "Episode" }?.parentSeries
    val isEpisode = state.data?.item?.type == "Episode"
    var detailScrolled by remember(itemId) { mutableStateOf(false) }

    Box(
        modifier =
            Modifier.fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(outerPadding)
    ) {
        when {
            state.loading && state.data == null -> CenterLoading(PaddingValues())
            state.error && state.data == null ->
                ErrorState(
                    PaddingValues(),
                    if (state.notFound) R.string.status_title_not_found
                    else R.string.detail_load_failed,
                    vm::load,
                    if (state.notFound) StatusArt.NotFound else StatusArt.ServerUnavailable,
                )

            state.data != null ->
                DetailContent(
                    data = state.data!!,
                    session = session,
                    padding = PaddingValues(),
                    loading = state.seasonLoading,
                    isRefreshing =
                        shouldShowDetailRefresh(
                            isLoading = state.loading,
                            seasonLoading = state.seasonLoading,
                            hasData = state.data != null,
                        ),
                    actionBusy = state.actionBusy,
                    actionError = state.actionError,
                    onPlay = { item -> onPlay(item, vm.playbackTrackSelection()) },
                    onOpenItem = onOpenItem,
                    onRefresh = vm::load,
                    onSelectSeason = vm::selectSeason,
                    onTogglePlayed = vm::togglePlayed,
                    onToggleFavorite = vm::toggleFavorite,
                    onToggleFollowing = vm::toggleFollowing,
                    onToggleSeasonPlayed = vm::toggleSeasonPlayed,
                    onToggleSeasonFavorite = vm::toggleSeasonFavorite,
                    trackError = state.trackError,
                    trackSource = state.trackSource,
                    trackSelection = state.trackSelection,
                    onSelectAudioTrack = vm::selectAudioTrack,
                    onSelectSubtitleTrack = vm::selectSubtitleTrack,
                    bazarrStatus = state.bazarrStatus,
                    bazarrSearch = state.bazarrSearch,
                    bazarrBusy = state.bazarrBusy,
                    bazarrError = state.bazarrError,
                    onSearchBazarr = vm::searchBazarrSubtitles,
                    onDownloadBazarr = vm::downloadBazarrSubtitle,
                    onDetailScrolled = { detailScrolled = it },
                )
        }

        DetailOverlayTopBar(
            title =
                if (parentSeries != null) parentSeries.name
                else title.ifBlank { stringResource(R.string.detail_title) },
            parentSeries = parentSeries,
            visible = true,
            downloadItem = state.data?.item,
            scrolled = detailScrolled,
            showTitleWithoutScroll = isEpisode,
            backOnly = state.data == null,
            onBack = onBack,
            onOpenItem = onOpenItem,
            onCopyShareLink =
                onCopyShareLink?.let { copyShareLink ->
                    state.data?.let { data ->
                        { copyShareLink(detailSharePath(data.item, data.selectedSeasonId)) }
                    }
                },
        )
    }
}

@Composable
internal fun DetailContent(
    data: DetailData,
    session: AuthSession,
    padding: PaddingValues,
    loading: Boolean = false,
    isRefreshing: Boolean = false,
    actionBusy: Boolean,
    actionError: Boolean,
    onPlay: (MediaItem) -> Unit,
    onOpenItem: (MediaItem) -> Unit,
    onRefresh: () -> Unit = {},
    onSelectSeason: (String) -> Unit,
    onTogglePlayed: () -> Unit,
    onToggleFavorite: () -> Unit,
    onToggleFollowing: () -> Unit = {},
    onToggleSeasonPlayed: (String) -> Unit = {},
    onToggleSeasonFavorite: (String) -> Unit = {},
    trackError: Boolean = false,
    trackSource: MediaSource? = null,
    trackSelection: PlaybackTrackSelection? = null,
    onSelectAudioTrack: (Int) -> Unit = {},
    onSelectSubtitleTrack: (Int?) -> Unit = {},
    bazarrStatus: BazarrStatus? = null,
    bazarrSearch: BazarrSearchResult? = null,
    bazarrBusy: Boolean = false,
    bazarrError: Boolean = false,
    onSearchBazarr: () -> Unit = {},
    onDownloadBazarr: (String) -> Unit = {},
    onDetailScrolled: (Boolean) -> Unit = {},
) {
    val mediaItem = data.item
    val listState = androidx.compose.runtime.key(mediaItem.id) { rememberLazyListState() }
    ObserveDetailScroll(listState, onDetailScrolled)
    val restoredScroll = remember(listState) { listState.firstVisibleItemIndex > 0 }
    val deferBelowTracks = !restoredScroll && trackSelection != null && trackSource == null
    PullToRefreshLayout(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = Modifier.padding(padding),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag("detail_content_list"),
            state = listState,
            contentPadding = PaddingValues(bottom = 28.dp + LocalBottomOverlayHeight.current),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item {
                DetailHero(mediaItem, data.parentSeries, session)
                if (mediaItem.type != "BoxSet") {
                    Spacer(Modifier.height(18.dp))
                    DetailActions(
                        item = mediaItem,
                        busy = actionBusy,
                        onPlay = { onPlay(playTarget(data)) },
                        onTogglePlayed = onTogglePlayed,
                        onToggleFavorite = onToggleFavorite,
                        onToggleFollowing = onToggleFollowing,
                    )
                    if (
                        mediaItem.type in setOf("Movie", "Episode") &&
                            trackSource != null &&
                            trackSelection != null
                    ) {
                        DetailTrackChoices(
                            source = trackSource,
                            selection = trackSelection,
                            onSelectAudio = onSelectAudioTrack,
                            onSelectSubtitle = onSelectSubtitleTrack,
                            bazarrStatus = bazarrStatus,
                            bazarrSearch = bazarrSearch,
                            bazarrBusy = bazarrBusy,
                            bazarrError = bazarrError,
                            onSearchBazarr = onSearchBazarr,
                            onDownloadBazarr = onDownloadBazarr,
                        )
                    }
                    if (trackError) {
                        Text(
                            stringResource(R.string.detail_tracks_failed),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        androidx.compose.material3.TextButton(onClick = onRefresh) {
                            Text(stringResource(R.string.retry))
                        }
                    } else if (trackSource == null && mediaItem.type in setOf("Movie", "Episode")) {
                        Text(
                            stringResource(R.string.loading),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (actionError) {
                        Text(
                            stringResource(R.string.detail_action_failed),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        )
                    }
                }
            }
            // Keep everything below the pending selectors in place until their layout is known.
            if (deferBelowTracks) return@LazyColumn
            if (mediaItem.genres.isNotEmpty()) {
                item { GenreRow(mediaItem.genres) }
            }
            mediaItem.overview
                ?.takeIf { it.isNotBlank() }
                ?.let { overview ->
                    item {
                        ExpandableDescription(
                            description = overview,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        )
                    }
                }
            if (mediaItem.type == "Series" || mediaItem.type == "Episode") {
                item {
                    EpisodeSection(
                        data = data,
                        session = session,
                        loading = loading,
                        actionBusy = actionBusy,
                        onSelectSeason = onSelectSeason,
                        onToggleSeasonPlayed = onToggleSeasonPlayed,
                        onToggleSeasonFavorite = onToggleSeasonFavorite,
                        onOpenItem = onOpenItem,
                    )
                }
            }
            if (mediaItem.type == "BoxSet") {
                item {
                    CollectionSection(
                        items = data.collectionItems,
                        session = session,
                        onOpenItem = onOpenItem,
                    )
                }
            }
            if (mediaItem.people.any { it.creditType == "cast" || it.creditType == "crew" }) {
                item { PeopleSection(mediaItem.people, session) }
            }
            if (data.similar.isNotEmpty()) {
                item {
                    SectionTitle(R.string.more_like_this)
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(data.similar.distinctBy { it.id }, key = { it.id }) { similar ->
                            MediaCard(
                                similar,
                                session,
                                wide = false,
                                onClick = onOpenItem,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CollectionSection(
    items: List<MediaItem>,
    session: AuthSession,
    onOpenItem: (MediaItem) -> Unit,
) {
    val uniqueItems = items.distinctBy { it.id }
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            stringResource(R.string.collection_item_count, uniqueItems.size),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = .82f),
            modifier = Modifier.semantics { heading() },
        )
        if (uniqueItems.isEmpty()) {
            Text(
                stringResource(R.string.collection_empty),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            uniqueItems.chunked(2).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    rowItems.forEach { item ->
                        Box(Modifier.weight(1f)) {
                            MediaCard(
                                item = item,
                                session = session,
                                wide = false,
                                onClick = onOpenItem,
                                showRating = true,
                                gridCard = true,
                            )
                        }
                    }
                    if (rowItems.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun BazarrMatchRow(
    match: com.zenstream.zenstreammobile.model.BazarrSubtitleMatch,
    busy: Boolean,
    onDownload: (String) -> Unit,
) {
    val missingValue = "—"
    val release = match.releaseName?.trim()?.takeIf(String::isNotEmpty) ?: missingValue
    val score =
        match.score?.let { value ->
            if (!value.isFinite()) {
                missingValue
            } else if (value % 1.0 == 0.0) {
                "${value.toInt()}%"
            } else {
                "$value%"
            }
        } ?: missingValue
    val metadata =
        listOf(
                score,
                match.language?.trim()?.takeIf(String::isNotEmpty) ?: missingValue,
                match.provider?.trim()?.takeIf(String::isNotEmpty) ?: missingValue,
                match.uploader?.trim()?.takeIf(String::isNotEmpty) ?: missingValue,
            )
            .joinToString(" · ")
    Surface(color = MaterialTheme.colorScheme.surface, shape = MaterialTheme.shapes.small) {
        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .padding(start = 12.dp, top = 8.dp, end = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    release,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    metadata,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = { onDownload(match.matchId) }, enabled = !busy) {
                Text(stringResource(R.string.bazarr_download))
            }
        }
    }
}

private enum class DetailTrackPicker {
    Audio,
    Subtitles,
    SubtitleDownloader,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DetailTrackChoices(
    source: MediaSource,
    selection: PlaybackTrackSelection,
    onSelectAudio: (Int) -> Unit,
    onSelectSubtitle: (Int?) -> Unit,
    bazarrStatus: BazarrStatus?,
    bazarrSearch: BazarrSearchResult?,
    bazarrBusy: Boolean,
    bazarrError: Boolean,
    onSearchBazarr: () -> Unit,
    onDownloadBazarr: (String) -> Unit,
) {
    val audio = remember(source) { source.mediaStreams.filter { it.type.equals("audio", true) } }
    val subtitles =
        remember(source) { source.mediaStreams.filter { it.type.equals("subtitle", true) } }
    val subtitleDownloaderAvailable = isSubtitleDownloaderAvailable(bazarrStatus)
    var picker by remember(source.id) { mutableStateOf<DetailTrackPicker?>(null) }
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (audio.size > 1) {
            DetailTrackPickerRow(
                label = stringResource(R.string.audio_track),
                value =
                    audio
                        .firstOrNull { it.index == selection.audioStreamId }
                        ?.let { detailTrackLabel(it) }
                        ?: stringResource(
                            R.string.player_audio_track_format,
                            selection.audioStreamId ?: 0,
                        ),
                onClick = { picker = DetailTrackPicker.Audio },
            )
        }
        if (subtitles.isNotEmpty() || subtitleDownloaderAvailable) {
            DetailTrackPickerRow(
                label = stringResource(R.string.subtitle_track),
                value =
                    subtitles
                        .firstOrNull { it.index == selection.subtitleStreamIndex }
                        ?.let { detailTrackLabel(it) } ?: stringResource(R.string.subtitles_off),
                onClick = { picker = DetailTrackPicker.Subtitles },
            )
        }
    }
    val currentPicker = picker ?: return
    val title =
        stringResource(
            when (currentPicker) {
                DetailTrackPicker.Audio -> R.string.audio_track
                DetailTrackPicker.Subtitles -> R.string.subtitle_track
                DetailTrackPicker.SubtitleDownloader -> R.string.bazarr_subtitles
            }
        )
    AppModalBottomSheet(onDismissRequest = { picker = null }) {
        Column(
            modifier =
                Modifier.fillMaxWidth()
                    .then(
                        if (currentPicker == DetailTrackPicker.SubtitleDownloader) Modifier
                        else Modifier.verticalScroll(rememberScrollState())
                    )
                    .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SheetHeading(
                title,
                when (currentPicker) {
                    DetailTrackPicker.Audio -> LucideR.drawable.lucide_ic_audio_lines
                    DetailTrackPicker.Subtitles -> LucideR.drawable.lucide_ic_captions
                    DetailTrackPicker.SubtitleDownloader -> LucideR.drawable.lucide_ic_search
                },
            )
            when (currentPicker) {
                DetailTrackPicker.SubtitleDownloader ->
                    BazarrDownloaderSheetContent(
                        status = bazarrStatus,
                        search = bazarrSearch,
                        busy = bazarrBusy,
                        error = bazarrError,
                        onSearch = onSearchBazarr,
                        onDownload = onDownloadBazarr,
                    )

                DetailTrackPicker.Subtitles -> {
                    SheetOption(
                        label = stringResource(R.string.subtitles_off),
                        selected = selection.subtitleStreamIndex == null,
                        onClick = {
                            picker = null
                            onSelectSubtitle(null)
                        },
                    )
                    if (subtitleDownloaderAvailable) {
                        SheetOption(
                            label = stringResource(R.string.bazarr_find_subtitles),
                            selected = null,
                            icon = LucideR.drawable.lucide_ic_search,
                            iconContentDescription =
                                stringResource(R.string.bazarr_search_subtitles_description),
                            onClick = { picker = DetailTrackPicker.SubtitleDownloader },
                        )
                    }
                    subtitles.forEach { stream ->
                        SheetOption(
                            label = detailTrackLabel(stream),
                            selected = selection.subtitleStreamIndex == stream.index,
                            onClick = {
                                picker = null
                                onSelectSubtitle(stream.index)
                            },
                        )
                    }
                }

                DetailTrackPicker.Audio ->
                    audio.forEach { stream ->
                        SheetOption(
                            label = detailTrackLabel(stream),
                            selected = selection.audioStreamId == stream.index,
                            onClick = {
                                picker = null
                                onSelectAudio(stream.index)
                            },
                        )
                    }
            }
        }
    }
}

private fun isSubtitleDownloaderAvailable(status: BazarrStatus?): Boolean =
    status?.state == "matched" || status?.state == "download_started"

@Composable
private fun BazarrDownloaderSheetContent(
    status: BazarrStatus?,
    search: BazarrSearchResult?,
    busy: Boolean,
    error: Boolean,
    onSearch: () -> Unit,
    onDownload: (String) -> Unit,
) {
    val statusText =
        when {
            status?.state == "download_started" -> stringResource(R.string.bazarr_download_queued)
            status?.hasLocalSubtitle == true -> stringResource(R.string.bazarr_existing)
            else -> null
        }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        statusText?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Button(
            onClick = onSearch,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            } else {
                Icon(
                    painter = painterResource(LucideR.drawable.lucide_ic_search),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                stringResource(
                    if (busy) R.string.bazarr_searching else R.string.bazarr_find_subtitles
                )
            )
        }
        if (error) {
            Text(
                stringResource(R.string.bazarr_search_failed),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        search?.let { result ->
            if (result.matches.isEmpty()) {
                Text(
                    stringResource(R.string.bazarr_no_matches),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                result.matches.forEach { match ->
                    BazarrMatchRow(match = match, busy = busy, onDownload = onDownload)
                }
            }
        }
    }
}

@Composable
private fun DetailTrackPickerRow(label: String, value: String, onClick: () -> Unit) {
    Surface(
        modifier =
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onClick).semantics {
                role = Role.Button
            },
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Text(
                value,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp),
            )
        }
    }
}

@Composable
private fun detailTrackLabel(stream: MediaStream): String =
    stream.displayTitle
        ?: stream.language
        ?: stringResource(
            if (stream.type.equals("audio", true)) R.string.player_audio_track_format
            else R.string.player_subtitle_track_format,
            stream.index,
        )

private fun playTarget(data: DetailData): MediaItem = detailPlaybackTarget(data.item, data.episodes)

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun DetailOverlayTopBar(
    title: String,
    parentSeries: MediaItem? = null,
    visible: Boolean = true,
    scrolled: Boolean = false,
    showTitleWithoutScroll: Boolean = false,
    backOnly: Boolean = false,
    onBack: () -> Unit,
    onOpenItem: (MediaItem) -> Unit = {},
    onCopyShareLink: (() -> Unit)? = null,
    downloadItem: MediaItem? = null,
    modifier: Modifier = Modifier,
) {
    val scrimAlpha by
        animateFloatAsState(
            targetValue = if (scrolled) 1f else 0f,
            animationSpec = tween(durationMillis = 260),
            label = "detail overlay scrim",
        )
    AnimatedVisibility(
        visible = visible,
        modifier = Modifier.fillMaxWidth().zIndex(1f),
        enter =
            fadeIn(animationSpec = tween(durationMillis = 160)) +
                slideInVertically(
                    initialOffsetY = { -it / 3 },
                    animationSpec = tween(durationMillis = 220),
                ),
        exit =
            fadeOut(animationSpec = tween(durationMillis = 120)) +
                slideOutVertically(
                    targetOffsetY = { -it / 3 },
                    animationSpec = tween(durationMillis = 180),
                ),
    ) {
        Column(
            modifier =
                modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = scrimAlpha))
                    .testTag("detail_overlay_top_bar")
                    .windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("detail_overlay_back"),
                ) {
                    Icon(
                        painterResource(LucideR.drawable.lucide_ic_arrow_left),
                        stringResource(R.string.back),
                    )
                }
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    DetailOverlayTitle(
                        title = title,
                        parentSeries = parentSeries,
                        visible = !backOnly && (showTitleWithoutScroll || scrolled),
                        onOpenItem = onOpenItem,
                    )
                }
                if (!backOnly) com.zenstream.zenstreammobile.offline.DownloadButton(downloadItem)
                if (!backOnly && onCopyShareLink != null) {
                    IconButton(
                        onClick = onCopyShareLink,
                        modifier = Modifier.testTag("detail_overlay_share"),
                    ) {
                        Icon(
                            painterResource(LucideR.drawable.lucide_ic_share_2),
                            stringResource(R.string.copy_share_link),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailOverlayTitle(
    title: String,
    parentSeries: MediaItem?,
    visible: Boolean,
    onOpenItem: (MediaItem) -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        modifier = Modifier.fillMaxWidth(),
        enter = fadeIn(animationSpec = tween(durationMillis = 180)),
        exit = fadeOut(animationSpec = tween(durationMillis = 120)),
    ) {
        if (parentSeries == null) {
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Medium,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.Start,
                modifier =
                    Modifier.testTag("detail_overlay_title").semantics {
                        contentDescription = title
                    },
            )
        } else {
            TextButton(
                onClick = { onOpenItem(parentSeries) },
                modifier = Modifier.fillMaxWidth().testTag("detail_overlay_title"),
                contentPadding = PaddingValues(0.dp),
            ) {
                Text(
                    parentSeries.name,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Medium,
                    color = Color.White,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Start,
                    modifier =
                        Modifier.fillMaxWidth().semantics {
                            contentDescription = parentSeries.name
                        },
                )
            }
        }
    }
}

@Composable
private fun DetailHero(item: MediaItem, parentSeries: MediaItem?, session: AuthSession) {
    val backdropItem = if (item.backdropImageTags.isNotEmpty()) item else parentSeries
    val backdrop = backdropItem?.let {
        imageUrl(session.serverUrl, it, "Backdrop", 1280, 720)
    }
    val artworkType =
        if (item.type == "Episode") landscapeImageType(item) else posterImageType(item)
    val artwork = artworkType?.let { imageUrl(session.serverUrl, item, it, 480, 720) }
    Box(Modifier.fillMaxWidth().height(290.dp).background(Color.Black)) {
        AuthenticatedImage(
            url = backdrop,
            item = backdropItem ?: item,
            session = session,
            kind = "Backdrop",
            blurHash = backdropItem?.let { imageBlurHash(it, "Backdrop") },
            description = null,
            modifier = Modifier.fillMaxSize().alpha(.52f),
            scale = ContentScale.Crop,
        )
        Box(
            Modifier.fillMaxSize()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xFF080808))))
        )
        Row(
            modifier = Modifier.align(Alignment.BottomStart).padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            AuthenticatedImage(
                url = artwork,
                item = item,
                session = session,
                blurHash = artworkType?.let { imageBlurHash(item, it) },
                description = stringResource(R.string.poster_description, item.name),
                modifier =
                    Modifier.width(if (item.type == "Episode") 170.dp else 104.dp)
                        .aspectRatio(if (item.type == "Episode") 16f / 9f else 2f / 3f)
                        .clip(RoundedCornerShape(8.dp)),
                scale = if (item.type == "Episode") ContentScale.Fit else ContentScale.Crop,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                if (item.type == "Episode") {
                    Text(
                        stringResource(
                            R.string.season_episode,
                            item.parentIndexNumber ?: 0,
                            item.indexNumber ?: 0,
                        ),
                        color = Color.White.copy(alpha = .7f),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                Text(
                    item.name,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
                Metadata(item)
            }
        }
    }
}

@Composable
private fun Metadata(item: MediaItem) {
    val parts = buildList {
        item.communityRating?.let { add(stringResource(R.string.rating_value, it)) }
        item.productionYear?.let { add(stringResource(R.string.year, it)) }
        item.officialRating?.let { add(it) }
        item.runtimeTicks?.let {
            val minutes = (it / 10_000_000L / 60L).toInt()
            if (minutes > 0) add(stringResource(R.string.runtime_minutes, minutes))
        }
        item.studios.firstOrNull()?.let(::add)
    }
    if (parts.isNotEmpty()) {
        Text(
            parts.joinToString("  •  "),
            color = Color.White.copy(alpha = .65f),
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun DetailActions(
    item: MediaItem,
    busy: Boolean,
    onPlay: () -> Unit,
    onTogglePlayed: () -> Unit,
    onToggleFavorite: () -> Unit,
    onToggleFollowing: () -> Unit,
) {
    val watchedLabel =
        stringResource(if (item.played) R.string.mark_unwatched else R.string.mark_watched)
    val favoriteLabel =
        stringResource(if (item.favorite) R.string.remove_favorite else R.string.add_favorite)
    val followable = item.type == "Movie" || item.type == "Series"
    val followingLabel =
        stringResource(if (item.following == true) R.string.unfollow else R.string.follow)
    val active = MaterialTheme.colorScheme.primary
    val inactive = MaterialTheme.colorScheme.onSurfaceVariant
    val favoriteColor = if (item.favorite) active else inactive
    val followingColor = if (item.following == true) active else inactive
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth < 360.dp
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(onClick = onPlay, enabled = !busy) {
                Icon(
                    painterResource(LucideR.drawable.lucide_ic_play),
                    stringResource(R.string.play_description, item.name),
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.play))
            }
            IconButton(onClick = onTogglePlayed, enabled = !busy) {
                Icon(
                    painterResource(LucideR.drawable.lucide_ic_check),
                    watchedLabel,
                    tint = if (item.played) active else inactive,
                )
            }
            if (compact) {
                DetailMoreMenu(stringResource(R.string.show_more), enabled = !busy) { dismiss ->
                    DropdownMenuItem(
                        text = { Text(favoriteLabel) },
                        leadingIcon = {
                            Icon(
                                painterResource(LucideR.drawable.lucide_ic_heart),
                                null,
                                tint = favoriteColor,
                            )
                        },
                        onClick = {
                            dismiss()
                            onToggleFavorite()
                        },
                    )
                    if (followable) {
                        DropdownMenuItem(
                            text = { Text(followingLabel) },
                            leadingIcon = {
                                Icon(
                                    painterResource(LucideR.drawable.lucide_ic_bookmark),
                                    null,
                                    tint = followingColor,
                                )
                            },
                            onClick = {
                                dismiss()
                                onToggleFollowing()
                            },
                        )
                    }
                }
            } else {
                IconButton(onClick = onToggleFavorite, enabled = !busy) {
                    Icon(
                        painterResource(LucideR.drawable.lucide_ic_heart),
                        favoriteLabel,
                        tint = favoriteColor,
                    )
                }
                if (followable) {
                    IconButton(onClick = onToggleFollowing, enabled = !busy) {
                        Icon(
                            painterResource(LucideR.drawable.lucide_ic_bookmark),
                            followingLabel,
                            tint = followingColor,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GenreRow(genres: List<String>) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        genres.forEach { genre ->
            FilterChip(selected = false, onClick = {}, label = { Text(genre) })
        }
    }
}

@Composable
private fun EpisodeSection(
    data: DetailData,
    session: AuthSession,
    loading: Boolean,
    actionBusy: Boolean,
    onSelectSeason: (String) -> Unit,
    onToggleSeasonPlayed: (String) -> Unit,
    onToggleSeasonFavorite: (String) -> Unit,
    onOpenItem: (MediaItem) -> Unit,
) {
    val seasons = data.seasons.distinctBy { it.id }
    val selected = seasons.firstOrNull { it.id == data.selectedSeasonId } ?: seasons.singleOrNull()
    val downloadCollection =
        if (seasons.isEmpty()) data.parentSeries ?: data.item.takeIf { it.type == "Series" }
        else selected
    var pendingRemoval by remember(data.item.id) { mutableStateOf<DownloadSpec?>(null) }
    val loadingDescription = stringResource(R.string.loading)
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.episodes_label),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = .82f),
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            if (seasons.size <= 1 && !loading && data.episodes.isNotEmpty()) {
                downloadCollection?.let {
                    SeasonDownloadButton(
                        it,
                        data.episodes,
                        enabled = !actionBusy,
                        onDelete = { spec -> pendingRemoval = spec },
                    )
                }
            }
        }
        if (seasons.size > 1) {
            SeasonPicker(
                seasons = seasons,
                selected = selected,
                episodes = data.episodes,
                seriesId =
                    if (data.item.type == "Series") data.item.id
                    else data.parentSeries?.id ?: data.item.seriesId,
                loading = loading,
                actionBusy = actionBusy,
                onSelectSeason = onSelectSeason,
                onToggleSeasonPlayed = onToggleSeasonPlayed,
                onToggleSeasonFavorite = onToggleSeasonFavorite,
                onDelete = { pendingRemoval = it },
            )
        }
    }
    pendingRemoval?.let { DownloadRemovalDialog(it) { pendingRemoval = null } }
    Spacer(Modifier.height(4.dp))
    if (loading) {
        Box(
            modifier =
                Modifier.fillMaxWidth().height(128.dp).semantics {
                    contentDescription = loadingDescription
                },
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
        }
    } else if (data.episodes.isEmpty()) {
        Text(
            stringResource(R.string.no_episodes),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    } else {
        Column(
            Modifier.padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            data.episodes.forEach { episode ->
                EpisodeRow(episode, session, onClick = { onOpenItem(episode) })
            }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun SeasonPicker(
    seasons: List<MediaItem>,
    selected: MediaItem?,
    episodes: List<MediaItem>,
    seriesId: String?,
    loading: Boolean,
    actionBusy: Boolean,
    onSelectSeason: (String) -> Unit,
    onToggleSeasonPlayed: (String) -> Unit,
    onToggleSeasonFavorite: (String) -> Unit,
    onDelete: (DownloadSpec) -> Unit,
) {
    var expanded by remember(selected?.id) { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        Surface(
            modifier =
                Modifier.fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(enabled = !loading) { expanded = true }
                    .semantics { role = Role.Button },
            color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shape = MaterialTheme.shapes.small,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    selected?.let {
                        seasonChipLabel(
                            it.indexNumber,
                            it.name,
                            stringResource(R.string.season_number),
                        )
                    } ?: stringResource(R.string.season_number, 0),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
                selected?.let { DownloadedBadge(it.id, Modifier.padding(end = 8.dp)) }
                Icon(
                    painter =
                        painterResource(
                            if (expanded) LucideR.drawable.lucide_ic_chevron_up
                            else LucideR.drawable.lucide_ic_chevron_down
                        ),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (expanded) {
            val parentStates = seriesId?.let { collectionDownloadStates(it) }
            val parentActivity = seasonDownloadActivity(parentStates.orEmpty())
            val parentStatus = seriesId?.let { LocalDownloadStatuses.current?.get(it) }
            val parentSaved =
                parentStatus == DownloadStatus.ContainsDownloads &&
                    parentActivity == SeasonDownloadActivity.Idle &&
                    parentStates?.contains("complete") == true
            AppModalBottomSheet(onDismissRequest = { expanded = false }) {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().testTag("season_drawer_list"),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    item {
                        Text(
                            stringResource(R.string.select_season),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier =
                                Modifier.padding(horizontal = 4.dp, vertical = 4.dp).semantics {
                                    heading()
                                },
                        )
                    }
                    items(seasons.distinctBy { it.id }, key = { it.id }) { season ->
                        val isSelected = season.id == selected?.id
                        val seasonWatchedLabel =
                            stringResource(
                                if (season.played) R.string.mark_unwatched
                                else R.string.mark_watched
                            )
                        val seasonFavoriteLabel =
                            stringResource(
                                if (season.favorite) R.string.remove_favorite
                                else R.string.add_favorite
                            )
                        Surface(
                            modifier =
                                Modifier.fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clickable(enabled = !loading && !actionBusy) {
                                        expanded = false
                                        onSelectSeason(season.id)
                                    }
                                    .semantics { this.selected = isSelected },
                            color =
                                if (isSelected) MaterialTheme.colorScheme.primaryContainer
                                else Color.Transparent,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            shape = MaterialTheme.shapes.small,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    seasonChipLabel(
                                        season.indexNumber,
                                        season.name,
                                        stringResource(R.string.season_number),
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = if (isSelected) FontWeight.Medium else null,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(
                                    onClick = { onToggleSeasonPlayed(season.id) },
                                    enabled = !loading && !actionBusy,
                                    modifier =
                                        Modifier.semantics {
                                            contentDescription = seasonWatchedLabel
                                        },
                                ) {
                                    Icon(
                                        painter = painterResource(LucideR.drawable.lucide_ic_check),
                                        contentDescription = null,
                                        tint =
                                            if (season.played) MaterialTheme.colorScheme.onSurface
                                            else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                IconButton(
                                    onClick = { onToggleSeasonFavorite(season.id) },
                                    enabled = !loading && !actionBusy,
                                    modifier =
                                        Modifier.semantics {
                                            contentDescription = seasonFavoriteLabel
                                        },
                                ) {
                                    Icon(
                                        painter = painterResource(LucideR.drawable.lucide_ic_heart),
                                        contentDescription = null,
                                        tint =
                                            if (season.favorite) MaterialTheme.colorScheme.onSurface
                                            else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (seriesId == null || parentStates != null) {
                                    SeasonDownloadButton(
                                        season,
                                        episodes = if (isSelected && !loading) episodes else null,
                                        enabled = !loading && !actionBusy,
                                        parentActivity = parentActivity,
                                        parentSaved = parentSaved,
                                        onBeforeAction = { expanded = false },
                                        onDelete = onDelete,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun seasonChipLabel(indexNumber: Int?, name: String, numberedFormat: String): String =
    indexNumber?.let { String.format(Locale.ROOT, numberedFormat, it) } ?: name

@Composable
private fun EpisodeRow(item: MediaItem, session: AuthSession, onClick: () -> Unit) {
    val type = landscapeImageType(item)
    val url = type?.let { imageUrl(session.serverUrl, item, it, 320, 180) }
    Column(
        Modifier.fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(onClick = onClick)
            .semantics { role = Role.Button }
    ) {
        Row(
            Modifier.fillMaxWidth().padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.width(128.dp).height(72.dp).clip(RoundedCornerShape(6.dp))) {
                AuthenticatedImage(
                    url,
                    session,
                    stringResource(R.string.episode_description, item.name),
                    Modifier.fillMaxSize(),
                    ContentScale.Fit,
                    blurHash = type?.let { imageBlurHash(item, it) },
                    item = item,
                )
                DownloadedBadge(item.id, Modifier.align(Alignment.TopStart).padding(5.dp))
                if (item.played) {
                    Surface(
                        color = Color.Black.copy(alpha = .65f),
                        shape = CircleShape,
                        modifier = Modifier.align(Alignment.TopEnd).padding(5.dp),
                    ) {
                        Icon(
                            painter = painterResource(LucideR.drawable.lucide_ic_check),
                            contentDescription = stringResource(R.string.watched_description),
                            tint = Color(0xFFBBF7D0),
                            modifier = Modifier.padding(5.dp).size(14.dp),
                        )
                    }
                }
                progressPercent(item)?.let { progress ->
                    LinearProgressIndicator(
                        progress = { progress / 100f },
                        modifier =
                            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp),
                    )
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    stringResource(R.string.episode_title, item.indexNumber ?: 0, item.name),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall,
                )
                item.overview?.let {
                    Text(
                        it,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun PeopleSection(people: List<MediaPerson>, session: AuthSession) {
    SectionTitle(R.string.cast_crew)
    listOf("cast" to R.string.cast, "crew" to R.string.crew).forEach { (creditType, label) ->
        val credits = people.filter { it.creditType == creditType }
        if (credits.isEmpty()) return@forEach
        val uniqueCredits = credits.distinctBy { it.id ?: "${it.name}-${it.role}-${it.creditType}" }
        Text(
            stringResource(label),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(start = 16.dp, bottom = 8.dp),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(uniqueCredits, key = { it.id ?: "${it.name}-${it.role}-${it.creditType}" }) {
                person ->
                val url = person.primaryImageTag
                Column(Modifier.width(96.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    AuthenticatedImage(
                        url,
                        session,
                        stringResource(R.string.person_description, person.name),
                        Modifier.size(72.dp).clip(CircleShape),
                        ContentScale.Crop,
                        person.imageBlurHash,
                    )
                    Text(
                        person.name,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    Text(
                        person.role ?: person.type.orEmpty(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(@androidx.annotation.StringRes title: Int) {
    Text(
        stringResource(title),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = .78f),
        modifier = Modifier.padding(horizontal = 16.dp).semantics { heading() },
    )
}

@Composable
private fun AuthenticatedImage(
    url: String?,
    session: AuthSession,
    description: String?,
    modifier: Modifier,
    scale: ContentScale,
    blurHash: String? = null,
    item: MediaItem? = null,
    kind: String = "Primary",
) {
    val request =
        com.zenstream.zenstreammobile.ui.components.catalogueArtwork(item, url, session, kind)
    BlurHashAsyncImage(
        model = request,
        imageKey = url,
        blurHash = blurHash,
        contentDescription = description,
        contentScale = scale,
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
    )
}

@Composable
private fun CenterLoading(padding: PaddingValues) {
    // Avoid starting an infinite animation for details that arrive within a few frames.
    var showSpinner by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(120)
        showSpinner = true
    }
    if (!showSpinner) return
    Box(
        Modifier.fillMaxSize().padding(padding),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun ErrorState(
    padding: PaddingValues,
    message: Int,
    onRetry: () -> Unit,
    art: StatusArt,
) {
    IllustratedStatus(
        title = stringResource(message),
        modifier = Modifier.fillMaxSize().padding(padding),
        onRetry = onRetry,
        art = art,
    )
}
