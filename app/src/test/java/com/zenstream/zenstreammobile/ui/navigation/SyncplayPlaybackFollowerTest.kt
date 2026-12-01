package com.zenstream.zenstreammobile.ui.navigation

import com.zenstream.zenstreammobile.model.SyncplayGroup
import com.zenstream.zenstreammobile.model.SyncplayMember
import com.zenstream.zenstreammobile.model.SyncplayUiState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SyncplayPlaybackFollowerTest {
    @Test
    fun hostReadinessRevisionDoesNotChangeTheWaitingGuestsRequest() {
        val joined = guestState(itemId = null, generation = 0)
        assertNull(joined.playbackRequest())

        val waiting = guestState(revision = 2)
        val playing = guestState(revision = 3, playing = true)
        assertEquals(waiting.playbackRequest(), playing.playbackRequest())
        assertNotEquals(waiting.playbackRequest(), guestState(generation = 2).playbackRequest())
        assertNull(guestState(watching = false).playbackRequest())
        assertNull(waiting.copy(participantId = "another-device").playbackRequest())
    }

    @Test
    fun sameMediaReadinessRevisionDuringHandoffOpensOnce() = runTest {
        val follower = SyncplayPlaybackFollower()
        var state = guestState(revision = 2)
        val waitingRequest = state.playbackRequest()
        val opened = mutableListOf<String>()
        val waitForAudio = CompletableDeferred<Boolean>()
        var handoffs = 0

        suspend fun followCurrent() {
            follower.follow(
                request = waitingRequest,
                currentRequest = { state.playbackRequest() },
                pauseAudio = {
                    handoffs++
                    waitForAudio.await()
                },
                openPlayer = { opened.add(it) },
                onHandoffFailed = { error("Audio handoff unexpectedly failed") },
            )
        }

        val first = launch { followCurrent() }
        runCurrent()
        assertEquals(1, handoffs)
        state = guestState(revision = 3, playing = true)
        waitForAudio.complete(true)
        first.join()
        followCurrent()
        assertEquals(listOf("movie"), opened)
        assertEquals(1, handoffs)
    }

    @Test
    fun leavingOrChangingMediaDuringHandoffDoesNotOpenTheOldItem() = runTest {
        val started = guestState()
        for (newState in listOf(SyncplayUiState(), guestState(itemId = "other", generation = 2))) {
            val follower = SyncplayPlaybackFollower()
            var state = started
            val audio = CompletableDeferred<Boolean>()
            val opened = mutableListOf<String>()

            val old = launch {
                follower.follow(
                    started.playbackRequest(),
                    { state.playbackRequest() },
                    { audio.await() },
                    { opened.add(it) },
                    { error("Audio handoff unexpectedly failed") },
                )
            }
            runCurrent()
            state = newState
            audio.complete(true)
            old.join()
            assertEquals(emptyList<String>(), opened)
        }
    }

    @Test
    fun joiningAlreadyPlayingMediaOpensOnceAndANewGenerationCanOpenAgain() = runTest {
        val follower = SyncplayPlaybackFollower()
        val opened = mutableListOf<String>()

        suspend fun follow(state: SyncplayUiState) {
            follower.follow(
                state.playbackRequest(),
                { state.playbackRequest() },
                { true },
                { opened.add(it) },
                { error("Audio handoff unexpectedly failed") },
            )
        }

        follow(guestState(playing = true))
        follow(guestState(playing = true, revision = 99))
        assertEquals(listOf("movie"), opened)
        follow(guestState(playing = true, generation = 2))
        assertEquals(listOf("movie", "movie"), opened)
    }

    @Test
    fun cancelledOrFailedHandoffDoesNotConsumeTheRequestButExplicitLaunchDoes() = runTest {
        val state = guestState()
        val request = checkNotNull(state.playbackRequest())
        val follower = SyncplayPlaybackFollower()
        val waitForAudio = CompletableDeferred<Boolean>()
        val opened = mutableListOf<String>()
        var errors = 0

        suspend fun follow(audio: suspend () -> Boolean, open: (String) -> Boolean) {
            follower.follow(request, { request }, audio, open) { errors++ }
        }

        val cancelled = launch { follow({ waitForAudio.await() }, { opened.add(it) }) }
        runCurrent()
        cancelled.cancel()
        cancelled.join()
        follow({ false }, { opened.add(it) })
        follow({ true }, { false })
        assertEquals(1, errors)
        assertEquals(emptyList<String>(), opened)

        val explicit = SyncplayPlaybackFollower()
        explicit.markLaunched(request)
        explicit.follow(request, { request }, { error("Duplicate handoff") }, { false }, {})
        follow({ true }, { opened.add(it) })
        follow({ true }, { error("Duplicate launch") })
        assertEquals(listOf("movie"), opened)
    }

    private fun guestState(
        itemId: String? = "movie",
        generation: Int = 1,
        revision: Int = 2,
        playing: Boolean = false,
        watching: Boolean = true,
    ) =
        SyncplayUiState(
            participantId = "guest-device",
            active =
                SyncplayGroup(
                    id = "room",
                    name = "Watch together",
                    hostUserId = "host-user",
                    hostName = "Host",
                    allowViewerControls = false,
                    itemId = itemId,
                    position = 37.0,
                    playing = playing,
                    resumeWhenReady = !playing,
                    revision = revision,
                    timelineRevision = revision,
                    mediaGeneration = generation,
                    anchorPosition = 37.0,
                    anchorServerTime = 100.0,
                    effectiveAt = 101.0,
                    playbackState = if (playing) "playing" else "paused",
                    pauseReason = if (playing) null else "loading",
                    hostDisconnectedAt = null,
                    updatedAt = 100.0,
                    members =
                        listOf(
                            SyncplayMember(
                                userId = "guest-user",
                                participantId = "guest-device",
                                username = "Guest",
                                watchingTogether = watching,
                                viewing = false,
                                loading = false,
                                readyGeneration = 0,
                                role = "viewer",
                            )
                        ),
                ),
        )
}
