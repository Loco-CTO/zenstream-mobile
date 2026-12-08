package com.zenstream.zenstreammobile.ui

import com.zenstream.zenstreammobile.model.MediaItem
import com.zenstream.zenstreammobile.model.MediaSource
import com.zenstream.zenstreammobile.model.MediaStream
import com.zenstream.zenstreammobile.model.SyncplayGroup
import com.zenstream.zenstreammobile.model.SyncplayMember
import com.zenstream.zenstreammobile.model.TrickplayManifest
import com.zenstream.zenstreammobile.model.TrickplaySheet
import com.zenstream.zenstreammobile.offline.PlaybackSourcePreference
import com.zenstream.zenstreammobile.ui.player.EngineState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackViewModelTest {
    @Test
    fun explicitStreamingAppliesOnlyToTheItemThatRequestedIt() {
        assertEquals(
            PlaybackSourcePreference.STREAM,
            playbackSourcePreference(
                streamRequestedForItemId = "episode-1",
                currentItemId = "episode-1",
                offlineOnly = true,
                hasSession = true,
            ),
        )
        assertEquals(
            PlaybackSourcePreference.DOWNLOAD_ONLY,
            playbackSourcePreference(
                streamRequestedForItemId = "episode-1",
                currentItemId = "episode-2",
                offlineOnly = true,
                hasSession = true,
            ),
        )
        assertEquals(
            PlaybackSourcePreference.PREFER_DOWNLOAD,
            playbackSourcePreference(
                streamRequestedForItemId = null,
                currentItemId = "movie-1",
                offlineOnly = false,
                hasSession = true,
            ),
        )
    }

    @Test
    fun clearsWatchedStateWhenPlaybackStartsForWatchedItem() {
        assertTrue(
            shouldClearPlayedOnPlaybackStart(
                isPlaying = true,
                played = true,
                resetAlreadyRequested = false,
            )
        )
    }

    @Test
    fun doesNotClearUnwatchedOrAlreadyResetItems() {
        assertFalse(shouldClearPlayedOnPlaybackStart(true, false, false))
        assertFalse(shouldClearPlayedOnPlaybackStart(false, true, false))
        assertFalse(shouldClearPlayedOnPlaybackStart(true, true, true))
    }

    @Test
    fun playbackErrorsRecoverOnlyOnceFromDirectOrRemuxModes() {
        assertTrue(shouldRecoverPlaybackError(null, alreadyRecovered = false))
        assertTrue(shouldRecoverPlaybackError("direct", alreadyRecovered = false))
        assertTrue(shouldRecoverPlaybackError("remux", alreadyRecovered = false))
        assertFalse(shouldRecoverPlaybackError("audio-transcode", alreadyRecovered = false))
        assertFalse(shouldRecoverPlaybackError("video-transcode", alreadyRecovered = false))
        assertFalse(shouldRecoverPlaybackError("direct", alreadyRecovered = true))
    }

    @Test
    fun defaultsToTheFirstSubtitleWhenTheServerDoesNotMarkOneDefault() {
        val subtitles =
            listOf(
                MediaStream(index = 4, type = "Subtitle"),
                MediaStream(index = 7, type = "Subtitle"),
            )

        assertEquals(4, selectSubtitleTrack(null, false, subtitles))
    }

    @Test
    fun preservesExplicitSubtitleOffAcrossPlaybackReloads() {
        assertNull(selectSubtitleTrack(null, true, listOf(MediaStream(4, "Subtitle"))))
    }

    @Test
    fun completionIsHandledOnlyOnceForTheActivePlaybackGeneration() {
        assertTrue(shouldHandlePlaybackCompletion(true, false, -1, 4))
        assertFalse(shouldHandlePlaybackCompletion(true, true, -1, 4))
        assertFalse(shouldHandlePlaybackCompletion(true, false, 4, 4))
        assertFalse(shouldHandlePlaybackCompletion(false, false, -1, 4))
        assertTrue(shouldHandlePlaybackCompletion(true, false, 4, 5))
    }

    @Test
    fun persistsRemoteCompletionOnlyWhenWatchHistoryIsEnabled() {
        assertTrue(
            shouldPersistRemoteCompletion(isLocalPlayback = false, watchHistoryEnabled = true)
        )
        assertFalse(
            shouldPersistRemoteCompletion(isLocalPlayback = false, watchHistoryEnabled = false)
        )
        assertFalse(
            shouldPersistRemoteCompletion(isLocalPlayback = true, watchHistoryEnabled = true)
        )
    }

    @Test
    fun completionWaitsForNeighborsBeforeChoosingAnAction() {
        assertEquals(
            EpisodeCompletionAction.WAIT_FOR_NEIGHBORS,
            episodeCompletionAction(episodeNeighborsLoaded = false, nextEpisode = null),
        )
    }

    @Test
    fun completionPlaysTheResolvedAdjacentEpisode() {
        assertEquals(
            EpisodeCompletionAction.PLAY_NEXT,
            episodeCompletionAction(
                episodeNeighborsLoaded = true,
                nextEpisode = MediaItem("episode-3", "Episode 3", type = "Episode"),
            ),
        )
    }

    @Test
    fun completionClosesWhenAutoplayIsDisabledEvenWithAnAdjacentEpisode() {
        assertEquals(
            EpisodeCompletionAction.CLOSE,
            episodeCompletionAction(
                episodeNeighborsLoaded = true,
                nextEpisode = MediaItem("episode-3", "Episode 3", type = "Episode"),
                autoplayNextEpisode = false,
            ),
        )
    }

    @Test
    fun completionDoesNotAutoplayAfterDismissingNextUp() {
        assertEquals(
            EpisodeCompletionAction.CLOSE,
            episodeCompletionAction(
                episodeNeighborsLoaded = true,
                nextEpisode = MediaItem("episode-3", "Episode 3", type = "Episode"),
                nextUpDismissed = true,
            ),
        )
    }

    @Test
    fun completionClosesWhenThereIsNoAdjacentEpisode() {
        assertEquals(
            EpisodeCompletionAction.CLOSE,
            episodeCompletionAction(
                episodeNeighborsLoaded = true,
                nextEpisode = null,
                autoplayNextEpisode = true,
            ),
        )
    }

    @Test
    fun trickplayLoadsUntilItHasAUsableReadyManifest() {
        assertTrue(shouldLoadTrickplay(null))
        assertTrue(
            shouldLoadTrickplay(
                TrickplayManifest(
                    state = "generating",
                    sourceId = "source-1",
                    frameWidth = 320,
                    frameHeight = 180,
                    intervalSeconds = 5.0,
                    columns = 10,
                    rows = 10,
                    frameCount = 0,
                    sheets = emptyList(),
                )
            )
        )
        assertTrue(
            shouldLoadTrickplay(
                TrickplayManifest(
                    state = "ready",
                    sourceId = "source-1",
                    frameWidth = 320,
                    frameHeight = 180,
                    intervalSeconds = 5.0,
                    columns = 10,
                    rows = 10,
                    frameCount = 0,
                    sheets = emptyList(),
                )
            )
        )
        assertFalse(shouldLoadTrickplay(usableTrickplayManifest()))
    }

    @Test
    fun trickplayAppliesOnlyToTheActiveGenerationAndSource() {
        val manifest = usableTrickplayManifest()

        assertTrue(
            shouldApplyTrickplayManifest(
                loadGeneration = 4,
                playbackGeneration = 4,
                currentSourceId = "source-1",
                requestedSourceId = "source-1",
                manifest = manifest,
            )
        )
        assertFalse(
            shouldApplyTrickplayManifest(
                loadGeneration = 3,
                playbackGeneration = 4,
                currentSourceId = "source-1",
                requestedSourceId = "source-1",
                manifest = manifest,
            )
        )
        assertFalse(
            shouldApplyTrickplayManifest(
                loadGeneration = 4,
                playbackGeneration = 4,
                currentSourceId = "source-2",
                requestedSourceId = "source-2",
                manifest = manifest,
            )
        )
    }

    private fun usableTrickplayManifest() =
        TrickplayManifest(
            state = "ready",
            sourceId = "source-1",
            frameWidth = 320,
            frameHeight = 180,
            intervalSeconds = 5.0,
            columns = 10,
            rows = 10,
            frameCount = 1,
            sheets =
                listOf(
                    TrickplaySheet(
                        index = 0,
                        frameCount = 1,
                        url = "https://example.test/0.webp",
                    )
                ),
        )

    @Test
    fun defaultsDetailSelectionAndKeepsSubtitleChoiceExplicit() {
        val selection =
            defaultTrackSelection(
                MediaSource(
                    id = "source-1",
                    mediaStreams =
                        listOf(
                            MediaStream(1, "Audio"),
                            MediaStream(2, "Audio", isDefault = true),
                            MediaStream(4, "Subtitle"),
                            MediaStream(6, "Subtitle", isDefault = true),
                        ),
                )
            )

        assertEquals(2, selection.audioStreamId)
        assertEquals(6, selection.subtitleStreamIndex)
        assertTrue(selection.hasSubtitleSelection)
    }

    @Test
    fun prefersSavedLanguageThenDefaultAndSupportsSubtitleOff() {
        val tracks =
            listOf(
                MediaStream(1, "Audio", language = "ja"),
                MediaStream(2, "Audio", language = "en", isDefault = true),
            )

        assertEquals(1, preferredTrackIndex(tracks, "ja"))
        assertEquals(2, preferredTrackIndex(tracks, "fr"))
        assertNull(preferredSubtitleIndex(tracks, "off"))
    }

    @Test
    fun prefersSavedLanguageWhenSelectingLocalSubtitleTracks() {
        val subtitles =
            listOf(
                MediaStream(2, "Subtitle", language = "en", isDefault = true),
                MediaStream(5, "Subtitle", language = "ja"),
            )

        assertEquals(5, selectSubtitleTrack(null, false, subtitles, preferredLanguage = "ja"))
    }

    @Test
    fun syncplayTimelineUsesTheAuthoritativeClockForPausedScheduledAndLatePlayback() {
        val paused = syncplayRoom(playbackState = "paused", anchorPosition = 12.0)
        val scheduled = syncplayRoom(playbackState = "playing", effectiveAt = 101.0)
        val late = syncplayRoom(playbackState = "playing", effectiveAt = 101.0)

        assertEquals(12.0, syncplayTimelineTarget(paused, 110.0).positionSeconds, 0.0)
        assertFalse(syncplayTimelineTarget(paused, 110.0).shouldPlay)

        val pending = syncplayTimelineTarget(scheduled, 100.0)
        assertEquals(10.0, pending.positionSeconds, 0.0)
        assertFalse(pending.shouldPlay)
        assertEquals(1_020L, pending.startDelayMillis)

        val current = syncplayTimelineTarget(late, 103.0)
        assertEquals(13.0, current.positionSeconds, 0.0)
        assertTrue(current.shouldPlay)
        assertNull(current.startDelayMillis)

        val faster = late.copy(playbackRate = 1.5f)
        assertEquals(10.0, syncplayTimelineTarget(faster, 100.0).positionSeconds, 0.0)
        assertEquals(14.5, syncplayTimelineTarget(faster, 103.0).positionSeconds, 0.0)
        assertEquals(
            12.0,
            syncplayTimelineTarget(paused.copy(playbackRate = 0.5f), 110.0).positionSeconds,
            0.0,
        )
    }

    @Test
    fun scheduledSyncplayStartReappliesOnlyAfterTheEffectiveTime() = runTest {
        var active = syncplayRoom(playbackState = "playing", effectiveAt = 1.0)
        val applied = mutableListOf<Pair<SyncplayGroup, Double>>()
        val scheduler =
            SyncplayTimelineScheduler(
                scope = this,
                serverNow = { testScheduler.currentTime / 1_000.0 },
                currentRoom = { active },
                apply = { room, now -> applied += room to now },
            )

        scheduler.apply(active)
        assertEquals(1, applied.size)
        assertFalse(
            syncplayTimelineTarget(applied.single().first, applied.single().second).shouldPlay
        )

        advanceTimeBy(1_019)
        runCurrent()
        assertEquals(1, applied.size)

        advanceTimeBy(1)
        runCurrent()
        assertEquals(2, applied.size)
        assertTrue(syncplayTimelineTarget(applied.last().first, applied.last().second).shouldPlay)
        scheduler.cancel()
    }

    @Test
    fun replacingTheSyncplayTimelineCancelsItsPendingStart() = runTest {
        var active = syncplayRoom(playbackState = "playing", effectiveAt = 1.0)
        val applied = mutableListOf<SyncplayGroup>()
        val scheduler =
            SyncplayTimelineScheduler(
                scope = this,
                serverNow = { testScheduler.currentTime / 1_000.0 },
                currentRoom = { active },
                apply = { room, _ -> applied += room },
            )

        scheduler.apply(active)
        active = active.copy(playbackState = "paused", timelineRevision = 2)
        scheduler.apply(active)
        advanceUntilIdle()

        assertEquals(listOf("playing", "paused"), applied.map { it.playbackState })
    }

    @Test
    fun playingSyncplayTimelineIsReappliedEverySecond() = runTest {
        val active = syncplayRoom(playbackState = "playing", effectiveAt = 0.0)
        val applied = mutableListOf<Double>()
        val scheduler =
            SyncplayTimelineScheduler(
                scope = this,
                serverNow = { testScheduler.currentTime / 1_000.0 },
                currentRoom = { active },
                apply = { _, now -> applied += now },
            )

        scheduler.apply(active)
        advanceTimeBy(1_000)
        runCurrent()

        assertEquals(listOf(0.0, 1.0), applied)
        scheduler.cancel()
    }

    @Test
    fun syncplayAutoplayIsDisabledOnlyForTheCurrentOptedInMember() {
        val room =
            syncplayRoom(
                playbackState = "paused",
                members = listOf(syncplayMember(watchingTogether = true)),
            )

        assertFalse(syncplayShouldAutoplay(room, "device-1", "item-1"))
        assertTrue(syncplayShouldAutoplay(room.copy(itemId = "other"), "device-1", "item-1"))
        assertTrue(
            syncplayShouldAutoplay(
                room.copy(members = listOf(syncplayMember(watchingTogether = false))),
                "device-1",
                "item-1",
            )
        )
        assertTrue(syncplayShouldAutoplay(null, "device-1", "item-1"))
    }

    @Test
    fun syncplayReadinessBarrierMatchesTheWebRules() {
        val waiting =
            syncplayRoom(
                    playbackState = "paused",
                    members = listOf(syncplayMember(watchingTogether = true).copy(viewing = false)),
                )
                .copy(resumeWhenReady = true)

        assertFalse(syncplayWaitingForMembers(waiting, "item-1"))
        assertTrue(
            syncplayWaitingForMembers(
                waiting.copy(members = listOf(syncplayMember(true).copy(loading = true))),
                "item-1",
            )
        )
        assertTrue(
            syncplayWaitingForMembers(
                waiting.copy(members = listOf(syncplayMember(true).copy(readyGeneration = 0))),
                "item-1",
            )
        )
        assertFalse(
            syncplayWaitingForMembers(
                waiting.copy(members = listOf(syncplayMember(false))),
                "item-1",
            )
        )
        assertTrue(
            syncplayWaitingForMembers(
                waiting.copy(
                    members =
                        listOf(
                            syncplayMember(true)
                                .copy(
                                    viewing = false,
                                    loading = true,
                                    readyGeneration = -1,
                                )
                        )
                ),
                "item-1",
            )
        )
        assertFalse(syncplayWaitingForMembers(waiting.copy(resumeWhenReady = false), "item-1"))
        assertFalse(syncplayWaitingForMembers(waiting.copy(members = emptyList()), "item-1"))
        assertFalse(syncplayWaitingForMembers(waiting, "other-item"))
    }

    @Test
    fun syncplaySeekReadinessAcceptsPausedAndPlayingTargetsOnlyWhenSettled() {
        val pausedSeek =
            syncplayRoom(
                    playbackState = "paused",
                    anchorPosition = 45.0,
                )
                .copy(
                    mediaGeneration = 2,
                    timelineRevision = 4,
                    resumeWhenReady = true,
                    pauseReason = "seek",
                )
        val pausedEngine =
            EngineState(
                positionSeconds = 45.0,
                durationSeconds = 120.0,
                ready = true,
            )

        assertTrue(syncplayTimelineIsSettled(pausedSeek, "item-1", pausedEngine, 110.0))
        assertFalse(
            syncplayTimelineIsSettled(
                pausedSeek,
                "item-1",
                pausedEngine.copy(positionSeconds = 42.0),
                110.0,
            )
        )
        assertFalse(
            syncplayTimelineIsSettled(
                pausedSeek,
                "item-1",
                pausedEngine.copy(ready = false),
                110.0,
            )
        )

        val playingSeek = pausedSeek.copy(playbackState = "playing", resumeWhenReady = false)
        assertTrue(
            syncplayTimelineIsSettled(
                playingSeek,
                "item-1",
                pausedEngine.copy(positionSeconds = 55.0, isPlaying = true),
                110.0,
            )
        )
    }

    @Test
    fun alreadySettledTimelineCanClearLoadingWithoutAnotherEngineUpdate() {
        val room =
            syncplayRoom(
                playbackState = "paused",
                anchorPosition = 45.0,
            )
        val engine =
            EngineState(
                positionSeconds = 45.0,
                durationSeconds = 120.0,
                ready = true,
            )

        assertTrue(
            shouldCompleteSyncplaySettling(
                settling = true,
                room = room,
                itemId = "item-1",
                engine = engine,
                serverNow = 110.0,
            )
        )
        assertFalse(
            shouldCompleteSyncplaySettling(
                settling = false,
                room = room,
                itemId = "item-1",
                engine = engine,
                serverNow = 110.0,
            )
        )
    }

    private fun syncplayRoom(
        playbackState: String,
        effectiveAt: Double = 0.0,
        anchorPosition: Double = 10.0,
        members: List<SyncplayMember> = emptyList(),
    ) =
        SyncplayGroup(
            id = "room-1",
            name = "Room",
            hostUserId = "user-1",
            hostName = "User",
            allowViewerControls = true,
            itemId = "item-1",
            position = anchorPosition,
            playing = playbackState == "playing",
            resumeWhenReady = false,
            revision = 1,
            timelineRevision = 1,
            mediaGeneration = 1,
            anchorPosition = anchorPosition,
            anchorServerTime = 100.0,
            effectiveAt = effectiveAt,
            playbackState = playbackState,
            pauseReason = null,
            hostDisconnectedAt = null,
            updatedAt = 100.0,
            members = members,
        )

    private fun syncplayMember(watchingTogether: Boolean) =
        SyncplayMember(
            userId = "user-1",
            participantId = "device-1",
            username = "User",
            watchingTogether = watchingTogether,
            viewing = true,
            loading = false,
            readyGeneration = 1,
            role = "host",
        )
}
