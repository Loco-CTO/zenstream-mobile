package com.zenstream.zenstreammobile.ui.screens

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.R as LucideR
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.model.CatalogFilterOptions
import com.zenstream.zenstreammobile.model.LibraryFilters
import com.zenstream.zenstreammobile.ui.LibraryUiState
import java.time.Year
import kotlinx.coroutines.delay

private enum class LibraryFacet(
    @StringRes val label: Int,
    @DrawableRes val icon: Int,
) {
    Genre(R.string.filter_genre, LucideR.drawable.lucide_ic_shapes),
    Year(R.string.filter_release_year, LucideR.drawable.lucide_ic_calendar_days),
    Watch(R.string.filter_watch_state, LucideR.drawable.lucide_ic_circle_check),
    Rating(R.string.filter_official_rating, LucideR.drawable.lucide_ic_shield),
    Favorites(R.string.filter_favorites_only, LucideR.drawable.lucide_ic_heart),
    Artist(R.string.filter_artist, LucideR.drawable.lucide_ic_user_round),
    AlbumArtist(R.string.filter_album_artist, LucideR.drawable.lucide_ic_disc_3),
    AlbumType(R.string.filter_album_type, LucideR.drawable.lucide_ic_bookmark),
}

private fun libraryFacets(music: Boolean) =
    if (music) {
        listOf(
            LibraryFacet.Genre,
            LibraryFacet.Year,
            LibraryFacet.Artist,
            LibraryFacet.AlbumArtist,
            LibraryFacet.AlbumType,
            LibraryFacet.Favorites,
        )
    } else {
        listOf(
            LibraryFacet.Genre,
            LibraryFacet.Year,
            LibraryFacet.Watch,
            LibraryFacet.Rating,
            LibraryFacet.Favorites,
        )
    }

private data class LibraryFilterSelection(val facet: LibraryFacet, val value: String)

@Composable
private fun filterValues(facet: LibraryFacet, filters: LibraryFilters): List<String> =
    when (facet) {
        LibraryFacet.Genre -> filters.genres
        LibraryFacet.Year -> listOfNotNull(yearLabel(filters.yearFrom, filters.yearTo))
        LibraryFacet.Watch ->
            listOfNotNull(
                filters.watchState?.let {
                    stringResource(
                        if (it == "watched") R.string.filter_watched else R.string.filter_unwatched
                    )
                }
            )
        LibraryFacet.Rating -> filters.officialRatings
        LibraryFacet.Favorites ->
            if (filters.favoritesOnly) listOf(stringResource(facet.label)) else emptyList()
        LibraryFacet.Artist -> filters.artists
        LibraryFacet.AlbumArtist -> filters.albumArtists
        LibraryFacet.AlbumType -> filters.albumTypes
    }

@Composable
private fun yearLabel(from: Int?, to: Int?): String? =
    when {
        from != null && to != null && from == to -> from.toString()
        from != null && to != null -> stringResource(R.string.filter_year_between, from, to)
        from != null -> stringResource(R.string.filter_year_since, from)
        to != null -> stringResource(R.string.filter_year_through, to)
        else -> null
    }

private fun LibraryFilters.toggle(facet: LibraryFacet, value: String): LibraryFilters {
    fun List<String>.toggled() = if (value in this) this - value else this + value
    return when (facet) {
        LibraryFacet.Genre -> copy(genres = genres.toggled())
        LibraryFacet.Year -> copy(yearFrom = null, yearTo = null)
        LibraryFacet.Watch -> copy(watchState = null)
        LibraryFacet.Rating -> copy(officialRatings = officialRatings.toggled())
        LibraryFacet.Favorites -> copy(favoritesOnly = false)
        LibraryFacet.Artist -> copy(artists = artists.toggled())
        LibraryFacet.AlbumArtist -> copy(albumArtists = albumArtists.toggled())
        LibraryFacet.AlbumType -> copy(albumTypes = albumTypes.toggled())
    }
}

@Composable
internal fun LibraryFilterStrip(
    state: LibraryUiState,
    onOpen: () -> Unit,
    onChange: (LibraryFilters) -> Unit,
) {
    if (state.selected == null) return
    val filters = state.filters
    val entries =
        libraryFacets(state.selected.collectionType == "music").flatMap { facet ->
            filterValues(facet, filters).map { LibraryFilterSelection(facet, it) }
        }
    val filterLabel = stringResource(R.string.library_filters)
    Column {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilledTonalButton(
                onClick = onOpen,
                modifier =
                    Modifier.heightIn(min = 48.dp).semantics { contentDescription = filterLabel },
            ) {
                Icon(
                    painterResource(LucideR.drawable.lucide_ic_sliders_horizontal),
                    null,
                    Modifier.size(16.dp),
                )
                Text(filterLabel, Modifier.padding(start = 8.dp))
                if (entries.isNotEmpty()) {
                    Surface(
                        modifier = Modifier.padding(start = 8.dp),
                        shape = MaterialTheme.shapes.extraLarge,
                        color = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ) {
                        Text(
                            entries.size.toString(),
                            Modifier.padding(horizontal = 6.dp),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
            if (entries.isNotEmpty()) {
                TextButton(
                    onClick = { onChange(LibraryFilters()) },
                    modifier = Modifier.padding(start = 6.dp).heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.filter_clear_all))
                }
            }
        }
        if (entries.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(entries, key = { it.facet.name + ":" + it.value }) { (facet, value) ->
                    val remove =
                        stringResource(R.string.filter_remove, stringResource(facet.label), value)
                    InputChip(
                        selected = true,
                        onClick = { onChange(filters.toggle(facet, value)) },
                        label = { Text(value, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        trailingIcon = {
                            Icon(
                                painterResource(LucideR.drawable.lucide_ic_x),
                                null,
                                Modifier.size(16.dp),
                            )
                        },
                        modifier =
                            Modifier.heightIn(min = 48.dp).semantics {
                                contentDescription = remove
                            },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun LibraryFilterSheet(
    state: LibraryUiState,
    onDismiss: () -> Unit,
    onPreview: suspend (LibraryFilters) -> Int?,
    onApply: (LibraryFilters) -> Unit,
) {
    val selected = state.selected ?: return
    val facets = libraryFacets(selected.collectionType == "music")
    var draft by remember(selected.id, state.filters) { mutableStateOf(state.filters) }
    var fromText by
        remember(selected.id, state.filters) {
            mutableStateOf(state.filters.yearFrom?.toString().orEmpty())
        }
    var toText by
        remember(selected.id, state.filters) {
            mutableStateOf(state.filters.yearTo?.toString().orEmpty())
        }
    var facet by remember(selected.id) { mutableStateOf<LibraryFacet?>(null) }
    val from = fromText.toIntOrNull()
    val to = toText.toIntOrNull()
    val invalidYear =
        (fromText.isNotEmpty() && from == null) ||
            (toText.isNotEmpty() && to == null) ||
            (from != null && to != null && from > to)
    val filters = draft.copy(yearFrom = from, yearTo = to)
    var preview by
        remember(selected.id, state.sort) { mutableStateOf<Pair<LibraryFilters, Int>?>(null) }
    LaunchedEffect(selected.id, state.sort, state.filters, filters, invalidYear) {
        preview = null
        if (!invalidYear && filters != state.filters) {
            delay(250)
            onPreview(filters)?.let { preview = filters to it }
        }
    }
    val count =
        if (filters == state.filters && !state.loading && !state.error) {
            state.totalRecordCount
        } else {
            preview?.takeIf { it.first == filters }?.second
        }

    fun setYears(start: Int?, end: Int?) {
        fromText = start?.toString().orEmpty()
        toText = end?.toString().orEmpty()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        val currentFacet = facet
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (currentFacet != null) {
                    IconButton(onClick = { facet = null }) {
                        Icon(
                            painterResource(LucideR.drawable.lucide_ic_arrow_left),
                            stringResource(R.string.back),
                        )
                    }
                }
                Text(
                    stringResource(currentFacet?.label ?: R.string.library_filters),
                    Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.headlineSmall,
                )
                IconButton(onClick = onDismiss) {
                    Icon(
                        painterResource(LucideR.drawable.lucide_ic_x),
                        stringResource(R.string.close),
                    )
                }
            }
            key(currentFacet) {
                var search by remember { mutableStateOf("") }
                val options = currentFacet?.let { facetOptions(it, state.filterOptions) }
                val values =
                    if (options != null) {
                        (options.values + filterValues(currentFacet, filters)).distinct()
                    } else emptyList()
                val visible = values.filter { it.contains(search.trim(), ignoreCase = true) }
                val searchEnabled = values.size > 10 || search.isNotEmpty()
                LazyColumn(
                    Modifier.weight(1f, fill = false).fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    when {
                        currentFacet == null -> {
                            items(facets, key = { it.name }) { item ->
                                val summary = filterValues(item, filters).joinToString()
                                Surface(
                                    shape = MaterialTheme.shapes.small,
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .heightIn(min = 52.dp)
                                            .clickable(role = Role.Button) { facet = item }
                                            .padding(horizontal = 12.dp, vertical = 4.dp),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(painterResource(item.icon), null, Modifier.size(18.dp))
                                        Text(
                                            stringResource(item.label),
                                            Modifier.weight(1f),
                                            style = MaterialTheme.typography.bodyMedium,
                                        )
                                        Text(
                                            summary.ifEmpty { stringResource(R.string.filter_any) },
                                            Modifier.weight(0.75f, fill = false),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                        Icon(
                                            painterResource(
                                                LucideR.drawable.lucide_ic_chevron_right
                                            ),
                                            null,
                                            Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                        }
                        options != null -> {
                            if (searchEnabled) {
                                item {
                                    OutlinedTextField(
                                        value = search,
                                        onValueChange = { search = it },
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true,
                                        label = { Text(stringResource(options.search)) },
                                        leadingIcon = {
                                            Icon(
                                                painterResource(LucideR.drawable.lucide_ic_search),
                                                null,
                                            )
                                        },
                                    )
                                }
                            }
                            if (visible.isEmpty()) {
                                item {
                                    Text(
                                        stringResource(
                                            if (values.isEmpty()) options.empty
                                            else R.string.filter_no_options_match
                                        )
                                    )
                                }
                            } else if (searchEnabled) {
                                items(visible, key = { it }) { value ->
                                    LibraryOptionChip(
                                        value,
                                        value in filterValues(currentFacet, filters),
                                    ) {
                                        draft = draft.toggle(currentFacet, value)
                                    }
                                }
                            } else {
                                item {
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        visible.forEach { value ->
                                            LibraryOptionChip(
                                                value,
                                                value in filterValues(currentFacet, filters),
                                            ) {
                                                draft = draft.toggle(currentFacet, value)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        currentFacet == LibraryFacet.Year -> {
                            item {
                                val decade = Year.now().value / 10 * 10
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    LibraryOptionChip(
                                        stringResource(R.string.filter_any),
                                        fromText.isEmpty() && toText.isEmpty(),
                                    ) {
                                        setYears(null, null)
                                    }
                                    listOf(decade, decade - 10, decade - 20).forEach { year ->
                                        LibraryOptionChip(
                                            stringResource(R.string.filter_decade, year),
                                            from == year && to == year + 9,
                                        ) {
                                            setYears(year, year + 9)
                                        }
                                    }
                                }
                            }
                            item {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    YearField(
                                        fromText,
                                        R.string.filter_year_from,
                                        invalidYear,
                                        Modifier.weight(1f),
                                    ) {
                                        fromText = it
                                    }
                                    YearField(
                                        toText,
                                        R.string.filter_year_to,
                                        invalidYear,
                                        Modifier.weight(1f),
                                    ) {
                                        toText = it
                                    }
                                }
                            }
                            if (invalidYear) {
                                item {
                                    Text(
                                        stringResource(R.string.filter_year_order),
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                        currentFacet == LibraryFacet.Watch -> {
                            item {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(
                                            null to R.string.filter_any,
                                            "unwatched" to R.string.filter_unwatched,
                                            "watched" to R.string.filter_watched,
                                        )
                                        .forEach { (value, label) ->
                                            LibraryOptionChip(
                                                stringResource(label),
                                                draft.watchState == value,
                                            ) {
                                                draft = draft.copy(watchState = value)
                                            }
                                        }
                                }
                            }
                        }
                        currentFacet == LibraryFacet.Favorites -> {
                            item {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    LibraryOptionChip(
                                        stringResource(R.string.filter_any),
                                        !draft.favoritesOnly,
                                    ) {
                                        draft = draft.copy(favoritesOnly = false)
                                    }
                                    LibraryOptionChip(
                                        stringResource(R.string.filter_favorites_only),
                                        draft.favoritesOnly,
                                    ) {
                                        draft = draft.copy(favoritesOnly = true)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            HorizontalDivider()
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = {
                        draft = LibraryFilters()
                        setYears(null, null)
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.filter_reset))
                }
                Button(
                    enabled = !invalidYear,
                    onClick = { onApply(filters) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Text(
                        if (count == null) stringResource(R.string.filter_show_results)
                        else pluralStringResource(R.plurals.filter_show_count, count, count)
                    )
                }
            }
        }
    }
}

@Composable
private fun LibraryOptionChip(value: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(value) },
        leadingIcon =
            if (selected) {
                {
                    Icon(
                        painterResource(LucideR.drawable.lucide_ic_check),
                        null,
                        Modifier.size(16.dp),
                    )
                }
            } else null,
        modifier = Modifier.heightIn(min = 48.dp),
    )
}

@Composable
private fun YearField(
    value: String,
    @StringRes label: Int,
    invalid: Boolean,
    modifier: Modifier,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { if (it.all(Char::isDigit)) onChange(it) },
        modifier = modifier,
        singleLine = true,
        isError = invalid,
        label = { Text(stringResource(label)) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}

private data class FacetOptions(
    val values: List<String>,
    @StringRes val search: Int,
    @StringRes val empty: Int,
)

private fun facetOptions(facet: LibraryFacet, options: CatalogFilterOptions): FacetOptions? =
    when (facet) {
        LibraryFacet.Genre ->
            FacetOptions(options.genres, R.string.filter_search_genres, R.string.filter_no_genres)
        LibraryFacet.Rating ->
            FacetOptions(
                options.officialRatings,
                R.string.filter_search_ratings,
                R.string.filter_no_ratings,
            )
        LibraryFacet.Artist ->
            FacetOptions(
                options.artists,
                R.string.filter_search_artists,
                R.string.filter_no_artists,
            )
        LibraryFacet.AlbumArtist ->
            FacetOptions(
                options.albumArtists,
                R.string.filter_search_album_artists,
                R.string.filter_no_album_artists,
            )
        LibraryFacet.AlbumType ->
            FacetOptions(
                options.albumTypes,
                R.string.filter_search_album_types,
                R.string.filter_no_album_types,
            )
        else -> null
    }
