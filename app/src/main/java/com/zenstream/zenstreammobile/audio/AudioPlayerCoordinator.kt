package com.zenstream.zenstreammobile.audio

import android.content.ComponentName
import android.content.Context
import androidx.compose.runtime.Stable
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import com.zenstream.zenstreammobile.data.toJson
import com.zenstream.zenstreammobile.model.AudioPlayerState
import com.zenstream.zenstreammobile.model.AudioQueueEntry
import com.zenstream.zenstreammobile.model.AudioQueueSnapshot
import com.zenstream.zenstreammobile.model.AuthSession
import com.zenstream.zenstreammobile.model.MediaItem
import java.util.UUID
import kotlinx.coroutines.flow.StateFlow

/** UI-facing commands. All playback state and actual media loading live in AudioPlaybackService. */
@Stable
@UnstableApi
class AudioPlayerCoordinator
private constructor(
    context: Context,
    private val serverUrl: String,
    private val userId: String,
    private val offlineOnly: Boolean,
) {
    constructor(
        context: Context,
        session: AuthSession,
    ) : this(context, session.serverUrl, session.userId, false)

    constructor(
        context: Context,
        profile: com.zenstream.zenstreammobile.offline.OfflineProfile,
    ) : this(context, profile.serverUrl, profile.account, true)

    private val appContext = context.applicationContext
    private var mediaController: MediaController? = null
    private val mediaControllerFuture =
        MediaController.Builder(
                appContext,
                SessionToken(
                    appContext,
                    ComponentName(appContext, AudioPlaybackService::class.java),
                ),
            )
            .buildAsync()
    val state: StateFlow<AudioPlayerState> = AudioServiceBridge.state

    init {
        AudioServiceBridge.start(appContext)
        mediaControllerFuture.addListener(
            {
                mediaController = runCatching { mediaControllerFuture.get() }.getOrNull()
            },
            MoreExecutors.directExecutor(),
        )
    }

    fun playTracks(tracks: List<MediaItem>, selectedIndex: Int = 0, shuffle: Boolean = false) {
        val entries =
            tracks
                .filter { it.id.isNotBlank() }
                .map { track ->
                    AudioQueueEntry(entryId = UUID.randomUUID().toString(), track = track)
                }
        if (entries.isEmpty()) return
        val playbackOrder = queuePlaybackOrder(entries, selectedIndex, shuffle)
        val snapshot =
            AudioQueueSnapshot(
                serverUrl = serverUrl,
                userId = userId,
                offlineOnly = offlineOnly,
                entries = playbackOrder.entries,
                currentIndex = playbackOrder.currentIndex,
                shuffle = shuffle,
            )
        AudioServiceBridge.start(appContext, AudioServiceBridge.ACTION_PLAY_QUEUE, snapshot)
    }

    /**
     * Starts a My Lists queue using the current audio shuffle setting and preserves a selected
     * track as the first entry when the user starts playback from that track.
     */
    fun playPlaylistTracks(
        tracks: List<MediaItem>,
        selectedIndex: Int = 0,
        shuffle: Boolean,
        preserveSelectedFirst: Boolean = false,
    ) {
        val entries =
            tracks
                .filter { it.id.isNotBlank() }
                .map { track ->
                    AudioQueueEntry(entryId = UUID.randomUUID().toString(), track = track)
                }
        if (entries.isEmpty()) return
        val playbackOrder =
            queuePlaybackOrder(
                entries,
                selectedIndex,
                shuffle,
                preserveSelectedFirst = preserveSelectedFirst,
            )
        val snapshot =
            AudioQueueSnapshot(
                serverUrl = serverUrl,
                userId = userId,
                offlineOnly = offlineOnly,
                entries = playbackOrder.entries,
                currentIndex = playbackOrder.currentIndex,
                shuffle = shuffle,
            )
        AudioServiceBridge.start(appContext, AudioServiceBridge.ACTION_PLAY_QUEUE, snapshot)
    }

    fun addToQueue(tracks: List<MediaItem>) {
        val entries =
            tracks
                .filter { it.id.isNotBlank() }
                .map { track ->
                    AudioQueueEntry(entryId = UUID.randomUUID().toString(), track = track)
                }
        if (entries.isEmpty()) return
        val snapshot =
            AudioQueueSnapshot(
                serverUrl = serverUrl,
                userId = userId,
                offlineOnly = offlineOnly,
                entries = entries,
                currentIndex = 0,
            )
        AudioServiceBridge.command(appContext, AudioServiceBridge.ACTION_ADD_QUEUE) {
            putExtra(AudioServiceBridge.EXTRA_SNAPSHOT, snapshot.toJson().toString())
        }
    }

    fun playQueueEntry(entryId: String) {
        val current = state.value
        AudioServiceBridge.command(appContext, AudioServiceBridge.ACTION_PLAY_QUEUE_ENTRY) {
            putExtra(AudioServiceBridge.EXTRA_ENTRY_ID, entryId)
            if (current.queue.isNotEmpty()) {
                putExtra(
                    AudioServiceBridge.EXTRA_SNAPSHOT,
                    AudioQueueSnapshot(
                            serverUrl = serverUrl,
                            userId = userId,
                            offlineOnly = offlineOnly,
                            entries = current.queue,
                            currentIndex = current.currentIndex,
                            positionSeconds = current.positionSeconds.toDouble(),
                            shuffle = current.shuffle,
                            repeatMode = current.repeatMode,
                            playedEntryIds = current.playedEntryIds,
                            durationSeconds = current.durationSeconds.toDouble().takeIf { it > 0 },
                            sourceEntryId = current.currentEntry?.entryId,
                            sourceFormat = current.sourceFormat,
                            sourceBitrate = current.sourceBitrate,
                            sourceSampleRate = current.sourceSampleRate,
                            playbackMode = current.playbackMode,
                        )
                        .toJson()
                        .toString(),
                )
            }
        }
    }

    fun togglePlayback() {
        // Keep play/pause on the same serialized service lane as queue transitions and seeks.
        // Calling MediaController directly can race a just-selected queue entry.
        AudioServiceBridge.command(appContext, AudioServiceBridge.ACTION_TOGGLE_PLAYBACK)
    }

    fun next() {
        AudioServiceBridge.command(appContext, AudioServiceBridge.ACTION_NEXT)
    }

    fun previous() {
        AudioServiceBridge.command(appContext, AudioServiceBridge.ACTION_PREVIOUS)
    }

    fun toggleShuffle() =
        AudioServiceBridge.command(appContext, AudioServiceBridge.ACTION_TOGGLE_SHUFFLE)

    fun toggleRepeat() =
        AudioServiceBridge.command(appContext, AudioServiceBridge.ACTION_TOGGLE_REPEAT)

    fun setVolume(value: Float) =
        AudioServiceBridge.command(appContext, AudioServiceBridge.ACTION_SET_VOLUME) {
            putExtra(AudioServiceBridge.EXTRA_VOLUME, value.coerceIn(0f, 1f))
        }

    fun toggleMute() = AudioServiceBridge.command(appContext, AudioServiceBridge.ACTION_TOGGLE_MUTE)

    fun retry() = AudioServiceBridge.command(appContext, AudioServiceBridge.ACTION_RETRY)

    fun playWithoutDataSaver(entryId: String) =
        AudioServiceBridge.command(appContext, AudioServiceBridge.ACTION_PLAY_WITHOUT_DATA_SAVER) {
            putExtra(AudioServiceBridge.EXTRA_ENTRY_ID, entryId)
        }

    fun streamCurrent() =
        AudioServiceBridge.command(appContext, AudioServiceBridge.ACTION_STREAM_CURRENT)

    fun playDownloadedCurrent() =
        AudioServiceBridge.command(appContext, AudioServiceBridge.ACTION_PLAY_DOWNLOADED_CURRENT)

    fun seekTo(positionSeconds: Long) {
        val position = positionSeconds.coerceAtLeast(0L)
        AudioServiceBridge.command(appContext, AudioServiceBridge.ACTION_SEEK) {
            putExtra(AudioServiceBridge.EXTRA_POSITION, position)
        }
    }

    fun seekToMillis(positionMillis: Long) {
        AudioServiceBridge.command(appContext, AudioServiceBridge.ACTION_SEEK) {
            putExtra(AudioServiceBridge.EXTRA_POSITION_MILLIS, positionMillis.coerceAtLeast(0L))
        }
    }

    fun removeQueueEntry(entryId: String) =
        AudioServiceBridge.command(appContext, AudioServiceBridge.ACTION_REMOVE_QUEUE) {
            putExtra(AudioServiceBridge.EXTRA_ENTRY_ID, entryId)
        }

    fun reorderQueue(from: Int, to: Int) =
        AudioServiceBridge.command(appContext, AudioServiceBridge.ACTION_REORDER_QUEUE) {
            putExtra(AudioServiceBridge.EXTRA_FROM, from)
            putExtra(AudioServiceBridge.EXTRA_TO, to)
        }

    fun clearQueue() = AudioServiceBridge.command(appContext, AudioServiceBridge.ACTION_CLEAR_QUEUE)

    fun pauseForVideo() =
        AudioServiceBridge.command(appContext, AudioServiceBridge.ACTION_PAUSE_FOR_VIDEO)

    suspend fun pauseForVideoAndDetach(): AudioCommandResult =
        AudioServiceBridge.commandAndAwait(appContext, AudioServiceBridge.ACTION_PAUSE_FOR_VIDEO)

    fun updateFavorite(itemId: String, favorite: Boolean) =
        AudioServiceBridge.command(appContext, AudioServiceBridge.ACTION_UPDATE_FAVORITE) {
            putExtra(AudioServiceBridge.EXTRA_ITEM_ID, itemId)
            putExtra(AudioServiceBridge.EXTRA_FAVORITE, favorite)
        }

    fun stopAndClear() =
        AudioServiceBridge.command(appContext, AudioServiceBridge.ACTION_CLEAR_QUEUE)

    fun release() {
        mediaController?.release()
        mediaController = null
        mediaControllerFuture.cancel(false)
    }
}
