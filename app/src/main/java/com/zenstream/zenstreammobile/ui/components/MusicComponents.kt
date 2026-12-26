package com.zenstream.zenstreammobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.R as LucideR
import com.zenstream.zenstreammobile.R
import com.zenstream.zenstreammobile.data.artistCreditSeparator
import com.zenstream.zenstreammobile.data.artistCreditsForAlbum
import com.zenstream.zenstreammobile.data.artistCreditsForTrack
import com.zenstream.zenstreammobile.data.formatArtistCredits
import com.zenstream.zenstreammobile.data.imageBlurHash
import com.zenstream.zenstreammobile.data.imageUrl
import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.model.MediaItem
import com.zenstream.zenstreammobile.offline.DownloadedBadge

@Composable
fun AudioCard(
    item: MediaItem,
    session: AuthSession,
    onClick: (MediaItem) -> Unit,
    modifier: Modifier = Modifier,
    width: Dp? = 148.dp,
) {
    val isMusicAlbum = item.type.equals("MusicAlbum", ignoreCase = true)
    val releaseYear = musicReleaseYear(item)
    val albumArtist =
        if (isMusicAlbum) {
            formatArtistCredits(artistCreditsForAlbum(item)).takeIf(String::isNotBlank)
        } else null
    val albumType =
        item.albumType?.takeIf(String::isNotBlank) ?: stringResource(R.string.music_album)
    val albumMetadata = listOfNotNull(releaseYear, albumType).joinToString(" · ")
    val openItemDescription = stringResource(R.string.music_open_item, item.name)
    val cardModifier = if (width == null) modifier.fillMaxWidth() else modifier.width(width)
    Column(
        modifier =
            cardModifier
                .semantics {
                    role = Role.Button
                    contentDescription = openItemDescription
                }
                .clickable { onClick(item) }
    ) {
        Box {
            MusicArtwork(
                item = item,
                session = session,
                requestedSize = 360,
                modifier = Modifier.fillMaxWidth().aspectRatio(1f),
            )
            DownloadedBadge(item.id, Modifier.align(Alignment.TopStart).padding(6.dp))
        }
        Text(
            text = item.name,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelLarge,
            color = Color.White.copy(alpha = .86f),
            modifier = Modifier.padding(top = 8.dp),
        )
        if (isMusicAlbum) {
            if (albumMetadata.isNotBlank()) {
                Text(
                    text = albumMetadata,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            albumArtist?.let {
                Text(
                    text = it,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f),
                    modifier = Modifier.padding(top = 1.dp),
                )
            }
        } else {
            Text(
                text = musicSubtitle(item),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

@Composable
fun MusicArtwork(
    item: MediaItem,
    session: AuthSession,
    fallbackItem: MediaItem? = null,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    requestedSize: Int = 640,
    shape: Shape = RoundedCornerShape(12.dp),
    fallbackGlyph: String = "♪",
) {
    val safeSize = requestedSize.coerceIn(160, 1_024)
    val sourceItem =
        if (item.imageTags["Primary"].isNullOrBlank()) {
            fallbackItem ?: item.primaryArtworkFallback ?: item
        } else {
            item
        }
    val url = imageUrl(session.serverUrl, sourceItem, "Primary", safeSize, safeSize)
    val request = catalogueArtwork(sourceItem, url, session)
    val blurHash = imageBlurHash(sourceItem, "Primary")
    var imageFailed by remember(url) { mutableStateOf(url == null) }
    Box(
        modifier = modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        BlurHashAsyncImage(
            model = request,
            imageKey = url,
            blurHash = blurHash,
            contentDescription = contentDescription ?: item.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
            onError = { imageFailed = true },
        )
        if (imageFailed && blurHash.isNullOrBlank()) {
            Text(
                text = fallbackGlyph,
                style = MaterialTheme.typography.displayMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .72f),
            )
        }
    }
}

@Composable
fun MusicArtistCard(
    item: MediaItem,
    session: AuthSession,
    onClick: (MediaItem) -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 112.dp,
) {
    val openItemDescription = stringResource(R.string.music_open_item, item.name)
    Column(
        modifier =
            modifier
                .width(size)
                .semantics {
                    role = Role.Button
                    contentDescription = openItemDescription
                }
                .clickable { onClick(item) },
        horizontalAlignment = Alignment.Start,
    ) {
        Box {
            MusicArtwork(
                item = item,
                session = session,
                requestedSize = 320,
                fallbackGlyph = "★",
                shape = CircleShape,
                modifier = Modifier.size(size),
                contentDescription = item.name,
            )
            DownloadedBadge(item.id, Modifier.align(Alignment.BottomEnd).padding(4.dp))
        }
        Text(
            text = item.name,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelLarge,
            color = Color.White.copy(alpha = .9f),
            modifier = Modifier.padding(top = 9.dp),
        )
        Text(
            text = stringResource(R.string.music_artist),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

@Composable
fun AudioTrackRow(
    item: MediaItem,
    isCurrent: Boolean = false,
    onClick: (MediaItem) -> Unit,
    onFavorite: ((MediaItem) -> Unit)? = null,
    onArtistClick: ((String) -> Unit)? = null,
    onAddToPlaylist: (@Composable (showTrigger: Boolean, openRequest: Int) -> Unit)? = null,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier,
) {
    val credits = artistCreditsForTrack(item)
    BoxWithConstraints(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable { onClick(item) }
                .padding(horizontal = 8.dp, vertical = 7.dp)
    ) {
        val compact = maxWidth < 340.dp && onFavorite != null && onAddToPlaylist != null
        var playlistPickerRequest by remember(item.id) { mutableStateOf(0) }
        val favoriteLabel =
            stringResource(if (item.favorite) R.string.remove_favorite else R.string.add_favorite)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    item.name,
                    color = if (isCurrent) accentColor else MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (credits.isNotEmpty()) {
                    val subtitle = buildAnnotatedString {
                        credits.forEachIndexed { index, credit ->
                            val artistId = credit.id
                            if (artistId != null && onArtistClick != null) {
                                withLink(
                                    LinkAnnotation.Clickable(artistId) { onArtistClick(artistId) }
                                ) {
                                    append(credit.name)
                                }
                            } else {
                                append(credit.name)
                            }
                            append(artistCreditSeparator(credits, index))
                        }
                    }
                    Text(
                        text = subtitle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            com.zenstream.zenstreammobile.offline.DownloadButton(item, Modifier.size(48.dp))
            if (onFavorite != null) {
                if (compact) {
                    DetailMoreMenu(stringResource(R.string.offline_actions_for, item.name)) {
                        dismiss ->
                        DropdownMenuItem(
                            text = { Text(favoriteLabel) },
                            onClick = {
                                dismiss()
                                onFavorite(item)
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.add_to_playlist)) },
                            onClick = {
                                dismiss()
                                playlistPickerRequest++
                            },
                        )
                    }
                } else {
                    IconButton(onClick = { onFavorite(item) }, modifier = Modifier.size(44.dp)) {
                        Icon(
                            painter = painterResource(LucideR.drawable.lucide_ic_heart),
                            contentDescription = favoriteLabel,
                            modifier = Modifier.size(20.dp),
                            tint =
                                if (item.favorite) accentColor
                                else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
            onAddToPlaylist?.invoke(!compact, playlistPickerRequest)
        }
    }
}

@Composable
fun MusicCreditLine(
    item: MediaItem,
    primaryArtist: MediaItem? = null,
    onArtistClick: (String) -> Unit = {},
    modifier: Modifier = Modifier,
    accentColor: Color? = null,
) {
    val credits = artistCreditsForAlbum(item, primaryArtist)
    val linkColor = accentColor ?: MaterialTheme.colorScheme.primary
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(0.dp)) {
        credits.forEachIndexed { index, credit ->
            Text(
                text = credit.name,
                color = linkColor,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    if (credit.id != null) Modifier.clickable { onArtistClick(credit.id) }
                    else Modifier,
            )
            artistCreditSeparator(credits, index).takeIf(String::isNotEmpty)?.let { separator ->
                Text(
                    separator,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
fun musicSubtitle(item: MediaItem): String =
    when {
        item.type == "MusicArtist" ->
            item.albumArtist.orEmpty().ifBlank { stringResource(R.string.music_artist) }
        item.type == "Audio" -> item.albumArtist.orEmpty().ifBlank { item.album.orEmpty() }
        else -> listOfNotNull(item.productionYear?.toString(), item.albumType).joinToString(" · ")
    }

fun musicReleaseYear(item: MediaItem): String? =
    item.productionYear?.toString()
        ?: item.releaseDate?.take(4)?.takeIf {
            it.length == 4 && it.all { digit -> digit in '0'..'9' }
        }

fun musicAlbumArtist(item: MediaItem): String? =
    item.albumArtist?.takeIf(String::isNotBlank)
        ?: item.artists.firstOrNull()?.takeIf(String::isNotBlank)

fun formatDurationSeconds(value: Double?): String {
    if (value == null || !value.isFinite() || value < 0) return "—"
    val total = value.toLong()
    val minutes = total / 60
    val seconds = total % 60
    return if (minutes >= 60) {
        "%d:%02d:%02d".format(minutes / 60, minutes % 60, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}
