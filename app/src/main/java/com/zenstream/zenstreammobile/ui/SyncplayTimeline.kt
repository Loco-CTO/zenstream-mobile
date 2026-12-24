package com.zenstream.zenstreammobile.ui

import com.zenstream.zenstreammobile.model.SyncplayGroup
import com.zenstream.zenstreammobile.ui.player.EngineState
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal data class SyncplayTimelineTarget(
    val positionSeconds: Double,
    val shouldPlay: Boolean,
    val startDelayMillis: Long? = null,
)

internal fun syncplayTimelineTarget(
    room: SyncplayGroup,
    serverNow: Double,
): SyncplayTimelineTarget {
    val waitingForStart = room.playbackState == "playing" && serverNow < room.effectiveAt
    val shouldPlay = room.playbackState == "playing" && !waitingForStart
    val position =
        if (shouldPlay) {
            room.anchorPosition +
                max(0.0, serverNow - room.anchorServerTime) * (room.playbackRate ?: 1f)
        } else {
            room.anchorPosition
        }
    val startDelayMillis =
        if (waitingForStart) {
            ceil((room.effectiveAt - serverNow) * 1_000.0).toLong() + START_GRACE_MILLIS
        } else {
            null
        }
    return SyncplayTimelineTarget(position, shouldPlay, startDelayMillis)
}

internal fun syncplayTimelineIsSettled(
    room: SyncplayGroup?,
    itemId: String,
    engine: EngineState,
    serverNow: Double,
): Boolean {
    if (room?.itemId != itemId || !engine.ready || engine.isBuffering) return false
    val target = syncplayTimelineTarget(room, serverNow).positionSeconds
    return abs(engine.positionSeconds - target) <= SYNCPLAY_SETTLE_TOLERANCE_SECONDS
}

internal fun shouldCompleteSyncplaySettling(
    settling: Boolean,
    room: SyncplayGroup?,
    itemId: String,
    engine: EngineState,
    serverNow: Double,
): Boolean = settling && syncplayTimelineIsSettled(room, itemId, engine, serverNow)

internal fun sameSyncplayTimeline(left: SyncplayGroup, right: SyncplayGroup): Boolean =
    left.id == right.id &&
        left.itemId == right.itemId &&
        left.mediaGeneration == right.mediaGeneration &&
        left.timelineRevision == right.timelineRevision

internal fun syncplayWaitingForMembers(room: SyncplayGroup?, itemId: String): Boolean {
    if (room?.itemId != itemId) return false
    // An explicit pause must remain a pause. A stale loading flag from a prior
    // transition is not a reason to obscure the player with the readiness UI.
    if (!room.resumeWhenReady && room.playbackState == "paused") return false
    return room.resumeWhenReady &&
        room.members.any { member ->
            member.watchingTogether &&
                (member.loading ||
                    (member.viewing && member.readyGeneration != room.mediaGeneration))
        }
}

internal class SyncplayTimelineScheduler(
    private val scope: CoroutineScope,
    private val serverNow: () -> Double,
    private val currentRoom: () -> SyncplayGroup?,
    private val apply: (SyncplayGroup, Double) -> Unit,
) {
    private var pendingStart: Job? = null
    private var reconciliation: Job? = null

    fun apply(room: SyncplayGroup) {
        pendingStart?.cancel()
        reconciliation?.cancel()
        val now = serverNow()
        val target = syncplayTimelineTarget(room, now)
        apply(room, now)
        target.startDelayMillis?.let { delayMillis ->
            pendingStart = scope.launch {
                delay(delayMillis)
                currentRoom()
                    ?.takeIf { sameSyncplayTimeline(it, room) }
                    ?.let { current ->
                        apply(current, serverNow())
                        startReconciliation(current)
                    }
            }
        }
        if (target.shouldPlay) startReconciliation(room)
    }

    fun cancel() {
        pendingStart?.cancel()
        pendingStart = null
        reconciliation?.cancel()
        reconciliation = null
    }

    private fun startReconciliation(room: SyncplayGroup) {
        reconciliation?.cancel()
        reconciliation = scope.launch {
            while (true) {
                delay(RECONCILIATION_INTERVAL_MILLIS)
                currentRoom()
                    ?.takeIf { sameSyncplayTimeline(it, room) }
                    ?.let { current -> apply(current, serverNow()) } ?: return@launch
            }
        }
    }
}

private const val START_GRACE_MILLIS = 20L
private const val RECONCILIATION_INTERVAL_MILLIS = 1_000L
private const val SYNCPLAY_SETTLE_TOLERANCE_SECONDS = 1.5
